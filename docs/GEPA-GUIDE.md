# GEPA Integration Guide

**GEPA** (Genetic-Pareto Prompt Optimizer) improves the instructions of a workflow's model steps through reflective mutation and Pareto selection. A GEPA run is a set of ORC workflows: the engine runs, retries, budgets, recovers and traces every evaluation, grade and proposal as it does any other workflow step. The choices of a run (parent, component, minibatch, merge) match the [gepa](https://github.com/gepa-ai/gepa) library 0.1.4 for the same seed, data, outputs and grades. [ADR 0012](adr/0012-gepa-runs-as-workflows-and-matches-the-reference-library.md) records why.

---

## Start here: making your existing tree better

You already have a behavior tree with an `:llm` node, and you hand-wrote its instruction. It works. This guide is about what happens next.

> **Your `:llm` node works, but the instruction is your first guess. GEPA runs your tree against examples, grades each result with a function you choose, and proposes improved instructions through reflective mutation.**

<p align="center"><img src="media/gepa-loop.gif" alt="GEPA candidate rewrite, quick test, full evaluation and Pareto frontier" width="760"></p>
<p align="center"><sub>The parent's failing minibatch examples and the grader's feedback produce a rewritten instruction, the same minibatch quick test, a full evaluation and a per-example Pareto frontier. <i>Illustrative texts and scores.</i></sub></p>

### Your starting point

```clojure
(require '[ai.obney.orc.orc-service.interface :as sheet])

(def my-tree
  (sheet/workflow "support-reply"
    (sheet/blackboard
      {:ticket :string
       :reply  :string})
    (sheet/llm "draft-reply"
      :model "google/gemini-2.0-flash-001"
      :instruction "Write a reply to the support ticket."   ;; <- your first guess
      :reads  [:ticket]
      :writes [:reply])))

(def sheet-id (sheet/build-workflow! context my-tree))
```

### Step 1 — name the model steps

GEPA optimizes the instruction **in place**. It reads the `:instruction` of every model step in the workflow (an `:llm` step, an `llm-decision` step or an `llm-condition` step), keyed by the step's `:name`. Those `{step-name -> instruction}` strings are the **seed candidate**. To evaluate a candidate, GEPA runs the workflow with the candidate's instruction applied to the step of that name for that run only. The saved workflow is never modified.

A step is optimizable when it has a stable `:name` and an `:instruction`. A workflow with no model step is refused before anything is recorded. With several model steps GEPA optimizes them together, one component per round in rotation (each candidate keeps its own pointer into its components in sorted order). To optimize exactly one step, point GEPA at a workflow that contains only that step; see [Optimizing inside a subbehavior](#optimizing-inside-a-subbehavior).

The instruction is not a blackboard key. Candidate strings reach the step through the run's instruction override by step name, so adding the instruction to `:reads` changes nothing for GEPA.

### Step 2 — build a trainset and a valset

An example is a flat map with string keys that match the workflow's input keys. Keep an expected value under whatever key your grading function reads.

- **`:trainset`**: the examples a round draws a minibatch from. The round runs the parent instruction on the minibatch and shows the proposal step what went wrong on those examples. The validation set never feeds reflection.
- **`:valset`**: the examples candidates are scored on. This is the number that has to go up, and the per-example scores keep the frontier.

```clojure
(def trainset
  [{"ticket" "I was charged twice for my subscription this month."}
   {"ticket" "How do I export my data to CSV?"}
   {"ticket" "The mobile app crashes when I open settings."}])

(def valset
  [{"ticket" "My password reset email never arrives."}
   {"ticket" "Can I downgrade my plan mid-cycle?"}])
```

### Step 3 — run `gepa/optimize!`

```clojure
(require '[ai.obney.orc.gepa.interface :as gepa])

(def result
  (gepa/optimize! context
    {:sheet-id  sheet-id
     :trainset  trainset
     :valset    valset
     :judges    {:grounding 0.5 :completeness 0.5}
     :config    {:max-metric-calls 30}
     :block?    true}))      ;; wait and return the result (REPL-friendly)
```

`:judges` grades each example with the built-in judge workflows. See [Grading](#grading) for the other ways to grade.

### Step 4 — read the best instruction back and use it

```clojure
result
;; => {:optimization-id #uuid "..."
;;     :status :completed
;;     :best-candidate {:instructions {"draft-reply" "When replying to a support ticket, first restate..."}
;;                      :score 0.87
;;                      :candidate-id #uuid "..."}
;;     :best-score 0.87
;;     :improvement 0.31
;;     :duration-ms 48213}
```

The improved instruction is keyed by the step name. Paste it back into the node, or publish it with [`apply-winner!`](#resuming-and-publishing-a-winner). You can fetch it later with `(gepa/get-best-candidate context (:optimization-id result))`.

### Step 5 — keep going

- A later `optimize!` of the same workflow **continues** the earlier run by default; see [Continuing a run](#continuing-a-run).
- Optimize a step inside a delegated child workflow on its own; see [Optimizing inside a subbehavior](#optimizing-inside-a-subbehavior).

For a hands-on session, see [GETTING-STARTED.md](GETTING-STARTED.md) Phase 4.

---

## Optimizing inside a subbehavior

A `:delegate` step runs another workflow (a child subbehavior) with its own blackboard. A delegated child is a workflow with its own `sheet-id`, so **each child is independently optimizable**: point `gepa/optimize!` at the workflow that owns the step you want to improve.

```clojure
(def classify-sheet-id
  (sheet/build-workflow! context
    (sheet/workflow "classify-ticket"
      (sheet/blackboard {:ticket :string :category :string})
      (sheet/llm "classify"
        :model "google/gemini-2.0-flash-001"
        :instruction "Classify the ticket into one category."   ;; optimizable on its own
        :reads [:ticket] :writes [:category]))))

(def parent-sheet-id
  (sheet/build-workflow! context
    (sheet/workflow "support-reply"
      (sheet/blackboard {:ticket :string :category :string :reply :string})
      (sheet/sequence "pipeline"
        (sheet/delegate "classify-step"
          :target-sheet-id classify-sheet-id
          :reads [:ticket] :writes [:category])
        (sheet/llm "draft-reply"
          :model "google/gemini-2.0-flash-001"
          :instruction "Write a reply to the support ticket."
          :reads [:ticket :category] :writes [:reply])))))

;; Optimize the child's "classify" instruction in isolation.
(gepa/optimize! context
  {:sheet-id classify-sheet-id :trainset trainset :valset valset
   :judges {:instruction-following 0.6 :grounding 0.4}
   :config {:max-metric-calls 30} :block? true})

;; Separately, optimize the parent's "draft-reply" instruction.
(gepa/optimize! context
  {:sheet-id parent-sheet-id :trainset trainset :valset valset
   :judges {:grounding 0.5 :completeness 0.5}
   :config {:max-metric-calls 30} :block? true})
```

A run sees only the model steps of its own workflow, so the child's and the parent's instructions evolve separately, against the grading that matters for each. Optimizing the parent runs the real delegate, so the parent's scores reflect whatever instruction the child currently has.

---

## GEPA is independent of ontology and Living Descriptions

GEPA optimizes instruction strings inside static model steps. It does not change how an RLM `:repl-researcher` designs its tree, and it requires neither ontology nor ColBERT. [Component dependencies](../components/gepa-service/deps.edn)

| | GEPA (`gepa/optimize!`) | `:auto-classify?` (RLM) |
|---|---|---|
| **Operates on** | Static model-step instruction strings | How a `:repl-researcher` designs its tree |
| **When it runs** | An offline optimization on a trainset | At Phase 1 of every `:repl-researcher` execution |
| **What it changes** | The `:instruction` of a named model step | The pattern prepended to the researcher's context |
| **Requires the other?** | No | No |

Workflow runs that belong to an optimization carry its [optimization origin](#optimization-origin), so they never feed Living Descriptions.

---

## Table of Contents

1. [Grading](#grading)
2. [How a run works](#how-a-run-works)
3. [Public API](#public-api)
4. [Configuration](#configuration)
5. [Continuing a run](#continuing-a-run)
6. [Crash recovery](#crash-recovery)
7. [Resuming and publishing a winner](#resuming-and-publishing-a-winner)
8. [Optimization origin](#optimization-origin)
9. [Testing GEPA workflows](#testing-gepa-workflows)
10. [Troubleshooting](#troubleshooting)
11. [Building trainsets from the event store](#building-trainsets-from-the-event-store)

---

## Grading

A grade is a score from 0.0 through 1.0 with optional feedback. The feedback is what the proposal step reads, so a metric that explains its score gives better proposals. Any of these grade a run:

| Grader | How |
|---|---|
| A custom function | `:metric-fn` is `(fn [example output] -> number or {:score 0.0-1.0 :feedback "..."})`. `example` is the dataset row with string keys and `output` is the workflow's output map. |
| A custom judge | A custom function that runs your own judge workflow (`sheet/execute`) on the example and the output and returns its score and feedback. |
| A decision model | A custom function that asks a model decision for a verdict and maps it to a score and feedback. |
| The built-in judges | `:judges {:grounding 0.5 :completeness 0.5}`, or `:metric-fn (gepa/make-judge-metric {...})`. Each example is graded by running the built-in judge workflows (grounding, instruction following, reasoning, completeness) as steps of its evaluation workflow. Their scores are weighted into one score and their feedback is joined from the weakest score to the strongest. |
| A structural metric | `(gepa/make-exact-match-metric "answer")` is 1.0 when the output's key equals the example's, otherwise 0.0. `(gepa/make-contains-metric "answer")` is 1.0 when the expected value is a substring of the output. |

With no `:metric-fn` and no `:judges`, a default metric compares a named `answer`, `output` or `result` field of the output with the example's `"answer"`, `"expected"` or `"label"`.

```clojure
(defn score-response [example output]
  (let [expected (get example "expected")
        actual   (:answer output)]
    {:score    (if (= expected actual) 1.0 0.0)
     :feedback (str "Expected " (pr-str expected) " but the assistant said " (pr-str actual))}))
```

A grade is never invented: a metric that throws, times out or returns something other than a score fails the example's evaluation step. A failed evaluation fails the round, and the run records the cause; it never becomes a zero.

### Built-in judges

`:judges` takes a weight map (the keys are judge dimensions and the weights are normalized), a set of dimensions (default weights for those), or `{:weights {...} :task "..." :model "..." :output-mode :marker}`. `:output-mode` is the request mode every judge asks in: `:json-schema` (strict), `:function-calling` or `:marker`. Absent, the judges ask the way any model step does. On Anthropic models through OpenRouter, strict mode is sometimes refused with an empty reply, and the judge is graded again when that happens. Marker and function mode depend on the model following their format. A marker request ends by asking for each output section in order, and in live GEPA runs Claude Haiku 5.5, DeepSeek V4.1 Flash, GPT-6 Luna and Gemini 3.6 Flash answered all 244 built-in judge prompts in marker sections. In function mode, Claude Haiku 5.5 returns the reasoning judge's two lists as single strings, although the tool contract declares arrays. Test a mode on your model before you rely on it.

```clojure
{:judges {:grounding 0.6 :completeness 0.4}}                       ;; factual Q&A
{:judges {:reasoning 0.5 :instruction-following 0.5}}              ;; complex reasoning
{:judges {:grounding 0.35 :instruction-following 0.25
          :reasoning 0.20 :completeness 0.20}}                     ;; all four
{:judges {:weights {:grounding 1.0} :task "Answer from the ticket only."
          :model "openrouter/anthropic/claude-sonnet-4"}}          ;; fixed task and judge model
{:judges {:weights {:grounding 1.0} :output-mode :function-calling}} ;; judges ask through a function call
```

The judges grade against a stable task, not against the candidate's own instruction, so an instruction that tells the model to say something absurd cannot grade itself well. Each judge reasons before it scores on a 1 to 5 band scale mapped to 0.0 through 1.0; see [EVALUATION-COMPONENT.md](EVALUATION-COMPONENT.md#rubrics-and-bands). Each judge is a traced child workflow of the evaluation, and a judge that does not produce a grade fails the example. The weights, the task, the model and the request mode are the metric's identity: they are recorded when the run starts. Judge results are not assessments, and the evaluation of an optimization is never assessed automatically.

To see what a judge scores and the feedback it gives, call `eval/run-judge` with the evidence (`:inputs`, `:outputs`, `:instruction`); it returns the outcome and records nothing.

### Metric identity

A custom function is a process-local capability. Its identity (tenant, id, revision, retry policy and limits) is recorded with the run. Give it a stable identity:

```clojure
(gepa/optimize! context
  {:sheet-id sheet-id :trainset trainset :valset valset
   :metric-fn score-response
   :metric-id "application/response-quality" :metric-revision "1"
   :metric-retry-safe? true   ;; only when repeating the call has safe effects
   :config {:max-metric-calls 50
            :metric-max-attempts 3
            :metric-timeout-ms 300000}})
```

An anonymous function receives a generated identity. After a restart the application must register the same implementation under the recorded descriptor:

```clojure
(let [descriptor (:metric-descriptor (gepa/get-optimization-summary context optimization-id))]
  (gepa/register-metric! context descriptor score-response))
```

A missing registration produces recovery-required evidence, never a substituted default metric. Built-in structural, default and judge metrics rebuild from their descriptors.

Every attempt at grading an example is recorded before the metric runs. A metric defaults to **three attempts of 300000 ms each**; both limits are positive integers. Built-in metrics are safe to repeat. A custom metric is not, unless declared with `:metric-retry-safe? true`. A timeout is an unknown outcome: the local wait ends, which proves nothing about a remote request. A safe metric is attempted again on a failed or unknown outcome within its attempts, and each attempt is charged. Any other metric, or one out of attempts, fails the step with the reason. An attempt a crash cut short stays counted with an unknown outcome and requires recovery attention unless the metric is safe to repeat.

---

## How a run works

An optimization is a workflow whose root repeats a round until the metric budget is spent.

1. **Seed.** The workflow's current instructions form the seed candidate. It is evaluated on every validation example, each example as a delegated child run of the evaluation workflow (`:parallel` examples at a time).
2. **Round.** Each round draws its choices from a seeded random stream that reproduces CPython 3.12's `random.Random`, as the library does:
   - **Parent**: a candidate drawn from the Pareto frontier, weighted by how many validation examples each candidate leads.
   - **Component**: the parent's next model step in its rotation.
   - **Minibatch**: `:reflection-minibatch-size` training examples, sampled in epochs so every example appears once per pass.
3. **Reflect.** The parent is evaluated on the minibatch. Each graded example becomes a reflective example (its inputs, the generated outputs and the feedback), in minibatch order. A parent that scores perfectly on its minibatch skips the round (`:skip-perfect-score`), and a round with no reflective example is not worth proposing.
4. **Propose.** A model step reads the current instruction and the examples and writes its **reasoning first**, then the new instruction. It is an ordinary model step with ORC's retries and backups. A failed proposal skips the round and the run goes on.
5. **Accept.** The child (the parent's instructions with the component replaced) is evaluated on the same minibatch. It is accepted only when its score sum is **strictly greater** than the parent's on those examples. An accepted child is then evaluated on the whole validation set and joins the population.
6. **Stop.** The budget is the library's stopping rule: it is checked before each round, and a started round finishes. `:max-metric-calls` counts graded example runs, including every attempt of a metric that is repeated, and `:max-reflection-tokens` (when set) counts the proposal steps' tokens.
7. **Complete.** The run records its best candidate: the highest mean validation score, then the wider coverage, then the earliest created. It fails, with the cause, when no candidate was evaluated.

**Merge** (`:use-merge true`, off by default as in the library) adds a round kind: two programs that share a common ancestor are combined, component by component, and the merged candidate is accepted when its score sum on a validation subsample reaches the better of its parents' sums there. `:max-merge-invocations` bounds the merges and `:val-overlap-floor` is the least number of validation examples the two parents must share.

GEPA keeps its own events: candidates with their ancestry, per-example scores with the workflow runs that produced them, round outcomes and the frontier. Generated outputs and grading feedback stay in those runs' recorded values. The queries read these events.

### How feedback drives mutation

For each graded training example the proposal step sees:

```
# Example 1
## Inputs
  ticket: I was charged twice ...
## Generated Outputs
  reply: Thanks for reaching out ...
## Feedback
  grounding (0.25): the reply promises a refund the ticket does not mention
  completeness (0.50): no next step is given
```

A built-in judge's feedback lists the weakest dimension first, so the proposal attacks the largest problem first. A structural metric may return no feedback; the example is then shown with an empty feedback.

---

## Public API

All functions live in `ai.obney.orc.gepa.interface`.

| Function | Purpose |
|---|---|
| `optimize!` | Start a run (blocking or not). Refuses a workflow with no model step, an invalid configuration, an unusable `:inherit-from`, and the `:runtime` option. |
| `resume!` | Resume a run from its recorded boundary. |
| `apply-winner!` | Publish a completed run's winner as a new immutable workflow version. |
| `register-metric!` | Restore a custom metric after a restart. |
| `make-exact-match-metric`, `make-contains-metric`, `make-judge-metric` | Metric constructors. |
| `python-gepa-prompt-template`, `general-rules-prompt-template` | Reflection prompt templates for `:reflection-prompt-template`. |
| `get-progress` | Status, metric calls used and budget, reflection tokens used and budget, candidate and frontier counts, best score, and the run it continues. |
| `get-best-candidate` | The best evaluated candidate. |
| `get-population` | Every candidate with its ancestry, scores and status. |
| `get-pareto-frontier` | The frontier members and each example's best score. |
| `get-continuation` | What the run continued. |
| `get-optimization-summary` | Status, configuration, metric descriptor, best candidate and calls spent. |
| `list-optimizations`, `get-previous-optimizations` | Runs of a workflow. |

```clojure
(gepa/get-progress context optimization-id)        ;; {:query/result {:status :running :metric-calls {:used 14 :budget 30} ...}}
(gepa/get-best-candidate context optimization-id)  ;; {:query/result {:candidate-id ... :instructions {...} :aggregate-score 0.87}}
(gepa/get-population context optimization-id)
(gepa/get-pareto-frontier context optimization-id)
(gepa/list-optimizations context :sheet-id sheet-id :status :completed)
```

`get-progress` reports `:reflection-tokens {:used n :budget m}`, where `:used` is the sum of the tokens of the proposal calls the run recorded. A proposal that a resumed run reuses is counted once. A cost the provider reports is kept in the recorded call as `:usage :cost`.

The queries answer for runs recorded as workflows. A run the processor loop recorded earlier answers with an anomaly that names the earlier runtime; start a run to continue it.

---

## Configuration

`optimize!` options:

| Option | Default | Description |
|---|---|---|
| `:sheet-id` | required | The workflow to optimize |
| `:trainset` | required | Examples the minibatches are drawn from |
| `:valset` | required | Examples candidates are scored on |
| `:metric-fn` / `:judges` | default metric | The grader; see [Grading](#grading) |
| `:metric-id`, `:metric-revision`, `:metric-retry-safe?` | generated, `"1"`, `false` | The identity of a custom function |
| `:inherit-from-previous` | `true` | Continue the latest completed run of the workflow |
| `:inherit-from` | none | Continue the named optimization |
| `:block?` | `false` | Wait for the run to settle |
| `:timeout-ms` | `300000` | Longest wait when blocking; a longer run is cancelled and recorded failed |
| `:config` | `{}` | The options below |

`:config` options:

| Option | Default | Description |
|---|---|---|
| `:max-metric-calls` | `50` | Graded example runs, including charged attempts |
| `:reflection-minibatch-size` | `3` | Training examples per round |
| `:seed` | `0` | Seed of the library's random choices |
| `:use-merge` | `false` | Merge two programs through a common ancestor |
| `:max-merge-invocations` | `5` | Merges a run may attempt |
| `:val-overlap-floor` | `5` | Fewest validation examples two merge parents must share |
| `:skip-perfect-score` | `true` | Skip a round whose parent is perfect on its minibatch |
| `:perfect-score` | `1.0` | The score that counts as perfect |
| `:parallel` | `4` | Example runs evaluated at once |
| `:reflection-lm` | `"anthropic/claude-sonnet-4"` | Model of the proposal step |
| `:reflection-options` | none | Generation settings of the proposal step, such as `{:max-tokens 65536}`; they persist with the run and reach every proposal |
| `:reflection-prompt-template` | the library template | A string for every component, or a map from component name to string; each must hold `<curr_param>` and `<side_info>` and is checked before anything is recorded |
| `:max-reflection-tokens` | none | No round opens and no proposal starts once the recorded tokens reach it; one call may take the total past it by its own usage |
| `:metric-max-attempts`, `:metric-timeout-ms` | `3`, `300000` | Limits of the grading function |

The task model is whatever you put on the workflow's model steps. The reflection model is the proposal step's model. A model string selects its provider by prefix (`openrouter/*`, `anthropic/*`, `openai/*`, `google/*`) and needs that provider's key in the environment.

The default template asks the rewrite to include the domain facts the examples show. `gepa/general-rules-prompt-template` is the default plus three sentences that ask for general rules instead of copied example texts and leave out values each input already carries. Nothing selects it unless you pass it:

```clojure
:config {:reflection-prompt-template gepa/general-rules-prompt-template}
```

Structural metrics accept the configured key or its string or keyword equivalent, keeping namespaces. Exact spelling wins, even for nil.

---

## Continuing a run

A run continues the latest completed run of the same workflow by default. Pass `:inherit-from-previous false` to start fresh, or `:inherit-from optimization-id` to continue a particular run (including one that failed or is still recording; it is continued as of its last settled round).

A continuing run carries over the earlier run's candidates with their ancestry and rotation, its minibatch schedule and random stream position, its merge counters and the metric calls it spent. The same sequence of choices follows as if one run had continued. The earlier run's score for a candidate on a validation example is **reused only when it is the same evidence**: the example has identical content, the workflow content is identical, and the metric identity (kind, id, revision, configuration) is identical. A score that cannot be identified that way is evaluated again and charged to the new run. Carried candidates that lack scores are evaluated first.

A run the processor loop recorded before GEPA ran as workflows is continued the same way. Such a run recorded no seeded random stream, so the continuing run starts its stream from its own seed. Its recorded scores are reused when its stored datasets, its recorded metric identity and the execution that produced each score identify the example, the metric and the workflow. Its subsample evaluations and crossovers are kept as mutation and merge history.

```clojure
(gepa/get-continuation context optimization-id)
;; => {:query/result {:optimization-id #uuid "..."
;;                    :continues #uuid "..."          ;; nil for a run that continues nothing
;;                    :continues-runtime :tree        ;; or :legacy for a processor-loop run
;;                    :reused-scores 24
;;                    :unidentified-scores 0
;;                    :carried-candidates 3
;;                    :carried-metric-calls 61
;;                    :carried-rounds 5
;;                    :history {:mutations [...] :merges [...]}}}  ;; only for a :legacy run
```

`optimize!` also returns `:continues` for a run that continues another, and `get-progress` reports it.

---

## Crash recovery

A run is a durable ORC execution. A process that dies mid-run loses nothing that was recorded: every GEPA fact is recorded once under an identity derived from the run and the fact, so a step that runs again records nothing twice. ORC's recovery resumes the run's abandoned steps, and a model call or grading call that had completed is not made again.

Applications own runtime startup. Require `ai.obney.orc.gepa.interface` before starting Grain's registered processors and periodic triggers. Start the periodic trigger runtime with the application's event-store append capability and tenant enumeration, and stop it during shutdown. Requiring GEPA does not start a scheduler.

- **Automatically.** A registered periodic scan (every 30 seconds) starts the root run of an optimization that was recorded and never started, once it is older than a grace period. A processor records the failure of a root run that ended without completing the optimization, with the failed steps whose failure no fallback absorbed as the reason.
- **On request.** `(gepa/resume! context optimization-id)` does the same for one run, and reports `:reflection-tokens-used`. It is safe to call repeatedly:

  ```clojure
  (gepa/resume! context optimization-id)
  ;; => {:optimization-id #uuid "..." :status :resumed :boundary :root-run :reflection-tokens-used 1800}
  ;;  or {:status :resumed :boundary :root-dispatch ...}   the root was never started
  ;;  or {:status :already-terminal :terminal-event :gepa/optimization-completed ...}
  ```

- **Metrics.** After a restart, register custom metrics again ([Metric identity](#metric-identity)). A crash inside a metric that is not safe to repeat requires recovery attention.

Use a persistent event store for process recovery. Read the original terminal evidence of a run without executing anything with `(sheet/get-execution-result context tick-id)`; nil means no terminal result.

A run ends in exactly one of `:gepa/optimization-completed` and `:gepa/optimization-failed`; neither replaces the other.

---

## Resuming and publishing a winner

Optimization does not silently rewrite a workflow. Once a run is completed, apply its winner against the exact immutable source version it optimized:

```clojure
(gepa/apply-winner! context optimization-id 1)
;; => {:source-version 1
;;     :target-version 2
;;     :source-fingerprint "..."
;;     :target-fingerprint "..." ...}
```

The source version stays unchanged. GEPA updates the draft instructions, publishes a distinct version, and records `:gepa/winner-applied` linking the candidate and both fingerprints. A missing source version, a run that is not completed and a winner that names a workflow component that does not exist are rejected explicitly.

[Crash recovery](#crash-recovery) describes `resume!`.

---

## Optimization origin

Every workflow run an optimization starts, its own steps and every run of the target workflow with candidate instructions, carries the optimization as its **origin**, and the runs those runs delegate to inherit it. Work under an origin is never assessed automatically and never feeds Living Descriptions or harvest. The origin is also how you find the runs of an optimization in the event store.

---

## Testing GEPA workflows

Test the target workflow and the optimization with a scripted provider whose reply is computed from the request, and a deterministic metric. No model is called and the run is reproducible.

```clojure
(require '[ai.obney.orc.orc-service.interface :as sheet]
         '[ai.obney.orc.orc-service.test-helpers :as h]
         '[ai.obney.orc.gepa.interface :as gepa]
         '[clojure.string :as str])

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

;; The target answers 3x the question when its instruction says TIMES-3;
;; the proposal step always proposes that instruction.
(defn reply [request]
  (let [text (request-text request)]
    (if (str/includes? text "write a new instruction")
      {:reasoning "The answers are three times the question."
       :new-instruction "Answer the question. TIMES-3"}
      (let [times (if (str/includes? text "TIMES-3") 3 1)
            n (parse-long (second (re-find #"question: (\d+)" text)))]
        {:answer (str (* times n))}))))

(let [provider (keyword (str "gepa-test-" (random-uuid)))]
  (sheet/register-provider! provider {:provider :scripted :reply-fn reply})
  (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
    (let [sheet-id (sheet/build-workflow! ctx
                     (sheet/workflow "gepa-test"
                       (sheet/blackboard {:question :string :answer :string})
                       (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
                                  :reads [:question] :writes [:answer])))
          result (gepa/optimize! ctx
                   {:sheet-id sheet-id
                    :trainset [{"question" "1" "answer" "3"} {"question" "2" "answer" "6"}]
                    :valset   [{"question" "4" "answer" "12"}]
                    :metric-fn (fn [example output]
                                 {:score (if (= (get example "answer") (:answer output)) 1.0 0.0)
                                  :feedback (str "expected " (get example "answer"))})
                    :inherit-from-previous false
                    :config {:max-metric-calls 5 :reflection-minibatch-size 2}
                    :block? true})]
      (assert (= :completed (:status result)))
      (assert (= "Answer the question. TIMES-3"
                 (get-in result [:best-candidate :instructions "answer"]))))))
```

To test judges, run the judge's workflow against a scripted provider. To test recovery, stop a context's processors at a point your scripted provider reaches, start a new context on the same event store and call `gepa/resume!`.

---

## Troubleshooting

#### "The optimization was refused"

`optimize!` returns an anomaly (`:cognitect.anomalies/incorrect`) with the reason in `:cognitect.anomalies/message`: the workflow has no model step, a reflection prompt template lacks `<curr_param>` or `<side_info>`, a merge option is not a positive number, `:inherit-from` names no run or a run of another workflow, or the `:runtime` option was passed. Nothing is recorded for a refused call.

#### "Instruction not being used"

GEPA applies a candidate to the step whose `:name` equals the candidate's key. Check that the step has a stable name and that the instruction is the node's `:instruction`, not a blackboard value.

#### "All scores are 0"

Read the feedback in the proposal prompt. A grading function that reads a key the output does not have scores 0 for every example, and the default metric needs a named `answer`, `output` or `result` field. A metric that throws fails the evaluation instead of scoring 0, so uniform zeros mean the metric ran and found nothing right.

#### "The run failed"

`get-optimization-summary` returns `:error-message`. For a run whose workflow did not complete, the message names the failed steps whose failure no fallback absorbed, or, for a timeout, the step it was in and its limit.

#### "No improvement after optimization"

Increase `:max-metric-calls`, give the metric richer feedback, use a stronger `:reflection-lm`, or enlarge the trainset. A proposal is kept only when it strictly beats its parent on the minibatch.

#### "The run is still running after a restart"

Register custom metrics again with `gepa/register-metric!`, make sure the processors and the periodic trigger runtime are started, and call `gepa/resume!`.

---

## Building trainsets from the event store

The event store already holds each model step's real inputs and outputs. Trace snapshots carry shape, not values, so the evaluation component rehydrates real values from the run's recorded writes:

```clojure
(require '[ai.obney.orc.evaluation.interface :as eval])

(def traces (eval/get-llm-traces ctx {:sheet-id sheet-id :limit 50}))

;; Flat maps with string keys: the trace's inputs merged with its successful outputs,
;; so a structural metric can compare against the recorded answer.
(def examples
  (->> traces
       (filter #(= :success (:status %)))
       (map (fn [trace] (merge (:inputs trace) (:outputs trace))))
       (take 20)
       vec))
```

To find the examples that scored poorly, run a judge on the traces with `eval/run-judge` and sort by score; those are the examples worth putting in the trainset.
