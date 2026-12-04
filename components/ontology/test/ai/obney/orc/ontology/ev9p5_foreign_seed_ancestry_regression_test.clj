(ns ai.obney.orc.ontology.ev9p5-foreign-seed-ancestry-regression-test
  "EV-9P5 RED for a declared seed owned by an unrelated execution tick.

   Generated tests are contract: do not weaken them to make implementation
   pass. A source write must be on the relevant child's ancestry, not merely
   on any started tick in the tenant."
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

(defschemas foreign-seed-test-commands
  {:ev9p5-test/seed-foreign-ancestry-evidence
   [:map [:events [:vector :any]]]})

(defcommand :ev9p5-test seed-foreign-ancestry-evidence
  {:authorized? (fn [{:keys [tenant-id]}] (uuid? tenant-id))}
  "Test-only Grain ingress for one schema-valid foreign-ancestry seed trace."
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
              :ev9p5-test/seed-foreign-ancestry-evidence))]
    (and (ifn? authorized?)
         (false? (authorized? (dissoc ctx :tenant-id)))
         (true? (authorized? ctx)))))

(defn- seed! [ctx events]
  (doseq [event events]
    (when-not (schema-valid? event)
      (throw (ex-info "Foreign-ancestry evidence is not schema-valid"
                      {:event/type (:event/type event)
                       :errors (schema-errors event)}))))
  (h/run-and-apply!
   ctx {:command/name :ev9p5-test/seed-foreign-ancestry-evidence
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
        "foreign seed ancestry rejects before policy")
    (is (= before after) "foreign seed ancestry emits zero new result facts")
    result))

(defn- snapshot-nodes [node]
  (tree-seq #(seq (:children %)) :children node))

(defn- ancestry [starts-by-tick tick-id]
  (loop [current tick-id seen #{} result []]
    (if (or (nil? current) (contains? seen current))
      result
      (recur (:parent-tick-id (get starts-by-tick current))
             (conj seen current)
             (conj result current)))))

(defn- foreign-source-extraction-events
  [ctx {:keys [fixtures run pass model-output]} trace-id]
  (let [sheet-id (:extraction fixtures)
        sheet (orc/get-sheet ctx sheet-id)
        version (orc/get-version ctx sheet-id (:published-version sheet))
        snapshot (:snapshot version)
        node-id (:id (first (filter #(= :code (:executor %))
                                    (snapshot-nodes (:nodes snapshot)))))
        root-tick-id (:execution-trace-id run)
        foreign-tick-id (stable-uuid [trace-id :foreign-tick])
        foreign-parent-id (stable-uuid [trace-id :foreign-parent])
        foreign-value-id (stable-uuid [trace-id :foreign-value])
        pass-id (:pass-id pass)
        revision-id (:model-spec-revision model-output)
        value-id (fn [key] (stable-uuid [trace-id key :value]))
        fixture (get p4/extraction-fixtures :first-alpha-1)
        child-values {:source-pass-id pass-id
                      :container-key "alpha"
                      :model-spec-revision-id revision-id
                      :model-spec p4/accepted-model-spec
                      :concept-drafts (:concept-drafts fixture)
                      :relationship-drafts (:relationship-drafts fixture)}
        child-writes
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
         child-values)
        foreign-start
        (es/->event
         {:type :sheet/tree-tick-started
          :tags #{[:sheet sheet-id] [:tick foreign-tick-id]
                  [:parent-tick foreign-parent-id]}
          :body {:sheet-id sheet-id :tick-id foreign-tick-id
                 :parent-tick-id foreign-parent-id
                 :seed-sources {}
                 :execution-snapshot snapshot}})
        foreign-write
        (es/->event
         {:type :sheet/execution-value-written
          :tags #{[:sheet sheet-id] [:tick foreign-tick-id]}
          :body {:tick-id foreign-tick-id :sheet-id sheet-id
                 :key :model-spec-revision-id :value revision-id
                 :value-id foreign-value-id :tick-seed? true}})
        foreign-terminal
        (es/->event
         {:type :sheet/tree-tick-completed
          :tags #{[:sheet sheet-id] [:tick foreign-tick-id]}
          :body {:sheet-id sheet-id :tick-id foreign-tick-id
                 :root-status :success}})
        honest-source
        (fn [key] {:tick-id trace-id :event-id (value-id key)})
        child-start
        (es/->event
         {:type :sheet/tree-tick-started
          :tags #{[:sheet sheet-id] [:tick trace-id]
                  [:parent-tick root-tick-id]}
          :body {:sheet-id sheet-id :tick-id trace-id
                 :parent-tick-id root-tick-id
                 :seed-sources
                 {:source-pass-id (honest-source :source-pass-id)
                  :container-key (honest-source :container-key)
                  :model-spec (honest-source :model-spec)
                  :model-spec-revision-id
                  {:tick-id foreign-tick-id :event-id foreign-value-id}}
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
        child-terminal
        (es/->event
         {:type :sheet/tree-tick-completed
          :tags #{[:sheet sheet-id] [:tick trace-id]}
          :body {:sheet-id sheet-id :tick-id trace-id :root-status :success}})]
    {:events (into [foreign-start foreign-write foreign-terminal child-start]
                   (concat child-writes [completed-node child-terminal]))
     :foreign-tick-id foreign-tick-id :foreign-parent-id foreign-parent-id
     :foreign-value-id foreign-value-id :root-tick-id root-tick-id
     :sheet-id sheet-id}))

(deftest declared-seed-source-must-belong-to-child-ancestry
  (testing "one exact source write on an unrelated started tick blocks settlement"
    (assert-initial-type-contract!)
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "foreign-seed")
            started (call-protected 'start-run! ctx fixtures "foreign-seed")]
        (try
          (let [modeled (call-protected 'prepare-model! ctx started)
                trace-id (stable-uuid [(:run-id modeled) :foreign-seed-extract])
                synthetic (foreign-source-extraction-events ctx modeled trace-id)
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
                           'execute-evaluation! ctx modeled :foreign-seed)
                armed (call-protected 'arm-policy! evaluated)
                after (all-events ctx)
                starts (filterv #(= :sheet/tree-tick-started (:event/type %)) after)
                starts-by-tick (into {} (map (juxt :tick-id identity)) starts)
                child-starts (filterv #(= trace-id (:tick-id %)) starts)
                child-terminals
                (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                               (= trace-id (:tick-id %))) after)
                foreign-starts
                (filterv #(= (:foreign-tick-id synthetic) (:tick-id %)) starts)
                foreign-terminals
                (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                               (= (:foreign-tick-id synthetic) (:tick-id %))) after)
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
                foreign-writes
                (source-writes :model-spec-revision-id declared)
                local-revision-writes
                (filterv #(and (= :sheet/execution-value-written
                                   (:event/type %))
                               (= trace-id (:tick-id %))
                               (= :model-spec-revision-id (:key %))
                               (= true (:tick-seed? %)))
                         after)
                child-ancestry (ancestry starts-by-tick trace-id)
                foreign-ancestry
                (ancestry starts-by-tick (:foreign-tick-id synthetic))
                contributions
                (filterv #(= :ontology/accepted-draft-contribution-recorded
                             (:event/type %))
                         (run-events after (:run-id armed)))]
            (is (seed-command-authorized? ctx))
            (is (every? schema-valid? (:events synthetic)))
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (= 1 (count child-starts)) "exactly one relevant Extract start exists")
            (is (= 1 (count child-terminals)) "exactly one relevant terminal exists")
            (is (= (:sheet-id synthetic) (:sheet-id (first child-starts))))
            (is (= (:sheet-id synthetic) (:sheet-id (first child-terminals))))
            (is (= 1 (count foreign-starts)) "the unrelated source tick is real")
            (is (= 1 (count foreign-terminals)) "the unrelated source tick is terminal")
            (is (= :success (:root-status (first foreign-terminals))))
            (is (= (:foreign-tick-id synthetic) (:tick-id declared)))
            (is (= (:foreign-value-id synthetic) (:event-id declared)))
            (is (= 1 (count foreign-writes)))
            (is (= :model-spec-revision-id (:key (first foreign-writes))))
            (is (= true (:tick-seed? (first foreign-writes))))
            (is (= (get-in modeled [:model-output :model-spec-revision])
                   (:value (first foreign-writes))))
            (is (= 1 (count local-revision-writes))
                "the child retains its usable revision value")
            (is (not= (:value-id (first local-revision-writes))
                      (:event-id declared))
                "the usable local value does not repair the declared foreign owner")
            (is (= (:root-tick-id synthetic) (:parent-tick-id (first child-starts))))
            (is (not (contains? (set child-ancestry)
                                (:foreign-tick-id synthetic)))
                "the foreign source tick is not on child-to-root ancestry")
            (is (not (contains? (set foreign-ancestry)
                                (:root-tick-id synthetic)))
                "the run root is not an ancestor of the foreign tick")
            (is (= (:foreign-parent-id synthetic)
                   (:parent-tick-id (first foreign-starts))))
            (is (and
                 (= #{:source-pass-id :container-key :model-spec}
                    (set (keys non-target-sources)))
                 (every?
                  (fn [[key source]]
                    (let [writes (source-writes key source)]
                      (and (= 1 (count writes))
                           (= true (:tick-seed? (first writes))))))
                  non-target-sources))
                "every other declaration resolves to exactly one valid tick seed")
            (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
            (is (some? attempt))
            (is (= :succeeded (:outcome attempt)))
            (is (pos? (:drafts-produced attempt)))
            (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
            (is (= (:drafts-produced attempt) (count contributions)))
            (is stage-landed? "all other Extract settlement facts are real")
            (expect-pre-policy-conflict! ctx armed))
          (finally (call-protected 'release-run! started)))))))
