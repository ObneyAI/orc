# Judges and feedback for GEPA

Use this readiness check when assessments become optimization evidence. Reflection
pairing, component rotation, reflection templates, the reflection token budget and
provider cost are described below. Optimization quality remains task-specific:
judge it on an untouched holdout. Native background judging, custom judge trees and
GEPA metric calls are distinct paths; verify the one actually consumed.

## Use the judge the job needs

Built-in dimensions are options. A task-specific judge can be a registered
subbehavior that gathers authoritative evidence, checks exact domain invariants,
delegates semantic criteria, and reconciles the results into a described band and
feedback. Use [judge composition](compose-judges.md) to select that structure.
Deterministic checks can establish arithmetic, identity or committed effects;
semantic checks assess meaning, sufficiency and source support. Preserve which
criterion produced each finding and any critical requirement that limits the
overall band. An average of unrelated passing checks must not erase it.

An explicit optimization metric can invoke that judge subbehavior with the selected
producer artifact and its evidence, then consume its validated score and feedback.
The judge's own goal, rubric and evidence contract stay fixed while the producer
instruction changes. Verify the whole delegated assessment and feedback path;
generic built-in response extraction is not a prerequisite. Do not substitute a producer's own success verdict for an
independent task assessment.

## Establish the assessment contract

- Identify the assessed execution, dataset example, candidate instruction version,
  exact output artifact, rubric and evidence versions. Keep these identities with
  the score and feedback through persistence, reflection and replay.
- Select output keys or an explicit projection. A leading rationale string is not
  interchangeable with a structured decision or specialist deliverable. Include
  relevant inputs, authoritative sources and actual tool effects. Use
  [evidence and runtime](evidence-and-runtime.md) and
  [blackboard contracts](../../orc-blackboard-contracts/SKILL.md) for context flow.
- Hold the task and rubric stable while varying candidate instructions. Judge
  against the intended goal, not whether the candidate obeyed its newly weakened
  instruction. Use described bands and [calibration](rubrics-and-calibration.md).
- Require feedback that names the unmet criterion, supporting evidence and useful
  correction. A score restatement, empty text or evaluator exception is not
  improvement feedback. Evidence can justify several valid routes; avoid labels
  that unnecessarily mandate one specialist itinerary.
- Preserve evaluator failure, pending work, insufficient evidence and genuine
  lowest-band performance separately. Report assessment coverage through
  [reporting](reporting.md); exclude failed assessments from ordinary fitness.

Score-only decision judges can support monitoring. They do not generate feedback.
If another evaluator supplies feedback, preserve its separate provenance and
verify that it concerns the same execution and rubric; do not present an invented
explanation as the score-only model's reasoning.

## Keep datasets and attribution distinct

Use execution history and reviewed synthetic cases to target an observed weakness.
Record label provenance: a successful tick and a producer's own approval are not
correctness labels. Include incomplete evidence, changed constraints, completed
effects and legitimate alternative solutions when relevant to the weakness.

Distinguish development/training examples, candidate-selection examples and an
untouched final evaluation set. Record which sets feed reflection. Any example
used to revise or select instructions is no longer an untouched final holdout.
Distinct training and validation sets are supported: reflection draws only from
the parent's evaluation on a training minibatch, and the validation set never
feeds it. Every value in a trainset or valset example (inputs and outputs) must
be `:gepa/example-value` data: nil, a boolean, string, character, keyword, symbol,
number, UUID, date, offset timestamp, or a sequence, set or map of those. The
optimization command schemas reject anything else, including records and live
objects, so convert examples to plain data before storing them.

Trace one deliberately distinct example through input → produced output → judge
evidence → grade/feedback → persisted record → reflection input. Repeat with
reordered examples and different training/selection lengths. Index equality across
two datasets does not establish example identity. Verify the optimized instruction
actually reaches its target provider: a candidate runs through the `:instructions`
option of `orc/execute`, and each model node's trace records the instruction it
ran with. For native decisions, verify instruction
overrides and native question context through
[decision models](../../orc-decision-models/SKILL.md) and
[model/SIO setup](../../orc-model-sio/SKILL.md).

## Evaluation as workflows, and recovery

A GEPA run is a set of ORC workflows. Each example is graded inside an evaluation
workflow: a code step unpacks the example, the target workflow runs as a delegated
child with the candidate's instructions, and a grading step invokes the metric (or
the built-in judge workflows as child runs). Every attempt at grading is recorded
before the metric runs; `invoke-once!` and `run-bounded` in `gepa/core/logic.clj`
return failed status for a metric exception and unknown status for a timeout, and
neither becomes a zero. The run is an ordinary durable execution, so ORC's recovery
resumes abandoned steps and a completed model or grading call is not made again.

Restore custom metrics before a restarted process resumes a run:

```clojure
(gepa/register-metric! context persisted-descriptor metric-fn)
(gepa/resume! context optimization-id)
```

`register-metric!` restores the trusted two-argument metric under tenant, metric ID
and revision. A missing registration yields `:recovery-required`; no default metric
is substituted. A registered periodic scan starts the root run of an optimization
that was recorded and never started; `resume!` does the same for one run. Restore
providers and other trusted capabilities too. A metric retry requires the persisted
retry-safe policy and remaining attempts, and each attempt is charged. A timeout does
not prove remote work stopped.

This path is distinct from attached judge assessments, which have durable requests
and outcomes but launch process-local background futures. GEPA recovery does not
establish recovery or bounded admission for attached judges. Workflow runs under an
optimization carry its origin, so an attached judge never assesses them.

## Configuring reflection

Each round records, before any reflection, its parent, component and distinct
training minibatch indices (`:gepa/round-started`). It evaluates the parent on that
minibatch and builds every reflective example from those results, so each example's
inputs, generated output and feedback belong to one training example. A parent
perfect on its minibatch is skipped before any proposal; the acceptance gate
compares the child with the parent's evaluation on the same minibatch, as the
Python GEPA library does.

Components rotate per candidate, always: round-robin over sorted component
names. A round that reaches reflection advances the pointer; a skipped perfect
parent does not. A child starts at the furthest pointer among its parents.

Options, each defaulting to GEPA's behavior:

- `:reflection-prompt-template`: one template, or a map from component name
  (string keys) to template. Both `<curr_param>` and `<side_info>` are required;
  startup validation checks only that each template is a string with those
  placeholders. A map key that matches no
  component is ignored, and components without a template use the default.
- `gepa/general-rules-prompt-template`: GEPA's template plus three sentences
  asking for general rules instead of copied examples, and for leaving out
  values each input already carries. In one A/B on a
  decision step (one run per arm, distinct sets) the default template's three
  rewrites quoted seven full training sentences and copied example names and
  values; the general-rules template's quoted none in full. A later run with it
  still quoted one short line in some rewrites. The best held-out aggregate was
  equal (0.767), so the gain is in copying, not in score. Use it when task inputs carry their own facts. The default asks the
  rewrite to include domain facts, which suits tasks whose inputs do not.
- `:max-reflection-tokens`: summed from the recorded proposal calls, checked when a
  round opens and before each proposal (one call may overshoot by its own
  usage). It finishes like the metric budget; `get-progress` and `resume!` report the tokens
  used.
- A provider-reported cost is kept in the recorded proposal call. OpenRouter
  returns it when asked, for example
  `:reflection-options {:extra-body {:usage {:include true}}}`.

## Acceptance and noise

In GEPA and in ORC the minibatch check is a cheap filter that decides which
proposals receive a full validation evaluation; the best candidate is chosen by
validation scores. Task-model noise can let a weak proposal through the filter
(wasted calls) or filter out a good one. It does not choose the winner. To reduce
noise:

- use a larger validation set (task-model calls are usually cheap);
- use a larger `:reflection-minibatch-size`;
- remove workflow components that never run;
- repeat the check on the top candidates;
- judge the result once on an untouched holdout.

## Adapter limits

Checked against the GEPA source in ORC (`core/logic.clj`, which holds the metric and
metric-runtime functions and the workflow builders, and `core/todo_processors.clj`,
which holds the workflows' code steps):

- **Evaluator failure.** A thrown or timed-out metric, or a failed workflow, is not
  scored. `invoke-once!` (`core/logic.clj`) returns a failed or unknown status and
  the grading step (`tree-grade`, `core/todo_processors.clj`) fails the example's
  evaluation with no grade. A metric result outside 0 to 1, non-numeric, or with
  non-string feedback is also failed (`:invalid-metric-result`). A failed example
  evaluation fails its round and the run records the cause. A built-in judge
  workflow that fails, or writes no valid band or no feedback, fails the evaluation
  instead of returning a score.
- **Artifact selection.** The built-in judges receive the target's declared output
  fields, laid out as one evidence value. A custom metric owns artifact selection
  and evidence assembly when the outputs are ambiguous or structured.
- **Not established.** Model grading quality and optimization improvement are task
  specific; these checks cover adapter mechanics only.

Inspect `gepa/core/todo_processors.clj` (grading and round steps) and
`gepa/core/logic.clj` (judge dimensions, workflow builders) in the consuming
revision, and rerun the boundary you depend on. Background judge behavior does not
establish GEPA behavior.

After the boundaries pass, optimize one measured weakness with unrelated topology
and instructions fixed. Evaluate untouched cases and the assembled tree; retain
failed candidates and report the limits of observed transfer.
