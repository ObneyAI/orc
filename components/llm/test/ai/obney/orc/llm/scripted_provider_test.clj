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
