(ns ai.obney.orc.ontology.ev3-source-pass-ownership-inspection-test
  "Independent EV-3 ownership regression: an addressed Source pass owns the
   Source whose evidence crosses the registered Model→Extract pipeline. A caller
   must not be able to combine that pass's prior revision and decision facts with
   a different Source descriptor."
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

(def ^:private pass-source
  {:type :csv :path "fixtures/ev3-owned-source.csv"})

(def ^:private caller-source
  {:type :csv :path "fixtures/ev3-caller-selected-other-source.csv"})

(def ^:private prior-spec
  {:entity-types [{:type "Account"
                   :kind "entity"
                   :uri-keying-fields ["account id"]}]
   :scope-filter nil
   :edges []
   :embed-fields []
   :linking-keys []})

(defn keeping-model-node [_]
  {:reasoning "Current evidence retains the prior Account declaration."
   :model-spec prior-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "keep"}]
   :keying-proposal-intents []})

(defonce ^:private extracted-sources (atom []))

(defn source-observing-extract-node [{:keys [inputs]}]
  (swap! extracted-sources conj (:source inputs))
  {:concept-drafts [{:uri "urn:account:1" :label "Account 1"}]
   :relationship-drafts []
   :extraction-report {:concept-count 1}})

(defn- deterministic-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "keeping-model"
             :fn "ai.obney.orc.ontology.ev3-source-pass-ownership-inspection-test/keeping-model-node"
             :reads [:goal :profile :vocabulary :graph-context
                     :subordination-evidence :keying-feedback
                     :prior-model-spec-revision]
             :writes [:reasoning :model-spec :candidate-axioms
                      :carry-forward-decisions :keying-proposal-intents]))))

(defn- source-observing-extract-def []
  (assoc (extract/extract-subbehavior-def {})
         :root-node
         (dsl/sequence "extract-root"
           (dsl/code "source-observing-extract"
             :fn "ai.obney.orc.ontology.ev3-source-pass-ownership-inspection-test/source-observing-extract-node"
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
                 :sources [pass-source]
                 :budget {:limits [{:dimension :model-calls
                                    :amount 8
                                    :enforcement :enforced}]}
                 :retrieval-profile
                 {:name "default"
                  :signals [{:signal :graph-bfs :requirement :mandatory}]}
                 :mandatory-stages #{:survey :model :extraction :reconcile}}))]
    (is (nil? (::anom/category result)) (str result))
    (first (ontology/get-source-passes ctx run-id))))

(deftest addressed-source-pass-owns-the-source-that-reaches-extract
  (testing "caller input cannot mix another Source with the pass-owned prior and facts"
    (h/with-async-test-context [ctx]
      (reset! extracted-sources [])
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 source ownership " (random-uuid))
                   :scope :custom}))
            revision-record
            (ce/record-model-spec-revision! ctx ontology-id pass-source prior-spec)
            pass (start-source-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (deterministic-model-def))
            _ (dsl/build-workflow! ctx (source-observing-extract-def))
            result
            (ce/delegate-model-extract!
             ctx {:ontology-id ontology-id
                  :source-pass-id (:pass-id pass)
                  :source caller-source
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
        (is (= [{:entity-type "Account" :decision :keep}]
               (mapv #(select-keys % [:entity-type :decision])
                     (:carry-forward-decisions projected)))
            "the decision fact really landed on the addressed pass")
        (is (= [pass-source] @extracted-sources)
            (str "Extract must receive the pass-owned Source, never the caller's "
                 "independent descriptor; actual: " @extracted-sources))))))
