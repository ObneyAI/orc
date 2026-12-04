(ns ai.obney.orc.ontology.ev9b-intervention-start-requires-nonterminal-trace-regression-test
  "EV-9B public failure tracer for Start's nonterminal focal-trace requirement."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-integrity-regression-test :as integrity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.time Instant)
           (java.util.concurrent CountDownLatch TimeUnit)))

;; Propagated obligation:
;; - rule-failure.StartCompetencyQuestionIntervention.9

(defn- intervention-start-events [ctx]
  (filterv #(= :ontology/competency-question-intervention-started
               (:event/type %))
           (h/read-all-events ctx)))

(deftest terminal-reserved-focal-child-rejects-intervention-start
  (testing "a completed exact reserved focal child is ineligible before Start reaches append"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-requires-nonterminal-trace"
            scenario (#'integrity/setup-start-scenario! ctx seed)
            focal (#'integrity/start-held-focal-child! ctx scenario seed)]
        (try
          (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS)
              "the exact focal child must first be durably running")
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                producer-id (:producer-id (:producer scenario))
                reservation-id (ownership/stable-uuid [seed :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id run-id
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)})]
            (is (nil? (::anom/category reservation)) (pr-str reservation))
            (is (not= ::focal-timeout
                      (#'integrity/release-held-focal-child! focal)))
            (is (h/settle-until!
                 #(= :completed (:status (orc/get-tick ctx (:tick-id focal))))
                 :timeout-ms 5000))
            (let [run-before (ontology/get-evolver-run ctx run-id)
                  question-before
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)
                  reservations-before
                  (ontology/get-budget-reservations ctx run-id)
                  focal-before (orc/get-tick ctx (:tick-id focal))
                  events-before (intervention-start-events ctx)
                  append-path-calls (atom 0)
                  clock-calls (atom 0)]
              (is (= :running (:lifecycle run-before)))
              (is (= :completed (:status focal-before)))
              (is (= (:execution-trace-id run-before)
                     (:parent-tick-id focal-before))
                  "the terminal trace remains the owning run's exact focal child")
              (is (= {:run-id run-id
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)}
                     (select-keys reservation
                                  [:run-id :dimension :amount
                                   :execution-trace-id])))
              (is (= (select-keys reservation
                                  [:reservation-id :run-id :dimension :amount
                                   :execution-trace-id :reserved-at])
                     (some #(when (= reservation-id (:reservation-id %)) %)
                           reservations-before))
                  "the lawful reservation remains bound to the now-terminal exact trace")
              (is (= :available
                     (get-in question-before
                             [:evaluations 0 :producer-catalog :producers 0
                              :status])))
              (is (empty? (:interventions question-before)))
              (is (empty? events-before))

              (let [result
                    (ontology/start-competency-question-intervention!
                     (assoc ctx
                            :ontology/before-intervention-start-append!
                            #(swap! append-path-calls inc)
                            :ontology/intervention-start-now
                            #(do (swap! clock-calls inc) (Instant/now)))
                     {:command/id (ownership/stable-uuid [seed :start])
                      :run-id run-id
                      :question-id question-id
                      :producer-id producer-id
                      :reservation-id reservation-id
                      :execution-trace-id (:tick-id focal)})
                    run-after (ontology/get-evolver-run ctx run-id)
                    question-after
                    (ontology/get-evolution-competency-question
                     ctx run-id question-id)
                    reservations-after
                    (ontology/get-budget-reservations ctx run-id)
                    focal-after (orc/get-tick ctx (:tick-id focal))]
                (is (= ::anom/conflict (::anom/category result)) (pr-str result))
                (is (= "Intervention start facts are not currently eligible"
                       (::anom/message result)))
                (is (= 0 @append-path-calls)
                    "the terminal-trace precheck rejects before the append capability")
                (is (= 0 @clock-calls)
                    "the rejected Start does not allocate a start time")
                (is (= events-before (intervention-start-events ctx))
                    "the rejected Start appends no intervention-start event")
                (is (= question-before question-after)
                    "Question, Intervention, Evaluation, and Producer projections are unchanged")
                (is (= reservations-before reservations-after)
                    "the reservation projection remains durable and unchanged")
                (is (= run-before run-after)
                    "the owning run remains running and unchanged")
                (is (= focal-before focal-after)
                    "the exact focal trace remains completed and unchanged"))))
          (finally
            (#'integrity/release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))
