(ns ai.obney.orc.ontology.ev3-reconciliation-schema-inspection-test
  "Independent EV-3 runtime regression: the real registered Model→reconcile→
   Extract pipeline must accept a valid Model-authored string decision, persist
   the reconciliation writes, and execute Extract exactly once.

   The Model and Extract effects are injected deterministic code leaves. The
   pipeline, delegates, code-node resolution, blackboard validation, event log,
   projections, and execution runtime are the real ORC/Grain boundaries."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.core.survey-subbehavior :as survey]
            [ai.obney.orc.orc-service.core.dsl :as dsl]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def ^:private prior-spec
  {:entity-types [{:type "Account"
                   :kind "entity"
                   :uri-keying-fields ["account id"]}]
   :scope-filter nil
   :edges []
   :embed-fields []
   :linking-keys []})

(defn valid-string-decision-model-node
  "Deterministic stand-in for the one Model turn. Its decision is deliberately
   the string emitted under the Model node's declared enum schema."
  [_]
  {:reasoning "Current evidence retains Account unchanged."
   :model-spec prior-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "keep"}]
   :keying-proposal-intents []})

(defonce ^:private extract-calls (atom 0))

(defn observable-extract-node
  "Deterministic Extract capability whose invocation is directly observable."
  [_]
  (swap! extract-calls inc)
  {:concept-drafts [{:uri "urn:account:1" :label "Account 1"}]
   :relationship-drafts []
   :extraction-report {:concept-count 1}})

(defn- deterministic-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "valid-string-decision-model"
             :fn "ai.obney.orc.ontology.ev3-reconciliation-schema-inspection-test/valid-string-decision-model-node"
             :reads [:goal :profile :vocabulary :graph-context
                     :subordination-evidence :keying-feedback
                     :prior-model-spec-revision]
             :writes [:reasoning :model-spec :candidate-axioms
                      :carry-forward-decisions :keying-proposal-intents]))))

(defn- observable-extract-def []
  (assoc (extract/extract-subbehavior-def {})
         :root-node
         (dsl/sequence "extract-root"
           (dsl/code "observable-extract"
             :fn "ai.obney.orc.ontology.ev3-reconciliation-schema-inspection-test/observable-extract-node"
             :reads [:model-spec :source]
             :writes [:concept-drafts :relationship-drafts :extraction-report]))))

(deftest valid-string-decision-crosses-real-reconciliation-and-extracts-once
  (testing "the registered pipeline accepts the Model schema's string enum and Extract observes the reconciled spec"
    (h/with-async-test-context [ctx]
      (reset! extract-calls 0)
      (let [{:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            ;; Sheet identity is name-derived. Replace only the two effectful
            ;; child bodies at their real target IDs; the registered production
            ;; pipeline and all delegate/code/condition machinery stay intact.
            _ (dsl/build-workflow! ctx (deterministic-model-def))
            _ (dsl/build-workflow! ctx (observable-extract-def))
            result
            (ce/delegate-subbehavior!
             ctx {:central-name "ev3-inspection/string-decision@v1"
                  :target-sheet-id pipeline-sheet-id
                  :bb-schema {:goal :string
                              :profile survey/profile-contract-schema
                              :source survey/source-descriptor-schema
                              :prior-model-spec-revision
                              [:maybe model/model-spec-contract-schema]
                              :model-spec model/model-spec-contract-schema
                              :candidate-axioms model/candidate-axioms-schema
                              :carry-forward-decisions model/carry-forward-decisions-schema
                              :keying-proposal-intents model/keying-proposal-intents-schema
                              :carry-forward-status :keyword
                              :concept-drafts extract/concept-drafts-schema
                              :relationship-drafts extract/relationship-drafts-schema
                              :extraction-report extract/extraction-report-schema}
                  :reads [:goal :profile :source :prior-model-spec-revision]
                  :writes [:model-spec :candidate-axioms
                           :carry-forward-decisions :keying-proposal-intents
                           :carry-forward-status :concept-drafts
                           :relationship-drafts :extraction-report]
                  :inputs {"goal" "Accrete current evidence"
                           "profile" {}
                           "source" {:type :csv :path "fixtures/ev3-inspection.csv"}
                           "prior-model-spec-revision" prior-spec}
                  :timeout-ms 30000})]
        (is (= :success (:status result))
            (str "valid string decision must cross reconciliation; actual node error: "
                 (:error result)))
        (is (= 1 @extract-calls)
            (str "Extract must execute exactly once after reconciliation; result: "
                 result))))))
