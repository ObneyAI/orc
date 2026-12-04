(ns ai.obney.orc.ontology.ev9b-intervention-start-requires-reservation-dimension-regression-test
  "EV-9B public failure tracer for Start's reservation run-and-dimension requirement."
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
;; - rule-failure.StartCompetencyQuestionIntervention.7

(defn- intervention-start-events [ctx]
  (filterv #(= :ontology/competency-question-intervention-started
               (:event/type %))
           (h/read-all-events ctx)))

(deftest wrong-dimension-reservation-rejects-intervention-start
  (testing "an owning-run reservation for model calls cannot authorize a CQ intervention"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-requires-reservation-dimension"
            scenario (#'integrity/setup-start-scenario! ctx seed)
            focal (#'integrity/start-held-focal-child! ctx scenario seed)]
        (try
          (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS)
              "the exact focal child must be durably running")
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                producer-id (:producer-id (:producer scenario))
                reservation-id (ownership/stable-uuid [seed :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id run-id
                      :dimension :model-calls
                      :amount 1
                      :execution-trace-id (:tick-id focal)})
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                reservations-before
                (ontology/get-budget-reservations ctx run-id)
                focal-before (orc/get-tick ctx (:tick-id focal))
                events-before (intervention-start-events ctx)
                append-path-calls (atom 0)
                clock-calls (atom 0)]
            (is (nil? (::anom/category reservation)) (pr-str reservation))
            (is (= {:run-id run-id
                    :dimension :model-calls
                    :amount 1
                    :execution-trace-id (:tick-id focal)}
                   (select-keys reservation
                                [:run-id :dimension :amount
                                 :execution-trace-id]))
                "the positive reservation belongs to the owning run and exact focal trace")
            (is (= (select-keys reservation
                                [:reservation-id :run-id :dimension :amount
                                 :execution-trace-id :reserved-at])
                   (some #(when (= reservation-id (:reservation-id %)) %)
                         reservations-before))
                "the wrong-dimension reservation is durably projected")
            (is (= :running (:lifecycle
                             (ontology/get-evolver-run ctx run-id))))
            (is (= :running (:status focal-before)))
            (is (= (get-in scenario [:run :execution-trace-id])
                   (:parent-tick-id focal-before)))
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
                  "the dimension guard rejects before the append capability")
              (is (= 0 @clock-calls)
                  "the dimension guard rejects before allocating a start time")
              (is (= events-before (intervention-start-events ctx))
                  "the rejected Start appends no intervention-start event")
              (is (empty? (:interventions question-after)))
              (is (= :available
                     (get-in question-after
                             [:evaluations 0 :producer-catalog :producers 0
                              :status]))
                  "the Producer remains unclaimed")
              (is (= reservations-before reservations-after)
                  "the wrong-dimension reservation remains durable and unchanged")
              (is (= (select-keys reservation
                                  [:reservation-id :run-id :dimension :amount
                                   :execution-trace-id :reserved-at])
                     (some #(when (= reservation-id (:reservation-id %)) %)
                           reservations-after)))
              (is (= :running (:lifecycle
                               (ontology/get-evolver-run ctx run-id))))
              (is (= :running (:status focal-after)))
              (is (= (:parent-tick-id focal-before)
                     (:parent-tick-id focal-after)))))
          (finally
            (#'integrity/release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))
