(ns ai.obney.orc.llm.durable-value-rendering-test
  "Every scalar ORC's durable-value check admits renders inside a collection
   input of a model step, and the representability check agrees with the call."
  (:require [ai.obney.orc.llm.interface :as llm]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(def ^:private open-value
  [:schema {:registry {::v [:or :nil :boolean :string :keyword :symbol :uuid :any
                            [:sequential [:ref ::v]]
                            [:map-of [:ref ::v] [:ref ::v]]]}}
   [:ref ::v]])

(def ^:private reply {:answer "ok"})

(defn- spec-for []
  {:inputs [{:name :facts :spec open-value :description "Facts"}]
   :outputs [{:name :answer :spec :string :description "The answer"}]
   :instructions "Answer."})

(defn- rendered-request [provider value]
  (llm/register-provider! provider {:provider :scripted :replies [reply]})
  (is (= reply (llm/predict provider (spec-for) {:facts value} {:use-function-calling? false})))
  (pr-str (first (llm/scripted-provider-requests provider))))

(def ^:private cases
  "Scalars the durable-value check admits that clojure.data.json cannot write,
   with the text each renders as."
  [["OffsetDateTime" (java.time.OffsetDateTime/parse "2026-11-30T10:15:30+01:00")
    "2026-11-30T10:15:30+01:00"]
   ["Character" \x "x"]
   ["URI" (java.net.URI. "urn:example:a-b") "urn:example:a-b"]
   ["Pattern" (re-pattern "ab+c") "ab+c"]
   ["NaN" ##NaN "NaN"]
   ["Infinity" ##Inf "Infinity"]
   ["-Infinity" ##-Inf "-Infinity"]])

(deftest every-admitted-scalar-renders-inside-a-nested-collection
  (doseq [[label scalar text] cases]
    (testing label
      (let [value {:run [{:trace {:timestamp scalar}}]}]
        (is (nil? (llm/unrepresentable-input open-value value)))
        (is (str/includes? (rendered-request (keyword (str "render-" label)) value)
                           text))))))

(deftest rendering-is-deterministic
  (let [value {:run [{:timestamp (java.time.OffsetDateTime/parse "2026-11-30T10:15:30+01:00")}]}]
    (is (= (rendered-request :render-det-1 value) (rendered-request :render-det-2 value)))))
