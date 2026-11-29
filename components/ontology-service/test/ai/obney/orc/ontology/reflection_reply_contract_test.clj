(ns ai.obney.orc.ontology.reflection-reply-contract-test
  "ReplyMapsAdmitOnlyDeclaredKeys: the Living Description reflection reply
   contract holds open principle-entry maps with keyword lists, and compiles to strict mode."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.core.logic :as logic]))

(def provider :reflection-reply-contract-test)

(defn- reply-spec []
  (let [schemas (:blackboard-schema (logic/reflection-workflow nil))]
    {:instructions "Reflect." :inputs []
     :outputs (mapv (fn [k] {:name k :spec (get schemas k)})
                    [:capabilities :strengths :weaknesses :representative-uses :avoid-when :summary])}))

(deftest the-reflection-reply-contract-compiles-to-strict
  (llm/register-provider! provider {:provider :openrouter :model "controlled/model"
                                    :config {:api-key "synthetic-not-sent"}})
  (is (= :json-schema (:output-mode (llm/preflight-provider! provider (reply-spec) {})))))
