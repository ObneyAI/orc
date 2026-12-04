(ns ai.obney.orc.ontology.ev9a-structural-superset-inspection-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.core.central-evolver :as central-evolver]
            [ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test]
            [ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- fixture-fn [fixture-ns sym]
  (ns-resolve fixture-ns sym))

(deftest durable-attributed-inputs-reach-the-producer-catalog-policy
  (testing "the public evaluation boundary derives its structural superset from durable run-owned contributions"
    (h/with-async-test-context [ctx]
      (let [run-id (random-uuid)
            ev8-case
            ((fixture-fn
              'ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test
              'reconcile-storage-parity-case!)
             ctx run-id)
            contributions
            (ontology/get-accepted-draft-contributions ctx run-id)
            fixture
            ((fixture-fn
              'ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test
              'publish-fixture!)
             ctx)
            behaviors
            ((fixture-fn
              'ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test
              'publish-producer-behaviors!)
             ctx)
            root-trace-id (get-in ev8-case [:result :trace-id])
            derive-child (orc/execute ctx (:derive-id fixture) {}
                                      :parent-tick-id root-trace-id)
            _ (ontology/reconcile-derived-competency-questions!
               ctx {:command/id (random-uuid)
                    :run-id run-id
                    :execution-trace-id (:trace-id derive-child)})
            question (first (ontology/get-evolution-competency-questions ctx run-id))
            ontology-id (:ontology-id (ontology/get-evolver-run ctx run-id))
            passes
            (mapv
             (fn [pass]
               (let [revision
                     (ontology/get-current-model-spec
                      ctx ontology-id
                      (central-evolver/model-spec-source-id (:source pass)))]
                 (assoc pass :governing-revision-id (:event-id revision))))
             (ontology/get-source-passes ctx run-id))
            valid-result
            ((fixture-fn
              'ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test
              'valid-capability-result)
             passes behaviors)
            observed-input (atom nil)
            evaluation-child
            (orc/execute ctx (:evaluation-id fixture)
                         {:question-text (:question question)}
                         :parent-tick-id root-trace-id)
            result
            (ontology/reconcile-competency-question-evaluation!
             (assoc ctx :ontology/competency-question-producer-catalog-fn
                    (fn [input]
                      (reset! observed-input input)
                      valid-result))
             {:command/id (random-uuid)
              :run-id run-id
              :question-id (:question-id question)
              :execution-trace-id (:trace-id evaluation-child)})]
        (is (seq contributions)
            "the setup must contain real accepted contribution facts")
        (is (= contributions (:accepted-draft-contributions @observed-input))
            (str "the catalog policy must receive the durable projected inputs; result="
                 (pr-str result)))))))
