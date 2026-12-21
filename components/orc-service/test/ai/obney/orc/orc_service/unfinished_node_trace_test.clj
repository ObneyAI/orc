(ns ai.obney.orc.orc-service.unfinished-node-trace-test
  "A trace whose execution still has an unfinished node must publish.
   A node with no completion yet is recorded as :running with no :completed-at
   key. A delegate child cut off by its timeout publishes exactly one trace;
   its cut-off node is :timeout, completed at the trace's terminal instant."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.commands :as commands]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn sleep-five-seconds [{:keys [inputs]}]
  (Thread/sleep (long (or (:sleep-ms inputs) 5000)))
  {:slow-result "late"})

(defn sleep-six-seconds [_]
  (Thread/sleep 6000)
  {:slow-result "late"})

(defn throw-immediately [_]
  (throw (ex-info "branch failure" {})))

(defn recover [_]
  {:recovered "yes"})

(defn- fq [n]
  (str "ai.obney.orc.orc-service.unfinished-node-trace-test/" n))

(defn- traced-events [ctx tick-id]
  (filter #(= :sheet/execution-traced (:event/type %))
          (h/read-tick-events ctx tick-id)))

(defn- trace-of [ctx tick-id]
  (get-in (h/run-query ctx {:query/name :sheet/get-trace :trace-id tick-id})
          [:query/result :trace]))

(defn- node-trace-named [trace node-name]
  (first (filter #(= node-name (:node-name %)) (:node-traces trace))))

(deftest a-timed-out-delegate-child-publishes-its-trace
  (testing "a child that reads parent keys publishes one trace whose cut-off node is visible"
    (h/with-async-test-context [ctx]
      (let [child (sheet/build-workflow!
                   ctx
                   (sheet/workflow "unfinished-child"
                     (sheet/blackboard {:sleep-ms :int :slow-result :string})
                     (sheet/sequence "child-root"
                       (sheet/code "slow-node" :fn (fq "sleep-five-seconds")
                         :reads [:sleep-ms] :writes [:slow-result]))))
            parent (sheet/build-workflow!
                    ctx
                    (sheet/workflow "unfinished-parent"
                      (sheet/blackboard {:sleep-ms :int :slow-result :string :recovered :string})
                      (sheet/fallback "parent-root"
                        (sheet/delegate "slow-child" :target-sheet-id child
                          :reads [:sleep-ms] :writes [:slow-result] :timeout-ms 1500)
                        (sheet/code "recover" :fn (fq "recover")
                          :reads [] :writes [:recovered]))))
            result (sheet/execute ctx parent {:sleep-ms 5000} :timeout-ms 20000)
            parent-trace-id (:trace-id result)
            _ (is (h/settle-until! #(some? (trace-of ctx parent-trace-id))))
            parent-trace (trace-of ctx parent-trace-id)
            child-tick-id (first (:child-trace-ids parent-trace))]
        (is (= :success (:status result)))
        (is (uuid? child-tick-id))
        (is (h/settle-until! #(seq (traced-events ctx child-tick-id))
                             :timeout-ms 5000)
            "the child tick published no execution-traced event")
        (is (= 1 (count (traced-events ctx child-tick-id))))
        (let [child-trace (trace-of ctx child-tick-id)
              slow (node-trace-named child-trace "slow-node")]
          (is (some? child-trace) "sheet/get-trace did not find the child trace")
          (is (= :timeout (:status child-trace)))
          (is (some? slow))
          (is (= :timeout (:status slow)))
          (is (= (:completed-at child-trace) (:completed-at slow))
              "the cut-off node completes at the trace's terminal instant")
          (is (string? (:error slow)))
          (is (pos-int? (:node-attempt slow)))
          (is (pos-int? (:max-node-attempts slow)))
          (is (contains? slow :execution-budget-remaining-ms)))
        (Thread/sleep 1500)
        (is (= 1 (count (traced-events ctx child-tick-id))))))))

(deftest a-failed-fail-fast-parallel-publishes-while-a-sibling-still-runs
  (testing "the trace is retrievable at once, then refreshed when the sibling finishes"
    (h/with-async-test-context [ctx]
      (let [wf (sheet/build-workflow!
                ctx
                (sheet/workflow "unfinished-parallel"
                  (sheet/blackboard {:slow-result :string})
                  (sheet/sequence "par-root"
                    (sheet/parallel "par"
                      (sheet/code "boom" :fn (fq "throw-immediately")
                        :reads [] :writes [])
                      (sheet/code "slow-sibling" :fn (fq "sleep-six-seconds")
                        :reads [] :writes [:slow-result])))))
            result (sheet/execute ctx wf {} :timeout-ms 30000)
            tick-id (:trace-id result)
            returned-at (System/currentTimeMillis)]
        (is (= :failure (:status result)))
        (is (h/settle-until! #(some? (trace-of ctx tick-id)) :timeout-ms 2000)
            "trace was not retrievable within 2s of the execute result")
        (is (< (- (System/currentTimeMillis) returned-at) 2500))
        (let [slow (node-trace-named (trace-of ctx tick-id) "slow-sibling")]
          (is (some? slow))
          (is (= :running (:status slow)))
          (is (not (contains? slow :completed-at))))
        (is (h/settle-until!
             #(= :success (:status (node-trace-named (trace-of ctx tick-id)
                                                     "slow-sibling")))
             :timeout-ms 15000)
            "the refreshed trace never showed the sibling as success")))))

;; =============================================================================
;; One trace from either publisher
;; =============================================================================

(defn- slow-workflow! [ctx]
  (sheet/build-workflow!
   ctx
   (sheet/workflow "timeout-direct"
     (sheet/blackboard {:sleep-ms :int :slow-result :string})
     (sheet/sequence "direct-root"
       (sheet/code "slow-node" :fn (fq "sleep-five-seconds")
         :reads [:sleep-ms] :writes [:slow-result])))))

(defn- event-types [ctx tick-id]
  (mapv :event/type (h/read-tick-events ctx tick-id)))

(defn- sync-assembler-context
  "A context whose background trace publication runs inline."
  [ctx]
  (assoc ctx :orc/submit-background! (fn [task] (task) nil)))

(defn- timed-out-node [trace]
  (node-trace-named trace "slow-node"))

(defn finish-after-interrupt [{::keys [interrupted release] :keys [node-id]}]
  (try
    (deref release 15000 nil)
    (catch InterruptedException _
      (deliver interrupted node-id)
      (deref release 15000 nil)))
  {:slow-result "late"})

(deftest shutdown-waits-for-the-worker-of-a-timed-out-leaf
  (let [interrupted (promise)
        release (promise)
        closing (promise)
        ctx (h/create-async-test-context
             {:context {::interrupted interrupted ::release release}})
        stop! es/stop
        stopped (atom false)]
    (try
      (let [wf (sheet/build-workflow!
                ctx (sheet/workflow "finish-after-interrupt"
                      (sheet/blackboard {:slow-result :string})
                      (sheet/code "slow" :fn (fq "finish-after-interrupt")
                        :reads [] :writes [:slow-result])))
            result (sheet/execute ctx wf {} :timeout-ms 1500)
            tick-id (:trace-id result)
            node-id (deref interrupted 5000 nil)
            live? #(logic/live? tick-id node-id {})]
        (is (= :timeout (:status result)))
        (is (= :timeout (:status (trace-of ctx tick-id))))
        (is (uuid? node-id))
        (is (live?) "the worker is still handling the interrupt")
        (with-redefs [es/stop
                      (fn [store]
                        (when (identical? store (:event-store ctx))
                          (deliver closing (live?))
                          (when-not (h/settle-until! #(not (live?)) :timeout-ms 10000)
                            (throw (ex-info "Refusing to close under a live worker" {})))
                          (is (= :timeout (:status (trace-of ctx tick-id))))
                          (is (not-any? #(and (= :sheet/execution-value-written (:event/type %))
                                              (= :slow-result (:key %)))
                                        (h/read-tick-events ctx tick-id))))
                        (stop! store))]
          (let [stopper (future (h/stop-async-context ctx) :stopped)]
            (reset! stopped true)
            (try
              (is (h/settle-until! #(false? (:accepting? @(:orc/background-supervisor ctx)))))
              (is (= :draining (deref closing 300 :draining))
                  "cancelling a future does not mean its worker has stopped")
              (finally (deliver release true)))
            (is (= :stopped (deref stopper 12000 :timeout)))
            (is (= false (deref closing 1000 :timeout))
                "the store and cache stay open through the last completion command"))))
      (finally
        (deliver release true)
        (when-not @stopped (h/stop-async-context ctx))))))

(deftest workers-denied-at-shutdown-leave-the-start-for-redelivery
  (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
    (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
    (let [child (sheet/build-workflow!
                 ctx (sheet/workflow "admission-child"
                       (sheet/blackboard {:recovered :string})
                       (sheet/code "return" :fn (fq "recover") :reads [] :writes [:recovered])))
          calls (atom 0)]
      (with-redefs [llm/predict (fn [& _]
                                  (swap! calls inc)
                                  (throw (ex-info "Unexpected model call" {})))]
        (doseq [[node dispatch]
                [[(sheet/code "leaf" :fn (fq "recover") :reads [] :writes [:recovered])
                  processors/execute-leaf-node]
                 [(sheet/llm-condition "condition" :instruction "Did it finish?"
                    :reads [:question])
                  processors/execute-condition-node]
                 [(sheet/repl-researcher "research" :instruction "Answer the question."
                    :reads [:question] :writes [:recovered] :max-iterations 1)
                  processors/execute-repl-researcher-node]
                 [(sheet/delegate "delegate" :target-sheet-id child
                    :writes [:recovered] :timeout-ms 500)
                  processors/execute-delegate-node]]]
          (testing (str (:name node))
            (let [sid (sheet/build-workflow!
                       ctx (sheet/workflow (str "admission-" (:name node))
                             (sheet/blackboard {:question :string :recovered :string})
                             node))
                  tick (random-uuid)
                  starts #(filterv (fn [e] (= :sheet/node-execution-started (:event/type e)))
                                   (h/read-tick-events ctx tick))
                  denied (promise)
                  refuse! (fn [] (deliver denied (Thread/currentThread)) nil)]
              (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick)
                                       :inputs {:question "Ready?"}))
              (is (h/settle-until! #(seq (starts))))
              (let [start (first (starts))
                    before (h/read-tick-events ctx tick)]
                (dispatch (assoc ctx :event start :orc/acquire-background! refuse!))
                (is (instance? Thread (deref denied 3000 nil)))
                (is (not (identical? (Thread/currentThread) (deref denied 0 nil))))
                (is (h/settle-until! #(not (logic/live? tick (:node-id start) {}))))
                (is (zero? @calls))
                (is (= before (h/read-tick-events ctx tick)))
                (is (not-any? #(= tick (:parent-tick-id %)) (h/read-all-events ctx)))
                (is (= [start] (starts)))
                (sheet/cancel! ctx tick)))))))))

(deftest a-string-keyed-direct-timeout-publishes-a-keyword-keyed-trace
  (testing "caller inputs with string keys still leave a retrievable timeout trace"
    (h/with-async-test-context [ctx]
      (let [wf (slow-workflow! ctx)
            result (sheet/execute ctx wf {"sleep-ms" 4000} :timeout-ms 1000)
            tick-id (:trace-id result)]
        (is (= :timeout (:status result)))
        (is (h/settle-until! #(some? (trace-of ctx tick-id)) :timeout-ms 5000)
            "a timed-out run with string-keyed inputs published no trace")
        (let [trace (trace-of ctx tick-id)]
          (is (= :timeout (:status trace)))
          (is (every? keyword? (keys (:input-snapshot trace))))
          (is (contains? (:input-snapshot trace) :sleep-ms))
          (is (= :timeout (:status (timed-out-node trace)))))))))

(deftest the-timeout-trace-is-the-same-whichever-publisher-saves-first
  (testing "the assembler saves first, the timeout publisher loses, and the evidence is the timeout evidence"
    (h/with-async-test-context [ctx]
      (let [wf (slow-workflow! ctx)
            real-publish! commands/publish!
            test-thread (Thread/currentThread)
            timeout-trace (atom nil)
            timeout-publishing? (atom false)
            timeout-result (atom nil)
            assembler-ctx (sync-assembler-context ctx)
            result (with-redefs
                    [commands/publish!
                     (fn [context trace]
                       (if (and (identical? test-thread (Thread/currentThread))
                                (compare-and-set! timeout-publishing? false true))
                         (do (reset! timeout-trace trace)
                             (processors/refresh-terminal-execution-trace
                              (assoc assembler-ctx :event {:tick-id (:trace-id trace)}))
                             (reset! timeout-result (real-publish! context trace)))
                         (real-publish! context trace)))]
                     (sheet/execute ctx wf {:sleep-ms 4000} :timeout-ms 1000))
            tick-id (:trace-id result)
            stored (trace-of ctx tick-id)]
        (is (= :timeout (:status result)))
        (is (= :cognitect.anomalies/conflict
               (:cognitect.anomalies/category @timeout-result))
            "the timeout publisher lost the creation claim")
        (is (= 1 (count (traced-events ctx tick-id))))
        (is (= :timeout (:status stored)))
        (is (= :timeout (:status (timed-out-node stored))))
        (is (= (:node-traces @timeout-trace) (:node-traces stored))
            "the stored node evidence is the timeout evidence")
        (let [fields [:status :error :started-at :completed-at :duration-ms
                      :terminal-reason :source-event-count :child-trace-ids]]
          (is (= (select-keys @timeout-trace fields) (select-keys stored fields))))
        (is (= (:input-snapshot @timeout-trace) (:input-snapshot stored)))
        (testing "a later refresh with more durable evidence removes none of it"
          (let [root-id (:parent-id (timed-out-node stored))
                sheet-id (:sheet-id stored)]
            (es/append (:event-store ctx)
                       {:tenant-id (:tenant-id ctx)
                        :events [(logic/ephemeral-summary-event
                                  sheet-id tick-id 1
                                  [{:node-id root-id :status :failure
                                    :node-type :sequence}])]})
            (processors/refresh-terminal-execution-trace
             (assoc assembler-ctx :event {:tick-id tick-id}))
            (let [refreshed (trace-of ctx tick-id)]
              (is (< (:source-event-count stored) (:source-event-count refreshed))
                  "the refresh was accepted as a revision")
              (is (= :timeout (:status refreshed)))
              (is (= (:error stored) (:error refreshed)))
              (is (= (:completed-at stored) (:completed-at refreshed)))
              (is (= (timed-out-node stored)
                     (select-keys (timed-out-node refreshed)
                                  (keys (timed-out-node stored))))
                  "every timeout field of the cut-off node survives the revision")
              (is (= (:input-snapshot stored) (:input-snapshot refreshed)))
              (is (= 1 (count (traced-events ctx tick-id)))))))))))

(deftest a-wedge-error-survives-on-the-trace-and-the-cut-off-node
  (testing "expire-run!'s attribution is recorded, not replaced by the generic timeout text"
    (h/with-async-test-context [ctx]
      (let [wf (slow-workflow! ctx)
            runner (future (sheet/execute ctx wf {:sleep-ms 4000} :timeout-ms 3000))
            started? (h/settle-until!
                      #(some (fn [e] (= :sheet/node-execution-started (:event/type e)))
                             (h/read-all-events ctx))
                      :timeout-ms 5000)
            started (first (filter #(= :sheet/tree-tick-started (:event/type %))
                                   (h/read-all-events ctx)))
            tick-id (:tick-id started)
            expired (commands/expire-run! ctx (:sheet-id started) tick-id {} 800
                                          {:grace-ms 0 :seam :test})]
        (is started?)
        (is (true? (:wedged? expired)))
        (is (h/settle-until! #(some? (trace-of ctx tick-id)) :timeout-ms 5000))
        (let [trace (trace-of ctx tick-id)]
          (is (= :timeout (:status trace)))
          (is (= (:error expired) (:error trace)))
          (is (= (:error expired) (:error (timed-out-node trace))))
          (is (= :timeout (:status (timed-out-node trace)))))
        (deref runner 10000 nil)))))

(defn- llm-workflow! [ctx]
  (sheet/build-workflow!
   ctx
   (sheet/workflow "timeout-in-flight-provider"
     (sheet/blackboard {:question :string :answer :string})
     (sheet/sequence "llm-root"
       (sheet/llm "ask" :instruction "Answer the question."
         :reads [:question] :writes [:answer])))))

(defn- hanging-provider
  "A provider call that is still in flight when the execution timeout fires."
  [_provider _module _inputs _options]
  (Thread/sleep 8000)
  {:answer "late"})

(defn- assert-provider-evidence [trace]
  (let [node (node-trace-named trace "ask")]
    (is (= :timeout (:status trace)))
    (is (= :timeout (:status node)))
    (is (= 1 (:provider-attempt node)))
    (is (pos-int? (:max-provider-attempts node)))
    (is (pos-int? (:provider-timeout-ms node)))
    (is (pos-int? (:node-attempt node)))
    (is (pos-int? (:max-node-attempts node)))
    (is (contains? node :execution-budget-remaining-ms))))

(deftest a-provider-call-cut-off-by-the-timeout-keeps-its-attempt-evidence
  (testing "the stored cut-off node carries the in-flight provider attempt"
    (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
      (let [wf (llm-workflow! ctx)
            result (with-redefs [llm/predict hanging-provider]
                     (sheet/execute ctx wf {:question "why"} :timeout-ms 1500))
            tick-id (:trace-id result)]
        (is (= :timeout (:status result)))
        (is (h/settle-until! #(some? (trace-of ctx tick-id)) :timeout-ms 5000))
        (assert-provider-evidence (trace-of ctx tick-id)))))
  (testing "the same evidence when the assembler saves first, so it comes from the durable terminal event"
    (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
      (let [wf (llm-workflow! ctx)
            real-publish! commands/publish!
            test-thread (Thread/currentThread)
            timeout-publishing? (atom false)
            timeout-result (atom nil)
            assembler-ctx (sync-assembler-context ctx)
            result (with-redefs
                    [llm/predict hanging-provider
                     commands/publish!
                     (fn [context trace]
                       (if (and (identical? test-thread (Thread/currentThread))
                                (compare-and-set! timeout-publishing? false true))
                         (do (processors/refresh-terminal-execution-trace
                              (assoc assembler-ctx :event {:tick-id (:trace-id trace)}))
                             (reset! timeout-result (real-publish! context trace)))
                         (real-publish! context trace)))]
                     (sheet/execute ctx wf {:question "why"} :timeout-ms 1500))
            tick-id (:trace-id result)]
        (is (= :cognitect.anomalies/conflict
               (:cognitect.anomalies/category @timeout-result))
            "the timeout publisher lost the creation claim")
        (is (= 1 (count (traced-events ctx tick-id))))
        (assert-provider-evidence (trace-of ctx tick-id))))))

(deftest a-cut-off-node-reports-the-budget-left-at-the-cut-off
  (testing "an ordinary timeout leaves nothing: the remainder is exactly deadline minus the terminal instant, floored at 0"
    (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
      (let [wf (llm-workflow! ctx)
            result (with-redefs [llm/predict hanging-provider]
                     (sheet/execute ctx wf {:question "why"} :timeout-ms 1500))
            tick-id (:trace-id result)]
        (is (h/settle-until! #(some? (trace-of ctx tick-id)) :timeout-ms 5000))
        (let [trace (trace-of ctx tick-id)
              node (node-trace-named trace "ask")]
          (is (= 0 (:execution-budget-remaining-ms node)))
          (is (<= (:provider-timeout-ms node) 1500)
              "the starting allowance is unchanged")))))
  (testing "a cut-off before the deadline reports the positive remainder"
    (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
      (let [wf (llm-workflow! ctx)
            in-flight? (promise)
            runner (future
                     (with-redefs [llm/predict (fn [& args]
                                                 (deliver in-flight? true)
                                                 (apply hanging-provider args))]
                       (sheet/execute ctx wf {:question "why"} :timeout-ms 60000)))
            _ (is (some? (deref in-flight? 10000 nil)))
            started (first (filter #(= :sheet/tree-tick-started (:event/type %))
                                   (h/read-all-events ctx)))
            tick-id (:tick-id started)
            attempt (first (vals (logic/attempts-for-tick tick-id)))
            deadline (:execution-deadline-ms attempt)
            _ (is (pos-int? deadline))
            _ (Thread/sleep 5)
            _ (commands/expire-run! ctx (:sheet-id started) tick-id {} 800
                                    {:grace-ms 0 :seam :test})]
        (is (h/settle-until! #(some? (trace-of ctx tick-id)) :timeout-ms 5000))
        (let [trace (trace-of ctx tick-id)
              node (node-trace-named trace "ask")
              terminal-ms (logic/timestamp-ms (:completed-at trace))
              remaining (:execution-budget-remaining-ms node)]
          (is (= :timeout (:status node)))
          (is (pos? remaining))
          (is (= (- deadline terminal-ms) remaining)
              "exactly deadline minus the terminal instant")
          (is (> (:provider-timeout-ms node) remaining)
              "the starting allowance is larger than what was left"))
        (future-cancel runner)))))

(deftest a-delegate-child-trace-lists-the-inputs-it-borrowed-from-its-parent
  (testing "the child's input snapshot holds the profile of the parent's value, never the value"
    (h/with-async-test-context [ctx]
      (let [child (sheet/build-workflow!
                   ctx
                   (sheet/workflow "borrow-child"
                     (sheet/blackboard {:sleep-ms :int :slow-result :string})
                     (sheet/sequence "child-root"
                       (sheet/code "slow-node" :fn (fq "sleep-five-seconds")
                         :reads [:sleep-ms] :writes [:slow-result]))))
            parent (sheet/build-workflow!
                    ctx
                    (sheet/workflow "borrow-parent"
                      (sheet/blackboard {:sleep-ms :int :slow-result :string})
                      (sheet/sequence "parent-root"
                        (sheet/delegate "borrow-delegate" :target-sheet-id child
                          :reads [:sleep-ms] :writes [:slow-result]))))
            result (sheet/execute ctx parent {:sleep-ms 40} :timeout-ms 20000)
            parent-id (:trace-id result)
            _ (is (h/settle-until! #(some? (trace-of ctx parent-id)) :timeout-ms 5000))
            parent-trace (trace-of ctx parent-id)
            child-id (first (:child-trace-ids parent-trace))
            _ (is (uuid? child-id))
            _ (is (h/settle-until! #(some? (trace-of ctx child-id)) :timeout-ms 5000))
            child-trace (trace-of ctx child-id)]
        (is (= :success (:status result)))
        (testing "a direct run's snapshot is unchanged"
          (is (= {:type :other :length 2} (get-in parent-trace [:input-snapshot :sleep-ms]))))
        (is (contains? (:input-snapshot child-trace) :sleep-ms)
            "the borrowed input is listed")
        (is (= {:type :other :length 2} (get-in child-trace [:input-snapshot :sleep-ms]))
            "it is the profile of the exact source value")
        (is (not-any? #(= 40 %) (tree-seq coll? seq (:input-snapshot child-trace)))
            "no raw value in the trace")
        (is (not (contains? (:output-snapshot child-trace) :sleep-ms)))))))
