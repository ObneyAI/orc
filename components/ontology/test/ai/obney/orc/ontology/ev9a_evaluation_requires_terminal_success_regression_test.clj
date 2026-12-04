(ns ai.obney.orc.ontology.ev9a-evaluation-requires-terminal-success-regression-test
  "EV-9A propagation for rule-failure.EvaluateCompetencyQuestion.6."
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

(defn fail-after-valid-evidence [_]
  (throw (ex-info "EV-9A deliberate evaluation failure after valid evidence" {})))

(defn publish-failed-evaluation! [ctx seed]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9a/evaluate-terminal-failure/" seed)
           (orc/blackboard
            {:ontology-id :uuid
             :question-text :string
             :cq-verdict
             [:vector [:map {:closed false}
                       [:cq-index :int]
                       [:cq-text :string]
                       [:verdict [:enum :pass :fail :unknown]]]]})
           (orc/sequence "write valid evidence then fail"
             (orc/code "write valid evaluation evidence"
               :fn "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/evaluate-question"
               :reads [:ontology-id :question-text]
               :writes [:ontology-id :cq-verdict])
             (orc/code "fail evaluation"
               :fn "ai.obney.orc.ontology.ev9a-evaluation-requires-terminal-success-regression-test/fail-after-valid-evidence"
               :reads [:ontology-id :cq-verdict]
               :writes []))))]
    (ownership/publish! ctx sheet-id (str "EV-9A terminal failure " seed))))

(deftest evaluation-requires-a-terminal-success-trace
  (testing "a terminal-failed evaluation child is rejected despite otherwise-valid evidence"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-terminal-success"
            fixture (ownership/publish-fixtures! ctx seed)
            failed-evaluation (publish-failed-evaluation! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A terminal-success evaluation guard"
                   :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [prepared
                (snapshot/prepare-settled-evaluation!
                 ctx fixture ontology-id seed scenario)
                question (ontology/get-evolution-competency-question
                          ctx (:run-id scenario)
                          (get-in scenario [:question :question-id]))
                failed-trace-id (ownership/stable-uuid [seed :failed-evaluation])
                failed-result
                (orc/execute ctx failed-evaluation
                             {:ontology-id ontology-id
                              :question-text (:question question)}
                             :tick-id failed-trace-id
                             :parent-tick-id
                             (:execution-trace-id (:run scenario)))
                failed-tick (orc/get-tick ctx failed-trace-id)
                failed-blackboard (orc/get-tick-blackboard ctx failed-trace-id)
                before (run-owned/public-state ctx [scenario])
                policy-calls (atom 0)
                result
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx :ontology/competency-question-producer-catalog-fn
                        (fn [input]
                          (swap! policy-calls inc)
                          (provenance/canonical-catalog input)))
                 {:command/id (ownership/stable-uuid [seed :reconcile-failure])
                  :run-id (:run-id scenario)
                  :question-id (:question-id question)
                  :execution-trace-id failed-trace-id})
                after (run-owned/public-state ctx [scenario])]
            (run-owned/assert-canonical-profile! ctx scenario)
            (run-owned/assert-terminal-success-evidence!
             ctx ontology-id scenario prepared)
            (is (= [:running (:run-id scenario) true]
                   [(:lifecycle (ontology/get-evolver-run ctx (:run-id scenario)))
                    (:run question)
                    (not= false (:answerable-by-landed-graph question))])
                "the run-owned open Question satisfies every earlier entity guard")
            (is (= :failure (:status failed-result)) (pr-str failed-result))
            (is (= [:completed :failure
                    (:execution-trace-id (:run scenario))]
                   ((juxt :status :root-status :parent-tick-id) failed-tick))
                "the direct evaluation child is terminal but its root failed")
            (is (= [ontology-id
                    [{:cq-index 0
                      :cq-text (:question question)
                      :verdict :fail
                      :gaps [p5/evidence-gap]}]]
                   [(get-in failed-blackboard [:ontology-id :value])
                    (get-in failed-blackboard [:cq-verdict :value])])
                "valid Ontology, verdict, and Evidence-gap values precede the failure")
            (is (= [::anom/incorrect
                    "Question evaluation trace did not succeed"]
                   [(::anom/category result) (::anom/message result)]))
            (is (zero? @policy-calls)
                "terminal-success rejection occurs before catalog policy invocation")
            (is (= before after)
                "the complete public run and Question projections remain unchanged")
            (is (= (mapv :result-events before) (mapv :result-events after))
                "the exact result-event delta is zero")
            (run-owned/assert-no-partial-result-facts! after))
          (finally
            (ownership/release-run! scenario)))))))
