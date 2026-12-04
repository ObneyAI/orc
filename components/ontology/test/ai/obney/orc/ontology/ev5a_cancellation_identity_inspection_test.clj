(ns ai.obney.orc.ontology.ev5a-cancellation-identity-inspection-test
  "Inspection regression: the public cancellation boundary must reject a
   malformed caller-owned command identity without mutating either layer."
  (:require [clojure.test :refer [deftest is]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev5a-linked-terminal-contract-test :as contract]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest malformed-command-identity-cannot-cancel-a-linked-run
  (h/with-async-test-context [ctx]
    (#'contract/publish-canonical!
     ctx
     "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
    (let [ontology-id (#'contract/create-ontology! ctx)
          run-id (random-uuid)
          running-call
          (future
            (ontology/run-evolution!
             ctx (#'contract/request ontology-id run-id)))
          linked (#'contract/wait-for-linked-run ctx run-id)
          trace-id (:execution-trace-id linked)]
      (try
        (let [result (ontology/cancel-evolution-run!
                      ctx {:run-id run-id :command/id "not-a-uuid"})
              run (ontology/get-evolver-run ctx run-id)
              tick (orc/get-tick ctx trace-id)]
          (is (= ::anom/incorrect (::anom/category result)) (str result))
          (is (= :running (:lifecycle run)) (str run))
          (is (nil? (:cancellation-request run)) (str run))
          (is (not= :cancelled (:status tick)) (str tick)))
        (finally
          (#'contract/cleanup-tick! ctx trace-id)
          (future-cancel running-call))))))
