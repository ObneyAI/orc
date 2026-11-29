(ns ai.obney.orc.integrations.interface-test
  (:require [ai.obney.orc.integrations.interface :as integrations]
            [clojure.test :refer [deftest is testing]]))

(def ^:private fake-provider-ns 'ai.obney.orc.integrations.fake-provider.interface)

(defn- unload-fake-provider!
  "Forget the fake provider namespace entirely (the namespace and its record in
   `*loaded-libs*`), so the test can be run again in the same JVM."
  []
  (remove-ns fake-provider-ns)
  (dosync (alter @#'clojure.core/*loaded-libs* disj fake-provider-ns)))

(deftest declared-capabilities-register-on-first-use
  (unload-fake-provider!)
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
