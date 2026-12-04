(ns ai.obney.orc.ontology.ev9p5-evaluation-command-authorization-registration-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.orc.ontology.core.commands]))

(deftest evaluation-command-registers-tenant-authorization
  (testing "the exact public evaluation command is deny-by-default at Grain's dispatch boundary"
    (let [entry (get (cp/global-command-registry)
                     :ontology/reconcile-competency-question-evaluation)
          authorized? (:authorized? entry)]
      (is (map? entry) "the exact command is registered")
      (is (ifn? (:handler-fn entry)) "the registered command has a handler")
      (is (ifn? authorized?) "the registered command has an authorization predicate")
      (is (= false (when (ifn? authorized?)
                     (boolean (authorized? {}))))
          "the predicate denies a context without tenant identity")
      (is (= true (when (ifn? authorized?)
                    (boolean (authorized? {:tenant-id (random-uuid)}))))
          "the predicate accepts a tenant-scoped context"))))
