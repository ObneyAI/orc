(ns ai.obney.orc.ontology.core.retrieval
  "Few-shot retrieval for finding similar trees and patterns.

   Provides:
   - find-similar-trees - Find trees by problem type + success patterns
   - find-failure-patterns - Aggregate failure patterns for a problem type
   - build-ontology-context - Context for MCP sheet builder integration
   - expand-concept-neighborhood - BFS expansion from seed concepts
   - semantic-search-concepts - Embedding-based similarity search
   - hybrid-search - Combines graph BFS + embeddings + ColBERT via RRF

   Uses BFS spreading activation and RRF fusion from graph.clj"
  (:require [ai.obney.orc.ontology.core.graph :as graph]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.static-ontology :as static]
            [ai.obney.orc.ontology.core.embedding :as embedding]
            [ai.obney.orc.ontology.core.concept-stream :as concept-stream]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [clojure.string :as str]))

;; =============================================================================
;; Forward Declarations
;; =============================================================================

;; Forward declare functions that are defined later but used earlier
(declare find-self-patterns format-rich-pattern)

;; =============================================================================
;; Configuration
;; =============================================================================

(def default-retrieval-config
  "Default configuration for retrieval operations."
  {:min-success-rate 0.7       ;; Minimum success rate for similar trees
   :min-confidence   0.5       ;; Minimum pattern confidence
   :min-frequency    0.2       ;; Minimum failure frequency to report
   :max-results      10        ;; Maximum results to return
   :bfs-max-depth    2         ;; BFS expansion depth
   :bfs-decay        0.6       ;; BFS decay factor
   :rrf-k            60})      ;; RRF fusion constant

;; =============================================================================
;; Concept Graph Building
;; =============================================================================

(defn build-concept-graph
  "Build a concept graph from event store or static ontology.

   Args:
     ctx: Context with :event-store and :tenant-id (optional, uses static if nil)
     opts (optional):
       :ontology-id  - Restrict the graph to a single section (S02)
       :ontology-ids - Restrict the graph to a coll of sections (S02)

   Returns:
     Graph map with :nodes and :edges suitable for graph algorithms.

   S02 scoping: when an ontology-id (or coll) is passed AND the ctx has
   an event-store, the section-keyed :ontology/concepts-by-section
   projection is consulted instead of the URI-keyed :ontology/concepts,
   so the resulting graph is restricted to the requested section(s).
   This closes the cross-section leak the prior unscoped build had
   when an event-store concept in section A had a cross-section :related
   edge pointing into section B.

   Back-compat: no opts (or opts without :ontology-id/:ontology-ids) =
   today's behavior (URI-keyed projection / static-corpus fallback)."
  ([{:keys [event-store] :as ctx}]
   (build-concept-graph ctx nil))
  ([{:keys [event-store] :as ctx} {:keys [ontology-id ontology-ids] :as _opts}]
   (let [scope-set (cond
                     ontology-ids (set ontology-ids)
                     ontology-id #{ontology-id}
                     :else nil)
         raw-concepts (cond
                        ;; Scoped + event-store: per-section projection union
                        (and event-store scope-set)
                        (let [by-section (rmp/project ctx :ontology/concepts-by-section)]
                          ;; Merge the requested sections into a single
                          ;; {uri -> concept} map. URI collisions across
                          ;; included sections do collapse here — but the
                          ;; caller asked for those sections together, so
                          ;; the collapse is intentional (multi-section
                          ;; widening). If they wanted them separated they
                          ;; would have made independent scoped calls.
                          (reduce merge {} (vals (select-keys by-section scope-set))))

                        ;; Unscoped + event-store: today's URI-keyed view
                        event-store
                        (rmp/project ctx :ontology/concepts)

                        ;; No event-store: static corpus fallback (unchanged)
                        :else
                        (reduce (fn [acc concept]
                                  (assoc acc (:uri concept)
                                         {:uri (:uri concept)
                                          :label (:label concept)
                                          :scope (:scope concept)
                                          :broader (set (or (:broader concept) []))
                                          :narrower #{}
                                          :related #{}}))
                                {}
                                (static/get-all-static-concepts)))
         ;; A source-side cross-section edge is intentionally present in the
         ;; section projection. Keep it only when its target is also in the
         ;; requested section union; otherwise concepts->graph would reintroduce
         ;; the missing target as an out-of-scope node.
         concepts (if-not scope-set
                    raw-concepts
                    (let [allowed-uris (set (keys raw-concepts))]
                      (into {}
                            (map (fn [[uri concept]]
                                   [uri (-> concept
                                            (update :broader #(into #{} (filter allowed-uris) %))
                                            (update :narrower #(into #{} (filter allowed-uris) %))
                                            (update :related #(into #{} (filter allowed-uris) %))
                                            (update :typed-edges
                                                    (fn [edges]
                                                      (into {}
                                                            (keep (fn [[predicate targets]]
                                                                    (when-let [kept (seq (filter allowed-uris targets))]
                                                                      [predicate (set kept)])))
                                                            edges))))]))
                            raw-concepts)))]
     (graph/concepts->graph concepts))))

(defn build-static-concept-graph
  "Build concept graph from static ontology only (no event store required)."
  []
  (let [all-concepts (static/get-all-static-concepts)
        all-relationships (static/get-all-static-relationships)

        ;; Build initial concept map
        concept-map (reduce (fn [acc c]
                              (assoc acc (:uri c)
                                     {:uri (:uri c)
                                      :label (:label c)
                                      :scope (:scope c)
                                      :broader (set (or (:broader c) []))
                                      :narrower #{}
                                      :related #{}}))
                            {}
                            all-concepts)

        ;; Add narrower links (inverse of broader)
        concept-map (reduce (fn [acc c]
                              (reduce (fn [a broader-uri]
                                        (update-in a [broader-uri :narrower]
                                                   (fnil conj #{}) (:uri c)))
                                      acc
                                      (or (:broader c) [])))
                            concept-map
                            all-concepts)

        ;; Add explicit relationships
        concept-map (reduce (fn [acc {:keys [source target predicate]}]
                              (case predicate
                                "skos:related"
                                (-> acc
                                    (update-in [source :related] (fnil conj #{}) target)
                                    (update-in [target :related] (fnil conj #{}) source))
                                acc))
                            concept-map
                            all-relationships)]

    (graph/concepts->graph concept-map)))

;; =============================================================================
;; Expand Concept Neighborhood
;; =============================================================================

(defn expand-concept-neighborhood
  "Expand from seed concept URIs using BFS spreading activation.

   Args (positional):
     seed-uris: Collection of starting concept URIs
   Args (kw options):
     :max-depth         - BFS depth (default 2)
     :decay             - Per-hop activation decay (default 0.6)
     :graph             - Pre-built graph; if provided, used as-is
     :ctx               - Context with :event-store; required for event-store-backed BFS
     :ontology-id       - S02 single-section scope
     :ontology-ids      - S02 multi-section scope (coll)
     :transitive-only?  - S07 axiom-aware mode (default false). When true,
                          the BFS closure is RESTRICTED to predicates marked
                          transitive in the :ontology/axioms projection for
                          the active ontology-id (plus the canonical SKOS
                          hierarchy edges `skos:broader` and `skos:narrower`,
                          which are inherently transitive). Without any
                          transitive-marked predicates, the closure visits
                          only the seeds — exactly what the adversarial
                          pair test demands. Requires :ctx + :ontology-id.

   Routing:
     - If :graph is passed, it is used verbatim (callers retain control).
     - Else if :ctx AND (:ontology-id or :ontology-ids), build an
       event-store-backed graph scoped to those sections. This is the
       leak-free path — BFS sees only same-section concepts and edges.
     - Else fall back to the STATIC concept graph (today's behavior),
       preserving back-compat for the seed-corpus retrieval surface
       (failure/success/problem taxonomy) that is a single-section corpus.

   Returns:
     Vector of {:uri :score :path :depth} sorted by score"
  [seed-uris & {:keys [max-depth decay graph ctx ontology-id ontology-ids
                       transitive-only?]
                :or {max-depth 2 decay 0.6 transitive-only? false}}]
  (let [scoping-requested? (or ontology-id (seq ontology-ids))
        g (cond
            graph graph
            (and ctx scoping-requested?)
            (build-concept-graph ctx (cond-> {}
                                       ontology-id (assoc :ontology-id ontology-id)
                                       (seq ontology-ids) (assoc :ontology-ids ontology-ids)))
            :else (build-static-concept-graph))
        ;; S07 — predicate filter for axiom-aware traversal. The set is
        ;; the union of (a) explicitly-marked transitive predicates from
        ;; the axiom projection and (b) the canonical SKOS hierarchy
        ;; preds `skos:broader` / `skos:narrower` which are inherently
        ;; transitive without needing an axiom record. When the caller
        ;; opted into transitive-only? AND no predicates qualify, the
        ;; filter rejects every edge — BFS visits seeds only (the
        ;; adversarial-pair semantic). Without :transitive-only?, the
        ;; filter is nil and ALL edges traverse (today's behavior).
        predicates (when (and transitive-only? ctx ontology-id)
                     (into #{"skos:broader" "skos:narrower"}
                           (rm/transitive-predicates ctx ontology-id)))]
    (graph/bfs-spreading-activation g seed-uris
                                    (cond-> {:max-depth max-depth
                                             :decay decay
                                             :min-activation 0.01}
                                      predicates (assoc :predicates predicates)))))

(defn expand-from-problem-type
  "Expand concept neighborhood starting from a problem type URI.

   Returns related problems, success patterns, and failure types."
  [problem-uri & {:keys [max-depth] :or {max-depth 2}}]
  (expand-concept-neighborhood [problem-uri] :max-depth max-depth))

;; =============================================================================
;; Find Similar Trees
;; =============================================================================

(defn find-similar-trees
  "Find trees similar to a given problem type and/or pattern requirements.

   Uses graph traversal to find related concepts, then filters tree profiles
   by success rate and matching patterns.

   Args:
     event-store: Grain event store
     opts:
       :problem-type - Problem URI to match (e.g., \"problem:Classification\")
       :required-patterns - Set of success pattern URIs that must be present
       :exclude-patterns - Set of success pattern URIs to exclude
       :min-success-rate - Minimum success rate (default 0.7)
       :limit - Maximum results (default 10)

   Returns:
     Vector of {:tree-id :profile :score :matching-patterns :problem-match}"
  [ctx {:keys [problem-type required-patterns exclude-patterns
                       min-success-rate limit]
                :or {min-success-rate 0.7 limit 10}}]
  (let [;; Get all tree profiles
        profiles (rm/get-all-tree-profiles ctx)

        ;; Build concept graph for neighborhood expansion
        graph (build-static-concept-graph)

        ;; If problem-type specified, expand to related problems
        related-problems (when problem-type
                           (->> (graph/bfs-spreading-activation
                                 graph [problem-type]
                                 {:max-depth 2 :decay 0.5})
                                (map :uri)
                                (set)))

        ;; Expand required-patterns to include related patterns
        expanded-patterns (when (seq required-patterns)
                            (->> required-patterns
                                 (mapcat #(map :uri
                                               (graph/bfs-spreading-activation
                                                graph [%] {:max-depth 1 :decay 0.8})))
                                 (set)))]

    (->> profiles
         vals
         ;; Filter by problem match
         (filter (fn [p]
                   (or (nil? problem-type)
                       (some (fn [solve]
                               (and (>= (:success-rate solve) min-success-rate)
                                    (or (= problem-type (:problem-uri solve))
                                        (contains? related-problems (:problem-uri solve)))))
                             (:solves p)))))

         ;; Filter by required patterns
         (filter (fn [p]
                   (or (nil? required-patterns)
                       (empty? required-patterns)
                       (let [tree-patterns (set (map :pattern (:strengths p)))]
                         (some #(or (contains? tree-patterns %)
                                    (contains? (set expanded-patterns) %))
                               required-patterns)))))

         ;; Filter out excluded patterns
         (filter (fn [p]
                   (or (nil? exclude-patterns)
                       (empty? exclude-patterns)
                       (let [tree-patterns (set (map :pattern (:strengths p)))]
                         (not (some #(contains? tree-patterns %) exclude-patterns))))))

         ;; Score and rank
         (map (fn [p]
                (let [;; Problem match score
                      problem-match (when problem-type
                                      (some (fn [solve]
                                              (cond
                                                (= problem-type (:problem-uri solve))
                                                {:uri (:problem-uri solve)
                                                 :score 1.0
                                                 :success-rate (:success-rate solve)}

                                                (contains? related-problems (:problem-uri solve))
                                                {:uri (:problem-uri solve)
                                                 :score 0.8
                                                 :success-rate (:success-rate solve)}))
                                            (:solves p)))

                      ;; Pattern match score
                      matching-patterns (when (seq required-patterns)
                                          (let [tree-patterns (set (map :pattern (:strengths p)))]
                                            (filter #(or (contains? tree-patterns %)
                                                         (contains? (set expanded-patterns) %))
                                                    required-patterns)))

                      ;; Strength score - average confidence of strengths
                      strength-score (if (seq (:strengths p))
                                       (/ (reduce + 0 (map :confidence (:strengths p)))
                                          (count (:strengths p)))
                                       0.0)

                      ;; Weakness penalty - average frequency of weaknesses
                      weakness-penalty (if (seq (:weaknesses p))
                                         (* 0.2 (/ (reduce + 0 (map :frequency (:weaknesses p)))
                                                   (count (:weaknesses p))))
                                         0.0)

                      ;; Combined score
                      score (+ (* 0.4 (or (:score problem-match) 0.5))
                               (* 0.3 strength-score)
                               (* 0.2 (/ (count matching-patterns)
                                         (max 1 (count required-patterns))))
                               (- (* 0.1 weakness-penalty)))]

                  {:tree-id (:tree-id p)
                   :profile p
                   :score score
                   :matching-patterns (vec matching-patterns)
                   :problem-match problem-match})))

         ;; Sort by score descending
         (sort-by :score >)

         ;; Take limit
         (take limit)

         vec)))

;; =============================================================================
;; Find Failure Patterns
;; =============================================================================

(defn find-failure-patterns
  "Find common failure patterns for a problem type or across all trees.

   Aggregates weaknesses from tree profiles and groups by failure URI.

   Args:
     event-store: Grain event store
     opts:
       :problem-type - Filter to trees solving this problem type
       :failure-uri - Filter to specific failure type
       :min-frequency - Minimum occurrence frequency (default 0.2)
       :limit - Maximum results (default 20)

   Returns:
     Vector of {:failure-uri :subtype-uri :total-occurrences :avg-frequency
                :severity-distribution :common-triggers :tree-count}"
  [ctx {:keys [problem-type failure-uri min-frequency limit]
                :or {min-frequency 0.2 limit 20}}]
  (let [;; Get all tree profiles
        profiles (rm/get-all-tree-profiles ctx)

        ;; Filter to problem type if specified
        relevant-profiles (if problem-type
                            (filter (fn [[_ p]]
                                      (some #(= problem-type (:problem-uri %))
                                            (:solves p)))
                                    profiles)
                            profiles)

        ;; Collect all weaknesses
        all-weaknesses (->> relevant-profiles
                            vals
                            (mapcat :weaknesses)
                            (filter #(>= (:frequency %) min-frequency))
                            (filter #(or (nil? failure-uri)
                                         (= failure-uri (:failure %))
                                         (= failure-uri (:subtype %)))))

        ;; Group by failure URI
        by-failure (group-by :failure all-weaknesses)]

    (->> by-failure
         (map (fn [[uri weaknesses]]
                (let [subtypes (frequencies (keep :subtype weaknesses))
                      severities (frequencies (map :severity weaknesses))
                      triggers (->> weaknesses
                                    (mapcat :triggers)
                                    frequencies
                                    (sort-by val >)
                                    (take 5)
                                    (map first))]
                  {:failure-uri uri
                   :subtype-distribution subtypes
                   :total-occurrences (count weaknesses)
                   :avg-frequency (/ (reduce + 0 (map :frequency weaknesses))
                                     (count weaknesses))
                   :severity-distribution severities
                   :common-triggers (vec triggers)
                   :tree-count (count (distinct (keep :tree-id weaknesses)))})))

         ;; Sort by total occurrences
         (sort-by :total-occurrences >)

         (take limit)

         vec)))

(defn find-patterns-to-avoid
  "Find failure patterns that should be avoided for a problem type.

   Identifies high-frequency, high-severity failures with actionable triggers."
  [ctx {:keys [problem-type] :as opts}]
  (->> (find-failure-patterns ctx opts)
       (filter #(or (> (:avg-frequency %) 0.3)
                    (get-in % [:severity-distribution :critical])
                    (get-in % [:severity-distribution :high])))
       (map (fn [fp]
              {:failure-uri (:failure-uri fp)
               :description (:description (static/get-concept-by-uri (:failure-uri fp)))
               :frequency (:avg-frequency fp)
               :severity (first (keys (sort-by val > (:severity-distribution fp))))
               :triggers (:common-triggers fp)}))
       vec))

;; =============================================================================
;; Find Success Patterns
;; =============================================================================

(defn find-success-patterns
  "Find effective success patterns for a problem type.

   Aggregates strengths from high-performing trees.

   Args:
     event-store: Grain event store
     opts:
       :problem-type - Filter to trees solving this problem type
       :min-success-rate - Minimum tree success rate (default 0.8)
       :min-confidence - Minimum pattern confidence (default 0.7)
       :limit - Maximum results (default 10)

   Returns:
     Vector of {:pattern-uri :label :description :avg-confidence
                :avg-score :tree-count :evidence-count}"
  [ctx {:keys [problem-type min-success-rate min-confidence limit]
                :or {min-success-rate 0.8 min-confidence 0.7 limit 10}}]
  (let [;; Get all tree profiles
        profiles (rm/get-all-tree-profiles ctx)

        ;; Filter to high-performing trees for this problem type
        high-performers (if problem-type
                          (->> profiles
                               vals
                               (filter (fn [p]
                                         (some (fn [solve]
                                                 (and (= problem-type (:problem-uri solve))
                                                      (>= (:success-rate solve) min-success-rate)))
                                               (:solves p)))))
                          ;; Without problem type, use average success rate
                          (->> profiles
                               vals
                               (filter (fn [p]
                                         (when-let [solves (seq (:solves p))]
                                           (>= (/ (reduce + 0 (map :success-rate solves))
                                                  (count solves))
                                               min-success-rate))))))

        ;; Collect all strengths above confidence threshold
        all-strengths (->> high-performers
                           (mapcat :strengths)
                           (filter #(>= (:confidence %) min-confidence)))

        ;; Group by pattern URI
        by-pattern (group-by :pattern all-strengths)]

    (->> by-pattern
         (map (fn [[uri strengths]]
                (let [concept (static/get-concept-by-uri uri)]
                  {:pattern-uri uri
                   :label (:label concept)
                   :description (:description concept)
                   :avg-confidence (/ (reduce + 0 (map :confidence strengths))
                                      (count strengths))
                   :avg-score (/ (reduce + 0 (map :avg-score strengths))
                                 (count strengths))
                   :tree-count (count strengths)
                   :evidence-count (reduce + 0 (map :evidence-count strengths))})))

         ;; Sort by tree count then avg-confidence
         (sort-by (juxt :tree-count :avg-confidence) >)

         (take limit)

         vec)))

;; =============================================================================
;; Build Ontology Context
;; =============================================================================

(defn build-ontology-context
  "Build comprehensive ontology context for MCP sheet builder integration.

   This provides all the information needed to guide tree generation:
   - Few-shot examples (similar successful trees)
   - Success patterns to use
   - Failure patterns to avoid
   - Related concepts for grounding
   - Self-learning patterns (when enabled)

   Args:
     event-store: Grain event store
     opts:
       :problem-type - Primary problem being solved
       :required-patterns - Success patterns that should be used
       :user-domain - Domain context (e.g., \"education\", \"healthcare\")
       :tree-id - Current tree ID for self-learning mode
       :self-learning? - Enable self-reinforcing learning from tree's own patterns

   Returns:
     {:few-shot-trees [...] - Similar successful trees with profiles
      :recommended-patterns [...] - Success patterns to use
      :patterns-to-avoid [...] - Common failure patterns
      :related-concepts [...] - Neighborhood expansion for context
      :problem-hierarchy {...} - Problem type with parent/child
      :self-patterns {...} - Tree's own patterns (when self-learning enabled)}"
  [ctx {:keys [problem-type required-patterns user-domain tree-id self-learning?]
        :as opts}]
  (let [;; Self-learning: include tree's own patterns
        self-patterns (when (and self-learning? tree-id)
                        (find-self-patterns ctx tree-id {:min-confidence 0.2}))

        ;; Find similar successful trees (very low thresholds to capture all patterns)
        few-shot-trees (when ctx
                         (find-similar-trees ctx
                                             {:problem-type problem-type
                                              :required-patterns required-patterns
                                              :min-success-rate 0.0  ;; Accept any tree with problem mapping
                                              :limit 5}))

        ;; Find recommended success patterns (very low thresholds for bootstrapping)
        cross-tree-patterns (if ctx
                              (find-success-patterns ctx
                                                     {:problem-type problem-type
                                                      :min-success-rate 0.0  ;; Accept any tree
                                                      :min-confidence 0.1   ;; Accept low confidence patterns
                                                      :limit 8})
                              ;; Fallback to static patterns
                              (->> (static/get-concepts-by-scope :success)
                                   (filter #(not= "success:Root" (:uri %)))
                                   (filter #(not (contains? #{"success:StructuralPattern"
                                                              "success:InstructionPattern"
                                                              "success:DataFlowPattern"}
                                                            (:uri %))))
                                   (map (fn [c]
                                          {:pattern-uri (:uri c)
                                           :label (:label c)
                                           :description (:description c)
                                           :avg-confidence 0.5}))))

        ;; Merge self-patterns with cross-tree patterns
        ;; Self-patterns appear first (most relevant to this tree)
        recommended-patterns (vec (concat (:strengths self-patterns)
                                          cross-tree-patterns))

        ;; Find patterns to avoid from cross-tree sources
        cross-tree-avoid (when ctx
                           (find-patterns-to-avoid ctx
                                                   {:problem-type problem-type}))

        ;; Merge self-weaknesses with cross-tree patterns to avoid
        patterns-to-avoid (vec (concat (:weaknesses self-patterns)
                                       cross-tree-avoid))

        ;; Get related concepts via graph expansion
        related-concepts (when problem-type
                           (->> (expand-concept-neighborhood [problem-type] :max-depth 2)
                                (remove #(= problem-type (:uri %)))
                                (take 10)))

        ;; Build problem hierarchy
        problem-hierarchy (when problem-type
                            (let [concept (static/get-concept-by-uri problem-type)]
                              {:uri problem-type
                               :label (:label concept)
                               :description (:description concept)
                               :broader (mapv (fn [uri]
                                                {:uri uri
                                                 :label (:label (static/get-concept-by-uri uri))})
                                              (or (:broader concept) []))
                               :narrower (->> (static/get-narrower-concepts problem-type)
                                              (mapv (fn [c]
                                                      {:uri (:uri c)
                                                       :label (:label c)})))}))]

    {:few-shot-trees (vec few-shot-trees)
     :recommended-patterns recommended-patterns
     :patterns-to-avoid patterns-to-avoid
     :related-concepts (vec related-concepts)
     :problem-hierarchy problem-hierarchy
     :self-patterns self-patterns  ;; Include for debugging/inspection
     :context-metadata {:problem-type problem-type
                        :required-patterns required-patterns
                        :user-domain user-domain
                        :tree-id tree-id
                        :self-learning? self-learning?
                        :generated-at (str (java.time.Instant/now))}}))

;; =============================================================================
;; Multi-Source Retrieval with RRF
;; =============================================================================

(defn retrieve-with-rrf
  "Retrieve and merge results from multiple sources using RRF.

   Useful when combining results from:
   - Graph-based expansion
   - Pattern matching
   - Problem type matching

   Args:
     batches: Vector of result batches, each [{:uri :score} ...]
     opts: {:k N} - RRF constant (default 60)

   Returns:
     Merged and re-ranked results"
  [batches & {:keys [k] :or {k 60}}]
  (graph/merge-batches batches :method "rrf"))

(defn hybrid-retrieval
  "Hybrid retrieval combining multiple signals.

   Combines:
   1. Problem type graph expansion
   2. Pattern matching from tree profiles
   3. Failure pattern analysis

   Args:
     event-store: Grain event store
     query-concepts: Set of seed concept URIs
     opts: Retrieval configuration

   Returns:
     {:trees [...] :patterns [...] :failures [...] :merged-scores [...]}"
  [ctx query-concepts {:keys [max-depth] :or {max-depth 2} :as opts}]
  (let [;; Graph expansion batch
        graph-batch (->> (expand-concept-neighborhood (vec query-concepts)
                                                      :max-depth max-depth)
                         (take 20))

        ;; Similar trees batch
        tree-batch (->> (find-similar-trees ctx
                                            {:problem-type (first query-concepts)
                                             :limit 10})
                        (map (fn [t] {:uri (str (:tree-id t))
                                      :score (:score t)})))

        ;; Success patterns batch
        pattern-batch (->> (find-success-patterns ctx opts)
                           (map (fn [p] {:uri (:pattern-uri p)
                                         :score (:avg-confidence p)})))

        ;; Merge all batches with RRF
        merged (retrieve-with-rrf [graph-batch tree-batch pattern-batch])]

    {:graph-expansion graph-batch
     :similar-trees tree-batch
     :success-patterns pattern-batch
     :merged-scores merged}))

;; =============================================================================
;; Semantic Search with Embeddings
;; =============================================================================

;; STREAM Slice 5 — bounded, byte-invariant top-K cosine over the embedding stream.
;; Replaces materializing the ENTIRE concept-embedding vector map (the heaviest
;; resident set) with a fold that scores each streamed (uri, vector) using the SAME
;; cosine fn `search-concepts-by-embedding` uses (`embedding/cosine-similarity`),
;; discards the vector, and keeps only a bounded top-`limit` set. Because every
;; concept is embedded exactly once (GC-12 incremental embed) and cosine
;; similarities over distinct float vectors are distinct, the retained top-K — and
;; the final `(sort-by :similarity >)` order — are IDENTICAL to the full-map scan.

(defn- top-k-similarity-comparator
  "Total order for the bounded top-K sorted-set: ASCENDING by :similarity so the
   WEAKEST entry sorts FIRST (O(log n) eviction via `first` + `disj`). :uri breaks
   an (astronomically rare, distinct-float) exact-similarity tie so two concepts
   stay distinct SET members. This comparator only governs WHICH K survive; the
   emitted ORDER is produced by the SAME `(sort-by :similarity >)`
   `search-concepts-by-embedding` uses — and top-K by distinct similarity is
   order-invariant."
  [a b]
  (let [c (compare (:similarity a) (:similarity b))]
    (if (zero? c) (compare (:uri a) (:uri b)) c)))

(defn- top-k-conj
  "Bounded top-K fold step: add `entry` ({:uri :similarity}) to sorted-set `acc`,
   evicting the WEAKEST when the size exceeds `limit`. The accumulator holds ≤
   `limit` entries — never the full scored list, never an embedding vector."
  [limit acc entry]
  (let [acc' (conj acc entry)]
    (if (> (count acc') limit)
      (disj acc' (first acc'))
      acc')))

;; -----------------------------------------------------------------------------
;; Explicit-lifetime embedding matrix — hoist the embedding scan out of a
;; per-query loop. A caller that will issue MANY embedding-signal queries against
;; the SAME scope (the reconcile check-before-mint probe pass: one hybrid-search
;; per candidate draft) used to re-stream + Fressian-decode the ENTIRE
;; concept-embedding event log per query (O(queries x store) — a live run burned
;; 461s CPU inside cosine-similarity before OOMing). `load-embedding-matrix`
;; folds the stream ONCE into a compact primitive structure; the matrix is then
;; threaded through hybrid-search -> semantic-search-concepts ->
;; stream-top-k-concept-similarities. NO process-global cache, NO TTL — the
;; matrix's lifetime is the loop that built it (explicit-lifetime, no
;; invalidation problem).
;; -----------------------------------------------------------------------------

(defn- row-magnitude
  "L2 norm of a float row, accumulated LEFT-TO-RIGHT in doubles — the same
   product/sum sequence as `embedding/magnitude` (`Math/sqrt (reduce + (map #(* % %) v))`),
   so for float-precision values the result is bit-identical."
  ^double [^floats row]
  (let [n (alength row)]
    (loop [i 0 acc 0.0]
      (if (< i n)
        (let [x (double (aget row i))]
          (recur (inc i) (+ acc (* x x))))
        (Math/sqrt acc)))))

(defn load-embedding-matrix
  "Fold `concept-stream/reduce-concept-embeddings` ONCE for `ontology-ids` into a
   compact in-memory matrix for repeated similarity scoring:

     {:uris  <vector of concept URIs, one per row, in stream order>
      :vecs  <object array; one float[] row per streamed (uri, vector)>
      :norms <double[]; per-row L2 norm, same math as embedding/magnitude>
      :seen  <int row count — the streaming path's :seen for this scope>}

   Every streamed occurrence keeps its OWN row (a URI embedded twice yields two
   rows), exactly matching how `stream-top-k-concept-similarities` scores each
   streamed (uri, vector) independently. Rows are floats: production embedding
   values are DJL float[]s widened to double (`embed-text` coerces via
   `mapv double`), so the double->float->double round-trip is LOSSLESS and
   matrix similarities are numerically identical to the streaming path.
   (~35k x 384 floats ~= 54MB — bounded, vs O(queries x store) streaming.)

   EXPLICIT LIFETIME: hold the matrix only for the loop that built it; never
   cache it process-globally."
  [ctx ontology-ids]
  (let [uris (java.util.ArrayList.)
        rows (java.util.ArrayList.)
        rf (fn [acc uri vector]
             (.add uris uri)
             (.add rows (float-array vector))
             acc)]
    (reduce (fn [acc id]
              (concept-stream/reduce-concept-embeddings ctx id rf acc))
            nil
            ontology-ids)
    (let [n (.size rows)
          ^objects vecs (.toArray rows)
          norms (double-array n)]
      (dotimes [i n]
        (aset norms i (row-magnitude (aget vecs i))))
      {:uris (vec uris)
       :vecs vecs
       :norms norms
       :seen n})))

(defn- stream-top-k-concept-similarities
  "Fold `concept-stream/reduce-concept-embeddings` for each id in `ontology-ids`,
   scoring each streamed (uri, vector) with `embedding/cosine-similarity` (the SAME
   metric `search-concepts-by-embedding` uses), discarding the vector, and keeping a
   bounded top-`limit` set of {:uri :similarity} ≥ `min-similarity`. Returns
   `{:top <vec of {:uri :similarity} in search-concepts-by-embedding order> :seen n}`
   where `seen` = number of embeddings visited (mirrors `(seq concept-embeddings)`
   for the nil-vs-[] contract).

   The optional `matrix` arity (a `load-embedding-matrix` result for the SAME
   ontology-ids) scores the query against the in-memory rows with a primitive
   dot-product loop instead of re-streaming the event log — same bounded top-K
   fold (`top-k-conj`, same comparator), same `min-similarity` filter, same
   zero-norm guard as `embedding/cosine-similarity`, same `:seen` = rows visited,
   same final sort/take. For float-precision embedding values (all production
   values — DJL float[]s widened to double) the similarities are numerically
   identical, so the two paths are byte-identical."
  ([ctx query-embedding ontology-ids limit min-similarity]
   (stream-top-k-concept-similarities ctx query-embedding ontology-ids limit min-similarity nil))
  ([ctx query-embedding ontology-ids limit min-similarity matrix]
   (if matrix
     ;; --- matrix path: score the pre-loaded rows; NO event-log stream ---
     (let [uris (:uris matrix)
           ^objects vecs (:vecs matrix)
           ^doubles norms (:norms matrix)
           n (int (:seen matrix))
           ;; the query stays DOUBLE precision — exactly the values
           ;; embedding/cosine-similarity multiplies on the streaming path.
           ^doubles q (double-array query-embedding)
           qlen (alength q)
           ;; mag-a computed ONCE from the same boxed vector cosine-similarity
           ;; folds per call — identical double.
           qmag (double (embedding/magnitude query-embedding))]
       (loop [i 0 top (sorted-set-by top-k-similarity-comparator)]
         (if (< i n)
           (let [^floats row (aget vecs i)
                 ;; (map * a b) stops at the shorter vector — replicate.
                 len (min qlen (alength row))
                 dot (loop [j 0 acc 0.0]
                       (if (< j len)
                         (recur (inc j) (+ acc (* (aget q j) (double (aget row j)))))
                         acc))
                 mag-b (aget norms i)
                 ;; the EXACT cosine-similarity zero-norm guard + division shape:
                 ;; (if (or (zero? mag-a) (zero? mag-b)) 0.0 (/ dot (* mag-a mag-b)))
                 sim (if (or (zero? qmag) (zero? mag-b))
                       0.0
                       (/ dot (* qmag mag-b)))]
             (recur (inc i)
                    (if (>= sim min-similarity)
                      (top-k-conj limit top {:uri (nth uris i) :similarity sim})
                      top)))
           {:seen n
            ;; MATCH search-concepts-by-embedding's tail EXACTLY: sort desc, take limit.
            :top  (->> top (sort-by :similarity >) (take limit) vec)})))
     ;; --- streaming path (unchanged, byte-identical) ---
     (let [rf (fn [{:keys [top seen]} uri vector]
                (let [sim (embedding/cosine-similarity query-embedding vector)]
                  {:seen (inc seen)
                   :top  (if (>= sim min-similarity)
                           (top-k-conj limit top {:uri uri :similarity sim})
                           top)}))
           init {:top (sorted-set-by top-k-similarity-comparator) :seen 0}
           {:keys [top seen]} (reduce (fn [acc id]
                                        (concept-stream/reduce-concept-embeddings ctx id rf acc))
                                      init
                                      ontology-ids)]
       {:seen seen
        ;; MATCH search-concepts-by-embedding's tail EXACTLY: sort desc, take limit.
        :top  (->> top (sort-by :similarity >) (take limit) vec)}))))

(defn semantic-search-concepts
  "Search concepts using embedding similarity.

   Generates an embedding for the query text and finds similar concepts
   based on cosine similarity with stored concept embeddings.

   Args:
     event-store: Grain event store (required)
     query-text: Natural language search query
     opts:
       :scope - Filter to specific ontology scope (:failure, :success, :problem)
       :ontology-id - Filter by single ontology-id
       :ontology-ids - Filter by multiple ontology-ids (returns union)
       :limit - Maximum results (default 10)
       :min-similarity - Minimum cosine similarity threshold (default 0.5)
       :model-id - Embedding model to use (default: all-MiniLM-L6-v2)
       :query-embedding - MS-3: optional PRECOMPUTED query vector. When supplied,
                          the per-call embed-text (the slow single-item DJL path)
                          is skipped and the vector is used verbatim by BOTH the
                          streaming and full-scan scoring paths — same vector,
                          computed cheaper (e.g. by embed-texts-batch upstream).
                          nil → embed per-call exactly as before.
       :embedding-matrix - optional PRE-LOADED `load-embedding-matrix` result for
                           the SAME ontology-id(s) scope. When supplied (and the
                           streaming branch applies — no :scope filter, ids set),
                           the query is scored against the in-memory rows and the
                           embedding event log is NOT re-streamed. Results are
                           byte-identical to the streaming path. Explicit
                           lifetime: build it once per multi-query loop; never
                           cache globally. nil → stream exactly as before.

   Returns:
     Vector of {:uri :similarity :label :description} sorted by similarity

   Requires concept embeddings to be generated first via ontology/embed-concepts-batch."
  [ctx query-text & {:keys [scope ontology-id ontology-ids limit min-similarity model-id
                            query-embedding embedding-matrix]
                      :or {limit 10 min-similarity 0.5}}]
  (when (and ctx query-text)
    (let [;; Query embedding: the caller's precomputed vector wins (MS-3 batched
          ;; path); otherwise generate it per-call (unchanged behavior).
          query-embedding (or query-embedding
                              (embedding/embed-text query-text
                                                    (when model-id {:model-id model-id})))

          ;; Enrich a top-K hit with concept metadata from the static ontology
          ;; (IDENTICAL for the streaming + fallback paths — byte-invariant shape).
          enrich (fn [{:keys [uri similarity]}]
                   (let [concept (static/get-concept-by-uri uri)]
                     {:uri uri
                      :similarity similarity
                      :label (:label concept)
                      :description (:description concept)
                      :scope (:scope concept)}))

          ;; STREAM Slice 5: when the scope is ontology-id / ontology-ids (and NOT
          ;; the vestigial :scope filter), stream a BOUNDED top-K cosine instead of
          ;; materializing the whole vector map. `get-all-concept-embeddings
          ;; {:ontology-ids ids}` body-filters on the stored :ontology-id — the SAME
          ;; predicate `reduce-concept-embeddings` applies — so membership is
          ;; byte-identical. The :scope path (a read-model tag filter the stream
          ;; can't replicate) and the whole-store path keep the exact map version.
          stream-ids (cond
                       (seq ontology-ids) (vec ontology-ids)
                       ontology-id        [ontology-id]
                       :else              nil)]
      (when query-embedding
        (if (and (nil? scope) stream-ids)
          ;; --- streaming bounded top-K (no vector map materialized); with a
          ;; caller-supplied :embedding-matrix the rows are scored in-memory
          ;; instead (byte-identical result, zero event-log streams) ---
          (let [{:keys [top seen]} (stream-top-k-concept-similarities
                                    ctx query-embedding stream-ids limit min-similarity
                                    embedding-matrix)]
            (when (pos? seen)                 ;; mirror `(seq concept-embeddings)`: nil vs []
              (mapv enrich top)))
          ;; --- fallback: :scope filter or whole-store (exact pre-conversion path) ---
          (let [filter-opts (cond-> {}
                              scope (assoc :scope scope)
                              ontology-id (assoc :ontology-id ontology-id)
                              ontology-ids (assoc :ontology-ids ontology-ids))
                concept-embeddings (rm/get-all-concept-embeddings
                                    ctx (when (seq filter-opts) filter-opts))]
            (when (seq concept-embeddings)
              (->> (embedding/search-concepts-by-embedding
                     query-embedding concept-embeddings
                     :limit limit :min-similarity min-similarity)
                   (mapv enrich)))))))))

(defn semantic-search-tree-profiles
  "Search tree profiles using embedding similarity.

   Finds trees with similar characteristics based on their embedded profiles.

   Args:
     event-store: Grain event store
     query-text: Description of desired tree characteristics
     opts:
       :limit - Maximum results (default 5)
       :min-similarity - Minimum similarity threshold (default 0.4)

   Returns:
     Vector of {:tree-id :similarity :profile} sorted by similarity"
  [ctx query-text & {:keys [limit min-similarity]
                      :or {limit 5 min-similarity 0.4}}]
  (when (and ctx query-text)
    (let [query-embedding (embedding/embed-text query-text)
          tree-embeddings (rm/get-all-tree-profile-embeddings ctx)]

      (when (and query-embedding (seq tree-embeddings))
        (->> tree-embeddings
             (map (fn [[tree-id data]]
                    (when (:embedding data)
                      {:tree-id tree-id
                       :similarity (embedding/cosine-similarity query-embedding
                                                                 (:embedding data))})))
             (remove nil?)
             (filter #(>= (:similarity %) min-similarity))
             (sort-by :similarity >)
             (take limit)
             ;; Add full profile data
             (map (fn [{:keys [tree-id] :as result}]
                    (assoc result :profile (rm/get-tree-profile ctx tree-id))))
             vec)))))

;; =============================================================================
;; ColBERT Integration Helpers
;; =============================================================================

(defn- resolve-colbert-search-fn
  "Dynamically resolve the ColBERT search-for-rrf function if available.

   Returns the function or nil if ColBERT component is not loaded."
  []
  (try
    (when-let [ns (find-ns 'ai.obney.orc.colbert.interface)]
      (ns-resolve ns 'search-for-rrf))
    (catch Exception _ nil)))

(defn colbert-search-concepts
  "Search concepts using ColBERT late-interaction retrieval.

   This function provides ColBERT search results formatted for RRF fusion
   with graph and embedding signals. Requires the ColBERT component to be
   available and an index to be created.

   Args:
     ctx - Context map containing :event-store
     query-text - Natural language search query
     opts:
       :colbert-index-id - ColBERT index UUID (required)
       :limit - Maximum results (default 20)
       :weight - Score weight for RRF (default 1.0)

   Returns:
     Vector of {:uri :score} or nil if ColBERT not available"
  [ctx query-text & {:keys [colbert-index-id limit weight]
                      :or {limit 20 weight 1.0}}]
  (when-let [search-fn (resolve-colbert-search-fn)]
    (when colbert-index-id
      (try
        (search-fn ctx {:query query-text
                        :index-id colbert-index-id
                        :k limit
                        :normalize? true
                        :weight weight})
        (catch Exception e
          ;; Log but don't fail - ColBERT is optional
          (println "ColBERT search failed:" (.getMessage e))
          nil)))))

(defn- resolve-colbert-search-batch-fn
  "Dynamically resolve the ColBERT search-for-rrf-batch function if available."
  []
  (try
    (when-let [ns (find-ns 'ai.obney.orc.colbert.interface)]
      (ns-resolve ns 'search-for-rrf-batch))
    (catch Exception _ nil)))

(defn colbert-search-concepts-batch
  "Batched `colbert-search-concepts`: ONE index load + ONE bridge round-trip for ALL
   queries. Returns a vector aligned to `query-texts`, each a vector of {:uri :score}
   for RRF fusion — or nil when ColBERT is unavailable.

   Args:
     ctx - Context map containing :event-store
     query-texts - Vector of natural-language search queries
     opts:
       :colbert-index-id - ColBERT index UUID (required)
       :limit - Maximum results per query (default 20)
       :weight - Score weight for RRF (default 1.0)"
  [ctx query-texts & {:keys [colbert-index-id limit weight]
                      :or {limit 20 weight 1.0}}]
  (when-let [search-fn (resolve-colbert-search-batch-fn)]
    (when (and colbert-index-id (seq query-texts))
      (try
        (search-fn ctx {:queries (vec query-texts)
                        :index-id colbert-index-id
                        :k limit
                        :normalize? true
                        :weight weight})
        (catch Exception e
          ;; Log but don't fail - ColBERT is optional
          (println "ColBERT batch search failed:" (.getMessage e))
          nil)))))

;; =============================================================================
;; Hybrid Search (Graph + Embeddings + ColBERT via RRF)
;; =============================================================================

(defn- lexical-score
  "Rank a single label string against the query text. Higher = better.

   Tiers (case-insensitive): exact (1.0) > prefix (0.8) > whole-word
   (0.6) > substring (0.4) > none (0.0). Deterministic, no LLM. This is
   the signal that lets a bare text query find a concept BY NAME on a
   graph that has no embeddings/index yet — the S19 keystone fix."
  [label query]
  (let [l (str/lower-case (str label))
        q (str/lower-case (str/trim (str query)))]
    (cond
      (str/blank? q)           0.0
      (= l q)                  1.0
      (str/starts-with? l q)   0.8
      (re-find (re-pattern (str "(?i)\\b" (java.util.regex.Pattern/quote q) "\\b")) l) 0.6
      (str/includes? l q)      0.4
      :else                    0.0)))

(defn- concept-label-strings
  "Every label-shaped string on a concept: the primary :label plus each
   S04 :labels entry (string or {:value ...} map)."
  [c]
  (->> (cons (:label c)
             (map (fn [l] (if (map? l) (:value l) l)) (:labels c)))
       (remove nil?)))

(defn lexical-search-concepts
  "Lexical (label-match) signal over the EVENT-SOURCED concepts projection.

   Scans the scoped concepts for label matches to `query-text`, ranked by
   `lexical-score` (exact > prefix > whole-word > substring), tie-broken by
   shorter label (a more specific match). Returns
   [{:uri :score :label :description :scope} ...] sorted best-first.

   Reads from `rm/get-concepts` (the event-sourced projection), NOT the
   static corpus — so it finds concepts the moment they're created by
   commands, before any embed/index stage runs. Honors S02 scoping via
   :ontology-id / :ontology-ids and S03's already-widened set (the caller
   passes the widened ids)."
  [ctx query-text & {:keys [scope ontology-id ontology-ids limit]
                      :or {limit 20}}]
  (when (and ctx query-text (not (str/blank? (str query-text))))
    (let [concepts (rm/get-concepts ctx (cond-> {}
                                          scope (assoc :scope scope)
                                          ontology-id (assoc :ontology-id ontology-id)
                                          (seq ontology-ids) (assoc :ontology-ids ontology-ids)))]
      (->> concepts
           (keep (fn [c]
                   (let [best (apply max 0.0 (map #(lexical-score % query-text)
                                                  (concept-label-strings c)))]
                     (when (pos? best)
                       {:uri (:uri c)
                        :score best
                        :label (:label c)
                        :description (:description c)
                        :scope (:scope c)
                        ::len (count (str (:label c)))}))))
           (sort-by (juxt (comp - :score) ::len))
           (map #(dissoc % ::len))
           (take limit)))))

(defn- fuse-and-enrich
  "Fuse graph/embedding/colbert/lexical result-lists via RRF and enrich the top `limit` with
   concept metadata + per-signal ranks. The shared fusion core of hybrid-search (one
   query) and hybrid-search-batch (per query). Input result maps carry their native
   score keys: graph/colbert use :score, embedding uses :similarity.

   S01 (per-source cap): if `:per-source-cap` is provided, each signal's batch is
   truncated to AT MOST that many candidates BEFORE RRF runs. The cap is a fusion
   concern only — its purpose is to prevent one over-expanding signal (typically
   graph BFS) from crowding the fused candidate pool. Defensively re-applied here
   even though the call sites already constrain their per-signal fetches: a future
   signal-source could over-return, and the defense-in-depth keeps the property
   load-bearing at the fusion seam.

   V15 (enrichment source): result :label / :description / :scope are resolved
   from the EVENT-SOURCED concepts projection when a `:ctx` carrying an
   event-store is provided — so hits reached by the graph / embedding / ColBERT
   signals (which, unlike the lexical signal, don't carry their own labels)
   come back named on a graph built via the command path. The resolution order
   is: event-sourced projection → static corpus → the lexical hit's own carried
   value. Without an event-store on the ctx, the projection lookup is skipped
   entirely and the prior static-backed behavior is preserved byte-for-byte.
   The projection is read ONCE (scoped) per call, not per hit — no per-hit
   round-trip. The `:scope` / `:ontology-id` / `:ontology-ids` keys scope that
   single read to match the signals' scoping."
  [{:keys [graph-results embedding-results colbert-results lexical-results weights limit signals
           per-source-cap ctx scope ontology-id ontology-ids]
    :or {weights {:graph 1.0 :embedding 1.0 :colbert 1.0 :lexical 1.0} limit 10}}]
  (let [cap-fn (if per-source-cap
                 (fn [coll] (vec (take per-source-cap coll)))
                 identity)
        ;; Prepare batches for RRF — each batch is [{:uri :score} ...]
        graph-batch (when (seq graph-results)
                      (cap-fn
                       (mapv (fn [{:keys [uri score]}]
                               {:uri uri :score (* (:graph weights 1.0) score)})
                             graph-results)))
        embedding-batch (when (seq embedding-results)
                          (cap-fn
                           (mapv (fn [{:keys [uri similarity]}]
                                   {:uri uri :score (* (:embedding weights 1.0) similarity)})
                                 embedding-results)))
        ;; ColBERT batch is already formatted with :uri :score
        colbert-batch (when (seq colbert-results) (cap-fn colbert-results))
        ;; Lexical batch — :score is the lexical-score tier (S21).
        lexical-batch (when (seq lexical-results)
                        (cap-fn
                         (mapv (fn [{:keys [uri score]}]
                                 {:uri uri :score (* (:lexical weights 1.0) score)})
                               lexical-results)))
        batches (filterv seq [graph-batch embedding-batch colbert-batch lexical-batch])
        merged (when (seq batches)
                 (graph/merge-batches batches :method "rrf"))
        graph-ranks (when graph-batch
                      (into {} (map-indexed (fn [i {:keys [uri]}] [uri (inc i)]) graph-batch)))
        embedding-ranks (when embedding-batch
                          (into {} (map-indexed (fn [i {:keys [uri]}] [uri (inc i)]) embedding-batch)))
        colbert-ranks (when colbert-batch
                        (into {} (map-indexed (fn [i {:keys [uri]}] [uri (inc i)]) colbert-batch)))
        lexical-ranks (when lexical-batch
                        (into {} (map-indexed (fn [i {:keys [uri]}] [uri (inc i)]) lexical-batch)))
        ;; Enrichment falls back to the event-sourced lexical hit's own
        ;; label/description when the static corpus has no entry — so
        ;; event-sourced concepts (no static counterpart) still carry
        ;; their names in :results (S21).
        lexical-by-uri (into {} (map (juxt :uri identity) lexical-results))
        ;; V15 — event-sourced enrichment source. Read the scoped concepts
        ;; projection ONCE (only when the ctx carries an event-store), keyed
        ;; by URI, restricted to the URIs we'll actually enrich (the fused
        ;; top-`limit`). This is the SAME projection the rest of the substrate
        ;; reads for concept state (`rm/get-concepts`), so labels created via
        ;; the command path ride back on the result map directly — closing the
        ;; V02 `:label nil` gap. No event-store on the ctx → nil map → static
        ;; fallback (byte-identical to pre-V15 behavior).
        es-by-uri (when (:event-store ctx)
                    (let [wanted (->> merged (take limit) (map :uri) set)]
                      (->> (rm/get-concepts ctx (cond-> {}
                                                  scope (assoc :scope scope)
                                                  ontology-id (assoc :ontology-id ontology-id)
                                                  (seq ontology-ids) (assoc :ontology-ids ontology-ids)))
                           (filter #(contains? wanted (:uri %)))
                           (map (juxt :uri identity))
                           (into {}))))
        enriched-results (->> merged
                              (take limit)
                              (mapv (fn [{:keys [uri score]}]
                                      ;; Resolution order: event-sourced projection
                                      ;; → static corpus → lexical hit's carried value.
                                      (let [es-concept (get es-by-uri uri)
                                            concept (static/get-concept-by-uri uri)
                                            lex (get lexical-by-uri uri)]
                                        {:uri uri
                                         :score score
                                         :graph-rank (get graph-ranks uri)
                                         :embedding-rank (get embedding-ranks uri)
                                         :colbert-rank (get colbert-ranks uri)
                                         :lexical-rank (get lexical-ranks uri)
                                         :label (or (:label es-concept) (:label concept) (:label lex))
                                         :description (or (:description es-concept) (:description concept) (:description lex))
                                         :scope (or (:scope es-concept) (:scope concept) (:scope lex))}))))]
    {:results enriched-results
     :graph-results (vec graph-results)
     :embedding-results (vec embedding-results)
     :colbert-results (vec colbert-results)
     :lexical-results (vec lexical-results)
     :method "rrf"
     :signals-enabled signals
     :batches-used (cond-> []
                     (seq graph-batch) (conj :graph)
                     (seq embedding-batch) (conj :embedding)
                     (seq colbert-batch) (conj :colbert)
                     (seq lexical-batch) (conj :lexical))}))

(def default-per-source-cap-factor
  "Default per-signal candidate cap factor. The effective cap is
   (* default-per-source-cap-factor limit), so a call with the default
   limit=10 gets a per-signal cap of 20 — preserving the implicit
   `(* 2 limit)` clamp the code had pre-S01. Override via the
   `:per-source-cap` option per query.

   The cap controls how many candidates EACH signal contributes to the
   fused candidate pool BEFORE RRF runs. Without it, an over-expanding
   signal (typically graph BFS, which can fan out cheaply) can crowd
   the fused pool with low-rank candidates that bury embedding/ColBERT
   single-signal top hits."
  2)

(defn hybrid-search
  "Hybrid search combining graph-based BFS, embedding similarity, and ColBERT via RRF.

   This is the primary search function that leverages up to three signals:
   1. Graph structure - BFS spreading activation from seed concepts
   2. Semantic similarity - Embedding-based similarity to query text
   3. ColBERT late-interaction - Token-level retrieval (when index provided)

   RRF (Reciprocal Rank Fusion) merges all ranked lists to produce
   results that capture structural relationships, semantic meaning,
   AND token-level precision.

   Args:
     event-store: Grain event store (also passed as ctx for ColBERT)
     opts:
       :seed-uris - Collection of starting concept URIs for graph expansion
       :query-text - Natural language query for embedding/ColBERT search
       :scope - Filter to specific ontology scope
       :ontology-id - Filter by single ontology-id
       :ontology-ids - Filter by multiple ontology-ids (returns union)
       :auto-widen-alignments? - S03 default-on. When the caller passes
                                 :ontology-id (or :ontology-ids), expand
                                 the scope through the alignment-section
                                 registry before passing it down to the
                                 three signals. Pass `false` to enforce
                                 strict single-section behavior even
                                 with alignments registered. No effect
                                 when no scoping was set.
       :limit - Maximum results (default 10)
       :min-similarity - Minimum embedding similarity (default 0.3)
       :query-embedding - MS-3: optional PRECOMPUTED embedding vector for
                          :query-text, threaded to the embedding signal so its
                          per-call single-item embed is skipped (same vector,
                          computed cheaper — e.g. batched upstream). nil-safe:
                          omitted/nil → the embedding signal embeds per-call
                          as before. NO search-semantics change.
       :embedding-matrix - optional PRE-LOADED `load-embedding-matrix` result
                           covering the (auto-widened) ontology-id(s) scope,
                           forwarded to the embedding signal so each call scores
                           the in-memory rows instead of re-streaming the
                           concept-embedding event log. Byte-identical results.
                           For callers issuing MANY hybrid-searches against the
                           same scope (the reconcile check-before-mint probe
                           loop) — build once per loop, never cache globally.
                           nil → the embedding signal streams as before.
       :max-depth - BFS expansion depth (default 2)
       :decay - BFS decay factor (default 0.6)
       :colbert-index-id - UUID of ColBERT index (required for ColBERT signal)
       :weights - {:graph N :embedding N :colbert N} weights for RRF
                  (default {:graph 1.0 :embedding 1.0 :colbert 1.0})
       :signals - Set of enabled signals #{:graph :embedding :colbert}
                  (default: all signals enabled)
       :per-source-cap - S01: max candidates each signal contributes
                         to the fused pool BEFORE RRF runs. Default is
                         (* default-per-source-cap-factor limit) = 2*limit,
                         which preserves pre-S01 implicit-clamp behavior.
                         Lower the cap to prevent one over-expanding
                         signal (typically graph BFS) from drowning the
                         other signals' top hits. The cap has no effect
                         on single-signal queries — fusion has no peers
                         to balance against.

   Returns:
     {:results [{:uri :score :graph-rank :embedding-rank :colbert-rank :label :description}]
      :graph-results [...]
      :embedding-results [...]
      :colbert-results [...]
      :method \"rrf\"
      :batches-used [:graph :embedding :colbert]}"
  [ctx {:keys [seed-uris query-text scope ontology-id ontology-ids limit min-similarity max-depth decay
                       colbert-index-id weights signals per-source-cap
                       auto-widen-alignments? query-embedding embedding-matrix]
                :or {limit 10 min-similarity 0.3 max-depth 2 decay 0.6
                     weights {:graph 1.0 :embedding 1.0 :colbert 1.0 :lexical 1.0}
                     signals #{:graph :embedding :colbert :lexical}
                     auto-widen-alignments? true}}]
  (let [;; S03 — auto-widen the caller's ontology-id(s) through the
        ;; registry BEFORE passing them down to the three signals. The
        ;; widened set rides via :ontology-ids (the S02 multi-section
        ;; path). When the caller passed no scoping, widening is a
        ;; no-op (empty input → empty set → falls through to the
        ;; unscoped path). When the caller passed
        ;; :auto-widen-alignments? false, we skip the widen call
        ;; entirely so single-section strict isolation holds even with
        ;; an alignment registered (the per-query override semantics).
        widened-ids (when (and auto-widen-alignments?
                               (or ontology-id (seq ontology-ids)))
                      (rm/widen-ontology-ids
                       ctx
                       (cond
                         (seq ontology-ids) ontology-ids
                         ontology-id        ontology-id)))
        ;; If widening expanded the scope, route everything through
        ;; :ontology-ids (the unified path) and clear :ontology-id so
        ;; downstream signals don't double-scope. If widening produced
        ;; the same set (no alignments registered, or just one id), the
        ;; result is byte-identical to the no-widen path.
        ontology-id (if widened-ids nil ontology-id)
        ontology-ids (if widened-ids (vec widened-ids) ontology-ids)

        ;; Check which signals are enabled
        graph-enabled? (contains? signals :graph)
        embedding-enabled? (contains? signals :embedding)
        colbert-enabled? (contains? signals :colbert)
        lexical-enabled? (contains? signals :lexical)

        ;; S21: lexical signal — scan the scoped event-sourced concepts for
        ;; label matches to the query text. Computed early because its hits
        ;; ALSO bootstrap the graph BFS when the caller gave no seed-uris.
        ;; Fetch a generous 2*limit; the per-source cap (below) re-clamps at
        ;; the fusion seam when multi-signal.
        lexical-results (when (and lexical-enabled? query-text)
                          (lexical-search-concepts ctx query-text
                                                   :scope scope
                                                   :ontology-id ontology-id
                                                   :ontology-ids ontology-ids
                                                   :limit (* default-per-source-cap-factor limit)))

        ;; S21: effective seeds for the graph BFS. Caller-supplied seeds win;
        ;; otherwise the top lexical hits bootstrap the graph signal so a bare
        ;; text query can still spread activation. nil when neither exists.
        effective-seed-uris (cond
                              (seq seed-uris)        seed-uris
                              (seq lexical-results)  (mapv :uri lexical-results)
                              :else                  nil)

        ;; S01: count the signals that would actually contribute. The cap
        ;; is a fusion concern only — when ≤1 signal can contribute, fusion
        ;; has no peers to balance, so the cap is a no-op (use the back-compat
        ;; 2*limit fetch size and skip the defensive cap in fuse-and-enrich).
        active-signal-count (cond-> 0
                              (and graph-enabled? (seq effective-seed-uris)) inc
                              (and embedding-enabled? query-text) inc
                              (and colbert-enabled? query-text colbert-index-id) inc
                              (and lexical-enabled? (seq lexical-results)) inc)
        multi-signal? (> active-signal-count 1)

        ;; S01: resolve the per-signal cap (default = 2 * limit, matching
        ;; the pre-S01 implicit clamp). This becomes the upstream fetch size
        ;; for each signal, so we don't request more than fusion can use.
        ;; fuse-and-enrich re-applies it as a defensive secondary cap (also
        ;; only when multi-signal — single-signal queries are byte-identical
        ;; to pre-S01 regardless of :per-source-cap value).
        default-cap (* default-per-source-cap-factor limit)
        cap (if multi-signal?
              (or per-source-cap default-cap)
              ;; Single-signal: pretend no cap was set (use back-compat fetch
              ;; size 2*limit). The :per-source-cap option is a fusion
              ;; concern; it must not change fetch sizes when there's
              ;; nothing to fuse against.
              default-cap)

        ;; Graph-based BFS results (when enabled and seeds provided).
        ;; S02: when ontology-id(s) provided + ctx has event-store, the
        ;; graph is scoped to the requested section(s). Without scoping,
        ;; falls back to today's static-corpus BFS (preserves existing
        ;; single-tenant call sites — e.g., orc-service's R-Inject loop).
        graph-results (when (and graph-enabled? (seq effective-seed-uris))
                        (->> (expand-concept-neighborhood effective-seed-uris
                                                          :max-depth max-depth
                                                          :decay decay
                                                          :ctx ctx
                                                          :ontology-id ontology-id
                                                          :ontology-ids ontology-ids)
                             (take cap)))

        ;; Embedding-based results (when enabled and query provided). MS-3: a
        ;; caller-supplied :query-embedding rides through so the per-call embed
        ;; is skipped (nil → semantic-search-concepts embeds as before). A
        ;; caller-supplied :embedding-matrix rides through so the embedding
        ;; event log is scored in-memory instead of re-streamed (nil → stream).
        embedding-results (when (and embedding-enabled? query-text)
                            (semantic-search-concepts ctx query-text
                                                       :scope scope
                                                       :ontology-id ontology-id
                                                       :ontology-ids ontology-ids
                                                       :limit cap
                                                       :min-similarity min-similarity
                                                       :query-embedding query-embedding
                                                       :embedding-matrix embedding-matrix))

        ;; ColBERT results (when enabled, query provided, and index available).
        ;; ColBERT scoping is implicit: each ontology has its OWN
        ;; :colbert-index-id, so passing the right index-id IS the scope.
        ;; The :ontology-id / :ontology-ids params are accepted for API
        ;; symmetry but don't post-filter the ColBERT signal.
        colbert-results (when (and colbert-enabled? query-text colbert-index-id)
                          (colbert-search-concepts ctx query-text
                                                    :colbert-index-id colbert-index-id
                                                    :limit cap
                                                    :weight (:colbert weights 1.0)))]

    ;; RRF-fuse the three signals + enrich (shared with hybrid-search-batch).
    ;; Pass per-source-cap only when multi-signal — single-signal fusion
    ;; (degenerate; there is no fusion to do) sees no cap. The defensive
    ;; cap in fuse-and-enrich is the safety net if a future signal source
    ;; ever over-returns past the upstream fetch limit.
    (fuse-and-enrich {:graph-results graph-results
                      :embedding-results embedding-results
                      :colbert-results colbert-results
                      :lexical-results lexical-results
                      :weights weights
                      :limit limit
                      :signals signals
                      :per-source-cap (when multi-signal? cap)
                      ;; V15 — event-sourced enrichment source (scoped to
                      ;; match the signals' scope). ctx may have no
                      ;; event-store; fuse-and-enrich guards on that.
                      :ctx ctx
                      :scope scope
                      :ontology-id ontology-id
                      :ontology-ids ontology-ids})))

(defn hybrid-search-batch
  "Batched hybrid-search over MANY query-texts. The ColBERT signal is computed in ONE
   batched pass (index loaded ONCE, one bridge round-trip); embedding + graph stay
   per-query (in-JVM, no subprocess). Returns a vector of per-query result-maps, each
   shaped EXACTLY like hybrid-search's output, aligned to `:query-texts`.

   Use this instead of mapping hybrid-search per query over a whole transcript: it
   collapses N ColBERT round-trips (and N index loads) into one, with no per-search
   reload, while keeping the embedding+ColBERT RRF fusion substance-identical to the
   single-query path.

   Args:
     ctx - Context map containing :event-store
     opts - same as hybrid-search, except:
       :query-texts - Vector of natural-language queries (instead of :query-text)
       :seed-uris   - shared graph seeds applied to every query (usually nil)"
  [ctx {:keys [query-texts seed-uris scope ontology-id ontology-ids limit min-similarity
               max-depth decay colbert-index-id weights signals per-source-cap
               auto-widen-alignments?]
        :or {limit 10 min-similarity 0.3 max-depth 2 decay 0.6
             weights {:graph 1.0 :embedding 1.0 :colbert 1.0}
             signals #{:graph :embedding :colbert}
             auto-widen-alignments? true}}]
  (let [;; S03 — same alignment-section auto-widen hook as the
        ;; single-query path. Default-on; the per-query override
        ;; (auto-widen-alignments? false) disables widening here too.
        widened-ids (when (and auto-widen-alignments?
                               (or ontology-id (seq ontology-ids)))
                      (rm/widen-ontology-ids
                       ctx
                       (cond
                         (seq ontology-ids) ontology-ids
                         ontology-id        ontology-id)))
        ontology-id (if widened-ids nil ontology-id)
        ontology-ids (if widened-ids (vec widened-ids) ontology-ids)
        graph-enabled? (contains? signals :graph)
        embedding-enabled? (contains? signals :embedding)
        colbert-enabled? (contains? signals :colbert)
        query-texts (vec query-texts)
        ;; S01: same multi-signal detection + cap resolution as the
        ;; single-query path. The graph signal's contribution-eligibility
        ;; depends only on seed-uris (same for every query); the embedding
        ;; signal contributes when query-text is truthy (every batched
        ;; query has one); ColBERT contributes when its index-id is
        ;; provided. Same conditional cap semantics.
        active-signal-count (cond-> 0
                              (and graph-enabled? (seq seed-uris)) inc
                              embedding-enabled? inc
                              (and colbert-enabled? colbert-index-id) inc)
        multi-signal? (> active-signal-count 1)
        default-cap (* default-per-source-cap-factor limit)
        cap (if multi-signal?
              (or per-source-cap default-cap)
              default-cap)
        ;; ColBERT — ONE batched pass for ALL queries (index loaded once, reused).
        colbert-batches (when (and colbert-enabled? (seq query-texts) colbert-index-id)
                          (colbert-search-concepts-batch ctx query-texts
                                                         :colbert-index-id colbert-index-id
                                                         :limit cap
                                                         :weight (:colbert weights 1.0)))]
    (mapv (fn [i query-text]
            (let [graph-results (when (and graph-enabled? (seq seed-uris))
                                  (->> (expand-concept-neighborhood seed-uris
                                                                    :max-depth max-depth
                                                                    :decay decay
                                                                    :ctx ctx
                                                                    :ontology-id ontology-id
                                                                    :ontology-ids ontology-ids)
                                       (take cap)))
                  embedding-results (when (and embedding-enabled? query-text)
                                      (semantic-search-concepts ctx query-text
                                                                 :scope scope
                                                                 :ontology-id ontology-id
                                                                 :ontology-ids ontology-ids
                                                                 :limit cap
                                                                 :min-similarity min-similarity))
                  colbert-results (when colbert-batches (nth colbert-batches i nil))]
              (fuse-and-enrich {:graph-results graph-results
                                :embedding-results embedding-results
                                :colbert-results colbert-results
                                :weights weights
                                :limit limit
                                :signals signals
                                :per-source-cap (when multi-signal? cap)
                                ;; V15 — event-sourced enrichment source,
                                ;; scoped to match the per-query signals.
                                :ctx ctx
                                :scope scope
                                :ontology-id ontology-id
                                :ontology-ids ontology-ids})))
          (range)
          query-texts)))

(defn hybrid-search-failures
  "Search failure concepts using hybrid graph + embedding + ColBERT search.

   Specialized search for finding relevant failure types.

   Args:
     event-store: Grain event store
     query-text: Description of the failure to find
     opts:
       :seed-failure-uri - Optional seed failure URI for graph expansion
       :colbert-index-id - Optional ColBERT index for enhanced retrieval
       :signals - Set of enabled signals #{:graph :embedding :colbert} (default: all)
       :limit - Maximum results (default 5)

   Returns:
     Vector of failure concepts with scores"
  [ctx query-text & {:keys [seed-failure-uri colbert-index-id signals limit]
                              :or {limit 5
                                   signals #{:graph :embedding :colbert}}}]
  (let [seed-uris (if seed-failure-uri
                    [seed-failure-uri]
                    ;; Default to expanding from root failure concept
                    ["failure:Root"])

        {:keys [results]} (hybrid-search ctx
                                          {:seed-uris seed-uris
                                           :query-text query-text
                                           :scope :failure
                                           :colbert-index-id colbert-index-id
                                           :signals signals
                                           :limit limit
                                           :min-similarity 0.3})]
    ;; Filter to only failure concepts
    (filterv #(= :failure (:scope %)) results)))

(defn hybrid-search-patterns
  "Search success patterns using hybrid graph + embedding + ColBERT search.

   Specialized search for finding relevant success patterns.

   Args:
     event-store: Grain event store
     query-text: Description of the pattern to find
     opts:
       :seed-pattern-uri - Optional seed pattern URI for graph expansion
       :colbert-index-id - Optional ColBERT index for enhanced retrieval
       :signals - Set of enabled signals #{:graph :embedding :colbert} (default: all)
       :limit - Maximum results (default 5)

   Returns:
     Vector of success pattern concepts with scores"
  [ctx query-text & {:keys [seed-pattern-uri colbert-index-id signals limit]
                              :or {limit 5
                                   signals #{:graph :embedding :colbert}}}]
  (let [seed-uris (if seed-pattern-uri
                    [seed-pattern-uri]
                    ["success:Root"])

        {:keys [results]} (hybrid-search ctx
                                          {:seed-uris seed-uris
                                           :query-text query-text
                                           :scope :success
                                           :colbert-index-id colbert-index-id
                                           :signals signals
                                           :limit limit
                                           :min-similarity 0.3})]
    (filterv #(= :success (:scope %)) results)))

;; =============================================================================
;; Enhanced Ontology Context with Embeddings
;; =============================================================================

(defn build-ontology-context-with-embeddings
  "Build comprehensive ontology context using hybrid search.

   Enhanced version of build-ontology-context that leverages embeddings
   and ColBERT (when available) to provide more semantically relevant results.

   Args:
     event-store: Grain event store
     opts:
       :problem-type - Primary problem URI
       :problem-description - Natural language description (for embedding/ColBERT search)
       :required-patterns - Success patterns that should be used
       :user-domain - Domain context
       :colbert-index-id - Optional ColBERT index for enhanced retrieval
       :signals - Set of enabled signals #{:graph :embedding :colbert} (default: all)

   Returns:
     Same structure as build-ontology-context but with embedding/ColBERT-enhanced results"
  [ctx {:keys [problem-type problem-description required-patterns user-domain
                       colbert-index-id signals]
                :or {signals #{:graph :embedding :colbert}}
                :as opts}]
  (let [;; Check if embeddings are available and enabled
        ;; STREAM Slice 5: existence WITHOUT materializing the vector map — reads
        ;; at most one :ontology/concept-embedded event (byte-invariant boolean).
        has-embeddings? (and (contains? signals :embedding)
                             (concept-stream/any-concept-embedding? ctx))

        ;; Check if ColBERT is available and enabled
        has-colbert? (and (contains? signals :colbert)
                          colbert-index-id
                          (resolve-colbert-search-fn))

        ;; Base context from regular build
        base-context (build-ontology-context ctx opts)

        ;; If we have embeddings/ColBERT and a description, enhance with semantic search
        enhanced-patterns (when (and (or has-embeddings? has-colbert?) problem-description)
                            (hybrid-search-patterns ctx problem-description
                                                     :colbert-index-id colbert-index-id
                                                     :signals signals
                                                     :limit 5))

        enhanced-failures (when (and (or has-embeddings? has-colbert?) problem-description)
                            (hybrid-search-failures ctx
                                                     (str "failures when " problem-description)
                                                     :colbert-index-id colbert-index-id
                                                     :signals signals
                                                     :limit 5))

        ;; Hybrid search for related concepts
        hybrid-related (when (and (or has-embeddings? has-colbert?) problem-type problem-description)
                         (:results (hybrid-search ctx
                                                   {:seed-uris [problem-type]
                                                    :query-text problem-description
                                                    :colbert-index-id colbert-index-id
                                                    :signals signals
                                                    :limit 15})))]

    (cond-> base-context
      ;; Add embedding-enhanced patterns
      (seq enhanced-patterns)
      (assoc :embedding-recommended-patterns enhanced-patterns)

      ;; Add embedding-enhanced failures to avoid
      (seq enhanced-failures)
      (assoc :embedding-patterns-to-avoid enhanced-failures)

      ;; Add hybrid related concepts
      (seq hybrid-related)
      (assoc :hybrid-related-concepts hybrid-related)

      ;; Mark what was used
      has-embeddings?
      (assoc-in [:context-metadata :embeddings-used] true)

      has-colbert?
      (assoc-in [:context-metadata :colbert-used] true)

      ;; Record enabled signals
      true
      (assoc-in [:context-metadata :signals-enabled] signals))))

;; =============================================================================
;; Context Formatting for LLM Injection
;; =============================================================================

(defn format-context-for-llm
  "Format ontology context for injection into LLM prompts.

   Converts the rich ontology context into a markdown-formatted string
   suitable for inclusion in an LLM system prompt.

   Args:
     context: Map from build-ontology-context containing:
       - :recommended-patterns - Success patterns to use
       - :patterns-to-avoid - Failure patterns to avoid
       - :related-concepts - Neighborhood expansion results
       - :problem-hierarchy - Problem type with parent/child
       - :few-shot-trees - Similar successful trees
     opts: Configuration map
       :include #{:patterns :failures :related :hierarchy :examples}
       :max-items - Max items per section (default 5)

   Returns:
     Formatted markdown string for prompt injection, or nil if empty"
  [context {:keys [include max-items]
            :or {include #{:patterns :related}
                 max-items 5}}]
  (let [sections (atom [])

        ;; Problem hierarchy section
        _ (when (and (contains? include :hierarchy)
                     (:problem-hierarchy context))
            (let [h (:problem-hierarchy context)]
              (swap! sections conj
                     (str "### Problem Context\n"
                          "**Type:** " (:label h) "\n"
                          (when (:description h)
                            (str "**Description:** " (:description h) "\n"))
                          (when (seq (:broader h))
                            (str "**Category:** " (str/join ", " (map :label (:broader h)))))))))

        ;; Recommended patterns section - use rich formatting when available
        _ (when (and (contains? include :patterns)
                     (seq (:recommended-patterns context)))
            (let [patterns (:recommended-patterns context)
                  ;; Check if any patterns have rich context (conditions + actions)
                  has-rich-context? (some #(and (:context-conditions %) (:action-taken %)) patterns)
                  ;; Deduplicate patterns by creating a signature from conditions + action type
                  dedupe-key (fn [p]
                               (let [conds (:context-conditions p)
                                     action (:action-taken p)]
                                 (str (pr-str (sort-by first conds))
                                      "|" (:type action) "|" (pr-str (:target action)))))
                  ;; Group by signature and take highest confidence from each group
                  deduped-patterns (->> patterns
                                        (filter #(and (:context-conditions %) (:action-taken %)))
                                        (group-by dedupe-key)
                                        (map (fn [[_ group]]
                                               ;; Take highest confidence, sum up evidence counts
                                               (let [best (apply max-key :confidence group)]
                                                 (assoc best
                                                        :count (reduce + 0 (keep :count group))
                                                        :evidence-episodes (count group)))))
                                        (sort-by :confidence >)
                                        vec)
                  ;; If no rich patterns, use original patterns
                  final-patterns (if (seq deduped-patterns) deduped-patterns patterns)]
              (swap! sections conj
                     (if has-rich-context?
                       ;; Use actionable rule format with deduplicated patterns
                       (str "### Learned Rules from Success Patterns\n"
                            (->> final-patterns
                                 (take max-items)
                                 (map format-rich-pattern)
                                 (str/join "\n")))
                       ;; Fallback to label/description format
                       (str "### Recommended Patterns\n"
                            (->> final-patterns
                                 (take max-items)
                                 (map #(str "- **" (:label %) "**: " (:description %)))
                                 (str/join "\n")))))))

        ;; Patterns to avoid section
        _ (when (and (contains? include :failures)
                     (seq (:patterns-to-avoid context)))
            (swap! sections conj
                   (str "### Patterns to Avoid\n"
                        (->> (:patterns-to-avoid context)
                             (take max-items)
                             (map #(str "- **" (or (:description %) (:failure-uri %)) "**"
                                        (when (:frequency %)
                                          (str " (frequency: " (format "%.0f%%" (* 100 (:frequency %))) ")"))))
                             (str/join "\n")))))

        ;; Related concepts section
        _ (when (and (contains? include :related)
                     (seq (:related-concepts context)))
            (swap! sections conj
                   (str "### Related Concepts\n"
                        (->> (:related-concepts context)
                             (take max-items)
                             (map #(let [concept (static/get-concept-by-uri (:uri %))]
                                     (str "- **" (or (:label concept) (:uri %)) "**"
                                          (when (:description concept)
                                            (str ": " (:description concept))))))
                             (str/join "\n")))))

        ;; Few-shot examples section
        _ (when (and (contains? include :examples)
                     (seq (:few-shot-trees context)))
            (swap! sections conj
                   (str "### Similar Successful Trees\n"
                        (->> (:few-shot-trees context)
                             (take max-items)
                             (map #(str "- Tree `" (:tree-id %) "`"
                                        (when-let [pm (:problem-match %)]
                                          (str " (success rate: " (format "%.0f%%" (* 100 (:success-rate pm))) ")"))
                                        (when (seq (:matching-patterns %))
                                          (str "\n  Patterns: " (str/join ", " (:matching-patterns %))))))
                             (str/join "\n")))))]

    (when (seq @sections)
      (str "## Relevant Knowledge\n\n" (str/join "\n\n" @sections)))))

;; =============================================================================
;; Self-Learning Retrieval
;; =============================================================================

(defn find-self-patterns
  "Retrieve patterns from the current tree for self-reinforcing learning.

   Unlike find-success-patterns which aggregates across trees, this returns
   the patterns accumulated by THIS specific tree. This enables single-tree
   training scenarios where the tree learns from its own execution history.

   Args:
     ctx: System context with :event-store
     tree-id: UUID of the tree to get patterns for
     opts: {:min-confidence double} - minimum confidence threshold (default 0.2)

   Returns:
     {:strengths [{:uri :label :description :confidence :count
                   :context-conditions :action-taken :domain-type :expected-outcome} ...]
      :weaknesses [{:uri :description :frequency :severity :triggers
                    :failure-context :attempted-action :domain-type} ...]}

   Returns nil if tree has no profile or ctx/tree-id is nil."
  [ctx tree-id {:keys [min-confidence] :or {min-confidence 0.2}}]
  (when (and ctx tree-id)
    (let [profiles (rm/get-all-tree-profiles ctx)
          profile (get profiles tree-id)]
      (when profile
        {:strengths (->> (:strengths profile)
                         (filter #(>= (:confidence %) min-confidence))
                         (map (fn [s]
                                (let [concept (static/get-concept-by-uri (:pattern s))
                                      label-from-uri (when (:pattern s)
                                                       (-> (:pattern s)
                                                           (str/replace #"^success:" "")
                                                           (str/replace #"([A-Z])" " $1")
                                                           str/trim))]
                                  (cond-> {:uri (:pattern s)
                                           :label (or (:label concept) label-from-uri (:pattern s))
                                           :description (or (:description concept)
                                                            (str "Learned pattern: " (or label-from-uri (:pattern s))))
                                           :confidence (:confidence s)
                                           :avg-score (:avg-score s)
                                           :count (:evidence-count s)}
                                    ;; Include rich context for actionable formatting
                                    (:context-conditions s)
                                    (assoc :context-conditions (:context-conditions s))
                                    (:action-taken s)
                                    (assoc :action-taken (:action-taken s))
                                    (:domain-type s)
                                    (assoc :domain-type (:domain-type s))
                                    (:expected-outcome s)
                                    (assoc :expected-outcome (:expected-outcome s))))))
                         vec)
         :weaknesses (->> (:weaknesses profile)
                          (map (fn [w]
                                 (let [concept (static/get-concept-by-uri (:failure w))
                                       label-from-uri (when (:failure w)
                                                        (-> (:failure w)
                                                            (str/replace #"^failure:" "")
                                                            (str/replace #"([A-Z])" " $1")
                                                            str/trim))]
                                   (cond-> {:uri (:failure w)
                                            :description (or (:description concept)
                                                             (str "Failure: " (or label-from-uri (:failure w))))
                                            :frequency (:frequency w)
                                            :severity (:severity w)
                                            :triggers (:triggers w)}
                                     ;; Include rich context for domain-agnostic weakness tracking
                                     (:failure-context w)
                                     (assoc :failure-context (:failure-context w))
                                     (:attempted-action w)
                                     (assoc :attempted-action (:attempted-action w))
                                     (:domain-type w)
                                     (assoc :domain-type (:domain-type w))))))
                          vec)}))))

;; =============================================================================
;; Rich Pattern Formatting
;; =============================================================================

(defn- format-rich-pattern
  "Format a pattern with its conditions and actions for LLM injection.

   Produces multi-line entries when the pattern carries rich tree-design
   context (a tree-DSL snippet in :action-taken.target plus a :reason
   and an :expected-outcome at the top level). Lower-fidelity patterns
   fall back to the single-line label format.

   For RLM tree-design principles, the multi-line form surfaces:
     - the named pattern (Action),
     - the WHY behind the rule (Why, from :action-taken.reason),
     - what success looks like (Expected outcome, from :expected-outcome),
     - the tree-DSL snippet rendered as a Clojure code block.

   Works for any domain (drone, legal, sales, construction, RLM tree-design)."
  [pattern]
  (let [{:keys [label context-conditions action-taken confidence avg-score
                count evidence-episodes expected-outcome]} pattern

        ;; Format conditions as readable string
        conditions-str (when (and context-conditions (seq context-conditions))
                         (->> context-conditions
                              (map (fn [[k v]]
                                     (let [field-name (name k)
                                           ;; Format value based on type
                                           value-str (cond
                                                       (number? v) (if (float? v)
                                                                     (format "%.1f" (double v))
                                                                     (str v))
                                                       (coll? v) (str "[" (str/join " " (map #(if (float? %) (format "%.1f" %) %) v)) "]")
                                                       :else (str v))]
                                       (str field-name "=" value-str))))
                              (str/join ", ")))

        ;; Extract action subfields without lossy stringification — we want
        ;; the :target rendered separately (often a long DSL snippet best
        ;; shown as a code block) and the :reason preserved for the multi-line
        ;; output.
        {action-type :type
         action-target :target
         action-reason :reason} action-taken

        target-str (when action-target
                     (if (coll? action-target)
                       (str "[" (str/join " " (map #(if (float? %) (format "%.1f" %) %) action-target)) "]")
                       (str action-target)))

        ;; Single-line summary for the rule header line
        action-summary (when action-type
                         (str action-type (when target-str " (see code block below)")))

        ;; Calculate display score (prefer avg-score, fallback to confidence)
        score (or avg-score confidence 0.8)

        ;; Use evidence-episodes from deduplication, fallback to count
        episode-count (or evidence-episodes count)]

    (cond
      ;; Rich multi-line form: we have both conditions AND an action AND
      ;; at least one of (reason, expected-outcome, target). This is the
      ;; shape RLM tree-design principles take.
      (and conditions-str
           action-type
           (or action-reason expected-outcome target-str))
      (let [header (str "- **" (or action-type label) "** — when " conditions-str
                        (format " (%.0f%% confidence" (* 100 score))
                        (when (and episode-count (pos? episode-count))
                          (str ", " episode-count " episode" (when (> episode-count 1) "s")))
                        ")")
            target-block (when target-str
                           (str "\n  - Action:\n    ```clojure\n    " target-str "\n    ```"))
            reason-line (when action-reason
                          (str "\n  - Why: " action-reason))
            outcome-line (when expected-outcome
                           (str "\n  - Expected outcome: " expected-outcome))]
        (str header target-block reason-line outcome-line))

      ;; Original single-line format — preserved for legacy patterns whose
      ;; :action-taken has only :type/:target without :reason/:expected-outcome.
      (and conditions-str action-summary)
      (str "- When " conditions-str ": " action-type
           (when target-str (str " to " target-str))
           (format " (%.0f%% success" (* 100 score))
           (when (and episode-count (pos? episode-count))
             (str ", " episode-count " episodes"))
           ")")

      ;; Fallback to simple label format
      :else
      (str "- **" label "**"
           (format " (%.0f%% confidence" (* 100 (or confidence 0.8)))
           (when (and episode-count (pos? episode-count))
             (str ", " episode-count " episodes"))
           ")"))))

;; =============================================================================
;; Actionable Context Building
;; =============================================================================

(defn build-actionable-context
  "Build complete actionable context combining self-patterns for LLM injection.

   This is the main entry point for generating context that enables
   true learning improvement during training. Works for any domain.

   Args:
     ctx: Context with event-store
     tree-id: Current tree ID
     problem-type: Problem type URI
     opts: Options for formatting
       :max-items - Max patterns to include (default 5)
       :include-patterns - Include success patterns (default true)
       :include-failures - Include failure patterns (default true)

   Returns:
     Map with:
       :formatted-context - Markdown string for LLM injection
       :self-patterns - Raw self-pattern data
       :has-patterns? - Whether any patterns were found"
  [ctx tree-id problem-type & [{:keys [max-items include-patterns include-failures]
                                  :or {max-items 5 include-patterns true include-failures true}}]]
  (let [self-patterns (find-self-patterns ctx tree-id {:min-confidence 0.2})

        sections (atom [])

        ;; Learned Strengths section - use rich formatting when available
        _ (when (and include-patterns (seq (:strengths self-patterns)))
            (let [patterns (:strengths self-patterns)
                  ;; Check if any patterns have rich context (conditions + actions)
                  has-rich-context? (some #(and (:context-conditions %) (:action-taken %)) patterns)
                  ;; Deduplicate patterns by creating a signature from conditions + action type
                  dedupe-key (fn [p]
                               (let [conds (:context-conditions p)
                                     action (:action-taken p)]
                                 (str (pr-str (sort-by first conds))
                                      "|" (:type action) "|" (pr-str (:target action)))))
                  ;; Group by signature and take highest confidence from each group
                  deduped-patterns (->> patterns
                                        (filter #(and (:context-conditions %) (:action-taken %)))
                                        (group-by dedupe-key)
                                        (map (fn [[_ group]]
                                               ;; Take highest confidence, sum up evidence counts
                                               (let [best (apply max-key :confidence group)]
                                                 (assoc best
                                                        :count (reduce + 0 (keep :count group))
                                                        :evidence-episodes (count group)))))
                                        (sort-by :confidence >)
                                        vec)
                  ;; If no rich patterns, use original patterns
                  final-patterns (if (seq deduped-patterns) deduped-patterns patterns)]
              (swap! sections conj
                     (if has-rich-context?
                       ;; Use actionable rule format with deduplicated patterns
                       (str "### Learned Rules from Success Patterns\n"
                            (->> final-patterns
                                 (take max-items)
                                 (map format-rich-pattern)
                                 (str/join "\n")))
                       ;; Fallback to label/description format
                       (str "### What Works Well\n"
                            (->> final-patterns
                                 (take max-items)
                                 (map #(str "- **" (:label %) "** "
                                            (format "(%.0f%% confidence)" (* 100 (:confidence %)))))
                                 (str/join "\n")))))))

        ;; Patterns to avoid section
        _ (when (and include-failures (seq (:weaknesses self-patterns)))
            (swap! sections conj
                   (str "### Patterns to Avoid\n"
                        (->> (:weaknesses self-patterns)
                             (take max-items)
                             (map #(str "- **" (:description %) "**"
                                        (when (:frequency %)
                                          (str " (frequency: " (format "%.0f%%" (* 100 (:frequency %))) ")"))))
                             (str/join "\n")))))

        formatted (when (seq @sections)
                    (str "## Relevant Knowledge\n\n" (str/join "\n\n" @sections)))]

    {:formatted-context formatted
     :self-patterns self-patterns
     :has-patterns? (boolean (or (seq (:strengths self-patterns))
                                  (seq (:weaknesses self-patterns))))
     :strength-count (count (:strengths self-patterns))
     :weakness-count (count (:weaknesses self-patterns))}))
