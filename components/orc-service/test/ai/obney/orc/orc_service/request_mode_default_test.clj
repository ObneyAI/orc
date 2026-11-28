(ns ai.obney.orc.orc-service.request-mode-default-test
  "RequestModeFollowsCapability at the step runner and the researcher: ORC injects
   no request mode of its own, so a node that names none is strict on a
   strict-capable provider, and a user's explicit false is still honoured."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [cheshire.core :as json]
            [hato.client :as http]
            [ai.obney.orc.llm.core :as llm-core]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]))

(clojure.test/use-fixtures :each
  (fn [run] (binding [llm-core/*strict-by-default?* true] (run))))

(def provider :request-mode-service-test)

(defn- register! []
  (llm/register-provider! provider {:provider :openrouter :model "controlled/model"
                                    :config {:api-key "synthetic-not-sent"}}))

(defn- reply [content]
  {:id "r" :model "controlled/resolved"
   :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
   :choices [{:finish_reason "stop" :message {:role "assistant" :content content}}]})

(defn- answering [requests]
  (fn [_ request]
    (let [body (json/parse-string (:body request) true)]
      (swap! requests conj body)
      (future {:status 200
               :body (reply (if (:response_format body)
                              "{\"answer\":\"ok\"}"
                              "[[ ## answer ## ]]\nok\n\n[[ ## completed ## ]]"))}))))

(defn- wire-mode [request]
  (cond (get-in request [:response_format :json_schema]) :strict
        (seq (:tools request)) :function
        :else :marker))

(def blackboard
  {:question {:key :question :schema :string :value "q" :version 1}
   :answer {:key :answer :schema :string :value nil :version 0}})

(def node {:type :llm :name "step" :instruction "Answer" :reads [:question]
           :writes [:answer] :model "controlled/model"})

(defn- run-step [node options]
  (let [requests (atom [])
        result (with-redefs [http/post (answering requests)]
                 (processors/execute-ai node blackboard provider :options (merge {:max-retries 0} options)))]
    {:result result :requests @requests}))

(deftest an-ordinary-node-that-names-no-mode-is-strict
  (register!)
  (let [{:keys [result requests]} (run-step node {})]
    (is (= :success (:status result)) (pr-str result))
    (is (= [:strict] (mapv wire-mode requests)))))

(deftest a-users-explicit-false-still-sends-marker
  (register!)
  (let [{:keys [result requests]} (run-step node {:use-function-calling? false})]
    (is (= :success (:status result)) (pr-str result))
    (is (= [:marker] (mapv wire-mode requests)))))

(deftest an-explicit-marker-output-mode-sends-marker
  (register!)
  (is (= [:marker] (mapv wire-mode (:requests (run-step node {:output-mode :marker}))))))

(deftest conditions-keep-their-function-calling-opt-in
  (register!)
  (let [requests (atom [])
        _ (with-redefs [http/post (fn [_ request]
                                    (swap! requests conj (json/parse-string (:body request) true))
                                    (future {:status 200
                                             :body {:id "r" :model "m"
                                                    :choices [{:finish_reason "tool_calls"
                                                               :message {:role "assistant" :content nil
                                                                         :tool_calls [{:id "c" :type "function"
                                                                                       :function {:name "submit_response"
                                                                                                  :arguments "{\"result\":true}"}}]}}]}}))]
            (processors/execute-llm-condition
             {:type :llm-condition :name "cond" :instruction "Is it true?" :reads [:question]
              :model "controlled/model"}
             blackboard provider :options {:max-retries 0}))]
    (is (= [:function] (mapv wire-mode @requests)))))

(def researcher-node
  {:type :repl-researcher :name "researcher" :instruction "Find the answer"
   :reads [:question] :writes [:answer] :max-iterations 1 :model "controlled/model"
   :rlm {:recursive? true :checkpointed? false}})

(defn- researcher-first-request [options]
  (let [requests (atom [])
        _ (with-redefs [http/post (fn [_ request]
                                    (swap! requests conj (json/parse-string (:body request) true))
                                    (future {:status 200
                                             :body (reply (if (:response_format (peek @requests))
                                                            "{\"code\":\"FINAL_ANSWER: 42\"}"
                                                            "[[ ## code ## ]]\nFINAL_ANSWER: 42\n\n[[ ## completed ## ]]"))}))]
            (processors/execute-repl-researcher
             (assoc researcher-node :options (merge {:max-retries 0} options)) blackboard provider
             {:llm-provider provider}))]
    (first @requests)))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(deftest researcher-instructions-agree-with-the-chosen-mode
  (register!)
  (testing "strict: the request carries no marker framing"
    (let [request (researcher-first-request {})
          text (request-text request)]
      (is (= :strict (wire-mode request)))
      (is (not (str/includes? text "[[ ##")))))
  (testing "marker: the response format is the marker framing, stated once"
    (let [request (researcher-first-request {:use-function-calling? false})
          text (request-text request)]
      (is (= :marker (wire-mode request)))
      (is (str/includes? text "[[ ## code ## ]]"))
      (is (not (str/includes? text "MUST start with"))))))

(def fallback-node
  (assoc node :fallback-models [{:model "controlled/backup"}]))

(defn- plan-versions [options]
  (let [module (dissoc (logic/build-module fallback-node blackboard) :output-mapping)]
    (mapv #(get-in % [:profile :version])
          (:candidates (logic/resolve-plan fallback-node provider module options)))))

(deftest a-streaming-node-with-fallback-models-plans-marker-for-every-candidate
  (register!)
  (testing "without streaming every candidate is strict"
    (is (= ["strict-json-v1" "strict-json-v1"] (plan-versions {}))))
  (testing "a caller that streams fields keeps marker for primary and backup"
    (is (= ["legacy-marker-v1" "legacy-marker-v1"]
           (plan-versions (cond-> {} (logic/streaming-fields? {:fields? true}) (assoc :streaming? true)))))
    (is (= ["legacy-marker-v1" "legacy-marker-v1"]
           (plan-versions (cond-> {} (logic/streaming-fields? {:raw? true}) (assoc :streaming? true))))))
  (testing "a stream request for neither fields nor raw text is not a streaming caller"
    (is (false? (logic/streaming-fields? {:sheet-id "s"})))
    (is (false? (logic/streaming-fields? nil)))))

(deftest a-plan-is-strict-only-when-every-candidate-is-strict-capable
  (register!)
  (llm/register-provider! :request-mode-anthropic
                          {:provider :anthropic :model "controlled/model"
                           :config {:api-key "synthetic-not-sent"}})
  (let [mixed (assoc node :fallback-models [{:model "controlled/backup" :provider :request-mode-anthropic}])
        module (dissoc (logic/build-module mixed blackboard) :output-mapping)
        versions (fn [n] (mapv #(get-in % [:profile :version])
                               (:candidates (logic/resolve-plan n provider module {}))))]
    (testing "an OpenRouter primary with a non-OpenRouter backup plans marker for both"
      (is (= ["legacy-marker-v1" "legacy-marker-v1"] (versions mixed))))
    (testing "an explicit strict mode on a backup that cannot do it still fails"
      (is (thrown? clojure.lang.ExceptionInfo
                   (versions (assoc-in mixed [:fallback-models 0 :options] {:output-mode :json-schema})))))
    (testing "every candidate strict-capable plans strict for all"
      (is (= ["strict-json-v1" "strict-json-v1"] (versions fallback-node))))))
