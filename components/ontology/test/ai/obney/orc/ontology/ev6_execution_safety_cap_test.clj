(ns ai.obney.orc.ontology.ev6-execution-safety-cap-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def safety-ticks (atom 0))

(defn record-safety-tick [_]
  {:safety-ticks (swap! safety-ticks inc)})

(defn- publish-capped-loop! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid
             :ontology-id :uuid
             :goal :string
             :sources [:vector [:map [:type :keyword] [:path :string]]]
             :budget [:map [:limits [:vector [:map
                                              [:dimension :keyword]
                                              [:amount :int]
                                              [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map [:name :string]
              [:signals [:vector [:map
                                  [:signal :keyword]
                                  [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :iterations-used :int
             :safety-ticks :int})
           (orc/sequence "unbounded-engine-loop"
             (orc/code "record-safety-tick"
               :fn "ai.obney.orc.ontology.ev6-execution-safety-cap-test/record-safety-tick"
               :reads [] :writes [:safety-ticks])
             (orc/condition "request-another-root-tick"
               :check {:key :safety-ticks :op :equals :value -1
                       :on-fail :running}))))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-6 execution safety cap fixture"))
    sheet-id))

(defn- request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Exercise the independent execution safety cap"
   :sources [{:type :csv :path "fixtures/ev6-safety-cap.csv"}]
   :budget {:limits [{:dimension :model-calls
                      :amount 3
                      :enforcement :enforced}
                     {:dimension :cq-interventions
                      :amount 2
                      :enforcement :enforced}]}
   :retrieval-profile
   {:name "default"
    :signals [{:signal :graph-bfs :requirement :mandatory}]}
   :mandatory-stages
   #{:survey :requirements :vocabulary :model :extraction :reconcile
     :axiom-tbox :validation :cq-evaluation :fragmentation-check :export}})

(deftest engine-cap-is-a-distinct-failed-terminal-cause
  (testing "a running root at the larger ORC cap is not domain exhaustion"
    (h/with-async-test-context [ctx]
      (reset! safety-ticks 0)
      (publish-capped-loop! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 safety cap " (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (request ontology-id run-id))
            run (ontology/get-evolver-run ctx run-id)
            tick (orc/get-tick ctx (:trace-id result))
            tick-context (orc/get-tick-execution-context ctx (:trace-id result))
            domain-events
            (into []
                  (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :tags #{[:evolution-run run-id]}}))
            terminals
            (filterv #(= :ontology/evolution-run-terminal (:event/type %))
                     domain-events)]
        (is (= :failure (:status result)) (pr-str result))
        (is (= 3 @safety-ticks))
        (is (= {:lifecycle :terminal
                :outcome :failed
                :termination-reason :execution-safety-cap-reached
                :failed-stage nil
                :execution-trace-id (:trace-id result)}
               (select-keys run [:lifecycle :outcome :termination-reason
                                 :failed-stage :execution-trace-id]))
            (pr-str run))
        (is (string? (:completed-at run)))
        (is (= {:status :completed :root-status :failure :iteration 3}
               (select-keys tick [:status :root-status :iteration])))
        (is (= {:llm-call-budget 3 :max-ticks 3}
               (select-keys (:options tick-context)
                            [:llm-call-budget :max-ticks])))
        (is (> (get-in tick-context [:options :max-ticks])
               (get-in (request ontology-id run-id)
                       [:budget :limits 1 :amount])))
        (is (empty? (ontology/get-budget-reservations ctx run-id)))
        (is (empty? (filter #(= :ontology/evolution-budget-exhausted
                                (:event/type %))
                            domain-events)))
        (is (= 1 (count terminals)))))))
