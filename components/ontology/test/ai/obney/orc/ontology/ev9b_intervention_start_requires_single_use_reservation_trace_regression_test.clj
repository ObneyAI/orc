(ns ai.obney.orc.ontology.ev9b-intervention-start-requires-single-use-reservation-trace-regression-test
  "EV-9B public failure tracer for reservation/focal-trace single use."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-integrity-regression-test :as integrity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.time Instant)
           (java.util UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

;; Propagated obligation:
;; - rule-failure.StartCompetencyQuestionIntervention.10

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

(deftest reservation-and-focal-trace-cannot-start-a-second-producer
  (testing "one claimed Intervention leaves its reservation and exact focal trace unavailable to another Producer"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-requires-single-use-reservation-trace"
            scenario (#'integrity/setup-start-scenario! ctx seed)
            focal (#'integrity/start-held-focal-child! ctx scenario seed)]
        (try
          (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS)
              "the shared exact focal child must be durably running")
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                producers (get-in scenario
                                  [:question-view :evaluations 0
                                   :producer-catalog :producers])
                producer-1 (first producers)
                producer-2 (second producers)
                producer-1-id (:producer-id producer-1)
                producer-2-id (:producer-id producer-2)
                reservation-id (ownership/stable-uuid [seed :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id run-id
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)})
                first-start
                (ontology/start-competency-question-intervention!
                 ctx {:command/id (ownership/stable-uuid [seed :start-1])
                      :run-id run-id
                      :question-id question-id
                      :producer-id producer-1-id
                      :reservation-id reservation-id
                      :execution-trace-id (:tick-id focal)})]
            (is (<= 2 (count producers))
                "the frozen catalog must expose two real available Producers")
            (is (not= producer-1-id producer-2-id))
            (is (= [:available :available]
                   [(:status producer-1) (:status producer-2)]))
            (is (nil? (::anom/category reservation)) (pr-str reservation))
            (is (nil? (::anom/category first-start)) (pr-str first-start))
            (is
             (h/settle-until!
              #(let [question
                     (ontology/get-evolution-competency-question
                      ctx run-id question-id)]
                 (and (= 1 (count (:interventions question)))
                      (= :claimed
                         (:status (producer-by-id question producer-1-id)))
                      (= :available
                         (:status (producer-by-id question producer-2-id)))))
              :timeout-ms 5000)
             "the first Start must project one claim while Producer 2 remains available")
            (let [question-before
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)
                  reservations-before
                  (ontology/get-budget-reservations ctx run-id)
                  focal-before (orc/get-tick ctx (:tick-id focal))
                  events-before (intervention-start-events ctx)
                  first-intervention (first (:interventions question-before))
                  candidate-intervention-2
                  (intervention-id producer-2-id reservation-id)
                  append-path-calls (atom 0)
                  clock-calls (atom 0)
                  result
                  (ontology/start-competency-question-intervention!
                   (assoc ctx
                          :ontology/before-intervention-start-append!
                          #(swap! append-path-calls inc)
                          :ontology/intervention-start-now
                          #(do (swap! clock-calls inc) (Instant/now)))
                   {:command/id (ownership/stable-uuid [seed :start-2])
                    :run-id run-id
                    :question-id question-id
                    :producer-id producer-2-id
                    :reservation-id reservation-id
                    :execution-trace-id (:tick-id focal)})
                  question-after
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)
                  focal-after (orc/get-tick ctx (:tick-id focal))]
              (is (= :claimed
                     (:status (producer-by-id question-before producer-1-id))))
              (is (= :available
                     (:status (producer-by-id question-before producer-2-id))))
              (is (= 1 (count events-before)))
              (is (= 1 (count reservations-before)))
              (is (= {:run-id run-id
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)}
                     (select-keys reservation
                                  [:run-id :dimension :amount
                                   :execution-trace-id])))
              (is (not= (:intervention-id first-intervention)
                        candidate-intervention-2)
                  "a distinct available Producer derives a new identity, so exact replay cannot absorb the request")

              (is (= ::anom/conflict (::anom/category result)) (pr-str result))
              (is (= 1 @append-path-calls)
                  "all public eligibility guards pass before the atomic single-use fence")
              (is (= 1 @clock-calls)
                  "the candidate reaches the CAS append path before losing the reuse race")
              (is (= events-before (intervention-start-events ctx))
                  "the rejected second Start appends no Intervention event")
              (is (= (:interventions question-before)
                     (:interventions question-after))
                  "only the first Intervention remains projected")
              (is (= :claimed
                     (:status (producer-by-id question-after producer-1-id))))
              (is (= :available
                     (:status (producer-by-id question-after producer-2-id)))
                  "the rejected candidate does not claim its available Producer")
              (is (= reservations-before
                     (ontology/get-budget-reservations ctx run-id))
                  "the single positive reservation remains unchanged")
              (is (= focal-before focal-after)
                  "the shared exact focal child remains running and unchanged")))
          (finally
            (#'integrity/release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))
