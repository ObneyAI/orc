(ns ai.obney.orc.ontology.core.queries
  "Ontology query handlers.

   Queries for:
   - Concept graph access
   - Tree profile retrieval
   - Node learning aggregation
   - Similar tree discovery
   - TTL export"
  (:require [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.static-ontology :as static]
            [ai.obney.orc.ontology.core.serialization :as serialization]
            [ai.obney.grain.query-processor.interface :refer [defquery]]
            [ai.obney.grain.event-store-v3.interface :as event-store]
            [cognitect.anomalies :as anom]))

;; =============================================================================
;; Concept Queries
;; =============================================================================

(defn tenant-scoped? [ctx]
  (some? (:tenant-id ctx)))

(defquery :ontology get-ontology
  "Get an ontology lifecycle record by stable identity."
  {:authorized? tenant-scoped?}
  [{{:keys [ontology-id]} :query :as ctx}]
  (if-let [ontology (rm/get-ontology ctx ontology-id)]
    {:query/result ontology}
    {::anom/category ::anom/not-found
     ::anom/message (str "Ontology not found: " ontology-id)}))

(defquery :ontology list-ontologies
  "List ontology lifecycle records visible to the caller's tenant."
  {:authorized? tenant-scoped?}
  [{:keys [] :as ctx}]
  {:query/result (rm/list-ontologies ctx)})

(defquery :ontology get-budget-reservations
  {:authorized? tenant-scoped?}
  "Return the durable parent-budget reservation ledger for one Evolution run."
  [{{:keys [run-id]} :query :as ctx}]
  {:query/result (rm/get-budget-reservations ctx run-id)})

(defquery :ontology get-attributed-relationship-drafts
  {:authorized? tenant-scoped?}
  "Return ordered raw Relationship-draft occurrences owned by one run."
  [{{:keys [run-id]} :query :as ctx}]
  {:query/result (rm/get-attributed-relationship-drafts ctx run-id)})

(defquery :ontology get-attributed-model-outputs
  {:authorized? tenant-scoped?}
  "Return accepted Model evidence in the owning run's Source-pass order."
  [{{:keys [run-id]} :query :as ctx}]
  (if (rm/get-evolver-run ctx run-id)
    {:query/result (rm/get-attributed-model-outputs ctx run-id)}
    {::anom/category ::anom/not-found
     ::anom/message (str "Evolution run not found: " run-id)}))

(defquery :ontology get-producer-input-ledger
  {:authorized? tenant-scoped?}
  "Return the canonical composed Producer input ledger for one run."
  [{{:keys [run-id]} :query :as ctx}]
  (if (rm/get-evolver-run ctx run-id)
    (let [ledger (rm/get-producer-input-ledger ctx run-id)]
      (if (::anom/category ledger)
        ledger
        {:query/result ledger}))
    {::anom/category ::anom/not-found
     ::anom/message (str "Evolution run not found: " run-id)}))

(defquery :ontology get-producer-input-intake-failures
  {:authorized? tenant-scoped?}
  "Return immutable Producer-input failures in Source-pass/causal order."
  [{{:keys [run-id]} :query :as ctx}]
  {:query/result (rm/get-producer-input-intake-failures ctx run-id)})

(defquery :ontology get-evolution-competency-questions
  {:authorized? tenant-scoped?}
  "Return the ordered Questions owned by one Evolution run."
  [{{:keys [run-id]} :query :as ctx}]
  {:query/result (rm/get-evolution-competency-questions ctx run-id)})

(defquery :ontology get-evolution-competency-question
  {:authorized? tenant-scoped?}
  "Return one run-owned Question and its immutable evidence graph."
  [{{:keys [run-id question-id]} :query :as ctx}]
  (if-let [question (rm/get-evolution-competency-question ctx run-id question-id)]
    {:query/result question}
    {::anom/category ::anom/not-found
     ::anom/message (str "Competency question not found: " question-id)}))

(defquery :ontology get-concepts
  "Get concepts from the ontology, optionally filtered by scope, broader-uri
   and (S02) ontology-id / ontology-ids."
  ;; UNION: main's auth attribute + our S02 section-scoping params. The body
  ;; below (unconflicted) already reads ontology-id/ontology-ids, so taking
  ;; main's arg vector alone would not compile.
  {:authorized? tenant-scoped?}
  [{{:keys [scope broader-uri include-narrower? ontology-id ontology-ids]} :query
    :keys [event-store] :as ctx}]
  (let [scope-opts (cond-> {:scope scope :broader-uri broader-uri}
                     ontology-id (assoc :ontology-id ontology-id)
                     (seq ontology-ids) (assoc :ontology-ids ontology-ids))
        concepts (rm/get-concepts ctx scope-opts)
        narrower-opts (cond-> {}
                        ontology-id (assoc :ontology-id ontology-id)
                        (seq ontology-ids) (assoc :ontology-ids ontology-ids))
        ;; Optionally include narrower concepts for each
        result (if include-narrower?
                 (mapv (fn [c]
                         (assoc c :narrower-concepts
                                (rm/get-narrower-concepts ctx (:uri c) narrower-opts)))
                       concepts)
                 concepts)]
    {:query/result result}))

(defquery :ontology get-concept
  "Get a single concept by URI. S02: accepts optional :ontology-id /
   :ontology-ids for section-scoped lookup."
  {:authorized? tenant-scoped?}
  [{{:keys [uri ontology-id ontology-ids]} :query
    :keys [event-store] :as ctx}]
  (let [opts (cond-> {}
               ontology-id (assoc :ontology-id ontology-id)
               (seq ontology-ids) (assoc :ontology-ids ontology-ids))
        concept (if (seq opts)
                  (rm/get-concept-by-uri ctx uri opts)
                  (rm/get-concept-by-uri ctx uri))]
    (if concept
      {:query/result concept}
      ;; Fall back to static ontology (unscoped — static is a single corpus)
      (if-let [static-concept (static/get-concept-by-uri uri)]
        {:query/result static-concept}
        {::anom/category ::anom/not-found
         ::anom/message (str "Concept not found: " uri)}))))

(defquery :ontology get-static-concepts
  "Get concepts from the static ontology definitions."
  [{{:keys [scope]} :query}]
  (let [concepts (if scope
                   (static/get-concepts-by-scope scope)
                   (static/get-all-static-concepts))]
    {:query/result concepts}))

(defquery :ontology concept-statistics
  "Get statistics about the concept graph. S02: accepts optional
   :ontology-id / :ontology-ids for section-scoped statistics."
  {:authorized? tenant-scoped?}
  [{{:keys [ontology-id ontology-ids]} :query
    :keys [event-store] :as ctx}]
  (let [opts (cond-> {}
               ontology-id (assoc :ontology-id ontology-id)
               (seq ontology-ids) (assoc :ontology-ids ontology-ids))]
    {:query/result (if (seq opts)
                     (rm/concept-statistics ctx opts)
                     (rm/concept-statistics ctx))}))

;; =============================================================================
;; Tree Profile Queries
;; =============================================================================

(defquery :ontology get-tree-profile
  "Get the profile for a specific tree, including strengths, weaknesses, and capabilities."
  [{{:keys [tree-id]} :query
    :keys [event-store] :as ctx}]
  (if-let [profile (rm/get-tree-profile ctx tree-id)]
    {:query/result profile}
    {::anom/category ::anom/not-found
     ::anom/message (str "Tree profile not found: " tree-id)}))

(defquery :ontology list-tree-profiles
  "List all tree profiles."
  [{{:keys []} :query
    :keys [event-store] :as ctx}]
  {:query/result (rm/get-all-tree-profiles ctx)})

(defquery :ontology tree-profile-statistics
  "Get statistics about tree profiles."
  [{{:keys []} :query
    :keys [event-store] :as ctx}]
  {:query/result (rm/tree-profile-statistics ctx)})

;; =============================================================================
;; Similar Tree Discovery
;; =============================================================================

(defquery :ontology find-similar-trees
  "Find trees that solve a similar problem type with optional filtering.

   Args:
   - problem-type: The problem URI to search for
   - required-patterns: Optional set of success patterns the tree must have
   - min-success-rate: Minimum success rate threshold
   - limit: Maximum number of results"
  [{{:keys [problem-type required-patterns min-success-rate limit]} :query
    :keys [event-store] :as ctx}]
  (let [trees (rm/find-trees-by-problem ctx problem-type)
        ;; Apply additional filters
        filtered (cond->> trees
                   min-success-rate
                   (filter (fn [p]
                             (some #(and (= problem-type (:problem-uri %))
                                         (>= (:success-rate %) min-success-rate))
                                   (:solves p))))

                   required-patterns
                   (filter (fn [p]
                             (let [tree-patterns (set (map :pattern (:strengths p)))]
                               (every? tree-patterns required-patterns))))

                   limit
                   (take limit))]
    {:query/result (vec filtered)}))

(defquery :ontology find-failure-patterns
  "Find common failure patterns for a given problem type.

   Args:
   - problem-type: The problem URI to search for
   - min-frequency: Minimum frequency to include"
  [{{:keys [problem-type min-frequency]} :query
    :keys [event-store] :as ctx}]
  (let [;; Get all trees that solve this problem
        trees (rm/find-trees-by-problem ctx problem-type)
        ;; Collect all weaknesses from these trees
        all-weaknesses (mapcat :weaknesses trees)
        ;; Group by failure URI
        by-failure (group-by :failure all-weaknesses)
        ;; Calculate aggregate stats
        patterns (->> by-failure
                      (map (fn [[failure-uri weaknesses]]
                             {:failure-uri failure-uri
                              :occurrence-count (count weaknesses)
                              :avg-frequency (/ (reduce + (map :frequency weaknesses))
                                                (count weaknesses))
                              :severities (frequencies (map :severity weaknesses))
                              :common-triggers (->> weaknesses
                                                    (mapcat :triggers)
                                                    frequencies
                                                    (sort-by val >)
                                                    (take 5)
                                                    (map first)
                                                    vec)}))
                      (filter #(or (nil? min-frequency)
                                   (>= (:avg-frequency %) min-frequency)))
                      (sort-by :occurrence-count >)
                      vec)]
    {:query/result patterns}))

;; =============================================================================
;; Node Learning Queries
;; =============================================================================

(defquery :ontology get-node-type-learnings
  "Get aggregated learnings for a specific node type."
  [{{:keys [node-type]} :query
    :keys [event-store] :as ctx}]
  (let [node-type-kw (if (keyword? node-type) node-type (keyword node-type))]
    (if-let [learnings (rm/get-node-type-learnings ctx node-type-kw)]
      {:query/result learnings}
      {:query/result {}})))

(defquery :ontology list-node-learnings
  "List all node learnings aggregated by type."
  [{{:keys []} :query
    :keys [event-store] :as ctx}]
  {:query/result (rm/get-all-node-learnings ctx)})

(defquery :ontology node-learning-statistics
  "Get statistics about node-level learning."
  [{{:keys []} :query
    :keys [event-store] :as ctx}]
  {:query/result (rm/node-learning-statistics ctx)})

;; =============================================================================
;; W1b — Container Shape Verdicts Query
;; =============================================================================

(defquery :ontology list-container-shapes
  "W1b: list the persisted container-shape verdicts for an ontology-id — the
   :ontology/container-shape-classified events W1b emits during container
   selection, read directly from the event log by the [:ontology ontology-id]
   tag.

   v1 semantics: returns a PLAIN CHRONOLOGICAL list (append order). A source
   re-classified across runs therefore appears as multiple entries for the same
   (source, container); callers wanting latest-per-(source,container) dedupe
   downstream. Each entry is the event body (ontology-id / source-type /
   source-path / container-name / shape / keep? / roles / bounded-sample? /
   row-count / header / stats / columns-truncated / recorded-at). Pure read."
  [{{:keys [ontology-id]} :query
    :keys [event-store] :as ctx}]
  (let [events (->> (event-store/read (:event-store ctx)
                                      {:types #{:ontology/container-shape-classified}
                                       :tags #{[:ontology ontology-id]}
                                       :tenant-id (:tenant-id ctx)})
                    (into []))
        verdicts (mapv (fn [e]
                         (select-keys e [:ontology-id :source-type :source-path
                                         :container-name :shape :keep? :roles
                                         :bounded-sample? :row-count :header :stats
                                         :columns-truncated :recorded-at]))
                       events)]
    {:query/result verdicts}))

;; =============================================================================
;; TTL Export Query
;; =============================================================================

(defquery :ontology export-ttl
  "Export ontology to SKOS/OWL Turtle format.

   Args:
   - scope: Optional filter (:failure, :success, :problem)
   - include-instances?: Include tree profiles and node experiences
   - include-profiles?: Include tree profiles specifically
   - include-experiences?: Include node experiences specifically
   - base-uri: Base URI for the ontology"
  [{{:keys [scope include-instances? include-profiles? include-experiences? base-uri]} :query
    :keys [event-store] :as ctx}]
  (let [;; Determine what to include
        include-profiles (if (some? include-instances?)
                           include-instances?
                           (if (some? include-profiles?)
                             include-profiles?
                             true))
        include-experiences (if (some? include-instances?)
                              include-instances?
                              (if (some? include-experiences?)
                                include-experiences?
                                true))
        ttl (serialization/full-export ctx
                                       {:scope scope
                                        :include-profiles? include-profiles
                                        :include-experiences? include-experiences
                                        :base-uri (or base-uri "http://obney.ai/workshop/ontology/")})]
    {:query/result {:format :turtle
                    :content ttl
                    :validation (serialization/validate-turtle ttl)}}))

;; =============================================================================
;; Context Building Query (for Tree Builder Integration)
;; =============================================================================

(defquery :ontology build-context
  "Build ontology context for tree builder integration.

   Returns:
   - few-shot-examples: Similar successful trees
   - patterns-to-avoid: Common failure patterns
   - recommended-patterns: Success patterns to consider

   Args:
   - problem-type: The problem type being solved
   - required-patterns: Optional patterns that must be present"
  [{{:keys [problem-type required-patterns]} :query
    :keys [event-store] :as ctx}]
  (let [;; Find similar successful trees
        similar-trees (vec (take 5 (rm/find-trees-by-problem ctx problem-type)))

        ;; Get their profiles for more detail
        tree-profiles (into {}
                            (for [tree similar-trees
                                  :let [id (:tree-id tree)]
                                  :when id]
                              [id (rm/get-tree-profile ctx id)]))

        ;; Extract success patterns from similar trees
        success-patterns (->> tree-profiles
                              vals
                              (mapcat :strengths)
                              (group-by :pattern)
                              (map (fn [[pattern instances]]
                                     {:pattern pattern
                                      :avg-confidence (/ (reduce + (map :confidence instances))
                                                         (count instances))
                                      :tree-count (count instances)}))
                              (sort-by :avg-confidence >)
                              vec)

        ;; Collect failure patterns to avoid
        failure-patterns (->> tree-profiles
                              vals
                              (mapcat :weaknesses)
                              (group-by :failure)
                              (map (fn [[failure instances]]
                                     {:failure-uri failure
                                      :frequency (/ (reduce + (map :frequency instances))
                                                    (count instances))
                                      :common-triggers (->> instances
                                                            (mapcat :triggers)
                                                            frequencies
                                                            (sort-by val >)
                                                            (take 3)
                                                            (map first)
                                                            vec)}))
                              (sort-by :frequency >)
                              (take 5)
                              vec)

        ;; Get node-type specific learnings
        llm-learnings (rm/get-node-type-learnings ctx :llm)]

    {:query/result {:problem-type problem-type
                    :similar-tree-count (count similar-trees)
                    :few-shot-examples (mapv (fn [[id profile]]
                                               {:tree-id id
                                                :strengths (:strengths profile)
                                                :solves (filter #(= problem-type (:problem-uri %))
                                                                (:solves profile))})
                                             tree-profiles)
                    :recommended-patterns success-patterns
                    :patterns-to-avoid failure-patterns
                    :llm-learnings llm-learnings}}))
