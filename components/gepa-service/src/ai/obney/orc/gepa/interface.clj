(ns ai.obney.orc.gepa.interface
  "Public API for GEPA, the reflective prompt optimizer.

   A GEPA run is a set of ORC workflows: an evaluation workflow grades one
   example, a round workflow evaluates the parent on a training minibatch,
   proposes a new instruction with a model step, and evaluates the child, and
   an optimization workflow runs the rounds until the budget is spent. The run
   is a durable ORC execution, so a process that dies resumes it from the last
   recorded step. Candidate selection, minibatch sampling and the merge match
   the Python gepa 0.1.4 library for a seed.

   ## Quick Start

   ```clojure
   (require '[ai.obney.orc.gepa.interface :as gepa])

   ;; Blocking optimization (REPL use)
   (gepa/optimize! ctx
     {:sheet-id my-sheet-id
      :trainset [{\"question\" \"What is 2+2?\" \"answer\" \"4\"}]
      :valset [{\"question\" \"What is 3*3?\" \"answer\" \"9\"}]
      :metric-fn (gepa/make-exact-match-metric \"answer\")
      :config {:max-metric-calls 50}
      :block? true})
   ;; => {:status :completed :best-candidate {...} :best-score 0.85}

   ;; Async optimization (background jobs)
   (def opt-id (:optimization-id
     (gepa/optimize! ctx {:sheet-id ... :trainset ... :valset ... :metric-fn ...})))
   (gepa/get-progress ctx opt-id)
   (gepa/get-best-candidate ctx opt-id)
   ```

   ## Grading

   Any score+feedback function grades: a custom function, a custom judge, a
   decision model, or the built-in judge workflows through `:judges`.

   ## Configuration Options (`:config`)

   | Option | Default | Description |
   |--------|---------|-------------|
   | :max-metric-calls | 50 | Budget for graded example runs |
   | :reflection-minibatch-size | 3 | Training examples a round reflects on |
   | :seed | 0 | Seed of the library's random choices |
   | :use-merge | false | Merge two programs through a common ancestor |
   | :max-merge-invocations | 5 | Merges a run may attempt |
   | :val-overlap-floor | 5 | Minimum shared validation examples for a merge |
   | :skip-perfect-score | true | Skip a round whose parent is perfect on its minibatch |
   | :reflection-prompt-template | library default | Reflection prompt, one for all components or a map |
   | :max-reflection-tokens | nil | Token budget of the proposal steps |
   | :parallel | engine default | Example runs evaluated at once |"
  (:require [ai.obney.orc.gepa.core.commands :as commands]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.periodic-tasks]
            [ai.obney.orc.gepa.core.queries :as queries]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.gepa.core.todo-processors :as todo]
            [ai.obney.orc.integrations.interface :as integrations]))

(integrations/register-code-functions!
  :gepa
  {'ai.obney.orc.gepa.core.todo-processors/tree-unpack #'todo/tree-unpack
   'ai.obney.orc.gepa.core.todo-processors/tree-grade #'todo/tree-grade
   'ai.obney.orc.gepa.core.todo-processors/tree-judge-evidence #'todo/tree-judge-evidence
   'ai.obney.orc.gepa.core.todo-processors/tree-judge-grade #'todo/tree-judge-grade
   'ai.obney.orc.gepa.core.todo-processors/tree-judge-attempt #'todo/tree-judge-attempt
   'ai.obney.orc.gepa.core.todo-processors/tree-judge-exhausted #'todo/tree-judge-exhausted
   'ai.obney.orc.gepa.core.todo-processors/tree-record-seed #'todo/tree-record-seed
   'ai.obney.orc.gepa.core.todo-processors/tree-carry-begin #'todo/tree-carry-begin
   'ai.obney.orc.gepa.core.todo-processors/tree-carry-record #'todo/tree-carry-record
   'ai.obney.orc.gepa.core.todo-processors/tree-account #'todo/tree-account
   'ai.obney.orc.gepa.core.todo-processors/tree-complete #'todo/tree-complete
   'ai.obney.orc.gepa.core.todo-processors/tree-begin #'todo/tree-begin
   'ai.obney.orc.gepa.core.todo-processors/tree-reflect #'todo/tree-reflect
   'ai.obney.orc.gepa.core.todo-processors/tree-child #'todo/tree-child
   'ai.obney.orc.gepa.core.todo-processors/tree-decide #'todo/tree-decide
   'ai.obney.orc.gepa.core.todo-processors/tree-record-valset #'todo/tree-record-valset
   'ai.obney.orc.gepa.core.todo-processors/tree-settle-attempt #'todo/tree-settle-attempt
   'ai.obney.orc.gepa.core.todo-processors/tree-settle-skip #'todo/tree-settle-skip
   'ai.obney.orc.gepa.core.todo-processors/tree-merge-child #'todo/tree-merge-child
   'ai.obney.orc.gepa.core.todo-processors/tree-decide-merge #'todo/tree-decide-merge
   'ai.obney.orc.gepa.core.todo-processors/tree-settle-merge #'todo/tree-settle-merge
   'ai.obney.orc.gepa.core.todo-processors/tree-select-component #'todo/tree-select-component
   'ai.obney.orc.gepa.core.todo-processors/tree-mark-proposed #'todo/tree-mark-proposed
   'ai.obney.orc.gepa.core.logic/judge-inputs #'logic/judge-inputs
   'ai.obney.orc.gepa.core.logic/judge-rubric #'logic/judge-rubric
   'ai.obney.orc.gepa.core.logic/judge-score #'logic/judge-score
   'ai.obney.orc.gepa.core.logic/mark-skipped #'logic/mark-skipped})

;; =============================================================================
;; Reflection Prompt Templates
;; =============================================================================

(def python-gepa-prompt-template
  "The reflection prompt of Python GEPA's InstructionProposalSignature, which a
   run uses when `:reflection-prompt-template` is not given. Fill-ins are
   <curr_param> and <side_info>."
  logic/python-gepa-prompt-template)

(def general-rules-prompt-template
  "Optional reflection prompt: GEPA's default template plus three sentences that
   ask for general rules instead of copied example texts. Pass it as
   `:reflection-prompt-template`; nothing selects it by default."
  logic/general-rules-prompt-template)

;; =============================================================================
;; Metric Functions
;; =============================================================================

(defn make-exact-match-metric
  "Create a metric function that checks for exact match on a key.

   Usage:
   (make-exact-match-metric \"answer\")
   ;; Returns 1.0 if output[\"answer\"] == expected[\"answer\"], else 0.0"
  [output-key]
  (logic/make-exact-match-metric output-key))

(defn make-contains-metric
  "Create a metric function that checks if output contains expected.

   Usage:
   (make-contains-metric \"answer\")
   ;; Returns 1.0 if expected is substring of output, else 0.0"
  [output-key]
  (logic/make-contains-metric output-key))

(defn make-judge-metric
  "Name a metric that grades with the built-in judge workflows.

   Usage:
   (make-judge-metric {:grounding 0.35
                       :completeness 0.25
                       :instruction-following 0.25
                       :reasoning 0.15})

   Passed as :metric-fn, the optimization grades each example run with the
   judge workflows as steps of its own workflows. The result is a function only
   in name: it grades inside an optimization."
  [judge-weights]
  (logic/make-judge-metric judge-weights))

(def register-metric!
  "Restore a custom metric by its persisted tenant-scoped identity and revision."
  logic/register!)

;; =============================================================================
;; Optimization
;; =============================================================================

(defn optimize!
  "Start a GEPA optimization run: the evaluation, round and optimization
   workflows of the target, started as a durable ORC execution.

   Arguments:
   - context: Grain context with :event-store, :command-processor, etc.
   - opts: Optimization options
     - :sheet-id - UUID of the workflow to optimize
     - :trainset - Vector of training examples (the minibatches reflection draws)
     - :valset - Vector of validation examples (what candidates are scored on)
     - :metric-fn - Scoring function (fn [example output] -> number or
                    {:score 0.0-1.0 :feedback string}). Give it a stable
                    :metric-id so a restarted process finds it again.
     - :judges - Alternative: grade with the built-in judge workflows,
                 {:grounding 0.35 ...}, or {:weights {:grounding 0.35 ...}
                 :task \"...\" :model \"...\" :output-mode :marker}. :model is the
                 model every judge runs on; :output-mode is the request mode
                 every judge asks in, :json-schema (strict), :function-calling
                 or :marker, and absent asks the way any model step does.
                 Whether a mode other than the default works better
                 depends on the model; test it on yours.
     - :config - GEPA options (see this namespace's docstring)
     - :inherit-from-previous - Continue the latest completed run of the
                                workflow (default true)
     - :inherit-from - Continue the named optimization instead
     - :block? - If true, block until the run settles (default false)
     - :timeout-ms - Longest wait when blocking (default 300000)

   Returns (async, :block? false):
   {:optimization-id uuid
    :status :running
    :config merged-config
    :continues uuid, only for a run that continues another}

   Returns (sync, :block? true):
   {:optimization-id uuid
    :status :completed | :failed | :timeout
    :best-candidate {:instructions {...} :score double :candidate-id uuid}
    :best-score double
    :improvement double
    :duration-ms int}

   An anomaly is returned for a refused call: a workflow with no model step, an
   invalid configuration, a run that cannot be continued, or the :runtime
   option, which is not supported because every optimization runs as workflows.

   Example:
   ```clojure
   ;; Async (returns immediately)
   (optimize! ctx {:sheet-id id :trainset train :valset data :metric-fn metric})

   ;; Sync (blocks until done)
   (optimize! ctx {:sheet-id id
                   :trainset train
                   :valset data
                   :metric-fn (make-exact-match-metric \"answer\")
                   :block? true})
   ```"
  [context opts]
  (commands/optimize! context opts))

(defn resume!
  "Resume a GEPA run from its recorded boundary. The run is an ordinary durable
   ORC execution, so ORC's recovery resumes its abandoned steps; a run recorded
   but never started is started, and a run whose root ended without completing
   the optimization records the failure. Safe to call repeatedly or after
   process reconstruction: command guards and terminal events remain
   authoritative, and a step that completed never runs again.

   The result also reports `:reflection-tokens-used`, the tokens recorded by
   the optimization's proposal steps."
  [ctx optimization-id]
  (todo/resume! ctx optimization-id))

(defn apply-winner!
  "Apply a completed optimization winner to the workflow draft and publish a
   new immutable version. `source-version` is mandatory: optimization
   provenance must never silently follow a moving latest-version pointer.

   Returns the source/target fingerprints and version identities."
  [ctx optimization-id source-version]
  (commands/apply-winner! ctx optimization-id source-version))

;; =============================================================================
;; Queries
;; =============================================================================

(defn get-progress
  "Get progress of an optimization run.

   Returns:
   {:optimization-id uuid
    :status :running | :completed | :failed
    :progress-percentage 0-100
    :metric-calls {:used n :reserved n :available n :budget m}
    :reflection-tokens {:used n :budget m-or-nil}
    :candidates {:total n :evaluated m}
    :frontier {:size n :instances-covered m}
    :best-score double
    :best-candidate-id uuid
    :continues uuid, only for a run that continues another}

   `:reflection-tokens :used` is the tokens of the proposal steps the run
   recorded."
  [context optimization-id]
  (queries/get-progress context optimization-id))

(defn get-best-candidate
  "Get the best evaluated candidate: the highest mean validation score, the
   earliest created on a tie. Returns the candidate map, or nil when no
   candidate was evaluated."
  [context optimization-id]
  (rm/get-best-candidate context optimization-id))

(defn get-population
  "Get all candidates in an optimization.

   Returns:
   {:optimization-id uuid
    :candidates [{:candidate-id :instructions :parent-ids :generation
                  :aggregate-score :scores :status} ...]
    :total int
    :evaluated int
    :total-metric-calls int}"
  [context optimization-id]
  (queries/get-population context optimization-id))

(defn get-pareto-frontier
  "Get the Pareto frontier candidates.

   Returns:
   {:optimization-id uuid
    :frontier-size int
    :members [candidate-maps]
    :max-scores {instance-idx -> score}
    :best-at {instance-idx -> #{candidate-ids}}}"
  [context optimization-id]
  (queries/get-pareto-frontier context optimization-id))

(defn get-continuation
  "Get what an optimization continued: the run it continued, the runtime that
   recorded that run, the recorded scores it reused and those that could not be
   identified and were evaluated again, the candidates, metric calls and rounds
   it carried, and the mutation and merge history an earlier runtime recorded.

   Returns:
   {:optimization-id uuid
    :continues uuid-or-nil
    :continues-runtime :tree | :legacy
    :reused-scores n
    :unidentified-scores n
    :carried-candidates n
    :carried-metric-calls n
    :carried-rounds n
    :history {:mutations [...] :merges [...]}}

   A run that continues nothing returns {:optimization-id uuid :continues nil}."
  [context optimization-id]
  (queries/get-continuation context optimization-id))

(defn get-optimization-summary
  "Get an optimization's summary: status, configuration, metric descriptor,
   best candidate and score, candidate count and metric calls spent. Nil when
   the run is not found."
  [ctx optimization-id]
  (rm/get-optimization-summary ctx optimization-id))

(defn list-optimizations
  "List optimization runs.

   Options:
   - :sheet-id - Filter by target workflow
   - :status - Filter by :running, :completed, or :failed
   - :limit - Max results (default 20)

   Returns:
   {:optimizations [{:optimization-id ... :status ...}]
    :total int}"
  [context & options]
  (apply queries/list-optimizations context options))

(defn get-previous-optimizations
  "Get previous completed optimization runs of the same workflow, most recent
   first.

   Options:
   - :limit - Max number of previous runs (default 5)"
  [ctx sheet-id & options]
  (apply queries/get-previous-optimizations ctx sheet-id options))
