(ns ai.obney.orc.gepa.core.logic
  (:require [ai.obney.grain.event-store-v3.interface :refer [->event]]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as sheet]
            [cheshire.core :as json]
            [clojure.set :as set]
            [clojure.string :as str]
            [com.brunobonacci.mulog :as u])
  (:import java.time.Instant
           java.util.concurrent.Callable
           java.util.concurrent.ExecutionException
           java.util.concurrent.FutureTask
           java.util.concurrent.TimeUnit
           java.util.concurrent.TimeoutException))

(defn sha256 [value]
  (let [bytes (.digest (java.security.MessageDigest/getInstance "SHA-256")
                       (.getBytes (pr-str value)
                                  java.nio.charset.StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and (int %) 0xff)) bytes))))

(defn snapshot-instructions
  [version]
  (letfn [(walk [node]
            (cons (select-keys node [:name :instruction])
                  (mapcat walk (:children node))))]
    (->> (walk (get-in version [:snapshot :nodes]))
         (keep (fn [{:keys [name instruction]}]
                 (when (and name instruction) [name instruction])))
         (into (sorted-map)))))

(defonce ^:private completion-registry (atom {}))

(defn unregister-completion! [optimization-id]
  (swap! completion-registry dissoc optimization-id))

(defn register-completion!
  "Register a promise for an optimization-id. Returns the promise.
   Used by optimize! with :block? true to wait for completion."
  [optimization-id]
  (let [p (promise)]
    (swap! completion-registry assoc optimization-id p)
    p))

(defn deliver-completion!
  "Deliver a result to any waiting promise for an optimization-id.
   Called by todo processors when optimization completes or fails."
  [optimization-id result]
  (when-let [p (get @completion-registry optimization-id)]
    (deliver p result)
    (unregister-completion! optimization-id)))

;; =============================================================================
;; Event Types
;; =============================================================================

(def gepa-event-types
  #{:gepa/optimization-started
    :gepa/datasets-stored
    :gepa/candidate-created
    :gepa/candidate-evaluation-started
    :gepa/candidate-evaluated
    :gepa/example-evaluated
    :gepa/frontier-updated
    :gepa/reflective-dataset-built
    :gepa/proposer-call-completed
    :gepa/task-call-completed
    :gepa/parent-minibatch-evaluation-requested
    :gepa/proposal-ready
    :gepa/winner-applied
    :gepa/mutation-proposed
    :gepa/candidate-acceptance-decision
    :gepa/subsample-evaluation-started
    :gepa/subsample-evaluated
    :gepa/merge-attempted
    :gepa/crossover-performed
    :gepa/optimization-completed
    :gepa/optimization-failed})

;; =============================================================================
;; EXACT Python GEPA Prompt Template
;; =============================================================================

(def python-gepa-prompt-template
  "EXACT copy of Python GEPA's InstructionProposalSignature.default_prompt_template.

   Placeholders:
   - <curr_param> → current instruction
   - <side_info> → formatted reflective examples"
  "I provided an assistant with the following instructions to perform a task for me:
```
<curr_param>
```

The following are examples of different task inputs provided to the assistant along with the assistant's response for each of them, and some feedback on how the assistant's response could be better:
```
<side_info>
```

Your task is to write a new instruction for the assistant.

Read the inputs carefully and identify the input format and infer detailed task description about the task I wish to solve with the assistant.

Read all the assistant responses and the corresponding feedback. Identify all niche and domain specific factual information about the task and include it in the instruction, as a lot of it may not be available to the assistant in the future. The assistant may have utilized a generalizable strategy to solve the task, if so, include that in the instruction as well.

Provide the new instructions within ``` blocks.")

(def general-rules-prompt-template
  "Optional reflection prompt for callers to pass as `:reflection-prompt-template`.

   GEPA's default template with three sentences inserted before its last line.
   GEPA's default asks the rewrite to include the niche and domain facts the
   examples show; this template asks for general rules instead of copied
   example texts, and leaves out values that each input already carries.
   Nothing selects it unless a caller passes it."
  (str/replace
    python-gepa-prompt-template
    "\n\nProvide the new instructions within ``` blocks."
    (str "\n\nThe new instruction will be used on many inputs you have not seen. "
         "Turn what the feedback shows into general rules: describe the kind of input or "
         "mistake, and do not copy these examples' exact texts, names or answers into the "
         "instruction. Include domain knowledge the inputs do not provide; leave out "
         "values that each input already provides, since they can differ from one input "
         "to the next."
         "\n\nProvide the new instructions within ``` blocks.")))

(defn field-value
  "Read an exact field first, then its string/keyword equivalent. Presence,
   including explicit nil or false, wins over the equivalent spelling."
  ([fields k] (field-value fields k nil))
  ([fields k not-found]
   (let [equivalent (cond (string? k) (keyword k)
                         (keyword? k) (subs (str k) 1))]
     (cond (contains? fields k) (get fields k)
           (and equivalent (contains? fields equivalent)) (get fields equivalent)
           :else not-found))))

(defn make-exact-match-metric
  "Create a metric function that checks for exact match on a key.

   Usage:
   (make-exact-match-metric \"answer\")
   ;; Returns 1.0 if output[\"answer\"] == expected[\"answer\"], else 0.0"
  [output-key]
  (with-meta (fn [expected actual]
    (let [exp-val (field-value expected output-key)
          act-val (field-value actual output-key)]
      (if (and exp-val act-val (= (str exp-val) (str act-val)))
        1.0
        0.0)))
    {:ai.obney.orc.gepa.core.metrics/descriptor {:kind :exact-match :configuration {:output-key output-key}}}))

(defn make-contains-metric
  "Create a metric function that checks if output contains expected.

   Usage:
   (make-contains-metric \"answer\")
   ;; Returns 1.0 if expected is substring of output, else 0.0"
  [output-key]
  (with-meta (fn [expected actual]
    (let [exp-val (str (field-value expected output-key ""))
          act-val (str (field-value actual output-key ""))]
      (if (and (seq exp-val)
               (seq act-val)
               (.contains (.toLowerCase act-val) (.toLowerCase exp-val)))
        1.0
        0.0)))
    {:ai.obney.orc.gepa.core.metrics/descriptor {:kind :contains :configuration {:output-key output-key}}}))

(defn weighted-combine
  "Combine per-dimension judge results into a single [0,1] score.

   `dimension-results` is a seq of {:dim :score :weight}. Returns the
   weight-normalized weighted mean of the scores. Returns 0.0 (never NaN) when
   there are no dimensions or the total weight is zero."
  [dimension-results]
  (let [total-weight (reduce + 0.0 (map :weight dimension-results))]
    (if (pos? total-weight)
      (/ (reduce + 0.0 (map (fn [{:keys [score weight]}]
                              (* (double weight) (double score)))
                            dimension-results))
         total-weight)
      0.0)))

(defn format-judge-feedback
  "Render the per-dimension judge results into one actionable feedback string,
   WEAKEST dimensions first (so the proposer attacks the biggest problems
   first). `dimension-results` is a seq of {:dim :score :feedback :reasoning}.

   Each line: 'dimension (0.NN): <feedback> [reasoning: <reasoning>]'.

   When EVERY dimension's feedback is blank (a score-only judge, or a judge
   that wrote none) there is no feedback to give: the result is \"\", never a
   placeholder, so GEPA's own Expected-output fallback
   (`reflective-feedback-for-instance`) fires instead of being masked."
  [dimension-results]
  (let [blank? #(str/blank? %)]
    (if (every? (comp blank? :feedback) dimension-results)
      ""
      (->> dimension-results
           (sort-by :score)
           (map (fn [{:keys [dim score feedback reasoning]}]
                  (let [fb (or (not-empty (some-> feedback str/trim)) "(no feedback)")
                        rs (not-empty (some-> reasoning str/trim))]
                    (str (name dim) " (" (format "%.2f" (double score)) "): " fb
                         (when rs (str " [reasoning: " rs "]"))))))
           (str/join "\n")))))

(defn- run-judge-dimension
  "Run one built-in judge workflow on the evidence and extract its score and
   feedback. A judge that does not produce a grade is an evaluation failure,
   never a fabricated zero."
  [context dim weight model evidence]
  (let [outcome (evaluation/run-judge context (cond-> {:type dim} model (assoc :model model)) evidence)]
    (if (= :scored (:status outcome))
      {:dim dim
       :weight weight
       :score (double (:score outcome))
       :feedback (str (or (:feedback outcome) ""))
       :reasoning ""}
      (do (u/log :ai.obney.orc.gepa.core.metrics/judge-dimension-error
                 :dim dim :reason (:reason outcome) :message (:message outcome))
          (throw (ex-info "Judge dimension did not produce a grade"
                          {:reason :judge-dimension-failed :dimension dim
                           :outcome (select-keys outcome [:status :reason :message])}))))))

(def default-judge-task
  "Default STABLE grading task the judges score the response against.

   CRITICAL: the judges must grade against the optimization GOAL, NOT the
   candidate's own instruction. If we fed the candidate instruction in as the
   judges' :instruction, instruction-following would reward Goodharting — a
   deliberately bad instruction like 'reply with banana' that the producer
   faithfully obeys would score HIGH. Grading against a stable task means a
   'banana' answer scores low (it doesn't answer the question), which is what
   lets GEPA climb from a bad seed to a good instruction.

   Override per-optimization via :judges {:weights {..} :task \"...\"}."
  "Answer the user's question helpfully, accurately, and completely.")

(defn- input-key-set
  "The set of input keys (both string and keyword forms) so we can tell the
   producer's RESPONSE apart from input fields the workflow echoes back into
   the output blackboard."
  [input]
  (if (map? input)
    (into #{} (mapcat (fn [k] [k (if (keyword? k) (name k) (keyword k))])
                      (keys input)))
    #{}))

(defn extract-response
  "Extract the producer's actual RESPONSE string from a GEPA (input, output)
   pair.

   The workflow's output map is the full blackboard — it echoes the INPUT
   fields alongside the written output(s). Picking the first string value
   blindly grabs an echoed input (e.g. the user's question), which makes every
   judge see the question as the answer and score 0. So: prefer the canonical
   answer keys, then fall back to a string output value whose key is NOT an
   input key (the genuinely-written output)."
  [input output]
  (cond
    (string? output) output
    (map? output)
    (let [in-keys (input-key-set input)]
      (or (get output "answer")     (get output :answer)
          (get output "assistant-response") (get output :assistant-response)
          (get output "response")   (get output :response)
          (get output "output")     (get output :output)
          (get output "result")     (get output :result)
          (->> output
               (filter (fn [[k v]] (and (string? v) (not (contains? in-keys k)))))
               first
               val)
          (first (filter string? (vals output)))
          (pr-str output)))
    :else (str output)))

(defn- judge-evidence
  "The evidence a judge workflow grades: the example's values for the target's
   input keys (the whole example when the keys are not known), the producer's
   response, and the STABLE grading task (NOT the candidate instruction)."
  [input output task input-keys]
  {:inputs (if (and (map? input) (seq input-keys))
             (select-keys input (map name input-keys))
             input)
   :outputs {:response (str (extract-response input output))}
   :instruction (or task default-judge-task)})

(def default-judge-weights
  "Default tier-1 weights when :judges is passed as a bare set/`true` rather
   than an explicit weight map."
  {:grounding 0.30
   :instruction-following 0.25
   :reasoning 0.20
   :completeness 0.25})

(defn- structured-judges? [judges]
  (and (map? judges) (some #(contains? judges %) [:weights :task :model :input-keys])))

(defn- judge-weights-of [judges]
  (let [raw (cond
              (structured-judges? judges) (:weights judges)
              (map? judges) judges
              (or (set? judges) (sequential? judges)) (select-keys default-judge-weights judges)
              :else default-judge-weights)]
    (if (seq raw) raw default-judge-weights)))

(defn judges-config-error
  "Why a :judges value cannot configure the built-in judges, or nil: an unknown
   dimension, a weight that is not a non-negative number, weights that sum to
   zero, or a model that is not a non-blank string."
  [judges]
  (let [weights (judge-weights-of judges)
        unknown (remove evaluation/judge-types (keys weights))
        model (when (structured-judges? judges) (:model judges))]
    (cond
      (seq unknown) (str "Unknown judge dimension " (pr-str (vec unknown))
                         "; the built-in judges are " (pr-str (vec (sort evaluation/judge-types))))
      (not (every? #(and (number? %) (not (neg? %))) (vals weights)))
      "Judge weights must be non-negative numbers"
      (not (pos? (reduce + 0.0 (vals weights)))) "Judge weights must have a positive sum"
      (and (some? model) (or (not (string? model)) (str/blank? model)))
      "The judges' model must be a non-blank string")))

(defn normalize-judge-config
  "Normalize the :judges value into {:weights {dim -> w} :task string}, with
   :model (the model every built-in judge runs on) and :input-keys when given.

   Accepts:
   - a weight map {:grounding 0.3 ..}                  (task defaults)
   - a set / seq of dims #{:grounding :reasoning}      (default weights for those)
   - {:weights {..} :task \"...\" :model \"...\"}        (explicit, with grading task and model)
   - true / nil                                        (all default)"
  [judges]
  (when-let [message (judges-config-error judges)]
    (throw (ex-info message {:reason :invalid-judges-config})))
  (let [structured (when (structured-judges? judges) judges)]
    (cond-> {:weights (judge-weights-of judges)
             :task (or (:task structured) default-judge-task)}
      (some? (:model structured)) (assoc :model (:model structured))
      (seq (:input-keys structured)) (assoc :input-keys (vec (:input-keys structured))))))

(defn make-judge-metric
  "Create a GEPA metric that grades with the built-in judge workflows.

   `judges` is the optimization's :judges config (see normalize-judge-config).
   With a `context`, the returned fn has signature (fn [input output] -> {:score
   :feedback}): it runs each weighted judge workflow, IN PARALLEL, through
   `context`, then returns the weight-normalized [0,1] :score and a weakest-first
   :feedback string joining every judge's feedback. A judge that does not grade
   fails the metric.

   Without a `context` the result only names the grading configuration: pass it
   as :metric-fn and the optimization supplies the context its judge workflows
   run in."
  ([judges]
   (let [{:keys [weights task model]} (normalize-judge-config judges)]
     (with-meta (fn [_input _output]
                  (throw (ex-info "A judge metric made without a context grades only inside an optimization; pass a context to make-judge-metric to call it directly"
                                  {:reason :judge-metric-needs-context})))
       {:ai.obney.orc.gepa.core.metrics/descriptor {:kind :judges :configuration (cond-> {:weights weights :task task} model (assoc :model model))}})))
  ([context judges]
   (let [{:keys [weights task model input-keys]} (normalize-judge-config judges)]
     (with-meta (fn judge-metric
       [input output]
       (let [evidence (judge-evidence input output task input-keys)
             futs (mapv (fn [[dim weight]]
                          [dim (future (run-judge-dimension context dim weight model evidence))])
                        weights)]
         (try
           (let [dimension-results (mapv (fn [[_dim fut]] @fut) futs)]
             {:score (weighted-combine dimension-results)
              :feedback (format-judge-feedback dimension-results)})
           (catch java.util.concurrent.ExecutionException e
             (throw (or (ex-cause e) e)))
           (finally
             (doseq [[_dim fut] futs]
               (when-not (realized? fut) (future-cancel fut)))))))
       {:ai.obney.orc.gepa.core.metrics/descriptor {:kind :judges :configuration (cond-> {:weights weights :task task} model (assoc :model model) (seq input-keys) (assoc :input-keys input-keys))}}))))

(def default-max-attempts 3)

(def default-timeout-ms 300000)

(defonce ^:private registrations (atom {}))

(defn- registration-key [context descriptor]
  (let [tenant-id (:tenant-id context)]
    (when-not (uuid? tenant-id)
      (throw (ex-info "Metric registration requires a tenant UUID"
                      {:reason :metric-tenant-required})))
    [tenant-id (:metric-id descriptor) (:revision descriptor)]))

(defn register!
  "Register a trusted two-argument custom metric for one tenant and revision.
   Call this again when rebuilding a process against a persisted descriptor."
  [context descriptor metric-fn]
  (when-not (and (= :custom (:kind descriptor))
                 (string? (:metric-id descriptor))
                 (string? (:revision descriptor))
                 (ifn? metric-fn))
    (throw (ex-info "Invalid custom metric registration"
                    {:reason :invalid-metric-registration})))
  (swap! registrations assoc (registration-key context descriptor) metric-fn)
  descriptor)

(defn prepare!
  "Prepare the serializable metric identity saved with an optimization.
   An anonymous custom function remains usable in this process, but restart
   must explicitly restore its generated identity rather than choose a default."
  [context optimization-id {:keys [metric-fn metric-id metric-revision
                                  metric-retry-safe? judges config]}]
  (let [max-attempts (get config :metric-max-attempts default-max-attempts)
        timeout-ms (get config :metric-timeout-ms default-timeout-ms)
        _ (when-not (and (pos-int? max-attempts) (pos-int? timeout-ms))
            (throw (ex-info "Metric limits must be positive integers"
                            {:reason :invalid-metric-limits})))
        factory (:ai.obney.orc.gepa.core.metrics/descriptor (meta metric-fn))
        kind (cond factory (:kind factory) metric-fn :custom judges :judges :else :default)
        descriptor {:kind kind
                    :metric-id (if (= kind :custom)
                                 (str (or metric-id (str "anonymous/" optimization-id)))
                                 (str "orc/" (name kind)))
                    :revision (str (or metric-revision "1"))
                    :configuration (if (= kind :judges)
                                     (or (:configuration factory)
                                         (normalize-judge-config judges))
                                     (or (:configuration factory) {}))
                    :retry-safe? (if (= kind :custom) (true? metric-retry-safe?) true)
                    :max-attempts max-attempts
                    :timeout-ms timeout-ms}]
    (when (= kind :custom) (register! context descriptor metric-fn))
    descriptor))

(defonce ^:private metric-fn-registry (atom {}))

(defn register-metric-fn!
  "Register a metric function for an optimization-id.
   Called by optimize! so async todo processors can look it up."
  [optimization-id metric-fn]
  (swap! metric-fn-registry assoc optimization-id metric-fn))

(defn unregister-metric-fn!
  "Remove a metric function from the registry (cleanup after optimization)."
  [optimization-id]
  (swap! metric-fn-registry dissoc optimization-id))

(defn accounting [state]
  (let [reserved (count (filter #(zero? (:attempt-count % 0)) (vals (:tasks state))))
        spent (:spent state 0) budget (:budget state 0)]
    {:spent spent :reserved reserved :budget budget :available (- budget spent reserved)}))

(defn default-metric-fn
  "Default metric: exact string match on 'answer' or 'expected' field.

   Returns 1.0 if output matches expected, 0.0 otherwise."
  [input output]
  (let [expected (or (field-value input "answer")
                     (field-value input "expected")
                     (field-value input "label"))
        missing (Object.)
        named (reduce (fn [_ k]
                        (let [v (field-value output k missing)]
                          (if (identical? missing v) missing (reduced v))))
                      missing ["answer" "output" "result"])
        actual (if (identical? missing named)
                 (when (= 1 (count output)) (first (vals output)))
                 named)]
    (if (and expected actual)
      (if (= (str expected) (str actual))
        1.0
        (if (and (string? actual)
                 (string? expected)
                 (.contains (.toLowerCase (str actual))
                            (.toLowerCase (str expected))))
          0.7
          0.0))
      0.0)))

(defn get-metric-fn
  "Get the registered metric function for an optimization-id.
   Returns nil if not registered (processors fall back to default-metric-fn)."
  [optimization-id]
  (get @metric-fn-registry optimization-id))

(defn stable-call-id
  [& parts]
  (java.util.UUID/nameUUIDFromBytes
    (.getBytes (pr-str (vec parts)) java.nio.charset.StandardCharsets/UTF_8)))

(defn unabsorbed-failures
  "The failed steps of a run family that caused the run not to complete.
   A fallback tries its branches in order, so two kinds of failure beneath it
   are the design and not a cause:
   - a failure the fallback absorbed: it went on to succeed after the failure,
     whether the failing step is in the fallback's own run or in a run a
     delegate beneath it started;
   - a guard that did not hold: a condition's failure, or the same text carried
     up by the composite around it, in a branch the fallback moved past.
   `family` is the run family's entries in completion order (ORC's
   get-execution-family); `nodes-by-sheet` maps a workflow's id to its nodes by
   id, each node carrying :parent-id and, for a composite, :children-ids."
  [family nodes-by-sheet]
  (let [ticks (reduce (fn [acc {:keys [tick-id sheet-id parent-tick-id spawned-by-node-id]}]
                        (assoc acc tick-id {:sheet-id sheet-id :parent-tick-id parent-tick-id
                                            :spawned-by spawned-by-node-id}))
                      {} family)
        node-of (fn [[tick-id node-id]]
                  (get-in nodes-by-sheet [(get-in ticks [tick-id :sheet-id]) node-id]))
        succeeded-after (reduce (fn [acc {:keys [tick-id node-id node-type status event-id]}]
                                  (if (and (= :fallback node-type) (#{:success :partial} status))
                                    (update acc [tick-id node-id] (fnil conj []) (str event-id))
                                    acc))
                                {} family)
        guard-messages (into #{} (comp (filter #(and (= :condition (:node-type %)) (:failure %)))
                                       (keep #(get-in % [:failure :message])))
                             family)
        parent-of (fn [[tick-id node-id :as at]]
                    (if-let [parent-id (:parent-id (node-of at))]
                      [tick-id parent-id]
                      (let [{:keys [parent-tick-id spawned-by]} (get ticks tick-id)]
                        (when (and parent-tick-id spawned-by) [parent-tick-id spawned-by]))))
        absorbed? (fn [{:keys [tick-id node-id event-id] :as entry}]
                    (let [guard? (or (= :condition (:node-type entry))
                                     (contains? guard-messages (get-in entry [:failure :message])))]
                      (loop [child [tick-id node-id]
                             at (parent-of [tick-id node-id])]
                        (cond
                          (nil? at) false
                          (some #(pos? (compare % (str event-id))) (get succeeded-after at)) true
                          (and guard?
                               (= :fallback (:type (node-of at)))
                               (not= (second child) (peek (vec (:children-ids (node-of at)))))
                               (= (first child) (first at))) true
                          :else (recur at (parent-of at))))))]
    (into [] (filter #(and (or (:failure %) (#{:failure :timeout} (:status %)))
                           (not (absorbed? %))))
          family)))

(defn running-steps
  "The steps a cut-off run family was in: the model, code and delegate steps
   that started and had not completed, from the `:sheet/node-execution-started`
   and `:sheet/node-execution-completed` events of its runs. Leaf steps come
   first; a delegate is named only when no leaf step was running. Each is
   {:node-name :sheet-id :node-id :type}. `nodes-by-sheet` maps a workflow's id
   to its nodes by id."
  [events nodes-by-sheet]
  (let [started (filter #(= :sheet/node-execution-started (:event/type %)) events)
        completed-at (reduce (fn [acc e]
                               (update acc [(:tick-id e) (:node-id e)]
                                       (fn [latest] (let [id (str (:event/id e))] (if (and latest (pos? (compare latest id))) latest id)))))
                             {} (filter #(= :sheet/node-execution-completed (:event/type %)) events))
        running (->> started
                     (filter #(pos? (compare (str (:event/id %))
                                             (get completed-at [(:tick-id %) (:node-id %)] ""))))
                     (keep (fn [e]
                             (let [node (get-in nodes-by-sheet [(:sheet-id e) (:node-id e)])]
                               (when node
                                 {:node-name (:name node) :sheet-id (:sheet-id e)
                                  :node-id (:node-id e) :type (:type node)}))))
                     distinct)
        composite? #{:sequence :fallback :parallel :map-each}
        leaves (remove #(or (composite? (:type %)) (= :delegate (:type %))) running)]
    (vec (if (seq leaves)
           leaves
           (filter #(= :delegate (:type %)) running)))))

(defn root-tick-id
  "The identity of a tree run's root execution, derived from the run so that
   starting it again, or looking for it after a restart, finds the same one."
  [optimization-id]
  (stable-call-id :gepa/tree-root optimization-id))

(defn unusable-metric
  "The failure of a step whose metric produced no grade."
  [outcome]
  (ex-info (str "The metric produced no grade: "
                (name (or (:reason outcome) (:status outcome)))
                (when-let [message (get-in outcome [:error :message])]
                  (str ": " message))
                (when-let [metric-id (:metric-id outcome)]
                  (str " (" metric-id (when-let [revision (:revision outcome)]
                                         (str " revision " revision)) ")")))
           {:outcome outcome}))

(defn resolve-metric
  "Resolve the original metric; returned functions retain the two-argument API."
  [context descriptor]
  (case (:kind descriptor)
    :exact-match
    {:status :ready
     :metric-fn (make-exact-match-metric
                  (get-in descriptor [:configuration :output-key]))}
    :contains
    {:status :ready
     :metric-fn (make-contains-metric
                  (get-in descriptor [:configuration :output-key]))}
    :judges
    {:status :ready
     :metric-fn (make-judge-metric context (:configuration descriptor))}
    :default
    {:status :ready
     :metric-fn default-metric-fn}
    :custom
    (if-let [f (get @registrations (registration-key context descriptor))]
      {:status :ready :metric-fn f}
      {:status :recovery-required
       :reason :metric-registration-missing
       :metric-id (:metric-id descriptor)
       :revision (:revision descriptor)})
    {:status :recovery-required
     :reason :metric-descriptor-missing-or-unsupported}))

(defn retry-allowed?
  "Whether the durable caller may admit another attempt. This does not reserve
   budget, claim ownership, invoke a metric, or authorize retrying a tree."
  [descriptor completed-attempts outcome]
  (boolean
    (and (true? (:retry-safe? descriptor))
         (pos-int? completed-attempts)
         (< completed-attempts (:max-attempts descriptor default-max-attempts))
         (#{:failed :unknown} (:status outcome)))))

(defn- run-bounded
  [thunk timeout-ms]
  (let [task (FutureTask. ^Callable (bound-fn [] (thunk)))
        worker (doto (Thread. task "orc-gepa-metric")
                 (.setDaemon true))]
    (.start worker)
    (try
      (.get task (long timeout-ms) TimeUnit/MILLISECONDS)
      (catch ExecutionException e
        (throw (or (.getCause e) e)))
      (finally
        (when-not (.isDone task) (.cancel task true))))))

(defn invoke-once!
  "Invoke the identified metric once. The durable caller owns retry admission.
   :gepa/metric-runner can inject (fn [thunk timeout-ms] raw-result) for tests;
   its default executes on a bound daemon worker with a finite wait. A timeout
   is an unknown outcome, not a zero grade or evidence of remote cancellation."
  [context descriptor input output]
  (let [{:keys [status metric-fn] :as resolved} (resolve-metric context descriptor)]
    (if (= :ready status)
      (try
        (let [runner (or (:gepa/metric-runner context) run-bounded)
              raw (runner #(metric-fn input output) (:timeout-ms descriptor))
              result (if (number? raw) {:score (double raw) :feedback nil} raw)
              score (:score result)]
          (if (and (map? result) (number? score)
                   (Double/isFinite (double score)) (<= 0.0 score 1.0)
                   (or (nil? (:feedback result)) (string? (:feedback result))))
            {:status :completed :result (assoc result :score (double score))}
            {:status :failed :reason :invalid-metric-result}))
        (catch TimeoutException _
          {:status :unknown :reason :metric-timeout
           :timeout-ms (:timeout-ms descriptor)})
        (catch InterruptedException _
          (.interrupt (Thread/currentThread))
          {:status :unknown :reason :metric-interrupted})
        (catch Exception e
          {:status :failed :reason :metric-error
           :error {:class (.getName (class e)) :message (ex-message e)}}))
      resolved)))

(defn normalize-usage
  "Token usage as recorded in durable evidence. A cost the provider reported is
   kept (as a double); an absent cost is never invented."
  [usage]
  (let [cost (:cost usage)]
    (cond-> {:prompt-tokens (int (or (:prompt-tokens usage) (:prompt_tokens usage) 0))
             :completion-tokens (int (or (:completion-tokens usage) (:completion_tokens usage) 0))
             :total-tokens (int (or (:total-tokens usage) (:total_tokens usage) 0))}
      (number? cost) (assoc :cost (double cost)))))

(defn score+feedback-of
  "Normalize a metric-fn return value into {:score double :feedback string-or-nil}.

   The judge metric returns {:score :feedback}; the structural metrics
   (exact-match/contains) and user metric-fns return a bare number. This
   unifies both so the evaluation path can carry per-example judge feedback
   when it is available, and nil otherwise (back-compat)."
  [metric-result]
  (if (map? metric-result)
    {:score (double (or (:score metric-result) 0.0))
     :feedback (:feedback metric-result)}
    {:score (double (or metric-result 0.0))
     :feedback nil}))

;; =============================================================================
;; ReflectiveExample Structure - Matches Python TypedDict
;; =============================================================================

(defn make-reflective-example
  "Create a ReflectiveExample matching Python's TypedDict structure.

   Arguments:
   - inputs: Map of input field names to values
   - generated-outputs: Map of output field names to values, OR error string
   - feedback: Feedback text for the LLM

   Returns:
   {:Inputs {...}
    :Generated-Outputs {...} or \"error message\"
    :Feedback \"...\"}"
  [inputs generated-outputs feedback]
  {"Inputs" inputs
   "Generated Outputs" generated-outputs
   "Feedback" feedback})

(defn legacy-score-feedback
  "The score-only feedback string GEPA used before judge feedback was threaded
   through. Kept as the back-compat fallback for candidates evaluated by a
   structural/user metric-fn (no per-example judge feedback)."
  [score expected]
  (str "The response scored " (format "%.2f" (double score))
       " on this example. "
       "Expected: " expected ". "
       "Please improve the instruction to handle "
       "this type of input better."))

(defn reflective-feedback-for-instance
  "Choose the feedback to put in a reflective example for one instance.

   Prefers the candidate's RICH per-instance judge feedback (the judges'
   weakest-first :feedback/:reasoning) so the proposer sees WHY it scored low.
   Falls back to the legacy score-string when no rich feedback is present
   (blank or absent), preserving back-compat for non-judge metrics."
  [feedbacks instance-id score expected]
  (let [rich (get feedbacks instance-id)]
    (if (and rich (not (str/blank? rich)))
      rich
      (legacy-score-feedback score expected))))

(defn build-reflective-dataset
  "Build reflective examples from the parent's evaluation on its TRAINING
   minibatch. Pure: it reads nothing but its arguments.

   `trainset` is the training examples, `indices` the training indices of the
   minibatch, and `parent-result` the parent's evaluation on them:
   {:scores [score ...]            ;; positional, one per index
    :outputs {index -> output-map} ;; keyed by TRAINING index
    :feedbacks {index -> string}}  ;; keyed by TRAINING index
   Each example's inputs, generated output and feedback therefore belong to
   one and the same training example. Examples scoring below perfect come
   first; an example without a numeric score (failed or unknown evaluation)
   is never included.

   Returns Python GEPA-compatible ReflectiveExample format:
   {\"Inputs\" {...}, \"Generated Outputs\" {...}, \"Feedback\" \"...\"}

   The feedback is the judges' rich, weakest-first feedback when the metric
   supplied it, else the legacy score string. The generated output is the
   parent's actual answer for that example, `{}` when none was recorded."
  [trainset indices {:keys [scores outputs feedbacks]}]
  (let [entries (for [[index score] (map vector indices scores)
                      :when (number? score)
                      :let [input (nth trainset index)
                            expected (or (field-value input "answer")
                                         (field-value input "expected")
                                         (field-value input "label")
                                         "")
                            perfect? (>= score 1.0)
                            feedback (if (and perfect? (str/blank? (get feedbacks index)))
                                       (str "The response scored "
                                            (format "%.2f" (double score))
                                            " on this example: it met the expectation.")
                                       (reflective-feedback-for-instance
                                         feedbacks index score expected))]]
                  {:perfect? perfect?
                   :example (make-reflective-example
                              input (get outputs index {}) feedback)})]
    (u/log :ai.obney.orc.gepa.core.todo-processors/building-reflective-dataset
           :num-examples (count entries)
           :num-rich-feedbacks (count feedbacks)
           :num-outputs (count outputs))
    (->> (concat (remove :perfect? entries) (filter :perfect? entries))
         (mapv :example))))

(defn extract-instruction-from-response
  "Extract instruction from ``` blocks, matching Python GEPA's logic.

   Python implementation:
   1. Find first and last ``` positions
   2. If they're the same or overlap, handle incomplete blocks
   3. Skip optional language specifier after opening ```
   4. Return stripped content between blocks"
  [lm-out]
  (let [start (str/index-of lm-out "```")
        end (str/last-index-of lm-out "```")]
    (cond
      (nil? start)
      (str/trim lm-out)

      (or (nil? end) (>= (+ start 3) end))
      (let [stripped (str/trim lm-out)]
        (cond
          (str/starts-with? stripped "```")
          (let [after-opening (subs stripped 3)]
            (if-let [newline-idx (str/index-of after-opening "\n")]
              (str/trim (subs after-opening (inc newline-idx)))
              (str/trim after-opening)))

          (str/ends-with? stripped "```")
          (str/trim (subs stripped 0 (- (count stripped) 3)))

          :else
          stripped))

      :else
      (let [content (subs lm-out (+ start 3) end)]
        (if-let [newline-idx (str/index-of content "\n")]
          (let [first-line (subs content 0 newline-idx)]
            (if (and (seq first-line)
                     (not (str/includes? first-line " ")))
              (str/trim (subs content (inc newline-idx)))
              (str/trim content)))
          (str/trim content))))))

(defn validate-prompt-template
  "Validate that prompt template contains required placeholders.
   Matches Python's InstructionProposalSignature.validate_prompt_template"
  [template]
  (when template
    (let [required-placeholders ["<curr_param>" "<side_info>"]
          missing (remove #(str/includes? template %) required-placeholders)]
      (when (seq missing)
        (throw (ex-info (str "Missing placeholder(s) in prompt template: "
                             (str/join ", " missing))
                        {:missing missing}))))))

(defn render-proposal-prompt
  "Render the proposal prompt with placeholders filled in.

   Arguments:
   - current-instruction: The current instruction text
   - formatted-examples: Pre-formatted reflective examples string
   - prompt-template: Optional custom template (uses default if nil)"
  ([current-instruction formatted-examples]
   (render-proposal-prompt current-instruction formatted-examples nil))
  ([current-instruction formatted-examples prompt-template]
   (let [template (or prompt-template python-gepa-prompt-template)]
     (validate-prompt-template template)
     (-> template
         (str/replace "<curr_param>" current-instruction)
         (str/replace "<side_info>" formatted-examples)))))

(defn propose-new-instruction
  "Propose a new instruction using the EXACT Python GEPA method.

   This function can be called directly without needing the ORC workflow,
   which is useful for integration into the todo processors.

   Arguments:
   - llm-fn: Function that takes a prompt and returns LLM response
   - current-instruction: The instruction to improve
   - formatted-examples: Pre-formatted reflective examples string
   - prompt-template: Optional custom template for this component

   Returns:
   {:proposed-instruction \"extracted instruction\"
    :raw-response \"full LLM response\"}"
  [llm-fn current-instruction formatted-examples & {:keys [prompt-template]}]
  (u/log :ai.obney.orc.gepa.core.proposer/proposing-new-instruction
         :instruction-length (count current-instruction)
         :examples-length (count formatted-examples))

  (let [prompt (render-proposal-prompt current-instruction
                                       formatted-examples
                                       prompt-template)
        response (llm-fn prompt)
        extracted (extract-instruction-from-response response)]

    (u/log :ai.obney.orc.gepa.core.proposer/instruction-proposed
           :extracted-length (count extracted))

    {:proposed-instruction extracted
     :raw-response response}))

(defn render-value
  "Render a value as markdown, matching Python's render_value logic.

   - Images are replaced with [IMAGE-N] placeholders (not applicable in Clojure)
   - Dicts become nested headers
   - Lists become numbered items
   - Other values are stringified

   Arguments:
   - value: The value to render
   - level: Markdown header depth (default 3)

   Returns:
   Formatted string"
  ([value] (render-value value 3))
  ([value level]
   (cond
     (map? value)
     (if (empty? value)
       "\n"
       (str/join
         (for [[k v] value]
           (str (apply str (repeat level "#")) " " (name k) "\n"
                (render-value v (min (inc level) 6))))))

     (sequential? value)
     (if (empty? value)
       "\n"
       (str/join
         (map-indexed
           (fn [i item]
             (str (apply str (repeat level "#")) " Item " (inc i) "\n"
                  (render-value item (min (inc level) 6))))
           value)))

     :else
     (str (str/trim (str value)) "\n\n"))))

(defn convert-sample-to-markdown
  "Convert a single ReflectiveExample to markdown.

   Matches Python's convert_sample_to_markdown function.

   Arguments:
   - sample: Map with 'Inputs', 'Generated Outputs', 'Feedback' keys
   - example-num: 1-based example number

   Returns:
   Formatted markdown string"
  [sample example-num]
  (let [sb (StringBuilder.)]
    (.append sb (str "# Example " example-num "\n"))
    (doseq [[k v] sample]
      (.append sb (str "## " k "\n"))
      (.append sb (render-value v 3)))
    (.toString sb)))

(defn format-reflective-examples
  "Format a list of ReflectiveExamples as markdown.

   Matches Python's format_samples function from instruction_proposal.py.

   Arguments:
   - examples: Sequence of ReflectiveExample maps

   Returns:
   Formatted markdown string with all examples"
  [examples]
  (->> examples
       (map-indexed (fn [idx sample]
                      (convert-sample-to-markdown sample (inc idx))))
       (str/join "\n\n")))

(defn sha256-string
  [s]
  (let [digest (.digest (java.security.MessageDigest/getInstance "SHA-256")
                        (.getBytes (str s) java.nio.charset.StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and (int %) 0xff)) digest))))

;; =============================================================================
;; LLM Function for Instruction Proposal
;; =============================================================================

(def ^:dynamic *predict-reflection*
  "Provider call used for a GEPA reflection proposal."
  #'llm/predict)

(defn make-llm-fn
  "Create the reflection LLM function (prompt) -> response-string for the
   instruction proposer.

   Calls the reflection model through llm/predict with
   :use-function-calling? true. This is REQUIRED for structured-output
   reflection models such as gemini-3-flash-preview (whose default
   function-calling is off); a raw chat-completion call returns malformed /
   empty output for those models. The single typed :response output field
   carries the proposer's full text (the proposer then extracts the
   instruction from its ``` block), per the validated reference harness."
  ([context model-name]
   (make-llm-fn context model-name nil))
  ([context model-name completed!]
  (let [provider (or (:llm-provider context) :openrouter)
        module {:inputs [{:name :prompt :spec :string
                          :description "the full proposer prompt"}]
                :outputs [{:name :response :spec :string
                           :description "the full response to the prompt"}]
                :instructions (str "Respond to the prompt exactly as it asks. "
                                   "When it asks for a new instruction in a ``` block, "
                                   "include the full new instruction inside a ``` block.")}]
    (fn [prompt]
      (u/log :ai.obney.orc.gepa.core.todo-processors/calling-llm :model model-name :prompt-length (count prompt))
      (let [result (*predict-reflection* provider module {:prompt prompt}
                     (merge (:gepa/reflection-options context)
                            {:model model-name
                             :use-function-calling? true
                             :validate? false
                             :with-metadata? true}))
            outputs (or (:outputs result) result)
            response (str (:response outputs))]
        (when completed!
          (completed! {:call-id (random-uuid)
                       :provider provider
                       :model (or (:model result) model-name)
                       :usage (normalize-usage (:usage result))
                       :prompt prompt
                       :response response
                       :prompt-sha256 (sha256-string prompt)
                       :response-sha256 (sha256-string response)}))
        (u/log :ai.obney.orc.gepa.core.todo-processors/llm-response-received :response-length (count response))
        response)))))

(defn- format-parse-failure
  "Format a parse failure message matching Python's FailedPrediction handling.

   Python format:
   \"Couldn't parse the output as per the expected output format. The model's raw response was:
   ```
   {raw_response}
   ```\""
  [raw-response]
  (str "Couldn't parse the output as per the expected output format. "
       "The model's raw response was:\n"
       "```\n"
       raw-response "\n"
       "```\n\n"))

(defn build-reflective-example
  "Build a single ReflectiveExample from evaluation data.

   Arguments:
   - inputs: Map of input field names to values
   - outputs: Map of output field names to values, or nil for failures
   - raw-response: Raw LLM response (for parse failures)
   - feedback-fn: Function that generates feedback from (inputs, outputs, expected)
   - expected: Expected outputs for comparison

   Returns:
   ReflectiveExample map"
  [{:keys [inputs outputs raw-response feedback-fn expected parse-failed?]}]
  (let [
        formatted-inputs (into {}
                           (map (fn [[k v]]
                                  [(if (keyword? k) (name k) (str k))
                                   (if (string? v) v (json/generate-string v))])
                                inputs))

        formatted-outputs (if parse-failed?
                            (format-parse-failure raw-response)
                            (into {}
                              (map (fn [[k v]]
                                     [(if (keyword? k) (name k) (str k))
                                      (if (string? v) v (str v))])
                                   outputs)))

        feedback (if parse-failed?
                   "Your output failed to parse. Please follow the expected output format."
                   (if feedback-fn
                     (feedback-fn {:inputs inputs
                                   :outputs outputs
                                   :expected expected})
                     "No feedback provided."))]

    (make-reflective-example formatted-inputs formatted-outputs feedback)))

;; =============================================================================
;; ORC-Specific Helpers
;; =============================================================================

(defn orc-trace->reflective-data
  "Convert an ORC execution trace to reflective dataset format.

   ORC traces have structure:
   {:nodes {\"node-name\" {:inputs {...} :outputs {...}}
            ...}
    :blackboard {...}
    :status :success/:failure}

   Arguments:
   - trace: ORC execution trace
   - component-name: Name of the LLM node
   - expected: Expected outputs
   - feedback-fn: Function to generate feedback

   Returns:
   ReflectiveExample or nil if component not in trace"
  [trace component-name expected feedback-fn]
  (when-let [node-data (get-in trace [:nodes component-name])]
    (let [{:keys [inputs outputs status raw-response]} node-data
          parse-failed? (= status :parse-failure)]
      (build-reflective-example
        {:inputs inputs
         :outputs outputs
         :raw-response raw-response
         :parse-failed? parse-failed?
         :expected expected
         :feedback-fn feedback-fn}))))

(defn build-orc-reflective-dataset
  "Build reflective dataset from ORC evaluation results.

   Arguments:
   - evaluation-results: Sequence of {:trace, :inputs, :expected, :score} maps
   - components: List of LLM node names
   - feedback-fns: Map of component-name → feedback-fn

   Returns:
   Map of component-name → formatted-examples-string (ready for proposer)"
  [evaluation-results components feedback-fns]
  (let [raw-dataset
        (reduce
          (fn [dataset {:keys [trace inputs expected]}]
            (reduce
              (fn [d component]
                (if-let [example (orc-trace->reflective-data
                                   trace
                                   component
                                   expected
                                   (get feedback-fns component))]
                  (update d component (fnil conj []) example)
                  d))
              dataset
              components))
          {}
          evaluation-results)]

    (into {}
      (map (fn [[component examples]]
             [component (format-reflective-examples examples)])
           raw-dataset))))

(defn is-dominated?
  "Check if program y is dominated by other programs.

   EXACT match to Python's is_dominated function.

   A program y is dominated if for EVERY front that y appears in,
   at least one program from the 'programs' set also appears in that front.

   This means y has no 'unique' contribution - all instances where y is best
   are also covered by other programs.

   Arguments:
   - y: The program index to check
   - programs: Set of other program indices to compare against
   - pareto-front-mapping: Map of {instance-id -> #{program-ids that are best}}

   Returns true if y is dominated."
  [y programs pareto-front-mapping]
  (let [
        y-fronts (->> (vals pareto-front-mapping)
                      (filter #(contains? % y)))]
    (if (empty? y-fronts)
      true
      (every?
        (fn [front]
          (some #(contains? programs %) front))
        y-fronts))))

(defn remove-dominated-programs
  "Remove dominated programs from the Pareto front.

   EXACT match to Python's remove_dominated_programs function.

   Iteratively removes programs whose best-at instances are all
   also best-at by other programs. The order of removal is determined
   by scores (lowest first) to preserve higher-scoring programs.

   Arguments:
   - pareto-front-mapping: Map of {instance-id -> #{program-ids that are best}}
   - scores: Optional sequence of scores indexed by program-id (nil uses uniform)

   Returns:
   New pareto-front-mapping with dominated programs removed."
  ([pareto-front-mapping]
   (remove-dominated-programs pareto-front-mapping nil))
  ([pareto-front-mapping scores]
   (u/log :ai.obney.orc.gepa.core.pareto/remove-dominated-programs-start
          :num-instances (count pareto-front-mapping))

   (let [
         freq (reduce
                (fn [f front]
                  (reduce
                    (fn [f' p]
                      (update f' p (fnil inc 0)))
                    f
                    front))
                {}
                (vals pareto-front-mapping))

         programs (keys freq)
         score-map (if scores
                     (into {} (map-indexed (fn [i s] [i s]) scores))
                     (zipmap programs (repeat 1)))
         sorted-programs (sort-by #(get score-map % 0) programs)]

     (loop [dominated #{}
            remaining (vec sorted-programs)
            found-to-remove true]
       (if-not found-to-remove
         (let [dominators (set/difference (set sorted-programs) dominated)]
           (u/log :ai.obney.orc.gepa.core.pareto/remove-dominated-programs-done
                  :num-dominators (count dominators)
                  :num-dominated (count dominated))
           (into {}
             (map (fn [[instance-id front]]
                    [instance-id (set/intersection front dominators)])
                  pareto-front-mapping)))

         (let [result
               (reduce
                 (fn [_ y]
                   (when-not (dominated y)
                     (let [other-progs (set/difference
                                         (set remaining)
                                         #{y}
                                         dominated)]
                       (when (is-dominated? y other-progs pareto-front-mapping)
                         (reduced {:found y})))))
                 nil
                 remaining)]
           (if result
             (recur (conj dominated (:found result))
                    remaining
                    true)
             (recur dominated remaining false))))))))

(defn find-dominator-programs
  "Find the non-dominated programs in the Pareto front.

   EXACT match to Python's find_dominator_programs function.

   Arguments:
   - pareto-front-mapping: Map of {instance-id -> #{program-ids}}
   - agg-scores: Sequence of aggregate scores indexed by program-id

   Returns:
   Vector of program-ids that are dominators (non-dominated)."
  [pareto-front-mapping agg-scores]
  (let [filtered-mapping (remove-dominated-programs pareto-front-mapping agg-scores)
        uniq-progs (->> (vals filtered-mapping)
                        (mapcat identity)
                        set)]
    (vec uniq-progs)))

(defn select-program-candidate-from-pareto-front
  "Select a candidate from the Pareto front for mutation.

   EXACT match to Python's select_program_candidate_from_pareto_front function.

   1. Remove dominated programs from the front
   2. Count frequency of each program in the filtered front
   3. Sample weighted by frequency (more instances = more likely)

   Arguments:
   - pareto-front-mapping: Map of {instance-id -> #{program-ids}}
   - agg-scores: Sequence of aggregate scores indexed by program-id
   - rng: Random number generator (java.util.Random or function)

   Returns:
   Selected program index."
  [pareto-front-mapping agg-scores rng]
  (let [
        filtered-mapping (remove-dominated-programs pareto-front-mapping agg-scores)

        freq (reduce
               (fn [f front]
                 (reduce
                   (fn [f' prog-idx]
                     (update f' prog-idx (fnil inc 0)))
                   f
                   front))
               {}
               (vals filtered-mapping))

        sampling-list (mapcat
                        (fn [[prog-idx frequency]]
                          (repeat frequency prog-idx))
                        freq)]

    (u/log :ai.obney.orc.gepa.core.pareto/select-from-pareto-front
           :num-candidates (count freq)
           :sampling-list-size (count sampling-list))

    (when (empty? sampling-list)
      (throw (ex-info "No Pareto programs survived filtering"
                      {:filtered-mapping filtered-mapping})))

    (let [idx (if (fn? rng)
                (rng (count sampling-list))
                (.nextInt ^java.util.Random rng (count sampling-list)))]
      (nth (vec sampling-list) idx))))

(defn select-component-round-robin
  "Select which component to mutate using round-robin.

   EXACT match to Python's RoundRobinReflectionComponentSelector.

   Each candidate maintains its own 'next predictor to update' index.
   This ensures all components get mutated over time.

   Arguments:
   - candidate-idx: Index of the candidate being mutated
   - component-names: Vector of component names
   - round-robin-state: Map of {candidate-idx -> next-predictor-idx}

   Returns:
   {:component selected-component-name
    :new-state updated-round-robin-state}"
  [candidate-idx component-names round-robin-state]
  (let [pid (get round-robin-state candidate-idx 0)
        num-components (count component-names)
        next-pid (mod (inc pid) num-components)
        selected (nth component-names pid)]
    {:component selected
     :new-state (assoc round-robin-state candidate-idx next-pid)}))

(defn idxmax
  "Return the index of the maximum value in a sequence.

   EXACT match to Python's idxmax function."
  [scores]
  (let [indexed (map-indexed vector scores)
        max-val (apply max scores)]
    (first (first (filter #(= (second %) max-val) indexed)))))

;; =============================================================================
;; ORC Workflow Definition - Single LLM Node
;; =============================================================================

(def instruction-proposer-workflow
  "ORC workflow for GEPA instruction proposal.

   This is a single-LLM-node workflow that matches Python GEPA exactly.
   The prompt template is injected at execution time via the instruction.

   Inputs:
   - current-instruction: The instruction being optimized
   - reflective-examples: Markdown-formatted examples with feedback

   Outputs:
   - proposed-instruction: New instruction within ``` blocks"
  (sheet/workflow "gepa-instruction-proposer"
    (sheet/blackboard
      {:current-instruction [:string {:description "Current instruction to improve"}]
       :reflective-examples [:string {:description "Markdown-formatted examples with Inputs, Generated Outputs, and Feedback"}]
       :proposed-instruction [:string {:description "New instruction within ``` blocks"}]})

    (sheet/llm "propose"
      :model "anthropic/claude-sonnet-4"
      :instruction python-gepa-prompt-template
      :reads [:current-instruction :reflective-examples]
      :writes [:proposed-instruction])))

;; =============================================================================
;; Workflow Builder
;; =============================================================================

(defn build-proposer-workflow!
  "Build the instruction proposer workflow.

   Returns the sheet-id of the built workflow."
  [context]
  (u/log :ai.obney.orc.gepa.core.proposer/building-proposer-workflow)
  (sheet/build-workflow! context instruction-proposer-workflow))

(defn due? [state now]
  (and (not (:terminal? state))
       (some (fn [[_ {:keys [boundary tasks]}]]
               (when-not (contains? (:completed-boundaries state) boundary)
                 (let [current (keep #(get-in state [:tasks (:call-id %)]) tasks)
                       healthy? (some #(and (not= :completed (:status %))
                                            (:lease-expires-at %)
                                            (.isAfter (Instant/parse (:lease-expires-at %)) now))
                                      current)]
                   (not healthy?))))
             (:boundaries state))))

;; =============================================================================
;; Default Configuration
;; =============================================================================

(def default-config
  {:max-metric-calls 50
   :reflection-minibatch-size 3
   :reflection-lm "anthropic/claude-sonnet-4"
   :use-merge true
   :crossover-rate 0.3})

(defn merge-config
  "Merge user config with defaults."
  [user-config]
  (merge default-config user-config))

;; =============================================================================
;; Start Optimization
;; =============================================================================

(defn invalid-reflection-template
  "The reason a reflection prompt template is unusable, or nil. Every template,
   whether given for all components or for one, must carry both placeholders; a
   bad one is refused before any evaluation."
  [template]
  (let [templates (cond (nil? template) []
                        (string? template) [template]
                        (map? template) (vals template)
                        :else [:ai.obney.orc.gepa.core.commands/invalid])]
    (some (fn [t]
            (try (if (string? t)
                   (do (validate-prompt-template t) nil)
                   "Reflection prompt template must be a string or a map of component name to string")
                 (catch Exception e (.getMessage e))))
          templates)))

(defn same-admitted-boundaries? [events boundary expected]
  (= expected
     (into #{} (keep (fn [event]
                       (when (and (= :gepa/task-boundary-opened (:event/type event))
                                  (= boundary (:boundary event)))
                         (:boundary-id event)))) events)))

(defn managed-call? [events call-id]
  (some #(and (= :gepa/task-boundary-opened (:event/type %))
              (some (fn [task] (= call-id (:call-id task))) (:tasks %)))
        events))

;; =============================================================================
;; Complete Optimization
;; =============================================================================

(defn ready-unpublished-comparison? [state config]
  (some (fn [[boundary entries]]
          (let [manifest (mapcat :tasks entries)
                tasks (map #(get-in state [:tasks (:call-id %)]) manifest)
                roles (group-by :role tasks)
                parents (:subsample-parent roles)
                proposals (:subsample-proposed roles)
                ready? (case (:kind boundary)
                         :candidate true
                         :subsample
                         (or (and (seq parents) (seq proposals)
                                  (= (frequencies (map :example-index parents))
                                     (frequencies (map :example-index proposals))))
                             (and (seq parents) (empty? proposals)
                                  (get config :skip-perfect-score true)
                                  (every? #(= 1.0 (get-in % [:result :score])) parents)))
                         false)]
            (and ready?
                 (not (contains? (:completed-boundaries state) boundary))
                 (seq manifest)
                 (every? #(= :completed (:status %)) tasks))))
        (group-by :boundary (vals (:boundaries state)))))

(def event-types
  #{:gepa/optimization-started :gepa/optimization-completed :gepa/optimization-failed
    :gepa/candidate-evaluated :gepa/subsample-evaluated
    :gepa/task-boundary-opened :gepa/task-claimed :gepa/task-lease-renewed
    :gepa/task-attempt-dispatched :gepa/task-workflow-completed :gepa/task-metric-started
    :gepa/task-finished :gepa/task-call-completed :gepa/task-recovery-required
    :gepa/task-adopted :gepa/task-adoption-blocked})

(defn reduce-event [state event]
  (let [call-id (:call-id event)]
    (case (:event/type event)
      :gepa/optimization-started
      {:optimization-id (:optimization-id event) :budget (get-in event [:config :max-metric-calls])
       :spent 0 :tasks {} :boundaries {}}
      (:gepa/optimization-completed :gepa/optimization-failed)
      (assoc state :terminal? true)
      :gepa/task-boundary-opened
      (assoc-in state [:boundaries (:boundary-id event)]
                (select-keys event [:boundary :tasks]))
      :gepa/task-adoption-blocked
      (assoc-in state [:adoption-issues (:boundary-id event)]
                (select-keys event [:boundary-id :call-id :reason :source-event-ids]))
      :gepa/task-claimed
      (let [manifest (get-in state [:boundaries (:boundary-id event) :tasks])
            entry (some #(when (= call-id (:call-id %)) %) manifest)]
        (assoc-in state [:tasks call-id]
                  (merge entry {:status :claimed :attempt-count 0}
                         (get-in state [:tasks call-id])
                         (select-keys event [:boundary-id :owner-id :epoch :lease-expires-at]))))
      :gepa/task-lease-renewed
      (assoc-in state [:tasks call-id :lease-expires-at] (:lease-expires-at event))
      :gepa/task-attempt-dispatched
      (-> state
          (update :spent inc)
          (assoc-in [:tasks call-id :status] (if (= :metric (:attempt-kind event)) :workflow-completed :running))
          (assoc-in [:tasks call-id :metric-started?] false)
          (update-in [:tasks call-id] dissoc :recovery-reason)
          (assoc-in [:tasks call-id :attempt-count] (:attempt-number event))
          (assoc-in [:tasks call-id :attempt-id] (:attempt-id event))
          (update-in [:tasks call-id :attempts] (fnil conj [])
                     (select-keys event [:attempt-id :attempt-kind :attempt-number :owner-id :epoch])))
      :gepa/task-workflow-completed
      (-> state (assoc-in [:tasks call-id :workflow-result] (:result event))
          (assoc-in [:tasks call-id :status] :workflow-completed))
      :gepa/task-metric-started
      (-> state (assoc-in [:tasks call-id :metric-started?] true)
          (assoc-in [:tasks call-id :status] :metric-running))
      :gepa/task-finished
      (-> state (assoc-in [:tasks call-id :result] (:result event))
          (assoc-in [:tasks call-id :status] :completed))
      :gepa/task-recovery-required
      (-> state (assoc-in [:tasks call-id :recovery-reason] (:reason event))
          (assoc-in [:tasks call-id :status] :recovery-required))
      :gepa/task-adopted
      (let [entry (some #(when (= call-id (:call-id %)) %)
                        (get-in state [:boundaries (:boundary-id event) :tasks]))]
        (-> state
            (update :spent + (:observed-attempts event))
            (assoc-in [:tasks call-id]
                      (merge entry
                             (select-keys event [:boundary-id :trace-id :result :source-event-ids :source-trace-ids])
                             {:status :completed :attempt-count (:observed-attempts event)
                              :adopted? true
                              :workflow-result {:status :success :trace-id (:trace-id event)
                                                :outputs (get-in event [:result :output])}}))))
      (:gepa/candidate-evaluated :gepa/subsample-evaluated)
      (-> state
          (update :spent (fnil + 0) (if (= :tasks (:accounting-mode event)) 0 (or (:metric-calls event) 0)))
          (update :completed-boundaries (fnil conj #{})
                  (if (= :gepa/candidate-evaluated (:event/type event))
                    {:kind :candidate :candidate-id (:candidate-id event)}
                    {:kind :subsample :parent-id (:parent-id event) :iteration (:iteration event)})))
      state)))

(defn unregister!
  "Remove a process-local binding without changing its durable descriptor."
  [context descriptor]
  (swap! registrations dissoc (registration-key context descriptor))
  nil)

(defn compute-pareto-front-mapping
  "Compute the Pareto front mapping from candidates.

   This creates the data structure used by selection:
   {instance-idx -> #{candidate-ids that are best at this instance}}

   Arguments:
   - candidates: Sequence of {:candidate-id id, :scores [s1 s2 ...]}

   Returns:
   Map of {instance-idx -> #{candidate-ids}}"
  [candidates]
  (when (seq candidates)
    (let [num-instances (count (:scores (first candidates)))]
      (reduce
        (fn [mapping idx]
          (let [best-score (->> candidates
                                (map #(nth (:scores %) idx nil))
                                (remove nil?)
                                (apply max Double/NEGATIVE_INFINITY))
                best-ids (->> candidates
                              (filter #(= (nth (:scores %) idx nil) best-score))
                              (map :candidate-id)
                              set)]
            (assoc mapping idx best-ids)))
        {}
        (range num-instances)))))

(defn update-pareto-front-mapping
  "Update the Pareto front mapping with a new candidate's scores.

   Arguments:
   - mapping: Current {instance-idx -> #{candidate-ids}}
   - max-scores: Current {instance-idx -> max-score}
   - candidate-id: ID of new candidate
   - scores: Vector of scores for new candidate

   Returns:
   {:mapping updated-mapping, :max-scores updated-max-scores}"
  [mapping max-scores candidate-id scores]
  (reduce
    (fn [{:keys [mapping max-scores]} idx]
      (let [score (nth scores idx)
            current-max (get max-scores idx Double/NEGATIVE_INFINITY)]
        (cond
          (> score current-max)
          {:mapping (assoc mapping idx #{candidate-id})
           :max-scores (assoc max-scores idx score)}

          (= score current-max)
          {:mapping (update mapping idx (fnil conj #{}) candidate-id)
           :max-scores max-scores}

          :else
          {:mapping mapping :max-scores max-scores})))
    {:mapping mapping :max-scores max-scores}
    (range (count scores))))

(defn select-all-components
  "Select all components for mutation.

   EXACT match to Python's AllReflectionComponentSelector."
  [candidate]
  (vec (keys candidate)))

(defn select-candidate-pareto
  "Select a candidate using Pareto-based selection.

   EXACT match to Python's ParetoCandidateSelector."
  [pareto-front-mapping agg-scores rng]
  (select-program-candidate-from-pareto-front
    pareto-front-mapping agg-scores rng))

(defn select-candidate-best
  "Select the current best candidate.

   EXACT match to Python's CurrentBestCandidateSelector."
  [agg-scores]
  (idxmax agg-scores))

(defn select-candidate-epsilon-greedy
  "Select candidate using epsilon-greedy strategy.

   EXACT match to Python's EpsilonGreedyCandidateSelector.

   With probability epsilon, select randomly.
   Otherwise, select the best."
  [agg-scores epsilon rng]
  (let [r (if (fn? rng)
            (rng)
            (.nextDouble ^java.util.Random rng))]
    (if (< r epsilon)
      (let [n (count agg-scores)
            idx (if (fn? rng)
                  (rng n)
                  (.nextInt ^java.util.Random rng n))]
        idx)
      (idxmax agg-scores))))

;; =============================================================================
;; Legacy Compatibility Functions
;; =============================================================================

(defn dominates?
  "Check if candidate A dominates candidate B.

   A dominates B if:
   - A is at least as good as B on ALL instances
   - A is strictly better than B on AT LEAST ONE instance

   Returns true if A dominates B."
  [scores-a scores-b]
  (let [pairs (map vector scores-a scores-b)
        at-least-as-good? (every? (fn [[a b]] (>= a b)) pairs)
        strictly-better? (some (fn [[a b]] (> a b)) pairs)]
    (and at-least-as-good? strictly-better?)))

(defn instances-best-at
  "Get which instances a candidate is best at.

   Returns vector of instance indices where this candidate
   achieves the maximum score."
  [candidate-id pareto-front-mapping]
  (->> pareto-front-mapping
       (filter (fn [[_idx best-ids]]
                 (contains? best-ids candidate-id)))
       (map first)
       vec))

;; =============================================================================
;; Diversity Metrics
;; =============================================================================

(defn frontier-diversity
  "Compute diversity metric for the Pareto frontier.

   Returns the number of unique instance winners - higher is better."
  [pareto-front-mapping]
  (->> (vals pareto-front-mapping)
       (mapcat identity)
       set
       count))

(defn instruction-similarity
  "Compute similarity between two instruction sets using Jaccard similarity."
  [instructions-a instructions-b]
  (let [tokens-a (set (mapcat #(clojure.string/split % #"\s+")
                              (vals instructions-a)))
        tokens-b (set (mapcat #(clojure.string/split % #"\s+")
                              (vals instructions-b)))
        intersection (count (set/intersection tokens-a tokens-b))
        union (count (set/union tokens-a tokens-b))]
    (if (zero? union)
      1.0
      (/ intersection union))))

;; =============================================================================
;; Selection Statistics
;; =============================================================================

(defn selection-statistics
  "Compute statistics about the current selection state."
  [candidates pareto-front-mapping agg-scores]
  (let [dominator-ids (set (find-dominator-programs pareto-front-mapping agg-scores))
        dominator-scores (map #(nth agg-scores %) dominator-ids)]
    {:frontier-size (count dominator-ids)
     :diversity-score (frontier-diversity pareto-front-mapping)
     :num-instances (count pareto-front-mapping)
     :best-aggregate-score (when (seq dominator-scores) (apply max dominator-scores))
     :avg-aggregate-score (when (seq dominator-scores)
                            (/ (reduce + dominator-scores) (count dominator-scores)))}))

;; =============================================================================
;; Batch Proposal for Multiple Components
;; =============================================================================

(defn propose-for-components
  "Propose new instructions for multiple components.

   This matches Python GEPA's behavior where each component (predictor)
   can have its own custom prompt template.

   Arguments:
   - llm-fn: Function that takes a prompt and returns LLM response
   - candidate: Map of component-name → current-instruction
   - reflective-dataset: Map of component-name → formatted-examples
   - components-to-update: Vector of component names to mutate
   - component-templates: Optional map of component-name → prompt-template

   Returns:
   Map of component-name → proposed-instruction"
  [llm-fn candidate reflective-dataset components-to-update
   & {:keys [component-templates]}]
  (reduce
    (fn [new-texts component-name]
      (let [current-instruction (get candidate component-name)
            formatted-examples (get reflective-dataset component-name)]
        (if (or (nil? formatted-examples)
                (str/blank? formatted-examples))
          (do
            (u/log :ai.obney.orc.gepa.core.proposer/skipping-component
                   :component component-name
                   :reason "no-reflective-data")
            new-texts)
          (let [template (get component-templates component-name)
                result (propose-new-instruction llm-fn
                                                current-instruction
                                                formatted-examples
                                                :prompt-template template)]
            (assoc new-texts component-name (:proposed-instruction result))))))
    {}
    components-to-update))

(defn propose-mutation
  "Execute the instruction proposer via ORC workflow.

   Arguments:
   - context: Grain context with event-store, etc.
   - sheet-id: The proposer workflow sheet ID
   - current-instruction: The instruction to improve
   - formatted-examples: Pre-formatted reflective examples

   Returns:
   {:status :success/:failure
    :proposed-instruction \"extracted instruction\"
    :raw-response \"full response\"}"
  [context sheet-id current-instruction formatted-examples]
  (u/log :ai.obney.orc.gepa.core.proposer/proposing-mutation-via-orc
         :sheet-id sheet-id)

  (let [result (sheet/execute context sheet-id
                 {:current-instruction current-instruction
                  :reflective-examples formatted-examples})]

    (if (= :success (:status result))
      (let [raw-response (get-in result [:outputs :proposed-instruction])
            extracted (extract-instruction-from-response raw-response)]
        {:status :success
         :proposed-instruction extracted
         :raw-response raw-response})

      {:status :failure
       :error (:error result)})))

(def population-event-types
  "Events that affect the population read model."
  #{:gepa/optimization-started
    :gepa/candidate-created
    :gepa/candidate-evaluation-started
    :gepa/candidate-evaluated})

(def pareto-frontier-event-types
  "Events that affect the Pareto frontier read model."
  #{:gepa/optimization-started
    :gepa/candidate-evaluated
    :gepa/frontier-updated})

(def optimization-state-event-types
  "Events that affect the optimization state read model."
  #{:gepa/optimization-started
    :gepa/metric-selected
    :gepa/candidate-created
    :gepa/candidate-evaluated
    :gepa/subsample-evaluated
    :gepa/optimization-completed
    :gepa/optimization-failed})

(def datasets-event-types
  "Events that affect the datasets read model."
  #{:gepa/datasets-stored})

(def optimization-list-event-types
  "Events that affect the optimization list read model."
  #{:gepa/optimization-started
    :gepa/optimization-completed
    :gepa/optimization-failed})

(defn gepa-state
  "Projects events into full GEPA state matching Python's GEPAState structure.

   Python GEPAState fields mapped:
   - program_candidates -> :program-candidates (vec of instruction maps)
   - program_full_scores_val_set -> :agg-scores (vec of doubles)
   - prog_candidate_val_subscores -> :val-subscores ({cand-id -> {instance-id -> score}})
   - parent_program_for_candidate -> :parent-list (vec of [parent-ids])
   - named_predictor_id_to_update_next_for_program_candidate -> :round-robin-state
   - list_of_named_predictors -> :predictor-names (vec of strings)

   Usage:
   (let [events (into [] (es/read event-store {:tags #{[:optimization opt-id]}}))
         state (gepa-state {} events)]
     (:program-candidates state))"
  [state events]
  (reduce
    (fn [s event]
      (let [type (:event/type event)]
        (case type
          :gepa/optimization-started
          (-> s
              (assoc :optimization-id (:optimization-id event))
              (assoc :sheet-id (:sheet-id event))
              (assoc :config (:config event))
              (assoc :trainset-size (:trainset-size event))
              (assoc :valset-size (:valset-size event))
              (assoc :status :running)
              (assoc :started-at (str (:started-at event)))
              (assoc :program-candidates [])
              (assoc :agg-scores [])
              (assoc :val-subscores {})
              (assoc :parent-list [])
              (assoc :round-robin-state {})
              (assoc :predictor-names nil)
              (assoc :candidate-id->idx {})
              (assoc :pareto-front-mapping {})
              (assoc :max-scores {})
              (assoc :total-metric-calls 0)
              (assoc :iteration 0)
              (assoc :evaluation-cache {})
              (assoc :merge-state {:ancestor-logs #{} :merge-descs #{}}))

          :gepa/datasets-stored
          (-> s
              (assoc :trainset (:trainset event))
              (assoc :valset (:valset event)))

          :gepa/candidate-created
          (let [{:keys [candidate-id instructions parent-ids generation]} event
              idx (count (:program-candidates s))
              pred-names (or (:predictor-names s) (vec (sort (keys instructions))))
              parent-indices (mapv (fn [pid]
                                     (get (:candidate-id->idx s) pid))
                                   parent-ids)
              inherited-pointer (reduce max 0 (keep #(get (:round-robin-state s) %)
                                                    parent-indices))]
          (-> s
              (update :program-candidates conj instructions)
              (update :agg-scores conj nil)
              (update :parent-list conj parent-indices)
              (update :round-robin-state assoc idx inherited-pointer)
              (assoc :predictor-names pred-names)
              (assoc-in [:candidate-id->idx candidate-id] idx)
              (assoc-in [:candidate-details idx]
                        {:candidate-id candidate-id
                         :generation generation
                         :mutation-reason (:mutation-reason event)
                         :source-optimization-id (:source-optimization-id event)})))

          :gepa/candidate-evaluated
          (let [{:keys [candidate-id scores aggregate-score metric-calls]} event
              idx (get (:candidate-id->idx s) candidate-id)]
          (when idx
            (-> s
                (assoc-in [:agg-scores idx] aggregate-score)
                (update :total-metric-calls + (or metric-calls 0))
                (assoc-in [:val-subscores idx]
                          (into {} (map-indexed (fn [i score] [i score]) scores)))
                (as-> s'
                      (reduce-kv
                        (fn [acc instance-idx score]
                          (let [current-max (get-in acc [:max-scores instance-idx]
                                                    Double/NEGATIVE_INFINITY)]
                            (cond
                              (> score current-max)
                              (-> acc
                                  (assoc-in [:max-scores instance-idx] score)
                                  (assoc-in [:pareto-front-mapping instance-idx] #{idx}))

                              (== score current-max)
                              (update-in acc [:pareto-front-mapping instance-idx]
                                         (fnil conj #{}) idx)

                              :else acc)))
                        s'
                        (zipmap (range) scores))))))

        :gepa/proposal-ready
          (let [idx (get (:candidate-id->idx s) (:parent-id event))
                n (count (:predictor-names s))]
            (if (and idx (pos? n))
              (update-in s [:round-robin-state idx] #(mod (inc (or % 0)) n))
              s))

        :gepa/example-evaluated
          (let [{:keys [candidate-id example-id score]} event
                idx (get (:candidate-id->idx s) candidate-id)]
            (when idx
              (assoc-in s [:val-subscores idx example-id] score)))

          :gepa/reflective-dataset-built
          (let [{:keys [candidate-id components dataset]} event
                idx (get (:candidate-id->idx s) candidate-id)]
            (when idx
              (assoc-in s [:reflective-datasets idx] {:components components
                                                      :dataset dataset})))

          :gepa/candidate-acceptance-decision
          (let [{:keys [candidate-id accepted? subsample-scores-before subsample-scores-after]} event
                idx (get (:candidate-id->idx s) candidate-id)]
            (when idx
              (assoc-in s [:acceptance-decisions idx]
                        {:accepted? accepted?
                         :before subsample-scores-before
                         :after subsample-scores-after})))

          :gepa/subsample-evaluation-started
          (update s :iteration inc)

          :gepa/subsample-evaluated
          (let [{:keys [parent-id proposed-instructions accepted? metric-calls]} event]
            (-> s
                (update :total-metric-calls + (or metric-calls 0))
                (update :subsample-decisions (fnil conj [])
                        {:parent-id parent-id
                         :accepted? accepted?
                         :proposed-instructions proposed-instructions})))

          :gepa/merge-attempted
          (let [{:keys [id1 id2 ancestor merge-desc]} event]
            (-> s
                (update-in [:merge-state :ancestor-logs] conj [id1 id2 ancestor])
                (cond-> merge-desc
                  (update-in [:merge-state :merge-descs] conj [id1 id2 merge-desc]))))

          :gepa/optimization-completed
          (assoc s
                 :status :completed
                 :completed-at (str (:completed-at event))
                 :best-candidate-id (:best-candidate-id event)
                 :final-score (:final-score event)
                 :improvement (:improvement event))

          :gepa/optimization-failed
          (assoc s
                 :status :failed
                 :completed-at (str (:failed-at event))
                 :error-message (:error-message event))

          s)))
    state
    events))

(defn population
  "Projects candidate events into population state.
   This is a simpler view focused on candidate data."
  [state events]
  (reduce
    (fn [pop event]
      (let [type (:event/type event)]
        (case type
          :gepa/optimization-started
          (-> pop
              (assoc :optimization-id (:optimization-id event))
              (assoc :sheet-id (:sheet-id event))
              (assoc :config (:config event))
              (assoc :candidates {})
              (assoc :evaluated #{})
              (assoc :total-metric-calls 0))

          :gepa/candidate-created
          (assoc-in pop [:candidates (:candidate-id event)]
                    {:candidate-id (:candidate-id event)
                     :instructions (:instructions event)
                     :parent-ids (:parent-ids event)
                     :generation (:generation event)
                     :mutation-reason (:mutation-reason event)
                     :source-optimization-id (:source-optimization-id event)
                     :historical-val-subscores (:historical-val-subscores event)
                     :created-at (str (:created-at event))
                     :status :pending})

          :gepa/candidate-evaluation-started
          (update-in pop [:candidates (:candidate-id event)]
                     assoc :status :evaluating)

          :gepa/candidate-evaluated
          (let [{:keys [candidate-id scores aggregate-score feedbacks outputs metric-calls]} event]
            (-> pop
                (update-in [:candidates candidate-id] merge
                           {:scores scores
                            :aggregate-score aggregate-score
                            :feedbacks (or feedbacks {})
                            :outputs (or outputs {})
                            :status :evaluated})
                (update :evaluated (fnil conj #{}) candidate-id)
                (update :total-metric-calls + (or metric-calls 0))))

          pop)))
    state
    events))

;; =============================================================================
;; Pareto Frontier Read Model
;; =============================================================================

(defn pareto-frontier
  "Projects evaluated candidates into Pareto frontier state.
   Returns structure matching Python's pareto_front_mapping."
  [state events]
  (reduce
    (fn [frontier event]
      (let [type (:event/type event)]
        (case type
          :gepa/optimization-started
          (-> frontier
              (assoc :optimization-id (:optimization-id event))
              (assoc :max-scores {})
              (assoc :best-at {})
              (assoc :scores-by-candidate {})
              (assoc :frontier-members #{}))

          :gepa/candidate-evaluated
          (let [{:keys [candidate-id scores]} event]
            (let [all-scores (assoc (:scores-by-candidate frontier)
                                    candidate-id (vec scores))
                  dominates? (fn [a b]
                               (and (every? true? (map >= a b))
                                    (some true? (map > a b))))
                  members (into #{}
                                (keep (fn [[id candidate-scores]]
                                        (when-not
                                          (some (fn [[other-id other-scores]]
                                                  (and (not= id other-id)
                                                       (dominates? other-scores
                                                                   candidate-scores)))
                                                all-scores)
                                          id)))
                                all-scores)
                  max-scores (reduce (fn [maxima candidate-scores]
                                       (mapv max maxima candidate-scores))
                                     (repeat (count scores)
                                             Double/NEGATIVE_INFINITY)
                                     (vals all-scores))
                  best-at (into {}
                                (map-indexed
                                  (fn [idx maximum]
                                    [idx (into #{}
                                               (keep (fn [id]
                                                       (when (== maximum
                                                                  (nth (get all-scores id)
                                                                       idx))
                                                         id)))
                                               members)]))
                                max-scores)]
              (assoc frontier
                     :scores-by-candidate all-scores
                     :max-scores (into {} (map-indexed vector max-scores))
                     :best-at best-at
                     :frontier-members members)))

          :gepa/frontier-updated
          frontier

          frontier)))
    state
    events))

;; =============================================================================
;; Optimization State Read Model
;; =============================================================================

(defn optimization-state
  "Projects events into overall optimization state summary."
  [state events]
  (reduce
    (fn [opt event]
      (let [type (:event/type event)]
        (case type
          :gepa/optimization-started
          {:optimization-id (:optimization-id event)
           :sheet-id (:sheet-id event)
           :metric-descriptor (:metric-descriptor event)
           :config (:config event)
           :status :running
           :started-at (str (:started-at event))
           :completed-at nil
           :best-score Double/NEGATIVE_INFINITY
           :best-candidate-id nil
           :total-candidates 0
           :total-metric-calls 0}

          :gepa/metric-selected
          (assoc opt :metric-descriptor (:metric-descriptor event))

          :gepa/candidate-created
          (update opt :total-candidates inc)

          :gepa/candidate-evaluated
          (let [{:keys [candidate-id aggregate-score metric-calls]} event
                new-best? (> aggregate-score (:best-score opt Double/NEGATIVE_INFINITY))]
            (-> opt
                (update :total-metric-calls + (or metric-calls 0))
                (cond->
                  new-best?
                  (assoc :best-score aggregate-score
                         :best-candidate-id candidate-id))))

          :gepa/subsample-evaluated
          (update opt :total-metric-calls (fnil + 0) (or (:metric-calls event) 0))

          :gepa/optimization-completed
          (assoc opt
                 :status :completed
                 :completed-at (str (:completed-at event))
                 :best-candidate-id (:best-candidate-id event)
                 :best-score (:final-score event))

          :gepa/optimization-failed
          (assoc opt
                 :status :failed
                 :completed-at (str (:failed-at event))
                 :error-message (:error-message event))

          opt)))
    state
    events))

;; =============================================================================
;; Datasets Read Model
;; =============================================================================

(defn datasets
  "Projects datasets-stored events into dataset state."
  [state events]
  (reduce
    (fn [s event]
      (let [type (:event/type event)]
        (case type
          :gepa/datasets-stored
          (assoc s
                 :trainset (:trainset event)
                 :valset (:valset event))
          s)))
    state
    events))

;; =============================================================================
;; Optimization List Read Model
;; =============================================================================

(defn optimization-list-reducer
  "Reduces optimization lifecycle events into a map of
   {optimization-id -> {:optimization-id :sheet-id :status :started-at ...}}."
  [state event]
  (case (:event/type event)
    :gepa/optimization-started
    (assoc state (:optimization-id event)
           {:optimization-id (:optimization-id event)
            :sheet-id (:sheet-id event)
            :status :running
            :started-at (str (:started-at event))})

    :gepa/optimization-completed
    (-> state
        (assoc-in [(:optimization-id event) :status] :completed)
        (assoc-in [(:optimization-id event) :completed-at] (str (:completed-at event))))

    :gepa/optimization-failed
    (-> state
        (assoc-in [(:optimization-id event) :status] :failed)
        (assoc-in [(:optimization-id event) :failed-at] (str (:failed-at event))))

    state))

;; =============================================================================
;; Round-Robin State Helpers
;; =============================================================================

(defn get-next-component-to-update
  "Get the next component to update for a candidate using round-robin.
   The rotation is derived from recorded events (see `gepa-state`): it advances
   once for each of the candidate's rounds that reached reflection, and a child
   starts at the furthest rotation among its parents."
  [state candidate-idx]
  (let [predictor-names (:predictor-names state)
        n (count predictor-names)
        round-robin-idx (get (:round-robin-state state) candidate-idx 0)]
    (when (seq predictor-names)
      (nth predictor-names (mod round-robin-idx n)))))

;; =============================================================================
;; Evaluation Cache Helpers
;; =============================================================================

(defn cache-key
  "Generate cache key for evaluation result."
  [candidate-hash example-id]
  [candidate-hash example-id])

(defn get-cached-evaluation
  "Get cached evaluation result if available."
  [state candidate example-id]
  (let [cand-hash (hash candidate)]
    (get-in state [:evaluation-cache (cache-key cand-hash example-id)])))

(defn cache-evaluation
  "Cache an evaluation result."
  [state candidate example-id result]
  (let [cand-hash (hash candidate)]
    (assoc-in state [:evaluation-cache (cache-key cand-hash example-id)] result)))

;; =============================================================================
;; Combined Event Application
;; =============================================================================

(defn apply-events
  "Apply a sequence of events to build combined read model state."
  [events]
  {:gepa-state (gepa-state {} events)
   :population (population {} events)
   :frontier (pareto-frontier {} events)
   :optimization (optimization-state {} events)})

(defn- extract-predictor-inputs
  "Extract inputs from a trace for a specific predictor.

   In ORC, this maps to extracting the inputs that were
   passed to a specific LLM node."
  [trace predictor-name]
  (get-in trace [:nodes predictor-name :inputs] {}))

(defn- extract-predictor-outputs
  "Extract outputs from a trace for a specific predictor."
  [trace predictor-name]
  (get-in trace [:nodes predictor-name :outputs] {}))

(defn make-reflective-dataset
  "Build a reflective dataset from evaluation traces.

   This matches Python's DspyAdapter.make_reflective_dataset method.

   Arguments:
   - candidate: Map of component-name → instruction
   - evaluation-traces: Sequence of trace data from evaluation
   - components-to-update: List of component names to include
   - feedback-map: Map of component-name → feedback-fn

   Returns:
   Map of component-name → list of ReflectiveExample maps"
  [candidate evaluation-traces components-to-update feedback-map]
  (u/log :ai.obney.orc.gepa.core.reflection/building-reflective-dataset
         :components components-to-update
         :num-traces (count evaluation-traces))

  (reduce
    (fn [dataset component-name]
      (let [examples
            (->> evaluation-traces
                 (keep (fn [trace-data]
                         (let [{:keys [inputs outputs expected score raw-response parse-failed?]}
                               (get-in trace-data [:components component-name])]
                           (when inputs
                             (build-reflective-example
                               {:inputs inputs
                                :outputs outputs
                                :raw-response raw-response
                                :parse-failed? parse-failed?
                                :expected expected
                                :feedback-fn (get feedback-map component-name)})))))
                 (vec))]
        (if (seq examples)
          (assoc dataset component-name examples)
          (do
            (u/log :ai.obney.orc.gepa.core.reflection/no-reflective-examples
                   :component component-name)
            dataset))))
    {}
    components-to-update))

;; =============================================================================
;; Default Feedback Functions
;; =============================================================================

(defn simple-comparison-feedback
  "Generate feedback by comparing outputs to expected values.

   This is a simple default feedback function that can be used
   when no custom feedback logic is needed."
  [{:keys [inputs outputs expected]}]
  (cond
    (nil? expected)
    "No expected output provided for comparison."

    (= outputs expected)
    "Output matches expected result."

    :else
    (let [diffs (for [[k v] expected
                      :let [actual (get outputs k)]
                      :when (not= v actual)]
                  (str "- " k ": expected '" v "', got '" actual "'"))]
      (str "Output differs from expected:\n"
           (str/join "\n" diffs)))))

(defn score-based-feedback
  "Generate feedback based on a numeric score.

   Arguments:
   - score: Numeric score (0.0 to 1.0)
   - threshold: Score threshold for success (default 0.8)

   Returns:
   Feedback string"
  [score & {:keys [threshold] :or {threshold 0.8}}]
  (cond
    (>= score threshold)
    (str "Good result with score " (format "%.2f" score) ".")

    (>= score 0.5)
    (str "Partial success with score " (format "%.2f" score)
         ". Consider improving accuracy and completeness.")

    :else
    (str "Poor result with score " (format "%.2f" score)
         ". The output significantly differs from expectations.")))

(defn epoch-shuffled-batch-sampler
  "Epoch-shuffled batch sampling (Python GEPA parity).

   Like k-fold CV / SGD batching:
   - Shuffle training indices at start of each epoch
   - Return sequential minibatches of size `batch-size`
   - Once all examples used, reshuffle for next epoch
   - Ensures ALL training examples get used for reflection

   Args:
     trainset-size: Number of training examples (e.g., 18)
     batch-size: Minibatch size (default 3)
     iteration: Current optimization iteration (0-indexed)
     seed: Random seed for deterministic shuffling (default 42)

   Returns:
     Vector of indices for this iteration's minibatch

   Example with 18 training examples, batch-size 3:
     Epoch 0: [5,2,17,0,8,12,3,15,1,6,14,9,4,11,7,10,16,13]
       Iteration 0: [5, 2, 17]   <- batch 0
       Iteration 1: [0, 8, 12]   <- batch 1
       Iteration 2: [3, 15, 1]   <- batch 2
       Iteration 3: [6, 14, 9]   <- batch 3
       Iteration 4: [4, 11, 7]   <- batch 4
       Iteration 5: [10, 16, 13] <- batch 5 (all 18 examples used!)
     Epoch 1: [reshuffle] -> new random order
       Iteration 6: starts fresh with reshuffled indices"
  ([trainset-size batch-size iteration]
   (epoch-shuffled-batch-sampler trainset-size batch-size iteration 42))

  ([trainset-size batch-size iteration seed]
   {:pre [(pos? trainset-size) (pos? batch-size) (>= iteration 0)]}

   (let [
         batches-per-epoch (int (Math/ceil (/ trainset-size batch-size)))

         epoch (quot iteration batches-per-epoch)

         batch-in-epoch (mod iteration batches-per-epoch)

         rng (java.util.Random. (+ seed (* epoch 1000)))

         indices (vec (range trainset-size))
         shuffled (->> indices
                       (map (fn [idx] [idx (.nextDouble rng)]))
                       (sort-by second)
                       (mapv first))

         start (* batch-in-epoch batch-size)
         end (min (+ start batch-size) trainset-size)
         slice (subvec shuffled start end)]

     (if (< (count slice) batch-size)
       (let [needed (- batch-size (count slice))
             extra (take needed shuffled)]
         (u/log :ai.obney.orc.gepa.core.sampler/padding-last-batch
                :iteration iteration
                :batch-in-epoch batch-in-epoch
                :slice-size (count slice)
                :padding-from-start needed)
         (vec (concat slice extra)))
       slice))))

(defn get-minibatch-for-iteration
  "Get actual training examples for a given iteration.

   Convenience function that applies epoch-shuffled indices to trainset.

   Args:
     trainset: Vector of training examples
     batch-size: Minibatch size
     iteration: Current iteration
     seed: Optional random seed

   Returns:
     Vector of training examples for this minibatch"
  ([trainset batch-size iteration]
   (get-minibatch-for-iteration trainset batch-size iteration 42))

  ([trainset batch-size iteration seed]
   (let [indices (epoch-shuffled-batch-sampler
                   (count trainset) batch-size iteration seed)]
     (mapv #(nth trainset %) indices))))

(defn batches-per-epoch
  "Calculate how many batches fit in one epoch.

   Useful for understanding when examples will start repeating."
  [trainset-size batch-size]
  (int (Math/ceil (/ trainset-size batch-size))))

(defn current-epoch
  "Get which epoch the current iteration is in (0-indexed)."
  [trainset-size batch-size iteration]
  (quot iteration (batches-per-epoch trainset-size batch-size)))

(defn now [context]
  ((or (:gepa/clock-fn context) #(Instant/now))))

(defn healthy? [task instant]
  (and (:lease-expires-at task)
       (.isAfter (Instant/parse (:lease-expires-at task)) instant)))

(defn owner? [task command instant]
  (and task (= (:owner-id task) (:owner-id command))
       (= (:boundary-id task) (:boundary-id command))
       (= (:epoch task) (:epoch command)) (healthy? task instant)))

(defn reply [status & [data]]
  {:command-result/events [] :command/result (assoc (or data {}) :status status)})

(defn event [type optimization-id body]
  (->event {:type type :tags (cond-> #{[:optimization optimization-id]}
                             (:call-id body) (conj [:call (:call-id body)]))
            :body (assoc body :optimization-id optimization-id)}))

(defn append-result [optimization-id previous events result]
  {:command-result/events events
   :command-result/cas
   {:types event-types :tags #{[:optimization optimization-id]}
    :predicate-fn (fn [current]
                    (= (mapv :event/id previous) (mapv :event/id current)))}
   :command/result result})

(defn ambiguous-legacy-task [previous tasks]
  (some (fn [entry]
          (let [matches (filter #(and (= :gepa/task-call-completed (:event/type %))
                                      (= (:call-id entry) (:call-id %))) previous)
                evidence (set (map #(select-keys % [:output :score :feedback :model :usage]) matches))]
            (when (> (count evidence) 1)
              {:call-id (:call-id entry) :reason :ambiguous-legacy-task
               :source-event-ids (mapv :event/id matches)})))
        tasks))

(defn extract-workflow-instructions
  "Extract current instructions from a sheet/workflow.

   Walks the workflow tree and collects LLM node instructions.
   Returns map of {node-name -> instruction-text}.

   Finds every model-instructed node — leaves with an :ai/:llm executor,
   model decisions (:decision executor) and :llm-condition nodes — and
   extracts their instructions for optimization."
  [context sheet-id]
  (u/log :ai.obney.orc.gepa.core.todo-processors/extracting-instructions :sheet-id sheet-id)
  (let [nodes (sheet/get-nodes-for-sheet context sheet-id)
        llm-nodes (filter (fn [node]
                            (or (and (= :leaf (:type node))
                                     (#{:ai :llm :decision} (:executor node)))
                                (= :llm-condition (:type node))))
                          nodes)
        instructions (into {}
                           (for [node llm-nodes
                                 :let [name (or (:name node) (str (:id node)))
                                       instruction (:instruction node)]
                                 :when instruction]
                             [name instruction]))]
    (if (seq instructions)
      instructions
      {"default" "You are a helpful assistant."})))

;; =============================================================================
;; On Mutation Proposed
;; =============================================================================

(defn on-mutation-proposed
  "Handle mutation-proposed event.

   NOTE: In the subsample-first flow, mutations go through subsample evaluation
   before being accepted. This handler is kept for backwards compatibility
   and logging purposes.

   The mutation-proposed event is emitted by the record-mutation-result
   command and contains the new candidate info."
  [{:keys [event] :as context}]
  (u/log :ai.obney.orc.gepa.core.todo-processors/on-mutation-proposed
         :parent-id (:parent-candidate-id event)
         :component (:component-updated event)
         :new-instruction-preview (subs (or (:new-instruction event) "") 0
                                        (min 100 (count (or (:new-instruction event) "")))))
  )

;; =============================================================================
;; On Frontier Updated
;; =============================================================================

(defn on-frontier-updated
  "Handle frontier-updated event.

   Log the frontier update for observability.
   No action needed - the evaluated handler already checked budget."
  [{:keys [event] :as context}]
  (u/log :ai.obney.orc.gepa.core.todo-processors/on-frontier-updated
         :candidate-id (:candidate-id event)
         :instances-best-at (:instances-best-at event)))

;; =============================================================================
;; On Optimization Failed
;; =============================================================================

(defn on-optimization-failed
  "Handle optimization-failed event.

   Log the failure and deliver result to waiting callers."
  [{:keys [event] :as context}]
  (let [{:keys [optimization-id error-message]} event]
    (u/log :ai.obney.orc.gepa.core.todo-processors/on-optimization-failed
           :optimization-id optimization-id
           :error-message error-message)

    (deliver-completion!
      optimization-id
      {:optimization-id optimization-id
       :status :failed
       :error error-message})))

(def ^:private mt-n 624)
(def ^:private mt-m 397)
(def ^:private mt-mask 0xffffffff)

(defn- mt-init-genrand
  "init_genrand: fill a 624-word long array from a 32-bit seed."
  ^longs [seed]
  (let [mt (long-array mt-n)]
    (aset mt 0 (long (bit-and seed mt-mask)))
    (loop [i 1]
      (when (< i mt-n)
        (let [prev (aget mt (dec i))]
          (aset mt i (bit-and mt-mask
                              (+ (* 1812433253 (bit-xor prev (unsigned-bit-shift-right prev 30)))
                                 i))))
        (recur (inc i))))
    mt))

(defn- seed-key
  "CPython's key for init_by_array: abs(seed) as 32-bit words, least significant
   word first; seed 0 is the key [0]."
  [^BigInteger seed]
  (if (zero? (.signum seed))
    [0]
    (loop [v seed acc []]
      (if (zero? (.signum v))
        acc
        (recur (.shiftRight v 32)
               (conj acc (.longValue (.and v (BigInteger/valueOf mt-mask)))))))))

(defn- mt-init-by-array
  "init_by_array from the reference MT19937, as CPython seeds with."
  ^longs [key]
  (let [mt (mt-init-genrand 19650218)
        klen (count key)]
    (loop [i 1 j 0 k (max mt-n klen)]
      (if (pos? k)
        (let [prev (aget mt (dec i))
              v (bit-and mt-mask
                         (+ (bit-xor (aget mt i)
                                     (* (bit-xor prev (unsigned-bit-shift-right prev 30)) 1664525))
                            (long (nth key j))
                            j))]
          (aset mt i v)
          (let [i' (inc i)
                j' (inc j)
                i'' (if (>= i' mt-n) (do (aset mt 0 (aget mt (dec mt-n))) 1) i')
                j'' (if (>= j' klen) 0 j')]
            (recur i'' j'' (dec k))))
        (loop [i i k (dec mt-n)]
          (when (pos? k)
            (let [prev (aget mt (dec i))
                  v (bit-and mt-mask
                             (- (bit-xor (aget mt i)
                                         (* (bit-xor prev (unsigned-bit-shift-right prev 30)) 1566083941))
                                i))]
              (aset mt i v)
              (let [i' (inc i)
                    i'' (if (>= i' mt-n) (do (aset mt 0 (aget mt (dec mt-n))) 1) i')]
                (recur i'' (dec k))))))))
    (aset mt 0 0x80000000)
    mt))

(defn- mt-twist
  "Regenerate all 624 words (the reference genrand_int32 refill)."
  ^longs [^longs mt]
  (let [mag (fn [y] (if (zero? (bit-and y 1)) 0 0x9908b0df))
        step (fn [kk next-kk src]
               (let [y (bit-or (bit-and (aget mt kk) 0x80000000)
                               (bit-and (aget mt next-kk) 0x7fffffff))]
                 (aset mt kk (bit-xor (aget mt src)
                                      (unsigned-bit-shift-right y 1)
                                      (mag y)))))]
    (loop [kk 0]
      (when (< kk (- mt-n mt-m))
        (step kk (inc kk) (+ kk mt-m))
        (recur (inc kk))))
    (loop [kk (- mt-n mt-m)]
      (when (< kk (dec mt-n))
        (step kk (inc kk) (+ kk (- mt-m mt-n)))
        (recur (inc kk))))
    (step (dec mt-n) 0 (dec mt-m))
    mt))

(defn py-random-seed
  "State of CPython 3.12 random.Random(seed) for a non-negative integer seed.
   The state is plain data, {:mt [624 unsigned 32-bit words] :index n}, equal to
   Random.getstate()[1] split into its 624 words and its index."
  [seed]
  (let [seed (biginteger seed)]
    (when (neg? (.signum seed))
      (throw (IllegalArgumentException. "seed must be a non-negative integer")))
    {:mt (vec (mt-init-by-array (seed-key seed)))
     :index mt-n}))

(defn py-random-uint32
  "Next MT19937 output (genrand_uint32). Returns [value next-state]."
  [{:keys [mt index]}]
  (let [fresh? (>= (long index) mt-n)
        mt' (if fresh? (vec (mt-twist (long-array mt))) mt)
        idx (if fresh? 0 (long index))
        y (long (nth mt' idx))
        y (bit-xor y (unsigned-bit-shift-right y 11))
        y (bit-xor y (bit-and (bit-shift-left y 7) 0x9d2c5680))
        y (bit-xor y (bit-and (bit-shift-left y 15) 0xefc60000))
        y (bit-xor y (unsigned-bit-shift-right y 18))]
    [(bit-and y mt-mask) {:mt mt' :index (inc idx)}]))

(defn py-random-random
  "random.random(): a 53-bit double from two outputs. Returns [double next-state]."
  [state]
  (let [[a s1] (py-random-uint32 state)
        [b s2] (py-random-uint32 s1)]
    [(* (+ (* (double (unsigned-bit-shift-right a 5)) 67108864.0)
           (double (unsigned-bit-shift-right b 6)))
        (/ 1.0 9007199254740992.0))
     s2]))

(defn py-random-getrandbits
  "random.getrandbits(k). Returns [integer next-state]; a long when k <= 63,
   otherwise a BigInteger."
  [state k]
  (cond
    (neg? k) (throw (IllegalArgumentException. "number of bits must be non-negative"))
    (zero? k) [0 state]
    (<= k 32) (let [[r s] (py-random-uint32 state)]
                [(unsigned-bit-shift-right r (- 32 k)) s])
    :else
    (let [words (inc (quot (dec k) 32))
          [value st]
          (loop [i 0 remaining k st state acc BigInteger/ZERO]
            (if (= i words)
              [acc st]
              (let [[r st'] (py-random-uint32 st)
                    r (if (< remaining 32) (unsigned-bit-shift-right r (- 32 remaining)) r)]
                (recur (inc i)
                       (- remaining 32)
                       st'
                       (.or acc (.shiftLeft (BigInteger/valueOf r) (* 32 i)))))))]
      [(if (<= k 63) (.longValue ^BigInteger value) value) st])))

(defn py-random-randbelow
  "random._randbelow(n) for positive n: getrandbits(n.bit_length()) with
   rejection. Returns [integer in [0,n) next-state]."
  [state n]
  (if (instance? Long n)
    (do
      (when-not (pos? (long n))
        (throw (IllegalArgumentException. "n must be positive")))
      (let [k (- 64 (Long/numberOfLeadingZeros (long n)))]
        (loop [st state]
          (let [[r st'] (py-random-getrandbits st k)]
            (if (>= (long r) (long n)) (recur st') [r st'])))))
    (let [n (biginteger n)]
      (when-not (pos? (.signum n))
        (throw (IllegalArgumentException. "n must be positive")))
      (let [k (.bitLength n)]
        (loop [st state]
          (let [[r st'] (py-random-getrandbits st k)]
            (if (>= (.compareTo (biginteger r) n) 0) (recur st') [r st'])))))))

(defn- narrow
  "A long when the BigInteger fits in one, otherwise the BigInteger."
  [^BigInteger v]
  (if (<= (.bitLength v) 63) (.longValue v) v))

(defn py-random-randint
  "random.randint(a, b): inclusive of both ends. Returns [integer next-state]."
  [state a b]
  (let [lo (biginteger a)
        width (.subtract (.add (biginteger b) BigInteger/ONE) lo)
        [r st] (py-random-randbelow state (narrow width))]
    [(narrow (.add lo (biginteger r))) st]))

(defn py-random-choice
  "random.choice(seq). Returns [element next-state]."
  [state coll]
  (let [v (vec coll)]
    (when (empty? v)
      (throw (IllegalArgumentException. "Cannot choose from an empty sequence")))
    (let [[i st] (py-random-randbelow state (long (count v)))]
      [(nth v i) st])))

(defn- bisect-right
  "bisect.bisect_right(a, x, 0, hi) over a vector of doubles."
  [a ^double x hi]
  (loop [lo 0 hi (long hi)]
    (if (< lo hi)
      (let [mid (quot (+ lo hi) 2)]
        (if (< x (double (nth a mid)))
          (recur lo mid)
          (recur (inc mid) hi)))
      lo)))

(defn py-random-choices
  "random.choices(population, weights, k=k), CPython 3.12. weights is nil or a
   sequence of numbers. Returns [vector-of-picks next-state]."
  [state population k weights]
  (let [pop (vec population)
        n (count pop)
        cum (when weights (vec (reductions + (map double weights))))
        total (when cum (+ (double (peek cum)) 0.0))
        pick (if cum
               (fn [r] (nth pop (bisect-right cum (* r total) (dec n))))
               (fn [r] (nth pop (long (Math/floor (* r (double n)))))))]
    (when (zero? n)
      (throw (IndexOutOfBoundsException. "Cannot choose from an empty population")))
    (when cum
      (when-not (= (count cum) n)
        (throw (IllegalArgumentException. "The number of weights does not match the population")))
      (when-not (pos? total)
        (throw (IllegalArgumentException. "Total of weights must be greater than zero")))
      (when-not (Double/isFinite total)
        (throw (IllegalArgumentException. "Total of weights must be finite"))))
    (loop [i 0 st state acc []]
      (if (= i k)
        [acc st]
        (let [[r st'] (py-random-random st)]
          (recur (inc i) st' (conj acc (pick r))))))))

(defn py-random-sample
  "random.sample(population, k), CPython 3.12 (pool or selected-set method by
   the same setsize rule). Returns [vector-of-k next-state]."
  [state population k]
  (let [pop (vec population)
        n (count pop)]
    (when-not (<= 0 k n)
      (throw (IllegalArgumentException. "Sample larger than population or is negative")))
    (let [setsize (if (> k 5)
                    (+ 21 (bit-shift-left 1 (* 2 (long (Math/ceil (/ (Math/log (* k 3)) (Math/log 4)))))))
                    21)]
      (if (<= n setsize)
        (let [pool (object-array pop)]
          (loop [i 0 st state acc []]
            (if (= i k)
              [acc st]
              (let [[j st'] (py-random-randbelow st (long (- n i)))
                    picked (aget pool j)]
                (aset pool j (aget pool (- n i 1)))
                (recur (inc i) st' (conj acc picked))))))
        (let [selected (java.util.HashSet.)]
          (loop [i 0 st state acc []]
            (if (= i k)
              [acc st]
              (let [[j st'] (loop [s st]
                              (let [[j s'] (py-random-randbelow s (long n))]
                                (if (.contains selected j) (recur s') [j s'])))]
                (.add selected j)
                (recur (inc i) st' (conj acc (nth pop j)))))))))))

(defn py-random-shuffle
  "random.shuffle(x): Fisher-Yates from the end. Returns [shuffled-vector next-state]."
  [state coll]
  (let [arr (object-array coll)]
    (loop [i (dec (alength arr)) st state]
      (if (< i 1)
        [(vec arr) st]
        (let [[j st'] (py-random-randbelow st (long (inc i)))
              tmp (aget arr i)]
          (aset arr i (aget arr j))
          (aset arr j tmp)
          (recur (dec i) st'))))))

(def tree-event-types
  #{:gepa/optimization-started
    :gepa/datasets-stored
    :gepa/run-continued
    :gepa/candidate-created
    :gepa/candidate-scored
    :gepa/round-started
    :gepa/round-settled
    :gepa/optimization-completed
    :gepa/optimization-failed})

(defn canonical-value
  "A value with every map replaced by a sorted map, so equal content renders
   to equal text whatever order its keys were built in."
  [value]
  (cond
    (map? value) (into (sorted-map-by #(compare (pr-str %1) (pr-str %2)))
                       (map (fn [[k v]] [k (canonical-value v)]))
                       value)
    (sequential? value) (mapv canonical-value value)
    (set? value) (into (sorted-set-by #(compare (pr-str %1) (pr-str %2)))
                       (map canonical-value)
                       value)
    :else value))

(defn example-fingerprint
  "The identity of one dataset example: a hash of its content."
  [example]
  (sha256-string (pr-str (canonical-value example))))

(defn- model-node? [node]
  (or (and (= :leaf (:type node)) (contains? #{:ai :llm :decision} (:executor node)))
      (= :llm-condition (:type node))))

(defn model-components
  "The optimizable model instructions of a workflow, as a vector of
   {:name :instruction} in the order the workflow declares its model nodes."
  [nodes]
  (let [by-id (into {} (map (juxt :id identity)) nodes)
        root (first (filter #(nil? (:parent-id %)) nodes))
        walk (fn walk [node]
               (cons node (mapcat #(when-let [child (get by-id %)] (walk child))
                                  (:children-ids node))))]
    (if root
      (->> (walk root)
           (filter model-node?)
           (keep (fn [node]
                   (let [instruction (:instruction node)]
                     (when (and (string? instruction) (not (str/blank? instruction)))
                       {:name (:name node) :instruction instruction}))))
           vec)
      [])))

(defn target-contract
  "How a target workflow is run on a dataset example: the declared blackboard
   keys the examples supply and no node writes are its inputs; the declared
   keys some node writes are its outputs."
  [nodes blackboard examples]
  (let [declared (into {} (map (juxt :key :schema)) blackboard)
        written (into #{} (comp (mapcat (fn [node] (cons (:output-key node) (:writes node))))
                                (filter keyword?))
                      nodes)
        example-keys (into #{} (mapcat keys) examples)
        input-keys (->> (keys declared)
                        (filter #(and (contains? example-keys (name %))
                                      (not (contains? written %))))
                        sort vec)
        output-keys (->> written (filter #(contains? declared %)) sort vec)]
    {:input-keys input-keys
     :output-keys output-keys
     :schemas (select-keys declared (concat input-keys output-keys))}))

(defn tree-refusal
  "The reason a workflow cannot be optimized, or nil."
  [components trainset valset contract]
  (cond
    (empty? components)
    "The workflow has no model step, model decision or model-backed condition with an instruction to optimize"
    (empty? valset) "A validation set is required"
    (empty? trainset) "A training set is required"
    (empty? (:input-keys contract))
    "No dataset field matches a declared blackboard key that no node writes"
    (empty? (:output-keys contract)) "The workflow declares no output key that a node writes"))

(defn unsettled-round [state]
  (->> (sort-by key (:rounds state))
       (map val)
       (remove :settled)
       first))

(defn- initial-tree-state []
  {:candidates [] :candidate-index {} :valset-scores {} :frontier {}
   :metric-calls 0 :rounds {} :scored #{} :status :running
   :merges-due 0 :merges-tested 0 :last-iteration-found-new-program? false
   :merges-performed {:ancestors [] :descriptions []}})

(defn merge-enabled?
  "Whether the run merges: the merge is opt-in."
  [state]
  (true? (get-in state [:config :use-merge])))

(defn merge-scheduled?
  "Whether the next iteration attempts a merge, as the library decides it: merging
   is on, the last iteration found a new program and a merge is due."
  [state]
  (boolean (and (merge-enabled? state)
                (:last-iteration-found-new-program? state)
                (pos? (:merges-due state 0)))))

(defn- component-count [state]
  (max 1 (count (:instructions (first (:candidates state))))))

(defn- remember-merge [state {:keys [parent-ids ancestor-id components]}]
  (let [[first-id second-id] parent-ids]
    (-> state
        (update-in [:merges-performed :ancestors] conj [first-id second-id ancestor-id])
        (update-in [:merges-performed :descriptions] conj
                   [first-id second-id (mapv :candidate-id components)]))))

(defn- settle-merge-counters
  "The merge counters after a round settles, as the library moves them: an
   accepted reflective candidate makes the next iteration eligible and, while
   merges remain, one more merge due; an accepted merge uses one up; a rejected
   merge changes nothing."
  [state kind outcome]
  (let [tested (:merges-tested state 0)
        maximum (get-in state [:config :max-merge-invocations] 5)]
    (cond
      (not (merge-enabled? state)) state
      (and (= :merge kind) (= :accepted outcome))
      (-> state (update :merges-due dec) (update :merges-tested inc))
      (and (not= :merge kind) (= :accepted outcome))
      (cond-> (assoc state :last-iteration-found-new-program? true)
        (< tested maximum) (update :merges-due inc))
      :else state)))

(defn scored-key
  "The identity of one recording of scores: candidate, scope and round."
  [candidate-id scope round-index]
  (str candidate-id "|" (name scope) "|" round-index))

(defn- merge-frontier [frontier candidate-id scores]
  (reduce-kv
    (fn [frontier index score]
      (let [best (get frontier index)]
        (cond
          (nil? best) (assoc frontier index {:score score :candidate-ids [candidate-id]})
          (> score (:score best)) (assoc frontier index {:score score :candidate-ids [candidate-id]})
          (= score (:score best)) (assoc-in frontier [index :candidate-ids]
                                            (conj (vec (:candidate-ids best)) candidate-id))
          :else frontier)))
    frontier
    scores))

(defn tree-state
  "Fold one GEPA event into the state of a tree run: candidates in creation
   order, per-example validation scores, the frontier derived from them, the
   metric calls spent, the rounds and the seeded random stream."
  [state event]
  (let [state (update (merge (initial-tree-state) state) :candidates vec)]
    (case (:event/type event)
      :gepa/optimization-started
      (assoc state
             :optimization-id (:optimization-id event)
             :sheet-id (:sheet-id event)
             :config (:config event)
             :metric-descriptor (:metric-descriptor event)
             :workflow-fingerprint (:workflow-fingerprint event)
             :started-at (:started-at event))

      :gepa/datasets-stored
      (assoc state
             :trainset-fingerprints (mapv example-fingerprint (:trainset event))
             :valset-fingerprints (mapv example-fingerprint (:valset event)))

      :gepa/candidate-created
      (let [candidate-id (:candidate-id event)]
        (if (contains? (:candidate-index state) candidate-id)
          state
          (let [reflecting-parent (:parent-id (unsettled-round state))
                components (component-count state)
                rotation (reduce max 0
                                 (keep (fn [parent-id]
                                         (some-> (get-in state [:candidate-index parent-id])
                                                 (->> (nth (:candidates state)))
                                                 :rotation
                                                 (as-> pointer
                                                   (if (= parent-id reflecting-parent)
                                                     (mod (inc pointer) components)
                                                     pointer))))
                                       (:parent-ids event)))]
            (-> state
                (assoc-in [:candidate-index candidate-id] (count (:candidates state)))
                (update :candidates conj
                        {:candidate-id candidate-id
                         :instructions (:instructions event)
                         :parent-ids (:parent-ids event)
                         :generation (:generation event)
                         :mutation-reason (:mutation-reason event)
                         :rotation rotation})))))

      :gepa/candidate-scored
      (let [{:keys [candidate-id scope round-index scores metric-calls]} event]
        (cond-> (-> state
                    (update :metric-calls + metric-calls)
                    (update :scored conj (scored-key candidate-id scope round-index)))
          (= :valset scope)
          (-> (update-in [:valset-scores candidate-id] merge scores)
              (update :frontier merge-frontier candidate-id scores))))

      :gepa/run-continued
      (let [candidates (mapv #(select-keys % [:candidate-id :instructions :parent-ids :generation
                                              :mutation-reason :rotation])
                             (:candidates event))
            scores (:valset-scores event)]
        (cond-> (assoc state
                       :continuation (select-keys event [:continues :continues-runtime
                                                         :reused-scores :unidentified-scores
                                                         :history])
                       :candidates candidates
                       :candidate-index (into {} (map-indexed (fn [i c] [(:candidate-id c) i]))
                                              candidates)
                       :valset-scores scores
                       :frontier (reduce (fn [frontier id] (merge-frontier frontier id (get scores id)))
                                         {} (filter #(contains? scores %) (:programs event)))
                       :carry-programs (:programs event)
                       :round-offset (:round-offset event)
                       :merges-due (:merges-due event)
                       :merges-tested (:merges-tested event)
                       :last-iteration-found-new-program?
                       (:last-iteration-found-new-program? event)
                       :merges-performed (:merges-performed event)
                       :carried-metric-calls (:carried-metric-calls event)
                       :budget-debt (:budget-debt event))
          (:random-state event) (assoc :random-state (:random-state event))
          (:sampler event) (assoc :sampler (:sampler event))))

      :gepa/round-started
      (cond-> (-> state
                  (assoc-in [:rounds (:round-index event)]
                            (select-keys event [:round-index :parent-id :component :minibatch
                                                :random-state :sampler :kind :parent-ids
                                                :ancestor-id :components :subsample
                                                :parent-subsample-scores :merge-attempted?]))
                  (assoc :random-state (:random-state event)))
        (:sampler event) (assoc :sampler (:sampler event))
        (merge-enabled? state) (assoc :last-iteration-found-new-program? false)
        (= :merge (:kind event)) (remember-merge event))

      :gepa/round-settled
      (let [parent-index (get-in state [:candidate-index (:parent-id event)])
            kind (or (:kind event) (get-in state [:rounds (:round-index event) :kind]) :reflective)
            components (component-count state)]
        (cond-> (-> state
                    (assoc-in [:rounds (:round-index event) :settled]
                              (select-keys event [:outcome :child-id :perfect? :reached-reflection?
                                                  :kind :parent-sums :merged-sum]))
                    (settle-merge-counters kind (:outcome event)))
          (and (:reached-reflection? event) parent-index)
          (update :candidates #(assoc % parent-index
                                      (update (nth % parent-index) :rotation
                                              (fn [pointer] (mod (inc pointer) components)))))))

      :gepa/optimization-completed
      (assoc state :status :completed
             :best-candidate-id (:best-candidate-id event)
             :completed-at (:completed-at event))

      :gepa/optimization-failed
      (assoc state :status :failed :error-message (:error-message event))

      state)))

(defn tree-candidate
  [state candidate-id]
  (when-let [index (get-in state [:candidate-index candidate-id])]
    (nth (:candidates state) index nil)))

(defn py-float-sum
  "sum() of floats as CPython 3.12 computes it, with Neumaier compensation."
  [numbers]
  (let [[total compensation]
        (reduce (fn [[total compensation] x]
                  (let [x (double x)
                        t (+ total x)]
                    [t (+ compensation (if (>= (Math/abs total) (Math/abs x))
                                         (+ (- total t) x)
                                         (+ (- x t) total)))]))
                [0.0 0.0]
                numbers)]
    (if (and (not (zero? compensation)) (Double/isFinite compensation))
      (+ total compensation)
      total)))

(defn library-average
  "The mean of a program's validation scores, in validation order, as the
   library computes it; nil when it has none."
  [scores]
  (when (seq scores)
    (/ (py-float-sum scores) (double (count scores)))))

(defn best-program-index
  "FullEvaluationPolicy.get_best_program over programs given as score vectors
   in validation order: the highest average, then the larger coverage, then the
   lowest index."
  [programs]
  (first
    (reduce (fn [[best-index best-average best-coverage :as best] [index scores]]
              (let [coverage (count scores)
                    average (or (library-average scores) Double/NEGATIVE_INFINITY)]
                (if (or (> average best-average)
                        (and (= average best-average) (> coverage best-coverage)))
                  [index average coverage]
                  best)))
            [-1 Double/NEGATIVE_INFINITY -1]
            (map-indexed vector programs))))

(defn- ordered-valset-scores [state candidate-id]
  (vec (vals (into (sorted-map) (get-in state [:valset-scores candidate-id])))))

(defn candidate-aggregate
  "The mean validation score of an evaluated candidate, else nil. The scores
   are summed in validation order as the library sums them."
  [state candidate-id]
  (library-average (ordered-valset-scores state candidate-id)))

(defn evaluated-candidates
  "The programs of a tree run in the library's sense: the candidates that have
   a validation evaluation, in creation order. A rejected child has none."
  [state]
  (filterv #(contains? (:valset-scores state) (:candidate-id %)) (:candidates state)))

(defn tree-best-candidate-id
  "The best evaluated candidate as the library's FullEvaluationPolicy picks it:
   the highest mean validation score, then the wider coverage, then the
   earliest created."
  [state]
  (let [programs (evaluated-candidates state)]
    (when (seq programs)
      (:candidate-id (nth programs (best-program-index
                                     (mapv #(ordered-valset-scores state (:candidate-id %))
                                           programs)))))))

(defn tree-best-candidate
  "The best evaluated candidate of a tree run as a candidate map, or nil."
  [state]
  (when-let [candidate-id (or (:best-candidate-id state) (tree-best-candidate-id state))]
    (when-let [candidate (tree-candidate state candidate-id)]
      (assoc candidate
             :optimization-id (:optimization-id state)
             :aggregate-score (candidate-aggregate state candidate-id)
             :scores (get-in state [:valset-scores candidate-id])))))

(defn tree-progress
  "The progress view of a tree run."
  [state]
  (let [used (:metric-calls state 0)
        budget (get-in state [:config :max-metric-calls] 0)
        best-id (or (:best-candidate-id state) (tree-best-candidate-id state))]
    (cond-> {:optimization-id (:optimization-id state)
             :status (:status state)
             :progress-percentage (if (pos? budget) (min 100.0 (* 100.0 (/ used budget))) 0.0)
             :metric-calls {:used used :reserved 0
                            :available (max 0 (- budget used (:budget-debt state 0)))
                            :budget budget}
             :candidates {:total (count (:candidates state))
                          :evaluated (count (:valset-scores state))}
             :frontier {:size (count (into #{} (mapcat :candidate-ids) (vals (:frontier state))))
                        :instances-covered (count (:frontier state))}
             :best-score (when best-id (candidate-aggregate state best-id))
             :best-candidate-id best-id}
      (:continuation state) (assoc :continues (get-in state [:continuation :continues])))))

(defn tree-frontier-view
  "The frontier of a tree run: for each validation example index, its best
   score and every candidate tied for it."
  [state]
  {:max-scores (into {} (map (fn [[fp {:keys [score]}]] [fp score])) (:frontier state))
   :best-at (into {} (map (fn [[fp {:keys [candidate-ids]}]] [fp (set candidate-ids)]))
                  (:frontier state))})

(defn next-round-index
  "The index of the round a tree run decides next. A run that continues another
   counts on from the rounds the run it continues decided, as one run would."
  [state]
  (+ (:round-offset state 0) (count (:rounds state))))

;; =============================================================================
;; Continuation
;; =============================================================================

(def ^:private transient-node-keys
  [:id :sheet-id :parent-id :children-ids :status :last-error])

(defn workflow-fingerprint
  "The identity of a workflow's content: its nodes as one nested tree in child
   order, with every field the workflow declares including its instructions,
   and its declared blackboard keys with their schemas. Node ids and the fields
   a run changes (status, last error) are left out, so rebuilding the same
   workflow gives the same fingerprint and any edit gives another."
  [nodes blackboard]
  (let [by-id (into {} (map (juxt :id identity)) nodes)
        root (first (filter #(nil? (:parent-id %)) nodes))
        tree (fn tree [node]
               (assoc (apply dissoc node transient-node-keys)
                      :children (mapv #(some-> (get by-id %) tree) (:children-ids node))))]
    (sha256-string
      (pr-str (canonical-value
                {:tree (some-> root tree)
                 :blackboard (->> blackboard
                                  (map (fn [entry] [(str (:key entry)) (:schema entry)]))
                                  (sort-by first)
                                  vec)})))))

(defn metric-identity
  "What identifies a metric: its kind, id, revision and configuration. The
   limits a run applies to it do not change what it measures."
  [descriptor]
  (select-keys descriptor [:kind :metric-id :revision :configuration]))

(defn- truthy-option [value]
  (not (contains? #{false "false" :false "no" "off"} value)))

(defn continuation-option
  "How the caller asked a run to continue another, wherever it passed the
   option: beside the others or inside :config. {:from uuid-or-nil :previous?
   boolean :invalid-from? boolean}. :previous? is true unless the caller turned
   continuation off; :invalid-from? is true when a run was named by something
   that is not an optimization id."
  [{:keys [config] :as options}]
  (let [pick (fn [k] (let [top (get options k)]
                       (if (some? top) top (get config k))))
        named (pick :inherit-from)
        previous (pick :inherit-from-previous)
        from (cond (uuid? named) named
                   (string? named) (parse-uuid named))]
    {:from from
     :invalid-from? (and (some? named) (nil? from))
     :previous? (or (nil? previous) (truthy-option previous))}))

(defn without-continuation-options
  "A run configuration without the options that say what to continue."
  [config]
  (dissoc config :inherit-from :inherit-from-previous))

(defn settled-prefix
  "The events of a run up to the point its last decided round ended: a round
   that was begun and never settled, and everything after it, is left out."
  [events]
  (let [settled (into #{} (comp (filter #(= :gepa/round-settled (:event/type %)))
                                (map :round-index))
                      events)
        open (first (filter #(and (= :gepa/round-started (:event/type %))
                                  (not (contains? settled (:round-index %))))
                            events))]
    (if open
      (vec (take-while #(not= (:event/id open) (:event/id %)) events))
      (vec events))))

(defn- first-score-by-fingerprint
  "The recorded score for each distinct example content: the earliest example's."
  [scores fingerprints]
  (reduce (fn [known [index score]]
            (let [fingerprint (nth fingerprints index nil)]
              (if (or (nil? fingerprint) (contains? known fingerprint))
                known
                (assoc known fingerprint score))))
          {}
          (sort-by key scores)))

(defn- scores-for-examples
  "The scores of known (by example content) that belong to the examples of the
   run being started, keyed by that run's example index."
  [known fingerprints]
  (into {}
        (keep (fn [[index fingerprint]]
                (when (contains? known fingerprint)
                  [index (double (get known fingerprint))])))
        (map-indexed vector fingerprints)))

(defn- carry-fields [state]
  (cond-> {:merges-due (:merges-due state 0)
           :merges-tested (:merges-tested state 0)
           :last-iteration-found-new-program? (boolean (:last-iteration-found-new-program? state))
           :merges-performed (:merges-performed state {:ancestors [] :descriptions []})}
    (:random-state state) (assoc :random-state (:random-state state))
    (:sampler state) (assoc :sampler (:sampler state))))

(defn carry-over-tree-run
  "What a run carries over from a tree run it continues, read from that run's
   events alone: its candidates with their ancestry and rotation, its frontier
   inputs, the minibatch schedule and random-stream position, the merge
   counters and the metric calls it spent. A recorded score is carried only
   for an example identical in content to one of the new run's examples, and
   only on the same workflow content and the same metric. A run still
   deciding a round is carried as of its last settled round. Nil when the run
   evaluated no candidate."
  [{:keys [continues events valset-fingerprints workflow-fingerprint metric-descriptor]}]
  (let [source (reduce tree-state nil (settled-prefix events))
        programs (mapv :candidate-id (evaluated-candidates source))]
    (when (seq programs)
      (let [same-evidence? (and (some? workflow-fingerprint)
                                (= workflow-fingerprint (:workflow-fingerprint source))
                                (= (metric-identity metric-descriptor)
                                   (metric-identity (:metric-descriptor source))))
            carried (into {}
                          (keep (fn [id]
                                  (let [scores (when same-evidence?
                                                 (scores-for-examples
                                                   (first-score-by-fingerprint
                                                     (get-in source [:valset-scores id])
                                                     (:valset-fingerprints source))
                                                   valset-fingerprints))]
                                    (when (seq scores) [id scores]))))
                          programs)
            recorded (reduce + (map #(count (get-in source [:valset-scores %])) programs))
            reused (reduce + (map count (vals carried)))
            spent (:metric-calls source 0)]
        (merge
          {:continues continues
           :continues-runtime :tree
           :candidates (mapv #(select-keys % [:candidate-id :instructions :parent-ids :generation
                                              :mutation-reason :rotation])
                             (:candidates source))
           :programs programs
           :valset-scores carried
           :round-offset (next-round-index source)
           :carried-metric-calls (+ spent (:carried-metric-calls source 0))
           :budget-debt (max 0 (- (+ spent (:budget-debt source 0))
                                  (get-in source [:config :max-metric-calls] 0)))
           :reused-scores reused
           :unidentified-scores (- recorded reused)}
          (carry-fields source))))))

(defn workflow-fingerprint-of-snapshot
  "The workflow fingerprint of the workflow an execution ran, from the snapshot
   its start recorded."
  [snapshot]
  (workflow-fingerprint (vals (:nodes-by-id snapshot)) (vals (:blackboard-entries snapshot))))

(defn- first-created
  "The candidate-created events of a run, the first for each candidate, in order."
  [events]
  (second (reduce (fn [[seen out] event]
                    (let [id (:candidate-id event)]
                      (if (contains? seen id) [seen out] [(conj seen id) (conj out event)])))
                  [#{} []]
                  (filter #(= :gepa/candidate-created (:event/type %)) events))))

(defn- legacy-score-evidence
  "The recorded scores of one earlier-runtime candidate that can be identified:
   by example index, those whose execution is found, ran the candidate's own
   instructions and ran the workflow content the new run has."
  [{:keys [instructions scores trace-ids ticks workflow-fingerprint]}]
  (into {}
        (keep (fn [[index score]]
                (let [tick (get ticks (nth trace-ids index nil))
                      snapshot (:execution-snapshot tick)]
                  (when (and snapshot
                             (= instructions (:instructions tick))
                             (= workflow-fingerprint
                                (workflow-fingerprint-of-snapshot snapshot)))
                    [index score]))))
        (map-indexed vector scores)))

(defn carry-over-legacy-run
  "What a run carries over from a run the earlier runtime recorded: its
   candidates with their ancestry, its mutation and merge history and the
   merges already performed. It recorded no seeded random stream or round
   schedule, so the continuing run starts both from its own seed. A recorded
   score is carried only when its example is found in the run's stored
   datasets, its metric in the recorded metric identity and its workflow in the
   execution that produced it, and it equals the new run's example, workflow
   and metric. Nil when the run evaluated no candidate."
  [{:keys [continues events ticks valset-fingerprints workflow-fingerprint metric-descriptor]}]
  (let [started (first (filter #(= :gepa/optimization-started (:event/type %)) events))
        datasets (first (filter #(= :gepa/datasets-stored (:event/type %)) events))
        old-fingerprints (mapv example-fingerprint (:valset datasets))
        created (first-created events)
        evaluated (into {} (map (juxt :candidate-id identity))
                        (filter #(= :gepa/candidate-evaluated (:event/type %)) events))
        gstate (gepa-state {} events)
        ids (vec (map :candidate-id created))
        id-of (fn [index] (nth ids index nil))
        same-metric? (and (:metric-descriptor started)
                          (= (metric-identity metric-descriptor)
                             (metric-identity (:metric-descriptor started))))
        programs (filterv #(contains? evaluated %) ids)]
    (when (seq programs)
      (let [carried (into {}
                          (keep (fn [id]
                                  (let [evaluation (get evaluated id)
                                        instructions (some #(when (= id (:candidate-id %))
                                                              (:instructions %))
                                                           created)
                                        scores (when (and same-metric? (some? workflow-fingerprint)
                                                          (= (count old-fingerprints)
                                                             (count (:scores evaluation))))
                                                 (scores-for-examples
                                                   (first-score-by-fingerprint
                                                     (legacy-score-evidence
                                                       {:instructions instructions
                                                        :scores (:scores evaluation)
                                                        :trace-ids (:trace-ids evaluation)
                                                        :ticks ticks
                                                        :workflow-fingerprint workflow-fingerprint})
                                                     old-fingerprints)
                                                   valset-fingerprints))]
                                    (when (seq scores) [id scores]))))
                          programs)
            recorded (reduce + (map #(count (:scores (get evaluated %))) programs))
            reused (reduce + (map count (vals carried)))
            mapped (fn [triple] (mapv id-of triple))]
        {:continues continues
         :continues-runtime :legacy
         :candidates (vec (map-indexed
                            (fn [index event]
                              {:candidate-id (:candidate-id event)
                               :instructions (:instructions event)
                               :parent-ids (vec (:parent-ids event))
                               :generation (or (:generation event) 0)
                               :mutation-reason (:mutation-reason event)
                               :rotation (get-in gstate [:round-robin-state index] 0)})
                            created))
         :programs programs
         :valset-scores carried
         :round-offset 0
         :carried-metric-calls 0
         :budget-debt 0
         :reused-scores reused
         :unidentified-scores (- recorded reused)
         :merges-due 0
         :merges-tested 0
         :last-iteration-found-new-program? false
         :merges-performed
         {:ancestors (vec (map mapped (get-in gstate [:merge-state :ancestor-logs])))
          :descriptions (vec (map (fn [[first-id second-id taken]]
                                    [(id-of first-id) (id-of second-id) (mapv id-of taken)])
                                  (get-in gstate [:merge-state :merge-descs])))}
         :history
         {:mutations (vec (map #(select-keys % [:parent-id :component-updated :proposed-instructions
                                                :iteration :parent-sum :proposed-sum :accepted?])
                               (filter #(= :gepa/subsample-evaluated (:event/type %)) events)))
          :merges (vec (map #(select-keys % [:parent1-id :parent2-id :ancestor-id
                                             :child-candidate-id :merged-instructions])
                            (filter #(= :gepa/crossover-performed (:event/type %)) events)))}}))))

(defn carry-missing
  "The carried programs that lack a score on some validation example of this
   run, in creation order, with the example indices each lacks."
  [state]
  (let [indices (range (count (:valset-fingerprints state)))]
    (into []
          (keep (fn [id]
                  (let [have (get-in state [:valset-scores id])
                        missing (into [] (remove #(contains? have %)) indices)]
                    (when (seq missing) [id missing]))))
          (:carry-programs state))))

(defn seed-covered?
  "Whether a candidate with exactly these instructions is already in the run."
  [state instructions]
  (boolean (some #(= instructions (:instructions %)) (:candidates state))))

(defn with-root-inputs
  "The plan of a tree run with the inputs its root run starts with, which depend
   on what the run recorded at its start: the validation examples, the
   instructions the workflow has now, whether a carried candidate already holds
   them and whether every carried candidate has its scores."
  [plan state valset]
  (let [instructions (into {} (map (juxt :name :instruction)) (:components plan))]
    (assoc plan
           :extra-ticks (count (:carry-programs state))
           :inputs {:gepa-seeded? (seed-covered? state instructions)
                    :gepa-finished? false
                    :gepa-carried? (empty? (carry-missing state))
                    :gepa-valset-items (into []
                                             (map-indexed
                                               (fn [index example]
                                                 {:scope "val" :index index
                                                  :fingerprint (example-fingerprint example)}))
                                             valset)
                    :gepa-candidate-instructions instructions})))

(defn tree-budget-reached?
  "Whether the run's metric budget is spent. A run spends its own budget; the
   amount by which the run it continues overshot its own is spent first."
  [state]
  (>= (+ (:metric-calls state 0) (:budget-debt state 0))
      (get-in state [:config :max-metric-calls] 0)))

(defn- py-set-slot
  "The slot CPython's set uses for a non-negative int key: the key's own slot
   or the first free one, probing linearly then by perturbation."
  [table key]
  (let [mask (dec (count table))]
    (loop [i (bit-and key mask)
           perturb key]
      (let [probes (if (<= (+ i 9) mask) 9 0)
            found (loop [j i n 0]
                    (when (<= n probes)
                      (let [entry (nth table j)]
                        (if (or (nil? entry) (= entry key))
                          j
                          (recur (inc j) (inc n))))))]
        (or found
            (let [perturb (unsigned-bit-shift-right perturb 5)]
              (recur (bit-and (+ (* i 5) 1 perturb) mask) perturb)))))))

(defn- py-set-insert-clean [table key]
  (assoc table (py-set-slot table key) key))

(defn- py-set-resized [table minused]
  (let [size (loop [size 8] (if (<= size minused) (recur (bit-shift-left size 1)) size))]
    (reduce py-set-insert-clean (vec (repeat size nil)) (remove nil? table))))

(defn- py-set-add
  "set.add(key) on a CPython 3.12 set of non-negative ints. The set is
   {:table [slot ...] :used n}; its iteration order is the table order."
  [{:keys [table used] :as py-set} key]
  (let [slot (py-set-slot table key)]
    (if (= key (nth table slot))
      py-set
      (let [table (assoc table slot key)
            used (inc used)
            mask (dec (count table))]
        (if (< (* used 5) (* mask 3))
          {:table table :used used}
          {:table (py-set-resized table (if (> used 50000) (* used 2) (* used 4)))
           :used used})))))

(defn- py-set-of
  "The set built by adding the keys in order."
  [keys]
  (reduce py-set-add {:table (vec (repeat 8 nil)) :used 0} keys))

(defn- py-set-elements [{:keys [table]}]
  (vec (remove nil? table)))

(defn- py-set-copy
  "set(other) for a set: the copy CPython makes, which may use a table of
   another size and so iterate in another order."
  [{:keys [table used] :as other}]
  (if (zero? used)
    (py-set-of [])
    (let [empty-table (vec (repeat 8 nil))
          resized (if (>= (* used 5) (* 7 3))
                    (py-set-resized empty-table (* used 2))
                    empty-table)]
      (if (= (count resized) (count table))
        {:table table :used used}
        {:table (reduce py-set-insert-clean resized (remove nil? table))
         :used used}))))

(defn- dominated-programs [fronts programs]
  (loop [dominated #{}]
    (let [found (first
                  (filter
                    (fn [y]
                      (and (not (contains? dominated y))
                           (let [others (disj (set/difference (set programs) dominated) y)]
                             (every? (fn [front] (some #(contains? others %) (py-set-elements front)))
                                     (filter #(some #{y} (py-set-elements %)) fronts)))))
                    programs))]
      (if found (recur (conj dominated found)) dominated))))

(defn- first-appearance-counts [fronts]
  (reduce (fn [{:keys [order counts]} program]
            {:order (if (contains? counts program) order (conj order program))
             :counts (update counts program (fnil inc 0))})
          {:order [] :counts {}}
          (mapcat py-set-elements fronts)))

(defn- surviving-fronts
  "remove_dominated_programs over the fronts: the frontier sets, one per
   validation example in order, without the dominated programs."
  [fronts scores]
  (let [sets (mapv (comp py-set-copy py-set-of) fronts)
        {:keys [order]} (first-appearance-counts sets)
        programs (vec (sort-by #(nth scores %) order))
        dominated (dominated-programs sets programs)
        dominators (into #{} (remove dominated) programs)]
    (mapv (fn [front] (py-set-of (filter dominators (py-set-elements front)))) sets)))

(defn parent-selection-pool
  "The list the library draws a parent from. fronts holds, for each validation
   example in order, the program indices tied for its best score in the order
   they joined the frontier; scores is each program's average. Dominated
   programs are removed, then each remaining program appears once per example
   it is best on, in order of first appearance."
  [fronts scores]
  (let [kept (surviving-fronts fronts scores)
        {:keys [order counts]} (first-appearance-counts kept)]
    (when (empty? order)
      (throw (ex-info "No Pareto programs survived filtering" {})))
    (vec (mapcat #(repeat (get counts %) %) order))))

(defn merge-candidates
  "find_dominator_programs: the programs left on the fronts once the dominated
   are removed, in the order the library's set of them iterates."
  [fronts scores]
  (py-set-elements (py-set-of (mapcat py-set-elements (surviving-fronts fronts scores)))))

(defn select-parent
  "random.choice over the sampling list. Returns [program-index next-stream]."
  [stream fronts scores]
  (py-random-choice stream (parent-selection-pool fronts scores)))

(defn- padded-shuffle [stream ids minibatch-size]
  (let [[shuffled stream] (py-random-shuffle stream ids)
        remainder (mod (count ids) minibatch-size)
        padding (if (zero? remainder) 0 (- minibatch-size remainder))
        order (distinct shuffled)]
    [(loop [padded shuffled counts (frequencies shuffled) n padding]
       (if (zero? n)
         padded
         (let [lowest (apply min (vals counts))
               picked (last (filter #(= lowest (get counts %)) order))]
           (recur (conj padded picked) (update counts picked inc) (dec n)))))
     stream]))

(defn next-minibatch
  "EpochShuffledBatchSampler.next_minibatch_ids for one call in iteration
   (the library's 0-based state.i). sampler is nil before the first call, then
   what the previous call returned. Returns {:ids :sampler :rng}."
  [{:keys [rng sampler trainset-size minibatch-size iteration]}]
  (let [{:keys [epoch shuffled size] :or {epoch -1 shuffled [] size 0}} sampler
        base (* iteration minibatch-size)
        current-epoch (if (= epoch -1) 0 (quot base (max (count shuffled) 1)))
        refresh? (or (empty? shuffled) (not= trainset-size size) (> current-epoch epoch))
        [shuffled rng epoch] (if refresh?
                               (let [[padded rng] (padded-shuffle rng (vec (range trainset-size))
                                                                  minibatch-size)]
                                 [padded rng current-epoch])
                               [shuffled rng epoch])
        start (mod base (count shuffled))]
    {:ids (subvec shuffled start (+ start minibatch-size))
     :sampler {:epoch epoch :shuffled shuffled :size trainset-size}
     :rng rng}))

(defn- state-selection-input [state]
  (let [programs (evaluated-candidates state)
        index-of (into {} (map-indexed (fn [i c] [(:candidate-id c) i])) programs)
        fronts (mapv (fn [index]
                       (into [] (keep index-of) (get-in state [:frontier index :candidate-ids])))
                     (sort (keys (:frontier state))))]
    {:programs programs
     :fronts fronts
     :scores (mapv #(library-average (ordered-valset-scores state (:candidate-id %))) programs)}))

(defn parent-pool
  "The list a round draws its parent from, given the state before the round."
  [state]
  (let [{:keys [fronts scores]} (state-selection-input state)]
    (parent-selection-pool fronts scores)))

(defn choose-round
  "Choose one round's parent, component and training minibatch as the library
   does in one iteration. Pure: it takes the run's state, whose random stream
   and sampler it continues, and returns the choices with the stream and the
   sampler after them. The round index is the library's 0-based state.i."
  [{:keys [state trainset-fingerprints component-names minibatch-size round-index seed]}]
  (let [{:keys [programs fronts scores]} (state-selection-input state)
        stream (or (:random-state state) (py-random-seed seed))
        [parent-index stream] (select-parent stream fronts scores)
        parent (nth programs parent-index)
        names (filterv #(contains? (:instructions parent) %) component-names)
        component (nth names (mod (:rotation parent 0) (count names)))
        {:keys [ids sampler rng]} (next-minibatch {:rng stream
                                                   :sampler (:sampler state)
                                                   :trainset-size (count trainset-fingerprints)
                                                   :minibatch-size minibatch-size
                                                   :iteration round-index})]
    {:parent-id (:candidate-id parent)
     :component component
     :minibatch (mapv (fn [index] {:index index :fingerprint (nth trainset-fingerprints index)})
                      ids)
     :random-state rng
     :sampler sampler}))

(defn- py-set-has? [py-set key]
  (boolean (some #(= key %) (py-set-elements py-set))))

(defn- py-set-intersection
  "a & b for two sets: the elements of the smaller operand, the right one when
   the sizes are equal, that the other holds, added in that operand's order."
  [a b]
  (let [[larger smaller] (if (> (:used b) (:used a)) [b a] [a b])
        held (set (py-set-elements larger))]
    (py-set-of (filter held (py-set-elements smaller)))))

(defn- add-ancestors [parent-lists found node]
  (reduce (fn [found parent]
            (if (and (some? parent) (not (py-set-has? found parent)))
              (add-ancestors parent-lists (py-set-add found parent) parent)
              found))
          found
          (nth parent-lists node)))

(defn- ancestors-of [parent-lists node]
  (py-set-elements (add-ancestors parent-lists (py-set-of []) node)))

(defn- desirable-predictors? [instructions components ancestor id1 id2]
  (boolean
    (some (fn [component]
            (let [anc (get-in instructions [ancestor component])
                  first-text (get-in instructions [id1 component])
                  second-text (get-in instructions [id2 component])]
              (and (or (= anc first-text) (= anc second-text))
                   (not= first-text second-text))))
          components)))

(defn- usable-ancestors [{:keys [performed agg-scores instructions components]} i j common]
  (filterv (fn [ancestor]
             (not (or (contains? (:ancestors performed) [i j ancestor])
                      (> (nth agg-scores ancestor) (nth agg-scores i))
                      (> (nth agg-scores ancestor) (nth agg-scores j))
                      (not (desirable-predictors? instructions components ancestor i j)))))
           common))

(def ^:private merge-attempt-limit 10)

(defn- find-ancestor-pair
  "find_common_ancestor_pair: [[i j ancestor] stream], or [nil stream]."
  [stream {:keys [parent-lists candidates agg-scores] :as merge-input}]
  (loop [attempt 0 stream stream]
    (if (or (= attempt merge-attempt-limit) (< (count candidates) 2))
      [nil stream]
      (let [[[drawn-first drawn-second] stream] (py-random-sample stream candidates 2)
            [i j] (if (< drawn-second drawn-first) [drawn-second drawn-first] [drawn-first drawn-second])
            ancestors-i (ancestors-of parent-lists i)
            ancestors-j (ancestors-of parent-lists j)]
        (if (or (some #{j} ancestors-i) (some #{i} ancestors-j))
          (recur (inc attempt) stream)
          (let [common (py-set-elements (py-set-intersection (py-set-of ancestors-i)
                                                             (py-set-of ancestors-j)))
                usable (usable-ancestors merge-input i j common)]
            (if (seq usable)
              (let [[[ancestor] stream] (py-random-choices stream usable 1
                                                           (map #(nth agg-scores %) usable))]
                [[i j ancestor] stream])
              (recur (inc attempt) stream))))))))

(defn- take-component
  "The program a merged component is taken from, with the stream after any
   draw: the one that changed it when the other still holds the ancestor's, the
   better one when both changed it, either when they tie, the first when
   neither changed it."
  [{:keys [instructions agg-scores]} ancestor id1 id2 [taken stream] component]
  (let [anc (get-in instructions [ancestor component])
        first-text (get-in instructions [id1 component])
        second-text (get-in instructions [id2 component])]
    (cond
      (and (or (= anc first-text) (= anc second-text)) (not= first-text second-text))
      [(conj taken (if (= anc first-text) id2 id1)) stream]

      (and (not= anc first-text) (not= anc second-text))
      (let [first-score (nth agg-scores id1)
            second-score (nth agg-scores id2)]
        (cond
          (> first-score second-score) [(conj taken id1) stream]
          (> second-score first-score) [(conj taken id2) stream]
          :else (let [[picked stream] (py-random-choice stream [id1 id2])]
                  [(conj taken picked) stream])))

      :else [(conj taken id1) stream])))

(defn attempt-merge
  "sample_and_attempt_merge_programs_by_common_predictors. Returns
   [{:ids [id1 id2 ancestor] :taken [program-per-component]} stream], or
   [nil stream]."
  [stream {:keys [candidates parent-lists performed components overlapping?] :as merge-input}]
  (if (or (< (count candidates) 2) (< (count parent-lists) 3))
    [nil stream]
    (loop [attempt 0 stream stream]
      (if (= attempt merge-attempt-limit)
        [nil stream]
        (let [[triple stream] (find-ancestor-pair stream merge-input)]
          (if (or (nil? triple) (contains? (:ancestors performed) triple))
            (recur (inc attempt) stream)
            (let [[id1 id2 ancestor] triple
                  [taken stream] (reduce (partial take-component merge-input ancestor id1 id2)
                                         [[] stream]
                                         components)]
              (if (or (contains? (:descriptions performed) [id1 id2 taken])
                      (not (overlapping? id1 id2)))
                (recur (inc attempt) stream)
                [{:ids triple :taken taken} stream]))))))))

(defn select-merge-subsample
  "select_eval_subsample_for_merged_program: five validation examples drawn
   from the ones both parents scored, parent one better first, then parent two
   better, then the ties, topped up from the rest. scores1 and scores2 map a
   validation index to a score. Returns [indices stream]."
  [stream scores1 scores2]
  (let [wanted 5
        common (py-set-elements (py-set-intersection (py-set-of (sort (keys scores1)))
                                                     (py-set-of (sort (keys scores2)))))
        first-better (filterv #(> (get scores1 %) (get scores2 %)) common)
        second-better (filterv #(> (get scores2 %) (get scores1 %)) common)
        tied (filterv #(not (or (some #{%} first-better) (some #{%} second-better))) common)
        per-bucket (max 1 (long (Math/ceil (/ wanted 3.0))))
        [selected stream]
        (reduce (fn [[selected stream] bucket]
                  (if (>= (count selected) wanted)
                    (reduced [selected stream])
                    (let [chosen (set selected)
                          available (vec (remove chosen bucket))
                          take-count (min (count available) per-bucket (- wanted (count selected)))]
                      (if (pos? take-count)
                        (let [[picked stream] (py-random-sample stream available take-count)]
                          [(into selected picked) stream])
                        [selected stream]))))
                [[] stream]
                [first-better second-better tied])
        remaining (- wanted (count selected))
        [selected stream]
        (if (pos? remaining)
          (let [chosen (set selected)
                unused (vec (remove chosen common))]
            (cond
              (>= (count unused) remaining)
              (let [[picked stream] (py-random-sample stream unused remaining)]
                [(into selected picked) stream])
              (seq common)
              (let [[picked stream] (py-random-choices stream common remaining nil)]
                [(into selected picked) stream])
              :else [selected stream]))
          [selected stream])]
    [(vec (take wanted selected)) stream]))

(defn merge-accepted?
  "The library's merge acceptance: the merged candidate's score sum on the
   subsample reaches the better of its two parents' sums."
  [[parent-scores-1 parent-scores-2] merged-scores]
  (>= (py-float-sum merged-scores)
      (max (py-float-sum parent-scores-1) (py-float-sum parent-scores-2))))

(defn invalid-merge-config
  "The reason a merge configuration is refused, or nil."
  [config]
  (when (and (true? (:use-merge config))
             (some? (:val-overlap-floor config))
             (not (pos? (:val-overlap-floor config))))
    "val_overlap_floor should be a positive integer"))

(defn choose-merge
  "The library's merge attempt for one iteration, drawn from the stream:
   {:random-state stream} when it finds no merge, otherwise {:random-state
   stream :merge round} where round carries the pair, the ancestor, the program
   each component is taken from, the validation subsample and the parents'
   scores on it."
  [{:keys [state stream component-names valset-fingerprints]}]
  (let [{:keys [programs fronts scores]} (state-selection-input state)
        index-of (into {} (map-indexed (fn [i c] [(:candidate-id c) i])) programs)
        instructions (mapv :instructions programs)
        val-scores (mapv #(get-in state [:valset-scores (:candidate-id %)]) programs)
        floor (get-in state [:config :val-overlap-floor] 5)
        performed (let [{:keys [ancestors descriptions]} (:merges-performed state)]
                    {:ancestors (into #{} (map (fn [ids] (mapv index-of ids))) ancestors)
                     :descriptions (into #{} (map (fn [[a b taken]]
                                                    [(index-of a) (index-of b) (mapv index-of taken)]))
                                         descriptions)})
        merge-input {:candidates (merge-candidates fronts scores)
                     :parent-lists (mapv (fn [program]
                                           (mapv #(when % (get index-of %)) (:parent-ids program)))
                                         programs)
                     :performed performed
                     :agg-scores scores
                     :instructions instructions
                     :components (filterv #(contains? (first instructions) %) component-names)
                     :overlapping? (fn [id1 id2]
                                     (>= (count (set/intersection (set (keys (nth val-scores id1)))
                                                                  (set (keys (nth val-scores id2)))))
                                         floor))}
        [attempt stream] (attempt-merge stream merge-input)]
    (if-not attempt
      {:random-state stream}
      (let [[id1 id2 ancestor] (:ids attempt)
            scores1 (nth val-scores id1)
            scores2 (nth val-scores id2)
            [subsample stream] (select-merge-subsample stream scores1 scores2)]
        {:random-state stream
         :merge {:kind :merge
                 :parent-ids [(:candidate-id (nth programs id1)) (:candidate-id (nth programs id2))]
                 :ancestor-id (:candidate-id (nth programs ancestor))
                 :components (mapv (fn [component from]
                                     {:component component
                                      :candidate-id (:candidate-id (nth programs from))})
                                   (:components merge-input) (:taken attempt))
                 :subsample (mapv (fn [index] {:index index :fingerprint (nth valset-fingerprints index)})
                                  subsample)
                 :parent-subsample-scores [(mapv #(double (get scores1 %)) subsample)
                                           (mapv #(double (get scores2 %)) subsample)]
                 :random-state stream}}))))

(defn choose-iteration
  "One library iteration's choices. When a merge is scheduled the library tries
   it first, drawing from the stream; a merge it finds is the round, and when it
   finds none the round is the reflective one, drawn from the stream after the
   merge's draws."
  [{:keys [state] :as input}]
  (if-not (merge-scheduled? state)
    (assoc (choose-round input) :kind :reflective)
    (let [stream (or (:random-state state) (py-random-seed (:seed input)))
          {:keys [merge random-state]} (choose-merge (assoc input :stream stream))]
      (if merge
        (cond-> merge (:sampler state) (assoc :sampler (:sampler state)))
        (assoc (choose-round (assoc-in input [:state :random-state] random-state))
               :kind :reflective :merge-attempted? true)))))

(defn merged-instructions
  "The instructions of a merge round's candidate: each component from the
   program the round took it from."
  [state {:keys [components]}]
  (into {} (map (fn [{:keys [component candidate-id]}]
                  [component (get-in (tree-candidate state candidate-id) [:instructions component])]))
        components))

(defn reflective-examples
  "The examples the proposer reflects on, as the library builds them: one per
   graded training example in minibatch order, each with the target's input
   fields only, the generated outputs and the feedback."
  [{:keys [trainset input-keys results]}]
  (into []
        (comp (filter #(number? (get-in % [:gepa-grade :score])))
              (map (fn [{:keys [index gepa-grade]}]
                     (let [row (nth trainset index)]
                       (make-reflective-example
                         (into {} (map (fn [k] [(name k) (get row (name k))])) input-keys)
                         (into {} (map (fn [[k v]] [(name k) v])) (:output gepa-grade))
                         (or (:feedback gepa-grade) ""))))))
        results))

(defn graded-results
  "The results of one map-each evaluation, or an exception naming every example
   that did not produce a grade. A failed or ungraded example is never a score."
  [label results]
  (let [problems (keep-indexed
                   (fn [position result]
                     (cond
                       (not (map? result))
                       {:position position :reason "no result"}
                       (= :failure (:__status result))
                       {:position position :index (:index result)
                        :reason (or (:__error result) "failed")}
                       (nil? (:gepa-grade result))
                       {:position position :index (:index result) :reason "no grade was produced"}))
                   results)]
    (when (seq problems)
      (throw (ex-info (str label " failed for " (count problems) " of " (count results)
                           " example(s): "
                           (str/join "; " (map #(str "position " (:position %) " (dataset index "
                                                     (:index %) "): " (:reason %))
                                               problems)))
                      {:failed-positions (mapv :position problems)
                       :problems (vec problems)})))
    (vec results)))

(defn results->scores
  "Per-example scores, run references and content fingerprints of graded
   results, keyed by dataset index."
  [results]
  {:scores (into {} (map (fn [r] [(:index r) (double (get-in r [:gepa-grade :score]))])) results)
   :run-ids (into {} (map (fn [r] [(:index r) (get-in r [:gepa-grade :run-id])])) results)
   :fingerprints (into {} (map (fn [r] [(:index r) (:fingerprint r)])) results)
   :metric-calls (count results)})

(defn result-scores [results]
  (mapv #(double (get-in % [:gepa-grade :score])) results))

(defn reflection-plan
  "What a parent's evaluation on its training minibatch gives the proposer:
   whether it is perfect, its reflective examples and their rendering."
  [{:keys [trainset input-keys results config]}]
  (let [scores (result-scores results)
        examples (reflective-examples {:trainset trainset :input-keys input-keys
                                       :results results})
        perfect-score (or (:perfect-score config) 1.0)
        perfect? (boolean (and (seq scores) (every? #(>= % perfect-score) scores)))
        perfect-skip? (boolean (and perfect? (get config :skip-perfect-score true)))]
    {:perfect? perfect?
     :perfect-skip? perfect-skip?
     :examples examples
     :worth-proposing? (boolean (and (seq examples) (not perfect-skip?)))
     :formatted (format-reflective-examples examples)}))

(defn strictly-improves?
  "The reference's acceptance rule: the child's score sum on the minibatch is
   strictly greater than the parent's on the same examples."
  [parent-scores child-scores]
  (> (reduce + 0.0 child-scores) (reduce + 0.0 parent-scores)))

(def proposal-closing-line
  "The library template's last line. It asks for a fenced reply, which the
   proposal step's typed output replaces."
  "Provide the new instructions within ``` blocks.")

(def proposal-task-text
  "The library template's task text, without the closing line."
  (subs python-gepa-prompt-template
        (str/index-of python-gepa-prompt-template
                      "Your task is to write a new instruction for the assistant.")
        (str/index-of python-gepa-prompt-template (str "\n\n" proposal-closing-line))))

(def ^:private proposal-framing-lines
  (str/split-lines python-gepa-prompt-template))

(def proposal-current-instruction-description
  "The template's sentence that introduces the current instruction."
  (first proposal-framing-lines))

(def proposal-examples-description
  "The template's sentence that introduces the examples with feedback."
  (some #(when (str/starts-with? % "The following are examples") %) proposal-framing-lines))

(defn proposal-blackboard
  "The blackboard keys of a proposal step. The two inputs are described by the
   library template's own framing sentences."
  [_template]
  {:current-instruction [:string {:description proposal-current-instruction-description}]
   :examples-with-feedback [:string {:description proposal-examples-description}]
   :reasoning [:string {:description "Your analysis of the examples and their feedback, written before the new instruction"}]
   :new-instruction [:string {:description "The new instruction for the assistant"}]})

(defn reflection-template-parts
  "How a reflection prompt template becomes a proposal step: the step's
   instruction and the order of its two inputs. The default template gives its
   task text. Any other template gives its whole text with the two placeholders
   removed, less the library's closing line. A template missing a placeholder
   is refused."
  [template]
  (if (or (nil? template) (= template python-gepa-prompt-template))
    {:instruction proposal-task-text
     :reads [:current-instruction :examples-with-feedback]}
    (do
      (validate-prompt-template template)
      (let [current-at (str/index-of template "<curr_param>")
            examples-at (str/index-of template "<side_info>")
            text (-> template
                     (str/replace "<curr_param>" "")
                     (str/replace "<side_info>" "")
                     str/trim)
            text (if (str/ends-with? text proposal-closing-line)
                   (str/trim (subs text 0 (- (count text) (count proposal-closing-line))))
                   text)]
        {:instruction text
         :reads (if (< current-at examples-at)
                  [:current-instruction :examples-with-feedback]
                  [:examples-with-feedback :current-instruction])}))))

(defn proposal-step
  "The model step that proposes a new instruction: it reads the current
   instruction and the examples, writes its reasoning and then the new
   instruction. A temporary provider failure is attempted once more and a
   permanent refusal is not sent again."
  [step-name {:keys [template model options]}]
  (let [{:keys [instruction reads]} (reflection-template-parts template)]
    (apply sheet/llm step-name
           :instruction instruction
           :reads reads
           :writes [:reasoning :new-instruction]
           :options (assoc (or options {}) :max-retries 1)
           (when model [:model model]))))

(defn template-for-component
  "The reflection template a component's proposals use: its own when the
   configured template is a map holding one, otherwise the one for every
   component, otherwise nil for the default."
  [template component]
  (if (map? template)
    (some (fn [[k v]] (when (= (name k) (str component)) v)) template)
    template))

(defn proposal-nodes
  "The proposal nodes of a round: one step for the whole run when the template
   is the same for every component, otherwise one step per component chosen by
   the component the round reflects on."
  [{:keys [template components model options]}]
  (if (map? template)
    [(apply sheet/fallback "propose"
            (for [component components]
              (sheet/sequence (str "propose-" component "-path")
                (sheet/condition (str "reflects-on-" component)
                                 :check {:key :gepa-component :op :equals :value (str component)})
                (proposal-step (str "propose-" component)
                               {:template (template-for-component template component)
                                :model model :options options}))))]
    [(proposal-step "propose" {:template template :model model :options options})]))

(def ^:private example-item-schema
  [:map [:scope :string] [:index :int] [:fingerprint :string]])

(defn- grade-schema [output-keys schemas]
  [:map
   [:score :double]
   [:feedback [:maybe :string]]
   [:run-id :uuid]
   [:output (if (seq output-keys)
              (into [:map] (map (fn [k] [k {:optional true} (get schemas k)])) output-keys)
              [:map {:closed true}])]])

(defn- result-item-schema [output-keys schemas]
  [:map
   [:scope :string]
   [:index :int]
   [:fingerprint :string]
   [:gepa-grade {:optional true} (grade-schema output-keys schemas)]
   [:__status {:optional true} [:= :failure]]
   [:__error {:optional true} :string]])

(defn- step-fn [step-name]
  (str "ai.obney.orc.gepa.core."
       (if (contains? #{"mark-skipped" "judge-rubric" "judge-score" "judge-inputs"} step-name)
         "logic/"
         "todo-processors/tree-")
       step-name))

(defn- short-hash [value]
  (subs (sha256-string (pr-str (canonical-value value))) 0 12))

(def ^:private judge-evidence-keys
  [:host-instruction :host-inputs :host-outputs :original-task])

(defn judge-result-key
  "The blackboard key holding one built-in judge's grade in an evaluation."
  [dim]
  (keyword (str "gepa-judge-" (name dim))))

(def ^:private judge-result-schema
  [:map [:score :double] [:feedback :string] [:reasoning :string]])

(defn judge-evidence-schemas
  "The blackboard entries a judge reads as evidence, taken from a built judge's
   declared blackboard."
  [blackboard]
  (select-keys blackboard judge-evidence-keys))

(defn judge-key-collisions
  "The keys a target workflow shares with the evidence keys the judges read."
  [contract]
  (vec (filter (set judge-evidence-keys)
               (concat (:input-keys contract) (:output-keys contract)))))

(defn- judge-dimension-of [node suffix]
  (let [node-name (:name node)]
    (keyword (subs node-name 0 (- (count node-name) (count suffix))))))

(defn judge-inputs
  "Code step: the target's input values, exactly its input keys, as the judges'
   evidence of what the producer read."
  [{:keys [inputs node]}]
  {:host-inputs (evaluation/host-value (select-keys inputs (:reads node)))})

(defn judge-rubric
  "Code step: write the default rubric of the judge this step belongs to."
  [{:keys [node]}]
  {:rubric (evaluation/rubric-value
             (evaluation/default-rubric (judge-dimension-of node "-rubric")))})

(defn judge-score
  "Code step: derive a judge's score from the band it chose. A judge that wrote
   no valid band, or no feedback, fails the step; no score is invented."
  [{:keys [inputs node]}]
  (let [dim (judge-dimension-of node "-score")
        outcome (evaluation/rubric-outcome dim (evaluation/default-rubric dim) inputs)]
    (if (= :scored (:status outcome))
      {(judge-result-key dim) {:score (double (:score outcome))
                               :feedback (str (:feedback outcome))
                               :reasoning (str (:reasoning inputs))}}
      (throw (ex-info (str "The " (name dim) " judge produced no grade: " (:message outcome))
                      {:reason (:reason outcome) :dimension dim})))))

(defn judge-adapter-workflow
  "The workflow that grades one example with one built-in judge: write the
   judge's rubric, run the judge's own workflow as a delegate step, and turn the
   bands it wrote into a score and feedback. The judge's blackboard keys stay
   inside this workflow, so they never meet the target's keys."
  [{:keys [dim judge-sheet-id blackboard]}]
  (let [judge-reads (conj judge-evidence-keys :rubric)
        judge-writes (vec (sort (remove (set judge-reads) (keys blackboard))))
        dim-name (name dim)]
    (sheet/workflow (str "gepa-judge-" dim-name "-" (short-hash [judge-sheet-id blackboard]))
      (sheet/blackboard (assoc blackboard (judge-result-key dim) judge-result-schema))
      (sheet/sequence (str dim-name "-grading")
        (sheet/code (str dim-name "-rubric") :fn (step-fn "judge-rubric")
                    :reads judge-evidence-keys :writes [:rubric])
        (sheet/delegate "judge" :target-sheet-id judge-sheet-id
                        :reads judge-reads :writes judge-writes)
        (sheet/code (str dim-name "-score") :fn (step-fn "judge-score")
                    :reads judge-writes :writes [(judge-result-key dim)])))))

(defn evaluate-example-workflow
  "One example, one candidate: unpack the example into the target's inputs, run
   the target workflow with the candidate's instruction map, grade its outputs.

   `judges` ({:weights {dim weight} :adapters {dim sheet-id} :evidence-schemas
   {key schema}}) grades with the built-in judge workflows: one delegate step per
   judge, then a step that weights their scores and joins their feedback."
  [{:keys [target-sheet-id contract judges]}]
  (let [{:keys [input-keys output-keys schemas]} contract
        dims (vec (sort (keys (:weights judges))))
        workflow-name (str "gepa-evaluate-" (short-hash [target-sheet-id contract judges]))]
    (sheet/workflow workflow-name
      (sheet/blackboard
        (merge schemas
               (:evidence-schemas judges)
               (into {} (map (fn [dim] [(judge-result-key dim) judge-result-schema])) dims)
               {:gepa-optimization-id :uuid
                :gepa-example example-item-schema
                :gepa-candidate-instructions [:map-of :string :string]
                :gepa-grade (grade-schema output-keys schemas)}))
      (apply sheet/sequence "evaluate"
        (sheet/code "unpack" :fn (step-fn "unpack")
                    :reads [:gepa-optimization-id :gepa-example] :writes input-keys)
        (sheet/delegate "run-target" :target-sheet-id target-sheet-id
                        :reads input-keys :writes output-keys
                        :instructions-from :gepa-candidate-instructions)
        (if judges
          (concat
            [(sheet/code "judge-inputs" :fn (step-fn "judge-inputs")
                         :reads input-keys :writes [:host-inputs])
             (sheet/code "judge-evidence" :fn (step-fn "judge-evidence")
                         :reads (into [:gepa-optimization-id] output-keys)
                         :writes [:host-instruction :host-outputs :original-task])
             (apply sheet/parallel "judges"
                    (map (fn [dim]
                           (sheet/delegate (str (name dim) "-judge")
                                           :target-sheet-id (get-in judges [:adapters dim])
                                           :reads judge-evidence-keys
                                           :writes [(judge-result-key dim)]))
                         dims))]
            [(sheet/code "grade" :fn (step-fn "judge-grade")
                         :reads (-> [:gepa-optimization-id]
                                    (into output-keys)
                                    (into (map judge-result-key) dims))
                         :writes [:gepa-grade])])
          [(sheet/code "grade" :fn (step-fn "grade")
                       :reads (into [:gepa-optimization-id :gepa-example] output-keys)
                       :writes [:gepa-grade])])))))

(defn- merge-round-nodes
  "The merge path of a round: create the merged candidate, evaluate it on the
   validation subsample, accept it when it reaches its better parent, evaluate
   an accepted merge on the whole validation set, settle the round."
  [{:keys [evaluate-leaf parallel]}]
  (sheet/sequence "merge-round"
    (sheet/condition "is-merge" :check {:key :gepa-round-kind :op :equals :value "merge"})
    (sheet/code "merge-child" :fn (step-fn "merge-child")
                :reads [:gepa-optimization-id :gepa-round-index]
                :writes [:gepa-candidate-instructions])
    (sheet/map-each "evaluate-merge" :from :gepa-minibatch :as :gepa-example
                    :into :gepa-child-results :parallel parallel :preserve-failures? true
      (evaluate-leaf "evaluate-merge-example"))
    (sheet/code "decide-merge" :fn (step-fn "decide-merge")
                :reads [:gepa-optimization-id :gepa-round-index :gepa-child-results]
                :writes [:gepa-accepted?])
    (sheet/fallback "merge-full-evaluation"
      (sheet/condition "merge-rejected" :check {:key :gepa-accepted? :op :equals :value false})
      (sheet/sequence "merge-valset-evaluation"
        (sheet/map-each "evaluate-merge-on-valset" :from :gepa-valset-items
                        :as :gepa-example :into :gepa-valset-results
                        :parallel parallel :preserve-failures? true
          (evaluate-leaf "evaluate-merge-valset-example"))
        (sheet/code "record-merge-valset" :fn (step-fn "record-valset")
                    :reads [:gepa-optimization-id :gepa-round-index :gepa-valset-results]
                    :writes [:gepa-valset-recorded?])))
    (sheet/code "settle-merge" :fn (step-fn "settle-merge")
                :reads [:gepa-optimization-id :gepa-round-index :gepa-accepted?
                        :gepa-child-results]
                :writes [:gepa-round-outcome])))

(defn round-workflow
  "One round: choose and record it. A merge round evaluates the merged candidate
   on a validation subsample, accepts it when it reaches its better parent and
   evaluates an accepted merge on the whole validation set. A reflective round
   evaluates the parent on its training minibatch, reflects, proposes with a
   model step, evaluates the child on the same minibatch, accepts strictly and
   evaluates an accepted child on the validation set. Either settles the round."
  [{:keys [evaluate-sheet-id contract config components]}]
  (let [{:keys [output-keys schemas]} contract
        parallel (get config :parallel 4)
        template (:reflection-prompt-template config)
        per-component? (map? template)
        use-merge? (true? (:use-merge config))
        results-schema [:vector (result-item-schema output-keys schemas)]
        evaluate-leaf (fn [leaf-name]
                        (sheet/delegate leaf-name :target-sheet-id evaluate-sheet-id
                                        :reads [:gepa-optimization-id :gepa-example
                                                :gepa-candidate-instructions]
                                        :writes [:gepa-grade]))
        workflow-name (str "gepa-round-" (short-hash [evaluate-sheet-id contract parallel
                                                      (:reflection-lm config)
                                                      (:reflection-options config)
                                                      template
                                                      (when per-component? components)
                                                      use-merge?]))
        reflective-nodes
        [(sheet/map-each "evaluate-parent" :from :gepa-minibatch :as :gepa-example
                         :into :gepa-parent-results :parallel parallel :preserve-failures? true
           (evaluate-leaf "evaluate-parent-example"))
         (sheet/code "reflect" :fn (step-fn "reflect")
                     :reads [:gepa-optimization-id :gepa-round-index :gepa-parent-results]
                     :writes [:gepa-perfect? :gepa-worth-proposing? :current-instruction
                              :examples-with-feedback])
         (sheet/fallback "propose-or-skip"
           (apply sheet/sequence "propose-path"
             (concat
               [(sheet/condition "worth-proposing"
                                 :check {:key :gepa-worth-proposing? :op :equals :value true})]
               (when per-component?
                 [(sheet/code "select-component" :fn (step-fn "select-component")
                              :reads [:gepa-optimization-id :gepa-round-index]
                              :writes [:gepa-component])])
               (proposal-nodes {:template template :components components
                                :model (:reflection-lm config)
                                :options (:reflection-options config)})
               [(sheet/code "mark-proposed" :fn (step-fn "mark-proposed")
                            :reads [:gepa-optimization-id :gepa-round-index :new-instruction]
                            :writes [:gepa-proposed?])]))
           (sheet/code "mark-skipped" :fn (step-fn "mark-skipped")
                       :reads [:gepa-optimization-id] :writes [:gepa-proposed?]))
         (sheet/fallback "settle"
           (sheet/sequence "skip-path"
             (sheet/condition "skipped" :check {:key :gepa-proposed? :op :equals :value false})
             (sheet/code "settle-skip" :fn (step-fn "settle-skip")
                         :reads [:gepa-optimization-id :gepa-round-index :gepa-perfect?]
                         :writes [:gepa-round-outcome]))
           (sheet/sequence "attempt"
             (sheet/code "child" :fn (step-fn "child")
                         :reads [:gepa-optimization-id :gepa-round-index :new-instruction]
                         :writes [:gepa-candidate-instructions])
             (sheet/map-each "evaluate-child" :from :gepa-minibatch :as :gepa-example
                             :into :gepa-child-results :parallel parallel :preserve-failures? true
               (evaluate-leaf "evaluate-child-example"))
             (sheet/code "decide" :fn (step-fn "decide")
                         :reads [:gepa-optimization-id :gepa-round-index :gepa-parent-results
                                 :gepa-child-results]
                         :writes [:gepa-accepted?])
             (sheet/fallback "full-evaluation"
               (sheet/condition "rejected" :check {:key :gepa-accepted? :op :equals :value false})
               (sheet/sequence "evaluate-on-valset"
                 (sheet/map-each "evaluate-child-on-valset" :from :gepa-valset-items
                                 :as :gepa-example :into :gepa-valset-results
                                 :parallel parallel :preserve-failures? true
                   (evaluate-leaf "evaluate-valset-example"))
                 (sheet/code "record-valset" :fn (step-fn "record-valset")
                             :reads [:gepa-optimization-id :gepa-round-index :gepa-valset-results]
                             :writes [:gepa-valset-recorded?])))
             (sheet/code "settle-attempt" :fn (step-fn "settle-attempt")
                         :reads [:gepa-optimization-id :gepa-round-index :gepa-accepted?]
                         :writes [:gepa-round-outcome])))]]
    (sheet/workflow workflow-name
      (sheet/blackboard
        (merge
          (proposal-blackboard template)
          (when use-merge? {:gepa-round-kind :string})
          {:gepa-optimization-id :uuid
           :gepa-valset-items [:vector example-item-schema]
           :gepa-example example-item-schema
           :gepa-grade (grade-schema output-keys schemas)
           :gepa-round-index :int
           :gepa-component :string
           :gepa-minibatch [:vector example-item-schema]
           :gepa-candidate-instructions [:map-of :string :string]
           :gepa-parent-results results-schema
           :gepa-child-results results-schema
           :gepa-valset-results results-schema
           :gepa-perfect? :boolean
           :gepa-worth-proposing? :boolean
           :gepa-proposed? :boolean
           :gepa-accepted? :boolean
           :gepa-valset-recorded? :boolean
           :gepa-round-outcome [:string {:description "How the round settled: accepted, rejected or skipped"}]}))
      (apply sheet/sequence "round"
        (sheet/code "begin" :fn (step-fn "begin")
                    :reads [:gepa-optimization-id]
                    :writes (cond-> [:gepa-round-index :gepa-minibatch :gepa-candidate-instructions]
                              use-merge? (conj :gepa-round-kind)))
        (if use-merge?
          [(sheet/fallback "round-kind"
             (merge-round-nodes {:evaluate-leaf evaluate-leaf :parallel parallel})
             (apply sheet/sequence "reflective-round"
               (sheet/condition "is-reflective"
                                :check {:key :gepa-round-kind :op :equals :value "reflective"})
               reflective-nodes))]
          reflective-nodes)))))

(defn carry-workflow
  "One step of evaluating the carried candidates: take the first carried candidate
   that lacks a score on some validation example of the run, evaluate it on those
   examples and record its scores."
  [{:keys [evaluate-sheet-id contract config]}]
  (let [{:keys [output-keys schemas]} contract
        parallel (get config :parallel 4)
        workflow-name (str "gepa-carry-" (short-hash [evaluate-sheet-id parallel]))]
    (sheet/workflow workflow-name
      (sheet/blackboard
        {:gepa-optimization-id :uuid
         :gepa-example example-item-schema
         :gepa-grade (grade-schema output-keys schemas)
         :gepa-candidate-instructions [:map-of :string :string]
         :gepa-carry-candidate :uuid
         :gepa-carry-items [:vector example-item-schema]
         :gepa-carry-results [:vector (result-item-schema output-keys schemas)]
         :gepa-carried? :boolean})
      (sheet/sequence "carry-step"
        (sheet/code "carry-begin" :fn (step-fn "carry-begin")
                    :reads [:gepa-optimization-id]
                    :writes [:gepa-carry-candidate :gepa-carry-items :gepa-candidate-instructions])
        (sheet/map-each "evaluate-carried" :from :gepa-carry-items :as :gepa-example
                        :into :gepa-carry-results :parallel parallel :preserve-failures? true
          (sheet/delegate "evaluate-carried-example" :target-sheet-id evaluate-sheet-id
                          :reads [:gepa-optimization-id :gepa-example :gepa-candidate-instructions]
                          :writes [:gepa-grade]))
        (sheet/code "carry-record" :fn (step-fn "carry-record")
                    :reads [:gepa-optimization-id :gepa-carry-candidate :gepa-carry-results]
                    :writes [:gepa-carried?])))))

(defn optimization-workflow
  "The root: seed once, evaluate the carried candidates of a run that continues
   another on the validation examples they have no score for, then repeat a round
   until the metric budget is reached, and complete with the best candidate."
  [{:keys [evaluate-sheet-id round-sheet-id carry-sheet-id contract config]}]
  (let [{:keys [output-keys schemas]} contract
        parallel (get config :parallel 4)
        workflow-name (str "gepa-optimization-" (short-hash [evaluate-sheet-id round-sheet-id parallel]))]
    (sheet/workflow workflow-name
      (sheet/blackboard
        {:gepa-optimization-id :uuid
         :gepa-seeded? :boolean
         :gepa-finished? :boolean
         :gepa-valset-items [:vector example-item-schema]
         :gepa-example example-item-schema
         :gepa-grade (grade-schema output-keys schemas)
         :gepa-candidate-instructions [:map-of :string :string]
         :gepa-seed-results [:vector (result-item-schema output-keys schemas)]
         :gepa-carried? :boolean
         :gepa-round-outcome [:string {:description "How the last round settled"}]
         :gepa-best-candidate-id :uuid})
      (sheet/sequence "optimization"
        (sheet/fallback "seed"
          (sheet/condition "seeded" :check {:key :gepa-seeded? :op :equals :value true})
          (sheet/sequence "seed-evaluation"
            (sheet/map-each "evaluate-seed" :from :gepa-valset-items :as :gepa-example
                            :into :gepa-seed-results :parallel parallel :preserve-failures? true
              (sheet/delegate "evaluate-seed-example" :target-sheet-id evaluate-sheet-id
                              :reads [:gepa-optimization-id :gepa-example
                                      :gepa-candidate-instructions]
                              :writes [:gepa-grade]))
            (sheet/code "record-seed" :fn (step-fn "record-seed")
                        :reads [:gepa-optimization-id :gepa-seed-results
                                :gepa-candidate-instructions]
                        :writes [:gepa-seeded?])))
        (sheet/fallback "carried-candidates"
          (sheet/condition "carried" :check {:key :gepa-carried? :op :equals :value true})
          (sheet/sequence "carry-next"
            (sheet/delegate "carry" :target-sheet-id carry-sheet-id
                            :reads [:gepa-optimization-id]
                            :writes [:gepa-carried?])
            (sheet/condition "carry-again" :check {:key :gepa-carried? :op :equals :value true}
                             :on-fail :running)))
        (sheet/code "account" :fn (step-fn "account")
                    :reads [:gepa-optimization-id] :writes [:gepa-finished?])
        (sheet/fallback "work"
          (sheet/condition "done" :check {:key :gepa-finished? :op :equals :value true})
          (sheet/sequence "next-round"
            (sheet/delegate "round" :target-sheet-id round-sheet-id
                            :reads [:gepa-optimization-id :gepa-valset-items]
                            :writes [:gepa-round-outcome])
            (sheet/condition "again" :check {:key :gepa-finished? :op :equals :value true}
                             :on-fail :running)))
        (sheet/code "complete" :fn (step-fn "complete")
                    :reads [:gepa-optimization-id] :writes [:gepa-best-candidate-id])))))

(defn candidate-identity
  "The stable identity of the candidate a round creates, or of the seed."
  [optimization-id round-index]
  (stable-call-id :gepa/candidate optimization-id round-index))

(defn normalize-example
  "A dataset example with string keys."
  [example]
  (into {} (map (fn [[k v]] [(name k) v])) example))

(defn tree-run-problem
  "The anomaly that stops a fact being recorded on this tree run, or nil."
  [state]
  (cond
    (nil? (:optimization-id state))
    {:cognitect.anomalies/category :cognitect.anomalies/not-found
     :cognitect.anomalies/message "Optimization not found"}
    (contains? #{:completed :failed} (:status state))
    {:cognitect.anomalies/category :cognitect.anomalies/conflict
     :cognitect.anomalies/message "Optimization is terminal"}))

(defn round-of
  "The recorded round a code step belongs to."
  [state inputs]
  (get-in state [:rounds (:gepa-round-index inputs)]))

(defn grading-output-keys
  "The target output keys a grading step reads: its reads other than GEPA's own."
  [reads]
  (remove #(str/starts-with? (name %) "gepa-") reads))

(defn proposed-instruction
  "The instruction a proposal carries: the step's new instruction as written,
   without the whitespace around it, as the reference strips its extraction.
   An empty one stays empty."
  [new-instruction]
  (str/trim (str new-instruction)))

(defn tree-reflection-budget-reached?
  "True when a reflection token budget is set and the recorded reflection
   tokens have reached it."
  [state tokens-used]
  (let [limit (get-in state [:config :max-reflection-tokens])]
    (boolean (and (some? limit) (>= tokens-used limit)))))

(defn mark-skipped
  "Code step: the round has no proposal."
  [_]
  {:gepa-proposed? false})
