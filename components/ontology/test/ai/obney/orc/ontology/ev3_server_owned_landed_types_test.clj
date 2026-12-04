(ns ai.obney.orc.ontology.ev3-server-owned-landed-types-test
  "Public EV-3E regression coverage for caller attempts to invent landed types."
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
  {:type :csv :path "fixtures/ev3-server-owned-landed-types-overstatement.csv"})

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

(defn rekeying-model-node [_]
  {:reasoning "Current evidence supports a new key for an unlanded Account type."
   :model-spec rekeyed-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "update"}]
   :keying-proposal-intents []})

(defn successful-extract-node [_]
  {:concept-drafts [{:uri "account/2" :label "Account 2"}]
   :relationship-drafts []
   :extraction-report {:concept-count 1}})

(defn- deterministic-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "rekeying-model"
             :fn "ai.obney.orc.ontology.ev3-server-owned-landed-types-test/rekeying-model-node"
             :reads [:goal :profile :vocabulary :graph-context
                     :subordination-evidence :keying-feedback
                     :prior-model-spec-revision]
             :writes [:reasoning :model-spec :candidate-axioms
                      :carry-forward-decisions :keying-proposal-intents]))))

(defn- successful-extract-def []
  (assoc (extract/extract-subbehavior-def {})
         :root-node
         (dsl/sequence "extract-root"
           (dsl/code "successful-extract"
             :fn "ai.obney.orc.ontology.ev3-server-owned-landed-types-test/successful-extract-node"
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

(deftest addressed-pass-cannot-invent-landed-types-on-an-empty-graph
  (testing "only the server graph projection can make a type landed"
    (h/with-async-test-context [ctx]
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 server-owned empty graph " (random-uuid))
                   :scope :custom}))
            revision (ce/record-model-spec-revision!
                      ctx ontology-id source prior-spec)
            pass (start-source-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (deterministic-model-def))
            _ (dsl/build-workflow! ctx (successful-extract-def))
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
                  ;; The attack: the caller claims Account has landed even though
                  ;; the authoritative Ontology graph is empty.
                  :landed-types #{"account"}
                  :pipeline-sheet-id pipeline-sheet-id})]
        (is (true? (:recorded? revision)) (str revision))
        (is (empty? (gcs/landed-entity-types ctx ontology-id)))
        (is (= :success (:status result)) (str result))
        (is (= [{:uri "account/2" :label "Account 2"}]
               (:concept-drafts result)))
        (is (empty? (:landed-keying-conflicts result)))))))
