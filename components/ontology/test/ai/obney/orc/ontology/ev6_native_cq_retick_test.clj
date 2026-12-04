(ns ai.obney.orc.ontology.ev6-native-cq-retick-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def intervention-effects (atom 0))

(defn record-intervention [_]
  {:intervention-count (swap! intervention-effects inc)})

(defn record-completion [_]
  {:workflow-termination-reason "cq-objective-satisfied"})

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-cq-loop! [ctx]
  (let [stage-id
        (orc/build-workflow!
         ctx
         (orc/workflow "ontology-evolution/cq-intervention@v1"
           (orc/blackboard {:intervention-count :int})
           (orc/code "observable-cq-intervention"
             :fn "ai.obney.orc.ontology.ev6-native-cq-retick-test/record-intervention"
             :reads [] :writes [:intervention-count])))
        _ (publish! ctx stage-id "EV-6 reusable CQ intervention")
        wrapper-id
        (orc/build-workflow!
         ctx
         (ontology/evolution-budgeted-stage-workflow
          {:name "ontology-evolution/cq-intervention-wrapper@v1"
           :target-sheet-id stage-id
           :dimension :cq-interventions
           :amount 1
           :blackboard-schema {:intervention-count :int}
           :reads []
           :writes [:intervention-count]
           :timeout-ms 5000}))
        _ (publish! ctx wrapper-id "EV-6 budgeted CQ intervention wrapper")
        parent-id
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
             :intervention-count :int
             :workflow-termination-reason :string})
           (orc/fallback "cq-objective-loop"
             (orc/sequence "objective-satisfied"
               (orc/condition "domain-bound-reached"
                 :check {:key :iterations-used :op :equals :value 2})
               (orc/code "record-objective-satisfaction"
                 :fn "ai.obney.orc.ontology.ev6-native-cq-retick-test/record-completion"
                 :reads [] :writes [:workflow-termination-reason]))
             (orc/sequence "intervene-and-retick"
               (orc/delegate "budgeted-cq-intervention"
                 :target-sheet-id wrapper-id
                 :reads [:evolution-run-id]
                 :writes [:iterations-used :intervention-count]
                 :timeout-ms 5000)
               (orc/condition "request-same-root-retick"
                 :check {:key :iterations-used :op :equals :value -1
                         :on-fail :running})))))
        _ (publish! ctx parent-id "EV-6 canonical native CQ loop")]
    {:parent-id parent-id :wrapper-id wrapper-id :stage-id stage-id}))

(defn- request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Close a CQ gap within the parent domain budget"
   :sources [{:type :csv :path "fixtures/ev6-cq-retick.csv"}]
   :budget {:limits [{:dimension :model-calls
                      :amount 4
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

(deftest failing-cq-reticks-one-published-root-with-durable-domain-iterations
  (testing "two reserved interventions re-tick the same root and then satisfy the gate"
    (h/with-async-test-context [ctx]
      (reset! intervention-effects 0)
      (let [{:keys [parent-id]} (publish-cq-loop! ctx)
            sheet-count-before (count (orc/get-sheets-all ctx))
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 native CQ loop " (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (request ontology-id run-id))
            run (ontology/get-evolver-run ctx run-id)
            reservations
            (filterv #(= :cq-interventions (:dimension %))
                     (ontology/get-budget-reservations ctx run-id))
            all-events (vec (h/read-all-events ctx))
            root-starts
            (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                           (= (:trace-id result) (:tick-id %)))
                     all-events)
            wrapper-starts
            (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                           (= (:trace-id result) (:parent-tick-id %)))
                     all-events)
            root-context (orc/get-tick-execution-context ctx (:trace-id result))
            expected-child-options
            {:llm-call-budget 4
             :llm-budget-root-tick-id (:trace-id result)
             :llm-budget-root-sheet-id parent-id}
            run-start-count
            (count
             (into []
                   (es/read (:event-store ctx)
                            {:tenant-id (:tenant-id ctx)
                             :types #{:ontology/evolution-run-started}
                             :tags #{[:evolution-run run-id]}})))]
        (is (= :success (:status result)) (pr-str result))
        (is (= "cq-objective-satisfied"
               (get-in result [:outputs :workflow-termination-reason])))
        (is (= 2 @intervention-effects))
        (is (= 2 (:iterations-used run)) (pr-str run))
        (is (= 2 (count reservations)) (pr-str reservations))
        (is (= [1 2 3] (mapv #(or (:iteration %) 1) root-starts)))
        (is (= 1 run-start-count))
        (is (= (:trace-id result) (:execution-trace-id run)))
        (is (= 1 (:executed-version result)))
        (is (= sheet-count-before (count (orc/get-sheets-all ctx))))
        (is (= {:llm-call-budget 4 :max-ticks 3}
               (select-keys (:options root-context)
                            [:llm-call-budget :max-ticks])))
        (is (= 2 (count wrapper-starts)))
        (is (every?
             #(= expected-child-options
                 (select-keys
                  (:options (orc/get-tick-execution-context ctx (:tick-id %)))
                  (keys expected-child-options)))
             wrapper-starts))))))
