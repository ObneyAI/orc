(ns ai.obney.orc.ontology.ev9p5-missing-parent-seed-regression-test
  "EV-9P5 RED for a declared immediate-parent seed with no owning write.

   Generated tests are contract: do not weaken them to make implementation
   pass. Every declared settlement seed source must resolve by tick, key, and
   value identity before policy may run."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp
             :refer [defcommand]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.schema-util.interface :as schema-util
             :refer [defschemas]]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m])
  (:import (java.util UUID)))

(defschemas missing-parent-seed-test-commands
  {:ev9p5-test/seed-missing-parent-evidence
   [:map [:events [:vector :any]]]})

(defcommand :ev9p5-test seed-missing-parent-evidence
  {:authorized? (fn [{:keys [tenant-id]}] (uuid? tenant-id))}
  "Test-only Grain ingress for one schema-valid missing-parent seed trace."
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
              :ev9p5-test/seed-missing-parent-evidence))]
    (and (ifn? authorized?)
         (false? (authorized? (dissoc ctx :tenant-id)))
         (true? (authorized? ctx)))))

(defn- seed! [ctx events]
  (doseq [event events]
    (when-not (schema-valid? event)
      (throw (ex-info "Missing-parent evidence is not schema-valid"
                      {:event/type (:event/type event)
                       :errors (schema-errors event)}))))
  (h/run-and-apply!
   ctx {:command/name :ev9p5-test/seed-missing-parent-evidence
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
        "missing parent seed rejects before policy")
    (is (= before after) "missing parent seed emits zero new result facts")
    result))

(defn- snapshot-nodes [node]
  (tree-seq #(seq (:children %)) :children node))

(defn- missing-parent-extraction-events
  [ctx {:keys [fixtures run pass model-output]} trace-id]
  (let [sheet-id (:extraction fixtures)
        sheet (orc/get-sheet ctx sheet-id)
        version (orc/get-version ctx sheet-id (:published-version sheet))
        snapshot (:snapshot version)
        node-id (:id (first (filter #(= :code (:executor %))
                                    (snapshot-nodes (:nodes snapshot)))))
        parent-tick-id (:execution-trace-id run)
        pass-id (:pass-id pass)
        revision-id (:model-spec-revision model-output)
        missing-value-id (stable-uuid [trace-id :missing-parent-value])
        value-id (fn [key] (stable-uuid [trace-id key :value]))
        fixture (get p4/extraction-fixtures :first-alpha-1)
        values {:source-pass-id pass-id
                :container-key "alpha"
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
        honest-source
        (fn [key] {:tick-id trace-id :event-id (value-id key)})
        started
        (es/->event
         {:type :sheet/tree-tick-started
          :tags #{[:sheet sheet-id] [:tick trace-id]
                  [:parent-tick parent-tick-id]}
          :body {:sheet-id sheet-id :tick-id trace-id
                 :parent-tick-id parent-tick-id
                 :seed-sources
                 {:source-pass-id (honest-source :source-pass-id)
                  :container-key (honest-source :container-key)
                  :model-spec (honest-source :model-spec)
                  :model-spec-revision-id
                  {:tick-id parent-tick-id :event-id missing-value-id}}
                 :execution-snapshot snapshot}})
        completed-node
        (es/->event
         {:type :sheet/node-execution-completed
          :tags #{[:sheet sheet-id] [:tick trace-id] [:node node-id]}
          :body {:sheet-id sheet-id :tick-id trace-id :node-id node-id
                 :status :success
                 :write-keys [:source-pass-id :container-key
                              :model-spec-revision-id :model-spec :concept-drafts
                              :relationship-drafts]}})
        terminal
        (es/->event
         {:type :sheet/tree-tick-completed
          :tags #{[:sheet sheet-id] [:tick trace-id]}
          :body {:sheet-id sheet-id :tick-id trace-id :root-status :success}})]
    {:events (into [started] (concat writes [completed-node terminal]))
     :start started :terminal terminal :node-id node-id :writes writes
     :missing-value-id missing-value-id :parent-tick-id parent-tick-id
     :sheet-id sheet-id}))

(deftest declared-immediate-parent-seed-must-have-an-owning-write
  (testing "one absent immediate-parent seed write blocks otherwise complete settlement"
    (assert-initial-type-contract!)
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "missing-parent-seed")
            started (call-protected 'start-run! ctx fixtures "missing-parent-seed")]
        (try
          (let [modeled (call-protected 'prepare-model! ctx started)
                trace-id (stable-uuid [(:run-id modeled) :missing-parent-extract])
                synthetic (missing-parent-extraction-events ctx modeled trace-id)
                seeded (seed! ctx (:events synthetic))
                attempt-result
                (ontology/reconcile-container-extraction-attempt!
                 ctx {:command/id (stable-uuid [trace-id :attempt])
                      :pass-id (get-in modeled [:pass :pass-id])
                      :container-key "alpha"
                      :execution-trace-id trace-id})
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
                           'execute-evaluation! ctx modeled :missing-parent-seed)
                armed (call-protected 'arm-policy! evaluated)
                after (all-events ctx)
                starts (filterv #(and (= :sheet/tree-tick-started
                                         (:event/type %))
                                      (= trace-id (:tick-id %))) after)
                terminals
                (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                               (= trace-id (:tick-id %))) after)
                declared (get-in (first starts)
                                 [:seed-sources :model-spec-revision-id])
                non-target-sources
                (dissoc (:seed-sources (first starts))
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
                missing-parent-writes
                (source-writes :model-spec-revision-id declared)
                local-revision-writes
                (filterv #(and (= :sheet/execution-value-written
                                   (:event/type %))
                               (= trace-id (:tick-id %))
                               (= :model-spec-revision-id (:key %))
                               (= true (:tick-seed? %)))
                         after)
                contributions
                (filterv #(= :ontology/accepted-draft-contribution-recorded
                             (:event/type %))
                         (run-events after (:run-id armed)))]
            (is (seed-command-authorized? ctx))
            (is (every? schema-valid? (:events synthetic)))
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (= 1 (count starts)) "exactly one relevant Extract start exists")
            (is (= 1 (count terminals)) "exactly one relevant terminal exists")
            (is (= (:sheet-id synthetic) (:sheet-id (first starts))))
            (is (= (:sheet-id synthetic) (:sheet-id (first terminals))))
            (is (= (:parent-tick-id (first starts)) (:tick-id declared))
                "the missing declaration names its immediate parent tick")
            (is (= (:parent-tick-id synthetic) (:tick-id declared)))
            (is (= (:missing-value-id synthetic) (:event-id declared)))
            (is (empty? missing-parent-writes)
                "the declared parent tick/key/value-id has zero owning writes")
            (is (and
                 (= #{:source-pass-id :container-key :model-spec}
                    (set (keys non-target-sources)))
                 (every?
                  (fn [[key source]]
                    (let [writes (source-writes key source)]
                      (and (= 1 (count writes))
                           (= true (:tick-seed? (first writes))))))
                  non-target-sources))
                "every other declaration resolves to exactly one tick seed")
            (is (= 1 (count local-revision-writes))
                "the child has its usable revision value; only parent ownership is absent")
            (is (= (get-in modeled [:model-output :model-spec-revision])
                   (:value (first local-revision-writes))))
            (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
            (is (some? attempt))
            (is (= :succeeded (:outcome attempt)))
            (is (pos? (:drafts-produced attempt)))
            (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
            (is (= (:drafts-produced attempt) (count contributions)))
            (is stage-landed? "all other Extract settlement facts are real")
            (expect-pre-policy-conflict! ctx armed))
          (finally (call-protected 'release-run! started)))))))
