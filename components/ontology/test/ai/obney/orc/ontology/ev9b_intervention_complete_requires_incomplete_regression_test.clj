(ns ai.obney.orc.ontology.ev9b-intervention-complete-requires-incomplete-regression-test
  "EV-9B public tracer: a fresh Complete command cannot rewrite a completed Intervention.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test
             :as start]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CompleteCompetencyQuestionIntervention.1

(def completed-at "2041-06-07T08:09:10Z")

(defn finish-focal-work [_]
  {:focal-result :success})

(defn- intervention-for [question intervention-id]
  (some #(when (= intervention-id (:intervention-id %)) %)
        (:interventions question)))

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %)
        (:producers question)))

(defn- completion-events [ctx intervention-id]
  (filterv
   #(and (= :ontology/competency-question-intervention-completed
            (:event/type %))
         (= intervention-id (:intervention-id %)))
   (h/read-all-events ctx)))

(deftest completed-intervention-rejects-a-fresh-completion-command
  (testing "completed_at is immutable across a fresh command identity"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-intervention-complete-requires-incomplete"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B completed intervention guard"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 1
                     :enforcement :enforced})
            scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (let [_baseline
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id seed scenario)
                question-id (get-in scenario [:question :question-id])
                question-before
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) question-id)
                producer (first (get-in (peek (:evaluations question-before))
                                        [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9b/intervention/complete-guard/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish focal work"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "finish focal work"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-complete-requires-incomplete-regression-test/finish-focal-work"
                       :reads [:intervention-started]
                       :writes [:focal-result]))))
                _ (ownership/publish!
                   ctx focal-sheet "EV-9B completed Intervention guard fixture")
                focal-trace-id (ownership/stable-uuid [seed :focal])
                focal-result
                (orc/execute
                 ctx focal-sheet
                 {:evolution-run-id (:run-id scenario)
                  :question-id question-id
                  :producer-id (:producer-id producer)}
                 :tick-id focal-trace-id
                 :parent-tick-id (get-in scenario [:run :execution-trace-id]))
                question-started
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) question-id)
                intervention (first (:interventions question-started))
                evaluation-trace-id
                (ownership/stable-uuid [seed :resulting-evaluation])
                evaluation-result
                (orc/execute
                 ctx (:evaluation fixture)
                 {:ontology-id ontology-id
                  :question-text (:question question-started)}
                 :tick-id evaluation-trace-id
                 :parent-tick-id focal-trace-id)
                reconciled
                (ontology/reconcile-competency-question-evaluation!
                 ctx {:command/id
                      (ownership/stable-uuid [seed :resulting-evaluation-command])
                      :run-id (:run-id scenario)
                      :question-id question-id
                      :execution-trace-id evaluation-trace-id})
                first-command-id (ownership/stable-uuid [seed :complete])
                completion
                (ontology/complete-competency-question-intervention!
                 (assoc ctx :ontology/intervention-completion-now
                        (constantly (java.time.Instant/parse completed-at)))
                 {:command/id first-command-id
                  :run-id (:run-id scenario)
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id focal-trace-id})
                question-completed
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) question-id)
                completed-intervention
                (intervention-for question-completed
                                  (:intervention-id intervention))
                completed-producer
                (producer-for question-completed (:producer-id producer))
                reservations-completed
                (ontology/get-budget-reservations ctx (:run-id scenario))
                contributions-completed
                (ontology/get-accepted-draft-contributions
                 ctx (:run-id scenario))
                events-completed
                (completion-events ctx (:intervention-id intervention))
                clock-calls (atom 0)
                append-calls (atom 0)
                second-command-id (ownership/stable-uuid [seed :complete-again])
                retry
                (ontology/complete-competency-question-intervention!
                 (assoc ctx
                        :ontology/intervention-completion-now
                        (fn []
                          (swap! clock-calls inc)
                          (java.time.Instant/parse "2042-01-01T00:00:00Z"))
                        :ontology/before-intervention-completion-append!
                        #(swap! append-calls inc))
                 {:command/id second-command-id
                  :run-id (:run-id scenario)
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id focal-trace-id})
                question-after-retry
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) question-id)
                events-after-retry
                (completion-events ctx (:intervention-id intervention))]
            (is (= :success (:status focal-result)) (pr-str focal-result))
            (is (= :success (:status evaluation-result))
                (pr-str evaluation-result))
            (is (nil? (::anom/category reconciled)) (pr-str reconciled))
            (is (nil? (::anom/category completion)) (pr-str completion))
            (is (= 1 (count (:events completion))) (pr-str completion))
            (is (= completed-at (:completed-at completed-intervention)))
            (is (= :completed (:status completed-producer)))

            (is (= ::anom/conflict (::anom/category retry)) (pr-str retry))
            (is (re-find #"already-completed"
                         (or (::anom/message retry) ""))
                (pr-str retry))
            (is (zero? @clock-calls)
                "the rejected fresh command must not allocate a new time")
            (is (zero? @append-calls)
                "the rejected fresh command must not reach the append seam")

            (is (= 1 (count events-completed)))
            (is (= events-completed events-after-retry)
                "the sole durable completion fact remains byte-identical")
            (is (contains? (:event/tags (first events-after-retry))
                           [:command first-command-id]))
            (is (not (contains? (:event/tags (first events-after-retry))
                                [:command second-command-id])))
            (is (= question-completed question-after-retry)
                "Question, Producer, Intervention, and evaluation state cannot drift")
            (is (= completed-intervention
                   (intervention-for question-after-retry
                                     (:intervention-id intervention))))
            (is (= completed-producer
                   (producer-for question-after-retry (:producer-id producer))))
            (is (= reservations-completed
                   (ontology/get-budget-reservations ctx (:run-id scenario))))
            (is (= contributions-completed
                   (ontology/get-accepted-draft-contributions
                    ctx (:run-id scenario)))))
          (finally
            (ownership/release-run! scenario)))))))
