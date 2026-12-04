(ns ai.obney.orc.ontology.ev9p5-legacy-zero-role-seed-regression-test
  "EV-9P5 RED for non-self provenance beneath a zero-role legacy root.

   Generated tests are contract: do not weaken them to make implementation
   pass. A root that advertises no settlement roles may settle exact self-tick
   seeds only; it must not infer a run-root or sibling producer."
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

(defschemas legacy-zero-role-test-commands
  {:ev9p5-test/seed-legacy-non-self-evidence
   [:map [:events [:vector :any]]]})

(defcommand :ev9p5-test seed-legacy-non-self-evidence
  {:authorized? (fn [{:keys [tenant-id]}] (uuid? tenant-id))}
  "Test-only Grain ingress for one schema-valid legacy non-self trace."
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

(def ^:private settlement-role-names
  #{"model-author-role" "model-acceptance-role"
    "extract-role" "evaluation-role"})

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
              :ev9p5-test/seed-legacy-non-self-evidence))]
    (and (ifn? authorized?)
         (false? (authorized? (dissoc ctx :tenant-id)))
         (true? (authorized? ctx)))))

(defn- seed! [ctx events]
  (doseq [event events]
    (when-not (schema-valid? event)
      (throw (ex-info "Legacy non-self evidence is not schema-valid"
                      {:event/type (:event/type event)
                       :errors (schema-errors event)}))))
  (h/run-and-apply!
   ctx {:command/name :ev9p5-test/seed-legacy-non-self-evidence
        :command/id (random-uuid)
        :command/timestamp (time/now)
        :events (vec events)}))

(defn- topology-nodes [node]
  (tree-seq #(seq (:children %)) :children node))

(defn- extraction-snapshot [ctx sheet-id]
  (let [sheet (orc/get-sheet ctx sheet-id)]
    (:snapshot (orc/get-version ctx sheet-id (:published-version sheet)))))

(defn- first-code-node-id [snapshot]
  (:id (first (filter #(= :code (:executor %))
                      (topology-nodes (:nodes snapshot))))))

(defn- legacy-non-self-extraction-events
  [ctx {:keys [fixtures run pass model-output]} trace-id]
  (let [sheet-id (:extraction fixtures)
        root-sheet-id (:root fixtures)
        root-tick-id (:execution-trace-id run)
        snapshot (extraction-snapshot ctx sheet-id)
        node-id (first-code-node-id snapshot)
        pass-id (:pass-id pass)
        revision-id (:model-spec-revision model-output)
        root-value-id (stable-uuid [trace-id :root-container-key])
        value-id (fn [key] (stable-uuid [trace-id key :value]))
        fixture (get p4/extraction-fixtures :first-alpha-1)
        values {:source-pass-id pass-id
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
         values)
        root-write
        (es/->event
         {:type :sheet/execution-value-written
          :tags #{[:sheet root-sheet-id] [:tick root-tick-id]}
          :body {:tick-id root-tick-id :sheet-id root-sheet-id
                 :key :container-key :value "alpha"
                 :value-id root-value-id}})
        self-source
        (fn [key] {:tick-id trace-id :event-id (value-id key)})
        child-start
        (es/->event
         {:type :sheet/tree-tick-started
          :tags #{[:sheet sheet-id] [:tick trace-id]
                  [:parent-tick root-tick-id]}
          :body {:sheet-id sheet-id :tick-id trace-id
                 :parent-tick-id root-tick-id
                 :seed-sources
                 {:source-pass-id (self-source :source-pass-id)
                  :container-key {:tick-id root-tick-id
                                  :event-id root-value-id}
                  :model-spec-revision-id
                  (self-source :model-spec-revision-id)
                  :model-spec (self-source :model-spec)}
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
        child-terminal
        (es/->event
         {:type :sheet/tree-tick-completed
          :tags #{[:sheet sheet-id] [:tick trace-id]}
          :body {:sheet-id sheet-id :tick-id trace-id
                 :root-status :success}})]
    {:events (into [root-write child-start]
                   (concat child-writes [completed-node child-terminal]))
     :root-write root-write :root-tick-id root-tick-id
     :root-sheet-id root-sheet-id :root-value-id root-value-id
     :sheet-id sheet-id}))

(defn- expect-pre-policy-conflict! [ctx scenario]
  (let [before (count (result-events (all-events ctx) (:run-id scenario)))
        result (call-protected 'evaluation-call ctx scenario)
        after (count (result-events (all-events ctx) (:run-id scenario)))]
    (is (= ::anom/conflict (::anom/category result))
        (pr-str (select-keys result [::anom/category ::anom/message])))
    (is (zero? @(get-in scenario [:policy :calls]))
        "legacy non-self provenance rejects before policy")
    (is (= before after)
        "legacy non-self provenance emits zero new result facts")))

(deftest zero-role-legacy-root-rejects-a-run-root-seed
  (testing "one run-root source beneath a zero-role root blocks complete settlement"
    (is (= 18 (count coordinate-types)))
    (is (= 3 (count topology-types)))
    (is (= 21 (count initial-snapshot-types)))
    (is (= (into coordinate-types topology-types) initial-snapshot-types))
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "legacy-zero-role")
            started (call-protected 'start-run! ctx fixtures "legacy-zero-role")]
        (try
          (let [modeled (call-protected 'prepare-model! ctx started)
                trace-id (stable-uuid [(:run-id modeled) :legacy-non-self])
                synthetic
                (legacy-non-self-extraction-events ctx modeled trace-id)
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
                evaluated
                (call-protected 'execute-evaluation! ctx modeled
                                :legacy-non-self)
                armed (call-protected 'arm-policy! evaluated)
                after (all-events ctx)
                root-starts
                (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                               (= (:root-tick-id synthetic) (:tick-id %)))
                         after)
                root-role-names
                (->> (get-in (first root-starts) [:execution-snapshot :nodes])
                     topology-nodes
                     (filter #(= :delegate (:type %)))
                     (map :name)
                     (filter settlement-role-names)
                     set)
                child-starts
                (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                               (= trace-id (:tick-id %))) after)
                child-terminals
                (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                               (= trace-id (:tick-id %))) after)
                declared
                (get-in (first child-starts) [:seed-sources :container-key])
                non-target-sources
                (dissoc (:seed-sources (first child-starts)) :container-key)
                source-writes
                (fn [key source]
                  (filterv
                   #(and (= :sheet/execution-value-written (:event/type %))
                         (= (:tick-id source) (:tick-id %))
                         (= key (:key %))
                         (= (:event-id source)
                            (or (:value-id %) (:event/id %))))
                   after))
                root-source-writes (source-writes :container-key declared)
                root-value-log-writes
                (filterv #(and (= :sheet/execution-value-written
                                  (:event/type %))
                               (= :container-key (:key %))
                               (= (:root-value-id synthetic)
                                  (or (:value-id %) (:event/id %))))
                         (orc/value-log-read-tick-events
                          ctx (:tenant-id ctx) (:root-tick-id synthetic)))
                local-container-writes
                (filterv #(and (= :sheet/execution-value-written
                                   (:event/type %))
                               (= trace-id (:tick-id %))
                               (= :container-key (:key %))
                               (= true (:tick-seed? %)))
                         after)
                contributions
                (filterv #(= :ontology/accepted-draft-contribution-recorded
                             (:event/type %))
                         (run-events after (:run-id armed)))]
            (is (seed-command-authorized? ctx))
            (is (every? schema-valid? (:events synthetic)))
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (= 1 (count root-starts)) "the immutable run root is exact")
            (is (empty? root-role-names)
                "the immutable root advertises zero settlement roles")
            (is (= 1 (count child-starts))
                "exactly one relevant Extract start exists")
            (is (= 1 (count child-terminals))
                "exactly one relevant Extract terminal exists")
            (is (= (:sheet-id synthetic)
                   (:sheet-id (first child-starts))
                   (:sheet-id (first child-terminals))))
            (is (= (:root-tick-id synthetic)
                   (:parent-tick-id (first child-starts))))
            (is (= (:root-tick-id synthetic) (:tick-id declared)))
            (is (= (:root-value-id synthetic) (:event-id declared)))
            (is (= 1 (count root-source-writes)))
            (is (= 1 (count root-value-log-writes))
                "the public value log resolves the exact run-root write")
            (is (= (:root-sheet-id synthetic)
                   (:sheet-id (first root-source-writes))))
            (is (= "alpha" (:value (first root-source-writes))))
            (is (not= true (:tick-seed? (first root-source-writes)))
                "the distinct root write is not a child self-tick seed")
            (is (= 1 (count local-container-writes))
                "the child still has its exact usable Container key")
            (is (not= (:value-id (first local-container-writes))
                      (:event-id declared))
                "the declaration deliberately names the non-self owner")
            (is (and
                 (= #{:source-pass-id :model-spec-revision-id :model-spec}
                    (set (keys non-target-sources)))
                 (every?
                  (fn [[key source]]
                    (let [writes (source-writes key source)]
                      (and (= trace-id (:tick-id source))
                           (= 1 (count writes))
                           (= true (:tick-seed? (first writes))))))
                  non-target-sources))
                "every other declaration is one exact self-tick seed")
            (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
            (is (some? attempt))
            (is (= :succeeded (:outcome attempt)))
            (is (pos? (:drafts-produced attempt)))
            (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
            (is (= (:drafts-produced attempt) (count contributions)))
            (is stage-landed? "all other Extract settlement facts are real")
            (expect-pre-policy-conflict! ctx armed))
          (finally (call-protected 'release-run! started)))))))
