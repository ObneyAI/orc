(ns ai.obney.orc.ontology.ev6-default-safety-cap-crash-recovery-inspection-test
  "Inspection regression: a default-derived ORC safety cap must remain durable
   across a crash before Evolution reconciliation and a later process whose
   engine default differs."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.ev6-execution-safety-cap-test :as fixture]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.core.todo-processors :as todo-processors]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest retry-does-not-reinterpret-the-default-cap-used-by-a-durable-execution
  (testing "execution-time default evidence survives crash/retry configuration drift"
    (h/with-async-test-context [ctx]
      (reset! fixture/safety-ticks 0)
      (#'fixture/publish-capped-loop! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 default-cap recovery inspection "
                              (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            request
            (assoc (#'fixture/request ontology-id run-id)
                   :budget {:limits [{:dimension :model-calls
                                      :amount 3
                                      :enforcement :enforced}]})
            durable-result (promise)
            crash-after-result
            (fn [dispatch-ctx sheet-id inputs & options]
              (let [stream (apply orc/execute-stream
                                  dispatch-ctx sheet-id inputs options)
                    result (deref (:result stream) 5000 ::timed-out)]
                (deliver durable-result {:stream stream :result result})
                (throw (ex-info "after durable ORC result, before Evolution reconciliation"
                                {:run-id run-id}))))
            crashed?
            (binding [todo-processors/*max-tick-iterations* 10]
              (try
                (ontology/run-evolution!
                 (assoc ctx :ontology/evolution-dispatch-fn crash-after-result)
                 request)
                false
                (catch clojure.lang.ExceptionInfo _ true)))
            first-dispatch (deref durable-result 5000 nil)
            trace-id (get-in first-dispatch [:stream :tick-id])
            before (ontology/get-evolver-run ctx run-id)
            tick (orc/get-tick ctx trace-id)
            tick-context (orc/get-tick-execution-context ctx trace-id)
            retry
            (binding [todo-processors/*max-tick-iterations* 11]
              (ontology/run-evolution! ctx request))
            after (ontology/get-evolver-run ctx run-id)
            terminals
            (into []
                  (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :types #{:ontology/evolution-run-terminal}
                            :tags #{[:evolution-run run-id]}}))]
        (is crashed? "the first caller stops after the durable ORC result")
        (is (= :failure (get-in first-dispatch [:result :status])))
        (is (= {:lifecycle :running :execution-trace-id nil}
               (select-keys before [:lifecycle :execution-trace-id])))
        (is (= {:status :completed :root-status :failure :iteration 10}
               (select-keys tick [:status :root-status :iteration])))
        (is (= 10 (get-in tick-context [:options :max-ticks]))
            "the execution-time default is durably fixed for crash recovery")
        (is (= :failure (:status retry)) (pr-str retry))
        (is (= {:lifecycle :terminal
                :outcome :failed
                :termination-reason :execution-safety-cap-reached}
               (select-keys after [:lifecycle :outcome :termination-reason]))
            (pr-str after))
        (is (string? (:completed-at after)))
        (is (= 1 (count terminals)) (pr-str terminals))))))
