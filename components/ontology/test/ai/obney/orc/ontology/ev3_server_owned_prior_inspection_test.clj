(ns ai.obney.orc.ontology.ev3-server-owned-prior-inspection-test
  "EV-3D public registered-pipeline tracers for server-owned prior context."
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
  {:type :csv :path "fixtures/ev3d-server-owned-prior.csv"})

(def ^:private persisted-prior
  {:entity-types [{:type "Account"
                   :kind "entity"
                   :uri-keying-fields ["account id"]}]
   :scope-filter nil
   :edges []
   :embed-fields []
   :linking-keys []})

(def ^:private caller-prior
  {:entity-types [{:type "CallerFabrication"
                   :kind "entity"
                   :uri-keying-fields ["fabricated id"]}]
   :scope-filter nil
   :edges []
   :embed-fields []
   :linking-keys []})

(defonce ^:private observed-priors (atom []))
(defonce ^:private extract-calls (atom 0))

(defn prior-observing-model-node [{:keys [inputs]}]
  (let [prior (:prior-model-spec-revision inputs)]
    (swap! observed-priors conj prior)
    {:reasoning "Retain the exact persisted prior declaration."
     :model-spec persisted-prior
     :candidate-axioms {:axioms []}
     :carry-forward-decisions
     (if prior [{:entity-type "Account" :decision "keep"}] [])
     :keying-proposal-intents []}))

(defn successful-extract-node [_]
  (swap! extract-calls inc)
  {:concept-drafts [{:uri "urn:account:1" :label "Account 1"}]
   :relationship-drafts []
   :extraction-report {:concept-count 1}})

(defn- deterministic-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "prior-observing-model"
             :fn "ai.obney.orc.ontology.ev3-server-owned-prior-inspection-test/prior-observing-model-node"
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
             :fn "ai.obney.orc.ontology.ev3-server-owned-prior-inspection-test/successful-extract-node"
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

(deftest addressed-later-pass-uses-the-exact-projected-revision
  (testing "a conflicting caller prior cannot replace the EV-1 current revision"
    (h/with-async-test-context [ctx]
      (reset! observed-priors [])
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3D projected prior " (random-uuid))
                   :scope :custom}))
            revision-record
            (ce/record-model-spec-revision!
             ctx ontology-id source persisted-prior)
            current-revision
            (ontology/get-current-model-spec
             ctx ontology-id (:source-id revision-record))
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
                  :prior-model-spec-revision caller-prior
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
        (is (= :success (:status result)) (str result))
        (is (= [(:body current-revision)] @observed-priors))
        (is (= (:event-id current-revision)
               (:prior-model-spec-revision-id projected)))
        (is (= [{:entity-type "Account" :decision :keep}]
               (mapv #(select-keys % [:entity-type :decision])
                     (:carry-forward-decisions projected))))))))

(deftest addressed-first-pass-cannot-smuggle-caller-landed-state
  (testing "caller landed state cannot fabricate prior or pre-Extract keying evidence"
    (h/with-async-test-context [ctx]
      (reset! observed-priors [])
      (reset! extract-calls 0)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3D no caller landed " (random-uuid))
                   :scope :custom}))
            pass (start-source-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (deterministic-model-def))
            _ (dsl/build-workflow! ctx (successful-extract-def))
            caller-landed
            (assoc-in persisted-prior
                      [:entity-types 0 :uri-keying-fields]
                      ["caller-owned alternate id"])
            result
            (ce/delegate-model-extract!
             ctx {:ontology-id ontology-id
                  :evolution-run-id (:run-id pass)
                  :source-pass-id (:pass-id pass)
                  :source source
                  :landed-model-spec caller-landed
                  :goal "Accrete current evidence"
                  :profile {}
                  :vocabulary
                  {:canonical-entity-types
                   [{:type "Account" :uri-keying-fields ["account id"]}]}
                  :landed-types #{"Account"}
                  :pipeline-sheet-id pipeline-sheet-id})
            projected
            (first (ontology/get-source-passes ctx (:run-id pass)))]
        (is (= :success (:status result)) (str result))
        (is (= [nil] @observed-priors))
        (is (= 1 @extract-calls))
        (is (nil? (:prior-model-spec-revision-id projected)))
        (is (empty? (:carry-forward-decisions projected)))
        (is (empty? (:keying-proposals projected)))))))

(deftest addressed-pass-uses-one-projected-view-for-prior-and-landed-keying
  (testing "caller landed state cannot conflict with the pass-owned prior at pre-Extract keying"
    (h/with-async-test-context [ctx]
      (reset! observed-priors [])
      (reset! extract-calls 0)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3D consistent projected evidence "
                              (random-uuid))
                   :scope :custom}))
            revision-record
            (ce/record-model-spec-revision!
             ctx ontology-id source persisted-prior)
            current-revision
            (ontology/get-current-model-spec
             ctx ontology-id (:source-id revision-record))
            pass (start-source-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (deterministic-model-def))
            _ (dsl/build-workflow! ctx (successful-extract-def))
            caller-landed
            (assoc-in persisted-prior
                      [:entity-types 0 :uri-keying-fields]
                      ["caller-owned alternate id"])
            result
            (ce/delegate-model-extract!
             ctx {:ontology-id ontology-id
                  :evolution-run-id (:run-id pass)
                  :source-pass-id (:pass-id pass)
                  :source source
                  :prior-model-spec-revision caller-prior
                  :landed-model-spec caller-landed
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
        (is (= :success (:status result)) (str result))
        (is (= [(:body current-revision)] @observed-priors))
        (is (= 1 @extract-calls))
        (is (= (:event-id current-revision)
               (:prior-model-spec-revision-id projected)))
        (is (= [{:entity-type "Account" :decision :keep}]
               (mapv #(select-keys % [:entity-type :decision])
                     (:carry-forward-decisions projected))))))))
