(ns ai.obney.orc.llm.scripted-blank-array-test
  "The scripted provider renders a reply the way a provider would send it. A
   value that is not a list, such as a blank string, stays what it is on the
   wire for an array field, so the contract refuses it as it would a real
   provider's reply. It is never turned into an empty list."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]))

(def ^:private spec
  {:instructions "Answer." :inputs []
   :outputs [{:name :tags :spec [:vector :string] :description "Tags"}]})

(defn- ask [mode reply]
  (let [provider (keyword (str "blank-array-" (random-uuid)))]
    (llm/register-provider! provider {:provider :scripted :reply-fn (constantly reply)})
    (try (llm/predict provider spec {} {:validate? false :output-mode mode})
         (catch Exception e e))))

(deftest a-blank-string-for-an-array-field-is-a-contract-failure
  (doseq [mode [:json-schema :function-calling]]
    (testing (str mode)
      (is (instance? Exception (ask mode {:tags ""})))
      (is (instance? Exception (ask mode {:tags "a,b"})))
      (is (= {:tags []} (ask mode {:tags []})) "an empty list is still an empty list")
      (is (= {:tags ["a"]} (ask mode {:tags ["a"]}))))))
