(ns ai.obney.orc.ontology.ev6-shared-budget-contract-test
  "EV-6 propagated contract — the canonical Evolution boundary accepts the
   enforceable parent-budget dimensions needed by the CQ loop while preserving
   observational dimensions in the durable run configuration.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligations:
   - enum-comparable.BudgetDimension
   - enum-comparable.BudgetEnforcement
   - value-equality.BudgetLimit
   - entity-fields.BudgetLimit
   - value-equality.EvolutionBudget
   - entity-fields.EvolutionBudget
   - rule-success.RejectUnsupportedEvolutionBudget
   - rule-failure.RejectUnsupportedEvolutionBudget.1"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cognitect.anomalies :as anom]))

(def sources
  [{:type :csv :path "fixtures/ev6-budget.csv"}])

(def retrieval-profile
  {:name "default"
   :signals [{:signal :graph-bfs :requirement :mandatory}]})

(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(def supported-budget
  {:limits [{:dimension :model-calls
             :amount 2
             :enforcement :enforced}
            {:dimension :cq-interventions
             :amount 3
             :enforcement :enforced}
            {:dimension :tokens
             :amount 500
             :enforcement :observational}
            {:dimension :elapsed-milliseconds
             :amount 30000
             :enforcement :observational}]})

(defn terminal-marker [_]
  {:terminal-marker true})

(defn- publish-canonical! [ctx]
  (let [workflow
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
            :terminal-marker :boolean})
          (orc/code "terminal-marker"
            :fn "ai.obney.orc.ontology.ev6-shared-budget-contract-test/terminal-marker"
            :reads []
            :writes [:terminal-marker]))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply!
     ctx
     (h/make-publish-version-command
      sheet-id :description "EV-6 propagated budget fixture"))
    sheet-id))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-6 budget fixture " (random-uuid))
         :scope :custom})))

(defn- request [ontology-id command-id budget]
  {:command/id command-id
   :ontology-id ontology-id
   :goal "Exercise one shared Evolution budget"
   :sources sources
   :budget budget
   :retrieval-profile retrieval-profile
   :mandatory-stages mandatory-stages})

(deftest canonical-budget-admission-is-closed-and-cq-enforceable
  (testing "supported enforced dimensions and declared observational dimensions survive the public boundary"
    (h/with-async-test-context [ctx]
      (publish-canonical! ctx)
      (let [ontology-id (create-ontology! ctx)
            accepted-id (random-uuid)
            accepted (ontology/run-evolution!
                      ctx (request ontology-id accepted-id supported-budget))
            accepted-run (ontology/get-evolver-run ctx accepted-id)
            unsupported-id (random-uuid)
            unsupported
            (ontology/run-evolution!
             ctx
             (request ontology-id unsupported-id
                      {:limits [{:dimension :tokens
                                 :amount 10
                                 :enforcement :enforced}]}))]
        (is (= :success (:status accepted))
            (str "CQ interventions are an enforceable parent-budget dimension: "
                 accepted))
        (is (= supported-budget (:budget accepted-run))
            "the accepted value object is projected without dropping any limit fields")
        (is (= ::anom/unsupported (::anom/category unsupported))
            (str "an unenforceable dimension must fail closed: " unsupported))
        (is (nil? (ontology/get-evolver-run ctx unsupported-id))
            "rejection happens before an Evolution run or ORC execution starts")))))
