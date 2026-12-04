(ns ai.obney.orc.orc-service.interface
  "Behavior Tree Sheet Service public interface.

   This namespace loads all core modules for side-effect registration
   and re-exports the public API."
  (:require ;; Load core namespaces for side-effect registration of commands/queries
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.queries]
            [ai.obney.orc.orc-service.core.todo-processors :as todo-processors]
            ;; Load schemas for registration
            [ai.obney.orc.orc-service.interface.schemas]
            ;; Re-export from interface sub-namespaces
            [ai.obney.orc.orc-service.interface.read-models :as rm]
            ;; Runtime for synchronous execution
            [ai.obney.orc.orc-service.core.runtime :as runtime]
            ;; Live execution streaming
            [ai.obney.orc.orc-service.core.streaming :as streaming]
            [ai.obney.orc.orc-service.core.telemetry-exporter :as telemetry-exporter]
            [ai.obney.orc.orc-service.interface.stream-schemas :as stream-schemas]
            ;; DSL for workflow building
            [ai.obney.orc.orc-service.core.dsl :as dsl]
            ;; Resolving blackboard values from the canonical write log
            [ai.obney.orc.orc-service.core.value-log :as value-log]
            [ai.obney.orc.orc-service.core.value-storage :as value-storage]
            ;; WS-2a: the orc block-signal primitive (opaque payload)
            [ai.obney.orc.orc-service.core.block :as block]))

;; =============================================================================
;; Read Models
;; =============================================================================

;; =============================================================================
;; WS-2a — Block signal primitive (engine)
;;
;; A harness raises (block! opaque-payload) from a leaf when a turn must pause
;; (e.g. a gated tool call needs permission). The engine recognizes it via
;; blocking-condition?, completes the node/tick :blocked (so the parent deref
;; returns immediately), and propagates :blocked + the payload to the caller's
;; result. orc NEVER interprets the payload — orc-sessions owns its meaning.
;; =============================================================================
(def block! block/block!)
(def blocking-condition? block/blocking-condition?)
(def block-payload block/block-payload)
(def canonical-content-bytes value-storage/canonical-content-bytes)
(def canonical-content-hash value-storage/canonical-content-hash)

;; Failure-isolated durable-event export
(def start-telemetry-exporter! telemetry-exporter/start!)
(def telemetry-exporter-stats telemetry-exporter/stats)
(def stop-telemetry-exporter! telemetry-exporter/stop!)

;; Sheet functions
(def get-sheet rm/get-sheet)
(def get-sheets-all rm/get-sheets-all)
(def get-sheet-by-name rm/get-sheet-by-name)

;; Node functions
(def get-node rm/get-node)
(def get-nodes-for-sheet rm/get-nodes-for-sheet)
(def get-nodes-by-id rm/get-nodes-by-id)
(def get-root-node rm/get-root-node)
(def get-children rm/get-children)
(def get-descendants rm/get-descendants)

;; Blackboard functions
(def get-blackboard-for-sheet rm/get-blackboard-for-sheet)
(def get-blackboard-by-key rm/get-blackboard-by-key)

;; Judge functions (Gap-1: per-event evaluator runtime reads these)
(def get-judges rm/get-judges)
(def get-judge rm/get-judge)

;; Tick functions
(def get-tick rm/get-tick)
(defn get-tick-blackboard
  "Return the public tick blackboard with canonical values hydrated from the
   execution value log. The underlying cached projection remains metadata-only."
  [ctx tick-id]
  (let [metadata (rm/get-tick-blackboard ctx tick-id)
        values (when (seq metadata)
                 (value-log/resolve-values
                  ctx (:tenant-id ctx) tick-id metadata nil))]
    (reduce-kv (fn [blackboard k value]
                 (assoc-in blackboard [k :value] value))
               metadata
               (or values {}))))
(def get-tick-execution-context rm/get-tick-execution-context)
(def effective-max-ticks todo-processors/effective-max-ticks)

;; Version functions
(def get-versions-for-sheet rm/get-versions-for-sheet)
(def get-version rm/get-version)
(def get-latest-version rm/get-latest-version)
(def get-stash rm/get-stash)

;; Tree metadata functions
(def get-tree-metadata rm/get-tree-metadata)
(def get-all-tree-metadata rm/get-all-tree-metadata)
(def find-trees-by-problem-type rm/find-trees-by-problem-type)

;; Rolling metrics functions
(def get-node-rolling-metrics rm/get-node-rolling-metrics)
(def get-tree-rolling-metrics rm/get-tree-rolling-metrics)
;; C-2a-2: cross-sheet rolling metrics for the Living Description system.
(def get-node-type-metrics rm/get-node-type-metrics)
(def get-tree-fingerprint-metrics rm/get-tree-fingerprint-metrics)

;; =============================================================================
;; Value log — resolving blackboard VALUES from the write log
;;
;; :sheet/execution-value-written is the canonical record of every blackboard
;; write; lifecycle and trace events record only shape (:write-keys, :read-keys,
;; profiles). These turn those events back into values, with the attribution
;; needed to answer "what did THIS node execution write" rather than "what does
;; this key hold now" — the two differ whenever a key is written more than once
;; or a map-each runs the same child node against several items.
;; =============================================================================

(def value-log-exec-context value-log/exec-context)
(def value-log-execution-key value-log/execution-key)
(def value-log-writes-for value-log/writes-for)
(def value-log-latest-values value-log/latest-values)
(def value-log-input-seeds-by-iteration value-log/input-seeds-by-iteration)
(def value-log-read-tick-events value-log/read-tick-events)
;; Resolve the VALUES behind raw projection metadata: fill/return values for
;; the given keys from the write log. The public get-tick-blackboard wrapper
;; above already hydrates each entry's :value.
(def value-log-resolve-values value-log/resolve-values)
;; Resolve a single {:tick-id :event-id} write reference to its value, following
;; cross-tick :sheet/execution-value-referenced chains. This is the canonical
;; way to rehydrate a read from the source ref a node recorded on its
;; completion event (:read-sources) — it spans nested ticks, unlike a bare
;; per-tick event-id index.
(def value-log-resolve-source value-log/resolve-source)
(def value-log-resolve-reads value-log/resolve-reads)
(def value-log-resolve-writes value-log/resolve-writes)

;; =============================================================================
;; Synchronous Execution
;; =============================================================================

(def execute
  "Execute a sheet (behavior tree) with inputs and return outputs.

   This is a synchronous, blocking call that:
   1. Creates an isolated execution context (doesn't mutate sheet's blackboard)
   2. Runs the tree to completion
   3. Returns output values
   4. Supports execution mode (draft/published)

   Args:
     context - Map with :event-store and optional :llm-provider
     sheet-id - UUID of the sheet to execute
     inputs - Map of blackboard key -> value for initial inputs

   Options:
     :timeout-ms - Max execution time in ms (default 300000 = 5 minutes)
     :use-version - Specific version number to execute (overrides execution-mode)
     :force-draft - Force draft execution even if execution-mode is :published
     :correlation-id - Optional UUID grouping independent roots and all their
                       descendants into one caller-defined operation. Overrides
                       :orc/correlation-id in context.

   Returns:
     {:status :success | :failure | :timeout
      :outputs {\"key\" value ...}
      :duration-ms 1234
      :error string?
      :executed-version int?}  ;; Present if published version was used

   Example:
     (sheet/execute ctx sheet-id {\"student-id\" student-id} :timeout-ms 60000)
     (sheet/execute ctx sheet-id inputs :use-version 2)  ;; Execute specific version"
  runtime/execute)

(def resume-in-progress!
  "Resume abandoned leaf frontiers after processors restart against the same
   durable event store. Repeated calls are idempotent."
  runtime/resume-in-progress!)

;; =============================================================================
;; Live Streaming (ephemeral observation layer — see docs/STREAMING.md)
;; =============================================================================

(def subscribe-execution
  "Subscribe to the live event stream for a tick-id and every child tick
   spawned under it (RLM Phase 2 trees, delegate nodes). Call BEFORE
   dispatching the tick (tick-id is caller-suppliable on execute).

   (subscribe-execution context tick-id & {:keys [include-values? buffer ttl-ms]})
   => {:events-ch <chan of :orc.stream/* envelopes> :tick-id uuid :close! fn}

   Envelopes carry a strictly monotonic :seq per subscription; a gap means
   the consumer fell behind the sliding buffer and lost events (everything
   durable is recoverable from the event store by [:tick tick-id]).
   See interface.stream-schemas/stream-envelope for the full taxonomy."
  streaming/subscribe-execution)

(def execute-stream
  "Non-blocking streamed execution: subscribe + dispatch in one call.

   (execute-stream context sheet-id inputs & opts)
   => {:tick-id uuid
       :events-ch <chan of envelopes, closes after :stream-closed>
       :close!   (fn [])
       :result   <promise of the exact `execute` return map>}

   Accepts every `execute` option plus :include-values? :buffer :ttl-ms."
  streaming/execute-stream)

(def cancel!
  "Cancel a running tick and any known child ticks. Best-effort: the engine
   stops progressing but in-flight LLM HTTP calls run to completion.
   Blocking callers unblock with {:status :failure :cancelled? true}; live
   streams end with :tick-cancelled then :stream-closed {:reason :cancelled}.

   (cancel! context tick-id) => {:cancelled [tick-ids]} | anomaly map"
  streaming/cancel!)

(def stream-envelope-schema
  "Malli schema (multi-dispatch on :orc.stream/type) for every envelope a
   subscription can deliver. For consumer-side validation/codegen."
  stream-schemas/stream-envelope)

(def emit-stream!
  "Push an ephemeral progress envelope for tick-id into every covering
   subscription (root + linked child ticks). No-op when nobody is
   subscribed; never blocks. The map must carry :orc.stream/type — the hub
   stamps :seq/:ts/:root-tick-id/:tick-id.

   (emit-stream! tick-id {:orc.stream/type :progress ...})

   A long-lived :code node that makes durable progress via STORE events (but
   emits no stream envelopes) can call this so the PW-1 progress watchdog SEES
   its progress and does not false-cancel it as a stall. The node reaches its
   tick-id off the ctx the executor threads (`(:tick-id ctx)`)."
  streaming/emit!)

;; =============================================================================
;; Workflow DSL
;; =============================================================================

;; Node builders
(def llm dsl/llm)
(def code dsl/code)
(def condition dsl/condition)
(def llm-condition dsl/llm-condition)
(def sequence dsl/sequence)
(def fallback dsl/fallback)
(def parallel dsl/parallel)
(def map-each dsl/map-each)
(def repl-researcher dsl/repl-researcher)
(def delegate dsl/delegate)

;; Schema builder
(def blackboard dsl/blackboard)

;; Judges builder
(def judges dsl/judges)

;; Workflow definition
(def workflow dsl/workflow)

;; Build functions
(def build-workflow! dsl/build-workflow!)
(def build-workflow!! dsl/build-workflow!!)
(def sheet-id-for-name dsl/sheet-id-for-name)

;; Utilities
(def print-tree dsl/print-tree)
(def describe-workflow dsl/describe-workflow)

;; Export/Import
(def export-sheet dsl/export-sheet)
(def export-to-dsl dsl/export-to-dsl)
(def save-sheet-as-dsl! dsl/save-sheet-as-dsl!)
(def import-sheet dsl/import-sheet)
(def save-sheet! dsl/save-sheet!)
(def load-sheet! dsl/load-sheet!)
(def save-all-sheets! dsl/save-all-sheets!)
(def load-all-sheets! dsl/load-all-sheets!)

;; =============================================================================
;; GEPA Integration (Native Clojure - no Python required)
;; =============================================================================

;; GEPA prompt optimization is available via the native Clojure implementation:
;;
;;   (require '[ai.obney.orc.gepa.interface :as gepa])
;;   (gepa/optimize! ctx
;;     {:sheet-id sheet-id
;;      :trainset trainset
;;      :valset valset
;;      :metric-fn (gepa/make-exact-match-metric "answer")
;;      :config {:max-metric-calls 50}
;;      :block? true})
;;
;; See: components/gepa/
;; See: development/src/gepa_training_demo.clj for full examples
