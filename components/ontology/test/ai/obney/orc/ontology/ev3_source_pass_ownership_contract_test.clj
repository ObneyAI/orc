(ns ai.obney.orc.ontology.ev3-source-pass-ownership-contract-test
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

(def ^:private owned-source
  {:type :csv :path "fixtures/ev3-owned-source.csv"})

(def ^:private prior-spec
  {:entity-types [{:type "Account"
                   :kind "entity"
                   :uri-keying-fields ["account id"]}]
   :scope-filter nil
   :edges []
   :embed-fields []
   :linking-keys []})

(defonce ^:private model-calls (atom 0))
(defonce ^:private extracted-sources (atom []))

(defn keeping-model-node [_]
  (swap! model-calls inc)
  {:reasoning "Current evidence retains the prior Account declaration."
   :model-spec prior-spec
   :candidate-axioms {:axioms []}
   :carry-forward-decisions [{:entity-type "Account" :decision "keep"}]
   :keying-proposal-intents []})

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
             :fn "ai.obney.orc.ontology.ev3-source-pass-ownership-contract-test/keeping-model-node"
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
             :fn "ai.obney.orc.ontology.ev3-source-pass-ownership-contract-test/source-observing-extract-node"
             :reads [:model-spec :source]
             :writes [:concept-drafts :relationship-drafts :extraction-report]))))

(defn- start-source-passes! [ctx ontology-id sources]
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
                 :sources sources
                 :budget {:limits [{:dimension :model-calls
                                    :amount 8
                                    :enforcement :enforced}]}
                 :retrieval-profile
                 {:name "default"
                  :signals [{:signal :graph-bfs :requirement :mandatory}]}
                 :mandatory-stages #{:survey :model :extraction :reconcile}}))]
    (is (nil? (::anom/category result)) (str result))
    (ontology/get-source-passes ctx run-id)))

(defn- start-source-pass! [ctx ontology-id]
  (first (start-source-passes! ctx ontology-id [owned-source])))

(deftest missing-source-pass-fails-before-model-extract-or-domain-facts
  (testing "an unknown pass cannot borrow caller evidence or mutate another pass"
    (h/with-async-test-context [ctx]
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 ownership missing pass " (random-uuid))
                   :scope :custom}))
            existing-pass (start-source-pass! ctx ontology-id)
            delegate-calls (atom 0)
            result
            (ce/delegate-model-extract!
             ctx {:ontology-id ontology-id
                  :source-pass-id (random-uuid)
                  :source owned-source
                  :goal "Accrete current evidence"
                  :profile {}
                  :vocabulary nil
                  :pipeline-sheet-id (random-uuid)
                  :delegate-fn
                  (fn [_ _]
                    (swap! delegate-calls inc)
                    {:status :failure :outputs {}})})
            projected
            (first (ontology/get-source-passes ctx (:run-id existing-pass)))]
        (is (= :failed-at-source-pass-ownership (:status result)) (str result))
        (is (= :source-pass-not-found (get-in result [:error :reason])) (str result))
        (is (zero? @delegate-calls) "Model/Extract must not be invoked")
        (is (nil? (:prior-model-spec-revision-id projected)))
        (is (empty? (:carry-forward-decisions projected)))
        (is (empty? (:keying-proposals projected)))))))

(deftest source-pass-rejects-a-different-ontology-or-run-context
  (testing "the addressed pass cannot be rebound into caller-selected ownership"
    (h/with-async-test-context [ctx]
      (let [owner-ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 pass owner " (random-uuid)) :scope :custom}))
            other-ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 other owner " (random-uuid)) :scope :custom}))
            pass (start-source-pass! ctx owner-ontology-id)
            delegate-calls (atom 0)
            call! (fn [ownership]
                    (ce/delegate-model-extract!
                     ctx (merge
                          {:source-pass-id (:pass-id pass)
                           :source owned-source
                           :goal "Accrete current evidence"
                           :profile {}
                           :vocabulary nil
                           :pipeline-sheet-id (random-uuid)
                           :delegate-fn
                           (fn [_ _]
                             (swap! delegate-calls inc)
                             {:status :failure :outputs {}})}
                          ownership)))
            wrong-ontology (call! {:ontology-id other-ontology-id})
            wrong-run (call! {:ontology-id owner-ontology-id
                              :evolution-run-id (random-uuid)})
            projected
            (first (ontology/get-source-passes ctx (:run-id pass)))]
        (doseq [result [wrong-ontology wrong-run]]
          (is (= :failed-at-source-pass-ownership (:status result)) (str result))
          (is (= :source-pass-context-mismatch (get-in result [:error :reason]))
              (str result)))
        (is (zero? @delegate-calls) "Model/Extract must not be invoked")
        (is (nil? (:prior-model-spec-revision-id projected)))
        (is (empty? (:carry-forward-decisions projected)))
        (is (empty? (:keying-proposals projected)))))))

(deftest matching-source-pass-keeps-the-pre-extract-carry-forward-contract
  (testing "the pass-owned Source and prior reach one Model→Extract run"
    (h/with-async-test-context [ctx]
      (reset! model-calls 0)
      (reset! extracted-sources [])
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 matching owner " (random-uuid)) :scope :custom}))
            revision (ce/record-model-spec-revision! ctx ontology-id owned-source prior-spec)
            pass (start-source-pass! ctx ontology-id)
            {:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            _ (dsl/build-workflow! ctx (deterministic-model-def))
            _ (dsl/build-workflow! ctx (source-observing-extract-def))
            result
            (ce/delegate-model-extract!
             ctx {:ontology-id ontology-id
                  :evolution-run-id (:run-id pass)
                  :source-pass-id (:pass-id pass)
                  ;; Deliberately reverse insertion order. Ownership is the pass
                  ;; identity, never descriptor serialization or source search.
                  :source (array-map :path (:path owned-source) :type (:type owned-source))
                  :goal "Accrete current evidence"
                  :profile {}
                  :vocabulary
                  {:canonical-entity-types
                   [{:type "Account" :uri-keying-fields ["account id"]}]}
                  :landed-types #{}
                  :pipeline-sheet-id pipeline-sheet-id})
            projected
            (first (ontology/get-source-passes ctx (:run-id pass)))]
        (is (true? (:recorded? revision)) (str revision))
        (is (= :success (:status result)) (str result))
        (is (= 1 @model-calls))
        (is (= [owned-source] @extracted-sources))
        (is (= [{:entity-type "Account" :decision :keep}]
               (mapv #(select-keys % [:entity-type :decision])
                     (:carry-forward-decisions projected))))
        (is (empty? (:keying-proposals projected)))))))

(deftest equivalent-source-descriptors-are-rejected-before-pass-ownership
  (testing "duplicate descriptors cannot create ambiguous Source-pass ownership"
    (h/with-async-test-context [ctx]
      (reset! model-calls 0)
      (reset! extracted-sources [])
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-3 duplicate descriptors " (random-uuid))
                   :scope :custom}))
            sheet-id
            (dsl/build-workflow!
             ctx
             (dsl/workflow
              ontology/canonical-evolution-workflow-name
              (dsl/blackboard {})
              (dsl/code "duplicate-source-admission-must-not-run"
                :fn "ai.obney.orc.ontology.ev3-source-pass-ownership-contract-test/keeping-model-node"
                :reads []
                :writes [])))
            _ (h/run-and-apply!
               ctx
               (h/make-publish-version-command
                sheet-id :description "EV-3 duplicate Source admission fixture"))
            command-id (random-uuid)
            before-events (vec (h/read-all-events ctx))
            result
            (ontology/run-evolution!
             ctx {:command/id command-id
                  :ontology-id ontology-id
                  :goal "Accrete current evidence"
                  :sources
                  [owned-source
                   (array-map :path (:path owned-source) :type (:type owned-source))]
                  :budget {:limits [{:dimension :model-calls
                                     :amount 8
                                     :enforcement :enforced}]}
                  :retrieval-profile
                  {:name "default"
                   :signals [{:signal :graph-bfs :requirement :mandatory}]}
                  :mandatory-stages #{:survey :model :extraction :reconcile}})
            after-events (vec (h/read-all-events ctx))
            new-events (subvec after-events (count before-events))
            owned-event-types
            (mapv :event/type
                  (filter #(or (= command-id (:run-id %))
                               (= command-id (:evolution-run-id %)))
                          new-events))]
        (is (= ::anom/incorrect (::anom/category result)) (str result))
        (is (nil? (:run-id result)) (str result))
        (is (nil? (ontology/get-evolver-run ctx command-id)))
        (is (= [] (ontology/get-source-passes ctx command-id)))
        (is (empty? owned-event-types) (str owned-event-types))
        (is (zero? @model-calls) "ORC work must not start")
        (is (empty? @extracted-sources) "Extract must not observe a Source")))))
