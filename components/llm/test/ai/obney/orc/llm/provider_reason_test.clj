(ns ai.obney.orc.llm.provider-reason-test
  "A strict request the provider refuses fails with the provider's own reason,
   and the durable evidence carries only the sanitized reason."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [hato.client :as http]
            [ai.obney.orc.llm.interface :as llm]))

(def ^:private spec
  {:instructions "Answer." :inputs [] :outputs [{:name :answer :spec :string}]})

(def ^:private union-limit-400
  "{\"error\":{\"message\":\"Provider returned error\",\"code\":400,\"metadata\":{\"raw\":\"{\\\"type\\\":\\\"error\\\",\\\"error\\\":{\\\"type\\\":\\\"invalid_request_error\\\",\\\"message\\\":\\\"Schemas contains too many parameters with union types (20 parameters with type arrays or anyOf). Reduce the number of nullable or union-typed parameters (limit: 16 parameters with unions).\\\"}}\",\"provider_name\":\"Google\",\"is_byok\":false,\"previous_errors\":[{\"code\":400,\"message\":\"Provider returned error\",\"provider_name\":\"Anthropic\",\"raw\":\"SECRET-PREVIOUS\"}]}}}")

(def ^:private routing-filter-404
  "{\"error\":{\"message\":\"No endpoints found that can handle the requested parameters. To learn more about provider routing, visit: https://openrouter.ai/docs/guides/routing/provider-selection\",\"code\":404,\"metadata\":{\"routing_funnel\":[{\"step\":\"Initial Endpoints\",\"endpoint_count\":1}],\"failed_routing_step\":\"Filter by Parameters\"}}}")

(defn- refused [status body]
  (llm/register-provider! :provider-reason
                          {:provider :openrouter :model "controlled/model"
                           :config {:api-key "synthetic-api-key-not-sent"}})
  (with-redefs [http/post (fn [_ _] (future {:status status :body body}))]
    (try (llm/predict :provider-reason spec {} {:validate? false})
         nil
         (catch clojure.lang.ExceptionInfo e e))))

(deftest a-refused-strict-request-states-the-provider-reason
  (let [failure (refused 400 union-limit-400)
        data (ex-data failure)]
    (is (= :transport-failure (:failure-kind data)))
    (is (= 400 (get-in data [:provider-evidence :transport :http-status])))
    (is (str/includes? (ex-message failure) "(HTTP 400)"))
    (is (str/includes? (ex-message failure) "too many parameters with union types"))
    (is (str/includes? (ex-message failure) ":output-mode :marker"))
    (is (str/includes? (ex-message failure) "(limit: 16 parameters with unions). To proceed,"))
    (is (str/includes? (get-in data [:provider-evidence :transport :provider-error :upstream-message])
                       "too many parameters with union types"))
    (let [evidence (pr-str (:provider-evidence data))]
      (is (not (str/includes? evidence "previous_errors")))
      (is (not (str/includes? evidence "SECRET-PREVIOUS")))
      (is (not (str/includes? evidence "api-key"))))))

(deftest a-refusal-without-a-usable-body-keeps-the-hedged-message
  (doseq [body ["" "not json at all"]]
    (let [failure (refused 400 body)]
      (is (= (str "LLM provider call failed [invalid-request] (HTTP 400) in strict mode. If this model has no"
                  " provider endpoint that supports strict structured replies, or the provider"
                  " rejects this output contract, set :output-mode :marker for this node or provider.")
             (ex-message failure))
          (pr-str body))
      (is (nil? (get-in (ex-data failure) [:provider-evidence :transport :provider-error]))))))

(deftest a-routing-filter-refusal-reads-as-no-endpoint-for-the-parameters
  (let [failure (refused 404 routing-filter-404)]
    (is (str/includes? (ex-message failure)
                       "No endpoints found that can handle the requested parameters"))
    (is (str/includes? (ex-message failure) ":output-mode :marker"))
    (is (= "Filter by Parameters"
           (get-in (ex-data failure) [:provider-evidence :transport :provider-error :failed-routing-step])))
    (is (= 404 (get-in (ex-data failure) [:provider-evidence :transport :http-status])))))
