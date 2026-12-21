(ns ai.obney.orc.orc-service.map-each-recovery-test
  "DET-E2E-274: durable map-each recovery across lost process coordination."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.orc.file-store.interface.protocol :as file-store]
            [ai.obney.orc.orc-service.core.todo-processors :as todo-processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.commands :as service-commands]
            [ai.obney.orc.orc-service.core.logic :as service-logic]))


(defn- an-hour-later
  "The recovering worker's view an hour after the stopped owner's lease was
   last renewed: that lease has expired (ExecutionRecovery OwnedWorkIsNotAbandoned)."
  [ctx]
  (assoc ctx :orc/clock-fn #(.plusSeconds (java.time.Instant/now) 3600)))

(def recovery-state (atom nil))
(def partial-recovery-state (atom nil))
(def terminal-recovery-calls (atom []))
(def nil-recovery-calls (atom 0))
(def generated-source-recovery-state (atom nil))
(def overlapping-recovery-state (atom nil))

(defn stop-after-first-item [{:keys [inputs]}]
  (let [{:keys [calls leaf-processor]} @recovery-state
        item (:item inputs)
        call-number (count (swap! calls conj item))]
    (when (= 1 call-number)
      (tp/stop leaf-processor))
    {:item (* 10 item)}))

(defn fail-second-item [{:keys [inputs]}]
  (let [{:keys [calls]} @partial-recovery-state
        item (:item inputs)]
    (swap! calls conj item)
    (if (= 2 item)
      (throw (ex-info "item 2 failed" {:item item}))
      {:item (* 10 item)})))

(defn record-terminal-item [{:keys [inputs]}]
  (let [item (:item inputs)]
    (swap! terminal-recovery-calls conj item)
    {:item (* 10 item)}))

(defn return-source-only [_]
  (swap! nil-recovery-calls inc)
  {:items :ignored})

(defn produce-items [_]
  {:items [1 2 3]})

(defn stop-after-first-generated-item [{:keys [inputs]}]
  (let [{:keys [calls leaf-processor]} @generated-source-recovery-state
        item (:item inputs)
        call-number (count (swap! calls conj item))]
    (when (= 1 call-number)
      (tp/stop leaf-processor))
    {:item (* 10 item)
     :items :mutated-by-child}))

(defn coordinate-overlapping-recovery [{:keys [inputs]}]
  (let [{:keys [calls worker stop-item block-item third-entered allow-third]}
        @overlapping-recovery-state
        item (:item inputs)]
    (when (= block-item item)
      (deliver third-entered true)
      @allow-third)
    (swap! calls conj item)
    (when (= stop-item item)
      (tp/stop @worker))
    {:item (* 10 item)}))

(defn- fq [function-name]
  (str "ai.obney.orc.orc-service.map-each-recovery-test/" function-name))

(defn- tick-events [ctx tick-id]
  (into [] (es/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx)
                     :tags #{[:tick tick-id]}})))

(defn- child-starts [ctx tick-id child-id]
  (filterv #(and (= :sheet/node-execution-started (:event/type %))
                 (= child-id (:node-id %)))
           (tick-events ctx tick-id)))

(defn- map-parent-completion [ctx tick-id parent-id]
  (some #(when (and (= :sheet/node-execution-completed (:event/type %))
                    (= parent-id (:node-id %)))
           %)
        (tick-events ctx tick-id)))

(defn- discard-process-local-map-coordinators! []
  (let [state-var #'service-logic/map-each-state]
    (is (some? state-var) "the restart harness must locate the ephemeral cache")
    (reset! (var-get state-var) {}))
  (rmp/l1-clear!)
  (is (nil? (ns-resolve 'ai.obney.orc.orc-service.core.logic 'tick-seeds*))
      "seed values must not survive through a process-global cache"))

(deftest det-e2e-274-restart-rejoins-survivors-and-dispatches-only-pending-items
  (testing "a lost map coordinator is rebuilt from durable item execution contexts"
    (h/with-async-test-context [ctx]
      (let [calls (atom [])
            leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            workflow (sheet/workflow "det-e2e-274-map-rejoin"
                       (sheet/blackboard {:items [:vector :int]
                                          :item :int
                                          :results [:vector :int]})
                       (sheet/map-each "recoverable-map"
                         :from :items :as :item :into :results :parallel 1
                         (sheet/code "multiply" :fn (fq "stop-after-first-item")
                           :reads [:item] :writes [:item])))
            sheet-id (sheet/build-workflow! ctx workflow)
            nodes-by-name (into {} (map (juxt :name identity)
                                        (sheet/get-nodes-for-sheet ctx sheet-id)))
            child-id (get-in nodes-by-name ["multiply" :id])]
        (reset! recovery-state {:calls calls :leaf-processor leaf-processor})
        (let [{:keys [tick-id result]} (sheet/execute-stream
                                        ctx sheet-id {:items [1 2 3]}
                                        :timeout-ms 10000)]
          (try
            (is (h/settle-until!
                 #(let [events (tick-events ctx tick-id)]
                    (and (= 1 (count (filter (fn [event]
                                               (and (= :sheet/node-execution-completed
                                                       (:event/type event))
                                                    (= child-id (:node-id event))))
                                             events)))
                         (= 2 (count (child-starts ctx tick-id child-id)))))
                 :timeout-ms 5000)
                "crash boundary has one durable survivor and one pending start")
            (is (= [1] @calls) "the completed item ran exactly once before restart")
            (discard-process-local-map-coordinators!)
            (let [{:keys [handler-fn topics]} (get @tp/processor-registry*
                                                   :sheet/execute-leaf-node)
                  restarted (tp/start {:event-pubsub (:event-pubsub ctx)
                                       :topics topics
                                       :handler-fn handler-fn
                                       :context (dissoc ctx :processors)})]
              (try
                (is (= 1 (count (filter :resumed?
                                        (sheet/resume-in-progress! (an-hour-later ctx)))))
                    "the durable pending child is re-enqueued once")
                (is (empty? (filter :resumed? (sheet/resume-in-progress! ctx)))
                    "a repeated recovery scan cannot duplicate the pending child")
                (let [recovered (deref result 5000 ::timeout)]
                  (is (not= ::timeout recovered)
                      "the recovered map must settle without waiting for tick timeout")
                  (is (= :success (:status recovered)))
                  (is (= [10 20 30] (get-in recovered [:outputs :results])))
                  (is (= [1 2 3] @calls)
                      "the survivor is rejoined and each pending item runs once"))
                (finally
                  (tp/stop restarted))))
            (finally
              (sheet/cancel! ctx tick-id)
              (reset! recovery-state nil))))))))

(deftest det-e2e-274-recovery-uses-generated-map-parent-source
  (testing "recovery retains the source produced by an earlier sequence child"
    (h/with-async-test-context [ctx]
      (let [calls (atom [])
            leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            workflow (sheet/workflow "det-e2e-274-generated-map-source"
                       (sheet/blackboard {:items [:or [:vector :int] :keyword]
                                          :item :int
                                          :results [:vector :int]})
                       (sheet/sequence "main"
                         (sheet/code "produce-items" :fn (fq "produce-items")
                           :reads [] :writes [:items])
                         (sheet/map-each "recoverable-map"
                           :from :items :as :item :into :results :parallel 1
                           (sheet/code "multiply-and-mutate-source"
                             :fn (fq "stop-after-first-generated-item")
                             :reads [:item] :writes [:item :items]))))
            sheet-id (sheet/build-workflow! ctx workflow)
            nodes-by-name (into {} (map (juxt :name identity)
                                        (sheet/get-nodes-for-sheet ctx sheet-id)))
            parent-id (get-in nodes-by-name ["recoverable-map" :id])
            child-id (get-in nodes-by-name ["multiply-and-mutate-source" :id])]
        (reset! generated-source-recovery-state
                {:calls calls :leaf-processor leaf-processor})
        (let [{:keys [tick-id result]} (sheet/execute-stream
                                        ctx sheet-id {}
                                        :timeout-ms 10000)]
          (try
            (is (h/settle-until!
                 #(and (= [1] @calls)
                       (= 1 (count (filter (fn [event]
                                            (and (= :sheet/node-execution-completed
                                                    (:event/type event))
                                                 (= child-id (:node-id event))))
                                          (tick-events ctx tick-id))))
                       (= 2 (count (child-starts ctx tick-id child-id))))
                 :timeout-ms 5000))
            (let [events (tick-events ctx tick-id)
                  parent-start (some #(when (and (= :sheet/node-execution-started
                                                    (:event/type %))
                                                 (= parent-id (:node-id %))
                                                 (nil? (:resumed-from-event-id %)))
                                        %)
                                     events)
                  [before-parent from-parent]
                  (split-with #(not= (:event/id parent-start) (:event/id %))
                              events)
                  after-parent (rest from-parent)]
              (is (nil? (service-commands/durable-terminal-result ctx tick-id))
                  "the interrupted tick is not terminal")
              (is (not (contains? (:inputs parent-start) :items))
                  "ordinary sequence starts do not inline preceding writes")
              (is (some #(and (= :sheet/execution-value-written (:event/type %))
                              (= :items (:key %))
                              (= [1 2 3] (:value %)))
                        before-parent)
                  "the generated declaration is canonical before the parent start")
              (is (some #(and (= :sheet/execution-value-written (:event/type %))
                              (= :items (:key %))
                              (= :mutated-by-child (:value %)))
                        after-parent)
                  "the child's later source overwrite is durable"))
            (discard-process-local-map-coordinators!)
            (let [{:keys [handler-fn topics]} (get @tp/processor-registry*
                                                   :sheet/execute-leaf-node)
                  restarted (tp/start {:event-pubsub (:event-pubsub ctx)
                                       :topics topics
                                       :handler-fn handler-fn
                                       :context (dissoc ctx :processors)})]
              (try
                (is (= 1 (count (filter :resumed?
                                        (sheet/resume-in-progress! (an-hour-later ctx))))))
                (let [recovered (deref result 5000 ::timeout)]
                  (is (not= ::timeout recovered))
                  (is (= :success (:status recovered)))
                  (is (= [10 20 30] (get-in recovered [:outputs :results])))
                  (is (= [1 2 3] @calls)))
                (finally
                  (tp/stop restarted))))
            (finally
              (sheet/cancel! ctx tick-id)
              (reset! generated-source-recovery-state nil))))))))

(deftest det-e2e-274-recovery-preserves-partial-evidence
  (testing "successes, failed indices, and reasons match an uninterrupted control"
    (h/with-async-test-context [ctx]
      (let [leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            workflow (sheet/workflow "det-e2e-274-map-partial-rejoin"
                       (sheet/blackboard {:items [:vector :int]
                                          :item :int
                                          :results [:vector :int]})
                       (sheet/map-each "recoverable-map"
                         :from :items :as :item :into :results :parallel 3
                         (sheet/code "sometimes-fails" :fn (fq "fail-second-item")
                           :reads [:item] :writes [:item])))
            sheet-id (sheet/build-workflow! ctx workflow)
            nodes-by-name (into {} (map (juxt :name identity)
                                        (sheet/get-nodes-for-sheet ctx sheet-id)))
            parent-id (get-in nodes-by-name ["recoverable-map" :id])
            child-id (get-in nodes-by-name ["sometimes-fails" :id])
            control-calls (atom [])]
        (reset! partial-recovery-state {:calls control-calls})
        (let [control (sheet/execute ctx sheet-id {:items [1 2 3]}
                                     :timeout-ms 10000)
              control-completion (map-parent-completion ctx (:trace-id control)
                                                        parent-id)
              recovery-calls (atom [])]
          (reset! partial-recovery-state {:calls recovery-calls})
          (tp/stop leaf-processor)
          (let [{:keys [handler-fn topics]} (get @tp/processor-registry*
                                                 :sheet/execute-leaf-node)
                first-process (tp/start
                               {:event-pubsub (:event-pubsub ctx)
                                :topics topics
                                :handler-fn
                                (fn [{:keys [event] :as processor-context}]
                                  (let [idx (get-in event [:inputs
                                                           :ai.obney.orc.orc-service.core.todo-processors/map-each-index])]
                                    (when (or (nil? idx) (< idx 2))
                                      (handler-fn processor-context))))
                                :context (dissoc ctx :processors)})
                {:keys [tick-id result]} (sheet/execute-stream
                                          ctx sheet-id {:items [1 2 3]}
                                          :timeout-ms 10000)]
            (try
              (is (h/settle-until!
                   #(and (= 2 (count (filter (fn [event]
                                               (and (= :sheet/node-execution-completed
                                                       (:event/type event))
                                                    (= child-id (:node-id event))))
                                             (tick-events ctx tick-id))))
                         (= 3 (count (child-starts ctx tick-id child-id))))
                   :timeout-ms 5000)
                  "the crash retains one success, one failure, and one pending start")
              (is (= #{1 2} (set @recovery-calls)))
              (is (= 2 (count @recovery-calls)))
              (tp/stop first-process)
              (discard-process-local-map-coordinators!)
              (let [{:keys [handler-fn topics]} (get @tp/processor-registry*
                                                     :sheet/execute-leaf-node)
                    restarted (tp/start {:event-pubsub (:event-pubsub ctx)
                                         :topics topics
                                         :handler-fn handler-fn
                                         :context (dissoc ctx :processors)})]
                (try
                  (is (= 1 (count (filter :resumed?
                                          (sheet/resume-in-progress! (an-hour-later ctx))))))
                  (let [recovered (deref result 5000 ::timeout)
                        recovered-completion (map-parent-completion ctx tick-id
                                                                    parent-id)]
                    (is (not= ::timeout recovered))
                    (is (= (:status control) (:status recovered)))
                    (is (= (get-in control [:outputs :results])
                           (get-in recovered [:outputs :results]))
                        "the declared map output, not the shared :as slot, is the contract")
                    (is (= (:partial-summary control-completion)
                           (:partial-summary recovered-completion)))
                    (is (= #{1 2 3} (set @recovery-calls)))
                    (is (= 3 (count @recovery-calls))))
                  (finally
                    (tp/stop restarted))))
              (finally
                (tp/stop first-process)
                (sheet/cancel! ctx tick-id)
                (reset! partial-recovery-state nil)))))))))

(deftest det-e2e-274-recovery-finalizes-when-every-child-is-already-terminal
  (testing "a lost parent-completion boundary dispatches no child again"
    (h/with-async-test-context [ctx]
      (let [map-processor (get-in ctx [:processors
                                       :sheet/handle-map-each-child-completion])
            workflow (sheet/workflow "det-e2e-274-map-terminal-rejoin"
                       (sheet/blackboard {:items [:vector :int]
                                          :item :int
                                          :results [:vector :int]})
                       (sheet/map-each "recoverable-map"
                         :from :items :as :item :into :results :parallel 3
                         (sheet/code "record" :fn (fq "record-terminal-item")
                           :reads [:item] :writes [:item])))
            sheet-id (sheet/build-workflow! ctx workflow)
            nodes-by-name (into {} (map (juxt :name identity)
                                        (sheet/get-nodes-for-sheet ctx sheet-id)))
            parent-id (get-in nodes-by-name ["recoverable-map" :id])
            child-id (get-in nodes-by-name ["record" :id])
            {:keys [handler-fn topics]} (get @tp/processor-registry*
                                             :sheet/handle-map-each-child-completion)]
        (reset! terminal-recovery-calls [])
        (tp/stop map-processor)
        (let [suppress-parent-completion
              (tp/start
               {:event-pubsub (:event-pubsub ctx)
                :topics topics
                :handler-fn
                (fn [processor-context]
                  (when-let [result (handler-fn processor-context)]
                    (update result :result/events
                            (fn [events]
                              (filterv #(not (and (= :sheet/node-execution-completed
                                                      (:event/type %))
                                                  (= parent-id (:node-id %))))
                                       events)))))
                :context (dissoc ctx :processors)})
              {:keys [tick-id result]} (sheet/execute-stream
                                        ctx sheet-id {:items [1 2 3]}
                                        :timeout-ms 10000)]
          (try
            (is (h/settle-until!
                 #(= 3 (count (filter (fn [event]
                                        (and (= :sheet/node-execution-completed
                                                (:event/type event))
                                             (= child-id (:node-id event))))
                                      (tick-events ctx tick-id))))
                 :timeout-ms 5000))
            (is (nil? (map-parent-completion ctx tick-id parent-id)))
            (tp/stop suppress-parent-completion)
            (discard-process-local-map-coordinators!)
            (is (empty? (filter :resumed? (sheet/resume-in-progress! ctx)))
                "no child frontier remains to re-enqueue")
            (let [recovered (deref result 5000 ::timeout)
                  parent-completions (filter #(and (= :sheet/node-execution-completed
                                                     (:event/type %))
                                                   (= parent-id (:node-id %)))
                                             (tick-events ctx tick-id))]
              (is (not= ::timeout recovered))
              (is (= :success (:status recovered)))
              (is (= [10 20 30] (get-in recovered [:outputs :results])))
              (is (= #{1 2 3} (set @terminal-recovery-calls)))
              (is (= 3 (count @terminal-recovery-calls)))
              (is (= 3 (count (child-starts ctx tick-id child-id))))
              (is (= 1 (count parent-completions))))
            (finally
              (tp/stop suppress-parent-completion)
              (sheet/cancel! ctx tick-id)
              (reset! terminal-recovery-calls []))))))))

(deftest det-e2e-274-recovery-dedupes-reordered-contexts-and-preserves-nil
  (testing "terminal membership is execution context, not result truthiness"
    (h/with-async-test-context [ctx]
      (let [leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            workflow (sheet/workflow "det-e2e-274-map-nil-rejoin"
                       (sheet/blackboard {:items [:or [:vector [:maybe :int]] :keyword]
                                          :item [:maybe :int]
                                          :results [:vector [:maybe :int]]})
                       (sheet/map-each "recoverable-map"
                         :from :items :as :item :into :results :parallel 3
                         (sheet/code "nil-is-a-result" :fn (fq "return-source-only")
                           :reads [] :writes [:items])))
            sheet-id (sheet/build-workflow! ctx workflow)
            nodes-by-name (into {} (map (juxt :name identity)
                                        (sheet/get-nodes-for-sheet ctx sheet-id)))
            parent-id (get-in nodes-by-name ["recoverable-map" :id])
            child-id (get-in nodes-by-name ["nil-is-a-result" :id])
            {:keys [handler-fn topics]} (get @tp/processor-registry*
                                             :sheet/execute-leaf-node)]
        (reset! nil-recovery-calls 0)
        (tp/stop leaf-processor)
        (let [first-process-seen (atom {})
              first-process
              (tp/start
               {:event-pubsub (:event-pubsub ctx)
                :topics topics
                :handler-fn
                (fn [{:keys [event] :as processor-context}]
                  (let [idx (get-in event [:inputs
                                           :ai.obney.orc.orc-service.core.todo-processors/map-each-index])]
                    (when (or (nil? idx)
                              (and (< idx 2)
                                   (= 1 (get (swap! first-process-seen
                                                    update idx (fnil inc 0))
                                             idx))))
                      (handler-fn processor-context))))
                :context (dissoc ctx :processors)})
              {:keys [tick-id result]} (sheet/execute-stream
                                        ctx sheet-id {:items [1 nil 3]}
                                        :timeout-ms 10000)]
          (try
            (is (h/settle-until!
                 #(and (= 2 (count (filter (fn [event]
                                             (and (= :sheet/node-execution-completed
                                                     (:event/type event))
                                                  (= child-id (:node-id event))))
                                           (tick-events ctx tick-id))))
                       (= 3 (count (child-starts ctx tick-id child-id))))
                 :timeout-ms 5000))
            (tp/stop first-process)
            (discard-process-local-map-coordinators!)
            (let [restarted (tp/start {:event-pubsub (:event-pubsub ctx)
                                       :topics topics
                                       :handler-fn handler-fn
                                       :context (dissoc ctx :processors)})]
              (try
                (is (= 1 (count (filter :resumed?
                                        (sheet/resume-in-progress! (an-hour-later ctx))))))
                (is (empty? (filter :resumed? (sheet/resume-in-progress! (an-hour-later ctx)))))
                (let [recovered (deref result 5000 ::timeout)
                      parent-completions (filter #(and (= :sheet/node-execution-completed
                                                         (:event/type %))
                                                       (= parent-id (:node-id %)))
                                                 (tick-events ctx tick-id))]
                  (is (not= ::timeout recovered))
                  (is (= :success (:status recovered)))
                  (is (= [1 nil 3] (get-in recovered [:outputs :results])))
                  (is (= 3 @nil-recovery-calls))
                  (let [starts (child-starts ctx tick-id child-id)
                        contexts (set (map #(select-keys
                                            (:inputs %)
                                            [:ai.obney.orc.orc-service.core.todo-processors/map-each-index
                                             :ai.obney.orc.orc-service.core.todo-processors/map-each-parent])
                                           starts))]
                    (is (= 4 (count starts))
                        "one recovery delivery exists for the one pending context")
                    (is (= 3 (count contexts))
                        "recovery never creates a second item slot"))
                  (is (= 1 (count parent-completions))))
                (finally
                  (tp/stop restarted))))
            (finally
              (tp/stop first-process)
              (sheet/cancel! ctx tick-id)
              (reset! nil-recovery-calls 0))))))))

(deftest det-e2e-274-sqlite-close-reopen-rejoins-the-original-tick
  (testing "persistent recovery uses the same tick without resubmitting the workflow"
    (let [db-file (str "/tmp/rr12-map-recovery-" (random-uuid) ".db")
          connection {:type :sqlite :database-file db-file :maximum-pool-size 2}
          first-context (atom nil)
          reopened-context (atom nil)
          calls (atom [])
          tick-id (random-uuid)]
      (try
        (let [ctx (h/create-async-test-context {:event-store-conn connection})
              _ (reset! first-context ctx)
              leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
              workflow (sheet/workflow "det-e2e-274-sqlite-map-rejoin"
                         (sheet/blackboard {:items [:vector :int]
                                            :item :int
                                            :results [:vector :int]})
                         (sheet/map-each "recoverable-map"
                           :from :items :as :item :into :results :parallel 1
                           (sheet/code "multiply" :fn (fq "stop-after-first-item")
                             :reads [:item] :writes [:item])))
              sheet-id (sheet/build-workflow! ctx workflow)
              nodes-by-name (into {} (map (juxt :name identity)
                                          (sheet/get-nodes-for-sheet ctx sheet-id)))
              parent-id (get-in nodes-by-name ["recoverable-map" :id])
              child-id (get-in nodes-by-name ["multiply" :id])]
          (reset! recovery-state {:calls calls :leaf-processor leaf-processor})
          (sheet/execute-stream ctx sheet-id {:items [1 2 3]}
                                :tick-id tick-id :timeout-ms 15000)
          (is (h/settle-until!
               #(and (= [1] @calls)
                     (= 1 (count (filter (fn [event]
                                          (and (= :sheet/node-execution-completed
                                                  (:event/type event))
                                               (= child-id (:node-id event))))
                                        (tick-events ctx tick-id))))
                     (= 2 (count (child-starts ctx tick-id child-id))))
               :timeout-ms 5000))
          (h/stop-async-context ctx)
          (reset! first-context nil)
          (discard-process-local-map-coordinators!)

          (let [reopened (h/create-async-test-context
                          {:event-store-conn connection})]
            (reset! reopened-context reopened)
            (sheet/resume-in-progress! (an-hour-later reopened))
            (is (h/settle-until!
                 #(some? (service-commands/durable-terminal-result reopened tick-id))
                 :timeout-ms 7000))
            (let [result (service-commands/durable-terminal-result reopened tick-id)
                  events (tick-events reopened tick-id)
                  parent-completions (filter #(and (= :sheet/node-execution-completed
                                                      (:event/type %))
                                                    (= parent-id (:node-id %)))
                                              events)]
              (is (= :success (:status result)))
              (is (= [10 20 30] (get-in result [:outputs :results])))
              (is (= [1 2 3] @calls))
              (is (= 1 (count parent-completions))))))
        (finally
          (when @reopened-context
            (h/stop-async-context @reopened-context))
          (when @first-context
            (h/stop-async-context @first-context))
          (reset! recovery-state nil)
          (doseq [suffix ["" "-wal" "-shm"]]
            (io/delete-file (str db-file suffix) true)))))))

(deftest det-e2e-274-overlapping-recovery-cannot-regress-coordinator-state
  (testing "a stale overlapping recovery snapshot cannot erase a newer completion"
    (h/with-async-test-context [ctx]
      (let [calls (atom [])
            worker (atom (get-in ctx [:processors :sheet/execute-leaf-node]))
            workflow (sheet/workflow "det-e2e-274-overlapping-recovery"
                       (sheet/blackboard {:items [:vector :int]
                                          :item :int
                                          :results [:vector :int]})
                       (sheet/map-each "recoverable-map"
                         :from :items :as :item :into :results :parallel 1
                         (sheet/code "multiply" :fn (fq "coordinate-overlapping-recovery")
                           :reads [:item] :writes [:item])))
            sheet-id (sheet/build-workflow! ctx workflow)
            nodes-by-name (into {} (map (juxt :name identity)
                                        (sheet/get-nodes-for-sheet ctx sheet-id)))
            parent-id (get-in nodes-by-name ["recoverable-map" :id])
            child-id (get-in nodes-by-name ["multiply" :id])]
        (let [third-entered (promise)
              allow-third (promise)]
          (reset! overlapping-recovery-state
                  {:calls calls :worker worker :stop-item 1 :block-item 3
                   :third-entered third-entered :allow-third allow-third})
        (let [{:keys [tick-id result]} (sheet/execute-stream
                                        ctx sheet-id {:items [1 2 3]}
                                        :timeout-ms 10000)]
          (try
            (is (h/settle-until!
                 #(and (= [1] @calls)
                       (= 1 (count (filter (fn [event]
                                             (and (= :sheet/node-execution-completed
                                                     (:event/type event))
                                                  (= child-id (:node-id event))))
                                           (tick-events ctx tick-id))))
                       (= 2 (count (child-starts ctx tick-id child-id))))
                 :timeout-ms 5000)
                "the crash boundary has one survivor and one durable pending start")
            (discard-process-local-map-coordinators!)
            (let [snapshot-taken (promise)
                  release-snapshot (promise)
                  stale-thread (atom nil)
                  read! es/read
                  wrapper (fn [store query]
                            (let [events (read! store query)]
                              (if (and (= @stale-thread (Thread/currentThread))
                                       (= #{[:tick tick-id]} (:tags query))
                                       (contains? (:types query) :sheet/node-execution-completed))
                                (let [snapshot (into [] events)]
                                  (deliver snapshot-taken
                                           (= 1 (count (filter #(and (= child-id (:node-id %))
                                                                     (= :sheet/node-execution-completed
                                                                        (:event/type %))) snapshot))))
                                  @release-snapshot
                                  snapshot)
                                events)))]
              (with-redefs [es/read wrapper]
                (let [stale-recovery
                      (future
                        (reset! stale-thread (Thread/currentThread))
                        (todo-processors/recover-map-each-coordinator!
                         ctx sheet-id tick-id parent-id))]
                  (is (= true (deref snapshot-taken 2000 ::timeout)))
                  (let [{:keys [handler-fn topics]} (get @tp/processor-registry*
                                                         :sheet/execute-leaf-node)
                        second-worker
                        (tp/start {:event-pubsub (:event-pubsub ctx)
                                   :topics topics
                                   :handler-fn handler-fn
                                   :context (dissoc ctx :processors)})]
                    (reset! worker second-worker)
                    (try
                      (is (= 1 (count (filter :resumed?
                                              (sheet/resume-in-progress! (an-hour-later ctx)))))
                          "the public recovery boundary re-enqueues item 2")
                      (is (h/settle-until!
                           #(and (= [1 2] @calls)
                                 (= 2 (count (filter
                                              (fn [event]
                                                (and (= :sheet/node-execution-completed
                                                        (:event/type event))
                                                     (= child-id (:node-id event))))
                                              (tick-events ctx tick-id))))
                                 (= 4 (count (child-starts ctx tick-id child-id))))
                           :timeout-ms 5000)
                          "new durable evidence advances the installed coordinator")
                      (is (= true (deref third-entered 2000 ::timeout))
                          "the final item is held after its durable start")
                      (deliver release-snapshot true)
                      (is (some? (:state (deref stale-recovery 2000 ::timeout))))
                      (deliver allow-third true)
                      (let [recovered (deref result 5000 ::timeout)]
                        (is (not= ::timeout recovered)
                            "stale recovery must not wedge the final pending item")
                        (is (= :success (:status recovered)))
                        (is (= [10 20 30] (get-in recovered [:outputs :results])))
                        (is (= [1 2 3] @calls)))
                      (finally
                        (deliver allow-third true)
                        (tp/stop second-worker)))))))
            (finally
              (sheet/cancel! ctx tick-id)
              (reset! overlapping-recovery-state nil)))))))))

(deftest a-shared-budget-child-cannot-claim-the-parents-map-item
  (h/with-async-test-context [ctx]
    (let [workflow (sheet/workflow "shared-budget-map"
                     (sheet/blackboard {:items [:vector :int]
                                        :item :int :results [:vector :int]})
                     (sheet/map-each "items"
                       :from :items :as :item :into :results :parallel 1
                       (sheet/code "multiply" :fn (fq "record-terminal-item")
                         :reads [:item] :writes [:item])))
          sheet-id (sheet/build-workflow! ctx workflow)
          ids (into {} (map (juxt :name :id) (sheet/get-nodes-for-sheet ctx sheet-id)))
          root (random-uuid)
          child (random-uuid)
          start! (fn [tick item args]
                   (h/run-command ctx
                     (merge (h/make-tick-tree-command sheet-id :tick-id tick)
                            {:inputs {:items [item]}} args)))
          outputs #(get-in (service-commands/durable-terminal-result ctx %)
                           [:outputs :results])]
      (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
      (reset! terminal-recovery-calls [])
      (start! root 1 {:options {:llm-call-budget 3}})
      (is (h/settle-until! #(= 1 (count (child-starts ctx root (ids "items"))))))
      (let [worker (h/start-test-subscriber (dissoc ctx :processors)
                     (get @tp/processor-registry* :sheet/execute-leaf-node))]
        (try
          (start! child 9 {:parent-tick-id root :options {:checkpointed-campaign? true}})
          (is (h/settle-until! #(= [90] (outputs child))))
          (is (= [child] (mapv :tick-id (child-starts ctx root (ids "multiply"))))
              "the child's index 0 is visible on the root budget before the root dispatches")
          (discard-process-local-map-coordinators!)
          (sheet/resume-in-progress! (an-hour-later ctx))
          (is (h/settle-until! #(= [10] (outputs root)) :timeout-ms 5000))
          (is (= [90] (outputs child)))
          (is (= [child root] (mapv :tick-id (child-starts ctx root (ids "multiply")))))
          (is (= [9 1] @terminal-recovery-calls))
          (finally
            (tp/stop worker)
            (sheet/cancel! ctx root)
            (reset! terminal-recovery-calls [])))))))

(defn- recording-store [record!]
  (let [objects (atom {})]
    (reify file-store/FileStore
      (start [this] this)
      (stop [this] this)
      (put-file [_ {:keys [file-id file-contents]}]
        (swap! objects assoc file-id file-contents)
        {})
      (get-file [_ {:keys [file-id]}]
        (record! :files file-id)
        (get @objects file-id))
      (locate-file [_ {:keys [file-id]}] {:memory/key file-id}))))

(defn write-source-only [ctx]
  (stop-after-first-item ctx)
  {:items :ignored})

(defn- verify-recovery-reads!
  "Measure only the scanner and the resumed parent's handler. A new worker
   loses installed state and receives the parent before any child restart."
  [mode]
  (let [lose-coordinator? (= mode :new-worker)
        phase (ThreadLocal.)
        observed (atom {})
        measure! (fn [step f]
                   (.set phase step)
                   (try (f) (finally (.remove phase))))
        record! (fn [k v]
                  (when-let [step (.get phase)]
                    (swap! observed update-in [step k] (fnil conj []) v)))]
    (h/with-async-test-context
      [ctx {:context {:orc/value-storage {:type :file-store}
                      :orc/file-store (recording-store record!)}}]
      (let [calls (atom [])
            fixture (if lose-coordinator? generated-source-recovery-state recovery-state)
            workflow (sheet/workflow "map-recovery-reads"
                       (sheet/blackboard {:items [:or [:vector :int] :keyword] :other :string
                                          :item :int :results [:vector :int]})
                       (sheet/map-each "items"
                         :from :items :as :item :into :results :parallel 1
                         (case mode
                           :new-worker
                           (sheet/code "multiply" :fn (fq "stop-after-first-generated-item")
                             :reads [:item] :writes [:item :items])
                           :source-only
                           (sheet/code "multiply" :fn (fq "write-source-only")
                             :reads [:item] :writes [:items])
                           :installed
                           (sheet/code "multiply" :fn (fq "stop-after-first-item")
                             :reads [:item] :writes [:item]))))
            sheet-id (sheet/build-workflow! ctx workflow)
            ids (into {} (map (juxt :name :id) (sheet/get-nodes-for-sheet ctx sheet-id)))]
        (reset! fixture {:calls calls
                         :leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])})
        (let [{:keys [tick-id result]} (sheet/execute-stream
                                        ctx sheet-id {:items [1 2 3] :other "unrelated"}
                                        :timeout-ms 15000)]
          (try
            (is (h/settle-until! #(= 2 (count (child-starts ctx tick-id (ids "multiply"))))))
            (is (= [1] @calls))
            (discard-process-local-map-coordinators!)
            (let [events (tick-events ctx tick-id)
                  expected (into #{} (keep #(when (and (= :sheet/execution-value-written (:event/type %))
                                                       (or (and (= :items (:key %)) (:tick-seed? %))
                                                           (and (= :item (:key %))
                                                                (not (:input-seed? %)))))
                                              (get-in % [:value-reference :file-id]))) events)
                  read! es/read
                  handled (promise)
                  {:keys [handler-fn] :as config} (get @tp/processor-registry* :sheet/execute-leaf-node)
                  handle (fn [{:keys [event] :as delivery}]
                           (if (and (= (ids "items") (:node-id event))
                                    (:resumed-from-event-id event))
                             (do
                               (when lose-coordinator?
                                 (swap! service-logic/map-each-state dissoc
                                        (service-logic/map-each-key tick-id (:node-id event))))
                               (try (measure! :delivery #(handler-fn delivery))
                                    (finally (deliver handled true))))
                             (do
                               (when lose-coordinator? (deref handled 5000 ::timeout))
                               (handler-fn delivery))))
                  worker (h/start-test-subscriber (dissoc ctx :processors)
                                                  (assoc config :handler-fn handle))]
              (try
                (is (= (if (= mode :source-only) 1 2) (count expected)))
                (when (= mode :source-only)
                  (is (some #(and (= :items (:key %)) (:node-id %) (:value-reference %)) events)))
                (with-redefs [es/read (fn [store query]
                                        (when (= #{[:tick tick-id]} (:tags query))
                                          (record! :queries query))
                                        (read! store query))]
                  (is (= 1 (count (filter :resumed?
                                          (measure! :scan #(sheet/resume-in-progress!
                                                            (an-hour-later ctx)))))))
                  (is (= true (deref handled 5000 ::timeout))))
                (let [{:keys [scan delivery]} @observed
                      all (concat (:queries scan) (:queries delivery))
                      recovered (deref result 5000 ::timeout)]
                  (is (= (if (= mode :source-only) [1 2 3] [10 20 30])
                         (get-in recovered [:outputs :results])))
                  (is (= :success (:status recovered)))
                  (is (= [1 2 3] @calls))
                  (is (every? #(or (:limit %) (seq (:types %))) all))
                  (is (empty? (filter #(= #{:sheet/execution-value-written :sheet/execution-value-referenced}
                                          (:types %)) all)))
                  (is (= 1 (count (filter #(contains? (:types %) :sheet/node-execution-lease-renewed)
                                          (:queries scan)))))
                  (is (= (frequencies expected) (frequencies (:files scan))))
                  (if lose-coordinator?
                    (do
                      (is (= 1 (count (filter #(contains? (:types %) :sheet/node-execution-lease-renewed)
                                              (:queries delivery)))))
                      (is (= (frequencies expected) (frequencies (:files delivery)))))
                    (do
                      (is (empty? (filter #(contains? (:types %) :sheet/node-execution-lease-renewed)
                                          (:queries delivery))))
                      (is (empty? (:files delivery))))))
                (finally (tp/stop worker))))
            (finally
              (sheet/cancel! ctx tick-id)
              (reset! fixture nil))))))))

(deftest a-resumed-map-reuses-the-owned-frontier-and-loads-only-the-required-files
  (verify-recovery-reads! :installed))

(deftest a-new-worker-rebuilds-the-original-membership-from-one-snapshot
  (verify-recovery-reads! :new-worker))

(deftest a-source-only-overwrite-preserves-the-item-without-reading-the-overwrite
  (verify-recovery-reads! :source-only))

(defn- check-recovered-fallback! [child output-schema expected item-writes selected]
  (let [caller (Thread/currentThread)
        files (atom [])
        track (fn [_ file] (when (= caller (Thread/currentThread)) (swap! files conj file)))]
    (h/with-async-test-context
      [ctx {:context {:orc/value-storage {:type :file-store}
                      :orc/file-store (recording-store track)}}]
      (let [workflow (sheet/workflow "map-recovery-fallback"
                       (sheet/blackboard {:items [:vector :int] :other :string
                                          :item :int :results [:vector output-schema]})
                       (sheet/map-each "items"
                         :from :items :as :item :into :results :parallel 1 child))
            sheet-id (sheet/build-workflow! ctx workflow)
            child-id (some #(when (= "child" (:name %)) (:id %))
                           (sheet/get-nodes-for-sheet ctx sheet-id))
            inputs {:items [1] :other "context" :item 999}
            control (sheet/execute ctx sheet-id inputs :timeout-ms 10000)]
        (is (= :success (:status control)))
        (is (= expected (get-in control [:outputs :results])))
        (tp/stop (get-in ctx [:processors :sheet/handle-map-each-child-completion]))
        (let [{:keys [tick-id result]} (sheet/execute-stream ctx sheet-id inputs :timeout-ms 15000)]
          (try
            (is (h/settle-until! #(map-parent-completion ctx tick-id child-id)))
            (let [child-completion (map-parent-completion ctx tick-id child-id)
                  writes (filter #(= :sheet/execution-value-written (:event/type %))
                                 (tick-events ctx tick-id))
                  latest-files (reduce #(assoc %1 (:key %2) (get-in %2 [:value-reference :file-id]))
                                       {} writes)]
              (is (= :success (:status child-completion)))
              (is (every? empty? ((juxt :write-sources :write-keys :writes) child-completion)))
              (is (= item-writes (count (filter #(= :item (:key %)) writes)))
                  "an overwritten seed must not be reopened")
              (discard-process-local-map-coordinators!)
              (reset! files [])
              (is (empty? (filter :resumed? (sheet/resume-in-progress! ctx))))
              (is (= selected (set (keys (select-keys latest-files selected)))))
              (is (= (frequencies (vals (select-keys latest-files selected))) (frequencies @files)))
              (let [recovered (deref result 5000 ::timeout)]
                (is (= :success (:status recovered)))
                (is (= expected (get-in recovered [:outputs :results])))
                (is (= 1 (count (child-starts ctx tick-id child-id))))))
            (finally (sheet/cancel! ctx tick-id))))))))

(defn write-item [{:keys [inputs]}]
  {:item (* 10 (:item inputs))})

(deftest a-read-only-map-item-recovers-the-same-latest-values-as-live-delivery
  (testing "without an iteration write, the eligible latest values are used"
    (check-recovered-fallback!
     (sheet/condition "child" :check {:key :other :op :equals :value "context"})
     [:map [:other :string]] [{:other "context"}] 2 #{:items :item :other}))
  (testing "a legacy composite's own iteration writes come before the latest values"
    (check-recovered-fallback!
     (sheet/sequence "child"
       (sheet/code "write" :fn (fq "write-item") :reads [:item] :writes [:item])
       (sheet/condition "finish" :check {:key :other :op :equals :value "context"}))
     :int [10] 3 #{:items :item})))

(deftest another-recovery-scan-cannot-erase-a-pending-map-dispatch
  (h/with-async-test-context [ctx]
    (let [workflow (sheet/workflow "repeat-map-recovery"
                     (sheet/blackboard {:items [:vector :int]
                                        :item :int :results [:vector :int]})
                     (sheet/map-each "items"
                       :from :items :as :item :into :results :parallel 1
                       (sheet/code "multiply" :fn (fq "record-terminal-item")
                         :reads [:item] :writes [:item])))
          sheet-id (sheet/build-workflow! ctx workflow)
          ids (into {} (map (juxt :name :id) (sheet/get-nodes-for-sheet ctx sheet-id)))
          entered (promise)
          allow (promise)
          completed (promise)
          handle-completion (promise)
          completion-config (get @tp/processor-registry* :sheet/handle-map-each-child-completion)
          on-complete (fn [{:keys [event] :as delivery}]
                        (when (= (ids "multiply") (:node-id event))
                          (deliver completed (:event/id event))
                          (deref handle-completion 10000 ::timeout))
                        ((:handler-fn completion-config) delivery))
          {:keys [handler-fn] :as config} (get @tp/processor-registry* :sheet/execute-leaf-node)
          handle (fn [{:keys [event] :as delivery}]
                   (when (= (ids "items") (:node-id event))
                     (deliver entered (:resumed-from-event-id event))
                     (deref allow 10000 ::timeout))
                   (handler-fn delivery))]
      (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
      (tp/stop (get-in ctx [:processors :sheet/handle-map-each-child-completion]))
      (reset! terminal-recovery-calls [])
      (let [{:keys [tick-id result]} (sheet/execute-stream ctx sheet-id {:items [1 2]} :timeout-ms 15000)]
        (is (h/settle-until! #(= 1 (count (child-starts ctx tick-id (ids "items"))))))
        (let [worker (h/start-test-subscriber (dissoc ctx :processors) (assoc config :handler-fn handle))
              listener (h/start-test-subscriber (dissoc ctx :processors)
                                                (assoc completion-config :handler-fn on-complete))]
          (try
            (sheet/resume-in-progress! ctx)
            (is (= (:event/id (first (child-starts ctx tick-id (ids "items"))))
                   (deref entered 5000 ::timeout)))
            (sheet/resume-in-progress! ctx)
            (is (= 2 (count (child-starts ctx tick-id (ids "items")))))
            (is (empty? (child-starts ctx tick-id (ids "multiply"))))
            (deliver allow true)
            (is (= (deref completed 5000 ::timeout)
                   (:event/id (map-parent-completion ctx tick-id (ids "multiply")))))
            (is (= [1] @terminal-recovery-calls))
            (sheet/resume-in-progress! ctx)
            (deliver handle-completion true)
            (is (= [10 20] (get-in (deref result 5000 ::timeout) [:outputs :results])))
            (is (= [1 2] @terminal-recovery-calls))
            (is (= 2 (count (child-starts ctx tick-id (ids "multiply")))))
            (finally
              (deliver allow true)
              (deliver handle-completion true)
              (tp/stop listener)
              (tp/stop worker)
              (sheet/cancel! ctx tick-id)
              (reset! terminal-recovery-calls []))))))))
