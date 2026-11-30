(ns ai.obney.orc.ontology.ontology-id-scoping-test
  "Ontology scoping through the standalone public graph boundary."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.read-models]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.ontology.interface :as graph]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.graph-test-support :as g]))

(deftest concepts-preserve-qualified-identity
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "A") b (g/ontology! ctx "B")]
      (g/concept! ctx a "person:alice" "Alice")
      (g/concept! ctx b "person:alice" "Different Alice")
      (is (= "Alice" (:label (graph/get-concept-by-uri ctx a "person:alice"))))
      (is (= "Different Alice" (:label (graph/get-concept-by-uri ctx b "person:alice"))))
      (is (= a (:ontology-id (graph/get-concept-by-uri ctx a "person:alice"))))
      (is (= b (:ontology-id (graph/get-concept-by-uri ctx b "person:alice"))))
      (is (= 2 (count (graph/get-concepts ctx)))))))

(deftest ontology-filters-and-scope-compose
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "A") b (g/ontology! ctx "B") c (g/ontology! ctx "C")]
      (g/concept! ctx a "person:alice" "Alice" {:scope :person})
      (g/concept! ctx a "failure:timeout" "Timeout" {:scope :failure})
      (g/concept! ctx b "failure:crash" "Crash" {:scope :failure})
      (g/concept! ctx c "product:widget" "Widget" {:scope :product})
      (is (= #{"Alice" "Timeout"} (set (map :label (logic/get-concepts ctx {:ontology-id a})))))
      (is (= #{"Crash"} (set (map :label (logic/get-concepts ctx {:ontology-id b})))))
      (is (= #{"Alice" "Timeout" "Crash"}
             (set (map :label (logic/get-concepts ctx {:ontology-ids [a b]})))))
      (is (= ["Timeout"] (mapv :label (logic/get-concepts ctx {:ontology-id a :scope :failure}))))
      (is (= 4 (count (logic/get-concepts ctx)))))))

(deftest extracted-contribution-preserves-descriptions-types-and-aliases
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "Extracted")]
      (g/contribution! ctx a
        [{:uri "person:tavidee" :label "Tavidee" :scope :Person
          :description "A person in the organization"}
         {:uri "org:bryc" :label "BRYC" :scope :Organization
          :description "Blue Ridge Youth Collective" :alt-labels ["Blue Ridge Youth Collective"]}])
      (is (= 2 (count (graph/get-concepts ctx {:ontology-id a}))))
      (let [person (graph/get-concept-by-uri ctx a "person:tavidee")
            org (graph/get-concept-by-uri ctx a "org:bryc")]
        (is (= "Tavidee" (:label person)))
        (is (= :Person (:scope person)))
        (is (= "A person in the organization" (:description person)))
        (is (= "BRYC" (:label org)))
        (is (= :Organization (:scope org)))
        (is (= ["Blue Ridge Youth Collective"] (:alt-labels org)))
        (is (= a (:ontology-id person)))))))

(deftest extracted-relationships-create-hierarchy-and-symmetric-views
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "Relationships")]
      (g/contribution! ctx a
        [{:uri "failure:grounding" :label "Grounding" :description "Grounding"}
         {:uri "failure:hallucination" :label "Hallucination" :description "Hallucination"}]
        [{:subject "failure:hallucination" :predicate "skos:broader" :object "failure:grounding"}
         {:subject "failure:hallucination" :predicate "skos:related" :object "failure:grounding"}])
      (let [parent (graph/get-concept-by-uri ctx a "failure:grounding")
            child (graph/get-concept-by-uri ctx a "failure:hallucination")]
        (is (contains? (:broader child) "failure:grounding"))
        (is (contains? (:narrower parent) "failure:hallucination"))
        (is (contains? (:related child) "failure:grounding"))
        (is (contains? (:related parent) "failure:hallucination"))))))

(deftest manual-and-imported-concepts-coexist-across-ontologies
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "Manual") b (g/ontology! ctx "Extracted")]
      (g/concept! ctx a "failure:timeout" "Timeout" {:scope :failure})
      (g/contribution! ctx b [{:uri "person:bob" :label "Bob" :scope :Person :description "Bob"}])
      (is (= 2 (count (graph/get-concepts ctx))))
      (is (= a (:ontology-id (graph/get-concept-by-uri ctx a "failure:timeout"))))
      (is (= b (:ontology-id (graph/get-concept-by-uri ctx b "person:bob"))))
      (is (= ["Bob"] (mapv :label (graph/get-concepts ctx {:ontology-id b})))))))

(deftest public-queries-preserve-graph-identity
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "A") b (g/ontology! ctx "B")
          query (fn [op params]
                  (qp/process-query (assoc ctx :query (assoc params :query/name op
                                      :query/id (random-uuid) :query/timestamp (time/now)))))]
      (g/concept! ctx a "urn:parent" "Parent")
      (g/concept! ctx a "urn:shared" "Alpha" {:broader ["urn:parent"]})
      (g/concept! ctx b "urn:shared" "Beta")
      (let [rows (:query/result (query :ontology/get-concepts {:ontology-id a :include-narrower? true}))]
        (is (= #{"Alpha" "Parent"} (set (map :label rows))))
        (is (= #{"urn:shared"} (:narrower-concepts (first (filter #(= "Parent" (:label %)) rows))))))
      (is (= :cognitect.anomalies/not-found
             (:cognitect.anomalies/category (query :ontology/get-concept {:ontology-id b :uri "failure:Hallucination"}))))
      (doseq [oid [a b]]
        (g/concept! ctx oid "failure:Hallucination" "Stored definition"))
      (is (= :cognitect.anomalies/not-found
             (:cognitect.anomalies/category (query :ontology/get-concept {:uri "failure:Hallucination"})))))))
