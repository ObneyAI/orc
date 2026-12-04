(ns ai.obney.orc.ontology.ev5a-linked-terminal-contract-test
  "EV-5A propagated contract — a linked Evolution run reaches one immutable
   Terminal account only from a durable, cause-correlated ORC fact.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligations:
   - enum-comparable.EvolutionLifecycle
   - enum-comparable.EvolverOutcome
   - enum-comparable.EvolutionStage
   - enum-comparable.TerminationReason
   - enum-comparable.CancellationRequestStatus
   - entity-fields.EvolutionCancellationRequest
   - entity-optional.EvolutionCancellationRequest.resolved_at
   - rule-success.RequestRunningEvolutionCancellation
   - rule-failure.RequestRunningEvolutionCancellation.1 through .3
   - rule-success.ReconcileDurableEvolutionCancellation
   - rule-failure.ReconcileDurableEvolutionCancellation.1 through .6
   - rule-success.RejectUnlinkedEvolutionCancellation
   - rule-failure.RejectUnlinkedEvolutionCancellation.1 through .2
   - rule-success.RejectCancellationAfterExecutionFinished
   - rule-failure.RejectCancellationAfterExecutionFinished.1 through .4
   - rule-success.CancelEvolutionRun
   - rule-failure.CancelEvolutionRun.1 through .7
   - rule-success.RecordEvolutionCancellationLostRace
   - rule-failure.RecordEvolutionCancellationLostRace.1 through .6
   - rule-success.FailEvolutionOnExecutionTimeout
   - rule-failure.FailEvolutionOnExecutionTimeout.1 through .3
   - invariant.ExecutionTraceAndEvolutionRecordStayLinked"
  (:require [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

(def sources [{:type :csv :path "fixtures/ev5a.csv"}])
(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(defn terminal-noop [_] {:terminal-marker true})

(defn long-running-node [_]
  (Thread/sleep 5000)
  {:terminal-marker true})

(defn- public-var [symbol]
  (ns-resolve 'ai.obney.orc.ontology.interface symbol))

(defn- cancel-evolution! [ctx run-id]
  (if-let [cancel! (public-var 'cancel-evolution-run!)]
    (cancel! ctx {:run-id run-id :command/id (random-uuid)})
    {:ev5a/missing-public-boundary? true}))

(defn- publish-canonical! [ctx node-fn]
  (let [workflow
        (orc/workflow ontology/canonical-evolution-workflow-name
          (orc/blackboard
           {:evolution-run-id :uuid
            :ontology-id :uuid
            :goal :string
            :sources [:vector [:map [:type :keyword] [:path :string]]]
            :budget [:map [:limits [:vector [:map
                                             [:dimension :keyword]
                                             [:amount :int]
                                             [:enforcement :keyword]]]]]
            :retrieval-profile
            [:map [:name :string]
             [:signals [:vector [:map
                                 [:signal :keyword]
                                 [:requirement :keyword]]]]]
            :mandatory-stages [:set :keyword]
            :terminal-marker :boolean})
          (orc/code "terminal-boundary"
            :fn node-fn :reads [] :writes [:terminal-marker]))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply! ctx
                      (h/make-publish-version-command
                       sheet-id :description "EV-5A propagated fixture"))
    sheet-id))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-5A fixture " (random-uuid)) :scope :custom})))

(defn- request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Prove linked terminal accounting"
   :sources sources
   :budget {:limits [{:dimension :model-calls
                      :amount 2
                      :enforcement :enforced}]}
   :retrieval-profile {:name "default"
                       :signals [{:signal :graph-bfs
                                  :requirement :mandatory}]}
   :mandatory-stages mandatory-stages})

(defn- wait-for-linked-run [ctx run-id]
  (h/settle-until!
   #(some? (:execution-trace-id (ontology/get-evolver-run ctx run-id)))
   :timeout-ms 5000)
  (ontology/get-evolver-run ctx run-id))

(defn- run-events [ctx run-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :tags #{[:evolution-run run-id]}})))

(defn- events-of-type [ctx run-id event-type]
  (filterv #(= event-type (:event/type %)) (run-events ctx run-id)))

(defn- cleanup-tick! [ctx trace-id]
  (when-let [tick (and trace-id (orc/get-tick ctx trace-id))]
    (when-not (contains? #{:completed :cancelled} (:status tick))
      (orc/cancel! ctx trace-id))))

(deftest lifecycle-vocabulary-is-closed-and-export-is-a-stage
  (testing "the independent lifecycle fields do not overload stage or outcome"
    (is (m/validate schemas/evolution-stage :export))
    (is (not (m/validate schemas/evolution-stage :terminal)))
    (is (= [:survey :requirements :vocabulary :model :extraction :reconcile
            :axiom-tbox :validation :cq-evaluation :fragmentation-check :export]
           (vec (filter mandatory-stages
                        [:survey :requirements :vocabulary :model :extraction
                         :reconcile :axiom-tbox :validation :cq-evaluation
                         :fragmentation-check :export]))))))

(deftest linked-running-cancellation-is-confirmed-before-one-terminal-account
  (testing "caller intent, durable ORC cancellation, and domain terminal state agree"
    (h/with-async-test-context [ctx]
      (publish-canonical!
       ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            running-call (future (ontology/run-evolution! ctx (request ontology-id run-id)))
            linked (wait-for-linked-run ctx run-id)
            trace-id (:execution-trace-id linked)]
        (try
          (let [result (cancel-evolution! ctx run-id)
                settled? (h/settle-until!
                          #(= :terminal (:lifecycle
                                         (ontology/get-evolver-run ctx run-id)))
                          :timeout-ms 5000)
                run (ontology/get-evolver-run ctx run-id)
                tick (orc/get-tick ctx trace-id)
                requests (events-of-type
                          ctx run-id :ontology/evolution-cancellation-requested)
                terminals (events-of-type
                           ctx run-id :ontology/evolution-run-terminal)]
            (is (some? (public-var 'cancel-evolution-run!)))
            (is settled? (str result))
            (is (= trace-id (:execution-trace-id run)))
            (is (= :cancelled (:status tick)) "ORC is durably cancelled first")
            (is (= :terminal (:lifecycle run)))
            (is (= :cancelled (:outcome run)))
            (is (= :cancelled-by-caller (:termination-reason run)))
            (is (nil? (:failed-stage run)))
            (is (some? (:completed-at run)))
            (is (= 1 (count requests)) "one durable caller-cancellation cause")
            (is (= 1 (count terminals)) "one immutable terminal fact")
            (is (= :confirmed (get-in run [:cancellation-request :status])))
            (is (= :cancelled (:outcome result)))
            (is (not= ::caller-timeout (deref running-call 5000 ::caller-timeout))))
          (finally
            (cleanup-tick! ctx trace-id)
            (future-cancel running-call)))))))

(deftest unlinked-and-already-finished-runs-reject-cancellation-without-terminalising
  (testing "an unlinked run is retryable, while a finished trace wins the race"
    (h/with-async-test-context [ctx]
      (publish-canonical!
       ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/terminal-noop")
      (let [ontology-id (create-ontology! ctx)
            unlinked-id (random-uuid)
            crash-ctx (assoc ctx :ontology/evolution-dispatch-fn
                             (fn [& _]
                               (throw (ex-info "before durable dispatch" {}))))
            _ (try (ontology/run-evolution!
                    crash-ctx (request ontology-id unlinked-id))
                   (catch clojure.lang.ExceptionInfo _))
            unlinked-result (cancel-evolution! ctx unlinked-id)
            unlinked (ontology/get-evolver-run ctx unlinked-id)
            finished-id (random-uuid)
            execution (ontology/run-evolution! ctx (request ontology-id finished-id))
            finished-result (cancel-evolution! ctx finished-id)
            finished (ontology/get-evolver-run ctx finished-id)]
        (is (= :execution-not-linked (:reason unlinked-result)))
        (is (= :running (:lifecycle unlinked)))
        (is (nil? (:outcome unlinked)))
        (is (empty? (events-of-type
                     ctx unlinked-id :ontology/evolution-cancellation-requested)))
        (is (= :success (:status execution)))
        (is (= :execution-already-terminal (:reason finished-result)))
        (is (= :running (:lifecycle finished))
            "normal exit classification remains a separate cause-shaped step")
        (is (nil? (:outcome finished)))
        (is (empty? (events-of-type
                     ctx finished-id :ontology/evolution-run-terminal)))))))

(deftest cancellation-crash-window-reconciles-the-existing-request-and-trace
  (testing "retry after durable ORC cancellation never issues a second cause or terminal fact"
    (h/with-async-test-context [ctx]
      (publish-canonical!
       ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            running-call (future (ontology/run-evolution! ctx (request ontology-id run-id)))
            linked (wait-for-linked-run ctx run-id)
            trace-id (:execution-trace-id linked)
            interrupted-ctx
            (assoc ctx :ontology/evolution-cancel-fn
                   (fn [cancel-ctx cancel-trace-id]
                     (let [cancelled (orc/cancel! cancel-ctx cancel-trace-id)]
                       (throw (ex-info "after ORC cancellation, before domain terminal"
                                       {:cancelled cancelled})))))]
        (try
          (let [crashed? (try (cancel-evolution! interrupted-ctx run-id)
                              false
                              (catch clojure.lang.ExceptionInfo _ true))
                after-crash (ontology/get-evolver-run ctx run-id)
                retry (cancel-evolution! ctx run-id)
                run (ontology/get-evolver-run ctx run-id)]
            (is crashed?)
            (is (= :cancelled (:status (orc/get-tick ctx trace-id))))
            (is (= :running (:lifecycle after-crash)))
            (is (= :requested (get-in after-crash [:cancellation-request :status])))
            (is (= :terminal (:lifecycle run)) (str retry))
            (is (= :cancelled-by-caller (:termination-reason run)))
            (is (= 1 (count (events-of-type
                             ctx run-id :ontology/evolution-cancellation-requested))))
            (is (= 1 (count (events-of-type
                             ctx run-id :ontology/evolution-run-terminal)))))
          (finally
            (cleanup-tick! ctx trace-id)
            (future-cancel running-call)))))))

(deftest caller-wait-timeout-is-not-a-durable-execution-timeout
  (testing "joining caller may time out locally without cancelling or terminalising the run"
    (h/with-async-test-context [ctx]
      (publish-canonical!
       ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            dispatched (promise)
            crash-ctx
            (assoc ctx :ontology/evolution-dispatch-fn
                   (fn [& args]
                     (let [stream (apply orc/execute-stream args)]
                       (deliver dispatched stream)
                       (throw (ex-info "after dispatch, before link" {})))))
            _ (try (ontology/run-evolution! crash-ctx (request ontology-id run-id))
                   (catch clojure.lang.ExceptionInfo _))
            trace-id (:tick-id (deref dispatched 5000 nil))
            retry-ctx (assoc ctx :ontology/evolution-wait-timeout-ms 50)]
        (try
          (let [result (ontology/run-evolution! retry-ctx (request ontology-id run-id))
                run (ontology/get-evolver-run ctx run-id)
                tick (orc/get-tick ctx trace-id)]
            (is (= :timeout (:status result)))
            (is (= :caller-wait-timeout (:reason result)))
            (is (= :running (:lifecycle run)))
            (is (nil? (:outcome run)))
            (is (not= :cancelled (:status tick)))
            (is (empty? (events-of-type
                         ctx run-id :ontology/evolution-run-terminal))))
          (finally
            (cleanup-tick! ctx trace-id)))))))

(deftest durable-execution-timeout-is-failed-not-cancelled-by-caller
  (testing "the durable cancellation reason, not merely cancelled tick status, selects timeout"
    (h/with-async-test-context [ctx]
      (publish-canonical!
       ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            short-dispatch
            (fn [dispatch-ctx sheet-id inputs & options]
              (let [opts (apply hash-map options)
                    stream (orc/execute-stream dispatch-ctx sheet-id inputs
                                               :timeout-ms 20000
                                               :use-version (:use-version opts)
                                               :tick-id (:tick-id opts))
                    _ (cp/process-command
                       (assoc dispatch-ctx :command
                              {:command/id (random-uuid)
                               :command/timestamp (time/now)
                               :command/name :sheet/cancel-tick
                               :sheet-id sheet-id
                               :tick-id (:tick-id stream)
                               :reason "Execution timed out"}))
                    timeout-result (promise)]
                (deliver timeout-result {:status :timeout
                                         :error "Execution timed out"})
                (assoc stream :result timeout-result)))
            result (ontology/run-evolution!
                    (assoc ctx :ontology/evolution-dispatch-fn short-dispatch)
                    (request ontology-id run-id))
            run (ontology/get-evolver-run ctx run-id)
            trace-id (:execution-trace-id run)
            cancellation (first (filter #(and (= :sheet/tick-cancelled
                                                   (:event/type %))
                                                (= trace-id (:tick-id %)))
                                        (into []
                                              (es/read (:event-store ctx)
                                                       {:tenant-id (:tenant-id ctx)
                                                        :types #{:sheet/tick-cancelled}}))))]
        (is (= :timeout (:status result)))
        (is (= "Execution timed out" (:reason cancellation)))
        (is (= :terminal (:lifecycle run)))
        (is (= :failed (:outcome run)))
        (is (= :execution-timed-out (:termination-reason run)))
        (is (not= :cancelled-by-caller (:termination-reason run)))
        (is (= 1 (count (events-of-type
                         ctx run-id :ontology/evolution-run-terminal))))))))

(deftest the-first-terminal-account-is-immutable
  (testing "duplicate and competing late causes cannot rewrite terminal history"
    (h/with-async-test-context [ctx]
      (publish-canonical!
       ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            running-call (future (ontology/run-evolution! ctx (request ontology-id run-id)))
            linked (wait-for-linked-run ctx run-id)
            trace-id (:execution-trace-id linked)]
        (try
          (let [_ (cancel-evolution! ctx run-id)
                first-account (select-keys (ontology/get-evolver-run ctx run-id)
                                           [:lifecycle :outcome :termination-reason
                                            :failed-stage :completed-at])
                late (cancel-evolution! ctx run-id)
                final-account (select-keys (ontology/get-evolver-run ctx run-id)
                                           [:lifecycle :outcome :termination-reason
                                            :failed-stage :completed-at])]
            (is (= {:lifecycle :terminal
                    :outcome :cancelled
                    :termination-reason :cancelled-by-caller
                    :failed-stage nil}
                   (dissoc first-account :completed-at)))
            (is (some? (:completed-at first-account)))
            (is (= first-account final-account) (str late))
            (is (= :execution-already-terminal (:reason late)))
            (is (= 1 (count (events-of-type
                             ctx run-id :ontology/evolution-run-terminal)))))
          (finally
            (cleanup-tick! ctx trace-id)
            (future-cancel running-call)))))))
