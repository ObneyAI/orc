(ns ai.obney.orc.llm.scripted-provider-test
  "The scripted provider answers in the wire form the request asks for, so the
   real request, parse and validation path runs."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.llm.interface :as llm]))

(def ^:private spec
  {:inputs [{:name :question :spec :string :description "The question"}]
   :outputs [{:name :answer :spec :string :description "The answer"}
             {:name :score :spec :int :description "A score"}
             {:name :tags :spec [:vector :string] :description "Tags"}]
   :instructions "Answer."})

(def ^:private reply {:answer "yes" :score 3 :tags ["a" "b"]})

(deftest a-marker-request-is-answered-with-marker-blocks
  (llm/register-provider! :scripted-marker {:provider :scripted :replies [reply]})
  (is (= reply (llm/predict :scripted-marker spec {:question "q"} {:use-function-calling? false})))
  (is (nil? (:tools (first (llm/scripted-provider-requests :scripted-marker))))))

(deftest a-function-request-is-answered-with-a-tool-call
  (llm/register-provider! :scripted-function {:provider :scripted :replies [reply]})
  (is (= reply (llm/predict :scripted-function spec {:question "q"} {:use-function-calling? true})))
  (is (seq (:tools (first (llm/scripted-provider-requests :scripted-function))))))

(deftest a-reply-outside-the-contract-fails-validation
  (llm/register-provider! :scripted-invalid {:provider :scripted :replies [(assoc reply :score "high")]})
  (let [error (try (llm/predict :scripted-invalid spec {:question "q"} {}) nil (catch Exception e e))]
    (is (some? error))))

(deftest a-script-without-replies-is-refused-at-registration
  (is (thrown? Exception (llm/register-provider! :scripted-bad {:provider :scripted :replies :nope}))))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (apply str (keep :text content)))))

(defn- answer-by-question [request]
  (if (re-find #"first" (request-text request))
    {:answer "one" :score 1 :tags ["x"]}
    {:answer "two" :score 2 :tags ["y"]}))

(deftest a-reply-fn-answers-a-marker-request
  (llm/register-provider! :fn-marker {:provider :scripted :reply-fn answer-by-question})
  (is (= {:answer "one" :score 1 :tags ["x"]}
         (llm/predict :fn-marker spec {:question "first"} {:use-function-calling? false})))
  (is (= {:answer "two" :score 2 :tags ["y"]}
         (llm/predict :fn-marker spec {:question "other"} {:use-function-calling? false})))
  (is (= 2 (count (llm/scripted-provider-requests :fn-marker))))
  (is (nil? (:tools (first (llm/scripted-provider-requests :fn-marker))))))

(deftest a-reply-fn-answers-a-function-request
  (llm/register-provider! :fn-function {:provider :scripted :reply-fn (constantly reply)})
  (is (= reply (llm/predict :fn-function spec {:question "q"} {:use-function-calling? true})))
  (is (seq (:tools (first (llm/scripted-provider-requests :fn-function))))))

(deftest a-reply-fn-answers-a-strict-request
  (llm/register-provider! :fn-strict {:provider :scripted :reply-fn (constantly reply)})
  (is (= reply (llm/predict :fn-strict spec {:question "q"} {})))
  (is (some? (get-in (first (llm/scripted-provider-requests :fn-strict)) [:response-format :json_schema :schema]))))

(deftest a-reply-fn-reply-outside-the-contract-fails-validation
  (llm/register-provider! :fn-invalid {:provider :scripted :reply-fn (constantly (assoc reply :score "high"))})
  (is (some? (try (llm/predict :fn-invalid spec {:question "q"} {}) nil (catch Exception e e)))))

(deftest a-reply-fn-standing-in-for-anthropic-uses-no-strict-mode
  (llm/register-provider! :fn-anthropic {:provider :scripted :stands-in-for :anthropic :reply-fn (constantly reply)})
  (is (= reply (llm/predict :fn-anthropic spec {:question "q"} {})))
  (is (nil? (get-in (first (llm/scripted-provider-requests :fn-anthropic)) [:response-format :json_schema :schema]))))

(deftest replies-and-reply-fn-together-are-refused
  (let [error (try (llm/register-provider! :fn-both {:provider :scripted :replies [reply] :reply-fn (constantly reply)})
                   nil (catch Exception e e))]
    (is (some? error))
    (is (re-find #":replies and :reply-fn" (ex-message error)))))

(deftest neither-replies-nor-reply-fn-is-refused
  (is (thrown? Exception (llm/register-provider! :fn-neither {:provider :scripted}))))

(deftest a-non-function-reply-fn-is-refused
  (let [error (try (llm/register-provider! :fn-nonfn {:provider :scripted :reply-fn :nope}) nil (catch Exception e e))]
    (is (some? error))
    (is (re-find #":reply-fn must be a function" (ex-message error)))))

(deftest a-throwing-reply-fn-fails-as-a-provider-failure-with-the-request-recorded
  (llm/register-provider! :fn-throws {:provider :scripted :reply-fn (fn [_] (throw (ex-info "boom" {})))})
  (let [error (try (llm/predict :fn-throws spec {:question "q"} {:max-retries 0}) nil (catch Exception e e))]
    (is (some? error))
    (is (re-find #"scripted reply function failed" (pr-str (ex-message error) (ex-data error) (some-> error ex-cause ex-message))))
    (is (= 1 (count (llm/scripted-provider-requests :fn-throws))))))

(deftest a-reply-fn-returning-a-non-map-fails-as-a-provider-failure-with-the-request-recorded
  (llm/register-provider! :fn-nonmap {:provider :scripted :reply-fn (fn [_] "text")})
  (let [error (try (llm/predict :fn-nonmap spec {:question "q"} {:max-retries 0}) nil (catch Exception e e))]
    (is (some? error))
    (is (re-find #"scripted reply function failed" (pr-str (ex-message error) (ex-data error) (some-> error ex-cause ex-message))))
    (is (= 1 (count (llm/scripted-provider-requests :fn-nonmap))))))
