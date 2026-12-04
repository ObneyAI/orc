(ns ai.obney.orc.ontology.ev6-parent-budget-reservation-contract-test
  "EV-6 propagated contract for the first durable parent-budget reservation
   seam. The canonical public run supplies the parent and a real delegated
   child trace; the Ontology command/event/projection boundary owns the
   reservation ledger.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligations exercised by this tracer:
   - entity-fields.BudgetReservation
   - rule-success.ReserveSharedEvolutionBudget
   - rule-failure.ReserveSharedEvolutionBudget.3
   - rule-entity-creation.ReserveSharedEvolutionBudget.1
   - invariant.ParentBudgetBoundsAllReservations"
  (:require [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [cognitect.anomalies :as anom]))

(def sources
  [{:type :csv :path "fixtures/ev6-reservation.csv"}])

(def budget
  {:limits [{:dimension :model-calls
             :amount 2
             :enforcement :enforced}]})

(def retrieval-profile
  {:name "default"
   :signals [{:signal :graph-bfs :requirement :mandatory}]})

(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(defn child-marker [_]
  {:child-marker true})

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx
   (h/make-publish-version-command sheet-id :description description)))

(defn- publish-canonical-with-child! [ctx]
  (let [child-id
        (orc/build-workflow!
         ctx
         (orc/workflow "ontology-evolution/budgeted-stage@v1"
           (orc/blackboard {:child-marker :boolean})
           (orc/code "child-marker"
             :fn "ai.obney.orc.ontology.ev6-parent-budget-reservation-contract-test/child-marker"
             :reads []
             :writes [:child-marker])))
        _ (publish! ctx child-id "EV-6 budgeted-stage child fixture")
        parent-id
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid
             :ontology-id :uuid
             :goal :string
             :sources [:vector [:map [:type :keyword] [:path :string]]]
             :budget [:map
                      [:limits [:vector
                                [:map
                                 [:dimension :keyword]
                                 [:amount :int]
                                 [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map
              [:name :string]
              [:signals [:vector
                         [:map
                          [:signal :keyword]
                          [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :child-marker :boolean})
           (orc/delegate "budgeted-stage"
             :target-sheet-id child-id
             :reads []
             :writes [:child-marker]
             :timeout-ms 5000)))
        _ (publish! ctx parent-id "EV-6 canonical reservation fixture")]
    parent-id))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-6 reservation fixture " (random-uuid))
         :scope :custom})))

(defn- run-request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Reserve one delegated stage from the parent Evolution budget"
   :sources sources
   :budget budget
   :retrieval-profile retrieval-profile
   :mandatory-stages mandatory-stages})

(defn- public-var [symbol]
  (ns-resolve 'ai.obney.orc.ontology.interface symbol))

(defn- reserve! [ctx params]
  (if-let [f (public-var 'reserve-evolution-budget!)]
    (f ctx params)
    {::anom/category ::anom/unavailable
     ::anom/message "Missing public reserve-evolution-budget! boundary"
     :events [:ev6/missing-public-boundary
              :ev6/missing-public-projection]}))

(defn- get-reservations [ctx run-id]
  (if-let [f (public-var 'get-budget-reservations)]
    (f ctx run-id)
    []))

(deftest delegated-child-reserves-once-from-the-parent-ledger
  (testing "a real child trace is charged once and an over-reservation cannot land"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run-result (ontology/run-evolution!
                        ctx (run-request ontology-id run-id))
            root-trace-id (:trace-id run-result)
            child-start
            (first
             (filter #(and (= :sheet/tree-tick-started (:event/type %))
                           (= root-trace-id (:parent-tick-id %)))
                     (h/read-all-events ctx)))
            child-trace-id (:tick-id child-start)
            reservation-command-id (random-uuid)
            reservation-params {:command/id reservation-command-id
                                :run-id run-id
                                :dimension :model-calls
                                :amount 1
                                :execution-trace-id child-trace-id}
            first-reservation (reserve! ctx reservation-params)
            retry-reservation (reserve! ctx reservation-params)
            over-reservation
            (reserve! ctx {:command/id (random-uuid)
                           :run-id run-id
                           :dimension :model-calls
                           :amount 2
                           :execution-trace-id child-trace-id})
            reservations (vec (get-reservations ctx run-id))
            reservation (first reservations)
            reservation-events (vec (:events first-reservation))
            reservation-event (first reservation-events)
            event-schema (get @schema-util/registry*
                              :ontology/evolution-budget-reserved)]
        (is (= :success (:status run-result))
            (str "the canonical parent and its child execute: " run-result))
        (is (uuid? child-trace-id)
            (str "the reservation is attributed to a real delegated trace: "
                 child-start))
        (is (some? (public-var 'reserve-evolution-budget!))
            "the cause-shaped public reservation command exists")
        (is (some? (public-var 'get-budget-reservations))
            "the durable parent ledger has a public projection read")
        (is (nil? (::anom/category first-reservation))
            (str "one unit within the parent limit is accepted: "
                 first-reservation))
        (is (= 1 (count reservation-events))
            "the first accepted command emits exactly one reservation fact")
        (is (= :ontology/evolution-budget-reserved
               (:event/type reservation-event)))
        (is (some? event-schema)
            "the durable reservation event has a registered schema")
        (is (and event-schema (m/validate event-schema reservation-event))
            (str "the emitted reservation event is schema-valid: "
                 reservation-event))
        (is (empty? (:events retry-reservation))
            "retrying the same command identity cannot double-charge the run")
        (is (and (some? (::anom/category over-reservation))
                 (not= ::anom/unavailable
                       (::anom/category over-reservation)))
            (str "a new command cannot reserve beyond the remaining amount: "
                 over-reservation))
        (is (= 1 (count reservations))
            "retry and rejected over-reservation leave exactly one ledger fact")
        (is (= {:run-id run-id
                :dimension :model-calls
                :amount 1
                :execution-trace-id child-trace-id}
               (select-keys reservation
                            [:run-id :dimension :amount :execution-trace-id])))
        (is (string? (:reserved-at reservation))
            "projection readback includes the reservation timestamp")
        (is (and (seq reservations)
                 (<= (reduce + 0 (map :amount reservations)) 2))
            "the projected aggregate never exceeds the accepted parent limit")))))
