(ns ai.obney.orc.ontology.ev9b-intervention-start-requires-available-producer-regression-test
  "EV-9B public failure tracer for Start's available-Producer requirement."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-integrity-regression-test :as integrity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

;; Propagated obligation:
;; - rule-failure.StartCompetencyQuestionIntervention.5

(defn- intervention-id [producer-id reservation-id]
  (UUID/nameUUIDFromBytes
   (.getBytes (str "question-intervention/" producer-id "/" reservation-id)
              "UTF-8")))

(defn- intervention-start-events [ctx]
  (filterv #(= :ontology/competency-question-intervention-started
               (:event/type %))
           (h/read-all-events ctx)))

(defn- producer-by-id [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %)
        (get-in question [:evaluations 0 :producer-catalog :producers])))

(deftest claimed-producer-rejects-a-distinct-intervention-start
  (testing "a claimed Producer cannot be rebound to a fresh reservation and focal trace"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-requires-available-producer"
            scenario (#'integrity/setup-start-scenario! ctx seed)
            producer-id (:producer-id (:producer scenario))
            focal-1 (#'integrity/start-held-focal-child! ctx scenario
                                                         (str seed "-one"))
            focal-2 (#'integrity/start-held-focal-child! ctx scenario
                                                         (str seed "-two"))]
        (try
          (is (.await ^CountDownLatch (:entered focal-1) 5 TimeUnit/SECONDS)
              "the first exact focal child must be durably running")
          (is (.await ^CountDownLatch (:entered focal-2) 5 TimeUnit/SECONDS)
              "the second exact focal child must be durably running")
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                reservation-1-id (ownership/stable-uuid [seed :reservation-1])
                reservation-2-id (ownership/stable-uuid [seed :reservation-2])
                reservation-1
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-1-id
                      :run-id run-id
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal-1)})
                reservation-2
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-2-id
                      :run-id run-id
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal-2)})
                first-start
                (ontology/start-competency-question-intervention!
                 ctx {:command/id (ownership/stable-uuid [seed :start-1])
                      :run-id run-id
                      :question-id question-id
                      :producer-id producer-id
                      :reservation-id reservation-1-id
                      :execution-trace-id (:tick-id focal-1)})]
            (is (nil? (::anom/category reservation-1)) (pr-str reservation-1))
            (is (nil? (::anom/category reservation-2)) (pr-str reservation-2))
            (is (nil? (::anom/category first-start)) (pr-str first-start))
            (is
             (h/settle-until!
              #(= :claimed
                  (:status
                   (producer-by-id
                    (ontology/get-evolution-competency-question
                     ctx run-id question-id)
                    producer-id)))
              :timeout-ms 5000)
             "the first public Start must durably claim the Producer")
            (let [question-before
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)
                  events-before (intervention-start-events ctx)
                  reservations-before
                  (ontology/get-budget-reservations ctx run-id)
                  first-intervention (first (:interventions question-before))
                  candidate-intervention-2
                  (intervention-id producer-id reservation-2-id)
                  append-path-calls (atom 0)
                  clock-calls (atom 0)
                  result
                  (ontology/start-competency-question-intervention!
                   (assoc ctx
                          :ontology/before-intervention-start-append!
                          #(swap! append-path-calls inc)
                          :ontology/intervention-start-now
                          #(do (swap! clock-calls inc)
                               (java.time.Instant/now)))
                   {:command/id (ownership/stable-uuid [seed :start-2])
                    :run-id run-id
                    :question-id question-id
                    :producer-id producer-id
                    :reservation-id reservation-2-id
                    :execution-trace-id (:tick-id focal-2)})
                  question-after
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)
                  focal-1-after (orc/get-tick ctx (:tick-id focal-1))
                  focal-2-after (orc/get-tick ctx (:tick-id focal-2))]
              (is (= :claimed
                     (:status (producer-by-id question-before producer-id))))
              (is (= 1 (count (:interventions question-before))))
              (is (= 1 (count events-before)))
              (is (= 2 (count reservations-before)))
              (is (not= (:reservation-id reservation-1)
                        (:reservation-id reservation-2)))
              (is (not= (:execution-trace-id reservation-1)
                        (:execution-trace-id reservation-2)))
              (is (not= (:intervention-id first-intervention)
                        candidate-intervention-2)
                  "reservation 2 derives a distinct stable Intervention identity, so this is not replay")

              (is (= ::anom/conflict (::anom/category result)) (pr-str result))
              (is (= "Intervention start facts are not currently eligible"
                     (::anom/message result)))
              (is (= 0 @append-path-calls)
                  "claimed status rejects before the append capability")
              (is (= 0 @clock-calls)
                  "claimed status rejects before allocating a start time")
              (is (= events-before (intervention-start-events ctx))
                  "the rejected Start appends no second intervention event")
              (is (= (:interventions question-before)
                     (:interventions question-after))
                  "only the original Intervention remains projected")
              (is (= :claimed
                     (:status (producer-by-id question-after producer-id)))
                  "the original claim remains unchanged")
              (is (= reservations-before
                     (ontology/get-budget-reservations ctx run-id))
                  "the second positive reservation remains unused and unchanged")
              (is (= :running (:status focal-1-after)))
              (is (= :running (:status focal-2-after)))
              (is (= (get-in scenario [:run :execution-trace-id])
                     (:parent-tick-id focal-2-after)))
              (is (= {:run-id run-id
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal-2)}
                     (select-keys reservation-2
                                  [:run-id :dimension :amount
                                   :execution-trace-id])))))
          (finally
            (#'integrity/release-held-focal-child! focal-1)
            (#'integrity/release-held-focal-child! focal-2)
            (ownership/release-run! scenario)))))))
