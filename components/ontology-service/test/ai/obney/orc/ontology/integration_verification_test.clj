(ns ai.obney.orc.ontology.integration-verification-test
  "Integration verification tests for ontology-id scoping in projections."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.read-models]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.ontology.interface :as graph]
            [ai.obney.orc.ontology.graph-test-support :as g]))

(def ontology-a #uuid "aaaa0000-0000-0000-0000-000000000001")
(def ontology-b #uuid "bbbb0000-0000-0000-0000-000000000002")

(deftest concepts-projection-stores-ontology-id
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "People") b (g/ontology! ctx "Organizations")]
      (g/concept! ctx a "person:alice" "Alice" {:scope :person})
      (g/concept! ctx b "org:acme" "Acme Corp" {:scope :organization})
      (is (= a (:ontology-id (graph/get-concept-by-uri ctx a "person:alice"))))
      (is (= b (:ontology-id (graph/get-concept-by-uri ctx b "org:acme")))))))

(deftest get-concepts-filtering-logic-correct
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "People") b (g/ontology! ctx "Organizations")]
      (g/concept! ctx a "person:alice" "Alice" {:scope :person})
      (g/concept! ctx a "person:bob" "Bob" {:scope :person})
      (g/concept! ctx b "org:acme" "Acme Corp" {:scope :organization})
      (is (= 2 (count (logic/get-concepts ctx {:ontology-id a}))))
      (is (= 1 (count (logic/get-concepts ctx {:ontology-id b}))))
      (is (= 3 (count (logic/get-concepts ctx {:ontology-ids [a b]}))))
      (is (= 2 (count (logic/get-concepts ctx {:ontology-id a :scope :person}))))
      (is (= 3 (count (logic/get-concepts ctx)))))))

(deftest concept-embeddings-preserve-ontology-id
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "Embeddings")]
      (g/concept! ctx a "person:alice" "Alice"
                  {:embedding [0.1 0.2 0.3] :embedding-model "fixture-model"})
      (let [embedding (graph/get-concept-by-uri ctx a "person:alice")]
        (is (some? (:embedding embedding)))
        (is (= a (:ontology-id embedding)))))))

(deftest feature-completeness-summary
  (testing "Graph access is a consumer of the standalone public API"
    (g/with-context [ctx]
      (let [oid (g/ontology! ctx "Boundary")]
        (g/concept! ctx oid "urn:scoped" "Scoped")
        (is (= "Scoped" (:label (first (logic/get-concepts ctx {:ontology-id oid})))))))))
