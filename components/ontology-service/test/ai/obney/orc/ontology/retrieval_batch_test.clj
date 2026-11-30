(ns ai.obney.orc.ontology.retrieval-batch-test
  "TDD for retrieval/hybrid-search-batch: the batched hybrid search that powers
   whole-transcript semantic detection.

   Here we prove the DETERMINISTIC contract: the batch returns one result-map per
   query, correctly ALIGNED, and its per-query fusion is substance-identical to the
   single-query hybrid-search. The in-JVM collaborator (the embedding concept
   search) is stubbed with canned per-query results so a mis-alignment would
   surface as a mismatch."
  (:require [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.logic :as logic]
            [clojure.test :refer [deftest testing is]]))

(def embedding-by-query
  {"q1" [{:uri "c:alpha" :similarity 0.9} {:uri "c:beta" :similarity 0.7}]
   "q2" [{:uri "c:gamma" :similarity 0.8} {:uri "c:delta" :similarity 0.6}]})

(defn- with-stubbed-signals [f]
  (with-redefs [logic/retrieval-semantic-search-concepts
                (fn [_ctx query-text & _] (get embedding-by-query query-text))]
    (f)))

(deftest batch-returns-one-aligned-result-map-per-query
  (testing "hybrid-search-batch returns a vector aligned to :query-texts"
    (with-stubbed-signals
      (fn []
        (let [out (logic/hybrid-search-batch
                   {} {:query-texts ["q1" "q2"]
                       :signals #{:embedding}})]
          (is (= 2 (count out)) "one result-map per query")
          (is (every? #(contains? % :results) out) "each is a hybrid-search result-map"))))))

(deftest batch-per-query-is-substance-identical-to-single-hybrid-search
  (testing "each batched per-query result equals the single-query hybrid-search — same fusion, correctly aligned"
    (with-stubbed-signals
      (fn []
        (let [opts {:signals #{:embedding}}
              single-q1 (logic/hybrid-search {} (assoc opts :query-text "q1"))
              single-q2 (logic/hybrid-search {} (assoc opts :query-text "q2"))
              batch (logic/hybrid-search-batch {} (assoc opts :query-texts ["q1" "q2"]))]
          (is (seq (:results single-q1)) "the stubbed signal produced results")
          (is (= (:results single-q1) (:results (nth batch 0)))
              "q1 batched fusion == q1 single fusion")
          (is (= (:results single-q2) (:results (nth batch 1)))
              "q2 batched fusion == q2 single fusion")
          (is (not= (:results (nth batch 0)) (:results (nth batch 1)))
              "the two queries produce distinct results (no cross-wiring)"))))))
