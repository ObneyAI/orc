# ORC DSL Reference

> **If you're new to ORC**, start at [GETTING-STARTED.md](GETTING-STARTED.md). This is the complete DSL reference. The [Core Concepts section](#core-concepts) is the newcomer entry point; everything after that is advanced reference material.

A comprehensive reference for building AI workflows with the ORC behavior tree DSL.

## Table of Contents

1. [Introduction](#introduction)
2. [Quick Start](#quick-start)
3. [Core Concepts](#core-concepts)
4. [Node Reference](#node-reference)
5. [Complete Tutorial: CRM Lead Qualification System](#complete-tutorial-crm-lead-qualification-system)
6. [Advanced Patterns](#advanced-patterns)
7. [Tracing & GEPA Primitives](#tracing--gepa-primitives)
8. [API Reference](#api-reference)
9. [Best Practices](#best-practices)

---

## Introduction

### What is ORC?

ORC is a behavior tree framework for building AI-powered workflows in Clojure. It provides:

- **Declarative workflow definition** - Define complex AI pipelines as data structures
- **Composable nodes** - Build complex behaviors from simple building blocks
- **Observable execution** - Every step is logged, traceable, and auditable
- **Event sourcing** - Full history of workflow changes and executions
- **Deterministic identity** - Workflow and node IDs are stable across rebuilds

### Why Use a DSL?

The ORC DSL offers several advantages over imperative code:

1. **Readability** - Workflow structure is immediately visible
2. **Composability** - Nodes can be nested and reused
3. **Testability** - Each node can be tested in isolation
4. **Observability** - Built-in tracing and debugging
5. **Version control** - Workflows can be exported, diffed, and versioned
6. **Hot reloading** - Rebuild workflows without restarting the system

---

## Quick Start

### Minimal Workflow Example

```clojure
(ns my-app.workflows
  (:require [ai.obney.orc.orc-service.interface :as sheet]))

;; Define a simple workflow
(def hello-workflow
  (sheet/workflow "hello-world"
    (sheet/blackboard
      {:input-name :string
       :greeting :string})

    (sheet/llm "generate-greeting"
      :model "google/gemini-2.0-flash-001"
      :instruction "Generate a friendly greeting for the given name."
      :reads [:input-name]
      :writes [:greeting])))

;; Build and execute
(defn run-hello [ctx name]
  (let [sheet-id (sheet/build-workflow! ctx hello-workflow)]
    (sheet/execute ctx sheet-id {:input-name name})))
```

### Running a Workflow

```clojure
;; 1. Start your REPL and load the context (see repl_stuff.clj)
;; 2. Build the workflow
(def sheet-id (sheet/build-workflow! ctx my-workflow))

;; 3. Execute with inputs
(def result (sheet/execute ctx sheet-id {:input-key "value"}))

;; 4. Check the outputs
(:outputs result)  ;; => {:output-key "result value"}
(:status result)   ;; => :success or :failure

;; Optional: Set LLM call budget (safety net for runaway workflows)
(def result (sheet/execute ctx sheet-id {:input-key "value"}
                           :llm-call-budget 50))
```

#### Running with an instruction map

`sheet/execute` takes an optional `:instructions` map from model node name (text, as authored in the DSL) to instruction text. Each named `llm` step, `llm-decision` and `llm-condition` runs with the mapped instruction in place of its authored one, for that run only. Nodes the map does not name keep their authored instruction. The stored workflow and its published versions do not change, so a later run without a map uses the authored text.

```clojure
(sheet/execute ctx sheet-id {:question "What is 6 x 7?"}
               :instructions {"answer" "Answer in one word."
                              "check"  "Is the answer a number?"})
```

An entry that names no model step, model decision or model-backed condition of the workflow (a `code` step, a `repl-researcher`, or a name the workflow does not have), or whose instruction is not text or is blank, refuses the run before any node executes. The error message names every bad entry. A researcher's instruction is not part of the map.

The run's `:sheet/tree-tick-started` event records the map. `:sheet/node-trace-detail` reports `:instruction {:text "..." :source :run-map}` for a node that ran with a mapped instruction and `:source :authored` for one that ran with its authored instruction. A run resumed after a crash (`sheet/resume-in-progress!`) applies the map recorded on its start event. `sheet/execute-stream` takes the same option.

---

## Core Concepts

> **Newcomer entry point — start here.** Lines 90–135 cover the essential mental model (blackboard, nodes, execution). Everything from [Node Reference](#node-reference) onward is advanced reference material.

### Blackboard

The **blackboard** is shared state that nodes read from and write to. It's defined as a map of key names to [Malli](https://github.com/metosin/malli) schemas:

```clojure
(sheet/blackboard
  {:input-text :string                          ;; Simple type
   :word-count :int                             ;; Integer
   :items [:vector :string]                     ;; Vector of strings
   :scores [:vector [:map [:name :string]       ;; Vector of maps
                          [:score :double]]]
   :config [:map [:mode :keyword]]})             ;; Explicit map shape
```

**Key rules:**
- All node inputs/outputs must be declared in the blackboard
- Unconstrained schemas are forbidden at every nesting depth: `:any`, `:some` (bare or with properties),
  standalone or fieldless maps, and collections without a specific item/value
  schema. Use the most specific schema that expresses the value's intent.
- Keys are keywords at runtime (matching schema definition)
- Schema validation is optional but recommended

### Nodes

Nodes are the building blocks of workflows. There are two categories:

**Control Nodes** (orchestrate execution):
- `sequence` - Run children in order
- `parallel` - Run children concurrently
- `fallback` - Try alternatives until one succeeds
- `map-each` - Iterate over a collection

**Leaf Nodes** (perform work):
- `llm` - Call an LLM with a prompt
- `code` - Execute a Clojure function
- `condition` - Check a boolean expression
- `llm-condition` - Use LLM for yes/no decisions
- `llm-decision` - Ask a model (chat or native decision model) a boolean or enum question and write the answer
- `tool` - Call one authored tool with arguments from the blackboard

### Execution Model

<p align="center"><img src="media/run-knowledge-work.gif" alt="An ORC tree ticking with a live blackboard" width="760"></p>
<p align="center"><sub>A tick walks the tree; every node reads and writes declared blackboard keys. <i>Illustrative workload, real node kinds.</i></sub></p>

1. **Build phase** - Workflow definition is stored in the event store
2. **Execute phase** - Engine traverses the tree, running nodes
3. **Success/Failure** - Each node returns success or failure
4. **Blackboard updates** - Nodes write results to the blackboard

---

## Node Reference

### sequence

Execute children in order. Fails immediately if any child fails.

```clojure
(sheet/sequence "main-flow"
  (sheet/code "step-1" ...)
  (sheet/llm "step-2" ...)
  (sheet/code "step-3" ...))
```

**Behavior:**
- Executes children left-to-right
- If a child fails, stops and returns failure
- If all children succeed, returns success

### parallel

Execute children concurrently with configurable success/failure policies.

```clojure
;; Default: all must succeed, any can fail
(sheet/parallel "concurrent-tasks"
  (sheet/llm "task-a" ...)
  (sheet/llm "task-b" ...)
  (sheet/llm "task-c" ...))

;; Custom policies
(sheet/parallel "scoring"
  {:success-policy :all      ;; :all, :any, or :majority
   :failure-policy :any}     ;; :any or :all
  (sheet/llm "score-1" ...)
  (sheet/llm "score-2" ...)
  (sheet/llm "score-3" ...))
```

**Success policies:**
- `:all` (default) - All children must succeed
- `:any` - At least one child must succeed
- `:majority` - More than half must succeed

**Failure policies:**
- `:any` (default) - Fail if any child fails
- `:all` - Only fail if all children fail

### fallback

Try children in order until one succeeds. Also known as "selector" in behavior tree terminology.

```clojure
(sheet/fallback "with-fallback"
  ;; Try the preferred approach first
  (sheet/sequence "preferred-path"
    (sheet/condition "check-available"
      :check {:key :premium-api :op :equals :value true})
    (sheet/llm "use-premium" ...))

  ;; Fall back to alternative
  (sheet/llm "use-standard" ...))
```

**Behavior:**
- Tries children left-to-right
- If a child succeeds, stops and returns success
- If a child fails, tries the next one
- If all children fail, returns failure

**Common pattern: condition + action**
```clojure
(sheet/fallback "conditional-branch"
  ;; Branch 1: If condition is true, do action
  (sheet/sequence "if-branch"
    (sheet/condition "check-condition" ...)
    (sheet/llm "then-action" ...))

  ;; Branch 2: Else (always runs if condition failed)
  (sheet/llm "else-action" ...))
```

### map-each

Iterate over a collection, executing children for each item.

```clojure
(sheet/map-each "process-items"
  :from :items               ;; Source collection key
  :as :current-item          ;; Key for current item
  :into :processed-items     ;; Output collection key
  :parallel 5                ;; Max concurrent (default 1)

  ;; Children run for each item
  (sheet/sequence "item-pipeline"
    (sheet/llm "analyze" ...)
    (sheet/code "transform" ...)))
```

**Parameters:**
- `:from` - Blackboard key containing the input collection
- `:as` - Blackboard key where current item is placed
- `:into` - Blackboard key where results are collected
- `:parallel` - Max concurrent executions (1 = sequential)

**Output aggregation:**
Results are collected into a vector in the same order as inputs.

### llm

Execute an LLM call with structured input/output.

```clojure
(sheet/llm "generate-summary"
  :model "google/gemini-2.5-flash"
  :instruction "Analyze this data and provide:
- summary: Brief overview (2-3 sentences)
- keyPoints: List of 3-5 key takeaways
- sentiment: Overall tone (positive/negative/neutral)"
  :reads [:input-data :context]
  :writes [:analysis]
  :retry {:max-attempts 3 :backoff-ms [100 500 1000]})
```

**Parameters:**
- `:model` - OpenRouter model ID (e.g., "google/gemini-2.5-flash", "openai/gpt-4o")
- `:instruction` - Prompt sent to the LLM
- `:reads` - Blackboard keys to include as context
- `:writes` - Blackboard keys to write results to
- `:retry` - Optional retry configuration. A step retries a temporary transport
  failure (a rate limit, a timeout, a dropped connection or a server error) within
  its budget. A permanent refusal (an invalid request, failed authentication or
  permission, an unknown model or endpoint, an exhausted quota or a content filter)
  ends the call on its first attempt with the provider's reason. A reply that does
  not parse or fails its contract is retried either way.
- `:options` - Optional provider/executor controls. With no request mode
  named, an OpenRouter node uses strict structured output (a `response_format`
  JSON schema) when its declared contract compiles, and marker mode otherwise;
  the mode is chosen before the request and recorded in the node's model
  profile. `{:output-mode :marker}` (or `{:use-function-calling? false}`)
  selects marker mode, `{:output-mode :json-schema}` forces strict mode, and a
  provider registration may set `:output-mode` for all its nodes. A node that
  streams fields uses the same mode as any other node. A map in the node's
  reply contract with no `:closed` property is closed by ORC, and so is a map
  marked `{:closed true}`: an extra key in either is a contract miss. A map
  marked `{:closed false}` admits extra keys when the reply arrives, while the
  strict request still lists exactly its declared keys. Values from tools,
  code leaves and application inputs keep the author's schema. A strict request that the provider
  refuses fails with a transport failure whose message states the provider's
  own reason (for example Haiku's limit of sixteen nullable-union parameters)
  and the remedy: use a model that accepts the reply contract, or set
  `:output-mode :marker`. The evidence under `:provider-evidence :transport
  :provider-error` keeps the reason; when the provider gives none, the message
  names both possible causes. Use
  `{:use-function-calling? true}` to request tool-backed structured output and
  add `:force-tool-choice? true` when the provider must call ORC's generated
  `submit_response` tool. Forced choice is opt-in because provider/schema
  compatibility varies.
  Two optional controls apply when a node reuses its instruction across calls.
  With both absent or false, request layout stays unchanged.
  `:prompt-cache? true` places a nonblank instruction in its own text part with
  `cache_control {:type "ephemeral"}`, before the input guide, values and images.
  This applies to function-calling and strict JSON requests. Marker prompts keep
  their layout and end with the output requirements: every output marker in
  declared order, a format note beside each field whose value is JSON, an
  integer, a number, a boolean or an enum value, then the completed marker. Blank or absent instructions do not create an empty
  cacheable message part.
  `:generic-tool-description? true` applies to function calling: it replaces the
  duplicate instruction in `submit_response`'s description with a generic
  description. The message retains the instruction; output schemas and their
  field descriptions stay unchanged. ORC consumes both flags before transport.

  Cache support, minimum prefix size, lifetime and actual savings depend on the
  provider and model. Inspect the serialized request and provider usage rather
  than assuming a marker guarantees a cache hit. The pinned OpenRouter adapter
  preserves the message marker but drops the tool-level marker that ORC also
  constructs. The original provider experiment used the message breakpoint;
  tool-level cache control is not an established transport capability.

**Structured Output:**

Simply describe the fields you want in your instruction. The framework automatically handles structured output extraction (via function calling or fallback mechanisms):

```clojure
:instruction "Analyze the lead and provide a qualification assessment.

Provide these fields:
- score: Number 0-100
- qualified: Boolean
- reason: Brief explanation"
:writes [:lead-assessment]
```

The response is automatically parsed and stored to the specified blackboard key.

When structured output fails, the node remains `:failure` and its trace carries
an optional machine-readable `:failure-kind`. Current structured failure kinds
are `:transport-failure`, `:missing-forced-tool-call`,
`:tool-call-parsing-failed`, `:schema-validation-failed`,
`:empty-provider-response`, `:provider-finish-error` (the provider itself
finished the response with an error), and `:reply-truncated` (the reply ended at
the provider's length limit before any declared field was produced; the message
names `:max-tokens` and any hidden-reasoning tokens). The accompanying `:provider-evidence` is a
sanitized allowlist containing available provider/model identity, response ID,
finish reason, the provider's native finish detail when reported, tool-call presence/name, usage, and `:output-truncated?`. It never
contains tool arguments or an arbitrary raw provider envelope.

Use `:sheet/node-trace-detail` with the failed node's `:trace-instance-id` to
retrieve these fields. Existing successful outputs and metadata are unchanged.

### code

Execute a Clojure function.

```clojure
(sheet/code "calculate-score"
  :fn "my-app.scoring/compute-weighted-score"
  :reads [:raw-scores :weights]
  :writes [:final-score])
```

**Function signature:**

```clojure
(defn compute-weighted-score
  "Code executor functions receive a map with :inputs and return a map of outputs."
  [{:keys [inputs]}]
  (let [raw-scores (:raw-scores inputs)
        weights (:weights inputs)
        score (calculate raw-scores weights)]
    ;; Return a map of output-key -> value
    {:final-score score}))
```

**Key points:**
- `:fn` is the fully-qualified function name as a string
- Function receives `{:inputs {:key value ...}}`
- Function returns `{:output-key value ...}`
- Multiple outputs can be written from a single function
- Inputs and outputs use keyword keys

**Calling tools from a code leaf.** The function also receives `:call-tool-fn`
(`(call-tool-fn tool-name args)`). Two options govern it:

```clojure
(sheet/code "lookup-report"
  :fn "my-app.reports/lookup"
  :tool-caller-fn "my-app.gates/consumer-gate"   ; (builder blackboard context) -> call-tool-fn
  :tool-contracts {"search" {:arguments [:map {:closed true} [:query :string]]
                             :result    [:map [:hits [:vector :string]]]}}
  :reads [:query] :writes [:report])
```

- `:tool-caller-fn` names a consumer tool gate. Every tool call the leaf makes goes through it; a
  gate that cannot be resolved or built fails the node — it never falls back to the ungated caller.
  The builder's context carries `:node`, `:node-id`, `:tick-id` and `:execution-deadline-ms`.
- `:tool-contracts` are **enforced**, not just documented: arguments that violate the declared
  `:arguments` schema never reach the tool, and a result that violates `:result` is never returned
  as a value. A field supplied under two spellings (`:query` and `"query"`) is rejected. The tool
  receives, and your code sees, the original values. A contract violation is thrown as an
  `ex-info` carrying `:orc.tool/outcome` (`:invalid-arguments` / `:invalid-result`); your code may
  catch it, otherwise the node fails. The tool's own exceptions reach your code unchanged.
- Researchers (`repl-researcher`) take the same `:tool-contracts`, and they also govern the tool
  calls of the researcher's generated child trees. A researcher receives every tool failure as data
  — `{:error <safe message> :orc.tool/outcome <kind>}` — never the tool's raw exception text; a tool
  host may share a message deliberately by putting `:orc.tool/message` in its `ex-data`.

### tool

Call one tool, named when the workflow is authored, and write its result.

```clojure
(sheet/tool "find-report"
  :tool "search"                         ; required: the authored tool name
  :reads [:query]                        ; arguments: {:query <value>}
  :writes [:hits]                        ; exactly one write
  :tool-caller-fn "my-app.gates/consumer-gate"            ; optional, as for code
  :tool-contracts {"search" {:arguments [:map [:query :string]]}})  ; optional, enforced
```

- Arguments are the declared reads (keyword keys; absent reads omitted).
- The result is written to the single write key; if the result is a map holding that key, the
  value under it is written.
- Gate and contracts behave exactly as for `code`. With no tool caller available the node fails
  with an error naming the tool. A tool name chosen at run time (by a model or the blackboard) is
  never executable.
- Inside a checkpointed researcher's generated child tree, tool calls (from `code` or `tool`
  leaves) are claimed and receipted like the researcher's own inline calls: after a crash, a call
  whose effect already completed returns its recorded result instead of running again.

### condition

Static boolean check on blackboard values.

```clojure
(sheet/condition "check-premium-user"
  :check {:key :user-tier :op :equals :value "premium"})

(sheet/condition "check-high-score"
  :check {:key :score :op :gt :value 80})

(sheet/condition "check-has-data"
  :check {:key :items :op :exists})
```

**Supported operators:**
- `:equals` - Exact match
- `:not-equals` - Not equal
- `:gt` - Greater than
- `:gte` - Greater than or equal
- `:lt` - Less than
- `:lte` - Less than or equal
- `:contains` - String contains the string value
- `:exists` - The key holds a value
- `:truthy` - The value is truthy

**Behavior:**
- Returns SUCCESS if the check holds
- When the check does not hold, returns the declared failure result: FAILURE by default, or RUNNING with `:on-fail :running`
- Use with `fallback` for conditional branching

**`:on-fail`** declares the failure result. The values are `:failure` (default) and `:running`. The option and an `:on-fail` inside `:check` are the same declaration, so both placements store the same node. Two different values, or any other value (including `:success`), are refused when the workflow is built with a message naming the node and the allowed values.

**Failed-check evidence.** A failed check records the key it read, the comparison (`:op`), the expected value and a profile of the value it found, never the value itself. The run's error message names them, and `:sheet/node-trace-detail` returns them as `:check-failure` (`{:key :op :expected :found-profile}`) with the node's `:error`. A check that returns RUNNING is not a failure and records nothing extra.

**Bounded revisit loop.** `:on-fail :running` re-ticks the root, and the blackboard carries state from one tick to the next. A sequence that does one pass of work, accounts for it, and ends with the condition repeats until the accounting step writes the value the condition expects. `:max-ticks` bounds the loop: when it is exhausted the run fails with "Maximum tick budget exhausted (n)".

```clojure
(sheet/workflow "revisit"
  (sheet/blackboard {:round :int :done? :boolean})
  (sheet/sequence "loop"
    (sheet/delegate "one-pass" :target-sheet-id pass-sheet-id
      :reads [:round] :writes [:round])
    (sheet/code "account" :fn "my.app/account" :reads [:round] :writes [:done?])
    (sheet/condition "done"
      :check {:key :done? :op :equals :value true}
      :on-fail :running)))

(sheet/execute ctx sheet-id {:round 0 :done? false} :max-ticks 20)
```

### llm-condition

Use LLM to evaluate a yes/no question.

```clojure
(sheet/llm-condition "is-urgent?"
  :model "google/gemini-2.0-flash-001"
  :instruction "Is this message urgent, time-sensitive, or requiring immediate attention? Answer yes or no."
  :reads [:message-content])
```

**Parameters:**
- `:model` - OpenRouter model ID
- `:instruction` - Yes/no question for the LLM
- `:reads` - Context to evaluate

**Behavior:**
- Returns SUCCESS when the model's valid answer is true, FAILURE when it is false
- A missing or non-boolean answer, or a provider failure, is also FAILURE but carries a
  structured `:failure-kind` in `node-trace-detail`; a semantic "no" has none and records
  `:condition-answer false`
- Runs under the same execution policy as an `llm` leaf: per-node `:model`, default provider
  retry, the shared LLM-call budget and the execution deadline
- The completion records the values read, the answer, the resolved model and the usage
- Use with `fallback` for LLM-driven branching; to route on more than yes/no, or to keep the
  answer as data, use `llm-decision`

### llm-decision

Ask a bounded question and write the answer to the blackboard. Unlike `llm-condition`, a valid
answer — including `false` or a "none of these" option — is SUCCESS; ordinary `condition` guards
then route on the written key.

```clojure
(sheet/workflow "support-router"
  (sheet/blackboard
    {:request :string
     :route [:enum {:descriptions {"lookup"   "Retrieve an existing figure from a stored report."
                                   "research" "Investigate a question that needs new evidence."
                                   "clarify"  "Too ambiguous to act on; ask the user."}}
             "lookup" "research" "clarify"]})
  (sheet/sequence "main"
    (sheet/llm-decision "route"
      :instruction "Choose the operation that addresses the user's request."
      :reads [:request]
      :writes [:route]                 ; exactly one key; its schema decides the question
      :min-confidence 0.6              ; optional floor ...
      :abstain "clarify")              ; ... writes this offered option when not met
    (sheet/fallback "dispatch"
      (sheet/sequence "lookup-route"
        (sheet/condition "is-lookup" :check {:key :route :op :equals :value "lookup"})
        ...)
      ...)))
```

**The answer key's schema decides the question:**
- `:boolean` → "does this proposition hold?"
- `[:enum {:descriptions {id description}} id ...]` → "which one applies?"; every option is offered
  to the model together with its description
- `:options-from :catalog` (a declared read key holding `[{:id ... :description ...}]`) → options
  discovered at run time; the answer key may then be `:string`. Ids are kept verbatim.
- Anything else is rejected when the workflow is built.

**Banded decisions.** `:bands-from :rubric` (a declared read key holding a run-time rubric
`{:bands {1 "..." 2 "..."} :criterion "..." :stance "..."}`) makes the model choose ONE ordered band;
the integer band is written to the answer key, which must be an integer schema. The bands must be
integer-keyed, contiguous, at least two, each with a non-blank description. `:bands-from` must also
be in `:reads`, excludes `:options-from`, and rejects `:min-confidence` and `:abstain`. A chat model
is offered the bands as described string choices and its answer is checked against them locally. A
native decision model is asked for a score; the band is the uniquely most probable level, and an
exact tie selects no band (the node ends `:undecided`, and the tie is not retried). This is the node
that score-only judges run, and it works in any workflow:

```clojure
;; docs-example: banded-decision
(def support-bands
  {:criterion "How well are the claims supported by the evidence?"
   :stance "Be strict."
   :bands {1 "Unsupported facts" 2 "Partly supported facts" 3 "All facts supported"}})

(def banded
  (sheet/workflow "docs-banded-decision"
    (sheet/blackboard
     {:evidence :string
      :rubric [:map {:description "A grading rubric: ordered, described bands"}
               [:bands [:map-of :int [:maybe :string]]]
               [:criterion {:optional true} :string]
               [:stance {:optional true} :string]]
      :band :int})
    (sheet/llm-decision "grade"
      :instruction "Grade the evidence against the rubric."
      :reads [:evidence :rubric]
      :bands-from :rubric
      :writes [:band])))
```

**Parameters:** `:instruction`, `:reads`, `:writes` (one key), `:options-from`, `:bands-from`,
`:min-confidence` with `:abstain` (must be an offered option), `:model`, `:retry`, `:judges`,
`:options`.

**Behavior:**
- A valid answer is SUCCESS and is written; an answer outside the offered set, a missing answer or
  a provider failure is FAILURE with a structured `:failure-kind`, and nothing is written
- The completion event and `node-trace-detail` carry a `:decision` record: the options offered,
  the answer, whether it was set aside for abstention, and any distribution / confidence /
  probability the provider reported (never synthesised)
- With `:min-confidence`, an answer whose reported confidence is below the floor — or that reports
  none, as conversational models do — writes the `:abstain` option and records the set-aside answer
- On a conversational model the answer is requested as structured output (function calling) by
  default; set `:options {:use-function-calling? false}` to opt out
- Same execution policy as an `llm` leaf (model, retry, call budget, deadline)

**Native decision models.** Register a provider with `:protocol :decision` and the same node runs
on it — no other change:

```clojure
(sheet/register-provider! :jev
  {:provider :openrouter
   :protocol :decision                 ; OpenRouter POST /api/alpha/decisions
   :model "typesafe/jev-1.13"
   :config {:api-key (System/getenv "OPENROUTER_API_KEY")}})
```

Booleans are asked as yes/no (noul) questions and enums as choice questions with each option's
description as its criterion. Answers are validated, never repaired: distributions must cover the
offered options and agree with the selected answer and reported confidence to within the
provider's reported resolution (`:reported-resolution`, default 0.01 — OpenRouter rounds to two
decimals). A decision model answers boolean, enum and banded outputs; any other output is refused
before the call.

### delegate

Execute another workflow (sheet) with isolated blackboard. Useful for composing reusable subworkflows.

```clojure
(sheet/delegate "process-enrichment"
  :target-sheet-id enrichment-sheet-id  ;; UUID of target workflow
  :reads [:lead-data :context]           ;; Keys to pass as inputs
  :writes [:enriched-data :metadata]     ;; Keys to receive as outputs
  :timeout-ms 60000                       ;; Optional timeout (default 5 min)
  :inherit-ontology? true)                ;; Share learned patterns
```

To run the child with its own instructions, a delegate can hand it an instruction map held in a parent blackboard value:

```clojure
(sheet/delegate "enrich-with-tuned-prompts"
  :target-sheet-id enrichment-sheet-id
  :reads [:lead-data]
  :writes [:enriched-data]
  :instructions-from :child-instructions)  ;; key holding {"node name" "instruction text"}
```

**Parameters:**
- `:target-sheet-id` - UUID of the workflow to execute (required)
- `:reads` - Blackboard keys to pass as inputs to target workflow
- `:writes` - Blackboard keys to receive back from target workflow outputs
- `:timeout-ms` - Execution timeout in milliseconds (default: 300000)
- `:inherit-ontology?` - Whether child inherits ontology context (default: true)
- `:instructions-from` - A declared parent blackboard key holding an instruction map (model node name to instruction text). When the delegate runs, it reads that value and hands it to the child run as the child's `:instructions`; the child run validates it against the child workflow, and an entry that names no model node of the child fails the delegate with a message naming the entry. A map applies only to the workflow of the run that receives it: it reaches a deeper child only when that child's own delegate hands it on with `:instructions-from`. A key that holds no value, or a value that is not a map, fails the delegate. `:instructions-from` is exported, rendered and imported like the other delegate options.

**Behavior:**
- Creates isolated blackboard for target workflow (no shared state)
- Maps `:reads` keys from parent blackboard to target inputs
- Maps target outputs back to parent `:writes` keys
- Target failure causes delegate node to fail
- Full execution tracing with lifecycle events
- The child draws on the **family** LLM-call budget and remaining time: once the root
  execution's `:llm-call-budget` is spent, no provider call starts anywhere in the family
- The parent's tool context (and its tool caller / MCP session) reaches the child, so a gated
  tool in the child sees the same consumer context
- Inputs reach the child by key name; two parent reads that would supply the same child input
  (e.g. `:left/id` and `:right/id` → `:id`) are rejected when the workflow is built
- `(sheet/get-family-usage ctx trace-id)` returns the provider usage of an execution and all of
  its descendants, each call counted once

**Use cases:**
- Decompose complex workflows into reusable components
- A/B test different sub-workflow implementations
- Isolate failure domains (child failure won't corrupt parent state)
- Parallel execution of independent subworkflows via `parallel` + `delegate`

**Example: Parent with reusable child**
```clojure
;; Build the child workflow first
(def enrichment-sheet-id
  (sheet/build-workflow! ctx
    (sheet/workflow "lead-enrichment"
      (sheet/blackboard
        {:lead-data :string
         :enriched-data [:map [:company-info :string]
                              [:funding-stage :string]]})
      (sheet/llm "enrich"
        :model "google/gemini-2.5-flash"
        :instruction "Research and enrich this lead data..."
        :reads [:lead-data]
        :writes [:enriched-data]))))

;; Parent workflow delegates to child
(def parent-workflow
  (sheet/workflow "lead-processor"
    (sheet/blackboard
      {:raw-lead :string
         :processed-lead [:map [:original :string]
                               [:enriched [:map [:company-info :string]
                                                [:funding-stage :string]]]]})
    (sheet/sequence "main"
      ;; Pass raw-lead, get back enriched-data into processed-lead
      (sheet/delegate "enrich-step"
        :target-sheet-id enrichment-sheet-id
        :reads [:raw-lead]
        :writes [:processed-lead]))))
```

---

## Complete Tutorial: CRM Lead Qualification System

This tutorial builds a complete lead qualification and nurturing workflow, demonstrating all DSL features.

```mermaid
flowchart TB
  root["<b>lead-processor</b><br/>SEQUENCE"]:::seq
  root --> intake["<b>intake</b><br/>LLM · leaf<hr/>▸ reads&nbsp;&nbsp;raw-lead<br/>◂ writes&nbsp;&nbsp;lead"]:::llm
  root --> enrichRef[["<b>delegate → lead-enrichment</b><br/>reusable subbehavior · isolated blackboard"]]:::sub
  root --> score["<b>score</b><br/>CODE · leaf<hr/>▸ reads&nbsp;&nbsp;enriched<br/>◂ writes&nbsp;&nbsp;grade"]:::code
  enrichRef -. "reads lead → writes enriched" .-> ENR
  subgraph ENR["lead-enrichment · its own tree, own blackboard"]
    direction TB
    er["<b>lead-enrichment</b><br/>SEQUENCE"]:::seq
    er --> e1["<b>company lookup</b><br/>LLM · leaf"]:::llm
    er --> e2["<b>fit analysis</b><br/>LLM · leaf"]:::llm
  end
  classDef seq fill:#1e3a8a,stroke:#60a5fa,color:#fff,stroke-width:2px;
  classDef llm fill:#4c1d95,stroke:#c4b5fd,color:#fff;
  classDef code fill:#0f766e,stroke:#5eead4,color:#fff;
  classDef sub fill:#1f2937,stroke:#94a3b8,color:#e5e7eb,stroke-dasharray:4 3;
```

### Overview

The system processes incoming sales leads through two parallel tracks:
1. **Qualification Track** - Analyze, score, and prioritize leads
2. **Outreach Track** - Generate personalized communications

### Sample Data Structures

```clojure
;; Lead record
{:lead-id "lead-001"
 :company-name "Acme Corp"
 :company-size "mid-market"
 :industry "Manufacturing"
 :contact-name "Jane Smith"
 :contact-title "VP Operations"
 :contact-email "jane@acme.com"
 :source "Website Demo Request"
 :pain-points ["manual processes" "scaling issues"]
 :budget-range "$50k-100k"
 :timeline "Q2 2025"}

;; Product catalog
[{:product-id "prod-001"
  :name "Workflow Automation Suite"
  :ideal-for ["Operations" "IT"]
  :min-company-size "mid-market"
  :price-range "$30k-80k"}]

;; Sales rep
{:rep-id "rep-001"
 :name "John Doe"
 :territories ["West Coast" "Mountain"]
 :expertise ["Manufacturing" "Logistics"]}
```

### The Complete Workflow

The complete workflow follows.

```clojure
(def lead-qualification-workflow
  (sheet/workflow "lead-qualification"

    ;; === BLACKBOARD SCHEMA ===
    (sheet/blackboard
      ;; Inputs
      {:leads [:vector [:map-of :keyword :string]]
       :products [:vector [:map-of :keyword :string]]
       :sales-reps [:vector [:map-of :keyword :string]]

       ;; Qualification track outputs
       :current-lead [:map-of :keyword :string]
       :lead-analysis [:map-of :keyword :string]
       :icp-match [:map-of :keyword :string]
       :budget-score :double
       :need-score :double
       :authority-score :double
       :timeline-score :double
       :composite-score [:map-of :keyword :double]
       :product-recommendations [:vector [:map-of :keyword :string]]
       :assigned-rep [:map-of :keyword :string]
       :qualified-leads [:vector [:map-of :keyword :string]]

       ;; Outreach track outputs
       :comm-preferences [:map-of :keyword :string]
       :filtered-leads [:vector [:map-of :keyword :string]]
       :current-content [:map-of :keyword :string]
       :personalized-content [:vector [:map-of :keyword :string]]
       :email-variant-a :string
       :email-variant-b :string
       :campaign-assignment [:map-of :keyword :string]
       :ready-for-outreach [:vector [:map-of :keyword :string]]

       ;; Final outputs
       :final-results [:map-of :keyword :string]})

    ;; === MAIN SEQUENCE ===
    (sheet/sequence "main"

      ;; === PARALLEL TRACKS ===
      (sheet/parallel "tracks"

        ;; =====================================
        ;; QUALIFICATION TRACK
        ;; =====================================
        (sheet/sequence "qualification-track"

          (sheet/map-each "qualify-leads"
            :from :leads
            :as :current-lead
            :into :qualified-leads
            :parallel 5

            (sheet/sequence "lead-qualification-pipeline"

              ;; Phase 1: LLM Analysis
              (sheet/llm "analyze-lead"
                :model "google/gemini-2.5-flash"
                :instruction "Analyze this lead and extract:
- companyProfile: Industry, size, and market position
- painPoints: List of identified challenges
- budgetSignals: Any indicators of budget (explicit or implicit)
- decisionMakers: Identified stakeholders and their roles
- urgencyIndicators: Signals about timeline pressure"
                :reads [:current-lead]
                :writes [:lead-analysis])

              ;; Phase 2: Code - ICP Matching
              (sheet/code "match-icp"
                :fn "lead-qualification-demo/match-ideal-customer-profile"
                :reads [:current-lead :lead-analysis]
                :writes [:icp-match])

              ;; Phase 3: Parallel BANT Scoring
              (sheet/parallel "bant-scoring"
                {:success-policy :all}

                (sheet/llm "score-budget"
                  :model "google/gemini-2.5-flash"
                  :instruction "Score this lead's budget fit from 0.0 to 1.0.
Consider: explicit budget mentions, company size, typical spend for their industry.
Return just the score as a decimal number."
                  :reads [:current-lead :lead-analysis]
                  :writes [:budget-score])

                (sheet/llm "score-need"
                  :model "google/gemini-2.5-flash"
                  :instruction "Score the urgency of this lead's need from 0.0 to 1.0.
Consider: pain point severity, current workarounds, cost of inaction.
Return just the score as a decimal number."
                  :reads [:current-lead :lead-analysis]
                  :writes [:need-score])

                (sheet/llm "score-authority"
                  :model "google/gemini-2.5-flash"
                  :instruction "Score this contact's decision-making authority from 0.0 to 1.0.
Consider: job title, role in evaluation process, organizational level.
Return just the score as a decimal number."
                  :reads [:current-lead :lead-analysis]
                  :writes [:authority-score])

                (sheet/llm "score-timeline"
                  :model "google/gemini-2.5-flash"
                  :instruction "Score timeline alignment from 0.0 to 1.0.
Consider: stated timeline, fiscal year cycles, competing priorities.
Return just the score as a decimal number."
                  :reads [:current-lead :lead-analysis]
                  :writes [:timeline-score]))

              ;; Phase 4: Code - Composite Scoring
              (sheet/code "compute-composite-score"
                :fn "lead-qualification-demo/compute-bant-composite"
                :reads [:budget-score :need-score :authority-score :timeline-score :icp-match]
                :writes [:composite-score :is-qualified])

              ;; Phase 5: Conditional - Only recommend products for qualified leads
              (sheet/fallback "product-recommendation-gate"
                (sheet/sequence "if-qualified"
                  (sheet/condition "check-qualified"
                    :check {:key :is-qualified :op :equals :value true})
                  (sheet/llm "recommend-products"
                    :model "google/gemini-2.5-flash"
                    :instruction "Based on this lead's profile and needs, recommend 1-3 products.
For each recommendation provide:
- productId: ID from the product catalog
- fitScore: 0.0-1.0 how well it matches their needs
- rationale: Why this product fits"
                    :reads [:current-lead :lead-analysis :products]
                    :writes [:product-recommendations]))

                ;; Else: Not qualified, skip recommendations
                (sheet/code "skip-products"
                  :fn "lead-qualification-demo/empty-recommendations"
                  :reads []
                  :writes [:product-recommendations]))

              ;; Phase 6: Code - Sales Rep Assignment
              (sheet/code "assign-rep"
                :fn "lead-qualification-demo/assign-sales-rep"
                :reads [:current-lead :composite-score :sales-reps]
                :writes [:assigned-rep]))))

        ;; =====================================
        ;; OUTREACH TRACK
        ;; =====================================
        (sheet/sequence "outreach-track"

          ;; Phase 1: LLM - Communication Preferences
          (sheet/llm "analyze-comm-preferences"
            :model "google/gemini-2.5-flash"
            :instruction "Analyze these leads and determine communication preferences:
- preferredChannel: email, phone, or linkedin
- bestTiming: morning, afternoon, or evening
- tone: formal, conversational, or technical
- frequency: high, medium, or low touch"
            :reads [:leads]
            :writes [:comm-preferences])

          ;; Phase 2: Code - Hard Filtering
          (sheet/code "filter-leads"
            :fn "lead-qualification-demo/filter-contactable-leads"
            :reads [:leads]
            :writes [:filtered-leads])

          ;; Phase 3: Map-Each - Content Personalization
          (sheet/map-each "personalize-content"
            :from :filtered-leads
            :as :current-lead
            :into :personalized-content
            :parallel 5

            (sheet/sequence "content-pipeline"

              ;; Generate personalized email
              (sheet/llm "generate-email"
                :model "google/gemini-2.5-flash"
                :instruction "Write a personalized outreach email for this lead.
Use their industry context, pain points, and company details.
Keep it under 200 words, professional but warm.
Include a clear call-to-action for a demo.

Return: subject, opening, body, cta, fullEmail"
                :reads [:current-lead :comm-preferences]
                :writes [:current-content])

              ;; Phase 4: Parallel A/B Variants
              (sheet/parallel "ab-variants"
                (sheet/llm "variant-a"
                  :model "google/gemini-2.5-flash"
                  :instruction "Rewrite this email with emphasis on ROI and cost savings.
Keep the same structure but focus on financial benefits."
                  :reads [:current-content]
                  :writes [:email-variant-a])

                (sheet/llm "variant-b"
                  :model "google/gemini-2.5-flash"
                  :instruction "Rewrite this email with emphasis on efficiency and time savings.
Keep the same structure but focus on productivity benefits."
                  :reads [:current-content]
                  :writes [:email-variant-b]))))

          ;; Phase 5: Code - Campaign Assignment
          (sheet/code "assign-campaigns"
            :fn "lead-qualification-demo/assign-to-campaigns"
            :reads [:personalized-content :comm-preferences]
            :writes [:ready-for-outreach])))

      ;; === COMBINE RESULTS ===
      (sheet/code "combine-results"
        :fn "lead-qualification-demo/combine-final-results"
        :reads [:qualified-leads :ready-for-outreach]
        :writes [:final-results]))))
```

### DSL Features Demonstrated

| Feature | Where Used | Purpose |
|---------|------------|---------|
| `sequence` | Main flow, each track | Orchestrate sequential steps |
| `parallel` | Two tracks, BANT scoring | Run independent work concurrently |
| `fallback` | Product recommendation gate | Conditional branching |
| `map-each` | Lead processing, content generation | Iterate with optional parallelism |
| `llm` | Analysis, scoring, content | AI-powered processing |
| `code` | Filtering, scoring, assignment | Deterministic logic |
| `condition` | Qualification check | Boolean decision |
| `blackboard` | Throughout | Typed data flow |
| `:success-policy :all` | BANT scoring | Require all scores |
| `:parallel 5` | map-each nodes | Concurrent processing |

---

## Advanced Patterns

### Nested Parallelism

Combine parallel tracks with parallel processing within each track:

```clojure
(sheet/parallel "outer"
  (sheet/sequence "track-1"
    (sheet/map-each "process"
      :from :items-1
      :as :item
      :into :results-1
      :parallel 10  ;; 10 concurrent workers
      (sheet/parallel "multi-score"
        (sheet/llm "score-a" ...)
        (sheet/llm "score-b" ...)
        (sheet/llm "score-c" ...))))

  (sheet/sequence "track-2"
    ...))
```

### Error Handling with Fallback

```mermaid
flowchart TB
  fb["<b>resolve address</b><br/>FALLBACK · first child that succeeds wins"]:::fb
  fb --> primary["<b>1 · geocode API</b><br/>CODE · leaf<br/><i>fast path</i>"]:::code
  fb --> secondary["<b>2 · LLM extract</b><br/>LLM · leaf<br/><i>tried only if #1 fails</i>"]:::llm
  fb --> default["<b>3 · mark unknown</b><br/>CODE · leaf<br/><i>deterministic default — always succeeds</i>"]:::code
  classDef fb fill:#7c2d12,stroke:#fb923c,color:#fff,stroke-width:2px;
  classDef code fill:#0f766e,stroke:#5eead4,color:#fff;
  classDef llm fill:#4c1d95,stroke:#c4b5fd,color:#fff;
```

Gracefully handle failures with fallback alternatives:

```clojure
(sheet/fallback "api-with-fallback"
  ;; Try primary API
  (sheet/sequence "primary"
    (sheet/code "call-primary-api"
      :fn "myapp/call-premium-api"
      :reads [:data]
      :writes [:result]))

  ;; Fallback to secondary
  (sheet/sequence "secondary"
    (sheet/code "call-fallback-api"
      :fn "myapp/call-basic-api"
      :reads [:data]
      :writes [:result]))

  ;; Last resort: use cached data
  (sheet/code "use-cache"
    :fn "myapp/get-cached-result"
    :reads [:data]
    :writes [:result]))
```

### LLM-Driven Routing

```mermaid
flowchart TB
  route["<b>route lead</b><br/>FALLBACK · first success wins"]:::fb
  route --> hot["<b>sales-ready path</b><br/>SEQUENCE"]:::seq
  hot --> q{{"<b>is it sales-ready?</b><br/>LLM-CONDITION · model judges yes/no<hr/>▸ reads&nbsp;&nbsp;lead, grade"}}:::llmc
  hot --> book["<b>book a call</b><br/>LLM · leaf<hr/>◂ writes&nbsp;&nbsp;meeting"]:::llm
  route --> nurture["<b>nurture</b><br/>LLM · leaf<br/><i>default branch when not sales-ready</i><hr/>◂ writes&nbsp;&nbsp;drip-campaign"]:::llm
  classDef fb fill:#7c2d12,stroke:#fb923c,color:#fff,stroke-width:2px;
  classDef seq fill:#1e3a8a,stroke:#60a5fa,color:#fff,stroke-width:2px;
  classDef llmc fill:#5b21b6,stroke:#ddd6fe,color:#fff;
  classDef llm fill:#4c1d95,stroke:#c4b5fd,color:#fff;
```

Use `llm-condition` for intelligent routing:

```clojure
(sheet/fallback "route-by-intent"
  (sheet/sequence "handle-complaint"
    (sheet/llm-condition "is-complaint?"
      :model "google/gemini-2.0-flash-001"
      :instruction "Is this message a complaint or expressing frustration?"
      :reads [:message])
    (sheet/llm "complaint-response" ...))

  (sheet/sequence "handle-question"
    (sheet/llm-condition "is-question?"
      :model "google/gemini-2.0-flash-001"
      :instruction "Is this message asking a question?"
      :reads [:message])
    (sheet/llm "answer-question" ...))

  ;; Default: general response
  (sheet/llm "general-response" ...))
```

### Aggregating Map-Each Results

Pattern for reducing results after map-each:

```clojure
(sheet/sequence "process-and-aggregate"
  (sheet/map-each "score-items"
    :from :items
    :as :current-item
    :into :scored-items
    :parallel 10
    (sheet/llm "score" ...))

  ;; Aggregate the results
  (sheet/code "aggregate-scores"
    :fn "myapp/compute-aggregate-stats"
    :reads [:scored-items]
    :writes [:stats :top-items :summary]))
```

### Retry Configuration

Configure retries for unreliable operations:

```clojure
(sheet/llm "external-api-call"
  :model "google/gemini-2.5-flash"
  :instruction "..."
  :reads [:input]
  :writes [:output]
  :retry {:max-attempts 3
          :backoff-ms [100 500 2000]})  ;; Exponential backoff
```

### Evaluation Judges

A judge grades what a node did. You declare judges at the workflow level with `sheet/judges`, parallel to `sheet/blackboard`, and attach them to nodes by name with `:judges`. Attaching a judge enables it. Full reference: [EVALUATION-COMPONENT.md](EVALUATION-COMPONENT.md). Every code block marked `;; docs-example: <id>` in this section is run by `components/evaluation-service/test/ai/obney/orc/evaluation/docs_examples_test.clj`.

#### `:judges` on every node

Every node constructor accepts `:judges`, a vector of declared judge names: `llm`, `llm-decision`, `code`, `tool`, `repl-researcher`, `condition`, `llm-condition`, `sequence`, `fallback`, `parallel`, `map-each` and `delegate`. A judge on a composite or delegate grades its forwarded outputs, and a judged composite makes its tree run durably. The judge names a workflow declares are strings once stored, so `{:grounded ...}` is attached as `:judges ["grounded"]`.

```clojure
;; docs-example: built-in-judge
(def triage
  (sheet/workflow "docs-ticket-triage"
    (sheet/blackboard {:ticket-message :string :category :string})
    (sheet/judges {:grounded {:type :grounding
                              :purposes #{:monitoring :learning}}})
    (sheet/llm "classify"
      :instruction "Classify the ticket into one category."
      :reads [:ticket-message]
      :writes [:category]
      :judges ["grounded"])))

(defn run-triage [ctx]
  (let [sheet-id (sheet/build-workflow! ctx triage)]
    (sheet/execute ctx sheet-id {:ticket-message "URGENT: billing error on my account."})
    sheet-id))

(defn scored-assessments [ctx sheet-id]
  (evaluation/get-assessments ctx {:sheet-id sheet-id :status :scored}))
```

#### Judge config fields

| Field | Meaning |
|---|---|
| `:type` | `:grounding`, `:instruction-following`, `:reasoning`, `:completeness`, or `:custom` |
| `:sheet-id` | for `:custom`: the id of the workflow that grades |
| `:rubric` | `{:criterion :stance :bands {1 "..." 2 "..."} :feedback :required\|:none}`. Absent, a built-in judge uses its type's default rubric |
| `:criteria` | on a built-in judge without a `:rubric`: replaces the default criterion |
| `:purposes` | a non-empty subset of `#{:monitoring :learning}`. Default: both, or only `:monitoring` when the rubric's feedback is `:none`. A learning judge must require feedback |
| `:model` | a model id or a registered provider name. Absent, the judge runs on the runtime provider |
| `:timeout-ms` | a positive integer; default 60000 |
| `:weight` | the judge's relative weight in the composite of a node's learning judges |
| `:alert` | `{:below :window :min-coverage}`: opt-in performance alert |
| `:assess-failures?` | a boolean; default false. A completion that failed, timed out or blocked is recorded ungradable (`:subject-failed`) without running the judge; true judges it like any other |

A declaration with an invalid rubric, purposes or alert is rejected. Rebuilding a workflow whose judge definition changed revises the judge (its revision number goes up). A judge's `:provider` field is ignored.

#### Rubric and score-only judges

```clojure
;; docs-example: monitoring-judge
(def category-rubric
  {:criterion "Is the category the one a support agent would choose?"
   :stance "Be strict: a plausible but wrong category is a failure."
   :bands {1 "Wrong category."
           2 "Defensible, but not the best category."
           3 "The category a support agent would choose."}
   :feedback :none})

(def monitored-triage
  (sheet/workflow "docs-monitored-triage"
    (sheet/blackboard {:ticket-message :string :category :string})
    (sheet/judges {:category-check {:type :instruction-following
                                    :rubric category-rubric
                                    :purposes #{:monitoring}}})
    (sheet/llm "classify"
      :instruction "Classify the ticket into one category."
      :reads [:ticket-message]
      :writes [:category]
      :judges ["category-check"])))
```

The model chooses a band; the score is `(band - lowest) / (highest - lowest)`.

#### Custom judge type

A `:custom` judge is a workflow. It reads `:host-inputs`, `:host-outputs`, `:host-instruction` (and `:rubric`, `:original-task`, and the opt-in `:host-family` and `:child-assessments`) from its declared blackboard keys, and writes a `:band` with a rubric or a `:score` without one: Declare each evidence key with `evaluation/host-values` (a map of host values) or `evaluation/host-value-schema` (one host value): nil, string, integer, double, boolean, keyword, uuid, and vectors and maps of those. The runtime coerces the evidence into that domain, and `:any` schemas are refused.

```clojure
;; docs-example: custom-judge
(defn label-judge
  "Grades the assessed node's `category` output by its length."
  [{:keys [inputs]}]
  (let [category (str (get-in inputs [:host-outputs :category]))]
    (if (<= (count category) 12)
      {:band 3 :feedback "A short label, as asked."}
      {:band 1 :feedback "The category is a sentence, not a label."})))

(def label-judge-workflow
  (sheet/workflow "docs-label-judge"
    (sheet/blackboard
     {:host-inputs (evaluation/host-values "Values the assessed node read")
      :host-outputs (evaluation/host-values "Values the assessed node wrote")
      :host-instruction [:string {:description "The assessed node's instruction"}]
      :rubric [:map [:bands [:map-of :int :string]]
               [:criterion {:optional true} :string]
               [:stance {:optional true} :string]]
      :band [:int {:description "The band chosen from the rubric"}]
      :feedback [:string {:description "Why this band"}]})
    (sheet/code "check"
      :fn "ai.obney.orc.evaluation.docs-examples-test/label-judge"
      :reads [:host-inputs :host-outputs :host-instruction :rubric]
      :writes [:band :feedback])))

(def label-rubric
  {:criterion "The category is a short label."
   :stance "Be strict."
   :bands {1 "Not a label." 2 "A long label." 3 "A short label."}
   :feedback :required})

(defn label-judged-workflow [judge-sheet-id]
  (sheet/workflow "docs-label-judged"
    (sheet/blackboard {:ticket-message :string :category :string})
    (sheet/judges {:label {:type :custom
                           :sheet-id judge-sheet-id
                           :rubric label-rubric}})
    (sheet/code "classify"
      :fn "ai.obney.orc.evaluation.docs-examples-test/classify"
      :reads [:ticket-message]
      :writes [:category]
      :judges ["label"])))
```

#### Judges run after the node, durably

A judge does not change how the tree runs. When the node completes, an assessment is requested durably and the judge runs afterwards, as a workflow. It is read with `evaluation/get-assessments`; every judgment ends scored, failed or ungradable. Performance per node version is available from `evaluation/get-node-performance`. For inline validation during execution, use `condition` or `llm-condition` nodes instead.

---

## Tracing & GEPA Primitives

ORC includes a comprehensive tracing system that enables full observability of workflow execution. This powers **GEPA** (Goal-directed, Evaluative, Planning Agent) capabilities by providing the primitives needed to analyze, debug, and optimize AI workflows.

### Why Tracing Matters

Every workflow execution is automatically traced, capturing:
- **Timing data** - Start/end times and duration for every node
- **Input/output shape** - Which blackboard keys each node read and wrote, plus a size profile for each (values are fetched on demand, not stored on the trace)
- **Execution path** - Which branches were taken, which fallbacks triggered
- **Error details** - Where failures occurred and why
- **Token usage** - LLM token consumption for cost analysis

This enables:
1. **Debugging** - Understand exactly what happened in any execution
2. **Performance analysis** - Find bottlenecks and optimize
3. **A/B testing** - Compare different workflow versions
4. **Reproducibility** - Re-run exact versions with same inputs
5. **Cost tracking** - Monitor LLM token usage

### Trace Architecture

The tracing system has three layers:

```
┌─────────────────────────────────────────────────────────────┐
│                    Workflow Execution                        │
├─────────────────────────────────────────────────────────────┤
│  Layer 1: Internal Trace (Always-On)                        │
│  - Stores in event store                                     │
│  - Full node execution details                               │
│  - Blackboard key coverage + size profiles                   │
├─────────────────────────────────────────────────────────────┤
│  Layer 2: Langfuse Integration (Optional)                    │
│  - External observability                                    │
│  - Real-time monitoring                                      │
│  - Token usage tracking                                      │
├─────────────────────────────────────────────────────────────┤
│  Layer 3: Local Collector (Development)                      │
│  - In-memory for REPL testing                               │
│  - No external dependencies                                  │
└─────────────────────────────────────────────────────────────┘
```

### Execution Result with Trace

Every `execute` call returns trace metadata:

```clojure
(def result (sheet/execute ctx sheet-id inputs))

result
;; => {:status :success              ; or :failure, :timeout
;;     :outputs {:key value ...}     ; Final blackboard state
;;     :duration-ms 1234             ; Total execution time
;;     :trace-id #uuid "..."         ; Unique trace identifier
;;     :executed-version 1}          ; If running published version
```

### Trace Data Structure

Each trace contains comprehensive execution data:

```clojure
{:trace-id #uuid "abc123..."
 :sheet-id #uuid "def456..."
 :version-number 1                    ; nil for draft
 :started-at #inst "2025-01-18T..."
 :completed-at #inst "2025-01-18T..."
 :duration-ms 2500
 :status :success                     ; :success, :failure, :timeout
 ;; key -> size profile, NOT key -> value.
 ;; input  = keys the tick was given and did NOT write
 ;; output = keys the tick wrote           (the two are disjoint)
 :input-snapshot {:leads {:type :vector :length 40}}
 :output-snapshot {:results {:type :vector :length 40}}
 :error nil                           ; Error message if failed
 :node-traces [...]                   ; Per-node execution details
}
```

### Node Trace Structure

Each node execution is captured with full context:

```clojure
{:trace-instance-id #uuid "..."      ; Unique per execution
 :node-id #uuid "..."                ; References node definition
 :node-name "analyze-lead"           ; User-friendly name
 :node-type :leaf                    ; :leaf, :sequence, :parallel, etc.
 :parent-id #uuid "..."              ; Parent node (for hierarchy)
 :path ["main" "qualification-track" "analyze-lead"]  ; Full path from root
 :child-index 0                      ; Position among siblings
 :status :success
 :started-at #inst "..."
 :completed-at #inst "..."
 :duration-ms 450
 :read-keys [:current-lead]          ; keys this node read
 :input-profile {:current-lead {:type :map :length 11}}
 :write-keys [:lead-analysis]        ; keys this node wrote
 :output-profile {:lead-analysis {:type :string :length 2048
                                  :word-count 310 :line-count 24}}
 :failure-kind nil                    ; populated on classified LLM failures
 :provider-evidence nil               ; sanitized provider evidence when available
 :error nil}
```

Traces record the **shape** of each node's I/O, not the values — those are
already durable in that tick's `:sheet/execution-value-written` events. Profiles
are `{:type :string :length N :word-count N :line-count N}` for strings and
`{:type :vector|:map|:other :length N}` otherwise. Use the
`:sheet/node-trace-detail` query to rehydrate a node's actual inputs and outputs
on demand. (`orc/execute`'s returned `:outputs` is unaffected — still the full
blackboard.)

### Querying Traces

#### Get a Single Trace

```clojure
{:query/name :sheet/get-trace :trace-id trace-id}
;; => {:query/result {:trace {:trace-id ... :node-traces [...] ...}}}
```

#### Get Traces for a Sheet

```clojure
;; All recent traces
{:query/name :sheet/get-traces :sheet-id sheet-id}

;; Filter by status
{:query/name :sheet/get-traces :sheet-id sheet-id :status :failure}

;; Filter by version
{:query/name :sheet/get-traces :sheet-id sheet-id :version-number 2}

;; Filter by time range
{:query/name :sheet/get-traces :sheet-id sheet-id
 :since #inst "2025-01-18T00:00:00Z" :limit 50}

;; Filter to traces that executed a specific node
{:query/name :sheet/get-traces :sheet-id sheet-id
 :node-id problematic-node-id}
```

Dispatch these maps through the ORC query registry. Query responses place data
under `:query/result`. Use `:sheet/get-trace-family` for structural descendants
and `:sheet/get-correlated-traces` with a caller-supplied operation UUID to
collect independent roots initiated as one operation.

### Node Statistics

Aggregate performance data across executions:

```clojure
(sheet/node-stats ctx {:sheet-id sheet-id})
;; => [{:node-id #uuid "..."
;;      :node-name "analyze-lead"
;;      :node-type :leaf
;;      :execution-count 150
;;      :success-count 145
;;      :failure-count 5
;;      :success-rate 0.967
;;      :avg-duration-ms 423.5
;;      :p50-duration-ms 380.0      ; Median
;;      :p95-duration-ms 890.0      ; 95th percentile
;;      :common-errors [{:message "Rate limit exceeded" :count 3}]}
;;     ...]

;; Filter to specific nodes
(sheet/node-stats ctx {:sheet-id sheet-id
                       :node-ids [node-1 node-2]})

;; Filter by time range
(sheet/node-stats ctx {:sheet-id sheet-id
                       :since #inst "2025-01-15T00:00:00Z"})
```

### Version Management

Versioning is exposed as Grain commands and queries, not as `sheet/` functions.
Run commands with `cp/process-command` and queries with `qp/process-query`; the
two helpers below add the `:command/id` / `:query/id` and timestamp every
request needs.

```clojure
(require '[ai.obney.grain.command-processor-v2.interface :as cp]
         '[ai.obney.grain.query-processor.interface :as qp]
         '[ai.obney.grain.time.interface :as time])

(defn run-command [ctx command]
  (cp/process-command
   (assoc ctx :command (merge {:command/id (random-uuid)
                               :command/timestamp (time/now)}
                              command))))

(defn run-query [ctx query]
  (qp/process-query
   (assoc ctx :query (merge {:query/id (random-uuid)
                             :query/timestamp (time/now)}
                            query))))
```

#### Publishing Versions

Lock in a workflow state for reproducible execution. `:description` is optional;
the version number is on the `:sheet/version-published` event.

```clojure
;; Publish the current draft as version 1
(run-command ctx {:command/name :sheet/publish-version
                  :sheet-id sheet-id
                  :description "Initial release"})
;; => #:command-result{:events [{:event/type :sheet/version-published
;;                               :version-number 1 :description "Initial release" ...}]}

;; Make changes to the draft, then publish version 2
(run-command ctx {:command/name :sheet/publish-version
                  :sheet-id sheet-id
                  :description "Added error handling"})
```

#### Executing Specific Versions

```clojure
;; Execute the current draft
(sheet/execute ctx sheet-id inputs)

;; Execute a specific published version
(sheet/execute ctx sheet-id inputs :use-version 1)

;; Or use the command (:inputs is optional)
(run-command ctx {:command/name :sheet/execute-version
                  :sheet-id sheet-id
                  :version-number 1
                  :inputs inputs})
;; => #:command-result{:events [{:event/type :sheet/version-executed ...}]
;;                     :data {:trace-id ... :status :success :outputs {...}
;;                            :executed-version 1 ...}}
```

#### Comparing Versions

`:sheet/diff-versions` is a query:

```clojure
(run-query ctx {:query/name :sheet/diff-versions
                :sheet-id sheet-id
                :from-version 1
                :to-version 2})
;; => #:query{:result {:from-version 1
;;                     :to-version 2
;;                     :node-diff {:added-nodes [...]
;;                                 :removed-nodes [...]
;;                                 :modified-nodes [{:id ... :name "..." :path [...]
;;                                                   :changes [{:field :name :old "..." :new "..."}]}]}
;;                     :blackboard-diff {:added [...]
;;                                       :removed [...]
;;                                       :modified [...]}}}
```

### Batch Execution

Run multiple input maps through the same workflow, concurrently. `:inputs` is a
non-empty vector of input maps; `:version-number` is optional (default: the draft).

```clojure
(run-command ctx {:command/name :sheet/batch-execute
                  :sheet-id sheet-id
                  :inputs [input-1 input-2 input-3]})
;; => #:command-result{:events [{:event/type :sheet/batch-executed ...}]
;;                     :data {:results [{:trace-id ... :status :success ...}
;;                                      {:trace-id ... :status :success ...}
;;                                      {:trace-id ... :status :failure ...}]
;;                            :total-executions 3
;;                            :successful-count 2
;;                            :failed-count 1
;;                            :duration-ms 5430}}

;; With a specific version
(run-command ctx {:command/name :sheet/batch-execute
                  :sheet-id sheet-id
                  :version-number 2
                  :inputs inputs})
```

### Langfuse Integration

For external observability, configure Langfuse:

```clojure
;; In config.edn
{:langfuse/enabled true
 :langfuse/public-key "pk-..."
 :langfuse/secret-key "sk-..."
 :langfuse/host "https://cloud.langfuse.com"}
```

When enabled, traces are automatically sent to Langfuse with:
- Trace events for overall workflow execution
- Span events for each node
- Generation events for LLM nodes (with token usage)

### Visualization

The ORC UI provides rich visualization tools:

#### Gantt Chart
- Timeline view of node execution
- Shows parallel execution clearly
- Color-coded by status (green/red/yellow)
- Click for node details

#### Flame Graph
- Hierarchical view of execution time
- Width = duration
- Color = node type
- Identify bottlenecks visually

#### Timeline View
- Blackboard state evolution
- Shows when each key was written
- Old → New value transitions
- Trace data flow through workflow

### Tracing Best Practices

1. **Use meaningful node names** - They appear in all trace views
2. **Keep blackboard keys organized** - Makes trace inspection easier
3. **Version before production** - Always publish before deploying
4. **Monitor node stats** - Watch for degrading success rates
5. **Set up alerts** - Use Langfuse for failure notifications

### Example: Debugging a Failed Execution

```clojure
;; 1. Get recent failures
(def failures-query
  {:query/name :sheet/get-traces
   :sheet-id sheet-id :status :failure :limit 10})
;; Dispatch it, then read (get-in response [:query/result :traces]).

;; 2. Examine a specific failure
(def trace-query
  {:query/name :sheet/get-trace :trace-id (:trace-id (first failures))})
;; Dispatch it, then read (get-in response [:query/result :trace]).

;; 3. Find the failing node
(def failed-nodes
  (filter #(= :failure (:status %)) (:node-traces trace)))

(first failed-nodes)
;; => {:node-name "score-budget"
;;     :error "Rate limit exceeded"
;;     :read-keys [:current-lead]
;;     :input-profile {:current-lead {:type :map :length 11}}
;;     ...}
;; get-trace returns SHAPE, not values.

;; 3b. To see the node's actual input/output values, rehydrate them:
{:query/name :sheet/node-trace-detail
 :trace-id (:trace-id trace)
 :trace-instance-id (:trace-instance-id (first failed-nodes))}

;; 4. Check if it's a pattern
(sheet/node-stats ctx {:sheet-id sheet-id
                       :node-ids [(:node-id (first failed-nodes))]})
;; => Shows failure rate, common errors
```

---

## API Reference

### Building Workflows

#### `sheet/workflow`
```clojure
(sheet/workflow "workflow-name"
  (sheet/blackboard {...})
  (sheet/sequence "root" ...))
```

Creates a workflow definition. The name is the identity - same name = same sheet-id.

#### `sheet/build-workflow!`
```clojure
(sheet/build-workflow! ctx workflow-def)
;; => sheet-id (UUID)
```

Builds or updates a workflow. **Idempotent** - a SHA-256 content hash of the workflow definition is stored on the sheet. If the definition hasn't changed since the last build, this is a true no-op (zero events emitted). If the definition has changed, the sheet is cleared and rebuilt with the new content. Safe to call on every application startup.

### Executing Workflows

#### `sheet/execute`
```clojure
(sheet/execute ctx sheet-id {:input-key value})
;; => {:status :success/:failure
;;     :outputs {:output-key value}
;;     :error "..." (if failed)}
```

Executes a workflow with the given inputs.

Options:
- `:use-version n` - Execute a specific published version

#### `sheet/resume-in-progress!`
```clojure
(sheet/resume-in-progress! ctx)
;; => summary of recovered execution frontiers
```

After restarting processors against the same durable event store, resumes
abandoned leaf frontiers without creating a new logical execution. Tick, sheet,
node, and task-call identities remain stable, so repeated calls are idempotent.
This repairs execution progress; it is separate from reconnecting an ephemeral
stream consumer.

### Operational Telemetry

#### Managed exporter lifecycle
```clojure
(def exporter
  (sheet/start-telemetry-exporter!
    (:event-pubsub ctx)
    #{:sheet/node-execution-completed :judge/score-emitted}
    export-one!
    :capacity 1024
    :max-attempts 3))

(sheet/telemetry-exporter-stats exporter)
(sheet/stop-telemetry-exporter! exporter)
```

The exporter keeps telemetry failures off the workflow execution path. Its queue
is bounded and non-blocking; delivery is acknowledged per event, failed exports
are retried, and events that cannot be retained are counted explicitly in the
statistics. Stop is bounded rather than waiting forever on a failing destination.

### Export/Import

#### `sheet/export-sheet`
```clojure
(sheet/export-sheet ctx sheet-id)
;; => {:version 1
;;     :sheet {:name "..." :id uuid}
;;     :blackboard-schema {...}
;;     :nodes {...}}
```

Exports a sheet as an EDN structure.

#### `sheet/import-sheet`
```clojure
(sheet/import-sheet ctx exported-data)
;; => new-sheet-id
```

Imports an exported sheet, creating a new sheet, and returns its id. The exported `:sheet :name` must not already exist: a name conflict throws `ex-info` with `:existing-sheet-id`, so rename (`(assoc-in exported [:sheet :name] "copy")`) when importing into the same tenant.

#### `sheet/export-to-dsl`
```clojure
(sheet/export-to-dsl exported-data)
(sheet/export-to-dsl exported-data :ns "sheet")
(sheet/export-to-dsl exported-data :pretty? false)
;; => "(workflow \"name\" ...)"
```

Generates Clojure DSL code from exported data.

#### `sheet/save-sheet-as-dsl!`
```clojure
(sheet/save-sheet-as-dsl! ctx sheet-id "path/to/workflow.clj")
```

Saves a sheet directly to a .clj file.

---

## Best Practices

### Naming Conventions

```clojure
;; Workflows: noun-phrase describing the purpose
"lead-qualification"
"document-processing"
"customer-onboarding"

;; Sequences: noun-phrase describing the flow
"main"
"qualification-track"
"scoring-pipeline"

;; LLM nodes: verb-phrase describing the action
"analyze-lead"
"generate-summary"
"score-relevance"

;; Code nodes: verb-phrase describing the computation
"compute-score"
"filter-items"
"merge-results"

;; Conditions: question form
"check-qualified"
"is-premium?"
"has-budget"
```

### Blackboard Design

1. **Use descriptive names** - `lead-analysis` not `analysis1`
2. **Group related keys** - Use consistent prefixes
3. **Specify schemas** - Catch errors early with Malli types
4. **Document complex schemas** - Add comments for nested structures

```clojure
(sheet/blackboard
  ;; Input data
  {:input-leads [:vector [:map-of :keyword :string]]
   :product-catalog [:vector [:map-of :keyword :string]]

   ;; Intermediate state
   :current-lead [:map-of :keyword :string]
   :lead-scores [:map [:budget :double]
                      [:need :double]
                      [:authority :double]]

   ;; Output data
   :qualified-leads [:vector [:map-of :keyword :string]]
   :final-report [:map-of :keyword :string]})
```

### LLM Prompt Engineering

1. **Be specific about output format**
```clojure
:instruction "Analyze X and provide:
- fieldA: Description of what goes here
- fieldB: Description of what goes here"
```

2. **Provide context in reads**
```clojure
:reads [:current-item :user-preferences :historical-data]
```

3. **Use appropriate models**
```clojure
;; Complex reasoning
:model "google/gemini-2.5-flash"

;; Simple tasks
:model "google/gemini-2.0-flash-001"

;; High quality generation
:model "openai/gpt-4o"
```

### Code Executor Patterns

```clojure
;; Standard pattern
(defn my-function
  [{:keys [inputs]}]
  (let [input-a (:input-a inputs)
        input-b (:input-b inputs)
        result (process input-a input-b)]
    {:output-key result}))

;; Multiple outputs
(defn compute-stats
  [{:keys [inputs]}]
  (let [items (:items inputs)
        stats (calculate-stats items)]
    {:mean (:mean stats)
     :median (:median stats)
     :count (count items)}))

;; Filtering pattern
(defn filter-items
  [{:keys [inputs]}]
  (let [items (:items inputs)
        criteria (:criteria inputs)
        filtered (filter #(matches? % criteria) items)]
    {:filtered-items (vec filtered)
     :removed-count (- (count items) (count filtered))}))
```

### Testing Workflows

```clojure
;; Build once, test with different inputs
(def sheet-id (sheet/build-workflow! ctx my-workflow))

;; Test happy path
(let [result (sheet/execute ctx sheet-id sample-input)]
  (assert (= :success (:status result)))
  (assert (some? (get-in result [:outputs :expected-key]))))

;; Test edge cases
(let [result (sheet/execute ctx sheet-id edge-case-input)]
  (assert (= :success (:status result)))
  (assert (= expected-value (get-in result [:outputs :key]))))

;; Test error handling
(let [result (sheet/execute ctx sheet-id invalid-input)]
  (assert (= :failure (:status result))))
```

---

## Next Steps

1. **Start from Phase 1 of [GETTING-STARTED.md](GETTING-STARTED.md)** — wire a context and run your first tree
2. **Compose subbehaviors** — once a single tree works, factor reusable pieces into their own sheets and `:delegate` to them (see [ORC-PRINCIPLES.md](ORC-PRINCIPLES.md) Principles 2–3)
3. **Reach for `:repl-researcher`** when a step needs open-ended exploration whose shape you can't draw up front (see [RLM-GUIDE.md](RLM-GUIDE.md))
4. **Build your own** — start with a simple workflow and iterate

Happy workflow building!

### Model fallback on standard nodes

**Local implementation in progress, not merged.** This API supersedes the
unmerged `llm-fallback` wrapper. Integration and recovery acceptance must complete
before consumers adopt it; this section describes the intended contract, not a
claim that every path has passed its proof.

Configure backups directly on `llm`, `llm-condition`, `llm-decision`, or
`repl-researcher`. The node remains one task with one typed input/output contract.

```clojure
(orc/llm "assess"
  :provider :primary-provider
  :model "provider/primary"
  :fallback-models [{:provider :backup-provider
                     :model "provider/backup"
                     :options {:max-tokens 32768}}
                    {:model "provider/another-backup"}]
  :fallback-policy :temporary-transport
  :instruction "Assess the supplied evidence."
  :reads [:request :evidence]
  :writes [:assessment-reasoning :assessment]
  :options {:output-mode :json-schema :max-tokens 65536})
```

`:provider` is a registered provider alias, not a model identifier. Omit it to
use existing runtime selection. Each backup requires a model; an omitted backup
provider means the primary's provider, never the preceding backup's provider.
Register each selected provider in the worker/runtime context so resumed work can
resolve it. Existing native decision registration names retain their established
model-selection behavior; use unambiguous explicit provider/model pairs for new
cross-provider definitions.

An omitted fallback list leaves existing behavior unchanged. An explicit `[]`
disables inherited backups. Candidate generation overrides are `:temperature`,
`:max-tokens`, `:top-p`, `:top-k`, `:frequency-penalty`, `:presence-penalty`,
`:seed`, `:reasoning`, `:max-retries` and `:timeout-ms`. Keep shared output/privacy
controls in node `:options`. Candidates cannot override instructions, read/write
contracts, execution identities, budgets, deadlines or runtime callbacks.

The default `:temporary-transport` policy admits reliable connection, timeout,
rate-limit and server failures, and a reply the provider itself finished with
an error (`:provider-finish-error`). Unknown or contradictory evidence is refused;
HTTP 429 alone does not distinguish rate limiting from exhausted quota. Explicit
`:all-transport` admits everything the default admits plus other recorded
transport failures, including permanent ones. A provider finish error keeps its
own failure kind, and the model-alternative transition records the reason
`:eligible-provider-finish-error`. Neither policy switches on valid false/negative answers, abstention, ties,
invalid outputs, permission blocks, cancellation or exhausted execution limits.
A false `llm-condition` still fails the condition semantically; it is not an
outage and does not invoke backups.

Candidates are checked against the effective output mode and decision contract
before dispatch. Registration does not prove remote model availability or quality.
Native/chat transitions must retain the offered choices, rubric and declared
confidence/abstention behavior; missing confidence is never invented. An
incompatible strict-output adapter is rejected, not silently downgraded.

When backups are configured, the default is one request per candidate. Explicit
`:options {:max-retries n}` permits bounded retries of temporary transport failures
before moving on; a permanent refusal is not retried. All physical
requests retain the family budget and absolute deadline. Exhaustion does not
restart the candidate list through an outer node retry. Nodes without configured
backups follow the same retry rule.

#### Researcher model roles

Node-level model/provider/fallback configuration belongs to the researcher's
prime model. Configure specialists separately under `:rlm`:

```clojure
(orc/repl-researcher "research"
  :model prime-model
  :fallback-models [{:model backup-prime-model}]
  :instruction instruction
  :reads [:sources] :writes [:findings]
  :rlm {:recursive? true :checkpointed? true
        :sub-provider :specialist-provider
        :sub-model specialist-model
        :sub-options {:max-tokens 32768}
        :sub-fallback-models [{:model backup-specialist-model}]
        :sub-fallback-policy :temporary-transport})
```

Inline and emitted model calls inherit these subcall defaults. An explicit
subcall primary still inherits backups; a supplied list replaces them, and `[]`
disables them. Changing models retries the failed model request, not the research
iteration or completed tool actions. After a backup succeeds, later calls in that
researcher run/role start there. Selection is durable and only advances; another
run or tenant starts independently. An explicit subcall configuration has its
own selection state.

#### Evidence and streaming

Inspect the node trace's `:model-fallback` summary and candidate journal query
`:sheet/model-candidate-history` with `{:tick-id tick-id}` using the normal Grain
query envelope. Candidate entries identify the logical call, role, candidate,
requested provider/model, safe failure and transition reason. Provider-reported
model identity is separate. They are attempts within one node, not artificial
child leaves. Inspect physical request observations as well as candidate counts
when retries are enabled.

For streaming, fallback is allowed only before visible output. Once a delta or
field reaches the caller, failure terminates that stream without substituting a
new answer. Recovery must retain that boundary. A crash during a model request
may require another counted model request when its outcome is unknown; completed
external actions must not be repeated.

Call-budget exhaustion may cancel the family before a completed trace exists.
The public execute result retains the budget error, and cancelled ticks record
`:sheet/tick-cancelled` with its reason. Inspect those records rather than waiting
indefinitely for a completed trace.
