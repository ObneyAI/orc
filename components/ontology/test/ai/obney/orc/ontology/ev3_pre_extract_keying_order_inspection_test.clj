(ns ai.obney.orc.ontology.ev3-pre-extract-keying-order-inspection-test
  "Independent EV-3 regression: an explicit unlanded keying proposal remains
   unresolved and must stop the real published pipeline before Extract.

   Model and Extract are deterministic injected capabilities. Source-pass,
   prior-revision, carry-forward, and keying-proposal state use the real Grain
   commands and projections; the outer pipeline delegate is not faked."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.core.dsl :as dsl]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

(def ^:private source
  {:type :csv :path "fixtures/ev3-pre-extract-order.csv"})

(def ^:private prior-spec
  {:entity-types [{:type "Account"
                   :kind "entity"
                   :uri-keying-fields ["account id"]}]
   :scope-filter nil
   :edges []
   :embed-fields []
   :linking-keys []})

(def ^:private proposed-spec
  (assoc-in prior-spec [:entity-types 0 :uri-keying-fields]
            ["alternate account id"]))

(defn mismatching-model-node
  "Deterministic one-turn Model capability with an explicit matching EV-2 intent."
  [_]
  {:reasoning "Current evidence proposes a different Account identity field."
   :model-spec proposed-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "update"}]
   :keying-proposal-intents
   [{:entity-type "Account"
     :proposed-keying-fields ["alternate account id"]
     :justification "The current source explicitly identifies Account this way."}]})

(defonce ^:private extract-calls (atom 0))

(defn observable-extract-node
  "Deterministic Extract capability whose invocation is the forbidden side effect."
  [_]
  (swap! extract-calls inc)
  {:concept-drafts [{:uri "urn:account:1" :label "Account 1"}]
   :relationship-drafts []
   :extraction-report {:concept-count 1}})

(defn- deterministic-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "mismatching-model"
             :fn "ai.obney.orc.ontology.ev3-pre-extract-keying-order-inspection-test/mismatching-model-node"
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
             :fn "ai.obney.orc.ontology.ev3-pre-extract-keying-order-inspection-test/observable-extract-node"
             :reads [:model-spec :source]
             :writes [:concept-drafts :relationship-drafts :extraction-report]))))

(defn- start-source-pass! [ctx ontology-id]
  (let [run-id (random-uuid)
        result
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
    (is (nil? (::anom/category result)) (str result))
    (first (ontology/get-source-passes ctx run-id))))

(deftest unlanded-keying-proposal-stops-the-real-pipeline-before-extract
  (testing "the EV-2 fact surfaces while unresolved keying prevents Extract"
    (h/with-async-test-context [ctx]
      (reset! extract-calls 0)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 pre-Extract " (random-uuid))
                   :scope :custom}))
            revision-record
            (ce/record-model-spec-revision! ctx ontology-id source prior-spec)
            pass (start-source-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (deterministic-model-def))
            _ (dsl/build-workflow! ctx (observable-extract-def))
            result
            (ce/delegate-model-extract!
             ctx {:ontology-id ontology-id
                  :source-pass-id (:pass-id pass)
                  :source source
                  :goal "Accrete current evidence"
                  :profile {}
                  :vocabulary
                  {:canonical-entity-types
                   [{:type "Account"
                     :uri-keying-fields ["account id"]}]}
                  :landed-types #{}
                  :pipeline-sheet-id pipeline-sheet-id})
            projected
            (first (ontology/get-source-passes ctx (:run-id pass)))]
        (is (true? (:recorded? revision-record)) (str revision-record))
        (is (= :failed-at-keying-gate (:status result)) (str result))
        (is (= #{{:entity-type "Account"
                  :proposed-keying
                  {:entity-type "Account"
                   :keying-fields #{"alternate account id"}}
                  :justification
                  "The current source explicitly identifies Account this way."
                  :surfaced true}}
               (set (:keying-proposals projected)))
            (str projected))
        (is (= [{:entity-type "Account" :decision :update}]
               (mapv #(select-keys % [:entity-type :decision])
                     (:carry-forward-decisions projected)))
            (str projected))
        (is (zero? @extract-calls)
            (str "unresolved keying must gate before Extract; Extract calls: "
                 @extract-calls))))))
