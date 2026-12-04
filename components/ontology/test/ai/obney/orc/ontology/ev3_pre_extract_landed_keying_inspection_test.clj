(ns ai.obney.orc.ontology.ev3-pre-extract-landed-keying-inspection-test
  "EV-3B durable tracer: a matching intent cannot authorize re-keying a type
   whose prior identity has landed. The registered pipeline must refuse before
   Extract and must not record an EV-2 proposal."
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
  {:type :csv :path "fixtures/ev3-pre-extract-landed.csv"})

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

(defn rekeying-model-node [_]
  {:reasoning "Current evidence proposes a different Account identity field."
   :model-spec proposed-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "update"}]
   :keying-proposal-intents
   [{:entity-type "Account"
     :proposed-keying-fields ["alternate account id"]
     :justification "The current source explicitly identifies Account this way."}]})

(defn mismatching-intent-model-node [_]
  {:reasoning "Current evidence proposes a different Account identity field."
   :model-spec proposed-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "update"}]
   :keying-proposal-intents
   [{:entity-type "Account"
     :proposed-keying-fields ["unrelated account key"]
     :justification "This explicit intent does not match the actual disagreement."}]})

(defn malformed-intent-model-node [_]
  {:reasoning "Current evidence proposes a different Account identity field."
   :model-spec proposed-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "update"}]
   :keying-proposal-intents
   [{:entity-type "Account"
     :proposed-keying-fields ["alternate account id"]
     :justification ""}]})

(defonce ^:private extract-calls (atom 0))

(defn observable-extract-node [_]
  (swap! extract-calls inc)
  {:concept-drafts [{:uri "urn:account:1" :label "Account 1"}]
   :relationship-drafts []
   :extraction-report {:concept-count 1}})

(defn- deterministic-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "rekeying-model"
             :fn "ai.obney.orc.ontology.ev3-pre-extract-landed-keying-inspection-test/rekeying-model-node"
             :reads [:goal :profile :vocabulary :graph-context
                     :subordination-evidence :keying-feedback
                     :prior-model-spec-revision]
             :writes [:reasoning :model-spec :candidate-axioms
                      :carry-forward-decisions :keying-proposal-intents]))))

(defn- mismatching-intent-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "mismatching-intent-model"
             :fn "ai.obney.orc.ontology.ev3-pre-extract-landed-keying-inspection-test/mismatching-intent-model-node"
             :reads [:goal :profile :vocabulary :graph-context
                     :subordination-evidence :keying-feedback
                     :prior-model-spec-revision]
             :writes [:reasoning :model-spec :candidate-axioms
                      :carry-forward-decisions :keying-proposal-intents]))))

(defn- malformed-intent-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "malformed-intent-model"
             :fn "ai.obney.orc.ontology.ev3-pre-extract-landed-keying-inspection-test/malformed-intent-model-node"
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
             :fn "ai.obney.orc.ontology.ev3-pre-extract-landed-keying-inspection-test/observable-extract-node"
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

(deftest landed-rekey-stops-the-registered-pipeline-before-extract
  (testing "landed identity outranks a matching proposal intent"
    (h/with-async-test-context [ctx]
      (reset! extract-calls 0)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 landed pre-Extract " (random-uuid))
                   :scope :custom}))
            revision-record
            (ce/record-model-spec-revision! ctx ontology-id source prior-spec)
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
                   [{:type "Account" :uri-keying-fields ["account id"]}]}
                  :landed-types #{"Account"}
                  :pipeline-sheet-id pipeline-sheet-id})
            projected
            (first (ontology/get-source-passes ctx (:run-id pass)))]
        (is (true? (:recorded? revision-record)) (str revision-record))
        (is (nil? (::anom/category concept-result)) (str concept-result))
        (is (= :failed-at-landed-keying (:status result)) (str result))
        (is (empty? (:keying-proposals projected))
            "a matching intent is evidence, never landed-keying authorization")
        (is (= [{:entity-type "Account" :decision :update}]
               (mapv #(select-keys % [:entity-type :decision])
                     (:carry-forward-decisions projected)))
            (str projected))
        (is (zero? @extract-calls)
            (str "landed re-key must gate before Extract; Extract calls: "
                 @extract-calls))))))

(deftest mismatching-intent-cannot-fabricate-a-proposal-or-reach-extract
  (testing "a real unlanded disagreement records only an exactly matching intent"
    (h/with-async-test-context [ctx]
      (reset! extract-calls 0)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 mismatching intent " (random-uuid))
                   :scope :custom}))
            revision-record
            (ce/record-model-spec-revision! ctx ontology-id source prior-spec)
            pass (start-source-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (mismatching-intent-model-def))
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
                   [{:type "Account" :uri-keying-fields ["account id"]}]}
                  :landed-types #{}
                  :pipeline-sheet-id pipeline-sheet-id})
            projected
            (first (ontology/get-source-passes ctx (:run-id pass)))]
        (is (true? (:recorded? revision-record)) (str revision-record))
        (is (= :failed-at-keying-gate (:status result)) (str result))
        (is (= [{:type "Account"
                 :spec-keying ["alternate account id"]
                 :vocabulary-keying ["account id"]}]
               (:keying-disagreements result))
            "the test carries a real disagreement, so zero proposals is non-vacuous")
        (is (empty? (:keying-proposals projected))
            "an explicit but nonmatching intent cannot become an EV-2 fact")
        (is (= [{:entity-type "Account" :decision :update}]
               (mapv #(select-keys % [:entity-type :decision])
                     (:carry-forward-decisions projected)))
            "the authorized EV-3 decision fact remains independently recordable")
        (is (zero? @extract-calls)
            (str "unresolved keying must gate before Extract; Extract calls: "
                 @extract-calls))))))

(deftest malformed-intent-fails-before-any-domain-facts-or-extract
  (testing "a blank justification cannot partially record decisions or proposals"
    (h/with-async-test-context [ctx]
      (reset! extract-calls 0)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 malformed intent " (random-uuid))
                   :scope :custom}))
            revision-record
            (ce/record-model-spec-revision! ctx ontology-id source prior-spec)
            pass (start-source-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (malformed-intent-model-def))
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
                   [{:type "Account" :uri-keying-fields ["account id"]}]}
                  :landed-types #{}
                  :pipeline-sheet-id pipeline-sheet-id})
            projected
            (first (ontology/get-source-passes ctx (:run-id pass)))]
        (is (true? (:recorded? revision-record)) (str revision-record))
        (is (not= :success (:status result))
            "schema-invalid Model output cannot become an accepted pipeline result")
        (is (empty? (:carry-forward-decisions projected))
            "rejected reconciliation appends no EV-3 decision facts")
        (is (empty? (:keying-proposals projected))
            "blank justification appends no EV-2 proposal fact")
        (is (zero? @extract-calls)
            (str "malformed intent must fail before Extract; Extract calls: "
                 @extract-calls))))))
