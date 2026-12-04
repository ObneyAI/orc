(ns ai.obney.orc.ontology.ev9b-intervention-complete-requires-exact-focal-trace-regression-test
  "EV-9B public tracer: Complete requires the Intervention's exact focal trace.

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
;; - rule-failure.CompleteCompetencyQuestionIntervention.3

(defn finish-focal-work [_]
  {:focal-result :success})

(defn finish-sibling-work [_]
  {:sibling-result :success})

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

(deftest completion-rejects-a-distinct-successful-same-run-trace
  (testing "the supplied trace must equal the Intervention's immutable focal trace"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-intervention-complete-requires-exact-focal-trace"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B exact focal completion guard"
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
                run-id (:run-id scenario)
                run-trace-id (get-in scenario [:run :execution-trace-id])
                question-id (get-in scenario [:question :question-id])
                question-before
                (ontology/get-evolution-competency-question ctx run-id question-id)
                producer (first (get-in (peek (:evaluations question-before))
                                        [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9b/intervention/exact-focal/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish exact focal work"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "finish exact focal work"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-complete-requires-exact-focal-trace-regression-test/finish-focal-work"
                       :reads [:intervention-started]
                       :writes [:focal-result]))))
                _ (ownership/publish!
                   ctx focal-sheet "EV-9B exact focal completion fixture")
                focal-trace-id (ownership/stable-uuid [seed :focal])
                focal-result
                (orc/execute
                 ctx focal-sheet
                 {:evolution-run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id producer)}
                 :tick-id focal-trace-id
                 :parent-tick-id run-trace-id)
                question-started
                (ontology/get-evolution-competency-question ctx run-id question-id)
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
                      :run-id run-id
                      :question-id question-id
                      :execution-trace-id evaluation-trace-id})
                sibling-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9b/intervention/wrong-focal/" seed)
                   (orc/blackboard {:sibling-result :keyword})
                   (orc/code "finish unrelated same-run sibling work"
                     :fn "ai.obney.orc.ontology.ev9b-intervention-complete-requires-exact-focal-trace-regression-test/finish-sibling-work"
                     :writes [:sibling-result])))
                _ (ownership/publish!
                   ctx sibling-sheet "EV-9B wrong focal sibling fixture")
                sibling-trace-id (ownership/stable-uuid [seed :sibling])
                sibling-result
                (orc/execute
                 ctx sibling-sheet {}
                 :tick-id sibling-trace-id
                 :parent-tick-id run-trace-id)
                question-before-attempt
                (ontology/get-evolution-competency-question ctx run-id question-id)
                resulting-evaluation (peek (:evaluations question-before-attempt))
                intervention-before-attempt
                (intervention-for question-before-attempt
                                  (:intervention-id intervention))
                producer-before-attempt
                (producer-for question-before-attempt (:producer-id producer))
                reservations-before
                (ontology/get-budget-reservations ctx run-id)
                contributions-before
                (ontology/get-accepted-draft-contributions ctx run-id)
                focal-before (orc/get-tick ctx focal-trace-id)
                sibling-before (orc/get-tick ctx sibling-trace-id)
                events-before (h/read-all-events ctx)
                clock-calls (atom 0)
                append-calls (atom 0)
                completion
                (ontology/complete-competency-question-intervention!
                 (assoc ctx
                        :ontology/intervention-completion-now
                        (fn []
                          (swap! clock-calls inc)
                          (java.time.Instant/parse "2041-07-08T09:10:11Z"))
                        :ontology/before-intervention-completion-append!
                        #(swap! append-calls inc))
                 {:command/id (ownership/stable-uuid [seed :complete])
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id sibling-trace-id})
                question-after-attempt
                (ontology/get-evolution-competency-question ctx run-id question-id)
                focal-after (orc/get-tick ctx focal-trace-id)
                sibling-after (orc/get-tick ctx sibling-trace-id)
                events-after (h/read-all-events ctx)]
            (is (= :success (:status focal-result)) (pr-str focal-result))
            (is (= :success (:status sibling-result)) (pr-str sibling-result))
            (is (= :success (:status evaluation-result))
                (pr-str evaluation-result))
            (is (nil? (::anom/category reconciled)) (pr-str reconciled))
            (is (= [:completed :success]
                   ((juxt :status :root-status) focal-before)))
            (is (= [:completed :success]
                   ((juxt :status :root-status) sibling-before)))
            (is (not= focal-trace-id sibling-trace-id))
            (is (= focal-trace-id (:execution-trace intervention-before-attempt)))
            (is (nil? (:completed-at intervention-before-attempt))
                "the wrong-focal guard is reached before the completed guard")
            (is (= :claimed (:status producer-before-attempt))
                "the wrong-focal guard is reached before the Producer guard")
            (is (= evaluation-trace-id (:execution-trace resulting-evaluation)))

            (is (= ::anom/conflict (::anom/category completion))
                (pr-str completion))
            (is (re-find #"wrong-focal-trace"
                         (or (::anom/message completion) ""))
                (pr-str completion))
            (is (zero? @clock-calls)
                "a wrong focal trace must fail before allocating completion time")
            (is (zero? @append-calls)
                "a wrong focal trace must fail before reaching the append seam")
            (is (empty? (completion-events ctx (:intervention-id intervention))))

            (is (= events-before events-after)
                "the rejected command appends no durable fact")
            (is (= question-before-attempt question-after-attempt)
                "Question, Producer, Intervention, and Evaluation projections stay fixed")
            (is (= intervention-before-attempt
                   (intervention-for question-after-attempt
                                     (:intervention-id intervention))))
            (is (= producer-before-attempt
                   (producer-for question-after-attempt (:producer-id producer))))
            (is (= (:evaluations question-before-attempt)
                   (:evaluations question-after-attempt)))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= contributions-before
                   (ontology/get-accepted-draft-contributions ctx run-id)))
            (is (= focal-before focal-after)
                "the exact focal trace projection cannot move")
            (is (= sibling-before sibling-after)
                "the supplied sibling trace projection cannot move"))
          (finally
            (ownership/release-run! scenario)))))))
