(ns ai.obney.orc.llm.request-mode-default-test
  "RequestModeFollowsCapability: with no request mode named, strict mode applies
   when the provider supports it and the contract compiles, marker mode
   otherwise. Explicit settings always win."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [cheshire.core :as json]
            [hato.client :as http]
            [litellm.router :as router]
            [ai.obney.orc.llm.interface :as llm]))


(def spec {:instructions "Answer." :inputs [] :outputs [{:name :answer :spec :string}]})

(def uncompilable-spec
  {:instructions "Answer." :inputs []
   :outputs [{:name :answer :spec [:fn {:error/message "opaque"} string?]}]})

(def marker-body
  {:id "r" :model "controlled/resolved"
   :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
   :choices [{:finish_reason "stop"
              :message {:role "assistant"
                        :content "[[ ## answer ## ]]\nok\n\n[[ ## completed ## ]]"}}]})

(def strict-body
  (assoc-in marker-body [:choices 0 :message :content] "{\"answer\":\"ok\"}"))

(defn- register! [name & [extra]]
  (llm/register-provider! name (merge {:provider :openrouter :model "controlled/model"
                                       :config {:api-key "synthetic-not-sent"}}
                                      extra)))

(defn- sent-request [provider the-spec options]
  (let [captured (atom nil)]
    (with-redefs [http/post (fn [_ request]
                              (reset! captured (json/parse-string (:body request) true))
                              (future {:status 200 :body (if (:response_format @captured)
                                                           strict-body marker-body)}))]
      (llm/predict provider the-spec {} (merge {:validate? false} options)))
    @captured))

(defn- wire-mode [request]
  (cond (get-in request [:response_format :json_schema]) :strict
        (seq (:tools request)) :function
        :else :marker))

(deftest no-mode-named-on-a-strict-capable-provider-sends-strict
  (register! :mode-default)
  (let [request (sent-request :mode-default spec {})]
    (is (= :strict (wire-mode request)))
    (is (= "json_schema" (get-in request [:response_format :type])))))

(deftest a-contract-the-strict-compiler-rejects-sends-marker
  (register! :mode-default)
  (is (= :marker (wire-mode (sent-request :mode-default uncompilable-spec {})))))

(defn- openai-request [options]
  (llm/register-provider! :mode-openai
                          {:provider :openai :model "controlled/model"
                           :config {:api-key "synthetic-not-sent"}})
  (let [captured (atom nil)]
    (with-redefs [router/supports-function-calling? (constantly true)
                  http/post (fn [_ request]
                              (reset! captured (json/parse-string (:body request) true))
                              (future {:status 200 :body marker-body}))]
      (try (llm/predict :mode-openai spec {} (merge {:validate? false} options))
           (catch clojure.lang.ExceptionInfo _ nil)))
    @captured))

(deftest a-non-openrouter-provider-keeps-the-callers-previous-default
  (testing "a direct predict with no mode still uses function calling where the provider supports it"
    (is (seq (:tools (openai-request {})))))
  (testing "the step runner's default is marker, and it is not an explicit setting"
    (let [request (openai-request {:orc/default-request-mode :marker})]
      (is (empty? (:tools request)))
      (is (not (contains? request :response_format)))
      (is (not (contains? request :orc/default-request-mode))))))

(deftest a-caller-default-never-overrides-strict-when-strict-applies
  (register! :mode-default)
  (is (= :strict (wire-mode (sent-request :mode-default spec {:orc/default-request-mode :marker}))))
  (let [r (llm/preflight-provider! :mode-default spec {:orc/default-request-mode :marker})]
    (is (= :default (:mode-source r)))))

(deftest explicit-settings-win-over-the-default
  (register! :mode-default)
  (testing "an explicit :use-function-calling? false is marker"
    (is (= :marker (wire-mode (sent-request :mode-default spec {:use-function-calling? false})))))
  (testing "an explicit :output-mode :marker is marker"
    (is (= :marker (wire-mode (sent-request :mode-default spec {:output-mode :marker})))))
  (testing "an explicit :use-function-calling? true is function calling"
    (is (= :function (wire-mode (sent-request :mode-default spec {:use-function-calling? true})))))
  (testing "a node's :marker beats a provider's :json-schema"
    (register! :mode-provider-strict {:output-mode :json-schema})
    (is (= :marker (wire-mode (sent-request :mode-provider-strict spec {:output-mode :marker}))))
    (is (= :strict (wire-mode (sent-request :mode-provider-strict spec {})))))
  (testing "a provider's :marker holds when the node names nothing"
    (register! :mode-provider-marker {:output-mode :marker})
    (is (= :marker (wire-mode (sent-request :mode-provider-marker spec {}))))))

(deftest a-caller-that-streams-fields-uses-the-same-mode-as-any-other-caller
  (register! :mode-default)
  (is (= :strict (wire-mode (sent-request :mode-default spec {:streaming? true}))))
  (is (= :marker (wire-mode (sent-request :mode-default uncompilable-spec {:streaming? true}))))
  (is (= :marker (wire-mode (sent-request :mode-default spec {:streaming? true :output-mode :marker})))))

(deftest preflight-records-the-chosen-mode
  (register! :mode-default)
  (testing "default strict"
    (let [r (llm/preflight-provider! :mode-default spec {})]
      (is (= :json-schema (:output-mode r)))
      (is (= :json-schema (get-in r [:options :output-mode])))))
  (testing "default marker is recorded as an explicit marker request"
    (let [r (llm/preflight-provider! :mode-default uncompilable-spec {})]
      (is (nil? (:output-mode r)))
      (is (false? (get-in r [:options :use-function-calling?])))))
  (testing "a streaming caller's choice is the same as any other caller's"
    (let [r (llm/preflight-provider! :mode-default spec {:streaming? true})]
      (is (= :json-schema (:output-mode r)))
      (is (= :json-schema (get-in r [:options :output-mode]))))))

(deftest a-strict-request-the-provider-layer-rejects-names-the-marker-override
  (register! :mode-default)
  (doseq [[status body] [[404 {:error {:message "No endpoints found that can handle the requested parameters."
                                       :code 404}}]
                         [400 {:error {:message "Provider returned error" :code 400}}]]]
    (let [failure (with-redefs [http/post (fn [& _] (future {:status status :body body :headers {}}))]
                    (try (llm/predict :mode-default spec {} {:validate? false})
                         (catch clojure.lang.ExceptionInfo e e)))]
      (is (= :transport-failure (:failure-kind (ex-data failure))))
      (is (str/includes? (.getMessage failure) ":output-mode :marker"))
      (is (= :json-schema (get-in (ex-data failure) [:provider-evidence :request-mode]))))))

(deftest a-preferred-request-mode-beats-the-strict-default-and-yields-to-explicit-settings
  (testing "a caller that prefers marker gets marker on a strict-capable provider, and the preference is not sent"
    (register! :mode-preferred)
    (let [request (sent-request :mode-preferred spec {:orc/preferred-request-mode :marker})]
      (is (= :marker (wire-mode request)))
      (is (not (contains? request :orc/preferred-request-mode)))))
  (testing "a mode named on the request wins"
    (is (= :strict (wire-mode (sent-request :mode-preferred spec {:orc/preferred-request-mode :marker
                                                                  :output-mode :json-schema})))))
  (testing "an explicit :use-function-calling? wins"
    (is (= :function (wire-mode (sent-request :mode-preferred spec {:orc/preferred-request-mode :marker
                                                                    :use-function-calling? true})))))
  (testing "a mode named by the provider registration wins"
    (register! :mode-preferred-strict {:output-mode :json-schema})
    (is (= :strict (wire-mode (sent-request :mode-preferred-strict spec {:orc/preferred-request-mode :marker})))))
  (testing "without the preference a strict-capable provider is still strict"
    (is (= :strict (wire-mode (sent-request :mode-preferred spec {}))))))
