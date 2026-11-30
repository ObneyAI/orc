(ns ai.obney.orc.ontology.no-colbert-service-test
  "ORC has no ColBERT service of its own: the description search and the domain penalty run on
   the ontology library's ColBERT companion, and hybrid search fuses the graph and embedding
   signals alone, as it did whenever the service was absent. Derived from decision D1 (ColBERT
   is a companion of the library) and the finding that hybrid search's ColBERT signal had no
   production caller (DECISIONS.md, 'Found while planning slice 31')."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.interface :as orc]
            [ai.obney.orc.ontology.graph-test-support :as g]
            [ai.obney.orc.integrations.interface :as integrations]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]))

(deftest no-colbert-service-is-installed
  (is (nil? (io/resource "ai/obney/orc/colbert/interface.clj"))
      "no ORC ColBERT namespace is on the classpath")
  (is (not (contains? @#'integrations/providers :colbert)) "the integrations brick names no :colbert provider")
  (is (nil? (integrations/load-provider! :colbert)) "no :colbert provider exists")
  (is (nil? (integrations/capability :colbert :search-for-rrf))))

(defn- seed!
  "A parent and a child concept: the graph signal reaches the child from the parent, and the
   embedding signal finds the child, the only concept with a vector."
  [ctx]
  (let [oid (g/ontology! ctx "Hybrid")]
    (g/concept! ctx oid "urn:parent" "Parent")
    (g/concept! ctx oid "urn:child" "Child" {:embedding [1.0 0.0] :embedding-model logic/default-model-id
                                             :broader ["urn:parent"]})
    oid))

(deftest hybrid-search-fuses-the-graph-and-embedding-signals-alone
  (g/with-context [ctx]
    (let [oid (seed! ctx)
          opts {:ontology-id oid :query-text "child" :seed-uris ["urn:parent"]}
          asking-for-colbert (assoc opts :signals #{:graph :embedding :colbert}
                                    :colbert-index-id (random-uuid)
                                    :weights {:graph 1.0 :embedding 1.0 :colbert 5.0})]
      (with-redefs [logic/embedding-embed-text (constantly [1.0 0.0])]
        (let [result (orc/hybrid-search ctx opts)]
          (is (= #{:graph :embedding} (:signals-enabled result)) "the default signals are the graph and embedding")
          (is (= [:graph :embedding] (:batches-used result)))
          (is (= #{"urn:parent" "urn:child"} (set (map :uri (:results result)))))
          (is (not (contains? result :colbert-results)))
          (is (not-any? #(contains? % :colbert-rank) (:results result)))
          (is (= (:results result) (:results (orc/hybrid-search ctx asking-for-colbert)))
              "a ColBERT signal, index or weight in the request is ignored, as when the service was absent"))
        (let [[batched] (orc/hybrid-search-batch ctx (assoc asking-for-colbert :query-texts ["child"]))]
          (is (= (:results (orc/hybrid-search ctx opts)) (:results batched)))
          (is (not (contains? batched :colbert-results)))
          (is (not-any? #(contains? % :colbert-rank) (:results batched))))))))
