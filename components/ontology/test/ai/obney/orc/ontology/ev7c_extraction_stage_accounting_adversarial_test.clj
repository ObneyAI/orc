(ns ai.obney.orc.ontology.ev7c-extraction-stage-accounting-adversarial-test
  "Adversarial EV-7C timing and recovery checks through public execution seams."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev7c-extraction-stage-accounting-contract-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- fixture [sym]
  (ns-resolve
   'ai.obney.orc.ontology.ev7c-extraction-stage-accounting-contract-test sym))

(defn- ev7b-fixture [sym]
  (ns-resolve
   'ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test sym))

(deftest pre-attempt-mandatory-request-does-not-depend-on-policy-scheduling
  (testing "the failure producer orders cause then request before ordinary root failure"
    (h/with-async-test-context [ctx]
      ((fixture 'publish-pre-attempt-failure-wrapper!) ctx)
      ((fixture 'stop-topic-processors!)
       ctx #{:ontology/evolution-stage-failed
             :ontology/evolution-root-failure-requested
             :ontology/evolution-root-failure-confirmed})
      (let [ontology-id ((fixture 'create-ontology!) ctx)
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx ((fixture 'run-request) ontology-id run-id))
            all-events ((fixture 'events) ctx)
            stage-failure
            (first ((fixture 'run-events-of)
                    ctx run-id :ontology/evolution-stage-failed))
            request
            (first ((fixture 'run-events-of)
                    ctx run-id :ontology/evolution-root-failure-requested))
            root-terminal
            (first (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                                 (= (:trace-id result) (:tick-id %))
                                 (= :failure (:root-status %)))
                           all-events))
            event-index
            (fn [event]
              (first (keep-indexed
                      #(when (= (:event/id event) (:event/id %2)) %1)
                      all-events)))]
        (is (= :failure (:status result)) (pr-str result))
        (is (some? stage-failure))
        (is (some? request)
            "the durable request is produced even with policy consumers stopped")
        (is (= (:failure-id stage-failure) (:failure-id request)))
        (is (some? root-terminal))
        (when (and stage-failure request root-terminal)
          (is (< (event-index stage-failure)
                 (event-index request)
                 (event-index root-terminal))))))))

(deftest a-completed-stage-cannot-later-be-degraded
  (testing "late optional failure evidence cannot contradict an existing stage completion"
    (h/with-async-test-context [ctx]
      (let [{:keys [child-id]} ((fixture 'publish-root!) ctx)
            failure-child-id ((ev7b-fixture 'publish-pre-attempt-failure!) ctx)
            ontology-id ((fixture 'create-ontology!) ctx)
            run-id (random-uuid)
            base-request ((fixture 'run-request) ontology-id run-id)
            request (assoc base-request :mandatory-stages
                           (disj (:mandatory-stages base-request) :extraction))
            root (ontology/run-evolution! ctx request)
            pass-id (:pass-id (first (ontology/get-source-passes ctx run-id)))
            selection ((fixture 'select!) ctx pass-id)
            successful-child
            (orc/execute ctx child-id
                         {:source-pass-id pass-id :container-key "people"}
                         :parent-tick-id (:trace-id root))
            completed?
            (h/settle-until!
             #(contains? (:completed-stages
                           (ontology/get-evolver-run ctx run-id))
                          :extraction)
             :timeout-ms 5000)
            _ (tp/stop (get-in ctx [:processors
                                     :ontology/reconcile-terminal-container-child]))
            failed-child
            (orc/execute ctx failure-child-id
                         {:source-pass-id pass-id :evolution-stage :extraction}
                         :parent-tick-id (:trace-id root))
            failed-node ((fixture 'node-failure-event) ctx (:trace-id failed-child))
            result
            (ontology/record-pre-attempt-execution-failure!
             ctx {:command/id (random-uuid)
                  :pass-id pass-id
                  :stage :extraction
                  :execution-trace-id (:trace-id failed-child)
                  :failed-node-id (:node-id failed-node)})
            run (ontology/get-evolver-run ctx run-id)]
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= :success (:status successful-child)) (pr-str successful-child))
        (is completed?)
        (is (= :failure (:status failed-child)) (pr-str failed-child))
        (is (some? (:cognitect.anomalies/category result)) (pr-str result))
        (is (contains? (:completed-stages run) :extraction))
        (is (empty? (:stage-degradations run)))))))
