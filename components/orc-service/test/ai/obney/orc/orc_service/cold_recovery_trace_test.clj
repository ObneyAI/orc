(ns ai.obney.orc.orc-service.cold-recovery-trace-test
  "ExecutionRecovery.resume and ExecutionDurability.TerminalTracePublication."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def calls (atom []))

(defn increment-value [{:keys [inputs]}]
  (swap! calls conj (:n inputs))
  {:out (inc (:n inputs))})

(defn- workflow []
  (sheet/workflow "reopen-terminal"
    (sheet/blackboard {:n :int :out :int})
    (sheet/code "increment"
      :fn "ai.obney.orc.orc-service.cold-recovery-trace-test/increment-value"
      :reads [:n] :writes [:out])))

(defn- trace [ctx id]
  (get-in (h/run-query ctx (h/make-get-trace-query id)) [:query/result :trace]))

(defn- evidence [ctx id kind]
  (filterv #(= kind (:event/type %)) (h/read-tick-events ctx id)))

(deftest cold-recovery-only-resumes-the-abandoned-start
  (let [db (str (System/getProperty "java.io.tmpdir") "/orc-recovery-" (random-uuid) ".sqlite")
        opts {:event-store-conn {:type :sqlite :database-file db :maximum-pool-size 3}
              :context {:tenant-id (random-uuid)}}
        abandoned (random-uuid)]
    (reset! calls [])
    (try
      (let [[old-id old-trace original]
            (h/with-async-test-context [ctx opts]
              (let [sid (sheet/build-workflow! ctx (workflow))
                    result (sheet/execute ctx sid {:n 2})
                    id (:trace-id result)]
                (is (= 3 (get-in result [:outputs :out])))
                (is (h/settle-until! #(= :success (:status (trace ctx id)))))
                (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
                (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id abandoned)
                                          :inputs {:n 7}))
                (is (h/settle-until! #(seq (evidence ctx abandoned :sheet/node-execution-started))))
                (is (= [2] @calls))
                [id (trace ctx id) (first (evidence ctx abandoned :sheet/node-execution-started))]))]
        (h/with-async-test-context [ctx opts]
          (let [later (assoc ctx :orc/clock-fn #(.plusSeconds (java.time.Instant/now) 3600))]
            (is (= [abandoned] (mapv :tick-id (rm/get-all-active-executions ctx))))
            (is (= old-trace (trace ctx old-id)))
            (is (= 3 (get-in (sheet/get-execution-result ctx old-id) [:outputs :out])))
            (is (= [(:event/id original)]
                   (mapv :original-start-event-id (filter :resumed? (sheet/resume-in-progress! later)))))
            (is (h/settle-until! #(= :success (:status (trace ctx abandoned))) :timeout-ms 10000))
            (is (= 8 (get-in (sheet/get-execution-result ctx abandoned) [:outputs :out])))
            (is (empty? (rm/get-all-active-executions ctx)))
            (is (empty? (sheet/resume-in-progress! later)))
            (is (= [2 7] @calls))
            (is (= 1 (count (evidence ctx abandoned :sheet/node-execution-completed))))
            (is (= old-trace (trace ctx old-id))))))
      (finally
        (doseq [suffix ["" "-wal" "-shm"]]
          (io/delete-file (str db suffix) true))))))

(deftest concurrent-terminal-deliveries-create-one-trace
  (h/with-async-test-context [ctx]
    (tp/stop (get-in ctx [:processors :sheet/assemble-execution-trace]))
    (let [sid (sheet/build-workflow! ctx (workflow))
          result (sheet/execute ctx sid {:n 11})
          id (:trace-id result)
          terminal (first (evidence ctx id :sheet/tree-tick-completed))
          barrier (java.util.concurrent.CyclicBarrier. 4)
          attempts (atom [])
          process cp/process-command
          delivery (assoc ctx :event terminal
                              :orc/submit-background!
                              (fn [task]
                                (.await barrier 10 java.util.concurrent.TimeUnit/SECONDS)
                                (task)))]
      (is (= 12 (get-in result [:outputs :out])))
      (is (= :success (:root-status terminal)))
      (is (nil? (trace ctx id)))
      (with-redefs [cp/process-command
                    (fn [{:keys [command] :as context}]
                      (when (= id (:trace-id command))
                        (swap! attempts conj (:command/name command)))
                      (process context))]
        (let [workers (mapv (fn [_] (future (processors/assemble-execution-trace delivery))) (range 4))]
          (doseq [worker workers]
            (is (nil? (deref worker 15000 ::timeout))))))
      (is (= [:sheet/store-execution-trace] @attempts))
      (is (= 1 (count (evidence ctx id :sheet/execution-traced))))
      (is (empty? (evidence ctx id :sheet/execution-trace-refreshed)))
      (is (= [:success] (mapv :status (:node-traces (trace ctx id))))))))
