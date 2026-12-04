(ns ai.obney.orc.ontology.ev5b-unlanded-source-requires-running-regression-test
  "DET-E2E-227 propagated failure-clause test for terminal Run redelivery.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligation:
   - rule-failure.FailRunOnUnlandedSource.1"
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev5b-terminal-exit-evaluation-dispatch-regression-test
             :as dispatch]
            [ai.obney.orc.ontology.ev5b-unlanded-source-exit-regression-test
             :as success]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

(def terminal-account-keys
  [:run-id :execution-trace-id :execution-id :lifecycle :outcome
   :termination-reason :failed-stage :completed-at])

(defn- events-of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- exit-classification-processors []
  (into []
        (filter (fn [[_ {:keys [topics]}]]
                  (contains? (set topics) success/dispatch-event)))
        @tp/processor-registry*))

(defn- start-exit-classification-processor! [ctx [_ config] deliveries]
  ;; Match the repository async harness for ordinary ontology processors. The
  ;; transparent observer runs inside Grain's delivery, delegates to the exact
  ;; registered handler, and retains its unmodified result; the test never
  ;; invokes the handler directly.
  (tp/start {:event-pubsub (:event-pubsub ctx)
             :topics (:topics config)
             :handler-fn
             (fn [processor-ctx]
               (let [run-id (get-in processor-ctx [:event :run-id])
                     run-at-delivery
                     (ontology/get-evolver-run processor-ctx run-id)
                     result ((:handler-fn config) processor-ctx)]
                 (swap! deliveries conj
                        {:event (:event processor-ctx)
                         :run-at-delivery run-at-delivery
                         :result result})
                 result))
             :context (dissoc ctx :processors)}))

(deftest terminal-run-rejects-redelivered-unlanded-source-classification
  (testing "FailRunOnUnlandedSource requires the projected Run to remain running"
    (let [ctx (h/create-async-test-context)
          cleanup-ctx (atom ctx)
          restarted-processor (atom nil)]
      (try
        (let [exit-processors (exit-classification-processors)]
          (is (= 1 (count exit-processors))
              (str "expected exactly one processor for " success/dispatch-event
                   ", found " (mapv first exit-processors)))
          (when (= 1 (count exit-processors))
            (#'dispatch/publish-canonical! ctx)
            (let [[processor-name processor-config] (first exit-processors)
                  ontology-id (#'dispatch/create-ontology! ctx)
                  run-id (random-uuid)
                  execution
                  (ontology/run-evolution!
                   ctx (#'dispatch/request ontology-id run-id))
                  evaluation (ontology/evaluate-evolution-exit! ctx run-id)
                  first-settled?
                  (h/settle-until!
                   #(= :terminal
                       (:lifecycle (ontology/get-evolver-run ctx run-id)))
                   :timeout-ms 5000)
                  history-before (vec (h/read-all-events ctx))
                  dispatches-before
                  (filterv #(and (= success/dispatch-event (:event/type %))
                                 (= run-id (:run-id %)))
                           history-before)
                  terminals-before
                  (filterv #(and (= success/terminal-event (:event/type %))
                                 (= run-id (:run-id %)))
                           history-before)
                  durable-dispatch (first dispatches-before)
                  first-terminal (first terminals-before)
                  projection-before (ontology/get-evolver-run ctx run-id)
                  trace-id (:execution-trace-id projection-before)
                  tick-before (orc/get-tick ctx trace-id)
                  history-ids-before (into #{} (map :event/id) history-before)
                  real-process-command cp/process-command
                  processor-deliveries (atom [])
                  classification-calls (atom [])]
              ;; Build on DET226's accepted public producer and first immutable
              ;; Terminal account before making this requires-clause false.
              (is (= :success (:status execution)))
              (is (nil? (::anom/category evaluation)) (pr-str evaluation))
              (is first-settled? "DET226 must reach its first Terminal account")
              (is (= 1 (count dispatches-before)) (pr-str dispatches-before))
              (is (= 1 (count terminals-before)) (pr-str terminals-before))
              (is (= {:run-id run-id
                      :execution-trace-id trace-id
                      :execution-id trace-id
                      :lifecycle :terminal
                      :outcome :partial
                      :termination-reason :unreconciled-source
                      :failed-stage nil
                      :completed-at (:completed-at first-terminal)}
                     (select-keys first-terminal terminal-account-keys)))
              (is (= (select-keys first-terminal terminal-account-keys)
                     (select-keys projection-before terminal-account-keys))
                  "the durable fact and public projection expose one exact account")
              (is (= :ontology/finalize-evaluated-evolution-exit processor-name)
                  "the public registry name and trigger topic select one processor")

              ;; Stop only the single public-topic consumer, restart its real
              ;; registry handler through Grain, then redeliver the exact stored
              ;; dispatch through Grain pub/sub. The transparent command-boundary
              ;; observation delegates unchanged and proves the handler was
              ;; reached while lifecycle=terminal; it is not a processor mock.
              (tp/stop (get-in ctx [:processors processor-name]))
              (reset! cleanup-ctx
                      (update ctx :processors dissoc processor-name))
              (with-redefs
                [cp/process-command
                 (fn [command-ctx]
                   (if (= :ontology/finalize-evolution-terminal
                          (get-in command-ctx [:command :command/name]))
                     (let [run-at-call
                           (ontology/get-evolver-run
                            command-ctx (get-in command-ctx [:command :run-id]))
                           command-result (real-process-command command-ctx)]
                       (swap! classification-calls conj
                              {:command (:command command-ctx)
                               :run-at-call run-at-call
                               :result command-result})
                       command-result)
                     (real-process-command command-ctx)))]
                (reset! restarted-processor
                        (start-exit-classification-processor!
                         @cleanup-ctx [processor-name processor-config]
                         processor-deliveries))
                (pubsub/pub (:event-pubsub ctx)
                            {:message
                             (assoc durable-dispatch
                                    :grain/tenant-id (:tenant-id ctx))})
                (let [reached?
                      (h/settle-until! #(= 1 (count @processor-deliveries))
                                       :timeout-ms 5000)
                      history-after (vec (h/read-all-events ctx))
                      history-delta
                      (filterv #(not (contains? history-ids-before (:event/id %)))
                               history-after)
                      terminals-after
                      (filterv #(and (= success/terminal-event (:event/type %))
                                     (= run-id (:run-id %)))
                               history-after)
                      projection-after (ontology/get-evolver-run ctx run-id)
                      tick-after (orc/get-tick ctx trace-id)
                      delivery (first @processor-deliveries)]
                  (is reached?
                      "the restarted real processor must receive the stored dispatch")
                  (is (= 1 (count @processor-deliveries))
                      (pr-str @processor-deliveries))
                  (is (= durable-dispatch (:event delivery))
                      "Grain delivers the exact persisted dispatch")
                  (is (= :terminal
                         (get-in delivery [:run-at-delivery :lifecycle]))
                      "the first requires clause is false at rule evaluation")
                  (is (empty? @classification-calls)
                      (str "a false requires clause must not dispatch Terminal: "
                           (pr-str @classification-calls)))
                  (is (empty? (remove #(= :grain/tx (:event/type %))
                                      history-delta))
                      "redelivery appends no domain fact")
                  (is (empty? history-delta)
                      (str "redelivery must add no domain fact or transaction: "
                           (pr-str history-delta)))
                  (is (empty? (events-of-type history-delta :grain/tx))
                      "redelivery appends neither a populated nor empty transaction")
                  (is (= history-before history-after)
                      "the complete ordered event history remains byte-equal")
                  (is (= 1 (count terminals-after)) (pr-str terminals-after))
                  (is (= first-terminal (first terminals-after))
                      "the exact first immutable Terminal account is retained")
                  (is (= projection-before projection-after)
                      "the complete public Run projection remains unchanged")
                  (is (= tick-before tick-after)
                      "the exact linked Tick remains unchanged"))))))
        (finally
          (when-let [processor @restarted-processor]
            (tp/stop processor))
          (h/stop-async-context @cleanup-ctx))))))
