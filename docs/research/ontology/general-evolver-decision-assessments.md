# Cheap decisions and judgments in the general ontology evolver

Read this with the [alignment and checkpoint plan](../../build-timeline/handoff-plan/general-evolver-alignment-and-checkpoints.md),
[competitive lessons](general-evolver-competitive-lessons.md), and
[source audit](general-evolver-source-audit.md). The
[original implementation handoff](/Users/darylroberts/Desktop/ORC-ONTOLOGY-EVOLUTION-HANDOFF.md)
still owns continuation order, accepted obligations, and execution restrictions.

Canonical [repository document](general-evolver-decision-assessments.md).
Desktop reading copy: [ORC-ONTOLOGY-DECISION-ASSESSMENTS.md](/Users/darylroberts/Desktop/ORC-ONTOLOGY-DECISION-ASSESSMENTS.md).
Update the repository document and refresh the reading copies together.

## 1. Accepted choices and the emphasis on width

The owner accepted **A: a small, independently checked, source-anchored reference
set frozen before evaluation**. They also requested reconsidering B because native
decision models make broad judgments cheaper. A establishes what the inspected
cases should mean; broader assessments can discover errors outside that set.
Those purposes can coexist.

**Accepted initial authority policy:** add broad assessment alongside the first
evidence checkpoints, initially reporting rather than changing graph effects.
Compare each bounded task with checked cases, then consider using that task inside
an existing decision or repair seam. The owner emphasized wide, parallel checking
and effective use of the decision-model skill. This accepts the reporting-first
sequence; it does not accept automatic identity adjudication or a particular new
inline gate.

The ontology already contains semantic judgments. The
[resilient Model gate](../../../components/ontology/src/ai/obney/orc/ontology/core/model_subbehavior.clj#L687)
assesses usability, and the [CQ runner](../../../components/ontology/src/ai/obney/orc/ontology/core/cq_runner.clj#L58)
retrieves evidence before invoking an injected judge returning verdict, reasoning,
evidence URIs, and gaps. Cheaper native decisions are an execution improvement and
an opportunity for wider coverage, not the introduction of semantics into ORC.

## 2. What the skills collection actually proves

The inspected `/Users/darylroberts/Desktop/Code/orc-skills` is a skills directory,
not a Git checkout. Its [revision record](/Users/darylroberts/Desktop/Code/orc-skills/REVISION.md)
pins current guidance to ORC `1851212396cced2fc4533fda30b824bd4b691390`.
The dirty ontology worktree remains on `c00bda7e4aa509602b47419a7d9b4f579568a89f`.
The current pin exists locally as a Git object; the separate `orc-main` checkout
is older and must not be assumed to match it.

### Recorded economics, with their actual denominator

The [judge campaign report](/Users/darylroberts/Desktop/Code/orc-skills/experiments/judges/REPORT.md#L40)
and [transport-derived summary](/Users/darylroberts/Desktop/Code/orc-skills/experiments/judges/study/measured-provider-summary.edn)
retain the following results from a historical experiment at ORC
`490816267b76b0428c53437052980a25f5905209`:

| Recorded measure | Ordinary generative judge | Native Jev Score judge |
|---|---|---|
| Model | `google/gemini-2.5-flash` | Requested `typesafe/jev-1.13`; reported `typesafe/jev-1.13-20260917` |
| Constructed cases / validated final results | 25 / 25 | 25 / 25 |
| Provider attempts / HTTP successes | 25 / 25 | 26 / 25 |
| Median successful wire latency | 2,982.636 ms | 416.54 ms |
| Sum of reported usage costs | $0.0332922 | $0.000840126 |
| Results within reviewed construction ranges | 20 / 25 | 18 / 25 |

This is approximately **7.16 times lower median latency and 39.63 times lower
reported cost in this campaign**. It makes broader checking plausible. It does
not establish current ontology latency, end-to-end throughput, billing totals,
or model accuracy on unseen sources. Costs absent from failed responses are absent
from the sum. The case definitions explicitly record
[non-human-gold construction provenance](/Users/darylroberts/Desktop/Code/orc-skills/experiments/judges/study/src/judges_study/cases.clj#L90);
some permit a range of acceptable bands. They are not a held-out ontology study.

Two saved Jev answers were initially rejected by a too-strict rounding validator;
correcting that harness and replaying retained responses required no new provider
calls. An experiment adapter also overwrote task instructions before it was fixed.
These are measurement lessons, not evidence that invalid results should be accepted.

The older synthetic decision example performed zero provider HTTP calls. Current
merged guidance retains six actual native/conversational calls and focused contract
proofs, but those do not establish ontology-specific calibration. Read the
[proof limits](/Users/darylroberts/Desktop/Code/orc-skills/orc-decision-models/references/current-proofs-and-limits.md).
This review made no new provider calls or test runs.

### Feature compatibility is a separate checkpoint

| Mechanism | Dirty ontology branch | ORC at the current skills pin |
|---|---|---|
| Boolean semantic gate | Existing `llm-condition` | Updated shared execution policy and invalid-output evidence |
| Retained finite answer | Ordinary structured `llm` can return enums | Public `llm-decision`, exactly one answer write |
| Registered native decision protocol | No adapter found in inspected production paths | `:protocol :decision`, native Noul and Choice |
| Multiple native questions on one state | No native adapter found | Lower-level `llm/predict`; one finite leaf still asks one question |
| Native Score | Custom integration needed | Still custom integration; not a registered Score leaf |
| Provider usage and model identity | Existing condition path has narrower completion metadata | Registered finite nodes use normal accounting and family queries; deliberate lower-level batches require a verified caller seam |

Source-checked details at the current pin are in the
[decision contracts](/Users/darylroberts/Desktop/Code/orc-skills/orc-decision-models/references/contracts-and-observability.md)
and [native integration guide](/Users/darylroberts/Desktop/Code/orc-skills/orc-decision-models/references/jev.md).
A valid false/none is successful assessment data in `llm-decision`. A false
`llm-condition` controls failure of that predicate. Invalid output, transport
failure, and a substantive negative assessment must remain distinguishable.

The registered adapter posts `{model,state,questions}` to OpenRouter's
`/api/alpha/decisions`; the historical Score client used `/api/v1/systemone`.
Pin the actual provider and endpoint. Naming Jev as a chat model does not activate
the decision protocol. A node selects a registered decision-provider alias.

At `185121`, a public boolean `:abstain false` build defect is recorded. Native
Noul has no separate confidence; a universal confidence floor would make missing
confidence abstain rather than improve correctness. Prefer a described finite
choice containing an honest defer/insufficient-evidence outcome when needed.
Choice confidence is not measured task correctness. Preserve raw distributions
and the provider's rounding resolution instead of inventing confidence.

Obtaining this leaf is not a trivial wholesale merge: the ORC/LLM comparison spans
185 files and includes runtime/event ownership, Grain/SIO pins, and disappearance
of feature-specific source/sandbox tool paths. First prove a compatible seam. A
separate, read-only assessment runtime can inspect exported immutable packets;
do not load two incompatible ORC versions into one JVM or build a second ontology
pipeline merely for the demonstration.

## 3. External providers: availability differs from local integration

These are observations from current primary documentation, not fresh provider
measurements. Prices and hosted limits can change; verify them when a trial starts.
Only Jev has retained native integration evidence in the inspected local packet.
No Laya, Clef, or native OpenAI decision adapter was found in the inspected ORC
production paths at `185121`. Ordinary OpenAI chat calls are a different route.

| Provider | Primary documented capability and economics | Consequence for an ontology trial |
|---|---|---|
| Jev 1.13 | Text-only typed decisions, $0.042 per million input tokens, output free. TypeSafe documents 64k total request tokens and 32k for state plus the longest question. [Models](https://docs.typesafe.ai/models), [OpenRouter listing](https://openrouter.ai/typesafe/jev-1.13). | Best first integration baseline because ORC already has actual retained native receipts. Context selection and task-specific correctness still need measurement. |
| Clef / Clef-flash | Open weights under Apache 2.0. Hosted Clef is $0.240 per million input tokens with about 64k context; Flash is $0.038 with 24,576 tokens. No output-token charge. [Clef](https://developers.cloudflare.com/workers-ai/models/clef/), [Flash](https://developers.cloudflare.com/workers-ai/models/clef-flash/), [release](https://developers.cloudflare.com/changelog/post/2026-10-01-clef-workers-ai/). | Strong alternative for hosted or eventual self-hosted checks. Hosted transport/authentication still need an adapter even where SystemOne shapes match. Detect state truncation before interpreting a verdict. |
| Laya | Apache 2.0 encoder-based checkpoints: small English and multilingual models, plus a specialized typed-decisions checkpoint. The author's card reports weak base zero-shot typed decisions, short default context, option-label sensitivity, and overconfidence needing domain calibration. [Author's model card](https://huggingface.co/convaiinnovations/laya). | Candidate for measured, specialized local checks later. Its speed does not justify choosing it as the general unseen-domain judge. Self-hosted inference consumes hardware and operational resources. |
| OpenAI Decisions | Public beta `POST /v1/decisions`, currently `gpt-6-luna`, text/images, predicate/choice/score; $0.10 per million input tokens, no output-token charge, with documented processing/context premiums. [Official guide](https://developers.openai.com/api/docs/guides/decisions). | A real additional comparison route. It uses `input`, named questions and an answers array rather than ORC's current Jev wire shape. A distinct adapter must preserve refusal and result semantics. |

Provider benchmark wins must not be treated as universal. Cloudflare's own
[model-card benchmark](https://huggingface.co/Cloudflare/clef) reports RAGTruth F1
79.4 for full Clef, **35.6 for Flash**, and 76.5 for Jev; on GPQA Diamond it reports 48.0,
51.0, and 78.3 respectively. These author-run comparisons are not ontology tests.
They nevertheless argue against selecting one cheapest model for every task.
The same card documents SystemOne compatibility and a self-hosted encoder's default
16,384-token input cap, distinct from hosted model context. Record serving settings.

The newer [Cloudflare update](https://developers.cloudflare.com/changelog/post/2026-10-09-clef-omni-workers-ai/)
explicitly pairs Flash's price reduction with a smaller hosted context. Lower
inference price must be assessed together with evidence coverage.

Preserve provider-specific result semantics in an adapter. For example, OpenAI's
`score` is a probability-weighted level index; the retained ORC score-only judge
uses a uniquely most-probable band as its main grade and stores expectation
separately. Rounding an expected score into a band silently changes that judgment.
Likewise, do not apply Jev's confidence-validation formula to a different provider
without verifying its definition. [Score-only contract](/Users/darylroberts/Desktop/Code/orc-skills/orc-judges/references/decision-judges.md).

Cloudflare also documents an additional multimodal Clef-omni option at $0.150 per
million input tokens with about 64k context. It can accept audio/video directly.
That could help later media assessment, but it does not replace the source anchors
and extracted statements needed to maintain an explainable ontology.
[Provider model page](https://developers.cloudflare.com/workers-ai/models/clef-omni/).

Jev's own [jaggedness guide](https://docs.typesafe.ai/model-jaggedness/jev-1.13)
identifies arithmetic, layered reasoning, irrelevant context, adversarial state,
and option-order sensitivity as weaknesses. Keep exact calculation in code and
retrieve the evidence a bounded semantic question needs. Guaranteed output shape
does not guarantee a correct interpretation of that evidence.

## 4. Where broad checking can help the existing pipeline

These are candidate assessments, not new autonomous graph policies. The runtime
and application should retain the selected evidence snapshot and raw assessment.

| Existing stage / seam | Useful bounded question | What must remain outside that finite answer |
|---|---|---|
| Survey / Model | Does the proposed type and grain fit these source records and the goal? Is relevant evidence omitted? | Exploring an unfamiliar source, proposing new types/keys/axioms, writing a complete Model-spec and justification. |
| Extract | Is this claim supported, contradicted, or insufficiently supported by these passages? Are units, negation, time and scope preserved? | Generating transforms and previously unseen values; deterministic full-scope execution and receipts. |
| Reconcile | Same referent, related referent, distinct referent, or unresolved among retrieved candidates? | Retrieving candidates, establishing durable identity, authorizing merge/rekey effects. Current cheap cascade uses `:llm-budget 0`; changing it is a policy change. |
| Axiom / proposed edges | Do the supplied statements support this direction and qualified relation? Is association being confused with identity or subclass? | Formal constraint checking, joint-proposal consistency, and evidence absent from the packet. |
| Validate / CQ | Does the supplied evidence support pass, explicit fail, or unknown? Which already-defined repair route fits this demonstrated gap? | New evidence gathering, genuine reasoning and gap descriptions required by the existing judge contract, and objective/goal policy. |
| Maintain / checkpoint regression | Does this contribution change a protected earlier answer? Are related claims qualified consistently? | Source correction, surviving-support repair, temporal authority, release policy, or historical reformation not yet implemented. |

Continue ColBERT, embeddings, lexical retrieval, and BFS/spreading activation.
A classifier cannot select an identity candidate retrieval omitted. Measure
candidate/evidence recall separately from the judge's verdict quality. Silence in
a retrieved packet cannot establish global absence without an explicit closure
contract. Check whole-goal outcomes after stage work; an average of easy local
grades does not establish a useful ontology.

Batch independent questions that share immutable evidence. Sequence questions
whose inputs depend on a preceding retrieval, decision, or graph change. Compare
batched and separate calls on the same checked cases before attributing speedup.
Use a generative follow-up for actual explanations or proposed repairs when a
cheap assessment identifies trouble. Retain the finite verdict separately; never
fabricate reasoning or evidence IDs to satisfy a richer API.

### Wide assessment follows the skill's composition rules

Read the owning [decision skill](/Users/darylroberts/Desktop/Code/orc-skills/orc-decision-models/SKILL.md),
[tree patterns](/Users/darylroberts/Desktop/Code/orc-skills/orc-decision-models/references/tree-patterns.md),
[native batching guidance](/Users/darylroberts/Desktop/Code/orc-skills/orc-decision-models/references/jev.md),
and [specialist composition](/Users/darylroberts/Desktop/Code/orc-skills/orc-compose-specialists/SKILL.md)
before choosing actual APIs. Their current pin is ahead of this feature branch.

| Mechanism | Effective use in the assessment track | Required contract |
|---|---|---|
| Several questions in one native request | Atomic checks sharing the same relevant evidence, with boolean/enum outputs mapped by the registered lower-level `llm/predict` path | One `llm-decision` still produces exactly one answer/write. A deliberate batch needs its own verified caller, question correlation, metadata retention and accounting. Sibling questions cannot observe sibling answers. |
| Independent ORC leaves or delegated specialists | Different subjects, criteria or evidence packets can be assessed in parallel | Disjoint writes, immutable input versions, explicit partial/failure outcomes and complete aggregation. Check the actual runtime's parallel completion policies before authoring. |
| Concurrent graph effects | Only separately authorized compatible operations, after an accepted effect contract | Broad assessment permission does not authorize these. Freshness, compatibility, idempotence and projected outcomes need their own proof. |

The proposed reporting composition is:

```text
freeze source/artifact/graph evidence and enumerate subjects + questions
  -> group independent questions by relevant shared evidence
  -> native batches and/or parallel ORC assessment specialists
  -> validate subject/question IDs, outcomes, coverage and contradictions
  -> persist findings and display progress plus the assembled report
  -> obtain additional evidence or explanation when needed
  -> reassess the resulting new snapshot
```

This is a conceptual composition, not a ready-to-build DSL fragment. Each question
has an explicit subject and self-contained instructions/criteria. Preserve opaque
candidate IDs verbatim. Native input schema descriptions do not automatically
reach state; inspect the actual wire request for the meanings and evidence required
to decide. Keep the packet relevant rather than repeating an entire ontology in
every request. Include a described insufficient-evidence/unresolved outcome where
the task needs one; do not invent confidence to make a boolean uncertain.

For a welder transcript, claim support, time/scope preservation, and explicit
hypothetical identity checks against each retrieved occupation candidate can run
together on the supplied snapshot. Checking the relationship consequences of
"the candidate you chose" requires either an explicit hypothetical check for each
candidate or a subsequent step containing the selected candidate and its evidence.
Fetching a chosen source and judging its contents likewise needs a new observation.
Parallelism follows those dependencies, not the apparent similarity of questions.

Independent absolute support/relevance checks can assess many candidates without
forcing a single winner. Choice selects among its offered alternatives; do not
compare normalized Choice probabilities from different candidate groups as absolute
relevance. Report candidate/evidence coverage so widening judgment does not conceal
retrieval omissions.

The host collects every eligible/selected subject and question ID with assessed,
omitted, pending, failed or ungradable status. Missing results are not negative
judgments. Preserve contradictory valid assessments; do not average "supported"
and "contradicted" into acceptance. Valid semantic negatives are successful
assessment data, so a reporting panel must not stop at the first negative result
or first successful sibling. Show useful early findings while remaining work is
pending, and label the assembled panel's coverage separately from its verdicts.
Whole-goal assessment still follows completion of the relevant stage work.

For `map-each`, inspect the consuming revision's primitive-leaf and explicit-write
contract. A compacted partial result vector cannot prove coverage by index; retain
item identities and execution evidence. Do not assume a composite/delegate body is
a supported parallel collector.

Partition payloads to respect actual provider context/request limits, retain all
declared work, and make truncation or unavailable evidence visible. In-flight
concurrency and backpressure are execution mechanics, not permission to impose
an exploratory spending, token or elapsed-time cap or silently sample the scope.

## 5. Proposed readiness checkpoints for the assessment track

These planning labels carry no new obligation IDs or acceptance credit. They run
alongside C0–C6 and the current implementation dependencies, not ahead of mandatory
canonical ownership fixes. Future behavioral slices need their own Allium/TDD loop.

| Checkpoint | Concrete proof / tests to specify | Inspectable output and permitted claim |
|---|---|---|
| J0 — One trustworthy assessment receipt | Inspect real adapter/API compatibility. Through its public interface, exercise valid negative, missing/out-of-set answer, malformed distribution, refusal where supported, transport failure and actual usage/model identity. Replay a saved response before a live call to rule out harness mistakes. Then specify batch/parallel collection proofs for subject/question correlation, reordered/missing/duplicate IDs, typed partial coverage, contradictory valid answers and evidence-version mismatch. | One raw request/response and application readback, with evidence/rubric identities, followed by separately identified collection proof. Claims transport and retention work; no accuracy claim. |
| J1 — Task quality on checked cases | Use frozen A cases plus untouched validation cases for claim support, identity and qualifier preservation. Include near-name distinct entities, aliases, negation, explicit unknown, contradicted evidence, and a deliberately omitted candidate. Compare the same questions/evidence/options individually and in independent batches. Report error counts by task and source family; evaluate abstentions separately. | Per-case source references, verdicts, disagreements and confusion tables. Shows whether one task merits wider observation; no universal provider ranking. |
| J2 — Broad observation on a real source pass | Assess declared outputs and selected protected questions from C1–C4. Check completion coverage, failures/ungradable states, restart/duplicate recording, evidence versions and public report readback. Review detected problems and some apparent successes independently. Record eligible/selected/assessed/omitted/pending/failed/ungradable identities, physical calls/retries, time to first useful finding and whole-checkpoint latency. | A readable stage-linked report containing actual defects, omissions and false alarms. Shows diagnosis value and real end-to-end overhead before adding new effects. One completed sibling does not complete a required panel. |
| J3 — Transfer and stability | Freeze workflow/rubric before unfamiliar C5 input. Change labels, choice order, batch grouping, context length, irrelevant detail, language where in scope, and embedded evaluator instructions. Compare identical checked questions/evidence in individual calls and varied batches; do not confuse changed Choice alternatives with the same question. Keep a held-out set unexposed during prompt/model tuning. | Task-specific transfer/stability report. Distinguishes a reusable judgment from a classifier tuned to familiar education/career cases. |
| J4 — One bounded inline use, if accepted | Specify one effect seam only after its actual predecessor API is inspected. Confirm weak/missing evidence routes to the agreed unresolved behavior; invalid transport/output cannot masquerade as semantic false. Demonstrate stale-snapshot rejection, authorized effects, durable replay and protected-answer outcomes. | Before/after correctness and repair outcomes for the same inputs, plus actual calls/latency/cost. Demonstrates incremental benefit; no broad autonomous merge policy follows. |

The first provider baseline should use retained Jev integration. Compare ordinary
generative judging and at least one independently implemented alternative when
the seam is credible. Pick by task error behavior and useful diagnosis, not vendor
benchmark rank. Add another provider when it answers a live uncertainty; do not
make finishing every adapter a prerequisite for early evidence.

Report false merges, missed matches, unsupported assertions, qualifier loss,
unknown/defer rates, evidence/candidate coverage, and ungradable/provider failures
separately. For probability-based routing, assess calibration on labeled validation
cases by task/provider/version and choose thresholds through an explicit product
trade-off. No arbitrary numeric acceptance targets are ratified here.

Cheap observations should shorten diagnosis, but could add latency, retrieval and
review work. Measure checkpoint overhead and the number of confirmed defects found,
alongside raw inference economics. Keep all attempts and interventions. Use no
exploratory spending, token or time caps; record actual consumption.

## 6. Evidence ownership and remaining ORC limitations

Use application-owned assessment records carrying completion identity, Run and
Source-pass/snapshot identity, evidence coordinates/digests, question/rubric version,
provider/endpoint/requested and resolved model, raw result, validated outcome,
attempt, elapsed time, supplied usage/cost, and separate adjudication. Model
assessment and host acceptance policy are distinct records. Invalidate or reassess
after relevant evidence changes; do not silently attach an old verdict to new facts.

The [judge guidance](/Users/darylroberts/Desktop/Code/orc-skills/orc-judges/SKILL.md)
and [revision limitations](/Users/darylroberts/Desktop/Code/orc-skills/REVISION.md)
retain scope, lifecycle, repeated-execution identity, and cancellation limitations.
Background futures are not a durable assessment queue. Native judge attachments
do not support every composite/delegate scope, and repeated completion scores can
collapse under narrower identities. The merged finite-decision work did not fix
these. Explicit application composition and durable reporting can provide the
early assessment path without pretending native jobs are complete.

Custom HTTP Score clients own their transport/accounting. Registered finite
nodes have normal ORC accounting. A deliberate lower-level `llm/predict` batch
returns model/usage metadata, but registration alone does not produce canonical
node completion or family usage. Its caller must prove physical-attempt ownership,
metadata forwarding and durable records through the actual invocation seam. Record
a batch's physical usage once and link its per-question assessments; do not multiply
that cost by question count. Retained guidance also identifies missing normalized
conversational cost. Report supplied costs separately from unknown cost and billing
reconciliation. Do not enable self-improving learning merely to monitor ontology
quality.

## 7. Verification boundary and continuation

Two fresh agents traced the skill experiments and actual feature/main compatibility;
the root independently read material source and measurement files and checked
primary provider documentation. This document records source inspection and
historical experiments. No fresh Clojure tests, provider inference, benchmark,
store mutation, code/spec change, merge or acceptance-ledger change occurred.

The owner accepted **new broad checks reporting immediately and earning individual
inline roles through evidence**, with width and parallelism designed according to
the owning skills. A's frozen reference method and this initial authority policy
are settled. Existing Model/CQ/EV15 gates remain authoritative. The next engineering
step is J0's actual compatibility/receipt proof followed by collection evidence;
the next product grill should address a real unresolved policy exposed by the
checkpoints, not reopen these choices.
