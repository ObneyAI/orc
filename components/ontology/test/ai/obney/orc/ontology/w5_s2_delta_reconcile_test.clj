(ns ai.obney.orc.ontology.w5-s2-delta-reconcile-test
  "W5-S2 — the KEYSTONE SWAP: `reconcile-graph!` generates candidate pairs
   DELTA-scoped (O(change)) via the persisted W5-S1 `:ontology/blocking-index`
   instead of re-blocking the whole graph per source.

   The load-bearing invariant (Discipline: verdict-invariance is THE gate): the
   delta path MUST produce the IDENTICAL SURVIVOR pairs + dedup VERDICTS as the
   whole-graph path — INCLUDING the T1 disjointness guard over EDGE-sourced
   `skos:broader` (the concepts projection folds broader EDGES into `:broader`,
   the blocking index's `:by-uri` folds concept events only). This pins the
   correctness subtlety: the delta path uses the index for NEIGHBORHOOD DISCOVERY
   only and HYDRATES the cascade-input light concepts from the PROJECTION, so
   `:broader` (and every verdict) matches the whole-graph path exactly.

   The comparison is on the SURVIVOR set — the pairs that pass the pure prefilter
   and reach the `:ontology/run-dedup-cascade` command — NOT the raw candidate
   count: LSH is recall-biased (it over-admits dissimilar pairs that the T7
   Jaccard prefilter then drops as :skip), so the raw candidate count carries
   coincidental band-collision noise the delta scoping legitimately doesn't see;
   the SURVIVORS (and thus every verdict/equivalence) are the load-bearing set.

   Cycles (behavior through `reconcile-graph!`):
     1. THE invariance gate WITH edge-sourced broader (the discriminator: it FAILS
        if the delta path used the index's light concepts instead of hydrating
        from the projection — the disjoint pair would then SURVIVE + merge).
     2. O(change): `dedup/lsh-candidate-pairs` is called ZERO times on the delta
        path (the whole-graph re-block is gone).
     3. V18 coverage: a V18-implied endpoint minted during the pass participates
        in dedup (its bucket neighborhood is judged) — same as the whole-graph
        path.
     4. standalone fallback: without `:delta-uris`, the whole-graph re-block runs
        (backward-compatible greenfield/standalone contract).

   Domain-agnostic (Discipline #12): every fixture URI is neutral (entity:* /
   cls:* / peer:* / src:*)."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.discovery-tree :as dt]
            [ai.obney.orc.ontology.core.dedup-cascade :as dedup]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]))

;; =============================================================================
;; Harness (mirrors the dt7 suite — a REAL Grain in-memory store + command reg)
;; =============================================================================

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/w5s2-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "test"}))]
    {:event-store store
     :cache cache
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     :event-pubsub ps
     ::cache-dir dir}))

(defn- stop-ctx [ctx]
  (rmp/l1-clear!)
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [s (:event-store ctx)] (es/stop s))
  (when-let [d (::cache-dir ctx)]
    (let [f (java.io.File. d)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-ctx [[sym] & body]
  `(let [~sym (make-ctx)]
     (try ~@body (finally (stop-ctx ~sym)))))

(defn- create-test-ontology!
  [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "W5-S2 fixture " (random-uuid))
         :scope :custom})))

(defn- mint! [ctx oid {:keys [uri label description broader]
                       :or {broader []}}]
  (cp/process-command
   (assoc ctx :command {:command/name :ontology/create-concept
                        :command/id (random-uuid)
                        :command/timestamp (time/now)
                        :ontology-id oid :uri uri :label label
                        :description description :scope :custom
                        :broader broader :indicators []})))

(defn- rel! [ctx oid {:keys [s p t]}]
  (cp/process-command
   (assoc ctx :command {:command/name :ontology/create-relationship
                        :command/id (random-uuid)
                        :command/timestamp (time/now)
                        :ontology-id oid :source-uri s :target-uri t
                        :predicate p :confidence-class :extracted :properties {}})))

(defn- assert-disjoint! [ctx oid class-uris]
  (cp/process-command
   (assoc ctx :command {:command/name :ontology/assert-disjointness
                        :command/id (random-uuid)
                        :command/timestamp (time/now)
                        :ontology-id oid :class-uris (vec class-uris)})))

;; Run reconcile-graph! while CAPTURING the SURVIVOR set — the unordered URI-pairs
;; that pass the pure prefilter (return nil) and reach the cascade command. This
;; is the load-bearing comparison surface: coincidental LSH over-admits resolve
;; :skip at prefilter and never survive, so the survivor set is the pair set whose
;; verdicts actually matter — order-independent.
(defn- reconcile-capturing-survivors [seed-fn params]
  (with-ctx [ctx]
    (let [oid (create-test-ontology! ctx)
          _ (seed-fn ctx oid)
          survivors (atom #{})
          orig dedup/prefilter-verdict
          result (with-redefs [dedup/prefilter-verdict
                               (fn [{:keys [a b] :as m}]
                                 (let [v (orig m)]
                                   (when (nil? v)
                                     (swap! survivors conj #{(:uri a) (:uri b)}))
                                   v))]
                   (dt/reconcile-graph! ctx (assoc params :ontology-id oid)))]
      {:survivors @survivors
       :result result
       ;; the verdict-level, pair-ORDER-independent core
       :merges (:merges result)
       :merge-equivalences (set (:merge-equivalences result))
       :ambiguities (set (:ambiguities result))
       :implied-endpoints-minted (:implied-endpoints-minted result)
       :candidate-pairs (:candidate-pairs result)})))

(defn- verdict-core [m]
  (select-keys m [:survivors :merges :merge-equivalences :ambiguities
                  :implied-endpoints-minted]))

;; =============================================================================
;; Cycle 1 — THE invariance gate WITH edge-sourced broader (the discriminator)
;; =============================================================================

;; Two collision pairs — one that MERGES, one the T1 edge-broader disjointness
;; guard KEEPS distinct:
;;   (gamma, eps)   — identical labels, AGREEING descs, NO broader → T6 :merge
;;                    (the positive survivor present in BOTH paths).
;;   (alpha, beta)  — identical labels, AGREEING descs, but each carries an
;;                    EDGE-sourced skos:broader to a DISJOINT class (alpha→cls:x,
;;                    beta→cls:y; cls:x owl:disjointWith cls:y) → T1 KEEPS them
;;                    distinct at the PREFILTER, so the pair NEVER survives —
;;                    IFF `:broader` is read from the projection (edge-sourced),
;;                    which the blocking index's light concepts MISS.
;; The source adds beta + eps → the delta. Pre-existing concepts (alpha, gamma,
;; cls:x, cls:y) all carry mutually-dissimilar labels, so every SURVIVOR touches
;; the delta and the delta/whole survivor sets are equal.
(defn- seed-edge-broader-disjoint! [ctx oid]
  ;; broader classes (mutually dissimilar labels)
  (mint! ctx oid {:uri "cls:x" :label "quarterly earnings report"
                  :description "a category"})
  (mint! ctx oid {:uri "cls:y" :label "supply chain logistics"
                  :description "a category"})
  (assert-disjoint! ctx oid ["cls:x" "cls:y"])
  ;; the DISJOINT collision pair — broader arrives via EDGES (not the concept
  ;; event), so the projection folds it into :broader but the index does not.
  (mint! ctx oid {:uri "entity:alpha" :label "deductive reasoning"
                  :description "a reasoning skill" :broader []})
  (mint! ctx oid {:uri "entity:beta" :label "deductive reasoning"
                  :description "a reasoning skill" :broader []})
  (rel! ctx oid {:s "entity:alpha" :p "skos:broader" :t "cls:x"})
  (rel! ctx oid {:s "entity:beta" :p "skos:broader" :t "cls:y"})
  ;; the MERGING collision pair — no broader, identical labels + agreeing descs.
  (mint! ctx oid {:uri "entity:gamma" :label "financial statement analysis"
                  :description "reviewing statements"})
  (mint! ctx oid {:uri "entity:eps" :label "financial statement analysis"
                  :description "reviewing statements"}))

(deftest invariance-gate-with-edge-sourced-broader
  (testing "the DELTA path produces IDENTICAL SURVIVOR pairs + verdicts to the
            whole-graph path, INCLUDING the T1 disjointness guard over an
            EDGE-sourced broader — proving the light concepts are HYDRATED from
            the projection (which folds broader edges), NOT read from the blocking
            index's :by-uri (which misses them)."
    (let [delta (reconcile-capturing-survivors
                 seed-edge-broader-disjoint!
                 {:delta-uris #{"entity:beta" "entity:eps"}})
          whole (reconcile-capturing-survivors
                 seed-edge-broader-disjoint! {})]

      (testing "the edge-sourced broader IS in the projection but NOT the index
                (the precondition that makes hydration load-bearing)"
        (with-ctx [ctx]
          (let [oid (create-test-ontology! ctx)]
            (seed-edge-broader-disjoint! ctx oid)
            (is (= #{"cls:x"} (:broader (rm/get-concept-by-uri
                                         ctx "entity:alpha" {:ontology-id oid})))
                "projection folds the skos:broader EDGE into :broader")
            (is (not (contains?
                      (get-in (rmp/project ctx :ontology/blocking-index)
                              [oid :by-uri "entity:alpha"])
                      :broader))
                "the blocking index's light concept MISSES the edge-sourced broader"))))

      (testing "INVARIANCE — delta verdict-core EQUALS whole-graph verdict-core"
        (is (= (verdict-core whole) (verdict-core delta))))

      (testing "the MERGING pair (gamma,eps) survives + merges on BOTH paths"
        (is (contains? (:survivors whole) #{"entity:gamma" "entity:eps"})
            "whole: (gamma,eps) is a survivor")
        (is (contains? (:survivors delta) #{"entity:gamma" "entity:eps"})
            "delta: (gamma,eps) is the SAME survivor")
        (is (= 1 (:merges delta)) "delta: exactly the gamma/eps merge")
        (is (= 1 (:merges whole)) "whole: exactly the gamma/eps merge"))

      (testing "the DISJOINT edge-broader pair (alpha,beta) NEVER survives (T1) —
                the discriminator: index-light hydration would let it survive+merge"
        (is (not (contains? (:survivors delta) #{"entity:alpha" "entity:beta"}))
            "delta: (alpha,beta) killed at prefilter by T1 (edge-broader disjoint)")
        (is (not (contains? (:survivors whole) #{"entity:alpha" "entity:beta"}))
            "whole: (alpha,beta) killed at prefilter by T1")
        (is (not (some #(= #{"entity:alpha" "entity:beta"}
                           (set [(:source-uri %) (:target-uri %)]))
                       (:merge-equivalences delta)))
            "delta: NO merge equivalence between the disjoint-broader pair"))

      (testing "non-vacuous: candidate pairs were actually generated"
        (is (pos? (:candidate-pairs delta)))
        (is (pos? (:candidate-pairs whole)))))))

;; =============================================================================
;; Cycle 2 — O(change): the whole-graph re-block is GONE on the delta path
;; =============================================================================

(deftest delta-path-never-re-blocks-whole-graph
  (testing "on the delta path `dedup/lsh-candidate-pairs` (the whole-graph
            re-block) is called ZERO times — only the index + point-lookup
            hydration run (the keystone O(change) win)"
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            _ (seed-edge-broader-disjoint! ctx oid)
            calls (atom 0)]
        (with-redefs [dedup/lsh-candidate-pairs
                      (fn [& _] (swap! calls inc) [])]
          (dt/reconcile-graph! ctx {:ontology-id oid
                                    :delta-uris #{"entity:beta" "entity:eps"}}))
        (is (= 0 @calls)
            "lsh-candidate-pairs NOT called on the delta path (no whole-graph re-block)")))))

;; =============================================================================
;; Cycle 3 — V18 coverage: an implied endpoint minted in the pass participates
;; =============================================================================

;; src:node references x:logistics via an edge but x:logistics is NOT minted, so
;; reconcile-graph!'s V18 pass auto-mints it (label "Implied: logistics"). A
;; pre-existing peer:logistics carries the IDENTICAL label, so once the implied
;; concept exists it forms a candidate pair with the peer. x:logistics is NOT in
;; the caller's :delta-uris — only reconcile-graph!'s own V18-mint union puts it
;; in the effective delta so its neighborhood is judged.
(defn- seed-v18-implied-collision! [ctx oid]
  (mint! ctx oid {:uri "src:node" :label "governance policy framework"
                  :description "the new source concept"})
  (mint! ctx oid {:uri "peer:logistics" :label "Implied: logistics"
                  :description "a pre-existing peer of the implied endpoint"})
  ;; dangling edge → V18 auto-mints x:logistics (id-segment "logistics").
  (rel! ctx oid {:s "src:node" :p "skos:related" :t "x:logistics"}))

(deftest v18-implied-endpoint-participates-in-delta-dedup
  (testing "a V18-implied endpoint minted DURING reconcile-graph! is unioned into
            the effective delta so its bucket neighborhood is judged — same as the
            whole-graph path. Omitting V18 mints from the delta → the implied
            concept's collision with the pre-existing peer would be MISSED → the
            delta survivor set would diverge from whole-graph → RED."
    (let [delta (reconcile-capturing-survivors
                 seed-v18-implied-collision!
                 ;; the caller's delta is ONLY the genuinely-new src concept — NOT
                 ;; the not-yet-minted x:logistics (reconcile-graph!'s V18 mints it).
                 {:delta-uris #{"src:node"}})
          whole (reconcile-capturing-survivors
                 seed-v18-implied-collision! {})]

      (testing "V18 fired (the implied endpoint was auto-minted) on both paths"
        (is (pos? (:implied-endpoints-minted delta)))
        (is (pos? (:implied-endpoints-minted whole))))

      (testing "the implied concept's collision with the peer is a SURVIVOR on
                the delta path — proving the V18 mint reached the delta set"
        (is (contains? (:survivors whole) #{"x:logistics" "peer:logistics"})
            "whole-graph: the implied↔peer pair survives to the cascade")
        (is (contains? (:survivors delta) #{"x:logistics" "peer:logistics"})
            "delta: the SAME implied↔peer pair survives (V18 mint in the delta)"))

      (testing "INVARIANCE — delta verdict-core EQUALS whole-graph verdict-core"
        (is (= (verdict-core whole) (verdict-core delta)))))))

;; =============================================================================
;; Cycle 4 — standalone fallback: no :delta-uris → the whole-graph re-block runs
;; =============================================================================

(deftest standalone-without-delta-uris-uses-whole-graph-reblock
  (testing "reconcile-graph! WITHOUT :delta-uris keeps the whole-graph re-block
            (`dedup/lsh-candidate-pairs` IS called) — the greenfield/standalone
            contract is backward-compatible"
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            _ (seed-edge-broader-disjoint! ctx oid)
            calls (atom 0)
            orig dedup/lsh-candidate-pairs]
        (with-redefs [dedup/lsh-candidate-pairs
                      (fn [& args] (swap! calls inc) (apply orig args))]
          (dt/reconcile-graph! ctx {:ontology-id oid}))
        (is (pos? @calls)
            "lsh-candidate-pairs IS called on the standalone (no-delta) path")))))
