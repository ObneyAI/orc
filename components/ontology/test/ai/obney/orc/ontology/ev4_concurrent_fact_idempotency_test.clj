(ns ai.obney.orc.ontology.ev4-concurrent-fact-idempotency-test
  "Inspection-generated EV-4 regressions for concurrent domain fact writes."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.ev4-retry-safe-mutation-test :as retry]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as event-store]
            [ai.obney.grain.time.interface :as time]))

(defn- process! [ctx command]
  (cp/process-command
   (assoc ctx :command
          (merge {:command/id (random-uuid)
                  :command/timestamp (time/now)}
                 command))))

(defn- events-of-type [ctx event-type]
  (->> (event-store/read (:event-store ctx)
                         {:tenant-id (:tenant-id ctx)
                          :types #{event-type}})
       (into [])))

(deftest simultaneous-trace-links-append-one-immutable-link-fact
  (testing "two link commands that pass the same stale projection guard converge"
    (h/with-async-test-context [ctx]
      (#'retry/publish-canonical! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name "EV-4 concurrent link fixture" :scope :custom}))
            run-id (random-uuid)
            request (#'retry/request ontology-id run-id)
            dispatched (atom nil)
            crash-ctx
            (assoc ctx :ontology/evolution-dispatch-fn
                   (fn [& args]
                     (reset! dispatched (apply orc/execute-stream args))
                     (throw (ex-info "interrupt after dispatch before link" {}))))
            _ (try (ontology/run-evolution! crash-ctx request)
                   (catch clojure.lang.ExceptionInfo _))
            trace-id (commands/evolution-trace-id run-id)
            accepted-run (ontology/get-evolver-run ctx run-id)
            read-gate (promise)
            reads (atom 0)
            original-get rm/get-evolver-run
            command {:command/name :ontology/link-evolution-execution
                     :run-id run-id
                     :execution-trace-id trace-id
                     :execution-id trace-id}
            results
            (with-redefs [rm/get-evolver-run
                          (fn [_ requested-run-id]
                            (when (= 2 (swap! reads inc))
                              (deliver read-gate true))
                            @read-gate
                            (when (= run-id requested-run-id) accepted-run))]
              (let [first-call (future (process! ctx command))
                    second-call (future (process! ctx command))]
                [(deref first-call 5000 ::timeout)
                 (deref second-call 5000 ::timeout)]))
            [first-result second-result] results
            links (events-of-type ctx :ontology/evolution-execution-linked)]
        (is (map? first-result) (str first-result))
        (is (map? second-result) (str second-result))
        (is (= 1 (count links))
            "the immutable run-to-trace relationship has one durable fact")
        (is (h/settle-until!
             #(= trace-id
                 (:execution-trace-id (ontology/get-evolver-run ctx run-id))))
            "the one link fact becomes visible through the public projection")))))

(deftest simultaneous-stage-completions-append-one-stage-fact
  (testing "two stage commands that pass the same stale projection guard converge"
    (h/with-async-test-context [ctx]
      (#'retry/publish-canonical! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name "EV-4 concurrent stage fixture" :scope :custom}))
            run-id (random-uuid)
            _ (ontology/run-evolution! ctx (#'retry/request ontology-id run-id))
            accepted-run (ontology/get-evolver-run ctx run-id)
            read-gate (promise)
            reads (atom 0)
            original-get rm/get-evolver-run
            command {:command/name :ontology/record-evolution-stage
                     :run-id run-id
                     :stage :survey}
            results
            (with-redefs [rm/get-evolver-run
                          (fn [_ requested-run-id]
                            (when (= 2 (swap! reads inc))
                              (deliver read-gate true))
                            @read-gate
                            (when (= run-id requested-run-id) accepted-run))]
              (let [first-call (future (process! ctx command))
                    second-call (future (process! ctx command))]
                [(deref first-call 5000 ::timeout)
                 (deref second-call 5000 ::timeout)]))
            [first-result second-result] results
            stages (events-of-type ctx :ontology/evolution-stage-completed)]
        (is (map? first-result) (str first-result))
        (is (map? second-result) (str second-result))
        (is (= 1 (count stages))
            "one completed run stage has one durable fact")
        (is (h/settle-until!
             #(= #{:survey}
                 (:completed-stages (ontology/get-evolver-run ctx run-id))))
            "the one stage fact becomes visible through the public projection")))))
