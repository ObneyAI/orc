(ns ai.obney.orc.ontology.ev3-first-pass-prior-injection-inspection-test
  "Independent EV-3 ownership regression: an addressed first Source pass must
   receive no prior unless the pass producer's Ontology/Source projection owns a
   current persisted revision. A caller-authored body is never ownership."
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
  {:type :csv :path "fixtures/ev3-honest-first-pass.csv"})

(def ^:private fabricated-prior
  {:entity-types [{:type "Account"
                   :kind "entity"
                   :uri-keying-fields ["account id"]}]
   :scope-filter nil
   :edges []
   :embed-fields []
   :linking-keys []})

(defonce ^:private observed-priors (atom []))
(defonce ^:private extract-calls (atom 0))

(defn prior-observing-model-node [{:keys [inputs]}]
  (let [prior (:prior-model-spec-revision inputs)]
    (swap! observed-priors conj prior)
    {:reasoning "Model the complete current source evidence."
     :model-spec fabricated-prior
     :candidate-axioms {:axioms []}
     :carry-forward-decisions
     (if prior [{:entity-type "Account" :decision "keep"}] [])
     :keying-proposal-intents []}))

(defn observable-extract-node [_]
  (swap! extract-calls inc)
  {:concept-drafts [{:uri "urn:account:1" :label "Account 1"}]
   :relationship-drafts []
   :extraction-report {:concept-count 1}})

(defn- deterministic-model-def []
  (assoc (model/model-subbehavior-def {})
         :root-node
         (dsl/sequence "model-root"
           (dsl/code "prior-observing-model"
             :fn "ai.obney.orc.ontology.ev3-first-pass-prior-injection-inspection-test/prior-observing-model-node"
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
             :fn "ai.obney.orc.ontology.ev3-first-pass-prior-injection-inspection-test/observable-extract-node"
             :reads [:model-spec :source]
             :writes [:concept-drafts :relationship-drafts :extraction-report]))))

(defn- start-first-pass! [ctx ontology-id]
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

(deftest addressed-first-pass-ignores-a-caller-authored-prior-body
  (testing "only the pass-owned persisted current revision may enter Model"
    (h/with-async-test-context [ctx]
      (reset! observed-priors [])
      (reset! extract-calls 0)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 honest first pass " (random-uuid))
                   :scope :custom}))
            pass (start-first-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (deterministic-model-def))
            _ (dsl/build-workflow! ctx (observable-extract-def))
            result
            (ce/delegate-model-extract!
             ctx {:ontology-id ontology-id
                  :evolution-run-id (:run-id pass)
                  :source-pass-id (:pass-id pass)
                  :source source
                  :prior-model-spec-revision fabricated-prior
                  :goal "Accrete current evidence"
                  :profile {}
                  :vocabulary
                  {:canonical-entity-types
                   [{:type "Account" :uri-keying-fields ["account id"]}]}
                  :landed-types #{}
                  :pipeline-sheet-id pipeline-sheet-id})
            projected
            (first (ontology/get-source-passes ctx (:run-id pass)))]
        (is (= :success (:status result)) (str result))
        (is (= [nil] @observed-priors)
            (str "a first pass must receive absence, not caller-authored prior: "
                 @observed-priors))
        (is (= 1 @extract-calls))
        (is (nil? (:prior-model-spec-revision-id projected)))
        (is (empty? (:carry-forward-decisions projected)))
        (is (empty? (:keying-proposals projected)))))))
