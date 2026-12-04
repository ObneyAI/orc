(ns ai.obney.orc.ontology.ev9b-intervention-start-replay-regression-test
  "EV-9B public success tracer for stable intervention identity at Start replay."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

;; Propagated obligation:
;; - rule-success.ReplayCompetencyQuestionIntervention
;;
;; The stable entity-identity guard prevents a second Intervention creation.
;; At the public command boundary an exact immutable-tuple retry is absorbed as
;; a successful no-op; changed identity facts remain a conflict in a later
;; tracer.

(defonce ^:private focal-gates (atom {}))

(defn hold-focal-child [{:keys [inputs]}]
  (let [{:keys [entered release]} (get @focal-gates (:gate-id inputs))]
    (when-not (and entered release)
      (throw (ex-info "EV-9B replay focal gate is not armed" {})))
    (.countDown ^CountDownLatch entered)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:released true}))

(defn- setup-start-scenario! [ctx seed]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name "EV-9B intervention replay" :scope :custom}))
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
         (orc/workflow (str "ev9b/intervention/replay/" seed)
           (orc/blackboard {:gate-id :uuid :released :boolean})
           (orc/code "hold exact focal child"
             :fn "ai.obney.orc.ontology.ev9b-intervention-start-replay-regression-test/hold-focal-child"
             :reads [:gate-id]
             :writes [:released])))
        _ (ownership/publish! ctx sheet "EV-9B Start replay focal child")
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

(defn- release-held-focal-child!
  [{:keys [gate-id release running]}]
  (.countDown ^CountDownLatch release)
  (let [result (deref running 10000 ::focal-timeout)]
    (swap! focal-gates dissoc gate-id)
    result))

(deftest exact-start-replay-is-a-successful-no-op
  (testing "stable Intervention identity absorbs the exact public retry"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-exact-replay"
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
                command
                {:command/id (ownership/stable-uuid [seed :start-command])
                 :run-id (:run-id scenario)
                 :question-id (get-in scenario [:question :question-id])
                 :producer-id (:producer-id (:producer scenario))
                 :reservation-id reservation-id
                 :execution-trace-id (:tick-id focal)}
                first-result
                (ontology/start-competency-question-intervention! ctx command)]
            (is (nil? (::anom/category reservation)) (pr-str reservation))
            (is (nil? (::anom/category first-result)) (pr-str first-result))
            (is (h/settle-until!
                 #(= 1 (count
                        (:interventions
                         (ontology/get-evolution-competency-question
                          ctx (:run-id scenario)
                          (get-in scenario [:question :question-id])))))
                 :timeout-ms 5000))
            (let [before
                  (ontology/get-evolution-competency-question
                   ctx (:run-id scenario)
                   (get-in scenario [:question :question-id]))
                  intervention-before (first (:interventions before))
                  replay
                  (ontology/start-competency-question-intervention! ctx command)
                  after
                  (ontology/get-evolution-competency-question
                   ctx (:run-id scenario)
                   (get-in scenario [:question :question-id]))
                  start-events
                  (filter #(= :ontology/competency-question-intervention-started
                              (:event/type %))
                          (h/read-all-events ctx))]
              ;; Assertion-level RED: the current command re-enters eligibility
              ;; and reports the now-claimed Producer as a conflict.
              (is (nil? (::anom/category replay)) (pr-str replay))
              (is (= (:intervention-id first-result)
                     (:intervention-id replay)))
              (is (empty? (:events replay)) (pr-str (:events replay)))
              (is (= [intervention-before] (:interventions after)))
              (is (= :claimed
                     (get-in after
                             [:evaluations 0 :producer-catalog :producers 0
                              :status])))
              (is (= 1 (count start-events))
                  "the retry must not append a duplicate Intervention")))
          (finally
            (release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))
