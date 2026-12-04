# EV-7C — extraction-stage accounting and failure policy

## Objective

Implement the tended EV-7C policy over the inspected EV-7B failure/attempt producer API. Every Execution failure has
one stable public identity. Mandatory extraction failure records one durable root-failure request, fails the linked
published ORC wrapper through ordinary behavior-tree execution, and only then writes one correlated immutable
Evolution terminal account. Optional failure records one degradation and leaves the run active. Extraction completes
exactly once only after every Source pass satisfies the run-wide contract.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `/Users/darylroberts/.agents/skills/tdd/SKILL.md`
5. `.agents/skills/grain-command-handler/SKILL.md`
6. `.agents/skills/grain-schema/SKILL.md`
7. `.agents/skills/grain-read-model/SKILL.md`
8. `.agents/skills/grain-query-handler/SKILL.md`
9. `.agents/skills/grain-todo-processor/SKILL.md`
10. `.agents/skills/orc-workflow/SKILL.md`
11. `specs/ontology.allium`
12. `docs/build-timeline/issues/ontology-evolution-contract/EV-7C-extraction-stage-accounting.md`
13. `components/ontology/test/ai/obney/orc/ontology/ev7c_extraction_stage_accounting_contract_test.clj`
14. EV-7A and EV-7B protected/adversarial test namespaces
15. Ontology `core/commands.clj`, `core/read_models.clj`, `core/extraction_attribution.clj`, `interface.clj`,
    `interface/schemas.clj`, and the processor registrations
16. ORC public execution, tick, trace-family, value-log, and blackboard interfaces plus ordinary failure propagation

## Immutable inputs

- Protected EV-7C contract SHA-256:
  `e6deadc5e5ea388447621707888ff430ca0c96daa80997a54be5319d1068c1e0`.
- Tended Ontology spec SHA-256:
  `b3eb289154ef716034ff91c22f377b9e8659feac35273a3f6ee53981d6fa05b6`.
- The protected namespace contains 8 tests and 136 assertions. It is contract evidence: never edit, weaken, skip,
  replace, or make it conditional.

## Relevant tended specification excerpt — verbatim

```allium
entity ExecutionFailure {
    -- Stable public identity used by retry, degradation, and terminal
    -- correlation. Replay of the same execution fault retains this identity.
    failure_id: String
    run: EvolverRun
    pass: SourcePass?
    -- Public projections represent this optional relationship with the
    -- referenced attempt's stable attempt_id. It is absent for failures that
    -- happen before any per-Container child attempt exists.
    attempt: ContainerExtractionAttempt?
    stage: EvolutionStage
    execution_trace: EvaluationTrace
    failed_node_id: String
    reason: String
    failed_at: Timestamp
}

entity OptionalStageDegradation {
    run: EvolverRun
    stage: EvolutionStage
    failure: ExecutionFailure
    degraded_at: Timestamp
}

entity EvolutionRootFailureRequest {
    run: EvolverRun
    failure: ExecutionFailure
    requested_at: Timestamp
}

rule RequestMandatoryStageRootFailure {
    when: EvolutionStageFailed(run, failure)
    requires: run.lifecycle = running
    requires: failure.run = run
    requires: failure.stage in run.mandatory_stages
    requires: not exists EvolutionRootFailureRequest{run: run, failure: failure}

    ensures: EvolutionRootFailureRequest.created(
        run: run,
        failure: failure,
        requested_at: now
    )
    ensures: EvolutionRootFailureRequested(run: run, failure: failure)
}

rule FailRunOnMandatoryStageFailure {
    when: EvolutionRootFailureConfirmed(run, failure)
    requires: run.lifecycle = running
    requires: failure.run = run
    requires: failure.stage in run.mandatory_stages
    requires: exists EvolutionRootFailureRequest{run: run, failure: failure}
    requires: execution_trace_is_terminal(run.execution_trace)
    requires: root_failure_is_correlated_to(run.execution_trace, failure)

    ensures: run.lifecycle = terminal
    ensures: run.outcome = failed
    ensures: run.termination_reason = mandatory_stage_failed
    ensures: run.failed_stage = failure.stage
    ensures: run.completed_at = now
}

rule SurfaceOptionalStageDegradation {
    when: EvolutionStageFailed(run, failure)
    requires: run.lifecycle = running
    requires: failure.run = run
    requires: failure.stage not in run.mandatory_stages
    requires: not exists OptionalStageDegradation{run: run, stage: failure.stage, failure: failure}

    ensures: OptionalStageDegradation.created(
        run: run,
        stage: failure.stage,
        failure: failure,
        degraded_at: now
    )
    ensures: run.degraded_stages.add(failure.stage)
}

rule CompleteAttributedExtractionStage {
    when: ExtractionWaveReconciled(pass)
    let run = pass.run
    requires: run.lifecycle = running
    requires: run.source_passes.all(candidate => candidate.selection_recorded = true)
    requires: run.source_passes.all(candidate => candidate.selected_containers.count > 0)
    requires: run.source_passes.all(candidate =>
        candidate.selected_containers.all(container_key =>
            candidate.extraction_attempts.any(attempt =>
                attempt.container_key = container_key and attempt.outcome = succeeded)))
    requires: run.source_passes.all(candidate => all_container_attempt_work_is_terminal(candidate))
    requires: run.source_passes.all(candidate =>
        candidate.extraction_attempts.any(attempt => attempt.drafts_produced > 0))
    requires: run.source_passes.all(candidate => candidate.refusal_reason = null)
    requires: not extraction_has_stage_failure(run)
    requires: not exists OptionalStageDegradation{run: run, stage: extraction}

    ensures: EvolutionStageCompleted(run: run, stage: extraction)
}

invariant OptionalStageDegradationDoesNotCompleteStage {
    for degradation in OptionalStageDegradations:
        degradation.stage in degradation.run.degraded_stages and
        degradation.stage not in degradation.run.completed_stages and
        degradation.failure.run = degradation.run and
        degradation.failure.stage = degradation.stage
}
```

## Witnessed RED

Initial propagated protected namespace before implementation and orchestrator fixture correction:
`8 tests, 132 assertions, 65 pass, 67 fail, 0 errors`. The final immutable protected contract executes
`8 tests, 136 assertions`.

1. `every-public-execution-failure-has-one-stable-identity`: 10/14 pass; only stable public IDs are absent.
2. `mandatory-attempt-ceiling-fails-wrapper-before-one-correlated-terminal`: 6/14 pass; real root/child evidence
   exists, but request, confirmation, terminal account, and public ID do not.
3. `mandatory-pre-attempt-failure-has-the-same-correlated-terminal-chain`: 5/13 pass for the same missing policy.
4. `mandatory-failure-policy-recovers-at-every-durable-checkpoint`: 4/14 pass; no registered crash-safe cause
   consumer exists.
5. `optional-failure-degrades-once-and-the-versioned-wrapper-continues`: 8/14 pass; wrapper continues, but public
   identity and degradation facts/projection are absent.
6. `extraction-completes-once-only-after-every-source-pass-settles`: 8/13 pass; the first wave correctly remains
   incomplete, while the eligible second wave never records completion.
7. `every-extraction-completion-guard-defeats-the-generic-stage-bypass`: 13/30 pass; lifecycle already rejects, but
   the other run-wide guards are absent and the generic command can append extraction completion.
8. `concurrent-distinct-optional-causes-stay-run-and-tenant-scoped`: 11/20 pass; concurrency/scope controls work,
   while stable IDs and degradations are absent.

The orchestrator corrected two successive propagation translations after the implementation stopped safely. The
original tracer required two same-key failures under a per-key ceiling of one. Merely raising that ceiling to two
would still yield only the final ceiling failure as the one stage-failure cause, so it could not truthfully require
two degradations. The final fixture gives run A two distinct selected Container keys, each with its own ceiling-one
failure, while run B retains one key. Every assertion remains intact, and the corrected tracer is independently
GREEN at 1 test/20 assertions against the generalized implementation. Production ceiling semantics were not weakened.

## Exact implementation constraints

- Extend the existing EV-7B failure event schemas/bodies/projections with one deterministic `failure-id`. The same
  execution fault retains the same ID across replay; attempt and pre-attempt paths both expose it publicly.
- Consume durable `:ontology/evolution-stage-failed` facts through an idempotent policy reconciliation command and
  processor. Already-landed/orphaned facts must recover after a crash.
- Mandatory policy records one exact root-failure request before root failure. The versioned deterministic wrapper
  observes that durable request and fails through normal ORC condition/code/composite propagation. Never invoke
  internal `:sheet/fail-node-execution` and never terminalize from a lossy bubbled error alone.
- Confirm root failure only from the run's exact linked durable terminal root tick and exact failure correlation.
  Extend the existing `finalize-evolution-terminal` command/CAS; do not introduce a competing terminal writer.
- Optional policy records one exact linked degradation, projects `stage-degradations` and `degraded-stages`, leaves
  the run active, permits wrapper continuation, and excludes extraction from completed stages.
- Run-wide completion is a crash-safe consumer of durable extraction-wave facts. Revalidate all nine guards from
  authoritative current run/pass/attempt/refusal/failure/degradation/ORC evidence before writing.
- Strengthen/reuse the existing `:ontology/record-evolution-stage` command so extraction cannot bypass the guards.
  Do not add a second completion writer.
- Preserve deterministic Grain identities, tenant/run/failure scoping, event-first ordering, replay/concurrency
  idempotency, and immutable first-terminal semantics.
- EV-7C owns only a reusable versioned deterministic wrapper fixture/control seam. EV-14 owns final production
  canonical-root assembly.

## TDD cycles — one at a time

1. Verify immutable hashes; run only the stable-ID tracer and reproduce its exact RED before editing production.
2. Implement the minimum stable failure identity across schema, event body, projection, and public readback; GREEN
   only tracer 1, then run adjacent EV-7B failure contracts.
3. Reproduce tracer 2 RED; implement the mandatory attempt-ceiling request/wrapper/root-confirmation/terminal chain;
   GREEN it without using internal ORC failure commands.
4. Reproduce tracer 3 RED; generalize the same chain to pre-attempt failures without a test-shaped branch.
5. Reproduce tracer 4 RED; repair each crash/replay checkpoint from durable facts. Add public adversarial tests one
   at a time for post-append crashes and simultaneous deliveries.
6. Reproduce tracer 5 RED; implement optional degradation and its projections while preserving wrapper continuation.
7. Reproduce tracer 6 RED; implement run-wide all-pass completion only on the final eligible wave.
8. Reproduce tracer 7 RED; close each of the nine guards and the generic-stage bypass without weakening the generic
   writer for unrelated stages.
9. Reproduce tracer 8 RED; close concurrency, distinct-cause, terminal-race, run, and tenant scope behavior.
10. Run the full EV-7C protected namespace, new adversarial namespace, EV-7A/EV-7B, EV-5A terminal/correlation, and
    affected ORC failure/trace/wrapper suites.
11. Run headless changed bricks, `poly check`, Allium check/analyse, `/weed`, diff/staging/hash/JVM hygiene. Compare
    warning-bearing diagnostics to `specs/COVERAGE.md`; do not call them clean.
12. Freeze with exact counters, `33 obligations, M covered, K uncovered`, fakes/limits, divergences, and missteps.

## Live verification the orchestrator will run

The orchestrator will independently rerun every protected tracer, full affected namespaces, and the relevant
headless bricks; inspect commands/events/schemas/processors/read models and the versioned wrapper; attack request,
root-confirmation, terminal, degradation, completion, cross-tenant, concurrent and crash-replay boundaries; read real
Grain and ORC projections; run `/inspect-orc` and `/weed`; and audit all 33 stable obligations before accepting.

## Do not touch

- `specs/*.allium`, the protected EV-7C contract, EV-7A/EV-7B protected contracts, issue ledgers, checklist,
  `specs/COVERAGE.md`, this handoff, ADRs, glossary, or EV-14 assembly.
- Do not weaken/delete/skip generated or existing tests, create competing terminal/stage-completion writers, or call
  internal ORC failure commands.
- Do not touch behavior-memory, R-inject, harvesting, minting, self-learning, CQ, retrieval, identity, RDF, review,
  EV-5B, EV-8, EV-9, or unrelated cancellation race work.
- No staging, commit, deploy, temp deletion, TODO, stub, skeleton, or skip.

## Dependency rule

EV-8, EV-9, and EV-5B remain blocked until this implementation is independently inspected. Their handoffs must be
written afterward from EV-7C's real accepted public projections and producer signatures, never pre-written here.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never
  horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive
  refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
