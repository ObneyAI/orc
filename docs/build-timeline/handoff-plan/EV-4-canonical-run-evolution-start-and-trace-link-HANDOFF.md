# EV-4 handoff — Canonical Run Evolution start and trace link

## Status and dependency gate

P-1 is complete, reviewed, incorporated into the specification, and its throwaway harness has been removed. It
proved ORC's native whole-root `:running` re-tick and draft-parent `:delegate` behavior. EV-4's generated RED then
falsified the assumed published-parent seam: published snapshots dropped delegate configuration. EV-4P repaired
that serializer/parser path and passed independent `/inspect-orc` before EV-4 resumed. EV-4 must not add a loop
primitive, a host loop, or model-controlled recursive topology.

The orchestrator propagated all eighteen EV-4 obligations into
`components/ontology/test/ai/obney/orc/ontology/ev4_canonical_evolution_run_test.clj` and witnessed genuine RED:

```text
Ran 7 tests containing 58 assertions.
38 failures, 0 errors.
```

The test namespace builds and publishes its ORC fixtures successfully. Failures are the absent public canonical
operation, absent run/Source-pass projections, absent lifecycle commands/events, and absent DET-E2E-151 canonical
composition behavior—not a compile, fixture, or empty-suite failure.

One propagation assumption was corrected before this handoff: ORC's public `:trace-id` is the durable tick/execution
identity (see `core/queries.clj`, which states that the trace ID is the tick ID). ORC intentionally returns no second
`:execution-id`. The domain run stores the same public identity in both its trace link and execution-identity field.

Do not start EV-2, EV-5, EV-7, EV-10, EV-13, or P-2 from this report. EV-4 opens those dependencies only after the
orchestrator independently runs `/inspect-orc` and accepts the slice.

## Read first

Read these completely before editing:

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `components/ontology/CONTEXT.md`
5. `docs/build-timeline/issues/ontology-evolution-contract/EV-4-canonical-run-evolution-start-and-trace-link.md`
6. `docs/build-timeline/issues/ontology-evolution-contract/README.md`, especially P-1 and the dependency graph
7. `docs/build-timeline/issues/ontology-evolver-surface-distillation.md`, especially the verified surface and P-1 result
8. `components/ontology/test/ai/obney/orc/ontology/ev4_canonical_evolution_run_test.clj`
9. Existing runtime re-tick and delegate tests under `components/orc-service/test/`
10. `components/orc-service/src/ai/obney/orc/orc_service/core/runtime.clj`, `core/todo_processors.clj`, and
    `core/queries.clj`
11. Ontology schemas, commands, read models, and public interface under `components/ontology/src/`
12. `components/ontology/src/ai/obney/orc/ontology/core/central_evolver.clj` only to preserve separation; do not route
    the canonical operation through its current host orchestration or legacy builder.

## Verbatim specification excerpt

This excerpt is the contract. Do not edit the `.allium` file; report any divergence to the orchestrator.

```allium
entity EvolverRun {
    ontology: Ontology
    goal: String
    sources: List<RegisteredSource>
    lifecycle: EvolutionLifecycle
    outcome: EvolverOutcome?
    termination_reason: TerminationReason?
    failed_stage: EvolutionStage?
    execution_trace: EvaluationTrace?
    execution_id: String?
    budget: EvolutionBudget
    retrieval_profile: RetrievalProfile
    mandatory_stages: Set<EvolutionStage>
    completed_stages: Set<EvolutionStage>
    degraded_signals: Set<RetrievalSignal>
    iterations_used: Integer
    started_at: Timestamp
    completed_at: Timestamp?

    questions: CompetencyQuestion with run = this
    source_passes: SourcePass with run = this
    extraction_attempts: ContainerExtractionAttempt with run = this
    interventions: CompetencyQuestionIntervention with run = this
    failures: ExecutionFailure with run = this
    fragmentation_findings: FragmentationFinding with run = this
    budget_reservations: BudgetReservation with run = this
}

entity SourcePass {
    run: EvolverRun
    source: RegisteredSource
    model_spec: ModelSpec?
    selected_containers: List<String>
    outcome: SourceOutcome
    drafts_extracted: Integer
    concepts_committed: Integer
    -- Recorded and surfaced, never silently accepted (component-ADR-0002).
    keying_proposals: List<KeyingProposal>

    windows: ReconcileWindow with pass = this
    refusals: SourceRefusal with pass = this
    extraction_attempts: ContainerExtractionAttempt with pass = this
    -- Present only when the builder REFUSED this source at the model-extract
    -- seam; absent for a delegate-level fault, which is a different failure.
    refusal_reason: RefusalReason?
}

-- The canonical public operation starts one durable Evolution run and one ORC
-- execution. The workflow is already built and versioned before this request;
-- request handling does not assemble a behavior tree.
--
-- P-1 falsification confirmed the existing ORC mechanism is sufficient: a
-- prebuilt delegated child may update the parent blackboard across whole-root
-- :running re-ticks while the parent keeps one tick/execution identity and the
-- child executions retain linked traces. A delegated hard failure remains a
-- failure. No loop primitive or model-controlled recursive tree is required.
rule StartCanonicalEvolutionRun {
    when: RunEvolutionRequested(consumer, ontology, goal, sources, budget, retrieval_profile, mandatory_stages)
    requires: sources.count > 0
    requires: retrieval_profile.signals.any(declaration => declaration.signal = graph_bfs)
    requires: budget.limits.all(limit => limit.amount > 0)
    requires: budget.limits.all(limit => limit.enforcement = observational or supported_budget_dimension(limit.dimension))

    ensures: EvolverRun.created(
        ontology: ontology,
        goal: goal,
        sources: sources,
        lifecycle: running,
        outcome: null,
        termination_reason: null,
        failed_stage: null,
        execution_trace: null,
        execution_id: null,
        budget: budget,
        retrieval_profile: retrieval_profile,
        mandatory_stages: mandatory_stages,
        completed_stages: empty_stage_set(),
        degraded_signals: empty_retrieval_signal_set(),
        iterations_used: 0,
        started_at: now,
        completed_at: null
    )
    ensures:
        for source in sources:
            SourcePass.created(
                run: created,
                source: source,
                model_spec: null,
                selected_containers: empty_string_list(),
                outcome: pending,
                drafts_extracted: 0,
                concepts_committed: 0,
                keying_proposals: empty_keying_proposal_list(),
                refusal_reason: null
            )
    ensures: EvolutionWorkflowExecutionRequested(run: created, sources: sources)
}

rule LinkEvolutionRunToExecutionTrace {
    when: EvolutionWorkflowStarted(run, execution_trace)
    requires: run.lifecycle = running
    requires: run.execution_trace = null

    ensures: run.execution_trace = execution_trace
    ensures: run.execution_id = execution_trace.execution_id
}

rule RecordCompletedEvolutionStage {
    when: EvolutionStageCompleted(run, stage)
    requires: run.lifecycle = running

    ensures: run.completed_stages.add(stage)
}
```

## Exact change

Implement only this vertical public path:

- Add the authorized, tenant-scoped public `ontology/run-evolution!` operation. Its request accepts the fields in
  the propagated `valid-request`; it creates one stable run identity, resolves the already-published fixed workflow
  named `ontology-evolution/canonical@v1`, and executes it exactly once through ORC's public interface.
- Add public `ontology/get-evolver-run` and `ontology/get-source-passes` reads over real Grain projections.
- Add schemas, commands, schema-valid events, read models, and explicit authorization for start/link/stage facts.
  Do not bare-append events.
- Starting persists the exact Sources and one pending zero-count Source pass per Source before execution. Consumers
  must never invent a Source pass.
- Link the projected run to the actual ORC `:trace-id`; this value is also the run's execution identity. The runtime
  has no separate public `:execution-id` result field.
- A command retry returns the original run and execution result; it cannot start a second ORC execution. A later
  conflicting link is rejected. A repeated stage command is append-idempotent.
- Reject all invalid preconditions before ORC execution: empty Sources, no graph-BFS declaration, nonpositive
  limits, unsupported enforced dimensions, no tenant/cross tenant, and no published fixed root.
- Preserve the P-1 architecture: the workflow is built/published out of band, native root re-ticks keep one tick
  identity, children compose with `:delegate`, and hard child failure remains failure. Do not implement Evolution's
  later stages, outcomes, budgets, extraction, review, retrieval, SHACL, or RDF behavior here.

The public result must include `:run-id`, the actual `:trace-id`, ORC `:status`/`:outputs`, and the domain events
created or linked by this operation, as exercised by the generated contract.

## TDD cycle list

The generated file contains all contract tests because `/propagate` must account for all eighteen obligations. Work
one public behavior at a time—do not implement the batch horizontally.

1. **RED already witnessed:** `canonical-start-creates-run-source-passes-and-linked-trace`. Establish the minimum
   schema → start command → events → projections → public getters/run boundary tracer. Prove exact Sources, one
   pending Source pass each, real ORC result, immutable trace/execution identity, and schema-valid returned domain
   events. Stop at GREEN.
2. **RED:** `invalid-canonical-starts-fail-closed-before-execution`. Add the four domain preconditions at the public
   command boundary and prove no run starts. Stop at GREEN.
3. **RED:** `authorization-tenant-and-publication-are-hard-start-boundaries`. Enforce tenant/ontology authorization
   and fixed published-root lookup before run creation/execution. Stop at GREEN.
4. **RED:** `command-retry-and-late-trace-link-cannot-fork-run-identity`. Make request identity own exactly one run
   and one execution; retry returns the original result, while a conflicting link fails. Stop at GREEN.
5. **RED:** `completed-stage-recording-is-idempotent-and-run-scoped`. Add the stage command/event/projection path;
   unknown runs reject and command retry appends no duplicate. Stop at GREEN.
6. **RED:** `det-e2e-133-composed-delegate-reticks-under-one-canonical-execution`. Drive the public operation against
   the published delegate fixture and prove state, gate termination, one root trace, and two child traces. Stop at
   GREEN.
7. **RED:** `det-e2e-133-hard-delegate-failure-is-not-domain-exhaustion`. Preserve hard failure and refuse to invent
   a domain termination reason. Stop at GREEN.
8. Add only narrowly necessary regressions discovered during those cycles, one witnessed RED at a time. Refactor
   only while green.

Do not change a generated assertion to obtain GREEN. If an assertion contradicts witnessed public behavior, stop
and classify it for the orchestrator rather than editing it.

## Required verification before report-back

- Generated EV-4 namespace: all 7 tests and all 58 assertions green.
- Existing native re-tick and delegate-composition namespaces green.
- Relevant new production regression tests green, with real command/event/projection readback.
- `clojure -M:poly test brick:ontology`; record actual completion, not just exit code.
- Run the smallest relevant orc-service tests if production behavior exposes an ORC regression; do not widen EV-4
  into an engine change.
- `clojure -M:poly check` and `git diff --check` on touched files.
- Confirm no bare append, every direct v3 read has `:tenant-id`, adapter commands/queries are deny-by-default, no
  runtime tree construction, no legacy fallback, and no orphan this-repo JVM.

This slice's public live proof is deterministic and uses a real in-memory Grain store plus the real asynchronous ORC
processor/runtime. It does not contain LLM, embeddings, or ColBERT behavior, so provider calls are neither needed
nor sufficient evidence. The orchestrator owns the broader independent `/inspect-orc`, `/weed`, Allium checks, and
obligation audit.

## Do NOT touch

- `specs/*.allium` — the orchestrator is the only specification writer.
- The generated `ev4_canonical_evolution_run_test.clj`; it is contract and must not be weakened, deleted, skipped,
  narrowed, or over-mocked.
- `components/ontology/CONTEXT.md`, ontology ADRs, PRDs, issue files, coverage ledgers, or checklist state.
- EV-2, EV-5, or any later Evolution-contract behavior/tests.
- ORC engine semantics, a new loop/repeat/decorator primitive, `:repl-researcher`, or a host loop.
- Legacy builder behavior except the minimum separation needed to keep the new boundary from redirecting to it.
- Provider configuration, benchmarks, untracked development harnesses, or unrelated user changes in the dirty tree.
- Git staging, commits, pushes, deploys, publication, cleanup, or deletion.

## Report back

Report only evidence personally observed:

- Files changed and why.
- Every TDD cycle in order, with the exact RED and GREEN command/result.
- The public run ID, trace/execution ID, Source-pass and stage projection readback, plus the real ORC trace-family
  evidence. Do not truncate trace or model-authored values.
- The line `18 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Every mock, stub, TODO skeleton, skip, injected fixture, or infrastructure limitation.
- Every divergence classified exactly as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Missteps and anything not verified.
- Do not claim `/weed`, Allium convergence, all-bricks acceptance, or slice completion unless you ran that named
  proof. The orchestrator owns final `/inspect-orc` acceptance.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal
  (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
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

Project-specific additions:

- Use real Grain commands, schema-valid events, and projection readback; no bare event-store appends.
- Use ORC's events-first execution model and `:delegate` composition seam; deterministic structure surrounds LLM
  work, and lone LLM/code nodes remain valid for atomic responsibility.
- Keep every direct event-store operation tenant-scoped and every adapter-exposed command/query deny-by-default.
- Generated tests are contract and are never weakened to pass.
- Confirm zero orphan this-repo JVMs after live runs; never use a blanket JVM kill.
- Commit, stage, deploy, or publish only when explicitly asked.
- The orchestrator's Discipline 13 overlay re-runs `allium check`/`analyse`, runs `/weed` in check mode with
  classified divergences, and performs the eighteen-obligation audit after the subagent returns.
