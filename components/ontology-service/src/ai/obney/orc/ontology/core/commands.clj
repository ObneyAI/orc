(ns ai.obney.orc.ontology.core.commands
  "Commands for the event-sourced ontology."
  (:require [ai.obney.ontology.interface :as ontology-lib]
            [ai.obney.ontology.grain :as grain]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.read-models :as read-models]))

;; --- Todo processors ---

(defn run-command!
  "Execute a command through the command processor."
  [context command]
  (cp/process-command
    (assoc context :command command)))

;; --- Seeds ---

(defn- emit-seed!
  "Dispatch the appropriate :ontology/record-*-description command for a
   single seed at the given granularity."
  [ctx granularity {:keys [target-id body]}]
  (let [cmd-name (case granularity
                   :node-type        :ontology/record-node-type-description
                   :node-instance    :ontology/record-node-instance-description
                   :tree-fingerprint :ontology/record-tree-description
                   :tree-class       :ontology/record-tree-class-description)]
    (cp/process-command
      (assoc ctx :command {:command/name cmd-name
                           :command/id (random-uuid)
                           :command/timestamp (time/now)
                           :target-id target-id
                           :body body}))))

(defn- emit-behavioral-child!
  "E3 (ADR 0014): emit one DURABLE coding subbehavior via the
   :ontology/mint-behavioral-subtree command. The command owns identity —
   it derives the STABLE id nameUUIDFromBytes(\"mint:\" + name + \":\" +
   parent-behavior), so callers pass :name + :parent-behavior + :body, NOT
   a :target-id. Re-emitting the same (name, parent) lands at the same
   concept (accrues, never scatters). :provenance is :human-authored —
   these are curated bootstrap seeds, not runtime volitional mints."
  [ctx {:keys [name parent-behavior body]}]
  (cp/process-command
    (assoc ctx :command {:command/name :ontology/mint-behavioral-subtree
                         :command/id (random-uuid)
                         :command/timestamp (time/now)
                         :name name
                         :parent-behavior parent-behavior
                         :body body
                         :provenance :human-authored})))

(defn seed-baseline-corpus!
  "Emit every baseline seed shipped with the ontology component into the
   caller's event store. Returns a vec of command-results.

   Three granularities are emitted:
     :node-type        — 10 entries from node-types.edn
     :tree-fingerprint — 23 structural seeds + 12 behavioral seeds
                         (behavioral bodies carry :scope :behavioral-subtree
                         which routes them to the behavioral-subtree
                         reactive processor)
     :tree-class       — same 23 structural seeds dual-emitted under
                         :tree-class scope so the R-Inject prepend
                         assembler's read path (which keys by tree-class)
                         finds them from bootstrap onward.

   E3 (ADR 0014): the durable coding SUBBEHAVIORS (children) from
   behavioral-subtree-children.edn are then emitted via the
   :ontology/mint-behavioral-subtree command (stable derived id +
   :parent-behavior -> skos:broader), AFTER the abstract behavioral
   parents so the parent concepts exist when the broader edge is drawn.

   Idempotent semantics inherit from the underlying :ontology/record-*
   commands — re-emitting the same target-id appends a new
   :tree-description-updated event with the same body, and the read-model
   projects the latest as `:current` while preserving `:history`."
  [ctx]
  (let [node-types (logic/read-seeds "seeds/node-types.edn")
        tree-classes (logic/read-seeds "seeds/tree-classes.edn")
        behaviorals (logic/read-seeds "seeds/behavioral-subtrees.edn")
        behavioral-children (logic/read-seeds "seeds/behavioral-subtree-children.edn")]
    (vec
      (concat
        (mapv #(emit-seed! ctx :node-type %) node-types)
        (mapv #(emit-seed! ctx :tree-fingerprint %) tree-classes)
        (mapv #(emit-seed! ctx :tree-class %) tree-classes)
        (mapv #(emit-seed! ctx :tree-fingerprint %) behaviorals)
        (mapv #(emit-behavioral-child! ctx %) behavioral-children)))))

(defn evidence-grounded?
  "The spec's `evidence_is_grounded(delta)` precondition — CC-1's seam,
   filled in by CC-4.

   A delta must be trustworthy in provenance before it is recorded: its
   episodes must resolve to occurrences that were actually judged, by a
   judge that actually had input to judge. `evidence-guard/evidence-verdict`
   answers that — deterministically first (no model call, which is what
   makes the starved shape free to catch), then via an injected
   explanation-verifier for the residue the cheap check cannot settle.

   Kept as the same public 2-arity boolean predicate CC-1 published; the
   handler uses the richer verdict directly so it can RECORD why a delta
   was excluded."
  [ctx delta]
  (:grounded? (queries/evidence-verdict ctx delta)))

(defn recorded-claim-delta-count
  "The target's CURRENT claim-set version, computed exactly as the append
   CAS computes it: the number of claim-delta events carrying this target's
   tag.

   Read from the STORE rather than the descriptions projection on purpose.
   The projection is one fold away from the log and could lag, and a
   staleness verdict that disagrees with the CAS would either refuse a
   valid consolidation or emit a refusal for a write that then succeeded.
   Same query, same answer."
  [{:keys [event-store tenant-id]} target-uuid]
  (count (into [] (es/read event-store
                           {:types #{:ontology/claim-deltas-recorded}
                            :tags #{[:claim-target target-uuid]}
                            :tenant-id tenant-id}))))

(cp/defcommand :ontology add-domain-knowledge
  "Add domain knowledge learned from tree execution."
  [{{:keys [tree-id node-id description based-on-failure-traces impact-score]} :command
    :keys [event-store]}]
  (let [now (logic/now-str)
        knowledge-id (logic/generate-uuid)]
    {:command-result/events
     [(es/->event
       {:type :ontology/domain-knowledge-added
        :tags #{[:tree tree-id]
                (when node-id [:node node-id])}
        :body {:knowledge-id knowledge-id
               :tree-id tree-id
               :node-id node-id
               :description description
               :based-on-failure-traces (vec based-on-failure-traces)
               :impact-score impact-score
               :added-at now}})]}))

(cp/defcommand :ontology mint-domain-child
  "Prepare the parent, child, edge, birth embedding and audit record for one append."
  [{{:keys [parent-tree-id child-tree-id domain-label birth-description
            source-sheet-id source-tick-id source-node-id]} :command :as ctx}]
  (let [parent-uri (str "tree-class:" parent-tree-id)
        child-uri (str "tree-class:" child-tree-id)
        definition (logic/managed-graph-definition :tree-class)
        parent {:uri parent-uri :scope :tree-class :label (str parent-tree-id)
                :description (str "Tree-class concept for " parent-tree-id)
                :provenance {:kind :system-static}}
        child {:uri child-uri :scope :tree-class :label domain-label
               :description (or birth-description (str "Domain child of " parent-tree-id))
               :provenance {:kind :agent-authored}}
        prepare (fn [c]
                  (logic/checked-graph-result (grain/prepare-vocabulary ctx
                    {:ontology definition :concepts [parent c]
                     :relationships [{:source-uri child-uri :target-uri parent-uri
                                      :predicate "skos:broader"}]})))
        plan (prepare child)
        new-child (fn [result]
                    (some #(when (and (= :ontology/concept-created (:event/type %))
                                      (= child-uri (:uri %))) %)
                          (:command-result/events result)))
        vector (when (and (seq birth-description) (new-child plan))
                 (or (logic/embedding-embed-text birth-description)
                     (throw (ex-info "Failed to generate the domain family's birth embedding"
                                     {:child-tree-id child-tree-id :uri child-uri}))))
        plan (if vector (prepare (assoc child :embedding (mapv double vector)
                                       :embedding-model logic/default-model-id)) plan)
        born (new-child plan)
        oid (get-in plan [:command-result/data :ontology-id])
        now (logic/now-str)]
    (if (empty? (:command-result/events plan)) plan
      (-> plan
          (assoc :command-result/data {:parent-tree-id parent-tree-id :child-tree-id child-tree-id
                                       :domain-label domain-label})
          (update :command-result/events
                  (fn [events]
                    (cond-> events
                      (and born vector) (conj (es/->event
                        {:type :ontology/concept-embedded :tags #{[:concept (:concept-id born)]}
                         :body {:concept-id (:concept-id born) :uri child-uri :ontology-id oid
                                :scope :tree-class :text-embedded birth-description :field-source "birth-description"
                                :embedding (mapv double vector) :model-id logic/default-model-id :embedded-at now}}))
                      true (conj (es/->event
                        {:type :ontology/domain-child-minted
                         :tags #{[:tree-class-child child-tree-id] [:description-target child-tree-id]}
                         :body (cond-> {:parent-tree-id parent-tree-id :child-tree-id child-tree-id
                                        :domain-label domain-label :minted-at now}
                                 source-sheet-id (assoc :source-sheet-id source-sheet-id)
                                 source-tick-id (assoc :source-tick-id source-tick-id)
                                 source-node-id (assoc :source-node-id source-node-id))})))))))))

(cp/defcommand :ontology propose-failure-subtype
  "Propose a new failure subtype discovered from analysis."
  [{{:keys [parent-uri proposed-uri label description evidence-count]} :command
    :keys [event-store]}]
  (let [discovery-id (logic/generate-uuid)
        now (logic/now-str)]
    {:command-result/events
     [(es/->event
       {:type :ontology/failure-subtype-discovered
        :tags #{[:discovery discovery-id]}
        :body {:discovery-id discovery-id
               :parent-uri parent-uri
               :proposed-uri proposed-uri
               :label label
               :description description
               :evidence-count evidence-count
               :discovered-at now
               :status :proposed}})]}))

(cp/defcommand :ontology configure-embedding-model
  "Configure an embedding model for a specific ontology scope.

   This allows different scopes (failure, success, problem) to use
   different embedding models optimized for their content."
  [{{:keys [scope model-id dimensions]} :command
    :keys [event-store]}]
  (let [ontology-id (logic/generate-uuid)
        now (logic/now-str)
        scope-kw (if (keyword? scope) scope (keyword scope))
        dims (or dimensions logic/default-dimensions)]
    {:command-result/events
     [(es/->event
       {:type :ontology/embedding-model-configured
        :tags #{[:ontology ontology-id]}
        :body {:ontology-id ontology-id
               :scope scope-kw
               :model-id model-id
               :dimensions dims
               :configured-at now}})]}))

(cp/defcommand :ontology embed-concept
  "Generate a model vector in ORC and persist it through the ontology API.
   ontology-id is required when a URI is present in more than one ontology."
  [{{:keys [ontology-id uri fields]} :command :as ctx}]
  (let [concept (if ontology-id
                  (ontology-lib/get-concept-by-uri ctx ontology-id uri)
                  (logic/get-concept-by-uri (dissoc ctx :command) uri))]
    (cond
      (:cognitect.anomalies/category concept) concept
      (nil? concept) {:cognitect.anomalies/category :cognitect.anomalies/not-found
                      :cognitect.anomalies/message "Concept not found or URI is ambiguous; supply ontology-id"
                      :uri uri :ontology-id ontology-id}
      :else (let [result (logic/embed-stored-concept! ctx concept fields)]
              (if (:cognitect.anomalies/category result) result
                  {:command-result/data result :command-result/events []})))))

(cp/defcommand :ontology embed-concepts-batch
  "Embed stored concepts selected by ontology IDs, scope, and optional URIs.
   Each vector update is a separate validated ontology command."
  [{{:keys [ontology-id ontology-ids scope uris fields]} :command :as ctx}]
  (let [concepts (ontology-lib/get-concepts ctx
                   (cond-> {} ontology-id (assoc :ontology-id ontology-id)
                              ontology-ids (assoc :ontology-ids ontology-ids)
                              scope (assoc :scope scope)))]
    (if (:cognitect.anomalies/category concepts) concepts
      (let [selected (if (seq uris) (filterv (comp (set uris) :uri) concepts) concepts)
            result (reduce (fn [n concept]
                             (let [result (logic/embed-stored-concept! ctx concept fields)]
                               (if (:cognitect.anomalies/category result) (reduced result) (inc n))))
                           0 selected)]
        (if (:cognitect.anomalies/category result) result
            {:command-result/data {:embedded-count result :total-concepts (count selected)}
             :command-result/events []})))))

(cp/defcommand :ontology embed-evaluation-feedback
  "Generate and store embedding for evaluation feedback.

   Useful for finding similar evaluation feedback across traces."
  [{{:keys [trace-id dimension feedback failure-uri]} :command
    :keys [event-store]}]
  (let [text (logic/evaluation-feedback->embedding-text feedback dimension)
        embedding-vec (logic/embedding-embed-text text)
        _ (when-not embedding-vec
            (throw (ex-info "Failed to generate embedding" {:trace-id trace-id
                                                            :cognitect.anomalies/category :cognitect.anomalies/fault})))
        now (logic/now-str)]

    {:command-result/data {:trace-id trace-id
                            :dimension dimension
                            :dimensions (count embedding-vec)}
     :command-result/events
     [(es/->event
       {:type :ontology/evaluation-embedded
        :tags #{[:trace trace-id]}
        :body {:trace-id trace-id
               :dimension dimension
               :feedback feedback
               :embedding embedding-vec
               :failure-uri failure-uri
               :model-id logic/default-model-id
               :embedded-at now}})]}))

(cp/defcommand :ontology extract-learned-rules
  "Extract condition-action rules from successful episodes.

   Domain-agnostic: Works with any domain by accepting domain-type and domain-description.

   Analyzes tree-strength-recorded events with rich context to extract
   reusable condition-action rules that can be injected into future LLM prompts.

   Args:
   - tree-id: UUID of the tree to analyze
   - problem-type: Problem type URI being solved
   - min-episodes: Minimum episodes required (default 5)
   - domain-type: Domain identifier, e.g. 'drone-control', 'legal-review'
   - domain-description: Human-readable context for LLM"
  [{{:keys [tree-id problem-type min-episodes domain-type domain-description]} :command
    :keys [event-store] :as ctx}]
  (let [result (queries/extract-rules ctx tree-id
                 {:domain-type (or domain-type "unknown")
                  :domain-description (or domain-description "General task execution")
                  :min-episodes (or min-episodes 5)})]

    (if (:skipped result)
      {:command-result/data result}

      (let [now (logic/now-str)
            events (mapv (fn [rule]
                           (es/->event
                             {:type :ontology/learned-rule-extracted
                              :tags #{[:tree tree-id]}
                              :body {:rule-id (logic/generate-uuid)
                                     :tree-id tree-id
                                     :rule {:condition (or (:conditions rule) {})
                                            :action (or (:action rule) {})
                                            :confidence (or (:confidence rule) 0.8)
                                            :success-rate (or (:success-rate rule) 0.9)
                                            :evidence-episodes []}
                                     :problem-type problem-type
                                     :domain-type (:domain-type result)
                                     :extracted-at now}}))
                         (:rules result))]

        {:command-result/data {:extracted (count events)
                                :analyzed-episodes (:analyzed-episodes result)
                                :domain-type (:domain-type result)
                                :tree-id tree-id}
         :command-result/events events}))))

(cp/defcommand :ontology record-node-type-description
  "Record (or update) the description for a node-type — a cross-sheet
   aggregation across every node of this :type. Emits the
   :ontology/node-type-description-updated event."
  [{{:keys [target-id body model-provenance request-id]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/node-type-description-updated
      :tags #{[:description-target (logic/stable-uuid-from (str "node-type:" target-id))]}
      :body (cond-> {:target-type :node-type
                     :target-id target-id
                     :body body
                     :recorded-at (logic/now-str)
                     :model-provenance model-provenance}
              (some? request-id) (assoc :request-id request-id))})]})

(cp/defcommand :ontology record-node-instance-description
  "Record (or update) the description for a specific node instance —
   keyed by [sheet-id node-id]. Emits the
   :ontology/node-instance-description-updated event."
  [{{:keys [target-id body model-provenance request-id]} :command}]
  (let [[sheet-id node-id] target-id]
    {:command-result/events
     [(es/->event
       {:type :ontology/node-instance-description-updated
        :tags #{[:sheet sheet-id]
                [:node node-id]
                [:description-target (logic/stable-uuid-from
                                       (str "node-instance:" sheet-id ":" node-id))]}
        :body (cond-> {:target-type :node-instance
                       :target-id target-id
                       :body body
                       :recorded-at (logic/now-str)
                       :model-provenance model-provenance}
                (some? request-id) (assoc :request-id request-id))})]}))

(cp/defcommand :ontology record-tree-description
  "Record (or update) the description for a tree-fingerprint —
   identifying all trees with the same canonical structure. Emits the
   :ontology/tree-description-updated event."
  [{{:keys [target-id body model-provenance request-id]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/tree-description-updated
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str "tree-fingerprint:" target-id))]}
      :body (cond-> {:target-type :tree-fingerprint
                     :target-id target-id
                     :body body
                     :recorded-at (logic/now-str)
                     :model-provenance model-provenance}
              (some? request-id) (assoc :request-id request-id))})]})

(cp/defcommand :ontology record-tree-class-description
  "C-Loop-1: record (or update) the description for a tree-class —
   the substrate R-Inject's classifier reads via get-description.
   Distinct from :tree-fingerprint, which keys on canonical-S-expr
   SHAs of observed trees; :tree-class keys on the stable seed UUID
   (or fresh-mint root UUID) the classifier assigns. Emits the same
   :ontology/tree-description-updated event with :target-type :tree-class."
  [{{:keys [target-id body model-provenance request-id]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/tree-description-updated
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str "tree-class:" target-id))]}
      :body (cond-> {:target-type :tree-class
                     :target-id target-id
                     :body body
                     :recorded-at (logic/now-str)
                     :model-provenance model-provenance}
              (some? request-id) (assoc :request-id request-id))})]})

(cp/defcommand :ontology record-claim-deltas
  "CC-1: record a consolidation's proposed claim deltas against a target's
   claim set. Emits :ontology/claim-deltas-recorded.

   Appends under CAS on the claim-set version. The version IS the count of
   claim-delta events already recorded for this target, so the predicate
   compares the caller's `:claim-set-version` against that count inside the
   store's own transaction: a consolidation computed against a stale
   version writes nothing, rather than racing a concurrent consolidation
   and last-write-winning.

   CC-4 adds the two things that make a REJECTED write observable, since
   both are the same concern and both live on this seam:

   1. The stale-refusal FACT — the spec's `ClaimDeltasRefused`. The
      handler compares the caller's version against the store's own count
      first and emits `:ontology/claim-deltas-refused` (carrying BOTH
      versions) instead of recording. The CAS stays as the authority for
      a consolidation that goes stale between that read and the append:
      that one still loses at the store with ::anom/conflict, and emits
      no fact. Callers that must retry read `:ontology/refused` on the
      result; observers read `get-claim-delta-refusals`.

   2. The evidence guard — the spec's `evidence_is_grounded` precondition
      (see `evidence-grounded?`), applied PER DELTA. A batch keeps its
      grounded deltas and drops only the ungrounded ones, each recorded
      as `:ontology/promotion-evidence-excluded` and readable through
      `get-excluded-evidence`. Rejecting the whole batch (what the
      inert-seam version of this handler did) would be the same
      protection-induced starvation the `claim_exists` decision below
      rejects.

   CC-2 RE-DECISION — no handler-side `claim_exists` guard. The spec's
   `RecordClaimDeltas` has a third precondition, that every non-add delta
   names an existing claim. It stays enforced at the FOLD (an unresolvable
   `:target-claim` merges to nothing) rather than here, and CC-2 makes
   that choice stronger rather than weaker: now that a claim can RETIRE at
   exhausted support, a delta naming a claim that has since left is a
   normal outcome of concurrent learning, not a malformed command.
   Rejecting the command would fail the whole batch — including its valid
   `:add`s — over one stale reference, which is exactly the
   protection-induced starvation ADR 0021 exists to remove. It would also
   make command validity depend on projection freshness. The two
   preconditions that protect the WRITE (`evidence_is_grounded`, the
   claim-set version) are enforced here, where they belong."
  [{{:keys [granularity target-identifier deltas
            evidence-event-count claim-set-version model-provenance
            request-id]} :command
    :as ctx}]
  (let [target-uuid (logic/claim-target-uuid granularity target-identifier)
        current-version (recorded-claim-delta-count ctx target-uuid)]
    (if (not= claim-set-version current-version)
      {:command-result/events
       [(es/->event
          {:type :ontology/claim-deltas-refused
           :tags #{[:claim-target target-uuid]}
           :body (cond-> {:granularity granularity
                          :target-identifier target-identifier
                          :reason :stale-claim-set
                          :attempted-version claim-set-version
                          :current-version current-version
                          :delta-count (count deltas)
                          :refused-at (logic/now-str)}
                   (some? request-id) (assoc :request-id request-id))})]
       :ontology/refused {:reason :stale-claim-set
                          :attempted-version claim-set-version
                          :current-version current-version}}
      (let [verdicts (mapv #(queries/evidence-verdict ctx %) deltas)
            paired (mapv vector deltas verdicts)
            kept (mapv first (filterv (comp :grounded? second) paired))
            dropped (filterv (comp not :grounded? second) paired)
            exclusion-events
            (mapv (fn [[delta verdict]]
                    (es/->event
                      {:type :ontology/promotion-evidence-excluded
                       :tags #{[:claim-target target-uuid]}
                       :body (cond-> {:granularity granularity
                                      :target-identifier target-identifier
                                      :reason (:reason verdict)
                                      :episodes (vec (:episodes verdict))
                                      :operation (:operation delta)
                                      :kind (:kind delta)
                                      :content (:content delta)
                                      :settled-by (:settled-by verdict)
                                      :excluded-at (logic/now-str)}
                               (some? request-id) (assoc :request-id request-id))}))
                  dropped)]
        (if (empty? kept)
          {:command-result/events exclusion-events}
          {:command-result/events
           (into [(es/->event
                    {:type :ontology/claim-deltas-recorded
                     :tags #{[:claim-target target-uuid]}
                     :body (cond-> {:granularity granularity
                                    :target-identifier target-identifier
                                    :deltas kept
                                    :evidence-event-count (or evidence-event-count 0)
                                    :claim-set-version claim-set-version
                                    :recorded-at (logic/now-str)}
                             (some? model-provenance)
                             (assoc :model-provenance model-provenance)
                             (some? request-id)
                             (assoc :request-id request-id))})]
                 exclusion-events)
           :command-result/cas
           {:types #{:ontology/claim-deltas-recorded}
            :tags #{[:claim-target target-uuid]}
            :predicate-fn (fn [existing]
                            (= claim-set-version (count (into [] existing))))}})))))

(cp/defcommand :ontology record-consolidation-failure
  "CC-28, the spec's FailureIsVisible: record a reflection call that never
   answered — provider rejection, timeout, exhausted retries, unparseable
   output, caller interruption (SIO-4b). Emits
   :ontology/description-consolidation-failed.

   ONE command per terminal attempt-set; :attempts carries the count. The
   consolidator dispatches it from BOTH reflection paths (claim and legacy
   body). The recent-consolidations read-model folds the event so failures
   consume the same hourly budget successes do (FailuresConsumeBudget)."
  [{{:keys [granularity target-identifier reason error attempts request-id]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/description-consolidation-failed
      :tags #{[:description-target (logic/description-target-uuid granularity target-identifier)]}
      :body (cond-> {:granularity granularity
                     :target-identifier target-identifier
                     :reason reason
                     :attempts attempts
                     :failed-at (logic/now-str)}
              (some? error) (assoc :error error)
              (some? request-id) (assoc :request-id request-id))})]})

(cp/defcommand :ontology record-consolidation-skip
  "PR-2 (EveryConsolidationRequestYieldsAnOutcome): record a deliberate
   non-write as a durable ANSWER — the budget gate's skip
   (:budget-exhausted, carrying the gate's two numbers) and the
   zero-proposal success (:no-operations-proposed, inspection ruling / spec
   tend e8c15571). Emits :ontology/consolidation-skipped — its own event
   type, deliberately NOT a failure record: FailuresConsumeBudget folds
   failure events into the hourly budget, and a budget skip that consumed
   no LLM attempt must not extend the very exhaustion that caused it."
  [{{:keys [target-type target-id reason budget recent-count request-id]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/consolidation-skipped
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str (name target-type) ":" target-id))]}
      :body (cond-> {:target-type target-type
                     :target-id target-id
                     :reason reason
                     :skipped-at (logic/now-str)}
              (some? budget) (assoc :budget budget)
              (some? recent-count) (assoc :recent-count recent-count)
              (some? request-id) (assoc :request-id request-id))})]})

(cp/defcommand :ontology request-consolidation
  "Emit an :ontology/consolidation-requested event for the given target.

   Two paths:

   1. On-demand (:on-demand? true) — always emits. Used by REPL helpers
      and tests that want a consolidation regardless of counter state.

   2. Threshold-driven (:on-demand? false / unset) — uses Grain CAS to
      enforce exactly-once-per-threshold-crossing semantics:

         * Reads the target's lifetime :total source-event count and
           configured threshold from read-models.
         * Derives crossing-number = (quot total threshold) — stable
           across all concurrent handlers within the same threshold
           window of source events.
         * Tags the event with [:crossing <stable-uuid-from-crossing>]
           and CAS-guards on that tag being absent. The first concurrent
           handler's append succeeds; subsequent handlers' appends get
           ::anom/conflict and emit no event.

      This survives burst-event races where N processor handlers all
      observe delta >= threshold before any prior reset has propagated
      to projections — only the first handler's CAS predicate evaluates
      true at append time inside the event store."
  [{{:keys [target-id target-type on-demand?]} :command :as ctx}]
  (let [target-uuid (logic/stable-uuid-from
                      (str (name target-type) ":" target-id))
        threshold-driven? (not on-demand?)
        crossing-uuid (when threshold-driven?
                        (let [total (read-models/get-consolidation-total
                                      ctx target-type target-id)
                              threshold (read-models/get-consolidation-threshold
                                          ctx target-type)
                              crossing-num (quot total threshold)]
                          (logic/stable-uuid-from
                            (str (name target-type) ":" target-id
                                 ":crossing-" crossing-num))))
        event (es/->event
                (cond-> {:type :ontology/consolidation-requested
                         :tags (cond-> #{[:description-target target-uuid]}
                                 crossing-uuid (conj [:crossing crossing-uuid]))
                         :body {:target-type target-type
                                :target-id target-id
                                :on-demand? (boolean on-demand?)
                                :requested-at (logic/now-str)}}))]
    (cond-> {:command-result/events [event]}
      threshold-driven?
      (assoc :command-result/cas
             {:types #{:ontology/consolidation-requested}
              :tags #{[:crossing crossing-uuid]}
              :predicate-fn (fn [existing] (empty? (into [] existing)))}))))

(cp/defcommand :ontology set-consolidation-threshold
  "Set the consolidation threshold for a target-type. Emits
   :ontology/consolidation-threshold-set; the threshold-config read-model
   projects this for runtime threshold lookup."
  [{{:keys [target-type threshold]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/consolidation-threshold-set
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str "threshold:" (name target-type)))]}
      :body {:target-type target-type
             :threshold threshold
             :set-at (logic/now-str)}})]})

(cp/defcommand :ontology set-living-description-enabled
  "Gap-1: flip the system-level opt-in for the Living Description loop.
   When set to true, the writing side of the loop activates — consolidator
   handles requests, threshold processor's consolidation-requested emissions
   are honored, the per-event evaluator runtime auto-executes attached
   judges, and (future C-3) judge feedback feeds into consolidator inputs.
   Default false (consumer must opt in)."
  [{{:keys [enabled?]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/living-description-enabled-set
      :tags #{[:description-target (logic/stable-uuid-from "living-description-enabled-config")]}
      :body {:enabled? enabled?
             :set-at (logic/now-str)}})]})

(cp/defcommand :ontology set-consolidation-budget
  "C-2a-3c: set the hourly consolidation budget for a target-type.
   Emits :ontology/consolidation-budget-set; the budget-config read-model
   projects this for runtime budget lookup. Default 100/hour applies
   when no override has been set."
  [{{:keys [target-type budget]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/consolidation-budget-set
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str "budget:" (name target-type)))]}
      :body {:target-type target-type
             :budget budget
             :set-at (logic/now-str)}})]})

(cp/defcommand :ontology set-evidence-token-budget
  "PR-1 (ADR 0030): set the consolidator's evidence token budget — the
   predicted-prompt-token bound the newest-first evidence window selection
   respects (spec invariant BoundedReflectionEvidence). GLOBAL, not
   per-target-type. Emits :ontology/evidence-token-budget-set; the
   evidence-token-budget read-model projects it for runtime lookup. The
   DERIVED default (read-models/default-evidence-token-budget) applies when
   no override has been set."
  [{{:keys [budget-tokens]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/evidence-token-budget-set
      :tags #{[:description-target (logic/stable-uuid-from "evidence-token-budget-config")]}
      :body {:budget-tokens budget-tokens
             :set-at (logic/now-str)}})]})

(cp/defcommand :ontology record-reflection-evidence-exclusion
  "PR-2 (ADR 0030, spec invariant BoundedReflectionEvidence): record that a
   consolidation's evidence window was CUT by the token budget. ONE compact
   summary event per consolidation-with-exclusions (see the event schema for
   the volume argument); the consolidator dispatches it only when the
   excluded half is non-empty, so a zero-exclusion consolidation emits
   nothing. Emits :ontology/reflection-evidence-excluded."
  [{{:keys [target-type target-id budget-tokens selected-count excluded-count
            predicted-prompt-tokens oldest-excluded-at newest-excluded-at
            request-id]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/reflection-evidence-excluded
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str (name target-type) ":" target-id))]}
      :body (cond-> {:target-type target-type
                     :target-id target-id
                     :budget-tokens budget-tokens
                     :selected-count selected-count
                     :excluded-count excluded-count
                     :predicted-prompt-tokens predicted-prompt-tokens
                     :oldest-excluded-at oldest-excluded-at
                     :newest-excluded-at newest-excluded-at
                     :excluded-at (logic/now-str)}
              (some? request-id) (assoc :request-id request-id))})]})

(cp/defcommand :ontology set-reindex-config
  "C-2b-1: set the global ColBERT re-index config (event-count threshold
   + timer-minutes). Emits :ontology/reindex-config-set; the reindex-config
   read-model projects this for runtime lookup. Defaults (10 events, 5
   minutes) apply when no override has been set."
  [{{:keys [reindex-threshold-events reindex-timer-minutes]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/reindex-config-set
      :tags #{[:description-target (logic/stable-uuid-from "reindex-config")]}
      :body {:reindex-threshold-events reindex-threshold-events
             :reindex-timer-minutes reindex-timer-minutes
             :set-at (logic/now-str)}})]})

(cp/defcommand :ontology assign-task-class
  "C-2c-2 + C-2d-2: record an auto-classification decision. Takes the
   result of `ontology/classify-task` plus the (source-sheet-id,
   source-tick-id, source-node-id) provenance triple and emits
   :ontology/task-classified once per (source-sheet-id, source-tick-id)
   occurrence. The classification machinery (classify-task) is pure and
   runs upstream in the executor wedge.

   C-2d-2 — optional :parent-tree-id forwarded from the walk-down
   classifier when the result is a deep match or fresh-mint under a
   matched ancestor. Omitted on top-level matches and when walk-down
   is disabled."
  [{{:keys [source-sheet-id source-tick-id source-node-id
            assigned-tree-id confidence top-candidates reasoning
            was-fresh-mint? parent-tree-id rerank-failed?
            behavioral-subtrees ranked-candidates assigned-via outcome
            researcher-ownership-epoch classification-context
            domain-verdict domain-label domain-children-considered
            domain-deferral domain-selection merge-verdict]} :command
    :keys [event-store tenant-id]}]
  (let [existing (es/read event-store
                          {:tenant-id tenant-id
                           :types #{:ontology/task-classified}
                           :tags #{[:tick source-tick-id]}})]
    (if (logic/classification-assigned-for-occurrence?
         existing source-sheet-id source-tick-id)
      {:command-result/events []}
      {:command-result/events
       [(es/->event
         {:type :ontology/task-classified
          :tags #{[:tick source-tick-id]
                  [:description-target assigned-tree-id]}
          :body (cond-> {:source-sheet-id source-sheet-id
                         :source-tick-id source-tick-id
                         :source-node-id source-node-id
                         :assigned-tree-id assigned-tree-id
                         :confidence confidence
                         :top-candidates top-candidates
                         :reasoning reasoning
                         :classified-at (logic/now-str)
                         :was-fresh-mint? was-fresh-mint?}
                  (some? researcher-ownership-epoch)
                  (assoc :researcher-ownership-epoch researcher-ownership-epoch)
                  (some? classification-context)
                  (assoc :classification-context classification-context)
                  parent-tree-id (assoc :parent-tree-id parent-tree-id)
                  (some? rerank-failed?) (assoc :rerank-failed? rerank-failed?)
                  (some? behavioral-subtrees)
                  (assoc :behavioral-subtrees behavioral-subtrees)
                  (some? ranked-candidates)
                  (assoc :ranked-candidates ranked-candidates)
                  (some? assigned-via)
                  (assoc :assigned-via assigned-via)
                  (some? outcome)
                  (assoc :outcome outcome)
                  (some? domain-verdict)
                  (assoc :domain-verdict domain-verdict)
                  (some? domain-label)
                  (assoc :domain-label domain-label)
                  (some? domain-children-considered)
                  (assoc :domain-children-considered domain-children-considered)
                  (some? domain-deferral)
                  (assoc :domain-deferral domain-deferral)
                  (some? domain-selection)
                  (assoc :domain-selection domain-selection)
                  (some? merge-verdict)
                  (assoc :merge-verdict merge-verdict))})]
       :command-result/cas
       (logic/task-classification-occurrence-cas
        source-sheet-id source-tick-id source-node-id
        researcher-ownership-epoch)})))

(cp/defcommand :ontology record-tree-class-occurrence
  "RR-19: record the one recurrence fact for a classified researcher
   campaign after it reaches success, failure, or timeout. The closed schema
   excludes blocked, cancelled, and abandoned endings. Campaign identity is
   [source-sheet-id source-tick-id]; retries with fresh command ids are
   successful no-ops, and append-time CAS makes concurrent contenders
   first-writer-wins. The handler accepts only a matching durable
   classification and exact terminal researcher completion; callers cannot
   manufacture recurrence by naming an unverified verdict."
  [{{:keys [source-sheet-id source-tick-id source-node-id
            source-completion-event-id
            assigned-tree-id verdict]} :command
    :keys [event-store tenant-id]}]
  (let [existing (into []
                       (es/read event-store
                                {:tenant-id tenant-id
                                 :types #{:ontology/tree-class-occurrence-recorded
                                          :ontology/task-classified
                                          :sheet/tick-cancelled
                                          :sheet/tree-tick-completed
                                          :sheet/node-execution-completed}
                                 :tags #{[:tick source-tick-id]}}))]
    (if-not (logic/occurrence-admissible?
             existing source-sheet-id source-tick-id source-node-id
             source-completion-event-id assigned-tree-id verdict)
      {:command-result/events []}
      {:command-result/events
       [(es/->event
         {:type :ontology/tree-class-occurrence-recorded
          :tags #{[:tick source-tick-id]
                  [:node source-node-id]
                  [:description-target assigned-tree-id]}
          :body {:source-sheet-id source-sheet-id
                 :source-tick-id source-tick-id
                 :source-node-id source-node-id
                 :source-completion-event-id source-completion-event-id
                 :assigned-tree-id assigned-tree-id
                 :verdict verdict
                 :recorded-at (logic/now-str)}})]
       :command-result/cas
       (logic/tree-class-occurrence-cas
        source-sheet-id source-tick-id source-node-id
        source-completion-event-id assigned-tree-id verdict)})))

(cp/defcommand :ontology report-shape-coherence
  "RR-21 (rule ReportSuccessfulShapeCoherence): after EVERY
   :ontology/tree-class-occurrence-recorded verdict (no threshold — this is
   not the harvest gate), record the class's winning-shape coherence measure
   durably: distinct successful terminal shapes divided by successful
   campaigns, one winning shape per successful campaign (the LAST
   `:status :success` Phase-2 bookend in durable order; see
   `harvest/winning-shape-coherence`). Report-only rollout (ADR 0029 dossier
   G11): this axis has never been witnessed, so it is computed and reported
   without ever gating promotion — see `harvest/harvest-candidate?`.

   INSPECTION FINDING (reproduced, fixed): both `:verdict-occurrences` and the
   coherence measure are bounded to `source-occurrence-event-id` — the
   triggering occurrence event's OWN `:event/id` (UUIDv7, durably time-
   ordered) — via `harvest/class-occurrences-through` /
   `harvest/winning-shape-coherence`'s 4-arity. Computing either number from
   the event store's CURRENT state at PROCESSING time is a scheduling-
   dependent race, not a measure of the occurrence being reported on: a
   backlog (several verdicts landing before the handler processes any of
   them, or delivered out of the handler's own pace) made every report read
   back the FINAL count/ratio instead of its own durable position. Both
   numbers are derived from the SAME bounded snapshot, so they can never
   disagree with each other about 'as of when'.

   Idempotent per occurrence — [tree-class source-sheet-id source-tick-id]:
   retries with fresh command ids are successful no-ops, and append-time CAS
   makes concurrent contenders first-writer-wins, mirroring RR-19's
   `record-tree-class-occurrence`."
  [{{:keys [tree-class source-sheet-id source-tick-id source-occurrence-event-id]} :command
    :keys [event-store tenant-id] :as ctx}]
  (let [existing (into []
                       (es/read event-store
                                {:tenant-id tenant-id
                                 :types #{:ontology/shape-coherence-reported}
                                 :tags #{[:tick source-tick-id]}}))]
    (if (logic/shape-coherence-reported? existing tree-class source-sheet-id source-tick-id)
      {:command-result/events []}
      (let [verdict-occurrences (count (queries/class-occurrences-through
                                         ctx tree-class source-occurrence-event-id))
            {:keys [successful-campaigns successful-shape-observations
                    distinct-successful-shapes ratio status]}
            (queries/winning-shape-coherence
             ctx tree-class logic/default-harvest-config source-occurrence-event-id)]
        {:command-result/events
         [(es/->event
           {:type :ontology/shape-coherence-reported
            :tags #{[:tick source-tick-id] [:description-target tree-class]}
            :body {:tree-class tree-class
                   :source-sheet-id source-sheet-id
                   :source-tick-id source-tick-id
                   :source-occurrence-event-id source-occurrence-event-id
                   :verdict-occurrences verdict-occurrences
                   :successful-campaigns successful-campaigns
                   :successful-shape-observations successful-shape-observations
                   :distinct-successful-shapes distinct-successful-shapes
                   :ratio ratio
                   :status status
                   :maximum-shape-ratio (:max-shapes-ratio logic/default-harvest-config)
                   :recorded-at (logic/now-str)}})]
         :command-result/cas
         (logic/shape-coherence-report-cas tree-class source-sheet-id source-tick-id)}))))

(cp/defcommand :ontology record-task-classification-deferral
  "CC-23, the spec's DeferralIsVisible: record a classification that
   DEFERRED on an axis. On the fitness axes (:colbert-fallback,
   :timeout-fallback) the semantic reranker fell back, fitness is unknown,
   and the wedge withholds assignment. On the domain axis
   (:domain-coverage, RS-3) the verdict could not be resolved: the
   structural assignment STANDS and this deferral rides beside it for the
   same occurrence — at most once per occurrence (a retried tick emits
   nothing new). 'Uncertain' and 'nothing happened' are different facts;
   counting :ontology/task-classification-deferred events PARTITIONED BY
   :fallback-source is the per-axis deferral rate, never an inference from
   missing :ontology/task-classified events and never a count that mixes
   the axes.

   ONE command per deferred axis, dispatched by the classify CALL SITE (the
   C-2c-2 wedge) — the classify fn itself stays a pure decision fn. A
   fitness-axis deferral structurally cannot ride
   :ontology/assign-task-class (it REQUIRES an :assigned-tree-id), which is
   why this is its own command + event.

   The [:tick source-tick-id] tag mirrors :ontology/task-classified so a
   tick's outcome is one tag-query away — a tick may carry an assignment
   AND a domain-axis deferral."
  [{{:keys [source-sheet-id source-tick-id source-node-id
            fallback-source ranked-candidates reasoning
            researcher-ownership-epoch classification-context]} :command
    :keys [event-store tenant-id]}]
  (if (and (= :domain-coverage fallback-source)
           (logic/domain-deferral-recorded-for-occurrence?
            (into [] (es/read event-store
                              {:tenant-id tenant-id
                               :types #{:ontology/task-classification-deferred}
                               :tags #{[:tick source-tick-id]}}))
            source-sheet-id source-tick-id))
    {:command-result/events []}
  (cond->
   {:command-result/events
    [(es/->event
     {:type :ontology/task-classification-deferred
      :tags #{[:tick source-tick-id]}
      :body (cond-> {:source-sheet-id source-sheet-id
                     :source-tick-id source-tick-id
                     :source-node-id source-node-id
                     :fallback-source fallback-source
                     :ranked-candidates ranked-candidates
                     :reasoning reasoning
                     :deferred-at (logic/now-str)}
              (some? researcher-ownership-epoch)
              (assoc :researcher-ownership-epoch researcher-ownership-epoch)
              (some? classification-context)
              (assoc :classification-context classification-context))})]}
   (some? researcher-ownership-epoch)
   (assoc :command-result/cas
          (logic/active-researcher-classification-cas
           source-tick-id source-node-id researcher-ownership-epoch)))))

(cp/defcommand :ontology mint-behavioral-subtree
  "R05c: mint a new behavioral-subtree concept. Returns two events:
   the provenance-tagged audit-trail event and the standard
   tree-description-updated event the R05a processor projects into the
   concept graph. :provenance is MANDATORY — never default; mixing
   agent-minted and human-authored entries breaks the audit trail for
   future C-3 review queues."
  [{{:keys [name body parent-behavior provenance
            minted-by-sheet-id minted-by-tick-id
            harvested-from-tree-class logical-action-identity
            attempt-identity researcher-iteration
            attempt-ordinal ownership-epoch]} :command}]
  (when (and harvested-from-tree-class logical-action-identity)
    (throw (ex-info
            (str "mint-behavioral-subtree cannot combine the harvested "
                 "tree-class fence with a researcher logical-action fence")
            {:cognitect.anomalies/category :cognitect.anomalies/incorrect
             :harvested-from-tree-class harvested-from-tree-class
             :logical-action-identity logical-action-identity})))
  (let [body-scope (:scope body)]
    (when (and (some? body-scope) (not= body-scope :behavioral-subtree))
      (throw (ex-info
               (str "mint-behavioral-subtree rejects body with :scope " body-scope
                    "; mint affordance only routes to :behavioral-subtree.")
               {:cognitect.anomalies/category :cognitect.anomalies/incorrect
                :body-scope body-scope}))))
  (let [identity-bytes (.getBytes (str "mint:" name ":" parent-behavior) "UTF-8")
        target-id (java.util.UUID/nameUUIDFromBytes identity-bytes)
        minted-at (logic/now-str)
        stamped-body (cond-> (assoc body :scope :behavioral-subtree)
                       parent-behavior (assoc :parent-behavior parent-behavior))
        harvest-crossing (when harvested-from-tree-class
                           (second (logic/harvested-tree-class-tag harvested-from-tree-class)))
        logical-action-tag
        (when logical-action-identity
          (logic/researcher-logical-action-tag logical-action-identity))]
    (cond->
     {:command-result/events
       [(es/->event
          {:type :ontology/behavioral-subtree-minted
           :tags (cond-> #{[:behavioral-subtree-minted target-id]}
                   harvest-crossing (conj [:harvested-tree-class harvest-crossing])
                   logical-action-tag (conj logical-action-tag))
           :body (cond-> {:target-id target-id
                          :name name
                          :provenance provenance
                          :minted-at minted-at}
                   parent-behavior   (assoc :parent-behavior parent-behavior)
                   minted-by-sheet-id (assoc :minted-by-sheet-id minted-by-sheet-id)
                   minted-by-tick-id  (assoc :minted-by-tick-id minted-by-tick-id)
                   logical-action-identity
                   (assoc :logical-action-identity logical-action-identity
                          :attempt-identity attempt-identity
                          :researcher-iteration researcher-iteration)
                   (some? attempt-ordinal) (assoc :attempt-ordinal attempt-ordinal)
                   (some? ownership-epoch) (assoc :ownership-epoch ownership-epoch)
                   harvested-from-tree-class (assoc :harvested-from-tree-class
                                                    harvested-from-tree-class))})
        (es/->event
          {:type :ontology/tree-description-updated
           :tags #{[:description-target target-id]}
           :body {:target-type :tree-fingerprint
                  :target-id target-id
                  :body stamped-body
                  :recorded-at minted-at}})]}
     harvest-crossing
     (assoc :command-result/cas
            {:types #{:ontology/behavioral-subtree-minted}
             :tags #{[:harvested-tree-class harvest-crossing]}
             :predicate-fn logic/no-events?})

     logical-action-tag
     (assoc :command-result/cas
            {:types #{:ontology/behavioral-subtree-minted}
             :tags #{logical-action-tag}
             :predicate-fn logic/no-events?}))))

(cp/defcommand :ontology mark-mint-reindex-forced
  "RR-24: durable at-most-once marker recording that the forced ColBERT
   reindex triggered by one specific :ontology/behavioral-subtree-minted
   event id has already run. CAS'd on that event id so a redelivered
   trigger conflicts and the caller skips the (expensive) rebuild instead
   of re-paying it."
  [{{:keys [minted-event-id]} :command}]
  {:command-result/events
   [(es/->event
     {:type :ontology/mint-reindex-forced
      :tags #{(logic/mint-reindex-forced-tag minted-event-id)}
      :body {:minted-event-id minted-event-id :forced-at (logic/now-str)}})]
   :command-result/cas
   {:types #{:ontology/mint-reindex-forced}
    :tags #{(logic/mint-reindex-forced-tag minted-event-id)}
    :predicate-fn logic/no-events?}})

(cp/defcommand :site register-site
  "Register a new apartment listing site.

   Checks if site already exists by domain.
   If exists, returns existing site-id without emitting event.
   If new, emits site-registered event with initial trust score."
  [{{:keys [domain display-name category discovered-via
            url-pattern requires-headed known-challenges notes]} :command
    :keys [event-store] :as ctx}]
  (let [existing (read-models/get-site-by-domain ctx domain)]
    (if existing
      {:command-result/message "Site already registered"
       :command-result/data {:site-id (:site-id existing)
                             :domain domain}}
      (let [site-id (logic/generate-uuid)
            now (logic/now-str)]
        {:command-result/events
         [(es/->event
           {:type :site/registered
            :tags #{[:site site-id]}
            :body (cond-> {:site-id site-id
                           :domain domain
                           :display-name display-name
                           :category category
                           :discovered-via discovered-via
                           :registered-at now}
                    url-pattern (assoc :url-pattern url-pattern)
                    (some? requires-headed) (assoc :requires-headed requires-headed)
                    (seq known-challenges) (assoc :known-challenges (vec known-challenges))
                    notes (assoc :notes notes))})]
         :command-result/data {:site-id site-id
                               :domain domain}}))))

(cp/defcommand :site update-site-trust
  "Update trust score for a site based on extraction success/failure.

   Trust score calculation:
   - Success: trust = (current * count + 1) / (count + 1)
   - Failure: trust = (current * count + 0) / (count + 1)

   This is a moving average that weighs recent results appropriately."
  [{{:keys [domain success? listings-extracted]} :command
    :keys [event-store] :as ctx}]
  (let [existing (read-models/get-site-by-domain ctx domain)]
    (if-not existing
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message (str "Site not found: " domain)}

      (let [now (logic/now-str)
            current-trust (or (:trust-score existing) 0.5)
            current-count (or (:extraction-count existing) 0)
            new-count (inc current-count)
            new-trust (/ (+ (* current-trust current-count)
                            (if success? 1.0 0.0))
                         new-count)]
        {:command-result/events
         [(es/->event
           {:type :site/trust-updated
            :tags #{[:site (:site-id existing)]}
            :body (cond-> {:site-id (:site-id existing)
                           :domain domain
                           :trust-score new-trust
                           :extraction-count new-count
                           :updated-at now}
                    success? (assoc :last-success-at now)
                    (not success?) (assoc :last-failure-at now))})]
         :command-result/data {:domain domain
                               :trust-score new-trust
                               :extraction-count new-count}}))))

(cp/defcommand :site record-site-pattern
  "Record a learned navigation/extraction pattern for a site.

   Patterns are site-specific tactics learned over time:
   - navigation: How to navigate to listings page
   - search: How to use search filters
   - extraction: Selectors and strategies for extracting listings
   - bot-bypass: Techniques for avoiding bot detection
   - pagination: How to navigate between pages"
  [{{:keys [domain pattern-type pattern-data confidence]} :command
    :keys [event-store] :as ctx}]
  (let [existing (read-models/get-site-by-domain ctx domain)]
    (if-not existing
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message (str "Site not found: " domain)}

      (let [now (logic/now-str)
            pattern-type-kw (if (keyword? pattern-type)
                              pattern-type
                              (keyword pattern-type))]
        {:command-result/events
         [(es/->event
           {:type :site/pattern-learned
            :tags #{[:site (:site-id existing)]}
            :body {:site-id (:site-id existing)
                   :domain domain
                   :pattern-type pattern-type-kw
                   :pattern-data pattern-data
                   :confidence (or confidence 0.8)
                   :learned-at now}})]
         :command-result/data {:domain domain
                               :pattern-type pattern-type-kw}}))))

