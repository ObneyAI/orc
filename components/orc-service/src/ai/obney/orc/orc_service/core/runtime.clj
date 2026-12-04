(ns ai.obney.orc.orc-service.core.runtime
  "Runtime for executing behavior trees via async pipeline.

   This module provides:
   - `execute` - Dispatch execution to async pipeline and wait for completion
   - `build-execution-snapshot` - Load sheet, resolve version, build snapshot
   - Completion registry for sync callers waiting on async execution"
  (:require [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.core.execution-result :as execution-result]
            [ai.obney.orc.orc-service.core.execution-budget :as execution-budget]
            [ai.obney.orc.orc-service.core.profile :as profile]
            [ai.obney.orc.orc-service.core.trace-time :as trace-time]
            [ai.obney.orc.orc-service.core.value-storage :as value-storage]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]))

(defn- timeout-node-path [nodes-by-id node-id]
  (loop [current node-id path () seen #{}]
    (if (or (nil? current) (contains? seen current))
      (vec path)
      (let [node (get nodes-by-id current)]
        (recur (:parent-id node) (conj path (:name node)) (conj seen current))))))

(defn snapshot-judges-schema
  "Convert the live judges projection into the authored workflow declaration.

   Judge projection entries carry host-sheet and projection metadata. Custom
   judges additionally lift their authored evaluation `:sheet-id` to
   `:eval-sheet-id` so it cannot be overwritten by the host sheet identity.
   Immutable snapshots and portable exports must contain the authored
   declaration, not that mutable projection envelope."
  [judges]
  (into {}
        (map (fn [[judge-name judge]]
               [(if (keyword? judge-name) judge-name (keyword judge-name))
                (cond-> (dissoc judge
                                :sheet-id :judge-name :criteria-version
                                :eval-sheet-id)
                  (:eval-sheet-id judge)
                  (assoc :sheet-id (:eval-sheet-id judge)))]))
        judges))

(defn- partial-timeout-node-traces
  "Reconstruct partial node history from durable lifecycle events. Active
   attempts enrich the durable timeout trace; lifecycle identity and completed
   outcomes always come from the event log."
  [context tick-id completed-at attempts]
  (let [tick-ctx (rm/get-tick-execution-context context tick-id)
        nodes-by-id (:nodes-by-id tick-ctx)
        events (into [] (es/read (:event-store context)
                                {:tenant-id (:tenant-id context)
                                 :tags #{[:tick tick-id]}}))
        started (filter #(= :sheet/node-execution-started (:event/type %)) events)
        completed (filter #(= :sheet/node-execution-completed (:event/type %)) events)
        execution-context (fn [event]
                            (select-keys (or (:inputs event) {})
                                         [:ai.obney.orc.orc-service.core.todo-processors/map-each-index
                                          :ai.obney.orc.orc-service.core.todo-processors/map-each-parent]))
        execution-key (fn [event] [(:node-id event) (execution-context event)])
        started-by (into {} (map (juxt execution-key identity) started))
        completed-by (into {} (map (juxt execution-key identity) completed))]
    (vec
     (keep
      (fn [start]
        (when-let [node (get nodes-by-id (:node-id start))]
          (let [completion (get completed-by (execution-key start))
                active-attempt (get attempts [(:node-id start) (execution-context start)])
                parent-start (when-let [parent-id (:parent-id node)]
                               (or (get started-by [parent-id (execution-context start)])
                                   (get started-by [parent-id {}])))
                timed-out? (nil? completion)]
            (cond-> {:node-id (:node-id start)
                     :trace-instance-id (:event/id start)
                     :node-name (:name node)
                     :node-type (:type node)
                     :path (timeout-node-path nodes-by-id (:node-id start))
                     :status (if timed-out? :timeout (:status completion))
                     :started-at (str (:event/timestamp start))
                     :completed-at (str (or (:event/timestamp completion) completed-at))}
              (:executor node) (assoc :executor (:executor node))
              (:parent-id node) (assoc :parent-id (:parent-id node))
              parent-start (assoc :parent-trace-instance-id (:event/id parent-start))
              (:duration-ms completion) (assoc :duration-ms (:duration-ms completion))
              (seq (:read-keys completion))
              (assoc :read-keys (:read-keys completion)
                     :input-profile (:input-profile completion))
              (seq (:write-keys completion))
              (assoc :write-keys (:write-keys completion)
                     :output-profile (:write-profile completion))
              (seq (:rejected-write-keys completion))
              (assoc :rejected-write-keys (:rejected-write-keys completion)
                     :rejected-output-profile (:rejected-write-profile completion))
              (:error completion) (assoc :error (:error completion))
              timed-out? (assoc :error "Execution timed out")
              active-attempt (merge active-attempt)
              (and timed-out? (nil? active-attempt))
              (assoc :node-attempt 1
                     :max-node-attempts (or (get-in node [:retry :max-attempts]) 1)
                     :execution-budget-remaining-ms 0)))))
      started))))

;; =============================================================================
;; C-2c-2 — auto-classification envelope helper
;;
;; The wedge in todo_processors.clj dispatches :ontology/assign-task-class
;; which emits :ontology/task-classified tagged with [:tick tick-id]. After
;; a tick completes, we query by that tag and fold the latest match into
;; the run-result envelope as :auto-classification.
;; =============================================================================

(defn collect-tick-classification
  "Query the event store for :ontology/task-classified events tagged with
   [:tick tick-id]; if any, return the latest as a run-result envelope
   map {:tree-id :confidence :top-candidates :was-fresh-mint?}. Returns
   nil when no classification event exists for this tick."
  [context tick-id]
  (try
    (when-let [event-store (:event-store context)]
      (let [events (->> (es/read event-store
                                  {:tenant-id (:tenant-id context)
                                   :types #{:ontology/task-classified}
                                   :tags #{[:tick tick-id]}})
                        (into []))]
        (when-let [e (last events)]
          {:tree-id (:assigned-tree-id e)
           :confidence (:confidence e)
           :top-candidates (vec (take 3 (:top-candidates e)))
           :was-fresh-mint? (:was-fresh-mint? e)})))
    (catch Exception _ nil)))

;; =============================================================================
;; Snapshot Parsing for Published Version Execution
;; =============================================================================

(defn- parse-snapshot-nodes
  "Parse a nested snapshot tree into a flat nodes-by-id map.
   Generates deterministic UUIDs based on tree position for consistent execution."
  [snapshot-node parent-id index path]
  (when snapshot-node
    (let [;; Generate a deterministic UUID based on path
          node-id (java.util.UUID/nameUUIDFromBytes
                   (.getBytes (str path) "UTF-8"))
          children (or (:children snapshot-node) [])
          node-record-base {:id node-id
                            :type (:type snapshot-node)
                            :name (:name snapshot-node)
                            :parent-id parent-id
                            :children-ids (mapv (fn [i _]
                                                  (java.util.UUID/nameUUIDFromBytes
                                                   (.getBytes (str path "/" i) "UTF-8")))
                                                (range (count children))
                                                children)
                            :status :idle
                            ;; Leaf fields
                            :instruction (:instruction snapshot-node)
                            :reads (or (:reads snapshot-node) [])
                            :writes (or (:writes snapshot-node) [])
                            :decorators []
                            :executor (:executor snapshot-node)
                            :model (:model snapshot-node)
                            :fn (:fn snapshot-node)
                            :tools (:tools snapshot-node)
                            :options (:options snapshot-node)
                            :tool-caller-fn (:tool-caller-fn snapshot-node)
                            :retry (:retry snapshot-node)
                            ;; Delegate fields
                            :target-sheet-id (:target-sheet-id snapshot-node)
                            :delegate-timeout-ms (:timeout-ms snapshot-node)
                            :inherit-ontology? (:inherit-ontology? snapshot-node)
                            ;; Condition fields
                            :check (:check snapshot-node)
                            ;; Parallel fields
                            :success-policy (:success-policy snapshot-node)
                            :failure-policy (:failure-policy snapshot-node)
                            ;; Map-each fields
                            :source-key (:source-key snapshot-node)
                            :item-key (:item-key snapshot-node)
                            :output-key (:output-key snapshot-node)
                            :max-concurrency (:max-concurrency snapshot-node)
                            :preserve-failures? (:preserve-failures? snapshot-node)
                            ;; Repl-researcher fields
                            :mcp-tools (or (:mcp-tools snapshot-node) [])
                            :browser-tools (or (:browser-tools snapshot-node) [])
                            :max-iterations (:max-iterations snapshot-node)
                            :rlm (:rlm snapshot-node)
                            :timeout-ms (:timeout-ms snapshot-node)
                            ;; Ontology context injection
                            :context (:context snapshot-node)}
          node-record (cond-> node-record-base
                        (contains? snapshot-node :judges)
                        (assoc :judges (:judges snapshot-node)))
          ;; Recursively parse children
          child-records (mapcat (fn [i child]
                                  (parse-snapshot-nodes child node-id i (str path "/" i)))
                                (range)
                                children)]
      (cons [node-id node-record] child-records))))

(defn- parse-snapshot-for-execution
  "Parse a version snapshot into the format expected by execute.
   Returns {:nodes-by-id {...} :root-id uuid :blackboard {...}}"
  [snapshot]
  (let [snapshot-nodes (:nodes snapshot)
        blackboard-schema (:blackboard-schema snapshot)
        judges-schema (:judges-schema snapshot)
        ;; Parse nodes
        node-pairs (parse-snapshot-nodes snapshot-nodes nil 0 "root")
        nodes-by-id (into {} node-pairs)
        ;; Get root ID (first node)
        root-id (when (seq node-pairs) (first (first node-pairs)))
        ;; Build blackboard from schema (values will be set from inputs)
        blackboard (reduce (fn [bb [k schema]]
                            (assoc bb k {:key k
                                         :schema schema
                                         :value nil
                                         :version 0}))
                          {}
                          blackboard-schema)]
    {:nodes-by-id nodes-by-id
     :root-id root-id
     :blackboard blackboard
     :judges-schema judges-schema}))

;; =============================================================================
;; Execution Snapshot Builder
;; =============================================================================

(defn build-execution-snapshot
  "Load sheet, resolve version, and build an executable snapshot.

   This is a pure read-model query — no side effects. Returns a map with:
     :sheet-id      - UUID of the sheet
     :sheet-name    - Name of the sheet
     :nodes-by-id   - Map of node-id -> node record
     :root-node-id  - UUID of the root node
     :blackboard-entries - Map of key-name -> {:key, :schema, :value, :version}
     :version-number - Version number if using published version (nil for draft)

   When :sheet-tenant-id is provided, reads sheet definitions from that tenant
   instead of the context's :tenant-id. This enables cross-tenant execution where
   workflows live in a system tenant but executions run in user tenants.

   Or returns an anomaly map if the sheet/version is not found."
  [context sheet-id & {:keys [use-version force-draft instruction-overrides sheet-tenant-id]}]
  (let [read-ctx (if sheet-tenant-id
                   (assoc context :tenant-id sheet-tenant-id)
                   context)
        sheet (rm/get-sheet read-ctx sheet-id)]
    (cond
      (not sheet)
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message "Sheet not found"}

      :else
      (let [execution-mode (or (:execution-mode sheet) :draft)
            version-to-use (cond
                             use-version use-version
                             force-draft nil
                             (= :published execution-mode) (:published-version sheet)
                             :else nil)
            version-snapshot (when version-to-use
                               (rm/get-version read-ctx sheet-id version-to-use))]
        (if (and version-to-use (nil? version-snapshot))
          {:cognitect.anomalies/category :cognitect.anomalies/not-found
           :cognitect.anomalies/message "Sheet version not found"}
          (let [{:keys [nodes-by-id root-id blackboard-entries judges-schema
                        version-number]}
                (if version-snapshot
                  (let [parsed (parse-snapshot-for-execution (:snapshot version-snapshot))]
                    {:nodes-by-id (:nodes-by-id parsed)
                     :root-id (:root-id parsed)
                     :blackboard-entries (:blackboard parsed)
                     :judges-schema (:judges-schema parsed)
                     :version-number (:version-number version-snapshot)})
                  {:nodes-by-id (rm/get-nodes-by-id read-ctx sheet-id)
                   :root-id (:root-node-id sheet)
                   :blackboard-entries (rm/get-blackboard-by-key read-ctx sheet-id)
                   :judges-schema (snapshot-judges-schema
                                   (rm/get-judges read-ctx sheet-id))
                   :version-number nil})]
            (if-not root-id
              {:cognitect.anomalies/category :cognitect.anomalies/not-found
               :cognitect.anomalies/message "Sheet has no root node"}
              (cond-> {:sheet-id sheet-id
                       :sheet-name (:name sheet)
                       :nodes-by-id nodes-by-id
                       :root-node-id root-id
                       :blackboard-entries blackboard-entries
                       :judges-schema judges-schema
                       :version-number version-number}
                (seq instruction-overrides)
                (assoc :instruction-overrides instruction-overrides)))))))))

(defn normalize-execution-inputs [inputs]
  (reduce-kv (fn [acc k v]
               (assoc acc (if (string? k) (keyword k) k) v))
             {}
             (or inputs {})))

(defn- execution-inputs-content-hash [inputs]
  (value-storage/canonical-content-hash (normalize-execution-inputs inputs)))

(defn execution-request
  "Canonical behavior-affecting request facts stored with an initial root."
  [snapshot inputs {:keys [options parent-tick-id correlation-id input-sources
                           tool-context]}]
  (cond-> {:sheet-id (:sheet-id snapshot)
           :execution-snapshot (select-keys snapshot
                                            [:root-node-id :nodes-by-id
                                             :blackboard-entries :version-number
                                             :instruction-overrides
                                             :judges-schema])
           ;; Preserve compatibility identity without duplicating potentially
           ;; large input bytes already represented by canonical value events.
           :inputs-content-hash (execution-inputs-content-hash inputs)
           :input-sources (or input-sources {})
           ;; The wall-clock deadline is derived independently by each caller.
           ;; It bounds the accepted execution but is not stable caller intent;
           ;; neither is the process-local tracing client capability.
           :options (dissoc (or options {})
                            :execution-deadline-ms
                            :langfuse-client)}
    parent-tick-id (assoc :parent-tick-id parent-tick-id)
    correlation-id (assoc :correlation-id correlation-id)
    tool-context (assoc :tool-context tool-context)))

(defn requested-execution-request
  "Resolve the request exactly as :sheet/tick-tree will before durable CAS."
  [context sheet-id inputs {:keys [use-version force-draft] :as attrs}]
  (let [sheet-tenant-id (when (not= (:system-tenant-id context) (:tenant-id context))
                          (:system-tenant-id context))
        snapshot (build-execution-snapshot
                  context sheet-id
                  :use-version use-version
                  :force-draft force-draft
                  :instruction-overrides (:gepa/patched-instructions context)
                  :sheet-tenant-id sheet-tenant-id)]
    (when-not (:cognitect.anomalies/category snapshot)
      (execution-request snapshot inputs attrs))))

;; =============================================================================
;; Completion Registry (for sync callers waiting on async execution)
;; =============================================================================

(defonce ^:private completion-registry (atom {}))
(defonce ^:private ephemeral-context-registry (atom {}))

(defn ephemeral-context-for [tick-id]
  (get @ephemeral-context-registry tick-id))

(defn forget-ephemeral-context! [tick-id]
  (swap! ephemeral-context-registry dissoc tick-id))

(defn timeout-execution!
  "Make a caller deadline terminal, interrupt active work, and synchronously
   persist the partial event-derived trace before returning."
  [context sheet-id tick-id inputs duration-ms]
  (let [active-attempts (execution-budget/attempts-for-tick tick-id)
        cancel-command-time (time/now)
        _cancel-result (cp/process-command
                        (assoc context :command
                               {:command/id (random-uuid)
                                :command/timestamp cancel-command-time
                                :command/name :sheet/cancel-tick
                                :sheet-id sheet-id :tick-id tick-id
                                :reason "Execution timed out"}))
        cancellation-events (into [] (es/read (:event-store context)
                                              {:tenant-id (:tenant-id context)
                                               :types #{:sheet/tick-cancelled}
                                               :tags #{[:tick tick-id]}}))
        completed-at (or (:event/timestamp (last cancellation-events))
                         cancel-command-time)
        tick-events (into [] (es/read (:event-store context)
                                     {:tenant-id (:tenant-id context)
                                      :types #{:sheet/tree-tick-started}
                                      :tags #{[:tick tick-id]}}))
        started-at (or (:event/timestamp (first tick-events)) completed-at)
        started-at-str (trace-time/canonical-string started-at)
        completed-at-str (trace-time/canonical-string completed-at)
        trace-duration-ms (or (trace-time/elapsed-ms started-at completed-at)
                              duration-ms)
        node-traces (partial-timeout-node-traces context tick-id completed-at-str
                                                 active-attempts)
        _cancelled-work (execution-budget/cancel-active-work! tick-id)]
    (loop [attempt 0]
      (let [stored (cp/process-command
                    (assoc context :command
                           {:command/id (random-uuid)
                            :command/timestamp (time/now)
                            :command/name :sheet/store-execution-trace
                            :trace-id tick-id :sheet-id sheet-id
                            :root-trace-id tick-id :child-trace-ids []
                            :started-at started-at-str
                            :completed-at completed-at-str
                            :duration-ms trace-duration-ms :status :timeout
                            :input-snapshot (profile/profile-values (or inputs {}))
                            :output-snapshot {}
                            :node-traces node-traces
                            :error "Execution timed out"}))]
        (when (and (:cognitect.anomalies/category stored) (< attempt 4))
          (recur (inc attempt)))))
    (execution-budget/clear-tick! tick-id)
    (forget-ephemeral-context! tick-id)
    {:status :timeout
     :trace-id tick-id
     :error "Execution timed out"
     :duration-ms duration-ms}))

(defn register-completion!
  "Register a promise for a tick-id. Returns the promise."
  [tick-id]
  (let [p (promise)]
    (swap! completion-registry update tick-id (fnil conj #{}) p)
    p))

(defn deliver-completion!
  "Deliver a result to every waiting promise for a tick-id."
  [tick-id result]
  (when-let [promises (seq (get @completion-registry tick-id))]
    (doseq [p promises]
      (deliver p result))
    (swap! completion-registry dissoc tick-id)))

(defn deregister-completion!
  "Remove a tick-id's promise without delivering. Use when the upstream
   command dispatch was rejected (anomaly) and no events will ever
   resolve the promise — otherwise the caller hangs on (deref p timeout)
   for the full budget."
  ([tick-id]
   (swap! completion-registry dissoc tick-id))
  ([tick-id p]
   (swap! completion-registry
          (fn [registry]
            (let [remaining (disj (get registry tick-id #{}) p)]
              (if (seq remaining)
                (assoc registry tick-id remaining)
                (dissoc registry tick-id)))))))

(defn await-execution-result
  "Await a local delivery while independently polling durable terminal facts.

   The promise is a latency optimization only. A caller on another replica,
   or one arriving after process restart, still converges through the event
   store without requiring this JVM's completion registry."
  [context tick-id p timeout-ms]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (or (execution-result/durable-result context tick-id)
          (let [remaining (- deadline (System/currentTimeMillis))]
            (if (pos? remaining)
              (let [delivered (deref p (min 25 remaining) ::pending)]
                (if (= ::pending delivered)
                  (recur)
                  delivered))
              ::timeout))))))

;; =============================================================================
;; Public API
;; =============================================================================

(defn resume-in-progress!
  "Resume abandoned leaf frontiers from durable execution state.

   Intended to be called after todo processors have been rebuilt against the
   same event store. Completed nodes are never re-enqueued. Each recovery start
   durably references the abandoned start event, making repeated calls
   idempotent. Returns one result map per active leaf frontier inspected."
  [context]
  (vec
   (mapcat
    (fn [{:keys [tick-id sheet-id nodes-in-progress]}]
      (let [tick-ctx (rm/get-tick-execution-context context tick-id)
            nodes-by-id (:nodes-by-id tick-ctx)
            tick-events (into [] (es/read (:event-store context)
                                          {:tenant-id (:tenant-id context)
                                           :tags #{[:tick tick-id]}}))]
        (keep
         (fn [node-id]
           (when (= :leaf (:type (get nodes-by-id node-id)))
             (when-let [start (last (filter #(and (= :sheet/node-execution-started
                                                      (:event/type %))
                                                   (= node-id (:node-id %)))
                                             tick-events))]
               (when-not (:resumed-from-event-id start)
                 (let [result (cp/process-command
                             (assoc context :command
                                    {:command/id (random-uuid)
                                     :command/timestamp (time/now)
                                     :command/name :sheet/resume-node-execution
                                     :sheet-id sheet-id
                                     :tick-id tick-id
                                     :node-id node-id
                                     :original-start-event-id (:event/id start)
                                     :inputs (:inputs start)}))]
                 {:tick-id tick-id
                  :sheet-id sheet-id
                  :node-id node-id
                  :original-start-event-id (:event/id start)
                  :resumed? (boolean (seq (:command-result/events result)))
                  :command-result result})))))
         nodes-in-progress)))
    (rm/get-all-active-executions context))))

(defn execute
  "Execute a sheet (behavior tree) by dispatching to async pipeline and waiting.

   This is a blocking call that:
   1. Dispatches a tick-tree command with an execution snapshot
   2. Waits for the async pipeline to complete (todo processors)
   3. Returns the result delivered by the completion registry

   Args:
     context - Map with :event-store, :pubsub, and optional :llm-provider
     sheet-id - UUID of the sheet to execute
     inputs - Map of blackboard key -> value for initial inputs

   Options:
     :timeout-ms - Max execution time in ms (default 300000 = 5 minutes)
     :use-version - Specific version number to execute (overrides execution-mode)
     :force-draft - Force draft execution even if execution-mode is :published
     :trace? - Enable tracing (passed to async pipeline via options)
     :langfuse-client - Langfuse client (passed to async pipeline via options)
     :store-trace? - Store trace in event store (default true, passed via options)
     :max-ticks - Override re-tick budget for this execution (defaults to *max-tick-iterations*)
     :tick-id - Optional caller-supplied execution id for correlating live progress
     :parent-tick-id - Optional lineage marker when this execution is a child of
                       another tick (RLM Phase 2 trees, delegate nodes)
     :correlation-id - Optional UUID grouping independent root executions into
                       one caller-defined operation. Overrides
                       :orc/correlation-id on context.
     :input-sources - Internal {key {:tick-id :event-id}} provenance map; values
                      already durable elsewhere are referenced, not copied
     :return-references? - Internal flag to include :output-sources for delegates
     :llm-call-budget - Max LLM calls before failing (opt-in only, NO default)

   Returns:
     {:status :success | :failure | :timeout
      :outputs {\"key\" value ...}
      :duration-ms 1234
      :error string?             ;; Present if status is :failure
      :executed-version ...}     ;; Version number if published version was used"
  [context sheet-id inputs & {:keys [timeout-ms use-version force-draft
                                      trace? langfuse-client store-trace?
                                      max-ticks llm-call-budget tick-id parent-tick-id
                                      llm-budget-root-tick-id llm-budget-root-sheet-id
                                      correlation-id input-sources return-references?]
                               :or {timeout-ms 300000 store-trace? true}}]
  (let [correlation-id (or correlation-id (:orc/correlation-id context))
        tick-id (or tick-id (random-uuid))
        execution-options (cond-> {:timeout-ms timeout-ms
                                    :store-trace? store-trace?}
                            trace? (assoc :trace? true)
                            langfuse-client (assoc :langfuse-client langfuse-client)
                            max-ticks (assoc :max-ticks max-ticks)
                            llm-call-budget (assoc :llm-call-budget llm-call-budget)
                            llm-budget-root-tick-id
                            (assoc :llm-budget-root-tick-id llm-budget-root-tick-id)
                            llm-budget-root-sheet-id
                            (assoc :llm-budget-root-sheet-id llm-budget-root-sheet-id))
        request (requested-execution-request
                 context sheet-id inputs
                 {:use-version use-version
                  :force-draft force-draft
                  :options execution-options
                  :parent-tick-id parent-tick-id
                  :correlation-id correlation-id
                  :input-sources input-sources
                  :tool-context (:tool-context context)})
        p (register-completion! tick-id)
        _ (when-let [ephemeral (not-empty (select-keys context [:mcp-session :call-tool-fn]))]
            (swap! ephemeral-context-registry assoc tick-id ephemeral))
        start-time (System/currentTimeMillis)
        command-options (assoc execution-options
                               :execution-deadline-ms (+ start-time timeout-ms))
        cmd-result (cp/process-command
                     (assoc context :command
                            (cond-> {:command/id (random-uuid)
                                     :command/timestamp (time/now)
                                     :command/name :sheet/tick-tree
                                     :sheet-id sheet-id
                                     :tick-id tick-id
                                     :inputs (or inputs {})
                                     :options command-options}
                              parent-tick-id (assoc :parent-tick-id parent-tick-id)
                              correlation-id (assoc :correlation-id correlation-id)
                              (seq input-sources) (assoc :input-sources input-sources)
                              use-version (assoc :use-version use-version)
                              force-draft (assoc :force-draft force-draft)
                              ;; CE-6c (ADR 0018): parity with execute-stream's
                              ;; CE-5b FIX A — carry the OPAQUE :tool-context
                              ;; off the execute context onto the root
                              ;; :sheet/tick-tree command so it survives the
                              ;; async command -> event -> tick-execution-context
                              ;; read model boundary and can be read back at
                              ;; node/leaf depth. Absent -> not carried
                              ;; (backward-compatible; non-coding turns see
                              ;; no change).
                              (:tool-context context)
                              (assoc :tool-context (:tool-context context)))))
        conflict? (= :cognitect.anomalies/conflict
                     (:cognitect.anomalies/category cmd-result))
        compatible? (and conflict?
                         (execution-result/compatible-request?
                          context tick-id request))]
    (if (and (:cognitect.anomalies/category cmd-result) (not compatible?))
      ;; Command failed (e.g., sheet not found, no root node)
      (do (deregister-completion! tick-id p)
          (forget-ephemeral-context! tick-id)
          {:status :failure
           :error (if conflict?
                    "Requested execution identity conflicts with a different durable request"
                    (:cognitect.anomalies/message cmd-result))
           :duration-ms (- (System/currentTimeMillis) start-time)})
      ;; Wait for async completion
      (let [result (await-execution-result context tick-id p timeout-ms)
            duration-ms (- (System/currentTimeMillis) start-time)]
        (deregister-completion! tick-id p)
        (if (= result ::timeout)
          (timeout-execution! context sheet-id tick-id inputs duration-ms)
          (cond-> (assoc (execution-result/project-public-result
                          result return-references?)
                         :duration-ms duration-ms)
            ;; Fold the C-2c-2 auto-classification envelope when an
            ;; :ontology/task-classified event was emitted during this tick.
            (collect-tick-classification context tick-id)
            (assoc :auto-classification
                   (collect-tick-classification context tick-id))))))))
