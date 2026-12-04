# EV-5A — Linked terminal foundation

**Type:** AFK  
**Blocked by:** EV-4, landed and independently inspected.

## Parent and source of truth

Parent: [`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md). Behavioral source:
[`specs/ontology.allium`](../../../../specs/ontology.allium), specifically the Evolution lifecycle/outcome/stage/
Termination-reason enums, linked cancellation and timeout rule chains, and terminal invariants. Rationale:
[`0009-run-evolution-is-the-canonical-public-operation.md`](../../../../components/ontology/docs/adr/0009-run-evolution-is-the-canonical-public-operation.md).

## What to build

Complete EV-4's real Evolution record as an immutable, linked Terminal account. Add `export` to the implementation
stage enum. A running cancellation request must have a linked nonterminal ORC trace, invoke ORC cancellation first,
confirm durable `tick-cancelled` readback, and only then record `terminal/cancelled/cancelled_by_caller`. Retry after a
crash between those facts reconciles the already-cancelled trace. If ORC completed first, cancellation loses. A caller
wait timeout leaves the run running; only a durable timeout fact for the linked execution records
`terminal/failed/execution_timed_out`. The first terminal fact wins by Grain CAS and later requests never rewrite it.

This slice proves cancellation only while real ORC work remains active. EV-8 owns Review-case waiting and the
terminal review-required disposition of a terminally blocked ORC attempt; it does not pretend that such an attempt
is still cancellable or resumable. This slice does not implement or
claim CQ exhaustion, unreconciled Sources, missing mandatory stages, fragmentation, successful completion, budget,
safety-cap, or delegated-stage failure.

## Acceptance criteria

- [x] Lifecycle, outcome, stage, Termination reason, Failed stage, and completion time are closed, independent fields;
      the implementation stage enum includes `export`.
- [x] Linked running cancellation confirms durable ORC cancellation before recording one immutable Terminal account.
- [x] Unlinked cancellation returns retryable `execution_not_linked` and changes neither layer.
- [x] A completed ORC execution beats cancellation and returns `execution_already_terminal` without a domain terminal fact.
- [x] Retry after ORC cancellation but before the domain fact reconciles the same trace without duplicate terminal facts.
- [x] Caller wait timeout leaves the run running and retry joins; durable linked execution timeout records failed/timeout.
- [x] Concurrent or late terminal causes preserve the first projected Terminal account via tenant-scoped Grain CAS.
- [x] Public return, Evolver-run projection, terminal event, and linked ORC tick agree.

## Inspection result

Accepted after independent `/inspect-orc`: **45 obligations, 45 covered, 0 uncovered**. The protected and adversarial
EV-5A suites pass 10 tests/66 assertions; EV-4 and focused ORC regressions pass 48/316; the headless ontology brick
passes in full. Inspection also rejects malformed and cross-tenant identities before mutation, refuses retroactive
caller correlation to an already-cancelled trace, and verifies cancellation/timeout/completion races plus eight
simultaneous callers. Allium check/analyse match the recorded warning-bearing baseline with zero errors and zero
process findings. Provider-live behavior, Review-case handling, and normal exit classification are explicitly outside
this slice. EV-8 owns the expanded Termination-reason vocabulary used for review-required terminal attempts.

## Spec obligations covered

Exactly **45** stable obligations from `allium plan specs/ontology.allium`:

- `enum-comparable.EvolutionLifecycle`
- `enum-comparable.EvolverOutcome`
- `enum-comparable.EvolutionStage`
- `enum-comparable.CancellationRequestStatus`
- `entity-fields.EvolutionCancellationRequest`
- `entity-optional.EvolutionCancellationRequest.resolved_at`
- `rule-success.RequestRunningEvolutionCancellation`
- `rule-failure.RequestRunningEvolutionCancellation.1`
- `rule-failure.RequestRunningEvolutionCancellation.2`
- `rule-failure.RequestRunningEvolutionCancellation.3`
- `rule-success.ReconcileDurableEvolutionCancellation`
- `rule-failure.ReconcileDurableEvolutionCancellation.1`
- `rule-failure.ReconcileDurableEvolutionCancellation.2`
- `rule-failure.ReconcileDurableEvolutionCancellation.3`
- `rule-failure.ReconcileDurableEvolutionCancellation.4`
- `rule-failure.ReconcileDurableEvolutionCancellation.5`
- `rule-failure.ReconcileDurableEvolutionCancellation.6`
- `rule-success.RejectUnlinkedEvolutionCancellation`
- `rule-failure.RejectUnlinkedEvolutionCancellation.1`
- `rule-failure.RejectUnlinkedEvolutionCancellation.2`
- `rule-success.RejectCancellationAfterExecutionFinished`
- `rule-failure.RejectCancellationAfterExecutionFinished.1`
- `rule-failure.RejectCancellationAfterExecutionFinished.2`
- `rule-failure.RejectCancellationAfterExecutionFinished.3`
- `rule-failure.RejectCancellationAfterExecutionFinished.4`
- `rule-success.CancelEvolutionRun`
- `rule-failure.CancelEvolutionRun.1`
- `rule-failure.CancelEvolutionRun.2`
- `rule-failure.CancelEvolutionRun.3`
- `rule-failure.CancelEvolutionRun.4`
- `rule-failure.CancelEvolutionRun.5`
- `rule-failure.CancelEvolutionRun.6`
- `rule-failure.CancelEvolutionRun.7`
- `rule-success.RecordEvolutionCancellationLostRace`
- `rule-failure.RecordEvolutionCancellationLostRace.1`
- `rule-failure.RecordEvolutionCancellationLostRace.2`
- `rule-failure.RecordEvolutionCancellationLostRace.3`
- `rule-failure.RecordEvolutionCancellationLostRace.4`
- `rule-failure.RecordEvolutionCancellationLostRace.5`
- `rule-failure.RecordEvolutionCancellationLostRace.6`
- `rule-success.FailEvolutionOnExecutionTimeout`
- `rule-failure.FailEvolutionOnExecutionTimeout.1`
- `rule-failure.FailEvolutionOnExecutionTimeout.2`
- `rule-failure.FailEvolutionOnExecutionTimeout.3`
- `invariant.ExecutionTraceAndEvolutionRecordStayLinked`

## Prototype and handoff cadence

No new prototype. The grill resolved the terminal races against the inspected EV-4/ORC signatures. The orchestrator
runs `/propagate` only for these obligations, confirms generated public tests are genuinely RED, then writes the
fresh handoff from those tests and real signatures. Blocked-run cancellation is not faked. If durable ORC readback
cannot distinguish caller wait timeout from execution timeout, stop and report the exact counterexample.

The implementation subagent proceeds one RED test at a time. After report-back, the orchestrator independently runs
`/inspect-orc`, attacks cancellation/completion/timeout concurrency and crash windows, reads both projections,
runs `/weed` check mode, re-runs Allium check/analyse, and audits all 45 obligations before EV-5A opens dependents.

## Do NOT touch

- `specs/*.allium`, `components/ontology/CONTEXT.md`, ADRs, or generated tests.
- EV-5B exit classification; EV-6 budgets/safety caps; EV-7 stage/source outcomes; EV-8 review; EV-11 fragmentation.
- Legacy central-evolver status parsing or ORC engine semantics beyond consuming the existing public cancellation/read API.
- Stage, commit, deploy, or publish operations.

## Report back

- Exact RED/GREEN cycles, test counts, events, projections, ORC tick evidence, and live probe.
- `45 obligations, M covered, K uncovered`, with every gap explained.
- Divergence classifications; mock/stub/TODO/skip inventory; missteps and unverified claims.
- A race table for cancel-before-complete, complete-before-cancel, cancellation crash recovery, wait timeout, durable timeout,
  duplicate terminal request, and concurrent distinct terminal causes.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding: use real authorized tenant-scoped Grain commands, schema-valid events and
projection readback; never bare append. Verify linked ORC facts as well as return values. Confirm tests actually ran,
check JVM hygiene, and do not claim provider/live behavior not exercised.
