(ns ai.obney.orc.integrations.interface-test
  (:require [ai.obney.orc.integrations.interface :as integrations]
            [clojure.test :refer [deftest is testing]]))

(deftest declared-capabilities-register-on-first-use
  (with-redefs [integrations/providers {:fake 'ai.obney.orc.integrations.fake-provider.interface}
                integrations/bindings (atom {})]
    (testing "an operation the provider declares resolves to its Var, loading the provider on first use"
      (is (not (find-ns 'ai.obney.orc.integrations.fake-provider.interface)))
      (let [operation (integrations/capability :fake :ping)]
        (is (var? operation))
        (is (= 'ping (:name (meta operation))))
        (is (= :pong (operation)))))
    (testing "an operation the provider does not declare is nil"
      (is (nil? (integrations/capability :fake :missing))))
    (testing "a provider that is not installed is nil"
      (is (nil? (integrations/capability :not-installed :ping))))))
