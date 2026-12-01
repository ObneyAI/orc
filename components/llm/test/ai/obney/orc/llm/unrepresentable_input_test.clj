(ns ai.obney.orc.llm.unrepresentable-input-test
  "The model call's lossless input identity, asked of one value: the rule the
   call itself applies to its inputs."
  (:require [ai.obney.orc.llm.interface :as llm]
            [clojure.test :refer [deftest is testing]]))

(def ^:private open-value
  [:schema {:registry {::v [:or :nil :boolean :string :keyword :uuid number?
                            [:sequential [:ref ::v]]
                            [:map-of [:ref ::v] [:ref ::v]]]}}
   [:ref ::v]])

(deftest a-value-the-model-call-can-carry-is-representable
  (is (nil? (llm/unrepresentable-input [:map-of :keyword :string] {:a "b"})))
  (is (nil? (llm/unrepresentable-input open-value {:a ["b" 1] :c {:d nil}}))))

(deftest a-value-the-model-call-cannot-carry-says-why
  (testing "a map keyed by a uuid"
    (is (= :unsupported-object-key
           (:reason (llm/unrepresentable-input open-value {(random-uuid) "x"})))))
  (testing "a map keyed by a vector"
    (is (some? (llm/unrepresentable-input open-value {[1 2] "x"}))))
  (testing "two spellings of one key"
    (is (some? (llm/unrepresentable-input open-value {:a 1 "a" 2})))))
