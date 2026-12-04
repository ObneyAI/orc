(ns ai.obney.orc.ontology.ev3-carry-forward-runtime-contract-test
  "EV-3 propagated runtime contract — the offered prior and unchanged current
   evidence enter one Model turn; a deterministic reconciliation node validates
   the complete current Model-spec and sibling ledgers before Extract.

   Generated tests are contract: do not weaken them to make implementation pass.

   Allium obligations:
   - enum-comparable.CarryForwardDecision
   - value-equality.CarryForwardDisposition
   - entity-fields.CarryForwardDisposition
   - value-equality.KeyingProposalIntent
   - entity-fields.KeyingProposalIntent
   - value-equality.ModelSpecProposal
   - entity-fields.ModelSpecProposal
   - rule-success.CarryForwardPriorModelSpec
   - rule-failure.CarryForwardPriorModelSpec.1
   - rule-success.ReconcileCarryForwardModelSpec
   - rule-failure.ReconcileCarryForwardModelSpec.1
   - rule-failure.ReconcileCarryForwardModelSpec.2
   - rule-failure.ReconcileCarryForwardModelSpec.3
   - rule-failure.ReconcileCarryForwardModelSpec.4
   - rule-success.AbstainRatherThanMintOnUncertainty
   - rule-failure.AbstainRatherThanMintOnUncertainty.1
   - rule-failure.AbstainRatherThanMintOnUncertainty.2
   - rule-success.ApplyCertainCarryForwardDecision
   - rule-failure.ApplyCertainCarryForwardDecision.1
   - invariant.CarryForwardDoesNotBypassCurrentEvidence"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

(def ^:private prior-spec
  {:entity-types
   [{:type "Account" :kind "entity" :uri-keying-fields ["account id"]}
    {:type "Customer" :kind "entity" :uri-keying-fields ["customer id"]}
    {:type "Invoice" :kind "entity" :uri-keying-fields ["invoice id"]}
    {:type "LegacyCode" :kind "entity" :uri-keying-fields ["legacy code"]}]
   :scope-filter nil
   :edges []
   :embed-fields ["name"]
   :linking-keys []})

(def ^:private current-spec
  {:entity-types
   [{:type "Account" :kind "entity" :uri-keying-fields ["account id"]}
    {:type "Customer" :kind "entity" :uri-keying-fields ["customer id"]
     :description "Current evidence adds a customer description."}
    {:type "Invoice" :kind "entity" :uri-keying-fields ["invoice id"]}
    {:type "Shipment" :kind "entity" :uri-keying-fields ["shipment id"]}]
   :scope-filter nil
   :edges []
   :embed-fields ["name"]
   :linking-keys []})

(def ^:private decisions
  [{:entity-type "Account" :decision :keep}
   {:entity-type "Customer" :decision :update}
   {:entity-type "Invoice" :decision :uncertain}
   {:entity-type "LegacyCode" :decision :retire}])

(def ^:private proposal
  {:model-spec current-spec
   :carry-forward-decisions decisions
   :keying-proposal-intents []})

(defn- invoke-reconcile [inputs]
  (if-let [f (ns-resolve 'ai.obney.orc.ontology.core.central-evolver
                         'reconcile-carry-forward-model-spec-node)]
    (f {:inputs inputs})
    {:ev3/missing-reconciliation-node true}))

(defn- nodes-by-name [workflow]
  (let [found (atom {})]
    (letfn [(walk [value]
              (cond
                (map? value)
                (do
                  (when (:name value) (swap! found assoc (:name value) value))
                  (doseq [child (vals value)] (walk child)))

                (sequential? value)
                (doseq [child value] (walk child))))]
      (walk (:root-node workflow))
      @found)))

(defn- start-pass! [ctx ontology-id source]
  (let [run-id (random-uuid)
        started
        (cp/process-command
         (assoc ctx
                :ontology/public-api? true
                :command
                {:command/name :ontology/start-evolution-run
                 :command/id run-id
                 :command/timestamp (time/now)
                 :ontology-id ontology-id
                 :goal "Accrete current evidence"
                 :sources [source]
                 :budget {:limits [{:dimension :model-calls
                                    :amount 8
                                    :enforcement :enforced}]}
                 :retrieval-profile
                 {:name "default"
                  :signals [{:signal :graph-bfs :requirement :mandatory}]}
                 :mandatory-stages #{:survey :model :extraction :reconcile}}))]
    (is (nil? (::anom/category started)) (str started))
    (first (ontology/get-source-passes ctx run-id))))

(defn- durable-fixture [ctx prior]
  (let [ontology-id (:ontology-id
                     (ontology/create-ontology!
                      ctx {:name (str "EV-3 runtime " (random-uuid))
                           :scope :custom}))
        source {:type :csv :path "fixtures/ev3-runtime.csv"}
        _ (ce/record-model-spec-revision! ctx ontology-id source prior)
        pass (start-pass! ctx ontology-id source)]
    {:ctx ctx :ontology-id ontology-id :source source :pass pass}))

(deftest one-model-turn-receives-prior-beside-unchanged-current-evidence
  (let [captured (atom nil)
        profile {:containers [{:name "accounts"}]}
        vocabulary {:entity-types ["Account"] :keying-schemes []}
        graph-context {:entity-types [] :predicates [] :sample-concepts []}
        selected [{:name "accounts" :reason "goal-relevant"}]
        reference-signal {"accounts" {:role :standalone}}
        evidence {:reference-signal reference-signal
                  :treatment-proposal {}}
        fake-delegate
        (fn [_ctx request]
          (reset! captured request)
          {:status :success
           :outputs (merge proposal
                           {:candidate-axioms {:axioms []}
                            :concept-drafts [{:uri "urn:account:1"
                                              :type "Account"
                                              :label "Account 1"}]
                            :relationship-drafts []
                            :extraction-report {}})})]
    (ce/delegate-model-extract!
     {}
     {:source {:type :csv :path "fixtures/ev3-source.csv"}
      :goal "Accrete current evidence"
      :profile profile
      :vocabulary vocabulary
      :graph-context graph-context
      :selected-containers selected
      :reference-signal reference-signal
      :prior-model-spec-revision prior-spec
      :landed-model-spec prior-spec
      :landed-types #{}
      :delegate-fn fake-delegate})
    (is (= prior-spec (get-in @captured [:inputs "prior-model-spec-revision"])))
    (is (= profile (get-in @captured [:inputs "profile"])))
    (is (= vocabulary (get-in @captured [:inputs "vocabulary"])))
    (is (= graph-context (get-in @captured [:inputs "graph-context"])))
    (is (= selected (get-in @captured [:inputs "selected-containers"])))
    (is (= evidence (get-in @captured [:inputs "subordination-evidence"]))
        "the prior is added beside current evidence; it does not replace or filter it")))

(deftest behavior-tree-reconciles-between-one-model-author-and-extract
  (let [workflow (ce/model-extract-pipeline-def {})
        by-name (nodes-by-name workflow)
        root-children (get-in workflow [:root-node :children])
        child-names (mapv :name root-children)
        model-node (get by-name "delegate-model")
        reconcile-node (get by-name "reconcile-carry-forward-model-spec")
        gate-node (get by-name "carry-forward-reconciliation-passed")
        extract-node (get by-name "delegate-extract")]
    (is (= ["delegate-model"
            "reconcile-carry-forward-model-spec"
            "carry-forward-reconciliation-passed"
            "canonicalize-model-spec-types"
            "delegate-extract"]
           child-names)
        "known deterministic control remains explicit in the ORC behavior tree")
    (is (some #{:prior-model-spec-revision} (:reads model-node)))
    (is (every? (set (:writes model-node))
                [:model-spec :carry-forward-decisions :keying-proposal-intents]))
    (is (= :leaf (:node-type reconcile-node)))
    (is (= :code (:executor reconcile-node)))
    (is (= "ai.obney.orc.ontology.core.central-evolver/reconcile-carry-forward-model-spec-node"
           (:fn reconcile-node)))
    (is (= :condition (:node-type gate-node)))
    (is (= {:key :carry-forward-status
            :op :eq
            :value :validated
            :on-fail :failure}
           (:check gate-node))
        "invalid or unresolved proposals stop the sequence before Extract")
    (is (some #{:model-spec} (:reads extract-node)))
    (is (not-any? #{:prior-model-spec-revision
                    :carry-forward-decisions
                    :keying-proposal-intents}
                  (:reads extract-node))
        "Extract sees only the reconciled complete current Model-spec")))

(deftest deterministic-reconciliation-accepts-exhaustive-consistent-decisions
  (let [result (invoke-reconcile
                {:prior-model-spec-revision prior-spec
                 :model-spec current-spec
                 :carry-forward-decisions decisions
                 :keying-proposal-intents []})]
    (is (= current-spec (:model-spec result)))
    (is (= decisions (:carry-forward-decisions result)))
    (is (= [] (:keying-proposal-intents result)))
    (is (= :validated (:carry-forward-status result)))
    (is (some #(= {:entity-type "Invoice" :decision :uncertain} %)
              (:carry-forward-decisions result))
        "uncertainty retains the exact prior declaration while current evidence may add Shipment")))

(deftest deterministic-reconciliation-fails-closed-on-invalid-ledgers
  (let [omitted (invoke-reconcile
                 (assoc proposal :prior-model-spec-revision prior-spec
                        :carry-forward-decisions (pop decisions)))
        duplicate (invoke-reconcile
                   (assoc proposal :prior-model-spec-revision prior-spec
                          :carry-forward-decisions (conj decisions (first decisions))))
        invented (invoke-reconcile
                  (assoc proposal :prior-model-spec-revision prior-spec
                         :carry-forward-decisions
                         (conj (vec (rest decisions))
                               {:entity-type "Shipment" :decision :keep})))
        uncertain-replaced (invoke-reconcile
                            (assoc-in
                             (assoc proposal :prior-model-spec-revision prior-spec)
                             [:model-spec :entity-types 2 :uri-keying-fields]
                             ["alternate invoice id"]))
        keep-removed (invoke-reconcile
                      (assoc-in
                       (assoc proposal :prior-model-spec-revision prior-spec)
                       [:model-spec :entity-types]
                       (vec (remove #(= "Account" (:type %))
                                    (:entity-types current-spec)))))]
    (doseq [[label result] [[:omitted omitted]
                            [:duplicate duplicate]
                            [:invented invented]
                            [:uncertain-replaced uncertain-replaced]
                            [:keep-removed keep-removed]]]
      (is (= :failure (:status result)) (str label " must fail closed"))
      (is (= :carry-forward-reconciliation
             (get-in result [:error :stage]))
          (str label " must retain an attributable deterministic failure")))))

(deftest first-pass-remains-prior-free-and-cannot-fabricate-decisions
  (let [captured (atom nil)
        fake-delegate
        (fn [_ctx request]
          (reset! captured request)
          {:status :success
           :outputs {:model-spec current-spec
                     :carry-forward-decisions []
                     :keying-proposal-intents []
                     :candidate-axioms {:axioms []}
                     :concept-drafts [{:uri "urn:shipment:1"
                                       :type "Shipment"
                                       :label "Shipment 1"}]
                     :relationship-drafts []
                     :extraction-report {}}})
        result (ce/delegate-model-extract!
                {}
                {:source {:type :csv :path "fixtures/first-source.csv"}
                 :goal "Model the current source"
                 :profile {}
                 :delegate-fn fake-delegate})]
    (is (nil? (get-in @captured [:inputs "prior-model-spec-revision"])))
    (is (= :success (:status result)))
    (is (= [] (:carry-forward-decisions result)))
    (is (= [] (:keying-proposal-intents result)))))

(deftest runtime-records-decisions-and-routes-proposals-without-authorizing-rekey
  (let [one-prior {:entity-types
                   [{:type "Account" :kind "entity"
                     :uri-keying-fields ["account id"]}]}
        current {:entity-types
                 [{:type "Account" :kind "entity"
                   :uri-keying-fields ["alternate account id"]}]}
        disposition [{:entity-type "Account" :decision :update}]
        intent {:entity-type "Account"
                :proposed-keying-fields ["alternate account id"]
                :justification "The current source explicitly identifies this account differently."}
        vocabulary {:canonical-entity-types
                    [{:type "Account" :uri-keying-fields ["account id"]}]}
        fake-delegate
        (fn [_ctx _request]
          {:status :success
           :outputs {:model-spec current
                     :carry-forward-decisions disposition
                     :keying-proposal-intents [intent]
                     :candidate-axioms {:axioms []}
                     :concept-drafts [{:uri "urn:account:1"
                                       :type "Account"
                                       :label "Account 1"}]
                     :relationship-drafts []
                     :extraction-report {}}})]
    (testing "a justified unlanded mismatch becomes an EV-2 fact but remains unresolved"
      (h/with-test-context [ctx]
        (let [{:keys [ontology-id source pass]} (durable-fixture ctx one-prior)
              result (ce/delegate-model-extract!
                      ctx {:ontology-id ontology-id
                           :source-pass-id (:pass-id pass)
                           :source source
                           :goal "Accrete current evidence"
                           :profile {}
                           :vocabulary vocabulary
                           :landed-types #{}
                           :delegate-fn fake-delegate})
              projected (first (ontology/get-source-passes ctx (:run-id pass)))]
          (is (= :failed-at-keying-gate (:status result)))
          (is (= disposition
                 (mapv #(select-keys % [:entity-type :decision])
                       (:carry-forward-decisions projected))))
          (is (= #{"alternate account id"}
                 (get-in projected [:keying-proposals 0 :proposed-keying :keying-fields])))
          (is (true? (get-in projected [:keying-proposals 0 :surfaced]))
              "the proposal is transparent evidence, never authorization"))))
    (testing "a landed re-key is refused before proposal routing"
      (h/with-test-context [ctx]
        (let [{:keys [ontology-id source pass]} (durable-fixture ctx one-prior)
              concept-result
              (ontology/create-concept!
               ctx ontology-id
               {:uri "account/landed"
                :label "Landed account"
                :description "A real projected Account establishes landed identity."
                :scope :custom
                :kind "entity"
                :type "Account"
                :provenance {:kind :human-authored}})
              result (ce/delegate-model-extract!
                      ctx {:ontology-id ontology-id
                           :source-pass-id (:pass-id pass)
                           :source source
                           :goal "Accrete current evidence"
                           :profile {}
                           :vocabulary vocabulary
                           :landed-types #{"Account"}
                           :delegate-fn fake-delegate})
              projected (first (ontology/get-source-passes ctx (:run-id pass)))]
          (is (nil? (::anom/category concept-result)) (str concept-result))
          (is (= :failed-at-landed-keying (:status result)))
          (is (empty? (:keying-proposals projected))
              "a proposal cannot authorize changing already-landed identity"))))))
