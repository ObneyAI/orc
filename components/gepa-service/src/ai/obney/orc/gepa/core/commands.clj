(ns ai.obney.orc.gepa.core.commands
  "Command handlers for GEPA optimization.

   Commands trigger state changes by emitting events.
   All state is derived from events, not stored directly.

   Command flow:
   1. Validate input
   2. Query current state via read models
   3. Apply business rules
   4. Emit events or return anomaly"
  (:require [ai.obney.grain.command-processor-v2.interface :as command-processor :refer [defcommand]]
            [ai.obney.grain.event-store-v3.interface :as event-store :refer [->event]]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.gepa.interface.schemas]
            [ai.obney.orc.orc-service.interface :as sheet]
            [cognitect.anomalies :as anom]
            [clojure.string :as str])
  (:import [java.time Instant]))

(defn command!
  [ctx command]
  (command-processor/process-command
    (assoc ctx :command (merge {:command/id (random-uuid)
                                :command/timestamp (time/now)}
                               command))))

;; =============================================================================
;; Command Processing Helper
;; =============================================================================

(defn process-command!
  "Process a command and extract the result.
   The command processor stores events automatically.
   Returns :command/result on success, or anomaly on failure."
  [context]
  (let [result (command-processor/process-command context)]
    (if (::anom/category result)
      result
      (:command/result result))))

;; =============================================================================
;; Tree Runtime
;; =============================================================================

(defn- tree-command!
  "Dispatch one GEPA command whose id derives from the optimization and the
   identity of the fact, so dispatching it again records nothing twice. An
   anomaly is thrown, never returned, so a failed code step fails its node."
  [context command-name optimization-id identity-parts data]
  (let [result (command-processor/process-command
                 (assoc context :command
                        (merge {:command/id (apply logic/stable-call-id command-name optimization-id
                                                   identity-parts)
                                :command/timestamp (time/now)
                                :command/name command-name
                                :optimization-id optimization-id}
                               data)))]
    (if (::anom/category result)
      (throw (ex-info (str "GEPA command " command-name " failed: " (::anom/message result))
                      {:command command-name :anomaly result}))
      (:command/result result))))

(defn start-round!
  "Record the choices of round-index once."
  [context optimization-id {:keys [round-index] :as round}]
  (tree-command! context :gepa/start-tree-round optimization-id [round-index] round))

(defn record-scores!
  "Record one candidate's per-example scores for a scope once."
  [context optimization-id {:keys [candidate-id scope round-index] :as scores}]
  (tree-command! context :gepa/record-candidate-scores optimization-id
                 [candidate-id scope round-index] scores))

(defn settle-round!
  "Record the outcome of round-index once."
  [context optimization-id {:keys [round-index] :as settlement}]
  (tree-command! context :gepa/settle-tree-round optimization-id [round-index] settlement))

(defn record-proposal!
  "Record the reflection model call a round's proposal made, once, so its
   tokens count against the reflection token budget."
  [context optimization-id {:keys [round-index] :as call}]
  (tree-command! context :gepa/record-proposer-call optimization-id [round-index]
                 (assoc (dissoc call :round-index)
                        :call-id (logic/stable-call-id :gepa/proposer optimization-id round-index))))

(defn create-tree-candidate!
  "Create a candidate under a caller-chosen identity once."
  [context optimization-id {:keys [candidate-id] :as candidate}]
  (tree-command! context :gepa/create-candidate optimization-id [candidate-id] candidate))

(defn start-metric-attempt!
  "Record, before the metric runs, that attempt n of grading the example run
   `run-id` started, once. A built-in judge's attempt names the judge (`dim`),
   and is counted apart from the other judges' attempts."
  ([context optimization-id run-id attempt]
   (start-metric-attempt! context optimization-id run-id nil attempt))
  ([context optimization-id run-id dim attempt]
   (tree-command! context :gepa/start-metric-attempt optimization-id [run-id dim attempt]
                  (cond-> {:run-id run-id :attempt attempt}
                    dim (assoc :judge dim)))))

(defn metric-attempts
  "How many attempts at grading the example run `run-id` were started, by the
   metric (or, given `dim`, by that built-in judge)."
  ([context run-id] (metric-attempts context run-id nil))
  ([context run-id dim]
   (count (into []
                (filter #(= dim (:judge %)))
                (event-store/read (:event-store context)
                  {:tenant-id (:tenant-id context)
                   :types #{:gepa/metric-attempt-started}
                   :tags #{[:run run-id]}})))))

(defn complete-tree!
  "Complete the tree run with its best candidate once."
  [context optimization-id]
  (tree-command! context :gepa/complete-tree-optimization optimization-id [] {}))

(defn- tree-result
  [context optimization-id start-time]
  (let [state (rm/get-tree-state context optimization-id)
        best (logic/tree-best-candidate state)]
    (cond-> {:optimization-id optimization-id
             :status (:status state)
             :best-candidate (when best
                               {:instructions (:instructions best)
                                :score (:aggregate-score best)
                                :candidate-id (:candidate-id best)})
             :best-score (:aggregate-score best)
             :improvement (when best
                            (- (:aggregate-score best)
                               (or (some->> (first (:candidates state))
                                            :candidate-id
                                            (logic/candidate-aggregate state))
                                   0.0)))
             :duration-ms (- (System/currentTimeMillis) start-time)}
      (:continuation state) (assoc :continues (get-in state [:continuation :continues])))))

(defn- tree-target
  "What GEPA optimizes in a workflow: its model components and its dataset contract."
  [context sheet-id trainset valset]
  (let [nodes (sheet/get-nodes-for-sheet context sheet-id)
        root-node-id (:root-node-id (sheet/get-sheet context sheet-id))]
    {:components (logic/model-components nodes root-node-id)
     :contract (logic/target-contract nodes (sheet/get-blackboard-for-sheet context sheet-id)
                                      (concat trainset valset))}))

(defn- judge-grading
  "Build the built-in judge workflows a :judges metric grades with, and the
   adapter workflow that runs each one on an evaluated example."
  [context contract {:keys [weights model output-mode]}]
  (when-let [collisions (seq (logic/judge-key-collisions contract))]
    (throw (ex-info (str "The target workflow uses the keys " (pr-str (vec collisions))
                         ", which the judges read as evidence")
                    {:keys (vec collisions)})))
  (let [judges (into {} (map (fn [dim] [dim (evaluation/build-judge-workflow! context dim model output-mode)]))
                     (keys weights))
        adapters (into {}
                       (map (fn [[dim {:keys [sheet-id blackboard]}]]
                              [dim (sheet/build-workflow!
                                     context (logic/judge-adapter-workflow
                                               {:dim dim :judge-sheet-id sheet-id
                                                :blackboard blackboard}))]))
                       judges)]
    {:weights weights
     :adapters adapters
     :evidence-schemas (logic/judge-evidence-schemas (:blackboard (val (first judges))))}))

(defn- tree-plan
  "The root workflow of a tree run. The workflows are built idempotently by
   content, so planning again after a restart finds the workflows the run
   started on."
  [context sheet-id merged {:keys [components contract]} metric-descriptor]
  (try
    (let [judges (when (= :judges (:kind metric-descriptor))
                   (judge-grading context contract (:configuration metric-descriptor)))
          evaluate-id (sheet/build-workflow!
                        context (logic/evaluate-example-workflow
                                  {:target-sheet-id sheet-id :contract contract
                                   :judges (when judges
                                             (assoc judges
                                                    :max-attempts (:max-attempts metric-descriptor
                                                                                 logic/default-max-attempts)
                                                    :timeout-ms (:timeout-ms metric-descriptor
                                                                             logic/default-timeout-ms)))}))
          round-id (sheet/build-workflow!
                     context (logic/round-workflow
                               {:evaluate-sheet-id evaluate-id :contract contract
                                :config merged
                                :components (mapv (comp str :name) components)}))
          carry-id (sheet/build-workflow!
                     context (logic/carry-workflow
                               {:evaluate-sheet-id evaluate-id :contract contract
                                :config merged}))
          root-id (sheet/build-workflow!
                    context (logic/optimization-workflow
                              {:evaluate-sheet-id evaluate-id :round-sheet-id round-id
                               :carry-sheet-id carry-id :contract contract :config merged}))]
      {:root-sheet-id root-id
       :components components})
    (catch Exception e
      {::anom/category ::anom/incorrect
       ::anom/message (str "The evaluation workflows could not be built: " (ex-message e))})))

(defn- dispatch-root!
  "Start the root run as an ordinary durable ORC execution under its derived
   identity. Dispatching it again starts nothing: a concurrent dispatch that lost
   the race for the start conflicts, which means it is already started. Returns
   an anomaly or nil."
  [context optimization-id {:keys [root-sheet-id inputs extra-ticks]} config]
  (let [result (command-processor/process-command
                 (assoc context :command
                        {:command/id (random-uuid)
                         :command/timestamp (time/now)
                         :command/name :sheet/tick-tree
                         :sheet-id root-sheet-id
                         :tick-id (logic/root-tick-id optimization-id)
                         :correlation-id optimization-id
                         :inputs (assoc inputs :gepa-optimization-id optimization-id)
                         :options {:store-trace? true
                                   :optimization-origin {:optimization-id optimization-id}
                                   :max-ticks (+ 2 (:max-metric-calls config) (or extra-ticks 0))}}))]
    (when (and (::anom/category result) (not= ::anom/conflict (::anom/category result)))
      result)))

(defn- record-failure!
  [context optimization-id message]
  (process-command!
    (assoc context :command {:command/id (random-uuid)
                             :command/timestamp (time/now)
                             :command/name :gepa/fail-optimization
                             :optimization-id optimization-id
                             :error-message message})))

(defn- root-failure-message
  "Why the root run did not complete: the failed steps whose failure no fallback
   absorbed, or, for a run that timed out, that it timed out, with the step it
   was in and that step's limit when it has one. A fallback whose first branch
   fails and whose next branch succeeds is the design, not a cause."
  [context result]
  (let [family (when (:trace-id result)
                 (sheet/get-execution-family context (:trace-id result)))
        nodes-by-sheet (into {}
                             (map (fn [sheet-id]
                                    [sheet-id (into {} (map (juxt :id identity))
                                                    (sheet/get-nodes-for-sheet context sheet-id))]))
                             (distinct (keep :sheet-id family)))
        failed (logic/unabsorbed-failures family nodes-by-sheet)
        step-text (fn [{:keys [sheet-id node-id node-name]}]
                    (let [node (get-in nodes-by-sheet [sheet-id node-id])
                          limit (or (:delegate-timeout-ms node) (get-in node [:options :timeout-ms]))]
                      (str "step " (pr-str node-name) (when limit (str " (limit " limit " ms)")))))]
    (if (= :timeout (:status result))
      (let [tick-ids (into #{(:trace-id result)} (keep :tick-id) family)
            events (into [] (mapcat #(event-store/read (:event-store context)
                                       {:tenant-id (:tenant-id context)
                                        :types #{:sheet/node-execution-started
                                                 :sheet/node-execution-completed}
                                        :tags #{[:tick %]}}))
                         tick-ids)
            nodes-by-sheet (reduce (fn [acc sheet-id]
                                     (if (contains? acc sheet-id)
                                       acc
                                       (assoc acc sheet-id
                                              (into {} (map (juxt :id identity))
                                                    (sheet/get-nodes-for-sheet context sheet-id)))))
                                   nodes-by-sheet (keep :sheet-id events))
            steps (->> (concat (filter #(= :timeout (:status %)) failed)
                               (logic/running-steps events nodes-by-sheet))
                       (map step-text)
                       distinct)]
        (str "The optimization workflow timed out"
             (when (seq steps) (str " in " (str/join "; " steps)))
             (when-let [error (some-> (:error result) str not-empty)] (str ": " error))))
      (let [reasons (->> failed (keep #(get-in % [:failure :message])) distinct)]
        (str "The optimization workflow ended " (name (or (:status result) :unknown))
             (cond
               (seq reasons) (str ": " (str/join "; " reasons))
               (:error result) (str ": " (:error result))))))))

(defn fail-unfinished-root!
  "A root run that ended without completing the optimization: record the
   optimization failed once, with the reasons its runs recorded. Returns the
   message, or nil when the run did not end that way."
  [context optimization-id]
  (let [state (rm/get-tree-state context optimization-id)
        result (sheet/get-execution-result context (logic/root-tick-id optimization-id))]
    (when (and result (not= :success (:status result)) (= :running (:status state)))
      (let [message (root-failure-message context result)]
        (record-failure! context optimization-id message)
        message))))

(defn- settled-tree-result
  [context optimization-id start-time]
  (let [state (rm/get-tree-state context optimization-id)]
    (if (= :failed (:status state))
      {:optimization-id optimization-id
       :status :failed
       :error (:error-message state)
       :duration-ms (- (System/currentTimeMillis) start-time)}
      (tree-result context optimization-id start-time))))

(defn- await-tree!
  "Wait for the root run to settle the optimization, reading GEPA's own state
   and the root run's durable result."
  [context optimization-id timeout-ms start-time]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (let [state (rm/get-tree-state context optimization-id)]
        (cond
          (contains? #{:completed :failed} (:status state))
          (settled-tree-result context optimization-id start-time)

          (and (sheet/get-execution-result context (logic/root-tick-id optimization-id))
               (fail-unfinished-root! context optimization-id))
          (settled-tree-result context optimization-id start-time)

          (> (System/currentTimeMillis) deadline)
          (let [message (str "The optimization did not finish within " timeout-ms " ms")]
            (sheet/cancel! context (logic/root-tick-id optimization-id))
            (record-failure! context optimization-id message)
            {:optimization-id optimization-id
             :status :timeout
             :error message
             :duration-ms (- (System/currentTimeMillis) start-time)})

          :else (do (Thread/sleep 25) (recur)))))))

(defn- optimize-run!
  "Run an optimization as workflows: refuse a workflow with nothing to
   optimize, record the start, build the evaluation, round and optimization
   workflows for the target, and start the optimization workflow as a durable
   ORC execution. The start continues the latest completed run of the workflow,
   or the run the caller names, unless the caller turned continuation off.
   Blocking waits for it; non-blocking returns once it started."
  [context {:keys [sheet-id trainset valset config block? timeout-ms judges metric-fn]
            :or {block? false timeout-ms 300000}
            :as opts}]
  (let [judges-error (when (and judges (not metric-fn)) (logic/judges-config-error judges))
        start-time (System/currentTimeMillis)
        trainset (mapv logic/normalize-example trainset)
        valset (mapv logic/normalize-example valset)
        target (tree-target context sheet-id trainset valset)
        {:keys [from previous? invalid-from?]} (logic/continuation-option opts)
        config (logic/without-continuation-options config)
        refusal (or judges-error
                    (when invalid-from? "inherit-from is not an optimization id")
                    (logic/tree-refusal (:components target) trainset valset (:contract target) config)
                    (logic/invalid-reflection-template (:reflection-prompt-template config))
                    (logic/invalid-merge-config config))]
    (if refusal
      {::anom/category ::anom/incorrect ::anom/message refusal}
      (let [optimization-id (random-uuid)
            tree-config (merge {:seed 0 :use-merge false :max-merge-invocations 5
                                :val-overlap-floor 5}
                               config {:runtime :tree})
            merged (logic/merge-config tree-config)
            metric-descriptor (logic/prepare! context optimization-id opts)
            plan (tree-plan context sheet-id merged target metric-descriptor)]
        (if (::anom/category plan)
          plan
          (let [started (process-command!
                          (assoc context
                                 :command {:command/id (random-uuid)
                                           :command/timestamp (time/now)
                                           :command/name :gepa/start-optimization
                                           :optimization-id optimization-id
                                           :metric-descriptor metric-descriptor
                                           :sheet-id sheet-id
                                           :trainset trainset
                                           :valset valset
                                           :config tree-config
                                           :inherit-from-previous previous?
                                           :inherit-from from}))]
            (if (::anom/category started)
              started
              (let [plan (logic/with-root-inputs plan (rm/get-tree-state context optimization-id) valset)]
                (if-let [refused (dispatch-root! context optimization-id plan merged)]
                  (do (record-failure! context optimization-id (::anom/message refused))
                      refused)
                  (if block?
                    (await-tree! context optimization-id timeout-ms start-time)
                    (cond-> {:optimization-id optimization-id
                             :status :running
                             :config merged}
                      (:continues started) (assoc :continues (:continues started)))))))))))))

(defn fail-root-completion!
  "A tick completed: when it is a tree run's root and it ended without
   completing the optimization, record the failure. Any other tick is ignored."
  [context event]
  (let [tick-id (:tick-id event)
        start (first (into [] (event-store/read (:event-store context)
                                {:tenant-id (:tenant-id context)
                                 :types #{:sheet/tree-tick-started}
                                 :tags #{[:tick tick-id]}})))
        optimization-id (:correlation-id start)]
    (when (and optimization-id (= tick-id (logic/root-tick-id optimization-id)))
      (fail-unfinished-root! context optimization-id))))

(defn resume-tree!
  "Resume a tree run from its recorded boundary. The run is an ordinary durable
   execution, so ORC's recovery resumes its abandoned frontiers; a root that was
   never dispatched is dispatched, and a root that ended without completing the
   optimization records the failure. Safe to request repeatedly."
  [context optimization-id]
  (let [state (rm/get-tree-state context optimization-id)
        root (logic/root-tick-id optimization-id)
        started? (seq (into [] (event-store/read (:event-store context)
                                 {:tenant-id (:tenant-id context)
                                  :types #{:sheet/tree-tick-started}
                                  :tags #{[:tick root]}})))]
    (cond
      (contains? #{:completed :failed} (:status state))
      {:optimization-id optimization-id :status :already-terminal
       :terminal-event (if (= :completed (:status state))
                         :gepa/optimization-completed
                         :gepa/optimization-failed)}

      (not started?)
      (let [datasets (rm/get-datasets context optimization-id)
            merged (logic/merge-config (:config state))
            target (tree-target context (:sheet-id state) (:trainset datasets) (:valset datasets))
            plan (tree-plan context (:sheet-id state) merged target (:metric-descriptor state))
            plan (if (::anom/category plan)
                   plan
                   (logic/with-root-inputs plan state (:valset datasets)))
            refused (or (when (::anom/category plan) plan)
                        (dispatch-root! context optimization-id plan merged))]
        (if refused
          (do (record-failure! context optimization-id (::anom/message refused))
              {:optimization-id optimization-id :status :failed :error (::anom/message refused)})
          {:optimization-id optimization-id :status :resumed :boundary :root-dispatch}))

      :else
      (do (sheet/resume-in-progress! context)
          (fail-unfinished-root! context optimization-id)
          {:optimization-id optimization-id :status :resumed :boundary :root-run}))))

;; =============================================================================
;; Main Optimization Entry Point
;; =============================================================================

(defn optimize!
  "Start a GEPA optimization run. A run is a set of ORC workflows: the start
   refuses a workflow with nothing to optimize, records the run, builds the
   evaluation, round and optimization workflows for the target, and starts the
   optimization workflow as a durable ORC execution. The run continues the
   latest completed run of the workflow, or the run the caller names, unless
   the caller turned continuation off.

   Arguments:
   - context: Grain context with :event-store, :command-processor, etc.
   - opts:
     - :sheet-id - UUID of the workflow to optimize
     - :trainset - Vector of training examples (the minibatches reflection draws)
     - :valset - Vector of validation examples (what candidates are scored on)
     - :metric-fn - score+feedback function (fn [example output] -> number or
                    {:score 0.0-1.0 :feedback string}); give it a stable
                    :metric-id for a restart to find it again
     - :judges - alternative: grade with the built-in judge workflows,
                 {:grounding 0.35 ...}
     - :config - GEPA options (:max-metric-calls, :reflection-minibatch-size,
                 :seed, :use-merge, :max-merge-invocations, :val-overlap-floor,
                 :skip-perfect-score, :reflection-prompt-template,
                 :max-reflection-tokens, :parallel)
     - :inherit-from-previous - continue the latest completed run (default true)
     - :inherit-from - continue the named optimization instead
     - :block? - wait for the run to settle (default false)
     - :timeout-ms - longest wait when blocking (default 300000)

   Returns (:block? false):
   {:optimization-id uuid :status :running :config merged-config}

   Returns (:block? true):
   {:optimization-id uuid
    :status :completed | :failed | :timeout
    :best-candidate {:instructions {...} :score double :candidate-id uuid}
    :best-score double
    :improvement double
    :duration-ms int}

   A call that passes the :runtime option is refused: every optimization runs
   as workflows. Any other refusal is an anomaly naming its reason."
  [context opts]
  (if (or (contains? opts :runtime) (contains? (:config opts) :runtime))
    {::anom/category ::anom/incorrect
     ::anom/message "The :runtime option is not supported: every optimization runs as ORC workflows"}
    (optimize-run! context opts)))

(defn apply-winner!
  "Apply a completed optimization winner to the workflow draft and publish a
   new immutable version. `source-version` is mandatory: optimization
   provenance must never silently follow a moving latest-version pointer.

   Returns the source/target fingerprints and version identities."
  [ctx optimization-id source-version]
  (let [summary (rm/get-optimization-summary ctx optimization-id)
        candidate (rm/get-best-candidate ctx optimization-id)
        sheet-id (:sheet-id summary)
        source (sheet/get-version ctx sheet-id source-version)]
    (when-not (= :completed (:status summary))
      (throw (ex-info "Only a completed optimization can be applied"
                      {:optimization-id optimization-id :status (:status summary)})))
    (when-not source
      (throw (ex-info "Optimization source workflow version does not exist"
                      {:sheet-id sheet-id :source-version source-version})))
    (when-not candidate
      (throw (ex-info "Completed optimization has no selected candidate"
                      {:optimization-id optimization-id})))
    (let [nodes-by-name (->> (sheet/get-nodes-for-sheet ctx sheet-id)
                             (filter :type)
                             (map (juxt :name identity))
                             (into {}))
          instructions (:instructions candidate)
          missing (remove #(contains? nodes-by-name %) (keys instructions))]
      (when (seq missing)
        (throw (ex-info "Winner references workflow components that do not exist"
                        {:missing-components (vec missing)})))
      (doseq [[component instruction] instructions
              :let [node (get nodes-by-name component)]]
        (command! ctx {:command/name :sheet/set-node-instruction
                       :sheet-id sheet-id
                       :node-id (:id node)
                       :instruction instruction}))
      (command! ctx {:command/name :sheet/publish-version
                     :sheet-id sheet-id
                     :description (str "GEPA winner " (:candidate-id candidate)
                                       " from workflow v" source-version)})
      (let [target (sheet/get-latest-version ctx sheet-id)
            target-version (:version-number target)
            source-fingerprint (logic/sha256 (logic/snapshot-instructions source))
            target-fingerprint (logic/sha256 (logic/snapshot-instructions target))]
        (command! ctx {:command/name :gepa/record-winner-application
                       :optimization-id optimization-id
                       :candidate-id (:candidate-id candidate)
                       :sheet-id sheet-id
                       :source-version source-version
                       :target-version target-version
                       :source-fingerprint source-fingerprint
                       :target-fingerprint target-fingerprint})
        {:optimization-id optimization-id
         :candidate-id (:candidate-id candidate)
         :sheet-id sheet-id
         :source-version source-version
         :target-version target-version
         :source-fingerprint source-fingerprint
         :target-fingerprint target-fingerprint}))))
(defn- undispatched-tree-run?
  "A run that is still running, whose root execution was never started, and
   that began longer ago than the grace period, so a run that is only now
   starting is left to its starter. Dispatching is idempotent regardless."
  [ctx optimization-id now]
  (let [state (rm/get-tree-state ctx optimization-id)
        grace-ms (long (or (:gepa/root-dispatch-grace-ms ctx) 60000))]
    (and (= :tree (get-in state [:config :runtime]))
         (= :running (:status state))
         (some? (:started-at state))
         (.isBefore (.plusMillis (Instant/parse (str (:started-at state))) grace-ms) now)
         (empty? (into [] (event-store/read (:event-store ctx)
                            {:tenant-id (:tenant-id ctx)
                             :types #{:sheet/tree-tick-started}
                             :tags #{[:tick (logic/root-tick-id optimization-id)]}}))))))

(defn recover-in-progress!
  "Dispatch the root execution of every run of the tenant that was recorded and
   never started, as `resume!` does. A run whose root is running is left to
   ORC's recovery of abandoned executions. Returns the resumption of each run
   it dispatched."
  [ctx]
  (when-not (uuid? (:tenant-id ctx))
    (throw (ex-info "GEPA recovery requires a tenant UUID" {})))
  (let [now ((or (:gepa/clock-fn ctx) #(Instant/now)))
        ids (into #{} (map :optimization-id)
                  (event-store/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx) :types #{:gepa/optimization-started}}))]
    (into []
          (comp (filter #(undispatched-tree-run? ctx % now))
                (map #(resume-tree! ctx %)))
          ids)))

(defn- gepa-events-of
  "A run's GEPA events in the order they were recorded."
  [{:keys [event-store tenant-id]} optimization-id]
  (into [] (event-store/read event-store
             {:tenant-id tenant-id
              :types logic/run-event-types
              :tags #{[:optimization optimization-id]}})))

(defn- latest-completed-run
  "The run of the workflow that completed last, other than `excluded`."
  [{:keys [event-store tenant-id]} sheet-id excluded]
  (->> (event-store/read event-store {:tenant-id tenant-id
                                      :types #{:gepa/optimization-completed}
                                      :tags #{[:sheet sheet-id]}})
       (into [] (remove #(= excluded (:optimization-id %))))
       last
       :optimization-id))

(defn- tick-starts
  "The recorded start, with its workflow snapshot, of each tick named."
  [{:keys [event-store tenant-id]} tick-ids]
  (into {}
        (keep (fn [tick-id]
                (when-let [start (some #(when (:execution-snapshot %) %)
                                       (into [] (event-store/read event-store
                                                  {:tenant-id tenant-id
                                                   :types #{:sheet/tree-tick-started}
                                                   :tags #{[:tick tick-id]}})))]
                  [tick-id start])))
        tick-ids))

(defn- continuation-body
  "What a run being started carries over from the run it continues, or an
   anomaly when the run named cannot be continued, or nil when it continues
   nothing. The run is the one named, else the latest completed run of the
   workflow unless continuation is off. A run named while it is failed or still
   recording is continued as it stands, from its last settled round."
  [ctx {:keys [optimization-id sheet-id inherit-from inherit-from-previous valset-fingerprints
               workflow-fingerprint metric-descriptor]}]
  (let [source-id (cond
                    inherit-from inherit-from
                    (false? inherit-from-previous) nil
                    :else (latest-completed-run ctx sheet-id optimization-id))]
    (when source-id
      (let [events (gepa-events-of ctx source-id)
            started (first (filter #(= :gepa/optimization-started (:event/type %)) events))
            refuse (fn [message] {::anom/category ::anom/incorrect ::anom/message message})]
        (cond
          (= source-id optimization-id) (refuse "A run cannot continue itself")
          (nil? started) {::anom/category ::anom/not-found
                          ::anom/message (str "Optimization " source-id " not found")}
          (not= sheet-id (:sheet-id started))
          (refuse (str "Optimization " source-id " ran another workflow"))
          :else
          (let [tree? (= :tree (get-in started [:config :runtime]))
                carried (if tree?
                          (logic/carry-over-tree-run
                            {:continues source-id :events events
                             :valset-fingerprints valset-fingerprints
                             :workflow-fingerprint workflow-fingerprint
                             :metric-descriptor metric-descriptor})
                          (logic/carry-over-legacy-run
                            {:continues source-id :events events
                             :ticks (tick-starts ctx (into #{} (comp (filter #(= :gepa/candidate-evaluated
                                                                                (:event/type %)))
                                                                    (mapcat :trace-ids))
                                                           events))
                             :valset-fingerprints valset-fingerprints
                             :workflow-fingerprint workflow-fingerprint
                             :metric-descriptor metric-descriptor}))]
            (or carried
                (refuse (str "Optimization " source-id " evaluated no candidate to continue")))))))))

(defcommand :gepa start-optimization
  "Start a new GEPA optimization run.

   Creates the optimization context and records its datasets and the identity
   of its workflow and metric.

   Emits two events:
   1. :gepa/optimization-started - Metadata about the optimization
   2. :gepa/datasets-stored - Full trainset and valset for evaluation

   A run that continues another also records which run it continues and what it
   carries over from that run in a third event, :gepa/run-continued, in the
   same append."
  [{{:keys [sheet-id trainset valset config optimization-id metric-descriptor
            inherit-from-previous inherit-from]} :command
    :as ctx}]
  (let [optimization-id (or optimization-id (random-uuid))
        merged-config (logic/merge-config (or config {}))
        metric-descriptor (or metric-descriptor
                              {:kind :default :metric-id "orc/default" :revision "1"
                               :configuration {} :retry-safe? true
                               :max-attempts logic/default-max-attempts
                               :timeout-ms logic/default-timeout-ms})
        template-error (logic/invalid-reflection-template (:reflection-prompt-template merged-config))
        now (time/now)
        normalize-keys (fn [m] (into {} (map (fn [[k v]] [(name k) v])) m))
        normalized-trainset (mapv normalize-keys trainset)
        normalized-valset (mapv normalize-keys valset)
        workflow-fingerprint (logic/workflow-fingerprint
                               (sheet/get-nodes-for-sheet ctx sheet-id)
                               (:root-node-id (sheet/get-sheet ctx sheet-id))
                               (sheet/get-blackboard-for-sheet ctx sheet-id))
        carried (when-not template-error
                  (continuation-body ctx {:optimization-id optimization-id
                                          :sheet-id sheet-id
                                          :inherit-from inherit-from
                                          :inherit-from-previous inherit-from-previous
                                          :valset-fingerprints (mapv logic/example-fingerprint
                                                                     normalized-valset)
                                          :workflow-fingerprint workflow-fingerprint
                                          :metric-descriptor metric-descriptor}))]
    (cond
      template-error
      {::anom/category ::anom/incorrect ::anom/message template-error}

      (::anom/category carried) carried

      :else
      {:command-result/events
       (cond-> [(->event {:type :gepa/optimization-started
                          :tags #{[:optimization optimization-id]
                                  [:sheet sheet-id]}
                          :body {:optimization-id optimization-id
                                 :sheet-id sheet-id
                                 :config merged-config
                                 :trainset-size (count trainset)
                                 :valset-size (count valset)
                                 :started-at now
                                 :metric-descriptor metric-descriptor
                                 :workflow-fingerprint workflow-fingerprint}})
                (->event {:type :gepa/datasets-stored
                          :tags #{[:optimization optimization-id]}
                          :body {:optimization-id optimization-id
                                 :trainset normalized-trainset
                                 :valset normalized-valset
                                 :stored-at now}})]
         carried (conj (->event {:type :gepa/run-continued
                                 :tags #{[:optimization optimization-id]}
                                 :body (assoc carried
                                              :optimization-id optimization-id
                                              :continued-at now)})))
       :command/result (cond-> {:optimization-id optimization-id
                                :config merged-config}
                         carried (assoc :continues (:continues carried)))})))

(defcommand :gepa create-candidate
  "Create a candidate under a caller-chosen identity once. Creating the same
   candidate again records nothing."
  [{{:keys [optimization-id candidate-id instructions parent-ids mutation-reason]} :command
    :as ctx}]
  (let [state (rm/get-tree-state ctx optimization-id)
        existing (logic/tree-candidate state candidate-id)]
    (cond
      existing
      {:command-result/events []
       :command/result {:candidate-id candidate-id
                        :generation (:generation existing)
                        :reused? true}}

      (logic/tree-run-problem state) (logic/tree-run-problem state)

      :else
      (let [generation (if (some some? parent-ids)
                         (inc (reduce max 0 (map #(or (:generation (logic/tree-candidate state %)) 0)
                                                 (filter some? parent-ids))))
                         0)]
        {:command-result/events
         [(->event {:type :gepa/candidate-created
                    :tags #{[:optimization optimization-id]
                            [:candidate candidate-id]}
                    :body {:optimization-id optimization-id
                           :candidate-id candidate-id
                           :instructions instructions
                           :parent-ids parent-ids
                           :generation generation
                           :mutation-reason mutation-reason
                           :created-at (time/now)}})]
         :command-result/cas
         {:types #{:gepa/candidate-created :gepa/optimization-completed :gepa/optimization-failed}
          :tags #{[:optimization optimization-id]}
          :predicate-fn (fn [current]
                          (let [facts (into [] current)]
                            (and (logic/no-terminal-outcome? facts)
                                 (not-any? #(= candidate-id (:candidate-id %)) facts))))}
         :command/result {:candidate-id candidate-id
                          :generation generation}}))))

(defcommand :gepa record-proposer-call
  "Persist an actual reflection-model call independently of whether its
   proposal is later accepted. Rejected proposals still consume budget and
   must remain attributable during replay and auditing. The call is recorded
   with its model, usage and a reference to the run that holds its prompt and
   reply, and only while the optimization is running."
  [{{:keys [optimization-id parent-candidate-id component model provider usage
            prompt response prompt-sha256 response-sha256 call-id
            proposal-tick-id proposal-node-id]} :command
    :keys [event-store tenant-id]
    :as ctx}]
  (let [state (rm/get-tree-state ctx optimization-id)]
    (cond
      (some #(= call-id (:call-id %))
            (into [] (event-store/read event-store {:tenant-id tenant-id
                                                    :types #{:gepa/proposer-call-completed}})))
      {:command-result/events [] :command/result {:call-id call-id :reused? true}}

      (logic/tree-run-problem state) (logic/tree-run-problem state)

      :else
      {:command-result/events
       [(->event {:type :gepa/proposer-call-completed
                  :tags #{[:optimization optimization-id]
                          [:parent parent-candidate-id]}
                  :body (cond-> {:optimization-id optimization-id
                                 :parent-candidate-id parent-candidate-id
                                 :component component
                                 :call-id call-id
                                 :provider provider
                                 :model model
                                 :usage usage
                                 :response response
                                 :response-sha256 response-sha256
                                 :completed-at (time/now)}
                          prompt (assoc :prompt prompt)
                          prompt-sha256 (assoc :prompt-sha256 prompt-sha256)
                          proposal-tick-id (assoc :proposal-tick-id proposal-tick-id)
                          proposal-node-id (assoc :proposal-node-id proposal-node-id))})]
       :command-result/cas
       {:types #{:gepa/proposer-call-completed
                 :gepa/optimization-completed :gepa/optimization-failed}
        :tags #{[:optimization optimization-id]}
        :predicate-fn (fn [current]
                        (let [facts (into [] current)]
                          (and (logic/no-terminal-outcome? facts)
                               (not-any? #(= call-id (:call-id %)) facts))))}
       :command/result {:call-id call-id}})))


(defcommand :gepa record-winner-application
  "Link an immutable optimization winner to the new workflow version created
   from it. The source version remains explicit so provenance cannot drift to
   whatever version happens to be latest later."
  [{{:keys [optimization-id candidate-id sheet-id source-version target-version
            source-fingerprint target-fingerprint]} :command}]
  {:command-result/events
   [(->event {:type :gepa/winner-applied
              :tags #{[:optimization optimization-id]
                      [:candidate candidate-id]
                      [:sheet sheet-id]}
              :body {:optimization-id optimization-id
                     :candidate-id candidate-id
                     :sheet-id sheet-id
                     :source-version source-version
                     :target-version target-version
                     :source-fingerprint source-fingerprint
                     :target-fingerprint target-fingerprint
                     :applied-at (time/now)}})]})

;; =============================================================================
;; Perform Crossover
;; =============================================================================

(defcommand :gepa fail-optimization
  "Mark an optimization run as failed. Failing a run that is terminal records
   nothing and is refused."
  [{{:keys [optimization-id error-message]} :command :as ctx}]
  (let [state (rm/get-tree-state ctx optimization-id)]
    (cond
      (nil? (:optimization-id state))
      {::anom/category ::anom/not-found
       ::anom/message "Optimization not found"}

      (= :completed (:status state))
      {::anom/category ::anom/conflict
       ::anom/message "Cannot fail a completed optimization"}

      (= :failed (:status state))
      {::anom/category ::anom/conflict
       ::anom/message "Optimization already failed"}

      :else
      {:command-result/events
       [(->event {:type :gepa/optimization-failed
                  :tags #{[:optimization optimization-id]}
                  :body {:optimization-id optimization-id
                         :error-message error-message
                         :failed-at (time/now)}})]
       :command-result/cas
       {:types #{:gepa/optimization-completed :gepa/optimization-failed}
        :tags #{[:optimization optimization-id]}
        :predicate-fn (fn [current] (empty? (into [] current)))}
       :command/result {:status :failed}})))

(defcommand :gepa start-tree-round
  "Record one round's choices: its parent, component, training minibatch and
   the random stream after them. A run has at most one undecided round, and
   recording a round that already exists records nothing."
  [{{:keys [optimization-id round-index parent-id component minibatch random-state sampler kind
            parent-ids ancestor-id components subsample parent-subsample-scores
            merge-attempted?]} :command
    :as ctx}]
  (let [state (rm/get-tree-state ctx optimization-id)
        open (logic/unsettled-round state)]
    (cond
      (contains? (:rounds state) round-index)
      {:command-result/events []
       :command/result {:round-index round-index :reused? true}}

      (logic/tree-run-problem state) (logic/tree-run-problem state)

      open
      {::anom/category ::anom/conflict
       ::anom/message (str "Round " (:round-index open) " is undecided")}

      :else
      {:command-result/events
       [(->event {:type :gepa/round-started
                  :tags #{[:optimization optimization-id]}
                  :body (cond-> {:optimization-id optimization-id
                                 :round-index round-index
                                 :random-state random-state
                                 :started-at (time/now)}
                          parent-id (assoc :parent-id parent-id)
                          component (assoc :component component)
                          minibatch (assoc :minibatch minibatch)
                          sampler (assoc :sampler sampler)
                          kind (assoc :kind kind)
                          parent-ids (assoc :parent-ids parent-ids)
                          ancestor-id (assoc :ancestor-id ancestor-id)
                          components (assoc :components components)
                          subsample (assoc :subsample subsample)
                          parent-subsample-scores (assoc :parent-subsample-scores
                                                         parent-subsample-scores)
                          merge-attempted? (assoc :merge-attempted? true))})]
       :command-result/cas
       {:types #{:gepa/round-started :gepa/round-settled
                 :gepa/optimization-completed :gepa/optimization-failed}
        :tags #{[:optimization optimization-id]}
        :predicate-fn (fn [current]
                        (let [facts (into [] current)
                              started (filter #(= :gepa/round-started (:event/type %)) facts)
                              settled (filter #(= :gepa/round-settled (:event/type %)) facts)]
                          (and (logic/no-terminal-outcome? facts)
                               (not-any? #(= round-index (:round-index %)) started)
                               (= (count started) (count settled)))))}
       :command/result {:round-index round-index}})))

(defcommand :gepa record-candidate-scores
  "Record one candidate's per-example scores, keyed by dataset index, with the
   content fingerprint of each example and the workflow runs that produced them. Outputs and feedback stay in those
   runs. Recording the same candidate, scope and round again records nothing."
  [{{:keys [optimization-id candidate-id scope round-index scores run-ids fingerprints
            metric-calls]} :command
    :as ctx}]
  (let [state (rm/get-tree-state ctx optimization-id)
        key (logic/scored-key candidate-id scope round-index)]
    (cond
      (contains? (:scored state) key)
      {:command-result/events []
       :command/result {:candidate-id candidate-id :scope scope :reused? true}}

      (logic/tree-run-problem state) (logic/tree-run-problem state)

      (nil? (logic/tree-candidate state candidate-id))
      {::anom/category ::anom/not-found ::anom/message "Candidate not found"}

      :else
      {:command-result/events
       [(->event {:type :gepa/candidate-scored
                  :tags #{[:optimization optimization-id] [:candidate candidate-id]}
                  :body (cond-> {:optimization-id optimization-id
                                 :candidate-id candidate-id
                                 :scope scope
                                 :scores scores
                                 :run-ids run-ids
                                 :fingerprints fingerprints
                                 :metric-calls metric-calls
                                 :scored-at (time/now)}
                          round-index (assoc :round-index round-index))})]
       :command-result/cas
       {:types #{:gepa/candidate-scored :gepa/optimization-completed :gepa/optimization-failed}
        :tags #{[:optimization optimization-id]}
        :predicate-fn (fn [current]
                        (let [facts (into [] current)]
                          (and (logic/no-terminal-outcome? facts)
                               (not-any? #(and (= :gepa/candidate-scored (:event/type %))
                                               (= candidate-id (:candidate-id %))
                                               (= scope (:scope %))
                                               (= round-index (:round-index %)))
                                         facts))))}
       :command/result {:candidate-id candidate-id :scope scope}})))

(defcommand :gepa settle-tree-round
  "Record how a round ended: accepted, rejected or skipped. Settling a round
   again records nothing."
  [{{:keys [optimization-id round-index outcome parent-id child-id perfect?
            reached-reflection? kind parent-ids parent-sums merged-sum]} :command
    :as ctx}]
  (let [state (rm/get-tree-state ctx optimization-id)
        round (get-in state [:rounds round-index])]
    (cond
      (:settled round)
      {:command-result/events []
       :command/result {:round-index round-index :reused? true}}

      (logic/tree-run-problem state) (logic/tree-run-problem state)

      (nil? round)
      {::anom/category ::anom/not-found ::anom/message "Round not found"}

      :else
      {:command-result/events
       [(->event {:type :gepa/round-settled
                  :tags #{[:optimization optimization-id]}
                  :body (cond-> {:optimization-id optimization-id
                                 :round-index round-index
                                 :outcome outcome
                                 :perfect? perfect?
                                 :reached-reflection? reached-reflection?
                                 :settled-at (time/now)}
                          parent-id (assoc :parent-id parent-id)
                          child-id (assoc :child-id child-id)
                          kind (assoc :kind kind)
                          parent-ids (assoc :parent-ids parent-ids)
                          parent-sums (assoc :parent-sums parent-sums)
                          merged-sum (assoc :merged-sum merged-sum))})]
       :command-result/cas
       {:types #{:gepa/round-settled}
        :tags #{[:optimization optimization-id]}
        :predicate-fn (fn [current]
                        (not-any? #(= round-index (:round-index %)) (into [] current)))}
       :command/result {:round-index round-index :outcome outcome}})))

(defcommand :gepa start-metric-attempt
  "Record that an attempt at grading one example run started, before the
   metric is invoked, so a crash leaves the attempt counted and its outcome
   unknown. Recording the same attempt again records nothing."
  [{{:keys [optimization-id run-id attempt judge]} :command
    :keys [event-store tenant-id]}]
  (if (some #(and (= attempt (:attempt %)) (= judge (:judge %)))
            (into [] (event-store/read event-store
                       {:tenant-id tenant-id
                        :types #{:gepa/metric-attempt-started}
                        :tags #{[:run run-id]}})))
    {:command-result/events []
     :command/result {:run-id run-id :attempt attempt :reused? true}}
    {:command-result/events
     [(->event {:type :gepa/metric-attempt-started
                :tags #{[:optimization optimization-id] [:run run-id]}
                :body (cond-> {:optimization-id optimization-id
                               :run-id run-id
                               :attempt attempt
                               :started-at (time/now)}
                        judge (assoc :judge judge))})]
     :command/result {:run-id run-id :attempt attempt}}))

(defcommand :gepa complete-tree-optimization
  "Complete a tree run with its best evaluated candidate: the highest mean
   validation score, the earliest created on a tie. Completing again records
   nothing."
  [{{:keys [optimization-id]} :command :as ctx}]
  (let [state (rm/get-tree-state ctx optimization-id)
        best-id (logic/tree-best-candidate-id state)]
    (cond
      (= :completed (:status state))
      {:command-result/events []
       :command/result {:best-candidate-id (:best-candidate-id state) :reused? true}}

      (logic/tree-run-problem state) (logic/tree-run-problem state)

      (nil? best-id)
      {::anom/category ::anom/incorrect ::anom/message "No candidates evaluated"}

      :else
      (let [final-score (logic/candidate-aggregate state best-id)
            seed-id (:candidate-id (first (:candidates state)))
            initial-score (or (logic/candidate-aggregate state seed-id) 0.0)]
        {:command-result/events
         [(->event {:type :gepa/optimization-completed
                    :tags #{[:optimization optimization-id] [:sheet (:sheet-id state)]}
                    :body {:optimization-id optimization-id
                           :sheet-id (:sheet-id state)
                           :best-candidate-id best-id
                           :final-score final-score
                           :total-metric-calls (:metric-calls state)
                           :num-candidates (count (:candidates state))
                           :improvement (- final-score initial-score)
                           :completed-at (time/now)}})]
         :command-result/cas
         {:types #{:gepa/optimization-completed :gepa/optimization-failed}
          :tags #{[:optimization optimization-id]}
          :predicate-fn (fn [current] (empty? (into [] current)))}
         :command/result {:best-candidate-id best-id :final-score final-score}}))))
