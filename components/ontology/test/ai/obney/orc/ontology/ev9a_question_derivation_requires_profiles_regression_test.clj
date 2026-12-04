(ns ai.obney.orc.ontology.ev9a-question-derivation-requires-profiles-regression-test
  "EV-9A propagation for rule-failure.DeriveCompetencyQuestions.1."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

(defn start-unreconciled-run! [ctx fixture ontology-id seed]
  (let [run-id (ownership/stable-uuid [seed :run])
        entered (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! ownership/run-gates assoc run-id
                 {:entered entered :release release})
        running
        (future
          (ontology/run-evolution!
           ctx {:command/id run-id :ontology-id ontology-id
                :goal "Derive only from durable Source profiles"
                :sources [p5/source] :budget p5/budget
                :retrieval-profile p5/retrieval-profile
                :mandatory-stages p5/mandatory-stages
                :max-container-extraction-attempts 3}))
        held? (.await entered 5 TimeUnit/SECONDS)
        linked? (h/settle-until!
                 #(uuid? (:execution-trace-id
                           (ontology/get-evolver-run ctx run-id)))
                 :timeout-ms 5000)
        run (ontology/get-evolver-run ctx run-id)
        derive-start
        (first
         (filter #(and (= :sheet/tree-tick-started (:event/type %))
                       (= (:execution-trace-id run) (:parent-tick-id %))
                       (= (:derive fixture) (:sheet-id %)))
                 (h/read-all-events ctx)))]
    {:run-id run-id :run run :derive-trace (:tick-id derive-start)
     :held? held? :linked? linked? :running running :release release}))

(defn stop-run! [{:keys [run-id running release]}]
  (.countDown ^CountDownLatch release)
  (deref running 10000 ::run-timeout)
  (swap! ownership/run-gates dissoc run-id))

(deftest question-derivation-requires-at-least-one-source-profile
  (testing "nonempty authored Questions cannot substitute for missing profile evidence"
    (h/with-async-test-context [ctx]
      (let [seed "missing-profiles"
            fixture (ownership/publish-fixtures! ctx seed {:profiles? false})
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A missing profile guard" :scope :custom}))
            scenario (start-unreconciled-run! ctx fixture ontology-id seed)]
        (try
          (let [trace-id (:derive-trace scenario)
                tick (orc/get-tick ctx trace-id)
                blackboard (orc/get-tick-blackboard ctx trace-id)
                before
                (filterv #(= trace-id (:execution-trace-id %))
                         (ownership/derived-events ctx))
                result
                (ontology/reconcile-derived-competency-questions!
                 ctx {:command/id (ownership/stable-uuid [seed :derive-command])
                      :run-id (:run-id scenario)
                      :execution-trace-id trace-id})
                after
                (filterv #(= trace-id (:execution-trace-id %))
                         (ownership/derived-events ctx))]
            (is (:held? scenario))
            (is (:linked? scenario))
            (is (= :running (:lifecycle (:run scenario))))
            (is (= [:completed :success]
                   [(:status tick) (:root-status tick)]))
            (is (= [p5/question-text]
                   (get-in blackboard [:competency-questions :value]))
                "the terminal child nonvacuously authored a valid Question")
            (is (not-any? #(contains? blackboard %)
                          [:profiles :source-profiles])
                "the public trace contains no Source-profile evidence")
            (is (empty? before))
            (is (= [true 0]
                   [(some? (::anom/category result)) (count after)])
                "missing profiles must reject before any Question fact lands"))
          (finally
            (stop-run! scenario)))))))
