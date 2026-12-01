(ns ai.obney.orc.ontology.core-test
  "Unit tests for ontology component.

   Tests the four main capabilities:
   1. Static ontology access
   2. Read model projections (concepts)
   3. TTL/SKOS serialization
   4. Evaluation classification"
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.commands :as commands]
            [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.ontology.interface :as graph]
            [ai.obney.orc.ontology.graph-test-support :as g]
            [ai.obney.orc.ontology.test-helpers :as h]
            [ai.obney.orc.ontology.interface.schemas]))

;; =============================================================================
;; Static Ontology Tests
;; =============================================================================

(deftest test-static-ontology-structure
  (testing "Failure ontology has expected root concepts"
    (let [failure-concepts (logic/get-concepts-by-scope :failure)]
      (is (some #(= "failure:Root" (:uri %)) failure-concepts))
      (is (some #(= "failure:Grounding" (:uri %)) failure-concepts))
      (is (some #(= "failure:InstructionFollowing" (:uri %)) failure-concepts))
      (is (some #(= "failure:Reasoning" (:uri %)) failure-concepts))
      (is (some #(= "failure:Completeness" (:uri %)) failure-concepts))))

  (testing "Success ontology has expected pattern categories"
    (let [success-concepts (logic/get-concepts-by-scope :success)]
      (is (some #(= "success:Root" (:uri %)) success-concepts))
      (is (some #(= "success:StructuralPattern" (:uri %)) success-concepts))
      (is (some #(= "success:InstructionPattern" (:uri %)) success-concepts))
      (is (some #(= "success:DataFlowPattern" (:uri %)) success-concepts))))

  (testing "Problem ontology has expected categories"
    (let [problem-concepts (logic/get-concepts-by-scope :problem)]
      (is (some #(= "problem:Root" (:uri %)) problem-concepts))
      (is (some #(= "problem:InformationRetrieval" (:uri %)) problem-concepts))
      (is (some #(= "problem:ContentGeneration" (:uri %)) problem-concepts))
      (is (some #(= "problem:Analysis" (:uri %)) problem-concepts)))))

(deftest test-static-concept-lookup
  (testing "Can find concept by URI"
    (let [hallucination (logic/static-ontology-get-concept-by-uri "failure:Hallucination")]
      (is (= "Hallucination" (:label hallucination)))
      (is (= :failure (:scope hallucination)))
      (is (some #(= "failure:Grounding" %) (:broader hallucination))))))

(deftest test-dimension-to-failure-mapping
  (testing "Maps evaluation dimensions to failure URIs"
    (is (= "failure:Grounding" (logic/get-failure-concept-for-dimension "Grounding")))
    (is (= "failure:InstructionFollowing" (logic/get-failure-concept-for-dimension "Instruction Following")))
    (is (= "failure:Reasoning" (logic/get-failure-concept-for-dimension "Reasoning")))
    (is (= "failure:Completeness" (logic/get-failure-concept-for-dimension "Completeness")))
    (is (nil? (logic/get-failure-concept-for-dimension "Unknown")))))

;; =============================================================================
;; Read Model Projection Tests
;; =============================================================================

(deftest test-concepts-projection
  (g/with-context [ctx]
    (let [oid (g/ontology! ctx "Projection")]
      (g/concept! ctx oid "test:Concept1" "Test Concept"
                  {:indicators ["test" "example"]})
      (let [concept (graph/get-concept-by-uri ctx oid "test:Concept1")]
        (is (some? concept))
        (is (= "Test Concept" (:label concept)))
        (is (= ["test" "example"] (:indicators concept))))
      (g/concept! ctx oid "test:Parent" "Parent")
      (g/concept! ctx oid "test:Child" "Child")
      (g/successful! (graph/create-relationship! ctx
                      {:source-ontology-id oid :target-ontology-id oid
                       :source-uri "test:Child" :target-uri "test:Parent"
                       :predicate "skos:broader"}))
      (is (contains? (:broader (graph/get-concept-by-uri ctx oid "test:Child")) "test:Parent"))
      (is (contains? (:narrower (graph/get-concept-by-uri ctx oid "test:Parent")) "test:Child")))))

;; =============================================================================
;; Serialization Tests
;; =============================================================================

(deftest test-interface-static-access
  (testing "Interface provides access to static concepts"
    (let [all-concepts (ontology/get-static-concepts)
          failure-concepts (ontology/get-static-concepts {:scope :failure})]
      (is (> (count all-concepts) 0))
      (is (> (count failure-concepts) 0))
      (is (< (count failure-concepts) (count all-concepts)))))

  (testing "Interface provides dimension mapping"
    (is (= "failure:Grounding" (ontology/get-failure-concept-for-dimension "Grounding")))))

;; =============================================================================
;; Classification Tests
;; =============================================================================

