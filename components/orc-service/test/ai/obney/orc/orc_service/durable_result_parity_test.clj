(ns ai.obney.orc.orc-service.durable-result-parity-test
  "Public-boundary parity between initial completion delivery and durable retry."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.trace-time :as trace-time]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn seed-value [_]
  {:seed "ready"})

(def cancellation-entered (atom nil))
(def cancellation-release (atom nil))

(defn wait-for-cancellation [_]
  (deliver @cancellation-entered true)
  (deref @cancellation-release 5000 nil)
  {:output "late"})

(defn slow-output [_]
  (Thread/sleep 5000)
  {:output "late"})

(defn- reset-cancellation! []
  (reset! cancellation-entered (promise))
  (reset! cancellation-release (promise)))

(defn- publish! [ctx workflow]
  (let [sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply!
     ctx
     (h/make-publish-version-command
      sheet-id :description "durable result parity"))
    sheet-id))

(deftest completed-retry-preserves-aggregate-and-per-node-usage
  (testing "a compatible completed retry returns the same durable usage ledger"
    (h/with-async-test-context [ctx]
      (let [sheet-id (publish!
                      ctx
                      (orc/workflow "durable result usage parity"
                        (orc/blackboard {:answer :string})
                        (orc/llm "answer"
                          :instruction "Answer."
                          :reads []
                          :writes [:answer])))
            tick-id (random-uuid)
            usage {:prompt-tokens 7 :completion-tokens 3 :total-tokens 10}]
        (with-redefs [llm/predict (fn [& _]
                                    {:outputs {:answer "ok"}
                                     :usage usage})]
          (let [first-result (orc/execute (assoc ctx :llm-provider :test)
                                          sheet-id {}
                                          :tick-id tick-id
                                          :use-version 1
                                          :timeout-ms 3000)
                retry-result (orc/execute (assoc ctx :llm-provider :test)
                                          sheet-id {}
                                          :tick-id tick-id
                                          :use-version 1
                                          :timeout-ms 3000)]
            (is (= :success (:status first-result)))
            (is (= usage (dissoc (:usage first-result) :by-node)))
            (is (= (dissoc first-result :duration-ms)
                   (dissoc retry-result :duration-ms)))
            (is (= usage (-> first-result :usage :by-node vals first)))
            (is (= usage (-> first-result :node-trace first :usage)))))))))

(deftest completed-retry-preserves-structured-failure-evidence-and-trace-order
  (testing "the first failure and its compatible retry expose one canonical durable trace"
    (h/with-async-test-context [ctx]
      (let [sheet-id
            (publish!
             ctx
             (orc/workflow "durable structured failure parity"
               (orc/blackboard {:seed :string :answer :string})
               (orc/sequence "main"
                 (orc/code "seed"
                   :fn "ai.obney.orc.orc-service.durable-result-parity-test/seed-value"
                   :reads []
                   :writes [:seed])
                 (orc/llm "answer"
                   :instruction "Return an answer."
                   :reads []
                   :writes [:answer]))))
            tick-id (random-uuid)
            calls (atom 0)
            usage {:prompt-tokens 7 :completion-tokens 3 :total-tokens 10}
            provider-evidence {:provider "deterministic-provider"
                               :model "deterministic-model"
                               :response-id "response-malformed-tool"
                               :finish-reason "tool_calls"
                               :tool-call-present? true
                               :tool-call-name "submit_response"
                               :output-truncated? false}]
        (with-redefs [llm/predict
                      (fn [& _]
                        (let [attempt (swap! calls inc)]
                          (throw
                           (ex-info
                            "Tool call arguments could not be decoded"
                            {:failure-kind :tool-call-parsing-failed
                             :provider-evidence
                             (assoc provider-evidence :usage
                                    (if (= 1 attempt)
                                      {:prompt-tokens 0
                                       :completion-tokens 0
                                       :total-tokens 0}
                                      usage))}))))]
          (let [execute #(orc/execute (assoc ctx :llm-provider :deterministic-provider)
                                      sheet-id {}
                                      :tick-id tick-id
                                      :use-version 1
                                      :timeout-ms 3000)
                first-result (execute)
                retry-result (execute)
                failure (some #(when (= :failure (:status %)) %)
                              (:node-trace first-result))
                timestamps (map :timestamp (:node-trace first-result))]
            (is (= :failure (:status first-result)))
            (is (= (dissoc first-result :duration-ms)
                   (dissoc retry-result :duration-ms)))
            (is (= 2 @calls) "the provider retry is part of the persisted usage total")
            (is (= usage (dissoc (:usage first-result) :by-node)))
            (is (= usage (-> first-result :usage :by-node vals first)))
            (is (= :tool-call-parsing-failed (:failure-kind failure)))
            (is (= "response-malformed-tool"
                   (get-in failure [:provider-evidence :response-id])))
            (is (= 10 (get-in failure
                              [:provider-evidence :usage :total-tokens])))
            (is (= usage (:usage failure)))
            (is (every? (fn [[left right]]
                          (not (pos? (trace-time/compare-timestamps left right))))
                        (partition 2 1 timestamps)))))))))

(deftest completed-retry-preserves-explicit-cancellation
  (testing "a compatible retry reconstructs cancellation instead of timing out"
    (h/with-async-test-context [ctx]
      (reset-cancellation!)
      (let [sheet-id
            (publish!
             ctx
             (orc/workflow "durable cancellation parity"
               (orc/blackboard {:output :string})
               (orc/code "wait"
                 :fn "ai.obney.orc.orc-service.durable-result-parity-test/wait-for-cancellation"
                 :reads []
                 :writes [:output])))
            tick-id (random-uuid)
            stream (orc/execute-stream ctx sheet-id {}
                                       :tick-id tick-id
                                       :use-version 1
                                       :timeout-ms 3000)]
        (try
          (is (= true (deref @cancellation-entered 2000 ::not-entered)))
          (is (= [tick-id] (:cancelled (orc/cancel! ctx tick-id))))
          (let [first-result (deref (:result stream) 2000 ::caller-timeout)
                retry-result (orc/execute ctx sheet-id {}
                                          :tick-id tick-id
                                          :use-version 1
                                          :timeout-ms 3000)]
            (is (= :failure (:status first-result)))
            (is (true? (:cancelled? first-result)))
            (is (= (dissoc first-result :duration-ms)
                   (dissoc retry-result :duration-ms))))
          (finally
            (deliver @cancellation-release true)
            ((:close! stream))))))))

(deftest completed-retry-preserves-timeout-classification
  (testing "the timeout cancellation marker reconstructs timeout, not user cancellation"
    (h/with-async-test-context [ctx]
      (let [sheet-id
            (publish!
             ctx
             (orc/workflow "durable timeout parity"
               (orc/blackboard {:output :string})
               (orc/code "slow"
                 :fn "ai.obney.orc.orc-service.durable-result-parity-test/slow-output"
                 :reads []
                 :writes [:output])))
            tick-id (random-uuid)
            execute #(orc/execute ctx sheet-id {}
                                  :tick-id tick-id
                                  :use-version 1
                                  :timeout-ms 100)
            first-result (execute)
            retry-result (execute)]
        (is (= :timeout (:status first-result)))
        (is (= (dissoc first-result :duration-ms)
               (dissoc retry-result :duration-ms)))
        (is (not (:cancelled? retry-result)))))))

(deftest streamed-and-blocking-retries-share-the-provenance-policy
  (testing "streaming and blocking callers both opt into the canonical output sources"
    (h/with-async-test-context [ctx]
      (let [sheet-id
            (publish!
             ctx
             (orc/workflow "durable provenance parity"
               (orc/blackboard {:seed :string})
               (orc/code "seed"
                 :fn "ai.obney.orc.orc-service.durable-result-parity-test/seed-value"
                 :reads []
                 :writes [:seed])))
            tick-id (random-uuid)
            stream (orc/execute-stream ctx sheet-id {}
                                       :tick-id tick-id
                                       :use-version 1
                                       :return-references? true
                                       :timeout-ms 3000)]
        (try
          (let [streamed-result (deref (:result stream) 3000 ::caller-timeout)
                retry-result (orc/execute ctx sheet-id {}
                                          :tick-id tick-id
                                          :use-version 1
                                          :return-references? true
                                          :timeout-ms 3000)]
            (is (= (dissoc streamed-result :duration-ms)
                   (dissoc retry-result :duration-ms)))
            (is (uuid? (get-in streamed-result [:output-sources :seed :event-id]))))
          (finally
            ((:close! stream))))))))
