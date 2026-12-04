# EV-4R — Durable requested-execution start-or-join

**Type:** AFK prerequisite repair — inspected  
**Blocked by:** P-3 — complete and tended  
**Blocks:** EV-4 and the whole-spec EV-14 proof

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/orc-service.allium`](../../../../specs/orc-service.allium), specifically `ExecutionOptions`,
`WorkflowExecution`, `ExecutionRecovery.DurableResultRecovery`, `StartWorkflowExecution`,
`RequestedExecutionIdentifiersAreUnique`, and `WorkflowExecutionAccess.RequestedExecutionStartOrJoin`.

## Root cause and vertical tracer

Two public callers can currently submit the same tick identity. Initial tick creation has no durable compare-and-set,
and the in-process completion registry stores only one promise per tick, so the later registration can displace the
first waiter while both callers append or execute work. Command identity does not deduplicate Grain v2 command
processing.

Add one public requested-execution identity to the normal execution options. Atomically create the initial root
execution once, or join the compatible existing execution. Both callers must obtain the same terminal result through
durable execution facts; a local promise may accelerate the same-process path but cannot be required for correctness.
The first tracer uses one published workflow and two simultaneous public starts through the same tenant-scoped event
store. It proves one initial tick/effect and two successful, equal readbacks before adding restart/replica recovery.

## Acceptance criteria

- [x] Two simultaneous public starts with the same requested identity, workflow, exact version, inputs, and options
      both complete with the same terminal result and trace identity.
- [x] Durable projections contain one initial root execution and one externally visible leaf effect; command-ID
      reuse or a process-local lock is not the uniqueness mechanism.
- [x] A compatible caller arriving after the start but before completion joins without restarting the root.
- [x] A caller with no registered local promise can await or reconstruct the terminal result from durable state,
      including a fresh runtime context sharing the event store.
- [x] Reusing the requested identity with a different workflow, version, inputs, or behavior-affecting options fails
      loudly and leaves the accepted execution unchanged.
- [x] Root re-ticks and child/delegate execution retain their existing semantics; the CAS protects only initial
      requested-execution creation.
- [x] The in-memory tracer, a SQLite multi-context concurrency proof, focused execution/recovery/version suites, and
      the complete `orc-service` brick pass with projection and event-count readback.

Independent inspection initially found `rule-failure.StartWorkflowExecution.2` uncovered: an explicit nonexistent
published version silently fell back to draft, started one root, and ran one effect. A separately handed-off public
RED/TDD repair now rejects before draft materialization, root creation, or effects. The orchestrator independently
re-ran the requested-execution, SQLite, root re-tick, and published-delegate suite at 14 tests/63 assertions green;
the repair agent's complete headless ORC brick also passed. **8 obligations, 8 covered, 0 uncovered.**

## Spec obligations covered

Exactly **eight** stable obligations from `allium plan specs/orc-service.allium`:

- `value-equality.ExecutionOptions`
- `entity-fields.ExecutionOptions`
- `entity-fields.WorkflowExecution`
- `rule-success.StartWorkflowExecution`
- `rule-failure.StartWorkflowExecution.1`
- `rule-failure.StartWorkflowExecution.2`
- `rule-failure.StartWorkflowExecution.3`
- `invariant.RequestedExecutionIdentifiersAreUnique`

## Prototype, propagation, and handoff cadence

P-3 is complete: existing Grain v3 CAS is the selected durable primitive and no new behavior-tree node or Grain API is
needed. The orchestrator now runs `/propagate` against only the eight obligations above, records the deterministic E2E
item, and watches the public simultaneous-start tracer fail. Only after witnessed RED may the orchestrator write the
fresh-context handoff from the actual ORC/Grain signatures. The generated test and its relevant spec excerpt are
immutable contract inputs; `specs/*.allium` is in the handoff's do-NOT-touch list.

The TDD cycle is vertical and one test at a time: simultaneous same-identity start-or-join; compatible in-flight join;
fresh-context durable terminal readback; incompatible identity reuse; SQLite multi-context proof. Do not first build a
horizontal CAS layer, promise layer, and recovery layer without a public tracer through them.

## `/inspect-orc` gate

Before EV-4 consumes this seam, the orchestrator independently reruns every generated and focused test, reads the
initial event count and terminal projections, attacks cross-tenant and incompatible reuse, starts callers from
separate contexts, and confirms no duplicate effect. Run `/weed` in check mode, classify all divergences, rerun Allium
check/analyse against the baseline, audit all eight obligations, run the complete brick, and confirm no orphan JVM.

## Do NOT touch

- `specs/*.allium`, ontology production/tests, or the EV-4 concurrency regression.
- Behavior-tree node semantics, root re-tick semantics, child/delegate identity, or a new loop primitive.
- Grain public APIs or event-store implementation unless a witnessed CAS contract defect proves expansion necessary.
- Generated tests merely to make implementation pass.
- Git staging, commits, pushes, deploys, or unrelated dirty-tree files.

## Report back

- Exact RED/GREEN commands and totals, plus initial-event/effect/projection readback.
- `8 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Every mock, stub, TODO, skeleton, skip, local synchronization aid, or infrastructure gap.
- Every divergence classified as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Missteps and anything not verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use Grain v3 tenant-scoped CAS through public component interfaces; construct events with `->event`;
verify projections and returned values; use `/inspect-orc`; do not weaken tests; do not commit, stage, or deploy unless
explicitly asked.
