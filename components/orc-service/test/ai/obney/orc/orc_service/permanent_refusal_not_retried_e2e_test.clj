(ns ai.obney.orc.orc-service.permanent-refusal-not-retried-e2e-test
  "A provider attempt that fails with a temporary transport failure is retried
   within the configured budget. A permanent refusal ends the call on its first
   attempt. A reply that fails its contract is retried either way."
  (:require [clojure.test :refer [deftest is testing]]
            [cheshire.core :as json]
            [hato.client :as http]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [litellm.router :as router]))

(def ^:private provider-name :permanent-refusal-e2e)

(defn- error-body [message]
  (str "{\"error\":{\"message\":\"" message "\"}}"))

(defn- reply-with
  "A successful reply whose every wire property holds `value`."
  [value]
  (fn [opts]
    (let [props (get-in (json/parse-string (:body opts) true)
                        [:response_format :json_schema :schema :properties])]
      {:status 200
       :body {:id "r" :model "controlled/model"
              :choices [{:index 0 :finish_reason "stop"
                         :message {:role "assistant"
                                   :content (json/generate-string (into {} (map (fn [[k _]] [k value])) props))}}]
              :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}})))

(def ^:private good-reply (reply-with "fine"))
(def ^:private bad-reply (reply-with 42))

(defn- run-step
  "Run one model step whose provider answers `responses` in order (the last one
   repeats). Returns the number of provider requests, the result and the
   node completion event."
  [responses {:keys [max-retries fallback-models node-retry]}]
  (llm/register-provider! provider-name
                          {:provider :openrouter :model "controlled/model"
                           :config {:api-key "synthetic-api-key-not-sent"}})
  (let [requests (atom 0)]
    (try
      (with-redefs [http/post (fn [_ opts]
                                (let [n (swap! requests inc)]
                                  (let [r (nth responses (min (dec n) (dec (count responses))))]
                                    (future (if (fn? r) (r opts) r)))))]
        (h/with-async-test-context
          [ctx {:context {:llm-provider provider-name :tenant-id (random-uuid)}}]
          (let [workflow (orc/build-workflow! ctx
                           (orc/workflow "permanent-refusal"
                             (orc/blackboard {:request [:string {:description "Request."}]
                                              :answer [:string {:description "Answer."}]})
                             (apply orc/llm "answer" :model "controlled/model"
                                    :instruction "Answer."
                                    :reads [:request] :writes [:answer]
                                    :retry node-retry
                                    :options {:max-retries max-retries :retry-delay-ms 1
                                              :timeout-ms 10000}
                                    (when fallback-models [:fallback-models fallback-models]))))
                tick-id (random-uuid)
                result (orc/execute ctx workflow {:request "hello"}
                                    :tick-id tick-id :timeout-ms 120000 :max-ticks 1)
                events (orc/value-log-read-tick-events ctx (:tenant-id ctx) tick-id)
                completion (first (filter #(= :sheet/node-execution-completed (:event/type %)) events))]
            {:requests @requests :result result :completion completion})))
      (finally (router/unregister! provider-name)))))

(deftest an-invalid-request-is-sent-once-with-the-provider-reason
  (let [{:keys [requests completion]}
        (run-step [{:status 400 :body (error-body "Schemas contains too many parameters with union types")}]
                  {:max-retries 3})]
    (is (= 1 requests) "a permanent refusal is not retried, whatever the budget")
    (is (= :transport-failure (:failure-kind completion)))
    (is (re-find #"too many parameters with union types" (str (:error completion))))))

(def ^:private unavailable {:status 503 :body (error-body "upstream unavailable")})
(def ^:private rate-limited {:status 429 :body (error-body "rate limit reached, retry later")})

(deftest a-temporary-failure-is-retried-until-the-step-succeeds
  (testing "a server error"
    (let [{:keys [requests completion]} (run-step [unavailable unavailable good-reply] {:max-retries 3})]
      (is (= 3 requests))
      (is (= :success (:status completion)))))
  (testing "a rate limit"
    (let [{:keys [requests completion]} (run-step [rate-limited good-reply] {:max-retries 3})]
      (is (= 2 requests))
      (is (= :success (:status completion)))))
  (testing "a temporary failure stops at the budget"
    (let [{:keys [requests completion]} (run-step [unavailable] {:max-retries 2})]
      (is (= 3 requests))
      (is (= :transport-failure (:failure-kind completion))))))

(deftest other-permanent-refusals-are-sent-once
  (doseq [[label response]
          {"failed authentication" {:status 401 :body (error-body "Invalid API key")}
           "an exhausted quota" {:status 429 :body (error-body "You exceeded your current quota, check your plan and billing details")}
           "an unknown model" {:status 404 :body (error-body "model not found")}}]
    (let [{:keys [requests completion]} (run-step [response] {:max-retries 3})]
      (is (= 1 requests) label)
      (is (= :transport-failure (:failure-kind completion)) label))))

(deftest a-permanent-refusal-is-not-retried-on-the-configured-candidate
  (let [{:keys [requests completion]}
        (run-step [{:status 400 :body (error-body "bad request shape")}]
                  {:max-retries 3 :fallback-models [{:model "controlled/backup"}]})]
    (is (= 1 requests)
        "no retry on the primary, and the default temporary-transport policy does not switch to the backup")
    (is (= :transport-failure (:failure-kind completion)))))

(deftest a-node-retry-budget-does-not-repeat-a-permanent-refusal
  (let [{:keys [requests]} (run-step [{:status 400 :body (error-body "bad request shape")}]
                                     {:max-retries 0 :node-retry {:max-attempts 3 :backoff-ms [1 1]}})]
    (is (= 1 requests))))

(deftest a-reply-that-fails-its-contract-is-still-retried
  (let [{:keys [requests completion]} (run-step [bad-reply bad-reply good-reply] {:max-retries 3})]
    (is (= 3 requests))
    (is (= :success (:status completion)))))

(defn- run-researcher
  "Run a researcher whose prime model has a configured fallback; the provider
   answers `responses` in order. Returns the provider request count."
  [responses]
  (llm/register-provider! provider-name
                          {:provider :openrouter :model "controlled/model"
                           :config {:api-key "synthetic-api-key-not-sent"}})
  (let [requests (atom 0)]
    (try
      (with-redefs [http/post (fn [_ opts]
                                (let [n (swap! requests inc)
                                      r (nth responses (min (dec n) (dec (count responses))))]
                                  (future (if (fn? r) (r opts) r))))]
        (h/with-async-test-context
          [ctx {:context {:llm-provider provider-name :tenant-id (random-uuid)}}]
          (let [workflow (orc/build-workflow! ctx
                           (orc/workflow "researcher-refusal"
                             (orc/blackboard {:summary :string})
                             (orc/repl-researcher "research"
                               :model "controlled/model"
                               :fallback-models [{:model "controlled/backup"}]
                               :instruction "Finalize a summary."
                               :writes [:summary]
                               :max-iterations 2
                               :options {:max-retries 2 :retry-delay-ms 1 :timeout-ms 10000}
                               :rlm {:recursive? true :checkpointed? true :quantum {:max-iterations 1}
                                     :timeouts {:provider-ms 20000 :iteration-ms 60000 :campaign-ms 120000}})))]
            (orc/execute ctx workflow {} :tick-id (random-uuid) :timeout-ms 120000 :max-ticks 1)
            @requests)))
      (finally (router/unregister! provider-name)))))

(deftest a-researcher-model-call-does-not-retry-a-permanent-refusal
  (is (= 1 (run-researcher [{:status 400 :body (error-body "bad request shape")}]))))

(deftest a-researcher-model-call-retries-a-temporary-failure
  (is (= 6 (run-researcher [unavailable]))
      "three attempts on the primary, then the temporary failure moves to the backup, which also gets three"))

(deftest a-streamed-rate-limit-is-a-temporary-failure
  (testing "a stream's 429 error chunk arrives as a streaming error carrying status 429"
    (is (true? (orc/temporary-transport? {:type :litellm/streaming-error :http-status 429}))))
  (testing "a streaming error with any other status, or none, stays permanent"
    (is (false? (orc/temporary-transport? {:type :litellm/streaming-error :http-status 400})))
    (is (false? (orc/temporary-transport? {:type :litellm/streaming-error})))))

(defn- run-decision-step
  "Run one banded decision step, with a node retry budget of two attempts,
   whose decision transport throws `thrown`. The provider's own retries are off,
   so only the node's retry budget can send a second request. Returns the number of transport
   requests and the node completion event."
  [thrown]
  (let [requests (atom 0) provider :permanent-refusal-decision-e2e]
    (llm/register-provider! provider
                            {:provider :openrouter :protocol :decision :model "controlled/decision"
                             :config {:api-key "synthetic-api-key-not-sent"
                                      :decision-transport (fn [_] (swap! requests inc) (throw thrown))}})
    (try
      (h/with-async-test-context
        [ctx {:context {:llm-provider provider :tenant-id (random-uuid)}}]
        (let [workflow (orc/build-workflow! ctx
                         (orc/workflow "permanent-refusal-decision"
                           (orc/blackboard {:evidence :string
                                            :rubric [:map [:bands [:map-of :int [:maybe :string]]]]
                                            :band :int})
                           (orc/llm-decision "grade"
                             :instruction "Grade the evidence against the rubric."
                             :reads [:evidence :rubric] :bands-from :rubric :writes [:band]
                             :options {:max-retries 0}
                             :retry {:max-attempts 2 :backoff-ms [1]})))
              tick-id (random-uuid)
              _ (orc/execute ctx workflow {:evidence "e" :rubric {:bands {1 "Low" 2 "High"}}}
                             :tick-id tick-id :timeout-ms 120000 :max-ticks 1)
              events (orc/value-log-read-tick-events ctx (:tenant-id ctx) tick-id)
              completion (last (filter #(= :sheet/node-execution-completed (:event/type %)) events))]
          {:requests @requests :completion completion}))
      (finally (router/unregister! provider)))))

(deftest a-decision-transport-with-a-permanent-status-is-sent-once
  (let [{:keys [requests completion]} (run-decision-step (ex-info "refused" {:status 400}))]
    (is (= 1 requests))
    (is (= :transport-failure (:failure-kind completion)))))

(deftest a-decision-transport-with-a-rate-limit-status-is-retried
  (let [{:keys [requests completion]} (run-decision-step (ex-info "slow down" {:status 429}))]
    (is (= 2 requests) "the step's first attempt and the node's retry")
    (is (= :transport-failure (:failure-kind completion)))))
