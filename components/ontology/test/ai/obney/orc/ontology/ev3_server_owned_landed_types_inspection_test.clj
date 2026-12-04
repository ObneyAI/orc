(ns ai.obney.orc.ontology.ev3-server-owned-landed-types-inspection-test
  "Independent EV-3 ownership regression: an addressed Source pass must derive
   landed entity types from its server-owned Ontology graph.  A caller-supplied
   empty set must not disable the pre-Extract landed-keying refusal."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.graph-context-snapshot :as gcs]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.core.dsl :as dsl]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

(def ^:private source
  {:type :csv :path "fixtures/ev3-server-owned-landed-types.csv"})

(def ^:private prior-spec
  {:entity-types [{:type "Account"
                   :kind "entity"
                   :uri-keying-fields ["account id"]}]
   :scope-filter nil
   :edges []
   :embed-fields []
   :linking-keys []})

(def ^:private rekeyed-spec
  (assoc-in prior-spec [:entity-types 0 :uri-keying-fields] ["email"]))

(defonce ^:private extract-calls (atom 0))

(defn rekeying-model-node [_]
  {:reasoning "Current evidence proposes a different key, but the graph already contains Account."
   :model-spec rekeyed-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "update"}]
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
           (dsl/code "rekeying-model"
             :fn "ai.obney.orc.ontology.ev3-server-owned-landed-types-inspection-test/rekeying-model-node"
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
             :fn "ai.obney.orc.ontology.ev3-server-owned-landed-types-inspection-test/extract-observer-node"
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

(deftest addressed-pass-cannot-hide-server-landed-types-with-an-empty-caller-set
  (testing "the Ontology graph, not the request, determines whether a prior type has landed"
    (h/with-async-test-context [ctx]
      (reset! extract-calls 0)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 server-owned landed types " (random-uuid))
                   :scope :custom}))
            revision (ce/record-model-spec-revision!
                      ctx ontology-id source prior-spec)
            concept-result
            (ontology/create-concept!
             ctx ontology-id
             {:uri "account/1"
              :label "Account 1"
              :description "A landed account."
              :scope :custom
              :kind "entity"
              :type "Account"
              :provenance {:kind :human-authored}})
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
                  ;; The attack: an addressed pass must ignore this caller-owned
                  ;; empty set and read the real graph projection instead.
                  :landed-types #{}
                  :pipeline-sheet-id pipeline-sheet-id})
            projected
            (first (ontology/get-source-passes ctx (:run-id pass)))]
        (is (true? (:recorded? revision)) (str revision))
        (is (nil? (::anom/category concept-result)) (str concept-result))
        (is (= #{"account"} (gcs/landed-entity-types ctx ontology-id)))
        (is (= :failed-at-landed-keying (:status result)) (str result))
        (is (zero? @extract-calls) "Extract must be blocked before its first call")
        (is (empty? (:keying-proposals projected))
            "landed re-keying is refused, never routed as an EV-2 proposal")))))
