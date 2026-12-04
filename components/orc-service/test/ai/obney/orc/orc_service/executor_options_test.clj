(ns ai.obney.orc.orc-service.executor-options-test
  (:require [ai.obney.orc.orc-service.core.dsl :as dsl]
            [ai.obney.orc.orc-service.core.executor :as executor]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]))

(def test-blackboard
  {:question {:key :question
              :schema :string
              :value "What is 2+2?"
              :version 1}
   :answer {:key :answer
            :schema :string
            :value nil
            :version 0}})

(deftest llm-dsl-preserves-node-options
  (testing "llm nodes carry per-node executor options"
    (let [node (dsl/llm "answer"
                 :model "qwen/qwen3.7-max"
                 :instruction "Answer the question."
                 :reads [:question]
                 :writes [:answer]
                 :options {:use-function-calling? true})]
      (is (= {:use-function-calling? true} (:options node))))))

(deftest build-workflow-persists-node-options
  (testing "workflow build stores llm options on persisted sheet nodes"
    (h/with-async-test-context [ctx]
      (let [wf (sheet/workflow "executor-options"
                 (sheet/blackboard {:question :string
                                    :answer :string})
                 (sheet/llm "answer"
                   :model "qwen/qwen3.7-max"
                   :instruction "Answer the question."
                   :reads [:question]
                   :writes [:answer]
                   :options {:use-function-calling? true}))
            sheet-id (sheet/build-workflow! ctx wf)
            llm-node (first (filter #(= "answer" (:name %))
                                    (sheet/get-nodes-for-sheet ctx sheet-id)))]
        (is (= {:use-function-calling? true} (:options llm-node)))))))

(deftest execute-ai-preserves-explicit-function-calling-option
  (testing "node options override tick options and are passed to ORC LLM"
    (let [captured-options (atom nil)
          node {:type :leaf
                :executor :ai
                :model "qwen/qwen3.7-max"
                :instruction "Answer the question."
                :reads [:question]
                :writes [:answer]
                :options {:use-function-calling? true}}]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs options]
                      (reset! captured-options options)
                      {:outputs {:answer "4"}
                       :raw-response "verbatim provider response"
                       :usage {:prompt_tokens 10
                               :completion_tokens 2
                               :total_tokens 12}})]
        (let [result (executor/execute-leaf
                       node test-blackboard :openrouter
                       :options {:use-function-calling? false})]
          (is (= :success (:status result)))
          (is (= "4" (get-in result [:outputs :answer])))
          (is (= "verbatim provider response" (:raw-response result)))
          (is (= false (:validate? @captured-options)))
          (is (= true (:with-metadata? @captured-options)))
          (is (= true (:use-function-calling? @captured-options)))))))

  (testing "marker parsing remains the default when no option is provided"
    (let [captured-options (atom nil)
          node {:type :leaf
                :executor :ai
                :model "google/gemini-2.5-flash"
                :instruction "Answer the question."
                :reads [:question]
                :writes [:answer]}]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs options]
                      (reset! captured-options options)
                      {:outputs {:answer "4"}})]
        (let [result (executor/execute-leaf node test-blackboard :openrouter)]
          (is (= :success (:status result)))
          (is (= false (:use-function-calling? @captured-options))))))))

;; =============================================================================
;; MC-0 fix #1 — :llm-condition MUST request :with-metadata? true
;; =============================================================================
;; REGRESSION: llm/predict returns TWO shapes depending on :with-metadata?:
;;   - with :with-metadata? true  → {:outputs {:result true} :usage … :model …}
;;   - WITHOUT it                 → the bare parsed map {:result true}
;; execute-llm-condition reads (get-in response [:outputs :result]). Without the
;; :with-metadata? true flag, ORC LLM returns the BARE map, so [:outputs :result]
;; is nil → (boolean nil) → the condition ALWAYS evaluates false (every
;; :llm-condition silently failed; this killed all EB9 resilience). This test
;; simulates the public ORC LLM boundary's dual-shape behavior and asserts true.

(def condition-blackboard
  {:claim {:key :claim
           :schema :string
           :value "The sky is blue."
           :version 1}})

(deftest llm-condition-requests-metadata-and-parses-result
  (testing "execute-llm-condition returns the LLM's true answer because it calls
            llm/predict with :with-metadata? true (so the {:outputs {:result …}}
            envelope is returned, not the bare parsed map). RED without the flag:
            the bare map yields nil at [:outputs :result] → boolean false."
    (let [captured-options (atom nil)
          node {:type :llm-condition
                :name "is-blue?"
                :model "google/gemini-3-flash-preview"
                :instruction "Is the claim true?"
                :reads [:claim]}]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs options]
                      (reset! captured-options options)
                      ;; Simulate the public ORC LLM boundary's dual-shape contract:
                      ;; envelope ONLY when :with-metadata? true; otherwise bare.
                      (if (:with-metadata? options)
                        {:outputs {:result true}
                         :usage {:prompt_tokens 8 :completion_tokens 1 :total_tokens 9}
                         :model "google/gemini-3-flash-preview"}
                        {:result true}))]
        (let [result (executor/execute-llm-condition
                       node condition-blackboard :openrouter)]
          (is (= :success (:status result)))
          (is (= true (:result result))
              "a clear 'yes' must surface as true — NOT silently false")
          (is (= true (:with-metadata? @captured-options))
              "the executor must request the metadata envelope ORC LLM returns :result in")))))

  (testing "a clear 'no' surfaces as false (the boolean is genuinely parsed, not
            constant-false)"
    (with-redefs [llm/predict
                  (fn [_provider _module _inputs options]
                    (if (:with-metadata? options)
                      {:outputs {:result false}
                       :usage {} :model "google/gemini-3-flash-preview"}
                      {:result false}))]
      (let [node {:type :llm-condition
                  :name "is-green?"
                  :instruction "Is the claim true?"
                  :reads [:claim]}
            result (executor/execute-llm-condition
                     node condition-blackboard :openrouter)]
        (is (= :success (:status result)))
        (is (= false (:result result)))))))

(deftest execute-ai-composes-provider-attempts-with-execution-budgets
  (testing "every provider attempt is reserved and bounded by remaining execution time"
    (let [captured-options (atom [])
          reservations (atom 0)
          deadline-ms (+ (System/currentTimeMillis) 1000)
          node {:id (random-uuid)
                :type :leaf
                :executor :ai
                :instruction "Answer the question."
                :reads [:question]
                :writes [:answer]}]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs options]
                      (swap! captured-options conj options)
                      (if (= 1 (count @captured-options))
                        (throw (ex-info "recoverable provider failure" {}))
                        {:outputs {:answer "4"}}))]
        (let [result (executor/execute-leaf
                      node test-blackboard :openrouter
                      :options {:max-retries 1
                                :retry-delay-ms 1
                                :timeout-ms 120000
                                :execution-deadline-ms deadline-ms
                                :reserve-llm-call! #(do (swap! reservations inc) nil)
                                :tick-id (random-uuid)})]
          (is (= :success (:status result)))
          (is (= 2 @reservations))
          (is (= 2 (count @captured-options)))
          (is (every? #(<= 1 (:timeout-ms %) 1000) @captured-options))
          (is (every? #(not (contains? % :execution-deadline-ms)) @captured-options))
          (is (every? #(not (contains? % :reserve-llm-call!)) @captured-options)))))))

(deftest execute-ai-does-not-start-after-execution-deadline
  (testing "an exhausted deadline prevents the first provider invocation"
    (let [calls (atom 0)
          node {:id (random-uuid)
                :type :leaf :executor :ai
                :instruction "Answer." :reads [:question] :writes [:answer]}]
      (with-redefs [llm/predict (fn [& _] (swap! calls inc) {:outputs {:answer "4"}})]
        (let [result (executor/execute-leaf
                      node test-blackboard :openrouter
                      :options {:execution-deadline-ms (dec (System/currentTimeMillis))})]
          (is (= :timeout (:status result)))
          (is (zero? @calls)))))))

(deftest nested-ai-and-node-retries-share-the-provider-call-budget
  (testing "the shared call budget caps actual invocations across both retry layers"
    (let [calls (atom 0)
          reserved (atom 0)
          reserve! (fn []
                     (if (< @reserved 3)
                       (do (swap! reserved inc) nil)
                       {:current @reserved :budget 3}))
          node {:id (random-uuid)
                :type :leaf :executor :ai
                :instruction "Answer."
                :reads [:question] :writes [:answer]
                :retry {:max-attempts 3 :backoff-ms [1 1]}}]
      (with-redefs [llm/predict
                    (fn [& _]
                      (swap! calls inc)
                      (throw (ex-info "provider failure" {})))]
        (let [result (executor/execute-leaf
                      node test-blackboard :openrouter
                      :options {:max-retries 1
                                :retry-delay-ms 1
                                :reserve-llm-call! reserve!})]
          (is (= :timeout (:status result)))
          (is (= 3 @calls))
          (is (= 3 @reserved)))))))

(deftest repl-researcher-preserves-node-options
  (testing "repl-researcher node options are passed to its ORC LLM call"
    (let [captured-options (atom nil)
          node {:type :repl-researcher
                :name "research"
                :model "qwen/qwen3.7-max"
                :instruction "Find the answer."
                :reads [:question]
                :writes [:answer]
                :max-iterations 1
                :options {:use-function-calling? true}}]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs options]
                      (reset! captured-options options)
                      {:outputs {:code "(println \"FINAL_ANSWER: 4\")"}})]
        (let [result (executor/execute-repl-researcher node test-blackboard :openrouter {})]
          (is (= :success (:status result)))
          (is (= "4" (get-in result [:outputs :answer])))
          (is (= true (:use-function-calling? @captured-options))))))))
