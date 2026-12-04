(ns ai.obney.orc.ontology.core.commands
  "Ontology command handlers.

   Commands for:
   - Recording tree strengths and weaknesses
   - Recording problem mappings
   - Recording node pattern learnings
   - Initializing static ontology concepts
   - Classifying evaluations and auto-recording failures
   - Embedding concepts and profiles (Phase 4)

   All commands emit events that are processed by read models."
  (:require [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.static-ontology :as static]
            [ai.obney.orc.ontology.core.classifier :as classifier]
            [ai.obney.orc.ontology.core.embedding :as embedding]
            [ai.obney.orc.ontology.core.discovery :as discovery]
            [ai.obney.orc.ontology.core.rule-extraction :as rule-extraction]
            [ai.obney.orc.ontology.core.dedup-cascade :as dedup]
            [ai.obney.orc.ontology.core.identity-resolution :as identity-resolution]
            [ai.obney.orc.ontology.core.evolution-review :as evolution-review]
            [ai.obney.orc.ontology.core.evidence :as evidence]
            [ai.obney.orc.ontology.core.source-identity :as source-identity]
            [ai.obney.orc.orc-service.interface :as orc]
            ;; IK-1 — the persisted-entity-type bound lives with the schema it
            ;; bounds (`interface.schemas`), so the command and the public
            ;; accessor read ONE constant.
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.grain.event-store-v3.interface :as es :refer [->event]]
            [ai.obney.grain.command-processor-v2.interface :as cp :refer [defcommand]]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]
            [malli.core :as m]
            [clojure.string :as str])
  (:import (java.util Base64)))

;; =============================================================================
;; Helper Functions
;; =============================================================================

(defn- now-str []
  (str (time/now)))

(defn- generate-uuid []
  (random-uuid))

(defn- nonblank? [value]
  (and (string? value) (not (str/blank? value))))

(defn- anomaly [category message]
  {::anom/category category ::anom/message message})

(defn tenant-scoped? [ctx]
  (some? (:tenant-id ctx)))

(def supported-relationship-predicates
  #{"skos:broader" "skos:narrower" "skos:related" "behavior:composes-into"})

(defn- concept-by-id [ctx ontology-id concept-id]
  (rm/get-concept-by-id ctx ontology-id concept-id))

(defn- missing-broader-uri [ctx ontology-id broader]
  (some #(when-not (rm/get-concept-by-uri ctx ontology-id %) %) broader))

(defn- broader-reaches?
  [ctx ontology-id start-uri target-uri]
  (loop [pending [start-uri] seen #{}]
    (if-let [uri (peek pending)]
      (cond
        (= uri target-uri) true
        (contains? seen uri) (recur (pop pending) seen)
        :else (let [parents (:broader (rm/get-concept-by-uri ctx ontology-id uri))]
                (recur (into (pop pending) parents) (conj seen uri))))
      false)))

;; =============================================================================
;; Static Ontology Initialization
;; =============================================================================

(defcommand :ontology create-ontology
  "Create an initially empty custom ontology."
  {:authorized? tenant-scoped?}
  [{{:keys [name scope description base-uri] command-id :command/id} :command
    :as ctx}]
  (if-let [existing (and command-id (rm/get-ontology ctx command-id))]
    {:command-result/events []
     :command-result/data {:ontology-id (:ontology-id existing)}}
    (if-not (nonblank? name)
    (anomaly ::anom/incorrect "Ontology name must be nonblank")
    (let [ontology-id (or command-id (generate-uuid))
          now (now-str)]
      {:command-result/events
       [(->event
         {:type :ontology/ontology-created
          :tags #{[:ontology ontology-id]}
          :body (cond-> {:ontology-id ontology-id
                         :name name
                         :scope scope
                         :created-at now}
                  description (assoc :description description)
                  base-uri (assoc :base-uri base-uri))})]
       :command-result/data {:ontology-id ontology-id}}))))

(defcommand :ontology initialize-static-ontology
  "Initialize the static ontology by emitting concept-created events.
   Optional :scope to only initialize specific ontology layer."
  [{{:keys [scope]} :command
    :keys [event-store]}]
  (let [ontology-id (generate-uuid)
        concepts (if scope
                   (static/get-concepts-by-scope scope)
                   (static/get-all-static-concepts))
        relationships (static/get-all-static-relationships)
        now (now-str)

        ;; Create ontology lifecycle event
        ontology-event (->event
                        {:type :ontology/ontology-created
                         :tags #{[:ontology ontology-id]}
                         :body {:ontology-id ontology-id
                                :name (case scope
                                        :failure "Failure Ontology"
                                        :success "Success Ontology"
                                        :problem "Problem Domain Ontology"
                                        "ObneyAI Workshop Ontology")
                                :scope (or scope :all)
                                :description "Three-layer ontology system: Failure, Success, Problem Domain"
                                :base-uri "http://obney.ai/workshop/ontology/"
                                :created-at now}})

        ;; Create concept events
        concept-events (mapv (fn [concept]
                               (let [concept-id (generate-uuid)]
                                 (->event
                                  {:type :ontology/concept-created
                                   :tags #{[:ontology ontology-id]
                                           [:concept concept-id]}  ;; Only UUID-based tags allowed
                                   :body {:ontology-id ontology-id
                                          :concept-id concept-id
                                          :uri (:uri concept)
                                          :label (:label concept)
                                          :description (:description concept)
                                          :scope (:scope concept)
                                          :broader (:broader concept)
                                          :indicators (:indicators concept)
                                          :created-at now}})))
                             concepts)

        ;; Create relationship events. S06 — supply `:ontology-id` in the
        ;; event body so the section-keyed projection routes in O(1) (it
        ;; was already on the tag for retrieval-by-tag, but the projection
        ;; reads from body).
        relationship-events (mapv (fn [rel]
                                    (->event
                                     {:type :ontology/relationship-created
                                      :tags #{[:ontology ontology-id]}
                                      :body {:relationship-id (generate-uuid)
                                             :ontology-id ontology-id
                                             :source-uri (:source rel)
                                             :target-uri (:target rel)
                                             :predicate (:predicate rel)
                                             :created-at now}}))
                                  relationships)]

    {:command-result/events (vec (concat [ontology-event]
                                         concept-events
                                         relationship-events))}))

;; =============================================================================
;; Tree Profile Commands
;; =============================================================================

(defcommand :ontology record-tree-strength
  "Record that a tree demonstrates a particular success pattern.

   Domain-agnostic fields:
   - context-conditions: Map of any conditions at decision time (replaces state-conditions)
   - action-taken: Map describing the action that led to success
   - domain-type: String identifier like \"drone-control\", \"legal-review\", \"sales-outreach\"
   - expected-outcome: String describing what success looks like"
  [{{:keys [tree-id pattern-uri confidence evidence-trace-ids avg-score
            ;; Domain-agnostic fields
            context-conditions state-conditions  ;; state-conditions for backward compat
            action-taken domain-type expected-outcome]} :command
    :keys [event-store]}]
  (let [now (now-str)
        ;; Merge old and new field names for compatibility
        conditions (or context-conditions state-conditions)]
    {:command-result/events
     [(->event
       {:type :ontology/tree-strength-recorded
        :tags #{[:tree tree-id]}  ;; Only UUID-based tags allowed
        :body (cond-> {:tree-id tree-id
                       :pattern-uri pattern-uri
                       :confidence confidence
                       :evidence-trace-ids (vec evidence-trace-ids)
                       :avg-score avg-score
                       :recorded-at now}
                ;; Add domain-agnostic fields when present
                conditions (assoc :context-conditions conditions
                                  :state-conditions conditions)  ;; both for compat
                action-taken (assoc :action-taken action-taken)
                domain-type (assoc :domain-type domain-type)
                expected-outcome (assoc :expected-outcome expected-outcome))})]}))

(defcommand :ontology record-tree-weakness
  "Record that a tree exhibits a particular failure pattern.

   Domain-agnostic fields:
   - failure-context: Map of conditions when failure occurred (replaces failure-conditions)
   - attempted-action: Map describing the action that was attempted
   - domain-type: String identifier like \"drone-control\", \"legal-review\", \"sales-outreach\""
  [{{:keys [tree-id failure-uri subtype-uri frequency severity triggers evidence-trace-ids
            ;; Domain-agnostic fields
            failure-context failure-conditions  ;; failure-conditions for backward compat
            attempted-action domain-type]} :command
    :keys [event-store]}]
  (let [now (now-str)
        severity-kw (if (keyword? severity) severity (keyword severity))
        ;; Merge old and new field names for compatibility
        context (or failure-context failure-conditions)]
    {:command-result/events
     [(->event
       {:type :ontology/tree-weakness-recorded
        :tags #{[:tree tree-id]}  ;; Only UUID-based tags allowed
        :body (cond-> {:tree-id tree-id
                       :failure-uri failure-uri
                       :frequency frequency
                       :severity severity-kw
                       :triggers (vec triggers)
                       :evidence-trace-ids (vec evidence-trace-ids)
                       :recorded-at now}
                ;; Only include subtype-uri when provided (schema expects :string, not nil)
                subtype-uri (assoc :subtype-uri subtype-uri)
                ;; Add domain-agnostic fields when present
                context (assoc :failure-context context
                               :failure-conditions context)  ;; both for compat
                attempted-action (assoc :attempted-action attempted-action)
                domain-type (assoc :domain-type domain-type))})]}))

(defcommand :ontology record-problem-mapping
  "Record that a tree solves a particular problem type."
  [{{:keys [tree-id problem-uri success-rate execution-count]} :command
    :keys [event-store] :as ctx}]
  (let [now (now-str)
        ;; Check if mapping already exists
        existing-profile (rm/get-tree-profile ctx tree-id)
        existing-mapping (some #(when (= problem-uri (:problem-uri %)) %)
                               (:solves existing-profile))]
    (if existing-mapping
      ;; Update existing mapping
      {:command-result/events
       [(->event
         {:type :ontology/tree-problem-mapping-updated
          :tags #{[:tree tree-id]}  ;; Only UUID-based tags allowed
          :body {:tree-id tree-id
                 :problem-uri problem-uri
                 :success-rate success-rate
                 :execution-count execution-count
                 :updated-at now}})]}
      ;; Create new mapping
      {:command-result/events
       [(->event
         {:type :ontology/tree-problem-mapping-created
          :tags #{[:tree tree-id]}  ;; Only UUID-based tags allowed
          :body {:tree-id tree-id
                 :problem-uri problem-uri
                 :success-rate success-rate
                 :execution-count execution-count
                 :recorded-at now}})]})))

(defcommand :ontology add-domain-knowledge
  "Add domain knowledge learned from tree execution."
  [{{:keys [tree-id node-id description based-on-failure-traces impact-score]} :command
    :keys [event-store]}]
  (let [now (now-str)
        knowledge-id (generate-uuid)]
    {:command-result/events
     [(->event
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

;; =============================================================================
;; Node Learning Commands
;; =============================================================================

(defcommand :ontology record-node-pattern
  "Record a pattern learned from node execution."
  [{{:keys [node-id sheet-id node-type pattern-type effective? pattern-description
            metrics evidence-trace-ids]} :command
    :keys [event-store]}]
  (let [now (now-str)
        node-type-kw (if (keyword? node-type) node-type (keyword node-type))
        pattern-type-kw (if (keyword? pattern-type) pattern-type (keyword pattern-type))]
    {:command-result/events
     [(->event
       {:type :ontology/node-pattern-learned
        :tags #{[:node node-id]
                [:sheet sheet-id]}  ;; Only UUID-based tags allowed
        :body {:node-id node-id
               :sheet-id sheet-id
               :node-type node-type-kw
               :pattern-type pattern-type-kw
               :effective? effective?
               :pattern-description pattern-description
               :metrics metrics
               :evidence-trace-ids (vec evidence-trace-ids)
               :learned-at now}})]}))

;; =============================================================================
;; Classification Command
;; =============================================================================

(defcommand :ontology classify-evaluation
  "Classify an evaluation result and optionally auto-record tree weaknesses.

   Takes evaluation results from the evaluation component and:
   1. Classifies failures using the failure ontology
   2. Optionally records weaknesses on the tree profile

   Args:
   - trace-id: The trace that was evaluated
   - sheet-id: The sheet (tree) that was executed
   - node-id: The specific node that was evaluated
   - evaluation-result: {:score :dimensions [{:name :score :feedback}]}
   - auto-record?: If true, emit tree-weakness-recorded events"
  [{{:keys [trace-id sheet-id node-id evaluation-result auto-record?]} :command
    :keys [event-store]}]
  (let [classification (classifier/classify-evaluation evaluation-result)
        now (now-str)

        ;; If auto-record is enabled, emit weakness events for each failure
        weakness-events (when (and auto-record? (seq (:failures classification)))
                          (mapv (fn [{:keys [uri base-uri subtype-uri confidence evidence dimension]}]
                                  (->event
                                   {:type :ontology/tree-weakness-recorded
                                    :tags #{[:tree sheet-id]
                                            [:trace trace-id]}  ;; Only UUID-based tags allowed
                                    :body {:tree-id sheet-id
                                           :failure-uri base-uri
                                           :subtype-uri subtype-uri
                                           :frequency confidence  ; Use confidence as initial frequency
                                           :severity (classifier/estimate-severity
                                                      {:uri uri
                                                       :confidence confidence
                                                       :dimension-score (some #(when (= dimension (:name %))
                                                                                  (:score %))
                                                                              (:dimensions evaluation-result))})
                                           :triggers (classifier/extract-triggers [{:evidence evidence}])
                                           :evidence-trace-ids [trace-id]
                                           :recorded-at now}}))
                                (:failures classification)))]

    {:command-result/data {:classification classification
                           :auto-recorded? (boolean auto-record?)
                           :recorded-weaknesses (count (or weakness-events []))}
     :command-result/events (or weakness-events [])}))

;; =============================================================================
;; Concept Extension Commands
;; =============================================================================

(defcommand :ontology create-concept
  "Create a new concept in the ontology.

   S04 — the optional representation bundle fields (labels, comments,
   comment, see-also, is-defined-by, model-guidance, attributes) are
   ADDITIVE and forwarded verbatim. The classic :label / :description
   single-value path stays the back-compat default; the structured
   forms enrich the concept when present.

   Public authoring requires a nonblank description. The deterministic TTL
   importer marks its internal context with `:ontology/import?` so a source that
   carries no definition can remain semantically faithful instead of inventing
   one; URI and label remain mandatory on that path.

   S05 — `:attributes` values may carry the quantity+unit shape
   `{:value v :unit \"u\"}` (with optional `:datatype dt` riding
   alongside). Presence of `:unit` selects the QUDT-style serialization
   path on export.

   MERGE(sweep-6): main's guards + command-id idempotency + :provenance
   are ADOPTED; our S04/K2 additive body fields are PRESERVED. Neither
   side's behaviour is dropped — main owns the control flow, we own the
   optional enrichment."
  {:authorized? tenant-scoped?}
  [{{:keys [ontology-id uri label description scope broader indicators provenance
            ;; S04 representation bundle additions
            labels comments comment see-also is-defined-by model-guidance
            attributes minting-revision-id
            ;; K2 — the DECLARED :kind + canonical :type (both optional/additive).
            kind]
     concept-type :type
     command-name :command/name command-id :command/id} :command
    import? :ontology/import? :as ctx}]
  (let [source-extracted? (= :source-extracted (:kind provenance))
        minting-revision (when minting-revision-id
                           (rm/get-model-spec-revision ctx minting-revision-id))]
    (cond
      (and command-id (concept-by-id ctx ontology-id command-id))
      {:command-result/events []
       :command-result/data {:ontology-id ontology-id :concept-id command-id :uri uri}}

    (and command-name (not (rm/ontology-exists? ctx ontology-id)))
    (anomaly ::anom/not-found (str "Ontology not found: " ontology-id))

    (or (not-every? nonblank? [uri label])
        (and (not import?) (not (nonblank? description))))
    (anomaly ::anom/incorrect "Concept URI, label, and description must be nonblank")

    (and source-extracted? (nil? minting-revision-id))
    (anomaly ::anom/incorrect
             "A source-extracted Concept requires a Minting revision")

    (and minting-revision-id (not source-extracted?))
    (anomaly ::anom/incorrect
             "Only a source-extracted Concept may carry a Minting revision")

    (and minting-revision-id (nil? minting-revision))
    (anomaly ::anom/not-found
             (str "Model-spec revision not found: " minting-revision-id))

    (and minting-revision-id
         (not= ontology-id (:ontology-id minting-revision)))
    (anomaly ::anom/incorrect
             "The Minting revision must belong to the Concept's Ontology")

    (and minting-revision-id
         (not= (:source-reference provenance) (:source-id minting-revision)))
    (anomaly ::anom/incorrect
             "The Minting revision must belong to the Concept provenance Source")

    (rm/get-concept-by-uri ctx ontology-id uri)
    (anomaly ::anom/conflict (str "Concept URI already exists in ontology: " uri))

    (missing-broader-uri ctx ontology-id (or broader []))
    (anomaly ::anom/not-found "Every broader URI must exist in the same ontology")

      :else
      (let [concept-id (or command-id (generate-uuid))
            now (now-str)
            scope-kw (if (keyword? scope) scope (keyword scope))
            provenance (or provenance {:kind :human-authored})]
        {:command-result/events
         [(->event
           {:type :ontology/concept-created
            :tags #{[:ontology ontology-id]
                    [:concept concept-id]}  ;; Only UUID-based tags allowed
            :body (cond-> {:ontology-id ontology-id
                           :concept-id concept-id
                           :uri uri
                           :label label
                           :description description
                           :scope scope-kw
                           :broader (vec (or broader []))
                           :indicators (vec (or indicators []))
                           :provenance provenance
                           :created-at now}
                    ;; PRESERVE-OURS — only attach the S04 fields when supplied, so
                    ;; the emitted event body is unchanged for callers that do not
                    ;; use the bundle (the suite asserts nil on legacy fixtures).
                    (seq labels)        (assoc :labels (vec labels))
                    (seq comments)      (assoc :comments (vec comments))
                    comment             (assoc :comment comment)
                    (seq see-also)      (assoc :see-also (vec see-also))
                    is-defined-by       (assoc :is-defined-by is-defined-by)
                    model-guidance      (assoc :model-guidance model-guidance)
                    (seq attributes)    (assoc :attributes attributes)
                    minting-revision-id (assoc :minting-revision-id minting-revision-id)
                    ;; K2 — persist the declared kind + canonical type so the
                    ;; concept (graph + blocking index) self-describes.
                    kind                (assoc :kind kind)
                    concept-type        (assoc :type concept-type))})]
         :command-result/data {:ontology-id ontology-id
                               :concept-id concept-id
                               :uri uri}}))))


(defcommand :ontology update-concept
  "Update the mutable descriptive fields of an existing concept."
  {:authorized? tenant-scoped?}
  [{{:keys [ontology-id concept-id changes] command-id :command/id} :command
    :keys [event-store tenant-id] :as ctx}]
  (let [concept (concept-by-id ctx ontology-id concept-id)
        retried (some #(when (= command-id (:update-id %)) %)
                      (into [] (es/read event-store
                                       (cond-> {:types #{:ontology/concept-updated}}
                                         tenant-id (assoc :tenant-id tenant-id)))))
        changed (select-keys changes [:label :description :broader :indicators :attributes])]
    (cond
      retried
      {:command-result/events []
       :command-result/data {:ontology-id ontology-id
                             :concept-id concept-id
                             :uri (:uri concept)}}

      (not (rm/ontology-exists? ctx ontology-id))
      (anomaly ::anom/not-found (str "Ontology not found: " ontology-id))

      (nil? concept)
      (anomaly ::anom/not-found (str "Concept not found: " concept-id))

      (empty? changed)
      (anomaly ::anom/incorrect "At least one permitted field must change")

      (or (and (contains? changed :label) (not (nonblank? (:label changed))))
          (and (contains? changed :description) (not (nonblank? (:description changed)))))
      (anomaly ::anom/incorrect "Updated label and description must be nonblank")

      (and (:broader changed)
           (missing-broader-uri ctx ontology-id (:broader changed)))
      (anomaly ::anom/not-found "Every broader URI must exist in the same ontology")

      (and (:broader changed)
           (some #(broader-reaches? ctx ontology-id % (:uri concept))
                 (:broader changed)))
      (anomaly ::anom/incorrect "The update would create a broader-concept cycle")

      (= changed (select-keys concept (keys changed)))
      (anomaly ::anom/conflict "The requested update does not change the concept")

      :else
      (let [now (now-str)]
        {:command-result/events
         [(->event {:type :ontology/concept-updated
                    :tags #{[:ontology ontology-id] [:concept concept-id]}
                    :body {:update-id command-id
                           :ontology-id ontology-id
                           :concept-id concept-id
                           :changes changed
                           :updated-at now}})]
         :command-result/data {:ontology-id ontology-id
                               :concept-id concept-id
                               :uri (:uri concept)}}))))


;; S14 — record an ORSD spec revision for an ontology-id. Append-only,
;; mirroring the descriptions-event pattern:
;;   command (with body)
;;     → :ontology/ontology-spec-recorded event tagged [:ontology id]
;;     → ontology-specs projection holds :current + :history per id.
;; The :body schema (`ontology-spec-body`) is closed against unknown
;; top-level keys; the Grain command-processor's pre-handler Malli gate
;; rejects garbage shapes with ::anom/incorrect before this handler
;; ever runs (no defensive parsing here).
(defcommand :ontology record-ontology-spec
  "S14: record an ORSD spec revision for the given ontology-id. The
   spec is the ontology's requirements contract — purpose, scope,
   intended-uses, competency-questions, natural-language-statements,
   non-functional. All fields are optional (a spec can start as just
   CQs and grow); unknown extra keys in `:body` are rejected by the
   command schema's closed-map. Every invocation APPENDS — the
   ontology-specs projection retains the latest body as :current and
   the full chronological revision history as :history."
  [{{:keys [ontology-id body]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/ontology-spec-recorded
      :tags #{[:ontology ontology-id]}
      :body {:ontology-id ontology-id
             :body body
             :recorded-at (now-str)}})]})

;; IK-1 — persist the accepted Model-spec for one (ontology, source) as an
;; append-only revision:
;;   command (with :source-id + :body)
;;     → :ontology/model-spec-recorded event tagged [:ontology id]
;;     → model-spec-revisions projection holds :current + :history per
;;       (ontology-id, source-id).
;; The :body schema (`model-spec-revision-body`) is closed at the top level, so
;; the Grain command-processor's pre-handler Malli gate rejects a garbage shape
;; with ::anom/incorrect before this handler ever runs (no defensive parsing
;; here). The body is persisted AS AUTHORED — this is a side-channel that
;; CHANGES NO DECISION; it records what the Model already chose.
(defcommand :ontology record-model-spec
  "IK-1: record the accepted Model-spec for `source-id` under `ontology-id` as
   an append-only revision. The body carries what the Model decided — the entity
   types with their `:kind` and Identity keying scheme (for an observation the
   keying IS the Declared grain-tuple), the scope filter, the edges and the
   cross-source linking keys — persisted VERBATIM. Every invocation APPENDS: the
   model-spec-revisions projection retains the latest revision as :current and
   the full chronological history as :history.

   `:entity-types` is defensively bounded to `schemas/max-persisted-entity-types`
   ENTRIES (the prototype measured bytes as a non-risk, so the bound is on entry
   COUNT, not size); when the bound fires, `:entity-types-truncated` records how
   many entries were DROPPED — an honest surface, never a silent drop."
  [{{:keys [ontology-id source-id body]
     recording-id :command/id} :command}]
  (let [entity-types (vec (:entity-types body))
        truncated (max 0 (- (count entity-types) schemas/max-persisted-entity-types))
        body* (if (pos? truncated)
                (assoc body :entity-types
                       (vec (take schemas/max-persisted-entity-types entity-types)))
                body)]
    {:command-result/events
     [(->event
       {:type :ontology/model-spec-recorded
        :tags #{[:ontology ontology-id]
                [:model-spec-recording recording-id]}
        :body (cond-> {:ontology-id ontology-id
                       :source-id source-id
                       :body body*
                       :recorded-at (now-str)}
                (pos? truncated) (assoc :entity-types-truncated truncated))})]}))

;; REF-1 — record ONE source refusal as an append-only fact:
;;   command (:source-id + :reason + :evidence + :reask-count)
;;     → :ontology/source-refused event tagged [:ontology id]
;;     → source-refusals projection holds the chronological refusal log per
;;       ontology-id.
;; The `:reason` enum and the `:evidence` map are both closed schemas, so the
;; Grain command-processor's pre-handler Malli gate rejects an unknown reason or
;; a garbage evidence shape with ::anom/incorrect before this handler ever runs
;; (no defensive parsing here). Like IK-1 this is a side-channel that CHANGES NO
;; DECISION — the refusal already happened; this records why.
(defcommand :ontology record-source-refusal
  "REF-1: record that `source-id` was REFUSED under `ontology-id`, naming which
   of the four sibling reasons refused it (grain floor / keying disagreement /
   landed-keying immutable / empty extraction), the deciding evidence, and the
   number of re-asks the Model had already been given.

   ONE event type for all four reasons: a forensic reads a single refusal log
   rather than reassembling four. Append-only — every refusal is preserved in
   chronological order, so a source refused twice across passes keeps both."
  [{{:keys [ontology-id source-id reason evidence reask-count]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/source-refused
      :tags #{[:ontology ontology-id]}
      :body {:ontology-id ontology-id
             :source-id source-id
             :reason reason
             :evidence evidence
             :reask-count reask-count
             :refused-at (now-str)}})]})

;; W1b — persist the per-container SHAPE verdict W1a's exact-stats classifier
;; assigned. Pure observability: a future forensic reads the shape directly
;; from the event log instead of re-inferring it. Emits ONE
;; :ontology/container-shape-classified event tagged [:ontology ontology-id].
;; Every body field except :ontology-id is optional and only landed when
;; supplied (cond-> like record-ontology-metadata), so absent fields stay
;; absent. `:header` / `:stats` are defensively capped to `container-shape-
;; max-columns` so a pathologically wide container can't bloat the event; when
;; the cap fires, `:columns-truncated` records how many columns were DROPPED
;; (honest surface — never a silent drop).
(def ^:private container-shape-max-columns
  "Defensive per-container column cap on the persisted :header / :stats.
   The stats are already compact (two doubles per column); this bounds a
   pathologically wide container regardless."
  200)

(defcommand :ontology record-container-shape
  "W1b: record ONE container's shape verdict (shape / keep? / roles /
   bounded-sample? / row-count / header / per-column stats) as a
   :ontology/container-shape-classified event. Append-only side-channel — it
   changes no decision; W1a's classifier already made the call and this only
   persists it. `:header` and `:stats` are capped to 200 columns; a cap that
   fires is surfaced via `:columns-truncated` (the dropped-column count)."
  [{{:keys [ontology-id source-type source-path container-name
            shape keep? roles bounded-sample? row-count header stats]} :command}]
  (let [header* (vec (or header []))
        stats* (vec (or stats []))
        n-cols (max (count header*) (count stats*))
        truncated (max 0 (- n-cols container-shape-max-columns))
        capped-header (if (pos? truncated) (vec (take container-shape-max-columns header*)) header*)
        capped-stats (if (pos? truncated) (vec (take container-shape-max-columns stats*)) stats*)]
    {:command-result/events
     [(->event
       {:type :ontology/container-shape-classified
        :tags #{[:ontology ontology-id]}
        :body (cond-> {:ontology-id ontology-id
                       :recorded-at (now-str)}
                (some? source-type)     (assoc :source-type source-type)
                (some? source-path)     (assoc :source-path source-path)
                (some? container-name)  (assoc :container-name container-name)
                (some? shape)           (assoc :shape shape)
                (some? keep?)           (assoc :keep? keep?)
                (some? roles)           (assoc :roles roles)
                (some? bounded-sample?) (assoc :bounded-sample? bounded-sample?)
                (some? row-count)       (assoc :row-count row-count)
                (seq capped-header)     (assoc :header capped-header)
                (seq capped-stats)      (assoc :stats capped-stats)
                (pos? truncated)        (assoc :columns-truncated truncated))})]}))

;; S04 — Ontology-level metadata for the export header.
;; Per-ontology-id, NOT per-concept. Every annotation field is
;; OPTIONAL; only the fields the caller supplied land on the event
;; body so the projection (and downstream serializer) carry only what
;; was recorded — no defaulted-empty-string artefacts.
(defcommand :ontology record-ontology-metadata
  "S04: record (or replace) the ontology-level metadata that appears on
   the exported TTL's `owl:Ontology` header — title, version, license,
   creator. Per-ontology-id; the projection retains the latest values
   per ontology-id. Any field omitted from the command is omitted from
   the event body."
  [{{:keys [ontology-id title version license creator]} :command
    :keys [event-store]}]
  {:command-result/events
   [(->event
     {:type :ontology/ontology-metadata-recorded
      :tags #{[:ontology ontology-id]}
      :body (cond-> {:ontology-id ontology-id
                     :recorded-at (now-str)}
              title   (assoc :title title)
              version (assoc :version version)
              license (assoc :license license)
              creator (assoc :creator creator))})]})

(defcommand :ontology create-relationship
  "Create a relationship between two concepts.

   MERGE(sweep-6) — main's control flow is ADOPTED WHOLESALE: auth,
   command-id retry idempotency, endpoint/ontology existence checks,
   self-relationship + cycle rejection, duplicate detection, and the
   `supported-relationship-predicates` gate. Our S06 named-metadata body
   fields are PRESERVED as optional attachments.

   ⚠ KNOWN BREAKING DIVERGENCE — tracked as SIO-3, NOT silently accepted.
   Our docstring previously documented `:predicate` as an OPEN string
   (\"ANY OTHER predicate is stored as a :related-shaped edge\"), and the
   projection still implements exactly that. Main now gates the predicate
   against a 4-value set. MEASURED: five dispatch sites pass whitelisted
   constants, but `rlm-discovery/relationship-draft->command` passes the
   MODEL-authored `(:predicate draft)`, `deterministic-skeleton`
   :inline-relationships merges SOURCE-authored maps wholesale, and
   `ttl-ingest` emits whatever the TTL contains — all unbounded. Because
   `cp/process-command` RETURNS anomalies rather than throwing, a rejected
   predicate does not crash; the edge simply never lands. The set cannot
   be extended (it is unbounded) and the call sites cannot be trivially
   fixed (values are model-authored), so the reconciliation is a
   normalization seam at the dispatch boundary — its own slice, not an
   invention inside a merge resolution."
  {:authorized? tenant-scoped?}
  [{{:keys [ontology-id source-ontology-id target-ontology-id
            source-uri target-uri predicate metadata properties
            confidence-class evidence valid-from valid-to superseded-by]
     command-id :command/id} :command
    :keys [event-store tenant-id] public-api? :ontology/public-api? :as ctx}]
  (let [source-ontology-id (or source-ontology-id ontology-id)
        target-ontology-id (or target-ontology-id ontology-id)
        source (rm/get-concept-by-uri ctx source-ontology-id source-uri)
        target (rm/get-concept-by-uri ctx target-ontology-id target-uri)
        relationship-events (into []
                                  (es/read event-store
                                           (cond-> {:types #{:ontology/relationship-created}}
                                             tenant-id (assoc :tenant-id tenant-id))))
        retried (some #(when (= command-id (:relationship-id %)) %) relationship-events)
        explicit-endpoint-pair?
        (some #(or (and (= source-ontology-id (:source-ontology-id %))
                        (= target-ontology-id (:target-ontology-id %))
                        (= source-uri (:source-uri %))
                        (= target-uri (:target-uri %)))
                   ;; :related-shaped concept projections are symmetric, so an
                   ;; explicit reverse edge makes the fallback equally lossy.
                   (and (= source-ontology-id (:target-ontology-id %))
                        (= target-ontology-id (:source-ontology-id %))
                        (= source-uri (:target-uri %))
                        (= target-uri (:source-uri %))))
              relationship-events)
        ;; The concept projection folds every open predicate into :related, so it
        ;; cannot distinguish e.g. owl:causes from skos:related. Use that lossy
        ;; legacy/static fallback only when no explicit relationship event exists
        ;; for the endpoint pair; explicit events are compared by exact identity
        ;; below.
        projected-duplicate? (and (not explicit-endpoint-pair?)
                                  (contains? (get source
                                                  (case predicate
                                                    "skos:broader" :broader
                                                    "skos:narrower" :narrower
                                                    "skos:related" :related
                                                    "behavior:composes-into" :composes-into
                                                    :related)
                                                  #{})
                                             target-uri))
        duplicate? (some #(and (= source-ontology-id (:source-ontology-id %))
                               (= target-ontology-id (:target-ontology-id %))
                               (= source-uri (:source-uri %))
                               (= target-uri (:target-uri %))
                               (= predicate (:predicate %)))
                         relationship-events)]
    (cond
      retried
      {:command-result/events []
       :command-result/data {:relationship-id command-id
                             :source-ontology-id (:source-ontology-id retried)
                             :target-ontology-id (:target-ontology-id retried)
                             :source-uri (:source-uri retried)
                             :target-uri (:target-uri retried)
                             :predicate (:predicate retried)}}

      (and public-api? (not (rm/ontology-exists? ctx source-ontology-id)))
      (anomaly ::anom/not-found (str "Source ontology not found: " source-ontology-id))
      (and public-api? (not (rm/ontology-exists? ctx target-ontology-id)))
      (anomaly ::anom/not-found (str "Target ontology not found: " target-ontology-id))
      (and public-api? (nil? source))
      (anomaly ::anom/not-found (str "Source concept not found: " source-uri))
      (and public-api? (nil? target))
      (anomaly ::anom/not-found (str "Target concept not found: " target-uri))
      (not (nonblank? predicate)) (anomaly ::anom/incorrect "Relationship predicate must be nonblank")
      (and public-api?
           (not (contains? supported-relationship-predicates predicate)))
      (anomaly ::anom/incorrect (str "Unsupported relationship predicate: " predicate))
      (and public-api?
           (not= source-ontology-id target-ontology-id)
           (not= "behavior:composes-into" predicate))
      (anomaly ::anom/incorrect "Cross-ontology relationships require an explicitly supported predicate")
      (and (= source-ontology-id target-ontology-id) (= source-uri target-uri))
      (anomaly ::anom/incorrect "Self relationships are not supported")
      (and (= source-ontology-id target-ontology-id)
           (= predicate "skos:broader")
           (broader-reaches? ctx source-ontology-id target-uri source-uri))
      (anomaly ::anom/incorrect "The relationship would create a broader-concept cycle")
      (and (= source-ontology-id target-ontology-id)
           (= predicate "skos:narrower")
           (broader-reaches? ctx source-ontology-id source-uri target-uri))
      (anomaly ::anom/incorrect "The relationship would create a broader-concept cycle")
      (or duplicate? projected-duplicate?)
      (anomaly ::anom/conflict "Relationship already exists")
      :else
      (let [relationship-id (or command-id (generate-uuid))
            now (now-str)]
        {:command-result/events
         [(->event
           {:type :ontology/relationship-created
            :tags (cond-> #{[:relationship relationship-id]
                            [:ontology source-ontology-id]}
                    (not= source-ontology-id target-ontology-id)
                    (conj [:ontology target-ontology-id])
                    ;; PRESERVE-OURS (S06): the single-ontology tag, so
                    ;; per-ontology event queries locate relationships without
                    ;; scanning when a legacy caller supplies :ontology-id only.
                    ontology-id (conj [:ontology ontology-id]))
            :body (cond-> {:relationship-id relationship-id
                           :source-ontology-id source-ontology-id
                           :target-ontology-id target-ontology-id
                           :source-uri source-uri
                           :target-uri target-uri
                           :predicate predicate
                           :created-at now}
                    metadata         (assoc :metadata metadata)
                    ;; PRESERVE-OURS — S06 named metadata, attached only when
                    ;; supplied so bare edges stay bare (reify-on-demand).
                    ontology-id      (assoc :ontology-id ontology-id)
                    confidence-class (assoc :confidence-class confidence-class)
                    (seq evidence)   (assoc :evidence (vec evidence))
                    valid-from       (assoc :valid-from valid-from)
                    valid-to         (assoc :valid-to valid-to)
                    superseded-by    (assoc :superseded-by superseded-by)
                    (seq properties) (assoc :properties properties))})]
         :command-result/data {:relationship-id relationship-id
                               :source-ontology-id source-ontology-id
                               :target-ontology-id target-ontology-id
                               :source-uri source-uri
                               :target-uri target-uri
                               :predicate predicate}}))))


;; =============================================================================
;; Discovery Commands
;; =============================================================================

(defcommand :ontology propose-failure-subtype
  "Propose a new failure subtype discovered from analysis."
  [{{:keys [parent-uri proposed-uri label description evidence-count]} :command
    :keys [event-store]}]
  (let [discovery-id (generate-uuid)
        now (now-str)]
    {:command-result/events
     [(->event
       {:type :ontology/failure-subtype-discovered
        :tags #{[:discovery discovery-id]}  ;; Only UUID-based tags allowed
        :body {:discovery-id discovery-id
               :parent-uri parent-uri
               :proposed-uri proposed-uri
               :label label
               :description description
               :evidence-count evidence-count
               :discovered-at now
               :status :proposed}})]}))

;; =============================================================================
;; Embedding Commands (Phase 4)
;; =============================================================================

(defcommand :ontology configure-embedding-model
  "Configure an embedding model for a specific ontology scope.

   This allows different scopes (failure, success, problem) to use
   different embedding models optimized for their content."
  [{{:keys [scope model-id dimensions]} :command
    :keys [event-store]}]
  (let [ontology-id (generate-uuid)
        now (now-str)
        scope-kw (if (keyword? scope) scope (keyword scope))
        dims (or dimensions embedding/default-dimensions)]
    {:command-result/events
     [(->event
       {:type :ontology/embedding-model-configured
        :tags #{[:ontology ontology-id]}  ;; Only UUID-based tags allowed
        :body {:ontology-id ontology-id
               :scope scope-kw
               :model-id model-id
               :dimensions dims
               :configured-at now}})]}))

(defcommand :ontology embed-concept
  "Generate and store embedding for a concept.

   Args:
   - uri: The concept URI to embed
   - fields: Optional set of fields to include (:label :description :indicators :triggers)
   - embedding: OPTIONAL precomputed embedding vector — when supplied, the command
     LANDS it verbatim and SKIPS the DJL embed-text recompute (the caller already
     computed it, e.g. via a single batched pass). Kills the double-embed (2× DJL).
   - text-embedded: OPTIONAL text that produced the precomputed embedding (recorded
     verbatim on the event); defaults to the fields text when absent.
   - concept-id / ontology-id / scope: OPTIONAL concept metadata. When BOTH a
     precomputed :embedding AND :concept-id + :ontology-id are supplied, the command
     SKIPS the `get-concept-by-uri` projection entirely — the caller (which already
     holds the concept) provides identity, so landing is O(1) per concept instead of
     projecting the whole concepts read-model each call (the O(n²) embed-landing the
     inspect pass surfaced). Absent → today's lookup path (back-compat)."
  [{{:keys [uri fields embedding text-embedded concept-id ontology-id scope]} :command
    :keys [event-store] :as ctx}]
  (let [;; PERF: skip the per-concept full-projection lookup when the caller supplied
        ;; the identity metadata alongside a precomputed embedding (the single-pass
        ;; landing path). Otherwise fall back to the projection lookup (back-compat).
        have-meta? (and (seq embedding) concept-id ontology-id)
        concept (when-not have-meta?
                  (or (static/get-concept-by-uri uri)
                      (rm/get-concept-by-uri ctx uri)))
        _ (when (and (not have-meta?) (not concept))
            (throw (ex-info "Concept not found" {:uri uri
                                                 ::anom/category ::anom/not-found})))

        ;; Prepare text for embedding — the precomputed text when supplied.
        fields-set (or (when fields (set fields)) #{:label :description})
        text (or text-embedded
                 (when concept (embedding/concept->embedding-text concept fields-set)))

        ;; Generate embedding — REUSE a precomputed vector when the caller supplied
        ;; one (the single-pass path, no double-embed); else compute via DJL.
        embedding-vec (or embedding (embedding/embed-text text))
        _ (when-not (seq embedding-vec)
            (throw (ex-info "Failed to generate embedding" {:uri uri
                                                            ::anom/category ::anom/fault})))

        ;; identity from the supplied metadata (O(1) path) or the looked-up concept.
        concept-id (or concept-id (:id concept) (generate-uuid))
        final-ontology-id (or ontology-id (:ontology-id concept))
        final-scope (or scope (:scope concept))
        now (now-str)]
    {:command-result/data {:uri uri
                            :dimensions (count embedding-vec)
                            :text-embedded text}
     :command-result/events
     [(->event
       {:type :ontology/concept-embedded
        :tags #{[:concept concept-id]}  ;; Only UUID-based tags allowed
        :body {:concept-id concept-id
               :uri uri
               :ontology-id final-ontology-id
               :scope final-scope
               :text-embedded text
               :field-source (name (first fields-set))
               :embedding embedding-vec
               :model-id embedding/default-model-id
               :embedded-at now}})]}))

(defcommand :ontology embed-concepts-batch
  "Embed multiple concepts in batch.

   Args:
   - scope: Optional scope to filter concepts (:failure :success :problem)
   - uris: Optional specific URIs to embed (otherwise all in scope)
   - fields: Optional set of fields to include"
  [{{:keys [scope uris fields]} :command
    :keys [event-store] :as ctx}]
  (let [;; Get concepts to embed
        concepts (cond
                   (seq uris)
                   (keep #(or (static/get-concept-by-uri %)
                              (rm/get-concept-by-uri ctx %))
                         uris)

                   scope
                   (static/get-concepts-by-scope scope)

                   :else
                   (static/get-all-static-concepts))

        fields-set (or (when fields (set fields)) #{:label :description})
        now (now-str)

        ;; Generate events for each concept
        events (reduce
                 (fn [acc concept]
                   (let [text (embedding/concept->embedding-text concept fields-set)
                         embedding-vec (embedding/embed-text text)
                         concept-id (or (:id concept) (generate-uuid))]
                     (if embedding-vec
                       (conj acc
                             (->event
                              {:type :ontology/concept-embedded
                               :tags #{[:concept concept-id]}  ;; Only UUID-based tags allowed
                               :body {:concept-id concept-id
                                      :uri (:uri concept)
                                      :ontology-id (:ontology-id concept)
                                      :scope (:scope concept)
                                      :text-embedded text
                                      :field-source (name (first fields-set))
                                      :embedding embedding-vec
                                      :model-id embedding/default-model-id
                                      :embedded-at now}}))
                       acc)))
                 []
                 concepts)]

    {:command-result/data {:embedded-count (count events)
                            :total-concepts (count concepts)}
     :command-result/events events}))

(defcommand :ontology embed-tree-profile
  "Generate and store embedding for a tree profile summary."
  [{{:keys [tree-id]} :command
    :keys [event-store] :as ctx}]
  (let [profile (rm/get-tree-profile ctx tree-id)
        _ (when-not profile
            (throw (ex-info "Tree profile not found" {:tree-id tree-id
                                                      ::anom/category ::anom/not-found})))

        text (embedding/tree-profile->embedding-text profile)
        embedding-vec (embedding/embed-text text)
        _ (when-not embedding-vec
            (throw (ex-info "Failed to generate embedding" {:tree-id tree-id
                                                            ::anom/category ::anom/fault})))
        now (now-str)]

    {:command-result/data {:tree-id tree-id
                            :dimensions (count embedding-vec)
                            :text-embedded text}
     :command-result/events
     [(->event
       {:type :ontology/tree-profile-embedded
        :tags #{[:tree tree-id]}
        :body {:tree-id tree-id
               :text-embedded text
               :embedding embedding-vec
               :model-id embedding/default-model-id
               :embedded-at now}})]}))

(defcommand :ontology embed-evaluation-feedback
  "Generate and store embedding for evaluation feedback.

   Useful for finding similar evaluation feedback across traces."
  [{{:keys [trace-id dimension feedback failure-uri]} :command
    :keys [event-store]}]
  (let [text (embedding/evaluation-feedback->embedding-text feedback dimension)
        embedding-vec (embedding/embed-text text)
        _ (when-not embedding-vec
            (throw (ex-info "Failed to generate embedding" {:trace-id trace-id
                                                            ::anom/category ::anom/fault})))
        now (now-str)]

    {:command-result/data {:trace-id trace-id
                            :dimension dimension
                            :dimensions (count embedding-vec)}
     :command-result/events
     [(->event
       {:type :ontology/evaluation-embedded
        :tags #{[:trace trace-id]}  ;; Only UUID-based tags allowed
        :body {:trace-id trace-id
               :dimension dimension
               :feedback feedback
               :embedding embedding-vec
               :failure-uri failure-uri
               :model-id embedding/default-model-id
               :embedded-at now}})]}))

;; =============================================================================
;; Pattern Discovery Commands
;; =============================================================================

(defcommand :ontology run-pattern-discovery
  "Analyze low-scoring evaluation feedback to discover new failure subtypes.

   Reads :evaluation/trace-evaluated events for the specified sheet,
   filters to those below the score threshold, and uses an LLM to identify
   recurring failure patterns not covered by the current ontology.

   Args:
   - sheet-id: The sheet to analyze evaluations for
   - min-traces: Minimum traces required to run (default 20)
   - score-threshold: Only analyze traces below this score (default 0.6)

   Returns:
   - If insufficient traces: {:skipped true :reason ... :found N :required M}
   - Otherwise: {:discovered N :analyzed-traces M :subtypes [...]}

   Emits :ontology/failure-subtype-discovered events for each new pattern."
  [{{:keys [sheet-id min-traces score-threshold]} :command
    :keys [event-store] :as ctx}]
  (let [result (discovery/discover-patterns ctx sheet-id
                 {:min-traces (or min-traces 20)
                  :score-threshold (or score-threshold 0.6)})]

    (if (:skipped result)
      ;; Not enough traces - return data only, no events
      {:command-result/data result}

      ;; Emit events for each discovered subtype
      (let [now (now-str)
            events (mapv (fn [subtype]
                           (->event
                             {:type :ontology/failure-subtype-discovered
                              :tags #{[:discovery (generate-uuid)]
                                      [:sheet sheet-id]}
                              :body (merge subtype
                                      {:discovery-id (generate-uuid)
                                       :status :proposed
                                       :discovered-at now})}))
                         (:subtypes result))]

        {:command-result/data (dissoc result :subtypes)
         :command-result/events events}))))

;; =============================================================================
;; Rule Extraction Commands (Self-Learning)
;; =============================================================================

(defcommand :ontology extract-learned-rules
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
  (let [result (rule-extraction/extract-rules ctx tree-id
                 {:domain-type (or domain-type "unknown")
                  :domain-description (or domain-description "General task execution")
                  :min-episodes (or min-episodes 5)})]

    (if (:skipped result)
      ;; Not enough episodes - return data only, no events
      {:command-result/data result}

      ;; Emit learned-rule-extracted events for each rule
      (let [now (now-str)
            events (mapv (fn [rule]
                           (->event
                             {:type :ontology/learned-rule-extracted
                              :tags #{[:tree tree-id]}
                              :body {:rule-id (generate-uuid)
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

;; =============================================================================
;; C-2 Living Description Commands
;; =============================================================================
;; One command per granularity. Each emits the corresponding
;; *-description-updated event. Append-only — the read-model maintains
;; "current" + "history" per (granularity, target-id).
;;
;; Tag values must be UUIDs per Grain's event-store-v3 contract. For
;; non-UUID target-ids (keywords for node-types, strings for tree-
;; fingerprints) we derive a deterministic UUID via nameUUIDFromBytes
;; (same idiom used in orc-service/core/runtime.clj for deterministic
;; node IDs). The natural-form target-id is still carried inside the
;; event body so consumers retrieve it directly.

(defn- stable-uuid-from
  "Derive a deterministic UUID from a stringifiable value. Used for
   tag values where the target-id is not natively a UUID (node-type
   keyword, tree-fingerprint hash)."
  [v]
  (java.util.UUID/nameUUIDFromBytes (.getBytes (str v) "UTF-8")))

(defcommand :ontology record-node-type-description
  "Record (or update) the description for a node-type — a cross-sheet
   aggregation across every node of this :type. Emits the
   :ontology/node-type-description-updated event."
  [{{:keys [target-id body model-provenance]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/node-type-description-updated
      :tags #{[:description-target (stable-uuid-from (str "node-type:" target-id))]}
      :body {:target-type :node-type
             :target-id target-id
             :body body
             :recorded-at (now-str)
             :model-provenance model-provenance}})]})

(defcommand :ontology record-node-instance-description
  "Record (or update) the description for a specific node instance —
   keyed by [sheet-id node-id]. Emits the
   :ontology/node-instance-description-updated event."
  [{{:keys [target-id body model-provenance]} :command}]
  (let [[sheet-id node-id] target-id]
    {:command-result/events
     [(->event
       {:type :ontology/node-instance-description-updated
        :tags #{[:sheet sheet-id]
                [:node node-id]
                [:description-target (stable-uuid-from
                                       (str "node-instance:" sheet-id ":" node-id))]}
        :body {:target-type :node-instance
               :target-id target-id
               :body body
               :recorded-at (now-str)
               :model-provenance model-provenance}})]}))

(defcommand :ontology record-tree-description
  "Record (or update) the description for a tree-fingerprint —
   identifying all trees with the same canonical structure. Emits the
   :ontology/tree-description-updated event."
  [{{:keys [target-id body model-provenance]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/tree-description-updated
      :tags #{[:description-target (stable-uuid-from
                                     (str "tree-fingerprint:" target-id))]}
      :body {:target-type :tree-fingerprint
             :target-id target-id
             :body body
             :recorded-at (now-str)
             :model-provenance model-provenance}})]})

(defcommand :ontology record-tree-class-description
  "C-Loop-1: record (or update) the description for a tree-class —
   the substrate R-Inject's classifier reads via get-description.
   Distinct from :tree-fingerprint, which keys on canonical-S-expr
   SHAs of observed trees; :tree-class keys on the stable seed UUID
   (or fresh-mint root UUID) the classifier assigns. Emits the same
   :ontology/tree-description-updated event with :target-type :tree-class."
  [{{:keys [target-id body model-provenance]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/tree-description-updated
      :tags #{[:description-target (stable-uuid-from
                                     (str "tree-class:" target-id))]}
      :body {:target-type :tree-class
             :target-id target-id
             :body body
             :recorded-at (now-str)
             :model-provenance model-provenance}})]})

(defcommand :ontology record-anti-recency-rejection
  "Gap-6: record an audit event when the anti-recency validator
   REJECTED an emission because the LLM-produced body dropped a
   protected entry (high confidence + high evidence-count) from the
   prior body. Emits :ontology/anti-recency-rejection. Audit trail
   only — does not affect the description read-model."
  [{{:keys [target-type target-id bucket entry-trait prior-confidence
            prior-evidence-count reason rejected-body model-provenance]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/anti-recency-rejection
      :tags #{[:description-target (stable-uuid-from
                                     (str target-type ":" target-id))]}
      :body {:target-type target-type
             :target-id target-id
             :bucket bucket
             :entry-trait entry-trait
             :prior-confidence prior-confidence
             :prior-evidence-count prior-evidence-count
             :reason reason
             :rejected-body rejected-body
             :model-provenance model-provenance
             :detected-at (now-str)}})]})

(defcommand :ontology record-anti-recency-clamp
  "Gap-6: record an audit event when the anti-recency validator
   CLAMPED a protected entry's confidence because the LLM dropped it
   by more than max-confidence-decrease-per-cycle. Emits :ontology/
   anti-recency-clamp-applied. Audit trail only — the clamped body
   is still emitted normally via record-description."
  [{{:keys [target-type target-id bucket entry-trait prior-confidence
            llm-confidence clamped-confidence reason]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/anti-recency-clamp-applied
      :tags #{[:description-target (stable-uuid-from
                                     (str target-type ":" target-id))]}
      :body {:target-type target-type
             :target-id target-id
             :bucket bucket
             :entry-trait entry-trait
             :prior-confidence prior-confidence
             :llm-confidence llm-confidence
             :clamped-confidence clamped-confidence
             :reason reason
             :detected-at (now-str)}})]})

;; =============================================================================
;; C-2a-3a — Consolidation trigger commands
;; =============================================================================
;;
;; Two commands:
;; 1. :ontology/request-consolidation — emits :ontology/consolidation-requested.
;;    Manual REPL helper sets :on-demand? true; the threshold-tracking
;;    processor (todo_processors.clj) emits with :on-demand? false.
;; 2. :ontology/set-consolidation-threshold — event-sourced threshold config.
;;    Emits :ontology/consolidation-threshold-set. The threshold-config
;;    read-model projects this for per-target-type lookup with a default
;;    of 10 events.

(defcommand :ontology request-consolidation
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
  (let [target-uuid (stable-uuid-from
                      (str (name target-type) ":" target-id))
        threshold-driven? (not on-demand?)
        ;; Crossing-number stays constant across a window of `threshold`
        ;; source events. All concurrent handlers within the window
        ;; compute the same crossing-uuid; CAS lets only one win.
        crossing-uuid (when threshold-driven?
                        (let [total (rm/get-consolidation-total
                                      ctx target-type target-id)
                              threshold (rm/get-consolidation-threshold
                                          ctx target-type)
                              crossing-num (quot total threshold)]
                          (stable-uuid-from
                            (str (name target-type) ":" target-id
                                 ":crossing-" crossing-num))))
        event (->event
                (cond-> {:type :ontology/consolidation-requested
                         :tags (cond-> #{[:description-target target-uuid]}
                                 crossing-uuid (conj [:crossing crossing-uuid]))
                         :body {:target-type target-type
                                :target-id target-id
                                :on-demand? (boolean on-demand?)
                                :requested-at (now-str)}}))]
    (cond-> {:command-result/events [event]}
      threshold-driven?
      (assoc :command-result/cas
             {:types #{:ontology/consolidation-requested}
              :tags #{[:crossing crossing-uuid]}
              :predicate-fn (fn [existing] (empty? (into [] existing)))}))))

(defcommand :ontology set-consolidation-threshold
  "Set the consolidation threshold for a target-type. Emits
   :ontology/consolidation-threshold-set; the threshold-config read-model
   projects this for runtime threshold lookup."
  [{{:keys [target-type threshold]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/consolidation-threshold-set
      :tags #{[:description-target (stable-uuid-from
                                     (str "threshold:" (name target-type)))]}
      :body {:target-type target-type
             :threshold threshold
             :set-at (now-str)}})]})

(defcommand :ontology set-living-description-enabled
  "Gap-1: flip the system-level opt-in for the Living Description loop.
   When set to true, the writing side of the loop activates — consolidator
   handles requests, threshold processor's consolidation-requested emissions
   are honored, the per-event evaluator runtime auto-executes attached
   judges, and (future C-3) judge feedback feeds into consolidator inputs.
   Default false (consumer must opt in)."
  [{{:keys [enabled?]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/living-description-enabled-set
      :tags #{[:description-target (stable-uuid-from "living-description-enabled-config")]}
      :body {:enabled? enabled?
             :set-at (now-str)}})]})

(defcommand :ontology set-consolidation-budget
  "C-2a-3c: set the hourly consolidation budget for a target-type.
   Emits :ontology/consolidation-budget-set; the budget-config read-model
   projects this for runtime budget lookup. Default 100/hour applies
   when no override has been set."
  [{{:keys [target-type budget]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/consolidation-budget-set
      :tags #{[:description-target (stable-uuid-from
                                     (str "budget:" (name target-type)))]}
      :body {:target-type target-type
             :budget budget
             :set-at (now-str)}})]})

(defcommand :ontology set-reindex-config
  "C-2b-1: set the global ColBERT re-index config (event-count threshold
   + timer-minutes). Emits :ontology/reindex-config-set; the reindex-config
   read-model projects this for runtime lookup. Defaults (10 events, 5
   minutes) apply when no override has been set."
  [{{:keys [reindex-threshold-events reindex-timer-minutes]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/reindex-config-set
      :tags #{[:description-target (stable-uuid-from "reindex-config")]}
      :body {:reindex-threshold-events reindex-threshold-events
             :reindex-timer-minutes reindex-timer-minutes
             :set-at (now-str)}})]})

;; =============================================================================
;; C-2c-2 — Auto-classifier command
;; =============================================================================
;;
;; Dispatched by the executor's auto-classify wedge after `classify-task`
;; computes a tree-class assignment. Stamps :classified-at and emits
;; :ontology/task-classified with the full body. The [:tick tick-id] tag
;; lets the runtime cheaply query "what was this tick's classification?"
;; when constructing the run-result envelope.

(defcommand :ontology assign-task-class
  "C-2c-2 + C-2d-2: record an auto-classification decision. Takes the
   result of `ontology/classify-task` plus the (source-sheet-id,
   source-tick-id, source-node-id) provenance triple and emits
   :ontology/task-classified. Stateless beyond the event itself; the
   classification machinery (classify-task) is pure and runs upstream
   in the executor wedge.

   C-2d-2 — optional :parent-tree-id forwarded from the walk-down
   classifier when the result is a deep match or fresh-mint under a
   matched ancestor. Omitted on top-level matches and when walk-down
   is disabled."
  [{{:keys [source-sheet-id source-tick-id source-node-id
            assigned-tree-id confidence top-candidates reasoning
            was-fresh-mint? parent-tree-id rerank-failed?
            behavioral-subtrees]} :command}]
  {:command-result/events
   [(->event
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
                     :classified-at (now-str)
                     :was-fresh-mint? was-fresh-mint?}
              parent-tree-id (assoc :parent-tree-id parent-tree-id)
              ;; R01: forward reranker-failure flag when present.
              (some? rerank-failed?) (assoc :rerank-failed? rerank-failed?)
              ;; R05b: forward behavioral-subtree classification when
              ;; the wedge called classify-behaviors after classify-task.
              ;; Omit when absent so legacy events stay unchanged.
              (some? behavioral-subtrees)
              (assoc :behavioral-subtrees behavioral-subtrees))})]})

;; =============================================================================
;; R05c — Mint a new behavioral-subtree concept
;; =============================================================================
;; Closes the self-evolution loop on the agent side: the recursive RLM
;; researcher's sandbox primitive (mint-behavior! ...) (orc-service)
;; dispatches this command with :provenance :agent-minted, populating
;; :minted-by-sheet-id / :minted-by-tick-id from the sandbox context.
;; Hand-authored mints dispatch directly with :provenance :human-authored.
;;
;; The handler:
;;   - Generates a fresh UUID for the new target-id (single owner of
;;     identity; callers don't pass :target-id)
;;   - Emits TWO events: the audit-trail :ontology/behavioral-subtree-minted
;;     AND the standard :ontology/tree-description-updated so the R05a
;;     reactive processor projects the concept + composes-into edges +
;;     parent-behavior skos:broader link.
;;   - Stamps :scope :behavioral-subtree on the description body so the
;;     R05a processor's filter fires. Rejects bodies that explicitly
;;     declare a different scope to surface intent mismatch.
;;   - Stamps :minted-at ISO timestamp.

(defcommand :ontology mint-behavioral-subtree
  "R05c: mint a new behavioral-subtree concept. Returns two events:
   the provenance-tagged audit-trail event and the standard
   tree-description-updated event the R05a processor projects into the
   concept graph. :provenance is MANDATORY — never default; mixing
   agent-minted and human-authored entries breaks the audit trail for
   future C-3 review queues."
  [{{:keys [name body parent-behavior provenance
            minted-by-sheet-id minted-by-tick-id
            harvested-from-tree-class]} :command}]
  (let [body-scope (:scope body)]
    (when (and (some? body-scope) (not= body-scope :behavioral-subtree))
      (throw (ex-info
               (str "mint-behavioral-subtree rejects body with :scope " body-scope
                    "; mint affordance only routes to :behavioral-subtree.")
               {::anom/category ::anom/incorrect
                :body-scope body-scope}))))
  ;; C-Loop-2 D4: derive the target-id from (name, parent-behavior) so the
  ;; same logical mint always lands at the same identity. If the agent
  ;; accidentally calls (mint-behavior! "name" ...) twice, both calls
  ;; resolve to the same concept rather than polluting the graph with
  ;; duplicates. Audit events still emit per call — provenance trail is
  ;; preserved.
  (let [identity-bytes (.getBytes (str "mint:" name ":" parent-behavior) "UTF-8")
        target-id (java.util.UUID/nameUUIDFromBytes identity-bytes)
        minted-at (now-str)
        stamped-body (cond-> (assoc body :scope :behavioral-subtree)
                       parent-behavior (assoc :parent-behavior parent-behavior))
        ;; EL-4 (ADR 0015): the harvested path fires from a per-event
        ;; processor, so N concurrent handlers within one gate-crossing
        ;; window can all reach the mint before any prior append is visible
        ;; to their read of the guard. Enforce exactly-once-per-tree-class
        ;; via Grain CAS on a stable [:harvested-tree-class <uuid>] tag —
        ;; the first append wins; the rest get ::anom/conflict and emit
        ;; nothing. Only on the :harvested path; hand-authored + agent mints
        ;; keep their append-always semantics (their idempotency is the
        ;; stable derived target-id + latest-wins description projection).
        harvest-crossing (when harvested-from-tree-class
                           (stable-uuid-from
                             (str "harvested-tree-class:" harvested-from-tree-class)))]
    (cond->
      {:command-result/events
       [(->event
          {:type :ontology/behavioral-subtree-minted
           :tags (cond-> #{[:behavioral-subtree-minted target-id]}
                   harvest-crossing (conj [:harvested-tree-class harvest-crossing]))
           :body (cond-> {:target-id target-id
                          :name name
                          :provenance provenance
                          :minted-at minted-at}
                   parent-behavior   (assoc :parent-behavior parent-behavior)
                   minted-by-sheet-id (assoc :minted-by-sheet-id minted-by-sheet-id)
                   minted-by-tick-id  (assoc :minted-by-tick-id minted-by-tick-id)
                   harvested-from-tree-class (assoc :harvested-from-tree-class
                                                    harvested-from-tree-class))})
        (->event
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
              :predicate-fn (fn [existing] (empty? (into [] existing)))}))))

;; =============================================================================
;; Site Registry Commands (Generic Site Pattern Learning)
;; =============================================================================

(defcommand :site register-site
  "Register a new apartment listing site.

   Checks if site already exists by domain.
   If exists, returns existing site-id without emitting event.
   If new, emits site-registered event with initial trust score."
  [{{:keys [domain display-name category discovered-via
            url-pattern requires-headed known-challenges notes]} :command
    :keys [event-store] :as ctx}]
  (let [existing (rm/get-site-by-domain ctx domain)]
    (if existing
      ;; Site already registered
      {:command-result/message "Site already registered"
       :command-result/data {:site-id (:site-id existing)
                             :domain domain}}
      ;; Register new site
      (let [site-id (generate-uuid)
            now (now-str)]
        {:command-result/events
         [(->event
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

(defcommand :site update-site-trust
  "Update trust score for a site based on extraction success/failure.

   Trust score calculation:
   - Success: trust = (current * count + 1) / (count + 1)
   - Failure: trust = (current * count + 0) / (count + 1)

   This is a moving average that weighs recent results appropriately."
  [{{:keys [domain success? listings-extracted]} :command
    :keys [event-store] :as ctx}]
  (let [existing (rm/get-site-by-domain ctx domain)]
    (if-not existing
      {::anom/category ::anom/not-found
       ::anom/message (str "Site not found: " domain)}

      (let [now (now-str)
            current-trust (or (:trust-score existing) 0.5)
            current-count (or (:extraction-count existing) 0)
            ;; Calculate new trust score as moving average
            new-count (inc current-count)
            new-trust (/ (+ (* current-trust current-count)
                            (if success? 1.0 0.0))
                         new-count)]
        {:command-result/events
         [(->event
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

(defcommand :site record-site-pattern
  "Record a learned navigation/extraction pattern for a site.

   Patterns are site-specific tactics learned over time:
   - navigation: How to navigate to listings page
   - search: How to use search filters
   - extraction: Selectors and strategies for extracting listings
   - bot-bypass: Techniques for avoiding bot detection
   - pagination: How to navigate between pages"
  [{{:keys [domain pattern-type pattern-data confidence]} :command
    :keys [event-store] :as ctx}]
  (let [existing (rm/get-site-by-domain ctx domain)]
    (if-not existing
      {::anom/category ::anom/not-found
       ::anom/message (str "Site not found: " domain)}

      (let [now (now-str)
            pattern-type-kw (if (keyword? pattern-type)
                              pattern-type
                              (keyword pattern-type))]
        {:command-result/events
         [(->event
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

;; =============================================================================
;; S07 — Axiom-as-data commands
;; =============================================================================
;;
;; Four axiom families, each emitted as a distinct event type, projected
;; per-ontology-id into :ontology/axioms, exported as proper OWL.
;;
;; CRITICAL non-goal: these commands do NOT trigger inference. Asserting
;; that two classes are disjoint NEVER causes the projection to remove a
;; concept's class membership. Asserting a predicate functional NEVER
;; causes the projection to dedup existing values. Lint slices (S11) catch
;; violations AT VALIDATION TIME from the projected axiom data.

(defcommand :ontology assert-disjointness
  "Record that the given set of class URIs is mutually disjoint
   (`owl:disjointWith`). The Malli schema rejects singleton sets at the
   pre-handler gate.

   The projection treats this SYMMETRICALLY: each URI in the set maps to
   the OTHERS as its disjoint siblings. Re-asserting on the same set is
   idempotent at the projection layer (set semantics)."
  [{{:keys [ontology-id class-uris]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/disjointness-asserted
      :tags #{[:ontology ontology-id]}
      :body {:ontology-id ontology-id
             :class-uris (vec class-uris)
             :asserted-at (now-str)}})]})

(defcommand :ontology assert-property-characteristic
  "Record one or more OWL property characteristics (`owl:FunctionalProperty`,
   `owl:TransitiveProperty`, `owl:SymmetricProperty`) and/or an `owl:inverseOf`
   pairing for a predicate.

   `:characteristic` may be empty when the only declaration is an inverse-of
   pairing. The Malli schema's enum bounds the allowed flags; unknown
   values are rejected at the pre-handler gate.

   When a transitive characteristic is asserted, the predicate becomes
   followable by axiom-aware BFS (`retrieval/expand-concept-neighborhood`
   with `:transitive-only? true`) — closure mechanism unchanged; the
   marker simply lands in the predicate filter."
  [{{:keys [ontology-id predicate characteristic inverse-of]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/property-characteristic-asserted
      :tags #{[:ontology ontology-id]}
      :body (cond-> {:ontology-id ontology-id
                     :predicate predicate
                     :characteristic (vec (or characteristic []))
                     :asserted-at (now-str)}
              inverse-of (assoc :inverse-of inverse-of))})]})

(defcommand :ontology assert-sub-property
  "Record an `rdfs:subPropertyOf` relationship between two predicates.
   The sub-predicate is the more specific predicate; the super-predicate
   is the broader predicate (e.g. hasMother sub-property-of hasParent).
   Stored as a per-ontology map; lint slices consult it for property
   hierarchy reasoning IF the consumer chooses; this slice ONLY records."
  [{{:keys [ontology-id sub-predicate super-predicate]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/sub-property-asserted
      :tags #{[:ontology ontology-id]}
      :body {:ontology-id ontology-id
             :sub-predicate sub-predicate
             :super-predicate super-predicate
             :asserted-at (now-str)}})]})

(defcommand :ontology assert-sub-class
  "EB6 MINT — record an `rdfs:subClassOf` relationship between two CLASS
   URIs. The sub-class is the more specific class; the super-class is the
   broader class (e.g. Dog subClassOf Animal). Mirrors `assert-sub-property`
   exactly: stored as a per-ontology sub→super map; lint/export consult it.

   CLOSES the EB3 `:sub-class` candidate's previously-pathless silent drop:
   before this command, class subsumption could only be set on the
   concept-creation `:broader` SKOS field, which cannot be asserted over
   ALREADY-LANDED concepts at axiom time — so a `:sub-class` candidate had
   NO emission target and was dropped. This is a DATA assertion only — NO
   inference (the formality ceiling is unchanged: it never reclassifies a
   concept's class membership)."
  [{{:keys [ontology-id sub-class super-class]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/sub-class-asserted
      :tags #{[:ontology ontology-id]}
      :body {:ontology-id ontology-id
             :sub-class sub-class
             :super-class super-class
             :asserted-at (now-str)}})]})

(defcommand :ontology assert-chain-axiom
  "Record a chain definition P∘Q→R (`owl:propertyChainAxiom`).

   DEFINITIONS only — query-time synthesis arrives in a later NEXT-tail
   slice. The chain is a vector of predicates (must have at least 2
   elements per the Malli schema); the derived predicate is the rule
   head."
  [{{:keys [ontology-id chain derived-predicate]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/chain-axiom-asserted
      :tags #{[:ontology ontology-id]}
      :body {:ontology-id ontology-id
             :chain (vec chain)
             :derived-predicate derived-predicate
             :asserted-at (now-str)}})]})

;; =============================================================================
;; S03 — Alignment-section registry commands
;; =============================================================================
;;
;; Two commands record the registry: register-alignment-section adds a
;; (primary-id, alignment-id) pair, deregister-alignment-section removes
;; it. The events are tagged BOTH on the primary AND the alignment
;; ontology — the primary is the lookup key the auto-widen path
;; consults, but tagging both keeps audit queries against either side
;; cheap. Registration is cycle-tolerant (the prototype's verdict): the
;; per-pair record carries no global invariant, so a registered cycle
;; P->A1, A1->P is accepted and the single-hop widening naturally
;; dedupes via set semantics.

(defcommand :ontology register-alignment-section
  "S03: register an alignment-section relationship — primary-ontology-id
   gains alignment-ontology-id as a registered alignment. Scoped queries
   against the primary section auto-widen to include the alignment via
   the existing S02 multi-section widening mechanism (the registry
   expands the caller's :ontology-id into a wider :ontology-ids list
   that is then passed down to all three retrieval signals).

   Cycle-tolerant: registering P->A1 and A1->P is accepted. The widen
   path is single-hop and dedupes via set semantics so neither widening
   loops nor returns a surprising fanout.

   Tagging: BOTH the primary and the alignment carry the event's
   :ontology tags so audit queries scoped to either side find it."
  [{{:keys [primary-ontology-id alignment-ontology-id]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/alignment-section-registered
      :tags #{[:ontology primary-ontology-id]
              [:ontology alignment-ontology-id]}
      :body {:primary-ontology-id primary-ontology-id
             :alignment-ontology-id alignment-ontology-id
             :registered-at (now-str)}})]})

(defcommand :ontology deregister-alignment-section
  "S03: deregister an alignment-section relationship — primary-ontology-
   id NO LONGER has alignment-ontology-id as a registered alignment.

   Idempotent on the CURRENT projection view (deregistering a pair that
   was never registered just leaves :current empty), but the event IS
   emitted regardless so the audit history records the action. The
   acceptance test asserts the very-next scoped query against the
   primary does NOT surface concepts from the now-deregistered
   alignment — no read-side stale-cache leak."
  [{{:keys [primary-ontology-id alignment-ontology-id]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/alignment-section-deregistered
      :tags #{[:ontology primary-ontology-id]
              [:ontology alignment-ontology-id]}
      :body {:primary-ontology-id primary-ontology-id
             :alignment-ontology-id alignment-ontology-id
             :deregistered-at (now-str)}})]})

;; =============================================================================
;; S08 — Equivalence-event command
;; =============================================================================
;;
;; A dedicated equivalence event with a REQUIRED `:kind` discriminator —
;; `:same-as` / `:equivalent-class` / `:equivalent-property`. The kind
;; is load-bearing: owl:sameAs ≠ owl:equivalentClass ≠ owl:equivalentProperty
;; under OWL DL semantics, and conflating them (most dangerously, sameAs
;; on classes) merges property assertions across the equivalence — the
;; inheritance-merge hazard documented in the round-2 grill. The pre-
;; handler Malli enum gate rejects unknown / missing kinds with
;; ::anom/incorrect; no silent kind defaulting.
;;
;; Tagging: the event tags to the ALIGNMENT section's :ontology-id
;; (NOT either endpoint's primary section). The prototype's Path B
;; verdict drove this: tagging to a primary would corrupt the URI-keyed
;; concept projection via last-write-wins collapse when the alignment
;; mints "proxy" concepts at the same URI. Path B keeps real concepts
;; intact and surfaces the equivalence via a parallel per-section
;; :ontology/equivalences projection.

(defcommand :ontology record-equivalence
  "S08: record an equivalence assertion between two URIs in an
   alignment section, with the kind discriminator carrying the OWL
   semantics. `:kind` is REQUIRED (no default — forcing the assertion
   to be deliberate per the slice's acceptance criteria):

     :same-as             → owl:sameAs            (individuals only)
     :equivalent-class    → owl:equivalentClass   (classes only)
     :equivalent-property → owl:equivalentProperty (properties only)

   Tagging: the event tags ONLY to the ALIGNMENT section's :ontology-id.
   Primary sections' event streams stay clean — no equivalence events
   leak into either primary's stream under its [:ontology <primary-id>]
   tag. The S08 prototype's Path B verdict.

   Idempotency: re-recording the same (kind, URI-pair) is benign — the
   projection canonicalizes endpoints as a sorted-pair set so re-
   assertion is a set no-op."
  [{{:keys [ontology-id source-uri target-uri kind evidence deciding-tier]} :command}]
  (let [equivalence-id (generate-uuid)
        now (now-str)]
    {:command-result/events
     [(->event
       {:type :ontology/equivalence-recorded
        ;; Tag the event with the alignment-section's :ontology-id AND
        ;; an equivalence-id (UUID tag for direct lookup if ever needed).
        ;; NOT tagged with either endpoint's primary section — that's
        ;; the slice's load-bearing cleanliness property.
        :tags #{[:ontology ontology-id]
                [:equivalence equivalence-id]}
        ;; Slice I — carry the queryable `:deciding-tier` + the STRUCTURED
        ;; `:evidence` map (a `dedup/verdict->evidence` map, or the legacy
        ;; string-vector from an older caller) so the merge is explainable
        ;; FROM THE STORE ALONE. Both keys are additive + optional — a caller
        ;; without them (e.g. the S08 ttl_ingest path) records the same clean
        ;; body it always did.
        :body (cond-> {:equivalence-id equivalence-id
                       :ontology-id ontology-id
                       :source-uri source-uri
                       :target-uri target-uri
                       :kind kind
                       :recorded-at now}
                (some? deciding-tier) (assoc :deciding-tier deciding-tier)
                (some? evidence)      (assoc :evidence evidence))})]}))

(defcommand :ontology reconcile-window-committed
  "SL-B2 (ADR-0005): mark ONE resolve-then-commit WINDOW as durably committed —
   the resume watermark. `resolve-then-commit!` emits this AFTER a window has
   landed its concept slice + recorded its equivalences (and once more, with the
   sentinel `:window-index` == `:window-count`, after the terminal
   relationship/V18 commit). The `:run-key` deterministically identifies the
   reconcile run (the granted scope + the uri-sorted draft set), so a re-entry
   with the SAME drafts folds these events via the `reconcile-watermark`
   projection and SKIPS the already-committed windows — resume at the next
   window, never a double-commit. Idempotent: re-emitting the same
   (run-key, window-index) is a set no-op in the projection."
  [{{:keys [ontology-id run-key window-index window-count
            concept-count equivalence-count]} :command}]
  (let [now (now-str)]
    {:command-result/events
     [(->event
       {:type :ontology/reconcile-window-committed
        :tags #{[:ontology ontology-id]}
        ;; Slice I — per-window `:concept-count` (drafts landed this window) +
        ;; `:equivalence-count` (equivalences recorded this window) answer "how
        ;; big was each window" FROM THE STORE ALONE. Additive + optional so a
        ;; caller that omits them records the same watermark it always did.
        :body (cond-> {:ontology-id ontology-id
                       :run-key run-key
                       :window-index window-index
                       :window-count window-count
                       :committed-at now}
                (some? concept-count)    (assoc :concept-count concept-count)
                (some? equivalence-count) (assoc :equivalence-count equivalence-count))})]}))

;; =============================================================================
;; Slice I — phase markers (paired start/done observability)
;; =============================================================================
;;
;; A build's long-running deterministic phases (embed, late-interaction index
;; create, container profiling/shape-classification) previously emitted only
;; TERMINAL results — the pseo forensic saw a 10.5-min gap between "synthesize"
;; and "rank" with NO store trace of what was running. A PAIRED
;; `:ontology/phase-marker` (`:state :started` then `:state :completed`, each
;; timestamped) makes the phase boundaries — and their wall-clock cost —
;; readable FROM THE STORE ALONE. Pure observability; never a decision input.

(defcommand :ontology record-phase-marker
  "Slice I: record a phase-boundary marker (`:started` / `:completed`) for a
   long-running build phase, tagged to the ontology, so a forensic can bound
   each phase's wall-clock cost from the event stream. `:phase` is the phase
   keyword (e.g. `:embed` / `:index` / `:container-profiling`); `:state` is
   `:started` or `:completed`; `:label` is a human string."
  [{{:keys [ontology-id phase state label]} :command}]
  (let [now (now-str)]
    {:command-result/events
     [(->event
       {:type :ontology/phase-marker
        :tags #{[:ontology ontology-id]}
        :body (cond-> {:ontology-id ontology-id
                       :phase phase
                       :state state
                       :at now}
                (some? label) (assoc :label label))})]}))

(defn record-phase-marker!
  "BEST-EFFORT emit of a `:ontology/phase-marker` (Slice I). Degrades silently —
   a marker is pure observability and must NEVER fail the phase it wraps, and it
   is skipped entirely when `ctx` carries no `:event-store` or no `ontology-id`
   (unit tests injecting fakes). Returns nil."
  [ctx ontology-id phase state label]
  (when (and ontology-id (:event-store ctx))
    (try
      (cp/process-command
       (assoc ctx :command
              {:command/name :ontology/record-phase-marker
               :command/id (generate-uuid)
               :command/timestamp (time/now)
               :ontology-id ontology-id
               :phase phase
               :state state
               :label label}))
      (catch Throwable _ nil)))
  nil)

;; =============================================================================
;; S12 — Dedup-cascade command
;; =============================================================================
;;
;; Runs the tiered cheapest-first cascade for a candidate pair and emits the
;; events the verdict requires:
;;
;;   :verdict :merge              → :ontology/equivalence-recorded
;;                                  (+ :ontology/concept-pair-co-occurrence *)
;;   :verdict :distinct           → (:ontology/dedup-distinct-recorded *)
;;                                  (+ :ontology/concept-pair-co-occurrence *)
;;   :verdict :skip               → (:ontology/concept-pair-co-occurrence * ONLY)
;;   :verdict :requires-review    → (:ontology/concept-pair-co-occurrence * ONLY)
;;
;; Every verdict ALSO emits the S13 :ontology/concept-evidence-aggregated
;; events (one per side) — see below.
;;
;; ME-2 — the events marked (*) are the write-only pair LEDGERS
;; (`concept-pair-co-occurrence` + `dedup-distinct-recorded`). VERIFIED: no
;; read-model / query / reconcile / dedup consumer reads either — they are
;; aspirational incremental-dedup ledgers (~723k events in the real O*NET
;; build) of pure write-only bloat. They are now gated behind the OPT-IN
;; `:persist-pair-ledger?` command flag (default FALSE): a normal build does
;; NOT persist them; a future incremental-dedup caller opts in. The dedup
;; VERDICT (on `:command-result/data`) and the CONSUMED events (equivalence on
;; :merge, the S13 evidence events) are byte-identical in both modes.
;;
;; The T1 disjointness guard reads the S07 :ontology/axioms projection;
;; the merge case emits an equivalence event tagged to the alignment-
;; ontology-id (S08); the co-occurrence event is the C1 trail.
;;
;; LLM tier: unconditional functionality (NOT R-Inject-gated), but
;; :llm-budget knobbed. When the budget is exhausted, T9 surfaces
;; :requires-review — NEVER silently :merge, NEVER silently :skip.

(defcommand :ontology run-dedup-cascade
  "S12: run the tiered dedup cascade for a candidate URI pair.

   Emits the events the verdict requires (see ns doc). The verdict map
   itself rides on `:command-result/data` under :verdict for the caller's
   immediate inspection (the events carry the persistent record).

   When `:verdict :merge`, an `:alignment-ontology-id` MUST be supplied —
   the equivalence event tags to it. The Malli :and gate rejects the
   command up-front if the merge case is reached without one (handled
   by the handler: when merge verdict + no alignment, the handler returns
   a `::anom/incorrect` anomaly rather than silently downgrading the
   verdict)."
  [{{:keys [ontology-id alignment-ontology-id a b
            llm-budget string-merge-threshold string-ambiguity-lo lsh-jaccard-min
            a-source-ref b-source-ref
            disjointness existing-evidence
            persist-pair-ledger?]} :command
    :as ctx}]
  (let [;; DTscale-1 — project-once: when the caller (dedup-stage) threads the
        ;; per-section disjointness map (projected ONCE for the whole stage),
        ;; use it directly. Otherwise project `:ontology/axioms` here so the
        ;; command stays self-sufficient for direct callers / tests.
        disjointness (or disjointness
                         (get-in (rmp/project ctx :ontology/axioms)
                                 [ontology-id :disjointness])
                         {})
        ;; The guard's fn closes over the broader vectors on both candidates
        ;; AND the per-section disjointness map. The cascade tests this
        ;; FIRST — zero LLM calls if it fires.
        disjoint-pair-fn (fn [_a-uri _b-uri]
                           (dedup/disjoint-under-axioms?
                            disjointness
                            (:broader a [])
                            (:broader b [])))
        opts (cond-> {:a a :b b :disjoint-pair-fn disjoint-pair-fn}
               string-merge-threshold (assoc :string-merge-threshold string-merge-threshold)
               string-ambiguity-lo    (assoc :string-ambiguity-lo string-ambiguity-lo)
               lsh-jaccard-min        (assoc :lsh-jaccard-min lsh-jaccard-min)
               llm-budget             (assoc :llm-budget llm-budget
                                             :llm-counter (atom 0))
               (:llm-fn ctx)          (assoc :llm-fn (:llm-fn ctx)))
        verdict (dedup/run-cascade opts)
        now (now-str)
        a-uri (:uri a) b-uri (:uri b)
        co-occurrence-event
        (->event
         {:type :ontology/concept-pair-co-occurrence
          :tags #{[:ontology ontology-id]}
          :body {:ontology-id ontology-id
                 :source-uri a-uri
                 :target-uri b-uri
                 :context-source (:tier verdict)
                 :verdict (:verdict verdict)
                 :recorded-at now}})
        ;; --------------------------------------------------------
        ;; S13 evidence — ME-3: NO per-pair emission here.
        ;; --------------------------------------------------------
        ;; The cascade no longer emits a `concept-evidence-aggregated`
        ;; event per side (that was the 927k → ~868k write-amplification
        ;; AND — under DTscale-1's frozen snapshot — a DEGENERATE
        ;; last-wins ledger reflecting only ONE comparison per concept).
        ;; Instead it RETURNS each comparison's evidence CONTRIBUTION on
        ;; `:command-result/data`; the dedup orchestration (S17 dedup-stage
        ;; / cross-graph reconcile) folds these IN ORDER per concept (pure
        ;; `evidence/fold-contributions`, in memory — no re-projection) and
        ;; emits ONE accumulated `record-concept-evidence` per concept at
        ;; the end. Byte-identity of the fold vs the per-pair running
        ;; projection is proven in `evidence-fold-equivalence-test`.
        ;;
        ;; `existing-evidence` is no longer consulted for emission; it stays
        ;; as an accepted (now-vestigial) command input so existing callers
        ;; threading it do not break. Fold-time `:existing` is the stage's
        ;; running per-concept aggregate seeded from the pre-stage snapshot.
        evidence-contribution
        {:a-uri        a-uri
         :b-uri        b-uri
         :a-source-ref a-source-ref
         :b-source-ref b-source-ref
         :verdict      verdict
         :alignment-id (when (= :merge (:verdict verdict))
                         alignment-ontology-id)}
        result-data {:verdict verdict
                     :evidence-contribution evidence-contribution}]
    (case (:verdict verdict)
      :merge
      (if-not alignment-ontology-id
        ;; Merge requires an alignment section. No silent downgrade — refuse.
        ;; Evidence aggregation is also DEFERRED here: emitting evidence
        ;; events alongside an anomaly would commit half-state. The
        ;; caller fixes the input and retries.
        {::anom/category ::anom/incorrect
         ::anom/message "run-dedup-cascade: :merge verdict requires :alignment-ontology-id"
         :command-result/data {:verdict verdict}}
        (let [equivalence-id (generate-uuid)
              ;; Slice I — the STRUCTURED evidence map (uniform with the reconcile
              ;; path) + the top-level queryable :deciding-tier, so EVERY
              ;; :ontology/equivalence-recorded event explains WHY it merged FROM
              ;; THE STORE ALONE. Additive observability — the verdict is UNCHANGED.
              evidence (dedup/verdict->evidence
                        verdict
                        {:source-uri a-uri
                         :target-uri b-uri
                         :source-label (:label a)
                         :target-label (:label b)})]
          {:command-result/data result-data
           :command-result/events
           ;; The equivalence event is CONSUMED (S08/reconcile) — always emitted.
           ;; The co-occurrence LEDGER is write-only — ME-2 gates it behind the
           ;; opt-in flag (order preserved when opted in). ME-3 — evidence rides
           ;; on :command-result/data (folded once-per-concept downstream), NOT
           ;; as a per-pair event here.
           (-> [(->event
                 {:type :ontology/equivalence-recorded
                  :tags #{[:ontology alignment-ontology-id]
                          [:equivalence equivalence-id]}
                  :body {:equivalence-id equivalence-id
                         :ontology-id alignment-ontology-id
                         :source-uri a-uri
                         :target-uri b-uri
                         :kind (:kind verdict)
                         :deciding-tier (:tier verdict)
                         :evidence evidence
                         :recorded-at now}})]
               (cond-> persist-pair-ledger? (conj co-occurrence-event)))}))

      :distinct
      {:command-result/data result-data
       :command-result/events
       ;; ME-2 — both the dedup-distinct LEDGER and the co-occurrence LEDGER are
       ;; write-only (no reader). Emitted ONLY when opted in; order preserved.
       ;; ME-3 — evidence rides on :command-result/data (folded once-per-concept
       ;; downstream), NOT as a per-pair event here.
       (-> []
           (cond-> persist-pair-ledger?
             (conj (->event
                    {:type :ontology/dedup-distinct-recorded
                     :tags #{[:ontology ontology-id]}
                     :body (cond-> {:ontology-id ontology-id
                                    :source-uri a-uri
                                    :target-uri b-uri
                                    :tier (:tier verdict)
                                    :reason (:reason verdict)
                                    :recorded-at now}
                             (:detail verdict) (assoc :evidence (:detail verdict)))})
                   co-occurrence-event)))}

      ;; :skip and :requires-review — every cascade run STILL counts as evidence
      ;; (even an undecided one tells us something about the concept's
      ;; neighborhood); its contribution rides on :command-result/data. Neither
      ;; carries an equivalence event (no merge claim) nor a dedup-distinct event
      ;; (the cascade declined to decide). The co-occurrence LEDGER (write-only)
      ;; rides ONLY when opted in (ME-2).
      (:skip :requires-review)
      {:command-result/data result-data
       :command-result/events
       (-> []
           (cond-> persist-pair-ledger? (conj co-occurrence-event)))})))

;; =============================================================================
;; S13 — Concept contradiction recording
;; =============================================================================
;;
;; The builder calls this when it detects a field-value conflict between
;; an EXISTING concept's stored attribute and an INCOMING value from a
;; new source. The slice's load-bearing rule: the existing value is
;; NEVER silently overwritten — a contradiction marker is recorded and
;; queryable through the review surface. The decision to merge / refine
;; / refuse the conflict is the LATER Tier-2 LLM step's job; Tier-1's
;; job is to MAKE THE CONFLICT VISIBLE.
;;
;; This command emits ONLY the contradiction marker event. It does NOT
;; emit :ontology/concept-updated — silent overwrite is the adversarial
;; failure mode the slice test guards against.

(defcommand :ontology record-concept-contradiction
  "S13: record a field-value conflict between an EXISTING and an
   INCOMING source. The contradiction is MARKED and queryable; the
   stored field value is NEVER silently replaced. Tier-2 LLM
   consolidation (a separate slice) will eventually choose how to
   resolve them.

   Inputs:
   - :ontology-id     — the section the concept lives in
   - :concept-uri     — the concept whose field conflicts
   - :field           — :label / :description / etc.
   - :existing-value  — the value currently stored
   - :incoming-value  — the conflicting value from the new source
   - :existing-source — string ref identifying the existing value's source
   - :incoming-source — string ref identifying the incoming value's source"
  [{{:keys [ontology-id concept-uri field
            existing-value incoming-value
            existing-source incoming-source]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/concept-contradiction-recorded
      :tags #{[:ontology ontology-id]}
      :body {:ontology-id     ontology-id
             :concept-uri     concept-uri
             :field           field
             :existing-value  existing-value
             :incoming-value  incoming-value
             :existing-source existing-source
             :incoming-source incoming-source
             :recorded-at     (now-str)}})]})

;; =============================================================================
;; ME-3 — Record the ACCUMULATED per-concept evidence (once per concept)
;; =============================================================================
;;
;; Replaces `run-dedup-cascade`'s per-pair `concept-evidence-aggregated`
;; emission. The dedup orchestration folds every survivor comparison a
;; concept participated in (via `evidence/fold-contributions`, IN pair-
;; processing order, in memory) into ONE final aggregate body, then issues
;; ONE of these commands per concept. The projection (`concept-evidence*`)
;; is last-wins — with exactly one event per concept, the last IS the fully
;; accumulated aggregate (fixing both the 927k write-amplification AND the
;; degenerate DTscale-1 count-1 ledger).
;;
;; The event REUSES `:ontology/concept-evidence-aggregated` so the read-model
;; + replay determinism are untouched. `:tier`/`:verdict` (per-pair scalars
;; that don't apply to a rollup) are omitted — the projection never read
;; them; the schema now makes them optional.
(defcommand :ontology record-concept-evidence
  "ME-3: emit ONE accumulated evidence event for a concept at the end of a
   dedup stage. `:aggregate` is the final per-concept body produced by
   `evidence/fold-contributions` (the same shape `aggregate-from-cascade`
   returns and `concept-evidence*` reads). Pure passthrough — the math was
   already done by the fold; this command only wraps it in an event."
  [{{:keys [ontology-id concept-uri aggregate]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/concept-evidence-aggregated
      :tags #{[:ontology ontology-id]}
      :body (cond-> {:ontology-id           ontology-id
                     :concept-uri           concept-uri
                     :tier-contributions    (:tier-contributions aggregate)
                     :sources-count         (:sources-count aggregate)
                     :dedup-decisions-count (:dedup-decisions-count aggregate)
                     :evidence-score        (:evidence-score aggregate)
                     :computed-at           (:computed-at aggregate)}
              (seq (:source-refs aggregate))
              (assoc :source-refs (vec (:source-refs aggregate)))
              (seq (:equivalence-history aggregate))
              (assoc :equivalence-history (vec (:equivalence-history aggregate))))})]})

;; =============================================================================
;; S15 — Record CQ evaluation result (per-CQ per-run)
;; =============================================================================
;;
;; The CQ runner dispatches ONE :ontology/record-cq-evaluation command
;; per CQ per evaluation run. Each command emits a single
;; :ontology/cq-evaluated event tagged by ontology-id. The
;; cq-evaluations projection accumulates the events; the graph-health
;; derivation walks the latest-run-per-CQ to compute pass-rate,
;; unknown-rate, and fail-rate.
;;
;; The :verdict field is ONE of :pass / :fail / :unknown. The :unknown
;; verdict is a FIRST-CLASS outcome (round-3 three-layer negation
;; posture) — never a fallback. The projection surfaces unknown-rate as
;; its own metric, NOT folded into fail-rate.
(defcommand :ontology record-cq-evaluation
  "S15: record a single CQ verdict from the runner against an
   ontology's stored ORSD spec. One command per CQ per run; the
   cq-evaluations projection aggregates per ontology-id and the
   graph-health derivation computes pass / unknown / fail rates."
  [{{:keys [ontology-id cq-index cq-text verdict reasoning
            evidence-uris judged-by? layer gaps]} :command}]
  {:command-result/events
   [(->event
     {:type :ontology/cq-evaluated
      :tags #{[:ontology ontology-id]}
      :body (cond-> {:ontology-id   ontology-id
                     :cq-index      cq-index
                     :cq-text       cq-text
                     :verdict       verdict
                     :reasoning     reasoning
                     :evidence-uris (vec evidence-uris)
                     :judged-by?    judged-by?
                     :layer         layer
                     :evaluated-at  (now-str)}
              (seq gaps) (assoc :gaps (vec gaps)))})]})

;; =============================================================================
;; EV-4 — Canonical Evolution run facts
;; =============================================================================

(def supported-evolution-budget-dimensions
  "Dimensions the initial canonical boundary can actually enforce. Other
   dimensions remain valid only when explicitly observational."
  #{:model-calls :cq-interventions})

(def source-input-types
  "Frozen public SourceInput variants accepted by canonical Evolution."
  #{:csv :json :sql :rdf :text})

(def canonical-evolution-stage-order
  "Narrative order used when server projections expose missing mandatory stages."
  [:survey :requirements :vocabulary :model :extraction :reconcile
   :axiom-tbox :validation :cq-evaluation :fragmentation-check :export])

(defn- valid-source-input?
  [{:keys [type path content]}]
  (and (contains? source-input-types type)
       (source-identity/admissible-path-value? path)
       (some #(and (string? %) (not (str/blank? %)))
             [path content])))

(def default-max-container-extraction-attempts
  "The admitted per-Container child-attempt ceiling when the caller omits it."
  2)

(def canonical-evolution-workflow-name
  "The fixed published workflow whose trace identity an Evolution run owns."
  "ontology-evolution/canonical@v1")

(def question-producer-policy-id
  "ontology/question-producer-catalog-policy")

(def question-producer-policy-version "1")

(defn evolution-trace-id
  "Return the deterministic canonical ORC trace identity owned by `run-id`."
  [run-id]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str canonical-evolution-workflow-name "/" run-id)
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- graph-bfs-declared? [retrieval-profile]
  (boolean
   (some #(= :graph-bfs (:signal %)) (:signals retrieval-profile))))

(defn- supported-evolution-limit? [{:keys [dimension enforcement]}]
  (or (= :observational enforcement)
      (contains? supported-evolution-budget-dimensions dimension)))

(defn- duplicate-evolution-budget-dimension?
  [budget]
  (let [dimensions (map :dimension (:limits budget))]
    (not= (count dimensions) (count (distinct dimensions)))))

(defn- unrepresentable-evolution-safety-cap?
  [budget]
  (boolean
   (some (fn [{:keys [dimension amount enforcement]}]
           (and (= :cq-interventions dimension)
                (= :enforced enforcement)
                (not (< amount Long/MAX_VALUE))))
         (:limits budget))))

(defn- enforced-evolution-budget-limit
  [run dimension]
  (some #(when (and (= dimension (:dimension %))
                    (= :enforced (:enforcement %)))
           (:amount %))
        (get-in run [:budget :limits])))

(defn- linked-child-trace?
  "True only when `trace-id` is a durable descendant of `root-trace-id` in
   this tenant's ORC tick projection. Missing ticks, cycles, and roots supplied
   as their own child all fail closed."
  [ctx trace-id root-trace-id]
  (loop [current trace-id
         seen #{}]
    (cond
      (or (nil? current) (contains? seen current)) false
      (= current root-trace-id) (not= trace-id root-trace-id)
      :else (recur (:parent-tick-id (orc/get-tick ctx current))
                   (conj seen current)))))

(defn- reservation-events
  [ctx run-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types #{:ontology/evolution-budget-reserved}
                  :tags #{[:evolution-run run-id]}})))

(defn- reservation-command-event
  [ctx command-id]
  (first
   (into []
         (es/read (:event-store ctx)
                  {:tenant-id (:tenant-id ctx)
                   :types #{:ontology/evolution-budget-reserved}
                   :tags #{[:evolution-budget-reservation command-id]}}))))

(defcommand :ontology start-evolution-run
  "Create one running Evolution record and its producer-owned pending Source
   passes. The public orchestration boundary executes and links the already-
   published ORC workflow after these facts land."
  {:authorized? tenant-scoped?}
  [{{:keys [ontology-id goal sources budget retrieval-profile mandatory-stages
            max-container-extraction-attempts]
     command-id :command/id} :command
    :as ctx}]
  (cond
    (and command-id (rm/get-evolver-run ctx command-id))
    {:command-result/events []
     :command-result/data {:run-id command-id}}

    (not (rm/ontology-exists? ctx ontology-id))
    (anomaly ::anom/not-found (str "Ontology not found: " ontology-id))

    (empty? sources)
    (anomaly ::anom/incorrect "An Evolution run requires at least one Source")

    (some #(not (valid-source-input? %)) sources)
    (anomaly ::anom/incorrect
             "Every Evolution Source input requires a supported type and nonblank path or content")

    (not= (count sources) (count (distinct sources)))
    (anomaly ::anom/incorrect "Evolution Sources must be value-unique")

    (not (graph-bfs-declared? retrieval-profile))
    (anomaly ::anom/incorrect
             "The Retrieval profile must declare graph BFS")

    (some #(not (pos? (:amount %))) (:limits budget))
    (anomaly ::anom/incorrect "Every Evolution budget limit must be positive")

    (unrepresentable-evolution-safety-cap? budget)
    (anomaly ::anom/incorrect
             "The Evolution CQ budget cannot represent its strictly larger execution safety cap")

    (duplicate-evolution-budget-dimension? budget)
    (anomaly ::anom/incorrect
             "Evolution budget dimensions must be unique; duplicate budget dimension")

    (some #(not (supported-evolution-limit? %)) (:limits budget))
    (anomaly ::anom/unsupported
             "An enforced Evolution budget dimension is unsupported")

    (not (pos-int? (or max-container-extraction-attempts
                       default-max-container-extraction-attempts)))
    (anomaly ::anom/incorrect
             "max-container-extraction-attempts must be a positive integer")

    :else
      (let [run-id (or command-id (generate-uuid))
            now (now-str)
            run-event
            (->event
             {:type :ontology/evolution-run-started
              :tags #{[:ontology ontology-id] [:evolution-run run-id]}
              :body {:run-id run-id
                     :ontology-id ontology-id
                     :goal goal
                     :sources (vec sources)
                     :lifecycle :running
                     :budget budget
                     :max-container-extraction-attempts
                     (or max-container-extraction-attempts
                         default-max-container-extraction-attempts)
                     :retrieval-profile retrieval-profile
                     :mandatory-stages (set mandatory-stages)
                     :question-producer-policy-id question-producer-policy-id
                     :question-producer-policy-version question-producer-policy-version
                     :started-at now}})
            pass-events
            (mapv (fn [source]
                    (let [pass-id (generate-uuid)]
                      (->event
                       {:type :ontology/evolution-source-pass-created
                        :tags #{[:ontology ontology-id]
                                [:evolution-run run-id]
                                [:source-pass pass-id]}
                        :body {:pass-id pass-id
                               :run-id run-id
                               :source source
                               :selected-containers []
                               :selection-recorded false
                               :outcome :pending
                               :drafts-extracted 0
                               :concepts-committed 0
                               :keying-proposals []
                               :created-at now}})))
                  sources)]
        {:command-result/events (into [run-event] pass-events)
         :command-result/data {:run-id run-id}
         :command-result/cas
         {:types #{:ontology/evolution-run-started}
          :tags #{[:evolution-run run-id]}
         :predicate-fn (fn [existing] (empty? (into [] existing)))}})))

(defcommand :ontology evaluate-evolution-exit
  "Evaluate exit readiness from one tenant-visible Evolution projection."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id]} :command :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        trace-id (:execution-trace-id run)]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Evolution run is not running")

      (nil? trace-id)
      {:command-result/data
       {:run-id run-id :reason :execution-not-linked}}

      :else
      (let [tick (orc/get-tick ctx trace-id)]
        (cond
          (nil? tick)
          (anomaly ::anom/not-found
                   (str "Evolution execution trace not found: " trace-id))

          (= :running (:status tick))
          {:command-result/data
           {:run-id run-id :reason :execution-still-running}}

          (contains? #{:completed :cancelled} (:status tick))
          (let [evaluated-at (now-str)]
            {:command-result/events
             [(->event
               {:type :ontology/evolution-exit-evaluated
                :tags #{[:evolution-run run-id] [:tick trace-id]}
                :body {:run-id (:run-id run)
                       :execution-trace-id (:execution-trace-id run)
                       :evaluated-at evaluated-at}})]
             :command-result/cas
             {:types #{:ontology/evolution-exit-evaluated}
              :tags #{[:evolution-run run-id] [:tick trace-id]}
              :predicate-fn (fn [existing]
                              (empty? (into [] existing)))}})

          :else
          (anomaly ::anom/conflict
                   "Evolution execution trace has an invalid status"))))))

(defn- question-derivation-events [ctx trace-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types #{:ontology/competency-question-derived}
                  :tags #{[:question-derivation trace-id]}})))

(defn- trace-blackboard-values [ctx trace-id keys]
  (let [blackboard (orc/get-tick-blackboard ctx trace-id)]
    (into {}
          (keep (fn [key]
                  (when (contains? blackboard key)
                    [key (get-in blackboard [key :value])]))
                keys))))

(defn- public-question-from-event [event]
  {:question-id (:question-id event)
   :run (:run-id event)
   :question (:question event)
   :verdict (:verdict event)
   :answerable-by-landed-graph (:answerable-by-landed-graph event)
   :evaluated-at (:evaluated-at event)
   :evaluations [] :producers []
   :producer-catalogs [] :producer-exclusions []
   :interventions [] :review-decisions []})

(defcommand :ontology reconcile-derived-competency-questions
  "Accept one exact successful descendant trace as immutable run-owned Questions."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id execution-trace-id]} :command :as ctx}]
  (let [existing (question-derivation-events ctx execution-trace-id)]
    (if (seq existing)
      (if (every? #(= run-id (:run-id %)) existing)
        {:command-result/events []
         :command-result/data
         {:run-id run-id
          :questions (mapv public-question-from-event existing)}}
        (anomaly ::anom/conflict
                 "Question derivation trace is owned by another Evolution run"))
      (let [run (rm/get-evolver-run ctx run-id)
            tick (orc/get-tick ctx execution-trace-id)
            derivation-values
            (trace-blackboard-values
             ctx execution-trace-id [:competency-questions :profiles])
            questions (:competency-questions derivation-values)
            profiles (:profiles derivation-values)]
        (cond
          (nil? run)
          (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

          (not (linked-child-trace? ctx execution-trace-id
                                    (:execution-trace-id run)))
          (anomaly ::anom/incorrect
                   "Question derivation trace must be a child of the Evolution run")

          (not= :completed (:status tick))
          (anomaly ::anom/incorrect "Question derivation trace is not terminal")

          (not= :success (:root-status tick))
          (anomaly ::anom/incorrect "Question derivation trace did not succeed")

          (not (and (coll? profiles) (seq profiles)))
          (anomaly ::anom/incorrect
                   "Question derivation requires at least one Source profile")

          (or (empty? questions)
              (some #(or (not (string? %)) (str/blank? %)) questions))
          (anomaly ::anom/incorrect
                   "Question derivation requires at least one nonblank Question")

          :else
          (let [derived-at (now-str)
                events
                (mapv
                 (fn [ordinal question]
                   (let [question-id
                         (stable-uuid-from
                          (str "competency-question/" run-id "/" ordinal "/" question))]
                     (->event
                      {:type :ontology/competency-question-derived
                       :tags #{[:ontology (:ontology-id run)]
                               [:evolution-run run-id]
                               [:competency-question question-id]
                               [:question-derivation execution-trace-id]
                               [:tick execution-trace-id]}
                       :body {:question-id question-id
                              :run-id run-id
                              :ontology-id (:ontology-id run)
                              :ordinal ordinal
                              :question question
                              :verdict nil
                              :answerable-by-landed-graph nil
                              :evaluated-at nil
                              :execution-trace-id execution-trace-id
                              :derived-at derived-at}})))
                 (range) questions)]
            {:command-result/events events
             :command-result/data
             {:run-id run-id
              :questions (mapv public-question-from-event events)}
             :command-result/cas
             {:types #{:ontology/competency-question-derived}
              :tags #{[:question-derivation execution-trace-id]}
              :predicate-fn (fn [prior] (empty? (into [] prior)))}}))))))

(def producer-kind-order
  {:remodel-and-extract 0 :extract-under-revision 1
   :reconcile-attributed-inputs 2 :apply-axioms 3})

(def producer-input-frontier-version "producer-input-frontier-v1")

(def producer-frontier-coordinate-types
  #{:ontology/evolution-source-pass-created
    :ontology/container-selection-recorded
    :ontology/container-extraction-attempt-recorded
    :ontology/evolution-stage-completed
    :ontology/evolution-stage-failed
    :ontology/optional-stage-degraded
    :ontology/source-refused
    :ontology/source-pass-systemic-malformation-failed
    :ontology/source-pass-reconciled
    :ontology/execution-failure-recorded
    :ontology/concept-draft-recorded
    :ontology/draft-quarantined
    :ontology/accepted-draft-contribution-recorded
    :ontology/attributed-relationship-draft-recorded
    :ontology/attributed-model-output-recorded
    :ontology/candidate-axiom-input-recorded
    :ontology/producer-input-intake-failure-recorded
    :ontology/producer-input-intake-recovery-recorded
    :ontology/evolution-run-terminal})

(def producer-frontier-initial-snapshot-types
  (into producer-frontier-coordinate-types
        (conj rm/question-evidence-events
              :sheet/tree-tick-started
              :sheet/execution-value-written
              :sheet/tree-tick-completed)))

(defn- at-or-before? [event-id cutoff-id]
  (and event-id cutoff-id (not (pos? (compare event-id cutoff-id)))))

(defn- terminal-fingerprint [events trace-id]
  (->> events
       (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                     (= trace-id (:tick-id %))))
       (sort-by :event/id)
       (mapv #(assoc (select-keys % [:event/id :root-status])
                     :status (or (:status %) :completed)))))

(defn- question-state-fingerprint
  [events run-id question-id]
  (->> events
       (filter #(and (contains?
                      #{:ontology/competency-question-intervention-completed
                        :ontology/competency-question-unanswerable-recorded
                        :ontology/competency-question-unanswerable-review-decision-recorded}
                      (:event/type %))
                     (= run-id (:run-id %))
                     (= question-id (:question-id %))))
       (sort-by :event/id)
       (mapv #(dissoc % :event/timestamp))))

(defn- question-from-events
  [events run-id question-id]
  (let [matches
        (filterv #(= question-id (:question-id %))
                 (get (reduce rm/question-evidence* {} events) run-id))]
    (when (= 1 (count matches))
      (first matches))))

(defn- exact-success-cutoff [terminal-rows]
  (when (and (= 1 (count terminal-rows))
             (= :completed (:status (first terminal-rows)))
             (= :success (:root-status (first terminal-rows))))
    (:event/id (first terminal-rows))))

(defn- exact-trace-start [events trace-id]
  (let [starts (filter #(and (= :sheet/tree-tick-started (:event/type %))
                             (= trace-id (:tick-id %)))
                       events)]
    (when (= 1 (count starts)) (first starts))))

(def ^:private settlement-seed-producers
  {:model-author
   {:source-pass-id :run-root}
   :model-acceptance
   {:source-pass-id :model-author
    :authored-execution-trace-id :model-author
    :model-spec :model-author}
   :extract
   {:source-pass-id :model-acceptance
    :container-key :run-root
    :model-spec-revision-id :model-acceptance
    :model-spec :model-acceptance}
   :question-evaluation
   {:question-text :run-root}})

(def ^:private settlement-role-names
  {:model-author "model-author-role"
   :model-acceptance "model-acceptance-role"
   :extract "extract-role"
   :question-evaluation "evaluation-role"})

(defn- topology-nodes [node]
  (tree-seq #(seq (:children %)) :children node))

(defn- published-role-sheet-ids [events run-root-tick-id]
  (when-let [root-start (exact-trace-start events run-root-tick-id)]
    (let [snapshot (:execution-snapshot root-start)
          nodes (if-let [nodes-by-id (:nodes-by-id snapshot)]
                  (vals nodes-by-id)
                  (topology-nodes (:nodes snapshot)))
          role-entries
          (into []
                (keep (fn [node]
                        (when (= :delegate (:type node))
                          (some (fn [[role role-name]]
                                  (when (= role-name (:name node))
                                    [role (:target-sheet-id node)]))
                                settlement-role-names))))
                nodes)
          role-sheet-ids (into {} role-entries)
          required-role-count (count settlement-role-names)]
      (cond
        (empty? role-entries) {}
        (and (= required-role-count (count role-entries))
             (= required-role-count (count role-sheet-ids)))
        role-sheet-ids
        :else nil))))

(defn- resolve-value-log-write
  [events-for-tick source]
  (loop [{:keys [tick-id event-id] :as source} source, seen #{}]
    (when (and tick-id event-id (not (contains? seen source)))
      (let [matches
            (filterv #(and (= tick-id (:tick-id %))
                           (contains? #{:sheet/execution-value-written
                                        :sheet/execution-value-referenced}
                                      (:event/type %))
                           (or (= event-id (:event/id %))
                               (= event-id (:value-id %))))
                     (events-for-tick tick-id))]
        (when (= 1 (count matches))
          (let [event (first matches)]
            (if (= :sheet/execution-value-referenced (:event/type event))
              (recur (:source event) (conj seen source))
              event)))))))

(defn- before-event? [event earlier-event]
  (and (:event/id event)
       (:event/id earlier-event)
       (neg? (compare (:event/id event) (:event/id earlier-event)))))

(defn- valid-seed-producer?
  [events role-sheet-ids run-root-tick-id start role key write]
  (let [write-tick-id (:tick-id write)
        expected-producer (get-in settlement-seed-producers [role key])
        expected-consumer-sheet (get role-sheet-ids role)]
    (and expected-producer
         (if (empty? role-sheet-ids)
           (and (= write-tick-id (:tick-id start))
                (= (:sheet-id start) (:sheet-id write))
                (= true (:tick-seed? write)))
           (and (= expected-consumer-sheet (:sheet-id start))
                (cond
                  (= write-tick-id (:tick-id start))
                  (and (= (:sheet-id start) (:sheet-id write))
                       (= true (:tick-seed? write)))

                  (= :run-root expected-producer)
                  (and (= run-root-tick-id write-tick-id)
                       (before-event? write start))

                  :else
                  (when-let [producer-start
                             (exact-trace-start events write-tick-id)]
                    (and (= run-root-tick-id (:parent-tick-id producer-start))
                         (= (get role-sheet-ids expected-producer)
                            (:sheet-id producer-start)
                            (:sheet-id write))
                         (before-event? write start)))))))))

(defn- declared-seeds-resolve?
  [ctx events run-root-tick-id start role]
  (let [role-sheet-ids (published-role-sheet-ids events run-root-tick-id)
        events-for-tick (memoize #(orc/value-log-read-tick-events
                                   ctx (:tenant-id ctx) %))]
    (and (some? role-sheet-ids)
         (every?
          (fn [[key _expected-producer]]
            (when-let [write (resolve-value-log-write
                              events-for-tick (get (:seed-sources start) key))]
              (and (= key (:key write))
                   (valid-seed-producer? events role-sheet-ids run-root-tick-id
                                         start role key write))))
          (get settlement-seed-producers role {})))))

(defn- trace-terminal-owner-id
  [ctx events run-root-tick-id trace-id expected-root-status role]
  (when-let [start (exact-trace-start events trace-id)]
    (let [terminals
          (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                        (= trace-id (:tick-id %))
                        (= (:sheet-id start) (:sheet-id %))
                        (or (nil? expected-root-status)
                            (= expected-root-status (:root-status %))))
                  events)]
      (and (declared-seeds-resolve? ctx events run-root-tick-id start role)
           (= 1 (count terminals))
           (:event/id (first terminals))))))

(defn- trace-provenance-bounded?
  [ctx events run-root-tick-id trace-id expected-root-status role cutoff-id]
  (at-or-before? (trace-terminal-owner-id
                  ctx events run-root-tick-id trace-id expected-root-status role)
                 cutoff-id))

(defn- run-owned-event? [run-id event]
  (and (contains? (:event/tags event) [:evolution-run run-id])
       (= run-id (or (:run-id event) (:run event)))))

(defn- frontier-coordinate
  [events run-id cutoff-id]
  (let [run-events (filter #(run-owned-event? run-id %) events)
        attempts (into {} (keep #(when (= :ontology/container-extraction-attempt-recorded
                                             (:event/type %))
                                   [(:attempt-id %) %])) events)
        drafts (into {} (keep #(when (= :ontology/concept-draft-recorded
                                          (:event/type %))
                                [(:draft-id %) %])) events)
        outputs (into {} (keep #(when (= :ontology/attributed-model-output-recorded
                                           (:event/type %))
                                 [(:model-output-id %) %])) events)
        terminals (group-by :tick-id
                            (filter #(= :sheet/tree-tick-completed (:event/type %))
                                    events))
        terminal-owner
        (fn [trace-id]
          (:event/id
           (first (filter #(= :success (:root-status %))
                          (get terminals trace-id)))))
        owner-id
        (fn [event]
          (case (:event/type event)
            :ontology/container-extraction-attempt-recorded
            (terminal-owner (:execution-trace-id event))
            :ontology/concept-draft-recorded
            (terminal-owner (:execution-trace-id
                             (get attempts (:attempt event))))
            :ontology/draft-quarantined
            (terminal-owner (:execution-trace event))
            :ontology/accepted-draft-contribution-recorded
            (terminal-owner (:execution-trace-id
                             (get attempts (:attempt (get drafts (:draft event))))))
            :ontology/attributed-relationship-draft-recorded
            (terminal-owner (:execution-trace-id event))
            :ontology/attributed-model-output-recorded
            (terminal-owner (:acceptance-execution-trace-id event))
            :ontology/candidate-axiom-input-recorded
            (terminal-owner (:acceptance-execution-trace-id
                             (get outputs (:model-output-id event))))
            :ontology/producer-input-intake-failure-recorded
            (or (terminal-owner (:execution-trace-id event)) (:event/id event))
            :ontology/producer-input-intake-recovery-recorded
            (or (terminal-owner (:recovery-execution-trace-id event)) (:event/id event))
            (:event/id event)))]
    (->> run-events
         (filter #(contains? producer-frontier-coordinate-types (:event/type %)))
         (filter #(at-or-before? (owner-id %) cutoff-id))
         (sort-by :event/id)
         vec)))

(defn- coordinate-occurrence-ids [coordinate]
  (into #{}
        (keep (fn [event]
                (case (:event/type event)
                  :ontology/accepted-draft-contribution-recorded (:contribution-id event)
                  :ontology/attributed-relationship-draft-recorded (:relationship-draft-id event)
                  :ontology/candidate-axiom-input-recorded (:candidate-axiom-input-id event)
                  nil)))
        coordinate))

(defn- tagged-id [event tag-name]
  (some #(when (= tag-name (first %)) (second %)) (:event/tags event)))

(defn- event-run-id [event]
  (or (:run-id event) (:run event) (tagged-id event :evolution-run)))

(defn- event-pass-id [event]
  (or (:pass-id event) (:pass event) (tagged-id event :source-pass)))

(defn- event-ontology-id [event]
  (or (:ontology-id event) (tagged-id event :ontology)))

(defn- same-owner? [left right]
  (and right
       (= (event-run-id left) (event-run-id right))
       (or (nil? (event-pass-id left))
           (= (event-pass-id left) (event-pass-id right)))
       (or (nil? (event-ontology-id left))
           (= (event-ontology-id left) (event-ontology-id right)))))

(defn- coordinate-ownership-valid?
  [coordinate settlement-events]
  (let [by-id
        (fn [type id-key]
          (into {} (keep #(when (= type (:event/type %))
                            [(id-key %) %])) settlement-events))
        passes (by-id :ontology/evolution-source-pass-created :pass-id)
        attempts (by-id :ontology/container-extraction-attempt-recorded :attempt-id)
        drafts (by-id :ontology/concept-draft-recorded :draft-id)
        outputs (by-id :ontology/attributed-model-output-recorded :model-output-id)
        failures (by-id :ontology/producer-input-intake-failure-recorded
                        :intake-failure-id)]
    (every?
     (fn [event]
       (case (:event/type event)
         :ontology/container-selection-recorded
         (same-owner? event (get passes (:pass-id event)))

         :ontology/container-extraction-attempt-recorded
         (same-owner? event (get passes (:pass-id event)))

         :ontology/concept-draft-recorded
         (let [attempt (get attempts (:attempt event))]
           (and (same-owner? event attempt)
                (= (:pass event) (:pass-id attempt))))

         :ontology/draft-quarantined
         (let [draft (get drafts (or (:draft-id event) (:draft event)))
               attempt (get attempts (:attempt event))]
           (and (same-owner? event draft)
                (same-owner? event attempt)
                (= (:execution-trace event) (:execution-trace-id attempt))))

         :ontology/accepted-draft-contribution-recorded
         (same-owner? event (get drafts (:draft event)))

         :ontology/attributed-relationship-draft-recorded
         (let [attempt (get attempts (:attempt-id event))]
           (and (same-owner? event attempt)
                (= (:execution-trace-id event)
                   (:execution-trace-id attempt))
                (= (:container-key event) (:container-key attempt))))

         :ontology/attributed-model-output-recorded
         (same-owner? event (get passes (:pass-id event)))

         :ontology/candidate-axiom-input-recorded
         (same-owner? event (get outputs (:model-output-id event)))

         :ontology/producer-input-intake-failure-recorded
         (same-owner? event (get passes (:pass-id event)))

         :ontology/producer-input-intake-recovery-recorded
         (let [failure (get failures (:failure-id event))]
           (and (same-owner? event failure)
                (not= (:recovery-execution-trace-id event)
                      (:execution-trace-id failure))))

         true))
     coordinate)))

(defn- coordinate-settled?
  [ctx coordinate settlement-events run-root-tick-id evaluation-trace-id cutoff-id]
  (let [failures (filter #(= :ontology/producer-input-intake-failure-recorded
                             (:event/type %)) coordinate)
        recovered (set (keep #(when (= :ontology/producer-input-intake-recovery-recorded
                                        (:event/type %))
                                (:failure-id %)) coordinate))
        recoveries (filter #(= :ontology/producer-input-intake-recovery-recorded
                                (:event/type %)) coordinate)
        passes (filter #(= :ontology/evolution-source-pass-created (:event/type %))
                       coordinate)
        selections (group-by :pass-id
                             (filter #(= :ontology/container-selection-recorded
                                          (:event/type %)) coordinate))
        outputs (group-by :pass-id
                          (filter #(= :ontology/attributed-model-output-recorded
                                       (:event/type %)) coordinate))
        attempts (filter #(= :ontology/container-extraction-attempt-recorded
                             (:event/type %)) coordinate)
        attempts-by-pass (group-by :pass-id attempts)
        extraction-complete?
        (and (seq attempts)
             (some #(and (= :ontology/evolution-stage-completed (:event/type %))
                         (= :extraction (:stage %)))
                   coordinate))
        drafts-by-attempt
        (frequencies
         (keep #(when (= :ontology/concept-draft-recorded (:event/type %))
                  (:attempt %)) coordinate))]
    (and (every? #(contains? recovered (:intake-failure-id %)) failures)
         (coordinate-ownership-valid? coordinate settlement-events)
         (trace-provenance-bounded?
          ctx settlement-events run-root-tick-id evaluation-trace-id :success
          :question-evaluation cutoff-id)
         (every? #(trace-provenance-bounded?
                   ctx settlement-events run-root-tick-id (:execution-trace-id %)
                   nil nil cutoff-id)
                 failures)
         (every? #(trace-provenance-bounded?
                   ctx settlement-events run-root-tick-id
                   (:recovery-execution-trace-id %) :success nil cutoff-id)
                 recoveries)
         (every? #(trace-provenance-bounded?
                   ctx settlement-events run-root-tick-id (:execution-trace-id %)
                   (if (= :succeeded (:outcome %)) :success :failure)
                   :extract cutoff-id)
                 attempts)
         (every? #(and (trace-provenance-bounded?
                        ctx settlement-events run-root-tick-id
                        (:authored-execution-trace-id %) :success
                        :model-author cutoff-id)
                       (trace-provenance-bounded?
                        ctx settlement-events run-root-tick-id
                        (:acceptance-execution-trace-id %) :success
                        :model-acceptance cutoff-id))
                 (mapcat val outputs))
         (every? #(or (not= :succeeded (:outcome %))
                      (= (:drafts-produced %)
                         (get drafts-by-attempt (:attempt-id %) 0)))
                 attempts)
         (every? (fn [pass]
                   (let [selected (:selected-containers
                                   (last (get selections (:pass-id pass))))
                         successful (filter #(= :succeeded (:outcome %))
                                            (get attempts-by-pass (:pass-id pass)))]
                     (and extraction-complete?
                          (seq selected)
                          (every? (fn [container-key]
                                    (some #(= container-key (:container-key %))
                                          successful))
                                  selected)
                          (= 1 (count (get outputs (:pass-id pass)))))))
                 passes))))

(defn- sha256 [value]
  (let [digest (.digest (java.security.MessageDigest/getInstance "SHA-256")
                        (.getBytes (pr-str value)
                                   java.nio.charset.StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) digest))))

(defn- parse-behavior-uuid [value]
  (try
    (cond (uuid? value) value
          (string? value) (java.util.UUID/fromString value)
          :else nil)
    (catch IllegalArgumentException _ nil)))

(defn- parse-version [value]
  (try
    (cond (integer? value) value
          (string? value) (Long/parseLong value)
          :else nil)
    (catch NumberFormatException _ nil)))

(defn- published-behavior? [ctx {:keys [behavior-id behavior-version]}]
  (let [sheet-id (parse-behavior-uuid behavior-id)
        version (parse-version behavior-version)]
    (and sheet-id version
         (some? (orc/get-sheet ctx sheet-id))
         (some? (orc/get-version ctx sheet-id version)))))

(defn- governing-revision-for-pass [ctx run pass]
  (let [current (rm/get-current-model-spec
                 ctx (:ontology-id run)
                 (source-identity/source-id (:source pass)))]
    (when current
      {:revision-id (:event-id current)
       :revision current})))

(defn- source-pass-inputs [pass]
  (into [(str "source-pass/" (:pass-id pass))]
        (map #(str "container/" (:pass-id pass) "/" %)
             (:selected-containers pass))))

(defn- extraction-inputs [pass revision-id container-name]
  [(str "source-pass/" (:pass-id pass))
   (str "container/" (:pass-id pass) "/" container-name)
   (str "model-spec-revision/" revision-id)])

(defn- root-behavior [ctx run]
  (let [tick (orc/get-tick ctx (:execution-trace-id run))
        sheet (orc/get-sheet ctx (:sheet-id tick))]
    {:behavior-id (str (:sheet-id tick))
     :behavior-version (str (:published-version sheet))}))

(defn- default-question-producer-catalog [ctx run passes frontier behavior]
  (let [remodel
        (mapv (fn [pass]
                (merge {:producer-kind :remodel-and-extract
                        :scope {:kind :source-pass :pass (:pass-id pass)
                                :container-names
                                (vec (:selected-containers pass))}
                        :input-references (source-pass-inputs pass)}
                       behavior))
              passes)
        extraction
        (into []
              (mapcat
               (fn [pass]
                 (when-let [revision-id
                            (or (:model-spec-revision-id pass)
                                (:revision-id
                                 (governing-revision-for-pass ctx run pass)))]
                   (map (fn [container-name]
                          (merge
                           {:producer-kind :extract-under-revision
                            :scope {:kind :container-set :pass (:pass-id pass)
                                    :container-names [container-name]}
                            :input-references
                            (extraction-inputs pass revision-id container-name)}
                           behavior))
                        (:selected-containers pass))))
               passes))
        refs (fn [kinds]
               (->> (:eligible-groups frontier)
                    (filter #(contains? kinds (:kind %)))
                    (mapcat :occurrence-references) vec))
        reconcile-refs (refs #{:accepted-concept :attributed-relationship})
        axiom-refs (refs #{:candidate-axiom})
        graph-candidates
        (cond-> []
          (seq reconcile-refs)
          (conj (merge behavior {:producer-kind :reconcile-attributed-inputs
                                 :scope {:kind :graph-wide :pass nil :container-names []}
                                 :input-references reconcile-refs}))
          (seq axiom-refs)
          (conj (merge behavior {:producer-kind :apply-axioms
                                 :scope {:kind :graph-wide :pass nil :container-names []}
                                 :input-references axiom-refs})))
        exclusions
        (cond-> []
          (empty? reconcile-refs)
          (conj {:producer-kind :reconcile-attributed-inputs
                 :scope {:kind :graph-wide :pass nil :container-names []}
                 :reason :no-attributed-inputs})
          (empty? axiom-refs)
          (conj {:producer-kind :apply-axioms
                 :scope {:kind :graph-wide :pass nil :container-names []}
                 :reason :no-durable-axiom-inputs}))]
    {:candidates (vec (concat remodel extraction graph-candidates))
     :exclusions exclusions}))

(defn- expected-catalog-structure [ctx run passes frontier behavior]
  (let [default (default-question-producer-catalog
                 ctx run passes frontier behavior)]
    {:candidate-coordinates
     (mapv (fn [candidate]
             [(:producer-kind candidate) (:scope candidate)
              (:input-references candidate)])
           (:candidates default))
     :exclusion-coordinates
     (mapv (fn [exclusion]
             [(:producer-kind exclusion) (:scope exclusion) (:reason exclusion)])
           (:exclusions default))}))

(defn- candidate-shape [candidate]
  [(:producer-kind candidate) (:scope candidate) (:input-references candidate)])

(defn- exclusion-shape [exclusion]
  [(:producer-kind exclusion) (:scope exclusion) (:reason exclusion)])

(defn- descriptor-keys-exact? [result]
  (and (= #{:candidates :exclusions} (set (keys result)))
       (vector? (:candidates result)) (vector? (:exclusions result))
       (every? #(= #{:producer-kind :scope :behavior-id :behavior-version
                      :input-references}
                    (set (keys %)))
               (:candidates result))
       (every? #(= #{:producer-kind :scope :reason} (set (keys %)))
               (:exclusions result))))

(defn- valid-catalog-result? [ctx run behavior passes frontier result]
  (let [{:keys [candidate-coordinates exclusion-coordinates]}
        (expected-catalog-structure ctx run passes frontier behavior)]
    (and (descriptor-keys-exact? result)
         (= candidate-coordinates (mapv candidate-shape (:candidates result)))
         (= exclusion-coordinates (mapv exclusion-shape (:exclusions result)))
         (every? #(= behavior (select-keys % [:behavior-id :behavior-version]))
                 (:candidates result))
         (every? #(published-behavior? ctx %) (:candidates result)))))

(defn- evaluation-event [ctx evaluation-id]
  (first
   (into []
         (es/read (:event-store ctx)
                  {:tenant-id (:tenant-id ctx)
                   :types #{:ontology/competency-question-evaluated}
                   :tags #{[:competency-question-evaluation evaluation-id]}}))))

(defn- evaluation-result [ctx event]
  (let [evaluation
        (some #(when (= (:evaluation-id event) (:evaluation-id %)) %)
              (:evaluations
               (rm/get-evolution-competency-question
                ctx (:run-id event) (:question-id event))))]
    {:run-id (:run-id event)
     :question-id (:question-id event)
     :evaluation-id (:evaluation-id event)
     :producer-input-frontier (:producer-input-frontier evaluation)
     :producer-catalog (:producer-catalog evaluation)}))

(defn- evaluation-output [ctx trace-id question]
  (let [values (trace-blackboard-values ctx trace-id [:cq-verdict :ontology-id])
        matching (filter #(= (:question question) (:cq-text %))
                         (:cq-verdict values))
        verdict (first matching)
        gaps (vec (:gaps verdict))]
    (when (and (= 1 (count matching))
               (contains? #{:pass :fail :unknown} (:verdict verdict))
               (= 1 (count gaps))
               (nonblank? (first gaps)))
      {:verdict (:verdict verdict)
       :evidence-gap (first gaps)
       :claimed-ontology-id (:ontology-id values)})))

(defn- catalog-event-tags
  [run-id question-id evaluation-id catalog-id command-id trace-id]
  #{[:evolution-run run-id] [:competency-question question-id]
    [:competency-question-evaluation evaluation-id]
    [:competency-question-producer-catalog catalog-id]
    [:competency-question-evaluation-command command-id]
    [:tick trace-id]})

(defn- with-semantic-recipe
  [run-id question-id evidence-gap frontier candidate]
  (let [candidate
        (assoc candidate
               :semantic-recipe-version
               rm/competency-question-producer-semantic-recipe-version)
        body
        (rm/competency-question-producer-semantic-recipe-body
         (merge candidate
                {:run run-id
                 :question question-id
                 :evidence-gap evidence-gap})
         frontier)]
    (when body
      (assoc candidate :semantic-recipe-digest
             (orc/canonical-content-hash body)))))

(defn- before-competency-question-evaluation-append-noop! [] nil)

(defcommand :ontology reconcile-competency-question-evaluation
  {:authorized? tenant-scoped?}
  "Freeze one exact evaluation and its complete Producer admission snapshot."
  [{{:keys [run-id question-id execution-trace-id] command-id :command/id}
    :command :as ctx}]
  (let [evaluation-id
        (stable-uuid-from
         (str "competency-question-evaluation/" run-id "/" question-id "/"
              execution-trace-id))
        existing (evaluation-event ctx evaluation-id)]
    (if existing
      {:command-result/events []
       :command-result/data (evaluation-result ctx existing)}
      (let [snapshot (into [] (es/read (:event-store ctx)
                                       {:tenant-id (:tenant-id ctx)
                                        :types producer-frontier-initial-snapshot-types}))
            terminal-fingerprint-a (terminal-fingerprint snapshot execution-trace-id)
            question-state-fingerprint-a
            (question-state-fingerprint snapshot run-id question-id)
            cutoff-id (exact-success-cutoff terminal-fingerprint-a)
            coordinate-a (when cutoff-id
                           (frontier-coordinate snapshot run-id cutoff-id))
            run (rm/get-evolver-run ctx run-id)
            question (rm/get-evolution-competency-question ctx run-id question-id)
            durable-question
            (question-from-events snapshot run-id question-id)
            tick (orc/get-tick ctx execution-trace-id)
            output (when question (evaluation-output ctx execution-trace-id question))]
        (cond
          (nil? run)
          (anomaly ::anom/not-found (str "Evolution run not found: " run-id))
          (nil? question)
          (anomaly ::anom/not-found (str "Competency question not found: " question-id))
          (not= :running (:lifecycle run))
          (anomaly ::anom/conflict "Only a running Evolution run can evaluate a Question")
          (= false (:answerable-by-landed-graph question))
          (anomaly ::anom/conflict "A closed Competency question cannot be evaluated")
          (not (linked-child-trace? ctx execution-trace-id
                                    (:execution-trace-id run)))
          (anomaly ::anom/incorrect
                   "Question evaluation trace must be a child of the Evolution run")
          (not= :completed (:status tick))
          (anomaly ::anom/incorrect "Question evaluation trace is not terminal")
          (not= :success (:root-status tick))
          (anomaly ::anom/incorrect "Question evaluation trace did not succeed")
          (nil? cutoff-id)
          (anomaly ::anom/conflict
                   "Question evaluation trace must have one exact successful terminal")
          (nil? output)
          (anomaly ::anom/incorrect
                   "Question evaluation trace must carry one exact verdict and Evidence gap")
          (not= (:ontology-id run) (:claimed-ontology-id output))
          (anomaly ::anom/incorrect
                   "Question evaluation evidence belongs to another Ontology")
          :else
          (let [passes (vec (rm/get-source-passes ctx run-id))
                occurrence-ids (coordinate-occurrence-ids coordinate-a)
                ledger (rm/get-bounded-producer-input-ledger
                        ctx run-id occurrence-ids)
                coordinate-b (frontier-coordinate
                              (into [] (es/read (:event-store ctx)
                                               {:tenant-id (:tenant-id ctx)
                                                :types producer-frontier-initial-snapshot-types}))
                              run-id cutoff-id)
                frontier-id
                (stable-uuid-from
                 (str "producer-input-frontier/" run-id "/" question-id "/"
                      execution-trace-id))
                frontier-body
                {:version producer-input-frontier-version
                 :run-id run-id :question-id question-id
                 :evaluation-trace-id execution-trace-id
                 :eligible-groups (:eligible-groups ledger)
                 :ineligible-occurrences (:ineligible-occurrences ledger)}
                public-frontier
                {:frontier-id frontier-id :run run-id :question question-id
                 :evaluation-trace execution-trace-id
                 :eligible-groups (:eligible-groups ledger)
                 :ineligible-occurrences (:ineligible-occurrences ledger)
                 :frontier-digest (orc/canonical-content-hash frontier-body)}
                outputs-by-pass (into {} (map (juxt :pass identity)
                                              (rm/get-attributed-model-outputs ctx run-id)))
                policy-passes
                (mapv (fn [pass]
                        {:pass-id (:pass-id pass)
                         :selected-containers (vec (:selected-containers pass))
                         :model-spec-revision-id
                         (:model-spec-revision (get outputs-by-pass (:pass-id pass)))})
                      passes)
                capability (or (:ontology/competency-question-producer-catalog-fn ctx)
                               (fn [input]
                                 (default-question-producer-catalog
                                  ctx run policy-passes public-frontier
                                  (:behavior input))))
                capability-input
                {:policy-id (:question-producer-policy-id run)
                 :policy-version (:question-producer-policy-version run)
                 :run-id run-id
                 :question {:question-id question-id
                            :question (:question question)
                            :evidence-gap (:evidence-gap output)}
                 :behavior (root-behavior ctx run)
                 :source-passes policy-passes
                 :producer-input-frontier
                 (select-keys public-frontier
                              [:frontier-id :frontier-digest :eligible-groups
                               :ineligible-occurrences])}]
            (cond
              (or (not (coordinate-settled?
                        ctx coordinate-a snapshot (:execution-trace-id run)
                        execution-trace-id cutoff-id))
                  (not= coordinate-a coordinate-b)
                  (:cognitect.anomalies/category ledger))
              (anomaly ::anom/conflict
                       "Producer-input frontier is not settled at its Causal cutoff")

              :else
              (let [catalog-result (capability capability-input)]
               (if-not (valid-catalog-result? ctx run (:behavior capability-input)
                                              policy-passes
                                              public-frontier catalog-result)
              (anomaly ::anom/incorrect
                       "Producer catalog must be the complete canonical durable v1 snapshot")
              (let [evaluated-at (now-str)
                    public-frontier (assoc public-frontier :frozen-at evaluated-at)
                    catalog-id (stable-uuid-from (str "producer-catalog/" evaluation-id))
                    canonical-input
                    capability-input
                    candidates
                    (mapv
                     #(with-semantic-recipe
                       run-id question-id (:evidence-gap output) public-frontier
                       (assoc % :input-digest
                              (sha256 [canonical-input (candidate-shape %)])))
                     (:candidates catalog-result))
                    exclusions
                    (mapv #(assoc % :input-digest
                                  (sha256 [canonical-input
                                           (exclusion-shape %)]))
                          (:exclusions catalog-result))
                    input-digest (sha256 canonical-input)
                    result-digest (sha256 {:candidates candidates
                                           :exclusions exclusions})
                    candidate-statuses
                    (mapv
                     (fn [candidate]
                       (if (rm/competency-question-has-completed-exact-semantic-recipe?
                            durable-question
                            (merge candidate
                                   {:run run-id
                                    :question question-id
                                    :evidence-gap (:evidence-gap output)})
                            public-frontier)
                         :completed
                         :available))
                     candidates)
                    common-tags (catalog-event-tags
                                 run-id question-id evaluation-id catalog-id
                                 command-id execution-trace-id)
                    evaluation
                    (->event
                     {:type :ontology/competency-question-evaluated
                      :tags (conj common-tags [:ontology (:ontology-id run)])
                      :body {:evaluation-id evaluation-id :run-id run-id
                             :ontology-id (:ontology-id run)
                             :question-id question-id
                             :verdict (:verdict output)
                             :evidence-gap (:evidence-gap output)
                             :execution-trace-id execution-trace-id
                             :evaluated-at evaluated-at}})
                    frontier
                    (->event
                     {:type :ontology/producer-input-frontier-recorded
                      :tags #{[:evolution-run run-id]
                              [:competency-question question-id]
                              [:competency-question-evaluation evaluation-id]
                              [:competency-question-evaluation-command command-id]
                              [:tick execution-trace-id]
                              [:ontology (:ontology-id run)]
                              [:producer-input-frontier frontier-id]}
                      :body {:frontier-id frontier-id :run-id run-id
                             :ontology-id (:ontology-id run)
                             :question-id question-id
                             :evaluation-trace-id execution-trace-id
                             :eligible-groups (:eligible-groups ledger)
                             :ineligible-occurrences (:ineligible-occurrences ledger)
                             :frontier-digest-version producer-input-frontier-version
                             :frontier-digest (:frontier-digest public-frontier)
                             :frozen-at evaluated-at}})
                    catalog
                    (->event
                     {:type :ontology/competency-question-producer-catalog-recorded
                      :tags (conj common-tags [:ontology (:ontology-id run)])
                      :body {:catalog-id catalog-id :run-id run-id
                             :ontology-id (:ontology-id run)
                             :question-id question-id :evaluation-id evaluation-id
                             :input-frontier-id frontier-id
                             :policy-id (:question-producer-policy-id run)
                             :policy-version (:question-producer-policy-version run)
                             :input-digest input-digest :result-digest result-digest
                             :created-at evaluated-at}})
                    producer-events
                    (mapv
                     (fn [candidate status]
                       (let [producer-id
                             (stable-uuid-from
                              (str "question-producer/" evaluation-id "/"
                                   (pr-str (candidate-shape candidate))))]
                         (->event
                          {:type :ontology/competency-question-producer-recorded
                           :tags (conj common-tags
                                       [:ontology (:ontology-id run)]
                                       [:competency-question-producer producer-id])
                           :body (merge
                                  {:producer-id producer-id :run-id run-id
                                   :ontology-id (:ontology-id run)
                                   :question-id question-id
                                   :evaluation-id evaluation-id :catalog-id catalog-id
                                   :evidence-gap (:evidence-gap output)
                                   :status status}
                                  candidate)})))
                     candidates candidate-statuses)
                    exclusion-events
                    (mapv
                     (fn [exclusion]
                       (let [exclusion-id
                             (stable-uuid-from
                              (str "question-producer-exclusion/" evaluation-id "/"
                                   (pr-str (exclusion-shape exclusion))))]
                         (->event
                          {:type :ontology/competency-question-producer-excluded
                           :tags (conj common-tags
                                       [:ontology (:ontology-id run)]
                                       [:competency-question-producer-exclusion exclusion-id])
                           :body (merge
                                  {:exclusion-id exclusion-id :run-id run-id
                                   :ontology-id (:ontology-id run)
                                   :question-id question-id
                                   :evaluation-id evaluation-id :catalog-id catalog-id}
                                  exclusion)})))
                     exclusions)]
                ((or (:ontology/before-competency-question-evaluation-append! ctx)
                     before-competency-question-evaluation-append-noop!))
                {:command-result/events
                 (into [evaluation frontier catalog]
                       (concat producer-events exclusion-events))
                 :command-result/data
                 {:run-id run-id :question-id question-id
                  :evaluation-id evaluation-id
                  :producer-input-frontier public-frontier
                  :producer-catalog
                  {:catalog-id catalog-id :run run-id :question question-id
                   :evaluation evaluation-id :input-frontier-id frontier-id
                   :policy-id (:question-producer-policy-id run)
                   :policy-version (:question-producer-policy-version run)
                   :input-digest input-digest :result-digest result-digest
                   :created-at evaluated-at :input-frontier public-frontier
                   :producers
                   (mapv (fn [event]
                           {:producer-id (:producer-id event)
                            :run run-id :question question-id
                            :evaluation evaluation-id :catalog catalog-id
                            :evidence-gap (:evidence-gap event)
                            :producer-kind (:producer-kind event)
                            :behavior-id (:behavior-id event)
                            :behavior-version (:behavior-version event)
                            :scope (:scope event)
                            :input-references (:input-references event)
                            :input-digest (:input-digest event)
                            :semantic-recipe-version
                            (:semantic-recipe-version event)
                            :semantic-recipe-digest
                            (:semantic-recipe-digest event)
                            :status (:status event)})
                         producer-events)
                   :exclusions
                   (mapv (fn [event]
                           {:exclusion-id (:exclusion-id event)
                            :run run-id :question question-id
                            :evaluation evaluation-id :catalog catalog-id
                            :producer-kind (:producer-kind event)
                            :scope (:scope event) :reason (:reason event)
                            :input-digest (:input-digest event)})
                         exclusion-events)}}
                 :command-result/cas
                 {:types (conj producer-frontier-coordinate-types
                               :sheet/tree-tick-completed
                               :ontology/competency-question-evaluated
                               :ontology/producer-input-frontier-recorded
                               :ontology/competency-question-intervention-completed
                               :ontology/competency-question-unanswerable-recorded
                               :ontology/competency-question-unanswerable-review-decision-recorded)
                  :predicate-fn
                  (fn [cas-events]
                    (let [events (into [] cas-events)]
                      (and (empty? (filter #(= evaluation-id (:evaluation-id %))
                                           events))
                           (not-any? #(and (= :ontology/producer-input-frontier-recorded
                                              (:event/type %))
                                           (= frontier-id (:frontier-id %)))
                                     events)
                           (not-any? #(and (= :ontology/evolution-run-terminal
                                               (:event/type %))
                                            (run-owned-event? run-id %))
                                     events)
                           (= coordinate-b
                              (frontier-coordinate events run-id cutoff-id))
                           (= question-state-fingerprint-a
                              (question-state-fingerprint
                               events run-id question-id))
                           (= terminal-fingerprint-a
                              (terminal-fingerprint events execution-trace-id)))))}}))))))))))

(defn- before-intervention-start-append-noop! [] nil)

(defcommand :ontology start-competency-question-intervention
  {:authorized? tenant-scoped?}
  "Freeze one available Question Producer into a reservation-bound intervention."
  [{{:keys [run-id question-id producer-id reservation-id execution-trace-id]}
    :command
    :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        question (rm/get-evolution-competency-question ctx run-id question-id)
        evaluation (peek (:evaluations question))
        producer (some #(when (= producer-id (:producer-id %)) %)
                       (get-in evaluation [:producer-catalog :producers]))
        reservation (some #(when (= reservation-id (:reservation-id %)) %)
                          (rm/get-budget-reservations ctx run-id))
        focal-tick (orc/get-tick ctx execution-trace-id)
        intervention-id
        (stable-uuid-from
         (str "question-intervention/" producer-id "/" reservation-id))
        existing-intervention
        (some #(when (= intervention-id (:intervention-id %)) %)
              (:interventions question))
        exact-replay?
        (= {:run run-id
            :question question-id
            :producer producer-id
            :reservation reservation-id
            :execution-trace execution-trace-id}
           (select-keys existing-intervention
                        [:run :question :producer :reservation
                         :execution-trace]))]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (nil? question)
      (anomaly ::anom/not-found
               (str "Evolution competency question not found: " question-id))

      exact-replay?
      {:command-result/events []
       :command-result/data {:intervention-id (:intervention-id
                                               existing-intervention)
                             :run-id run-id
                             :question-id question-id
                             :producer-id producer-id}}

      existing-intervention
      (anomaly ::anom/conflict
               "Intervention identity conflicts with existing immutable facts")

      (nil? producer)
      (anomaly ::anom/not-found
               (str "Competency-question Producer not found: " producer-id))

      (nil? evaluation)
      (anomaly ::anom/conflict
               "Producer baseline evaluation is not publicly projected")

      (nil? reservation)
      (anomaly ::anom/not-found
               (str "Evolution budget reservation not found: " reservation-id))

      (or (not= :running (:lifecycle run))
          (= false (:answerable-by-landed-graph question))
          (not= :available (:status producer))
          (not= :cq-interventions (:dimension reservation))
          (not (pos? (:amount reservation)))
          (not= execution-trace-id (:execution-trace-id reservation))
          (not= :running (:status focal-tick))
          (not= (:execution-trace-id run) (:parent-tick-id focal-tick)))
      (anomaly ::anom/conflict
               "Intervention start facts are not currently eligible")

      :else
      (do
        ((or (:ontology/before-intervention-start-append! ctx)
             before-intervention-start-append-noop!))
        (let [started-at
              (str ((or (:ontology/intervention-start-now ctx) time/now)))]
        {:command-result/events
         [(->event
           {:type :ontology/competency-question-intervention-started
            :tags #{[:ontology (:ontology-id run)]
                    [:evolution-run run-id]
                    [:competency-question question-id]
                    [:competency-question-evaluation (:evaluation-id evaluation)]
                    [:competency-question-producer producer-id]
                    [:evolution-budget-reservation reservation-id]
                    [:competency-question-intervention intervention-id]
                    [:tick execution-trace-id]}
            :body {:intervention-id intervention-id
                   :run-id run-id
                   :ontology-id (:ontology-id run)
                   :question-id question-id
                   :baseline-evaluation-id (:evaluation-id evaluation)
                   :producer-id producer-id
                   :reservation-id reservation-id
                   :evidence-gap (:evidence-gap producer)
                   :producer-kind (:producer-kind producer)
                   :behavior-id (:behavior-id producer)
                   :behavior-version (:behavior-version producer)
                   :scope (:scope producer)
                   :input-references (vec (:input-references producer))
                   :input-digest (:input-digest producer)
                   :semantic-recipe-version (:semantic-recipe-version producer)
                   :semantic-recipe-digest (:semantic-recipe-digest producer)
                   :baseline-verdict (:verdict evaluation)
                   :resulting-verdict nil
                   :new-distinct-concepts nil
                   :execution-trace-id execution-trace-id
                   :started-at started-at
                   :completed-at nil}})]
         :command-result/data {:intervention-id intervention-id
                               :run-id run-id
                               :question-id question-id
                               :producer-id producer-id}
         :command-result/cas
         {:types #{:ontology/competency-question-producer-recorded
                   :ontology/competency-question-intervention-started
                   :ontology/competency-question-evaluated
                   :ontology/competency-question-unanswerable-recorded
                   :ontology/competency-question-unanswerable-review-decision-recorded
                   :ontology/evolution-run-terminal
                   :sheet/tree-tick-started
                   :sheet/tree-tick-completed
                   :sheet/tick-cancelled}
          :predicate-fn
          (fn [existing]
            (let [events (into [] existing)
                  focal-start
                  (last
                   (filter #(and (= :sheet/tree-tick-started (:event/type %))
                                 (= execution-trace-id (:tick-id %)))
                           events))
                  latest-evaluation
                  (last
                   (filter #(and
                             (= :ontology/competency-question-evaluated
                                (:event/type %))
                             (= run-id (:run-id %))
                             (= question-id (:question-id %)))
                           events))
                  producer-fact
                  (some #(when (and
                                 (= :ontology/competency-question-producer-recorded
                                    (:event/type %))
                                 (= producer-id (:producer-id %))
                                 (= (:evaluation-id evaluation)
                                    (:evaluation-id %)))
                           %)
                        events)
                  interventions
                  (filter #(= :ontology/competency-question-intervention-started
                              (:event/type %))
                          events)]
              (and (= execution-trace-id (:tick-id focal-start))
                   (= (:execution-trace-id run) (:parent-tick-id focal-start))
                   (not-any? #(and
                               (contains? #{:sheet/tree-tick-completed
                                            :sheet/tick-cancelled}
                                          (:event/type %))
                               (= execution-trace-id (:tick-id %)))
                             events)
                   (= (:evaluation-id evaluation)
                      (:evaluation-id latest-evaluation))
                   (= producer-id (:producer-id producer-fact))
                   (not-any? #(and
                               (= :ontology/evolution-run-terminal
                                  (:event/type %))
                               (= run-id (or (:run-id %) (:run %))))
                             events)
                   (not-any?
                    #(and
                      (contains?
                       #{:ontology/competency-question-unanswerable-recorded
                         :ontology/competency-question-unanswerable-review-decision-recorded}
                       (:event/type %))
                      (= run-id (:run-id %))
                      (= question-id (:question-id %)))
                    events)
                   (not-any? #(or (= intervention-id (:intervention-id %))
                                  (= reservation-id (:reservation-id %))
                                  (= execution-trace-id (:execution-trace-id %))
                                  (= producer-id (:producer-id %)))
                             interventions))))}})))))

(def intervention-completion-snapshot-types
  #{:ontology/competency-question-intervention-started
    :ontology/competency-question-intervention-completed
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-evaluated
    :ontology/execution-failure-recorded
    :ontology/accepted-draft-contribution-recorded
    :ontology/concept-draft-recorded
    :ontology/container-extraction-attempt-recorded
    :sheet/tree-tick-started
    :sheet/tree-tick-completed
    :sheet/tick-cancelled})

(defn- one-matching
  [pred facts]
  (let [matches (filterv pred facts)]
    (when (= 1 (count matches)) (first matches))))

(defn- tick-starts-by-id
  [facts]
  (group-by :tick-id
            (filter #(= :sheet/tree-tick-started (:event/type %)) facts)))

(defn- raw-lineage
  "Classify `trace-id` relative to `root-id` using unique durable Start facts.
   Missing or multiply-authored lineage is ambiguous and therefore fail-closed."
  [starts-by-id trace-id root-id]
  (loop [current trace-id, seen #{}, strict? false]
    (cond
      (nil? current) :outside
      (contains? seen current) :ambiguous
      (= current root-id) (if strict? :descendant :same)
      :else
      (let [starts (get starts-by-id current)]
        (if (= 1 (count starts))
          (recur (:parent-tick-id (first starts)) (conj seen current) true)
          :ambiguous)))))

(defn- after-event-id?
  [event earlier]
  (and (:event/id event)
       (:event/id earlier)
       (pos? (compare (:event/id event) (:event/id earlier)))))

(defn- completion-event-data
  [event]
  (select-keys event
               [:intervention-id :run-id :question-id :resulting-verdict
                :new-distinct-concepts :completed-at]))

(defn- select-intervention-completion
  "Pure fail-closed decision over one public Question and plain durable facts."
  [{:keys [facts run question intervention-id execution-trace-id]}]
  (let [run-id (:run-id run)
        question-id (:question-id question)
        intervention
        (one-matching #(= intervention-id (:intervention-id %))
                      (:interventions question))
        producer
        (one-matching #(= (:producer intervention) (:producer-id %))
                      (:producers question))
        starts-by-id (tick-starts-by-id facts)
        start-fact
        (one-matching
         #(and (= :ontology/competency-question-intervention-started
                   (:event/type %))
               (= run-id (:run-id %))
               (= question-id (:question-id %))
               (= intervention-id (:intervention-id %))
               (= (:producer intervention) (:producer-id %))
               (= (:reservation intervention) (:reservation-id %))
               (= execution-trace-id (:execution-trace-id %)))
         facts)
        focal-terminal
        (one-matching
         #(and (= :sheet/tree-tick-completed (:event/type %))
               (= execution-trace-id (:tick-id %))
               (not= :running (:root-status %)))
         facts)
        focal-cancelled?
        (some #(and (= :sheet/tick-cancelled (:event/type %))
                    (= execution-trace-id (:tick-id %)))
              facts)
        evaluations
        (filterv
         #(and (= :ontology/competency-question-evaluated (:event/type %))
               (= run-id (:run-id %))
               (= question-id (:question-id %))
               (after-event-id? % focal-terminal)
               (= :descendant
                  (raw-lineage starts-by-id (:execution-trace-id %)
                               execution-trace-id)))
         facts)
        all-question-focals (mapv :execution-trace (:interventions question))
        failures
        (filterv #(and (= :ontology/execution-failure-recorded (:event/type %))
                       (= run-id (:run-id %)))
                 facts)
        failure-lineages
        (mapv (fn [failure]
                (mapv #(raw-lineage starts-by-id
                                    (:execution-trace-id failure) %)
                      all-question-focals))
              failures)
        ambiguous-failure? (some #(some #{:ambiguous} %) failure-lineages)
        system-failure? (some #(some #{:same :descendant} %) failure-lineages)
        contributions
        (filterv #(and (= :ontology/accepted-draft-contribution-recorded
                           (:event/type %))
                       (= run-id (:run %)))
                 facts)
        drafts (filterv #(and (= :ontology/concept-draft-recorded
                                  (:event/type %))
                              (= run-id (:run %)))
                        facts)
        attempts (filterv #(and (= :ontology/container-extraction-attempt-recorded
                                    (:event/type %))
                                (= run-id (:run-id %)))
                          facts)
        contribution-joins
        (mapv (fn [contribution]
                (let [draft-matches
                      (filterv #(= (:draft contribution) (:draft-id %)) drafts)
                      draft (when (= 1 (count draft-matches))
                              (first draft-matches))
                      attempt-matches
                      (when draft
                        (filterv #(= (:attempt draft) (:attempt-id %)) attempts))
                      attempt (when (= 1 (count attempt-matches))
                                (first attempt-matches))]
                  (if (and draft attempt)
                    {:concept (:concept contribution)
                     :lineage (raw-lineage starts-by-id
                                           (:execution-trace-id attempt)
                                           execution-trace-id)}
                    {:lineage :ambiguous})))
              contributions)
        ambiguous-contribution?
        (some #(= :ambiguous (:lineage %)) contribution-joins)
        concepts
        (into #{}
              (keep #(when (= :descendant (:lineage %)) (:concept %)))
              contribution-joins)]
    (cond
      (nil? intervention) {:reason :intervention-not-found}
      (not= execution-trace-id (:execution-trace intervention))
      {:reason :wrong-focal-trace}
      (some? (:completed-at intervention)) {:reason :already-completed}
      (not= :claimed (:status producer)) {:reason :producer-not-claimed}
      (nil? start-fact) {:reason :ambiguous-start}
      (or (nil? focal-terminal)
          focal-cancelled?
          (not= :success (:root-status focal-terminal)))
      {:reason :focal-not-successful}
      (not= 1 (count evaluations)) {:reason :ambiguous-resulting-evaluation}
      ambiguous-failure? {:reason :ambiguous-failure-lineage}
      system-failure? {:reason :question-system-failure}
      ambiguous-contribution? {:reason :ambiguous-contribution-lineage}
      :else
      {:completable? true
       :intervention intervention
       :producer producer
       :evaluation (first evaluations)
       :new-distinct-concepts (count concepts)})))

(defn- event-run-id [event]
  (or (:run-id event) (:run event)))

(defn- trace-in-run?
  [starts-by-id trace-id run-root-id]
  (contains? #{:same :descendant}
             (raw-lineage starts-by-id trace-id run-root-id)))

(defn- completion-coordinate
  "CAS fingerprint for run-owned facts and its complete durable tick subtree."
  [facts run-id run-root-id]
  (let [starts-by-id (tick-starts-by-id facts)
        run-traces
        (into #{run-root-id}
              (keep (fn [event]
                      (let [trace-id (:tick-id event)]
                        (when (and trace-id
                                   (trace-in-run? starts-by-id trace-id run-root-id))
                          trace-id))))
              facts)]
    (->> facts
         (filter (fn [event]
                   (if (contains? #{:sheet/tree-tick-started
                                    :sheet/tree-tick-completed
                                    :sheet/tick-cancelled}
                                  (:event/type event))
                     (contains? run-traces (:tick-id event))
                     (= run-id (event-run-id event)))))
         (sort-by :event/id)
         (mapv #(dissoc % :event/timestamp)))))

(defn- before-intervention-completion-append-noop! [] nil)

(defcommand :ontology complete-competency-question-intervention
  {:authorized? tenant-scoped?}
  "Complete one Intervention from uniquely attributable durable evidence."
  [{{:keys [run-id question-id intervention-id execution-trace-id]
     command-id :command/id} :command
    :as ctx}]
  (let [facts
        (into [] (es/read (:event-store ctx)
                          {:tenant-id (:tenant-id ctx)
                           :types intervention-completion-snapshot-types}))
        command-events
        (filterv
         #(and (= :ontology/competency-question-intervention-completed
                   (:event/type %))
               (contains? (:event/tags %) [:command command-id]))
         facts)
        existing-command (when (= 1 (count command-events))
                           (first command-events))
        exact-replay?
        (and existing-command
             (= {:run-id run-id
                 :question-id question-id
                 :intervention-id intervention-id
                 :execution-trace-id execution-trace-id}
                (select-keys existing-command
                             [:run-id :question-id :intervention-id
                              :execution-trace-id])))
        run (rm/get-evolver-run ctx run-id)
        question (rm/get-evolution-competency-question ctx run-id question-id)]
    (cond
      exact-replay?
      {:command-result/events []
       :command-result/data (completion-event-data existing-command)}

      (seq command-events)
      (anomaly ::anom/conflict
               "Completion command identity conflicts with existing immutable facts")

      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (nil? question)
      (anomaly ::anom/not-found
               (str "Evolution competency question not found: " question-id))

      :else
      (let [decision (select-intervention-completion
                      {:facts facts :run run :question question
                       :intervention-id intervention-id
                       :execution-trace-id execution-trace-id})]
        (if-not (:completable? decision)
          (anomaly ::anom/conflict
                   (str "Intervention completion evidence is not eligible: "
                        (name (:reason decision))))
          (let [intervention (:intervention decision)
                producer (:producer decision)
                evaluation (:evaluation decision)
                completed-at
                (str ((or (:ontology/intervention-completion-now ctx) time/now)))
                coordinate
                (completion-coordinate facts run-id (:execution-trace-id run))]
            ((or (:ontology/before-intervention-completion-append! ctx)
                 before-intervention-completion-append-noop!))
            {:command-result/events
             [(->event
               {:type :ontology/competency-question-intervention-completed
                :tags #{[:ontology (:ontology-id run)]
                        [:evolution-run run-id]
                        [:competency-question question-id]
                        [:competency-question-producer (:producer-id producer)]
                        [:evolution-budget-reservation
                         (:reservation intervention)]
                        [:competency-question-intervention intervention-id]
                        [:competency-question-evaluation
                         (:evaluation-id evaluation)]
                        [:command command-id]
                        [:tick execution-trace-id]}
                :body
                {:intervention-id intervention-id
                 :run-id run-id
                 :ontology-id (:ontology-id run)
                 :question-id question-id
                 :producer-id (:producer-id producer)
                 :reservation-id (:reservation intervention)
                 :execution-trace-id execution-trace-id
                 :resulting-evaluation-id (:evaluation-id evaluation)
                 :resulting-verdict (:verdict evaluation)
                 :new-distinct-concepts (:new-distinct-concepts decision)
                 :completed-at completed-at}})]
             :command-result/data
             {:intervention-id intervention-id
              :run-id run-id
              :question-id question-id
              :resulting-verdict (:verdict evaluation)
              :new-distinct-concepts (:new-distinct-concepts decision)
              :completed-at completed-at}
             :command-result/cas
             {:types intervention-completion-snapshot-types
              :predicate-fn
              (fn [cas-events]
                (= coordinate
                   (completion-coordinate (into [] cas-events) run-id
                                          (:execution-trace-id run))))}}))))))

(def automatic-close-snapshot-types
  (into (conj producer-frontier-coordinate-types
              :sheet/tree-tick-started
              :sheet/tree-tick-completed
              :sheet/tick-cancelled
              :ontology/competency-question-unanswerable-recorded)
        rm/question-evidence-events))

(defn- automatic-close-event-data
  [event]
  (select-keys event
               [:run-id :question-id :intervention-id
                :resulting-evaluation-id :answerable-by-landed-graph]))

(defn- verdict-improved?
  [baseline-verdict resulting-verdict]
  (and (not= :pass baseline-verdict)
       (= :pass resulting-verdict)))

(defn- producer-public-shape-from-event
  [event]
  {:producer-id (:producer-id event)
   :run (:run-id event)
   :question (:question-id event)
   :evaluation (:evaluation-id event)
   :catalog (:catalog-id event)
   :evidence-gap (:evidence-gap event)
   :producer-kind (:producer-kind event)
   :behavior-id (:behavior-id event)
   :behavior-version (:behavior-version event)
   :scope (:scope event)
   :input-references (vec (:input-references event))
   :input-digest (:input-digest event)
   :semantic-recipe-version (:semantic-recipe-version event)
   :semantic-recipe-digest (:semantic-recipe-digest event)})

(defn- exclusion-public-shape-from-event
  [event]
  {:exclusion-id (:exclusion-id event)
   :run (:run-id event)
   :question (:question-id event)
   :evaluation (:evaluation-id event)
   :catalog (:catalog-id event)
   :producer-kind (:producer-kind event)
   :scope (:scope event)
   :reason (:reason event)
   :input-digest (:input-digest event)})

(defn- catalog-result-candidate-from-producer
  [producer]
  (when (contains? producer-kind-order (:producer-kind producer))
    (let [coordinate
          {:producer-kind (:producer-kind producer)
           :scope (:scope producer)
           :input-references (vec (:input-references producer))}
          behavior
          {:behavior-id (:behavior-id producer)
           :behavior-version (:behavior-version producer)}
          candidate
          (if (contains? #{:reconcile-attributed-inputs :apply-axioms}
                         (:producer-kind producer))
            (merge behavior coordinate)
            (merge coordinate behavior))]
      (assoc candidate
             :input-digest (:input-digest producer)
             :semantic-recipe-version (:semantic-recipe-version producer)
             :semantic-recipe-digest (:semantic-recipe-digest producer)))))

(defn- catalog-result-exclusion-from-public
  [exclusion]
  (when (contains? producer-kind-order (:producer-kind exclusion))
    {:producer-kind (:producer-kind exclusion)
     :scope (:scope exclusion)
     :reason (:reason exclusion)
     :input-digest (:input-digest exclusion)}))

(defn- exact-latest-producer-catalog?
  [facts question evaluation]
  (let [run-id (:run question)
        question-id (:question-id question)
        evaluation-id (:evaluation-id evaluation)
        catalog (:producer-catalog evaluation)
        catalog-id (:catalog-id catalog)
        frontier (:producer-input-frontier evaluation)
        producers (vec (:producers evaluation))
        exclusions (vec (:producer-exclusions evaluation))
        question-catalog
        (one-matching #(= catalog-id (:catalog-id %))
                      (:producer-catalogs question))
        evaluation-fact
        (one-matching #(and (= :ontology/competency-question-evaluated
                               (:event/type %))
                            (= run-id (:run-id %))
                            (= question-id (:question-id %))
                            (= evaluation-id (:evaluation-id %)))
                      facts)
        frontier-fact
        (one-matching #(and (= :ontology/producer-input-frontier-recorded
                               (:event/type %))
                            (= run-id (:run-id %))
                            (= question-id (:question-id %))
                            (= (:frontier-id frontier) (:frontier-id %))
                            (= (:execution-trace evaluation)
                               (:evaluation-trace-id %)))
                      facts)
        catalog-fact
        (one-matching #(and
                        (= :ontology/competency-question-producer-catalog-recorded
                           (:event/type %))
                        (= run-id (:run-id %))
                        (= question-id (:question-id %))
                        (= evaluation-id (:evaluation-id %))
                        (= catalog-id (:catalog-id %))
                        (= (:frontier-id frontier) (:input-frontier-id %)))
                      facts)
        producer-ids (mapv :producer-id producers)
        producer-facts
        (mapv
         (fn [producer]
           (one-matching
            #(and (= :ontology/competency-question-producer-recorded
                     (:event/type %))
                  (= (:producer-id producer) (:producer-id %)))
            facts))
         producers)
        exclusion-facts
        (mapv
         (fn [exclusion]
           (one-matching
            #(and (= :ontology/competency-question-producer-excluded
                     (:event/type %))
                  (= (:exclusion-id exclusion) (:exclusion-id %)))
            facts))
         exclusions)
        result-candidates
        (mapv catalog-result-candidate-from-producer producers)
        result-exclusions
        (mapv catalog-result-exclusion-from-public exclusions)]
    (and evaluation-fact frontier frontier-fact catalog catalog-fact
         question-catalog
         (seq producers)
         (= (count producer-ids) (count (set producer-ids)))
         (= producers (:producers catalog) (:producers question-catalog))
         (= exclusions (:exclusions catalog) (:exclusions question-catalog))
         (every? #(and (= run-id (:run %))
                       (= question-id (:question %))
                       (= evaluation-id (:evaluation %))
                       (= catalog-id (:catalog %))
                       (= :completed (:status %)))
                 producers)
         (every? some? producer-facts)
         (every? true?
                 (map (fn [producer fact]
                        (and (= (dissoc producer :status)
                                (producer-public-shape-from-event fact))
                             (contains? #{:available :completed} (:status fact))))
                      producers producer-facts))
         (every? some? exclusion-facts)
         (every? true?
                 (map (fn [exclusion fact]
                        (= exclusion (exclusion-public-shape-from-event fact)))
                      exclusions exclusion-facts))
         (every? some? result-candidates)
         (every? some? result-exclusions)
         (= (:result-digest catalog)
            (sha256 {:candidates result-candidates
                     :exclusions result-exclusions}))
         (= {:evaluation-id evaluation-id
             :run-id run-id
             :question-id question-id
             :verdict (:verdict evaluation)
             :evidence-gap (:evidence-gap evaluation)
             :execution-trace-id (:execution-trace evaluation)
             :evaluated-at (:evaluated-at evaluation)}
            (select-keys evaluation-fact
                         [:evaluation-id :run-id :question-id :verdict
                          :evidence-gap :execution-trace-id :evaluated-at]))
         (= {:frontier-id (:frontier-id frontier)
             :run-id run-id
             :question-id question-id
             :evaluation-trace-id (:execution-trace evaluation)
             :eligible-groups (:eligible-groups frontier)
             :ineligible-occurrences (:ineligible-occurrences frontier)
             :frontier-digest (:frontier-digest frontier)
             :frozen-at (:frozen-at frontier)}
            (select-keys frontier-fact
                         [:frontier-id :run-id :question-id
                          :evaluation-trace-id :eligible-groups
                          :ineligible-occurrences :frontier-digest :frozen-at]))
         (= {:catalog-id catalog-id
             :run-id run-id
             :question-id question-id
             :evaluation-id evaluation-id
             :input-frontier-id (:frontier-id frontier)
             :policy-id (:policy-id catalog)
             :policy-version (:policy-version catalog)
             :input-digest (:input-digest catalog)
             :result-digest (:result-digest catalog)
             :created-at (:created-at catalog)}
            (select-keys catalog-fact
                         [:catalog-id :run-id :question-id :evaluation-id
                          :input-frontier-id :policy-id :policy-version
                          :input-digest :result-digest :created-at])))))

(defn- question-system-failure-status
  [facts run-id question]
  (let [starts-by-id (tick-starts-by-id facts)
        focal-traces (mapv :execution-trace (:interventions question))
        failures (filterv #(and (= :ontology/execution-failure-recorded
                                   (:event/type %))
                                (= run-id (:run-id %)))
                          facts)
        lineages
        (mapcat
         (fn [failure]
           (if (or (nil? (:execution-trace-id failure))
                   (empty? focal-traces))
             [:ambiguous]
             (map #(raw-lineage starts-by-id
                                (:execution-trace-id failure) %)
                  focal-traces)))
         failures)]
    (cond
      (some #{:ambiguous} lineages) :ambiguous
      (some #{:same :descendant} lineages) :present
      :else :absent)))

(def ^:private producer-input-work-roles
  #{:model-author :model-acceptance :extract})

(defn- automatic-close-successful-intake-status
  "Classify successful Producer-input work against the Intervention focal cutoff."
  [ctx facts run focal-terminal]
  (let [run-id (:run-id run)
        run-root-id (:execution-trace-id run)
        cutoff-id (:event/id focal-terminal)
        role-sheet-ids (published-role-sheet-ids facts run-root-id)
        starts
        (filterv #(= :sheet/tree-tick-started (:event/type %)) facts)
        starts-by-trace (group-by :tick-id starts)
        terminals-by-trace
        (group-by :tick-id
                  (filter #(= :sheet/tree-tick-completed (:event/type %)) facts))
        fallback-role
        (fn [start]
          (let [trace-id (:tick-id start)
                account-roles
                (cond-> #{}
                  (some #(and
                          (= :ontology/container-extraction-attempt-recorded
                             (:event/type %))
                          (= run-id (:run-id %))
                          (= trace-id (:execution-trace-id %))
                          (= :succeeded (:outcome %)))
                        facts)
                  (conj :extract)

                  (some #(and
                          (= :ontology/attributed-model-output-recorded
                             (:event/type %))
                          (= run-id (:run-id %))
                          (= trace-id (:authored-execution-trace-id %)))
                        facts)
                  (conj :model-author)

                  (some #(and
                          (= :ontology/attributed-model-output-recorded
                             (:event/type %))
                          (= run-id (:run-id %))
                          (= trace-id (:acceptance-execution-trace-id %)))
                        facts)
                  (conj :model-acceptance))
                seed-keys (set (keys (:seed-sources start)))
                matches
                (filterv
                 #(and (contains? account-roles %)
                       (every? seed-keys
                               (keys (get settlement-seed-producers %))))
                 producer-input-work-roles)
                max-key-count
                (when (seq matches)
                  (apply max
                         (map #(count (get settlement-seed-producers %))
                              matches)))
                most-specific
                (filterv #(= max-key-count
                             (count (get settlement-seed-producers %)))
                         matches)]
            (when (= 1 (count most-specific)) (first most-specific))))
        work-starts
        (when (some? role-sheet-ids)
          (into []
                (mapcat
                 (fn [role]
                   (map #(assoc % ::producer-input-role role)
                        (filter (fn [start]
                                  (and (= run-root-id (:parent-tick-id start))
                                       (if (seq role-sheet-ids)
                                         (= (get role-sheet-ids role)
                                            (:sheet-id start))
                                         (= role (fallback-role start)))))
                                starts))))
                producer-input-work-roles))
        malformed-before-cutoff?
        (or (nil? role-sheet-ids)
            (some
             (fn [start]
               (let [trace-id (:tick-id start)
                     terminals (get terminals-by-trace trace-id)]
                 (and (at-or-before? (:event/id start) cutoff-id)
                      (or (not= 1 (count (get starts-by-trace trace-id)))
                          (not= 1 (count terminals))))))
             work-starts))
        successful-work
        (when-not malformed-before-cutoff?
          (into []
                (keep
                 (fn [start]
                   (let [terminal (first (get terminals-by-trace
                                              (:tick-id start)))
                         role (::producer-input-role start)]
                     (when (and (at-or-before? (:event/id terminal) cutoff-id)
                                (= :success (:root-status terminal)))
                       (when (and (= :completed (or (:status terminal)
                                                    :completed))
                                  (declared-seeds-resolve?
                                   ctx facts run-root-id start role))
                         {:role role :start start :terminal terminal}))))
                work-starts)))
        unresolved-provenance?
        (and (not malformed-before-cutoff?)
             (some
              (fn [start]
                (let [terminal (first (get terminals-by-trace
                                           (:tick-id start)))]
                  (and (at-or-before? (:event/id terminal) cutoff-id)
                       (= :success (:root-status terminal))
                       (not (declared-seeds-resolve?
                             ctx facts run-root-id start
                             (::producer-input-role start))))))
              work-starts))
        passes
        (group-by :pass-id
                  (filter #(and (= :ontology/evolution-source-pass-created
                                   (:event/type %))
                                (= run-id (:run-id %)))
                          facts))
        selections
        (group-by :pass-id
                  (filter #(and (= :ontology/container-selection-recorded
                                   (:event/type %))
                                (= run-id (:run-id %)))
                          facts))
        attempts
        (group-by :execution-trace-id
                  (filter #(= :ontology/container-extraction-attempt-recorded
                               (:event/type %))
                          facts))
        model-outputs-by-author
        (group-by :authored-execution-trace-id
                  (filter #(= :ontology/attributed-model-output-recorded
                               (:event/type %))
                          facts))
        model-outputs-by-acceptance
        (group-by :acceptance-execution-trace-id
                  (filter #(= :ontology/attributed-model-output-recorded
                               (:event/type %))
                          facts))
        successful-by-trace
        (into {} (map (juxt (comp :tick-id :start) identity)) successful-work)
        terminal-before-cutoff?
        (fn [trace-id]
          (some #(at-or-before? (:event/id %) cutoff-id)
                (get terminals-by-trace trace-id)))
        unowned-success-account?
        (some
         (fn [account]
           (let [traces
                 (case (:event/type account)
                   :ontology/container-extraction-attempt-recorded
                   (when (= :succeeded (:outcome account))
                     [[:extract (:execution-trace-id account)]])

                   :ontology/attributed-model-output-recorded
                   [[:model-author (:authored-execution-trace-id account)]
                    [:model-acceptance
                     (:acceptance-execution-trace-id account)]])]
             (some (fn [[role trace-id]]
                     (and (or (at-or-before? (:event/id account) cutoff-id)
                              (terminal-before-cutoff? trace-id))
                          (not= role
                                (:role (get successful-by-trace trace-id)))))
                   traces)))
         (concat (filter #(= run-id (:run-id %)) (mapcat val attempts))
                 (filter #(= run-id (:run-id %))
                         (mapcat val model-outputs-by-author))))
        account-status
        (fn [{:keys [role start]}]
          (let [trace-id (:tick-id start)
                accounts
                (case role
                  :extract (get attempts trace-id)
                  :model-author (get model-outputs-by-author trace-id)
                  :model-acceptance (get model-outputs-by-acceptance trace-id))]
            (cond
              (not= 1 (count accounts))
              (if (empty? accounts) :unresolved :ambiguous)

              :else
              (let [account (first accounts)
                    pass-events (get passes (:pass-id account))
                    pass-selections (get selections (:pass-id account))
                    account-before? (at-or-before? (:event/id account) cutoff-id)
                    ownership-valid?
                    (and (= run-id (:run-id account))
                         (= 1 (count pass-events))
                         (= 1 (count pass-selections))
                         (case role
                           :extract
                           (and (= :succeeded (:outcome account))
                                (contains?
                                 (set (:selected-containers
                                       (first pass-selections)))
                                 (:container-key account)))

                           :model-author
                           (and (= :model-author
                                   (:role
                                    (get successful-by-trace
                                         (:authored-execution-trace-id account))))
                                (= :model-acceptance
                                   (:role
                                    (get successful-by-trace
                                         (:acceptance-execution-trace-id account)))))

                           :model-acceptance
                           (and (= :model-author
                                   (:role
                                    (get successful-by-trace
                                         (:authored-execution-trace-id account))))
                                (= :model-acceptance
                                   (:role
                                    (get successful-by-trace
                                         (:acceptance-execution-trace-id account)))))))]
                (cond
                  (not ownership-valid?) :ambiguous
                  (not account-before?) :unresolved
                  :else :settled)))))
        account-statuses (mapv account-status successful-work)]
    (cond
      malformed-before-cutoff? :ambiguous
      unresolved-provenance? :ambiguous
      unowned-success-account? :ambiguous
      (some #{:ambiguous} account-statuses) :ambiguous
      (some #{:unresolved} account-statuses) :unresolved
      :else :settled)))

(defn- automatic-close-intake-status
  [ctx facts run focal-terminal]
  (let [run-id (:run-id run)
        run-root-id (:execution-trace-id run)
        cutoff-id (:event/id focal-terminal)
        failures
        (filterv #(and (= :ontology/producer-input-intake-failure-recorded
                          (:event/type %))
                       (= run-id (:run-id %)))
                 facts)
        recoveries
        (filterv #(and (= :ontology/producer-input-intake-recovery-recorded
                          (:event/type %))
                       (= run-id (:run-id %)))
                 facts)
        owner-id
        (fn [event expected-root-status trace-key]
          (trace-terminal-owner-id ctx facts run-root-id
                                   (trace-key event)
                                   expected-root-status nil))
        failure-owner-ids
        (mapv #(owner-id % nil :execution-trace-id) failures)
        recovery-owner-ids
        (mapv #(owner-id % :success :recovery-execution-trace-id) recoveries)
        ambiguous?
        (or (some true?
                  (map (fn [event owner]
                         (and (nil? owner)
                              (at-or-before? (:event/id event) cutoff-id)))
                       failures failure-owner-ids))
            (some true?
                  (map (fn [event owner]
                         (and (nil? owner)
                              (at-or-before? (:event/id event) cutoff-id)))
                       recoveries recovery-owner-ids)))
        relevant-failures
        (into [] (keep identity)
              (map (fn [event owner]
                     (when (at-or-before? owner cutoff-id) event))
                   failures failure-owner-ids))
        relevant-recoveries
        (into [] (keep identity)
              (map (fn [event owner]
                     (when (at-or-before? owner cutoff-id) event))
                   recoveries recovery-owner-ids))
        failure-ids (set (map :intake-failure-id relevant-failures))
        recovered-failure-ids (set (map :failure-id relevant-recoveries))
        successful-status
        (automatic-close-successful-intake-status
         ctx facts run focal-terminal)]
    (cond
      ambiguous? :ambiguous
      (not (every? #(contains? failure-ids (:failure-id %))
                   relevant-recoveries)) :ambiguous
      (= :ambiguous successful-status) :ambiguous
      (not (every? #(contains? recovered-failure-ids (:intake-failure-id %))
                   relevant-failures)) :unrecovered
      (= :unresolved successful-status) :unresolved
      :else :settled)))

(defn- select-automatic-close
  "Pure fail-closed automatic Close decision over one immutable snapshot."
  [{:keys [ctx facts run question intervention-id]}]
  (let [run-id (:run-id run)
        question-id (:question-id question)
        intervention
        (one-matching #(= intervention-id (:intervention-id %))
                      (:interventions question))
        completion-facts
        (filterv #(and (= :ontology/competency-question-intervention-completed
                          (:event/type %))
                       (= intervention-id (:intervention-id %)))
                 facts)
        completion (when (= 1 (count completion-facts))
                     (first completion-facts))
        completion-agrees?
        (and intervention completion
             (= {:intervention-id intervention-id
                 :run-id run-id
                 :question-id question-id
                 :producer-id (:producer intervention)
                 :reservation-id (:reservation intervention)
                 :execution-trace-id (:execution-trace intervention)
                 :resulting-verdict (:resulting-verdict intervention)
                 :new-distinct-concepts (:new-distinct-concepts intervention)
                 :completed-at (:completed-at intervention)}
                (select-keys completion
                             [:intervention-id :run-id :question-id
                              :producer-id :reservation-id :execution-trace-id
                              :resulting-verdict :new-distinct-concepts
                              :completed-at])))
        starts-by-id (tick-starts-by-id facts)
        focal-terminal
        (when intervention
          (one-matching #(and (= :sheet/tree-tick-completed (:event/type %))
                              (= (:execution-trace intervention) (:tick-id %))
                              (= :success (:root-status %)))
                        facts))
        post-focal-evaluation-facts
        (when focal-terminal
          (filterv #(and (= :ontology/competency-question-evaluated
                            (:event/type %))
                         (= run-id (:run-id %))
                         (= question-id (:question-id %))
                         (after-event-id? % focal-terminal))
                   facts))
        evaluation-lineages
        (when intervention
          (mapv #(raw-lineage starts-by-id (:execution-trace-id %)
                              (:execution-trace intervention))
                post-focal-evaluation-facts))
        causal-evaluation-facts
        (into [] (keep identity)
              (map (fn [event lineage]
                     (when (= :descendant lineage) event))
                   post-focal-evaluation-facts evaluation-lineages))
        causal-evaluation-fact
        (when (= 1 (count causal-evaluation-facts))
          (first causal-evaluation-facts))
        latest-evaluation (peek (:evaluations question))
        failure-status (question-system-failure-status facts run-id question)
        intake-status (when focal-terminal
                        (automatic-close-intake-status
                         ctx facts run focal-terminal))]
    (cond
      (not= :running (:lifecycle run)) {:reason :run-not-running}
      (not= run-id (:run question)) {:reason :question-run-mismatch}
      (nil? intervention) {:reason :intervention-not-found-or-ambiguous}
      (not= run-id (:run intervention)) {:reason :intervention-run-mismatch}
      (not= question-id (:question intervention))
      {:reason :intervention-question-mismatch}
      (not= 1 (count completion-facts))
      {:reason :completion-not-found-or-ambiguous}
      (not completion-agrees?) {:reason :completion-snapshot-mismatch}
      (= false (:answerable-by-landed-graph question))
      {:reason :question-already-unanswerable}
      (not= 0 (:new-distinct-concepts intervention))
      {:reason :new-distinct-concepts}
      (verdict-improved? (:baseline-verdict intervention)
                         (:resulting-verdict intervention))
      {:reason :question-verdict-improved}
      (nil? focal-terminal) {:reason :focal-terminal-not-unique-success}
      (some #(and (= :sheet/tick-cancelled (:event/type %))
                  (= (:execution-trace intervention) (:tick-id %)))
            facts)
      {:reason :focal-cancelled}
      (some #{:ambiguous} evaluation-lineages)
      {:reason :ambiguous-resulting-evaluation-lineage}
      (not= 1 (count causal-evaluation-facts))
      {:reason :resulting-evaluation-not-unique}
      (not= (:resulting-evaluation-id completion)
            (:evaluation-id causal-evaluation-fact))
      {:reason :completion-resulting-evaluation-mismatch}
      (not= (:resulting-evaluation-id completion)
            (:evaluation-id latest-evaluation))
      {:reason :resulting-evaluation-not-latest}
      (some #(= :claimed (:status %)) (:producers question))
      {:reason :question-has-claimed-producer}
      (not (exact-latest-producer-catalog? facts question latest-evaluation))
      {:reason :latest-producer-catalog-not-frozen-and-exhausted}
      (= :ambiguous failure-status) {:reason :ambiguous-failure-lineage}
      (= :present failure-status) {:reason :question-system-failure}
      (= :ambiguous intake-status) {:reason :ambiguous-producer-input-intake}
      (= :unrecovered intake-status)
      {:reason :unrecovered-producer-input-intake-failure}
      (not= :settled intake-status) {:reason :unresolved-producer-input-intake}
      :else
      {:closable? true
       :intervention intervention
       :evaluation latest-evaluation})))

(defn- before-unanswerable-close-append-noop! [] nil)

(defcommand :ontology close-unanswerable-competency-question
  {:authorized? tenant-scoped?}
  "Record one immutable automatic unanswerability account."
  [{{:keys [run-id question-id intervention-id]
     command-id :command/id} :command
    :as ctx}]
  (let [facts
        (into [] (es/read (:event-store ctx)
                          {:tenant-id (:tenant-id ctx)
                           :types automatic-close-snapshot-types}))
        command-events
        (filterv #(and
                   (= :ontology/competency-question-unanswerable-recorded
                      (:event/type %))
                   (contains? (:event/tags %) [:command command-id]))
                 facts)
        question-close-events
        (filterv #(and
                   (= :ontology/competency-question-unanswerable-recorded
                      (:event/type %))
                   (= run-id (:run-id %))
                   (= question-id (:question-id %)))
                 facts)
        existing-command (when (= 1 (count command-events))
                           (first command-events))
        exact-replay?
        (and existing-command
             (= 1 (count question-close-events))
             (= (:event/id existing-command)
                (:event/id (first question-close-events)))
             (= {:run-id run-id :question-id question-id
                 :intervention-id intervention-id
                 :answerable-by-landed-graph false}
                (select-keys existing-command
                             [:run-id :question-id :intervention-id
                              :answerable-by-landed-graph])))
        run (rm/get-evolver-run ctx run-id)
        question (question-from-events facts run-id question-id)]
    (cond
      exact-replay?
      {:command-result/events []
       :command-result/data (automatic-close-event-data existing-command)}

      (seq command-events)
      (anomaly ::anom/conflict
               "Automatic Close command identity conflicts with existing immutable facts")

      (seq question-close-events)
      (anomaly ::anom/conflict
               "Competency question already has an immutable automatic Close account")

      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (nil? question)
      (anomaly ::anom/not-found
               (str "Evolution competency question not found: " question-id))

      :else
      (let [decision
            (select-automatic-close
             {:ctx ctx :facts facts :run run :question question
              :intervention-id intervention-id})]
        (if-not (:closable? decision)
          (anomaly ::anom/conflict
                   (str "Competency question is not eligible for automatic Close: "
                        (name (:reason decision))))
          (let [evaluation (:evaluation decision)
                resulting-evaluation-id (:evaluation-id evaluation)
                coordinate
                (completion-coordinate facts run-id (:execution-trace-id run))]
            ((or (:ontology/before-unanswerable-close-append! ctx)
                 before-unanswerable-close-append-noop!))
            {:command-result/events
             [(->event
               {:type :ontology/competency-question-unanswerable-recorded
                :tags #{[:ontology (:ontology-id run)]
                        [:evolution-run run-id]
                        [:competency-question question-id]
                        [:competency-question-intervention intervention-id]
                        [:competency-question-evaluation resulting-evaluation-id]
                        [:command command-id]}
                :body {:run-id run-id
                       :ontology-id (:ontology-id run)
                       :question-id question-id
                       :intervention-id intervention-id
                       :resulting-evaluation-id resulting-evaluation-id
                       :answerable-by-landed-graph false}})]
             :command-result/data
             {:run-id run-id
              :question-id question-id
              :intervention-id intervention-id
              :resulting-evaluation-id resulting-evaluation-id
              :answerable-by-landed-graph false}
             :command-result/cas
             {:types automatic-close-snapshot-types
              :predicate-fn
              (fn [cas-events]
                (= coordinate
                   (completion-coordinate (into [] cas-events) run-id
                                          (:execution-trace-id run))))}}))))))

(def question-review-snapshot-types
  (conj automatic-close-snapshot-types
        :ontology/competency-question-unanswerable-review-decision-recorded))

(defn- question-review-coordinate
  [facts run-id decision-id run-root-id]
  {:run (completion-coordinate facts run-id run-root-id)
   :decision-identities
   (->> facts
        (filter #(and
                  (= :ontology/competency-question-unanswerable-review-decision-recorded
                     (:event/type %))
                  (= decision-id (:decision-id %))))
        (sort-by :event/id)
        (mapv #(dissoc % :event/timestamp)))})

(defn- before-question-review-append-noop! [] nil)

(defn- exact-question-review-replay?
  [decision run-id question-id reviewer-id reason]
  (= {:run-id run-id
      :question-id question-id
      :reviewer reviewer-id
      :decision :unanswerable
      :reason reason}
     (select-keys decision
                  [:run-id :question-id :reviewer :decision :reason])))

(defn- question-review-replay-data
  [decision]
  {:decision-id (:decision-id decision)
   :run-id (:run-id decision)
   :question-id (:question-id decision)
   :reviewer (:reviewer decision)
   :decision (:decision decision)
   :reason (:reason decision)
   :decided-at (:decided-at decision)
   :answerable-by-landed-graph false
   :replayed? true})

(defn- record-competency-question-unanswerable-review-decision
  [ctx facts command-id run-id question-id reason reviewer-id
   ontology-review-authorized? tenant-id]
  (let [run (rm/get-evolver-run ctx run-id)
        question (question-from-events facts run-id question-id)
        auth-request
        (when (and run question)
          {:tenant-id tenant-id
           :reviewer-id reviewer-id
           :ontology-id (:ontology-id run)
           :run-id run-id
           :question-id question-id
           :action :ontology/declare-competency-question-unanswerable})
        authorized?
        (and reviewer-id ontology-review-authorized? auth-request
             (true? (ontology-review-authorized? auth-request)))
        failure-status
        (when question
          (question-system-failure-status facts run-id question))]
    (cond
      (or (nil? reviewer-id) (nil? ontology-review-authorized?))
      (anomaly ::anom/forbidden "Ontology Review authorization is required")

      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (nil? question)
      (anomaly ::anom/not-found
               (str "Evolution competency question not found: " question-id))

      (not authorized?)
      (anomaly ::anom/forbidden
               "Reviewer is not authorized for this competency Question")

      (not (schemas/nonblank-review-reason? reason))
      (anomaly ::anom/incorrect "Question Review reason must be nonblank")

      (not= run-id (:run question))
      (anomaly ::anom/conflict
               "Competency Question does not belong to the Evolution run")

      (not= :absent failure-status)
      (anomaly ::anom/conflict
               "Competency Question has attributed system failure evidence")

      (some #(= :claimed (:status %)) (:producers question))
      (anomaly ::anom/conflict
               "Competency Question has claimed Producer work")

      (= false (:answerable-by-landed-graph question))
      (anomaly ::anom/conflict
               "Competency Question is already unanswerable")

      :else
      (let [decided-at
            (str ((or (:ontology/question-review-now ctx) time/now)))
            ontology-id (:ontology-id run)
            coordinate
            (question-review-coordinate
             facts run-id command-id (:execution-trace-id run))
            event
            (->event
             {:type
              :ontology/competency-question-unanswerable-review-decision-recorded
              :tags #{[:ontology ontology-id]
                      [:evolution-run run-id]
                      [:competency-question question-id]
                      [:competency-question-review-decision command-id]
                      [:ontology-reviewer reviewer-id]
                      [:command command-id]}
              :body {:decision-id command-id
                     :run-id run-id
                     :ontology-id ontology-id
                     :question-id question-id
                     :reviewer reviewer-id
                     :decision :unanswerable
                     :reason reason
                     :decided-at decided-at
                     :answerable-by-landed-graph false}})]
        ((or (:ontology/before-question-review-append! ctx)
             before-question-review-append-noop!))
        {:command-result/events [event]
         :command-result/data
         {:decision-id command-id
          :run-id run-id
          :question-id question-id
          :reviewer reviewer-id
          :decision :unanswerable
          :reason reason
          :decided-at decided-at
          :answerable-by-landed-graph false
          :replayed? false}
         :command-result/cas
         {:types question-review-snapshot-types
          :predicate-fn
          (fn [cas-events]
            (= coordinate
               (question-review-coordinate
                (into [] cas-events) run-id command-id
                (:execution-trace-id run))))}}))))

(defcommand :ontology declare-competency-question-unanswerable
  {:authorized? tenant-scoped?}
  "Authorize one reviewer against the exact run-owned Question."
  [{{:keys [run-id question-id reason] command-id :command/id} :command
    :keys [reviewer-id ontology-review-authorized? tenant-id]
    :as ctx}]
  (let [existing-decisions
        (filterv #(and
                   (= :ontology/competency-question-unanswerable-review-decision-recorded
                      (:event/type %))
                   (= command-id (:decision-id %)))
                 (es/read
                  (:event-store ctx)
                  {:tenant-id tenant-id
                   :types
                   #{:ontology/competency-question-unanswerable-review-decision-recorded}}))]
    (cond
      (empty? existing-decisions)
      (let [facts
            (into [] (es/read (:event-store ctx)
                              {:tenant-id tenant-id
                               :types question-review-snapshot-types}))]
        (record-competency-question-unanswerable-review-decision
         ctx facts command-id run-id question-id reason reviewer-id
         ontology-review-authorized? tenant-id))

      (> (count existing-decisions) 1)
      (anomaly ::anom/conflict
               "Question Review decision identity already exists")

      (not (exact-question-review-replay?
            (first existing-decisions) run-id question-id reviewer-id reason))
      (anomaly ::anom/conflict
               "Question Review decision identity already exists")

      :else
      {:command-result/data
       (question-review-replay-data (first existing-decisions))})))

(def producer-failure-snapshot-types
  (conj intervention-completion-snapshot-types
        :ontology/competency-question-producer-failed))

(defn- select-producer-failure
  "Pure fail-closed join from one claimed Producer to one durable focal failure."
  [{:keys [facts run question producer-id intervention-id failure-id]}]
  (let [run-id (:run-id run)
        question-id (:question-id question)
        producer (one-matching #(= producer-id (:producer-id %))
                               (:producers question))
        intervention
        (one-matching #(= intervention-id (:intervention-id %))
                      (:interventions question))
        start-fact
        (one-matching
         #(and (= :ontology/competency-question-intervention-started
                   (:event/type %))
               (= run-id (:run-id %))
               (= question-id (:question-id %))
               (= producer-id (:producer-id %))
               (= intervention-id (:intervention-id %)))
         facts)
        failure
        (one-matching
         #(and (= :ontology/execution-failure-recorded (:event/type %))
               (= failure-id (:failure-id %)))
         facts)
        intervention-terminal?
        (some #(and (= :ontology/competency-question-intervention-completed
                        (:event/type %))
                    (= intervention-id (:intervention-id %)))
              facts)
        producer-terminal?
        (some #(and (= :ontology/competency-question-producer-failed
                        (:event/type %))
                    (= producer-id (:producer-id %)))
              facts)
        starts-by-id (tick-starts-by-id facts)
        lineage (when (and intervention failure)
                  (raw-lineage starts-by-id
                               (:execution-trace-id failure)
                               (:execution-trace intervention)))]
    (cond
      (nil? producer) {:reason :producer-not-found}
      (nil? intervention) {:reason :intervention-not-found}
      (not= run-id (:run intervention)) {:reason :intervention-run-mismatch}
      (not= question-id (:question intervention))
      {:reason :intervention-question-mismatch}
      (not= producer-id (:producer intervention))
      {:reason :intervention-producer-mismatch}
      (or (some? (:completed-at intervention)) intervention-terminal?)
      {:reason :intervention-completed}
      (not= :claimed (:status producer)) {:reason :producer-not-claimed}
      producer-terminal? {:reason :producer-already-terminal}
      (nil? start-fact) {:reason :ambiguous-intervention-start}
      (not= (:execution-trace intervention)
            (:execution-trace-id start-fact))
      {:reason :intervention-focal-mismatch}
      (nil? failure) {:reason :failure-not-found}
      (not= run-id (:run-id failure)) {:reason :failure-run-mismatch}
      (not (contains? #{:same :descendant} lineage))
      {:reason :failure-outside-focal}
      :else
      {:recordable? true
       :producer producer
       :intervention intervention
       :failure failure})))

(defcommand :ontology record-competency-question-producer-failure
  {:authorized? tenant-scoped?}
  "Advance one claimed Producer from its exact durable focal failure."
  [{{:keys [run-id question-id producer-id intervention-id failure-id]
     command-id :command/id} :command
    :as ctx}]
  (let [facts
        (into [] (es/read (:event-store ctx)
                          {:tenant-id (:tenant-id ctx)
                           :types producer-failure-snapshot-types}))
        run (rm/get-evolver-run ctx run-id)
        question (rm/get-evolution-competency-question ctx run-id question-id)]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (nil? question)
      (anomaly ::anom/not-found
               (str "Evolution competency question not found: " question-id))

      :else
      (let [decision
            (select-producer-failure
             {:facts facts :run run :question question
              :producer-id producer-id :intervention-id intervention-id
              :failure-id failure-id})]
        (if-not (:recordable? decision)
          (anomaly ::anom/conflict
                   (str "Producer failure evidence is not eligible: "
                        (name (:reason decision))))
          (let [intervention (:intervention decision)
                failure (:failure decision)
                execution-trace-id (:execution-trace intervention)
                coordinate
                (completion-coordinate facts run-id (:execution-trace-id run))]
            {:command-result/events
             [(->event
               {:type :ontology/competency-question-producer-failed
                :tags #{[:ontology (:ontology-id run)]
                        [:evolution-run run-id]
                        [:competency-question question-id]
                        [:competency-question-producer producer-id]
                        [:competency-question-intervention intervention-id]
                        [:execution-failure failure-id]
                        [:tick execution-trace-id]
                        [:command command-id]}
                :body {:run-id run-id
                       :ontology-id (:ontology-id run)
                       :question-id question-id
                       :producer-id producer-id
                       :intervention-id intervention-id
                       :failure-id (:failure-id failure)
                       :execution-trace-id execution-trace-id}})]
             :command-result/data
             {:run-id run-id
              :question-id question-id
              :producer-id producer-id
              :intervention-id intervention-id
              :failure-id failure-id}
             :command-result/cas
             {:types producer-failure-snapshot-types
              :predicate-fn
              (fn [cas-events]
                (= coordinate
                   (completion-coordinate (into [] cas-events) run-id
                                          (:execution-trace-id run))))}}))))))

(defn- event-with-tag
  [ctx type tag]
  (first
   (into []
         (es/read (:event-store ctx)
                  {:tenant-id (:tenant-id ctx)
                   :types #{type}
                   :tags #{tag}}))))

(defcommand :ontology record-container-selection
  "Record the first accepted ordered Container-key set for a Source pass."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id selected-containers] command-id :command/id} :command
    :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        names (mapv :name selected-containers)
        existing-command (event-with-tag
                          ctx :ontology/container-selection-recorded
                          [:container-selection-command command-id])]
    (cond
      (and existing-command
           (= {:pass-id pass-id :selected-containers names}
              (select-keys existing-command [:pass-id :selected-containers])))
      {:command-result/events []
       :command-result/data {:run-id (:run-id existing-command)
                             :pass-id (:pass-id existing-command)}}

      existing-command
      (anomaly ::anom/conflict
               "Container selection command identity belongs to different facts")

      (nil? pass)
      (anomaly ::anom/not-found (str "Source pass not found: " pass-id))

      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " (:run-id pass)))

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Only a running Evolution run can select Containers")

      (:selection-recorded pass)
      (anomaly ::anom/conflict "Container selection is already recorded")

      (some #(not (nonblank? %)) names)
      (anomaly ::anom/incorrect "Every selected Container requires a nonblank string :name")

      (not= (count names) (count (distinct names)))
      (anomaly ::anom/incorrect "Selected Container names must be unique")

      :else
      (let [selection-id (stable-uuid-from (str "container-selection:" pass-id))
            selection-event
            (->event
             {:type :ontology/container-selection-recorded
              :tags #{[:ontology (:ontology-id run)]
                      [:evolution-run (:run-id pass)]
                      [:source-pass pass-id]
                      [:container-selection selection-id]
                      [:container-selection-command command-id]}
              :body {:ontology-id (:ontology-id run)
                     :run-id (:run-id pass)
                     :pass-id pass-id
                     :selected-containers names
                     :recorded-at (now-str)}})
            refusal-event
            (when (empty? names)
              (->event
               {:type :ontology/source-refused
                :tags #{[:ontology (:ontology-id run)]
                        [:evolution-run (:run-id pass)]
                        [:source-pass pass-id]
                        [:source-refusal selection-id]}
                :body {:ontology-id (:ontology-id run)
                       :run-id (:run-id pass)
                       :pass-id pass-id
                       :source-id (source-identity/source-id (:source pass))
                       :reason :no-addressable-containers
                       :evidence {:declared-entity-types []
                                  :detail "The accepted Container listing contained no addressable Containers."}
                       :reask-count 0
                       :refused-at (now-str)}}))]
        {:command-result/events
         (cond-> [selection-event] refusal-event (conj refusal-event))
         :command-result/data {:run-id (:run-id pass) :pass-id pass-id}
         :command-result/cas
         {:types #{:ontology/container-selection-recorded}
          :tags #{[:source-pass pass-id]}
          :predicate-fn (fn [existing] (empty? (into [] existing)))}}))))

(defn- tick-events
  [ctx trace-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :tags #{[:tick trace-id]}})))

(defn- tick-evidence
  [ctx trace-id]
  (let [events (tick-events ctx trace-id)
        started (first (filter #(= :sheet/tree-tick-started (:event/type %)) events))
        completed (last (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                                      (not= :running (:root-status %)))
                                events))
        failed-node (first (filter #(and (= :sheet/node-execution-completed
                                                (:event/type %))
                                         (= :failure (:status %)))
                                   events))
        rejected-concept-drafts?
        (boolean
         (some #(and (= :sheet/execution-value-rejected (:event/type %))
                     (= :concept-drafts (:key %)))
               events))]
    (when (and started completed)
      (let [relationship-completions
            (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                           (= :success (:status %))
                           (some #{:relationship-drafts} (:write-keys %)))
                     events)
            relationship-values
            (when (= 1 (count relationship-completions))
              (orc/value-log-resolve-writes
               ctx (:tenant-id ctx) trace-id
               (first relationship-completions)))]
       {:parent-tick-id (:parent-tick-id started)
       :root-status (:root-status completed)
       :started-at (str (:event/timestamp started))
       :completed-at (str (:event/timestamp completed))
       :failed-node (when failed-node
                      {:node-id (:node-id failed-node)
                       :reason (:error failed-node)
                       :failed-at (str (:event/timestamp failed-node))})
       :rejected-concept-drafts? rejected-concept-drafts?
       :relationship-output-count (count relationship-completions)
       :values (let [bb (orc/get-tick-blackboard ctx trace-id)]
                 (cond-> (orc/value-log-resolve-values
                          ctx (:tenant-id ctx) trace-id bb (keys bb))
                   relationship-values
                   (assoc :relationship-drafts
                          (:relationship-drafts relationship-values))))}))))

(declare output-write-event)

(defn- bounded-intake-tick-evidence
  "Read terminal extraction scope separately from its possibly corrupt output."
  [ctx trace-id]
  (let [events (tick-events ctx trace-id)
        started (first (filter #(= :sheet/tree-tick-started (:event/type %))
                               events))
        completed (last (filter #(and (= :sheet/tree-tick-completed
                                          (:event/type %))
                                      (not= :running (:root-status %)))
                                events))
        failed-node (first (filter #(and (= :sheet/node-execution-completed
                                             (:event/type %))
                                         (= :failure (:status %))) events))
        relationship-completions
        (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                       (= :success (:status %))
                       (some #{:relationship-drafts} (:write-keys %)))
                 events)
        concept-only-completions
        (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                       (= :success (:status %))
                       (some #{:concept-drafts} (:write-keys %))
                       (not (some #{:relationship-drafts} (:write-keys %))))
                 events)]
    (when (and started completed)
      (let [completion (when (= 1 (count relationship-completions))
                         (first relationship-completions))
            write-event (when completion
                          (output-write-event ctx trace-id completion
                                              :relationship-drafts))
            scope-resolution
            (try
              {:values
               (orc/value-log-resolve-values
                ctx (:tenant-id ctx) trace-id
                (:blackboard (orc/get-tick-execution-context ctx trace-id))
                [:source-pass-id :container-key])}
              (catch Throwable error {:error error}))
            relationship-resolution
            (when completion
              (try
                {:values (orc/value-log-resolve-writes
                          ctx (:tenant-id ctx) trace-id completion)}
                (catch Throwable error {:error error})))
            concept-only-resolution
            (when (= 1 (count concept-only-completions))
              (try
                {:values (orc/value-log-resolve-writes
                          ctx (:tenant-id ctx) trace-id
                          (first concept-only-completions))}
                (catch Throwable error {:error error})))]
        {:parent-tick-id (:parent-tick-id started)
         :root-status (:root-status completed)
         :started-at (str (:event/timestamp started))
         :completed-at (str (:event/timestamp completed))
         :failed-node (when failed-node
                        {:node-id (:node-id failed-node)
                         :reason (:error failed-node)
                         :failed-at (str (:event/timestamp failed-node))})
         :rejected-concept-drafts?
         (boolean
          (some #(and (= :sheet/execution-value-rejected (:event/type %))
                      (= :concept-drafts (:key %))) events))
         :relationship-output-count (count relationship-completions)
         :relationship-completion completion
         :relationship-write-event write-event
         :scope-hydration-error (:error scope-resolution)
         :inputs-content-hash
         (get-in started [:execution-request :inputs-content-hash])
         :relationship-hydration-error (:error relationship-resolution)
         :values (cond-> (:values scope-resolution)
                   (:values concept-only-resolution)
                   (merge (:values concept-only-resolution))
                   (:values relationship-resolution)
                   (merge (:values relationship-resolution)))}))))

(def ^:private canonical-payload-prefix "base64:nippy-canonical-v1:")

(defn- relationship-invalidity [draft]
  (cond
    (not (contains? draft :source-uri)) :missing-source
    (not (contains? draft :target-uri)) :missing-target
    (not (contains? draft :predicate)) :missing-predicate
    (not (nonblank? (:source-uri draft))) :invalid-source
    (not (nonblank? (:target-uri draft))) :invalid-target
    (not (nonblank? (:predicate draft))) :invalid-predicate
    :else nil))

(defn- attributed-relationship-event
  [run pass-id container-key trace-id attempt-id command-id recorded-at
   ordinal draft]
  (let [bytes (orc/canonical-content-bytes draft)
        invalidity (relationship-invalidity draft)
        relationship-draft-id
        (stable-uuid-from
         (str "attributed-relationship-draft:" attempt-id ":" ordinal))]
    (->event
     {:type :ontology/attributed-relationship-draft-recorded
      :tags #{[:ontology (:ontology-id run)]
              [:evolution-run (:run-id run)]
              [:source-pass pass-id]
              [:tick trace-id]
              [:container-extraction-attempt attempt-id]
              [:relationship-draft relationship-draft-id]
              [:container-attempt-command command-id]}
      :body {:relationship-draft-id relationship-draft-id
             :ontology-id (:ontology-id run)
             :run-id (:run-id run)
             :pass-id pass-id
             :attempt-id attempt-id
             :container-key container-key
             :execution-trace-id trace-id
             :authored-ordinal ordinal
             :canonical-payload
             (str canonical-payload-prefix
                  (.encodeToString (Base64/getEncoder) bytes))
             :payload-hash (orc/canonical-content-hash draft)
             :well-formed (nil? invalidity)
             :invalidity-reason invalidity
             :recorded-at recorded-at}})))

(defn- extraction-attempt-events
  [ctx pass-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types #{:ontology/container-extraction-attempt-recorded}
                  :tags #{[:source-pass pass-id]}})))

(defn- execution-failure-event
  [ctx run-id stage trace-id node-id]
  (let [failure-id (stable-uuid-from
                    (str "execution-failure:" run-id ":" stage ":"
                         trace-id ":" node-id))]
    (event-with-tag
     ctx :ontology/execution-failure-recorded
     [:execution-failure failure-id])))

(defcommand :ontology record-pre-attempt-execution-failure
  "Record exact failed-node evidence for source-scoped work before a Container
   attempt exists."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id stage execution-trace-id failed-node-id]
     command-id :command/id} :command
    :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        evidence (tick-evidence ctx execution-trace-id)
        failed-node (:failed-node evidence)
        failure-id (stable-uuid-from
                    (str "execution-failure:" (:run-id pass) ":" stage ":"
                         execution-trace-id ":" failed-node-id))
        existing-command
        (event-with-tag ctx :ontology/execution-failure-recorded
                        [:execution-failure-command command-id])
        existing-failure
        (when run
          (execution-failure-event ctx (:run-id pass) stage
                                   execution-trace-id failed-node-id))]
    (cond
      (and existing-command
           (= {:pass-id pass-id :stage stage
               :execution-trace-id execution-trace-id
               :failed-node-id failed-node-id}
              (select-keys existing-command
                           [:pass-id :stage :execution-trace-id
                            :failed-node-id])))
      {:command-result/events []
       :command-result/data {:run-id (:run-id existing-command)
                             :pass-id pass-id}}

      existing-command
      (anomaly ::anom/conflict
               "Execution failure command identity belongs to different facts")

      (nil? pass)
      (anomaly ::anom/not-found (str "Source pass not found: " pass-id))

      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " (:run-id pass)))

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict
               "Only a running Evolution run can record an Execution failure")

      (contains? (:completed-stages run) stage)
      (anomaly ::anom/conflict
               "A completed Evolution stage cannot record a later failure")

      (not (linked-child-trace? ctx execution-trace-id
                                (:execution-trace-id run)))
      (anomaly ::anom/conflict
               "Execution trace is not a child of this Evolution run")

      (not= pass-id (:source-pass-id (:values evidence)))
      (anomaly ::anom/conflict "Child Source-pass evidence does not match")

      (not= stage (:evolution-stage (:values evidence)))
      (anomaly ::anom/conflict "Child Evolution-stage evidence does not match")

      (or (nil? failed-node)
          (not= failed-node-id (:node-id failed-node)))
      (anomaly ::anom/conflict "Exact failed-node evidence does not match")

      existing-failure
      (anomaly ::anom/conflict "Execution failure already exists")

      :else
      (let [failure-body {:failure-id failure-id
                          :ontology-id (:ontology-id run)
                          :run-id (:run-id pass)
                          :pass-id pass-id
                          :attempt-id nil
                          :stage stage
                          :execution-trace-id execution-trace-id
                          :failed-node-id failed-node-id
                          :reason (:reason failed-node)
                          :failed-at (:failed-at failed-node)}
            stage-failure-id
            (stable-uuid-from (str "evolution-stage-failure:" failure-id))
            mandatory? (contains? (:mandatory-stages run) stage)]
        {:command-result/events
         (cond->
          [(->event
            {:type :ontology/execution-failure-recorded
             :tags #{[:ontology (:ontology-id run)]
                     [:evolution-run (:run-id pass)]
                     [:source-pass pass-id]
                     [:tick execution-trace-id]
                     [:execution-failure failure-id]
                     [:execution-failure-command command-id]}
             :body failure-body})
           (->event
            {:type :ontology/evolution-stage-failed
             :tags #{[:ontology (:ontology-id run)]
                     [:evolution-run (:run-id pass)]
                     [:source-pass pass-id]
                     [:tick execution-trace-id]
                     [:execution-failure failure-id]
                     [:evolution-stage-failure stage-failure-id]}
             :body failure-body})]
           mandatory?
           (conj
            (->event
             {:type :ontology/evolution-root-failure-requested
              :tags #{[:ontology (:ontology-id run)]
                      [:evolution-run (:run-id pass)]
                      [:tick (:execution-trace-id run)]
                      [:execution-failure failure-id]
                      [:evolution-root-failure-request failure-id]}
              :body {:run-id (:run-id pass)
                     :failure-id failure-id
                     :stage stage
                     :execution-trace-id (:execution-trace-id run)
                     :failure-execution-trace-id execution-trace-id
                     :requested-at (now-str)}}))
           (not mandatory?)
           (conj
            (->event
             {:type :ontology/optional-stage-degraded
              :tags #{[:ontology (:ontology-id run)]
                      [:evolution-run (:run-id pass)]
                      [:execution-failure failure-id]
                      [:optional-stage-degradation failure-id]}
              :body {:run-id (:run-id pass)
                     :failure-id failure-id
                     :stage stage
                     :degraded-at (now-str)}})))
         :command-result/data {:run-id (:run-id pass) :pass-id pass-id}
         :command-result/cas
         {:types #{:ontology/execution-failure-recorded
                   :ontology/evolution-stage-failed
                   :ontology/evolution-stage-completed
                   :ontology/evolution-run-terminal}
          :tags #{[:evolution-run (:run-id pass)]}
          :predicate-fn
          (fn [existing]
            (let [events (into [] existing)]
              (and (not-any? #(= :ontology/evolution-run-terminal
                                 (:event/type %)) events)
                   (not-any? #(and (= :ontology/evolution-stage-completed
                                      (:event/type %))
                                   (= stage (:stage %)))
                             events)
                   (not-any? #(or (contains? (:event/tags %)
                                            [:execution-failure failure-id])
                                  (contains? (:event/tags %)
                                             [:evolution-stage-failure
                                              stage-failure-id]))
                             events))))}}))))

(defn- extraction-wave-event
  [ctx frontier-id]
  (event-with-tag ctx :ontology/extraction-wave-reconciled
                  [:extraction-wave frontier-id]))

(defn- attempt-event-by-id [ctx attempt-id]
  (event-with-tag ctx :ontology/container-extraction-attempt-recorded
                  [:container-extraction-attempt attempt-id]))

(defcommand :ontology request-container-extraction-retry
  "Persist one retry cause for a failed Container attempt below its per-key
   ceiling. The cause is the crash-safe handoff to child execution."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id attempt-id] command-id :command/id} :command :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        attempt (attempt-event-by-id ctx attempt-id)
        attempts (when pass (extraction-attempt-events ctx pass-id))
        container-attempts
        (when attempt
          (filter #(= (:container-key attempt) (:container-key %)) attempts))
        successful-container-attempt?
        (some #(= :succeeded (:outcome %)) container-attempts)
        failure (event-with-tag ctx :ontology/execution-failure-recorded
                                [:container-extraction-attempt attempt-id])
        stage-failure-id
        (stable-uuid-from (str "evolution-stage-failure:" attempt-id))
        existing-stage-failure
        (event-with-tag ctx :ontology/evolution-stage-failed
                        [:evolution-stage-failure stage-failure-id])
        existing-command
        (event-with-tag ctx :ontology/container-extraction-retry-requested
                        [:container-retry-command command-id])
        existing-cause
        (event-with-tag ctx :ontology/container-extraction-retry-requested
                        [:container-retry attempt-id])]
    (cond
      (and existing-command (= attempt-id (:prior-attempt-id existing-command)))
      {:command-result/events []
       :command-result/data {:run-id (:run-id existing-command)
                             :pass-id pass-id}}

      existing-command
      (anomaly ::anom/conflict "Container retry command belongs to different facts")

      (or (nil? pass) (nil? run) (nil? attempt))
      (anomaly ::anom/not-found "Container retry evidence was not found")

      (not= (:run-id pass) (:run-id attempt))
      (anomaly ::anom/conflict "Container retry attempt is outside the Source pass")

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Only a running Evolution run can retry extraction")

      (not= :failed (:outcome attempt))
      (anomaly ::anom/conflict "Only a failed Container attempt can be retried")

      (nil? failure)
      (anomaly ::anom/conflict "A failed Container attempt requires its Execution failure")

      successful-container-attempt?
      {:command-result/events []
       :command-result/data {:run-id (:run-id pass) :pass-id pass-id}}

      existing-stage-failure
      {:command-result/events []
       :command-result/data {:run-id (:run-id pass) :pass-id pass-id}}

      (>= (count container-attempts)
          (:max-container-extraction-attempts run))
      (let [failed-attempts [(last (filter #(= :failed (:outcome %))
                                           container-attempts))]
            frontier-id
            (stable-uuid-from
             (str "extraction-ceiling-frontier:" pass-id ":"
                  (:container-key attempt) ":"
                  (str/join "," (sort (map :attempt-id failed-attempts)))))
            mandatory? (contains? (:mandatory-stages run) :extraction)
            events
            (mapcat
             (fn [failed-attempt]
               (let [failed-attempt-id (:attempt-id failed-attempt)
                     linked-failure
                     (event-with-tag
                      ctx :ontology/execution-failure-recorded
                      [:container-extraction-attempt failed-attempt-id])
                     failure-id (:failure-id linked-failure)
                     stage-failure-id
                     (stable-uuid-from
                      (str "evolution-stage-failure:" failed-attempt-id))
                     stage-event
                     (->event
                      {:type :ontology/evolution-stage-failed
                       :tags #{[:ontology (:ontology-id run)]
                               [:evolution-run (:run-id pass)]
                               [:source-pass pass-id]
                               [:execution-failure failure-id]
                               [:evolution-stage-failure stage-failure-id]
                               [:extraction-ceiling-frontier frontier-id]}
                       :body {:ontology-id (:ontology-id run)
                              :failure-id failure-id
                              :run-id (:run-id pass)
                              :pass-id pass-id
                              :attempt-id failed-attempt-id
                              :stage :extraction
                              :execution-trace-id
                              (:execution-trace-id failed-attempt)
                              :failed-node-id (:failed-node-id linked-failure)
                              :reason (:reason linked-failure)
                              :failed-at (:failed-at linked-failure)}})
                     policy-event
                     (if mandatory?
                       (->event
                        {:type :ontology/evolution-root-failure-requested
                         :tags #{[:ontology (:ontology-id run)]
                                 [:evolution-run (:run-id pass)]
                                 [:tick (:execution-trace-id run)]
                                 [:execution-failure failure-id]
                                 [:evolution-root-failure-request failure-id]
                                 [:extraction-ceiling-frontier frontier-id]}
                         :body {:run-id (:run-id pass)
                                :failure-id failure-id
                                :stage :extraction
                                :execution-trace-id (:execution-trace-id run)
                                :failure-execution-trace-id
                                (:execution-trace-id failed-attempt)
                                :requested-at (now-str)}})
                       (->event
                        {:type :ontology/optional-stage-degraded
                         :tags #{[:ontology (:ontology-id run)]
                                 [:evolution-run (:run-id pass)]
                                 [:execution-failure failure-id]
                                 [:optional-stage-degradation failure-id]
                                 [:extraction-ceiling-frontier frontier-id]}
                         :body {:run-id (:run-id pass)
                                :failure-id failure-id
                                :stage :extraction
                                :degraded-at (now-str)}}))]
                 [stage-event policy-event]))
             failed-attempts)]
        {:command-result/events
         (vec events)
         :command-result/data {:run-id (:run-id pass) :pass-id pass-id}
         :command-result/cas
         {:types #{:ontology/evolution-stage-failed}
          :tags #{[:extraction-ceiling-frontier frontier-id]}
          :predicate-fn
          (fn [existing]
            (empty? (into [] existing)))}})

      existing-cause
      (anomaly ::anom/conflict "Container extraction retry already exists")

      :else
      {:command-result/events
       [(->event
         {:type :ontology/container-extraction-retry-requested
          :tags #{[:ontology (:ontology-id run)]
                  [:evolution-run (:run-id pass)]
                  [:source-pass pass-id]
                  [:container-retry attempt-id]
                  [:container-retry-command command-id]}
          :body {:ontology-id (:ontology-id run)
                 :run-id (:run-id pass)
                 :pass-id pass-id
                 :container-key (:container-key attempt)
                 :prior-attempt-id attempt-id
                 :prior-execution-trace-id (:execution-trace-id attempt)
                 :requested-at (now-str)}})]
       :command-result/data {:run-id (:run-id pass) :pass-id pass-id}
       :command-result/cas
       {:types #{:ontology/container-extraction-retry-requested
                 :ontology/evolution-run-terminal}
        :tags #{[:evolution-run (:run-id pass)]}
        :predicate-fn
        (fn [existing]
          (let [events (into [] existing)]
            (and (not-any? #(= :ontology/evolution-run-terminal
                               (:event/type %)) events)
                 (not-any? #(contains? (:event/tags %)
                                       [:container-retry attempt-id])
                           events))))}})))

(defcommand :ontology reconcile-zero-draft-extraction-wave
  "Turn one immutable all-success/zero-draft frontier into either bounded
   recovery causes or the existing empty-extraction Source refusal."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id frontier-attempt-ids]} :command :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        attempts (when pass (extraction-attempt-events ctx pass-id))
        current-frontier (->> attempts (map :attempt-id) sort vec)
        frontier-attempts (mapv #(attempt-event-by-id ctx %) frontier-attempt-ids)
        all-zero-success?
        (and (seq frontier-attempts)
             (every? some? frontier-attempts)
             (every? #(and (= :succeeded (:outcome %))
                           (zero? (:drafts-produced %)))
                     frontier-attempts))
        count-for (fn [attempt]
                    (count (filter #(= (:container-key attempt)
                                       (:container-key %)) attempts)))
        recoverable? (and all-zero-success?
                          (every? #(< (count-for %)
                                      (:max-container-extraction-attempts run))
                                  frontier-attempts))
        exhausted? (and all-zero-success?
                        (every? #(>= (count-for %)
                                     (:max-container-extraction-attempts run))
                                frontier-attempts))
        refusal-id (stable-uuid-from (str "empty-extraction-refusal:" pass-id))]
    (cond
      (or (nil? pass) (nil? run))
      (anomaly ::anom/not-found "Zero-draft wave scope was not found")

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Only a running Evolution run can recover extraction")

      (not= current-frontier (vec frontier-attempt-ids))
      (anomaly ::anom/conflict "Extraction wave frontier is stale")

      (not all-zero-success?)
      {:command-result/events []
       :command-result/data {:run-id (:run-id pass) :pass-id pass-id}}

      recoverable?
      (let [events
            (mapv
             (fn [attempt]
               (->event
                {:type :ontology/container-extraction-recovery-requested
                 :tags #{[:ontology (:ontology-id run)]
                         [:evolution-run (:run-id pass)]
                         [:source-pass pass-id]
                         [:container-recovery (:attempt-id attempt)]}
                 :body {:ontology-id (:ontology-id run)
                        :run-id (:run-id pass)
                        :pass-id pass-id
                        :container-key (:container-key attempt)
                        :prior-attempt-id (:attempt-id attempt)
                        :prior-execution-trace-id (:execution-trace-id attempt)
                        :requested-at (now-str)}}))
             frontier-attempts)]
        {:command-result/events events
         :command-result/data {:run-id (:run-id pass) :pass-id pass-id}
         :command-result/cas
         {:types #{:ontology/container-extraction-recovery-requested
                   :ontology/evolution-run-terminal}
          :tags #{[:evolution-run (:run-id pass)]}
          :predicate-fn
          (fn [existing]
            (let [events* (into [] existing)]
              (and (not-any? #(= :ontology/evolution-run-terminal
                                 (:event/type %)) events*)
                   (every? (fn [attempt]
                             (not-any? #(contains? (:event/tags %)
                                                  [:container-recovery
                                                   (:attempt-id attempt)])
                                       events*))
                           frontier-attempts))))}})

      exhausted?
      (let [evidence (tick-evidence ctx (:execution-trace-id (last frontier-attempts)))
            model-spec (get-in evidence [:values :model-spec])]
        {:command-result/events
         [(->event
           {:type :ontology/source-refused
            :tags #{[:ontology (:ontology-id run)]
                    [:evolution-run (:run-id pass)]
                    [:source-pass pass-id]
                    [:source-refusal refusal-id]}
            :body {:ontology-id (:ontology-id run)
                   :run-id (:run-id pass)
                   :pass-id pass-id
                   :source-id (source-identity/source-id (:source pass))
                   :reason :empty-extraction
                   :evidence {:declared-entity-types
                              (mapv :type (:entity-types model-spec))
                              :detail "Bounded Container extraction recovery completed successfully but authored no schema-valid drafts."}
                   :reask-count 1
                   :refused-at (now-str)}})]
         :command-result/data {:run-id (:run-id pass) :pass-id pass-id}
         :command-result/cas
         {:types #{:ontology/source-refused
                   :ontology/evolution-run-terminal}
          :tags #{[:evolution-run (:run-id pass)]}
          :predicate-fn
          (fn [existing]
            (let [events (into [] existing)]
              (and (not-any? #(= :ontology/evolution-run-terminal
                                 (:event/type %)) events)
                   (not-any? #(contains? (:event/tags %)
                                         [:source-refusal refusal-id])
                             events))))}})

      :else
      (anomaly ::anom/conflict
               "Zero-draft wave has inconsistent per-Container attempt counts"))))

(defn- attributed-child-terminal?
  [ctx root-trace-id pass-id selected-container-keys started]
  (let [trace-id (:tick-id started)]
    (if-not (linked-child-trace? ctx trace-id root-trace-id)
      true
      (let [bb (orc/get-tick-blackboard ctx trace-id)
            values (when (seq bb)
                    (orc/value-log-resolve-values
                     ctx (:tenant-id ctx) trace-id bb
                     [:source-pass-id :container-key]))]
        (or (not (and (= pass-id (:source-pass-id values))
                      (contains? selected-container-keys (:container-key values))))
            (some? (tick-evidence ctx trace-id)))))))

(defn- all-attributed-child-work-terminal?
  [ctx run pass]
  (let [started (into []
                      (es/read (:event-store ctx)
                               {:tenant-id (:tenant-id ctx)
                                :types #{:sheet/tree-tick-started}}))]
    (every? #(attributed-child-terminal?
              ctx (:execution-trace-id run) (:pass-id pass)
              (set (:selected-containers pass)) %)
            started)))

(declare extraction-intake-failure-event
         intake-recovery-event
         stable-producer-input-container-id
         producer-input-evidence-limits
         valid-producer-input-evidence-limits?
         immutable-value-corruption?)

(defcommand :ontology reconcile-container-extraction-attempt
  "Derive one Container attempt from exact durable child evidence."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id container-key execution-trace-id]
     command-id :command/id} :command
    :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        evidence (delay (bounded-intake-tick-evidence ctx execution-trace-id))
        values (delay (:values @evidence))
        attempts (when pass (extraction-attempt-events ctx pass-id))
        tuple-id (stable-uuid-from
                  (str "container-extraction-attempt:" pass-id ":"
                       container-key ":" execution-trace-id))
        existing-command (event-with-tag
                          ctx :ontology/container-extraction-attempt-recorded
                          [:container-attempt-command command-id])
        existing-tuple (event-with-tag
                        ctx :ontology/container-extraction-attempt-recorded
                        [:container-extraction-attempt tuple-id])
        per-key-count (count (filter #(= container-key (:container-key %)) attempts))
        drafts (delay (get @values :concept-drafts))
        drafts-valid? (delay (m/validate schemas/concept-drafts-schema @drafts))
        hydration-error (delay (:relationship-hydration-error @evidence))
        scope-hash-valid?
        (delay
          (= (:inputs-content-hash @evidence)
             (orc/canonical-content-hash
              {:source-pass-id pass-id :container-key container-key})))
        limits (producer-input-evidence-limits ctx)
        failed-node (delay (:failed-node @evidence))
        failed? (delay (= :failure (:root-status @evidence)))
        successful? (delay (= :success (:root-status @evidence)))]
    (cond
      (and existing-command
           (= {:pass-id pass-id :container-key container-key
               :execution-trace-id execution-trace-id}
              (select-keys existing-command
                           [:pass-id :container-key :execution-trace-id])))
      {:command-result/events []
       :command-result/data {:run-id (:run-id existing-command)
                             :pass-id (:pass-id existing-command)}}

      existing-command
      (anomaly ::anom/conflict
               "Container attempt command identity belongs to different facts")

      (nil? pass)
      (anomaly ::anom/not-found (str "Source pass not found: " pass-id))

      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " (:run-id pass)))

      existing-tuple
      (if (= {:pass-id pass-id :container-key container-key
              :execution-trace-id execution-trace-id}
             (select-keys existing-tuple
                          [:pass-id :container-key :execution-trace-id]))
        (let [attempt (some #(when (= tuple-id (:attempt-id %)) %)
                            (:extraction-attempts pass))]
          {:command-result/events []
           :command-result/data
           {:run-id (:run-id existing-tuple)
            :pass-id pass-id
            :attempt attempt
            :attributed-relationship-drafts
            (filterv #(= tuple-id (:attempt %))
                     (rm/get-attributed-relationship-drafts
                      ctx (:run-id existing-tuple)))}})
        (anomaly ::anom/conflict "Container extraction attempt already exists"))

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Only a running Evolution run can record an attempt")

      (not (:selection-recorded pass))
      (anomaly ::anom/conflict "Container selection has not been recorded")

      (not (some #{container-key} (:selected-containers pass)))
      (anomaly ::anom/conflict "Container key is not in the accepted selection")

      (nil? @evidence)
      (anomaly ::anom/conflict "Execution trace is missing or nonterminal")

      (not (or @successful? (and @failed? @failed-node)))
      (anomaly ::anom/unsupported
               "Container failure requires exact failed-node evidence")

      (:rejected-concept-drafts? @evidence)
      (anomaly ::anom/incorrect
               "Schema-rejected authored drafts cannot become an attempt")

      (not (linked-child-trace? ctx execution-trace-id
                                (:execution-trace-id run)))
      (anomaly ::anom/conflict
               "Execution trace is not a child of this Evolution run")

      (not (or (= pass-id (:source-pass-id @values))
               @scope-hash-valid?))
      (anomaly ::anom/conflict "Child Source-pass evidence does not match")

      (not (or (= container-key (:container-key @values))
               @scope-hash-valid?))
      (anomaly ::anom/conflict "Child Container-key evidence does not match")

      (not (valid-producer-input-evidence-limits? limits))
      (anomaly ::anom/incorrect
               "Producer-input evidence limits must be positive integers and intake must not be smaller than occurrence")

      (and @hydration-error
           (not (immutable-value-corruption? @hydration-error)))
      (anomaly ::anom/unavailable
               (str "Container Relationship output evidence is unavailable: "
                    (.getMessage ^Throwable @hydration-error)))

      (and @successful? (nil? @hydration-error) (not @drafts-valid?))
      (anomaly ::anom/incorrect "Child authored drafts are not schema-valid")

      (>= per-key-count (:max-container-extraction-attempts run))
      (anomaly ::anom/conflict "Container extraction attempt bound is exhausted")

      :else
      (let [recorded-at (now-str)
            corrupt-output? (and @successful?
                                 (some? @hydration-error)
                                 (immutable-value-corruption?
                                  @hydration-error))
            relationship-output?
            (some? (:relationship-completion @evidence))
            raw-relationship-drafts (:relationship-drafts @values)
            relationship-envelope-valid?
            (and relationship-output?
                 (vector? raw-relationship-drafts)
                 (every? map? raw-relationship-drafts))
            relationship-occurrence-sizes
            (when relationship-envelope-valid?
              (mapv (comp alength orc/canonical-content-bytes)
                    raw-relationship-drafts))
            relationship-intake-size
            (when relationship-occurrence-sizes
              (reduce + 0 relationship-occurrence-sizes))
            intake-failure-reason
            (when (and @successful?
                       (or relationship-output? corrupt-output?))
              (cond
                corrupt-output? :immutable-evidence-corrupt
                (not relationship-envelope-valid?) :invalid-output-envelope
                (some #(> % (:max-occurrence-bytes limits))
                      relationship-occurrence-sizes)
                :occurrence-too-large
                (> relationship-intake-size (:max-intake-bytes limits))
                :intake-too-large))
            relationship-drafts (if (and @successful?
                                         (nil? intake-failure-reason))
                                  raw-relationship-drafts
                                  [])
            attempt-event
            (->event
             {:type :ontology/container-extraction-attempt-recorded
              :tags #{[:ontology (:ontology-id run)]
                      [:evolution-run (:run-id pass)]
                      [:source-pass pass-id]
                      [:tick execution-trace-id]
                      [:container-extraction-attempt tuple-id]
                      [:container-attempt-command command-id]}
              :body {:attempt-id tuple-id
                     :ontology-id (:ontology-id run)
                     :run-id (:run-id pass)
                     :pass-id pass-id
                     :container-key container-key
                     :execution-trace-id execution-trace-id
                     :outcome (if @failed? :failed :succeeded)
                     :drafts-produced (if (or @failed? intake-failure-reason)
                                        0 (count @drafts))
                     :failure-reason (when @failed? (:reason @failed-node))
                     :started-at (:started-at @evidence)
                     :completed-at (:completed-at @evidence)}})
            relationship-events
            (mapv #(attributed-relationship-event
                    run pass-id container-key execution-trace-id tuple-id
                    command-id recorded-at %1 %2)
                  (range) relationship-drafts)
            intake-failure-event
            (when intake-failure-reason
              (let [write-event (:relationship-write-event @evidence)]
                (extraction-intake-failure-event
                 run pass-id tuple-id container-key execution-trace-id
                 (:relationship-completion @evidence) write-event
                 intake-failure-reason
                 (cond
                   corrupt-output?
                   (when-let [byte-size
                              (get-in write-event
                                      [:value-reference :byte-size])]
                     {:value-source-bytes byte-size})

                   (contains? #{:occurrence-too-large :intake-too-large}
                              intake-failure-reason)
                   {:occurrence-bytes relationship-occurrence-sizes
                    :intake-bytes relationship-intake-size}

                   :else nil)
                 limits)))
            container-id
            (stable-producer-input-container-id pass-id container-key)
            unresolved-extraction-failures
            (when (and @successful? (nil? intake-failure-reason))
              (filterv
               #(and (= pass-id (:pass %))
                     (= :extraction-output (:intake-kind %))
                     (empty? (:recoveries %))
                     (when-let [failure-event
                                (event-with-tag
                                 ctx
                                 :ontology/producer-input-intake-failure-recorded
                                 [:producer-input-intake-failure
                                  (:intake-failure-id %)])]
                       (contains? (:event/tags failure-event)
                                  [:producer-input-container container-id])))
               (rm/get-producer-input-intake-failures ctx (:run-id pass))))
            recovery-events
            (mapv
             #(intake-recovery-event
               run pass-id (:intake-failure-id %) execution-trace-id
               #{[:container-extraction-attempt tuple-id]
                 [:producer-input-container container-id]})
             unresolved-extraction-failures)
            failure-event
            (when @failed?
              (->event
               {:type :ontology/execution-failure-recorded
                :tags #{[:ontology (:ontology-id run)]
                        [:evolution-run (:run-id pass)]
                        [:source-pass pass-id]
                        [:tick execution-trace-id]
                        [:container-extraction-attempt tuple-id]
                        [:execution-failure tuple-id]}
                :body {:failure-id tuple-id
                       :ontology-id (:ontology-id run)
                       :run-id (:run-id pass)
                       :pass-id pass-id
                       :attempt-id tuple-id
                       :stage :extraction
                       :execution-trace-id execution-trace-id
                       :failed-node-id (:node-id @failed-node)
                       :reason (:reason @failed-node)
                       :failed-at (:failed-at @failed-node)}}))
            ceiling-reached?
            (and @failed?
                 (= (inc per-key-count)
                    (:max-container-extraction-attempts run))
                 (not-any? #(= :succeeded (:outcome %))
                           (filter #(= container-key (:container-key %)) attempts)))
            stage-failure-id
            (stable-uuid-from (str "evolution-stage-failure:" tuple-id))
            stage-event
            (when ceiling-reached?
              (->event
               {:type :ontology/evolution-stage-failed
                :tags #{[:ontology (:ontology-id run)]
                        [:evolution-run (:run-id pass)]
                        [:source-pass pass-id]
                        [:execution-failure tuple-id]
                        [:evolution-stage-failure stage-failure-id]}
                :body {:ontology-id (:ontology-id run)
                       :failure-id tuple-id
                       :run-id (:run-id pass)
                       :pass-id pass-id
                       :attempt-id tuple-id
                       :stage :extraction
                       :execution-trace-id execution-trace-id
                       :failed-node-id (:node-id @failed-node)
                       :reason (:reason @failed-node)
                       :failed-at (:failed-at @failed-node)}}))
            policy-event
            (when ceiling-reached?
              (if (contains? (:mandatory-stages run) :extraction)
                (->event
                 {:type :ontology/evolution-root-failure-requested
                  :tags #{[:ontology (:ontology-id run)]
                          [:evolution-run (:run-id pass)]
                          [:tick (:execution-trace-id run)]
                          [:execution-failure tuple-id]
                          [:evolution-root-failure-request tuple-id]}
                  :body {:run-id (:run-id pass)
                         :failure-id tuple-id
                         :stage :extraction
                         :execution-trace-id (:execution-trace-id run)
                         :failure-execution-trace-id execution-trace-id
                         :requested-at (now-str)}})
                (->event
                 {:type :ontology/optional-stage-degraded
                  :tags #{[:ontology (:ontology-id run)]
                          [:evolution-run (:run-id pass)]
                          [:execution-failure tuple-id]
                          [:optional-stage-degradation tuple-id]}
                  :body {:run-id (:run-id pass)
                         :failure-id tuple-id
                         :stage :extraction
                         :degraded-at (now-str)}})))]
      {:command-result/events
       (cond-> (into (cond-> [attempt-event]
                       intake-failure-event (conj intake-failure-event)
                       (seq recovery-events) (into recovery-events))
                     relationship-events)
         failure-event (conj failure-event)
         stage-event (conj stage-event)
         policy-event (conj policy-event))
       :command-result/data {:run-id (:run-id pass) :pass-id pass-id
                             :execution-trace-id execution-trace-id}
       :command-result/cas
       {:types #{:ontology/container-extraction-attempt-recorded
                 :ontology/producer-input-intake-failure-recorded
                 :ontology/producer-input-intake-recovery-recorded
                 :ontology/evolution-run-terminal}
        :tags #{[:evolution-run (:run-id pass)]}
        :predicate-fn
        (fn [existing]
          (let [events (into [] existing)
                attempt-events (filter #(= :ontology/container-extraction-attempt-recorded
                                            (:event/type %)) events)
                recovery-failure-ids
                (set (map :intake-failure-id
                          unresolved-extraction-failures))]
            (and (not-any? #(= :ontology/evolution-run-terminal (:event/type %)) events)
                 (not-any? #(contains? (:event/tags %)
                                       [:container-extraction-attempt tuple-id])
                           attempt-events)
                 (< (count (filter #(and (= pass-id (:pass-id %))
                                         (= container-key (:container-key %)))
                                   attempt-events))
                    (:max-container-extraction-attempts run))
                 (not-any?
                  #(and (= :ontology/producer-input-intake-recovery-recorded
                            (:event/type %))
                         (contains? recovery-failure-ids (:failure-id %)))
                  events))))}}))))

(defcommand :ontology reconcile-extraction-wave
  "Emit the pass-owned aggregation stimulus once every selected Container has
   an attempt and every attributed child tick is terminal."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id]} :command :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        attempts (when pass (extraction-attempt-events ctx pass-id))
        frontier-attempt-ids (->> attempts (map :attempt-id) sort vec)
        frontier-id (stable-uuid-from
                     (str "extraction-wave:" pass-id ":"
                          (str/join "," frontier-attempt-ids)))
        existing-wave (extraction-wave-event ctx frontier-id)]
    (cond
      existing-wave
      {:command-result/events []
       :command-result/data {:run-id (:run-id existing-wave) :pass-id pass-id}}

      (nil? pass)
      (anomaly ::anom/not-found (str "Source pass not found: " pass-id))

      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " (:run-id pass)))

      (not (:selection-recorded pass))
      (anomaly ::anom/conflict "Container selection has not been recorded")

      (not (every? (fn [selected-key]
                     (some #(= selected-key (:container-key %)) attempts))
                   (:selected-containers pass)))
      (anomaly ::anom/conflict "Not every selected Container has an attempt")

      (not (all-attributed-child-work-terminal? ctx run pass))
      (anomaly ::anom/conflict "Attributed Container child work is still running")

      :else
      {:command-result/events
       [(->event
         {:type :ontology/extraction-wave-reconciled
          :tags #{[:ontology (:ontology-id run)]
                  [:evolution-run (:run-id pass)]
                  [:source-pass pass-id]
                  [:extraction-wave frontier-id]}
          :body {:ontology-id (:ontology-id run)
                 :run-id (:run-id pass)
                 :pass-id pass-id
                 :frontier-attempt-ids frontier-attempt-ids
                 :reconciled-at (now-str)}})]
       :command-result/data {:run-id (:run-id pass) :pass-id pass-id}
       :command-result/cas
        {:types #{:ontology/extraction-wave-reconciled}
         :tags #{[:source-pass pass-id]}
        :predicate-fn
        (fn [existing]
          (not-any? #(contains? (:event/tags %)
                                [:extraction-wave frontier-id])
                    (into [] existing)))}})))

(defcommand :ontology link-evolution-execution
  "Link a running Evolution record to its immutable ORC tick/trace identity."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id execution-trace-id execution-id]} :command
    :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Only a running Evolution run can be linked")

      (some? (:execution-trace-id run))
      (anomaly ::anom/conflict "Evolution run is already linked to an execution")

      (not= execution-trace-id execution-id)
      (anomaly ::anom/incorrect
               "ORC's trace ID is the canonical execution identity")

      (not= execution-trace-id (evolution-trace-id run-id))
      (anomaly ::anom/conflict
               "ORC execution is not owned by this Evolution run")

      (nil? (orc/get-tick ctx execution-trace-id))
      (anomaly ::anom/not-found
               (str "ORC execution not found: " execution-trace-id))

      :else
      (let [link-id (stable-uuid-from
                     (str "evolution-execution-link:"
                          run-id ":" execution-trace-id))]
        {:command-result/events
         [(->event
           {:type :ontology/evolution-execution-linked
            :tags #{[:ontology (:ontology-id run)] [:evolution-run run-id]
                    [:tick execution-trace-id]
                    [:evolution-execution-link link-id]}
            :body {:run-id run-id
                   :execution-trace-id execution-trace-id
                   :execution-id execution-id
                   :linked-at (now-str)}})]
         :command-result/data {:run-id run-id
                               :execution-trace-id execution-trace-id}
         :command-result/cas
         {:types #{:ontology/evolution-execution-linked}
          :tags #{[:evolution-execution-link link-id]}
          :predicate-fn (fn [existing] (empty? (into [] existing)))}}))))

(defcommand :ontology record-evolution-stage
  "Record a completed stage as an append-idempotent set fact on one running
   Evolution record."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id stage]} :command
    :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        passes (when run (rm/get-source-passes ctx run-id))
        run-policy-events
        (when run
          (into []
                (es/read (:event-store ctx)
                         {:tenant-id (:tenant-id ctx)
                          :types #{:ontology/evolution-stage-failed
                                   :ontology/optional-stage-degraded}
                          :tags #{[:evolution-run run-id]}})))
        extraction-guard-failure
        (when (and run (= :extraction stage))
          (cond
            (not-every? :selection-recorded passes) :selection-not-recorded
            (not-every? #(seq (:selected-containers %)) passes)
            :empty-selected-containers
            (not-every?
             (fn [pass]
               (every? (fn [container-key]
                         (some #(and (= container-key (:container-key %))
                                     (= :succeeded (:outcome %)))
                               (:extraction-attempts pass)))
                       (:selected-containers pass)))
             passes)
            :missing-successful-key-attempt
            (not-every? #(all-attributed-child-work-terminal? ctx run %) passes)
            :container-work-not-terminal
            (not-every? #(some (fn [attempt]
                                 (pos? (:drafts-produced attempt)))
                               (:extraction-attempts %))
                        passes)
            :no-positive-draft-attempt
            (not-every? #(nil? (:refusal-reason %)) passes) :source-refusal
            (some #(and (= :ontology/evolution-stage-failed (:event/type %))
                        (= :extraction (:stage %)))
                  run-policy-events)
            :extraction-stage-failure
            (some #(and (= :ontology/optional-stage-degraded (:event/type %))
                        (= :extraction (:stage %)))
                  run-policy-events)
            :optional-degradation))]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict
               "Only a running Evolution run can record a completed stage")

      extraction-guard-failure
      (anomaly ::anom/conflict
               (str "Extraction completion guard failed: "
                    (name extraction-guard-failure)))

      (contains? (:completed-stages run) stage)
      {:command-result/events []
       :command-result/data {:run-id run-id :stage stage}}

      :else
      (let [stage-completion-id
            (stable-uuid-from
             (str "evolution-stage-completion:" run-id ":" stage))]
        {:command-result/events
         [(->event
           {:type :ontology/evolution-stage-completed
            :tags #{[:ontology (:ontology-id run)] [:evolution-run run-id]
                    [:evolution-stage-completion stage-completion-id]}
            :body {:run-id run-id
                   :stage stage
                   :completed-at (now-str)}})]
         :command-result/data {:run-id run-id :stage stage}
         :command-result/cas
         {:types #{:ontology/evolution-stage-completed
                   :ontology/evolution-stage-failed
                   :ontology/optional-stage-degraded}
          :tags #{[:evolution-run run-id]}
          :predicate-fn
          (fn [existing]
            (let [events (into [] existing)]
              (and (not-any? #(and (= :ontology/evolution-stage-completed
                                      (:event/type %))
                                   (= stage (:stage %)))
                             events)
                   (or (not= :extraction stage)
                       (and (not-any? #(and (= :ontology/evolution-stage-failed
                                              (:event/type %))
                                           (= :extraction (:stage %)))
                                         events)
                            (not-any? #(and (= :ontology/optional-stage-degraded
                                              (:event/type %))
                                           (= :extraction (:stage %)))
                                      events))))))}}))))

(defcommand :ontology record-fragmentation-finding
  "Record one immutable, run-owned Fragmentation finding on a running Evolution run."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id identity-scheme confidence evidence]
     finding-id :command/id} :command
    :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        existing (event-with-tag ctx :ontology/fragmentation-finding-recorded
                                 [:fragmentation-finding finding-id])]
    (cond
      (and existing
           (not= {:run-id run-id
                  :identity-scheme identity-scheme
                  :confidence confidence
                  :evidence evidence}
                 (select-keys existing [:run-id :identity-scheme
                                        :confidence :evidence])))
      (anomaly ::anom/conflict
               "Fragmentation finding identity belongs to different immutable data")

      existing
      {:command-result/data
       (select-keys existing [:finding-id :run-id :identity-scheme
                              :confidence :evidence :detected-at])}

      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict
               "Only a running Evolution run can record a Fragmentation finding")

      :else
      (let [detected-at (now-str)]
        {:command-result/events
         [(->event
           {:type :ontology/fragmentation-finding-recorded
            :tags #{[:ontology (:ontology-id run)]
                    [:evolution-run run-id]
                    [:fragmentation-finding finding-id]}
            :body {:finding-id finding-id
                   :run-id run-id
                   :identity-scheme identity-scheme
                   :confidence confidence
                   :evidence evidence
                   :detected-at detected-at}})]
         :command-result/data {:finding-id finding-id
                               :run-id run-id
                               :detected-at detected-at}
         :command-result/cas
         {:types #{:ontology/fragmentation-finding-recorded
                   :ontology/evolution-run-terminal}
          :tags #{[:evolution-run run-id]}
          :predicate-fn
          (fn [events]
            (let [events (into [] events)]
              (and
               (not-any? #(= :ontology/evolution-run-terminal
                              (:event/type %))
                         events)
               (not-any? #(and (= :ontology/fragmentation-finding-recorded
                                   (:event/type %))
                                (= finding-id (:finding-id %)))
                         events))))}}))))

(defcommand :ontology reconcile-evolution-stage-failure
  "Apply mandatory-stage policy to one durable Execution failure."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id failure-id]} :command :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        failure (event-with-tag ctx :ontology/evolution-stage-failed
                                [:execution-failure failure-id])
        request (event-with-tag ctx :ontology/evolution-root-failure-requested
                                [:evolution-root-failure-request failure-id])
        degradation (event-with-tag ctx :ontology/optional-stage-degraded
                                    [:optional-stage-degradation failure-id])
        mandatory? (and run failure
                        (contains? (:mandatory-stages run) (:stage failure)))]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (nil? failure)
      (anomaly ::anom/not-found (str "Evolution stage failure not found: " failure-id))

      (or (not= run-id (:run-id failure))
          (not= failure-id (:failure-id failure)))
      (anomaly ::anom/conflict "Execution failure is outside this Evolution run")

      (and mandatory? request)
      {:command-result/events []
       :command-result/data {:run-id run-id :failure-id failure-id}}

      (and (not mandatory?) degradation)
      {:command-result/events []
       :command-result/data {:run-id run-id :failure-id failure-id}}

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Evolution run is already terminal")

      (and (not mandatory?)
           (contains? (:completed-stages run) (:stage failure)))
      (anomaly ::anom/conflict
               "A completed Evolution stage cannot be degraded")

      (not mandatory?)
      (let [degraded-at (now-str)]
        {:command-result/events
         [(->event
           {:type :ontology/optional-stage-degraded
            :tags #{[:ontology (:ontology-id run)] [:evolution-run run-id]
                    [:execution-failure failure-id]
                    [:optional-stage-degradation failure-id]}
            :body {:run-id run-id
                   :failure-id failure-id
                   :stage (:stage failure)
                   :degraded-at degraded-at}})]
         :command-result/data {:run-id run-id :failure-id failure-id}
         :command-result/cas
         {:types #{:ontology/optional-stage-degraded
                   :ontology/evolution-stage-completed
                   :ontology/evolution-run-terminal}
          :tags #{[:evolution-run run-id]}
          :predicate-fn
          (fn [existing]
            (let [events (into [] existing)]
              (and (not-any? #(= :ontology/evolution-run-terminal
                                 (:event/type %)) events)
                   (not-any? #(and (= :ontology/evolution-stage-completed
                                      (:event/type %))
                                   (= (:stage failure) (:stage %)))
                             events)
                   (not-any? #(contains? (:event/tags %)
                                         [:optional-stage-degradation failure-id])
                             events))))}})

      :else
      (let [requested-at (now-str)]
        {:command-result/events
         [(->event
           {:type :ontology/evolution-root-failure-requested
            :tags #{[:ontology (:ontology-id run)] [:evolution-run run-id]
                    [:tick (:execution-trace-id run)]
                    [:execution-failure failure-id]
                    [:evolution-root-failure-request failure-id]}
            :body {:run-id run-id
                   :failure-id failure-id
                   :stage (:stage failure)
                   :execution-trace-id (:execution-trace-id run)
                   :failure-execution-trace-id (:execution-trace-id failure)
                   :requested-at requested-at}})]
         :command-result/data {:run-id run-id :failure-id failure-id}
         :command-result/cas
         {:types #{:ontology/evolution-root-failure-requested
                   :ontology/evolution-run-terminal}
          :tags #{[:evolution-run run-id]}
          :predicate-fn
          (fn [existing]
            (let [events (into [] existing)]
              (and (not-any? #(= :ontology/evolution-run-terminal
                                 (:event/type %)) events)
                   (not-any? #(contains? (:event/tags %)
                                         [:evolution-root-failure-request
                                          failure-id])
                             events))))}}))))

(defcommand :ontology confirm-evolution-root-failure
  "Confirm one requested mandatory failure from the exact linked terminal root."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id failure-id]} :command :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        request (event-with-tag ctx :ontology/evolution-root-failure-requested
                                [:evolution-root-failure-request failure-id])
        failure (event-with-tag ctx :ontology/evolution-stage-failed
                                [:execution-failure failure-id])
        confirmation
        (event-with-tag ctx :ontology/evolution-root-failure-confirmed
                        [:evolution-root-failure-confirmation failure-id])
        root-trace-id (:execution-trace-id request)
        root-tick (when root-trace-id (orc/get-tick ctx root-trace-id))]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      confirmation
      {:command-result/events []
       :command-result/data {:run-id run-id :failure-id failure-id}}

      (or (nil? request) (nil? failure))
      (anomaly ::anom/conflict "Mandatory root-failure request is not durable")

      (or (not= run-id (:run-id request))
          (not= run-id (:run-id failure))
          (not= root-trace-id (:execution-trace-id run))
          (not= (:execution-trace-id failure)
                (:failure-execution-trace-id request)))
      (anomaly ::anom/conflict "Mandatory root-failure correlation does not match")

      (not (linked-child-trace? ctx (:execution-trace-id failure) root-trace-id))
      (anomaly ::anom/conflict "Execution failure is not linked to the Evolution root")

      (not (and (= :completed (:status root-tick))
                (= :failure (:root-status root-tick))))
      (anomaly ::anom/conflict "Evolution root is not durably failed")

      :else
      (let [confirmed-at (now-str)]
        {:command-result/events
         [(->event
           {:type :ontology/evolution-root-failure-confirmed
            :tags #{[:ontology (:ontology-id run)] [:evolution-run run-id]
                    [:tick root-trace-id] [:execution-failure failure-id]
                    [:evolution-root-failure-confirmation failure-id]}
            :body {:run-id run-id
                   :failure-id failure-id
                   :stage (:stage failure)
                   :execution-trace-id root-trace-id
                   :failure-execution-trace-id (:execution-trace-id failure)
                   :confirmed-at confirmed-at}})]
         :command-result/data {:run-id run-id :failure-id failure-id}
         :command-result/cas
         {:types #{:ontology/evolution-root-failure-confirmed
                   :ontology/evolution-run-terminal}
          :tags #{[:evolution-run run-id]}
          :predicate-fn
          (fn [existing]
            (let [events (into [] existing)]
              (and (not-any? #(= :ontology/evolution-run-terminal
                                 (:event/type %)) events)
                   (not-any? #(contains? (:event/tags %)
                                         [:evolution-root-failure-confirmation
                                          failure-id])
                             events))))}}))))

(defcommand :ontology reserve-evolution-budget
  "Reserve positive spend from one running Evolution parent's enforced ledger.
   The CAS predicate is the authoritative capacity and lifecycle check, so
   concurrent callers cannot overdraw or reserve after terminalization."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id dimension amount execution-trace-id]
     command-id :command/id} :command
    :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        limit (when run (enforced-evolution-budget-limit run dimension))
        existing-total
        (reduce + 0
                (map :amount
                     (filter #(= dimension (:dimension %))
                             (reservation-events ctx run-id))))
        existing-command (reservation-command-event ctx command-id)
        existing-focal
        (some #(when (and (= run-id (:run-id %))
                          (= dimension (:dimension %))
                          (= execution-trace-id (:execution-trace-id %)))
                 %)
              (reservation-events ctx run-id))
        same-command-facts?
        (= {:run-id run-id
            :dimension dimension
            :amount amount
            :execution-trace-id execution-trace-id}
           (select-keys existing-command
                        [:run-id :dimension :amount :execution-trace-id]))]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (and existing-command same-command-facts?)
      {:command-result/events []
       :command-result/data {:reservation-id command-id
                             :run-id run-id}}

      existing-command
      (assoc (anomaly ::anom/conflict
                      "Reservation command identity belongs to different facts")
             :ontology/reservation-conflict :identity-facts-mismatch)

      existing-focal
      (assoc (anomaly ::anom/conflict
                      "Focal Evolution budget spend is already reserved")
             :ontology/reservation-conflict :focal-spend-already-reserved)

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict
               "Only a running Evolution run can reserve budget")

      (not (pos? amount))
      (anomaly ::anom/incorrect "Evolution budget reservation must be positive")

      (nil? limit)
      (anomaly ::anom/unsupported
               "Evolution budget dimension has no enforced parent limit")

      (> (+ existing-total amount) limit)
      (assoc (anomaly ::anom/conflict "Evolution parent budget is exhausted")
             :ontology/reservation-conflict :capacity-exhausted)

      (not (linked-child-trace? ctx execution-trace-id
                                (:execution-trace-id run)))
      (anomaly ::anom/conflict
               "Reservation trace is not a child of this Evolution run")

      :else
      (let [reserved-at (now-str)]
        {:command-result/events
         [(->event
           {:type :ontology/evolution-budget-reserved
            :tags #{[:ontology (:ontology-id run)]
                    [:evolution-run run-id]
                    [:tick execution-trace-id]
                    [:evolution-budget-reservation command-id]}
            :body {:reservation-id command-id
                   :run-id run-id
                   :dimension dimension
                   :amount amount
                   :execution-trace-id execution-trace-id
                   :reserved-at reserved-at}})]
         :command-result/data {:reservation-id command-id
                               :run-id run-id
                               :dimension dimension
                               :amount amount
                               :execution-trace-id execution-trace-id
                               :reserved-at reserved-at}
         :command-result/cas
         {:types #{:ontology/evolution-budget-reserved
                   :ontology/evolution-run-terminal}
          :predicate-fn
          (fn [existing]
            (let [events (into [] existing)
                  reservations (filter #(= :ontology/evolution-budget-reserved
                                            (:event/type %))
                                       events)
                  run-reservations (filter #(= run-id (:run-id %))
                                           reservations)
                  terminal? (some #(and (= run-id (:run-id %))
                                        (= :ontology/evolution-run-terminal
                                           (:event/type %)))
                                  events)
                  duplicate? (some #(contains?
                                      (:event/tags %)
                                      [:evolution-budget-reservation command-id])
                                   reservations)
                  focal-duplicate?
                  (some #(and (= run-id (:run-id %))
                              (= dimension (:dimension %))
                              (= execution-trace-id (:execution-trace-id %)))
                        reservations)
                  total (reduce + 0
                                (map :amount
                                     (filter #(= dimension (:dimension %))
                                             run-reservations)))]
              (and (not terminal?)
                   (not duplicate?)
                   (not focal-duplicate?)
                   (<= (+ total amount) limit))))}}))))

(defcommand :ontology record-evolution-budget-exhaustion
  "Record the first server-derived failed reservation cause for a run."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id dimension attempted-amount execution-trace-id]} :command
    :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        root-tick (when-let [root-trace-id (:execution-trace-id run)]
                    (orc/get-tick ctx root-trace-id))
        limit (when run (enforced-evolution-budget-limit run dimension))
        total (reduce + 0
                      (map :amount
                           (filter #(= dimension (:dimension %))
                                   (reservation-events ctx run-id))))
        exhaustion-id
        (stable-uuid-from (str "evolution-budget-exhaustion:" run-id))]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Evolution run is already terminal")

      (not= :running (:status root-tick))
      (anomaly ::anom/conflict
               "Linked ORC execution is no longer running")

      (nil? limit)
      (anomaly ::anom/unsupported
               "Evolution budget dimension has no enforced parent limit")

      (not (pos? attempted-amount))
      (anomaly ::anom/incorrect "Attempted reservation must be positive")

      (<= (+ total attempted-amount) limit)
      (anomaly ::anom/conflict "Evolution budget still has remaining capacity")

      (not (linked-child-trace? ctx execution-trace-id
                                (:execution-trace-id run)))
      (anomaly ::anom/conflict
               "Exhaustion trace is not a child of this Evolution run")

      :else
      (let [exhausted-at (now-str)]
        {:command-result/events
         [(->event
           {:type :ontology/evolution-budget-exhausted
            :tags #{[:ontology (:ontology-id run)]
                    [:evolution-run run-id]
                    [:tick (:execution-trace-id run)]
                    [:evolution-budget-exhaustion exhaustion-id]}
            :body {:run-id run-id
                   :dimension dimension
                   :attempted-amount attempted-amount
                   :execution-trace-id execution-trace-id
                   :root-execution-trace-id (:execution-trace-id run)
                   :exhausted-at exhausted-at}})]
         :command-result/data {:run-id run-id
                               :dimension dimension
                               :execution-trace-id execution-trace-id
                               :root-execution-trace-id
                               (:execution-trace-id run)
                               :exhausted-at exhausted-at}
         :command-result/cas
         {:types #{:ontology/evolution-budget-exhausted
                   :ontology/evolution-run-terminal}
          :tags #{[:evolution-run run-id]}
          :predicate-fn (fn [existing] (empty? (into [] existing)))}}))))

(defn- durable-tick-cancellation [ctx trace-id]
  (last
   (into []
         (es/read (:event-store ctx)
                  {:tenant-id (:tenant-id ctx)
                   :types #{:sheet/tick-cancelled}
                   :tags #{[:tick trace-id]}}))))

(defn- durable-budget-exhaustion [ctx run-id]
  (last
   (into []
         (es/read (:event-store ctx)
                  {:tenant-id (:tenant-id ctx)
                   :types #{:ontology/evolution-budget-exhausted}
                   :tags #{[:evolution-run run-id]}}))))

(defn- event-precedes?
  [earlier later]
  (and (:event/id earlier)
       (:event/id later)
       (neg? (compare (:event/id earlier) (:event/id later)))))

(defn budget-exhaustion-caused-execution-failure?
  "True only when a run's durable exhaustion cause is followed by execution of
   the Evolution-owned wrapper's explicit exhausted branch, that wrapper child
   fails, and the linked root subsequently fails. An earlier cause attached to
   an ordinary child is not sufficient evidence of causation."
  [ctx run-id root-trace-id]
  (let [exhaustion (durable-budget-exhaustion ctx run-id)
        child-trace-id (:execution-trace-id exhaustion)
        child-context (when child-trace-id
                        (orc/get-tick-execution-context ctx child-trace-id))
        nodes (vals (:nodes-by-id child-context))
        exhausted-node-id
        (:id (some #(when (= "reservation-exhausted" (:name %)) %) nodes))
        fail-node-id
        (:id (some #(when (= "fail-after-durable-budget-exhaustion" (:name %)) %)
                   nodes))
        child-events
        (when child-trace-id
          (into []
                (es/read (:event-store ctx)
                         {:tenant-id (:tenant-id ctx)
                          :types #{:sheet/node-execution-completed
                                   :sheet/tree-tick-completed}
                          :tags #{[:tick child-trace-id]}})))
        exhausted-completion
        (last (filter #(and (= :sheet/node-execution-completed
                              (:event/type %))
                            (= exhausted-node-id (:node-id %))
                            (= :success (:status %)))
                      child-events))
        fail-completion
        (last (filter #(and (= :sheet/node-execution-completed
                              (:event/type %))
                            (= fail-node-id (:node-id %))
                            (= :failure (:status %)))
                      child-events))
        child-completion
        (last (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                            (= :failure (:root-status %)))
                      child-events))
        root-completion
        (last
         (into []
               (es/read (:event-store ctx)
                        {:tenant-id (:tenant-id ctx)
                         :types #{:sheet/tree-tick-completed}
                         :tags #{[:tick root-trace-id]}})))]
    (boolean
     (and exhaustion
          (= root-trace-id (:root-execution-trace-id exhaustion))
          (linked-child-trace? ctx child-trace-id root-trace-id)
          exhausted-node-id
          fail-node-id
          exhausted-completion
          fail-completion
          child-completion
          (= :completed (:status (orc/get-tick ctx child-trace-id)))
          (= :failure (:root-status (orc/get-tick ctx child-trace-id)))
          (= :completed (:status (orc/get-tick ctx root-trace-id)))
          (= :failure (:root-status (orc/get-tick ctx root-trace-id)))
          (event-precedes? exhaustion exhausted-completion)
          (event-precedes? exhausted-completion fail-completion)
          (event-precedes? fail-completion child-completion)
          (event-precedes? child-completion root-completion)))))

(defn execution-safety-cap-reached?
  "Recognize only ORC's durable max-tick terminal shape: the linked tick is
   completed/failure at its configured cap and the root node's final result was
   still :running. Ordinary node failure, cancellation, and timeout do not
   satisfy this evidence predicate."
  [ctx trace-id]
  (let [tick (orc/get-tick ctx trace-id)
        tick-ctx (orc/get-tick-execution-context ctx trace-id)
        ;; Ontology roots persist the execution-time effective cap before
        ;; dispatch. Historical reconciliation must never reinterpret an
        ;; existing execution using this process's current dynamic default.
        max-ticks (get-in tick-ctx [:options :max-ticks])
        root-node-id (:root-node-id tick-ctx)
        final-root-completion
        (last
         (into []
               (es/read (:event-store ctx)
                        {:tenant-id (:tenant-id ctx)
                         :types #{:sheet/node-execution-completed}
                         :tags #{[:tick trace-id] [:node root-node-id]}})))]
    (and (integer? max-ticks)
         (= :completed (:status tick))
         (= :failure (:root-status tick))
         (>= (:iteration tick 0) max-ticks)
         (= :running (:status final-root-completion)))))

(defcommand :ontology request-evolution-cancellation
  "Record one durable caller cause for the linked execution of a running run."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id execution-trace-id]} :command :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Evolution run is already terminal")

      (not= execution-trace-id (:execution-trace-id run))
      (anomaly ::anom/conflict "Cancellation trace is not linked to this run")

      (:cancellation-request run)
      {:command-result/events []
       :command-result/data (:cancellation-request run)}

      :else
      (let [request-id (stable-uuid-from
                        (str "evolution-cancellation-request:"
                             run-id ":" execution-trace-id))
            requested-at (now-str)]
        {:command-result/events
         [(->event
           {:type :ontology/evolution-cancellation-requested
            :tags #{[:ontology (:ontology-id run)] [:evolution-run run-id]
                    [:tick execution-trace-id]
                    [:evolution-cancellation-request request-id]}
            :body {:run-id run-id
                   :execution-trace-id execution-trace-id
                   :request-id request-id
                   :status :requested
                   :requested-at requested-at
                   :resolved-at nil}})]
         :command-result/data {:run-id run-id
                               :execution-trace-id execution-trace-id
                               :request-id request-id
                               :status :requested
                               :requested-at requested-at
                               :resolved-at nil}
         :command-result/cas
         {:types #{:ontology/evolution-cancellation-requested}
          :tags #{[:evolution-cancellation-request request-id]}
          :predicate-fn (fn [existing] (empty? (into [] existing)))}}))))

(defcommand :ontology resolve-evolution-cancellation
  "Resolve a caller cause that lost the race to an already-terminal execution."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id execution-trace-id request-id status]} :command :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        request (:cancellation-request run)]
    (cond
      (or (nil? request)
          (not= request-id (:request-id request))
          (not= execution-trace-id (:execution-trace-id request)))
      (anomaly ::anom/conflict "Cancellation request does not match the linked run")

      (not= :requested (:status request))
      {:command-result/events [] :command-result/data request}

      :else
      (let [resolved-at (now-str)
            resolution-id (stable-uuid-from
                           (str "evolution-cancellation-resolution:" request-id))]
        {:command-result/events
         [(->event
           {:type :ontology/evolution-cancellation-resolved
            :tags #{[:ontology (:ontology-id run)] [:evolution-run run-id]
                    [:tick execution-trace-id]
                    [:evolution-cancellation-request request-id]
                    [:evolution-cancellation-resolution resolution-id]}
            :body {:run-id run-id
                   :execution-trace-id execution-trace-id
                   :request-id request-id
                   :status status
                   :resolved-at resolved-at}})]
         :command-result/data {:request-id request-id
                               :status status
                               :resolved-at resolved-at}
         :command-result/cas
         {:types #{:ontology/evolution-cancellation-resolved}
          :tags #{[:evolution-cancellation-resolution resolution-id]}
          :predicate-fn (fn [existing] (empty? (into [] existing)))}}))))

(defcommand :ontology finalize-evolution-terminal
  "Derive the first immutable Terminal account from durable cause evidence."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id execution-trace-id cause request-id failure-id hold-id]} :command :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        cancellation (durable-tick-cancellation ctx execution-trace-id)
        timeout? (= "Execution timed out" (:reason cancellation))
        request (:cancellation-request run)
        budget-cause? (= cause :evolution-budget-exhaustion)
        safety-cause? (= cause :execution-safety-cap)
        mandatory-cause? (= cause :mandatory-stage-failure)
        review-cause? (= cause :review-hold)
        natural-cause? (= cause :natural-completion)
        hold-confirmation (when hold-id
                            (event-with-tag ctx :ontology/review-hold-confirmed
                                            [:review-hold hold-id]))
        failure (when failure-id
                  (event-with-tag ctx :ontology/evolution-stage-failed
                                  [:execution-failure failure-id]))
        root-confirmation
        (when failure-id
          (event-with-tag ctx :ontology/evolution-root-failure-confirmed
                          [:evolution-root-failure-confirmation failure-id]))
        natural-completion
        (when natural-cause?
          (event-with-tag ctx :sheet/tree-tick-completed
                          [:tick execution-trace-id]))
            natural-confirmed-fragmentation?
        (and natural-cause?
             (some #(= :confirmed (:confidence %))
                   (:fragmentation-findings run)))
        confirmed-fragmentation-frontier
        (into #{}
              (keep #(when (= :confirmed (:confidence %))
                       (:finding-id %)))
              (:fragmentation-findings run))
        natural-unreconciled?
        (and natural-cause?
             (or
              (some #(contains? #{:open :correction-in-progress} (:status %))
                    (evolution-review/get-review-cases ctx run-id))
              (some #(not= :reconciled (:outcome %))
                    (rm/get-source-passes ctx run-id))
              ;; A reconciliation command is atomic.  If a collision or other
              ;; fail-closed condition rejects its batch, attributed attempts
              ;; remain durable while no corresponding Draft facts land.  A
              ;; successful ORC root must not turn that gap into `complete`.
              (let [produced
                    (reduce + 0
                            (for [pass (rm/get-source-passes ctx run-id)
                                  attempt (:extraction-attempts pass)
                                  :when (= :succeeded (:outcome attempt))]
                              (:drafts-produced attempt)))
                    reconciled
                    (count (evolution-review/get-concept-drafts ctx run-id))]
                (< reconciled produced))))
        natural-missing-mandatory-stage
        (when natural-cause?
          (first
           (filter #(and (contains? (:mandatory-stages run) %)
                         (not (contains? (:completed-stages run) %)))
                   canonical-evolution-stage-order)))
        natural-missing-mandatory-stage?
        (and natural-missing-mandatory-stage
             (not natural-confirmed-fragmentation?)
             (not natural-unreconciled?))
        cancellation-cause? (contains? #{:caller-cancellation
                                         :execution-timeout}
                                       cause)]
    (cond
      (nil? run)
      (anomaly ::anom/not-found (str "Evolution run not found: " run-id))

      (= :terminal (:lifecycle run))
      {:command-result/events []
       :command-result/data (select-keys run [:run-id :lifecycle :outcome
                                              :termination-reason :failed-stage
                                              :completed-at])}

      (not= execution-trace-id (:execution-trace-id run))
      (anomaly ::anom/conflict "Terminal cause is not linked to this run")

      (and cancellation-cause? (nil? cancellation))
      (anomaly ::anom/conflict "ORC execution is not durably cancelled")

      (and (= cause :caller-cancellation)
           (or timeout?
               (nil? request)
               (not= request-id (:request-id request))
               (not= :requested (:status request))))
      (anomaly ::anom/conflict "Caller cancellation cause is not confirmed")

      (and (= cause :execution-timeout) (not timeout?))
      (anomaly ::anom/conflict "ORC execution has no durable timeout cause")

      (and budget-cause?
           (not (budget-exhaustion-caused-execution-failure?
                 ctx run-id execution-trace-id)))
      (anomaly ::anom/conflict
               "Linked ORC execution was not failed by its durable budget-exhaustion branch")

      (and safety-cause?
           (not (execution-safety-cap-reached? ctx execution-trace-id)))
      (anomaly ::anom/conflict
               "ORC execution has no durable safety-cap cause")

      (and mandatory-cause?
           (or (nil? failure)
               (nil? root-confirmation)
               (not= run-id (:run-id failure))
               (not= run-id (:run-id root-confirmation))
               (not= execution-trace-id
                     (:execution-trace-id root-confirmation))
               (not= failure-id (:failure-id root-confirmation))))
      (anomaly ::anom/conflict
               "Mandatory stage failure is not durably root-confirmed")

      (and review-cause?
           (or (nil? hold-confirmation)
               (not= run-id (:run hold-confirmation))
               (not= execution-trace-id
                     (:execution-trace-id hold-confirmation))))
      (anomaly ::anom/conflict "Review hold is not durably root-confirmed")

      (and natural-cause?
           (not= :success (:root-status natural-completion)))
      (anomaly ::anom/conflict
               "Linked ORC execution has no durable natural completion")

      :else
      (let [completed-at (now-str)
            outcome (cond
                      natural-confirmed-fragmentation? :partial
                      natural-unreconciled? :partial
                      natural-missing-mandatory-stage? :failed
                      natural-cause? :complete
                      budget-cause? :partial
                      review-cause? :partial
                      mandatory-cause? :failed
                      safety-cause? :failed
                      timeout? :failed
                      :else :cancelled)
            termination-reason (cond
                                 natural-confirmed-fragmentation? :confirmed-fragmentation
                                 natural-unreconciled? :unreconciled-source
                                 natural-missing-mandatory-stage? :mandatory-stage-failed
                                 natural-cause? :goal-satisfied
                                 budget-cause? :evolution-budget-exhausted
                                 review-cause? :review-required
                                 mandatory-cause? :mandatory-stage-failed
                                 safety-cause? :execution-safety-cap-reached
                                 timeout? :execution-timed-out
                                 :else :cancelled-by-caller)
            terminal-id (stable-uuid-from (str "evolution-terminal:" run-id))]
        {:command-result/events
         [(->event
           {:type :ontology/evolution-run-terminal
            :tags #{[:ontology (:ontology-id run)] [:evolution-run run-id]
                    [:tick execution-trace-id] [:evolution-terminal terminal-id]}
            :body {:run-id run-id
                   :execution-trace-id execution-trace-id
                   :execution-id execution-trace-id
                   :lifecycle :terminal
                   :outcome outcome
                   :termination-reason termination-reason
                   :failed-stage (if natural-missing-mandatory-stage?
                                   natural-missing-mandatory-stage
                                   (when mandatory-cause? (:stage failure)))
                   :completed-at completed-at
                   :failure-id (when mandatory-cause? failure-id)
                   :request-id (when request (:request-id request))}})]
         :command-result/data {:run-id run-id
                               :lifecycle :terminal
                               :outcome outcome
                               :termination-reason termination-reason
                               :failed-stage (if natural-missing-mandatory-stage?
                                               natural-missing-mandatory-stage
                                               (when mandatory-cause? (:stage failure)))
                               :completed-at completed-at}
         :command-result/cas
         {:types #{:ontology/fragmentation-finding-recorded
                   :ontology/evolution-run-terminal}
          :tags #{[:evolution-run run-id]}
          :predicate-fn
          (fn [existing]
            (let [events (into [] existing)
                  current-confirmed-frontier
                  (into #{}
                        (keep #(when (and (= :ontology/fragmentation-finding-recorded
                                             (:event/type %))
                                          (= :confirmed (:confidence %)))
                                 (:finding-id %)))
                        events)]
              (and
               (not-any? #(= :ontology/evolution-run-terminal
                              (:event/type %))
                         events)
               (= confirmed-fragmentation-frontier
                  current-confirmed-frontier))))}}))))

;; =============================================================================
;; EV-8 — attributed Draft reconciliation
;; =============================================================================

(def ^:private max-producer-input-occurrence-bytes 262144)
(def ^:private max-producer-input-intake-bytes 4194304)
(def ^:private accepted-model-output-digest-version
  "accepted-model-output-v1")
(def ^:private producer-input-intake-failure-digest-version
  "producer-input-intake-failure-evidence-v1")
(def ^:private default-producer-input-evidence-limits
  {:max-occurrence-bytes max-producer-input-occurrence-bytes
   :max-intake-bytes max-producer-input-intake-bytes})
(def ^:private attributed-model-output-event-types
  #{:ontology/attributed-model-output-recorded
    :ontology/candidate-axiom-input-recorded})

(defn- trace-events
  [ctx trace-id types]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types types
                  :tags #{[:tick trace-id]}})))

(defn- trace-seed-fingerprint
  "Identify one immutable tick seed without hydrating unrelated value objects."
  [ctx trace-id seed-key]
  (let [started (first (filter :execution-snapshot
                               (trace-events
                                ctx trace-id #{:sheet/tree-tick-started})))
        source (get-in started [:seed-sources seed-key])]
    (loop [{:keys [tick-id event-id] :as source} source
           seen #{}]
      (when (and tick-id event-id (not (contains? seen source)))
        (when-let [event
                   (some #(when (or (= event-id (:event/id %))
                                    (= event-id (:value-id %)))
                            %)
                         (trace-events
                          ctx tick-id #{:sheet/execution-value-written
                                        :sheet/execution-value-referenced}))]
          (if (= :sheet/execution-value-referenced (:event/type event))
            (recur (:source event) (conj seen source))
            (if-let [reference (:value-reference event)]
              [:file-store
               (select-keys reference [:byte-size :content-hash :format])]
              [:event-store (:value event)])))))))

(defn- successful-output-completion
  [ctx trace-id output-key]
  (first
   (filter #(and (= :success (:status %))
                 (some #{output-key} (:write-keys %)))
           (trace-events ctx trace-id #{:sheet/node-execution-completed}))))

(defn- trace-output-values
  [ctx trace-id output-key]
  (when-let [completion (successful-output-completion ctx trace-id output-key)]
    (orc/value-log-resolve-writes
     ctx (:tenant-id ctx) trace-id completion)))

(defn- output-write-event
  [ctx trace-id completion output-key]
  (let [execution-key (orc/value-log-execution-key completion)]
    (first
     (filter #(and (= output-key (:key %))
                   (= execution-key (orc/value-log-execution-key %)))
             (trace-events ctx trace-id #{:sheet/execution-value-written})))))

(defn- terminal-completion-descriptor
  [completion]
  {:sheet-id (:sheet-id completion)
   :tick-id (:tick-id completion)
   :node-id (:node-id completion)
   :node-execution-id (:node-execution-id completion)
   :exec-context (:exec-context completion)
   :execution-key (orc/value-log-execution-key completion)
   :status (:status completion)
   :write-keys (vec (:write-keys completion))
   :write-sources (vec (:write-sources completion))})

(defn- value-source-descriptor
  [write-event]
  (merge
   {:sheet-id (:sheet-id write-event)
    :tick-id (:tick-id write-event)
    :node-id (:node-id write-event)
    :exec-context (:exec-context write-event)
    :execution-key (orc/value-log-execution-key write-event)
    :output-key (:key write-event)
    :value-id (:value-id write-event)
    :value-profile (:value-profile write-event)}
   (if-let [reference (:value-reference write-event)]
     {:storage :file-store :descriptor reference}
     {:storage :event-store
      :content-hash (orc/canonical-content-hash (:value write-event))})))

(defn- producer-input-evidence-limits
  [ctx]
  (or (:ontology/producer-input-evidence-limits ctx)
      default-producer-input-evidence-limits))

(defn- valid-producer-input-evidence-limits?
  [{:keys [max-occurrence-bytes max-intake-bytes] :as limits}]
  (and (= #{:max-occurrence-bytes :max-intake-bytes} (set (keys limits)))
       (pos-int? max-occurrence-bytes)
       (pos-int? max-intake-bytes)
       (<= max-occurrence-bytes max-intake-bytes)))

(defn- immutable-value-corruption?
  [error]
  (let [message (or (.getMessage ^Throwable error) "")]
    (or (str/includes? message "object size mismatch")
        (str/includes? message "object hash mismatch")
        (str/includes? message "Unknown Orc execution value format")
        (str/includes? message "Unable to read stored Orc execution value"))))

(defn- stable-intake-failure-id
  [run-id pass-id intake-kind execution-trace-id]
  (stable-uuid-from
   (str "producer-input-intake-failure:" run-id "/" pass-id "/"
        (name intake-kind) "/" execution-trace-id)))

(defn- stable-intake-recovery-id
  [failure-id recovery-execution-trace-id]
  (stable-uuid-from
   (str "producer-input-intake-recovery:" failure-id "/"
        recovery-execution-trace-id)))

(defn- intake-recovery-event
  [run pass-id failure-id recovery-execution-trace-id extra-tags]
  (let [recovery-id
        (stable-intake-recovery-id failure-id
                                   recovery-execution-trace-id)]
    (->event
     {:type :ontology/producer-input-intake-recovery-recorded
      :tags (into #{[:ontology (:ontology-id run)]
                    [:evolution-run (:run-id run)]
                    [:source-pass pass-id]
                    [:tick recovery-execution-trace-id]
                    [:producer-input-intake-failure failure-id]
                    [:producer-input-intake-recovery recovery-id]}
                  extra-tags)
      :body {:recovery-id recovery-id
             :failure-id failure-id
             :ontology-id (:ontology-id run)
             :run-id (:run-id run)
             :pass-id pass-id
             :recovery-execution-trace-id recovery-execution-trace-id
             :recovered-at (now-str)}})))

(defn- model-intake-failure-digest
  [run-id pass-id authored-id acceptance-id completion write-event reason
   observed-sizes limits]
  (orc/canonical-content-hash
   {:version producer-input-intake-failure-digest-version
    :provenance {:run-id run-id
                 :pass-id pass-id
                 :intake-kind :model-output
                 :authored-execution-trace-id authored-id
                 :failed-execution-trace-id acceptance-id}
    :terminal-completion (terminal-completion-descriptor completion)
    :value-source (value-source-descriptor write-event)
    :output-key :candidate-axioms
    :reason reason
    :observed-sizes observed-sizes
    :effective-limits limits}))

(defn- extraction-intake-failure-digest
  [run pass-id attempt-id container-key execution-trace-id completion
   write-event reason observed-sizes limits]
  (orc/canonical-content-hash
   {:version producer-input-intake-failure-digest-version
    :provenance {:ontology-id (:ontology-id run)
                 :run-id (:run-id run)
                 :pass-id pass-id
                 :attempt-id attempt-id
                 :container-key container-key
                 :failed-execution-trace-id execution-trace-id}
    :terminal-completion (terminal-completion-descriptor completion)
    :value-source (value-source-descriptor write-event)
    :output-key :relationship-drafts
    :reason reason
    :observed-sizes observed-sizes
    :effective-limits limits}))

(defn- stable-producer-input-container-id [pass-id container-key]
  (stable-uuid-from
   (str "producer-input-container:" pass-id "/" container-key)))

(defn- extraction-intake-failure-event
  [run pass-id attempt-id container-key execution-trace-id completion
   write-event reason observed-sizes limits]
  (let [failure-id
        (stable-intake-failure-id (:run-id run) pass-id :extraction-output
                                  execution-trace-id)
        container-id (stable-producer-input-container-id pass-id container-key)]
    (->event
     {:type :ontology/producer-input-intake-failure-recorded
      :tags #{[:ontology (:ontology-id run)]
              [:evolution-run (:run-id run)]
              [:source-pass pass-id]
              [:container-extraction-attempt attempt-id]
              [:producer-input-container container-id]
              [:tick execution-trace-id]
              [:producer-input-intake-failure failure-id]}
      :body {:intake-failure-id failure-id
             :ontology-id (:ontology-id run)
             :run-id (:run-id run)
             :pass-id pass-id
             :intake-kind :extraction-output
             :execution-trace-id execution-trace-id
             :reason reason
             :evidence-digest
             (extraction-intake-failure-digest
              run pass-id attempt-id container-key execution-trace-id
              completion write-event reason observed-sizes limits)
             :failed-at (now-str)}})))

(defn- model-intake-failure-event
  [run pass-id authored-id acceptance-id completion write-event reason
   observed-sizes limits]
  (let [run-id (:run-id run)
        failure-id (stable-intake-failure-id
                    run-id pass-id :model-output acceptance-id)]
    (->event
     {:type :ontology/producer-input-intake-failure-recorded
      :tags #{[:ontology (:ontology-id run)]
              [:evolution-run run-id]
              [:source-pass pass-id]
              [:tick authored-id]
              [:tick acceptance-id]
              [:producer-input-intake-failure failure-id]}
      :body {:intake-failure-id failure-id
             :ontology-id (:ontology-id run)
             :run-id run-id
             :pass-id pass-id
             :intake-kind :model-output
             :execution-trace-id acceptance-id
             :reason reason
             :evidence-digest
             (model-intake-failure-digest
              run-id pass-id authored-id acceptance-id completion write-event
              reason observed-sizes limits)
             :failed-at (now-str)}})))

(defn- model-intake-failure-result
  [run pass-id authored-id acceptance-id completion write-event reason
   observed-sizes limits]
  (let [failure-event
        (model-intake-failure-event
         run pass-id authored-id acceptance-id completion write-event reason
         observed-sizes limits)
        failure-id (:intake-failure-id failure-event)]
    {:command-result/events [failure-event]
     :command-result/data {:intake-failure-id failure-id}
     :command-result/cas
     {:types #{:ontology/producer-input-intake-failure-recorded
               :ontology/attributed-model-output-recorded
               :ontology/evolution-run-terminal}
      :tags #{[:source-pass pass-id]}
      :predicate-fn
      (fn [events]
        (let [events (into [] events)]
          (and
           (not-any? #(= :ontology/evolution-run-terminal (:event/type %))
                     events)
           (not-any? #(contains? (:event/tags %)
                                 [:producer-input-intake-failure failure-id])
                     events)
           (not-any? #(= :ontology/attributed-model-output-recorded
                         (:event/type %)) events))))}}))

(defn replayed-model-intake-failure
  "Resolve an exact durable failure coordinate without entering Grain append.
   Returns nil when no failure exists and a conflict anomaly for changed facts."
  [ctx pass-id authored-id acceptance-id]
  (when-let [pass (rm/get-source-pass ctx pass-id)]
    (let [run-id (:run-id pass)
          failure-id (stable-intake-failure-id
                      run-id pass-id :model-output acceptance-id)
          event (event-with-tag
                 ctx :ontology/producer-input-intake-failure-recorded
                 [:producer-input-intake-failure failure-id])]
      (when event
        (if (and (= pass-id (:pass-id event))
                 (= acceptance-id (:execution-trace-id event))
                 (contains? (:event/tags event) [:tick authored-id]))
          {:events []
           :intake-failure
           (some #(when (= failure-id (:intake-failure-id %)) %)
                 (rm/get-producer-input-intake-failures ctx run-id))}
          (anomaly ::anom/conflict
                   "Producer-input intake failure identity belongs to different facts"))))))

(defn- framed-canonical-payload
  [value]
  (str "base64:nippy-canonical-v1:"
       (.encodeToString (Base64/getEncoder)
                        (orc/canonical-content-bytes value))))

(defn- accepted-model-output-row
  [model-output-id run-id pass-id authored-id acceptance-id revision-id
   digest accepted-at candidates]
  {:model-output-id model-output-id
   :run run-id
   :pass pass-id
   :authored-model-trace authored-id
   :acceptance-trace acceptance-id
   :model-spec-revision revision-id
   :output-digest digest
   :accepted-at accepted-at
   :candidate-axiom-inputs candidates})

(defcommand :ontology reconcile-accepted-model-output
  "Copy one exact terminal accepted Model output into immutable domain facts."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id authored-execution-trace-id
            acceptance-execution-trace-id]} :command :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        existing (rm/get-attributed-model-output-for-pass ctx pass-id)
        run-id (:run-id pass)
        failure-id (when pass
                     (stable-intake-failure-id
                      run-id pass-id :model-output
                      acceptance-execution-trace-id))
        existing-failure
        (when failure-id
          (event-with-tag
           ctx :ontology/producer-input-intake-failure-recorded
           [:producer-input-intake-failure failure-id]))]
    (cond
      (nil? pass)
      (anomaly ::anom/not-found "Source pass not found")

      (and existing
           (= authored-execution-trace-id (:authored-model-trace existing))
           (= acceptance-execution-trace-id (:acceptance-trace existing)))
      {:command-result/events []
       :command-result/data {:model-output existing
                             :candidate-axiom-inputs
                             (:candidate-axiom-inputs existing)}}

      existing
      (anomaly ::anom/conflict
               "Source pass already owns a different accepted Model output")

      (and existing-failure
           (= pass-id (:pass-id existing-failure))
           (= acceptance-execution-trace-id
              (:execution-trace-id existing-failure))
           (contains? (:event/tags existing-failure)
                      [:tick authored-execution-trace-id]))
      {:command-result/events []
       :command-result/data
       {:intake-failure
        (some #(when (= failure-id (:intake-failure-id %)) %)
              (rm/get-producer-input-intake-failures ctx run-id))}}

      existing-failure
      (anomaly ::anom/conflict
               "Producer-input intake failure identity belongs to different facts")

      (not= :running (:lifecycle run))
      (anomaly ::anom/conflict "Evolution run is not reconcilable")

      :else
      (let [root-id (:execution-trace-id run)
            authored-tick (orc/get-tick ctx authored-execution-trace-id)
            acceptance-tick (orc/get-tick ctx acceptance-execution-trace-id)
            common-parent-id (:parent-tick-id authored-tick)
            common-parent-tick (when (and common-parent-id
                                          (not= root-id common-parent-id))
                                 (orc/get-tick ctx common-parent-id))
            supported-common-parent?
            (or (= root-id common-parent-id)
                (= root-id (:parent-tick-id common-parent-tick)))
            sibling-traces?
            (= common-parent-id (:parent-tick-id acceptance-tick))
            distinct-traces?
            (= 3 (count (set [root-id authored-execution-trace-id
                              acceptance-execution-trace-id])))
            authored-pass-seed
            (delay
              (trace-seed-fingerprint
               ctx authored-execution-trace-id :source-pass-id))
            acceptance-pass-seed
            (delay
              (trace-seed-fingerprint
               ctx acceptance-execution-trace-id :source-pass-id))
            acceptance-provenance
            (delay
              (orc/value-log-resolve-values
               ctx (:tenant-id ctx) acceptance-execution-trace-id
               (:blackboard
                (orc/get-tick-execution-context
                 ctx acceptance-execution-trace-id))
               [:source-pass-id :authored-execution-trace-id]))]
        (cond
          (or (not distinct-traces?)
              (not sibling-traces?)
              (not supported-common-parent?)
              (= common-parent-id authored-execution-trace-id)
              (= common-parent-id acceptance-execution-trace-id)
              (not= :completed (:status authored-tick))
              (not= :success (:root-status authored-tick)))
          (anomaly ::anom/conflict
                   "Authored Model trace is not a successful supported sibling")

          (not= :completed (:status acceptance-tick))
          (anomaly ::anom/conflict
                   "Acceptance trace is not a terminal supported sibling")

          (or (not= pass-id (:source-pass-id @acceptance-provenance))
              (not= authored-execution-trace-id
                    (:authored-execution-trace-id @acceptance-provenance)))
          (anomaly ::anom/conflict
                   "Acceptance trace provenance does not match the authored Model output")

          (or (nil? @authored-pass-seed)
              (not= @acceptance-pass-seed @authored-pass-seed))
          (anomaly ::anom/conflict
                   "Authored Model trace provenance does not match the Source pass")

          :else
          (let [limits (producer-input-evidence-limits ctx)]
            (if-not (valid-producer-input-evidence-limits? limits)
              (anomaly ::anom/incorrect
                       "Producer-input evidence limits must be positive integers and intake must not be smaller than occurrence")
              (try
                (let [authored-completion
                      (successful-output-completion
                       ctx authored-execution-trace-id :candidate-axioms)
                      authored-write-event
                      (when authored-completion
                        (output-write-event
                         ctx authored-execution-trace-id authored-completion
                         :candidate-axioms))
                      authored-resolution
                      (when authored-completion
                        (try
                          {:values
                           (orc/value-log-resolve-writes
                            ctx (:tenant-id ctx)
                            authored-execution-trace-id
                            authored-completion)}
                          (catch Throwable error {:error error})))
                      authored-values (:values authored-resolution)
                      authored-error (:error authored-resolution)
                      envelope (:candidate-axioms authored-values)
                      candidates (:axioms envelope)]
                  (cond
                authored-error
                (if (immutable-value-corruption? authored-error)
                  (model-intake-failure-result
                   run pass-id authored-execution-trace-id
                   acceptance-execution-trace-id authored-completion
                   authored-write-event :immutable-evidence-corrupt nil limits)
                  (anomaly ::anom/unavailable
                           (str "Accepted Model output evidence is unavailable: "
                                (.getMessage ^Throwable authored-error))))

                (nil? authored-values)
                (anomaly ::anom/conflict
                         "Authored Model trace has no successful Candidate output")

                (or (not= pass-id (:source-pass-id authored-values))
                    (not (map? envelope))
                    (not= #{:axioms} (set (keys envelope)))
                    (not (vector? candidates))
                    (not (every? map? candidates)))
                (model-intake-failure-result
                 run pass-id authored-execution-trace-id
                 acceptance-execution-trace-id authored-completion
                 authored-write-event :invalid-output-envelope nil limits)

                :else
                (let [canonical-bytes
                      (mapv orc/canonical-content-bytes candidates)
                      occurrence-sizes (mapv alength canonical-bytes)
                      intake-size (reduce + 0 occurrence-sizes)]
                  (cond
                    (some #(> % (:max-occurrence-bytes limits))
                          occurrence-sizes)
                    (model-intake-failure-result
                     run pass-id authored-execution-trace-id
                     acceptance-execution-trace-id authored-completion
                     authored-write-event :occurrence-too-large
                     {:occurrence-bytes occurrence-sizes
                      :intake-bytes intake-size}
                     limits)

                    (> intake-size (:max-intake-bytes limits))
                    (model-intake-failure-result
                     run pass-id authored-execution-trace-id
                     acceptance-execution-trace-id authored-completion
                     authored-write-event :intake-too-large
                     {:occurrence-bytes occurrence-sizes
                      :intake-bytes intake-size}
                     limits)

                    (not= :success (:root-status acceptance-tick))
                    (anomaly ::anom/conflict
                             "Acceptance trace is not a successful supported sibling")

                    :else
                    (let [acceptance-values
                          (trace-output-values
                           ctx acceptance-execution-trace-id
                           :carry-forward-status)
                          revision-id (:model-spec-revision-id acceptance-values)
                          revision (when revision-id
                                     (rm/get-model-spec-revision ctx revision-id))
                          source-id (source-identity/source-id (:source pass))]
                      (cond
                        (nil? acceptance-values)
                        (anomaly ::anom/conflict
                                 "Acceptance trace has no successful accepted output")

                        (or (not= pass-id (:source-pass-id acceptance-values))
                            (not= authored-execution-trace-id
                                  (:authored-execution-trace-id acceptance-values))
                            (not= true (:carry-forward-reconciled? acceptance-values))
                            (not= :validated (:carry-forward-status acceptance-values)))
                        (anomaly ::anom/conflict
                                 "Acceptance evidence does not match the authored Model output")

                        (or (nil? revision)
                            (not= (:ontology-id run) (:ontology-id revision))
                            (not= source-id (:source-id revision))
                            (not= (get-in revision [:revision :body])
                                  (:model-spec acceptance-values))
                            (not= (:model-spec authored-values)
                                  (:model-spec acceptance-values)))
                        (anomaly ::anom/conflict
                                 "Accepted Model-spec revision does not belong to this Source pass")

                        :else
                        (let [run-id (:run-id pass)
                              model-output-id
                              (stable-uuid-from
                               (str "attributed-model-output:" run-id ":" pass-id
                                    ":" acceptance-execution-trace-id))
                              accepted-at (:completed-at acceptance-tick)
                          recorded-at (now-str)
                          digest
                          (orc/canonical-content-hash
                           {:version accepted-model-output-digest-version
                            :model-spec-revision-id revision-id
                            :model-spec-revision-body
                            (get-in revision [:revision :body])
                            :candidate-axioms (vec candidates)})
                          candidate-rows
                          (mapv
                           (fn [ordinal candidate]
                             {:candidate-axiom-input-id
                              (stable-uuid-from
                               (str "candidate-axiom-input:" model-output-id
                                    ":" ordinal))
                              :run run-id
                              :pass pass-id
                              :model-output model-output-id
                              :authored-ordinal ordinal
                              :canonical-payload
                              (framed-canonical-payload candidate)
                              :payload-hash
                              (orc/canonical-content-hash candidate)
                              :recorded-at recorded-at})
                           (range) candidates)
                          output-row
                          (accepted-model-output-row
                           model-output-id run-id pass-id
                           authored-execution-trace-id
                           acceptance-execution-trace-id revision-id digest
                           accepted-at candidate-rows)
                          unresolved-failures
                          (filterv
                           #(and (= pass-id (:pass %))
                                 (= :model-output (:intake-kind %))
                                 (empty? (:recoveries %)))
                           (rm/get-producer-input-intake-failures ctx run-id))
                          recovery-events
                          (mapv
                           #(intake-recovery-event
                             run pass-id (:intake-failure-id %)
                             acceptance-execution-trace-id #{})
                           unresolved-failures)
                          output-event
                          (->event
                           {:type :ontology/attributed-model-output-recorded
                            :tags #{[:ontology (:ontology-id run)]
                                    [:evolution-run run-id]
                                    [:source-pass pass-id]
                                    [:tick authored-execution-trace-id]
                                    [:tick acceptance-execution-trace-id]
                                    [:attributed-model-output model-output-id]}
                            :body {:model-output-id model-output-id
                                   :ontology-id (:ontology-id run)
                                   :run-id run-id
                                   :pass-id pass-id
                                   :authored-execution-trace-id
                                   authored-execution-trace-id
                                   :acceptance-execution-trace-id
                                   acceptance-execution-trace-id
                                   :model-spec-revision-id revision-id
                                   :output-digest digest
                                   :accepted-at accepted-at}})
                          candidate-events
                          (mapv
                           (fn [row]
                             (->event
                              {:type :ontology/candidate-axiom-input-recorded
                               :tags #{[:ontology (:ontology-id run)]
                                       [:evolution-run run-id]
                                       [:source-pass pass-id]
                                       [:tick authored-execution-trace-id]
                                       [:tick acceptance-execution-trace-id]
                                       [:attributed-model-output model-output-id]
                                       [:candidate-axiom-input
                                        (:candidate-axiom-input-id row)]}
                               :body {:candidate-axiom-input-id
                                      (:candidate-axiom-input-id row)
                                      :ontology-id (:ontology-id run)
                                      :run-id run-id
                                      :pass-id pass-id
                                      :model-output-id model-output-id
                                      :authored-ordinal (:authored-ordinal row)
                                      :canonical-payload (:canonical-payload row)
                                      :payload-hash (:payload-hash row)
                                      :recorded-at (:recorded-at row)}}))
                           candidate-rows)]
                          {:command-result/events
                           (into (conj recovery-events output-event)
                                 candidate-events)
                           :command-result/data
                           {:model-output output-row
                            :candidate-axiom-inputs candidate-rows}
                           :command-result/cas
                           {:types (into attributed-model-output-event-types
                                         #{:ontology/producer-input-intake-failure-recorded
                                           :ontology/producer-input-intake-recovery-recorded
                                           :ontology/evolution-run-terminal})
                            :tags #{[:source-pass pass-id]}
                            :predicate-fn
                            (fn [events]
                              (let [events (into [] events)
                                    unresolved-ids
                                    (set (map :intake-failure-id
                                              unresolved-failures))]
                                (and
                                 (not-any?
                                  #(contains?
                                    #{:ontology/attributed-model-output-recorded
                                      :ontology/evolution-run-terminal}
                                    (:event/type %))
                                  events)
                                 (not-any?
                                  #(and
                                    (= :ontology/producer-input-intake-recovery-recorded
                                       (:event/type %))
                                    (contains? unresolved-ids (:failure-id %)))
                                  events))))}})))))))
                (catch Throwable error
                  (anomaly ::anom/unavailable
                           (str "Accepted Model output evidence is unavailable: "
                                (.getMessage error))))))))))))

(defn- attempt-scope [ctx attempt-id]
  (some (fn [[_ passes]]
          (some (fn [pass]
                  (when-let [attempt (some #(when (= attempt-id (:attempt-id %)) %)
                                           (:extraction-attempts pass))]
                    {:pass pass :attempt attempt}))
                passes))
        (rmp/project ctx :ontology/evolution-source-passes)))

(defn- attributed-drafts [ctx attempt]
  (if-let [resolver (:ontology/attributed-concept-drafts-fn ctx)]
    (resolver {:tenant-id (:tenant-id ctx)
               :attempt-id (:attempt-id attempt)
               :execution-trace-id (:execution-trace-id attempt)})
    (let [trace-id (:execution-trace-id attempt)
          blackboard (orc/get-tick-blackboard ctx trace-id)]
      (:concept-drafts
       (orc/value-log-resolve-values
        ctx (:tenant-id ctx) trace-id blackboard [:concept-drafts])))))

(defn- attributed-revision-values [ctx attempt]
  (let [trace-id (:execution-trace-id attempt)
        blackboard (orc/get-tick-blackboard ctx trace-id)]
    (orc/value-log-resolve-values
     ctx (:tenant-id ctx) trace-id blackboard
     [:model-spec-revision-id :model-spec])))

(defn- attempt-draft-events [ctx attempt-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types #{:ontology/concept-draft-recorded}
                  :tags #{[:container-extraction-attempt attempt-id]}})))

(defn- draft-id-for [attempt-id ordinal]
  (stable-uuid-from (str "concept-draft:" attempt-id ":" ordinal)))

(defn- ev8-records-for-draft
  [ctx run pass attempt revision-id model-spec ordinal authored now]
  (let [draft-id (draft-id-for (:attempt-id attempt) ordinal)
        payload-hash (orc/canonical-content-hash authored)
        uri (:uri authored)
        entity-type (:entity-type authored)
        declaration (some #(when (= entity-type (:type %)) %)
                          (:entity-types model-spec))
        keying-scheme (when (seq (:uri-keying-fields declaration))
                        (vec (:uri-keying-fields declaration)))
        observation? (= "observation" (:kind declaration))
        kind (if observation? :observation :entity)
        declared-grain (when observation? keying-scheme)
        well-formed (and (nonblank? uri)
                         (nonblank? entity-type)
                         (some? keying-scheme))
        identity-verdict (when well-formed
                           (identity-resolution/resolve-draft
                            (rmp/project ctx :ontology/blocking-index)
                            (:ontology-id run) authored [] {}))
        requires-review? (boolean (seq (:requires-review identity-verdict)))
        identity-resolved (and well-formed (not requires-review?))
        draft-body {:draft-id draft-id
                    :run (:run-id pass)
                    :pass (:pass-id pass)
                    :attempt (:attempt-id attempt)
                    :model-spec-revision revision-id
                    :authored-ordinal ordinal
                    :uri uri
                    :entity-type entity-type
                    :kind kind
                    :keying-scheme keying-scheme
                    :declared-grain declared-grain
                    :identity-resolved identity-resolved
                    :well-formed (boolean well-formed)
                    :resolution (when requires-review? :requires-review)
                    :payload-hash payload-hash}
        base-tags #{[:ontology (:ontology-id run)]
                    [:evolution-run (:run-id pass)]
                    [:source-pass (:pass-id pass)]
                    [:container-extraction-attempt (:attempt-id attempt)]
                    [:tick (:execution-trace-id attempt)]
                    [:concept-draft draft-id]}
        draft-event (->event {:type :ontology/concept-draft-recorded
                              :tags base-tags
                              :body draft-body})]
    (if (or (not well-formed) requires-review?)
      (let [quarantine-id (stable-uuid-from (str "draft-quarantine:" draft-id))
            review-case-id (stable-uuid-from (str "review-case:" quarantine-id))
            sample (pr-str authored)
            quarantine-body {:quarantine-id quarantine-id
                             :draft draft-id
                             :draft-id draft-id
                             :run (:run-id pass)
                             :pass (:pass-id pass)
                             :attempt (:attempt-id attempt)
                             :container-key (:container-key attempt)
                             :execution-trace (:execution-trace-id attempt)
                             :model-spec-revision revision-id
                             :reason (if requires-review?
                                       :identity-requires-review
                                       :structurally-malformed)
                             :reason-detail
                             (if requires-review?
                               "Deterministic zero-budget Identity resolution requires review"
                               "Draft is missing a URI, entity type, or accepted Identity keying scheme")
                             :guard-version (if requires-review?
                                              "identity-resolution-v1"
                                              "well-formedness-v1")
                             :payload-hash payload-hash
                             :payload-reference nil
                             :bounded-payload-sample
                             (subs sample 0 (min 512 (count sample)))
                             :quarantined-at now}
            review-body {:review-case-id review-case-id
                         :quarantine quarantine-id
                         :run (:run-id pass)
                         :status :open
                         :resolution nil
                         :decided-by nil
                         :opened-at now
                         :resolved-at nil}]
        [draft-event
         (->event {:type :ontology/draft-quarantined
                   :tags (conj base-tags [:draft-quarantine quarantine-id])
                   :body quarantine-body})
         (->event {:type :ontology/review-case-opened
                   :tags (conj base-tags
                               [:draft-quarantine quarantine-id]
                               [:review-case review-case-id])
                   :body review-body})])
      (let [concept-id (stable-uuid-from (str "accepted-draft-concept:" draft-id))
            contribution-id (stable-uuid-from
                             (str "accepted-draft-contribution:" draft-id))
            source-id (source-identity/source-id (:source pass))]
        [draft-event
         (->event {:type :ontology/concept-created
                   :tags #{[:ontology (:ontology-id run)] [:concept concept-id]}
                   :body {:ontology-id (:ontology-id run)
                          :concept-id concept-id
                          :uri uri
                          :label (or (:label authored) uri)
                          :description (or (:description authored)
                                           (str "Extracted concept " uri))
                          :scope :custom
                          :broader []
                          :indicators []
                          :kind (name kind)
                          :type entity-type
                          :provenance {:kind :source-extracted
                                       :source-reference source-id
                                       :trace-id (:execution-trace-id attempt)}
                          :minting-revision-id revision-id
                          :created-at now}})
         (->event {:type :ontology/accepted-draft-contribution-recorded
                   :tags (conj base-tags
                               [:concept concept-id]
                               [:accepted-draft-contribution contribution-id])
                   :body {:contribution-id contribution-id
                          :draft draft-id
                          :concept concept-id
                          :model-spec-revision revision-id
                          :accepted-at now
                          :run (:run-id pass)}})]))))

(defn- unique-ev8-records
  [id-key records]
  (vals (reduce (fn [by-id record]
                  (assoc by-id (get record id-key) record))
                {}
                records)))

(defn- complete-source-pass-malformation
  "Return pass-wide malformedness counts only after every successful selected
   attempt's immutable authored population has been durably reconciled.  The
   optional events are the atomic batch currently being admitted."
  [ctx run pass pending-events]
  (let [selected-keys (set (map #(if (map? %) (:name %) %)
                                (:selected-containers pass)))
        selected-attempts
        (filter #(contains? selected-keys (:container-key %))
                (:extraction-attempts pass))
        successful-attempts (filter #(= :succeeded (:outcome %))
                                    selected-attempts)
        successful-attempt-ids (set (map :attempt-id successful-attempts))
        pending-drafts (filter #(= :ontology/concept-draft-recorded
                                   (:event/type %))
                               pending-events)
        pending-quarantines (filter #(= :ontology/draft-quarantined
                                        (:event/type %))
                                    pending-events)
        pending-contributions
        (filter #(= :ontology/accepted-draft-contribution-recorded
                    (:event/type %))
                pending-events)
        drafts (->> (concat (evolution-review/get-concept-drafts
                             ctx (:run-id pass))
                            pending-drafts)
                    (filter #(contains? successful-attempt-ids (:attempt %)))
                    (unique-ev8-records :draft-id))
        draft-ids (set (map :draft-id drafts))
        quarantines (->> (concat (evolution-review/get-draft-quarantines
                                  ctx (:run-id pass))
                                 pending-quarantines)
                         (filter #(and (contains? draft-ids (:draft-id %))
                                       (= :structurally-malformed (:reason %))))
                         (unique-ev8-records :quarantine-id))
        contributions
        (->> (concat (evolution-review/get-accepted-draft-contributions
                      ctx (:run-id pass))
                     pending-contributions)
             (filter #(contains? draft-ids (:draft %)))
             (unique-ev8-records :contribution-id))
        accepted-concept-ids (set (map :concept contributions))
        reconciled-by-attempt (frequencies (map :attempt drafts))
        settled?
        (and (seq selected-keys)
             (every? #(some (fn [attempt]
                              (and (= % (:container-key attempt))
                                   (= :succeeded (:outcome attempt))))
                            selected-attempts)
                     selected-keys)
             (all-attributed-child-work-terminal? ctx run pass)
             (every? #(= (:drafts-produced %)
                         (get reconciled-by-attempt (:attempt-id %) 0))
                     successful-attempts))
        evaluated (count drafts)
        malformed (count quarantines)]
    (when settled?
      {:evaluated evaluated
       :malformed malformed
       :concepts-committed (count accepted-concept-ids)
       :systemic? (and (>= evaluated 50)
                       (> (* 2 malformed) evaluated))})))

(defn- source-pass-systemic-event
  [run pass {:keys [evaluated malformed systemic?]} now]
  (when systemic?
    (->event
     {:type :ontology/source-pass-systemic-malformation-failed
      :tags #{[:ontology (:ontology-id run)]
              [:evolution-run (:run-id pass)]
              [:source-pass (:pass-id pass)]}
      :body {:run-id (:run-id pass)
             :pass-id (:pass-id pass)
             :outcome :failed
             :reason :systemic-malformed-drafts
             :evaluated-drafts evaluated
             :malformed-drafts malformed
             :failed-at now}})))

(defn- source-pass-reconciliation-event
  [run pass {:keys [evaluated concepts-committed systemic?]} now]
  (when (and (= :running (:lifecycle run))
             (= :pending (:outcome pass))
             (not systemic?)
             (pos-int? concepts-committed))
    (->event
     {:type :ontology/source-pass-reconciled
      :tags #{[:ontology (:ontology-id run)]
              [:evolution-run (:run-id pass)]
              [:source-pass (:pass-id pass)]}
      :body {:run-id (:run-id pass)
             :pass-id (:pass-id pass)
             :outcome :reconciled
             :drafts-extracted evaluated
             :concepts-committed concepts-committed
             :reconciled-at now}})))

(def ^:private source-pass-settlement-cas-types
  #{:ontology/container-extraction-attempt-recorded
    :ontology/concept-draft-recorded
    :ontology/source-refused
    :ontology/source-pass-systemic-malformation-failed
    :ontology/source-pass-reconciled
    :ontology/evolution-run-terminal})

(defn- competing-source-pass-settlement?
  [run-id pass-id event]
  (case (:event/type event)
    :ontology/evolution-run-terminal
    (= run-id (:run-id event))

    :ontology/source-refused
    (= pass-id (:pass-id event))

    :ontology/source-pass-systemic-malformation-failed
    (= pass-id (:pass-id event))

    :ontology/source-pass-reconciled
    (= pass-id (:pass-id event))

    false))

(defn- pass-coordinate-unchanged?
  [run-id pass-id expected-attempt-ids expected-draft-ids events]
  (and (not-any? #(competing-source-pass-settlement? run-id pass-id %)
                 events)
       (= expected-attempt-ids
          (->> events
               (filter #(and (= :ontology/container-extraction-attempt-recorded
                                (:event/type %))
                             (= pass-id (:pass-id %))))
               (map :attempt-id)
               set))
       (= expected-draft-ids
          (->> events
               (filter #(and (= :ontology/concept-draft-recorded
                                (:event/type %))
                             (= pass-id (:pass %))))
               (map :draft-id)
               set))))

(defcommand :ontology reconcile-attributed-concept-drafts
  "Reconcile the exact terminal attributed child value at one attempt."
  {:authorized? tenant-scoped?}
  [{{:keys [attempt-id]} :command :as ctx}]
  (let [{:keys [pass attempt]} (attempt-scope ctx attempt-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        {:keys [model-spec-revision-id model-spec]}
        (when attempt (attributed-revision-values ctx attempt))
        revision (when model-spec-revision-id
                   (rm/get-model-spec-revision ctx model-spec-revision-id))
        source-id (when pass (source-identity/source-id (:source pass)))
        authored (when attempt (attributed-drafts ctx attempt))
        existing (when attempt (attempt-draft-events ctx attempt-id))]
    (cond
      (nil? attempt)
      (anomaly ::anom/not-found "Attributed Container attempt not found")

      (not= :succeeded (:outcome attempt))
      (anomaly ::anom/conflict "Attributed Container attempt did not succeed")

      (or (nil? run) (not= :running (:lifecycle run)))
      (anomaly ::anom/conflict "Evolution run is not reconcilable")

      (or (not (:selection-recorded pass))
          (not-any? #(= (:container-key attempt)
                        (if (map? %) (:name %) %))
                    (:selected-containers pass)))
      (anomaly ::anom/conflict "Container attempt is outside accepted Source selection")

      (or (nil? revision)
          (not= (:ontology-id run) (:ontology-id revision))
          (not= source-id (:source-id revision))
          (not= model-spec (get-in revision [:revision :body])))
      (anomaly ::anom/conflict "Attributed Model-spec revision is missing or mismatched")

      (not (vector? authored))
      (anomaly ::anom/incorrect "Attributed concept-drafts must be a vector")

      (seq existing)
      (let [old (mapv :payload-hash (sort-by :authored-ordinal existing))
            current (mapv orc/canonical-content-hash authored)
            expected-attempt-ids (set (map :attempt-id
                                            (:extraction-attempts pass)))
            expected-draft-ids
            (->> (evolution-review/get-concept-drafts ctx (:run-id pass))
                 (filter #(= (:pass-id pass) (:pass %)))
                 (map :draft-id)
                 set)
            systemic-already? (event-with-tag
                                ctx
                                :ontology/source-pass-systemic-malformation-failed
                                [:source-pass (:pass-id pass)])
            reconciliation-already? (event-with-tag
                                      ctx
                                      :ontology/source-pass-reconciled
                                      [:source-pass (:pass-id pass)])
            settlement (when (= old current)
                         (complete-source-pass-malformation ctx run pass []))
            now (now-str)
            systemic-event
            (when (and (= old current) (not systemic-already?))
              (source-pass-systemic-event
               run pass settlement now))
            reconciliation-event
            (when (and (= old current) (not reconciliation-already?))
              (source-pass-reconciliation-event
               run pass settlement now))
            settlement-event (or systemic-event reconciliation-event)]
        (if (= old current)
          (cond->
           {:command-result/data {:run-id (:run-id pass) :attempt-id attempt-id}}
            settlement-event
            (assoc :command-result/events [settlement-event]
                   :command-result/cas
                   {:types source-pass-settlement-cas-types
                    :tags #{[:evolution-run (:run-id pass)]}
                    :predicate-fn
                    (fn [prior]
                      (pass-coordinate-unchanged?
                       (:run-id pass) (:pass-id pass)
                       expected-attempt-ids expected-draft-ids
                       (into [] prior)))}))
          (anomaly ::anom/conflict
                   "Attributed Draft payload changed at an existing coordinate")))

      :else
      (let [now (now-str)
            durable-pass-attempt-ids
            (set (map :attempt-id (:extraction-attempts pass)))
            durable-pass-draft-ids
            (->> (evolution-review/get-concept-drafts ctx (:run-id pass))
                 (filter #(= (:pass-id pass) (:pass %)))
                 (map :draft-id)
                 set)
            events (vec
                    (mapcat (fn [ordinal draft]
                              (ev8-records-for-draft
                               ctx run pass attempt model-spec-revision-id model-spec
                               ordinal draft now))
                            (range) authored))
            settlement
            (complete-source-pass-malformation ctx run pass events)
            systemic-event
            (source-pass-systemic-event
             run pass settlement now)
            reconciliation-event
            (source-pass-reconciliation-event
             run pass settlement now)
            settlement-event (or systemic-event reconciliation-event)]
        {:command-result/events (cond-> (vec events)
                                  settlement-event (conj settlement-event))
         :command-result/data {:run-id (:run-id pass) :attempt-id attempt-id}
         :command-result/cas
         {:types source-pass-settlement-cas-types
          :tags #{[:evolution-run (:run-id pass)]}
          :predicate-fn
          (fn [prior]
            (pass-coordinate-unchanged?
             (:run-id pass) (:pass-id pass)
             durable-pass-attempt-ids durable-pass-draft-ids
             (into [] prior)))}}))))

(defcommand :ontology request-review-hold
  "Record one authorized case-scoped hold intent for a live Evolution run."
  {:authorized? tenant-scoped?}
  [{{:keys [review-case-id reason]} :command
    :keys [reviewer-id ontology-review-authorized? tenant-id] :as ctx}]
  (let [review (evolution-review/get-review-case ctx review-case-id)
        run (when review (rm/get-evolver-run ctx (:run review)))
        auth-request (when run
                       {:tenant-id tenant-id
                        :reviewer-id reviewer-id
                        :ontology-id (:ontology-id run)
                        :review-case-id review-case-id
                        :action :ontology/request-review-hold})
        authorized? (and reviewer-id ontology-review-authorized?
                         auth-request
                         (true? (ontology-review-authorized? auth-request)))
        outstanding (when run
                      (some #(when (= :requested (:status %)) %)
                            (evolution-review/get-review-holds ctx (:run-id run))))]
    (cond
      (or (nil? reviewer-id) (nil? ontology-review-authorized?))
      (anomaly ::anom/forbidden "Ontology Review authorization is required")

      (nil? review)
      (anomaly ::anom/not-found "Review case not found")

      (not authorized?)
      (anomaly ::anom/forbidden "Reviewer is not authorized for this case")

      (not= :open (:status review))
      (anomaly ::anom/conflict "Review case is not open")

      (not= :running (:lifecycle run))
      {:command-result/events []
       :command-result/data {:run-id (:run-id run)
                             :reason :run-already-finished}}

      (str/blank? reason)
      (anomaly ::anom/incorrect "Review hold reason must be nonblank")

      outstanding
      (anomaly ::anom/conflict "Evolution run already has an outstanding Review hold")

      :else
      (let [hold-id (stable-uuid-from (str "review-hold:" review-case-id))
            now (now-str)]
        {:command-result/events
         [(->event {:type :ontology/review-hold-requested
                    :tags #{[:ontology (:ontology-id run)]
                            [:evolution-run (:run-id run)]
                            [:review-case review-case-id]
                            [:review-hold hold-id]}
                    :body {:hold-id hold-id
                           :review review-case-id
                           :review-case-id review-case-id
                           :run (:run-id run)
                           :reviewer reviewer-id
                           :reason reason
                           :status :requested
                           :requested-at now
                           :resolved-at nil}})]
         :command-result/data {:hold-id hold-id :run-id (:run-id run)}
         :command-result/cas
         {:types #{:ontology/review-hold-requested}
          :tags #{[:evolution-run (:run-id run)]}
          :predicate-fn
          (fn [events]
            (not-any? #(= :requested (:status %)) (into [] events)))}}))))

(defcommand :ontology confirm-review-hold
  "Confirm only exact durable terminal ORC block evidence for a requested hold."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id execution-trace-id review-case-id hold-id]} :command :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        hold (some #(when (= hold-id (:hold-id %)) %)
                   (evolution-review/get-review-holds ctx run-id))
        completion
        (last
         (into []
               (es/read (:event-store ctx)
                        {:tenant-id (:tenant-id ctx)
                         :types #{:sheet/tree-tick-completed}
                         :tags #{[:tick execution-trace-id]}})))
        expected-payload {:kind :ontology-review-hold
                          :run-id run-id
                          :review-case-id review-case-id
                          :hold-id hold-id}]
    (cond
      (nil? run) (anomaly ::anom/not-found "Evolution run not found")
      (not= execution-trace-id (:execution-trace-id run))
      (anomaly ::anom/conflict "Review block is not the linked Evolution root")
      (or (nil? hold)
          (not= :requested (:status hold))
          (not= review-case-id (:review hold)))
      (anomaly ::anom/conflict "Review hold is not outstanding for this case")
      (or (not= :blocked (:root-status completion))
          (not= expected-payload (:block-payload completion)))
      (anomaly ::anom/conflict "Exact terminal Review block evidence is absent")
      :else
      (let [now (now-str)]
        {:command-result/events
         [(->event {:type :ontology/review-hold-confirmed
                    :tags #{[:ontology (:ontology-id run)]
                            [:evolution-run run-id]
                            [:tick execution-trace-id]
                            [:review-case review-case-id]
                            [:review-hold hold-id]}
                    :body {:hold-id hold-id
                           :review review-case-id
                           :review-case-id review-case-id
                           :run run-id
                           :execution-trace-id execution-trace-id
                           :status :confirmed
                           :resolved-at now}})]
         :command-result/data {:hold-id hold-id :status :confirmed}
         :command-result/cas
         {:types #{:ontology/review-hold-confirmed}
          :tags #{[:review-hold hold-id]}
         :predicate-fn (fn [events] (empty? (into [] events)))}}))))

(defcommand :ontology record-review-hold-lost-race
  "Resolve an outstanding hold only after another immutable terminal cause won."
  {:authorized? tenant-scoped?}
  [{{:keys [run-id execution-trace-id review-case-id hold-id]} :command :as ctx}]
  (let [run (rm/get-evolver-run ctx run-id)
        hold (some #(when (= hold-id (:hold-id %)) %)
                   (evolution-review/get-review-holds ctx run-id))]
    (cond
      (nil? run) (anomaly ::anom/not-found "Evolution run not found")
      (not= execution-trace-id (:execution-trace-id run))
      (anomaly ::anom/conflict "Review hold is not linked to this Evolution root")
      (or (nil? hold) (not= review-case-id (:review hold)))
      (anomaly ::anom/conflict "Review hold is not owned by this case")
      (= :lost-race (:status hold))
      {:command-result/events []
       :command-result/data {:hold-id hold-id :status :lost-race}}
      (not= :requested (:status hold))
      (anomaly ::anom/conflict "Review hold is not outstanding")
      (or (not= :terminal (:lifecycle run))
          (= :review-required (:termination-reason run)))
      (anomaly ::anom/conflict "Another terminal cause has not won")
      :else
      (let [now (now-str)]
        {:command-result/events
         [(->event {:type :ontology/review-hold-lost-race
                    :tags #{[:ontology (:ontology-id run)]
                            [:evolution-run run-id]
                            [:tick execution-trace-id]
                            [:review-case review-case-id]
                            [:review-hold hold-id]}
                    :body {:hold-id hold-id
                           :review review-case-id
                           :review-case-id review-case-id
                           :run run-id
                           :execution-trace-id execution-trace-id
                           :status :lost-race
                           :resolved-at now}})]
         :command-result/data {:hold-id hold-id :status :lost-race}
         :command-result/cas
         {:types #{:ontology/review-hold-confirmed
                   :ontology/review-hold-lost-race}
          :tags #{[:review-hold hold-id]}
          :predicate-fn
          (fn [events]
            (not-any? #(contains? #{:ontology/review-hold-confirmed
                                    :ontology/review-hold-lost-race}
                                  (:event/type %))
                      (into [] events)))}}))))

(defcommand :ontology dismiss-review-case
  "Close one exact open Review case by an authorized reviewer."
  {:authorized? tenant-scoped?}
  [{{:keys [review-case-id reason]} :command
    :keys [reviewer-id ontology-review-authorized? tenant-id] :as ctx}]
  (let [review (evolution-review/get-review-case ctx review-case-id)
        run (when review (rm/get-evolver-run ctx (:run review)))
        auth-request (when run
                       {:tenant-id tenant-id
                        :reviewer-id reviewer-id
                        :ontology-id (:ontology-id run)
                        :review-case-id review-case-id
                        :action :ontology/dismiss-review-case})
        authorized? (and reviewer-id ontology-review-authorized? auth-request
                         (true? (ontology-review-authorized? auth-request)))]
    (cond
      (or (nil? reviewer-id) (nil? ontology-review-authorized?))
      (anomaly ::anom/forbidden "Ontology Review authorization is required")

      (nil? review)
      (anomaly ::anom/not-found "Review case not found")

      (not authorized?)
      (anomaly ::anom/forbidden "Reviewer is not authorized for this case")

      (not= :open (:status review))
      (anomaly ::anom/conflict "Review case is not open")

      (str/blank? reason)
      (anomaly ::anom/incorrect "Review dismissal reason must be nonblank")

      :else
      (let [now (now-str)]
        {:command-result/events
         [(->event {:type :ontology/review-case-dismissed
                    :tags #{[:ontology (:ontology-id run)]
                            [:evolution-run (:run-id run)]
                            [:review-case review-case-id]}
                    :body {:review-case-id review-case-id
                           :run (:run-id run)
                           :status :dismissed
                           :resolution reason
                           :decided-by reviewer-id
                           :resolved-at now}})]
         :command-result/data {:review-case-id review-case-id}
         :command-result/cas
         {:types #{:ontology/review-case-dismissed
                   :ontology/review-case-resolved
                   :ontology/review-correction-started}
          :tags #{[:review-case review-case-id]}
          :predicate-fn (fn [events] (empty? (into [] events)))}}))))

(defcommand :ontology approve-review-correction
  "Authorize one stable corrective run without resolving its owning case."
  {:authorized? tenant-scoped?}
  [{{:keys [review-case-id approval-id corrected-source fresh-budget]} :command
    :keys [reviewer-id ontology-review-authorized? tenant-id] :as ctx}]
  (let [review (evolution-review/get-review-case ctx review-case-id)
        original-run (when review (rm/get-evolver-run ctx (:run review)))
        quarantine (when review
                     (some #(when (= (:quarantine review) (:quarantine-id %)) %)
                           (evolution-review/get-draft-quarantines
                            ctx (:run review))))
        pass (when quarantine (rm/get-source-pass ctx (:pass quarantine)))
        reviewed-source (:source pass)
        existing-corrections
        (when original-run
          (evolution-review/get-review-corrections ctx (:run-id original-run)))
        replay (some #(when (= approval-id (:approval-id %)) %) existing-corrections)
        exact-replay?
        (and replay
             (= {:approval-id approval-id
                 :review review-case-id
                 :review-case-id review-case-id
                 :run (:run-id original-run)
                 :reviewer reviewer-id
                 :corrected-source corrected-source
                 :fresh-budget fresh-budget}
                (select-keys replay
                             [:approval-id :review :review-case-id :run :reviewer
                              :corrected-source :fresh-budget])))
        active (some #(when (and (= review-case-id (:review-case-id %))
                                 (= :active (:status %)))
                        %)
                     existing-corrections)
        auth-request (when original-run
                       {:tenant-id tenant-id
                        :reviewer-id reviewer-id
                        :ontology-id (:ontology-id original-run)
                        :review-case-id review-case-id
                        :action :ontology/approve-review-correction})
        authorized? (and reviewer-id ontology-review-authorized? auth-request
                         (true? (ontology-review-authorized? auth-request)))
        limits (:limits fresh-budget)
        dimensions (mapv :dimension limits)
        retained (vec (remove #(= reviewed-source %) (:sources original-run)))
        correction-run-params
        (fn [correction]
          {:command/id (:corrective-run correction)
           :ontology-id (:ontology-id original-run)
           :goal (:goal original-run)
           :sources (mapv #(if (= reviewed-source %)
                             (:corrected-source correction)
                             %)
                          (:sources original-run))
           :budget (:fresh-budget correction)
           :retrieval-profile (:retrieval-profile original-run)
           :mandatory-stages (:mandatory-stages original-run)
           :max-container-extraction-attempts
           (:max-container-extraction-attempts original-run)})]
    (cond
      (or (nil? reviewer-id) (nil? ontology-review-authorized?))
      (anomaly ::anom/forbidden "Ontology Review authorization is required")

      (nil? review) (anomaly ::anom/not-found "Review case not found")
      (not authorized?)
      (anomaly ::anom/forbidden "Reviewer is not authorized for this case")

      exact-replay?
      {:command-result/events []
       :command-result/data {:correction-id (:correction-id replay)
                             :corrective-run-id (:corrective-run replay)
                             :replayed? true
                             :run-params (correction-run-params replay)}}

      replay
      (anomaly ::anom/conflict
               "Approval identity conflicts with an existing correction")

      (not= :open (:status review))
      (anomaly ::anom/conflict "Review case is not open")

      (not= :terminal (:lifecycle original-run))
      (anomaly ::anom/conflict "Original Evolution run is not terminal")

      (some #(= :requested (:status %))
            (evolution-review/get-review-holds ctx (:run-id original-run)))
      (anomaly ::anom/conflict "Original Review hold is not reconciled")

      active
      (anomaly ::anom/conflict "Review case already has an active correction")

      (not (valid-source-input? corrected-source))
      (anomaly ::anom/incorrect
               "Corrected Source input requires a supported type and nonblank path or content")

      (= reviewed-source corrected-source)
      (anomaly ::anom/conflict "Corrected Source must replace the reviewed Source")

      (some #(= corrected-source %) retained)
      (anomaly ::anom/conflict "Corrected Source collides with a retained Source")

      (or (empty? limits) (some #(not (pos? (:amount %))) limits))
      (anomaly ::anom/incorrect "Fresh corrective budget limits must be positive")

      (unrepresentable-evolution-safety-cap? fresh-budget)
      (anomaly ::anom/incorrect
               "The Evolution CQ budget cannot represent its strictly larger execution safety cap")

      (not= (count dimensions) (count (distinct dimensions)))
      (anomaly ::anom/incorrect "Fresh corrective budget dimensions must be unique")

      (some #(not (supported-evolution-limit? %)) limits)
      (anomaly ::anom/unsupported
               "An enforced Evolution budget dimension is unsupported")

      :else
      (let [correction-id
            (stable-uuid-from (str "review-correction:" review-case-id ":" approval-id))
            corrective-run-id
            (stable-uuid-from (str "corrective-evolution-run:" correction-id))
            now (now-str)]
        {:command-result/events
         [(->event {:type :ontology/review-correction-started
                    :tags #{[:ontology (:ontology-id original-run)]
                            [:evolution-run (:run-id original-run)]
                            [:corrective-evolution-run corrective-run-id]
                            [:review-case review-case-id]
                            [:review-correction correction-id]}
                    :body {:correction-id correction-id
                           :approval-id approval-id
                           :review review-case-id
                           :review-case-id review-case-id
                           :run (:run-id original-run)
                           :corrective-run corrective-run-id
                           :reviewer reviewer-id
                           :corrected-source corrected-source
                           :fresh-budget fresh-budget
                           :status :active
                           :authorized-at now
                           :completed-at nil}})]
         :command-result/data
         {:correction-id correction-id
          :corrective-run-id corrective-run-id
          :run-params
          (correction-run-params
           {:corrective-run corrective-run-id
            :corrected-source corrected-source
            :fresh-budget fresh-budget})}
         :command-result/cas
         {:types #{:ontology/review-correction-started
                   :ontology/review-correction-accepted
                   :ontology/review-correction-unsuccessful
                   :ontology/review-case-dismissed
                   :ontology/review-case-resolved}
          :tags #{[:review-case review-case-id]}
          :predicate-fn
          (fn [events]
            (let [history (into [] events)
                  terminal-corrections
                  (into #{}
                        (keep #(when (contains?
                                      #{:ontology/review-correction-accepted
                                        :ontology/review-correction-unsuccessful}
                                      (:event/type %))
                                 (:correction-id %)))
                        history)]
              (and (not-any? #(contains?
                               #{:ontology/review-case-dismissed
                                 :ontology/review-case-resolved}
                               (:event/type %))
                             history)
                   (not-any? #(and (= :ontology/review-correction-started
                                      (:event/type %))
                                   (not (contains? terminal-corrections
                                                   (:correction-id %))))
                             history))))}}))))

(defcommand :ontology reconcile-review-correction-terminal
  "Resolve or reopen the owning case from one exact corrective terminal fact."
  {:authorized? tenant-scoped?}
  [{{:keys [correction-id run-id execution-trace-id]} :command :as ctx}]
  (let [started (event-with-tag ctx :ontology/review-correction-started
                                [:review-correction correction-id])
        original-run-id (:run started)
        correction
        (when original-run-id
          (some #(when (= correction-id (:correction-id %)) %)
                (evolution-review/get-review-corrections ctx original-run-id)))
        original-run (when original-run-id
                       (rm/get-evolver-run ctx original-run-id))
        review (when started
                 (evolution-review/get-review-case ctx (:review started)))
        quarantine
        (when review
          (some #(when (= (:quarantine review) (:quarantine-id %)) %)
                (evolution-review/get-draft-quarantines ctx original-run-id)))
        pass (when quarantine (rm/get-source-pass ctx (:pass quarantine)))
        reviewed-source (:source pass)
        corrective-run (rm/get-evolver-run ctx run-id)
        expected-corrective-run
        (when (and correction original-run pass
                   (some #(= reviewed-source %) (:sources original-run)))
          {:run-id (:corrective-run correction)
           :ontology-id (:ontology-id original-run)
           :goal (:goal original-run)
           :sources (mapv #(if (= reviewed-source %)
                             (:corrected-source correction)
                             %)
                          (:sources original-run))
           :budget (:fresh-budget correction)
           :retrieval-profile (:retrieval-profile original-run)
           :mandatory-stages (:mandatory-stages original-run)
           :max-container-extraction-attempts
           (:max-container-extraction-attempts original-run)})
        terminal (event-with-tag ctx :ontology/evolution-run-terminal
                                 [:evolution-run run-id])]
    (cond
      (nil? started) (anomaly ::anom/not-found "Review correction not found")
      (nil? correction) (anomaly ::anom/not-found "Review correction is not projected")
      (contains? #{:accepted :unsuccessful} (:status correction))
      {:command-result/events []
       :command-result/data {:correction-id correction-id
                             :status (:status correction)}}
      (not= :active (:status correction))
      (anomaly ::anom/conflict "Review correction is not active")
      (or (nil? review)
          (not= correction-id (:correction-id started))
          (not= (:review started) (:review-case-id review))
          (not= :correction-in-progress (:status review)))
      (anomaly ::anom/conflict "Review case does not own this active correction")
      (or (nil? corrective-run)
          (nil? expected-corrective-run)
          (not= run-id (:corrective-run started))
          (not= expected-corrective-run
                (select-keys corrective-run
                             [:run-id :ontology-id :goal :sources :budget
                              :retrieval-profile :mandatory-stages
                              :max-container-extraction-attempts]))
          (not= :terminal (:lifecycle corrective-run))
          (not= (evolution-trace-id run-id) execution-trace-id)
          (not= execution-trace-id (:execution-trace-id corrective-run))
          (not= execution-trace-id (:execution-trace-id terminal))
          (not= run-id (:run-id terminal)))
      (anomaly ::anom/conflict "Corrective terminal is not exactly linked and durable")
      :else
      (let [accepted? (= :complete (:outcome corrective-run))
            completed-at (now-str)
            correction-type (if accepted?
                              :ontology/review-correction-accepted
                              :ontology/review-correction-unsuccessful)
            case-type (if accepted?
                        :ontology/review-case-resolved
                        :ontology/review-case-reopened)
            case-body
            (if accepted?
              {:review-case-id (:review started)
               :run original-run-id
               :correction-id correction-id
               :status :resolved
               :resolution :correction-accepted
               :decided-by (:reviewer started)
               :resolved-at completed-at}
              {:review-case-id (:review started)
               :run original-run-id
               :correction-id correction-id
               :status :open
               :resolution nil
               :decided-by nil
               :resolved-at nil})]
        {:command-result/events
         [(->event {:type correction-type
                    :tags #{[:ontology (:ontology-id corrective-run)]
                            [:evolution-run original-run-id]
                            [:corrective-evolution-run run-id]
                            [:review-case (:review started)]
                            [:review-correction correction-id]}
                    :body {:correction-id correction-id
                           :review (:review started)
                           :review-case-id (:review started)
                           :run original-run-id
                           :corrective-run run-id
                           :status (if accepted? :accepted :unsuccessful)
                           :completed-at completed-at}})
          (->event {:type case-type
                    :tags #{[:ontology (:ontology-id corrective-run)]
                            [:evolution-run original-run-id]
                            [:review-case (:review started)]
                            [:review-correction correction-id]}
                    :body case-body})]
         :command-result/data {:correction-id correction-id
                               :status (if accepted? :accepted :unsuccessful)}
         :command-result/cas
         {:types #{:ontology/review-correction-accepted
                   :ontology/review-correction-unsuccessful}
          :tags #{[:review-correction correction-id]}
          :predicate-fn (fn [events] (empty? (into [] events)))}}))))

(defcommand :ontology record-keying-proposal
  "Record and surface one explicit, justified Identity-keying exception request
   on its producer-owned Source pass. This records no acceptance decision."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id proposal]} :command
    :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        entity-type (:entity-type proposal)
        proposed-entity-type (get-in proposal [:proposed-keying :entity-type])
        keying-fields (get-in proposal [:proposed-keying :keying-fields])]
    (cond
      (nil? pass)
      (anomaly ::anom/not-found (str "Source pass not found: " pass-id))

      (nil? run)
      (anomaly ::anom/not-found
               (str "Evolution run not found for Source pass: " pass-id))

      (or (not (nonblank? entity-type))
          (not (nonblank? (:justification proposal)))
          (not= entity-type proposed-entity-type)
          (not (set? keying-fields))
          (empty? keying-fields)
          (some (complement nonblank?) keying-fields))
      (anomaly ::anom/incorrect
               "A Keying proposal requires matching nonblank entity types, a nonblank justification, and a nonempty set of nonblank keying fields")

      :else
      {:command-result/events
       [(->event
         {:type :ontology/keying-proposal-recorded
          :tags #{[:ontology (:ontology-id run)]
                  [:evolution-run (:run-id pass)]
                  [:source-pass pass-id]}
          :body {:ontology-id (:ontology-id run)
                 :run-id (:run-id pass)
                 :pass-id pass-id
                 :proposal proposal
                 :surfaced true
                 :recorded-at (now-str)}})]
       :command-result/data {:pass-id pass-id}})))

(defcommand :ontology offer-prior-model-spec
  "Offer the exact current Model-spec revision to its tenant-owned Source pass.
   Absence is explicit and appends no placeholder fact."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id]} :command
    :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        source-id (when pass (source-identity/source-id (:source pass)))
        revision (when (and run (nonblank? source-id))
                   (rm/get-current-model-spec ctx (:ontology-id run) source-id))]
    (cond
      (nil? pass)
      (anomaly ::anom/not-found (str "Source pass not found: " pass-id))

      (nil? run)
      (anomaly ::anom/not-found
               (str "Evolution run not found for Source pass: " pass-id))

      (nil? revision)
      {:command-result/events []
       :command-result/data {:pass-id pass-id :reason :no-prior}}

      :else
      {:command-result/events
       [(->event
         {:type :ontology/prior-model-spec-offered
          :tags #{[:ontology (:ontology-id run)]
                  [:evolution-run (:run-id pass)]
                  [:source-pass pass-id]
                  [:model-spec-revision (:event-id revision)]}
          :body {:ontology-id (:ontology-id run)
                 :run-id (:run-id pass)
                 :pass-id pass-id
                 :prior-revision-id (:event-id revision)
                 :prior-revision revision
                 :offered-at (now-str)}})]
       :command-result/data {:pass-id pass-id
                             :prior-revision-id (:event-id revision)}})))

(def ^:private carry-forward-outcomes
  {:keep :kept
   :update :updated
   :retire :retired
   :uncertain :retained})

(defcommand :ontology record-carry-forward-decisions
  "Record one exhaustive decision for every type in the exact offered revision."
  {:authorized? tenant-scoped?}
  [{{:keys [pass-id prior-revision-id decisions]} :command
    :as ctx}]
  (let [pass (rm/get-source-pass ctx pass-id)
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        resolved (rm/get-model-spec-revision ctx prior-revision-id)
        revision (:revision resolved)
        prior-types (mapv :type (get-in revision [:body :entity-types]))
        decision-types (mapv :entity-type decisions)
        source-id (when pass (source-identity/source-id (:source pass)))
        current (when (and run (nonblank? source-id))
                  (rm/get-current-model-spec ctx (:ontology-id run) source-id))]
    (cond
      (nil? pass)
      (anomaly ::anom/not-found (str "Source pass not found: " pass-id))

      (nil? run)
      (anomaly ::anom/not-found
               (str "Evolution run not found for Source pass: " pass-id))

      (or (nil? resolved)
          (not= (:ontology-id run) (:ontology-id resolved))
          (not= source-id (:source-id resolved))
          (not= prior-revision-id (:event-id current))
          (not= prior-revision-id (:prior-model-spec-revision-id pass)))
      (anomaly ::anom/conflict
               "Carry-forward decisions require the exact offered current revision")

      (or (empty? decisions)
          (not= (count decision-types) (count (set decision-types)))
          (not= (set prior-types) (set decision-types))
          (some #(not (contains? carry-forward-outcomes (:decision %))) decisions))
      (anomaly ::anom/incorrect
               "Carry-forward requires exactly one valid decision for every prior entity type")

      :else
      (let [projected-decisions
            (mapv (fn [{:keys [decision] :as item}]
                    (assoc item :outcome (get carry-forward-outcomes decision)))
                  decisions)]
        {:command-result/events
         [(->event
           {:type :ontology/carry-forward-decisions-recorded
            :tags #{[:ontology (:ontology-id run)]
                    [:evolution-run (:run-id pass)]
                    [:source-pass pass-id]
                    [:model-spec-revision prior-revision-id]}
            :body {:ontology-id (:ontology-id run)
                   :run-id (:run-id pass)
                   :pass-id pass-id
                   :prior-revision-id prior-revision-id
                   :decisions projected-decisions
                   :recorded-at (now-str)}})]
         :command-result/data {:pass-id pass-id
                               :prior-revision-id prior-revision-id}}))))
