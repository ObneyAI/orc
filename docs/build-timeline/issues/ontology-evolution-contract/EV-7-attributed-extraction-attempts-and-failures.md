# EV-7 — Attributed extraction attempts and failures

**Type:** AFK  
**Blocked by:** EV-4, EV-5A  
**Status:** ready only after both blockers land and are independently inspected.

## Parent

[PRD — one durable ontology Evolution workflow](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium) is the behavioral source of truth, especially `ContainerExtractionAttempt`, `ExecutionFailure`, `RecordContainerExtractionAttempt`, `RecordExecutionFailure`, `FailRunOnMandatoryStageFailure`, `SurfaceOptionalStageDegradation`, and `EverySelectedContainerHasABoundedAttributedAttempt`.

## What to build end-to-end

Through one canonical Evolution Execution, record a bounded, trace-attributed extraction attempt for every selected source container, including its outcome, draft count, failure reason, timestamps, Source pass, parent run, and child Execution trace. A partial fan-out must retain every successful and failed attempt rather than collapsing the batch into an aggregate count.

When a delegated behavior or stage faults, record an `ExecutionFailure`; never rewrite it as a domain `SourceRefusal`. Mandatory-stage failure terminates the run with the exact failed stage, while optional-stage failure remains a durable degradation and allows the run to continue. Prove all of this by reading the public run result, Grain projections, and linked ORC traces.

## Acceptance criteria

- [ ] Every selected container has at least one and no more than the configured maximum number of `ContainerExtractionAttempt` records.
- [ ] Each attempt is linked to the correct Evolution run, Source pass, container name, and child Execution trace, with honest success/failure outcome, draft count, failure reason, and timestamps.
- [ ] Mixed-success fan-out preserves each container's result; one failed child cannot disappear inside a successful aggregate.
- [ ] A delegated/system fault creates an `ExecutionFailure` and does not create or imply a `SourceRefusal`.
- [ ] Failure of a declared mandatory stage durably terminates the run as failed with `mandatory_stage_failed` and the exact `failed_stage`.
- [ ] Failure of an optional stage records degradation and leaves the run eligible to continue without claiming the optional capability succeeded.
- [ ] Public-boundary tests read the Grain attempt/failure projections and the exact linked ORC child traces; reverting attribution or boundedness makes them RED.

## Spec obligations covered

Exactly **14** stable obligations from `allium plan specs/ontology.allium`:

- `entity-fields.ContainerExtractionAttempt`
- `entity-optional.ContainerExtractionAttempt.failure_reason`
- `entity-fields.ExecutionFailure`
- `rule-success.RecordContainerExtractionAttempt`
- `rule-entity-creation.RecordContainerExtractionAttempt.1`
- `rule-success.RecordExecutionFailure`
- `rule-entity-creation.RecordExecutionFailure.1`
- `rule-success.FailRunOnMandatoryStageFailure`
- `rule-failure.FailRunOnMandatoryStageFailure.1`
- `rule-failure.FailRunOnMandatoryStageFailure.2`
- `rule-success.SurfaceOptionalStageDegradation`
- `rule-failure.SurfaceOptionalStageDegradation.1`
- `rule-failure.SurfaceOptionalStageDegradation.2`
- `invariant.EverySelectedContainerHasABoundedAttributedAttempt`

## Prototype decision and cadence

No per-slice prototype. The grill deliberately leaves the safe ORC-native fan-out topology free while fixing the observable contract: bounded attributed attempts and distinct Execution failures. Existing delegate, trace, event, and projection seams are sufficient; implementation starts only after EV-4 and EV-5A expose their real APIs. If those landed signatures cannot attribute a child trace without duplicating execution, return the finding to the orchestrator as an architecture divergence rather than prototyping a private bypass.

## Handoff dependency and dispatch gate

Do not prewrite this blocked slice's handoff. After EV-4 and EV-5A have landed and each has been independently inspected, the orchestrator must run `/propagate` for only the obligation IDs above, confirm the first generated public-boundary test is genuinely RED, and only then write the implementation brief from the real landed signatures. The brief must contain a read-first list, exact change, one-test-at-a-time TDD cycle list, do-not-touch list, live-QA plan, these disciplines verbatim, and the dependency rule.

## TDD and `/inspect-orc` stage gate

Implement one tracer at a time: one successful attributed attempt, one failed attributed attempt, bounded retry/fan-out, mandatory failure, then optional degradation—each RED → GREEN → refactor through the public interface. After any dispatched implementation, the orchestrator must run `/inspect-orc`, independently replay mixed-success fan-out, inspect stored events/projections and child traces, and try to falsify refusal/failure separation. Do not commit before independent inspection, and commit only when explicitly asked.

## Do NOT touch

- Do not edit `specs/*.allium`; ambiguity or mismatch returns to the grill/tend loop.
- Do not mandate `:map-each` or any other private topology as the contract.
- Do not classify an Execution/delegate failure as a Source refusal.
- Do not weaken or aggregate away per-container evidence.
- Do not change budget, review, CQ-intervention, retrieval/SHACL, identity, RDF, or legacy-builder behavior in this slice.

## Report back

- Report the exact tests and live/public probes run, including proof that the expected suites actually ran.
- Include the line `14 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Report every generated mock, stub, TODO, skeleton, skip, or infrastructure gap.
- Classify every divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Include per-container events/projections and linked child trace IDs.
- Include this coverage-ledger line for the orchestrator to apply when verified: `EV-7 — attributed extraction attempts and failures: <implemented/partial/blocked>; 14 obligations, M covered, K uncovered; bounded mixed-result fan-out + Grain/ORC attribution read back <yes/no>.`
- Report mis-steps and anything not independently verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify both projections and returned values; preserve every generated test; do not commit, stage, or deploy unless asked.
