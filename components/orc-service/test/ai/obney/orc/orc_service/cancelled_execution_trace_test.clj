(ns ai.obney.orc.orc-service.cancelled-execution-trace-test
  "A cancelled execution publishes one trace with status :cancelled, through
   the same builder as a terminal trace. A timeout stays a timeout: the
   cancellation a timeout performs never publishes a cancelled trace."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.orc-service.core.commands :as commands]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn quick [_] {:quick-result "done"})

(defn sleep-a-while [{:keys [inputs]}]
  (Thread/sleep (long (or (:sleep-ms inputs) 5000)))
  {:slow-result "late"})

(defn- fq [n] (str "ai.obney.orc.orc-service.cancelled-execution-trace-test/" n))

(defn- trace-of [ctx tick-id]
  (get-in (h/run-query ctx {:query/name :sheet/get-trace :trace-id tick-id})
          [:query/result :trace]))

(defn- node-named [trace node-name]
  (first (filter #(= node-name (:node-name %)) (:node-traces trace))))

(defn- trace-facts [ctx tick-id]
  (filter #(contains? #{:sheet/execution-traced :sheet/execution-trace-refreshed}
                      (:event/type %))
          (h/read-tick-events ctx tick-id)))

(defn- started-node? [ctx tick-id node-name]
  (some (fn [e] (and (= :sheet/node-execution-started (:event/type e))
                     (= tick-id (:tick-id e))
                     (= node-name (:node-name e))))
        (h/read-all-events ctx)))

(defn- two-step-workflow! [ctx]
  (sheet/build-workflow!
   ctx
   (sheet/workflow "cancel-two-step"
     (sheet/blackboard {:quick-result :string :slow-result :string})
     (sheet/sequence "cancel-root"
       (sheet/code "quick-node" :fn (fq "quick") :reads [] :writes [:quick-result])
       (sheet/code "slow-node" :fn (fq "sleep-a-while") :reads [] :writes [:slow-result])))))

(defn- cancel-event [ctx tick-id]
  (first (filter #(= :sheet/tick-cancelled (:event/type %))
                 (h/read-tick-events ctx tick-id))))

(deftest a-run-cancelled-mid-step-publishes-a-cancelled-trace
  (h/with-async-test-context [ctx]
    (let [wf (two-step-workflow! ctx)
          tick-id (random-uuid)
          pending (future (sheet/execute ctx wf {} :tick-id tick-id :timeout-ms 20000))
          _ (is (h/settle-until!
                 #(some (fn [e] (and (= :sheet/node-execution-started (:event/type e))
                                     (= tick-id (:tick-id e))
                                     (= "slow-node"
                                        (:name (get-in (rm/get-tick-execution-context ctx tick-id)
                                                       [:nodes-by-id (:node-id e)])))))
                            (h/read-all-events ctx))
                 :timeout-ms 10000))
          cancelled (sheet/cancel! ctx tick-id)
          result (deref pending 5000 ::timeout)]
      (is (= [tick-id] (:cancelled cancelled)))
      (is (true? (:cancelled? result)))
      (is (h/settle-until! #(some? (trace-of ctx tick-id)) :timeout-ms 5000)
          "a cancelled run published no trace")
      (let [trace (trace-of ctx tick-id)
            cancel (cancel-event ctx tick-id)
            slow (node-named trace "slow-node")
            quick (node-named trace "quick-node")]
        (is (= :cancelled (:status trace)))
        (is (= :cancelled (:terminal-reason trace)))
        (is (= (str (:event/timestamp cancel)) (:completed-at trace)))
        (is (= "cancelled by operator" (:error trace)))
        (testing "the cut-off node is cancelled at the cancellation instant, with the reason"
          (is (= :cancelled (:status slow)))
          (is (= (str (:event/timestamp cancel)) (:completed-at slow)))
          (is (= "cancelled by operator" (:error slow))))
        (testing "completed nodes keep their own status"
          (is (= :success (:status quick)))
          (is (not= (:completed-at trace) (:completed-at quick))))
        (testing "one creation fact"
          (is (= 1 (count (trace-facts ctx tick-id)))))))))

(deftest a-cancelled-nodes-trace-keeps-its-attempt-evidence
  (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
    (let [wf (sheet/build-workflow!
              ctx
              (sheet/workflow "cancel-in-flight-provider"
                (sheet/blackboard {:question :string :answer :string})
                (sheet/sequence "llm-root"
                  (sheet/llm "ask" :instruction "Answer the question."
                    :reads [:question] :writes [:answer]))))
          tick-id (random-uuid)
          in-flight? (promise)
          pending (future
                    (with-redefs [ai.obney.orc.llm.interface/predict
                                  (fn [& _] (deliver in-flight? true) (Thread/sleep 8000) {:answer "late"})]
                      (sheet/execute ctx wf {:question "why"} :tick-id tick-id :timeout-ms 30000)))]
      (is (some? (deref in-flight? 10000 nil)))
      (sheet/cancel! ctx tick-id)
      (deref pending 5000 nil)
      (is (h/settle-until! #(some? (trace-of ctx tick-id)) :timeout-ms 5000))
      (let [ask (node-named (trace-of ctx tick-id) "ask")]
        (is (= :cancelled (:status ask)))
        (is (= 1 (:provider-attempt ask)))
        (is (pos-int? (:node-attempt ask)))
        (is (contains? ask :execution-budget-remaining-ms))))))

(deftest a-timeouts-own-cancellation-never-publishes-a-cancelled-trace
  (testing "the cancelled publisher runs between the timeout's cancel and its terminal event"
    (h/with-async-test-context [ctx]
      (let [wf (two-step-workflow! ctx)
            real-context rm/get-tick-execution-context
            test-thread (Thread/currentThread)
            forced (atom nil)
            sync-ctx (assoc ctx :orc/submit-background! (fn [task] (task) nil))
            result (with-redefs
                    [rm/get-tick-execution-context
                     (fn [context tick-id]
                       (when (and (identical? test-thread (Thread/currentThread))
                                  (nil? @forced)
                                  (cancel-event context tick-id))
                         (reset! forced
                                 {:cancel-seen (cancel-event context tick-id)
                                  :terminal-seen (some #(= :sheet/tree-tick-completed (:event/type %))
                                                       (h/read-tick-events context tick-id))})
                         (processors/assemble-cancelled-execution-trace
                          (assoc sync-ctx :event (cancel-event context tick-id))))
                       (real-context context tick-id))]
                     (sheet/execute ctx wf {} :timeout-ms 1000))
            tick-id (:trace-id result)]
        (is (= :timeout (:status result)))
        (is (some? (:cancel-seen @forced)) "the publisher ran after the cancel")
        (is (false? (boolean (:terminal-seen @forced))) "and before the terminal event")
        (is (h/settle-until! #(some? (trace-of ctx tick-id)) :timeout-ms 5000))
        (Thread/sleep 500)
        (is (= :timeout (:status (trace-of ctx tick-id))))
        (is (= :timeout (:status (node-named (trace-of ctx tick-id) "slow-node"))))
        (is (= 1 (count (trace-facts ctx tick-id))))
        (is (every? #(not= :cancelled (:status %))
                    (trace-facts ctx tick-id))
            "no cancelled revision was ever published")))))

(deftest a-parent-cancel-gives-each-cancelled-child-its-own-cancelled-trace
  (h/with-async-test-context [ctx]
    (let [child (sheet/build-workflow!
                 ctx
                 (sheet/workflow "cancel-child"
                   (sheet/blackboard {:sleep-ms :int :slow-result :string})
                   (sheet/sequence "child-root"
                     (sheet/code "child-slow" :fn (fq "sleep-a-while")
                       :reads [:sleep-ms] :writes [:slow-result]))))
          parent (sheet/build-workflow!
                  ctx
                  (sheet/workflow "cancel-parent"
                    (sheet/blackboard {:sleep-ms :int :slow-result :string})
                    (sheet/sequence "parent-root"
                      (sheet/delegate "cancel-delegate" :target-sheet-id child
                        :reads [:sleep-ms] :writes [:slow-result]))))
          tick-id (random-uuid)
          pending (future (sheet/execute ctx parent {:sleep-ms 5000}
                                         :tick-id tick-id :timeout-ms 20000))
          _ (is (h/settle-until!
                 #(some (fn [e] (and (= :sheet/node-execution-started (:event/type e))
                                     (not= tick-id (:tick-id e))))
                        (h/read-all-events ctx))
                 :timeout-ms 10000))
          child-id (:tick-id (first (filter #(and (= :sheet/tree-tick-started (:event/type %))
                                                  (= tick-id (:parent-tick-id %)))
                                            (h/read-all-events ctx))))
          cancelled (:cancelled (sheet/cancel! ctx tick-id))]
      (deref pending 5000 nil)
      (is (= #{tick-id child-id} (set cancelled)))
      (doseq [id [tick-id child-id]]
        (is (h/settle-until! #(some? (trace-of ctx id)) :timeout-ms 5000)
            (str "no trace for " id))
        (is (= :cancelled (:status (trace-of ctx id))))
        (is (= 1 (count (trace-facts ctx id)))))
      (is (= :cancelled (:status (node-named (trace-of ctx child-id) "child-slow")))))))
