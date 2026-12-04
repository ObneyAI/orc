(ns ai.obney.orc.ontology.ev9a-evaluation-requires-running-run-regression-test
  "EV-9A propagation for rule-failure.EvaluateCompetencyQuestion.1."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test :as provenance]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-snapshot-regression-test :as snapshot]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest evaluation-requires-a-running-evolution-run
  (testing "terminal evaluation evidence cannot authorize a terminal run"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-requires-running-run"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A running-run guard" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [{:keys [selection authored accepted model-result model-output
                        extracted attempt-result attempt drafts-result
                        stage-result evaluation-trace evaluated]}
                (snapshot/prepare-settled-evaluation!
                 ctx fixture ontology-id seed scenario)
                run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                evaluation-tick (orc/get-tick ctx evaluation-trace)
                evaluation-blackboard
                (orc/get-tick-blackboard ctx evaluation-trace)
                cancellation
                (ontology/cancel-evolution-run!
                 ctx {:command/id (ownership/stable-uuid [seed :cancel])
                      :run-id run-id})
                terminal-run (ontology/get-evolver-run ctx run-id)
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                before (provenance/public-snapshot ctx run-id question-id)
                policy-calls (atom 0)
                result
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx :ontology/competency-question-producer-catalog-fn
                        (fn [input]
                          (swap! policy-calls inc)
                          (provenance/canonical-catalog input)))
                 {:command/id
                  (ownership/stable-uuid [seed :evaluation-command])
                  :run-id run-id :question-id question-id
                  :execution-trace-id evaluation-trace})
                after (provenance/public-snapshot ctx run-id question-id)
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)]
            (is (nil? (::anom/category selection)) (pr-str selection))
            (is (= :success (:status authored)) (pr-str authored))
            (is (= :success (:status accepted)) (pr-str accepted))
            (is (nil? (::anom/category model-result)) (pr-str model-result))
            (is (uuid? (:model-spec-revision model-output)))
            (is (= :success (:status extracted)) (pr-str extracted))
            (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
            (is (uuid? (:attempt-id attempt)))
            (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
            (is (or (nil? (::anom/category stage-result))
                    (some #(and (= :ontology/evolution-stage-completed
                                   (:event/type %))
                                (= run-id (:run-id %))
                                (= :extraction (:stage %)))
                          (h/read-all-events ctx)))
                (pr-str stage-result))
            (is (= :success (:status evaluated)) (pr-str evaluated))
            (is (= [:completed :success ontology-id]
                   [(:status evaluation-tick)
                    (:root-status evaluation-tick)
                    (get-in evaluation-blackboard [:ontology-id :value])]))
            (is (= [{:cq-index 0
                     :cq-text (:question question-before)
                     :verdict :fail
                     :gaps [p5/evidence-gap]}]
                   (get-in evaluation-blackboard [:cq-verdict :value])))
            (is (= [:terminal :cancelled :cancelled-by-caller]
                   [(:lifecycle terminal-run) (:outcome terminal-run)
                    (:termination-reason terminal-run)])
                (pr-str cancellation))
            (is (= [::anom/conflict
                    "Only a running Evolution run can evaluate a Question"]
                   [(::anom/category result) (::anom/message result)]))
            (is (zero? @policy-calls)
                "the lifecycle guard must reject before catalog policy")
            (is (empty? (:events before)))
            (is (= before after)
                "rejection must append no result events or partial public facts")
            (is (= question-before question-after)
                "the Question projection must remain unchanged")
            (is (empty? (get-in after [:question :evaluations])))
            (is (empty? (get-in after [:question :producers])))
            (is (empty? (get-in after [:question :producer-catalogs])))
            (is (empty? (get-in after [:question :producer-exclusions])))
            (is (every? empty?
                        (vals (select-keys
                               (:run after)
                               [:question-evaluations :question-producers
                                :question-producer-catalogs
                                :question-producer-exclusions])))))
          (finally
            (ownership/release-run! scenario)))))))
