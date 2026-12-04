(ns ai.obney.orc.ontology.ev9a-evaluation-requires-settled-frontier-regression-test
  "EV-9A propagation for rule-failure.EvaluateCompetencyQuestion.7."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test :as provenance]
            [ai.obney.orc.ontology.ev9a-evaluation-requires-run-owned-question-regression-test :as run-owned]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn prepare-unreconciled-draft-evaluation!
  [ctx fixture ontology-id seed scenario]
  (let [run-id (:run-id scenario)
        pass (first (ontology/get-source-passes ctx run-id))
        selection
        (ontology/record-container-selection!
         ctx {:command/id (ownership/stable-uuid [seed :selection])
              :pass-id (:pass-id pass)
              :selected-containers [p5/selected-container]})
        author-trace (ownership/stable-uuid [seed :author])
        acceptance-trace (ownership/stable-uuid [seed :acceptance])
        authored
        (orc/execute ctx (:author fixture)
                     {:source-pass-id (:pass-id pass) :fixture-key :first}
                     :tick-id author-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        accepted
        (orc/execute ctx (:acceptance fixture)
                     {:source-pass-id (:pass-id pass)
                      :authored-execution-trace-id author-trace
                      :ontology-id ontology-id :source (:source pass)
                      :model-spec p4/accepted-model-spec}
                     :tick-id acceptance-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        model-result
        (ontology/reconcile-accepted-model-output!
         ctx {:command/id (ownership/stable-uuid [seed :model-reconcile])
              :pass-id (:pass-id pass)
              :authored-execution-trace-id author-trace
              :acceptance-execution-trace-id acceptance-trace})
        model-output (first (ontology/get-attributed-model-outputs ctx run-id))
        extract-trace (ownership/stable-uuid [seed :extract])
        extracted
        (orc/execute ctx (:extraction fixture)
                     {:source-pass-id (:pass-id pass)
                      :container-key "alpha"
                      :fixture-key :first-alpha-1
                      :model-spec-revision-id (:model-spec-revision model-output)
                      :model-spec p4/accepted-model-spec}
                     :tick-id extract-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (ownership/stable-uuid [seed :attempt])
              :pass-id (:pass-id pass)
              :container-key "alpha"
              :execution-trace-id extract-trace})
        attempt
        (first
         (filter #(= extract-trace (:execution-trace-id %))
                 (:extraction-attempts
                  (first (ontology/get-source-passes ctx run-id)))))
        stage-result
        (cp/process-command
         (assoc ctx :ontology/public-api? true
                :command {:command/name :ontology/record-evolution-stage
                          :command/id (ownership/stable-uuid [seed :stage])
                          :command/timestamp (time/now)
                          :run-id run-id :stage :extraction}))
        evaluation-trace (ownership/stable-uuid [seed :evaluation])
        evaluated
        (orc/execute ctx (:evaluation fixture)
                     {:ontology-id ontology-id
                      :question-text (get-in scenario [:question :question])}
                     :tick-id evaluation-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))]
    {:selection selection :authored authored :accepted accepted
     :model-result model-result :model-output model-output
     :extracted extracted :attempt-result attempt-result :attempt attempt
     :stage-result stage-result :evaluation-trace evaluation-trace
     :evaluated evaluated}))

(deftest evaluation-requires-a-settled-producer-input-frontier
  (testing "one unreconciled successful-attempt draft blocks evaluation before policy"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-settled-frontier"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A settled producer-input frontier"
                   :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [prepared
                (prepare-unreconciled-draft-evaluation!
                 ctx fixture ontology-id seed scenario)
                run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                run (ontology/get-evolver-run ctx run-id)
                question
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                pass (first (ontology/get-source-passes ctx run-id))
                attempt (:attempt prepared)
                evaluation-tick
                (orc/get-tick ctx (:evaluation-trace prepared))
                evaluation-blackboard
                (orc/get-tick-blackboard ctx (:evaluation-trace prepared))
                run-events
                (filterv #(= run-id (:run-id %)) (h/read-all-events ctx))
                before (run-owned/public-state ctx [scenario])
                policy-calls (atom 0)
                result
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx :ontology/competency-question-producer-catalog-fn
                        (fn [input]
                          (swap! policy-calls inc)
                          (provenance/canonical-catalog input)))
                 {:command/id (ownership/stable-uuid [seed :evaluation-command])
                  :run-id run-id :question-id question-id
                  :execution-trace-id (:evaluation-trace prepared)})
                after (run-owned/public-state ctx [scenario])]
            (run-owned/assert-canonical-profile! ctx scenario)
            (is (nil? (::anom/category (:selection prepared)))
                (pr-str prepared))
            (is (= :success (:status (:authored prepared))) (pr-str prepared))
            (is (= :success (:status (:accepted prepared))) (pr-str prepared))
            (is (nil? (::anom/category (:model-result prepared)))
                (pr-str prepared))
            (is (uuid? (:model-spec-revision (:model-output prepared))))
            (is (= :success (:status (:extracted prepared))) (pr-str prepared))
            (is (nil? (::anom/category (:attempt-result prepared)))
                (pr-str prepared))
            (is (= [:running run-id true ontology-id]
                   [(:lifecycle run) (:run question)
                    (not= false (:answerable-by-landed-graph question))
                    (get-in evaluation-blackboard [:ontology-id :value])])
                "all entity and graph guards preceding settlement are true")
            (is (= [(:execution-trace-id (:run scenario)) :completed :success]
                   [(:parent-tick-id evaluation-tick)
                    (:status evaluation-tick) (:root-status evaluation-tick)])
                "the evaluation is a direct terminal-success child")
            (is (= [{:cq-index 0
                     :cq-text (:question question)
                     :verdict :fail
                     :gaps [p5/evidence-gap]}]
                   (get-in evaluation-blackboard [:cq-verdict :value]))
                "the evaluation child carries one exact verdict and Evidence gap")
            (is (= ["alpha"]
                   (:selected-containers pass))
                "the Source pass has its fixed nonempty selection")
            (is (= :succeeded (:outcome attempt)))
            (is (= 1 (:drafts-produced attempt))
                "the successful attempt declares exactly one produced draft")
            (is (empty? (ontology/get-concept-drafts ctx run-id))
                "the sole missing settlement fact is reconciliation of that draft")
            (is (empty? (ontology/get-accepted-draft-contributions ctx run-id))
                "the unreconciled draft has no terminal admission")
            (is (some #(and (= :ontology/evolution-stage-completed
                              (:event/type %))
                            (= :extraction (:stage %)))
                      run-events)
                "Extract completion is durable despite the missing draft reconciliation")
            (is (not-any? #(contains? #{:ontology/producer-input-intake-failure-recorded
                                        :ontology/producer-input-intake-recovery-recorded}
                                      (:event/type %))
                          run-events)
                "this is neither unresolved intake nor unrecovered failure")
            (is (= [::anom/conflict
                    "Producer-input frontier is not settled at its Causal cutoff"]
                   [(::anom/category result) (::anom/message result)]))
            (is (zero? @policy-calls)
                "settlement rejects before catalog policy invocation")
            (is (= before after)
                "the complete public run and Question projections remain unchanged")
            (is (= (mapv :result-events before) (mapv :result-events after))
                "the exact result-event delta is zero")
            (run-owned/assert-no-partial-result-facts! after))
          (finally
            (ownership/release-run! scenario)))))))
