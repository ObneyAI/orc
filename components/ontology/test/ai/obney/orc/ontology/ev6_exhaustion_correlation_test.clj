(ns ai.obney.orc.ontology.ev6-exhaustion-correlation-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cognitect.anomalies :as anom]))

(defn child-work [_]
  {:child-work true})

(defn unrelated-root-failure [_]
  (throw (ex-info "unrelated root failure" {:cause :not-budget})))

(def causal-safety-ticks (atom 0))

(defn slow-safety-tick [_]
  (Thread/sleep 200)
  {:causal-safety-ticks (swap! causal-safety-ticks inc)})

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-unrelated-failure! [ctx]
  (let [child-id
        (orc/build-workflow!
         ctx
         (orc/workflow "ontology-evolution/correlation-child@v1"
           (orc/blackboard {:child-work :boolean})
           (orc/code "complete-child-work"
             :fn "ai.obney.orc.ontology.ev6-exhaustion-correlation-test/child-work"
             :reads [] :writes [:child-work])))
        _ (publish! ctx child-id "EV-6 correlation child")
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
             :child-work :boolean})
           (orc/sequence "child-then-unrelated-failure"
             (orc/delegate "completed-child"
               :target-sheet-id child-id
               :reads [] :writes [:child-work]
               :timeout-ms 5000)
             (orc/code "unrelated-root-failure"
               :fn "ai.obney.orc.ontology.ev6-exhaustion-correlation-test/unrelated-root-failure"
               :reads [] :writes []))))]
    (publish! ctx parent-id "EV-6 unrelated root failure")
    parent-id))

(defn- request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Do not retroactively relabel an unrelated root failure"
   :sources [{:type :csv :path "fixtures/ev6-correlation.csv"}]
   :budget {:limits [{:dimension :model-calls
                      :amount 1
                      :enforcement :enforced}]}
   :retrieval-profile
   {:name "default"
    :signals [{:signal :graph-bfs :requirement :mandatory}]}
   :mandatory-stages
   #{:survey :requirements :vocabulary :model :extraction :reconcile
     :axiom-tbox :validation :cq-evaluation :fragmentation-check :export}})

(defn- run-events [ctx run-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :tags #{[:evolution-run run-id]}})))

(defn- publish-child-safety-loop! [ctx]
  (let [child-id
        (orc/build-workflow!
         ctx
         (orc/workflow "ontology-evolution/causal-safety-child@v1"
           (orc/blackboard {:child-work :boolean})
           (orc/code "causal-safety-child-work"
             :fn "ai.obney.orc.ontology.ev6-exhaustion-correlation-test/child-work"
             :reads [] :writes [:child-work])))
        _ (publish! ctx child-id "EV-6 causal safety child")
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
             :child-work :boolean
             :causal-safety-ticks :int})
           (orc/sequence "unrelated-safety-loop"
             (orc/delegate "ordinary-child"
               :target-sheet-id child-id
               :reads [] :writes [:child-work]
               :timeout-ms 5000)
             (orc/code "slow-safety-tick"
               :fn "ai.obney.orc.ontology.ev6-exhaustion-correlation-test/slow-safety-tick"
               :reads [] :writes [:causal-safety-ticks])
             (orc/condition "request-unrelated-safety-retick"
               :check {:key :causal-safety-ticks :op :equals :value -1
                       :on-fail :running}))))]
    (publish! ctx parent-id "EV-6 unrelated safety loop")
    parent-id))

(defn- safety-request [ontology-id run-id]
  (assoc (request ontology-id run-id)
         :budget {:limits [{:dimension :model-calls
                            :amount 3
                            :enforcement :enforced}
                           {:dimension :cq-interventions
                            :amount 2
                            :enforcement :enforced}]}))

(deftest late-over-reservation-cannot-relabel-an-unrelated-root-failure
  (testing "exhaustion must precede and cause the linked root failure"
    (h/with-async-test-context [ctx]
      (publish-unrelated-failure! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 exhaustion correlation " (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            params (request ontology-id run-id)
            first-result (ontology/run-evolution! ctx params)
            root-id (:trace-id first-result)
            child-id
            (:tick-id
             (first
              (filter #(and (= :sheet/tree-tick-started (:event/type %))
                            (= root-id (:parent-tick-id %)))
                      (h/read-all-events ctx))))
            account-before
            (select-keys (ontology/get-evolver-run ctx run-id)
                         [:lifecycle :outcome :termination-reason :completed-at])
            late-reservation
            (ontology/reserve-evolution-budget!
             ctx {:command/id (random-uuid)
                  :run-id run-id
                  :dimension :model-calls
                  :amount 2
                  :execution-trace-id child-id})
            retry-result (ontology/run-evolution! ctx params)
            account-after
            (select-keys (ontology/get-evolver-run ctx run-id)
                         [:lifecycle :outcome :termination-reason :completed-at])
            events (run-events ctx run-id)
            exhaustion-events
            (filterv #(= :ontology/evolution-budget-exhausted (:event/type %))
                     events)
            terminal-events
            (filterv #(= :ontology/evolution-run-terminal (:event/type %))
                     events)]
        (is (= :failure (:status first-result)) (pr-str first-result))
        (is (= :completed (:status (orc/get-tick ctx root-id))))
        (is (= :failure (:root-status (orc/get-tick ctx root-id))))
        (is (= :completed (:status (orc/get-tick ctx child-id))))
        (is (= {:lifecycle :running
                :outcome nil
                :termination-reason nil
                :completed-at nil}
               account-before))
        (is (= ::anom/conflict (::anom/category late-reservation))
            (pr-str late-reservation))
        (is (empty? exhaustion-events) (pr-str exhaustion-events))
        (is (empty? terminal-events) (pr-str terminal-events))
        (is (= account-before account-after)
            (str "retry must not relabel the unrelated failure: " retry-result))))))

(deftest earlier-exhaustion-cause-cannot-relabel-an-unrelated-safety-cap
  (testing "the explicit exhausted wrapper branch, not timestamp order, proves causation"
    (h/with-async-test-context [ctx]
      (reset! causal-safety-ticks 0)
      (publish-child-safety-loop! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 causal safety " (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            params (safety-request ontology-id run-id)
            running-call (future (ontology/run-evolution! ctx params))]
        (is (h/settle-until!
             #(uuid? (:execution-trace-id
                      (ontology/get-evolver-run ctx run-id)))
             :timeout-ms 5000))
        (let [root-id (:execution-trace-id
                       (ontology/get-evolver-run ctx run-id))]
          (is (h/settle-until!
               #(some (fn [event]
                        (and (= :sheet/tree-tick-started (:event/type event))
                             (= root-id (:parent-tick-id event))))
                      (h/read-all-events ctx))
               :timeout-ms 5000))
          (let [child-id
                (:tick-id
                 (first
                  (filter #(and (= :sheet/tree-tick-started (:event/type %))
                                (= root-id (:parent-tick-id %)))
                          (h/read-all-events ctx))))
                oversized
                (ontology/reserve-evolution-budget!
                 ctx {:command/id (random-uuid)
                      :run-id run-id
                      :dimension :model-calls
                      :amount 4
                      :execution-trace-id child-id})
                result (deref running-call 10000 ::timeout)
                run (ontology/get-evolver-run ctx run-id)
                child-node-names
                (set (map :name
                          (vals (:nodes-by-id
                                 (orc/get-tick-execution-context ctx child-id)))))
                events (run-events ctx run-id)
                exhaustion-events
                (filterv #(= :ontology/evolution-budget-exhausted
                             (:event/type %))
                         events)
                terminal-events
                (filterv #(= :ontology/evolution-run-terminal (:event/type %))
                         events)]
            (is (= ::anom/conflict (::anom/category oversized))
                (pr-str oversized))
            (is (= 1 (count exhaustion-events))
                "the durable cause intentionally precedes the unrelated cap")
            (is (not (contains? child-node-names "reservation-exhausted"))
                "the attributed child is not an Evolution budget wrapper")
            (is (= :failure (:status result)) (pr-str result))
            (is (= 3 @causal-safety-ticks))
            (is (= {:lifecycle :terminal
                    :outcome :failed
                    :termination-reason :execution-safety-cap-reached}
                   (select-keys run
                                [:lifecycle :outcome :termination-reason]))
                (pr-str run))
            (is (= 1 (count terminal-events)))
            (is (= :failure (:root-status (orc/get-tick ctx root-id))))))))))
