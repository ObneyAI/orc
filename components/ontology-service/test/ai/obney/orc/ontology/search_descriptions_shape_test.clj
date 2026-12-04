(ns ai.obney.orc.ontology.search-descriptions-shape-test
  "The shape `search-descriptions` returns: granularity filtering (single and set), the
   `:document-metadata` each result carries, and the empty cold result when the context defines
   no description index."
  (:require [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.test-helpers :as th]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.grain.event-store-v3.interface.schemas]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

;; =============================================================================
;; Test context helpers
;; =============================================================================

(defn- create-context
  ([] (create-context true))
  ([start-processors?]
   (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
         event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
         cache-dir (str "/tmp/c2b1-test-" (random-uuid))
         cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
         tenant-id (random-uuid)
         base-ctx {:event-store event-store
                   :cache cache
                   :tenant-id tenant-id
                   :event-pubsub ps
                   :command-registry (cp/global-command-registry)
                   :query-registry (qp/global-query-registry)
                   ::cache-dir cache-dir}
         processors (if start-processors?
                      (reduce-kv
                        (fn [acc proc-name {:keys [handler-fn topics]}]
                          (assoc acc proc-name
                                 (tp/start {:event-pubsub ps :topics topics
                                            :handler-fn handler-fn :context base-ctx})))
                        {} @tp/processor-registry*)
                      {})]
     (assoc base-ctx :processors processors))))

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

(deftest search-descriptions-filters-by-granularity
  (testing "When :granularity is supplied, only results with that granularity in :document-metadata are returned"
    (with-test-ctx [ctx]
      (let [mixed-results [{:content "node-type doc"
                            :score 0.9 :rank 1
                            :document-id "node-type::validate"
                            :document-metadata {:granularity :node-type
                                                :target-id :validate
                                                :confidence 0.8
                                                :last-update "2026-05-26T10:00:00Z"}}
                           {:content "tree doc 1"
                            :score 0.85 :rank 2
                            :document-id "tree-fingerprint::abc"
                            :document-metadata {:granularity :tree-fingerprint
                                                :target-id "abc"
                                                :confidence 0.75
                                                :last-update "2026-05-26T10:00:00Z"}}
                           {:content "node-instance doc"
                            :score 0.7 :rank 3
                            :document-id "node-instance::xyz"
                            :document-metadata {:granularity :node-instance
                                                :target-id ["sheet-1" "node-1"]
                                                :confidence 0.6
                                                :last-update "2026-05-26T10:00:00Z"}}
                           {:content "tree doc 2"
                            :score 0.65 :rank 4
                            :document-id "tree-fingerprint::def"
                            :document-metadata {:granularity :tree-fingerprint
                                                :target-id "def"
                                                :confidence 0.5
                                                :last-update "2026-05-26T10:00:00Z"}}]]
        (with-redefs [queries/recall-descriptions (fn [_ctx opts] (mapv logic/normalize-search-result (th/narrow mixed-results opts)))]
          (let [tree-only (ontology/search-descriptions ctx
                            {:query "tree pattern"
                             :granularity :tree-fingerprint
                             :k 10})]
            (is (= 2 (count tree-only))
                "Only the 2 tree-fingerprint results survive the filter")
            (is (every? #(= :tree-fingerprint (-> % :document-metadata :granularity))
                        tree-only)
                "Every returned result has :granularity = :tree-fingerprint"))
          (let [node-type-only (ontology/search-descriptions ctx
                                 {:query "node pattern"
                                  :granularity :node-type
                                  :k 10})]
            (is (= 1 (count node-type-only))
                "Only the 1 node-type result survives the filter"))
          (let [all (ontology/search-descriptions ctx
                      {:query "anything"
                       :granularity :all
                       :k 10})]
            (is (= 4 (count all))
                ":all returns every result without filtering")))))))


(deftest search-descriptions-accepts-granularity-set
  (testing "When :granularity is a SET, results whose granularity is in the set survive; others are filtered out"
    (with-test-ctx [ctx]
      (let [tree-class-id (random-uuid)
            mixed-results [{:content "node-type doc"
                            :score 0.95 :rank 1
                            :document-id "node-type::validate"
                            :document-metadata {:granularity :node-type
                                                :target-id :validate
                                                :confidence 0.8
                                                :last-update "2026-06-01T10:00:00Z"}}
                           {:content "tree-fingerprint doc"
                            :score 0.9 :rank 2
                            :document-id "tree-fingerprint::abc"
                            :document-metadata {:granularity :tree-fingerprint
                                                :target-id "abc"
                                                :confidence 0.75
                                                :last-update "2026-06-01T10:00:00Z"}}
                           {:content "tree-class doc (the previously-unreachable one)"
                            :score 0.85 :rank 3
                            :document-id (str "tree-class::" tree-class-id)
                            :document-metadata {:granularity :tree-class
                                                :target-id tree-class-id
                                                :confidence 0.7
                                                :last-update "2026-06-01T10:00:00Z"}}
                           {:content "node-instance doc"
                            :score 0.6 :rank 4
                            :document-id "node-instance::xyz"
                            :document-metadata {:granularity :node-instance
                                                :target-id ["sheet-1" "node-1"]
                                                :confidence 0.5
                                                :last-update "2026-06-01T10:00:00Z"}}]]
        (with-redefs [queries/recall-descriptions (fn [_ctx opts] (mapv logic/normalize-search-result (th/narrow mixed-results opts)))]
          (let [two-axis (ontology/search-descriptions ctx
                           {:query "wire a dependency"
                            :granularity #{:tree-fingerprint :tree-class}
                            :k 10})
                grans (set (map #(-> % :document-metadata :granularity) two-axis))
                target-ids (set (map #(-> % :document-metadata :target-id) two-axis))]
            (is (= 2 (count two-axis))
                "Both the :tree-fingerprint AND :tree-class docs survive the set filter")
            (is (= #{:tree-fingerprint :tree-class} grans)
                "Only the two requested axes are present (no node-type/node-instance noise)")
            (is (contains? target-ids tree-class-id)
                "The :tree-class doc — indexed-but-unreachable under single-axis filtering — is now RETRIEVABLE")
            (is (not (contains? grans :node-type))
                ":node-type noise is excluded")
            (is (not (contains? grans :node-instance))
                ":node-instance noise is excluded"))
          (let [tf-only (ontology/search-descriptions ctx
                          {:query "tree pattern"
                           :granularity :tree-fingerprint
                           :k 10})]
            (is (= 1 (count tf-only))
                "Single-keyword :tree-fingerprint still returns only the tree-fingerprint doc (no regression)")
            (is (= :tree-fingerprint (-> (first tf-only) :document-metadata :granularity))
                "And it is the tree-fingerprint doc")))))))


(deftest search-descriptions-returns-results-with-metadata
  (testing "When an index exists, search-descriptions returns ColBERT hits each carrying :document-metadata with :granularity, :target-id, :confidence, :last-update"
    (with-test-ctx [ctx]
      (let [fake-results [{:content "validation loop pattern summary"
                           :score 0.92
                           :rank 1
                           :document-id "node-type::validate"
                           :document-metadata {:granularity :node-type
                                               :target-id :validate
                                               :confidence 0.85
                                               :last-update "2026-05-26T10:00:00Z"}}
                          {:content "chunked extraction tree summary"
                           :score 0.78
                           :rank 2
                           :document-id "tree-fingerprint::chunked-extraction"
                           :document-metadata {:granularity :tree-fingerprint
                                               :target-id "chunked-extraction"
                                               :confidence 0.7
                                               :last-update "2026-05-26T11:00:00Z"}}]]
        (with-redefs [queries/recall-descriptions (fn [_ctx _opts] (mapv logic/normalize-search-result fake-results))]
          (let [results (ontology/search-descriptions ctx
                          {:query "validation loop" :k 5})]
            (is (= 2 (count results))
                "Returns the 2 stubbed ColBERT hits")
            (let [first-result (first results)]
              (is (string? (:content first-result))
                  "Each result carries :content")
              (is (number? (:score first-result))
                  "Each result carries :score")
              (let [md (:document-metadata first-result)]
                (is (= :node-type (:granularity md))
                    ":document-metadata.:granularity is set")
                (is (= :validate (:target-id md))
                    ":document-metadata.:target-id is set")
                (is (number? (:confidence md))
                    ":document-metadata.:confidence is a number")
                (is (string? (:last-update md))
                    ":document-metadata.:last-update is a string")))))))))


(deftest search-descriptions-empty-on-cold-search
  (testing "Search with no ontology-descriptions index yet returns [] and never spawns a synchronous rebuild"
    (with-test-ctx [ctx]
      (let [results (ontology/search-descriptions ctx {:query "validation loop pattern"})]
        (is (vector? results)
            "Returns a vector (not nil)")
        (is (empty? results)
            "Empty vector when no index has been built")))))
