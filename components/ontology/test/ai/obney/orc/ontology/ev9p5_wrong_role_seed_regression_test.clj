(ns ai.obney.orc.ontology.ev9p5-wrong-role-seed-regression-test
  "EV-9P5 RED for an exact seed write produced by the wrong sibling role.

   Generated tests are contract: do not weaken them to make implementation
   pass. An Extract revision seed must originate from the accepted Model role,
   not merely from any started sibling beneath the same run root."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp
             :refer [defcommand]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.schema-util.interface :as schema-util
             :refer [defschemas]]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m])
  (:import (java.util UUID)))

(defschemas wrong-role-seed-test-commands
  {:ev9p5-test/seed-wrong-role-evidence
   [:map [:events [:vector :any]]]})

(defcommand :ev9p5-test seed-wrong-role-evidence
  {:authorized? (fn [{:keys [tenant-id]}] (uuid? tenant-id))}
  "Test-only Grain ingress for one schema-valid wrong-role seed trace."
  [{{:keys [events]} :command}]
  {:command-result/events events})

(def ^:private protected-ns
  'ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test)

(def ^:private coordinate-types
  #{:ontology/evolution-source-pass-created
    :ontology/container-selection-recorded
    :ontology/container-extraction-attempt-recorded
    :ontology/evolution-stage-completed
    :ontology/evolution-stage-failed
    :ontology/optional-stage-degraded
    :ontology/source-refused
    :ontology/source-pass-systemic-malformation-failed
    :ontology/execution-failure-recorded
    :ontology/concept-draft-recorded
    :ontology/draft-quarantined
    :ontology/accepted-draft-contribution-recorded
    :ontology/attributed-relationship-draft-recorded
    :ontology/attributed-model-output-recorded
    :ontology/candidate-axiom-input-recorded
    :ontology/producer-input-intake-failure-recorded
    :ontology/producer-input-intake-recovery-recorded
    :ontology/evolution-run-terminal})

(def ^:private topology-types
  #{:sheet/tree-tick-started
    :sheet/execution-value-written
    :sheet/tree-tick-completed})

(def ^:private initial-snapshot-types
  (into coordinate-types topology-types))

(def ^:private result-types
  #{:ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded})

(defn- namespace-fn [namespace name]
  (or (some-> (ns-resolve namespace name) var-get)
      (throw (ex-info "Missing EV-9P5 test helper"
                      {:namespace namespace :name name}))))

(defn- call-protected [name & args]
  (apply (namespace-fn protected-ns name) args))

(defn- stable-uuid [value]
  (UUID/nameUUIDFromBytes (.getBytes (str value) "UTF-8")))

(defn- all-events [ctx]
  (vec (h/read-all-events ctx)))

(defn- run-events [events run-id]
  (filterv #(= run-id (or (:run-id %) (:run %))) events))

(defn- result-events [events run-id]
  (filterv #(and (contains? result-types (:event/type %))
                 (= run-id (or (:run-id %) (:run %))))
           events))

(defn- schema-errors [event]
  (when-let [schema (get @schema-util/registry* (:event/type event))]
    (mapv #(select-keys % [:path :in :value :type])
          (:errors (m/explain schema event)))))

(defn- schema-valid? [event]
  (when-let [schema (get @schema-util/registry* (:event/type event))]
    (m/validate schema event)))

(defn- seed-command-authorized? [ctx]
  (let [authorized?
        (:authorized?
         (get (cp/global-command-registry)
              :ev9p5-test/seed-wrong-role-evidence))]
    (and (ifn? authorized?)
         (false? (authorized? (dissoc ctx :tenant-id)))
         (true? (authorized? ctx)))))

(defn- seed! [ctx events]
  (doseq [event events]
    (when-not (schema-valid? event)
      (throw (ex-info "Wrong-role evidence is not schema-valid"
                      {:event/type (:event/type event)
                       :errors (schema-errors event)}))))
  (h/run-and-apply!
   ctx {:command/name :ev9p5-test/seed-wrong-role-evidence
        :command/id (random-uuid)
        :command/timestamp (time/now)
        :events (vec events)}))

(defn- assert-initial-type-contract! []
  (is (= 18 (count coordinate-types)))
  (is (= 3 (count topology-types)))
  (is (= 21 (count initial-snapshot-types)))
  (is (= (into coordinate-types topology-types) initial-snapshot-types)))

(defn- expect-pre-policy-conflict! [ctx scenario]
  (let [before (count (result-events (all-events ctx) (:run-id scenario)))
        result (call-protected 'evaluation-call ctx scenario)
        after (count (result-events (all-events ctx) (:run-id scenario)))]
    (is (= ::anom/conflict (::anom/category result))
        (pr-str (select-keys result [::anom/category ::anom/message])))
    (is (zero? @(get-in scenario [:policy :calls]))
        "wrong producer role rejects before policy")
    (is (= before after) "wrong producer role emits zero new result facts")
    result))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description))
  sheet-id)

(defn- publish-role-root! [ctx fixtures seed]
  (let [root
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid :ontology-id :uuid :goal :string
             :sources [:vector schemas/registered-source]
             :budget [:map [:limits [:vector [:map
                                              [:dimension :keyword]
                                              [:amount :int]
                                              [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map [:name :string]
              [:signals [:vector [:map [:signal :keyword]
                                       [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :max-container-extraction-attempts :int
             :profiles p5/canonical-source-profiles-schema
             :competency-questions [:vector :string] :rationale [:vector :string]
             :root-released :boolean
             :source-pass-id :uuid :fixture-key :keyword :container-key :string
             :source schemas/registered-source :reasoning :string
             :model-spec model/model-spec-contract-schema
             :candidate-axioms model/candidate-axioms-schema
             :authored-execution-trace-id :uuid
             :model-spec-revision-id :uuid
             :carry-forward-reconciled? :boolean :carry-forward-status :keyword
             :concept-drafts extract/concept-drafts-schema
             :relationship-drafts extract/relationship-drafts-schema
             :question-text :string
             :cq-verdict [:vector [:map {:closed false}
                                  [:cq-index :int] [:cq-text :string]
                                  [:verdict [:enum :pass :fail :unknown]]]]})
           (orc/sequence "derive, hold, then expose producer roles"
             (orc/delegate "derive-question-role"
               :target-sheet-id (:derive fixtures)
               :reads [:evolution-run-id :sources]
               :writes [:profiles :competency-questions :rationale])
             (orc/code "hold-root"
               :fn "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/hold-root"
               :reads [:evolution-run-id] :writes [:root-released])
             (orc/delegate "model-author-role"
               :target-sheet-id (:author fixtures)
               :reads [:source-pass-id :fixture-key]
               :writes [:source-pass-id :reasoning :model-spec :candidate-axioms])
             (orc/delegate "model-acceptance-role"
               :target-sheet-id (:acceptance fixtures)
               :reads [:source-pass-id :authored-execution-trace-id
                       :ontology-id :source :model-spec]
               :writes [:source-pass-id :authored-execution-trace-id :model-spec
                        :model-spec-revision-id :carry-forward-reconciled?
                        :carry-forward-status])
             (orc/delegate "extract-role"
               :target-sheet-id (:extraction fixtures)
               :reads [:source-pass-id :container-key :fixture-key
                       :model-spec-revision-id :model-spec]
               :writes [:source-pass-id :container-key :model-spec-revision-id
                        :model-spec :concept-drafts :relationship-drafts])
             (orc/delegate "evaluation-role"
               :target-sheet-id (:evaluation fixtures)
               :reads [:ontology-id :question-text]
               :writes [:ontology-id :cq-verdict]))))]
    (publish! ctx root (str "EV-9P5 wrong-role topology " seed))))

(defn- topology-nodes [node]
  (tree-seq #(seq (:children %)) :children node))

(defn- published-role-ids [ctx root-id]
  (let [version-number (:published-version (orc/get-sheet ctx root-id))
        snapshot-root (get-in (orc/get-version ctx root-id version-number)
                              [:snapshot :nodes])]
    (into {}
          (keep #(when (= :delegate (:type %))
                   [(:name %) (:target-sheet-id %)]))
          (topology-nodes snapshot-root))))

(defn- sheet-snapshot [ctx sheet-id]
  (let [sheet (orc/get-sheet ctx sheet-id)]
    (:snapshot (orc/get-version ctx sheet-id (:published-version sheet)))))

(defn- first-code-node-id [snapshot]
  (:id (first (filter #(= :code (:executor %))
                      (topology-nodes (:nodes snapshot))))))

(defn- wrong-role-extraction-events
  [ctx {:keys [run pass model-output]} role-ids trace-id]
  (let [root-tick-id (:execution-trace-id run)
        wrong-sheet-id (get role-ids "model-author-role")
        accepted-sheet-id (get role-ids "model-acceptance-role")
        extraction-sheet-id (get role-ids "extract-role")
        wrong-sibling-tick (stable-uuid [trace-id :wrong-role-sibling])
        wrong-value-id (stable-uuid [trace-id :wrong-role-value])
        wrong-snapshot (sheet-snapshot ctx wrong-sheet-id)
        extraction-snapshot (sheet-snapshot ctx extraction-sheet-id)
        node-id (first-code-node-id extraction-snapshot)
        pass-id (:pass-id pass)
        revision-id (:model-spec-revision model-output)
        value-id (fn [key] (stable-uuid [trace-id key :value]))
        fixture (get p4/extraction-fixtures :first-alpha-1)
        child-values {:source-pass-id pass-id :container-key "alpha"
                      :model-spec-revision-id revision-id
                      :model-spec p4/accepted-model-spec
                      :concept-drafts (:concept-drafts fixture)
                      :relationship-drafts (:relationship-drafts fixture)}
        child-writes
        (mapv
         (fn [[key value]]
           (es/->event
            {:type :sheet/execution-value-written
             :tags #{[:sheet extraction-sheet-id] [:tick trace-id]}
             :body (cond-> {:tick-id trace-id :sheet-id extraction-sheet-id
                            :key key :value value :value-id (value-id key)}
                     (contains? #{:source-pass-id :container-key
                                  :model-spec-revision-id :model-spec} key)
                     (assoc :tick-seed? true)
                     (contains? #{:concept-drafts :relationship-drafts} key)
                     (assoc :node-id node-id))}))
         child-values)
        sibling-start
        (es/->event
         {:type :sheet/tree-tick-started
          :tags #{[:sheet wrong-sheet-id] [:tick wrong-sibling-tick]
                  [:parent-tick root-tick-id]}
          :body {:sheet-id wrong-sheet-id :tick-id wrong-sibling-tick
                 :parent-tick-id root-tick-id :seed-sources {}
                 :execution-snapshot wrong-snapshot}})
        sibling-write
        (es/->event
         {:type :sheet/execution-value-written
          :tags #{[:sheet wrong-sheet-id] [:tick wrong-sibling-tick]}
          :body {:tick-id wrong-sibling-tick :sheet-id wrong-sheet-id
                 :key :model-spec-revision-id :value revision-id
                 :value-id wrong-value-id :tick-seed? true}})
        sibling-terminal
        (es/->event
         {:type :sheet/tree-tick-completed
          :tags #{[:sheet wrong-sheet-id] [:tick wrong-sibling-tick]}
          :body {:sheet-id wrong-sheet-id :tick-id wrong-sibling-tick
                 :root-status :success}})
        honest-source
        (fn [key] {:tick-id trace-id :event-id (value-id key)})
        child-start
        (es/->event
         {:type :sheet/tree-tick-started
          :tags #{[:sheet extraction-sheet-id] [:tick trace-id]
                  [:parent-tick root-tick-id]}
          :body {:sheet-id extraction-sheet-id :tick-id trace-id
                 :parent-tick-id root-tick-id
                 :seed-sources
                 {:source-pass-id (honest-source :source-pass-id)
                  :container-key (honest-source :container-key)
                  :model-spec (honest-source :model-spec)
                  :model-spec-revision-id
                  {:tick-id wrong-sibling-tick :event-id wrong-value-id}}
                 :execution-snapshot extraction-snapshot}})
        completed-node
        (es/->event
         {:type :sheet/node-execution-completed
          :tags #{[:sheet extraction-sheet-id] [:tick trace-id] [:node node-id]}
          :body {:sheet-id extraction-sheet-id :tick-id trace-id :node-id node-id
                 :status :success
                 :write-keys [:source-pass-id :container-key
                              :model-spec-revision-id :model-spec :concept-drafts
                              :relationship-drafts]}})
        child-terminal
        (es/->event
         {:type :sheet/tree-tick-completed
          :tags #{[:sheet extraction-sheet-id] [:tick trace-id]}
          :body {:sheet-id extraction-sheet-id :tick-id trace-id
                 :root-status :success}})]
    {:events (into [sibling-start sibling-write sibling-terminal child-start]
                   (concat child-writes [completed-node child-terminal]))
     :root-tick-id root-tick-id :wrong-sibling-tick wrong-sibling-tick
     :wrong-value-id wrong-value-id :wrong-sheet-id wrong-sheet-id
     :accepted-sheet-id accepted-sheet-id
     :extraction-sheet-id extraction-sheet-id}))

(deftest extract-revision-seed-must-come-from-model-acceptance-role
  (testing "one exact revision write from the Model-author sibling blocks settlement"
    (assert-initial-type-contract!)
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "wrong-role-seed")
            root-id (publish-role-root! ctx fixtures "wrong-role-seed")
            fixtures (assoc fixtures :root root-id)
            role-ids (published-role-ids ctx root-id)
            started (call-protected 'start-run! ctx fixtures "wrong-role-seed")]
        (try
          (let [modeled (call-protected 'prepare-model! ctx started)
                trace-id (stable-uuid [(:run-id modeled) :wrong-role-extract])
                synthetic
                (wrong-role-extraction-events ctx modeled role-ids trace-id)
                seeded (seed! ctx (:events synthetic))
                attempt-result
                (ontology/reconcile-container-extraction-attempt!
                 ctx {:command/id (stable-uuid [trace-id :attempt])
                      :pass-id (get-in modeled [:pass :pass-id])
                      :container-key "alpha" :execution-trace-id trace-id})
                attempt
                (first (filter #(= trace-id (:execution-trace-id %))
                               (:extraction-attempts
                                (first (ontology/get-source-passes
                                        ctx (:run-id modeled))))))
                drafts-result
                (when attempt
                  (ontology/reconcile-attributed-concept-drafts!
                   ctx {:command/id (stable-uuid [trace-id :drafts])
                        :attempt-id (:attempt-id attempt)}))
                stage-landed?
                (h/settle-until!
                 #(some (fn [event]
                          (and (= :ontology/evolution-stage-completed
                                  (:event/type event))
                               (= (:run-id modeled) (:run-id event))
                               (= :extraction (:stage event))))
                        (all-events ctx))
                 :timeout-ms 5000)
                evaluated (call-protected
                           'execute-evaluation! ctx modeled :wrong-role-seed)
                armed (call-protected 'arm-policy! evaluated)
                after (all-events ctx)
                starts (filterv #(= :sheet/tree-tick-started (:event/type %)) after)
                evaluation-starts
                (filterv #(= (:evaluation-trace armed) (:tick-id %)) starts)
                child-starts (filterv #(= trace-id (:tick-id %)) starts)
                child-terminals
                (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                               (= trace-id (:tick-id %))) after)
                sibling-starts
                (filterv #(= (:wrong-sibling-tick synthetic) (:tick-id %)) starts)
                sibling-terminals
                (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                               (= (:wrong-sibling-tick synthetic) (:tick-id %)))
                         after)
                declared (get-in (first child-starts)
                                 [:seed-sources :model-spec-revision-id])
                non-target-sources
                (dissoc (:seed-sources (first child-starts))
                        :model-spec-revision-id)
                source-writes
                (fn [key source]
                  (filterv
                   #(and (= :sheet/execution-value-written (:event/type %))
                         (= (:tick-id source) (:tick-id %))
                         (= key (:key %))
                         (= (:event-id source)
                            (or (:value-id %) (:event/id %))))
                   after))
                wrong-role-writes
                (source-writes :model-spec-revision-id declared)
                local-revision-writes
                (filterv #(and (= :sheet/execution-value-written
                                   (:event/type %))
                               (= trace-id (:tick-id %))
                               (= :model-spec-revision-id (:key %))
                               (= true (:tick-seed? %))) after)
                event-position
                (into {} (map-indexed (fn [index event]
                                       [(:event/id event) index]) after))
                contributions
                (filterv #(= :ontology/accepted-draft-contribution-recorded
                             (:event/type %))
                         (run-events after (:run-id armed)))]
            (is (seed-command-authorized? ctx))
            (is (every? schema-valid? (:events synthetic)))
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (= #{"derive-question-role" "model-author-role"
                     "model-acceptance-role" "extract-role" "evaluation-role"}
                   (set (keys role-ids)))
                "the immutable root advertises the complete closed role map")
            (is (= (:derive fixtures) (get role-ids "derive-question-role")))
            (is (= (:author fixtures) (get role-ids "model-author-role")))
            (is (= (:acceptance fixtures)
                   (get role-ids "model-acceptance-role")))
            (is (= (:extraction fixtures) (get role-ids "extract-role")))
            (is (= (:evaluation fixtures) (get role-ids "evaluation-role")))
            (is (every? uuid? (vals role-ids))
                "every published role resolves to a sheet")
            (is (= 5 (count (distinct (vals role-ids))))
                "every published role resolves unambiguously")
            (is (= 1 (count evaluation-starts))
                "exactly one evaluation trace start exists")
            (is (= (:evaluation fixtures)
                   (get role-ids "evaluation-role")
                   (:sheet-id (first evaluation-starts)))
                "evaluation executes on its exact advertised sheet")
            (is (= 1 (count child-starts)) "exactly one relevant Extract start exists")
            (is (= 1 (count child-terminals)) "exactly one relevant terminal exists")
            (is (= 1 (count sibling-starts)) "exactly one wrong-role sibling exists")
            (is (= 1 (count sibling-terminals)))
            (is (= (:root-tick-id synthetic)
                   (:parent-tick-id (first child-starts))
                   (:parent-tick-id (first sibling-starts)))
                "source and consumer are siblings beneath the same run root")
            (is (= (:extraction-sheet-id synthetic)
                   (:sheet-id (first child-starts))))
            (is (= (:wrong-sheet-id synthetic)
                   (get role-ids "model-author-role")
                   (:sheet-id (first sibling-starts))))
            (is (= (:accepted-sheet-id synthetic)
                   (get role-ids "model-acceptance-role")))
            (is (not= (:wrong-sheet-id synthetic)
                      (:accepted-sheet-id synthetic))
                "the exact source is not the accepted Model producer role")
            (is (= (:wrong-sibling-tick synthetic) (:tick-id declared)))
            (is (= (:wrong-value-id synthetic) (:event-id declared)))
            (is (= 1 (count wrong-role-writes)))
            (is (= :model-spec-revision-id (:key (first wrong-role-writes))))
            (is (= true (:tick-seed? (first wrong-role-writes))))
            (is (= (get-in modeled [:model-output :model-spec-revision])
                   (:value (first wrong-role-writes))))
            (is (< (event-position (:event/id (first wrong-role-writes)))
                   (event-position (:event/id (first child-starts))))
                "the wrong-role source lands causally before the consumer")
            (is (= 1 (count local-revision-writes)))
            (is (not= (:value-id (first local-revision-writes))
                      (:event-id declared)))
            (is (and
                 (= #{:source-pass-id :container-key :model-spec}
                    (set (keys non-target-sources)))
                 (every?
                  (fn [[key source]]
                    (let [writes (source-writes key source)]
                      (and (= 1 (count writes))
                           (= true (:tick-seed? (first writes))))))
                  non-target-sources))
                "every other declaration resolves to one valid tick seed")
            (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
            (is (some? attempt))
            (is (= :succeeded (:outcome attempt)))
            (is (pos? (:drafts-produced attempt)))
            (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
            (is (= (:drafts-produced attempt) (count contributions)))
            (is stage-landed? "all other Extract settlement facts are real")
            (expect-pre-policy-conflict! ctx armed))
          (finally (call-protected 'release-run! started)))))))
