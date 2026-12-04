(ns ai.obney.orc.ontology.ev6-duplicate-budget-dimension-contract-test
  "EV-6 propagated contract — one budget dimension has one authoritative
   limit. A repeated dimension is rejected at the canonical public boundary
   before either an Evolution run or its deterministic ORC root exists.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligations:
   - rule-success.RejectDuplicateEvolutionBudgetDimension
   - rule-failure.RejectDuplicateEvolutionBudgetDimension.1
   - invariant.AcceptedEvolutionBudgetDimensionsAreUnique"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cognitect.anomalies :as anom]))

(def sources
  [{:type :csv :path "fixtures/ev6-duplicate-budget-dimension.csv"}])

(def retrieval-profile
  {:name "default"
   :signals [{:signal :graph-bfs :requirement :mandatory}]})

(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(def duplicate-dimension-budget
  {:limits [{:dimension :model-calls
             :amount 2
             :enforcement :enforced}
            {:dimension :model-calls
             :amount 200
             :enforcement :observational}]})

(def unique-dimension-budget
  {:limits [{:dimension :model-calls
             :amount 2
             :enforcement :enforced}
            {:dimension :cq-interventions
             :amount 3
             :enforcement :enforced}
            {:dimension :tokens
             :amount 200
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
            :fn "ai.obney.orc.ontology.ev6-duplicate-budget-dimension-contract-test/terminal-marker"
            :reads []
            :writes [:terminal-marker]))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply!
     ctx
     (h/make-publish-version-command
      sheet-id :description "EV-6 duplicate-budget propagated fixture"))
    sheet-id))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-6 duplicate-budget fixture " (random-uuid))
         :scope :custom})))

(defn- request [ontology-id command-id budget]
  {:command/id command-id
   :ontology-id ontology-id
   :goal "Reject ambiguous parent Evolution budget limits"
   :sources sources
   :budget budget
   :retrieval-profile retrieval-profile
   :mandatory-stages mandatory-stages})

(deftest duplicate-budget-dimension-is-rejected-before-durable-start
  (testing "one dimension has one authoritative limit, independent of enforcement mode"
    (h/with-async-test-context [ctx]
      (let [canonical-sheet-id (publish-canonical! ctx)
            ontology-id (create-ontology! ctx)
            duplicate-run-id (random-uuid)
            duplicate-result
            (ontology/run-evolution!
             ctx (request ontology-id duplicate-run-id
                          duplicate-dimension-budget))
            duplicate-run (ontology/get-evolver-run ctx duplicate-run-id)
            duplicate-root-starts
            (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                           (= canonical-sheet-id (:sheet-id %))
                           (nil? (:parent-tick-id %)))
                     (h/read-all-events ctx))
            unique-run-id (random-uuid)
            unique-result
            (ontology/run-evolution!
             ctx (request ontology-id unique-run-id unique-dimension-budget))
            unique-run (ontology/get-evolver-run ctx unique-run-id)
            accepted-dimensions (mapv :dimension
                                      (get-in unique-run [:budget :limits]))]
        (is (= ::anom/incorrect (::anom/category duplicate-result))
            (str "a repeated dimension is an invalid Evolution request: "
                 duplicate-result))
        (is (re-find #"(?i)(duplicate.*budget.*dimension|budget.*dimension.*unique)"
                     (or (::anom/message duplicate-result) ""))
            (str "the public rejection identifies the duplicate-dimension cause: "
                 duplicate-result))
        (is (nil? duplicate-run)
            "duplicate dimensions are rejected before the Evolution run exists")
        (is (empty? duplicate-root-starts)
            "duplicate dimensions are rejected before the deterministic ORC root exists")
        (is (= :success (:status unique-result))
            (str "the same boundary accepts a budget with unique dimensions: "
                 unique-result))
        (is (= (count accepted-dimensions)
               (count (distinct accepted-dimensions)))
            (str "every accepted projected dimension is unique: " unique-run))))))
