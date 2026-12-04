(ns ai.obney.orc.ontology.ev9b-intervention-start-requires-exact-focal-child-regression-test
  "EV-9B public failure tracer for Start's exact reserved focal-child requirement."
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
;; - rule-failure.StartCompetencyQuestionIntervention.8

(defn- intervention-start-events [ctx]
  (filterv #(= :ontology/competency-question-intervention-started
               (:event/type %))
           (h/read-all-events ctx)))

(deftest reservation-bound-to-another-running-child-rejects-intervention-start
  (testing "a sibling focal child cannot consume the reservation bound to the exact focal child"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-requires-exact-focal-child"
            scenario (#'integrity/setup-start-scenario! ctx seed)
            focal-a (#'integrity/start-held-focal-child!
                     ctx scenario (str seed "-a"))
            focal-b (#'integrity/start-held-focal-child!
                     ctx scenario (str seed "-b"))]
        (try
          (is (.await ^CountDownLatch (:entered focal-a) 5 TimeUnit/SECONDS)
              "reserved focal trace A must be durably running")
          (is (.await ^CountDownLatch (:entered focal-b) 5 TimeUnit/SECONDS)
              "supplied sibling trace B must be durably running")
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
                      :execution-trace-id (:tick-id focal-a)})
                run-before (ontology/get-evolver-run ctx run-id)
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                reservations-before
                (ontology/get-budget-reservations ctx run-id)
                focal-a-before (orc/get-tick ctx (:tick-id focal-a))
                focal-b-before (orc/get-tick ctx (:tick-id focal-b))
                events-before (intervention-start-events ctx)
                append-path-calls (atom 0)
                clock-calls (atom 0)]
            (is (nil? (::anom/category reservation)) (pr-str reservation))
            (is (not= (:tick-id focal-a) (:tick-id focal-b))
                "the reservation target and supplied trace are distinct")
            (is (= {:run-id run-id
                    :dimension :cq-interventions
                    :amount 1
                    :execution-trace-id (:tick-id focal-a)}
                   (select-keys reservation
                                [:run-id :dimension :amount
                                 :execution-trace-id]))
                "the lawful positive reservation is bound only to focal trace A")
            (is (= (select-keys reservation
                                [:reservation-id :run-id :dimension :amount
                                 :execution-trace-id :reserved-at])
                   (some #(when (= reservation-id (:reservation-id %)) %)
                         reservations-before))
                "the trace-A reservation is durably projected")
            (is (= :running (:lifecycle run-before)))
            (is (= [:running :running]
                   [(:status focal-a-before) (:status focal-b-before)]))
            (is (= [(:execution-trace-id run-before)
                    (:execution-trace-id run-before)]
                   [(:parent-tick-id focal-a-before)
                    (:parent-tick-id focal-b-before)])
                "both traces are real focal children of the same owning run")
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
                    :execution-trace-id (:tick-id focal-b)})
                  run-after (ontology/get-evolver-run ctx run-id)
                  question-after
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)
                  reservations-after
                  (ontology/get-budget-reservations ctx run-id)
                  focal-a-after (orc/get-tick ctx (:tick-id focal-a))
                  focal-b-after (orc/get-tick ctx (:tick-id focal-b))]
              (is (= ::anom/conflict (::anom/category result)) (pr-str result))
              (is (= "Intervention start facts are not currently eligible"
                     (::anom/message result)))
              (is (= 0 @append-path-calls)
                  "the exact-trace guard rejects before the append capability")
              (is (= 0 @clock-calls)
                  "the exact-trace guard rejects before allocating a start time")
              (is (= events-before (intervention-start-events ctx))
                  "the rejected Start appends no intervention-start event")
              (is (= question-before question-after)
                  "the Question, Intervention, Evaluation, and Producer projections are unchanged")
              (is (= reservations-before reservations-after)
                  "the trace-A reservation remains durable and unchanged")
              (is (= run-before run-after)
                  "the owning run projection remains unchanged")
              (is (= focal-a-before focal-a-after)
                  "reserved trace A remains running and unchanged")
              (is (= focal-b-before focal-b-after)
                  "supplied trace B remains running and unchanged")))
          (finally
            (#'integrity/release-held-focal-child! focal-b)
            (#'integrity/release-held-focal-child! focal-a)
            (ownership/release-run! scenario)))))))
