(ns ai.obney.orc.ontology.ev9b-intervention-start-replay-conflict-regression-test
  "EV-9B public failure tracer for a changed immutable Start replay tuple."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.time Instant)
           (java.util.concurrent CountDownLatch TimeUnit)))

;; Propagated obligation:
;; - rule-failure.StartCompetencyQuestionIntervention.11
;;
;; The first Replay requires-clause is an alternative-rule discriminator: when
;; no stable Intervention exists, Start—not Replay—owns the same request trigger.
;; This tracer therefore isolates the second clause with a real existing stable
;; identity and exactly one changed immutable tuple coordinate.

(defonce ^:private focal-gates (atom {}))

(defn hold-replay-conflict-focal-child [{:keys [inputs]}]
  (let [{:keys [entered release]} (get @focal-gates (:gate-id inputs))]
    (when-not (and entered release)
      (throw (ex-info "EV-9B replay-conflict focal gate is not armed" {})))
    (.countDown ^CountDownLatch entered)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:released true}))

(defn- setup-start-scenario! [ctx seed]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name "EV-9B intervention replay conflict" :scope :custom}))
        run-budget
        (update p5/budget :limits conj
                {:dimension :cq-interventions
                 :amount 1
                 :enforcement :enforced})
        scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)
        evaluation-result
        (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
        question
        (ontology/get-evolution-competency-question
         ctx (:run-id scenario) (get-in scenario [:question :question-id]))]
    (assoc scenario
           :evaluation-result evaluation-result
           :question-view question
           :producer (first (get-in question [:evaluations 0 :producer-catalog
                                              :producers])))))

(defn- start-held-focal-child! [ctx scenario seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9b/intervention/replay-conflict/" seed)
           (orc/blackboard {:gate-id :uuid :released :boolean})
           (orc/code "hold replay-conflict focal child"
             :fn "ai.obney.orc.ontology.ev9b-intervention-start-replay-conflict-regression-test/hold-replay-conflict-focal-child"
             :reads [:gate-id]
             :writes [:released])))
        _ (ownership/publish! ctx sheet "EV-9B Start replay-conflict focal child")
        tick-id (ownership/stable-uuid [seed :focal-child])
        gate-id (ownership/stable-uuid [seed :focal-gate])
        entered (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! focal-gates assoc gate-id {:entered entered :release release})
        running
        (future
          (orc/execute ctx sheet {:gate-id gate-id}
                       :tick-id tick-id
                       :parent-tick-id (get-in scenario [:run :execution-trace-id])))]
    {:tick-id tick-id :gate-id gate-id :entered entered
     :release release :running running}))

(defn- release-held-focal-child! [{:keys [gate-id release running]}]
  (.countDown ^CountDownLatch release)
  (let [result (deref running 10000 ::focal-timeout)]
    (swap! focal-gates dissoc gate-id)
    result))

(deftest changed-execution-trace-replay-fails-closed
  (testing "one changed immutable coordinate cannot reuse a stable Intervention identity"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-changed-replay"
            scenario (setup-start-scenario! ctx seed)
            focal (start-held-focal-child! ctx scenario seed)]
        (try
          (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS)
              "the exact reserved focal child must be running")
          (let [reservation-id (ownership/stable-uuid [seed :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id (:run-id scenario)
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)})
                exact-command
                {:command/id (ownership/stable-uuid [seed :start-command])
                 :run-id (:run-id scenario)
                 :question-id (get-in scenario [:question :question-id])
                 :producer-id (:producer-id (:producer scenario))
                 :reservation-id reservation-id
                 :execution-trace-id (:tick-id focal)}
                started
                (ontology/start-competency-question-intervention!
                 ctx exact-command)]
            (is (nil? (::anom/category reservation)) (pr-str reservation))
            (is (nil? (::anom/category started)) (pr-str started))
            (is (h/settle-until!
                 #(= 1 (count
                        (:interventions
                         (ontology/get-evolution-competency-question
                          ctx (:run-id scenario)
                          (get-in scenario [:question :question-id])))))
                 :timeout-ms 5000))
            (let [append-path-calls (atom 0)
                  clock-calls (atom 0)
                  changed-command
                  (assoc exact-command
                         :command/id (ownership/stable-uuid [seed :changed-command])
                         :execution-trace-id
                         (ownership/stable-uuid [seed :changed-execution-trace]))
                  result
                  (ontology/start-competency-question-intervention!
                   (assoc ctx
                          :ontology/before-intervention-start-append!
                          #(swap! append-path-calls inc)
                          :ontology/intervention-start-now
                          #(do (swap! clock-calls inc) (Instant/now)))
                   changed-command)
                  question-after
                  (ontology/get-evolution-competency-question
                   ctx (:run-id scenario)
                   (get-in scenario [:question :question-id]))
                  start-events
                  (filter #(= :ontology/competency-question-intervention-started
                              (:event/type %))
                          (h/read-all-events ctx))]
              (is (= ::anom/conflict (::anom/category result)) (pr-str result))
              (is (= "Intervention identity conflicts with existing immutable facts"
                     (::anom/message result)))
              (is (= 0 @append-path-calls)
                  "rejection must occur before entering the append path")
              (is (= 0 @clock-calls)
                  "rejection must not allocate a replacement start time")
              (is (= 1 (count start-events)))
              (is (= 1 (count (:interventions question-after))))
              (is (= (:intervention-id started)
                     (get-in question-after [:interventions 0 :intervention-id])))
              (is (= (:tick-id focal)
                     (get-in question-after [:interventions 0 :execution-trace])))
              (is (= :claimed
                     (get-in question-after
                             [:evaluations 0 :producer-catalog :producers 0
                              :status])))))
          (finally
            (release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))
