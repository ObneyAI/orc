(ns ai.obney.orc.ontology.ev6-budgeted-stage-wrapper-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def stage-effects (atom 0))

(defn record-stage-effect [_]
  {:stage-effect-count (swap! stage-effects inc)})

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- public-var [symbol]
  (ns-resolve 'ai.obney.orc.ontology.interface symbol))

(defn- wrapper-definition [target-id]
  (if-let [builder (public-var 'evolution-budgeted-stage-workflow)]
    (builder {:name "ontology-evolution/stage-wrapper@v1"
              :target-sheet-id target-id
              :dimension :model-calls
              :amount 1
              :blackboard-schema {:stage-effect-count :int}
              :reads []
              :writes [:stage-effect-count]
              :timeout-ms 5000})
    ;; RED witness only: before the Evolution-owned wrapper exists, both
    ;; delegates perform work and no durable parent reservation can precede it.
    (orc/workflow "ontology-evolution/stage-wrapper@v1"
      (orc/blackboard {:evolution-run-id :uuid
                       :stage-effect-count :int})
      (orc/delegate "unreserved-stage"
        :target-sheet-id target-id
        :reads [] :writes [:stage-effect-count]
        :timeout-ms 5000))))

(defn- publish-fixture! [ctx]
  (let [target-id
        (orc/build-workflow!
         ctx
         (orc/workflow "ontology-evolution/reusable-stage@v1"
           (orc/blackboard {:stage-effect-count :int})
           (orc/code "observable-stage-effect"
             :fn "ai.obney.orc.ontology.ev6-budgeted-stage-wrapper-test/record-stage-effect"
             :reads [] :writes [:stage-effect-count])))
        _ (publish! ctx target-id "EV-6 reusable stage")
        wrapper-id (orc/build-workflow! ctx (wrapper-definition target-id))
        _ (publish! ctx wrapper-id "EV-6 budgeted stage wrapper")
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
           (orc/sequence "two-budgeted-stage-attempts"
             (orc/delegate "first-stage-wrapper"
               :target-sheet-id wrapper-id
               :reads [:evolution-run-id]
               :writes [:stage-effect-count]
               :timeout-ms 5000)
             (orc/delegate "second-stage-wrapper"
               :target-sheet-id wrapper-id
               :reads [:evolution-run-id]
               :writes [:stage-effect-count]
               :timeout-ms 5000))))
        _ (publish! ctx parent-id "EV-6 canonical wrapper fixture")]
    {:target-id target-id :wrapper-id wrapper-id :parent-id parent-id}))

(defn- request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Reserve before each budgeted stage"
   :sources [{:type :csv :path "fixtures/ev6-wrapper.csv"}]
   :budget {:limits [{:dimension :model-calls
                      :amount 1
                      :enforcement :enforced}]}
   :retrieval-profile
   {:name "default"
    :signals [{:signal :graph-bfs :requirement :mandatory}]}
   :mandatory-stages
   #{:survey :requirements :vocabulary :model :extraction :reconcile
     :axiom-tbox :validation :cq-evaluation :fragmentation-check :export}})

(defn- event-index [events pred]
  (first (keep-indexed #(when (pred %2) %1) events)))

(deftest wrapper-reserves-before-work-and-rejection-prevents-next-stage
  (testing "one child reservation covers one stage; exhaustion starts no second stage"
    (h/with-async-test-context [ctx]
      (reset! stage-effects 0)
      (let [{:keys [target-id]} (publish-fixture! ctx)
            ontology-id (:ontology-id
                         (ontology/create-ontology!
                          ctx {:name (str "EV-6 wrapper " (random-uuid))
                               :scope :custom}))
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (request ontology-id run-id))
            reservations (ontology/get-budget-reservations ctx run-id)
            reservation (first reservations)
            events (vec (h/read-all-events ctx))
            target-node-ids (set (map :id (orc/get-nodes-for-sheet ctx target-id)))
            reservation-index
            (event-index events #(and (= :ontology/evolution-budget-reserved
                                         (:event/type %))
                                      (= run-id (:run-id %))))
            work-index
            (event-index events #(and (= :sheet/node-execution-completed
                                         (:event/type %))
                                      (contains? target-node-ids (:node-id %))))
            retry-command-id
            (some (fn [[tag id]]
                    (when (= :evolution-budget-reservation tag) id))
                  (:event/tags
                   (first (filter #(= :ontology/evolution-budget-reserved
                                      (:event/type %))
                                  events))))
            retry-result
            (when (and retry-command-id reservation)
              (ontology/reserve-evolution-budget!
               ctx {:command/id retry-command-id
                    :run-id run-id
                    :dimension (:dimension reservation)
                    :amount (:amount reservation)
                    :execution-trace-id (:execution-trace-id reservation)}))]
        (is (some? (public-var 'evolution-budgeted-stage-workflow))
            "Evolution owns the reusable versioned wrapper shape")
        (is (= :failure (:status result))
            (str "the second wrapper fails closed at exhausted reservation: " result))
        (is (= 1 @stage-effects)
            "the rejected second reservation starts no reusable stage work")
        (is (= 1 (count reservations)) (pr-str reservations))
        (is (and (integer? reservation-index)
                 (integer? work-index)
                 (< reservation-index work-index))
            (str "reservation must be durable before work: "
                 {:reservation-index reservation-index :work-index work-index}))
        (is (empty? (:events retry-result))
            "retrying the same child reservation command does not double-charge")))))
