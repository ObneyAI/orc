(ns ai.obney.orc.ontology.ev5a-timeout-crash-recovery-inspection-test
  "Inspection-generated EV-5A regression: a retry must reconcile a durable ORC
   timeout when the first process stopped before writing the domain Terminal
   account."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.ontology.ev5a-linked-terminal-contract-test :as contract]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]))

(defn bounded-slow-node [_]
  (Thread/sleep 5000)
  {:terminal-marker true})

(deftest retry-reconciles-durable-timeout-after-pre-terminal-crash
  (h/with-async-test-context [ctx]
    (#'contract/publish-canonical!
     ctx
     "ai.obney.orc.ontology.ev5a-timeout-crash-recovery-inspection-test/bounded-slow-node")
    (let [ontology-id (#'contract/create-ontology! ctx)
          run-id (random-uuid)
          dispatched (promise)
          crash-after-dispatch
          (fn [dispatch-ctx sheet-id inputs & options]
            (let [opts (apply hash-map options)
                  stream (orc/execute-stream
                          dispatch-ctx sheet-id inputs
                          :timeout-ms 20000
                          :use-version (:use-version opts)
                          :tick-id (:tick-id opts))]
              (deliver dispatched stream)
              (throw (ex-info "after durable dispatch, before domain link"
                              {:run-id run-id}))))
          crashed? (try
                     (ontology/run-evolution!
                      (assoc ctx :ontology/evolution-dispatch-fn
                             crash-after-dispatch)
                      (#'contract/request ontology-id run-id))
                     false
                     (catch clojure.lang.ExceptionInfo _ true))
          trace-id (:tick-id (deref dispatched 5000 nil))
          tick (orc/get-tick ctx trace-id)
          _ (cp/process-command
             (assoc ctx :command
                    {:command/id (random-uuid)
                     :command/timestamp (time/now)
                     :command/name :sheet/cancel-tick
                     :sheet-id (:sheet-id tick)
                     :tick-id trace-id
                     :reason "Execution timed out"}))
          retry-result (ontology/run-evolution!
                        (assoc ctx :ontology/evolution-wait-timeout-ms 1000)
                        (#'contract/request ontology-id run-id))
          reconciled (ontology/get-evolver-run ctx run-id)]
      (is crashed? "the first caller stops after durable ORC dispatch")
      (is (= :failure (:status retry-result)) (str retry-result))
      (is (= :terminal (:lifecycle reconciled)) (str reconciled))
      (is (= :failed (:outcome reconciled)))
      (is (= :execution-timed-out (:termination-reason reconciled))))))
