(ns ai.obney.orc.ontology.family-leaf-on-domain-axis-test
  "CV-E (`DomainFamilyIsALeafOnTheDomainAxis`, revised C5') — a domain family
   is never a shape-ranking candidate.

   Companion to reranker_test.clj's generic `:exclude-classes` mechanism tests: this
   file proves classify-task's OWN wiring of that mechanism end to end —
   through the REAL `search-descriptions` (queries/recall-descriptions + reranker/rerank!
   stubbed, everything in between real) — so a family present in the
   underlying ColBERT index never becomes top-1 or a ranked candidate, and
   the over-fetch classify-task relies on actually gets an in-domain seed
   past a crowd of families to the reranker (the RS-7 post-fix arm's pass 1
   failure this bundle fixes: 5 ranked candidates were all other groups'
   families, the seed never shown to the reranker)."
  (:require [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.test-helpers :as th]
            [ai.obney.orc.ontology.core.commands :as commands]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.schemas]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))


(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/family-leaf-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        tenant-id (random-uuid)
        base-ctx {:event-store event-store
                  :cache cache
                  :tenant-id tenant-id
                  :event-pubsub ps
                  :llm-provider :openrouter
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        processors (reduce-kv
                     (fn [acc proc-name {:keys [handler-fn topics]}]
                       (assoc acc proc-name
                              (tp/start {:event-pubsub ps :topics topics
                                         :handler-fn handler-fn :context base-ctx})))
                     {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [es (:event-store ctx)] (es/stop es))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-test-ctx [[sym] & body]
  `(let [~sym (create-context)]
     (try ~@body (finally (stop-context ~sym)))))

(defn- tree-class-row [id score]
  {:content (str "tree-class " id) :score score :rank 1
   :document-id (str id)
   :document_metadata {:granularity "tree-class" :target-id (str id)
                       :confidence 0.5 :last-update "2026"}})

(defn- recall-of
  "`recall-descriptions` over `docs`, as the library's search answers it: the documents of
   `family-ids` are domain families, and a request that excludes the class never sees them."
  [docs family-ids]
  (let [family-docs (into #{} (map str) family-ids)]
    (fn [_ctx opts]
      (mapv logic/normalize-search-result
            (th/narrow docs opts (fn [d] (when (contains? family-docs (:document-id d))
                                           learning/learning-domain-family-class)))))))

(defn- accepting-rerank!
  "Reranker stub: every candidate passes at fitness 0.8, in the order it was
   handed (the identity-shaped re-rank most of these tests need)."
  [_ctx opts]
  (mapv (fn [c] {:document-id (:document-id c) :reasoning "ok" :fitness-score 0.8})
        (:candidates opts)))


(deftest family-ranked-first-by-colbert-never-becomes-top-1-or-a-candidate
  (testing "five families outrank the seed on raw ColBERT score; classify-task's
            own exclusion of the family class, made in the library's search, leaves
            every family out of the candidates before the reranker sees them, so the seed alone is ranked and wins"
    (with-test-ctx [ctx]
      (let [seed-id (random-uuid)
            family-ids (vec (repeatedly 5 random-uuid))
            family-set (set family-ids)
            docs (conj (mapv #(tree-class-row % 0.95) family-ids)
                       (tree-class-row seed-id 0.5))]
        (with-redefs [queries/recall-descriptions (recall-of docs family-ids)
                      logic/reranker-rerank! accepting-rerank!
                      queries/get-consolidation-total* (fn [_ _ _] 0)]
          (let [ctx (assoc ctx :domain-family-parent-fn
                           (fn [_ id] (when (contains? family-set id)
                                       {:parent-id (random-uuid) :domain-label "some-family"})))
                r (ontology/classify-task ctx {:task-signature "x" :threshold 0.7 :walk-down? false})]
            (is (not (contains? family-set (:assigned-tree-id r)))
                "top-1 is never a family")
            (is (empty? (filter #(contains? (into #{} (map str) family-ids) (:target-id %))
                                (:ranked-candidates r)))
                "no family appears anywhere in the ranked candidates")
            (is (= seed-id (:assigned-tree-id r))
                "the seed reaches the reranker and wins, despite five families outranking it on raw score")))))))


(deftest in-domain-seed-behind-a-crowd-of-families-reaches-the-reranker
  (testing "40 families outrank the seed on raw ColBERT score, pushing it to
            position 41; the families are excluded at the source, so they take
            no place in the candidates and the seed still reaches the reranker
            and is assigned"
    (with-test-ctx [ctx]
      (let [seed-id (random-uuid)
            family-ids (vec (repeatedly 40 random-uuid))
            family-set (set family-ids)
            docs (conj (mapv #(tree-class-row % 0.95) family-ids)
                       (tree-class-row seed-id 0.5))]
        (with-redefs [queries/recall-descriptions (recall-of docs family-ids)
                      logic/reranker-rerank! accepting-rerank!
                      queries/get-consolidation-total* (fn [_ _ _] 0)]
          (let [ctx (assoc ctx :domain-family-parent-fn
                           (fn [_ id] (when (contains? family-set id)
                                       {:parent-id (random-uuid) :domain-label "some-family"})))
                r (ontology/classify-task ctx {:task-signature "x" :threshold 0.7 :walk-down? false})]
            (is (= seed-id (:assigned-tree-id r))
                "the seed is assigned — it was not lost behind the crowd of families")))))))


(deftest classify-task-makes-no-family-lookup-per-candidate
  (testing "the search excludes the family class at the source, so classify-task asks the
            :domain-family-parent-fn seam nothing about its candidates: a seam that throws
            for one candidate changes nothing, and the candidate competes like any other class"
    (with-test-ctx [ctx]
      (let [first-id (random-uuid)
            second-id (random-uuid)
            docs [(tree-class-row first-id 0.95) (tree-class-row second-id 0.5)]
            lookups (atom 0)]
        (with-redefs [queries/recall-descriptions (recall-of docs [])
                      logic/reranker-rerank! accepting-rerank!
                      queries/get-consolidation-total* (fn [_ _ _] 0)]
          (let [ctx (assoc ctx :domain-family-parent-fn
                           (fn [_ id]
                             (swap! lookups inc)
                             (throw (ex-info "store unavailable" {:id id}))))
                r (ontology/classify-task ctx {:task-signature "x" :threshold 0.7 :walk-down? false})]
            (is (= first-id (:assigned-tree-id r))
                "the top candidate wins; no lookup failure can remove it")
            (is (some #(= (str second-id) (:target-id %)) (:ranked-candidates r))
                "the other candidate is among the ranked candidates")
            (is (zero? @lookups)
                "the seam was never asked about a candidate")))))))


(deftest classify-task-with-no-families-present-is-unaffected
  (testing "when :domain-family-parent-fn never finds a family, classify-task's
            exclusion never excludes anything — the ordinary top-1
            match is unaffected"
    (with-test-ctx [ctx]
      (let [shape-id (random-uuid)
            docs [(tree-class-row shape-id 0.95)]]
        (with-redefs [queries/recall-descriptions (recall-of docs [])
                      logic/reranker-rerank! accepting-rerank!
                      queries/get-consolidation-total* (fn [_ _ _] 0)]
          (let [ctx (assoc ctx :domain-family-parent-fn (fn [_ _] nil))
                r (ontology/classify-task ctx {:task-signature "x" :threshold 0.7 :walk-down? false})]
            (is (= shape-id (:assigned-tree-id r)))
            (is (false? (:was-fresh-mint? r)))))))))
