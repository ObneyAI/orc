# EV-5A handoff — Linked terminal foundation

## Status and dependency gate

EV-4 is landed and independently inspected. EV-5A's terminal semantics were grilled, tended into
`specs/ontology.allium`, checked, analysed, and propagated through the real EV-4 public boundary. The generated
contract is:

`components/ontology/test/ai/obney/orc/ontology/ev5a_linked_terminal_contract_test.clj`

Protected SHA-256: `2d15adae153c593a3c1eecbfbb4e35514cd82407662a6a2cf7b0788712789145`.

The orchestrator personally witnessed genuine RED:

```text
Ran 7 tests containing 52 assertions.
38 failures, 0 errors.
```

The first failure is the missing `export` member in the implementation stage schema. Once that horizontal gate is
fixed, the remaining failures exercise the absent public cancellation boundary, durable caller-cause ledger,
cancel/complete race, crash recovery, caller-wait timeout distinction, durable execution-timeout classification,
and immutable first Terminal account. The namespace compiles and the fixtures execute; this is not an empty suite
or harness-only RED. The orchestrator corrected four unmatched delimiters in the newly propagated file before this
behavioral run; those syntax failures do not count as RED.

During cycle 3, the completed-execution fixture exposed a propagation translation bug: it used a `:code` leaf with
`:writes []` returning `{}`, which ORC correctly rejected under its current public code-output contract. The
orchestrator changed only the fixture capability to declare and return `:terminal-marker :boolean`; no EV-5A
assertion or obligation changed. The replacement hash above supersedes the pre-cycle hash.

Independent verification later found the fixture's 30-second blocking function delayed async-context shutdown even
after the durable tick was terminal. The orchestrator reduced only that deterministic sleep to five seconds—still
100 times the 50 ms timeout and long enough for linked cancellation. No assertion or product behavior changed; the
replacement hash above supersedes both earlier fixture hashes.

The durable-timeout fixture still hung because it re-entered ORC's full timeout trace assembler inside this
ontology boundary test. The orchestrator replaced only the injected dispatch capability: it creates a real ORC
tick, persists the authorized `:sheet/tick-cancelled` event with reason `"Execution timed out"`, and returns the
timeout result. ORC's natural timeout assembler remains covered by its own runtime suites; this contract now tests
the Evolution cause adapter deterministically. No EV-5A assertion changed, and the replacement hash above
supersedes all earlier fixture hashes.

Do not open EV-6 or EV-7 from this handoff. They depend on EV-5A's real produced API and may be handed off only after
this slice lands and passes independent `/inspect-orc`.

## Suggested skills

Use `/tdd` for implementation. Do not run `/tend`, `/propagate`, or `/allium`; the orchestrator alone owns the
specification and generated contract. The orchestrator will run `/inspect-orc` and `/weed` after report-back.

## Read first

Read these completely before editing:

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `components/ontology/CONTEXT.md`
5. `docs/build-timeline/issues/ontology-evolution-contract/EV-5A-linked-terminal-foundation.md`
6. `docs/build-timeline/issues/ontology-evolution-contract/README.md`, including the current dependency graph
7. `components/ontology/docs/adr/0009-run-evolution-is-the-canonical-public-operation.md`
8. `components/ontology/test/ai/obney/orc/ontology/ev5a_linked_terminal_contract_test.clj`
9. EV-4 canonical/retry/concurrency tests under `components/ontology/test/ai/obney/orc/ontology/ev4_*`
10. Ontology `interface.clj`, `interface/schemas.clj`, `core/commands.clj`, and `core/read_models.clj`
11. ORC public `cancel!` and `get-tick`, plus `core/streaming.clj`, `core/runtime.clj`,
    `core/execution_result.clj`, cancellation commands, and tick projections
12. `specs/COVERAGE.md` and `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md` only for context; do not edit them

## Verbatim specification excerpt

This is the contract. Do not edit the `.allium` file; stop and report any divergence.

```allium
@guarantee CauseShapedTerminalMutation
    -- Consumers and model-authored values request causes, never lifecycle,
    -- outcome, Termination reason, Failed stage, or completion time. The
    -- domain derives one immutable Terminal account from linked durable
    -- execution and projected domain facts.

@guarantee ImmutableTerminalHistory
    -- A terminal Evolution run is never rewritten. Review and correction
    -- retain a causal link to a new run rather than replacing old history.

@guarantee CallerWaitTimeoutIsNotTerminal
    -- A caller that stops waiting does not change the Evolution record or
    -- cancel its execution. Retrying joins the same durable execution;
    -- only a durable linked ORC timeout can terminate the run as timed out.

enum EvolutionLifecycle { pending | running | blocked | terminal }
enum EvolverOutcome { complete | partial | failed | cancelled }
enum EvolutionStage {
    -- Canonical narrative order. first_missing_mandatory_stage(run) uses this
    -- order; mandatory_stages remains an unordered set.
    survey | requirements | vocabulary | model | extraction | reconcile |
    axiom_tbox | validation | cq_evaluation | fragmentation_check | export
}
enum TerminationReason {
    goal_satisfied | cq_exhausted | evolution_budget_exhausted |
    execution_safety_cap_reached | execution_timed_out |
    mandatory_stage_failed | confirmed_fragmentation |
    unreconciled_source | cancelled_by_caller
}
enum CancellationRequestStatus { requested | confirmed | lost_race }

entity EvolutionCancellationRequest {
    run: EvolverRun
    execution_trace: EvaluationTrace
    status: CancellationRequestStatus
    requested_at: Timestamp
    resolved_at: Timestamp?
}

rule RequestRunningEvolutionCancellation {
    when: EvolutionCancellationRequested(run)
    requires: run.lifecycle = running
    requires: run.execution_trace != null
    requires: not execution_trace_is_terminal(run.execution_trace)

    ensures:
        let request = EvolutionCancellationRequest.created(
            run: run,
            execution_trace: run.execution_trace,
            status: requested,
            requested_at: now,
            resolved_at: null
        )
        EvolutionExecutionCancellationRequested(
            run: run,
            execution_trace: run.execution_trace,
            request: request
        )
}

rule ReconcileDurableEvolutionCancellation {
    when: EvolutionCancellationRequested(run)
    let request = cancellation_request_for(run, run.execution_trace)
    requires: run.lifecycle = running
    requires: run.execution_trace != null
    requires: execution_trace_is_durably_cancelled(run.execution_trace)
    requires: not execution_trace_is_durably_timed_out(run.execution_trace)
    requires: exists request
    requires: request.status = requested

    ensures: EvolutionExecutionCancelled(
        run: run,
        execution_trace: run.execution_trace,
        request: request
    )
}

rule RejectUnlinkedEvolutionCancellation {
    when: EvolutionCancellationRequested(run)
    requires: run.lifecycle = running
    requires: run.execution_trace = null

    ensures: EvolutionCancellationRejected(run: run, reason: execution_not_linked)
}

rule RejectCancellationAfterExecutionFinished {
    when: EvolutionCancellationRequested(run)
    requires: run.lifecycle = running
    requires: run.execution_trace != null
    requires: execution_trace_is_terminal(run.execution_trace)
    requires: not execution_trace_is_durably_cancelled(run.execution_trace)

    ensures: EvolutionCancellationRejected(run: run, reason: execution_already_terminal)
}

rule CancelEvolutionRun {
    when: EvolutionExecutionCancelled(run, execution_trace, request)
    requires: run.lifecycle = running
    requires: run.execution_trace = execution_trace
    requires: request.run = run
    requires: request.execution_trace = execution_trace
    requires: request.status = requested
    requires: execution_trace_is_durably_cancelled(execution_trace)
    requires: not execution_trace_is_durably_timed_out(execution_trace)

    ensures: request.status = confirmed
    ensures: request.resolved_at = now
    ensures: run.lifecycle = terminal
    ensures: run.outcome = cancelled
    ensures: run.termination_reason = cancelled_by_caller
    ensures: run.completed_at = now
}

rule RecordEvolutionCancellationLostRace {
    when: EvolutionExecutionCancellationRefused(run, execution_trace, request, reason)
    requires: run.lifecycle = running
    requires: run.execution_trace = execution_trace
    requires: request.run = run
    requires: request.execution_trace = execution_trace
    requires: request.status = requested
    requires: reason = execution_already_terminal

    ensures: request.status = lost_race
    ensures: request.resolved_at = now
    ensures: EvolutionCancellationRejected(run: run, reason: execution_already_terminal)
}

rule FailEvolutionOnExecutionTimeout {
    when: EvolutionExecutionDurablyTimedOut(run, execution_trace)
    let cancellation = cancellation_request_for(run, execution_trace)
    requires: run.lifecycle = running
    requires: run.execution_trace = execution_trace
    requires: execution_trace_is_durably_timed_out(execution_trace)

    ensures: run.lifecycle = terminal
    ensures: run.outcome = failed
    ensures: run.termination_reason = execution_timed_out
    ensures: run.completed_at = now
    ensures:
        if exists cancellation:
            cancellation.status = lost_race
            cancellation.resolved_at = now
}

invariant ExecutionTraceAndEvolutionRecordStayLinked {
    for run in EvolverRuns:
        run.lifecycle = terminal implies
            run.execution_trace != null and
            run.execution_id = run.execution_trace.execution_id
}
```

## Exact change

Implement only EV-5A's linked terminal foundation:

- Add `:export` to the closed implementation `evolution-stage` schema. Do not add it to a default mandatory-stage
  profile unless an existing caller explicitly supplies it.
- Add authorized public `ontology/cancel-evolution-run! [ctx {:run-id UUID :command/id UUID}]`. The caller supplies
  a cause request only—not lifecycle, outcome, Termination reason, Failed stage, or completion time.
- Add closed command/event schemas, tenant-scoped Grain commands, schema-valid events, and projections for one
  cancellation request and one immutable Terminal account. Use deterministic IDs/tags and Grain CAS for concurrent
  first-writer semantics; do not bare-append.
- For a linked running/nonterminal trace, persist caller intent, call public `orc/cancel!`, then read the linked ORC
  tick and its tenant-scoped `:sheet/tick-cancelled` event back. Do not trust `cancel!`'s returned ID list as proof.
- A cancellation event with reason `"Execution timed out"` is timeout evidence, never caller cancellation. Map a
  linked durable timeout to `terminal/failed/execution_timed_out` and resolve any pending cancellation as lost race.
- If ORC finishes after intent but before cancellation lands, leave the Evolution run running for the later normal
  exit reconciler, resolve the intent as `lost-race`, and return `execution-already-terminal`.
- An unlinked run returns retryable `execution-not-linked` and appends no cancellation request or Terminal account.
- Retry after durable cancellation but before the domain Terminal account reuses the existing request and trace.
- Make the existing join wait duration injectable through `:ontology/evolution-wait-timeout-ms`, defaulting to the
  current value. A local join timeout returns `:status :timeout, :reason :caller-wait-timeout`, appends no terminal
  fact, and never calls ORC cancellation.
- After initial `execute-stream` returns, reconcile a durable timeout from ORC facts before returning so public
  result, run projection, terminal event, and tick agree.
- Preserve EV-4 deterministic trace ownership, start-or-join, and crash-window behavior. Do not change ORC engine
  cancellation semantics.

Use the generated event names unless a real Grain/schema constraint proves them invalid:
`:ontology/evolution-cancellation-requested` for the durable caller cause and
`:ontology/evolution-run-terminal` for the first Terminal account. If translation is genuinely wrong, stop and
classify it for the orchestrator; do not edit the generated test.

## TDD cycle list

Work one test to GREEN at a time. Do not implement all seven horizontally.

1. **RED witnessed:** `lifecycle-vocabulary-is-closed-and-export-is-a-stage` — add only `:export`; preserve closed
   stage validation and canonical order. Stop at GREEN.
2. **RED:** `linked-running-cancellation-is-confirmed-before-one-terminal-account` — establish the minimal public
   cause → command/event → ORC cancel/readback → terminal CAS → projection tracer. Stop at GREEN.
3. **RED:** `unlinked-and-already-finished-runs-reject-cancellation-without-terminalising` — reject both boundaries
   without inventing normal-exit outcomes. Stop at GREEN.
4. **RED:** `cancellation-crash-window-reconciles-the-existing-request-and-trace` — support the injected cancel
   capability, witness durable ORC cancellation with a still-running domain record, and reconcile on retry without
   duplicate cause or terminal facts. Stop at GREEN.
5. **RED:** `caller-wait-timeout-is-not-a-durable-execution-timeout` — make only the wait duration injectable and
   preserve the running execution. Stop at GREEN.
6. **RED:** `durable-execution-timeout-is-failed-not-cancelled-by-caller` — classify from durable cancellation reason
   and link identity; do not infer from cancelled status alone. Stop at GREEN.
7. **RED:** `the-first-terminal-account-is-immutable` — make duplicate/late requests preserve the exact first
   Terminal account and one event. Stop at GREEN.
8. Add only narrowly necessary regression tests discovered while implementing, one personally witnessed RED at a
   time. Refactor only while GREEN.

If a generated assertion contradicts the real public contract, stop and report a **spec bug**, **test translation
bug**, **code bug**, **aspirational design**, or **intentional gap**. Never weaken the generated file.

## Required verification before report-back

- Generated EV-5A namespace: exactly 7 tests / 52 assertions GREEN.
- EV-4 canonical start, retry-safe mutation, concurrent fact idempotency, and trace-ownership suites GREEN.
- ORC public streaming cancellation, runtime timeout, and durable-result parity suites GREEN.
- Public live projection witness for cancellation and timeout: report run ID, trace ID, cause event, ORC
  `tick-cancelled` event including reason, Terminal event, and projected account.
- `clojure -J-Djava.awt.headless=true -M:poly test brick:ontology`.
- Run focused ORC-service tests touched by consumption of existing APIs; do not widen into an ORC engine change.
- `clojure -M:poly check`, `git diff --check`, staged-file check, protected hashes, and zero orphan this-repo JVMs.
- Confirm every direct v3 event-store read includes `:tenant-id`, all public commands are deny-by-default, no bare
  append was introduced, and no terminal field is caller-selected.

This deterministic live proof uses real in-memory Grain/ORC execution and injected time/cancel boundaries only for
the exact crash and wait windows. It has no LLM, embedding, or ColBERT behavior; do not claim provider-live proof.

## Do NOT touch

- `specs/*.allium` — the orchestrator is the only specification writer.
- `components/ontology/test/ai/obney/orc/ontology/ev5a_linked_terminal_contract_test.clj` — protected generated
  contract; do not edit, weaken, skip, narrow, or over-mock it.
- `components/ontology/CONTEXT.md`, ADRs, PRDs, issue files, handoffs, `specs/COVERAGE.md`, or the deterministic E2E
  checklist.
- EV-5B exit classification; EV-6 budgets/caps; EV-7 stage/source outcomes; EV-8 blocked review; EV-11
  fragmentation/success.
- Legacy central-evolver status parsing, behavior-memory/R-inject harvesting, ontology minting/search, or graph BFS
  retrieval.
- ORC command/runtime/streaming semantics. EV-5A consumes the existing public ORC cancel/read surface only.
- Git staging, commits, pushes, deploys, publication, broad cleanup, or deletion.

## Dependency rule

Do not prewrite EV-6 or EV-7 implementation handoffs from this design. Their handoffs require EV-5A's real produced
public API, event names, projection shape, and inspected race semantics. Craft them only after this slice passes
independent `/inspect-orc`.

## Report back

Report only evidence personally observed:

- Files changed and why; exact RED/GREEN cycle commands and totals.
- Public run/trace identities; caller-cause, ORC cancellation, timeout reason, Terminal event, and run projection
  readback without truncation.
- A race table for cancel-before-complete, complete-before-cancel, crash recovery, caller wait timeout, durable
  timeout, duplicate terminal request, and competing late cause.
- `46 obligations, M covered, K uncovered`, explaining every uncovered obligation.
- Every mock, stub, TODO, skeleton, skip, injected fixture, and infrastructure limitation.
- Divergences classified as **spec bug**, **test translation bug**, **code bug**, **aspirational design**, or
  **intentional gap**.
- Missteps and anything not verified. Do not claim `/inspect-orc`, `/weed`, Allium convergence, provider-live, or
  slice acceptance; those remain orchestrator-owned.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding: real authorized tenant-scoped Grain commands, schema-valid events, projection
readback, no bare append, exact ORC trace ownership, no output truncation, no domain leakage, and zero orphan
this-repo JVMs. The orchestrator's Discipline 13 overlay independently re-runs check/analyse, `/weed` check mode,
and the 46-obligation audit after implementation returns.
