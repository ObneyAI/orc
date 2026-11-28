(ns ai.obney.orc.llm.reply-truncated-test
  "LengthTruncatedRepliesAreExplained: a reply that ends at the provider's
   length limit before any declared output field is produced fails as a
   truncated reply, never as missing output."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [hato.client :as http]
            [ai.obney.orc.llm.interface :as llm]))

(def spec {:instructions "Answer."
           :inputs []
           :outputs [{:name :answer :spec :string}]})

(def truncated-body
  {:id "cut-1" :model "controlled/resolved"
   :usage {:prompt_tokens 20 :completion_tokens 4096 :total_tokens 4116
           :completion_tokens_details {:reasoning_tokens 4096}}
   :choices [{:finish_reason "length"
              :message {:role "assistant" :content ""}}]})

(defn- predict-truncated [mode-options]
  (llm/register-provider! :truncation-test
                          {:provider :openrouter :model "controlled/model"
                           :config {:api-key "synthetic-not-sent"}})
  (with-redefs [http/post (fn [& _] (future {:status 200 :body truncated-body}))]
    (try (llm/predict :truncation-test spec {}
                      (merge {:validate? false :with-metadata? true
                              :with-provider-evidence? true :max-tokens 4096}
                             mode-options))
         (catch clojure.lang.ExceptionInfo e e))))

(deftest truncated-reply-is-its-own-failure-kind-in-every-request-mode
  (doseq [[label options] [[:marker {:use-function-calling? false}]
                           [:function {:use-function-calling? true}]
                           [:strict {:output-mode :json-schema}]
                           [:paired-function {:output-mode :function-calling}]]]
    (testing (name label)
      (let [failure (predict-truncated options)
            data (ex-data failure)]
        (is (instance? clojure.lang.ExceptionInfo failure))
        (is (= :reply-truncated (:failure-kind data)))
        (is (= 4096 (get-in data [:provider-evidence :max-tokens])))
        (is (= 4096 (get-in data [:provider-evidence :reasoning-tokens])))
        (is (true? (get-in data [:provider-evidence :output-truncated?])))
        (is (str/includes? (.getMessage failure) "4096"))
        (is (str/includes? (.getMessage failure) ":max-tokens"))))))

(deftest truncated-reply-with-a-produced-field-is-not-reclassified
  (llm/register-provider! :truncation-test
                          {:provider :openrouter :model "controlled/model"
                           :config {:api-key "synthetic-not-sent"}})
  (let [body (assoc-in truncated-body [:choices 0 :message :content]
                       "[[ ## answer ## ]]\nPari")
        result (with-redefs [http/post (fn [& _] (future {:status 200 :body body}))]
                 (llm/predict :truncation-test spec {}
                              {:validate? false :with-metadata? true
                               :use-function-calling? false}))]
    (is (= {:answer "Pari"} (:outputs result)))))

(defn- predict-cut-reply [mode-options message]
  (llm/register-provider! :truncation-test
                          {:provider :openrouter :model "controlled/model"
                           :config {:api-key "synthetic-not-sent"}})
  (let [body (assoc-in truncated-body [:choices 0 :message] message)]
    (with-redefs [http/post (fn [& _] (future {:status 200 :body body}))]
      (try (llm/predict :truncation-test spec {}
                        (merge {:validate? false :with-metadata? true
                                :with-provider-evidence? true :max-tokens 4096}
                               mode-options))
           (catch clojure.lang.ExceptionInfo e e)))))

(defn- tool-call-message [arguments]
  {:role "assistant" :content nil
   :tool_calls [{:id "cut-call" :type "function"
                 :function {:name "submit_response" :arguments arguments}}]})

(deftest truncated-strict-reply-with-complete-json-is-not-admitted
  (let [failure (predict-cut-reply {:output-mode :json-schema}
                                   {:role "assistant" :content "{\"answer\": \"Paris\"}"})]
    (is (instance? clojure.lang.ExceptionInfo failure))
    (is (= :schema-validation-failed (:failure-kind (ex-data failure))))
    (is (= "Provider did not complete the strict response" (.getMessage failure)))))

(deftest truncated-strict-reply-with-partial-json-is-truncated
  (let [failure (predict-cut-reply {:output-mode :json-schema}
                                   {:role "assistant" :content "{\"answer\": \"Par"})]
    (is (instance? clojure.lang.ExceptionInfo failure))
    (is (= :reply-truncated (:failure-kind (ex-data failure))))))

(deftest truncated-paired-reply-with-complete-arguments-is-not-admitted
  (let [failure (predict-cut-reply {:output-mode :function-calling}
                                   (tool-call-message "{\"answer\": \"Paris\"}"))]
    (is (instance? clojure.lang.ExceptionInfo failure))
    (is (= :schema-validation-failed (:failure-kind (ex-data failure))))
    (is (= "Provider did not complete the strict response" (.getMessage failure)))))

(deftest truncated-paired-reply-without-usable-arguments-is-truncated
  (doseq [[label message] [[:no-tool-call {:role "assistant" :content ""}]
                           [:partial-arguments (tool-call-message "{\"answer\": \"Par")]]]
    (testing (name label)
      (let [failure (predict-cut-reply {:output-mode :function-calling} message)]
        (is (instance? clojure.lang.ExceptionInfo failure))
        (is (= :reply-truncated (:failure-kind (ex-data failure))))))))
