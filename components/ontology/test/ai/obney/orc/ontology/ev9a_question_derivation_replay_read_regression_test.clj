(ns ai.obney.orc.ontology.ev9a-question-derivation-replay-read-regression-test
  "EV-9A public regression: exact derivation replay reads only stored evidence."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn derivation-events-for-trace [ctx trace-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types #{:ontology/competency-question-derived}
                  :tags #{[:question-derivation trace-id]}})))

(deftest exact-question-derivation-replay-does-not-reread-orc
  (testing "stored same-run derivation replay appends nothing and skips tick state"
    (h/with-async-test-context [ctx]
      (let [seed "exact-derive-replay"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A exact derivation replay" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [run-id (:run-id scenario)
                trace-id (:derive-trace scenario)
                before (derivation-events-for-trace ctx trace-id)
                stored-questions
                (ontology/get-evolution-competency-questions ctx run-id)
                expected {:run-id run-id
                          :questions stored-questions
                          :events []}
                reads (atom {:tick 0 :blackboard 0})
                real-get-tick orc/get-tick
                real-get-tick-blackboard orc/get-tick-blackboard
                replay
                (with-redefs
                  [orc/get-tick
                   (fn [& args]
                     (swap! reads update :tick inc)
                     (apply real-get-tick args))
                   orc/get-tick-blackboard
                   (fn [& args]
                     (swap! reads update :blackboard inc)
                     (apply real-get-tick-blackboard args))]
                  (ontology/reconcile-derived-competency-questions!
                   ctx {:command/id (ownership/stable-uuid [seed :replay-command])
                        :run-id run-id
                        :execution-trace-id trace-id}))
                after (derivation-events-for-trace ctx trace-id)]
            (is (= 1 (count before)) "the first write durably landed exactly once")
            (is (= [run-id] (mapv :run-id before)))
            (is (= [trace-id] (mapv :execution-trace-id before)))
            (is (= expected replay) "replay returns the exact stored public result")
            (is (= before after) "replay appends zero events")
            (is (= {:tick 0 :blackboard 0} @reads)
                "replay must resolve before reading ORC tick or blackboard state"))
          (finally
            (ownership/release-run! scenario)))))))
