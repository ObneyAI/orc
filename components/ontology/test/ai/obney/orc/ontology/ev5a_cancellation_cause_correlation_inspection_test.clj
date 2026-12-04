(ns ai.obney.orc.ontology.ev5a-cancellation-cause-correlation-inspection-test
  "Inspection regression: a pre-existing ORC cancellation without a durable
   ontology caller request cannot be retroactively labelled caller cancellation."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.ontology.ev5a-linked-terminal-contract-test :as contract]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest pre-existing-uncorrelated-cancellation-is-not-caller-cancellation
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
        (is (= [trace-id] (:cancelled (orc/cancel! ctx trace-id))))
        (let [result (ontology/cancel-evolution-run!
                      ctx {:run-id run-id :command/id (random-uuid)})
              run (ontology/get-evolver-run ctx run-id)]
          (is (= :execution-already-terminal (:reason result)) (str result))
          (is (= :running (:lifecycle run)) (str run))
          (is (nil? (:cancellation-request run)) (str run))
          (is (nil? (:outcome run)) (str run)))
        (finally
          (#'contract/cleanup-tick! ctx trace-id)
          (future-cancel running-call))))))
