(ns ai.obney.orc.orc-service.closed-reply-maps-test
  "ReplyMapsAdmitOnlyDeclaredKeys at the step runner: a model's reply may not
   carry a key its blackboard schema does not declare, while values from code
   leaves keep the schema exactly as the author declared it."
  (:require [clojure.test :refer [deftest is]]
            [cheshire.core :as json]
            [hato.client :as http]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]))

(def provider :closed-reply-maps-service-test)

(defn- register! []
  (llm/register-provider! provider {:provider :openrouter :model "controlled/model"
                                    :config {:api-key "synthetic-not-sent"}}))

(def blackboard
  {:question {:key :question :schema :string :value "q" :version 1}
   :entry {:key :entry :schema [:map [:trait :string] [:detail [:map [:note :string]]]]
           :value nil :version 0}})

(def node {:type :llm :name "step" :instruction "Describe" :reads [:question]
           :writes [:entry] :model "controlled/model"})

(defn- marker-reply [entry]
  {:id "r" :model "controlled/resolved"
   :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
   :choices [{:finish_reason "stop"
              :message {:role "assistant"
                        :content (str "[[ ## trait ## ]]\n" (:trait entry)
                                      "\n\n[[ ## detail ## ]]\n" (json/generate-string (:detail entry))
                                      "\n\n[[ ## completed ## ]]")}}]})

(defn- run-marker-step [entry]
  (with-redefs [http/post (fn [_ _] (future {:status 200 :body (marker-reply entry)}))]
    (processors/execute-ai node blackboard provider
                           :options {:max-retries 0 :output-mode :marker})))

(deftest a-marker-reply-with-an-undeclared-nested-key-is-rejected
  (register!)
  (let [result (run-marker-step {:trait "t" :detail {:note "n" :extra "x"}})]
    (is (= :failure (:status result)) (pr-str result))
    (is (= {} (:outputs result)))
    (is (= {:trait "t" :detail {:note "n" :extra "x"}}
           (get-in result [:rejected-writes :entry])))
    (is (re-find #"Blackboard schema validation failed" (:error result)))))

(deftest a-marker-reply-with-only-declared-keys-is-stored
  (register!)
  (let [result (run-marker-step {:trait "t" :detail {:note "n"}})]
    (is (= :success (:status result)) (pr-str result))
    (is (= {:trait "t" :detail {:note "n"}} (get-in result [:outputs :entry])))))

(deftest a-code-leaf-value-with-an-extra-key-is-stored-as-declared
  (let [value {:trait "t" :detail {:note "n" :extra "x"}}
        result (logic/validate-leaf-outputs blackboard
                                            {:status :success :outputs {:entry value}}
                                            false)]
    (is (= :success (:status result)) (pr-str result))
    (is (= value (get-in result [:outputs :entry])))))

(def keyword-blackboard
  {:question {:key :question :schema :string :value "q" :version 1}
   :reads {:key :reads :schema [:vector :keyword] :value nil :version 0}})

(deftest a-keyword-list-field-with-no-mode-is-strict-and-stored-as-keywords
  (register!)
  (let [requests (atom [])
        result (with-redefs [http/post (fn [_ request]
                                         (swap! requests conj (json/parse-string (:body request) true))
                                         (future {:status 200
                                                  :body {:id "r" :model "controlled/resolved"
                                                         :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
                                                         :choices [{:finish_reason "stop"
                                                                    :message {:role "assistant"
                                                                              :content "{\"reads\":[\"read\",\"write\"]}"}}]}}))]
                 (processors/execute-ai {:type :llm :name "step" :instruction "List" :reads [:question]
                                         :writes [:reads] :model "controlled/model"}
                                        keyword-blackboard provider :options {:max-retries 0}))]
    (is (some? (:response_format (first @requests))))
    (is (= :success (:status result)) (pr-str result))
    (is (= [:read :write] (get-in result [:outputs :reads])))))
