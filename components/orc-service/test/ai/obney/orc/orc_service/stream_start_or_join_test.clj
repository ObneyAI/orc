(ns ai.obney.orc.orc-service.stream-start-or-join-test
  "JoinWorkflowExecution and RejectConflictingExecutionIdentifier
   (specs/orc-service.allium) through the streaming start, `execute-stream`.
   Starting with the identifier of an existing execution and the same request
   joins it, exactly as the blocking `execute` does: every joined caller
   receives the terminal result and a joined caller whose own wait expires
   times out alone."
  (:require [clojure.core.async :as async]
            [clojure.test :refer [deftest is]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def runs (atom 0))

(defn slow-echo [{:keys [inputs]}]
  (swap! runs inc)
  (Thread/sleep 1500)
  {:a (str "echo:" (:q inputs))})

(defn- build! [ctx workflow-name]
  (sheet/build-workflow!
   ctx (sheet/workflow workflow-name
         (sheet/blackboard {:q :string :a :string})
         (sheet/code "slow" :fn "ai.obney.orc.orc-service.stream-start-or-join-test/slow-echo"
                     :reads [:q] :writes [:a]))))

(defn- terminal-events [ctx tick-id]
  (into [] (es/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx)
                     :types #{:sheet/tree-tick-completed}
                     :tags #{[:tick tick-id]}})))

(defn- show [r] (if (map? r) (select-keys r [:status :error :outputs :trace-id :reason]) r))

(defn- drain-events
  "Take envelopes from `ch` until it closes or `wait-ms` passes. Returns
   {:events [...] :closed? bool}."
  [ch wait-ms]
  (let [deadline (+ (System/currentTimeMillis) wait-ms)]
    (loop [acc []]
      (let [left (- deadline (System/currentTimeMillis))]
        (if (<= left 0)
          {:events acc :closed? false}
          (let [[v port] (async/alts!! [ch (async/timeout left)])]
            (cond (not= port ch) {:events acc :closed? false}
                  (nil? v) {:events acc :closed? true}
                  :else (recur (conj acc v)))))))))

(defn- elapsed-ms [t0] (/ (- (System/nanoTime) t0) 1e6))

(deftest streaming-a-finished-execution-delivers-its-result-promptly
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "stream-join-finished")
          tick-id (random-uuid)
          r1 (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000)
          t0 (System/nanoTime)
          {:keys [result close!]} (sheet/execute-stream ctx sheet-id {:q "x"}
                                                        :tick-id tick-id :timeout-ms 8000)
          r2 (deref result 4000 ::hung)
          took (elapsed-ms t0)]
      (try
        (is (= :success (:status r1)))
        (is (= :success (:status r2)) (pr-str (show r2)))
        (is (= (:outputs r1) (:outputs r2)))
        (is (< took 3000) (str "delivered in " took " ms, well under the 8000 ms timeout"))
        (is (= [:success] (mapv :root-status (terminal-events ctx tick-id)))
            "no terminal timeout event was written")
        (is (= 1 @runs))
        (finally (close!))))))

(deftest a-concurrent-execute-and-execute-stream-run-the-work-once
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "stream-join-concurrent")
          tick-id (random-uuid)
          f1 (future (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000))
          _ (Thread/sleep 300)
          {:keys [result close!]} (sheet/execute-stream ctx sheet-id {:q "x"}
                                                        :tick-id tick-id :timeout-ms 8000)
          r2 (deref result 20000 ::hung)
          r1 (deref f1 20000 ::hung)]
      (try
        (is (= :success (:status r1)) (pr-str (show r1)))
        (is (= :success (:status r2)) (pr-str (show r2)))
        (is (= (:outputs r1) (:outputs r2)))
        (is (= 1 @runs) "the work ran once")
        (is (= [:success] (mapv :root-status (terminal-events ctx tick-id)))
            "exactly one terminal event, a success")
        (finally (close!))))))

(deftest simultaneous-execute-and-execute-stream-starts-run-once
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "stream-join-simultaneous")
          tick-id (random-uuid)
          gate (promise)
          f1 (future @gate (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000))
          f2 (future @gate (sheet/execute-stream ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000))
          _ (deliver gate :go)
          r1 (deref f1 20000 ::hung)
          s2 (deref f2 20000 ::hung)
          r2 (deref (:result s2) 20000 ::hung)]
      (try
        (is (= :success (:status r1)) (pr-str (show r1)))
        (is (= :success (:status r2)) (pr-str (show r2)))
        (is (= 1 @runs) "the work ran once")
        (is (= [:success] (mapv :root-status (terminal-events ctx tick-id))))
        (finally ((:close! s2)))))))

(deftest streaming-an-existing-identifier-with-a-different-input-is-refused
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "stream-join-conflict")
          tick-id (random-uuid)
          r1 (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000)
          {:keys [result close!]} (sheet/execute-stream ctx sheet-id {:q "DIFFERENT"}
                                                        :tick-id tick-id :timeout-ms 8000)
          r2 (deref result 4000 ::hung)]
      (try
        (is (= :success (:status r1)))
        (is (= :failure (:status r2)) (pr-str (show r2)))
        (is (= :execution-identifier-conflict (:reason r2)) (pr-str (show r2)))
        (is (nil? (:outputs r2)) "the first run's result is never handed to a different request")
        (is (= 1 @runs))
        (finally (close!))))))

(deftest a-streaming-joiner-whose-wait-expires-does-not-time-out-the-execution
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "stream-join-short-wait")
          tick-id (random-uuid)
          f1 (future (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000))
          _ (Thread/sleep 300)
          {:keys [result close!]} (sheet/execute-stream ctx sheet-id {:q "x"}
                                                        :tick-id tick-id :timeout-ms 200)
          r2 (deref result 4000 ::hung)
          r1 (deref f1 20000 ::hung)]
      (try
        (is (= :timeout (:status r2)) (pr-str (show r2)))
        (is (= :success (:status r1)) (pr-str (show r1)))
        (is (= [:success] (mapv :root-status (terminal-events ctx tick-id)))
            "the joiner's expiry wrote no terminal timeout")
        (finally (close!))))))

(deftest a-streaming-joiner-of-a-finished-execution-has-its-stream-closed
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "stream-join-finished-closes")
          tick-id (random-uuid)
          _ (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000)
          t0 (System/nanoTime)
          {:keys [events-ch result close!]} (sheet/execute-stream ctx sheet-id {:q "x"}
                                                                  :tick-id tick-id :timeout-ms 8000)
          {:keys [events closed?]} (drain-events events-ch 3000)
          took (elapsed-ms t0)]
      (try
        (is (= :success (:status (deref result 1000 ::hung))))
        (is (= [:stream-closed] (mapv :orc.stream/type events)) (pr-str (mapv :orc.stream/type events)))
        (is (= :completed (:reason (last events))))
        (is closed? "the events channel closed")
        (is (< took 2500) (str "closed in " took " ms"))
        (finally (close!))))))

(deftest a-conflicting-streaming-request-does-not-disturb-the-original-stream
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "stream-join-conflict-isolated")
          tick-id (random-uuid)
          s1 (sheet/execute-stream ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000)
          _ (Thread/sleep 300)
          s2 (sheet/execute-stream ctx sheet-id {:q "DIFFERENT"} :tick-id tick-id :timeout-ms 8000)
          r2 (deref (:result s2) 4000 ::hung)
          r1 (deref (:result s1) 20000 ::hung)
          {:keys [events closed?]} (drain-events (:events-ch s1) 5000)
          types (mapv :orc.stream/type events)]
      (try
        (is (= :failure (:status r2)) (pr-str (show r2)))
        (is (= :execution-identifier-conflict (:reason r2)) (pr-str (show r2)))
        (is (= :success (:status r1)) (pr-str (show r1)))
        (is (not-any? #{:error} types) (pr-str types))
        (is (= [:tick-completed :stream-closed] (vec (take-last 2 types))) (pr-str types))
        (is (= :completed (:reason (last events))))
        (is closed?)
        (finally ((:close! s1)) ((:close! s2)))))))
