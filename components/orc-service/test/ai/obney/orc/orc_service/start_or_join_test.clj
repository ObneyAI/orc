(ns ai.obney.orc.orc-service.start-or-join-test
  "JoinWorkflowExecution and RejectConflictingExecutionIdentifier
   (specs/orc-service.allium). The execution identifier is the caller-supplied
   :tick-id of `execute`. Starting with the identifier of an existing execution
   and the same request joins it: every joined caller receives the terminal
   result and joining never displaces a waiting caller. The same identifier
   with a different request is refused."
  (:require [clojure.string :as str]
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
         (sheet/code "slow" :fn "ai.obney.orc.orc-service.start-or-join-test/slow-echo"
                     :reads [:q] :writes [:a]))))

(defn- terminal-events [ctx tick-id]
  (into [] (es/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx)
                     :types #{:sheet/tree-tick-completed}
                     :tags #{[:tick tick-id]}})))

(defn- started-count [ctx tick-id]
  (count (into [] (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :types #{:sheet/tree-tick-started}
                            :tags #{[:tick tick-id]}}))))

(defn- show [r] (if (map? r) (select-keys r [:status :error :outputs :trace-id :reason]) r))

(deftest concurrent-callers-with-one-identifier-and-request-both-get-the-result
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "join-concurrent")
          tick-id (random-uuid)
          f1 (future (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000))
          _ (Thread/sleep 300)
          f2 (future (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000))
          r1 (deref f1 20000 ::hung)
          r2 (deref f2 20000 ::hung)]
      (is (= :success (:status r1)) (pr-str (show r1)))
      (is (= :success (:status r2)) (pr-str (show r2)))
      (is (= (:outputs r1) (:outputs r2)))
      (is (= 1 @runs) "the work ran once")
      (is (= 1 (started-count ctx tick-id)))
      (is (= [:success] (mapv :root-status (terminal-events ctx tick-id)))
          "no terminal timeout event was written after success"))))

(deftest simultaneous-starts-with-one-identifier-and-request-run-once
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "join-simultaneous")
          tick-id (random-uuid)
          gate (promise)
          start! #(future @gate (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000))
          fs [(start!) (start!) (start!)]
          _ (deliver gate :go)
          rs (mapv #(deref % 20000 ::hung) fs)]
      (is (every? #(= :success (:status %)) rs) (pr-str (mapv show rs)))
      (is (= 1 (count (distinct (map :outputs rs)))))
      (is (= 1 @runs) "the work ran once")
      (is (= 1 (started-count ctx tick-id))))))

(deftest a-later-start-with-a-different-input-is-refused
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "join-conflict-later")
          tick-id (random-uuid)
          r1 (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000)
          r2 (sheet/execute ctx sheet-id {:q "DIFFERENT"} :tick-id tick-id :timeout-ms 8000)]
      (is (= :success (:status r1)))
      (is (= :failure (:status r2)) (pr-str (show r2)))
      (is (= :execution-identifier-conflict (:reason r2)) (pr-str (show r2)))
      (is (str/includes? (str (:error r2)) "execution-identifier-conflict") (pr-str (:error r2)))
      (is (nil? (:outputs r2)) "the first run's result is never handed to a different request")
      (is (= 1 @runs))
      (is (= 1 (started-count ctx tick-id))))))

(deftest a-concurrent-start-with-a-different-input-is-refused-and-the-first-completes
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "join-conflict-concurrent")
          tick-id (random-uuid)
          f1 (future (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000))
          _ (Thread/sleep 300)
          r2 (sheet/execute ctx sheet-id {:q "DIFFERENT"} :tick-id tick-id :timeout-ms 8000)
          r1 (deref f1 20000 ::hung)]
      (is (= :failure (:status r2)) (pr-str (show r2)))
      (is (= :execution-identifier-conflict (:reason r2)))
      (is (= :success (:status r1)) (pr-str (show r1)))
      (is (= {:q "x" :a "echo:x"} (:outputs r1)))
      (is (= 1 @runs)))))

(deftest a-start-for-a-different-workflow-with-an-existing-identifier-is-refused
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-a (build! ctx "join-workflow-a")
          sheet-b (build! ctx "join-workflow-b")
          tick-id (random-uuid)
          r1 (sheet/execute ctx sheet-a {:q "x"} :tick-id tick-id :timeout-ms 8000)
          r2 (sheet/execute ctx sheet-b {:q "x"} :tick-id tick-id :timeout-ms 8000)]
      (is (= :success (:status r1)))
      (is (= :failure (:status r2)) (pr-str (show r2)))
      (is (= :execution-identifier-conflict (:reason r2))))))

(deftest a-joined-caller-whose-wait-expires-does-not-time-out-the-execution
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build! ctx "join-short-wait")
          tick-id (random-uuid)
          f1 (future (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 8000))
          _ (Thread/sleep 300)
          r2 (sheet/execute ctx sheet-id {:q "x"} :tick-id tick-id :timeout-ms 200)
          r1 (deref f1 20000 ::hung)]
      (is (= :timeout (:status r2)) (pr-str (show r2)))
      (is (= :success (:status r1)) (pr-str (show r1)))
      (is (= [:success] (mapv :root-status (terminal-events ctx tick-id)))))))
