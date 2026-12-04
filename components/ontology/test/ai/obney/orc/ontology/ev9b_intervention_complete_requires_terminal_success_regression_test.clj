(ns ai.obney.orc.ontology.ev9b-intervention-complete-requires-terminal-success-regression-test
  "EV-9B public tracer: Complete requires terminal-successful focal work.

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
;; - rule-failure.CompleteCompetencyQuestionIntervention.4

(defn fail-focal-work [_]
  (throw (ex-info "deterministic EV-9B focal failure"
                  {:reason :non-successful-focal-work})))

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

(defn- start-events [ctx intervention-id]
  (filterv
   #(and (= :ontology/competency-question-intervention-started
            (:event/type %))
         (= intervention-id (:intervention-id %)))
   (h/read-all-events ctx)))

(deftest completion-rejects-an-exact-terminal-non-successful-focal-trace
  (testing "terminal focal failure cannot complete its reservation-bound Intervention"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-intervention-complete-requires-terminal-success"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B terminal-success completion guard"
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
                producer
                (first (get-in (peek (:evaluations question-before))
                               [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9b/intervention/non-success/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean})
                   (orc/sequence "start then fail focal work"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "fail focal work deterministically"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-complete-requires-terminal-success-regression-test/fail-focal-work"
                       :reads [:intervention-started]))))
                _ (ownership/publish!
                   ctx focal-sheet "EV-9B terminal non-success focal fixture")
                focal-trace-id (ownership/stable-uuid [seed :focal])
                focal-result
                (orc/execute
                 ctx focal-sheet
                 {:evolution-run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id producer)}
                 :tick-id focal-trace-id
                 :parent-tick-id run-trace-id)
                question-before-attempt
                (ontology/get-evolution-competency-question ctx run-id question-id)
                intervention (first (:interventions question-before-attempt))
                intervention-before-attempt
                (intervention-for question-before-attempt
                                  (:intervention-id intervention))
                producer-before-attempt
                (producer-for question-before-attempt (:producer-id producer))
                reservations-before
                (ontology/get-budget-reservations ctx run-id)
                reservation-before (first reservations-before)
                intervention-start-events
                (start-events ctx (:intervention-id intervention))
                contributions-before
                (ontology/get-accepted-draft-contributions ctx run-id)
                focal-before (orc/get-tick ctx focal-trace-id)
                events-before (h/read-all-events ctx)
                clock-calls (atom 0)
                append-calls (atom 0)
                completion
                (ontology/complete-competency-question-intervention!
                 (assoc ctx
                        :ontology/intervention-completion-now
                        (fn []
                          (swap! clock-calls inc)
                          (java.time.Instant/parse "2041-08-09T10:11:12Z"))
                        :ontology/before-intervention-completion-append!
                        #(swap! append-calls inc))
                 {:command/id (ownership/stable-uuid [seed :complete])
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id focal-trace-id})
                question-after-attempt
                (ontology/get-evolution-competency-question ctx run-id question-id)
                focal-after (orc/get-tick ctx focal-trace-id)
                events-after (h/read-all-events ctx)]
            (is (empty? (filter #(= :ontology/execution-failure-recorded
                                    (:event/type %))
                                events-before))
                "a failed ORC code leaf does not manufacture ontology system-failure evidence")
            (is (= :failure (:status focal-result)) (pr-str focal-result))
            (is (= [:completed :failure]
                   ((juxt :status :root-status) focal-before))
                (pr-str focal-before))
            (is (= focal-trace-id (:execution-trace intervention-before-attempt))
                "the rejected trace is the Intervention's exact focal trace")
            (is (nil? (:completed-at intervention-before-attempt))
                "the terminal-success guard is reached with an incomplete Intervention")
            (is (= :claimed (:status producer-before-attempt))
                "the terminal-success guard is reached with the owning Producer claimed")
            (is (= {:reservation-id (:reservation intervention)
                    :run-id run-id
                    :dimension :cq-interventions
                    :amount 1
                    :execution-trace-id focal-trace-id}
                   (select-keys reservation-before
                                [:reservation-id :run-id :dimension :amount
                                 :execution-trace-id]))
                "the focal trace owns one real positive CQ-intervention reservation")
            (is (= [{:run-id run-id
                     :question-id question-id
                     :producer-id (:producer-id producer)
                     :reservation-id (:reservation intervention)
                     :execution-trace-id focal-trace-id}]
                   (mapv #(select-keys % [:run-id :question-id :producer-id
                                         :reservation-id :execution-trace-id])
                         intervention-start-events))
                "Start durably binds the exact run, Question, Producer, reservation, and focal trace")

            (is (= ::anom/conflict (::anom/category completion))
                (pr-str completion))
            (is (re-find #"focal-not-successful"
                         (or (::anom/message completion) ""))
                (pr-str completion))
            (is (zero? @clock-calls)
                "non-successful focal work fails before completion time allocation")
            (is (zero? @append-calls)
                "non-successful focal work fails before the append seam")
            (is (empty? (completion-events ctx (:intervention-id intervention))))

            (is (= events-before events-after)
                "the rejected command appends no durable fact")
            (is (= question-before-attempt question-after-attempt)
                "Question, Producer, Intervention, and Evaluation projections stay fixed")
            (is (= intervention-before-attempt
                   (intervention-for question-after-attempt
                                     (:intervention-id intervention))))
            (is (nil? (:completed-at
                       (intervention-for question-after-attempt
                                         (:intervention-id intervention)))))
            (is (= producer-before-attempt
                   (producer-for question-after-attempt (:producer-id producer))))
            (is (= :claimed
                   (:status
                    (producer-for question-after-attempt (:producer-id producer)))))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= contributions-before
                   (ontology/get-accepted-draft-contributions ctx run-id)))
            (is (= focal-before focal-after)
                "the exact terminal focal trace projection cannot move"))
          (finally
            (ownership/release-run! scenario)))))))
