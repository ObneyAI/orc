# EV-7 attributed extraction — distillation dossier / grill input

## Scope

This dossier covers only extraction attempts and execution failures belonging to one caller-selected, goal-scoped
Evolution run and its target Ontology. It excludes behavior-memory, R-inject, harvesting, behavior minting,
self-learning ownership, legacy build coordination, logging, and deployment infrastructure.

## Verified mechanism (code-mapped)

- `run-evolution!` creates or joins one tenant-scoped Evolution record, dispatches the published canonical workflow
  under a deterministic root tick, and links the run to that durable execution.
- The producer-owned start command creates one pending Source pass per requested Source. Each pass currently starts
  with `selected-containers []` and `extraction-attempts []`.
- Existing Extract already performs bounded per-container fan-out without requiring a new ORC node kind. Its code
  orchestrator selects supplied container descriptors (or a bounded fallback), launches one real child tick per
  container with the parent tick identity, preserves input order, isolates thrown children, and retains mixed outcomes
  in its returned report.
- ORC already exposes durable tick, execution-context, blackboard/value-log, trace, and trace-family reads. The existing
  Evolution budget ledger demonstrates how Ontology validates a real descendant trace against the linked root.
- Existing Extract unit tests prove bounded scheduling and mixed-result isolation, but fake `dsl/execute` and
  blackboard reads. They do not prove Grain attempt/failure facts or real Evolution/child-trace attribution.

## Missing durable behavior

- No command/event/schema/read model/query publicly records the selected container set, a Container extraction attempt,
  an Execution failure, or an optional stage degradation.
- The child tick ID, execution timing, and exact terminal evidence are discarded from clean Extract output and lost
  entirely from the thrown-child marker.
- `SourcePass.selected_containers` has no producer after its empty initialization. Consequently,
  `EverySelectedContainerHasABoundedAttributedAttempt` is currently vacuous.
- `finalize-evolution-terminal` supports the terminal shape needed for mandatory stage failure, but current cause
  recognition covers cancellation, timeout, budget exhaustion, and safety cap only; it always writes `failed-stage`
  nil for these paths.
- Existing Source refusal facts are Ontology/Source-level intentional refusals. They are not run/pass/trace-owned
  Execution failures and must not be reused for system/delegate faults.

## Current specification impact

The EV-7 intent is still correct, but its producer and identity semantics are under-specified. The current 14 stable
obligations are `0 covered, 14 uncovered`; do not propagate them until the grill decisions below are tended. The live
ontology plan contains 535 obligations. Allium check/analyse remain at the recorded ontology baseline of 92 diagnostics
(88 information, 4 warnings), zero errors and zero findings. The missing attempt and stage-failure producers appear as
unreachable-trigger diagnostics; zero findings does not imply implementation completeness.

The specification needs targeted clarification for:

- selected-container production and stable stored identity;
- attempt granularity, stable identity, crash/retry idempotency, and attempt bound ownership;
- server-derived outcome, counts, reasons, and timestamps;
- the meaning of `refused` versus Source refusal;
- Execution failure granularity and its relationship to attempts/passes;
- mixed child outcome policy at the stage boundary;
- durable optional degradation state;
- cause-first mandatory terminalization;
- production wrapper ownership versus EV-14 canonical assembly.

## Harness traps

- Tick creation can precede trace-family projection. Settle the public projections before family assertions.
- Never accept the Extract return map alone; read the child tick, context, values, Grain event, and projection.
- Process-local futures and semaphores prove bounded scheduling, not durable retry/resume.
- A child can terminate before the parent records its domain fact; crash reconciliation must backfill exactly once.
- Do not force `:map-each`: the current topology is intentionally free, and composite map-each leaves have known
  attribution hazards under parallel execution.
- Do not route through legacy `run-central-evolver!`; EV-7 must compose with the canonical `run-evolution!` execution.

## Proposed tracer order after tend

1. Durable selected set plus one successful attributed attempt.
2. Mixed success/fault: two attempts, one Execution failure, zero fabricated Source refusals.
3. Retry/idempotency/bound and crash reconciliation.
4. Failure ownership/mismatch rejection.
5. Mandatory stage failure to one immutable exact-stage Terminal account.
6. Optional stage failure to durable degradation while the run remains eligible to continue.
7. Full public canonical readback with Grain and ORC trace-family evidence.

## Grill decisions

Resolve one at a time using `/grill-with-docs`; recommendations are not decisions until ratified.

1. **Ratified — attempt granularity and identity.** One Container extraction attempt is one terminal per-container child
   ORC Execution/tick. Internal provider/node retries stay inside it; a genuinely new child trace is a new attempt.
   Stable identity is the tuple `(Evolution run, Source pass, stable Container key, child Execution trace)`. The same
   terminal child may be reconciled/backfilled exactly once after a crash and can never create duplicate attempt facts.
2. **Ratified — durable selected set and representation.** Before any extraction child starts, a producer-owned fact
   records the Source pass's exact selected Container keys. A Container key is stable and unique within that Source;
   the structured medium-specific descriptor remains in ORC input/trace evidence. Survey selection, bounded fallback,
   and single-container Sources all use the same fact. Every attempt must reference a recorded key; unselected work
   fails closed. Retry consumes the accepted set rather than silently selecting again.
3. **Ratified — attempt bound ownership.** Resolve `max_container_extraction_attempts` once at Evolution admission,
   persist it immutably on the run, and default it to `2` (one initial child plus at most one deliberate new-child
   retry). It must be a positive integer or the request rejects before durable start. The bound applies per
   `(Evolution run, Source pass, Container key)`. Internal provider/node retries and same-child crash reconciliation do
   not spend another attempt. Container-count caps, concurrency, window limits, and provider retries remain separate.
4. **Ratified — server-derived attempt evidence.** The recorder derives all accounting evidence from the real terminal
   child trace; callers and LLM outputs cannot author it. Durable child tick timestamps supply `started_at` and
   `completed_at`; terminal status supplies outcome; `drafts_produced` counts the child's schema-valid authored draft
   vector before identity, quarantine, or landing filters. `failure_reason` is required exactly for failed attempts and
   absent on success. Run, Source pass, selected Container key, tenant, and descendant trace ancestry must agree.
   Missing, nonterminal, mismatched, or cross-tenant evidence fails closed without an attempt fact.
5. **Ratified — attempt outcome vocabulary.** Container attempts have only `succeeded | failed`. Intentional Container
   exclusion occurs during selection before an attempt exists. A successful child may honestly author zero drafts. A
   system/delegate fault is failed and may create an Execution failure. Source refusal remains the distinct
   Source-pass-level intentional decision; it is never an attempt outcome.
6. **Ratified — Execution failure granularity.** One Execution failure is one terminal failed child trace at one
   Evolution stage, stably identified by `(Evolution run, stage, child trace ID)`. A Container-extraction failure links
   directly to its Container extraction attempt and Source pass. Reconciliation of the same trace is idempotent; a new
   child trace creates a new failure. The reason is derived from durable ORC terminal evidence, never caller prose. A
   failed child does not by itself fail the whole stage; stage policy is separate.
7. **Ratified — extraction-stage aggregation.** Extraction succeeds only when every durably selected Container has at
   least one successful attempt. A failed attempt below its ceiling remains retry-eligible and does not yet fail the
   stage. When a selected Container reaches the ceiling without success, extraction emits `EvolutionStageFailed`.
   Successful sibling attempts/drafts remain durable and visible. Mandatory versus optional policy is applied
   separately. A successful zero-draft child is execution success; later domain gates decide evidence sufficiency.
8. **Ratified — durable optional degradation.** Create one immutable `OptionalStageDegradation` linked to the exact
   Execution failure, carrying the Evolution run, stage, and degradation timestamp. The run publicly projects
   `degraded_stages`, remains running, and does not add that stage to `completed_stages`. Failure reason and trace are
   resolved through the linked Execution failure rather than duplicated into a competing account.
9. **Ratified, then refined by events-first lifecycle evidence — cause-first policy reconciliation.** One authorized
   CAS-guarded reconciliation command derives evidence from the terminal child trace and current attempt ledger and
   atomically records the failed Container attempt plus Execution failure. When that fact exhausts the selected
   Container's ceiling, an optional stage emits its `OptionalStageDegradation` in the same reconciliation. A mandatory
   stage instead makes the wrapper fail deterministically; Evolution terminalization occurs only after the linked root
   Execution is durably terminal and correlated to that exact stage failure. Crash recovery may perform that later
   terminalization exactly once. Callers supply identity only, and competing reconcilers cannot duplicate failure,
   degradation, or the immutable Terminal account. This refinement supersedes the earlier same-append mandatory
   terminalization because a terminal child can exist while its linked root is still running.
10. **Ratified — wrapper and assembly ownership.** EV-7 owns a reusable versioned extraction-attribution subtree that
    records the accepted selected set, launches the existing Extract behavior, reconciles terminal child
    attempts/failures, and applies stage policy. EV-7 proves it inside a deterministic published canonical fixture
    executed via `run-evolution!`. It does not replace or assemble the deployment's complete canonical Evolution
    workflow. EV-14 composes all landed slice-owned subtrees into that final production root and whole-arc proof.
11. **Ratified — target-Ontology isolation.** Every selected-Container, attempt, Execution-failure, degradation, and
    stage-policy fact derives its `ontology-id` from the addressed Source pass and Evolution run. The caller and Model
    never supply or override it. Before writing, the producer validates tenant, run, pass, selected Container key,
    linked root trace, and child ancestry. EV-7 neither reads from nor writes to the separate behavior-memory,
    R-inject, harvesting, minting, or self-learning ontology.
12. **Ratified — canonical Container key.** Use the uniform Container contract's exact `:name` string as the stable
    Container key, scoped by Source pass. Do not case-fold, reconstruct paths, hash descriptors, or invent fallback
    identity. Selection rejects before starting a child when a descriptor has no string `:name` or repeats a name
    within the same Source. Medium-specific fields such as `:path` and `:sheet` remain execution data rather than
    durable Container identity.
13. **Ratified — explicit empty selection.** When the uniform Container contract successfully returns zero
    addressable Containers, record the accepted empty selected set and an immutable Source refusal with the precise
    reason `no-addressable-containers`. Start no attempts, create no Execution failure, and do not mark extraction
    complete. A listing exception, timeout, or other malfunction is instead an Execution failure. Do not overload the
    existing `empty-extraction` refusal, which means extraction executed successfully but authored no acceptable
    evidence.
14. **Ratified — deterministic retry ownership.** After the first failed attempt is durably reconciled, the EV-7
    wrapper deterministically starts one new child attempt for the same accepted Container descriptor when the run is
    still active. The retry has a new child trace and spends the second unit of the per-Container bound; no LLM chooses
    whether to retry. A second failure exhausts the default ceiling and triggers stage policy. Cancellation, linked-root
    timeout, or an already-terminal Evolution suppresses any retry.
15. **Ratified — bounded zero-draft recovery.** Do not immediately refuse when the entire first extraction wave
    executes successfully but produces zero schema-valid drafts. Re-run each zero-draft Container once, spending its
    remaining second attempt, with the same accepted descriptor, unchanged Model spec/current evidence, and the exact
    prior child extraction report plus zero-draft result as corrective feedback. This is an Extract retry, not a new
    Model/reasoning pass: it cannot change vocabulary, reselect Containers, or introduce new source evidence. Do not
    rerun zero-draft Containers merely because another Container produced useful drafts. If recovery produces any
    drafts, continue normally and retain both attempt facts. If the aggregate remains empty, record the existing
    `empty-extraction` Source refusal with `reask-count 1`, create no Execution failure, retain every successful attempt,
    and do not mark extraction complete.
16. **Ratified — Execution-failure identity and pre-attempt failures.** Identify each Execution failure by
    `(Evolution run, Evolution stage, execution trace, failed node ID)`. A Source pass is required for source-scoped
    stages such as extraction. A Container extraction attempt link is optional and is present only for a failed
    per-Container child. A listing/selection failure links the Source pass and exact failed wrapper node but fabricates
    no Container or attempt. Reason and timestamp derive from that exact durable node/tick evidence. Reconciliation of
    the same tuple is idempotent; a different failed node or trace is a distinct failure.
17. **Ratified — evidence-gated extraction completion.** Record the `extraction` stage completed exactly once only
    after the selected-set fact exists, every selected Container has at least one successful attempt, all associated
    attempt/retry work is terminal, the aggregate contains at least one schema-valid authored draft, and no Source
    refusal or mandatory extraction-stage failure exists. The stage-completion fact follows its attempt facts in event
    order. A returned success value alone never completes the stage.
18. **Ratified — Source refusal does not become stage failure.** `no-addressable-containers` and `empty-extraction`
    leave the Source pass durably refused and extraction incomplete, but emit neither `EvolutionStageFailed` nor a
    mandatory-stage Terminal account. EV-5B's whole-run unreconciled-Source exit rule alone derives the Evolution
    outcome from that refusal. EV-7 must not duplicate or preempt that terminal cause.

## Verified adjacent ORC failure propagation

Cameron's `85ec5fbd` tool-failure regression establishes a reusable lower-level path: an exception from an in-process
MCP/tool caller fails its code leaf, the exact error lands durably on `:sheet/node-execution-completed`, composite/root
execution propagates failure upward, and the public execution result exposes the error. Ordinary delegate execution
also creates a real child tick with durable parent lineage and copies child status plus its string error onto the
parent delegate completion.

EV-7 reuses that durable child evidence and lineage, but does not mistake the bubbled root error for an Evolution
failure account. Root propagation is lossy and has no Evolution stage, run, Source pass, Container key, attempt
identity, or mandatory/optional policy. Reconciliation therefore reads the exact terminal child tick and exact failed
node event, validates ancestry and domain ownership, then creates the goal-scoped attempt/failure facts. The bubbled
failure drives the wrapper and helps the linked root become durably terminal for decision 9.
