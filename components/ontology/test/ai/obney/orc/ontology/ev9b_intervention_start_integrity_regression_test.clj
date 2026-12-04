(ns ai.obney.orc.ontology.ev9b-intervention-start-integrity-regression-test
  "EV-9B public-boundary regressions for intervention-start integrity."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

(defonce ^:private focal-gates (atom {}))

(defn hold-focal-child [{:keys [inputs]}]
  (let [{:keys [entered release]} (get @focal-gates (:gate-id inputs))]
    (when-not (and entered release)
      (throw (ex-info "EV-9B integrity focal gate is not armed" {})))
    (.countDown ^CountDownLatch entered)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:released true}))

(defn- setup-start-scenario! [ctx seed]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name "EV-9B intervention integrity" :scope :custom}))
        run-budget
        (update p5/budget :limits conj
                {:dimension :cq-interventions
                 :amount 2
                 :enforcement :enforced})
        scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)
        evaluation-result
        (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
        question
        (ontology/get-evolution-competency-question
         ctx (:run-id scenario) (get-in scenario [:question :question-id]))]
    (assoc scenario
           :fixture fixture
           :ontology-id ontology-id
           :evaluation-result evaluation-result
           :question-view question
           :producer (first (get-in question [:evaluations 0 :producer-catalog
                                              :producers])))))

(defn- start-held-focal-child! [ctx scenario seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9b/intervention/integrity/" seed)
           (orc/blackboard {:gate-id :uuid :released :boolean})
           (orc/code "hold exact focal child"
             :fn "ai.obney.orc.ontology.ev9b-intervention-start-integrity-regression-test/hold-focal-child"
             :reads [:gate-id]
             :writes [:released])))
        _ (ownership/publish! ctx sheet "EV-9B start integrity focal child")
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
    {:sheet sheet :tick-id tick-id :gate-id gate-id
     :entered entered :release release :running running}))

(defn- release-held-focal-child! [{:keys [gate-id release running]}]
  (.countDown ^CountDownLatch release)
  (let [result (deref running 10000 ::focal-timeout)]
    (swap! focal-gates dissoc gate-id)
    result))

(defn- record-next-evaluation! [ctx scenario seed]
  (let [trace-id (ownership/stable-uuid [seed :newer-evaluation])
        executed
        (orc/execute
         ctx (get-in scenario [:fixture :evaluation])
         {:ontology-id (:ontology-id scenario)
          :question-text (get-in scenario [:question :question])}
         :tick-id trace-id
         :parent-tick-id (get-in scenario [:run :execution-trace-id]))
        result
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id (ownership/stable-uuid [seed :newer-evaluation-command])
              :run-id (:run-id scenario)
              :question-id (get-in scenario [:question :question-id])
              :execution-trace-id trace-id})]
    {:trace-id trace-id :executed executed :result result}))

(deftest intervention-start-requires-a-tenant-scoped-context
  (testing "the public wrapper denies tenantless calls before command dispatch"
    (is (= {::anom/category ::anom/forbidden
            ::anom/message "A tenant-scoped context is required"}
           (ontology/start-competency-question-intervention!
            {}
            {:command/id (random-uuid)
             :run-id (random-uuid)
             :question-id (random-uuid)
             :producer-id (random-uuid)
             :reservation-id (random-uuid)
             :execution-trace-id (random-uuid)})))))

(deftest intervention-start-uses-the-injected-start-time
  (testing "the injected instant is serialized into the durable event and public projection"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-injected-time"
            fixed-instant (java.time.Instant/parse "2042-05-06T07:08:09.123456Z")
            expected-started-at (str fixed-instant)
            scenario (setup-start-scenario! ctx seed)
            focal (start-held-focal-child! ctx scenario seed)]
        (try
          (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS))
          (let [reservation-id (ownership/stable-uuid [seed :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id (:run-id scenario)
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)})
                started
                (ontology/start-competency-question-intervention!
                 (assoc ctx :ontology/intervention-start-now
                        (constantly fixed-instant))
                 {:command/id (ownership/stable-uuid [seed :start])
                  :run-id (:run-id scenario)
                  :question-id (get-in scenario [:question :question-id])
                  :producer-id (:producer-id (:producer scenario))
                  :reservation-id reservation-id
                  :execution-trace-id (:tick-id focal)})]
            (is (nil? (::anom/category reservation)) (pr-str reservation))
            (is (nil? (::anom/category started)) (pr-str started))
            (is
             (h/settle-until!
              #(some (fn [intervention]
                       (= (:intervention-id started)
                          (:intervention-id intervention)))
                     (:interventions
                      (ontology/get-evolution-competency-question
                       ctx (:run-id scenario)
                       (get-in scenario [:question :question-id]))))
              :timeout-ms 5000))
            (let [durable-event
                  (some #(when (and
                                (= :ontology/competency-question-intervention-started
                                   (:event/type %))
                                (= (:intervention-id started)
                                   (:intervention-id %)))
                           %)
                        (h/read-all-events ctx))
                  projected-intervention
                  (some #(when (= (:intervention-id started)
                                  (:intervention-id %))
                           %)
                        (:interventions
                         (ontology/get-evolution-competency-question
                          ctx (:run-id scenario)
                          (get-in scenario [:question :question-id]))))]
              (is (= expected-started-at (:started-at durable-event)))
              (is (= expected-started-at
                     (:started-at projected-intervention)))))
          (finally
            (release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))

(deftest focal-child-cancellation-after-eligibility-read-prevents-start
  (testing "an exact focal child becoming terminal before append invalidates start"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-cancel-cas"
            scenario (setup-start-scenario! ctx seed)
            focal (start-held-focal-child! ctx scenario seed)]
        (try
          (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS)
              "the exact focal child must be durably running")
          (let [reservation-id
                (ownership/stable-uuid [seed :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id (:run-id scenario)
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)})
                command-entered (CountDownLatch. 1)
                command-release (CountDownLatch. 1)
                paused-ctx
                (assoc ctx :ontology/before-intervention-start-append!
                       (fn []
                         (.countDown command-entered)
                         (.await command-release 30 TimeUnit/SECONDS)))
                call
                (future
                  (ontology/start-competency-question-intervention!
                   paused-ctx
                   {:command/id (ownership/stable-uuid [seed :start])
                    :run-id (:run-id scenario)
                    :question-id (get-in scenario [:question :question-id])
                    :producer-id (:producer-id (:producer scenario))
                    :reservation-id reservation-id
                    :execution-trace-id (:tick-id focal)}))]
            (try
              (is (nil? (::anom/category reservation)) (pr-str reservation))
              (is (.await command-entered 5 TimeUnit/SECONDS)
                  "start must pause after reading eligibility and before CAS")
              (is (= {:cancelled [(:tick-id focal)]}
                     (orc/cancel! ctx (:tick-id focal))))
              (h/settle-until!
               #(= :cancelled (:status (orc/get-tick ctx (:tick-id focal))))
               :timeout-ms 5000)
              (.countDown command-release)
              (let [result (deref call 10000 ::command-timeout)
                    question-after
                    (ontology/get-evolution-competency-question
                     ctx (:run-id scenario)
                     (get-in scenario [:question :question-id]))]
                (is (= ::anom/conflict (::anom/category result)) (pr-str result))
                (is (empty? (:interventions question-after)))
                (is (= :available
                       (get-in question-after
                               [:evaluations 0 :producer-catalog :producers 0
                                :status]))))
              (finally
                (.countDown command-release))))
          (finally
            (release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))

;; Allium: rule-failure.StartCompetencyQuestionIntervention.6
(deftest newer-baseline-evaluation-after-eligibility-read-prevents-start
  (testing "the baseline evaluation must still be latest in the append snapshot"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-evaluation-cas"
            scenario (setup-start-scenario! ctx seed)
            focal (start-held-focal-child! ctx scenario seed)]
        (try
          (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS))
          (let [reservation-id (ownership/stable-uuid [seed :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id (:run-id scenario)
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)})
                baseline-id
                (get-in scenario [:question-view :evaluations 0 :evaluation-id])
                command-entered (CountDownLatch. 1)
                command-release (CountDownLatch. 1)
                call
                (future
                  (ontology/start-competency-question-intervention!
                   (assoc ctx :ontology/before-intervention-start-append!
                          (fn []
                            (.countDown command-entered)
                            (.await command-release 30 TimeUnit/SECONDS)))
                   {:command/id (ownership/stable-uuid [seed :start])
                    :run-id (:run-id scenario)
                    :question-id (get-in scenario [:question :question-id])
                    :producer-id (:producer-id (:producer scenario))
                    :reservation-id reservation-id
                    :execution-trace-id (:tick-id focal)}))]
            (try
              (is (nil? (::anom/category reservation)) (pr-str reservation))
              (is (.await command-entered 5 TimeUnit/SECONDS)
                  "start must expose the deterministic post-read race point")
              (let [{:keys [executed result]} (record-next-evaluation!
                                               ctx scenario seed)
                    question-with-newer-baseline
                    (ontology/get-evolution-competency-question
                     ctx (:run-id scenario)
                     (get-in scenario [:question :question-id]))
                    newer-id (get-in question-with-newer-baseline
                                     [:evaluations 1 :evaluation-id])]
                (is (= :success (:status executed)) (pr-str executed))
                (is (nil? (::anom/category result)) (pr-str result))
                (is (= 2 (count (:evaluations question-with-newer-baseline))))
                (is (not= baseline-id newer-id)))
              (.countDown command-release)
              (let [result (deref call 10000 ::command-timeout)
                    question-after
                    (ontology/get-evolution-competency-question
                     ctx (:run-id scenario)
                     (get-in scenario [:question :question-id]))]
                (is (= ::anom/conflict (::anom/category result)) (pr-str result))
                (is (empty? (:interventions question-after)))
                (is (= :available
                       (get-in question-after
                               [:evaluations 0 :producer-catalog :producers 0
                                :status]))))
              (finally
                (.countDown command-release))))
          (finally
            (release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))

(deftest focal-child-completion-after-eligibility-read-prevents-start
  (testing "ordinary focal completion is terminal in the same append snapshot"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-start-completion-cas"
            scenario (setup-start-scenario! ctx seed)
            focal (start-held-focal-child! ctx scenario seed)]
        (try
          (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS))
          (let [reservation-id (ownership/stable-uuid [seed :reservation])
                reservation
                (ontology/reserve-evolution-budget!
                 ctx {:command/id reservation-id
                      :run-id (:run-id scenario)
                      :dimension :cq-interventions
                      :amount 1
                      :execution-trace-id (:tick-id focal)})
                command-entered (CountDownLatch. 1)
                command-release (CountDownLatch. 1)
                call
                (future
                  (ontology/start-competency-question-intervention!
                   (assoc ctx :ontology/before-intervention-start-append!
                          (fn []
                            (.countDown command-entered)
                            (.await command-release 30 TimeUnit/SECONDS)))
                   {:command/id (ownership/stable-uuid [seed :start])
                    :run-id (:run-id scenario)
                    :question-id (get-in scenario [:question :question-id])
                    :producer-id (:producer-id (:producer scenario))
                    :reservation-id reservation-id
                    :execution-trace-id (:tick-id focal)}))]
            (try
              (is (nil? (::anom/category reservation)) (pr-str reservation))
              (is (.await command-entered 5 TimeUnit/SECONDS))
              (is (not= ::focal-timeout (release-held-focal-child! focal)))
              (h/settle-until!
               #(= :completed (:status (orc/get-tick ctx (:tick-id focal))))
               :timeout-ms 5000)
              (is (some #(and (= :sheet/tree-tick-completed (:event/type %))
                              (= (:tick-id focal) (:tick-id %)))
                        (h/read-all-events ctx)))
              (.countDown command-release)
              (let [result (deref call 10000 ::command-timeout)
                    question-after
                    (ontology/get-evolution-competency-question
                     ctx (:run-id scenario)
                     (get-in scenario [:question :question-id]))]
                (is (= ::anom/conflict (::anom/category result)) (pr-str result))
                (is (empty? (:interventions question-after)))
                (is (= :available
                       (get-in question-after
                               [:evaluations 0 :producer-catalog :producers 0
                                :status]))))
              (finally
                (.countDown command-release))))
          (finally
            (release-held-focal-child! focal)
            (ownership/release-run! scenario)))))))
