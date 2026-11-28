(ns ai.obney.orc.ontology.core.queries
  "Ontology queries and the services that read projected state."
  (:require [ai.obney.ontology.interface :as ontology-lib]
            [ai.obney.ontology.core.graph :as graph]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.integrations.interface :as integrations]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [clojure.set :as set]
            [clojure.string :as str]
            [com.brunobonacci.mulog :as u]
            [malli.core :as m]
            [malli.error :as me]))

;; --- Interface ---

(defn get-behavior-mint-by-logical-action
  "Return the durable winning mint event for one researcher logical action."
  [ctx logical-action-identity]
  (reduce
   (fn [found event]
     (if (= logical-action-identity (:logical-action-identity event))
       event
       found))
   nil
   (es/read
    (:event-store ctx)
    {:tenant-id (:tenant-id ctx)
     :types #{:ontology/behavioral-subtree-minted}
     :tags #{(logic/researcher-logical-action-tag
              logical-action-identity)}})))

(defn behavior-mint-provenance
  "RR-24: return the researcher attempt provenance recorded on one minted
   behavior — {:iteration-index n :attempt-ordinal n :ownership-epoch n
   :first-attempt? bool} — or nil when the mint carries no researcher
   provenance (a hand-authored or harvested mint, or a pre-RR-24 event that
   predates these fields).

   :first-attempt? is true only when the recorded attempt was the campaign's
   very first attempt (attempt-ordinal 0) on its very first ownership epoch
   (ownership-epoch 1) — a late fallback (a higher attempt ordinal) and a
   first attempt made by a NEW owner after a lease handoff (a higher
   ownership epoch) both carry materially less evidentiary weight than a
   confident, uncontested first try."
  [ctx target-id]
  (when-let [{:keys [researcher-iteration attempt-ordinal ownership-epoch]}
             (reduce
              (fn [found event]
                (if (= target-id (:target-id event)) event found))
              nil
              (es/read
               (:event-store ctx)
               {:tenant-id (:tenant-id ctx)
                :types #{:ontology/behavioral-subtree-minted}
                :tags #{[:behavioral-subtree-minted target-id]}}))]
    (when (and (some? attempt-ordinal) (some? ownership-epoch))
      {:iteration-index researcher-iteration
       :attempt-ordinal attempt-ordinal
       :ownership-epoch ownership-epoch
       :first-attempt? (and (= 0 attempt-ordinal) (= 1 ownership-epoch))})))

(defn- resolve-evidence-source
  "Return `{:body :granularity :target-id}` for the candidate's Living
   Description, fetched from the RIGHT read-model scope. Tries the candidate's
   stated granularity, then :tree-fingerprint, then :tree-class (deduped).
   Returns nil if no scope carries a body.

   CC-9a: this returns the RESOLVED SCOPE, not just the body, because the
   enforcement gate below must read the claim set of the very target the body
   came from. Resolving a body from one scope and its claims from another
   would silently mismatch them — and the failure mode would be an EMPTY
   enforcing set, i.e. a target that quietly stops enforcing."
  [ctx granularity target-id]
  (let [tid (logic/coerce-evidence-target-id target-id)]
    (some (fn [scope]
            (when scope
              (when-let [body (read-models/get-description ctx scope tid)]
                {:body body :granularity scope :target-id tid})))
          (distinct [granularity :tree-fingerprint :tree-class]))))

(defn- enforcing-avoid-strings
  "CC-9a (ADR 0022, `invariant.OnlyValidatedClaimsEnforce`) — THE ENFORCEMENT
   GATE: the subset of a target's negative signals that has EARNED the right
   to suppress retrieval.

   Returns nil for a target with NO claims — the legacy corpus, which is every
   live target until CC-12 migrates it. nil means 'no claim set to gate on',
   and EL-5's `avoid-strings` then reads the body exactly as it did before, so
   a wholesale-recorded body keeps enforcing its guards unchanged. A CLAIM-BACKED
   target returns a vector, possibly EMPTY — and empty means 'nothing here has
   earned enforcement', which is a different statement from nil.

   Both doors, from one source. `assemble-body` puts a `:guard` claim's
   `:content` into the body-level `:avoid-when` and a `:weakness` claim's
   `:context-guard` into that weakness's `:avoid-when`; EL-5's `avoid-strings`
   unions the two. So the gate has to reproduce that union over
   `get-enforcing-claims` — narrowing only the body-level list would leave the
   per-weakness guards as an open second door for exactly the same unproven
   claim."
  [ctx granularity target-id]
  (when (seq (read-models/get-claims ctx granularity target-id))
    (into []
          (comp (keep (fn [{:keys [kind content context-guard]}]
                        (case kind
                          :guard    content
                          :weakness context-guard
                          nil)))
                (distinct))
          (read-models/get-enforcing-claims ctx granularity target-id))))

(defn- enrich-candidate-evidence
  "Add :avoid-when (top-level body guards + per-weakness guards) and compact
   :strengths/:weaknesses from the candidate's body to the candidate map.
   No-op (returns the candidate unchanged) when no body is found — the
   reranker simply sees the summary, as before.

   CC-9a: this is where VISIBLE and ENFORCING split. `:avoid-when` and
   `:weaknesses` keep carrying everything the body carries — the reranker
   still reads every caution the target has recorded, proven or not. The
   penalty's negative signal is stamped SEPARATELY, under
   `::domain-penalty/enforcing-avoid-when`, from `get-enforcing-claims`. This
   seam is the one place both facts are in scope: the body (what to show) and
   the claim set behind it (what has earned the right to act)."
  [ctx c]
  (let [{:keys [granularity target-id]} (:document-metadata c)
        source (resolve-evidence-source ctx granularity target-id)
        body (:body source)
        weaknesses (:weaknesses body)
        per-weakness-guards (into [] (keep :avoid-when) weaknesses)
        avoid-when (vec (distinct (concat (:avoid-when body) per-weakness-guards)))
        enforcing (when source
                    (enforcing-avoid-strings ctx (:granularity source) (:target-id source)))
        existing-children (when (= "tree-class" (logic/granularity-name granularity))
                            (logic/existing-domain-child-labels ctx target-id))]
    (cond-> c
      (seq existing-children) (assoc :existing-domain-children existing-children)
      (some? enforcing) (assoc :ai.obney.orc.ontology.core.domain-penalty/enforcing-avoid-when enforcing)
      (seq avoid-when)        (assoc :avoid-when avoid-when)
      (seq (:strengths body)) (assoc :strengths (logic/compact-strengths (:strengths body)))
      (seq weaknesses)        (assoc :weaknesses (logic/compact-weaknesses weaknesses))
      (:parent-behavior body) (assoc :ai.obney.orc.ontology.interface/parent-behavior (:parent-behavior body)))))

(defn- apply-rerank
  "JOIN the reranker's delta output back to the original ColBERT
   candidates on :document-id, returning the top-N in the reranker's
   order. Each result carries the original ColBERT fields PLUS
   :reasoning, :fitness-score, and :rerank-source from the reranker.

   EL-2: before reranking, each candidate is enriched with its body's
   judge-grounded evidence (:avoid-when + compact strengths/weaknesses) so
   the reranker can weight DOMAIN fit, not just structural shape. The JOIN
   below still keys on the ORIGINAL candidates, so the enrichment is
   input-only — the returned result shape is unchanged.

   R01: each result is stamped with :rerank-source. On the success
   path the value is :reranker. On the fallback path (reranker threw,
   returned nil, or returned empty) the value is :colbert-fallback
   AND :fitness-score/:reasoning are explicitly nil so downstream
   `(or (:fitness-score x) 0.0)` short-circuits don't mask the
   absence.

   RR-1 (ADR 0020): the fallback path now distinguishes WHY it fired.
   Reached because the rerank call timed out AND its one retry also timed
   out (`reranker/timed-out?`) → :timeout-fallback. Reached because the
   reranker threw / returned nil / returned empty → :colbert-fallback, as
   before. The downstream ACTION is identical for both (ADR 0015's
   detect-and-defer :outcome :uncertain) — this only sharpens what the
   measurement code can observe: 'infra was slow' vs 'the reranker could
   not rank'.

   EL-5 (ADR 0016): AFTER the JOIN, the reranker's :fitness-score is
   passed through the deterministic CONTRASTIVE domain penalty
   (domain-penalty/penalize-candidates). The JOIN below keys back onto
   the ENRICHED candidates (not the raw ColBERT ones) so the penalty
   pass can read each candidate's :avoid-when (negative signal) +
   :good-when (positive signal) — the same EL-2 evidence — and
   bite DETERMINISTICALLY where the LLM ignored the veto. The penalty
   re-sorts by the new fitness BEFORE (take k …). Output contract
   ({:document-id :reasoning :fitness-score}) is UNCHANGED (the extra
   :domain-penalty/:cos-* keys are additive observability).

   CC-16 (ADR 0026 + ADR 0027): the positive signal is now the `:good-when`
   strings ALONE — `:content` (the whole indexed description) was competing
   with its own guard for the shared batch-relative normalizer. BOTH readings
   are computed on every pass at zero extra cost and stamped
   (`:cos-*-with-content` / `:cos-*-sans-content` / the two penalties), and
   `:positive-signal` in `:domain-penalty-config` selects which one is APPLIED.
   The shipped default APPLIES the pre-ADR-0026 reading (Stage 1: no behaviour
   change) and shadows the other; the pass emits `::domain-penalty-pass` with
   the firing rate and contrast distribution, so a silent gate is
   distinguishable from an absent one.

   CC-9a (ADR 0022): on a CLAIM-BACKED candidate the penalty's negative
   signal is no longer the body's `:avoid-when` but the enrichment's
   `::domain-penalty/enforcing-avoid-when` stamp — the VALIDATED subset. The
   reranker prompt is unaffected: it still receives every guard the body
   carries. Visible and enforcing are now different sets, which is exactly
   `invariant.OnlyValidatedClaimsEnforce`.

   RR-2: `model` is an OPTIONAL override for the reranker's :model,
   threaded straight through to `reranker/rerank!`'s own :model opt —
   nil here is a no-op (reranker/rerank! resolves its own default).

   RR-3 (ADR 0020 #4): between enrichment and the LLM call, the candidate
   payload is passed through `shape-candidate-richness` — a STRUCTURAL cap
   that keeps full richness for every parent behavior (and every
   non-behavioral candidate) but cuts all but the top-K CHILDREN by
   pre-rerank score down to content + score + document-id. INPUT-only: the
   count, the order, and the ranking task are unchanged, and the JOIN + the
   EL-5 penalty below key onto the fully-enriched set, not the shaped one."
  [ctx candidates rerank-intent query k model]
  (let [annotated (mapv #(enrich-candidate-evidence ctx %) candidates)
        enriched (mapv #(dissoc % :ai.obney.orc.ontology.interface/parent-behavior) annotated)
        prompt-candidates (logic/shape-candidate-richness annotated)
        existing-domain-labels (try
                                  (->> (logic/existing-domain-families ctx)
                                       (mapv :domain-label)
                                       distinct
                                       vec)
                                  (catch Exception _ []))
        reranked (try
                   (logic/reranker-rerank! ctx
                     {:query query
                      :intent rerank-intent
                      :candidates prompt-candidates
                      :existing-domain-labels existing-domain-labels
                      :model model})
                   (catch Throwable t
                     (u/log :ai.obney.orc.ontology.interface/rerank-failed
                            :query query
                            :error (.getMessage t))
                     nil))]
    (if (seq reranked)
      (let [by-doc-id (into {} (map (juxt :document-id identity)) enriched)
            joined (keep (fn [r]
                           (when-let [orig (get by-doc-id (:document-id r))]
                             (-> orig
                                 (assoc :reasoning (:reasoning r))
                                 (assoc :fitness-score (:fitness-score r))
                                 (assoc :rerank-source :reranker)
                                 (assoc :domain-coverage (:domain-coverage r))
                                 (assoc :domain-label (:domain-label r))
                                 (assoc :domain-reasoning (:domain-reasoning r)))))
                         reranked)
            penalty-config (merge logic/default-penalty-config
                                  (:domain-penalty-config ctx))
            penalized (logic/penalize-candidates ctx joined query penalty-config)]
        (mapv #(dissoc % :ai.obney.orc.ontology.core.domain-penalty/enforcing-avoid-when) (take k penalized)))
      (let [
            timeout? (logic/timed-out? reranked)
            source (if timeout? :timeout-fallback :colbert-fallback)]
        (u/log :ai.obney.orc.ontology.interface/rerank-failed
               :query query
               :rerank-source source
               :note (if timeout?
                       "Reranker timed out (including its retry); falling back to pure ColBERT ordering."
                       "Reranker returned no results; falling back to pure ColBERT ordering."))
        (->> candidates
             (take k)
             (mapv (fn [c]
                     (-> c
                         (assoc :reasoning nil)
                         (assoc :fitness-score nil)
                         (assoc :rerank-source source)))))))))

(defn search-descriptions
  "C-2b-1+C-2b-2: parameterized retrieval over the ColBERT-indexed
   Living Description corpus. Returns top-K results, optionally
   filtered by granularity and optionally reranked by an LLM against
   the caller's intent.

   Args:
     ctx  - context map with :event-store, :tenant-id, etc.
     opts - options map:
       :query              - natural-language query string (REQUIRED)
       :granularity        - filter to one of :node-type, :node-instance,
                             :tree-fingerprint, :tree-class,
                             :behavioral-subtree; OR a SET of those
                             (membership filter, retrieve across axes);
                             or :all (no filter; default :all)
       :k                  - top-K to return (default 10)
       :rerank-with-intent - optional string. When provided, the
                             ColBERT top-(2k or capped 50) is run
                             through an LLM reranker that returns
                             a reordered list with per-result
                             :reasoning + :fitness-score.
       :model              - optional OpenRouter model id override for
                             the reranker (RR-2). Only meaningful when
                             :rerank-with-intent is also provided; nil
                             is a no-op (the reranker resolves its own
                             evidence-tested default).
       :exclude?           - CV-E (`DomainFamilyIsALeafOnTheDomainAxis`,
                             revised C5'): optional (fn [ctx candidate] ->
                             truthy) applied WITH the granularity filter —
                             before `tree-class-representatives` and any
                             take — so an excluded candidate never reaches
                             the reranker or a plain take-k result. Absent
                             (the default for every caller but
                             `classify-task`) leaves this function's
                             behaviour byte-identical to before this opt
                             existed. Invoked at most ONCE per distinct
                             candidate id (a class's :tree-class and
                             :tree-fingerprint rows share one answer) —
                             the caller is free to make it expensive (a
                             store read) without paying for it twice.
                             When present, the ColBERT fetch over-fetches
                             an EXTRA 2x (on top of the existing 3x
                             granularity-filter over-fetch) so exclusion
                             still leaves the reranker its usual candidate
                             count wherever the index holds enough
                             survivors.

   Returns a vector of result maps:
     [{:content \"...\" :score 0.87 :rank 1 :document-id \"...\"
       :document-metadata {:granularity :target-id :confidence :last-update}
       ;; Present only when :rerank-with-intent was provided:
       :reasoning \"...\" :fitness-score 0.87}]

   Cold-search semantics: if no ontology-descriptions index has been
   built yet, returns [] and logs ::search-cold-no-index. NEVER
   triggers a synchronous rebuild (would block the caller ~30-60s).

   Rerank-failure semantics: if the LLM call throws or returns nil,
   fall back to the pure-ColBERT top-K + log ::rerank-failed. The
   caller sees no exception."
  [ctx {:keys [query granularity k rerank-with-intent model exclude?]
        :or {granularity :all k 10}}]
  (if-let [index (logic/latest-ontology-descriptions-index ctx)]
    (let [filtered? (not= granularity :all)
          fetch-k (if rerank-with-intent
                    (cond-> (logic/rerank-fetch-k k) filtered? (* 3) exclude? (* 2))
                    (cond-> k filtered? (* 3) exclude? (* 2)))
          raw-results (mapv logic/normalize-search-result
                            ((logic/colbert-fn 'search) ctx
                              {:query query
                               :index-id (:index-id index)
                               :k fetch-k}))
          allowed-names (cond
                          (= granularity :all) nil
                          (set? granularity)   (into #{} (map logic/granularity-name) granularity)
                          :else                #{(logic/granularity-name granularity)})
          granularity-filtered (if (nil? allowed-names)
                                  raw-results
                                  (filterv #(contains? allowed-names
                                                       (logic/granularity-name
                                                         (-> % :document-metadata :granularity)))
                                           raw-results))
          filtered (if exclude?
                     (let [seen (atom {})
                           excluded? (fn [c]
                                       (let [id (-> c :document-metadata :target-id)]
                                         (if (contains? @seen id)
                                           (get @seen id)
                                           (let [v (boolean (exclude? ctx c))]
                                             (swap! seen assoc id v)
                                             v))))]
                       (filterv (complement excluded?) granularity-filtered))
                     granularity-filtered)]
      (if rerank-with-intent
        (let [{:keys [representatives siblings]} (logic/tree-class-representatives filtered)
              reranked (apply-rerank ctx (vec (take (logic/rerank-fetch-k k) representatives))
                                     rerank-with-intent query k model)]
          (vec (take k (logic/restore-axis-siblings reranked siblings))))
        (vec (take k filtered))))
    (do
      (u/log :ai.obney.orc.ontology.interface/search-cold-no-index
             :query query
             :note "No ontology-descriptions index has been built yet. Returning empty results.")
      [])))

;; --- Interface ---

(defn preload-ontology-cache!
  "Read the standalone graph and preload cached ORC read models.

   Call this at application startup to avoid cold-start latency.
   Grain's rmp/project provides L1/L2 caching, but the first call
   must build the projection from events.

   Preloads:
   - Concepts graph
   - Concept embeddings
   - ColBERT index mappings

   Returns map with:
   - :preloaded - vector of preloaded read model names
   - :elapsed-ms - time taken to preload"
  [ctx]
  (let [start (System/currentTimeMillis)]
    (logic/get-concept-map ctx)
    (logic/read-models-get-all-concept-embeddings ctx)
    (rmp/project ctx :ontology/ontology-colbert-indexes)

    (let [elapsed (- (System/currentTimeMillis) start)]
      {:preloaded [:concepts :concept-embeddings :ontology-colbert-indexes]
       :elapsed-ms elapsed})))

;; --- Interface ---

(defn get-trusted-sites
  "Get sites with trust score above threshold, sorted by trust.
   Options:
   - :min-trust - Minimum trust score (default 0.5)
   - :limit - Maximum sites to return"
  [ctx & [opts]]
  (read-models/get-trusted-sites ctx opts))

(defn get-site-patterns
  "Get learned patterns for a site.
   Options:
   - :pattern-type - Filter by pattern type (:navigation, :extraction, etc.)"
  [ctx domain & [opts]]
  (read-models/get-site-patterns ctx domain opts))

;; --- Evidence guard ---

(defn judge-evidence-for-occurrence
  "Every judge-score event recorded for the `[sheet-id tick-id]`
   occurrence. Queried by the `:tick` tag — occurrence identity, not event
   identity: a static task-shape's sheet-id is shared across every turn, so
   the tick is what makes the reference resolvable (the SJ-1 join lesson) —
   then confirmed against the sheet so a tick reused under a different
   sheet cannot be mistaken for this occurrence's evidence."
  [{:keys [event-store tenant-id]} [sheet-id tick-id]]
  (when (and event-store tenant-id tick-id)
    (->> (es/read event-store {:types #{logic/judge-score-event-type}
                               :tags #{[:tick tick-id]}
                               :tenant-id tenant-id})
         (into [])
         (filterv #(= sheet-id (:sheet-id %))))))

(defn classify-occurrence
  "The DETERMINISTIC verdict for one occurrence. Never calls a model.

     :no-judge-evidence — nothing judged this occurrence. It is NOT a zero.
                          Conflating 'not judged' with 'judged badly' is
                          precisely what ADR 0023 exists to end.
     :judge-abstained   — judge evidence exists but carries no score (the
                          engine-side `:no-evidence` outcome, CC-14, or any
                          future abstention). Also not a zero.
     :starved-evidence  — a judge reported it had no input to judge. The
                          score, whatever it is, is an artifact of the
                          harness.
     :grounded          — a scored judgement with substantive feedback that
                          says nothing about missing input.
     :unsettled         — scored, but the feedback is too thin for the cheap
                          check to read. The verifier takes over HERE and
                          only here.

   Starvation is judged across ALL of the occurrence's judges, not the
   worst-scoring one: emptiness is a property of the shared input context,
   so one judge naming it condemns the occurrence's evidence even when a
   sibling judge scored 1.0 off the same void — the exact shape of the
   incident."
  [ctx occurrence]
  (let [evidence (judge-evidence-for-occurrence ctx occurrence)]
    (cond
      (empty? evidence)
      {:verdict :excluded :reason :no-judge-evidence :evidence-count 0}

      (some #(logic/starved-feedback? (:feedback %)) evidence)
      {:verdict :excluded :reason :starved-evidence
       :evidence-count (count evidence)
       :judge-names (mapv :judge-name evidence)}

      (every? #(nil? (:score %)) evidence)
      {:verdict :excluded :reason :judge-abstained
       :evidence-count (count evidence)}

      (some (fn [e]
              (and (some? (:score e))
                   (string? (:feedback e))
                   (>= (count (str/trim (:feedback e)))
                       logic/min-substantive-feedback-chars)))
            evidence)
      {:verdict :grounded :evidence-count (count evidence)}

      :else
      {:verdict :unsettled :reason :feedback-too-thin
       :evidence-count (count evidence)
       :evidence evidence})))

(defn evidence-verdict
  "The guard's verdict for ONE delta.

   Returns `{:grounded? bool :reason <keyword or nil>
             :settled-by :deterministic|:verifier|:declared-provenance
             :episodes <the delta's episodes>}`.

   A delta stands when AT LEAST ONE of its occurrences is grounded — a
   consolidation that cites three turns, one of which was starved, still
   learned something real from the other two, and rejecting it would be the
   protection-induced starvation ADR 0021 removes. It is excluded only when
   NONE of its occurrences can be established, and the reported reason is
   the first occurrence's, which is what a diagnosis needs.

   A delta that names no occurrence and DECLARES a basis in
   `declared-bases-admitted` is grounded by DECLARED PROVENANCE: it asserts a
   prior corpus, a classifier input or an emitted artifact rather than a judge
   event, so there is no judge evidence to resolve and no starved score to
   catch. A delta that DOES name occurrences is checked normally whatever it
   declares — CC-6's rule adds a category of writer, never an exemption from
   evidence that exists. `:basis` is reported on the verdict so an exclusion
   record says WHICH declaration was (or was not) honoured."
  [ctx {:keys [episodes] :as delta}]
  (let [episodes (vec episodes)
        basis (logic/declared-basis delta)]
    (cond
      (and (empty? episodes) (contains? logic/declared-bases-admitted basis))
      {:grounded? true :settled-by :declared-provenance :basis basis
       :episodes episodes}

      (empty? episodes)
      {:grounded? false :reason :no-episodes :settled-by :deterministic
       :episodes episodes}

      :else
      (let [verdicts (mapv #(classify-occurrence ctx %) episodes)]
        (cond
          (some #(= :grounded (:verdict %)) verdicts)
          {:grounded? true :settled-by :deterministic :episodes episodes}

          (some #(= :unsettled (:verdict %)) verdicts)
          (let [unsettled (filterv #(= :unsettled (:verdict %)) verdicts)
                explanations (logic/occurrence-explanations unsettled)
                verified? (boolean
                            (some (fn [explanation]
                                    ((logic/verifier-fn ctx) ctx {:explanation explanation}))
                                  explanations))]
            (if verified?
              {:grounded? true :settled-by :verifier :episodes episodes}
              {:grounded? false :reason :unverified-explanation
               :settled-by :verifier :episodes episodes}))

          :else
          {:grounded? false
           :reason (:reason (first (filterv #(= :excluded (:verdict %)) verdicts)))
           :settled-by :deterministic
           :episodes episodes})))))

;; --- Queries ---

(ai.obney.grain.query-processor.interface/defquery :ontology get-ontology
  "Get an ontology lifecycle record by stable identity."
  {:authorized? logic/queries-tenant-scoped?}
  [{{:keys [ontology-id]} :query :as ctx}]
  (if-let [ontology (ontology-lib/get-ontology ctx ontology-id)]
    {:query/result ontology}
    {:cognitect.anomalies/category :cognitect.anomalies/not-found
     :cognitect.anomalies/message (str "Ontology not found: " ontology-id)}))

(ai.obney.grain.query-processor.interface/defquery :ontology list-ontologies
  "List ontology lifecycle records visible to the caller's tenant."
  {:authorized? logic/queries-tenant-scoped?}
  [{:keys [] :as ctx}]
  {:query/result (ontology-lib/list-ontologies ctx)})

(ai.obney.grain.query-processor.interface/defquery :ontology get-concepts
  "Get concepts from the ontology, optionally filtered by scope or broader URI."
  {:authorized? logic/queries-tenant-scoped?}
  [{query :query :as ctx}]
  (let [concepts (logic/get-concepts ctx (select-keys query [:ontology-id :ontology-ids :scope :broader-uri]))]
    (if (:cognitect.anomalies/category concepts) concepts
      {:query/result (if (:include-narrower? query)
                       (mapv #(assoc % :narrower-concepts (:narrower %)) concepts)
                       concepts)})))

(ai.obney.grain.query-processor.interface/defquery :ontology get-concept
  "Get a stored concept by URI. Unqualified requests also consult the built-in vocabulary."
  {:authorized? logic/queries-tenant-scoped?}
  [{{:keys [ontology-id uri]} :query :as ctx}]
  (let [concept (if ontology-id
                  (logic/get-concept-by-uri ctx ontology-id uri)
                  (let [stored (logic/get-concepts ctx)]
                    (if (:cognitect.anomalies/category stored) stored
                      (let [matches (take 2 (filter #(= uri (:uri %)) stored))]
                        (case (count matches)
                          0 (logic/static-ontology-get-concept-by-uri uri)
                          1 (first matches)
                          nil)))))]
    (cond
      (:cognitect.anomalies/category concept) concept
      concept {:query/result concept}
      :else {:cognitect.anomalies/category :cognitect.anomalies/not-found :cognitect.anomalies/message (str "Concept not found: " uri)})))

(ai.obney.grain.query-processor.interface/defquery :ontology get-static-concepts
  "Get concepts from the static ontology definitions."
  [{{:keys [scope]} :query}]
  (let [concepts (if scope
                   (logic/get-concepts-by-scope scope)
                   (logic/get-all-static-concepts))]
    {:query/result concepts}))

(ai.obney.grain.query-processor.interface/defquery :ontology concept-statistics
  "Get statistics about the concept graph."
  {:authorized? logic/queries-tenant-scoped?}
  [{{:keys []} :query
    :keys [event-store] :as ctx}]
  {:query/result (logic/concept-statistics ctx)})

(ai.obney.grain.query-processor.interface/defquery :ontology export-ttl
  "Export ontology to SKOS/OWL Turtle format.

   Args:
   - scope: Optional filter (:failure, :success, :problem)
   - base-uri: Base URI for the ontology"
  [{{:keys [scope base-uri]} :query
    :keys [event-store] :as ctx}]
  (let [ttl (logic/full-export ctx
                         {:scope scope
                          :base-uri (or base-uri "http://obney.ai/workshop/ontology/")})]
    {:query/result {:format :turtle
                    :content ttl
                    :validation (logic/validate-turtle ttl)}}))

;; --- Harvest ---

(defn class-occurrences-through
  "RR-21 (finding, inspection); RR-23 (tag-scoped): this class's
   `:ontology/tree-class-occurrence-recorded` events, in durable order,
   bounded to (and including) the one whose `:event/id` is
   `upper-bound-event-id` — nil bound means unbounded (every occurrence
   recorded so far). PUBLIC: the durable-order 'as of THIS occurrence'
   snapshot both `:verdict-occurrences` and `winning-shape-coherence` are
   computed over, so the report command derives both numbers from the
   identical bounded view — never the store's current state at PROCESSING
   time, which is a race a backlogged/reordered delivery can and does
   expose (reproduced: three verdicts landed before the handler ran on any
   of them; every report read back the FINAL count instead of its own
   occurrence's position).

   RR-23: scoped by the `[:description-target class-id]` tag every
   `:ontology/tree-class-occurrence-recorded` event already carries
   (commands.clj) instead of a type-wide tenant scan — cost no longer
   grows with occurrences belonging to other classes. The `:assigned-
   tree-id` filter stays as a defensive check (tag narrows, filter
   decides); no legacy concern, this tag predates RR-23."
  [ctx class-id upper-bound-event-id]
  (let [this-classes-occurrences
        (->> (es/read (:event-store ctx)
                      {:types #{:ontology/tree-class-occurrence-recorded}
                       :tenant-id (:tenant-id ctx)
                       :tags #{[:description-target class-id]}})
             (into [])
             (filter #(= class-id (:assigned-tree-id %))))]
    (logic/durable-through this-classes-occurrences upper-bound-event-id)))

(defn- successful-verdict-pairs
  "RR-21: the [source-sheet-id source-tick-id] pairs of this class's
   `:success`-verdict tree-class occurrences ONLY, bounded to
   `upper-bound-event-id` (see `class-occurrences-through`) — the population
   the winning-shape ratio is computed over. Failed, timed-out, cancelled and
   abandoned campaigns never enter this set (cancelled/abandoned campaigns
   have no verdict occurrence at all; failed/timed-out ones are excluded by
   the `:verdict` filter), so they cannot make a failure-heavy class look
   more coherent. HP-2: the bare source-sheet-id is the STATIC
   workflow-definition sheet shared by every turn of a task-shape, so a
   sheet-only set either matches nothing (a bookend's :sheet-id is the
   EPHEMERAL Phase-2 sheet, a disjoint domain) or over-matches across classes
   sharing the host. The pair is what uniquely names one occurrence across
   its classification attribution, explicit verdict fact, and bookend
   (:source-sheet-id/:source-tick-id)."
  [ctx class-id upper-bound-event-id]
  (->> (class-occurrences-through ctx class-id upper-bound-event-id)
       (filter #(= :success (:verdict %)))
       (map (juxt :source-sheet-id :source-tick-id))
       (into #{})))

(defn- winning-shape-bookends
  "RR-23: this `pair`'s (`[source-sheet-id source-tick-id]`) Phase-2 bookends,
   scoped by the `[:source-tick source-tick-id]` tag `record-rlm-tree-
   execution-completion` now writes at its emit site — a targeted read
   instead of a type-wide tenant scan. `:source-sheet-id` stays a defensive
   filter (tag narrows, filter decides).

   Legacy replay: a bookend written BEFORE this slice landed carries no
   `:source-tick` tag and is invisible to the scoped read above. Correctness
   for such pre-existing stores is opt-in only (`legacy-replay?`), never the
   default — falling back to a full type scan on every call would restore
   exactly the O(store) cost this slice removes. When opted in and the
   scoped read finds nothing, fall back once to the old unscoped scan
   filtered by `pair`."
  [ctx pair legacy-replay?]
  (let [[sheet tick] pair
        scoped (->> (es/read (:event-store ctx)
                             {:types #{:sheet/rlm-tree-execution-completed}
                              :tenant-id (:tenant-id ctx)
                              :tags #{[:source-tick tick]}})
                    (into [])
                    (filter #(= sheet (:source-sheet-id %))))]
    (if (and legacy-replay? (empty? scoped))
      (->> (es/read (:event-store ctx)
                    {:types #{:sheet/rlm-tree-execution-completed}
                     :tenant-id (:tenant-id ctx)})
           (into [])
           (filter #(and (= sheet (:source-sheet-id %)) (= tick (:source-tick-id %)))))
      scoped)))

(defn- winning-shape
  "RR-21 + RR-23: the fingerprint of the LAST `:status :success` Phase-2
   bookend, in durable event order, among `pair`'s bookends (see
   `winning-shape-bookends`) — the winning shape that carried that
   successful campaign to success. Shapes the campaign abandoned earlier
   (failed bookends, or earlier success bookends superseded by a later one)
   are process evidence, never winning shapes. nil when the campaign has no
   success bookend at all — it solved by direct tool call, or the (non-nil)
   fingerprint field is simply absent — which is exactly the 'successful
   campaign with no recorded shape' case: it contributes to
   `:successful-campaigns` but not to `:successful-shape-observations`."
  [ctx pair legacy-replay?]
  (->> (winning-shape-bookends ctx pair legacy-replay?)
       (filter #(and (= pair [(:source-sheet-id %) (:source-tick-id %)])
                     (= :success (:status %))))
       last
       :tree-fingerprint))

(defn winning-shape-coherence
  "RR-21 (rule ReportSuccessfulShapeCoherence, dossier G11): the ratified
   coherence measure — distinct successful terminal shapes divided by
   successful campaigns, ONE winning shape per successful campaign (the
   terminal `:success` bookend in durable order; see `winning-shape`).
   Replaces the never-witnessed all-trees `distinct-tree-shapes` measure
   (retired from harvest; the consolidator keeps its own independent
   descriptive aggregate for reflection).

   Measurable iff `successful-campaigns > 0` AND
   `successful-shape-observations > 0` — a class with successful campaigns
   but no recorded shape (every campaign solved by direct tool call) is
   `:not-measurable`, distinct from a real `:qualified`/`:rejected` verdict:
   'harvesting nothing looks identical to nothing qualifying' (ADR 0029),
   so the absence of evidence is never reported as if it were evidence.
   Computed by a targeted scan, like `occurrence-scores`.

   4-arity `upper-bound-event-id` (see `class-occurrences-through`) computes
   the measure strictly AS OF that occurrence's durable position — the fix
   for the scheduling-dependent race a backlogged/reordered delivery
   exposed. The 2- and 3-arities stay unbounded ('everything so far'), used
   by `maybe-harvest!`'s live (non-durable) gate check, which has no single
   occurrence identity to be 'as of'.

   RR-23: bookends are read PER PAIR, scoped by `[:source-tick source-tick-
   id]` (see `winning-shape-bookends`), instead of one type-wide tenant
   scan — cost no longer grows with other classes' bookends. `config`'s
   optional `:legacy-replay?` (default false/absent — never on by default)
   opts every pair's read into a one-time unscoped fallback when its
   scoped read is empty, for stores holding bookends written before this
   slice; `default-harvest-config` does not set it, so the live gate stays
   tag-scoped-only unless a caller explicitly asks for legacy replay."
  ([ctx class-id] (winning-shape-coherence ctx class-id logic/default-harvest-config nil))
  ([ctx class-id config] (winning-shape-coherence ctx class-id config nil))
  ([ctx class-id {:keys [max-shapes-ratio legacy-replay?]} upper-bound-event-id]
   (let [pairs (successful-verdict-pairs ctx class-id upper-bound-event-id)
         successful-campaigns (count pairs)
         winning-shapes (into [] (keep #(winning-shape ctx % legacy-replay?)) pairs)
         successful-shape-observations (count winning-shapes)
         distinct-successful-shapes (count (distinct winning-shapes))
         measurable? (and (pos? successful-campaigns) (pos? successful-shape-observations))
         ratio (when measurable? (/ distinct-successful-shapes successful-campaigns))]
     {:successful-campaigns successful-campaigns
      :successful-shape-observations successful-shape-observations
      :distinct-successful-shapes distinct-successful-shapes
      :ratio ratio
      :status (cond
                (not measurable?) :not-measurable
                (<= ratio max-shapes-ratio) :qualified
                :else :rejected)})))

(defn occurrence-scores
  "CC-26 — the CONSISTENCY axis: this class's per-OCCURRENCE aggregate judge
   score, in temporal order (most recent LAST). Occurrences with no judge
   score are omitted (no signal is not a zero).

   Why this is an event scan and not the standing judge-averages read-model:
   that read-model is an ORDER-FREE aggregate BY CONSTRUCTION (its whole
   design note is that a score seen before or after its classification both
   land correctly), so it cannot answer 'the last N'. Recency has to come from
   event-store order — the same idiom the consolidator's
   gather-recent-tree-class-events uses (a newest-last es/read; since PR-1
   bounded there by the evidence token budget rather than an event count).
   Like distinct-tree-shapes this is reached only past the cheap
   occurrence pre-gate, so it runs rarely.

   The per-occurrence aggregate is the mean of that occurrence's judge scores
   — the marginal along the DIMENSION axis. That is not a re-collapse of the
   two floors: the dimension floor is the OTHER marginal (per judge, over the
   class's lifetime), and the two together constrain both axes of the
   (judge x occurrence) matrix that the old single scalar flattened.

   RR-23: the occurrence scan is scoped by `[:description-target class-id]`
   (the tag `:ontology/tree-class-occurrence-recorded` already carries).
   Judge scores are then read ONCE PER OCCURRENCE, scoped by
   `[:tick tick-id]` (the tag `:judge/score-emitted` already carries), in
   place of one type-wide scan over the tenant's fastest-growing event type
   grouped in memory — cost is now proportional to this class's occurrence
   count, not the store's total score count. `:sheet-id` stays a defensive
   filter (tick alone already names one occurrence; tag narrows, filter
   decides)."
  [ctx class-id]
  (let [ordered-occurrences (->> (es/read (:event-store ctx)
                                          {:types #{:ontology/tree-class-occurrence-recorded}
                                           :tenant-id (:tenant-id ctx)
                                           :tags #{[:description-target class-id]}})
                                 (into [])
                                 (filter #(= class-id (:assigned-tree-id %)))
                                 (map (juxt :source-sheet-id :source-tick-id))
                                 (distinct))]
    (into []
          (keep (fn [[sheet tick]]
                  (let [scores (->> (es/read (:event-store ctx)
                                             {:types #{:judge/score-emitted}
                                              :tenant-id (:tenant-id ctx)
                                              :tags #{[:tick tick]}})
                                    (into [])
                                    (filter #(and (number? (:score %)) (= sheet (:sheet-id %)))))]
                    (when (seq scores)
                      (/ (reduce + 0.0 (map :score scores))
                         (double (count scores)))))))
          ordered-occurrences)))

(defn- latest-classified-behavior-id
  "The top behavior-id from the most-recent task-classified event for this
   class that carries a non-empty :behavioral-subtrees — the live signal of
   which behavior this class composes into. nil when the class has never been
   behaviorally classified.

   RR-23: scoped by the `[:description-target class-id]` tag
   `:ontology/task-classified` already carries."
  [ctx class-id]
  (->> (es/read (:event-store ctx)
                {:types #{:ontology/task-classified} :tenant-id (:tenant-id ctx)
                 :tags #{[:description-target class-id]}})
       (into [])
       (filter #(and (= class-id (:assigned-tree-id %))
                     (seq (:behavioral-subtrees %))))
       last
       :behavioral-subtrees
       first
       :behavior-id))

(defn nearest-abstract-behavior
  "Walk skos:broader UP from the class's classified behavior to the top
   abstract behavior (auto-waterfall). Returns the abstract behavior's id
   (the parent-behavior for the mint), or nil when the class has no
   behavioral signal to anchor under — in which case harvest is skipped
   rather than creating an orphan."
  [ctx class-id]
  (when-let [behavior-id (latest-classified-behavior-id ctx class-id)]
    (let [concepts (logic/get-concept-map ctx)]
      (loop [uri (logic/harvest-behavioral-subtree-uri behavior-id)
             id  behavior-id
             seen #{}]
        (let [parent-uri (->> (get-in concepts [uri :broader])
                              (filter #(and (string? %)
                                            (str/starts-with? % "behavioral-subtree:")))
                              first)]
          (if (and parent-uri (not (contains? seen parent-uri)))
            (recur parent-uri
                   (subs parent-uri (count "behavioral-subtree:"))
                   (conj seen uri))
            id))))))

(defn already-harvested?
  "Fire-once guard, keyed on the STABLE class-id (independent of any name or
   parent drift): true when a :harvested behavioral-subtree already records
   this class as its source.

   RR-23: scoped by the `[:harvested-tree-class ...]` tag the mint command
   already writes on this path (commands.clj's `mint-behavioral-subtree`,
   via the shared `harvested-tree-class-tag` derivation) instead of a
   type-wide scan of every minted behavioral-subtree for the tenant — a
   non-harvested mint carries no such tag at all, so the scoped read never
   sees it. `:provenance`/`:harvested-from-tree-class` stay a defensive
   filter (tag narrows, filter decides). No legacy concern: this tag
   predates RR-23."
  [ctx class-id]
  (boolean
    (some #(and (= :harvested (:provenance %))
                (= class-id (:harvested-from-tree-class %)))
          (into [] (es/read (:event-store ctx)
                            {:types #{:ontology/behavioral-subtree-minted}
                             :tenant-id (:tenant-id ctx)
                             :tags #{(logic/harvested-tree-class-tag class-id)}})))))

;; --- Rule extraction ---

(defn get-successful-episodes
  "Get successful episode events with rich context for rule extraction.

   Reads :ontology/tree-strength-recorded events and filters to those
   with context (either new context-conditions or legacy state-conditions).

   Args:
   - ctx: Context with event-store
   - tree-id: UUID of the tree to analyze
   - options:
     - :min-confidence - Minimum confidence threshold (default 0.8)
     - :limit - Max episodes to return (default 50)

   Returns vector of maps with episode context for rule extraction."
  [{:keys [event-store tenant-id] :as ctx} tree-id {:keys [min-confidence limit]
                                                    :or {min-confidence 0.8 limit 50}}]
  (let [
        strength-events (into [] (es/read event-store
                                          {:types #{:ontology/tree-strength-recorded}
                                           :tags #{[:tree tree-id]}
                                           :tenant-id tenant-id}))

        with-context (->> strength-events
                          (filter #(and (or (:scenario-context %)
                                            (:domain-type %))
                                        (or (:context-conditions %)
                                            (:state-conditions %))
                                        (>= (:confidence %) min-confidence)))
                          (take limit)
                          vec)]
    with-context))

(defn load-episodes-for-extraction
  "Code node executor: Load and format successful episodes."
  [{:keys [ctx inputs]}]
  (let [tree-id (get inputs "tree-id")
        episodes (get-successful-episodes ctx tree-id {:min-confidence 0.8 :limit 50})
        formatted (mapv logic/format-episode-for-extraction episodes)]
    {"episode-count" (count formatted)
     "episodes" formatted}))

(defn extract-rules
  "High-level API to extract rules from a tree's successful episodes.

   Domain-agnostic: Works with any domain by accepting domain-type and domain-description.

   Args:
   - ctx: Context with event-store
   - tree-id: Tree to analyze
   - options:
     - :domain-type - Domain identifier, e.g. 'drone-control', 'legal-review' (required)
     - :domain-description - Human-readable context for LLM (required)
     - :min-episodes - Minimum episodes required (default 5)

   Returns map with:
   - :extracted - count of rules extracted
   - :analyzed-episodes - count of episodes analyzed
   - :rules - vector of rule maps (with condition-description and action-description)
   - :skipped - true if insufficient episodes
   - :domain-type - Domain that was analyzed"
  [ctx tree-id {:keys [domain-type domain-description min-episodes]
                :or {min-episodes 5
                     domain-type "unknown"
                     domain-description "General task execution"}}]
  (let [
        episodes (get-successful-episodes ctx tree-id {:min-confidence 0.8})
        episode-count (count episodes)]

    (if (< episode-count min-episodes)
      {:skipped true
       :reason "insufficient-episodes"
       :found episode-count
       :required min-episodes
       :domain-type domain-type}

      (let [
            extraction-sheet-id (logic/build-extraction-workflow! ctx)

            result (orc/execute ctx extraction-sheet-id
                                  {"tree-id" tree-id
                                   "domain-type" domain-type
                                   "domain-description" domain-description})

            rules (get-in result [:outputs "extracted-rules"] [])]

        {:extracted (count rules)
         :analyzed-episodes episode-count
         :rules rules
         :domain-type domain-type
         :tree-id tree-id}))))

;; --- Task classifier ---

(defn get-consolidation-total*
  [ctx target-type target-id]
  (#'read-models/get-consolidation-total
   ctx target-type target-id))

(defn- gate-candidates
  "EL-1b Part 2 — EVIDENCE GATE. Filter the candidate set so a RUNTIME-EMERGENT
   :tree-class is only a retrievable candidate once it has RECURRED past the
   retrieval gate.

   The discriminator is the lifetime consolidation total on the
   instruction-aware :tree-class axis (the SAME counter the consolidator reads,
   ticked on every verdict occurrence — :ontology/tree-class-occurrence-recorded,
   RR-19 — not on classification; recurrence is counted at outcome, never at
   intent). The filter band is the half-open interval (0, retrieval-gate):

     total = 0            → NOT a runtime-accrued class. Either a curated
                            baseline SEED (recorded description, never runtime-
                            classified) or a brand-new mint about to be assigned
                            this tick. Curated baseline is trusted → PASS. (A
                            count-only >= gate filter would wrongly demote every
                            seed, which has total 0 — verified breaking baseline
                            matching in dev; this band keeps seeds reachable.)
                            CV-A item 4 (`NewbornFamilyIsMatchableNotSurfaced`)
                            narrows this: a total-0 class that IS a newborn
                            domain family (the `:newborn?-fn` seam, default:
                            agent-authored provenance) is excluded from this
                            SURFACED view too — matching stays ungated (the
                            gate runs only here, AFTER match/bundle/walk-down
                            already ran on the raw candidates), a curated seed
                            still passes at 0.
     0 < total < gate     → a runtime fresh-mint / bundle that has occurred but
                            NOT yet recurred enough — a possible one-off junk
                            class → FILTER from candidacy. It STILL accrues (the
                            counter keeps ticking); it just doesn't surface as
                            noise. PROVEN: it surfaces once it recurs to >= gate.
     total >= gate        → recurring, established → PASS.

   :tree-fingerprint (and any non-tree-class) candidates pass through untouched
   — the gate rides only the instruction-aware axis the emergence loop accrues
   on."
  [ctx candidates retrieval-gate]
  (let [newborn?-fn (or (:newborn?-fn ctx) logic/default-newborn?-fn)
        newborn? (fn [id]
                   (try (boolean (newborn?-fn ctx id))
                        (catch Throwable _ false)))]
    (filterv (fn [c]
               (if (logic/tree-class-candidate? c)
                 (if-let [id (logic/candidate-class-id c)]
                   (let [total (get-consolidation-total* ctx :tree-class id)]
                     (cond
                       (and (zero? total) (newborn? id)) false
                       (zero? total) true
                       :else (>= total retrieval-gate)))
                   false)
                 true))
             candidates)))

(defn classify-task
  "Pure classification function: given a task signature + optional
   parent-context summary + threshold, returns a tree-class
   assignment (matched corpus entry or fresh UUID mint).

   Args:
     ctx  — context with :event-store / :tenant-id / etc. (passed
            through to search-descriptions)
     opts — {:task-signature :parent-summary :threshold}
       :task-signature  — required string. Caller-built static-config
                          text (instruction + reads + writes + tools).
       :parent-summary  — optional string. Caller-resolved parent-sheet
                          consolidated :summary, or nil/absent when
                          unavailable.
       :threshold       — required double in [0.0, 1.0]. Top-1 below
                          threshold → mint fresh UUID instead of
                          matching.

   Returns:
     {:assigned-tree-id <uuid>    ; matched target or fresh mint
      :confidence       <0.0-1.0> ; top-1 fitness-score (or 0.0 when empty)
      :top-candidates   [{...}]   ; the GATED surfaced view (EL-1b Part 2)
      :ranked-candidates [{...}]  ; CC-23: the PRE-GATE ranking the decision
                                  ; ran on, <= classify-retrieval-k entries,
                                  ; each reduced to identity/axis/scores/
                                  ; rerank-source (never description content)
      :assigned-via     <kw>      ; CC-23: :match | :bundle | :walk-down |
                                  ; :mint (absent on :outcome :uncertain —
                                  ; nothing was assigned)
      :reasoning        <string>  ; top-1's reasoning, or fresh-mint note
      :was-fresh-mint?  <bool>}   ; false on match; true on mint

   Throws ex-info on invalid opts (e.g. threshold out of range)."
  [ctx opts]
  (when-let [err (m/explain logic/classify-opts-schema opts)]
    (throw (ex-info "Invalid classify-task opts"
                    {:explain err
                     :opts opts})))
  (let [{:keys [task-signature parent-summary threshold
                walk-down? specificity-threshold
                bundle-threshold retrieval-gate model]
         :or {walk-down? logic/default-walk-down?
              specificity-threshold logic/default-specificity-threshold
              bundle-threshold logic/default-bundle-threshold
              retrieval-gate logic/default-retrieval-gate}} opts
        signature (logic/build-effective-signature task-signature parent-summary)
        raw-candidates (logic/search-descriptions ctx
                         {:query signature
                          :granularity #{:tree-fingerprint :tree-class}
                          :rerank-with-intent logic/classifier-intent
                          :k logic/classify-retrieval-k
                          :model model
                          :exclude? logic/family-candidate?})
        rerank-fallback?-raw (logic/rerank-fallback?* (first raw-candidates))
        ranked-candidates (logic/reduce-ranked-candidates raw-candidates)
        candidates raw-candidates
        surfaced-candidates (gate-candidates ctx raw-candidates retrieval-gate)
        top-1 (first candidates)
        top-score (or (:fitness-score top-1) 0.0)
        matched? (and top-1 (>= top-score threshold))
        rerank-fallback? (or rerank-fallback?-raw
                             (logic/rerank-fallback?* top-1))]
    (logic/log-confidence-gate!
     (logic/maybe-assign-domain-child
      ctx
      (cond
      rerank-fallback?
      {:assigned-tree-id nil
       :confidence       top-score
       :top-candidates   (vec surfaced-candidates)
       :ranked-candidates ranked-candidates
       :reasoning        (or (:reasoning top-1)
                             "Reranker fell back to raw ColBERT; classification deferred (uncertain).")
       :outcome          :uncertain
       :parent-tree-id   nil
       :rerank-fallback? true}

      (not matched?)
      (if-let [bundle-id (logic/bundle-decision (logic/shape-candidates-only ctx candidates) bundle-threshold threshold)]
        {:assigned-tree-id bundle-id
         :confidence       top-score
         :top-candidates   (vec surfaced-candidates)
         :ranked-candidates ranked-candidates
         :assigned-via     :bundle
         :reasoning        (or (:reasoning top-1)
                               "Below the match threshold but a strong near-miss to an existing tree-class; bundling onto it (convergence) rather than scattering a fresh class.")
         :was-fresh-mint?  false
         :bundled?         true
         :outcome          :novel
         :parent-tree-id   nil
         :rerank-fallback? rerank-fallback?}
        {:assigned-tree-id (random-uuid)
         :confidence       top-score
         :top-candidates   (vec surfaced-candidates)
         :ranked-candidates ranked-candidates
         :assigned-via     :mint
         :reasoning        (or (:reasoning top-1)
                               (if (seq candidates)
                                 "Top candidate did not pass confidence threshold; minting fresh task class."
                                 "No candidates returned; minting fresh task class."))
         :was-fresh-mint?  true
         :outcome          :novel
         :parent-tree-id   nil
         :rerank-fallback? rerank-fallback?})

      (not walk-down?)
      {:assigned-tree-id (logic/coerce-to-uuid
                           (-> top-1 :document-metadata :target-id))
       :confidence       top-score
       :top-candidates   (vec surfaced-candidates)
       :ranked-candidates ranked-candidates
       :assigned-via     :match
       :reasoning        (or (:reasoning top-1) "")
       :was-fresh-mint?  false
       :outcome          :matched
       :parent-tree-id   nil
       :rerank-fallback? rerank-fallback?}

      :else
      (let [top-1-id (logic/coerce-to-uuid (-> top-1 :document-metadata :target-id))
            top-1-confident? (>= top-score specificity-threshold)]
        (if top-1-confident?
          {:assigned-tree-id top-1-id
           :confidence       top-score
           :top-candidates   (vec surfaced-candidates)
           :ranked-candidates ranked-candidates
           :assigned-via     :match
           :reasoning        (or (:reasoning top-1) "")
           :was-fresh-mint?  false
           :outcome          :matched
           :parent-tree-id   nil
           :rerank-fallback? rerank-fallback?}
          (let [walk-result (logic/walk-down-from ctx logic/classifier-intent
                                            {:target-id top-1-id
                                             :fitness-score top-score
                                             :reasoning (:reasoning top-1)}
                                            0
                                            threshold
                                            nil
                                            model)]
            (-> walk-result
                (assoc :top-candidates (vec surfaced-candidates))
                (assoc :ranked-candidates ranked-candidates)
                (assoc :assigned-via
                       (cond
                         (:was-fresh-mint? walk-result) :mint
                         (= (:assigned-tree-id walk-result) top-1-id) :match
                         :else :walk-down))
                (assoc :outcome :matched)
                (assoc :rerank-fallback? rerank-fallback?))))))
      top-1 candidates threshold signature)
     threshold)))

