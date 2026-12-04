(ns ai.obney.orc.orc-service.core.executor
  "ORC LLM-based executor for behavior tree leaf nodes.

   This module bridges the gap between the behavior tree's leaf nodes
   and ORC LLM's AI execution capabilities.

   Supports multiple executor types:
   - :ai - ORC LLM AI execution with optional model selection
   - :code - Clojure function execution
   - :tool - Direct tool invocation (future)
   - :repl-researcher - Iterative LLM+SCI code execution

   Mapping:
   - Node instruction → ORC LLM module instructions
   - Node reads + blackboard types → ORC LLM module inputs
   - Node writes + blackboard types → ORC LLM module outputs
   - Blackboard values → ORC LLM input values
   - ORC LLM output values → Blackboard writes"
  ;; Provider-facing prediction goes through the public ORC LLM interface;
  ;; SIO owns its structured prompt, parsing, and validation behavior.
  ;; PRESERVE-OURS: main's ns dropped `sci` and `clojure.edn`, but this file
  ;; still uses both — `edn/read-string` in PF-1's safe-EDN salvage (:1219) and
  ;; `sci/merge-opts` for the executor-side `final!` binding (:2037). Dropping
  ;; them would be an unresolved-symbol compile error, not a cleanup.
  (:require [ai.obney.orc.llm.interface :as llm]
            [sci.core :as sci]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.set]
            [clojure.walk :as walk]
            [cheshire.core :as json]
            [malli.core :as m]
            [malli.error :as me]
            [malli.transform :as mt]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.orc-service.core.observability :as obs]
            [ai.obney.orc.orc-service.core.execution-budget :as execution-budget]
            [ai.obney.orc.orc-service.core.block :as block]
            [ai.obney.orc.orc-service.core.sci-sandbox :as sci-sandbox]
            [ai.obney.orc.orc-service.core.rlm-sandbox :as rlm-sandbox]
            [ai.obney.orc.orc-service.core.rlm-tree-executor :as tree-executor]
            [ai.obney.orc.orc-service.core.rlm-drill-down :as drill]
            [ai.obney.orc.orc-service.core.orientation-card :as orientation-card]
            [ai.obney.orc.orc-service.core.streaming :as streaming]
            [clojure.core.async :as async]))

;; Forward declarations
(declare execute-repl-researcher-rlm)

;; =============================================================================
;; D-003: resolve-phase2-budget — pure deep module
;; =============================================================================

(def ^:private phase2-default-budget-ms
  "Hardcoded fallback budget when no :timeout-ms is set on the repl-researcher
   node and no :timeout-ms is set in the parent tick options. Preserves the
   pre-D-003 behavior of a generous 15-minute ceiling for Phase 2."
  900000)

(defn resolve-phase2-budget
  "Resolve the budget that Phase 2 (tree execution) should be allowed to consume,
   given the repl-researcher node config, the parent tick's timeout (if any),
   and the wall-time already spent in Phase 1.

   Lookup order:
     1. (:timeout-ms node)        → :source :node
     2. :parent-timeout-ms arg    → :source :tick
     3. 900_000 ms hardcoded      → :source :hardcoded

   Returns:
     {:total-budget-ms N
      :remaining-ms N             ;; clamped to >= 0
      :source :node | :tick | :hardcoded
      :exhausted? boolean}        ;; true iff remaining <= 0"
  [{:keys [node parent-timeout-ms phase1-elapsed-ms]}]
  (let [;; A repl-researcher node may carry its Phase-2 budget either at the
        ;; top level (:timeout-ms) or under :options (:timeout-ms) — the
        ;; rlm-discovery wiring uses the :options path. Honor both so a
        ;; caller's explicit budget is never silently dropped in favor of the
        ;; 15-min hardcoded fallback.
        node-timeout (or (:timeout-ms node)
                         (get-in node [:options :timeout-ms]))
        [total source] (cond
                         node-timeout       [node-timeout :node]
                         parent-timeout-ms  [parent-timeout-ms :tick]
                         :else              [phase2-default-budget-ms :hardcoded])
        remaining-raw (- total phase1-elapsed-ms)
        remaining (max 0 remaining-raw)]
    {:total-budget-ms total
     :remaining-ms remaining
     :source source
     :exhausted? (<= remaining-raw 0)}))

;; =============================================================================
;; R-1: compute-tree-result-summary — pure deep module
;; =============================================================================

(def ^:private outputs-preview-string-limit
  "Maximum characters of a string value to surface in `:outputs-previews`.

   R-7a: this preview is a SAMPLE for the model's reasoning context — it is
   not a substitute for `(get-var :key)` or `(node-output ...)`, which still
   return the full untruncated value. Cap is intentionally generous so the
   model can spot semantic anomalies (e.g. all-zero letter counts after a
   non-empty transcription) directly from the summary."
  500)

(defn- compute-output-preview
  "Build a single preview value for one entry in `:outputs-previews`.

   Shape per type:
     string → first N chars + overflow marker when len > N (verbatim
              content otherwise)
     vector/seq/list → {:count N :sample-3 [first three pr-str'd values]}
     map → {:keys [sorted-keys] :sample-3 [[k v-preview] ...]}
     scalar (number, boolean, keyword, nil, other) → pr-str
   "
  [v]
  (cond
    (string? v)
    (let [n (count v)]
      (if (<= n outputs-preview-string-limit)
        v
        (str (subs v 0 outputs-preview-string-limit)
             "…(truncated, full " n " chars)")))

    (or (vector? v) (seq? v) (list? v))
    (let [items (vec (take 3 v))]
      {:count (count v)
       :sample-3 (mapv #(let [s (pr-str %)]
                          (if (<= (count s) 200) s (str (subs s 0 200) "…")))
                       items)})

    (map? v)
    (let [ks (sort (keys v))
          ks-sample (take 3 ks)]
      {:keys (vec ks)
       :sample-3 (mapv (fn [k]
                         (let [vp (compute-output-preview (get v k))]
                           [k vp]))
                       ks-sample)})

    :else
    (pr-str v)))

(def ^:private iteration-result-char-limit
  "Character cap for the :result / :stdout strings re-inlined into every
   Phase-1 RLM iteration prompt by `build-iteration-history`.

   RB-1: that function re-inlines each prior iteration's result and stdout
   into every subsequent prompt. One large intermediate value (e.g. a data
   dump) is therefore re-paid once per remaining iteration → the prompt
   grew to 4.28M tokens, exceeded the model context limit, and crashed the
   request. Bounding these two strings is safe: the full untruncated value
   stays retrievable via `(get-var :key)`, which reads the sandbox-vars
   atom (rlm_sandbox.clj) — NOT this rendered history. Cap mirrors
   streaming/value-size-limit — generous enough that all normal reasoning
   results render verbatim.

   Deliberately NOT applied to :code (model-authored output — no-truncation
   discipline) or :error (small and critical)."
  16384)

(defn- preview-for-prompt
  "Bound a STRING for re-inlining into the iteration-history prompt.

   Returns `s` verbatim when it is not a string, or is within
   `iteration-result-char-limit`; otherwise returns the head plus a marker
   that reports the true full length and points the model at `(get-var …)`
   for the complete value (which this cap does not affect)."
  [s]
  (if (and (string? s) (> (count s) iteration-result-char-limit))
    (str (subs s 0 iteration-result-char-limit)
         "…(truncated, full " (count s)
         " chars — retrieve the full value with (get-var …))")
    s))

(defn detect-nil-writes
  "Return the subset of :writes-declared whose value in :outputs is nil or empty.

   C-Loop-4 soft signal: a tree can return :status :success while some declared
   writes are nil / empty-collection (the risk-analysis broken-aggregator case).
   The model on the next iteration needs to SEE this so it can decide whether
   to recover or whether 'empty' is the correct answer for the task. This
   helper is a pure detector; it does NOT fail the run.

   'Empty' means: nil, \"\", [], (), {}, #{}.
   'Empty' does NOT mean: 0 (numeric zero), false (boolean) — both can be real
   answers a task is asking for.

   Declared keys absent from :outputs entirely are treated as nil — the model
   contracted to produce them and didn't."
  [{:keys [outputs writes-declared]}]
  (vec
    (for [k writes-declared
          :let [v (get outputs k)]
          :when (or (nil? v)
                    (and (or (string? v)
                             (coll? v))
                         (empty? v)))]
      k)))

(defn compute-tree-result-summary
  "Build the lightweight :tree-results summary entry for a Phase 2 tree execution.

   Inputs:
     {:phase2-result <result from tree-executor/execute-tree>
      :tick-events   <vec of events tagged with [:tick child-tick-id]>
      :tree-raw      <S-expr the model wrote — from sandbox-vars :generated-tree-raw>
      :writes        [<node :writes declared keys>]}

   Returns a map shaped per the R-1 PRD (factual fields only — no prose,
   no severity, no retry hints, no full trajectory).

   Conditional fields:
     - :failure-indices + :failure-reasons appear only when :status is :partial
       or :failure (derived from D-008's :partial-summary in the map-each's
       :sheet/node-execution-completed event).
     - :phase2-elapsed-ms + :budget-remaining-ms + :nodes-completed-before-cancel
       appear only when :status is :timeout (from D-003's response shape)."
  [{:keys [phase2-result tick-events tree-raw writes]}]
  (let [node-completions (filter #(= :sheet/node-execution-completed (:event/type %))
                                 tick-events)
        ;; D-008 partial-summary lives on the map-each's own completion event.
        ;; There can be zero or more such events; surface them all.
        partial-summaries (keep :partial-summary node-completions)
        ;; Leaf counts — exclude any node that carries :partial-summary, which
        ;; is the D-008 marker that distinguishes map-each parent completions
        ;; from leaf completions. Map-each can emit :partial OR :failure on its
        ;; own completion event (depending on how many children failed), so
        ;; status-filtering alone double-counts the parent into the leaf total.
        leaf-completions (remove :partial-summary
                                 (filter #(contains? #{:success :failure} (:status %))
                                         node-completions))
        succeeded (count (filter #(= :success (:status %)) leaf-completions))
        failed (count (filter #(= :failure (:status %)) leaf-completions))
        total (count leaf-completions)
        writes-set (set writes)
        outputs-keys (vec (filter writes-set (keys (:outputs phase2-result))))
        ;; R-7a: per-output-key value previews so the model can spot
        ;; semantically broken payloads from the summary alone, without
        ;; needing to drill down via (get-var ...) / (node-output ...).
        outputs-previews (into {}
                               (map (fn [k] [k (compute-output-preview
                                                 (get (:outputs phase2-result) k))]))
                               outputs-keys)
        ;; C-Loop-4: soft signal — declared writes whose values came back
        ;; nil/empty. Surfaces broken-aggregator cases (e.g. risk-analysis
        ;; :obligations nil / :penalties nil under :status :success) on the
        ;; model's next iteration so it can choose to recover. The system
        ;; does NOT force-fail; the model decides whether "empty" is the
        ;; correct answer for its task.
        nil-writes (detect-nil-writes {:outputs (:outputs phase2-result)
                                       :writes-declared writes})
        status (:status phase2-result)
        ;; Combine failure-indices + failure-reasons across all partial-summary
        ;; events (typically only one map-each per tree, but support multiple).
        all-failure-indices (vec (mapcat :failure-indices partial-summaries))
        all-failure-reasons (apply merge {} (map :failure-reasons partial-summaries))
        ;; T2-Hardening-A: surface direct-leaf failure entries inline on the
        ;; summary so the model sees WHICH leaf failed with WHAT error without
        ;; needing an explicit `(tree-failures)` drill-down call. Reuses the
        ;; same filtering logic the drill-down primitive uses — direct-leaf
        ;; failure events are leaf-completion events with :status :failure
        ;; that do NOT carry :partial-summary (those are map-each parents
        ;; whose per-child failures already surface via :failure-indices /
        ;; :failure-reasons above). Factual entries — {:node-id :status :error}
        ;; — per the orc principle: descriptive, not prescriptive. Map-each
        ;; per-index failures stay on the existing channel; direct-leaf
        ;; failures get this new channel.
        all-leaf-failures (drill/tree-failures-from-events tick-events)
        direct-leaf-failures (vec (filter :node-id all-leaf-failures))]
    (cond-> {:tick-id (:trace-id phase2-result)
             ;; R-3: sanitize inline-fn SCI objects out of :tree-raw before
             ;; storing in :tree-results. The summary gets persisted across
             ;; iterations (and propagates into subsequent :sheet/tree-tick-
             ;; started events' :inputs), so any live SCI fn objects in
             ;; :tree-raw will crash Fressian when the read-model-processor
             ;; tries to write tick state to LMDB. We replace each inline
             ;; :fn fn with the placeholder string "<inline-fn>" (matching
             ;; U8's :rlm/tree-generated event sanitization convention).
             ;; Qualified-symbol-string :fn values pass through untouched.
             :tree-raw (tree-executor/sanitize-tree-for-events tree-raw)
             :status status
             :elapsed-ms (:duration-ms phase2-result)
             :outputs-keys outputs-keys
             :outputs-previews outputs-previews
             :nodes-succeeded succeeded
             :nodes-failed failed
             :nodes-total total
             :usage (:usage phase2-result)}
      (seq nil-writes)
      (assoc :nil-writes nil-writes)

      (and (contains? #{:partial :failure} status) (seq partial-summaries))
      (assoc :failure-indices all-failure-indices
             :failure-reasons all-failure-reasons)

      (seq direct-leaf-failures)
      (assoc :failed-leaves direct-leaf-failures)

      (= :timeout status)
      (assoc :phase2-elapsed-ms (:phase2-elapsed-ms phase2-result)
             :budget-remaining-ms (:budget-remaining-ms phase2-result)
             :nodes-completed-before-cancel (count leaf-completions))

      (:preflight-rejected? phase2-result)
      (assoc :preflight-rejected? true
             :error (:error phase2-result)))))

(defn merge-tree-result-into-sandbox
  "Return new sandbox-vars after a Phase 2 tree execution.

   - Merges Phase 2's :writes-declared output keys into sandbox-vars (NOT input
     blackboard keys, even though they appear in phase2-result :outputs).
   - Appends the summary entry to :tree-results (existing vector preserved;
     nil → []).
   - Dissoc's :generated-tree (the canonical dispatch marker) so the dispatch
     doesn't re-fire on the same tree on the next iteration. PRESERVES
     :generated-tree-raw so the final! return path (and downstream consumers
     like benchmark EDN capture) can record WHAT the model actually designed."
  [sandbox-vars phase2-result writes summary]
  (let [writes-set (set writes)
        ;; Missing/nil outputs from a later recovery tree are evidence of an
        ;; incomplete write, not an instruction to erase a value preserved by
        ;; an earlier successful leaf.
        outputs-to-merge (into {}
                               (filter (comp some? val))
                               (select-keys (:outputs phase2-result) writes-set))
        prior-results (get sandbox-vars :tree-results [])]
    (-> sandbox-vars
        (dissoc :generated-tree)
        (merge outputs-to-merge)
        (assoc :tree-results (conj prior-results summary)))))

(defn surviving-vars-from-events
  "Successful intermediate blackboard writes inside a Phase 2 tree.

   A failed tree usually contains nodes that SUCCEEDED before the failure
   (e.g. 12 batch extractions feeding a synthesis node that died). Their
   writes land as :sheet/execution-value-written events but were never
   merged into sandbox-vars — so recovery trees re-paid for work that was
   already done. This collects those writes so the recursive recur can
   merge them.

   exclude-keys: the tree's declared output writes (merged separately by
   merge-tree-result-into-sandbox), the researcher's own input reads, and
   reserved sandbox keys. Later writes of the same key win."
  [tick-events exclude-keys]
  (let [excluded (set exclude-keys)]
    (into {}
          (comp (filter #(= :sheet/execution-value-written (:event/type %)))
                (map (juxt :key :value))
                (remove (fn [[k _]] (contains? excluded k))))
          tick-events)))

(defn render-tree-outcome
  "Render a :tree-results summary entry into the compact text block that is
   PUSHED into the next iteration's history (stored as :tree-outcome on the
   iteration entry).

   This is the push channel for tree results. Before it existed, the only
   outcome signal in history was :vars-created — key-presence-based and
   nil-blind — so a tree could write nils under :status :success and the
   model's default view said the data existed. Status, nil-writes,
   failed-leaf errors (which carry raw-response previews), and surviving
   vars now reach the model without requiring a (get-var :tree-results)
   probe.

   Excludes :tree-raw — the model already sees its own emit-tree! code in
   the same history entry."
  [summary]
  (let [{:keys [status elapsed-ms nodes-succeeded nodes-failed nodes-total
                outputs-keys outputs-previews nil-writes failed-leaves
                failure-indices failure-reasons surviving-vars
                preflight-rejected? error]} summary
        preview-str (fn [k]
                      (let [p (get outputs-previews k)]
                        (if (string? p) p (pr-str p))))
        nil-set (set nil-writes)
        ok-keys (vec (remove nil-set outputs-keys))]
    (if preflight-rejected?
      (str "TREE REJECTED BEFORE EXECUTION — no child tick or leaf ran. "
           error
           " Re-emit the same intended tree with explicit, specific "
           ":output-schemas for every write; do not treat this as an "
           "executed failure and do not finalize or recover yet.")
      (str "Tree executed — status: " status
         " | nodes: " nodes-succeeded "/" nodes-total " succeeded"
         (when (and nodes-failed (pos? nodes-failed))
           (str ", " nodes-failed " failed"))
         (when elapsed-ms (str " | " elapsed-ms " ms"))
         (when (seq ok-keys)
           (str "\nOutputs merged (readable via get-var):\n"
                (str/join "\n" (map (fn [k] (str "  " k " = " (preview-str k)))
                                    ok-keys))))
         (when (seq nil-writes)
           (str "\nNIL/EMPTY WRITES: " (str/join ", " (map str nil-writes))
                " — these declared writes did NOT land; (get-var ...) returns"
                " nil/empty for them. Decide whether empty is the correct"
                " answer for your task, or recover before calling final!."))
         (when (seq failed-leaves)
           (str "\nFailed leaves:\n"
                (str/join "\n" (map (fn [{:keys [node-id error]}]
                                      (str "  - node " node-id ": " error))
                                    failed-leaves))))
         (when (seq failure-indices)
           (str "\nMap-each failures at indices " (vec failure-indices)
                (when (seq failure-reasons)
                  (str ":\n"
                       (str/join "\n" (map (fn [[i r]] (str "  " i " → " r))
                                           failure-reasons))))))
         (when (seq surviving-vars)
           (str "\nSurviving intermediate vars (successful work inside this"
                " tree, readable via get-var — do NOT recompute): "
           (str/join ", " (map str surviving-vars))))))))

;; =============================================================================
;; Levenshtein Distance and Variable Suggestions
;; =============================================================================

(defn levenshtein-distance
  "Calculate the Levenshtein (edit) distance between two strings."
  [s1 s2]
  (let [len1 (count s1)
        len2 (count s2)]
    (cond
      (zero? len1) len2
      (zero? len2) len1
      :else
      (let [matrix (make-array Long/TYPE (inc len1) (inc len2))]
        ;; Initialize first row and column
        (doseq [i (range (inc len1))]
          (aset matrix i 0 (long i)))
        (doseq [j (range (inc len2))]
          (aset matrix 0 j (long j)))
        ;; Fill in the rest of the matrix
        (doseq [i (range 1 (inc len1))
                j (range 1 (inc len2))]
          (let [cost (if (= (nth s1 (dec i)) (nth s2 (dec j))) 0 1)]
            (aset matrix i j
                  (long (min (inc (aget matrix (dec i) j))           ; deletion
                             (inc (aget matrix i (dec j)))           ; insertion
                             (+ (aget matrix (dec i) (dec j)) cost)))))) ; substitution
        (aget matrix len1 len2)))))

(defn suggest-similar-key
  "Suggest a similar key from available keys using Levenshtein distance.
   Returns the most similar key if:
   - The distance is <= half the longer string's length + 1
   - Or one is a prefix/substring of the other
   This allows 'doc' to match 'document' and 'chunk' to match 'chunks'."
  [missing-key available-keys]
  (let [missing-str (name missing-key)
        scored-keys (for [k available-keys
                         :let [k-str (name k)
                               dist (levenshtein-distance missing-str k-str)
                               max-len (max (count missing-str) (count k-str))
                               ;; Allow edit distance up to half the longer string + 1
                               threshold (inc (quot max-len 2))
                               ;; Also match if one is prefix of the other
                               is-prefix? (or (str/starts-with? k-str missing-str)
                                             (str/starts-with? missing-str k-str))]
                         :when (or (<= dist threshold) is-prefix?)]
                     [k dist])
        best (first (sort-by second scored-keys))]
    (first best)))

(defn format-error-with-suggestions
  "Format an error message with helpful suggestions.
   For missing variable errors, includes available variables and suggestions."
  [error-msg available-vars]
  (let [;; Try to extract the missing key from error message
        missing-key-match (re-find #":(\w+)" error-msg)
        missing-key (when missing-key-match (keyword (second missing-key-match)))
        suggestion (when missing-key (suggest-similar-key missing-key available-vars))]
    (str error-msg
         (when (seq available-vars)
           (str "\nAvailable variables: " (str/join ", " (map str available-vars))))
         (when suggestion
           (str "\nDid you mean: " suggestion "?")))))

;; =============================================================================
;; Usage Normalization
;; =============================================================================

(defn- normalize-usage
  "Normalize ORC LLM/litellm usage map to kebab-case.
   Handles both snake_case (raw API) and kebab-case (already normalized) inputs."
  [usage]
  (when usage
    {:prompt-tokens (or (:prompt-tokens usage) (:prompt_tokens usage) 0)
     :completion-tokens (or (:completion-tokens usage) (:completion_tokens usage) 0)
     :total-tokens (or (:total-tokens usage) (:total_tokens usage) 0)}))

;; =============================================================================
;; Schema Description Generation
;; =============================================================================

(defn- provider-enum-spelling
  "Render an enum choice as the provider must spell it in JSON.

   JSON has no keyword literal syntax. Malli's JSON transformer decodes
   `\"changed\"` to :changed, while the EDN spelling `\":changed\"` is a
   different string and correctly remains invalid. Preserve namespaces so
   :decision/changed is presented as `decision/changed`."
  [value]
  (if (keyword? value)
    (if-let [keyword-namespace (namespace value)]
      (str keyword-namespace "/" (name value))
      (name value))
    (str value)))

(defn malli-schema->description
  "Generate a human-readable description from a Malli schema for AI context.
   This helps the AI understand what structure to produce.

   Handles Malli schemas with optional properties maps:
     :string                               -> \"string\"
     [:string {:description \"...\"}]      -> \"string\"
     [:map [:field :type]]                 -> \"object with {...}\""
  [schema]
  (cond
    ;; Simple keyword types
    (keyword? schema)
    (case schema
      :string "string"
      :int "integer"
      :double "number"
      :number "number"
      :boolean "boolean (true/false)"
      :any "any value"
      :uuid "UUID string"
      (name schema))

    ;; Vector schemas like [:map ...], [:vector ...], [:enum ...]
    (vector? schema)
    (let [[schema-type & args] schema
          ;; Skip properties map if present (e.g., [:string {:description "..."}])
          args (if (and (seq args) (map? (first args)))
                 (rest args)
                 args)]
      (case schema-type
        :map
        (let [fields (filter vector? args)  ;; Skip property maps
              field-descs (for [field fields]
                            (let [[field-key & rest] field
                                  ;; Handle optional {:optional true} map
                                  opts (when (map? (first rest)) (first rest))
                                  field-schema (if opts (second rest) (first rest))
                                  optional? (:optional opts)
                                  ;; SURVEY-MAP(A): surface the field's OWN
                                  ;; :description (in its schema properties) so a
                                  ;; described [:map …] write carries per-key
                                  ;; MEANING + example, not just the bare type.
                                  ;; Inlined (extract-schema-description is defined
                                  ;; later); nil when the field has no description.
                                  field-desc (when (and (vector? field-schema)
                                                        (map? (second field-schema)))
                                               (:description (second field-schema)))]
                              (str (name field-key)
                                   (when optional? "?")
                                   ": " (malli-schema->description field-schema)
                                   (when field-desc (str " — " field-desc)))))]
          (str "object with {" (clojure.string/join ", " field-descs) "}"))

        :vector
        (str "list of " (malli-schema->description (first args)))

        :enum
        (str "one of: "
             (clojure.string/join ", " (map provider-enum-spelling args)))

        :maybe
        (str (malli-schema->description (first args)) " (optional)")

        :or
        (str "either " (clojure.string/join " or " (map malli-schema->description args)))

        :map-of
        (let [[key-schema val-schema] args]
          (str "JSON object with " (malli-schema->description key-schema)
               " keys and " (malli-schema->description val-schema) " values"))

        ;; Handle simple type with properties: [:string {:description "..."}]
        ;; This case occurs when the schema-type is a keyword and args is empty after stripping props
        (if (and (keyword? schema-type) (empty? args))
          (malli-schema->description schema-type)
          ;; Default for unknown vector schemas
          (str schema-type " " (clojure.string/join " " (map malli-schema->description args))))))

    ;; Fallback
    :else (pr-str schema)))

(defn- sanitize-field-name
  "Sanitize field name for ORC LLM - remove ? and other problematic chars"
  [key-name]
  (-> key-name
      (clojure.string/replace "?" "")
      (clojure.string/replace "!" "")
      (clojure.string/replace #"[^a-zA-Z0-9_-]" "_")))

(defn- extract-schema-description
  "Extract :description from Malli schema properties if present.

   Malli schemas with properties look like:
     [:string {:description \"The question to answer\"}]
     [:map {:description \"A map of...\"} [:field :type]]

   Returns the description string or nil if not present."
  [schema]
  (when (and (vector? schema)
             (> (count schema) 1)
             (map? (second schema)))
    (:description (second schema))))

;; =============================================================================
;; Output Flattening (Python DSPy Alignment)
;; =============================================================================

(defn- map-schema?
  "Check if a schema is a Malli :map schema that should be flattened."
  [schema]
  (and (vector? schema) (= :map (first schema))))

(defn- map-of-schema?
  "Check if a schema is a Malli :map-of schema (dynamic keys, can't be flattened)."
  [schema]
  (and (vector? schema) (= :map-of (first schema))))

(defn- flatten-output-schema
  "Flatten a nested :map schema into separate output fields.

   Given blackboard key 'academic-score' with schema:
     [:map [:score :double] [:reasoning :string] [:keyFactors [:vector :string]]]

   Returns vector of flattened fields:
     [{:name :score :original-key 'academic-score' :nested-key 'score' :spec :double :description ...}
      {:name :reasoning :original-key 'academic-score' :nested-key 'reasoning' :spec :string ...}
      {:name :keyFactors :original-key 'academic-score' :nested-key 'keyFactors' :spec [:vector :string] ...}]

   This matches Python DSPy's approach of having separate output fields.

   Supports custom :description in Malli field options:
     [:map
      [:score [:double {:description \"Academic fit score from 0.0 to 1.0\"}]]
      [:reasoning [:string {:description \"Detailed explanation\"}]]]"
  [key-name schema]
  (if (map-schema? schema)
    ;; Flatten the map fields into separate output fields
    (let [fields (filter vector? (rest schema))]
      (vec
       (for [[field-key & rest] fields
             :let [opts (when (map? (first rest)) (first rest))
                   field-spec (if opts (second rest) (first rest))
                   field-name (name field-key)
                   ;; Extract custom description from field options or nested schema
                   custom-desc (or (:description opts)
                                   (extract-schema-description field-spec))
                   type-desc (malli-schema->description field-spec)
                   ;; Combine custom description with type info
                   description (if custom-desc
                                 (str custom-desc " (" type-desc ")")
                                 (str field-name " - " type-desc))]]
         {:name (keyword field-name)
          :original-key key-name
          :nested-key field-name
          :spec field-spec
          :description description})))
    ;; Not a flattened map - check if it's a map-of (needs JSON guidance)
    (if (map-of-schema? schema)
      (let [custom-desc (extract-schema-description schema)
            type-desc (malli-schema->description schema)]
        [{:name key-name
          :original-key key-name
          :nested-key nil
          :spec schema
          :description (if custom-desc
                         (str custom-desc " - Return a valid JSON object. (" type-desc ")")
                         (str key-name " - Return a valid JSON object. " type-desc))}])
      ;; Regular non-map schema
      (let [custom-desc (extract-schema-description schema)
            type-desc (malli-schema->description schema)]
        [{:name key-name
          :original-key key-name
          :nested-key nil
          :spec schema
          :description (if custom-desc
                         (str custom-desc " (" type-desc ")")
                         (str "Output: " key-name " - " type-desc))}]))))

(defn- reassemble-flattened-outputs
  "Reassemble flattened outputs back into nested structure for blackboard.

   Given ORC LLM outputs:
     {:score 0.85 :reasoning '...' :keyFactors [...]}

   And output-mapping:
     {:score {:original-key 'academic-score' :nested-key 'score'}
      :reasoning {:original-key 'academic-score' :nested-key 'reasoning'}
      ...}

   Returns:
     {'academic-score' {:score 0.85 :reasoning '...' :keyFactors [...]}}"
  [raw-outputs output-mapping]
  (reduce-kv
   (fn [acc output-key output-value]
     (if-let [mapping (get output-mapping output-key)]
       (let [original-key (:original-key mapping)
             nested-key (:nested-key mapping)]
         (if nested-key
           ;; Nested field - assoc into nested map
           (update acc original-key assoc (keyword nested-key) output-value)
           ;; Non-nested field - use directly
           (assoc acc original-key output-value)))
       ;; No mapping found, use as-is
       (assoc acc output-key output-value)))
   {}
   raw-outputs))

(defn- schema-field-type
  "Extract :field-type from a Malli schema's properties, if present.
   E.g., [:vector {:field-type :image} :string] → :image"
  [schema]
  (when (and schema (vector? schema))
    (try
      (:field-type (m/properties schema))
      (catch Exception _ nil))))

(defn- build-field
  "Build a ORC LLM field definition from a blackboard key and its entry.
   Now uses Malli schemas directly instead of legacy field types.

   If the Malli schema has a :description property (e.g., [:string {:description \"...\"}]),
   it will be used as the field description, combined with type info.
   This aligns with Python DSPy's InputField(desc=\"...\") pattern.

   If the Malli schema has a :field-type property (e.g., [:vector {:field-type :image} :string]),
   it will be set as :type on the ORC LLM field definition, enabling multimodal support."
  [key-name blackboard-entry]
  (let [schema (:schema blackboard-entry)
        field-type (schema-field-type schema)
        ;; Extract custom description from Malli schema properties
        custom-desc (extract-schema-description schema)
        type-desc (when schema (malli-schema->description schema))
        ;; Combine: custom description + type info, or fallback to auto-generated
        description (cond
                      ;; Custom description provided - combine with type info
                      (and custom-desc type-desc)
                      (str custom-desc " (" type-desc ")")

                      ;; Custom description only (no type info)
                      custom-desc
                      custom-desc

                      ;; No custom description - use auto-generated
                      type-desc
                      (str "Blackboard key: " key-name " - " type-desc)

                      ;; Fallback when no schema
                      :else
                      (str "Blackboard key: " key-name))]
    (cond-> {:name key-name
             :original-key key-name  ;; Keep original for mapping back
             :spec (or schema :any)  ;; Use the Malli schema directly
             :description description}
      field-type (assoc :type field-type))))

;; =============================================================================
;; Module Builder
;; =============================================================================

(defn build-module
  "Build a ORC LLM module from a leaf node and blackboard metadata.

   Args:
     node - The leaf node map with :instruction, :reads, :writes
     blackboard - Map of key -> {:key, :type, :value, :version}

   Returns a ORC LLM module map with :inputs, :outputs, :instructions
   and :output-mapping for converting flattened outputs back to nested structure.

   OUTPUT FLATTENING (Python DSPy Alignment):
   When an output has a :map schema, we flatten it into separate fields.
   E.g., 'academic-score' with schema [:map [:score :double] [:reasoning :string]]
   becomes separate fields: 'score', 'reasoning' - matching how Python DSPy works."
  [node blackboard]
  (let [missing-reads (->> (:reads node)
                           (remove #(some? (get-in blackboard [% :schema])))
                           vec)
        missing-writes (->> (:writes node)
                            (remove #(some? (get-in blackboard [% :schema])))
                            vec)
        _ (when (or (seq missing-reads) (seq missing-writes))
            (throw
             (ex-info
              (str "LLM node '" (:name node)
                   "' is missing blackboard schemas"
                   (when (seq missing-reads) (str " for reads " missing-reads))
                   (when (seq missing-writes) (str " for writes " missing-writes)))
              {:node-name (:name node)
               :missing-reads missing-reads
               :missing-writes missing-writes
               :blackboard-keys (vec (sort (keys blackboard)))})))
        inputs (mapv (fn [key-name]
                       (build-field key-name (get blackboard key-name)))
                     (:reads node))
        ;; Flatten output schemas to match Python DSPy's approach
        ;; Each :map field becomes a separate output field
        outputs (->> (:writes node)
                     (mapcat (fn [key-name]
                               (flatten-output-schema
                                key-name
                                (get-in blackboard [key-name :schema]))))
                     vec)
        ;; Warn about map-of schemas - they work but explicit [:map ...] is more reliable
        _ (when (some #(map-of-schema? (:spec %)) outputs)
            (println "[WARN] Node" (:name node) "uses [:map-of ...] schema for LLM output."
                     "Consider using explicit [:map [:field :type] ...] for better reliability."))
        ;; Build mapping from output field name -> {:original-key :nested-key}
        ;; Used for reassembling flattened outputs into nested structure
        output-mapping (into {}
                             (map (fn [o]
                                    [(:name o)
                                     {:original-key (:original-key o)
                                      :nested-key (:nested-key o)}])
                                  outputs))]
    {:inputs inputs
     :outputs outputs
     :instructions (or (:instruction node) "Execute this task.")
     :output-mapping output-mapping}))

(defn- serialize-for-llm
  "Serialize a value for LLM consumption.
   Complex values (maps, vectors) are serialized as JSON.
   Simple values (strings, numbers, booleans) are passed as-is."
  [value]
  (cond
    (nil? value) ""
    (map? value) (json/generate-string value)
    (vector? value) (json/generate-string value)
    (coll? value) (json/generate-string (vec value))
    :else value))

(defn gather-inputs
  "Gather input values from the blackboard for the node's reads.

   Args:
     node - The leaf node with :reads
     blackboard - Map of key -> {:key, :schema, :value, :version}

   Returns a map of keyword -> value for ORC LLM (using sanitized names).
   Complex values are serialized as JSON for better LLM understanding.
   Values with :field-type in their schema properties (e.g., :image) are
   passed through raw — they should not be JSON-serialized."
  [node blackboard]
  (reduce (fn [acc key-name]
            (if-let [entry (get blackboard key-name)]
              (let [value (:value entry)
                    ft (schema-field-type (:schema entry))
                    serialized (if ft value (serialize-for-llm value))]
                (assoc acc key-name serialized))
              acc))
          {}
          (:reads node)))

;; =============================================================================
;; PR-Dual-Model: sub-model tree-walk injection
;; =============================================================================

(defn- inject-sub-model
  "Walk a canonical-DSL emit-tree! tree and inject :model sub-model into each
   (sheet/llm ...) form that does not already specify :model.

   No-op when sub-model is nil (single-model setup).

   Used by the Phase-2 dispatch in execute-repl-researcher-rlm to route
   sub-LLM calls through a different model than the Phase-1 researcher
   (e.g. main-LM gpt-5.4 for tree-design + sub-LM gpt-5.1-chat for the
   actual leaf executions, matching predict-rlm's apples-to-apples setup).

   :llm forms with an explicit :model are left untouched."
  [tree sub-model]
  (if (nil? sub-model)
    tree
    (walk/postwalk
      (fn [node]
        (if (and (seq? node)
                 (= 'sheet/llm (first node))
                 (let [opts (try (apply hash-map (rest node)) (catch Exception _ nil))]
                   (and opts (not (contains? opts :model)))))
          (concat node [:model sub-model])
          node))
      tree)))

(defn- inject-tool-caller-fn
  "Phase 4B: Walk a canonical-DSL emit-tree! tree and inject the parent
   repl-researcher's `:tool-caller-fn` (gated tool-caller builder FQN) into
   each (sheet/code ...) form that does not already declare one.

   No-op when tool-caller-fn is nil (no parent gate) — backwards compatible,
   the child code nodes use the static (:call-tool-fn context) unchanged.

   This is the async-safe half of the inheritance model: the parent RLM
   node's gated caller is a closure (built from :tool-context) that CANNOT
   thread across the child-tick command boundary. Instead we stamp the
   BUILDER FQN onto the generated code nodes so the child tick rebuilds the
   gated caller from its own blackboard :tool-context (plain data, which
   does survive the boundary) — exactly how the parent node builds it."
  [tree tool-caller-fn]
  (if (nil? tool-caller-fn)
    tree
    (walk/postwalk
      (fn [node]
        (if (and (seq? node)
                 (= 'sheet/code (first node))
                 (let [opts (try (apply hash-map (rest node)) (catch Exception _ nil))]
                   (and opts (not (contains? opts :tool-caller-fn)))))
          (concat node [:tool-caller-fn tool-caller-fn])
          node))
      tree)))

;; =============================================================================
;; Code Executor
;; =============================================================================

(defn resolve-fn
  "Resolve a trusted, fully-qualified JVM function symbol string to a function.
   Consumer applications may reference functions from their own classpath
   namespaces; model-generated code is constrained separately by SCI.
   Also supports ephemeral functions registered via tree-executor for Phase 2.
   Returns {:fn f} on success or {:error msg} on failure."
  [fn-symbol-str]
  (cond
    ;; Check ephemeral function registry first (for Phase 2 tree execution)
    (str/starts-with? fn-symbol-str "ephemeral-fn-")
    (if-let [f (tree-executor/lookup-ephemeral-fn fn-symbol-str)]
      {:fn f}
      {:error (str "Ephemeral function not found: " fn-symbol-str)})

    ;; Standard namespace/function resolution
    :else
    (try
      (let [[ns-str fn-str] (str/split fn-symbol-str #"/")
            ns-sym (symbol ns-str)
            fn-sym (symbol fn-str)]
        ;; Try to find namespace first (may already be loaded)
        (when-not (find-ns ns-sym)
          ;; Only require if namespace not already loaded
          (require ns-sym))
        (if-let [f (ns-resolve (find-ns ns-sym) fn-sym)]
          {:fn (if (var? f) @f f)}
          {:error (str "Function not found: " fn-symbol-str)}))
      (catch Exception e
        {:error (str "Failed to resolve function: " fn-symbol-str " - " (.getMessage e))}))))

(defn node-call-tool-fn
  "Resolve the tool-caller a repl-researcher node should use.

   Leaf tool invocation is context-aware but policy-agnostic: a node may
   declare `:tool-caller-fn \"fully.qualified/builder\"`, an opt-in hook
   resolved like a code-node `:fn`. When present, the builder is invoked
   as `(builder blackboard context)` and must return the `call-tool-fn`
   used to build this node's tool sandbox — letting the consumer thread
   per-execution context (identity, consent, confinement, routing) into
   how the node's tools behave. When ABSENT, the static
   `(:call-tool-fn context)` is used exactly as before — so existing
   nodes are unaffected. orc knows nothing about what the builder does;
   it only resolves and calls it."
  [node blackboard context]
  (if-let [builder-sym (:tool-caller-fn node)]
    (let [{:keys [fn]} (resolve-fn builder-sym)]
      ;; Unresolvable builder → fall back to the static caller rather
      ;; than failing the node.
      (if fn (fn blackboard context) (:call-tool-fn context)))
    (:call-tool-fn context)))

(defn execute-code
  "Execute a Clojure function as a leaf node.

   The function receives a context map with:
   - :event-store - The event store (if provided)
   - :inputs - Map of blackboard key -> value for node's reads

   The function should return a map of blackboard key -> value for writes.

   Args:
     node - The leaf node map with :fn (fully-qualified symbol string or inline fn)
     blackboard - Map of key -> {:key, :type, :value, :version}
     context - Additional context (event-store, etc.)

   Returns:
     {:status :success/:failure
      :outputs {string-key value}
      :error string?
      :duration-ms int}"
  [node blackboard context]
  (let [start-time (System/currentTimeMillis)
        fn-or-symbol (:fn node)
        ;; Support both inline functions and symbol strings
        resolved (if (fn? fn-or-symbol)
                   {:fn fn-or-symbol}
                   (resolve-fn fn-or-symbol))]
    (if (:error resolved)
      {:status :failure
       :error (:error resolved)
       :duration-ms (- (System/currentTimeMillis) start-time)}
      (try
        (let [f (:fn resolved)
              ;; Gather inputs from blackboard
              inputs (reduce (fn [acc key-name]
                               (if-let [entry (get blackboard key-name)]
                                 (assoc acc key-name (:value entry))
                                 acc))
                             {}
                             (:reads node))
              ;; Phase 4B: gate tool calls inside generated (Phase-2) trees.
              ;; A code node may declare a :tool-caller-fn (an opt-in builder
              ;; FQN, same hook as repl-researcher nodes). When present, we
              ;; rebuild the gated call-tool-fn from THIS node's blackboard
              ;; (which carries :tool-context as plain data — async-safe across
              ;; the child-tick boundary) and thread it into the fn's context
              ;; as :call-tool-fn. When absent, node-call-tool-fn returns the
              ;; static (:call-tool-fn context) unchanged — so existing code
              ;; nodes are byte-identical.
              call-tool-fn (node-call-tool-fn node blackboard context)
              code-context (assoc context :call-tool-fn call-tool-fn :node node)
              ;; Call the function with context
              result (f (assoc code-context :inputs inputs :execution-context code-context))
              duration-ms (- (System/currentTimeMillis) start-time)
              writes (:writes node)
              ;; U7: Reconcile the function's return value with the declared :writes.
              ;;
              ;; Accepted shapes:
              ;;   1. A map containing at least one declared write key → keep
              ;;      declared keys only (extra keys ignored).
              ;;   2. A map containing NONE of the declared write keys, with
              ;;      exactly one :write → wrap entire map under that key.
              ;;      (Useful when fns like `assoc-in` return a transformed
              ;;      map and the model declares a single :writes target.)
              ;;   3. A non-map non-nil scalar with exactly one :write
              ;;      → wrap under that key (lets simple transforms like
              ;;      `clojure.string/upper-case` or `frequencies` compose
              ;;      naturally without forcing the model to remember to wrap).
              ;;
              ;; Failure cases:
              ;;   - nil result → fail clearly.
              ;;   - Non-map result with multiple :writes → ambiguous, fail clearly.
              ;;   - Map result with NONE of declared writes AND multiple :writes
              ;;     declared → ambiguous (which key gets the result?), fail clearly.
              writes-set (set writes)
              result-keys (when (map? result) (set (keys result)))
              has-some-write? (and result-keys
                                   (seq (clojure.set/intersection writes-set result-keys)))
              outputs (cond
                        (nil? result) nil
                        ;; A side-effect-only code node may deliberately
                        ;; declare no writes.  Its empty map is already the
                        ;; complete (and only) compatible output shape.
                        (and (empty? writes) (map? result)) {}
                        ;; Map with at least one declared write → keep declared keys
                        has-some-write? (select-keys result writes)
                        ;; Single-write + non-map scalar → wrap
                        (and (= 1 (count writes)) (not (map? result)))
                        {(first writes) result}
                        ;; Single-write + map (no matching keys) → wrap whole map
                        (and (= 1 (count writes)) (map? result))
                        {(first writes) result}
                        :else nil)]
          (let [missing-or-nil (when (seq writes)
                                 (filterv #(or (not (contains? outputs %))
                                               (nil? (get outputs %)))
                                          writes))]
          (if (and (map? outputs) (empty? missing-or-nil))
            {:status :success
             :outputs outputs
             :duration-ms duration-ms}
            {:status :failure
             :error (if (seq missing-or-nil)
                      (str "Code executor omitted or returned nil for declared writes "
                           (pr-str missing-or-nil))
                      (str "Code executor functions must return a map compatible with declared :writes "
                           (pr-str writes)
                           ". Function returned: "
                           (cond
                             (nil? result) "nil"
                             (map? result) (str "map with keys " (pr-str (keys result)))
                             :else (str (type result)))))
             :duration-ms duration-ms})))
        (catch Exception e
          {:status :failure
           :error (.getMessage e)
           :duration-ms (- (System/currentTimeMillis) start-time)})
        ;; WS-2a: the block signal is an AssertionError SUBCLASS — an Error, NOT
        ;; an Exception — so it skips the :failure clause above (preserving that
        ;; ordinary Exceptions still become :failure) and lands here. A blocking
        ;; condition becomes a first-class :blocked result carrying the OPAQUE
        ;; payload; any OTHER non-blocking Error/Throwable is re-thrown exactly
        ;; as before (no new swallowing). Broad-catch-after-narrow is legal: the
        ;; Exception handler above is still reachable for Exceptions.
        (catch Throwable t
          (if (block/blocking-condition? t)
            {:status :blocked
             :block-payload (block/block-payload t)
             :duration-ms (- (System/currentTimeMillis) start-time)}
            (throw t)))))))

;; =============================================================================
;; AI Execution
;; =============================================================================

(defn validate-leaf-outputs
  "Decode provider JSON values and normalize object keys according to each
   declared Malli schema, then reject an invalid successful leaf result before
   its writes become canonical. Provider JSON numbers are canonicalized through
   the schema; numeric strings remain invalid. Non-provider leaves receive only
   schema-directed key normalization and retain strict JVM value types."
  ([blackboard result]
   (validate-leaf-outputs blackboard result false))
  ([blackboard result provider-output?]
   (if (not= :success (:status result))
     result
     (let [key-transformer (mt/key-transformer {:decode keyword :encode name})
           transformer (if provider-output?
                         (mt/transformer key-transformer (mt/json-transformer))
                         key-transformer)
           rejected-writes (:outputs result)
           normalized (reduce-kv
                       (fn [outputs key value]
                         (assoc outputs key
                                (if-let [schema (get-in blackboard [key :schema])]
                                  (m/decode schema value transformer)
                                  value)))
                       {}
                       (:outputs result))]
       (if-let [[key explanation]
                (some (fn [[key value]]
                        (when-let [schema (get-in blackboard [key :schema])]
                          (try
                            (when-not (m/validate schema value)
                              [key (me/humanize (m/explain schema value))])
                            (catch Exception e
                              [key {:invalid-schema (.getMessage e)}]))))
                      normalized)]
         (-> result
             (assoc :status :failure
                    :error (str "Blackboard schema validation failed for "
                                (pr-str key) ": " explanation)
                    :outputs {}
                    :rejected-writes rejected-writes))
         (assoc result :outputs normalized))))))

(defn- outputs-have-nil?
  "Check if any output values are nil, including nested maps where all values are nil."
  [outputs]
  (some (fn [v]
          (or (nil? v)
              (and (map? v) (every? nil? (vals v)))))
        (vals outputs)))

(defn- strip-nil-optional-writes
  "Drop declared-OPTIONAL writes that parsed to nil, so a node can mark a
   best-effort output (e.g. an evidence array the model legitimately omits under
   prompt load) as droppable. A stripped (absent) value neither fails the nil-gate
   below NOR is written to the blackboard as nil — downstream code reads it as
   absent and defaults it. Opt in via the node's `:options :optional-writes`
   (a coll of write keywords); `:options` already round-trips to execution, so this
   needs no new persisted node field. `outputs` may be nil (error path) — pass it
   through untouched."
  [outputs optional-writes]
  (if (and (map? outputs) (seq optional-writes))
    (into {} (remove (fn [[k v]]
                       (and (contains? optional-writes k)
                            (or (nil? v)
                                (and (map? v) (every? nil? (vals v))))))
                     outputs))
    outputs))

(defn- collection-spec?
  "PF-1 — true when a declared Malli output spec is a COLLECTION schema: a
   spec for which a raw String can never be the correct blackboard value.
   This is the collection subset that requires structured-output parsing:
   :map, :map-of, :vector, :sequential,
   :set, :tuple — as bare keywords or vector-form heads. Composite heads
   (:or / :and / :maybe) are deliberately NOT included: a string may
   legitimately satisfy them, so those keys stay untouched."
  [spec]
  (boolean
   (or (#{:map :map-of :vector :sequential :set :tuple} spec)
       (and (vector? spec)
            (#{:map :map-of :vector :sequential :set :tuple} (first spec))))))

(defn- strip-markdown-code-fence
  "Strip markdown code-fence formatting (```edn / ```json / ``` …) from a
   string — the same code-fence normalization applied at the structured-output
   boundary, mirrored here so the EDN salvage sees the same cleaned text."
  [s]
  (let [trimmed (str/trim s)]
    (if (str/starts-with? trimmed "```")
      (let [first-newline (str/index-of trimmed "\n")
            content-start (if first-newline (inc first-newline) 3)
            closing-idx (str/last-index-of trimmed "```")
            content (if (and closing-idx (> closing-idx content-start))
                      (subs trimmed content-start closing-idx)
                      (subs trimmed content-start))]
        (str/trim content))
      trimmed)))

(defn- safe-edn-collection-parse
  "PF-1 — safe EDN parse of fence-stripped text: `clojure.edn/read-string`
   (NEVER `read-string` — no eval, no reader macros), returning the parsed
   value only when it is a collection, else nil. EDN reads `;` comments
   natively, so a model-authored Clojure map literal with ;; comments (the
   live-incident payload) parses correctly. Any parse throw → nil."
  [s]
  (try
    (let [v (edn/read-string (strip-markdown-code-fence s))]
      (when (coll? v) v))
    (catch Exception _ nil)))

(defn- declared-element-spec
  "PF-2 — the DECLARED spec of what a collection spec CONTAINS, or nil when the
   spec declares no single uniform element shape. Purely spec-driven (never
   field names, never values):
     [:vector X] / [:sequential X] / [:set X] -> X   (the element spec)
     [:map-of K V]                            -> V   (the VALUE spec — a
       map-of's keys are declared :string/:keyword scalars in practice and are
       never parsed here)
   An optional Malli properties map in second position is skipped.
   Positional (:tuple) and closed (:map) schemas declare a DIFFERENT spec per
   slot, so they return nil — a closed [:map …] write is already flattened into
   one output field per nested field by `flatten-output-schema`, which is where
   its per-field depth is handled."
  [spec]
  (when (vector? spec)
    (let [args (rest spec)
          args (if (and (map? (first args)) (seq (rest args))) (rest args) args)]
      (case (first spec)
        (:vector :sequential :set) (first args)
        :map-of (second args)
        nil))))

(defn- salvage-collection-elements
  "PF-2 — one declared level down. When a collection's DECLARED element spec is
   itself a collection schema, an element that arrived as a String can never be
   the correct value (same argument PF-1 makes at the top level), so it is
   safe-EDN-parsed in place. Sequential/set values are walked elementwise; a
   :map-of's VALUES are walked (its keys are untouched).

   SALVAGE IS NOT TOLERANCE: an element that will not parse into a collection is
   NEVER dropped and NEVER coerced. If any element is unsalvageable the whole
   value is returned UNTOUCHED with :unsalvageable? true, so the caller reports
   the path on PF-1's existing loud-failure branch and the node re-asks.

   Returns {:value v' :salvaged? bool :unsalvageable? bool}; a value with no
   String elements (including an empty collection) comes back untouched with
   both flags false. A salvaged sequential comes back as a vector (order
   preserved); untouched values keep their exact original type.

   The declared element spec is NOT a parameter: the caller only reaches here
   once it has established that the element spec is a collection schema, which
   is the entire decision this function depends on."
  [v]
  (let [;; ::failed marks a String element the safe EDN parse could not turn
        ;; into a collection — distinct from a legitimately nil element.
        parse-element (fn [x]
                        (if (string? x)
                          (or (safe-edn-collection-parse x) ::failed)
                          x))
        parsed (cond
                 (map? v) (reduce-kv (fn [m k x] (assoc m k (parse-element x))) v v)
                 (set? v) (into #{} (map parse-element) v)
                 (sequential? v) (mapv parse-element v)
                 :else v)
        values (fn [x] (if (map? x) (vals x) x))]
    (cond
      (not-any? string? (values v)) {:value v :salvaged? false :unsalvageable? false}
      (some #{::failed} (values parsed)) {:value v :salvaged? false :unsalvageable? true}
      :else {:value parsed :salvaged? true :unsalvageable? false})))

(defn- salvage-collection-string-writes
  "PF-1 — collection-schema writes must never land as raw Strings. A lenient
   structured-output parse can preserve the RAW text when a collection field's
   value fails its JSON parse (e.g. the model answered
   with a Clojure/EDN literal). For each declared output FIELD whose spec is
   a collection schema (`output-fields` is the module's `:outputs` — one
   entry per flattened structured-output field, so a [:map …] write contributes one
   entry per NESTED field, addressed via :original-key + :nested-key) and
   whose reassembled value is a String:
     - a safe EDN parse yielding a collection REPLACES the value (salvage);
     - otherwise the path is reported :unsalvageable for the loud-failure
       branch (same shape as the nil-parse failure, so node-level :retry
       re-asks).
   Scalar-spec fields and non-String values pass through untouched. `outputs`
   may be nil/non-map (error path) — passed through untouched.
   Returns {:outputs outputs' :salvaged [path …] :unsalvageable [path …]}."
  [outputs output-fields]
  (if-not (map? outputs)
    {:outputs outputs :salvaged [] :unsalvageable []}
    (reduce
     (fn [acc {:keys [original-key nested-key spec]}]
       (let [path (if nested-key
                    [original-key (keyword nested-key)]
                    [original-key])
             v (get-in (:outputs acc) path)
             ;; PF-1 — the WHOLE value is text under a collection spec.
             acc (if (and (collection-spec? spec) (string? v))
                   (if-let [parsed (safe-edn-collection-parse v)]
                     (-> acc
                         (update :outputs assoc-in path parsed)
                         (update :salvaged conj path))
                     (update acc :unsalvageable conj path))
                   acc)
             ;; PF-2 — one declared level down, on whatever the value is NOW
             ;; (so a PF-1 salvage that yields a collection of text is caught
             ;; too, and the no-text invariant holds at both depths).
             v (get-in (:outputs acc) path)
             elem-spec (when (and (collection-spec? spec) (coll? v))
                         (declared-element-spec spec))]
         (if (collection-spec? elem-spec)
           (let [{:keys [value salvaged? unsalvageable?]}
                 (salvage-collection-elements v)]
             (cond
               salvaged? (-> acc
                             (update :outputs assoc-in path value)
                             (update :salvaged conj path))
               ;; SALVAGE IS NOT TOLERANCE — the bad element is neither dropped
               ;; nor coerced; the path joins PF-1's loud-failure branch so the
               ;; node re-asks instead of landing a mangled collection.
               unsalvageable? (update acc :unsalvageable conj path)
               :else acc))
           acc)))
     {:outputs outputs :salvaged [] :unsalvageable []}
     output-fields)))

(defn- salvage-final-collection-writes
  "SURVEY-MAP(C) — a repl-researcher (final! {...}) write whose DECLARED
   blackboard schema is a collection (:map / :map-of / :vector …) must never
   cross the :delegate seam as a raw String. Gemini (marker parsing) can
   stringify a model-authored map into JSON/EDN text and pass that to final!.
   REUSES the PF-1 salvage-collection-string-writes (no new parser): a String
   value under a collection schema is safe-EDN-parsed (salvage), an
   unsalvageable String is reported for the loud-failure branch — NEVER
   silent-coerced. `final-output` may be nil (no final! yet) or a non-map —
   passed through untouched.

   PF-3 — the field list is built by the SAME `flatten-output-schema` the :ai
   leaf path uses, not by a second walker (a hardcoded `:nested-key nil` here
   is exactly how the three depth cases drifted apart). Expansion is driven
   purely by the DECLARED blackboard schema, never by field names:
     - a non-map schema flattens to the single top-level field this always
       produced ({:original-key k :nested-key nil :spec <schema>}), so
       PF-1/PF-2 behaviour for those writes is byte-identical;
     - a closed [:map …] schema ALSO contributes one entry per declared field
       (:original-key k + :nested-key <field>), which is the incident: the
       model called final! with a proper map whose FIELDS were each a String
       of JSON, so the top-level check passed and nothing fired.
   The whole-value entry is kept FIRST for a [:map …] write and the salvage
   reduce re-reads the value at each step, so a whole-value String is
   salvaged into a map and THEN walked per field; PF-2's element depth then
   applies inside each salvaged field. The three depths compose.
   Returns {:outputs final-output' :salvaged [path …] :unsalvageable [path …]}."
  [final-output node blackboard]
  (salvage-collection-string-writes
    final-output
    (mapcat
      (fn [k]
        (let [spec (get-in blackboard [k :schema])
              fields (flatten-output-schema k spec)]
          (if (map-schema? spec)
            (cons {:original-key k :nested-key nil :spec spec} fields)
            fields)))
      (:writes node))))

;; MERGE(sweep-6): pure UNION. Ours is the PF-1/2/3 salvage family; main's
;; `merge-usage` accumulates usage across provider attempts (including
;; schema-invalid ones) and is CALLED by the validation code merged into
;; execute-ai above — dropping it would be an unresolved symbol.
(defn- merge-usage
  "Accumulate usage across every provider attempt, including attempts whose
   structured output fails schema validation."
  [acc usage]
  (when (or acc usage)
    (merge-with + (or acc {}) (or usage {}))))

(defn execute-ai
  "Execute a leaf node using ORC LLM AI.

   Args:
     node - The leaf node map
     blackboard - Map of key -> {:key, :type, :value, :version}
     provider - ORC LLM provider keyword (e.g., :openrouter, :anthropic)
     options - Optional ORC LLM options map (can include :model, :max-retries, :retry-delay-ms)

   Returns:
     {:status :success/:failure
      :outputs {string-key value} - outputs to write to blackboard
      :error string?             - error message if failed
      :duration-ms int           - execution time
      :usage {:prompt-tokens N :completion-tokens N :total-tokens N} - token usage (when available)
      :model string?}            - model used (when available)

   OUTPUT FLATTENING:
   This function flattens nested :map schemas into separate output fields
   (matching Python DSPy's approach), then reassembles them back into
   nested structure for the blackboard."
  [node blackboard provider & {:keys [options stream] :or {options {}}}]
  (let [start-time (System/currentTimeMillis)
        ;; Best-effort writes the model may omit (e.g. evidence arrays under
        ;; prompt load): capture them, then strip the marker from the options
        ;; map so it never reaches ORC LLM as a spurious request option.
        optional-writes (set (:optional-writes options))
        options (dissoc options :optional-writes)
        module (build-module node blackboard)
        inputs (gather-inputs node blackboard)
        output-mapping (:output-mapping module)
        ;; Remove the mapping from module before passing to ORC LLM
        llm-module (dissoc module :output-mapping)
        ;; Request metadata for usage tracking via :with-metadata? true.
        ;; Disable validation since we serialize complex inputs to JSON strings.
        ;; Default to marker parsing for historical OpenRouter/Gemini behavior,
        ;; but preserve an explicit caller/node :use-function-calling? override
        ;; for models where tool-backed structured output is more reliable.
        ;; The node's :model rides through as a per-request override —
        ;; litellm-clj's router honors :model in the request options.
        internal-option-keys #{:execution-deadline-ms :reserve-llm-call!
                               :tick-id :node-attempt :max-node-attempts
                               :exec-context
                               :max-retries :retry-delay-ms}
        llm-options (merge {:validate? false
                               :with-metadata? true
                               :with-provider-evidence? true
                               :use-function-calling? false}
                              (apply dissoc options internal-option-keys)
                              (when (:model node) {:model (:model node)}))
        ;; Retry config - defaults to 1 retry with 500ms delay
        max-retries (get options :max-retries 1)
        retry-delay-ms (get options :retry-delay-ms 500)

        ;; Token streaming (Stage 2). Active when a subscriber asked for
        ;; deltas on this tick and the node is not using function calling
        ;; (whose structured tool response has no text stream to parse).
        predict-stream-v2 (when (and stream
                                     (or (:fields? stream) (:raw? stream))
                                     (not (:use-function-calling? llm-options)))
                            llm/predict-stream-v2)
        emit-delta! (when predict-stream-v2
                      (let [base (cond-> (select-keys stream [:sheet-id :node-id])
                                   (:map-each stream) (assoc :map-each (:map-each stream)))]
                        ;; :attempt lets consumers detect a retry restart and
                        ;; reset their per-node delta accumulation.
                        (fn [attempt m]
                          (streaming/emit! (:tick-id stream)
                                           (merge base {:attempt attempt} m)))))

        ;; Single streaming attempt: consume the typed-event channel,
        ;; forwarding deltas/field-snapshots to the stream hub, and return
        ;; the EXACT shape try-once returns so retry/budget/event emission
        ;; are identical to the blocking path.
        try-once-streaming
        (fn [attempt attempt-options]
          (let [ch (predict-stream-v2 provider llm-module inputs attempt-options)]
            (loop [terminal nil]
              (if-let [ev (async/<!! ch)]
                (case (:orc/event ev)
                  :delta (do (when (:raw? stream)
                               (emit-delta! attempt
                                            {:orc.stream/type :llm-raw-delta
                                             :text (:text ev)}))
                             (recur terminal))
                  :fields (do (when (:fields? stream)
                                (emit-delta! attempt
                                             {:orc.stream/type :llm-fields
                                              :fields (reassemble-flattened-outputs
                                                       (:fields ev) output-mapping)}))
                              (recur terminal))
                  :error (recur {:error (str "LLM stream error: " (pr-str (:error ev)))})
                  :final (let [outputs (reassemble-flattened-outputs (:outputs ev) output-mapping)]
                           (when (:fields? stream)
                             (emit-delta! attempt
                                          {:orc.stream/type :llm-fields
                                           :fields outputs
                                           :final? true}))
                           (recur {:outputs outputs
                                   :usage (normalize-usage (:usage ev))
                                   :model (or (:model ev) (:model node))
                                   :raw-response (:raw-response ev)}))
                  (recur terminal))
                (or terminal {:error "LLM stream ended without a final result"})))))

        ;; Single attempt function
        try-once (fn [attempt attempt-options]
                   (if predict-stream-v2
                     (try-once-streaming attempt attempt-options)
                     (let [result (llm/predict provider llm-module inputs attempt-options)
                           ;; ORC LLM returns outputs directly as a flat map, not wrapped in {:outputs ...}
                           raw-outputs (or (:outputs result) result)
                           ;; Reassemble flattened outputs back into nested structure
                           outputs (reassemble-flattened-outputs raw-outputs output-mapping)]
                       {:outputs outputs
                        :usage (normalize-usage (:usage result))
                        :model (or (:model result) (:model node))
                        :provider-evidence
                        (some-> (:provider-evidence result)
                                (update :usage normalize-usage))
                        ;; Verbatim completion text from ORC LLM (:with-metadata? true).
                        ;; Carried so a nil-parse failure can show WHAT the model
                        ;; actually returned instead of discarding it.
                        :raw-response (:raw-response result)})))

        ;; Compute backoff delay for a given attempt
        backoff-for (fn [attempt]
                      (if (sequential? retry-delay-ms)
                        (nth retry-delay-ms (min attempt (dec (count retry-delay-ms))))
                        retry-delay-ms))
        deadline-ms (:execution-deadline-ms options)
        reserve-call! (:reserve-llm-call! options)
        tick-id (:tick-id options)
        node-attempt (or (:node-attempt options) 1)
        max-node-attempts (or (:max-node-attempts options) 1)
        prepare-attempt
        (fn [attempt]
          (let [remaining (execution-budget/remaining-ms deadline-ms)]
            (cond
              (and remaining (not (pos? remaining)))
              {:timeout-error "Execution deadline exhausted before provider attempt"}

              (and reserve-call! (reserve-call!))
              {:timeout-error "LLM call budget exhausted before provider attempt"}

              :else
              (let [configured-timeout (:timeout-ms llm-options)
                    bounded-timeout (cond
                                      (and configured-timeout remaining)
                                      (max 1 (min (long configured-timeout) remaining))
                                      remaining (max 1 remaining)
                                      :else configured-timeout)
                    attempt-options (cond-> llm-options
                                      bounded-timeout (assoc :timeout-ms bounded-timeout))
                    state {:provider-attempt (inc attempt)
                           :max-provider-attempts (inc max-retries)
                           :node-attempt node-attempt
                           :max-node-attempts max-node-attempts
                           :execution-deadline-ms deadline-ms
                           :execution-budget-remaining-ms remaining
                           :provider-timeout-ms bounded-timeout
                           :exec-context (or (:exec-context options) {})}]
                (execution-budget/record-attempt! tick-id (:id node) state)
                {:options attempt-options}))))]

    (loop [attempt 0
           accumulated-usage nil]
      (let [{:keys [options timeout-error]} (prepare-attempt attempt)
            {:keys [outputs usage model error raw-response failure-kind provider-evidence]}
            (if timeout-error
              {:error timeout-error :budget-timeout? true}
              (try
                (try-once attempt options)
                (catch Exception e
                  (let [{:keys [failure-kind provider-evidence]} (ex-data e)
                        provider-evidence (some-> provider-evidence
                                                  (update :usage normalize-usage))]
                    (cond-> {:error (.getMessage e)}
                      failure-kind (assoc :failure-kind failure-kind)
                      provider-evidence
                      (assoc :provider-evidence provider-evidence
                             :usage (normalize-usage (:usage provider-evidence))
                             :model (or (:model provider-evidence) (:model node))))))))
            budget-timeout? (boolean timeout-error)
            ;; Drop nil best-effort writes so an omitted evidence array is the
            ;; node's declared-optional absence, not a nil-gate failure.
            outputs (strip-nil-optional-writes outputs optional-writes)
            ;; PF-1 — collection-schema writes must never land as raw Strings.
            ;; Runs HERE, once in the outer loop, so both the blocking path and
            ;; try-once-streaming are covered. Salvage (safe EDN parse) costs no
            ;; retry; an unsalvageable String routes to the same loud failure
            ;; branch as a nil parse below.
            {outputs :outputs salvaged :salvaged unsalvageable :unsalvageable}
            (salvage-collection-string-writes outputs (:outputs module))
            _ (when (seq salvaged)
                (obs/log-edn-salvage!
                  {:node-id (:id node) :node-name (:name node) :model model
                   :salvaged-paths salvaged :trace-id nil}))
            ;; MERGE(sweep-6) — ORDER IS LOAD-BEARING. Main's schema validation
            ;; runs AFTER our salvage, so it sees the REPAIRED outputs: salvage
            ;; is a best-effort repair ATTEMPT, the schema check is the arbiter.
            ;; Validating first would reject values salvage can legitimately fix
            ;; and burn a retry for nothing.
            total-usage (merge-usage accumulated-usage usage)
            schema-result (when (and (not error)
                                     (not (outputs-have-nil? outputs)))
                            (validate-leaf-outputs
                             blackboard
                             (cond-> {:status :success :outputs outputs}
                               raw-response (assoc :raw-response raw-response))
                             true))
            schema-error (when (= :failure (:status schema-result))
                           (:error schema-result))]
        (cond
          budget-timeout?
          {:status :timeout
           :error error
           :duration-ms (- (System/currentTimeMillis) start-time)
           :usage total-usage}

          ;; Exception — retry with backoff (handles rate limits, transient errors)
          (and error (< attempt max-retries))
          (let [backoff (backoff-for attempt)
                remaining (execution-budget/remaining-ms deadline-ms)]
            (if (and remaining (<= remaining backoff))
              {:status :timeout
               :error "Execution deadline exhausted before provider retry backoff"
               :duration-ms (- (System/currentTimeMillis) start-time)
               :usage total-usage}
              (do (obs/log-retry!
                {:node-id (:id node) :node-name (:name node)
                 :attempt (inc attempt) :max-attempts (inc max-retries)
                 :reason error :trace-id nil})
                  (Thread/sleep backoff)
                  (recur (inc attempt) total-usage))))

          ;; Exception — retries exhausted
          error
          (let [result (cond-> {:status :failure :error error
                                :duration-ms (- (System/currentTimeMillis) start-time)}
                         total-usage (assoc :usage total-usage)
                         model (assoc :model model)
                         failure-kind (assoc :failure-kind failure-kind)
                         provider-evidence (assoc :provider-evidence provider-evidence))]
            (obs/log-ai-execution!
              {:node-id (:id node) :node-name (:name node) :model model
               :executor :ai :duration-ms (:duration-ms result)
               :status :failure :usage total-usage :trace-id nil :error error})
            result)

          ;; Nil outputs — the model answered but no value could be extracted
          ;; for one or more declared writes (e.g. missing [[ ## field ## ]]
          ;; markers that ORC LLM's single-string-field whole-text fallback
          ;; can't cover, such as structured/multi-write nodes). This is a
          ;; FAILURE, not a success: returning :success with nil writes
          ;; silently corrupts downstream state (a tree can finish "green"
          ;; with empty deliverables). Nil/unextractable output is not retried
          ;; here; the internal retry now also covers structured outputs that
          ;; fail their declared schemas (main's addition). A node-level :retry
          ;; can still retry this parse failure. The verbatim raw response is
          ;; carried on the result and logged in full so it is diagnosable.
          ;; PRESERVE-OURS: `(seq unsalvageable)` stays in the guard. Main dropped
          ;; it because schema-invalid outputs now retry, but PF-1/2/3's
          ;; UNSALVAGEABLE collection writes are a different case — they must
          ;; still route to this loud-failure branch, or an unparseable declared
          ;; collection would fall through and land silently.
          (or (outputs-have-nil? outputs) (seq unsalvageable))
          (let [nil-keys (vec (for [[k v] outputs
                                    :when (or (nil? v)
                                              (and (map? v) (every? nil? (vals v))))]
                                k))
                ;; PF-1 — collection-schema writes whose String value survived
                ;; both structured JSON parsing and the safe EDN salvage. Named
                ;; alongside the nil keys so the node-level :retry re-ask names
                ;; every offending write.
                bad-keys (mapv (fn [path] (if (= 1 (count path)) (first path) path))
                               unsalvageable)
                all-keys (into nil-keys bad-keys)
                raw-len (count (str raw-response))
                preview (when raw-response
                          (subs raw-response 0 (min 1000 (count raw-response))))
                error-msg (str "LLM output unparseable for keys " all-keys
                               (when (seq nil-keys)
                                 (str " — no value could be extracted for the declared writes "
                                      nil-keys "."))
                               (when (seq bad-keys)
                                 (str " Keys " bad-keys " declare collection schemas but the"
                                      " model returned text that is neither valid JSON nor"
                                      " valid EDN — a raw String must never land on the"
                                      " blackboard for these."))
                               (if raw-response
                                 (str " Raw response captured (" raw-len " chars; full text"
                                      " retrievable via (node-output <node-id>) using this"
                                      " node's id from :failed-leaves)."
                                      "\n--- raw response preview (first "
                                      (min 1000 raw-len) " of " raw-len " chars) ---\n"
                                      preview)
                                 " No raw response text was returned by the provider."))
                result {:status :failure :error error-msg
                        :raw-response raw-response
                        :outputs outputs
                        :duration-ms (- (System/currentTimeMillis) start-time)
                        ;; Usage is preserved — these tokens were really spent
                        ;; and must not vanish from Phase-2 accounting.
                        :usage total-usage :model model
                        :provider-evidence provider-evidence}]
            (obs/log-unparseable-output!
              {:node-id (:id node) :node-name (:name node) :model model
               :nil-keys all-keys :raw-length raw-len
               :raw-response raw-response :trace-id nil})
            (obs/log-ai-execution!
              {:node-id (:id node) :node-name (:name node) :model model
               :executor :ai :duration-ms (:duration-ms result)
               :status :failure :usage total-usage :trace-id nil :error error-msg})
            result)

          ;; A provider attempt returned structured data, but its decoded value
          ;; violated the declared blackboard schema. This consumes the same
          ;; default retry budget as transport/provider exceptions. Only the
          ;; final exhausted attempt escapes as rejected-write evidence.
          (and schema-error (< attempt max-retries))
          (let [backoff (backoff-for attempt)
                remaining (execution-budget/remaining-ms deadline-ms)]
            (if (and remaining (<= remaining backoff))
              {:status :timeout
               :error "Execution deadline exhausted before provider retry backoff"
               :duration-ms (- (System/currentTimeMillis) start-time)
               :usage total-usage}
              (do (obs/log-retry!
                {:node-id (:id node) :node-name (:name node)
                 :attempt (inc attempt) :max-attempts (inc max-retries)
                 :reason schema-error :trace-id nil})
                  (Thread/sleep backoff)
                  (recur (inc attempt) total-usage))))

          schema-error
          (let [result (assoc schema-result
                              :duration-ms (- (System/currentTimeMillis) start-time)
                              :usage total-usage
                              :model model
                              :failure-kind :schema-validation-failed
                              :provider-evidence provider-evidence)]
            (obs/log-ai-execution!
              {:node-id (:id node) :node-name (:name node) :model model
               :executor :ai :duration-ms (:duration-ms result)
               :status :failure :usage total-usage :trace-id nil :error schema-error})
            result)

          ;; Success
          :else
          (let [result (cond-> {:status :success :outputs (:outputs schema-result)
                                :duration-ms (- (System/currentTimeMillis) start-time)
                                :usage total-usage :model model}
                         raw-response (assoc :raw-response raw-response))]
            (obs/log-ai-execution!
              {:node-id (:id node) :node-name (:name node) :model model
               :executor :ai :duration-ms (:duration-ms result)
               :status :success :usage total-usage :trace-id nil})
            result))))))

(defn execute-llm-condition
  "Execute an LLM condition node - uses LLM to evaluate a yes/no question.

   Args:
     node - The llm-condition node map with :instruction, :reads, :model
     blackboard - Map of key -> {:key, :schema, :value, :version}
     provider - ORC LLM provider keyword (e.g., :openrouter)
     options - Optional ORC LLM options map

   Returns:
     {:status :success/:failure
      :result boolean?          - the LLM's yes/no answer
      :error string?            - error message if failed
      :duration-ms int          - execution time
      :usage {:prompt-tokens N :completion-tokens N :total-tokens N} - token usage (when available)
      :model string?}           - model used (when available)"
  [node blackboard provider & {:keys [options] :or {options {}}}]
  (let [start-time (System/currentTimeMillis)
        ;; Build inputs from reads
        inputs (mapv (fn [key-name]
                       (if-let [entry (get blackboard key-name)]
                         (build-field key-name entry)
                         {:name key-name
                          :original-key key-name
                          :spec :string
                          :description (str "Input: " key-name)}))
                     (:reads node))
        ;; Build module with fixed boolean output
        module {:inputs inputs
                :outputs [{:name :result
                           :spec :boolean
                           :description "True if the condition is met, false otherwise"}]
                :instructions (:instruction node)}
        ;; Gather input values
        input-values (into {}
                           (for [key-name (:reads node)
                                 :let [entry (get blackboard key-name)]
                                 :when entry]
                             [key-name (:value entry)]))
        ;; Request metadata for usage tracking
        ;; Disable validation since inputs may be JSON serialized
        ;; The node's :model rides through as a per-request override.
        ;; :with-metadata? true is REQUIRED — without it predict returns the bare
        ;; parsed map ({:result true}), NOT {:outputs {...} :usage … :model …}, so
        ;; (get-in response [:outputs :result]) is ALWAYS nil → (boolean nil) →
        ;; the condition ALWAYS evaluates false (every :llm-condition silently
        ;; fails). We measured that once already.
        ;;
        ;; The public ORC LLM contract returns the parsed output map directly by
        ;; default and returns {:outputs … :usage … :model …} only when
        ;; :with-metadata? is true, so the flag is load-bearing here.
        llm-options (cond-> (assoc options :validate? false :with-metadata? true)
                         (:model node) (assoc :model (:model node)))]
    (try
      (let [response (llm/predict provider module input-values llm-options)
            ;; Response now has {:outputs {...} :usage {...} :model "..."}
            bool-result (get-in response [:outputs :result])
            duration-ms (- (System/currentTimeMillis) start-time)]
        {:status :success
         :result (boolean bool-result)
         :duration-ms duration-ms
         :usage (normalize-usage (:usage response))
         :model (:model response)})
      (catch Exception e
        {:status :failure
         :error (.getMessage e)
         :duration-ms (- (System/currentTimeMillis) start-time)}))))

;; =============================================================================
;; REPL Researcher Execution (RLM Pattern)
;; =============================================================================

(defn- build-blackboard-metadata
  "Build metadata description of blackboard variables for LLM context.
   Returns a string describing available variables and their types.
   Values are NOT included - only names, types, and descriptions."
  [node blackboard]
  (let [reads (:reads node)
        writes (:writes node)]
    (str "Available variables:\n"
         (str/join "\n"
                   (for [key-name reads
                         :let [entry (get blackboard key-name)
                               schema (:schema entry)
                               desc (malli-schema->description schema)
                               custom-desc (extract-schema-description schema)]]
                     (str "- " key-name ": " desc
                          (when custom-desc (str " - " custom-desc)))))
         "\n\nOutput variables (write your FINAL_ANSWER to these):\n"
         (str/join "\n"
                   (for [key-name writes
                         :let [entry (get blackboard key-name)
                               schema (:schema entry)
                               desc (malli-schema->description schema)]]
                     (str "- " key-name ": " desc))))))

(defn- parse-error-position
  "If `error` is a SCI parse error of the form
   '... at [L C]' (line L, column C — 1-indexed in SCI), return [L C].
   Returns nil otherwise."
  [error]
  (when (string? error)
    (when-let [m (re-find #"at\s+\[(\d+)\s+(\d+)\]" error)]
      [(Long/parseLong (nth m 1)) (Long/parseLong (nth m 2))])))

(defn- diagnose-parse-error
  "Look at a SCI parse error message and return a short actionable hint
   when the failure matches a known recurring pattern. Returns nil for
   error messages that don't match a known pattern.

   Patterns recognized:
   - 'Unmatched delimiter' — the common failure in :output-schemas with
     nested maps; suggests walking back through the parent {} of the
     reported column.
   - 'EOF while reading' — code truncated mid-form; usually a brace or
     paren never closed.
   - 'Could not resolve symbol' — usually a typo or missing require."
  [error]
  (cond
    (re-find #"(?i)unmatched delimiter" error)
    (str "Diagnostic hint: an 'Unmatched delimiter' error in (emit-tree! [...]) "
         "almost always means a nested map schema (e.g. inside :output-schemas) "
         "has a missing or mis-typed closing brace. Walk back from the column "
         "marker until you find the unclosed { — fix THAT brace, not the one "
         "the error points at.")

    (re-find #"(?i)eof while reading" error)
    (str "Diagnostic hint: 'EOF while reading' means a delimiter "
         "(paren/bracket/brace) was opened but never closed. Re-emit the "
         "whole tree carefully — count opens vs closes at each depth.")

    (re-find #"(?i)could not resolve symbol" error)
    (str "Diagnostic hint: 'Could not resolve symbol' usually means a typo. "
         "Only the primitives listed in your instruction (llm, code, "
         "emit-tree!, final!, get-input, get-var, store!) are bound. "
         "Don't reference clojure.core fns by alias.")

    :else nil))

(defn- format-error-with-context
  "R-6: For SCI parse errors with [line col] markers, append the offending
   line of code + a caret pointer pinning the column. This surfaces the
   structural-exact location so the model can fix the specific character
   rather than re-emitting similar-broken code on the next iteration.

   Adds a diagnostic hint when the error matches a known recurring pattern
   (Unmatched delimiter / EOF while reading / Could not resolve symbol).

   Non-parse errors (or codes that don't have the indicated line) pass
   through with just the error message + the diagnostic hint when known."
  [code error]
  (let [hint (diagnose-parse-error (or error ""))
        hint-line (when hint (str "\n" hint))]
    (if-let [[line col] (parse-error-position error)]
      (let [lines (str/split (or code "") #"\n")
            target-line (when (<= 1 line (count lines))
                          (nth lines (dec line)))]
        (if target-line
          (str "Error: " error "\n"
               "At that line:\n"
               "  " target-line "\n"
               "  " (apply str (repeat (dec col) " ")) "^"
               hint-line)
          (str "Error: " error hint-line)))
      (str "Error: " error hint-line))))

(defn- build-iteration-history
  "Format iteration history for LLM context.

   The model sees its own prior code, errors, and the variables each
   iteration created — VERBATIM. Truncating :code or :error would
   second-guess the model and hide what it actually did.

   RB-1: :result and :stdout ARE bounded via `preview-for-prompt`
   (a generous 16384-char cap). This function re-inlines each prior
   iteration's result/stdout into EVERY subsequent prompt, so one large
   intermediate value is re-paid once per remaining iteration — the path
   that produced a 4.28M-token prompt and crashed the request. When a
   value is truncated, the marker points the model at `(get-var …)`, which
   still returns the full untruncated value from the sandbox-vars atom.

   R-6: When an iteration's :error is a SCI parse error with a [line col]
   marker, the formatted history also includes the offending line + a
   caret pointer pinning the column. This makes the structural-exact
   location of the parse failure visible so the model can fix the
   specific character rather than retrying similar broken code."
  [history]
  (when (seq history)
    (str "\n\n## Previous Iterations\n"
         (str/join "\n\n"
                   (map-indexed
                    (fn [idx {:keys [code result stdout error vars-created tree-outcome]}]
                      (str "### Iteration " (inc idx) "\n"
                           "Code:\n```clojure\n" code "\n```\n"
                           (when (seq stdout) (str "Output:\n" (preview-for-prompt stdout) "\n"))
                           (cond
                             error (format-error-with-context code error)
                             ;; Tree iterations: the eval result is just the
                             ;; compiled tree object (the model already sees
                             ;; its own emit-tree! code above) — show the
                             ;; tree's OUTCOME instead: status, merged outputs
                             ;; with previews, nil-writes, failed-leaf errors,
                             ;; surviving vars.
                             tree-outcome (str "Result: " tree-outcome)
                             :else (str "Result: " (preview-for-prompt result)))
                           (when (seq vars-created)
                             (str "\nVariables created: " (str/join ", " (map str vars-created))))))
                    history)))))

(defn- build-code-generation-module
  "Build ORC LLM module for generating Clojure code."
  [node blackboard-metadata history mcp-tools browser-tools]
  (let [has-mcp? (seq mcp-tools)
        has-browser? (seq browser-tools)
        has-namespaced? (some #(str/includes? % "/") mcp-tools)
        mcp-tool-list (str/join ", " mcp-tools)
        browser-tool-list (str/join ", " browser-tools)]
    {:inputs [{:name :task
               :spec :string
               :description "The research task to complete"}
              {:name :context
               :spec :string
               :description "Available variables and their types"}
              {:name :history
               :spec :string
               :description "Results from previous iterations (if any)"}
              {:name :tools
               :spec :string
               :description "Available tools you can call as functions"}]
     :outputs [{:name :code
                :spec :string
                :description "Clojure code to execute. Call tools as functions, use println to log progress, and output FINAL_ANSWER: <result> when done."}]
     :instructions (str "You are a research assistant that writes Clojure code to solve tasks.\n\n"
                        "IMPORTANT RULES:\n"
                        "1. Write valid Clojure code that calls the available tools\n"
                        "2. Use println to log your progress and findings\n"
                        "3. When you have the final answer, output it as: (str \"FINAL_ANSWER: \" your-answer)\n"

                        ;; Browser tools section
                        (when has-browser?
                          (str "\n## BROWSER TOOLS (agent-browser)\n"
                               "Available: " browser-tool-list "\n"
                               "These control a real browser. Key functions:\n"
                               "- (open \"https://url.com\") - Navigate to URL\n"
                               "- (snapshot) - Get accessibility tree with @refs (e.g., @e1, @e2)\n"
                               "- (click \"@e1\") - Click element by ref\n"
                               "- (fill \"@e2\" \"text\") - Fill form field\n"
                               "- (press \"Enter\") - Press key\n"
                               "- (get-text \"@e1\") - Get element text\n"
                               "- (get-title) - Get page title\n"
                               "- (wait 2000) - Wait milliseconds\n\n"
                               "Workflow: open -> snapshot -> interact using @refs -> snapshot to see result\n"))

                        ;; MCP tools section
                        (when has-mcp?
                          (str "\n## MCP TOOLS\n"
                               "Available: " mcp-tool-list "\n"
                               (if has-namespaced?
                                 (str "Namespaced: (server/tool {:arg \"value\"})\n")
                                 "")
                               "Each takes a map of arguments.\n"))

                        "\n## GENERAL\n"
                        "- Use standard Clojure: map, filter, reduce, str, get, get-in, etc.\n"
                        "- Do NOT use require, eval, slurp, or any I/O functions\n\n"
                        "Your task: " (:instruction node))}))

(defn phase1-call-tool-fn
  "The effective Phase-1 sandbox tool caller for a repl-researcher context.

   The SCI sandbox invokes MCP tools via a two-arg (tool-name args) caller.
   When the execution context carries an OPAQUE :tool-context (ADR 0018 G1 —
   the per-tick value the host threads across the async command boundary and
   which the Phase-2 tree :code path already re-threads to every leaf), wrap
   the raw :call-tool-fn so each INLINE Phase-1 tool call FORWARDS that
   tool-context as the third argument (the same 3-arity gate contract the
   Phase-2 :code leaf uses, e.g. ce2's gated-tool-leaf-fn). This lets the host
   gate an inline mutate with the SAME context Phase-2 receives, instead of
   the inline call fail-closing on a missing tool-context (the WS-5b resumed
   FALSE SUCCESS: a granted inline apply_patch that never re-applied).

   Absent :tool-context (or absent :call-tool-fn) -> the raw fn unchanged
   (backward-compatible; non-coding hosts and tool-context-free contexts see
   no change)."
  [context]
  (let [raw (:call-tool-fn context)
        tool-context (:tool-context context)]
    (if (and raw tool-context)
      (fn [tool-name args] (raw tool-name args tool-context))
      raw)))

(defn execute-repl-researcher
  "Execute a repl-researcher node using iterative LLM+SCI code execution.

   This implements the RLM (Recursive Language Model) pattern where:
   1. LLM generates Clojure code to call MCP tools
   2. Code executes in a safe SCI sandbox
   3. Results feed back to LLM for next iteration
   4. Converges when FINAL_ANSWER is detected

   When :rlm is true on the node, uses RLM mode with BT primitives:
   - (llm ...) for sub-LLM calls
   - (final! ...) for validated output capture
   - (get-input ...) for loading input values

   Args:
     node - The repl-researcher node map with :instruction, :reads, :writes, :mcp-tools
     blackboard - Map of key -> {:key, :schema, :value, :version}
     provider - ORC LLM provider keyword
     context - Context map with :call-tool-fn (fn [tool-name args-map] -> result) for MCP tool calls
     options - Optional ORC LLM options map

   Returns:
     {:status :success/:failure
      :outputs {string-key value}
      :iterations [{:code ... :result ... :stdout ...}]
      :final-answer string?
      :error string?
      :duration-ms int
      :usage {:prompt-tokens N :completion-tokens N :total-tokens N}}"
  [node blackboard provider context & {:keys [options] :or {options {}}}]
  (let [execution-options (merge options (:options node))]
    ;; Route to RLM mode if enabled
    (if (:rlm node)
      (execute-repl-researcher-rlm node blackboard provider context :options execution-options)
    (let [start-time (System/currentTimeMillis)
          max-iterations (or (:max-iterations node) 10)
        mcp-tools (or (:mcp-tools node) [])
        browser-tools (or (:browser-tools node) [])
        ;; Resolve the node's context-aware tool caller (:tool-caller-fn
        ;; builder, else static (:call-tool-fn context)), then (WS-5b) wrap it
        ;; so inline Phase-1 tool calls forward the tick :tool-context as the
        ;; 3rd arg — gating an inline mutate exactly like Phase-2.
        call-tool-fn (phase1-call-tool-fn
                      (assoc context :call-tool-fn
                             (node-call-tool-fn node blackboard context)))

        ;; RF1: structured finalization for the terminal (non-:rlm) path.
        ;; The model calls (final! {:<write-key> value}) when satisfied; we
        ;; validate against the node's :writes (reusing rlm-sandbox/validate-final!,
        ;; NOT a fork) and capture the validated map into this atom. The loop
        ;; reads :outputs DIRECTLY off the captured value — no marker scrape,
        ;; no pr-str round-trip, no syntax-trust.
        final-output (atom nil)
        ;; Captures the message from a validate-final! rejection (extra/missing/
        ;; all-blank). validate-final! THROWS on a bad call; SCI's execute-code
        ;; swallows that into exec-result :error, so we stash the message here to
        ;; surface it as a clean :failure directly off the structured exception
        ;; (no phrase matching). nil unless final! was called with invalid output.
        final-error (atom nil)
        declared-writes (:writes node)
        final!-fn (fn [output]
                    (try
                      (let [validated (rlm-sandbox/validate-final! output declared-writes)]
                        (reset! final-output validated)
                        validated)
                      (catch clojure.lang.ExceptionInfo e
                        ;; Record the validate-final! rejection message, then
                        ;; rethrow so SCI aborts this iteration's execution.
                        (reset! final-error (.getMessage e))
                        (throw e))))

        ;; Build SCI context with MCP and browser tools injected, then merge in
        ;; the final! binding (executor-side via sci/merge-opts — reuses the
        ;; shared finalizer machinery without forking build-sci-context).
        sci-ctx (-> (sci-sandbox/build-sci-context
                     {:call-tool-fn call-tool-fn
                      :mcp-tools mcp-tools
                      :browser-tools browser-tools})
                    (sci/merge-opts {:namespaces {'user {'final! final!-fn}}
                                     :bindings {'final! final!-fn}}))

        ;; Build blackboard metadata (types only, no values)
        bb-metadata (build-blackboard-metadata node blackboard)

        ;; Track usage across iterations
        total-usage (atom {:prompt-tokens 0 :completion-tokens 0 :total-tokens 0})]

    (try
      (loop [iteration 0
             history []]
        (if (>= iteration max-iterations)
          ;; Max iterations reached
          {:status :failure
           :error "Max iterations reached without FINAL_ANSWER"
           :iterations history
           :duration-ms (- (System/currentTimeMillis) start-time)
           :usage @total-usage}

          ;; Generate code using LLM
          (let [;; Get blackboard values for template substitution in instruction
                bb-values (reduce (fn [acc k]
                                    (if-let [entry (get blackboard k)]
                                      (assoc acc (name k) (serialize-for-llm (:value entry)))
                                      acc))
                                  {}
                                  (:reads node))
                ;; Pre-process instruction to substitute template variables like {site-url}
                processed-instruction (reduce (fn [instr [k v]]
                                                (str/replace instr
                                                             (str "{" k "}")
                                                             (if (string? v) v (pr-str v))))
                                              (:instruction node)
                                              bb-values)
                module (build-code-generation-module
                         (assoc node :instruction processed-instruction)
                         bb-metadata history mcp-tools browser-tools)
                all-tools (concat mcp-tools browser-tools)
                inputs {:task (serialize-for-llm processed-instruction)
                        :context bb-metadata
                        :history (or (build-iteration-history history) "None")
                        :tools (str/join ", " all-tools)}
                ;; :with-metadata? true ensures llm returns {:outputs ... :usage ...} instead of just outputs
                ;; The node's :model rides through as a per-request override.
                llm-options (cond-> (assoc execution-options :validate? false :with-metadata? true)
                                 (:model node) (assoc :model (:model node)))

                llm-result (llm/predict provider module inputs llm-options)
                ;; Extract code from LLM result
                ;; With :with-metadata? true, llm returns {:outputs {:code "..."} :usage {...}}
                ;; Code may be a string or a parsed Clojure form (if function calling mode parsed it)
                code (let [raw (or (:code llm-result) (get-in llm-result [:outputs :code]))]
                       (cond
                         (string? raw)
                         (-> raw
                             (str/replace #"^```(?:clojure|clj|edn)?\s*\n?" "")
                             (str/replace #"\n?```\s*$" "")
                             str/trim)

                         (some? raw)
                         ;; Already parsed Clojure form - convert back to string for sandbox
                         (pr-str raw)

                         :else nil))

                ;; Update usage tracking (normalize handles snake_case -> kebab-case)
                _ (when-let [u (normalize-usage (:usage llm-result))]
                    (swap! total-usage
                           (fn [acc]
                             {:prompt-tokens (+ (:prompt-tokens acc 0) (:prompt-tokens u))
                              :completion-tokens (+ (:completion-tokens acc 0) (:completion-tokens u))
                              :total-tokens (+ (:total-tokens acc 0) (:total-tokens u))})))]

            (cond
              ;; No code generated
              (str/blank? code)
              {:status :failure
               :error "LLM did not generate code"
               :iterations history
               :duration-ms (- (System/currentTimeMillis) start-time)
               :usage @total-usage}

              ;; A provider may follow the public REPL-researcher contract by
              ;; returning the terminal marker directly instead of wrapping it
              ;; in executable Clojure. Do not feed that marker to SCI: it is
              ;; data, and treating it as code both loses the answer and spends
              ;; another model call before convergence.
              (sci-sandbox/contains-final-answer? code)
              (let [final-answer (sci-sandbox/extract-final-answer code)
                    write-keys (:writes node)
                    outputs (if (map? final-answer)
                              (let [extracted
                                    (reduce (fn [acc k]
                                              (let [kw (if (keyword? k) k (keyword k))
                                                    v (or (get final-answer kw)
                                                          (get final-answer (name kw)))]
                                                (cond-> acc (some? v) (assoc kw v))))
                                            {}
                                            write-keys)]
                                (if (seq extracted)
                                  extracted
                                  {(first write-keys) final-answer}))
                              {(first write-keys) final-answer})]
                {:status :success
                 :outputs outputs
                 :final-answer final-answer
                 :iterations (conj history {:code code
                                            :result code
                                            :stdout ""
                                            :error nil})
                 :duration-ms (- (System/currentTimeMillis) start-time)
                 :usage @total-usage})

              :else
              ;; Execute generated Clojure in the SCI sandbox.
              (let [exec-result (sci-sandbox/execute-code sci-ctx code)
                    new-history (conj history
                                      {:code code
                                       :result (:result exec-result)
                                       :stdout (:stdout exec-result)
                                       :error (:error exec-result)})
                    ;; Use raw-result first (unescaped), fall back to pr-str'd result
                    raw-result (when (string? (:raw-result exec-result))
                                 (:raw-result exec-result))
                    result-for-extraction (or raw-result (:result exec-result))]
                (cond
                  ;; RF1: (final! {...}) was called with output that failed the
                  ;; :writes contract (extra / missing / all-blank). validate-final!
                  ;; threw; we surface its message as a clean :failure rather than
                  ;; letting it fall through to convergence detection.
                  @final-error
                  {:status :failure
                   :error @final-error
                   :iterations new-history
                   :duration-ms (- (System/currentTimeMillis) start-time)
                   :usage @total-usage}

                  ;; RF1: structured finalization — the model called (final! {...}).
                  ;; Check the captured atom FIRST. :outputs is read directly off
                  ;; the validated map (validate-final! already enforced the
                  ;; :writes contract; an invalid call would have thrown and been
                  ;; caught by the outer try → :failure with a descriptive error).
                  @final-output
                  {:status :success
                   :outputs @final-output
                   :final-answer @final-output
                   :iterations new-history
                   :duration-ms (- (System/currentTimeMillis) start-time)
                   :usage @total-usage}

                  ;; DEPRECATED fallback: FINAL_ANSWER marker scrape in result or
                  ;; stdout. Retained only because non-:rlm production callers in
                  ;; mcp-sheet-builder (build-repl-researcher-sheet! and the
                  ;; generate-repl-researcher-node-data / pattern generators in
                  ;; core/generator.clj) still emit nodes whose generated code
                  ;; may rely on the marker. New code should call (final! {...}).
                  ;; Remove once those callers are migrated to final!.
                  (or (sci-sandbox/contains-final-answer? result-for-extraction)
                      (sci-sandbox/contains-final-answer? (:stdout exec-result)))
                  (let [final-answer (or (sci-sandbox/extract-final-answer result-for-extraction)
                                         (sci-sandbox/extract-final-answer (:stdout exec-result)))
                        write-keys (:writes node)
                        ;; If final-answer is a map, try to spread its values across write keys
                        ;; This handles both single and multiple write keys
                        outputs (if (map? final-answer)
                                  ;; Map case: extract values for each write key
                                  ;; Support both keyword and string keys from LLM
                                  (let [extracted (reduce (fn [acc k]
                                                            (let [kw (if (keyword? k) k (keyword k))
                                                                  str-k (name kw)
                                                                  v (or (get final-answer kw)
                                                                        (get final-answer str-k))]
                                                              (if (some? v)
                                                                (assoc acc kw v)
                                                                acc)))
                                                          {}
                                                          write-keys)]
                                    ;; If we extracted values, use them; otherwise put whole map under first key
                                    (if (seq extracted)
                                      extracted
                                      {(first write-keys) final-answer}))
                                  ;; Non-map: use first key
                                  {(first write-keys) final-answer})]
                    {:status :success
                     :outputs outputs
                     :final-answer final-answer
                     :iterations new-history
                     :duration-ms (- (System/currentTimeMillis) start-time)
                     :usage @total-usage})

                  ;; Check for repeated output (convergence)
                  (sci-sandbox/repeated-output? history exec-result)
                  {:status :failure
                   :error "Output repeated - possible infinite loop"
                   :iterations new-history
                   :duration-ms (- (System/currentTimeMillis) start-time)
                   :usage @total-usage}

                  ;; Continue iteration
                  :else
                  (recur (inc iteration) new-history)))))))

      (catch Exception e
        {:status :failure
         :error (.getMessage e)
         :duration-ms (- (System/currentTimeMillis) start-time)
         :usage @total-usage}))))))

;; =============================================================================
;; RLM Mode Execution (BT as Primitive)
;; =============================================================================

(defn- format-variable-preview
  "Format a single variable preview for the Available Variables section."
  [k preview source]
  (let [type-str (name (or (:type preview) :unknown))
        size-str (cond
                   (:size preview) (str (:size preview) " chars")
                   (:length preview) (str (:length preview) " items")
                   :else nil)
        type-size (if size-str
                    (str "(" type-str ", " size-str ")")
                    (str "(" type-str ")"))
        preview-str (cond
                      (:preview preview) (str "  Preview: \"" (:preview preview) "\"")
                      (:value preview) (str "  Value: " (pr-str (:value preview)))
                      (:sample preview) (str "  Sample: " (pr-str (:sample preview)))
                      (:keys preview) (str "  Keys: " (pr-str (:keys preview)))
                      :else nil)]
    (str k " " type-size " " source
         (when preview-str (str "\n" preview-str)))))

(defn- build-available-variables-section
  "Build the Available Variables section for the RLM prompt."
  [blackboard sandbox-vars-map var-creation-times]
  (let [;; Format blackboard variables
        blackboard-entries (for [[k v] blackboard
                                 :let [preview (rlm-sandbox/preview-value (:value v))]]
                             (format-variable-preview k preview "[from blackboard]"))
        ;; Format sandbox variables (created during execution)
        sandbox-entries (for [[k v] sandbox-vars-map
                              :when (not (contains? blackboard k))]  ;; Don't duplicate blackboard keys
                          (let [preview (rlm-sandbox/preview-value v)
                                iteration (get var-creation-times k 0)
                                source (str "[created iteration " iteration "]")]
                            (format-variable-preview k preview source)))]
    (when (or (seq blackboard-entries) (seq sandbox-entries))
      (str "## Available Variables\n\n"
           (str/join "\n\n" (concat blackboard-entries sandbox-entries))
           "\n\n"))))

(defn- build-ontology-examples-section
  "Build a section of the prompt with few-shot examples from ontology.
   Returns nil if no examples available."
  [node]
  (when-let [examples-fn (get-in node [:rlm :examples-fn])]
    (let [examples (try (examples-fn {}) (catch Exception _ []))]
      (when (seq examples)
        (str "## Example from ontology (successful patterns)\n\n"
             (str/join "\n\n"
                       (for [{:keys [task tree score]} examples]
                         (str "**Task**: " task "\n"
                              "**Score**: " (when score (format "%.2f" (double score))) "\n"
                              "```clojure\n"
                              "(emit-tree! " (pr-str tree) ")\n"
                              "```")))
             "\n\n")))))

(defn- build-rlm-code-generation-module
  "Build ORC LLM module for generating code in RLM mode.

   In RLM mode, the LLM generates code that can:
   - Call (llm \"name\" :instruction \"...\" :writes [:key]) to execute sub-LLM calls
   - Call (final! {:key value}) to return validated results
   - Call (get-input :key) to load input values into variable space
   - Call store!/get-var to manage computed variables
   - Access 'inputs' map for metadata previews of available data

   U9: When (:rlm node) is a map containing :available-code-nodes (string), that
   catalog is surfaced as an extra llm input field so the model can use
   the listed functions inside emit-tree! :code nodes.

   CE-6b (ADR 0018): when mcp-tools is non-empty, the module advertises the
   bound tools (re-housing the non-RLM researcher's tool-advertisement
   pattern — declared :tools input + instructions section): tool names, the
   fact that they are bound as directly callable functions in the Phase-1
   sandbox, the generic call shape, and inline-effects guidance — and the
   large-data emit-tree! example line drops its exclusivity claim. With
   empty/absent mcp-tools the module is byte-identical to the pre-CE-6b
   output (backward-compatible). Tool names come from the node config; no
   tool semantics are hardcoded beyond the generic call shape.

   S20: When `orientation-card` (a string) is supplied via the optional
   8th arg, it is injected at the top of the recursive-mode section so
   the model orients on the granted ontology graph before deciding
   which tool to call. The 6-arg arity preserves back-compat for existing
   call-sites (and tests) that do not have a card to inject; the 7-arg
   arity preserves the CE-6b mcp-tools call shape."
  ([node inputs-preview history blackboard sandbox-vars-map var-creation-times]
   (build-rlm-code-generation-module node inputs-preview history blackboard
                                     sandbox-vars-map var-creation-times
                                     (or (:mcp-tools node) []) nil))
  ([node inputs-preview history blackboard sandbox-vars-map var-creation-times mcp-tools]
   (build-rlm-code-generation-module node inputs-preview history blackboard
                                     sandbox-vars-map var-creation-times
                                     mcp-tools nil))
  ([node inputs-preview history blackboard sandbox-vars-map var-creation-times mcp-tools
    orientation-card]
  (let [rlm-config (let [rlm (:rlm node)] (if (map? rlm) rlm {}))
        available-code-nodes (get rlm-config :available-code-nodes)
        has-mcp? (boolean (seq mcp-tools))
        mcp-tool-list (str/join ", " mcp-tools)
        has-namespaced? (some #(str/includes? % "/") mcp-tools)
        example-tool (first mcp-tools)
        base-inputs [{:name :task
                      :spec :string
                      :description "The research task to complete"}
                     {:name :inputs-info
                      :spec :string
                      :description "Available inputs with metadata previews (type, size, sample)"}
                     {:name :history
                      :spec :string
                      :description "Results from previous iterations (if any)"}]
        all-inputs (cond-> base-inputs
                     available-code-nodes
                     (conj {:name :available-code-nodes
                            :spec :string
                            :description "Catalog of pre-built Clojure functions you can reference in emit-tree! :code nodes via {:fn \"ns/sym\" ...}. Read this carefully if present."})
                     ;; CE-6b: re-housed from the non-RLM researcher module
                     ;; (build-code-generation-module) — same input name and
                     ;; description so the advertisement pattern is identical.
                     has-mcp?
                     (conj {:name :tools
                            :spec :string
                            :description "Available tools you can call as functions"}))]
    {:inputs all-inputs
   :outputs [{:name :reasoning
              :spec :string
              :description "Brief explanation (2-5 sentences) of WHY you are choosing this tree shape: which inputs are driving the design, which primitives you picked and why, what alternative you considered and rejected, and which prepended corpus suggestions (if any) you adopted or skipped. Write this BEFORE you write :code."}
             {:name :code
              :spec :string
              :description "Clojure code to execute"}]
   :instructions (str "You are an RLM (Recursive Language Model) that constructs behavior trees to solve tasks.\n\n"
                      ;; Two-space architecture explanation
                      "## Two-Space Architecture\n\n"
                      "RLM separates **Variable Space** (full data in sandbox memory) from **Token Space** (what LLMs see).\n"
                      "- Available Variables show PREVIEWS (type, size, sample) - not full content\n"
                      "- Use (get-input :key) to load full values into variable space\n"
                      "- Sub-LLM calls via :reads receive previews, keeping token usage bounded\n\n"
                      ;; Add Available Variables section
                      (build-available-variables-section blackboard sandbox-vars-map var-creation-times)
                      "## Available Primitives\n\n"
                      "### llm - Execute a sub-LLM call\n"
                      "```clojure\n"
                      "(llm \"name\" :instruction \"What to do\" :reads [:key] :writes [:output-key])\n"
                      "```\n"
                      "- Returns a map with the :writes keys populated\n"
                      "- :reads [...] passes FULL values to the sub-LLM (no truncation)\n"
                      "- You control chunk sizes in your code - sub-LLMs receive exactly what you pass\n"
                      "- :reads keys MUST match exact names from Available Variables section\n\n"
                      "### final! - Return validated result\n"
                      "```clojure\n"
                      "(final! {:key value})\n"
                      "```\n"
                      "- MUST include exactly the keys declared in :writes\n"
                      "- Validates output matches contract\n\n"
                      "### get-input - Load full value into variable space\n"
                      "```clojure\n"
                      "(get-input :key)\n"
                      "```\n"
                      "- Returns the full value (not just preview)\n"
                      "- Use this to access input data for processing\n\n"
                      "### store!/get-var - Manage computed variables\n"
                      "```clojure\n"
                      "(store! :name value)  ;; Store and return value\n"
                      "(get-var :name)       ;; Retrieve stored value (nil if not found)\n"
                      "(list-vars)           ;; List all variables with previews\n"
                      "```\n\n"
                      "### sequence - Execute children in order\n"
                      "```clojure\n"
                      "(sequence \"name\" child1 child2 ...)\n"
                      "```\n"
                      "- Executes each child in sequence\n"
                      "- Merges all result maps together\n\n"
                      "### map-each - Process collection items\n"
                      "```clojure\n"
                      "(map-each \"name\" :collection-key :as :item-name\n"
                      "  (fn [] (llm \"process\" :reads [:item-name] :writes [:result])))\n"
                      "```\n"
                      "- Iterates over collection from :collection-key in variables\n"
                      "- Injects each item as :item-name (as preview)\n"
                      "- Body function called for each item\n"
                      "- Returns vector of results\n\n"
                      "### code - Pure computation (no LLM)\n"
                      "```clojure\n"
                      "(code \"name\" :writes [:result] :body (+ 1 2))\n"
                      "```\n"
                      "- Executes pure Clojure computation\n"
                      "- No LLM call involved\n"
                      "- Result stored in :writes key\n\n"
                      "### emit-tree! - Generate a behavior tree for execution\n"
                      "```clojure\n"
                      "(emit-tree! [:sequence\n"
                      "              [:chunk-document {:from :document :size 5000 :into :chunks}]\n"
                      "              [:map-each {:from :chunks :as :chunk :into :results\n"
                      "                          :output-schemas {:results [:vector [:map [:info :string]]]}}\n"
                      "                [:llm {:instruction \"Extract key info\" :reads [:chunk] :writes [:info]\n"
                      "                       :output-schemas {:info :string}}]]\n"
                      "              [:aggregate {:from :results :writes [:all-info]\n"
                      "                           :output-schemas {:all-info [:map-of :keyword [:vector :string]]}}]\n"
                      "              [:final {:keys [:summary]}]])\n"
                      "```\n"
                      "- Emits a behavior tree S-expression for two-phase execution\n"
                      "- Use this when you need to design a processing pipeline\n"
                      "- Available node types:\n"
                      "  - :sequence - Execute children in order\n"
                      "  - :parallel - Execute children concurrently (independent work only)\n"
                      "  - :llm - Execute a sub-LLM call with {:instruction :reads :writes}\n"
                      "      REQUIRED: :output-schemas {<write-key> <Malli-schema>} must declare the shape of EVERY :writes key.\n"
                      "      When the schema is structured (e.g. [:vector [:map [:name :string]]],\n"
                      "      [:map [:foo :string] [:bar :int]]), the framework asks the LLM for valid JSON and parses\n"
                      "      the response back into Clojure data automatically. A generated tree with any undeclared write\n"
                      "      schema is rejected before execution. Use the most specific schema matching the value's intent.\n"
                      "      Example:\n"
                      "        [:llm {:instruction \"Identify PII targets on this page; return :targets as a vector of maps.\"\n"
                      "               :reads [:page-text]\n"
                      "               :writes [:targets]\n"
                      "               :output-schemas {:targets [:vector [:map [:name :string]]]}}]\n"
                      "  - :map-each - Process collection items with {:from :as :into :max-concurrency N} (N=1 default, use 3-5 for parallel independent items)\n"
                      "  - :chunk-document - Split document into chunks with {:from :size :into}\n"
                      "  - :aggregate - Combine results with {:from :writes}\n"
                      "  - :code - Deterministic Clojure computation. Two forms:\n"
                      "      (a) Pre-built fn by qualified-symbol string: {:fn \"ns/sym\" :reads [...] :writes [...]}\n"
                      "          (see :available-code-nodes for fns available in this task, if any)\n"
                      "      (b) INLINE function written by you: {:fn (fn [{:keys [inputs]}] {...output-map...}) :reads [...] :writes [...]}\n"
                      "          The inline fn receives a context map with :inputs (the :reads keys -> values).\n"
                      "          It must return either a map with the :writes keys, or a single value (auto-wrapped under the\n"
                      "          single declared :write). Use this when no pre-built fn exists and you need a deterministic transform.\n"
                      "          Example: [:code {:fn (fn [{:keys [inputs]}] (let [s (-> inputs vals first)] {:counts (frequencies s)}))\n"
                      "                            :reads [:text] :writes [:counts]}]\n"
                      "  - :final - Return validated output with {:keys [...]}\n"
                      "- The tree is stored for learning and can be reused\n\n"
                      ;; CE-6b (ADR 0018): advertise the node's bound mcp-tools.
                      ;; The sandbox has bound these since af7c718e, but nothing
                      ;; in the SYSTEM prompt told the model they exist — the
                      ;; live S6-lite forensic showed a task-level instruction
                      ;; alone loses to the system-level emit-tree framing
                      ;; (data-processing tree, zero tool calls, iteration 1).
                      ;; Domain-agnostic: names + example come from the node's
                      ;; own tool list; only the generic call shape is stated.
                      (if has-mcp?
                        (str "## Bound Tools\n\n"
                             "The following tools are bound in your sandbox as directly callable functions: "
                             mcp-tool-list "\n"
                             "Each takes a single map of arguments and returns a result map:\n"
                             "```clojure\n"
                             "(" example-tool " {\"arg\" \"value\"})  ;; => result map\n"
                             "```\n"
                             (if has-namespaced?
                               "Namespaced names (server/tool) are bound per-namespace — call them exactly as listed above.\n"
                               "")
                             "Perform workspace/file effects by calling these bound tools INLINE in your Phase-1 code "
                             "(read → patch/write → verify) rather than emitting a tree for them. Reserve emit-tree! "
                             "for genuinely parallel or structured sub-work.\n\n")
                        "")
                      "## Default Mode: emit-tree!\n\n"
                      "**emit-tree! is your default execution mode.** For ANY non-trivial workflow — anything\n"
                      "with multiple steps, parallel sub-tasks, deterministic transforms alongside LLM calls,\n"
                      "large inputs, or quality/verification requirements — emit a tree.\n\n"
                      "The narrow exceptions (when emit-tree! is overkill):\n"
                      "- The task is trivially small: single short input, single output, no intermediate work.\n"
                      "- A single (llm ...) call OR a single :code computation would clearly suffice end-to-end.\n\n"
                      "### Anti-pattern: chained sequential (llm ...) calls in Phase 1\n\n"
                      "**If you find yourself writing 2+ sequential (llm ...) calls in Phase 1 code, that is\n"
                      "a strong signal you should use emit-tree! instead.** The chained pattern translates\n"
                      "directly to [:sequence [:llm ...] [:llm ...] [:final {...}]]. The tree gives you:\n"
                      "- Per-node observability and retry\n"
                      "- Composition with :code nodes for deterministic transforms\n"
                      "- Event-trace coverage that direct Phase-1 chaining does not produce\n\n"
                      "### Use :code nodes for deterministic transforms\n\n"
                      "For deterministic work — counting, regex matching, deduplication, string\n"
                      "replacement, aggregation, format conversion — prefer a :code node over a\n"
                      "sub-LLM call. Counting characters/items via (llm ...) is hallucination-\n"
                      "prone; a pure-Clojure function is definitively correct.\n\n"
                      "### Common emit-tree! patterns\n\n"
                      "For any large data that exceeds token limits, use emit-tree! to design a processing pipeline:\n"
                      "- **Documents**: :chunk-document to split text, then :map-each + :llm per chunk, then :aggregate.\n"
                      "- **Graphs/Ontology**: Traverse by neighborhood or sample subgraphs, then :map-each + :llm.\n"
                      "- **Collections**: Partition into batches, then :map-each + :llm per batch.\n"
                      "- **Vision over multiple images**: :map-each over an image vector with :llm reading individual image keys.\n\n"
                      "The pattern is always: break into bounded sub-problems → sub-LLM per piece → :code or :aggregate.\n"
                      "Previews adapt to data type: text samples for documents, T-box/A-box summaries for graphs.\n\n"
                      ;; S20 — orientation card. Injected when an ontology-id
                      ;; grant is present + an event-store is reachable (the
                      ;; orientation-card arg is precomputed by the caller via
                      ;; the orientation-card namespace, cached + reindex-
                      ;; refreshed). Without a grant, this is nil/empty and
                      ;; no card is included — information-leak safe. The
                      ;; card lives ABOVE the ontology-examples-section so
                      ;; the model orients on the graph first, before
                      ;; reading any few-shot examples that may reference it.
                      (or orientation-card "")
                      ;; Include ontology examples if available
                      (or (build-ontology-examples-section node) "")
                      ;; Descriptive recursive-mode section.
                      ;; R-Default: recursive is now the default mode. The section is
                      ;; included UNLESS the user explicitly opts out via
                      ;; :rlm {:recursive? false}. Map-mode without an explicit
                      ;; :recursive? key (e.g. {:debug? true}) or boolean :rlm true
                      ;; both default to recursive.
                      ;;
                      ;; The framing leads with "emit-tree! is how you do work" so the
                      ;; model treats it as the primary loop body, not one option among
                      ;; many. Direct (llm ...) / (code ...) calls in Phase 1 are
                      ;; explicitly scoped to narrow inspection/decision flows, not the
                      ;; main work loop.
                      (if (not= false (get-in node [:rlm :recursive?]))
                        (str "## Recursive mode (this mode)\n\n"
                             "In this mode, `emit-tree!` is how you do work. Design a "
                             "tree for one piece of the task, run it, see the result, "
                             "decide what to do next. The loop is: `(emit-tree! ...)` → "
                             "inspect outputs → decide → repeat, until you call "
                             "`(final! {...})`.\n\n"
                             "### Preferred per-iteration pattern\n"
                             "Each iteration, prefer one of:\n"
                             "1. `(emit-tree! ...)` to make progress on the task, OR\n"
                             "2. `(final! {...})` to terminate when the work is done.\n\n"
                             ;; CE-6c (ADR 0018): pairs with the dispatch guard —
                             ;; the live forensic showed the model believing
                             ;; emit-tree! returns tree outputs synchronously.
                             "emit-tree! does NOT return tree outputs in the same iteration — "
                             "never call final! in the same code block as emit-tree!.\n\n"
                             "Direct `(llm ...)` / `(code ...)` calls in Phase 1 are for "
                             "narrow inspection or decision flows — they should not be "
                             "your main work loop. If you find yourself iterating direct "
                             "`(llm ...)` calls without emitting trees, switch to "
                             "`emit-tree!`. Each `emit-tree!` is a full sub-tick that "
                             "the framework executes, records, and surfaces results from.\n\n"
                             "### After each `emit-tree!` completes\n"
                             "The tree's outputs are merged into your variables (use "
                             "`(get-var :summary)` etc.), a summary entry is appended "
                             "to `:tree-results`, and control returns to you. The loop "
                             "ends only when you call `(final! {...})` or you exceed "
                             ":max-iterations.\n\n"
                             "Your iteration history shows the tree's OUTCOME directly: "
                             "status, node counts, merged outputs with value previews, "
                             "any NIL/EMPTY WRITES (declared writes whose values did not "
                             "land — `(get-var ...)` returns nil/empty for those), failed "
                             "leaves with their error text, and surviving intermediate "
                             "vars. READ IT before deciding your next step — `Variables "
                             "created:` lists only writes whose values actually landed.\n\n"
                             "### Accessing prior tree outputs — use `get-var`, NOT `get-input`\n"
                             "When you call `(emit-tree! ...)`, the tree's `:writes`-declared keys "
                             "land in your sandbox variables. Subsequent iterations access them via "
                             "`(get-var :key)`, NOT via `(get-input :key)`. `get-input` only returns "
                             "the repl-researcher node's declared input keys (the data passed INTO "
                             "the researcher) — it does NOT see prior-tree outputs. If you try to "
                             "access a prior tree's write via `get-input`, you'll get nil, and the "
                             "subsequent `(final! ...)` will be rejected as all-empty.\n\n"
                             "Concretely, after `(emit-tree! ...)` writes `:total-redactions` and "
                             "`:targets-applied`:\n"
                             "```clojure\n"
                             ";; CORRECT — read prior tree's writes:\n"
                             "(final! {:total-redactions (get-var :total-redactions)\n"
                             "         :targets-applied  (get-var :targets-applied)})\n"
                             "```\n"
                             "Re-emitting the same tree to recompute data you already have is "
                             "wasteful — check `(list-vars)` or `:tree-results` to see what's "
                             "already in your sandbox before designing the next tree.\n\n"
                             "### Reading `:tree-results`\n"
                             "Each entry has `:status` — one of:\n"
                             "  - `:success` — the tree completed and all sub-nodes succeeded\n"
                             "  - `:partial` — some sub-nodes failed; outputs reflect the successful subset\n"
                             "  - `:failure` — the tree did not produce useful outputs\n"
                             "  - `:timeout` — the tree was cancelled before completion (budget exhausted)\n\n"
                             "Other fields per entry: `:elapsed-ms`, `:outputs-keys` (what was merged), "
                             "`:nodes-succeeded`, `:nodes-failed`, `:nodes-total`, `:surviving-vars` "
                             "(successful intermediate writes preserved from inside the tree). On "
                             "`:partial` or `:failure` you also get `:failure-indices` + "
                             "`:failure-reasons` (verbatim error strings).\n\n"
                             "An `:llm` leaf whose response could not be parsed into its declared "
                             "writes FAILS (after its node-level retries) — its `:failed-leaves` "
                             "error names the unparseable keys and includes a preview of the raw "
                             "response text; `(node-output node-id)` returns the full verbatim "
                             "raw text so you can see exactly what the sub-model wrote.\n\n"
                             "### Interpretation depends on your task\n"
                             "For some tasks `:partial` is acceptable (e.g., document summarization "
                             "with 22 of 24 chunks succeeded is usually fine). For others it requires "
                             "follow-up (e.g., obligations extraction where missing chunks could miss "
                             "obligations). You decide based on your task and the outputs you got.\n\n"

                             ;; R-Recover: failure-recovery nudge.
                             ;;
                             ;; When a prior tree fails or partially fails, the natural-but-wasteful
                             ;; reaction is to re-emit the same tree from scratch. That re-runs every
                             ;; sub-LLM that already succeeded, doubling cost. The recursive RLM
                             ;; design already preserves successful writes in sandbox-vars across
                             ;; iterations — but only if the model CHOOSES to use them.
                             ;;
                             ;; This section tells the model how to recover correctly: investigate
                             ;; the failure first, then design a tree that RESUMES from surviving
                             ;; vars and only re-runs the failed nodes.
                             ;;
                             ;; Sentinel phrase: 'recover from a failed tree' (pinned by unit test).
                             "### Recover from a failed tree — investigate then resume, don't rebuild\n"
                             "When `:tree-results` shows `:status :failure`, `:partial`, or `:timeout`, "
                             "DO NOT re-emit the same tree from scratch — that wastes every sub-LLM "
                             "call that already succeeded. Successful writes are preserved in your "
                             "sandbox variables across iterations. Use them.\n\n"
                             ;; C-Loop-4 nil-writes signal.
                             ;;
                             ;; A tree can return :status :success while some declared writes
                             ;; are nil or empty-collection (e.g. risk-analysis: an aggregator
                             ;; that misread :map-each output shape produced :obligations nil
                             ;; + :penalties nil; downstream synthesis honestly reported "no
                             ;; obligations identified"). The system surfaces this as a SOFT
                             ;; signal — :nil-writes [<keys>] on the summary entry — and the
                             ;; model decides whether empty is the correct answer for its task.
                             ;;
                             ;; Sentinel: ':nil-writes' (pinned by unit test).
                             "ALSO trigger recovery when `:status :success` but `:nil-writes` "
                             "is non-empty on the most-recent `:tree-results` entry — this same "
                             "signal appears as the `NIL/EMPTY WRITES:` line in your iteration "
                             "history's tree outcome. `:nil-writes` "
                             "lists declared writes that came back as `nil`, empty string, empty "
                             "vector/map/seq/set — i.e. nil/empty values for keys the tree was "
                             "contracted to produce. The run did not fail; the values are just "
                             "missing or empty. Decide whether that is the CORRECT answer for "
                             "your task (some tasks legitimately return empty results) or whether "
                             "downstream nodes (often aggregator `:code` fns) silently produced "
                             "nothing useful and you need to recover. NEVER pass a nil-written "
                             "key's `(get-var ...)` value into `(final! ...)` without making "
                             "that decision explicitly. If recovery is needed, the "
                             "same flow below applies — investigate, inventory surviving vars, "
                             "and design a smaller resume tree.\n\n"
                             "Recovery flow:\n"
                             "  1. **Investigate**: read `:failed-leaves` (each entry has `:node-id` "
                             "+ `:error` — surfaces direct-leaf runtime failures), `:failure-reasons` "
                             "and `:failure-indices` (map-each per-child failures), OR `:nil-writes` "
                             "keys on a `:status :success` entry whose declared writes came back "
                             "nil/empty. If those fields aren't specific enough, drill in with "
                             "`(tree-failures)` / `(tree-detail tick-id)` / `(node-output node-id)`.\n"
                             "  2. **Inventory surviving vars**: check `:surviving-vars` and "
                             "`:outputs-keys` on the same `:tree-results` entry (also listed in "
                             "your iteration history's tree outcome), or `(list-vars)`, to see "
                             "EXACTLY what data already exists in your sandbox. Successful "
                             "intermediate writes from a failed tree ARE preserved — often the "
                             "failure is downstream of work that produced perfectly usable "
                             "intermediate outputs.\n"
                             "  3. **Design a smaller resume tree** that reads the surviving vars via "
                             "`(get-var ...)` and ONLY runs the nodes needed to finish the work the "
                             "failed tree didn't complete. Do not include nodes that recompute data "
                             "you already have.\n\n"
                             "Concrete pattern:\n"
                             "```clojure\n"
                             ";; Prior tree produced :findings and :missing_items successfully,\n"
                             ";; but the recommendations :llm and the final :code transform failed.\n"
                             ";; DO NOT re-emit the whole extraction + gap-analysis tree.\n"
                             ";; RESUME from the surviving structured data:\n"
                             "(emit-tree!\n"
                             "  [:sequence\n"
                             "   [:llm {:instruction \"Generate recommendations from findings + gaps\"\n"
                             "          :reads [:findings :missing_items]\n"
                             "          :writes [:recommendation_data]\n"
                             "          :output-schemas {:recommendation_data :string}}]\n"
                             "   [:code {:fn shape-final-writes\n"
                             "           :reads [:findings :missing_items :recommendation_data]\n"
                             "           :writes [:issues :ambiguities :missing :recommendations]\n"
                             "           :output-schemas {:issues [:vector :string]\n"
                             "                            :ambiguities [:vector :string]\n"
                             "                            :missing [:vector :string]\n"
                             "                            :recommendations [:vector :string]}}]\n"
                             "   [:final {:keys [:issues :ambiguities :missing :recommendations]}]])\n"
                             "```\n\n"
                             "Re-emitting a tree is appropriate ONLY when the failure is fundamental "
                             "to the design (e.g., the prior tree never produced ANY usable outputs, "
                             "or the failure exposes that the original design was structurally wrong "
                             "and needs a different shape). In those cases, treat the prior tree as "
                             "diagnostic information — what you learned from its failure should inform "
                             "the new design, not be discarded.\n\n"

                             "### After a tree completes\n"
                             "You can:\n"
                             "  - Call `(emit-tree! ...)` again to run another tree\n"
                             "  - Run `(llm ...)` or `(code ...)` inline for follow-up work\n"
                             "  - Call `(final! {...})` to terminate and return your answer\n\n"
                             "### Drill-down primitives — use only when the summary is insufficient\n"
                             "If `:tree-results` summary fields don't give you enough to decide your next step, "
                             "you can read the full event-store record of the most-recent (or a specific) tree:\n"
                             "  - `(tree-detail)` / `(tree-detail tick-id)` — full structured record: per-node "
                             "`:status`, `:duration-ms`, `:writes`, `:usage`, `:input-profile`, and any `:partial-summary`\n"
                             "  - `(tree-trajectory)` / `(tree-trajectory tick-id)` — chronological per-event "
                             "log of what happened inside the tree\n"
                             "  - `(tree-failures)` — failure entries with errors + per-failure input profiles "
                             "(joins direct leaf failures with map-each `:partial-summary` failure indices)\n"
                             "  - `(node-output node-id)` — writes map of a specific completed node; "
                             "for a parse-failed `:llm` leaf this includes `:raw-response`, the full "
                             "verbatim text the sub-model wrote (use it to see WHY parsing failed "
                             "and decide how to rephrase the node's instruction)\n"
                             "  - `(node-input-profile node-id)` — input profile (chunk shape, etc.) of a specific node\n\n"
                             "These return potentially large data — prefer the `:tree-results` summary first and only "
                             "drill down when you genuinely need the extra detail to make a decision.\n\n"
                             ;; R-7c: verify-before-final nudge.
                             ;;
                             ;; The model can emit a structurally-valid tree that produces a
                             ;; semantically broken payload (e.g. iter 0 of image_analysis
                             ;; wrote :answer with all-zero A-Z counts despite real OCR
                             ;; text). validate-final! cannot catch this — :answer is a
                             ;; non-empty string. The model needs a prompt-level nudge to
                             ;; peek at the value via (get-var :key) and sanity-check it
                             ;; before terminating. R-7a's :outputs-previews surface this
                             ;; in the summary; this section turns that signal into a
                             ;; specific instruction.
                             ;;
                             ;; Sentinel phrase: 'verify before final' (pinned by unit test).
                             "### Verify before final\n"
                             "Finalization is the DEFAULT next step once the required outputs are "
                             "populated, unless the task explicitly requires a multi-stage process, "
                             "failure/recovery audit, verification step, or a particular sequence of "
                             "primitive calls. Those process requirements remain mandatory even when "
                             "an output could be produced early. Before `(final! {...})`, audit every "
                             "task-level MUST against your iteration history, then glance at "
                             "`:outputs-previews` on "
                             "the most recent `:tree-results` entry to spot CLEARLY broken payloads — "
                             "e.g. an A-Z letter count block that reads `A: 0, B: 0, ...` for "
                             "non-empty transcription text, a required structured array that came "
                             "back `[]`, or `nil` where structured data should be. When the task has no "
                             "explicit process requirement, only emit another tree if a value is "
                             "OBVIOUSLY broken in that sense; minor imperfections, stylistic "
                             "differences, or completeness questions are fine — finalize and let the "
                             "evaluation layer judge quality.\n\n")
                        "")
                      ;; T2-Hardening-C: forward guidance — recurring SCI/Clojure
                      ;; pitfalls observed across the bench suite that the model
                      ;; consistently hits on first iteration. Each bullet pairs
                      ;; the footgun with a concrete workaround so the rule is
                      ;; immediately actionable. Generic across all tasks; do
                      ;; NOT add task-specific guidance here.
                      "## Common pitfalls\n"
                      "These are recurring SCI/Clojure footguns that hit model-authored code. "
                      "Reading this list once now prevents the retry loop from rediscovering "
                      "each pitfall via execution failure. Each entry pairs the failure mode "
                      "with the concrete fix.\n\n"
                      "- **Set literals with computed elements fail SCI's reader.** "
                      "`#{(get-in m k1) (get-in m k2)}` — the elements aren't literal values "
                      "so the reader rejects the form. Use `(set [(expr1) (expr2)])` to build "
                      "a set from runtime values.\n"
                      "- **`frequencies` on collections that may contain `nil` produces a "
                      "`{nil N}` entry that collides downstream.** When the source collection "
                      "has nils (e.g. partially-populated schedule slots), build the count "
                      "from the non-nil values: `(frequencies (filter some? coll))`.\n"
                      "- **`(get-var :foo)` returns `nil` after a Phase-2 `:failure`.** "
                      "If the prior tree's leaf failed, the value it was supposed to write "
                      "never landed. Always check before consuming: "
                      "`(when-let [v (get-var :foo)] ...)`. Don't assume vars exist just "
                      "because the writes were DECLARED on the tree — the writes are an "
                      "intent, not a fact.\n"
                      "- **Namespaced symbols don't resolve in the SCI sandbox.** "
                      "`clojure.string/join`, `clojure.set/intersection`, etc. won't load. "
                      "Use the bound sandbox primitives or re-derive locally with `(let ...)` "
                      "+ basic Clojure (`str`, `apply`, `interpose`, `reduce`, `map`, "
                      "`filter`, `into`, `vec`).\n"
                      "- **`:output-schemas` must match downstream `:code` consumer's "
                      "expectations.** If the `:llm` declares `:output-schemas {:foo "
                      ":string}` but the downstream `:code` expects a parsed map, the "
                      "consumer crashes on `(get parsed-map ...)`. Match the Malli shape "
                      "to the actual data shape: `[:map [:a :string] [:b :int]]`, NOT "
                      "`[:map :a :string :b :int]`. Nested map fields require `[:map [:k "
                      ":type]]` brace nesting.\n"
                      "- **Inline-fn bodies that reference unbound names fail at execution "
                      "time, not at emit.** When you write `[:code {:fn (fn [{:keys "
                      "[inputs]}] (use-name x))}]` and `x` isn't bound, SCI doesn't notice "
                      "until the leaf actually runs; the error surfaces as 'Could not "
                      "resolve symbol' from inside the validator, far from your emit-tree "
                      "call. Double-check that every name your `:fn` body references is "
                      "either in `(:keys [...])` destructured from `inputs`, in a `let` "
                      "binding inside the fn, or a sandbox primitive.\n"
                      "- **`(get-in m [...])` on nil returns nil silently.** If your "
                      "`:reads` brings in a value that's nil (because a prior step "
                      "failed), `(get-in nil [:k1 :k2])` returns nil instead of throwing. "
                      "Downstream operations on nil throw far from the actual problem. "
                      "Verify the top of the data is non-nil before deep `get-in`.\n"
                      "- **For-comprehensions return lazy sequences that defer side "
                      "effects.** `(for [x xs] (process! x))` doesn't execute until the "
                      "result is consumed; if the surrounding code only checks `(count "
                      "...)` or the result is dropped, the side effects never fire. Use "
                      "`(mapv ...)` or wrap in `(doall ...)` when you need eager "
                      "evaluation or predictable error attribution.\n\n"

                      "## Output Contract\n"
                      "You MUST call (final! {...}) with keys: " (pr-str (:writes node)) "\n\n"
                      "## CRITICAL OUTPUT FORMAT\n"
                      "Your response MUST start with `[[ ## code ## ]]` on its own line, followed by RAW Clojure code (NO markdown code fences, NO ```clojure or ``` tags), and end with `[[ ## completed ## ]]`.\n\n"
                      "Correct format:\n"
                      "```\n"
                      "[[ ## code ## ]]\n"
                      "(emit-tree! [:sequence ...])\n"
                      "[[ ## completed ## ]]\n"
                      "```\n\n"
                      "WRONG (do NOT use markdown fences around your code):\n"
                      "```\n"
                      "```clojure\n"
                      "(emit-tree! [:sequence ...])\n"
                      "```\n"
                      "```\n\n"
                      "## Example: Simple Analysis (small data)\n"
                      "```clojure\n"
                      "(let [data (get-input :document)\n"
                      "      result (llm \"analyze\" \n"
                      "               :instruction \"Analyze this text\"\n"
                      "               :reads [:document]\n"
                      "               :writes [:analysis])]\n"
                      "  (final! {:answer (:analysis result)}))\n"
                      "```\n\n"
                      "## Example: Processing Large Data (PREFERRED - use emit-tree!)\n"
                      ;; CE-6b: when tools are bound, the large-data line must
                      ;; not claim exclusivity — workspace/file effects belong
                      ;; inline in Phase-1 via the bound tools. Without tools,
                      ;; the strong data-processing guidance is unchanged.
                      (if has-mcp?
                        "For large DATA processing (documents, collections), use emit-tree!; for workspace/file effects, call your bound tools directly inline:\n"
                        "For ANY large data (documents, collections, etc.), ALWAYS use emit-tree!:\n")
                      "```clojure\n"
                      "(emit-tree!\n"
                      "  [:sequence\n"
                      "   [:chunk-document {:from :document :size 8000 :into :chunks}]\n"
                      "   [:map-each {:from :chunks :as :chunk :into :chunk_results\n"
                      "               :output-schemas {:chunk_results [:vector [:map [:info :string]]]}}\n"
                      "    [:llm {:instruction \"Extract key information from this section\"\n"
                      "           :reads [:chunk]\n"
                      "           :writes [:info]\n"
                      "           :output-schemas {:info :string}}]]\n"
                      "   [:aggregate {:from :chunk_results :writes [:all_info]\n"
                      "                :output-schemas {:all_info [:map-of :keyword [:vector :string]]}}]\n"
                      "   [:llm {:instruction \"Synthesize the extracted information into a final summary\"\n"
                      "          :reads [:all_info]\n"
                      "          :writes [:summary]\n"
                      "          :output-schemas {:summary :string}}]\n"
                      "   [:final {:keys [:summary]}]])\n"
                      "```\n"
                      "This is the PREFERRED approach because:\n"
                      "- Tree structure is stored for learning and reuse\n"
                      "- Proper chunking with :chunk-document\n"
                      "- Clean separation of concerns\n"
                      "- Integrates with ORC behavior tree engine\n\n"
                      "## Your Task\n"
                      (:instruction node)
                      ;; U9: When :available-code-nodes is configured on the
                      ;; repl-researcher, surface the catalog cross-reference
                      ;; at the end of the prompt so the model knows to read
                      ;; it before designing emit-tree! :code nodes.
                      (when available-code-nodes
                        "\n\nA catalog of pre-built code-node functions is provided in the :available-code-nodes input above. Use them via [:code {:fn \"...\"}] in your emit-tree! tree when their semantics match what you need. Their input/output shapes are documented there.\n\n"))})))

(defn execute-repl-researcher-rlm
  "Execute a repl-researcher node in RLM mode.

   RLM mode provides BT primitives in the sandbox:
   - (llm ...) executes sub-LLM calls
   - (final! ...) validates and captures output
   - (get-input ...) loads input values

   This separates variable space (sandbox memory) from token space (LLM context).

   Options:
   - :debug? - Enable verbose debug output for troubleshooting (default: false)"
  [node blackboard provider context & {:keys [options] :or {options {}}}]
  (let [start-time (System/currentTimeMillis)
        max-iterations (or (:max-iterations node) 10)
        mcp-tools (or (:mcp-tools node) [])
        browser-tools (or (:browser-tools node) [])
        ;; Resolve the node's context-aware tool caller (:tool-caller-fn
        ;; builder, else static (:call-tool-fn context)), then (WS-5b) wrap it
        ;; so inline Phase-1 tool calls forward the tick :tool-context as the
        ;; 3rd arg — gating an inline mutate exactly like Phase-2.
        call-tool-fn (phase1-call-tool-fn
                      (assoc context :call-tool-fn
                             (node-call-tool-fn node blackboard context)))
        declared-writes (:writes node)
        ;; Extract debug? from node's :rlm config (can be {:debug? true}) or from options
        rlm-config (let [rlm (:rlm node)] (if (map? rlm) rlm {}))
        debug? (or (get rlm-config :debug? false) (get options :debug? false))

        ;; Debug helper
        dbg (fn [& args] (when debug? (apply println "[DEBUG RLM]" args)))

        ;; Build inputs preview for LLM context
        inputs-preview (rlm-sandbox/build-inputs-preview blackboard)

        ;; Track usage across iterations
        total-usage (atom {:prompt-tokens 0 :completion-tokens 0 :total-tokens 0})

        ;; Persistent sandbox-vars across iterations (for store!/get-var)
        sandbox-vars (atom {})

        ;; Track when each variable was created (iteration number)
        var-creation-times (atom {})

        ;; R-1: Cumulative timing metrics for the recursive mode response
        ;; observability fields. Updated only when :recursive? is true.
        cumulative-tree-ms (atom 0)
        ;; R-Default: recursive is now the default mode. Terminal mode is the
        ;; explicit opt-out via :rlm {:recursive? false}. :rlm true, :rlm {},
        ;; and :rlm {:debug? true} (no explicit :recursive? key) all default
        ;; to recursive.
        recursive-mode? (not= false (get-in node [:rlm :recursive?]))
        ;; SURVEY-MAP(B): emit-tree! opt-out. Defaults to ALLOW (backward-compat:
        ;; every RLM node that SHOULD build trees is unaffected). A terminal
        ;; profiling node (e.g. Survey) opts out via
        ;; :rlm {:allow-emit-tree? false}: a Phase-1 emit-tree! then becomes a
        ;; HARD iteration error that re-prompts, NEVER a Phase-2 dispatch — which
        ;; structurally blocks the String→Associative crash where a profiling
        ;; node's emitted tree runs map ops on a stringified profile.
        allow-emit-tree? (not= false (get-in node [:rlm :allow-emit-tree?]))]

    (try
      (loop [iteration 0
             history []]
        (cond
          (>= iteration max-iterations)
          (let [total-elapsed (- (System/currentTimeMillis) start-time)
                ;; Surface what survived even on failure so bench reports +
                ;; downstream consumers can inspect what the model produced.
                final-sandbox @sandbox-vars
                surviving-vars (dissoc final-sandbox
                                       :generated-tree :generated-tree-raw
                                       :iteration-reasonings :tree-results)
                generated-tree-raw (:generated-tree-raw final-sandbox)
                iteration-reasonings (:iteration-reasonings final-sandbox)]
            (cond-> {:status :failure
                     :error "Max iterations reached without final!"
                     :outputs surviving-vars
                     :iterations history
                     :duration-ms total-elapsed
                     :usage @total-usage
                     :cumulative-tree-ms @cumulative-tree-ms
                     :cumulative-thinking-ms (max 0 (- total-elapsed @cumulative-tree-ms))}
              generated-tree-raw (assoc :generated-tree-raw generated-tree-raw)
              (seq iteration-reasonings) (assoc :iteration-reasonings
                                                (vec iteration-reasonings))))

          ;; Pre-iteration budget check. The existing check inside the
          ;; emit-tree! branch only fires when the model successfully emits
          ;; a tree, so an iteration that does direct (llm ...) work without
          ;; emitting a tree was previously uncapped. Without this check the
          ;; model could burn many minutes of LLM calls per iteration before
          ;; the next budget check ran. Check at the TOP of every iteration
          ;; so any iteration that pushes elapsed past total-budget bails
          ;; out fast instead of making another long-running LLM call.
          (let [phase1-elapsed (- (System/currentTimeMillis) start-time)
                budget (resolve-phase2-budget
                        {:node node
                         :parent-timeout-ms (:parent-timeout-ms context)
                         :phase1-elapsed-ms phase1-elapsed})]
            (:exhausted? budget))
          (let [phase1-elapsed (- (System/currentTimeMillis) start-time)
                budget (resolve-phase2-budget
                        {:node node
                         :parent-timeout-ms (:parent-timeout-ms context)
                         :phase1-elapsed-ms phase1-elapsed})]
            {:status :failure
             :error (str "Budget exhausted in Phase 1 ("
                         phase1-elapsed "ms elapsed of "
                         (:total-budget-ms budget) "ms "
                         "[source=" (name (:source budget)) "]; "
                         "no time left for next iteration)")
             :iterations history
             :duration-ms phase1-elapsed
             :phase1-elapsed-ms phase1-elapsed
             :usage @total-usage
             :budget budget
             :cumulative-tree-ms @cumulative-tree-ms
             :cumulative-thinking-ms (max 0 (- phase1-elapsed @cumulative-tree-ms))})

          :else
          ;; Generate code using LLM
          ;; CE-6b (ADR 0018): pass the node's bound mcp-tools into the module
          ;; builder (mirrors the non-RLM researcher call) so the Phase-1
          ;; prompt ADVERTISES what the sandbox already binds.
          (let [;; S20 — compute the orientation card now (or pull from
                ;; the per-process cache). The card namespace's `card-for`
                ;; is grant-gated: nil ontology-id → nil card; the
                ;; downstream prompt-builder treats nil as "do not inject".
                ;; Multi-grant nodes orient on the first granted-ontology-id
                ;; (the prose layer planned for the NEXT-tail will surface
                ;; multi-section orientation more explicitly).
                primary-grant (or (get rlm-config :granted-ontology-id)
                                  (first (get rlm-config :granted-ontology-ids)))
                orientation-card (when (and (:event-store context) primary-grant)
                                   (orientation-card/card-for
                                    (cond-> {:event-store (:event-store context)}
                                      (:tenant-id context) (assoc :tenant-id (:tenant-id context))
                                      (:cache context)     (assoc :cache (:cache context)))
                                    primary-grant))
                module (build-rlm-code-generation-module node inputs-preview history
                                                          blackboard @sandbox-vars @var-creation-times
                                                          mcp-tools orientation-card)
                ;; G2 (ADR 0018): pass the :available-code-nodes VALUE into the
                ;; runtime inputs so the module's declared field + catalog prompt
                ;; note are non-empty and the model can reference catalog :code
                ;; fns. Read from the same :rlm map the module builder reads
                ;; (executor build-rlm-code-generation-module). Absent -> not
                ;; added (no declared field either, so backward-compatible).
                available-code-nodes (let [rlm (:rlm node)]
                                       (when (map? rlm) (:available-code-nodes rlm)))
                inputs (cond-> {:task (:instruction node)
                                :inputs-info (pr-str inputs-preview)
                                :history (or (build-iteration-history history) "None")}
                         available-code-nodes (assoc :available-code-nodes available-code-nodes)
                         ;; CE-6b: supply the declared :tools input's VALUE
                         ;; (same joined-list shape as the non-RLM researcher).
                         (seq mcp-tools) (assoc :tools (str/join ", " mcp-tools)))
                ;; Default to marker parsing for historical OpenRouter/Gemini behavior,
                ;; but preserve an explicit caller/node :use-function-calling? override.
                ;; :with-metadata? true ensures llm returns {:outputs ... :usage ...} instead of just outputs
                ;; The node's :model rides through as a per-request override.
                llm-options (merge {:validate? false
                                       :use-function-calling? false
                                       :with-metadata? true}
                                      options
                                      (when (:model node) {:model (:model node)}))

                ;; Live-stream visibility: ephemeral, no-op without subscribers.
                _ (streaming/emit! (:tick-id context)
                                   (cond-> {:orc.stream/type :rlm-iteration-started
                                            :iteration (inc iteration)
                                            :max-iterations max-iterations}
                                     (:sheet-id context) (assoc :sheet-id (:sheet-id context))
                                     (:node-id context) (assoc :node-id (:node-id context))))

                _ (dbg "\n========== ITERATION" (inc (count history)) "==========")
                _ (dbg "node :model =" (:model node))
                _ (dbg "provider =" provider)
                _ (dbg "llm-options =" llm-options)
                _ (dbg "module :outputs =" (:outputs module))
                _ (dbg "module :instructions length =" (count (:instructions module)))
                _ (dbg "inputs :task =" (:task inputs))
                _ (dbg "inputs :inputs-info =" (:inputs-info inputs))
                _ (dbg "calling llm/predict...")
                ;; PRESERVE-OURS — retry a BLANK code-gen completion (the
                ;; cold-start empty-completion failure mode: the model
                ;; occasionally returns an empty/whitespace completion on the
                ;; first iteration, which the loop below would turn into a hard
                ;; ":status :failure / LLM did not generate code"). Reuses the
                ;; same `:max-retries` option the LLM-node path honors rather
                ;; than inventing a new retry knob; default 1 retry preserves
                ;; prior behaviour for callers that don't set it.
                ;;
                ;; MERGE(sweep-6): main's LLM call-budget reservation now runs
                ;; INSIDE this loop, so every attempt reserves — a retry is a
                ;; real provider call and must be charged as one. Hoisting the
                ;; reservation out of the loop would let retries escape the
                ;; budget. `predict!` (our timeout wrapper) is GONE: main
                ;; unified execution timeouts upstream, so we call llm/predict
                ;; directly, as main does.
                code-blank? (fn [r]
                              (let [c (or (:code r) (get-in r [:outputs :code]))]
                                (or (nil? c)
                                    (and (string? c) (str/blank? c)))))
                rr-max-retries (get options :max-retries 1)
                rr-retry-delay-ms (get options :retry-delay-ms 500)
                llm-result (loop [attempt 0]
                             (let [r (try
                                       (when-let [exceeded (and (:reserve-llm-call! context)
                                                                ((:reserve-llm-call! context)))]
                                         (throw (ex-info
                                                 (str "LLM call budget exceeded: "
                                                      (:current exceeded) "/" (:budget exceeded))
                                                 exceeded)))
                                       (llm/predict provider module inputs llm-options)
                                       (catch Exception e
                                         (dbg "llm/predict EXCEPTION:" (.getMessage e))
                                         {:code nil :error (.getMessage e)}))]
                               (if (and (code-blank? r) (< attempt rr-max-retries))
                                 (do (dbg "blank code-gen completion; retrying"
                                          {:attempt (inc attempt) :max-attempts (inc rr-max-retries)})
                                     (when (pos? rr-retry-delay-ms)
                                       (Thread/sleep rr-retry-delay-ms))
                                     (recur (inc attempt)))
                                 r)))
                _ (dbg "llm/predict returned")
                _ (dbg "llm-result keys:" (keys llm-result))
                _ (when (and debug? (:usage llm-result))
                    (dbg "usage:" (:usage llm-result)))
                _ (dbg ":code type:" (type (:code llm-result)))
                _ (dbg ":code nil?:" (nil? (:code llm-result)))
                _ (dbg "[:outputs :code] nil?:" (nil? (get-in llm-result [:outputs :code])))
                _ (dbg "[:outputs] keys:" (keys (:outputs llm-result)))
                _ (when debug?
                    (dbg "FULL llm-result:" (pr-str llm-result)))
                _ (when (and debug? (get-in llm-result [:outputs :code]))
                    (dbg "GENERATED CODE (full):" (get-in llm-result [:outputs :code])))
                _ (dbg ":code blank?:" (if (string? (:code llm-result))
                                         (str/blank? (:code llm-result))
                                         "N/A"))
                _ (when (and debug? (string? (:code llm-result)))
                    (dbg ":code length:" (count (:code llm-result)))
                    (dbg ":code (full):" (:code llm-result)))
                _ (dbg "========================================\n")
                ;; Extract code from LLM result
                ;; With function calling mode, code may be returned as:
                ;; 1. A string (normal case) - strip markdown fences and whitespace
                ;; 2. A parsed Clojure data structure (function calling parsed the JSON) - convert to string
                code (let [raw (or (:code llm-result) (get-in llm-result [:outputs :code]))]
                       (cond
                         (string? raw)
                         (-> raw
                             (str/replace #"^```(?:clojure|clj|edn)?\s*\n?" "")
                             (str/replace #"\n?```\s*$" "")
                             str/trim)

                         (some? raw)
                         ;; Already parsed Clojure form - convert back to string for sandbox
                         (pr-str raw)

                         :else nil))

                ;; Extract reasoning from LLM result and stash it into sandbox-vars
                ;; under :iteration-reasonings (vector accumulates one per iteration).
                ;; This is the model's stated rationale for the tree it's about to emit —
                ;; useful for understanding whether the prepended corpus suggestions
                ;; actually influenced the design choices.
                reasoning (or (:reasoning llm-result)
                              (get-in llm-result [:outputs :reasoning]))
                _ (when (string? reasoning)
                    (swap! sandbox-vars update :iteration-reasonings
                           (fnil conj []) reasoning))

                _ (when (and (string? code) (not (str/blank? code)))
                    (streaming/emit! (:tick-id context)
                                     (cond-> {:orc.stream/type :rlm-code-generated
                                              :iteration (inc iteration)
                                              :code (streaming/truncate-value code)}
                                       (string? reasoning) (assoc :reasoning (streaming/truncate-value reasoning))
                                       (:sheet-id context) (assoc :sheet-id (:sheet-id context))
                                       (:node-id context) (assoc :node-id (:node-id context)))))

                ;; Update usage tracking (normalize handles snake_case -> kebab-case)
                _ (when-let [u (normalize-usage (:usage llm-result))]
                    (swap! total-usage
                           (fn [acc]
                             {:prompt-tokens (+ (:prompt-tokens acc 0) (:prompt-tokens u))
                              :completion-tokens (+ (:completion-tokens acc 0) (:completion-tokens u))
                              :total-tokens (+ (:total-tokens acc 0) (:total-tokens u))})))]

            (cond
                (str/blank? code)
                {:status :failure
                 :error (or (:error llm-result) "LLM did not generate code")
                 :iterations history
                 :duration-ms (- (System/currentTimeMillis) start-time)
                 :usage @total-usage}

                :else
                ;; Build RLM sandbox context with BT primitives
                ;; Pass persistent sandbox-vars so variables survive across iterations
                (let [vars-before (set (keys @sandbox-vars))
                    rlm-ctx (rlm-sandbox/build-rlm-context
                            {:provider provider
                             :blackboard blackboard
                             :declared-writes declared-writes
                             :call-tool-fn call-tool-fn
                             :mcp-tools mcp-tools
                             :browser-tools browser-tools
                             :sandbox-vars sandbox-vars
                             :recursive? recursive-mode?
                             :event-store (:event-store context)
                             :tenant-id (:tenant-id context)
                             ;; C-Loop-3: thread the command-context opts
                             ;; through so mint-behavior! + get-description
                             ;; SCI bindings can dispatch commands + read
                             ;; the descriptions read-model. The outer
                             ;; processor enriches context with sheet-id/
                             ;; tick-id; command-registry + cache come from
                             ;; the standard Grain context.
                             :command-registry (:command-registry context)
                             :cache (:cache context)
                             :sheet-id (:sheet-id context)
                             :tick-id (:tick-id context)
                             ;; S19: thread the node's ontology scope grant
                             ;; through to the sandbox-tools layer. The
                             ;; node opts INTO the ontology tools by setting
                             ;; :rlm {:granted-ontology-id <uuid>} or
                             ;; :rlm {:granted-ontology-ids [<uuid> ...]}.
                             ;; Without these keys the sandbox does NOT
                             ;; expose the seven ontology tools (safe
                             ;; default — no implicit unscoped surface).
                             :granted-ontology-id (get rlm-config :granted-ontology-id)
                             :granted-ontology-ids (get rlm-config :granted-ontology-ids)
                             ;; V06: thread the node's raw-structured-source
                             ;; grant through to the source-tool registry. The
                             ;; node opts INTO the per-format source-access tools
                             ;; by setting :rlm {:granted-source {:format <kw>
                             ;; :path <str>}}. Without this key the sandbox does
                             ;; NOT expose source tools (safe default).
                             :granted-source (get rlm-config :granted-source)
                             ;; ADOPT-MAIN: the LLM call-budget reservation the
                             ;; sandbox now destructures. UNION, not a choice.
                             :reserve-llm-call! (:reserve-llm-call! context)})
                    exec-result (rlm-sandbox/execute-rlm-code rlm-ctx code)
                    ;; Track new variables created in this iteration
                    vars-after (set (keys @sandbox-vars))
                    new-vars (clojure.set/difference vars-after vars-before)
                    _ (doseq [k new-vars]
                        (swap! var-creation-times assoc k (inc iteration)))
                    new-history (conj history
                                      {:code code
                                       :result (:result exec-result)
                                       :stdout (:stdout exec-result)
                                       :error (:error exec-result)
                                       :vars-created (vec new-vars)})
                    ;; SURVEY-MAP(C): loud String→collection salvage on the
                    ;; final! capture. A declared collection-schema write that
                    ;; the model stringified into JSON/EDN text must be parsed
                    ;; back to a collection (salvage) or fail LOUD — never a raw
                    ;; String crossing the :delegate seam. Reuses the PF-1
                    ;; helper; nil final-output passes through untouched.
                    {final-output :outputs
                     final-salvaged :salvaged
                     final-unsalvageable :unsalvageable}
                    (salvage-final-collection-writes
                      (:final-output exec-result) node blackboard)
                    _ (when (seq final-salvaged)
                        (obs/log-edn-salvage!
                          {:node-id (:id node) :node-name (:name node)
                           :model (:model node) :salvaged-paths final-salvaged
                           :trace-id nil}))
                    _ (streaming/emit! (:tick-id context)
                                       (cond-> {:orc.stream/type :rlm-sandbox-completed
                                                :iteration (inc iteration)
                                                :final? (some? final-output)}
                                         (some? (:result exec-result))
                                         (assoc :result (streaming/truncate-value (:result exec-result)))
                                         (:stdout exec-result)
                                         (assoc :stdout (streaming/truncate-value (:stdout exec-result)))
                                         (:error exec-result)
                                         (assoc :error (str (:error exec-result)))
                                         (seq new-vars)
                                         (assoc :vars-created (vec new-vars))
                                         (:sheet-id context) (assoc :sheet-id (:sheet-id context))
                                         (:node-id context) (assoc :node-id (:node-id context))))
                    ;; Aggregate sub-LLM usage into total usage
                    sub-llm-usage (:sub-llm-usage exec-result)
                    _ (when (and sub-llm-usage (pos? (:total-tokens sub-llm-usage 0)))
                        (swap! total-usage
                               (fn [acc]
                                 {:prompt-tokens (+ (:prompt-tokens acc 0) (:prompt-tokens sub-llm-usage 0))
                                  :completion-tokens (+ (:completion-tokens acc 0) (:completion-tokens sub-llm-usage 0))
                                  :total-tokens (+ (:total-tokens acc 0) (:total-tokens sub-llm-usage 0))})))
                    _ (when debug?
                        (dbg "exec-result :error:" (:error exec-result))
                        (dbg "exec-result :final-output:" final-output)
                        (when (pos? (:total-tokens sub-llm-usage 0))
                          (dbg "sub-llm-usage:" sub-llm-usage)))]

                (cond
                  ;; Security violation - fail immediately (no retry)
                  (and (:error exec-result)
                       (str/includes? (str (:error exec-result)) "Security"))
                  {:status :failure
                   :error (:error exec-result)
                   :iterations new-history
                   :duration-ms (- (System/currentTimeMillis) start-time)
                   :usage @total-usage}

                  ;; Recoverable error - add to history and continue iteration
                  ;; This gives the model a chance to self-correct
                  (:error exec-result)
                  (let [error-msg (:error exec-result)
                        available-vars (concat (keys blackboard) (keys @sandbox-vars))
                        enhanced-error (format-error-with-suggestions error-msg available-vars)
                        error-history (conj history
                                           {:code code
                                            :result nil
                                            :stdout (:stdout exec-result)
                                            :error enhanced-error
                                            :vars-created []})]
                    (recur (inc iteration) error-history))

                  ;; CE-6c (ADR 0018): final!+emit-tree! same-iteration guard,
                  ;; recursive mode ONLY. Live forensics: the model wrote
                  ;; (do (store! ...) (emit-tree! [...]) ... (final! {...}))
                  ;; in ONE iteration — believing emit-tree! returns tree
                  ;; outputs synchronously. The final-output branch below is
                  ;; checked BEFORE the :generated-tree branch, so the final!
                  ;; was accepted and the emitted tree SILENTLY DISCARDED
                  ;; (zero Phase-2 executions). Neither is applied: clear the
                  ;; pending tree markers, discard the final, surface an
                  ;; ITERATION ERROR in the history, and recur so the model
                  ;; can choose one or the other. Terminal (non-recursive)
                  ;; mode keeps today's behavior (final! wins).
                  (and recursive-mode?
                       final-output
                       (contains? @sandbox-vars :generated-tree))
                  (let [guard-error (str "You called (final! ...) in the same iteration as "
                                         "(emit-tree! ...). The tree executes AFTER your code "
                                         "returns, so its outputs were not available to your "
                                         "final!. Neither was applied: the tree was not executed "
                                         "and the final! was discarded. Either call "
                                         "(emit-tree! ...) alone this iteration and inspect "
                                         ":tree-results next iteration, or call (final! ...) alone.")
                        ;; Clear the pending tree so the :generated-tree branch
                        ;; can't fire on it later; the raw marker goes too —
                        ;; it records a tree that was never executed.
                        _ (swap! sandbox-vars dissoc :generated-tree :generated-tree-raw)
                        guard-history (conj history
                                            {:code code
                                             :result nil
                                             :stdout (:stdout exec-result)
                                             :error guard-error
                                             ;; Non-marker vars (e.g. store!
                                             ;; calls) DID land and persist.
                                             :vars-created (vec (remove #{:generated-tree
                                                                          :generated-tree-raw}
                                                                        new-vars))})]
                    (recur (inc iteration) guard-history))

                  ;; SURVEY-MAP(C): a declared collection-schema final! write came
                  ;; back as a String that is neither valid JSON nor valid EDN
                  ;; (the safe-EDN salvage failed). It must NEVER cross the
                  ;; :delegate seam as a raw String — fail LOUD naming the key +
                  ;; carrying the raw text; the node-level :retry re-asks. Placed
                  ;; before the final-output success branch so an unsalvageable
                  ;; write can't land silently.
                  (and final-output (seq final-unsalvageable))
                  (let [bad-keys (mapv (fn [path] (if (= 1 (count path)) (first path) path))
                                       final-unsalvageable)
                        raw-vals (into {} (for [path final-unsalvageable]
                                            [(if (= 1 (count path)) (first path) path)
                                             (get-in final-output path)]))
                        error-msg (str "final! write(s) " bad-keys " declare collection "
                                       "schemas but the captured value is a String that is "
                                       "neither valid JSON nor valid EDN — a raw String must "
                                       "never land on the blackboard for these. Build a real "
                                       "Clojure map/vector and pass it to (final! ...). Raw "
                                       "captured value(s): " (pr-str raw-vals))]
                    {:status :failure
                     :error error-msg
                     :outputs final-output
                     :iterations new-history
                     :duration-ms (- (System/currentTimeMillis) start-time)
                     :usage @total-usage})

                  ;; final! was called - return the validated output
                  final-output
                  (let [total-elapsed (- (System/currentTimeMillis) start-time)
                        ;; When the model called emit-tree! before final!,
                        ;; the designed tree lives in sandbox-vars. Propagate
                        ;; it to the return so downstream consumers (bench
                        ;; runner, ontology recorders, observability) can
                        ;; capture WHAT the model designed — not just what
                        ;; final! produced. nil when the model went direct
                        ;; without ever emit-tree!-ing.
                        generated-tree-raw (:generated-tree-raw @sandbox-vars)
                        iteration-reasonings (:iteration-reasonings @sandbox-vars)
                        _ (when debug?
                            (dbg "RETURN PATH: final! branch; sandbox-vars keys:" (keys @sandbox-vars))
                            (dbg "RETURN PATH: :iteration-reasonings count:"
                                 (count (or iteration-reasonings []))))]
                    (cond-> {:status :success
                             :outputs final-output
                             :final-answer final-output
                             :iterations new-history
                             :duration-ms total-elapsed
                             :usage @total-usage
                             :iteration-reasonings (vec (or iteration-reasonings []))
                             :cumulative-tree-ms @cumulative-tree-ms
                             :cumulative-thinking-ms (max 0 (- total-elapsed @cumulative-tree-ms))}
                      generated-tree-raw
                      (assoc :generated-tree-raw generated-tree-raw)))

                  ;; SURVEY-MAP(B): emit-tree! opt-out (e.g. terminal Survey).
                  ;; When the node set :rlm {:allow-emit-tree? false}, a Phase-1
                  ;; emit-tree! must NOT dispatch Phase 2 — it is a HARD iteration
                  ;; error that re-prompts. Placed AFTER the final! branch (a
                  ;; final! that ALSO emitted a tree still returns the final!, so
                  ;; today's terminal behavior is preserved for callers without
                  ;; the opt-out) and BEFORE the dispatch branch (default allow).
                  (and (not allow-emit-tree?)
                       (contains? @sandbox-vars :generated-tree))
                  (let [optout-error
                        (str "You called (emit-tree! ...), but this node does NOT "
                             "build behavior trees — it profiles the source with a few "
                             "DIRECT tool calls and then calls (final! ...). Call the "
                             "granted tools directly as bare top-level expressions, "
                             "assemble your answer as a real Clojure MAP, and call "
                             "(final! {...}) with it. Do NOT call (emit-tree! ...).")
                        ;; Clear the pending tree markers so the dispatch branch
                        ;; can't fire on them; non-marker vars (store! etc.) persist.
                        _ (swap! sandbox-vars dissoc :generated-tree :generated-tree-raw)
                        optout-history (conj history
                                            {:code code
                                             :result nil
                                             :stdout (:stdout exec-result)
                                             :error optout-error
                                             :vars-created (vec (remove #{:generated-tree
                                                                          :generated-tree-raw}
                                                                        new-vars))})]
                    (recur (inc iteration) optout-history))

                  ;; emit-tree! was called - trigger Phase 2 execution automatically
                  ;; Phase 1 generated the tree, now execute it via child ORC tick
                  (contains? @sandbox-vars :generated-tree)
                  (let [;; PR-Dual-Model: when (:sub-model rlm-config) or
                        ;; (:sub-model node) is set, walk the canonical tree
                        ;; and inject :model sub-model into each (sheet/llm ...)
                        ;; form that lacks an explicit :model. The Phase-2 leaf
                        ;; executor passes that :model through as a per-request
                        ;; override. Backward compatible — nil sub-model is a
                        ;; no-op.
                        sub-model (or (get rlm-config :sub-model)
                                      (:sub-model node))
                        ;; Phase 4B: if the parent repl-researcher node opted
                        ;; into a gated tool-caller (:tool-caller-fn), stamp
                        ;; that builder FQN onto every generated :code node so
                        ;; the child tick's code nodes gate their tool calls
                        ;; the same way the parent node does. No-op (and so
                        ;; byte-identical) when the parent has no gate.
                        generated-tree (-> (:generated-tree @sandbox-vars)
                                           (inject-sub-model sub-model)
                                           (inject-tool-caller-fn (:tool-caller-fn node)))
                        generated-tree-raw (:generated-tree-raw @sandbox-vars)
                        ;; Debug: Print the generated tree
                        _ (when debug?
                            (when sub-model
                              (println "\n[DEBUG RLM] Sub-model injected into :llm nodes lacking :model:" sub-model))
                            (println "\n[DEBUG RLM] Phase 2 triggered - emit-tree! was called")
                            (println "[DEBUG RLM] Generated tree (raw S-expr):")
                            (clojure.pprint/pprint generated-tree-raw)
                            (println "\n[DEBUG RLM] Generated tree (canonical ORC DSL):")
                            (clojure.pprint/pprint generated-tree))
                        ;; D-003: resolve Phase 2 budget from node :timeout-ms,
                        ;; parent tick :timeout-ms (passed via context), or hardcoded fallback.
                        phase1-elapsed-ms (- (System/currentTimeMillis) start-time)
                        budget (resolve-phase2-budget
                                 {:node node
                                  :parent-timeout-ms (:parent-timeout-ms context)
                                  :phase1-elapsed-ms phase1-elapsed-ms})
                        _ (when debug?
                            (println "\n[DEBUG RLM] Phase 2 budget:" budget))]
                    (if (:exhausted? budget)
                      ;; D-003: skip Phase 2 entirely when budget is exhausted in Phase 1.
                      {:status :failure
                       :error (str "Budget exhausted in Phase 1 ("
                                   phase1-elapsed-ms "ms elapsed of "
                                   (:total-budget-ms budget) "ms "
                                   "[source=" (name (:source budget)) "]; "
                                   "no time left for Phase 2)")
                       :iterations new-history
                       :duration-ms phase1-elapsed-ms
                       :phase1-elapsed-ms phase1-elapsed-ms
                       :usage @total-usage
                       :budget budget}
                      (let [;; Execute Phase 2: spawn child tick with the generated tree
                            ;; Pass all sandbox-vars (except the tree itself) as inputs
                            ;; Phase-1 control metadata is for the researcher's
                            ;; next reasoning iteration, not child workflow
                            ;; blackboard state. Keeping it out of Phase 2 also
                            ;; avoids inventing a deliberately broad schema for
                            ;; heterogeneous execution summaries.
                            phase2-vars (dissoc @sandbox-vars
                                                :generated-tree
                                                :generated-tree-raw
                                                :iteration-reasonings
                                                :tree-results)
                            _ (when debug?
                                (println "\n[DEBUG RLM] Phase 2 sandbox vars:" (keys phase2-vars)))
                            phase2-result (try
                                            (when-let [required-keys
                                                       (seq (:preflight-required-schema-keys
                                                             @sandbox-vars))]
                                              (let [declared (set (keys
                                                                   (tree-executor/extract-key-schemas
                                                                    generated-tree)))
                                                    used (set (tree-executor/extract-all-keys
                                                               generated-tree))
                                                    corrected (clojure.set/intersection declared used)
                                                    still-missing (vec (remove corrected required-keys))]
                                                (when (seq still-missing)
                                                  (throw (ex-info
                                                          (str "The prior generated tree was rejected before execution. "
                                                               "Re-emit its intended work with explicit schemas for "
                                                               still-missing)
                                                          {:blackboard-keys still-missing})))))
                                            (tree-executor/execute-tree
                                              generated-tree
                                              context
                                              {:sandbox-vars phase2-vars
                                               ;; CV-2 (ADR 0017 decision 3):
                                               ;; hand the emitted raw S-expr to
                                               ;; the executor so its bookend can
                                               ;; carry the worked-DSL for the
                                               ;; post-emit tree-class enrichment.
                                               :generated-tree-raw generated-tree-raw
                                               :blackboard (reduce-kv
                                                             (fn [acc k entry]
                                                               (assoc acc k (:value entry)))
                                                             {}
                                                             blackboard)
                                               ;; U6: preserve parent blackboard schemas
                                               ;; (e.g. [:string {:field-type :image}]) so
                                               ;; the child sheet's leaves see proper
                                               ;; routing. Without this the child falls back
                                               ;; to type-inference from value, which loses
                                               ;; image routing.
                                               :blackboard-schemas (reduce-kv
                                                                     (fn [acc k entry]
                                                                       (if-let [s (:schema entry)]
                                                                         (assoc acc k s)
                                                                         acc))
                                                                     {}
                                                                     blackboard)
                                               :timeout-ms (:remaining-ms budget)})
                                            (catch Exception e
                                              (println "[DEBUG RLM] Phase 2 execution ERROR:" (.getMessage e))
                                              (.printStackTrace e)
                                              {:status :failure
                                               :preflight-rejected? true
                                               :missing-schema-keys (:blackboard-keys (ex-data e))
                                               :error (str "Phase 2 execution failed: " (.getMessage e))}))
                            _ (if (:preflight-rejected? phase2-result)
                                (swap! sandbox-vars update
                                       :preflight-required-schema-keys
                                       (fnil into #{})
                                       (:missing-schema-keys phase2-result))
                                (swap! sandbox-vars dissoc
                                       :preflight-required-schema-keys))
                            ;; D-003: when Phase 2 times out, dispatch :sheet cancel-tick
                            ;; on the child tick so it stops executing in the background.
                            ;; The tree executor's timeout default carries :sheet-id +
                            ;; :trace-id specifically so we can cancel here. Wait ~500ms
                            ;; after dispatching so in-flight nodes settle their writes
                            ;; (the bookend :sheet/rlm-tree-execution-completed event
                            ;; needs that window).
                            _ (when (= :timeout (:status phase2-result))
                                (let [child-tick-id (:trace-id phase2-result)
                                      child-sheet-id (:sheet-id phase2-result)]
                                  (when (and child-tick-id child-sheet-id)
                                    (cp/process-command
                                      (assoc context :command
                                             {:command/id (random-uuid)
                                              :command/timestamp (time/now)
                                              :command/name :sheet/cancel-tick
                                              :sheet-id child-sheet-id
                                              :tick-id child-tick-id}))
                                    ;; ~500ms drain so in-flight nodes settle their
                                    ;; writes into the event store before we return.
                                    (Thread/sleep 500))))
                            phase1-duration phase1-elapsed-ms
                        _ (when debug?
                            (println "\n[DEBUG RLM] Phase 2 result:")
                            (println "  status:" (:status phase2-result))
                            (println "  error:" (:error phase2-result))
                            (println "  outputs keys:" (keys (:outputs phase2-result)))
                            (println "  duration-ms:" (:duration-ms phase2-result)))]
                    ;; WS-2a: a Phase-2 leaf raised the orc block signal (a gated
                    ;; tool call needs permission). SHORT-CIRCUIT the RLM loop in
                    ;; BOTH modes and surface :blocked + the OPAQUE payload
                    ;; immediately — there is nothing for the model to iterate on
                    ;; until the block is resolved (that is WS-2c / the turn
                    ;; executor's job). This also stops the recursive loop from
                    ;; summarizing the block and burning the remaining iterations.
                    (if (= :blocked (:status phase2-result))
                      {:status :blocked
                       :block-payload (:block-payload phase2-result)
                       :outputs (:outputs phase2-result)
                       :generated-tree-raw generated-tree-raw
                       :iterations new-history
                       :duration-ms (+ phase1-elapsed-ms (or (:duration-ms phase2-result) 0))
                       :usage @total-usage
                       :phase2-tick-id (:trace-id phase2-result)}
                    ;; R-1: When :recursive? true, DON'T return Phase 2's result —
                    ;; instead merge outputs into sandbox-vars, append a summary entry
                    ;; to :tree-results, clear :generated-tree, and recur to give the
                    ;; model another iteration to reason about the tree's outcome.
                    (if recursive-mode?
                      (let [child-tick-id (:trace-id phase2-result)
                            tenant-id (:tenant-id context)
                            event-store (:event-store context)
                            tick-events (when (and event-store child-tick-id)
                                          (into [] (es/read event-store
                                                     (cond-> {:tags #{[:tick child-tick-id]}}
                                                       tenant-id (assoc :tenant-id tenant-id)))))
                            ;; Augment phase2-result with R-1 fields so the summary
                            ;; can surface timeout-specific data when present.
                            phase2-result+budget
                            (cond-> phase2-result
                              (= :timeout (:status phase2-result))
                              (assoc :phase2-elapsed-ms (or (:duration-ms phase2-result)
                                                            (:remaining-ms budget))
                                     :budget-remaining-ms 0))
                            base-summary (compute-tree-result-summary
                                           {:phase2-result phase2-result+budget
                                            :tick-events tick-events
                                            :tree-raw generated-tree-raw
                                            :writes declared-writes})
                            ;; Successful intermediate writes inside the tree
                            ;; (work that completed even if the tree failed).
                            ;; Merged into sandbox-vars so a recovery tree can
                            ;; resume from them instead of recomputing — the
                            ;; behavior the focused-failure-recovery section
                            ;; describes.
                            surviving (surviving-vars-from-events
                                        tick-events
                                        (concat declared-writes
                                                (:reads node)
                                                [:tree-results :generated-tree
                                                 :generated-tree-raw
                                                 :iteration-reasonings]))
                            summary (cond-> base-summary
                                      (seq surviving)
                                      (assoc :surviving-vars
                                             (vec (sort (keys surviving)))))
                            _ (swap! sandbox-vars merge-tree-result-into-sandbox
                                     phase2-result+budget declared-writes summary)
                            ;; Newest tree's intermediate values win over any
                            ;; stale same-named vars from earlier iterations.
                            _ (when (seq surviving)
                                (swap! sandbox-vars
                                       (fn [sv] (merge sv surviving))))
                            _ (swap! cumulative-tree-ms + (or (:duration-ms phase2-result) 0))
                            ;; Aggregate Phase 2 sub-LLM usage into the
                            ;; tick-level total-usage. Without this the
                            ;; saved EDN's :usage reflects only Phase 1
                            ;; (design + final-call) tokens, hiding the
                            ;; actual cost of executing the model's tree.
                            ;; The non-recursive return path already does
                            ;; this combine via combined-usage; recursive
                            ;; mode needs the equivalent per-iteration
                            ;; accumulation.
                            p2-usage (:usage phase2-result)
                            _ (when (and p2-usage (pos? (:total-tokens p2-usage 0)))
                                (swap! total-usage
                                       (fn [acc]
                                         (-> acc
                                             (update :prompt-tokens
                                                     (fnil + 0 0)
                                                     (or (:prompt-tokens p2-usage) 0))
                                             (update :completion-tokens
                                                     (fnil + 0 0)
                                                     (or (:completion-tokens p2-usage) 0))
                                             (update :total-tokens
                                                     (fnil + 0 0)
                                                     (or (:total-tokens p2-usage) 0))))))
                            _ (dbg "\n[DEBUG RLM] Recursive recur — :tree-results entries:"
                                   (count (:tree-results @sandbox-vars))
                                   "summary status:" (:status summary))
                            ;; R-5: After the recursive-mode merge, update the
                            ;; LAST iteration history entry so its :vars-created
                            ;; reflects the tree's writes that ACTUALLY LANDED
                            ;; (non-nil values), not just the transient
                            ;; :generated-tree / :generated-tree-raw markers.
                            ;; Nil/empty declared writes are deliberately
                            ;; EXCLUDED — listing them as "created" is what
                            ;; misled the model into finalizing nils. They
                            ;; surface loudly in :tree-outcome instead.
                            nil-write-set (set (:nil-writes summary))
                            tree-output-keys (vec (remove nil-write-set
                                                          (:outputs-keys summary)))
                            ;; Push channel: render the summary into a
                            ;; :tree-outcome block on the same history entry.
                            ;; build-iteration-history prints it in place of
                            ;; the (useless) compiled-tree Result string.
                            outcome (render-tree-outcome summary)
                            new-history (update new-history
                                                (dec (count new-history))
                                                (fn [entry]
                                                  (let [prior-vars (or (:vars-created entry) [])
                                                        ;; Drop the markers; surface the actual
                                                        ;; tree writes instead.
                                                        marker-syms #{:generated-tree :generated-tree-raw}
                                                        kept (remove marker-syms prior-vars)]
                                                    (-> entry
                                                        (assoc :vars-created
                                                               (vec (distinct (concat kept tree-output-keys))))
                                                        (assoc :tree-outcome outcome)))))]
                        (recur (inc iteration) new-history))
                      ;; Non-recursive (current behavior, preserved) — merge results and return.
                      (let [p1-usage @total-usage
                            p2-usage (:usage phase2-result)
                            ;; Preserve :by-node from Phase 2 (the per-node breakdown
                            ;; of sub-LLM calls inside the generated tree).
                            p2-by-node (:by-node p2-usage)
                            combined-usage (cond-> {:prompt-tokens (+ (:prompt-tokens p1-usage 0)
                                                                     (:prompt-tokens p2-usage 0))
                                                    :completion-tokens (+ (:completion-tokens p1-usage 0)
                                                                          (:completion-tokens p2-usage 0))
                                                    :total-tokens (+ (:total-tokens p1-usage 0)
                                                                     (:total-tokens p2-usage 0))}
                                             (seq p2-by-node) (assoc :by-node p2-by-node))]
                        {:status (:status phase2-result)
                         :outputs (:outputs phase2-result)
                         :generated-tree-raw generated-tree-raw
                         :iteration-reasonings (:iteration-reasonings @sandbox-vars)
                         :iterations new-history
                         :duration-ms (+ phase1-duration (or (:duration-ms phase2-result) 0))
                         :usage combined-usage
                         :breakdown {:phase1 p1-usage :phase2 p2-usage}
                         :phase2-duration-ms (:duration-ms phase2-result)
                         :phase2-error (:error phase2-result)
                         ;; D-003: surface elapsed timings on the happy path so callers
                         ;; can debug whether budget is being spent on Phase 1 or Phase 2.
                         :phase1-elapsed-ms phase1-duration
                         :phase2-elapsed-ms (cond
                                              (number? (:duration-ms phase2-result))
                                              (:duration-ms phase2-result)
                                              ;; On timeout, execute-tree returns no duration —
                                              ;; we can derive it from the remaining budget that
                                              ;; we passed (it's what actually got consumed).
                                              (= :timeout (:status phase2-result))
                                              (:remaining-ms budget)
                                              :else nil)
                         :phase2-tick-id (:trace-id phase2-result)
                         :budget budget}))))))

                  ;; Check for FINAL_ANSWER pattern (fallback)
                  (or (sci-sandbox/contains-final-answer? (:result exec-result))
                      (sci-sandbox/contains-final-answer? (:stdout exec-result)))
                  (let [final-answer (or (sci-sandbox/extract-final-answer (:result exec-result))
                                         (sci-sandbox/extract-final-answer (:stdout exec-result)))
                        outputs (if (map? final-answer)
                                  final-answer
                                  {(first declared-writes) final-answer})]
                    {:status :success
                     :outputs outputs
                     :final-answer final-answer
                     :iterations new-history
                     :duration-ms (- (System/currentTimeMillis) start-time)
                     :usage @total-usage})

                  ;; Continue iteration
                  :else
                  (recur (inc iteration) new-history)))))))

      (catch Exception e
        {:status :failure
         :error (.getMessage e)
         :duration-ms (- (System/currentTimeMillis) start-time)
         :usage @total-usage}))))

;; =============================================================================
;; Retry Logic
;; =============================================================================

(defn get-backoff
  "Get backoff duration for a given attempt (0-indexed)."
  [retry-config attempt]
  (let [backoff-ms (:backoff-ms retry-config)]
    (get backoff-ms (min attempt (dec (count backoff-ms))))))

(defn execute-with-retry
  "Execute a function with retry logic.

   Args:
     execute-fn - Zero-arg function that returns {:status :success/:failure ...}
     retry-config - {:max-attempts n :backoff-ms [100 500 2000]}
     node - (optional) the node map, for retry-attempt observability

   Returns the result of execute-fn, retrying on failure up to max-attempts."
  ([execute-fn retry-config]
   (execute-with-retry execute-fn retry-config nil))
  ([execute-fn retry-config node]
   (let [max-attempts (or (:max-attempts retry-config) 1)]
     (loop [attempt 0]
       (let [result (execute-fn)]
         (if (or (contains? #{:success :timeout :blocked} (:status result))
                 (>= (inc attempt) max-attempts))
           result
           (do
             (obs/log-retry!
               {:node-id (:id node) :node-name (:name node)
                :attempt (inc attempt) :max-attempts max-attempts
                :reason (or (:error result) (str "status " (:status result)))
                :trace-id nil})
             (when-let [backoff (get-backoff retry-config attempt)]
               (Thread/sleep backoff))
             (recur (inc attempt)))))))))

;; =============================================================================
;; Main Execution Entry Point
;; =============================================================================

(defn execute-leaf
  "Execute a leaf node based on its executor type.

   Executor types:
   - :ai (default) - ORC LLM AI execution
   - :code - Clojure function execution
   - :tool - Direct tool invocation (not yet implemented)

   Args:
     node - The leaf node map
     blackboard - Map of key -> {:key, :type, :value, :version}
     provider - ORC LLM provider keyword (for :ai executor)
     context - Additional context map (event-store, etc.)

   Returns:
     {:status :success/:failure
      :outputs {string-key value}
      :error string?
      :duration-ms int}"
  [node blackboard provider & {:keys [context options stream] :or {context {} options {}}}]
  (let [executor-type (or (:executor node) :ai)
        retry-config (:retry node)
        execution-options (merge options (:options node))
        max-node-attempts (or (get-in retry-config [:max-attempts]) 1)
        node-attempt (atom 0)
        execute-fn (fn []
                     (let [current-node-attempt (swap! node-attempt inc)]
                     (case executor-type
                       :ai (execute-ai node blackboard provider
                                       :options (assoc execution-options
                                                       :node-attempt current-node-attempt
                                                       :max-node-attempts max-node-attempts)
                                       :stream stream)
                       :code (execute-code node blackboard context)
                       :tool {:status :failure
                              :error "Tool executor not yet implemented"
                              :duration-ms 0}
                       ;; Default to AI
                       (execute-ai node blackboard provider
                                   :options (assoc execution-options
                                                   :node-attempt current-node-attempt
                                                   :max-node-attempts max-node-attempts)
                                   :stream stream))))]
    (try
      (if retry-config
        (execute-with-retry execute-fn retry-config node)
        (execute-fn))
      (finally
        (execution-budget/clear-node! (:tick-id execution-options) (:id node))))))

;; =============================================================================
;; Mock Executor (for testing without AI)
;; =============================================================================

(defn execute-leaf-mock
  "Mock executor that returns success with placeholder outputs.
   Useful for testing the behavior tree flow without AI calls."
  [node _blackboard]
  (let [start-time (System/currentTimeMillis)
        outputs (into {}
                      (map (fn [k] [k (str "mock-value-for-" k)])
                           (:writes node)))
        duration-ms (- (System/currentTimeMillis) start-time)]
    {:status :success
     :outputs outputs
     :duration-ms duration-ms}))

;; =============================================================================
;; Provider Setup
;; =============================================================================

(defn setup-providers!
  "Set up ORC LLM providers from environment variables.
   Call this at application startup."
  []
  (llm/quick-setup!))

(defn list-available-providers
  "List all registered ORC LLM providers."
  []
  (llm/list-providers))

(comment
  ;; Example usage:

  ;; 1. Setup providers (do once at app startup)
  (setup-providers!)

  ;; 2. Define a node and blackboard
  (def example-node
    {:instruction "Given the question, provide a clear and concise answer."
     :reads [:question]
     :writes [:answer]})

  (def example-blackboard
    {:question {:key :question :schema :string :value "What is 2+2?" :version 1}
     :answer {:key :answer :schema :string :value nil :version 0}})

  ;; 3. Execute
  (execute-leaf example-node example-blackboard :openrouter)
  ;; => {:status :success, :outputs {:answer "4"}, :duration-ms 1234}

  ;; 4. Or use mock for testing
  (execute-leaf-mock example-node example-blackboard)
  ;; => {:status :success, :outputs {:answer "mock-value-for-answer"}, :duration-ms 0}
  )
