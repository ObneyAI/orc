(ns ai.obney.orc.orc-service.provider-finish-error-temporary-e2e-test
  "A reply the provider itself finished with an error is a temporary failure,
   like a dropped connection. Every model call retries it within its configured
   retries, and the model-alternative policies advance after it. It keeps its own
   failure kind and is never recorded as a transport failure."
  (:require [cheshire.core :as json]
            [clojure.test :refer [deftest is]]
            [hato.client :as http]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.scoped-model-alternative-e2e-test :as fixture]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [litellm.router :as router]))

(def ^:private provider-name :provider-finish-error-e2e)

(def ^:private finish-error-reply
  {:status 200
   :body {:id "finish-error" :model "fixture/primary"
          :choices [{:index 0 :finish_reason "error"
                     :message {:role "assistant" :content ""}}]
          :usage {:prompt_tokens 1 :completion_tokens 0 :total_tokens 1}}})

(defn- answer-reply [opts]
  (let [body (json/parse-string (:body opts) true)
        props (get-in body [:response_format :json_schema :schema :properties])]
    {:status 200
     :body {:id "answer" :model (:model body)
            :choices [{:index 0 :finish_reason "stop"
                       :message {:role "assistant"
                                 :content (json/generate-string
                                            (into {} (map (fn [[k _]] [k (case k
                                                                            :answer false
                                                                            :item-id "ITEM"
                                                                            "Fixture basis.")]))
                                                  props))}}]
            :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}}))

(defn- request-model [opts] (:model (json/parse-string (:body opts) true)))

(defn- run-with
  "Run `workflow-fn` against a provider whose replies come from `reply-fn`, a
   function of the request model and its 1-based request number. Returns the
   result, the requested models in order and the tick events."
  [workflow-fn reply-fn]
  (llm/register-provider! provider-name
    {:provider :openrouter :model "fixture/primary"
     :config {:api-key "synthetic-api-key-not-sent"}})
  (let [requests (atom [])]
    (try
      (with-redefs [http/post (fn [_ opts]
                                (let [model (request-model opts)
                                      n (count (swap! requests conj model))
                                      reply (reply-fn model n)]
                                  (future (if (fn? reply) (reply opts) reply))))]
        (h/with-async-test-context
          [ctx {:context {:llm-provider provider-name :tenant-id (random-uuid)}}]
          (let [sheet (orc/build-workflow! ctx (workflow-fn))
                tick-id (random-uuid)
                result (orc/execute ctx sheet
                         {:request {:item-id "ITEM" :question "Assess"}
                          :tool-receipt {:operation-id "ITEM" :item-id "ITEM" :ordinal 1}}
                         :tick-id tick-id :timeout-ms 120000 :max-ticks 1)]
            {:result result :requests @requests
             :events (orc/value-log-read-tick-events ctx (:tenant-id ctx) tick-id)})))
      (finally (router/unregister! provider-name)))))

(defn- leaf-with-backup [& options]
  (fn []
    (orc/workflow (str "finish-error/" (random-uuid)) (orc/blackboard fixture/board)
      (apply orc/llm "models"
        :model "fixture/primary"
        :fallback-models [{:model "fixture/backup"}]
        :instruction fixture/instruction :reads fixture/task-reads
        :writes fixture/task-writes
        :options (assoc fixture/generation-options :max-retries 1)
        options))))

(defn- primary-fails-backup-answers [model _]
  (if (= "fixture/primary" model) finish-error-reply answer-reply))

(defn- of-type [type events] (filterv #(= type (:event/type %)) events))

(defn- assert-advanced-after-finish-error [{:keys [result requests events]}]
  (is (= :success (:status result)))
  (is (false? (get-in result [:outputs :answer])))
  (is (= ["fixture/primary" "fixture/primary" "fixture/backup"] requests)
      "the primary is retried once, then the backup answers")
  (let [[primary backup] (map :entry (of-type :sheet/model-candidate-recorded events))]
    (is (= :provider-finish-error (:failure-kind primary)))
    (is (= :eligible-provider-finish-error (:reason primary)))
    (is (true? (:advanced? primary)))
    (is (= :selected (:reason backup)))
    (is (not-any? #(= :transport-failure (:failure-kind %))
                  (map :entry (of-type :sheet/model-candidate-recorded events))))))

(deftest a-provider-finish-error-admits-the-backup-model
  (assert-advanced-after-finish-error
    (run-with (leaf-with-backup) primary-fails-backup-answers)))

(deftest the-all-transport-policy-advances-after-a-provider-finish-error
  (assert-advanced-after-finish-error
    (run-with (leaf-with-backup :fallback-policy :all-transport) primary-fails-backup-answers)))

(defn- run-condition [options]
  (llm/register-provider! provider-name
    {:provider :openrouter :model "fixture/primary"
     :config {:api-key "synthetic-api-key-not-sent"}})
  (let [requests (atom 0)]
    (try
      (with-redefs [http/post (fn [_ _] (swap! requests inc) (future finish-error-reply))]
        (h/with-async-test-context
          [ctx {:context {:llm-provider provider-name :tenant-id (random-uuid)}}]
          (let [sheet (orc/build-workflow! ctx
                        (orc/workflow (str "finish-error-condition/" (random-uuid))
                          (orc/blackboard {:claim :string})
                          (orc/llm-condition "holds"
                            :instruction "Is the claim true?" :reads [:claim]
                            :model "fixture/primary" :options options)))
                tick-id (random-uuid)
                _ (orc/execute ctx sheet {:claim "The sky is blue."}
                    :tick-id tick-id :timeout-ms 120000 :max-ticks 1)
                events (orc/value-log-read-tick-events ctx (:tenant-id ctx) tick-id)]
            {:requests @requests
             :completion (last (of-type :sheet/node-execution-completed events))})))
      (finally (router/unregister! provider-name)))))

(deftest a-plain-model-call-retries-a-provider-finish-error-by-default
  (let [{:keys [requests completion]} (run-condition {})]
    (is (= 2 requests) "the call's default retry sends a second request")
    (is (= :provider-finish-error (:failure-kind completion)))))

(defn- run-researcher
  "Run a researcher whose prime model call always gets a provider finish error.
   `options` are the researcher's model options; `backup?` adds a backup model.
   Returns the provider request count, the requested models in order, the node
   completion and the tick events."
  [options backup?]
  (llm/register-provider! provider-name
    {:provider :openrouter :model "fixture/primary"
     :config {:api-key "synthetic-api-key-not-sent"}})
  (let [models (atom [])]
    (try
      (with-redefs [http/post (fn [_ opts] (swap! models conj (request-model opts)) (future finish-error-reply))]
        (h/with-async-test-context
          [ctx {:context {:llm-provider provider-name :tenant-id (random-uuid)}}]
          (let [sheet (orc/build-workflow! ctx
                        (orc/workflow "researcher-finish-error"
                          (orc/blackboard {:summary :string})
                          (apply orc/repl-researcher "research"
                            :model "fixture/primary"
                            :instruction "Finalize a summary."
                            :writes [:summary]
                            :max-iterations 2
                            :options (merge {:retry-delay-ms 1 :timeout-ms 10000} options)
                            :rlm {:recursive? true :checkpointed? true :quantum {:max-iterations 1}
                                  :timeouts {:provider-ms 20000 :iteration-ms 60000 :campaign-ms 120000}}
                            (when backup? [:fallback-models [{:model "fixture/backup"}]]))))
                tick-id (random-uuid)
                _ (orc/execute ctx sheet {} :tick-id tick-id :timeout-ms 120000 :max-ticks 1)
                events (orc/value-log-read-tick-events ctx (:tenant-id ctx) tick-id)]
            {:requests (count @models) :models @models :events events
             :completion (last (of-type :sheet/node-execution-completed events))})))
      (finally (router/unregister! provider-name)))))

(deftest a-researcher-model-call-retries-a-provider-finish-error-within-its-retries
  (is (= 2 (:requests (run-researcher {:max-retries 1} false)))))

(deftest a-researcher-model-call-without-retries-sends-one-request-on-a-provider-finish-error
  (let [{:keys [requests completion]} (run-researcher {} false)]
    (is (= 1 requests))
    (is (= :provider-finish-error (:failure-kind completion)))))

(deftest a-researcher-model-call-advances-to-the-backup-after-a-provider-finish-error
  (let [{:keys [models events completion]} (run-researcher {:max-retries 2} true)
        entries (map :entry (of-type :sheet/model-candidate-recorded events))]
    (is (= (concat (repeat 3 "fixture/primary") (repeat 3 "fixture/backup")) models)
        "three attempts on the primary, then the finish error moves to the backup, which also gets three")
    (is (= [:eligible-provider-finish-error :candidates-exhausted] (mapv :reason entries)))
    (is (= [true false] (mapv :advanced? entries)))
    (is (every? #(= :provider-finish-error (:failure-kind %)) entries))
    (is (= :provider-finish-error (:failure-kind completion)))))

(deftest a-permanent-refusal-does-not-admit-the-backup-model
  (let [refusal {:status 400 :body {:error {:message "bad request shape"}}}
        {:keys [requests events]} (run-with (leaf-with-backup)
                                    (fn [model _] (if (= "fixture/primary" model) refusal answer-reply)))
        [primary] (map :entry (of-type :sheet/model-candidate-recorded events))]
    (is (= ["fixture/primary"] requests) "a permanent refusal is neither retried nor advanced")
    (is (= :transport-failure (:failure-kind primary)))
    (is (= :policy-refused (:reason primary)))
    (is (false? (:advanced? primary)))))
