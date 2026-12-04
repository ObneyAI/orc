(ns ai.obney.orc.ontology.ev9b-intervention-start-requires-running-run-regression-test
  "EV-9B public failure tracer for Start's running owning-run requirement."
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
;; - rule-failure.StartCompetencyQuestionIntervention.1

(defn- events-of-type [ctx event-type]
  (filterv #(= event-type (:event/type %)) (h/read-all-events ctx)))

(deftest terminal-owning-run-rejects-intervention-start
  (testing "a terminal run cannot start work even when every other Start fact remains eligible"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-requires-running-run"
            scenario (#'integrity/setup-start-scenario! ctx seed)
            focal (#'integrity/start-held-focal-child! ctx scenario seed)]
        (try
          (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS)
              "the exact focal child must be durably running")
          (let [reservation-id (ownership/stable-uuid [seed :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id (:run-id scenario)
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)})
                question-before
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) (get-in scenario [:question :question-id]))
                producer-before
                (get-in question-before
                        [:evaluations 0 :producer-catalog :producers 0])]
            (is (nil? (::anom/category reservation)) (pr-str reservation))
            (is (= :running (:lifecycle
                             (ontology/get-evolver-run ctx (:run-id scenario)))))
            (is (= :running (:status (orc/get-tick ctx (:tick-id focal)))))
            (is (= :available (:status producer-before)))
            (is (not= false (:answerable-by-landed-graph question-before)))
            (is (and
                 (= (:run-id scenario) (:run question-before))
                 (= (:run-id scenario) (:run producer-before))
                 (= (:question-id question-before) (:question producer-before))
                 (= (get-in question-before [:evaluations 0 :evaluation-id])
                    (:evaluation producer-before))
                 (= (get-in scenario [:run :execution-trace-id])
                    (:parent-tick-id (orc/get-tick ctx (:tick-id focal))))
                 (empty? (:interventions question-before)))
                "every non-lifecycle Start relationship and single-use guard is eligible")
            (is (= {:run-id (:run-id scenario)
                    :dimension :cq-interventions
                    :amount 1
                    :execution-trace-id (:tick-id focal)}
                   (select-keys reservation
                                [:run-id :dimension :amount
                                 :execution-trace-id])))

            (let [cancelled
                  (ontology/cancel-evolution-run!
                   ctx {:command/id (ownership/stable-uuid [seed :cancel-run])
                        :run-id (:run-id scenario)})]
              (is (nil? (::anom/category cancelled)) (pr-str cancelled))
              (is (= :cancelled (:outcome cancelled)) (pr-str cancelled)))

            (is (h/settle-until!
                 #(= :terminal
                     (:lifecycle
                      (ontology/get-evolver-run ctx (:run-id scenario))))
                 :timeout-ms 5000))
            (let [terminal-run
                  (ontology/get-evolver-run ctx (:run-id scenario))
                  focal-after-terminal
                  (orc/get-tick ctx (:tick-id focal))
                  before-start-events
                  (events-of-type
                   ctx :ontology/competency-question-intervention-started)
                  append-path-calls (atom 0)
                  clock-calls (atom 0)
                  result
                  (ontology/start-competency-question-intervention!
                   (assoc ctx
                          :ontology/before-intervention-start-append!
                          #(swap! append-path-calls inc)
                          :ontology/intervention-start-now
                          #(do (swap! clock-calls inc) (Instant/now)))
                   {:command/id (ownership/stable-uuid [seed :start])
                    :run-id (:run-id scenario)
                    :question-id (get-in scenario [:question :question-id])
                    :producer-id (:producer-id producer-before)
                    :reservation-id reservation-id
                    :execution-trace-id (:tick-id focal)})
                  question-after
                  (ontology/get-evolution-competency-question
                   ctx (:run-id scenario)
                   (get-in scenario [:question :question-id]))
                  after-start-events
                  (events-of-type
                   ctx :ontology/competency-question-intervention-started)]
              (is (= :terminal (:lifecycle terminal-run)))
              (is (= :cancelled (:outcome terminal-run)))
              (is (= :running (:status focal-after-terminal))
                  "the exact reserved focal child stays eligible, isolating only run lifecycle")
              (is (= ::anom/conflict (::anom/category result)) (pr-str result))
              (is (= "Intervention start facts are not currently eligible"
                     (::anom/message result)))
              (is (= 0 @append-path-calls)
                  "the terminal precondition rejects before the append path")
              (is (= 0 @clock-calls)
                  "the rejected Start does not allocate a start time")
              (is (= before-start-events after-start-events)
                  "the rejected Start appends no intervention event")
              (is (empty? (:interventions question-after)))
              (is (= :available
                     (get-in question-after
                             [:evaluations 0 :producer-catalog :producers 0
                              :status])))))
          (finally
            (#'integrity/release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))
