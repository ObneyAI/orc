(ns ai.obney.orc.ontology.ev9a-evaluation-input-frontier-field-regression-test
  "EV-9A propagation for entity-fields.CompetencyQuestionEvaluation."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest evaluation-projects-its-required-input-frontier-field
  (testing "the public Evaluation exposes its exact frozen input_frontier"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-input-frontier-field"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A Evaluation input frontier" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [result (ownership/settle-and-evaluate!
                        ctx fixture ontology-id seed scenario)
                question
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) (get-in scenario [:question :question-id]))
                evaluation (first (:evaluations question))
                catalog (:producer-catalog evaluation)
                frontier (:producer-input-frontier result)]
            (is (nil? (::anom/category result)) (pr-str result))
            (is (uuid? (:evaluation-id evaluation)))
            (is (= frontier (:producer-input-frontier evaluation))
                "the existing compatibility name proves the frozen frontier landed")
            (is (= frontier (:input-frontier catalog))
                "the catalog already exposes the Allium field name")
            (is (= [frontier frontier]
                   [(:input-frontier evaluation) (:input-frontier catalog)])
                "CompetencyQuestionEvaluation must expose its required input_frontier field"))
          (finally
            (ownership/release-run! scenario)))))))
