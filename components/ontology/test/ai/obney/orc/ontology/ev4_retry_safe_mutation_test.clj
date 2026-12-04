(ns ai.obney.orc.ontology.ev4-retry-safe-mutation-test
  "EV-4 regression for the durable crash window between ORC dispatch and the
   Evolution record's execution-trace link."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

(defn record-execution [_]
  {:execution-marker "executed-once"})

(defn- publish-canonical! [ctx]
  (let [workflow
        (orc/workflow ontology/canonical-evolution-workflow-name
          (orc/blackboard
           {:evolution-run-id :uuid
            :ontology-id :uuid
            :goal :string
            :sources [:vector [:map [:type :keyword] [:path :string]]]
            :budget [:map
                     [:limits [:vector
                               [:map
                                [:dimension :keyword]
                                [:amount :int]
                                [:enforcement :keyword]]]]]
            :retrieval-profile
            [:map
             [:name :string]
             [:signals [:vector
                        [:map
                         [:signal :keyword]
                         [:requirement :keyword]]]]]
            :mandatory-stages [:set :keyword]
            :execution-marker :string})
          (orc/code "record-execution"
            :fn "ai.obney.orc.ontology.ev4-retry-safe-mutation-test/record-execution"
            :reads []
            :writes [:execution-marker]))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply! ctx
                      (h/make-publish-version-command
                       sheet-id :description "EV-4 retry-safe fixture"))
    sheet-id))

(defn- request [ontology-id command-id]
  {:command/id command-id
   :ontology-id ontology-id
   :goal "Prove retry-safe canonical dispatch"
   :sources [{:type :csv :path "fixtures/retry-safe.csv"}]
   :budget {:limits [{:dimension :model-calls
                      :amount 2
                      :enforcement :enforced}]}
   :retrieval-profile {:name "default"
                       :signals [{:signal :graph-bfs
                                  :requirement :mandatory}]}
   :mandatory-stages #{:survey}})

(deftest retry-after-interruption-between-dispatch-and-link-reuses-one-execution
  (testing "a retry links and reads the already-dispatched tick instead of forking"
    (h/with-async-test-context [ctx]
      (publish-canonical! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name "EV-4 retry-safe fixture" :scope :custom}))
            command-id (random-uuid)
            original-request (request ontology-id command-id)
            dispatch-count (atom 0)
            dispatch-then-interrupt
            (fn [& args]
              (let [attempt (swap! dispatch-count inc)
                    dispatched (apply orc/execute-stream args)]
                (if (= 1 attempt)
                  (throw (ex-info "simulated process interruption after dispatch"
                                  {:tick-id (:tick-id dispatched)}))
                  dispatched)))
            crash-ctx (assoc ctx :ontology/evolution-dispatch-fn
                             dispatch-then-interrupt)
            crashed? (try
                       (ontology/run-evolution!
                        crash-ctx original-request)
                       false
                       (catch clojure.lang.ExceptionInfo _ true))
            unlinked (ontology/get-evolver-run ctx command-id)
            retry-result (ontology/run-evolution!
                          crash-ctx
                          (assoc original-request
                                 :goal "conflicting retry payload must be ignored"))
            linked (ontology/get-evolver-run ctx command-id)
            trace-id (:trace-id retry-result)]
        (is crashed? "the harness interrupts only after durable ORC dispatch")
        (is (= command-id (:run-id unlinked)))
        (is (nil? (:execution-trace-id unlinked))
            "the reproduced crash window leaves the Grain run unlinked")
        (is (= 1 @dispatch-count)
            "retry must not dispatch a second ORC execution")
        (is (= command-id (:run-id retry-result)))
        (is (= :success (:status retry-result)))
        (is (= "executed-once" (get-in retry-result [:outputs :execution-marker])))
        (is (= "Prove retry-safe canonical dispatch"
               (get-in retry-result [:outputs :goal]))
            "request identity preserves the originally accepted durable input")
        (is (= trace-id (:execution-trace-id linked)))
        (is (= trace-id (:execution-id linked)))
        (is (h/settle-until!
             #(= 1
                 (count
                  (get-in (h/run-query ctx {:query/name :sheet/get-trace-family
                                             :trace-id trace-id})
                          [:query/result :traces]))))
            "the linked family contains one root trace and no fork")))))

(deftest retry-after-interruption-before-dispatch-uses-the-accepted-run-input
  (testing "an unlinked run with no tick resumes from its durable accepted input"
    (h/with-async-test-context [ctx]
      (publish-canonical! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name "EV-4 pre-dispatch retry fixture" :scope :custom}))
            command-id (random-uuid)
            original-request (request ontology-id command-id)
            dispatch-count (atom 0)
            interrupt-then-dispatch
            (fn [& args]
              (if (= 1 (swap! dispatch-count inc))
                (throw (ex-info "simulated interruption before dispatch" {}))
                (apply orc/execute-stream args)))
            crash-ctx (assoc ctx :ontology/evolution-dispatch-fn
                             interrupt-then-dispatch)
            crashed? (try
                       (ontology/run-evolution! crash-ctx original-request)
                       false
                       (catch clojure.lang.ExceptionInfo _ true))
            retry-result
            (ontology/run-evolution!
             crash-ctx
             (assoc original-request
                    :goal "conflicting retry payload must be ignored"))]
        (is crashed?)
        (is (= 2 @dispatch-count)
            "only the retry reaches durable ORC dispatch")
        (is (= :success (:status retry-result)))
        (is (= "Prove retry-safe canonical dispatch"
               (get-in retry-result [:outputs :goal]))
            "the accepted Grain record, not the retry payload, seeds execution")
        (is (= (:trace-id retry-result)
               (:execution-trace-id
                (ontology/get-evolver-run ctx command-id))))))))

(deftest trace-link-requires-an-actual-started-orc-execution
  (testing "a caller cannot attach an invented execution identity to a run"
    (h/with-async-test-context [ctx]
      (publish-canonical! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name "EV-4 trace-link fixture" :scope :custom}))
            command-id (random-uuid)
            crash-ctx
            (assoc ctx :ontology/evolution-dispatch-fn
                   (fn [& _]
                     (throw (ex-info "simulated interruption before dispatch" {}))))
            _ (try
                (ontology/run-evolution!
                 crash-ctx (request ontology-id command-id))
                (catch clojure.lang.ExceptionInfo _))
            invented-trace-id (random-uuid)
            link-result
            (cp/process-command
             (assoc ctx :command
                    {:command/name :ontology/link-evolution-execution
                     :command/id (random-uuid)
                     :command/timestamp (time/now)
                     :run-id command-id
                     :execution-trace-id invented-trace-id
                     :execution-id invented-trace-id}))]
        (is (some? (::anom/category link-result))
            "the trace must already exist in ORC's tick projection")
        (is (nil? (:execution-trace-id
                   (ontology/get-evolver-run ctx command-id))))))))

(deftest trace-link-rejects-an-existing-unrelated-orc-execution
  (testing "an Evolution run cannot claim another real same-tenant ORC tick"
    (h/with-async-test-context [ctx]
      (publish-canonical! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name "EV-4 unrelated-trace fixture" :scope :custom}))
            command-id (random-uuid)
            crash-ctx
            (assoc ctx :ontology/evolution-dispatch-fn
                   (fn [& _]
                     (throw (ex-info "simulated interruption before dispatch" {}))))
            _ (try
                (ontology/run-evolution!
                 crash-ctx (request ontology-id command-id))
                (catch clojure.lang.ExceptionInfo _))
            unrelated
            (orc/workflow "unrelated/ev4-trace-link"
              (orc/blackboard {:execution-marker :string})
              (orc/code "unrelated"
                :fn "ai.obney.orc.ontology.ev4-retry-safe-mutation-test/record-execution"
                :reads []
                :writes [:execution-marker]))
            unrelated-id (orc/build-workflow! ctx unrelated)
            unrelated-result (orc/execute ctx unrelated-id {})
            unrelated-trace-id (:trace-id unrelated-result)
            link-result
            (cp/process-command
             (assoc ctx :command
                    {:command/name :ontology/link-evolution-execution
                     :command/id (random-uuid)
                     :command/timestamp (time/now)
                     :run-id command-id
                     :execution-trace-id unrelated-trace-id
                     :execution-id unrelated-trace-id}))]
        (is (= :success (:status unrelated-result)))
        (is (some? (::anom/category link-result))
            "a real tick without this Evolution run identity must be rejected")
        (is (nil? (:execution-trace-id
                   (ontology/get-evolver-run ctx command-id))))))))

(deftest simultaneous-identical-starts-converge-on-one-run-pass-and-execution
  (testing "concurrent retries cannot duplicate Source passes or strand a caller"
    (h/with-async-test-context [ctx]
      (publish-canonical! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name "EV-4 concurrent-start fixture" :scope :custom}))
            command-id (random-uuid)
            accepted-request (request ontology-id command-id)
            start-gate (promise)
            first-dispatch-entered (promise)
            release-first-dispatch (promise)
            dispatch-arrivals (atom 0)
            synchronized-dispatch
            (fn [& args]
              (when (= 1 (swap! dispatch-arrivals inc))
                (deliver first-dispatch-entered true)
                @release-first-dispatch)
              (apply orc/execute-stream args))
            concurrent-ctx
            (assoc ctx :ontology/evolution-dispatch-fn synchronized-dispatch)
            caller (fn []
                     @start-gate
                     (ontology/run-evolution! concurrent-ctx accepted-request))
            first-call (future (caller))
            second-call (future (caller))]
        (deliver start-gate true)
        (is (= true (deref first-dispatch-entered 5000 ::dispatch-timeout))
            "one caller reaches the public dispatch seam")
        ;; Give the competing caller a bounded opportunity to observe or race
        ;; the accepted durable run. Correctness must not require it to dispatch.
        (loop [remaining 100]
          (when (and (pos? remaining)
                     (< @dispatch-arrivals 2)
                     (< (count (ontology/get-source-passes ctx command-id)) 2))
            (Thread/sleep 10)
            (recur (dec remaining))))
        (deliver release-first-dispatch true)
        (let [first-result (deref first-call 15000 ::caller-timeout)
              second-result (deref second-call 15000 ::caller-timeout)
              run (ontology/get-evolver-run ctx command-id)
              passes (ontology/get-source-passes ctx command-id)]
          (future-cancel first-call)
          (future-cancel second-call)
          (is (map? first-result) (str "first caller completes: " first-result))
          (is (map? second-result) (str "second caller completes: " second-result))
          (is (= :success (:status first-result)))
          (is (= :success (:status second-result)))
          (is (= (:trace-id first-result) (:trace-id second-result)))
          (is (= (:trace-id first-result) (:execution-trace-id run)))
          (is (= 1 (count passes))
              "one requested Source has one producer-owned Source pass")
          (is (= 1
                 (count
                  (get-in (h/run-query
                           ctx {:query/name :sheet/get-trace-family
                                :trace-id (:trace-id first-result)})
                          [:query/result :traces])))
              "the retry pair owns one root execution"))))))
