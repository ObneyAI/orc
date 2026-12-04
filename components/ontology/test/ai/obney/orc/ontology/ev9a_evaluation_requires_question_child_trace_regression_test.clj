(ns ai.obney.orc.ontology.ev9a-evaluation-requires-question-child-trace-regression-test
  "EV-9A propagation for rule-failure.EvaluateCompetencyQuestion.5."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test :as provenance]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-snapshot-regression-test :as snapshot]
            [ai.obney.orc.ontology.ev9a-evaluation-requires-run-owned-question-regression-test :as run-owned]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest evaluation-requires-a-child-trace-of-the-question-owning-run
  (testing "run A cannot reconcile otherwise-valid evidence from run B's evaluation child"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-question-child-trace"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A evaluation Question child trace" :scope :custom}))
            a (ownership/start-run! ctx fixture ontology-id [seed :a])
            b (ownership/start-run! ctx fixture ontology-id [seed :b])]
        (try
          (let [prepared-a
                (snapshot/prepare-settled-evaluation!
                 ctx fixture ontology-id [seed :a] a)
                prepared-b
                (snapshot/prepare-settled-evaluation!
                 ctx fixture ontology-id [seed :b] b)
                run-a (ontology/get-evolver-run ctx (:run-id a))
                question-a (ontology/get-evolution-competency-question
                            ctx (:run-id a) (get-in a [:question :question-id]))
                trace-a (orc/get-tick ctx (:evaluation-trace prepared-a))
                trace-b (orc/get-tick ctx (:evaluation-trace prepared-b))
                blackboard-b
                (orc/get-tick-blackboard ctx (:evaluation-trace prepared-b))
                before (run-owned/public-state ctx [a b])
                policy-calls (atom 0)
                result
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx :ontology/competency-question-producer-catalog-fn
                        (fn [input]
                          (swap! policy-calls inc)
                          (provenance/canonical-catalog input)))
                 {:command/id (ownership/stable-uuid [seed :foreign-child])
                  :run-id (:run-id a)
                  :question-id (:question-id question-a)
                  :execution-trace-id (:evaluation-trace prepared-b)})
                after (run-owned/public-state ctx [a b])]
            (run-owned/assert-canonical-profile! ctx a)
            (run-owned/assert-canonical-profile! ctx b)
            (run-owned/assert-terminal-success-evidence!
             ctx ontology-id a prepared-a)
            (run-owned/assert-terminal-success-evidence!
             ctx ontology-id b prepared-b)
            (is (= [:running (:run-id a) true]
                   [(:lifecycle run-a) (:run question-a)
                    (not= false (:answerable-by-landed-graph question-a))])
                "run A and its open run-owned Question satisfy the earlier guards")
            (is (= [[:completed :success (:execution-trace-id (:run a))]
                    [:completed :success (:execution-trace-id (:run b))]]
                   [(mapv trace-a [:status :root-status :parent-tick-id])
                    (mapv trace-b [:status :root-status :parent-tick-id])])
                "both evaluation traces are terminal successes under their own run roots")
            (is (not= (:execution-trace-id (:run a))
                      (:parent-tick-id trace-b))
                "run B's evaluation child is not descended from run A's root")
            (is (= [ontology-id
                    [{:cq-index 0
                      :cq-text (:question question-a)
                      :verdict :fail
                      :gaps [p5/evidence-gap]}]]
                   [(get-in blackboard-b [:ontology-id :value])
                    (get-in blackboard-b [:cq-verdict :value])])
                "the foreign child carries the exact otherwise-valid Ontology and Question evidence")
            (is (= [::anom/incorrect
                    "Question evaluation trace must be a child of the Evolution run"]
                   [(::anom/category result) (::anom/message result)]))
            (is (zero? @policy-calls)
                "lineage rejection occurs before catalog policy invocation")
            (is (= before after)
                "the complete public run and Question projections remain unchanged")
            (is (= (mapv :result-events before) (mapv :result-events after))
                "the exact result-event delta is zero across both runs")
            (run-owned/assert-no-partial-result-facts! after))
          (finally
            (ownership/release-run! a)
            (ownership/release-run! b)))))))
