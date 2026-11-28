(ns ai.obney.orc.llm.request-mode-default-test
  "RequestModeFollowsCapability: with no request mode named, strict mode applies
   when the provider supports it and the contract compiles, marker mode
   otherwise. Explicit settings always win."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [cheshire.core :as json]
            [hato.client :as http]
            [ai.obney.orc.llm.core :as core]
            [ai.obney.orc.llm.interface :as llm]))

(clojure.test/use-fixtures :each
  (fn [run] (binding [core/*strict-by-default?* true] (run))))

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

(deftest a-provider-without-strict-support-sends-marker
  (llm/register-provider! :mode-anthropic
                          {:provider :anthropic :model "controlled/model"
                           :config {:api-key "synthetic-not-sent"}})
  (let [captured (atom nil)]
    (with-redefs [http/post (fn [_ request]
                              (reset! captured (json/parse-string (:body request) true))
                              (future {:status 200
                                       :body {:id "r" :model "m" :type "message" :role "assistant"
                                              :content [{:type "text"
                                                         :text "[[ ## answer ## ]]\nok\n\n[[ ## completed ## ]]"}]
                                              :stop_reason "end_turn"
                                              :usage {:input_tokens 1 :output_tokens 1}}}))]
      (is (= {:answer "ok"} (llm/predict :mode-anthropic spec {} {:validate? false}))))
    (is (not (contains? @captured :response_format)))
    (is (empty? (:tools @captured)))))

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

(deftest a-caller-that-streams-fields-keeps-marker-mode
  (register! :mode-default)
  (is (= :marker (wire-mode (sent-request :mode-default spec {:streaming? true})))))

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
  (testing "a streaming caller's marker choice is recorded"
    (let [r (llm/preflight-provider! :mode-default spec {:streaming? true})]
      (is (nil? (:output-mode r)))
      (is (false? (get-in r [:options :use-function-calling?]))))))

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
