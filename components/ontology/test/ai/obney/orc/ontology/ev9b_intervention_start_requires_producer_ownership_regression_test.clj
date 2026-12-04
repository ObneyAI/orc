(ns ai.obney.orc.ontology.ev9b-intervention-start-requires-producer-ownership-regression-test
  "EV-9B public failure tracer for Start's run-and-Question-owned Producer requirement."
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
;; - rule-failure.StartCompetencyQuestionIntervention.4

(defn- intervention-start-events [ctx]
  (filterv #(= :ontology/competency-question-intervention-started
               (:event/type %))
           (h/read-all-events ctx)))

(defn- producers [question]
  (get-in question [:evaluations 0 :producer-catalog :producers]))

(deftest foreign-run-question-producer-rejects-intervention-start
  (testing "run B's frozen Producer cannot start an otherwise-valid intervention for run A's Question"
    (h/with-async-test-context [ctx]
      (let [seed-a "ev9b-start-producer-ownership-a"
            seed-b "ev9b-start-producer-ownership-b"
            scenario-a (#'integrity/setup-start-scenario! ctx seed-a)
            scenario-b (#'integrity/setup-start-scenario! ctx seed-b)
            focal-a (#'integrity/start-held-focal-child! ctx scenario-a seed-a)]
        (try
          (is (.await ^CountDownLatch (:entered focal-a) 5 TimeUnit/SECONDS)
              "run A's exact focal child must be durably running")
          (let [run-a-id (:run-id scenario-a)
                run-b-id (:run-id scenario-b)
                question-a-id (get-in scenario-a [:question :question-id])
                question-b-id (get-in scenario-b [:question :question-id])
                question-a-before
                (ontology/get-evolution-competency-question
                 ctx run-a-id question-a-id)
                question-b-before
                (ontology/get-evolution-competency-question
                 ctx run-b-id question-b-id)
                producer-a (first (producers question-a-before))
                producer-b (first (producers question-b-before))
                reservation-id (ownership/stable-uuid [seed-a :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id run-a-id
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal-a)})
                focal-a-before (orc/get-tick ctx (:tick-id focal-a))
                start-events-before (intervention-start-events ctx)
                append-path-calls (atom 0)
                clock-calls (atom 0)]
            (is (nil? (::anom/category reservation)) (pr-str reservation))
            (is (not= run-a-id run-b-id))
            (is (not= question-a-id question-b-id))
            (is (not= (:producer-id producer-a) (:producer-id producer-b)))
            (is (= run-a-id (:run question-a-before)))
            (is (= run-b-id (:run question-b-before)))
            (is (= {:run run-a-id
                    :question question-a-id
                    :evaluation (get-in question-a-before
                                        [:evaluations 0 :evaluation-id])
                    :status :available}
                   (select-keys producer-a
                                [:run :question :evaluation :status])))
            (is (= {:run run-b-id
                    :question question-b-id
                    :evaluation (get-in question-b-before
                                        [:evaluations 0 :evaluation-id])
                    :status :available}
                   (select-keys producer-b
                                [:run :question :evaluation :status])))
            (is (not-any? #(= (:producer-id producer-b) (:producer-id %))
                          (producers question-a-before))
                "run B's Producer is absent from run A's Question-scoped catalog")
            (is (= :running (:lifecycle
                             (ontology/get-evolver-run ctx run-a-id))))
            (is (not= false (:answerable-by-landed-graph question-a-before)))
            (is (empty? (:interventions question-a-before)))
            (is (empty? (:interventions question-b-before)))
            (is (= :running (:status focal-a-before)))
            (is (= (get-in scenario-a [:run :execution-trace-id])
                   (:parent-tick-id focal-a-before)))
            (is (= {:run-id run-a-id
                    :dimension :cq-interventions
                    :amount 1
                    :execution-trace-id (:tick-id focal-a)}
                   (select-keys reservation
                                [:run-id :dimension :amount
                                 :execution-trace-id])))

            (let [result
                  (ontology/start-competency-question-intervention!
                   (assoc ctx
                          :ontology/before-intervention-start-append!
                          #(swap! append-path-calls inc)
                          :ontology/intervention-start-now
                          #(do (swap! clock-calls inc) (Instant/now)))
                   {:command/id (ownership/stable-uuid [seed-a :start])
                    :run-id run-a-id
                    :question-id question-a-id
                    :producer-id (:producer-id producer-b)
                    :reservation-id reservation-id
                    :execution-trace-id (:tick-id focal-a)})
                  question-a-after
                  (ontology/get-evolution-competency-question
                   ctx run-a-id question-a-id)
                  question-b-after
                  (ontology/get-evolution-competency-question
                   ctx run-b-id question-b-id)]
              (is (= ::anom/not-found (::anom/category result)) (pr-str result))
              (is (= (str "Competency-question Producer not found: "
                          (:producer-id producer-b))
                     (::anom/message result)))
              (is (= 0 @append-path-calls)
                  "Producer ownership fails before the append capability")
              (is (= 0 @clock-calls)
                  "Producer ownership fails before allocating a start time")
              (is (= start-events-before (intervention-start-events ctx))
                  "the rejected request appends no intervention-start event")
              (is (empty? (:interventions question-a-after)))
              (is (empty? (:interventions question-b-after)))
              (is (= (producers question-a-before)
                     (producers question-a-after))
                  "run A's catalog remains unchanged and unclaimed")
              (is (= (producers question-b-before)
                     (producers question-b-after))
                  "run B's catalog remains unchanged and unclaimed")
              (is (every? #(= :available (:status %))
                          (concat (producers question-a-after)
                                  (producers question-b-after))))
              (is (= :running
                     (:lifecycle (ontology/get-evolver-run ctx run-a-id))))
              (is (= :running
                     (:lifecycle (ontology/get-evolver-run ctx run-b-id))))
              (is (= :running (:status (orc/get-tick ctx (:tick-id focal-a)))))))
          (finally
            (#'integrity/release-held-focal-child! focal-a)
            (ownership/release-run! scenario-a)
            (ownership/release-run! scenario-b)))))))
