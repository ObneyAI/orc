(ns ai.obney.orc.ontology.ev3-landed-minting-revision-inspection-test
  "Independent EV-3 falsification: landed keying is governed by the immutable
   Minting revision on real concepts, not a newer current Source revision."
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
  {:type :csv :path "fixtures/ev3-landed-minting-revision.csv"})

(def ^:private minting-spec
  {:entity-types [{:type "Account"
                   :kind "entity"
                   :uri-keying-fields ["account id"]}]
   :scope-filter nil
   :edges []
   :embed-fields []
   :linking-keys []})

(def ^:private newer-current-spec
  (assoc-in minting-spec [:entity-types 0 :uri-keying-fields] ["email"]))

(defonce ^:private extract-calls (atom 0))

(defn current-spec-model-node [_]
  {:reasoning "Retain the current revision, while respecting already-minted identity."
   :model-spec newer-current-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "keep"}]
   :keying-proposal-intents []})

(defn extract-observer-node [_]
  (swap! extract-calls inc)
  {:concept-drafts [{:uri "account/2" :label "Account 2"}]
   :relationship-drafts []
   :extraction-report {:concept-count 1}})

(defn- deterministic-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "current-spec-model"
             :fn "ai.obney.orc.ontology.ev3-landed-minting-revision-inspection-test/current-spec-model-node"
             :reads [:goal :profile :vocabulary :graph-context
                     :subordination-evidence :keying-feedback
                     :prior-model-spec-revision]
             :writes [:reasoning :model-spec :candidate-axioms
                      :carry-forward-decisions :keying-proposal-intents]))))

(defn- extract-observer-def []
  (assoc (extract/extract-subbehavior-def {})
         :root-node
         (dsl/sequence "extract-root"
           (dsl/code "extract-observer"
             :fn "ai.obney.orc.ontology.ev3-landed-minting-revision-inspection-test/extract-observer-node"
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

(deftest landed-concepts-use-their-minting-revision-not-a-newer-current-revision
  (testing "a newer Source revision cannot erase the keying that minted a landed concept"
    (h/with-async-test-context [ctx]
      (reset! extract-calls 0)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 immutable minting revision " (random-uuid))
                   :scope :custom}))
            minting-record
            (ce/record-model-spec-revision! ctx ontology-id source minting-spec)
            concept-result
            (ontology/create-concept!
             ctx ontology-id
             {:uri "account/1"
              :label "Account 1"
              :description "An account minted under the original identity key."
              :scope :custom
              :kind "entity"
              :type "Account"
              :minting-revision-id (:revision-id minting-record)
              :provenance {:kind :source-extracted
                           :source-reference (:source-id minting-record)}})
            newer-record
            (ce/record-model-spec-revision!
             ctx ontology-id source newer-current-spec)
            pass (start-source-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (deterministic-model-def))
            _ (dsl/build-workflow! ctx (extract-observer-def))
            result
            (ce/delegate-model-extract!
             ctx {:ontology-id ontology-id
                  :evolution-run-id (:run-id pass)
                  :source-pass-id (:pass-id pass)
                  :source source
                  :goal "Accrete current evidence"
                  :profile {}
                  :vocabulary
                  {:canonical-entity-types
                   [{:type "Account" :uri-keying-fields ["email"]}]}
                  :pipeline-sheet-id pipeline-sheet-id})
            landed-concept
            (first (ontology/get-concepts ctx ontology-id))]
        (is (true? (:recorded? minting-record)) (str minting-record))
        (is (nil? (::anom/category concept-result)) (str concept-result))
        (is (true? (:recorded? newer-record)) (str newer-record))
        (is (= (:revision-id minting-record) (:minting-revision-id landed-concept)))
        (is (= :failed-at-landed-keying (:status result)) (str result))
        (is (= [{:type "Account"
                 :landed-keying ["account id"]
                 :proposed-keying ["email"]}]
               (:landed-keying-conflicts result)))
        (is (zero? @extract-calls)
            "Extract must not run when the proposal re-keys a landed concept")))))
