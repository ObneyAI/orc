(ns ai.obney.orc.colbert.integration-capabilities-test
  (:require [ai.obney.orc.colbert.interface :as colbert]
            [ai.obney.orc.integrations.interface :as integrations]
            [clojure.test :refer [deftest is]]))

(deftest colbert-operations-resolve-through-integrations
  (is (= #'colbert/search (integrations/capability :colbert :search)))
  (is (= #'colbert/rerank (integrations/capability :colbert :rerank)))
  (is (= #'colbert/stop-bridge! (integrations/capability :colbert :stop-bridge!)))
  (is (nil? (integrations/capability :colbert :no-such-operation))))
