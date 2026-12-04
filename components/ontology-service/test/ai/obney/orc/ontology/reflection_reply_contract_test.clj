(ns ai.obney.orc.ontology.reflection-reply-contract-test
  "ReplyMapsAdmitOnlyDeclaredKeys: the Living Description reflection reply
   contract, a list of claim operations, compiles to strict mode, for the reflection of a
   workflow's tree summary as for every other target."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.core.logic :as logic]))

(def provider :reflection-reply-contract-test)

(defn- reply-spec [kind]
  (let [schemas (:blackboard-schema (logic/claim-reflection-workflow nil nil kind))]
    {:instructions "Reflect." :inputs []
     :outputs [{:name :operations :spec (get schemas :operations)}]}))

(deftest the-reflection-reply-contract-compiles-to-strict
  (llm/register-provider! provider {:provider :openrouter :model "controlled/model"
                                    :config {:api-key "synthetic-not-sent"}})
  (doseq [kind [nil :node-type :workflow]]
    (is (= :json-schema (:output-mode (llm/preflight-provider! provider (reply-spec kind) {})))
        (str kind))))
