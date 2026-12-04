(ns ai.obney.orc.ontology.ev9p5-settlement-topology-regression-test
  "EV-9P5 REDs for cutoff-bounded settlement topology.

   Generated tests are contract: do not weaken them to make implementation
   pass. Stage completion, declared seed ownership, and tick+sheet terminal
   identity are independent prerequisites to policy."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp
             :refer [defcommand]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.schema-util.interface :as schema-util
             :refer [defschemas]]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m])
  (:import (java.util UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

(defschemas topology-test-commands
  {:ev9p5-test/seed-topology-defect
   [:map [:events [:vector :any]]]})

(defcommand :ev9p5-test seed-topology-defect
  {:authorized? (fn [{:keys [tenant-id]}] (uuid? tenant-id))}
  "Test-only Grain ingress for one schema-valid append-only topology defect."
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

(defonce ^:private held-evaluation-controls (atom {}))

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

(defn- event-body [event]
  (dissoc event :event/id :event/type :event/timestamp :event/tags
          :grain/tenant-id))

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
              :ev9p5-test/seed-topology-defect))]
    (and (ifn? authorized?)
         (false? (authorized? (dissoc ctx :tenant-id)))
         (true? (authorized? ctx)))))

(defn- seed! [ctx event-or-events]
  (let [events (if (sequential? event-or-events)
                 (vec event-or-events)
                 [event-or-events])]
    (doseq [event events]
      (when-not (schema-valid? event)
        (throw (ex-info "Topology evidence is not schema-valid"
                        {:event/type (:event/type event)
                         :errors (schema-errors event)}))))
  (h/run-and-apply!
   ctx {:command/name :ev9p5-test/seed-topology-defect
        :command/id (random-uuid)
        :command/timestamp (time/now)
        :events events})))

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
        "settlement topology rejects before policy")
    (is (= before after) "settlement topology rejects with zero new result facts")
    result))

(defn- appendable-copy [event body tags]
  (es/->event {:type (:event/type event) :tags tags :body body}))

(defn- exact-terminal-rows [events trace-id]
  (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                 (= trace-id (:tick-id %)))
           events))

(defn topology-evaluation-role [ctx]
  (p5/evaluate-question ctx))

(defn hold-topology-evaluation-role [{:keys [inputs]}]
  (let [{:keys [entered release]}
        (get @held-evaluation-controls (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch entered)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:topology-hold-released true}))

(defn- publish-held-evaluation! [ctx seed]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9p5/topology/held-evaluation/" seed)
           (orc/blackboard
            {:evolution-run-id :uuid
             :ontology-id :uuid
             :question-text :string
             :cq-verdict
             [:vector [:map {:closed false}
                       [:cq-index :int] [:cq-text :string]
                       [:verdict [:enum :pass :fail :unknown]]]]
             :topology-hold-released :boolean})
           (orc/sequence "write verdict then hold terminal"
             (orc/code "evaluate topology question"
               :fn "ai.obney.orc.ontology.ev9p5-settlement-topology-regression-test/topology-evaluation-role"
               :reads [:ontology-id :question-text]
               :writes [:ontology-id :cq-verdict])
             (orc/code "hold topology evaluation terminal"
               :fn "ai.obney.orc.ontology.ev9p5-settlement-topology-regression-test/hold-topology-evaluation-role"
               :reads [:evolution-run-id]
               :writes [:topology-hold-released]))))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-9P5 held topology evaluation"))
    sheet-id))

(defn- snapshot-nodes [node]
  (tree-seq #(seq (:children %)) :children node))

(defn- synthetic-extraction-events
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
        wrong-source-tick (stable-uuid [trace-id :wrong-source-tick])
        wrong-value-id (stable-uuid [trace-id :wrong-source-value])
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
        corrupt-source-write
        (es/->event
         {:type :sheet/execution-value-written
          :tags #{[:sheet sheet-id] [:tick wrong-source-tick]}
          :body {:tick-id wrong-source-tick :sheet-id sheet-id
                 :key :model-spec-revision-id :value revision-id
                 :value-id wrong-value-id :tick-seed? false}})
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
                  {:tick-id wrong-source-tick :event-id wrong-value-id}}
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
    {:events (into [started corrupt-source-write]
                   (concat writes [completed-node terminal]))
     :start started :terminal terminal :node-id node-id
     :corrupt-source-write corrupt-source-write
     :wrong-source-tick wrong-source-tick :wrong-value-id wrong-value-id
     :sheet-id sheet-id}))

(deftest extract-stage-completion-is-required-after-real-successful-attempt
  (testing "successful reconciled Extract work without stage completion blocks"
    (assert-initial-type-contract!)
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "topology-stage")
            started (call-protected 'start-run! ctx fixtures "topology-stage")]
        (try
          (let [stage-processor
                (get-in ctx [:processors
                             :ontology/complete-attributed-extraction-stage])
                _ (when stage-processor (tp/stop stage-processor))
                modeled (call-protected 'prepare-model! ctx started)
                extracted (call-protected
                           'execute-extraction! ctx modeled :topology-stage)
                prepared (call-protected
                          'reconcile-extraction! ctx extracted :topology-stage)
                evaluated (call-protected
                           'execute-evaluation! ctx prepared :topology-stage)
                armed (call-protected 'arm-policy! evaluated)
                events (run-events (all-events ctx) (:run-id armed))
                attempts
                (filterv #(= :ontology/container-extraction-attempt-recorded
                             (:event/type %))
                         events)
                drafts
                (filterv #(= :ontology/concept-draft-recorded (:event/type %))
                         events)
                extraction-stage-completions
                (filterv #(and (= :ontology/evolution-stage-completed
                                   (:event/type %))
                               (= :extraction (:stage %)))
                         events)]
            (is (some? stage-processor)
                "the real asynchronous stage-completion processor is paused")
            (is (= 1 (count attempts)))
            (is (= :succeeded (:outcome (first attempts))))
            (is (pos? (:drafts-produced (first attempts))))
            (is (= (:drafts-produced (first attempts)) (count drafts)))
            (is (empty? extraction-stage-completions)
                "omitted Extract stage completion is the sole missing settlement fact")
            (is (= 1 (count (exact-terminal-rows
                             (all-events ctx) (:execution-trace-id (first attempts))))))
            (expect-pre-policy-conflict! ctx armed))
          (finally (call-protected 'release-run! started)))))))

(deftest declared-extract-seed-source-must-resolve-exactly
  (testing "one corrupt declared seed owner blocks otherwise public settlement"
    (assert-initial-type-contract!)
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "topology-seed")
            started (call-protected 'start-run! ctx fixtures "topology-seed")]
        (try
          (let [modeled (call-protected 'prepare-model! ctx started)
                trace-id (stable-uuid [(:run-id modeled) :synthetic-extract])
                synthetic (synthetic-extraction-events ctx modeled trace-id)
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
                           'execute-evaluation! ctx modeled :topology-seed)
                armed (call-protected 'arm-policy! evaluated)
                after (all-events ctx)
                starts (filterv #(and (= :sheet/tree-tick-started
                                         (:event/type %))
                                      (= trace-id (:tick-id %))) after)
                terminals (exact-terminal-rows after trace-id)
                corrupt-source
                (get-in (first starts)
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
                declared-source-writes
                (filterv #(and (= :sheet/execution-value-written (:event/type %))
                               (= (:tick-id corrupt-source) (:tick-id %))
                               (= :model-spec-revision-id (:key %))
                               (= (:event-id corrupt-source)
                                  (or (:value-id %) (:event/id %))))
                         after)
                matching-corrupt-source-writes
                (filterv #(and (= :sheet/execution-value-written (:event/type %))
                               (= (:tick-id corrupt-source) (:tick-id %))
                               (= :model-spec-revision-id (:key %))
                               (= (:event-id corrupt-source)
                                  (or (:value-id %) (:event/id %)))
                               (= true (:tick-seed? %)))
                         after)
                contributions
                (filterv #(= :ontology/accepted-draft-contribution-recorded
                             (:event/type %))
                         (run-events after (:run-id armed)))]
            (is (seed-command-authorized? ctx))
            (is (every? schema-valid? (:events synthetic)))
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (= 1 (count starts)) "exactly one Extract start exists")
            (is (= 1 (count terminals)) "exactly one Extract terminal exists")
            (is (= (:sheet-id synthetic) (:sheet-id (first starts))))
            (is (= (:sheet-id synthetic) (:sheet-id (first terminals))))
            (is (= (:wrong-source-tick synthetic) (:tick-id corrupt-source)))
            (is (= (:wrong-value-id synthetic) (:event-id corrupt-source)))
            (is (and
                 (= #{:source-pass-id :container-key :model-spec}
                    (set (keys non-target-sources)))
                 (every?
                  (fn [[key source]]
                    (let [writes (source-writes key source)]
                      (and (= 1 (count writes))
                           (= true (:tick-seed? (first writes))))))
                  non-target-sources))
                "every non-target declaration resolves to exactly one tick seed")
            (is (= 1 (count declared-source-writes)))
            (is (= false (:tick-seed? (first declared-source-writes))))
            (is (empty? matching-corrupt-source-writes)
                "no source tick/key/value-id/tick-seed tuple owns the declaration")
            (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
            (is (some? attempt))
            (is (= :succeeded (:outcome attempt)))
            (is (pos? (:drafts-produced attempt)))
            (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
            (is (= (:drafts-produced attempt) (count contributions)))
            (is stage-landed? "all other Extract settlement facts are real")
            (expect-pre-policy-conflict! ctx armed))
          (finally (call-protected 'release-run! started)))))))

(deftest terminal-evidence-must-match-both-tick-and-role-sheet
  (testing "one wrong-sheet terminal cannot settle a held evaluation role"
    (assert-initial-type-contract!)
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "topology-sheet")
            held-sheet (publish-held-evaluation! ctx "topology-sheet")
            started (call-protected 'start-run! ctx fixtures "topology-sheet")
            control {:entered (CountDownLatch. 1) :release (CountDownLatch. 1)}
            execution* (atom nil)]
        (try
          (let [prepared (call-protected 'prepare-complete-input! ctx started)
                trace-id (stable-uuid [(:run-id prepared) :held-evaluation])
                _ (swap! held-evaluation-controls assoc (:run-id prepared) control)
                execution
                (future
                  (orc/execute
                   ctx held-sheet
                   {:evolution-run-id (:run-id prepared)
                    :ontology-id (:ontology-id prepared)
                    :question-text (get-in prepared [:question :question])}
                   :tick-id trace-id
                   :parent-tick-id (get-in prepared [:run :execution-trace-id])))
                _ (reset! execution* execution)
                entered? (.await ^CountDownLatch (:entered control)
                                 5 TimeUnit/SECONDS)
                verdict-written?
                (h/settle-until!
                 #(some (fn [event]
                          (and (= :sheet/execution-value-written
                                  (:event/type event))
                               (= trace-id (:tick-id event))
                               (= :cq-verdict (:key event))))
                        (all-events ctx))
                 :timeout-ms 5000)
                before (all-events ctx)
                wrong-sheet-id
                (stable-uuid [(:run-id prepared) :wrong-terminal-sheet])
                wrong-terminal
                (es/->event
                 {:type :sheet/tree-tick-completed
                  :tags #{[:sheet wrong-sheet-id] [:tick trace-id]}
                  :body {:sheet-id wrong-sheet-id :tick-id trace-id
                         :root-status :success}})
                seeded (seed! ctx wrong-terminal)
                rows (exact-terminal-rows (all-events ctx) trace-id)
                armed
                (call-protected
                 'arm-policy!
                 (assoc prepared
                        :fixtures (assoc fixtures :evaluation held-sheet)
                        :evaluation-trace trace-id
                        :evaluation-command-id
                        (stable-uuid [(:run-id prepared)
                                      :wrong-sheet-evaluation])))]
            (is (seed-command-authorized? ctx))
            (is entered? "the genuine evaluation role is held before terminal")
            (is verdict-written? "the held role wrote real evaluation output")
            (is (empty? (exact-terminal-rows before trace-id))
                "no correct terminal exists before the adversary")
            (is (schema-valid? wrong-terminal)
                (pr-str (schema-errors wrong-terminal)))
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (= 1 (count rows)) "total terminal cardinality is exactly one")
            (is (= #{trace-id} (set (map :tick-id rows))))
            (is (= #{wrong-sheet-id} (set (map :sheet-id rows))))
            (is (not= held-sheet wrong-sheet-id))
            (is (= :success (:root-status (first rows))))
            (is (= trace-id (:tick-id (first rows)))
                "tick matches; sheet identity is the sole terminal defect")
            (expect-pre-policy-conflict! ctx armed))
          (finally
            (.countDown ^CountDownLatch (:release control))
            (when-let [execution @execution*]
              (deref execution 10000 ::execution-timeout))
            (swap! held-evaluation-controls dissoc (:run-id started))
            (call-protected 'release-run! started)))))))
