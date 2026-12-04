(ns ai.obney.orc.ontology.ev9p5-role-map-integrity-regression-test
  "EV-9P5 REDs for missing and ambiguous published settlement role maps.

   Generated tests are contract: do not weaken them to make implementation
   pass. Every required consumer role must resolve to exactly one sheet in the
   immutable run-root snapshot before settlement can reach policy."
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

(defschemas role-map-test-commands
  {:ev9p5-test/seed-role-map-evidence
   [:map [:events [:vector :any]]]})

(defcommand :ev9p5-test seed-role-map-evidence
  {:authorized? (fn [{:keys [tenant-id]}] (uuid? tenant-id))}
  "Test-only Grain ingress for one schema-valid role-map trace."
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
              :ev9p5-test/seed-role-map-evidence))]
    (and (ifn? authorized?)
         (false? (authorized? (dissoc ctx :tenant-id)))
         (true? (authorized? ctx)))))

(defn- seed! [ctx events]
  (doseq [event events]
    (when-not (schema-valid? event)
      (throw (ex-info "Role-map evidence is not schema-valid"
                      {:event/type (:event/type event)
                       :errors (schema-errors event)}))))
  (h/run-and-apply!
   ctx {:command/name :ev9p5-test/seed-role-map-evidence
        :command/id (random-uuid)
        :command/timestamp (time/now)
        :events (vec events)}))

(defn- assert-initial-type-contract! []
  (is (= 18 (count coordinate-types)))
  (is (= 3 (count topology-types)))
  (is (= 21 (count initial-snapshot-types)))
  (is (= (into coordinate-types topology-types) initial-snapshot-types)))

(defn- expect-pre-policy-conflict! [ctx scenario message]
  (let [before (count (result-events (all-events ctx) (:run-id scenario)))
        result (call-protected 'evaluation-call ctx scenario)
        after (count (result-events (all-events ctx) (:run-id scenario)))]
    (is (= ::anom/conflict (::anom/category result))
        (pr-str (select-keys result [::anom/category ::anom/message])))
    (is (zero? @(get-in scenario [:policy :calls])) message)
    (is (= before after) "invalid role map emits zero new result facts")
    result))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description))
  sheet-id)

(defn- extraction-sheet! [ctx name]
  (publish!
   ctx
   (orc/build-workflow!
    ctx
    (orc/workflow name
      (orc/blackboard
       {:source-pass-id :uuid :container-key :string :fixture-key :keyword
        :model-spec-revision-id :uuid
        :model-spec model/model-spec-contract-schema
        :concept-drafts extract/concept-drafts-schema
        :relationship-drafts extract/relationship-drafts-schema})
      (orc/code name
        :fn "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/author-extraction"
        :reads [:source-pass-id :container-key :fixture-key
                :model-spec-revision-id :model-spec]
        :writes [:source-pass-id :container-key :model-spec-revision-id
                 :model-spec :concept-drafts :relationship-drafts])))
   name))

(defn- missing-extract-role-root! [ctx fixtures seed]
  (publish!
   ctx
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
        :source-pass-id :uuid :fixture-key :keyword :source schemas/registered-source
        :reasoning :string :model-spec model/model-spec-contract-schema
        :candidate-axioms model/candidate-axioms-schema
        :authored-execution-trace-id :uuid :model-spec-revision-id :uuid
        :carry-forward-reconciled? :boolean :carry-forward-status :keyword
        :question-text :string
        :cq-verdict [:vector [:map {:closed false}
                             [:cq-index :int] [:cq-text :string]
                             [:verdict [:enum :pass :fail :unknown]]]]})
      (orc/sequence "derive, hold, then expose every non-Extract role"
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
        (orc/delegate "evaluation-role"
          :target-sheet-id (:evaluation fixtures)
          :reads [:ontology-id :question-text]
          :writes [:ontology-id :cq-verdict]))))
   (str "EV-9P5 missing only Extract role " seed)))

(defn- duplicate-role-root! [ctx fixtures second-extraction seed]
  (try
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
               :root-released :boolean :source-pass-id :uuid
               :container-key :string :fixture-key :keyword
               :model-spec-revision-id :uuid
               :model-spec model/model-spec-contract-schema
               :concept-drafts extract/concept-drafts-schema
               :relationship-drafts extract/relationship-drafts-schema})
             (orc/sequence "derive, hold, then duplicate Extract roles"
               (orc/delegate "derive-question-role"
                 :target-sheet-id (:derive fixtures)
                 :reads [:evolution-run-id :sources]
                 :writes [:profiles :competency-questions :rationale])
               (orc/code "hold-root"
                 :fn "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/hold-root"
                 :reads [:evolution-run-id] :writes [:root-released])
               (orc/delegate "extract-role"
                 :target-sheet-id (:extraction fixtures)
                 :reads [:source-pass-id :container-key :fixture-key
                         :model-spec-revision-id :model-spec]
                 :writes [:source-pass-id :container-key
                          :model-spec-revision-id :model-spec
                          :concept-drafts :relationship-drafts])
               (orc/delegate "extract-role"
                 :target-sheet-id second-extraction
                 :reads [:source-pass-id :container-key :fixture-key
                         :model-spec-revision-id :model-spec]
                 :writes [:source-pass-id :container-key
                          :model-spec-revision-id :model-spec
                          :concept-drafts :relationship-drafts]))))]
      (if (::anom/category root)
        {:rejected root}
        (let [published (publish! ctx root (str "EV-9P5 duplicate roles " seed))]
          (if (::anom/category published)
            {:rejected published}
            {:root-id root}))))
    (catch Exception exception
      {:rejected exception})))

(defn- topology-nodes [node]
  (tree-seq #(seq (:children %)) :children node))

(defn- published-delegates [ctx root-id]
  (let [version-number (:published-version (orc/get-sheet ctx root-id))
        snapshot-root (get-in (orc/get-version ctx root-id version-number)
                              [:snapshot :nodes])]
    (filterv #(= :delegate (:type %)) (topology-nodes snapshot-root))))

(defn- sheet-snapshot [ctx sheet-id]
  (let [sheet (orc/get-sheet ctx sheet-id)]
    (:snapshot (orc/get-version ctx sheet-id (:published-version sheet)))))

(defn- first-code-node-id [snapshot]
  (:id (first (filter #(= :code (:executor %))
                      (topology-nodes (:nodes snapshot))))))

(defn- consumer-events
  [ctx {:keys [run pass model-output]} sheet-id trace-id]
  (let [snapshot (sheet-snapshot ctx sheet-id)
        node-id (first-code-node-id snapshot)
        root-tick-id (:execution-trace-id run)
        revision-id (:model-spec-revision model-output)
        value-id (fn [key] (stable-uuid [trace-id key :value]))
        fixture (get p4/extraction-fixtures :first-alpha-1)
        values {:source-pass-id (:pass-id pass) :container-key "alpha"
                :model-spec-revision-id revision-id
                :model-spec p4/accepted-model-spec
                :concept-drafts (:concept-drafts fixture)
                :relationship-drafts (:relationship-drafts fixture)}
        writes
        (mapv
         (fn [[key value]]
           (es/->event
            {:type :sheet/execution-value-written
             :tags #{[:sheet sheet-id] [:tick trace-id]}
             :body (cond-> {:tick-id trace-id :sheet-id sheet-id
                            :key key :value value :value-id (value-id key)}
                     (contains? #{:source-pass-id :container-key
                                  :model-spec-revision-id :model-spec} key)
                     (assoc :tick-seed? true)
                     (contains? #{:concept-drafts :relationship-drafts} key)
                     (assoc :node-id node-id))}))
         values)
        source (fn [key] {:tick-id trace-id :event-id (value-id key)})
        started
        (es/->event
         {:type :sheet/tree-tick-started
          :tags #{[:sheet sheet-id] [:tick trace-id]
                  [:parent-tick root-tick-id]}
          :body {:sheet-id sheet-id :tick-id trace-id
                 :parent-tick-id root-tick-id
                 :seed-sources
                 {:source-pass-id (source :source-pass-id)
                  :container-key (source :container-key)
                  :model-spec-revision-id (source :model-spec-revision-id)
                  :model-spec (source :model-spec)}
                 :execution-snapshot snapshot}})
        completed-node
        (es/->event
         {:type :sheet/node-execution-completed
          :tags #{[:sheet sheet-id] [:tick trace-id] [:node node-id]}
          :body {:sheet-id sheet-id :tick-id trace-id :node-id node-id
                 :status :success
                 :write-keys [:source-pass-id :container-key
                              :model-spec-revision-id :model-spec
                              :concept-drafts :relationship-drafts]}})
        terminal
        (es/->event
         {:type :sheet/tree-tick-completed
          :tags #{[:sheet sheet-id] [:tick trace-id]}
          :body {:sheet-id sheet-id :tick-id trace-id :root-status :success}})]
    {:events (into [started] (concat writes [completed-node terminal]))
     :root-tick-id root-tick-id :sheet-id sheet-id}))

(defn- settle-consumer! [ctx modeled trace-id]
  (let [attempt-result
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
         :timeout-ms 5000)]
    {:attempt-result attempt-result :attempt attempt
     :drafts-result drafts-result :stage-landed? stage-landed?}))

(defn- assert-complete-consumer!
  [ctx modeled synthetic seeded trace-id settled]
  (let [after (all-events ctx)
        starts (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                              (= trace-id (:tick-id %))) after)
        terminals
        (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                       (= trace-id (:tick-id %))) after)
        contributions
        (filterv #(= :ontology/accepted-draft-contribution-recorded
                     (:event/type %))
                 (run-events after (:run-id modeled)))]
    (is (seed-command-authorized? ctx))
    (is (every? schema-valid? (:events synthetic)))
    (is (nil? (::anom/category seeded)) (pr-str seeded))
    (is (= 1 (count starts)) "exactly one relevant consumer start exists")
    (is (= 1 (count terminals)) "exactly one relevant terminal exists")
    (is (= (:sheet-id synthetic) (:sheet-id (first starts))))
    (is (= (:sheet-id synthetic) (:sheet-id (first terminals))))
    (is (= (:root-tick-id synthetic) (:parent-tick-id (first starts))))
    (is (nil? (::anom/category (:attempt-result settled)))
        (pr-str (:attempt-result settled)))
    (is (some? (:attempt settled)))
    (is (= :succeeded (:outcome (:attempt settled))))
    (is (pos? (:drafts-produced (:attempt settled))))
    (is (nil? (::anom/category (:drafts-result settled)))
        (pr-str (:drafts-result settled)))
    (is (= (:drafts-produced (:attempt settled)) (count contributions)))
    (is (:stage-landed? settled) "all downstream settlement facts are real")))

(deftest missing-required-consumer-role-is-not-a-wildcard
  (testing "arbitrary Extract sheet cannot settle when root omits Extract role"
    (assert-initial-type-contract!)
    (h/with-async-test-context [ctx]
      (let [base-fixtures
            (call-protected 'publish-fixtures! ctx "missing-role-map")
            missing-role-root
            (missing-extract-role-root! ctx base-fixtures "missing-role-map")
            fixtures (assoc base-fixtures :root missing-role-root)
            started (call-protected 'start-run! ctx fixtures "missing-role-map")]
        (try
          (let [root-delegates (published-delegates ctx missing-role-root)
                role-sheets (into {} (map (juxt :name :target-sheet-id))
                                  root-delegates)
                modeled (call-protected 'prepare-model! ctx started)
                trace-id (stable-uuid [(:run-id modeled) :missing-role-consumer])
                synthetic (consumer-events ctx modeled (:extraction fixtures)
                                           trace-id)
                seeded (seed! ctx (:events synthetic))
                settled (settle-consumer! ctx modeled trace-id)
                evaluated (call-protected
                           'execute-evaluation! ctx modeled :missing-role-map)
                armed (call-protected 'arm-policy! evaluated)]
            (is (= #{"derive-question-role" "model-author-role"
                     "model-acceptance-role" "evaluation-role"}
                   (set (keys role-sheets)))
                "immutable root snapshot omits only the required Extract role")
            (is (= (:derive fixtures) (get role-sheets "derive-question-role")))
            (is (= (:author fixtures) (get role-sheets "model-author-role")))
            (is (= (:acceptance fixtures)
                   (get role-sheets "model-acceptance-role")))
            (is (= (:evaluation fixtures) (get role-sheets "evaluation-role")))
            (is (every? uuid? (vals role-sheets))
                "every nonmissing published role resolves to a sheet")
            (is (= 4 (count (distinct (vals role-sheets))))
                "every nonmissing published role resolves unambiguously")
            (is (not (contains? (set (vals role-sheets))
                                (:extraction fixtures)))
                "consumer sheet is arbitrary relative to root topology")
            (assert-complete-consumer! ctx modeled synthetic seeded trace-id settled)
            (expect-pre-policy-conflict!
             ctx armed "missing required role rejects before policy"))
          (finally (call-protected 'release-run! started)))))))

(deftest duplicate-required-role-name-is-ambiguous
  (testing "two distinct Extract sheets under one role name cannot collapse"
    (assert-initial-type-contract!)
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "duplicate-role-map")
            second-extraction
            (extraction-sheet! ctx "ev9p5/duplicate-role-map/extraction-2")
            root-result
            (duplicate-role-root! ctx fixtures second-extraction
                                  "duplicate-role-map")]
        (if-let [rejected (:rejected root-result)]
          (do
            (is (instance? Exception rejected)
                (pr-str rejected))
            (is (= {:duplicate-node-names ["extract-role"]}
                   (ex-data rejected))
                "public workflow boundary rejects the duplicate role name"))
          (let [root-id (:root-id root-result)
                fixtures (assoc fixtures :root root-id)
                delegates (published-delegates ctx root-id)
                duplicate-roles
                (filterv #(= "extract-role" (:name %)) delegates)
                duplicate-sheets (mapv :target-sheet-id duplicate-roles)
                consumer-sheet (last duplicate-sheets)
                started (call-protected
                         'start-run! ctx fixtures "duplicate-role-map")]
            (try
              (let [modeled (call-protected 'prepare-model! ctx started)
                    trace-id
                    (stable-uuid [(:run-id modeled) :duplicate-role-consumer])
                    synthetic (consumer-events ctx modeled consumer-sheet trace-id)
                    seeded (seed! ctx (:events synthetic))
                    settled (settle-consumer! ctx modeled trace-id)
                    evaluated
                    (call-protected
                     'execute-evaluation! ctx modeled :duplicate-role-map)
                    armed (call-protected 'arm-policy! evaluated)]
                (is (= 2 (count duplicate-roles))
                    "immutable root snapshot retains both duplicate role nodes")
                (is (= 2 (count (distinct duplicate-sheets)))
                    "duplicate role name maps to distinct published sheets")
                (is (= #{(:extraction fixtures) second-extraction}
                       (set duplicate-sheets)))
                (is (= consumer-sheet (:sheet-id synthetic)))
                (assert-complete-consumer!
                 ctx modeled synthetic seeded trace-id settled)
                (expect-pre-policy-conflict!
                 ctx armed "ambiguous required role rejects before policy"))
              (finally (call-protected 'release-run! started)))))))))
