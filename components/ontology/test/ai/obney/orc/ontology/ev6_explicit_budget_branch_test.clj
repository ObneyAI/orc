(ns ai.obney.orc.ontology.ev6-explicit-budget-branch-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.ev6-budgeted-stage-wrapper-test :as fixture]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- event-index [events pred]
  (first (keep-indexed #(when (pred %2) %1) events)))

(defn- reservation-status [ctx tick-id]
  (let [blackboard (orc/get-tick-blackboard ctx tick-id)
        decision
        (orc/value-log-resolve-values
         (:event-store ctx) (:tenant-id ctx) tick-id blackboard
         [:budget-reserved :budget-exhausted])]
    (cond
      (true? (:budget-reserved decision)) :accepted
      (true? (:budget-exhausted decision)) :exhausted
      :else :rejected)))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-unsupported-wrapper! [ctx]
  (let [target-id
        (orc/build-workflow!
         ctx
         (orc/workflow "ontology-evolution/rejected-stage@v1"
           (orc/blackboard {:stage-effect-count :int})
           (orc/code "observable-rejected-stage-effect"
             :fn "ai.obney.orc.ontology.ev6-budgeted-stage-wrapper-test/record-stage-effect"
             :reads [] :writes [:stage-effect-count])))
        _ (publish! ctx target-id "EV-6 rejected reusable stage")
        wrapper-id
        (orc/build-workflow!
         ctx
         (ontology/evolution-budgeted-stage-workflow
          {:name "ontology-evolution/rejected-stage-wrapper@v1"
           :target-sheet-id target-id
           :dimension :tokens
           :amount 1
           :blackboard-schema {:stage-effect-count :int}
           :reads []
           :writes [:stage-effect-count]
           :timeout-ms 5000}))
        _ (publish! ctx wrapper-id "EV-6 rejected budget wrapper")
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
             :stage-effect-count :int})
           (orc/delegate "rejected-stage-wrapper"
             :target-sheet-id wrapper-id
             :reads [:evolution-run-id]
             :writes [:stage-effect-count]
             :timeout-ms 5000)))
        _ (publish! ctx parent-id "EV-6 rejected canonical parent")]
    wrapper-id))

(deftest exhausted-reservation-takes-an-explicit-deterministic-wrapper-branch
  (testing "reservation status, not a thrown code-node exception, controls the tree"
    (h/with-async-test-context [ctx]
      (reset! fixture/stage-effects 0)
      (let [{:keys [wrapper-id]} (#'fixture/publish-fixture! ctx)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 explicit branch " (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx (#'fixture/request ontology-id run-id))
            nodes (orc/get-nodes-for-sheet ctx wrapper-id)
            node-by-name (into {} (map (juxt :name identity) nodes))
            reserve-id (get-in node-by-name
                               ["reserve-parent-evolution-budget" :id])
            exhausted-id (get-in node-by-name ["reservation-exhausted" :id])
            fail-id (get-in node-by-name
                            ["fail-after-durable-budget-exhaustion" :id])
            events (vec (h/read-all-events ctx))
            reserve-completions
            (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                           (= reserve-id (:node-id %)))
                     events)
            exhausted-completions
            (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                           (= exhausted-id (:node-id %)))
                     events)
            fail-completions
            (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                           (= fail-id (:node-id %)))
                     events)
            exhaustion-index
            (event-index events #(and (= :ontology/evolution-budget-exhausted
                                         (:event/type %))
                                      (= run-id (:run-id %))))
            root-failure-index
            (event-index events #(and (= :sheet/tree-tick-completed
                                         (:event/type %))
                                      (= (:trace-id result) (:tick-id %))
                                      (= :failure (:root-status %))))]
        (is (= :fallback
               (get-in node-by-name ["route-parent-budget-reservation" :type]))
            (pr-str (mapv #(select-keys % [:name :type]) nodes)))
        (is (= 2 (count reserve-completions)) (pr-str reserve-completions))
        (is (every? #(= :success (:status %)) reserve-completions)
            "both reservation decisions complete as deterministic data")
        (is (= [:accepted :exhausted]
               (mapv #(reservation-status ctx (:tick-id %))
                     reserve-completions))
            (pr-str reserve-completions))
        (is (= [:success] (mapv :status exhausted-completions))
            "the true exhaustion route is explicitly selected")
        (is (= [:failure] (mapv :status fail-completions))
            "a deterministic condition fails the wrapper after durable cause evidence")
        (is (= 1 @fixture/stage-effects))
        (is (= 1 (count (ontology/get-budget-reservations ctx run-id))))
        (is (and (integer? exhaustion-index)
                 (integer? root-failure-index)
                 (< exhaustion-index root-failure-index))
            {:exhaustion-index exhaustion-index
             :root-failure-index root-failure-index})))))

(deftest ordinary-reservation-rejection-does-not-take-the-exhaustion-branch
  (testing "unsupported spend fails closed without manufacturing a budget cause"
    (h/with-async-test-context [ctx]
      (reset! fixture/stage-effects 0)
      (let [wrapper-id (publish-unsupported-wrapper! ctx)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 rejected branch " (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx (#'fixture/request ontology-id run-id))
            nodes (orc/get-nodes-for-sheet ctx wrapper-id)
            node-by-name (into {} (map (juxt :name identity) nodes))
            reserve-id (get-in node-by-name
                               ["reserve-parent-evolution-budget" :id])
            exhausted-id (get-in node-by-name ["reservation-exhausted" :id])
            fail-id (get-in node-by-name
                            ["fail-after-durable-budget-exhaustion" :id])
            events (vec (h/read-all-events ctx))
            reserve-completion
            (first
             (filter #(and (= :sheet/node-execution-completed (:event/type %))
                           (= reserve-id (:node-id %)))
                     events))
            exhausted-completion
            (first
             (filter #(and (= :sheet/node-execution-completed (:event/type %))
                           (= exhausted-id (:node-id %)))
                     events))
            fail-completions
            (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                           (= fail-id (:node-id %)))
                     events)
            exhaustion-events
            (filterv #(and (= :ontology/evolution-budget-exhausted
                              (:event/type %))
                           (= run-id (:run-id %)))
                     events)]
        (is (= :failure (:status result)) (pr-str result))
        (is (= :success (:status reserve-completion))
            "the code node returns a deterministic decision")
        (is (= :rejected
               (reservation-status ctx (:tick-id reserve-completion))))
        (is (= :failure (:status exhausted-completion))
            "ordinary rejection cannot select the true-exhaustion route")
        (is (empty? fail-completions)
            "the exhaustion-only terminal leaf is unreachable")
        (is (empty? exhaustion-events))
        (is (zero? @fixture/stage-effects))
        (is (empty? (ontology/get-budget-reservations ctx run-id)))))))
