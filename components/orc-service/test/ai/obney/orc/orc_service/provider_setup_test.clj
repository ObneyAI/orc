(ns ai.obney.orc.orc-service.provider-setup-test
  "Contract ProviderSetup (specs/orc-service.allium): an application sets up
   model providers through the orc-service interface."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as sheet]))

(deftest provider-setup-is-on-the-workflow-interface
  (doseq [sym '[register-provider! list-providers quick-setup! preflight-provider!]]
    (is (some? (resolve (symbol "ai.obney.orc.orc-service.interface" (str sym))))
        (str sym " is public on the orc-service interface"))))

(deftest provider-setup-forwards-to-the-engine-backend
  (is (= (llm/list-providers) (sheet/list-providers)))
  (is (identical? llm/register-provider! sheet/register-provider!))
  (is (identical? llm/quick-setup! sheet/quick-setup!))
  (is (identical? llm/preflight-provider! sheet/preflight-provider!)))

(deftest a-registered-provider-is-preflighted-without-a-network-call
  (sheet/register-provider! :provider-setup-test
                            {:provider :openrouter :model "fixture/model"
                             :config {:api-key "fixture" :api-base "http://127.0.0.1:1"}})
  (let [resolved (sheet/preflight-provider! :provider-setup-test
                                            {:inputs [{:name :q :spec :string}]
                                             :outputs [{:name :a :spec :string}]}
                                            {})]
    (is (= :provider-setup-test (:provider resolved)))
    (is (= "fixture/model" (:model resolved)))))
