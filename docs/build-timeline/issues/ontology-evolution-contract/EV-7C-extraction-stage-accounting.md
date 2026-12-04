# EV-7C — Extraction-stage accounting and failure policy

**Type:** AFK  
**Blocked by:** EV-7B, independently inspected  
**Status:** implemented and independently inspected; 33 obligations covered.

## Parent

[EV-7 — Attributed extraction attempts and failures](EV-7-attributed-extraction-attempts-and-failures.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium), especially `OptionalStageDegradation`,
`RequestMandatoryStageRootFailure`, `FailRunOnMandatoryStageFailure`, `SurfaceOptionalStageDegradation`,
`CompleteAttributedExtractionStage`, and `OptionalStageDegradationDoesNotCompleteStage`.

## What to build

Consume the inspected EV-7 attempt/failure ledger to account for the extraction stage without laundering partial or
empty work into success. A mandatory failure first drives the linked ORC root to durable failure, then produces one
correlated immutable Evolution terminal account with the exact stage. An optional failure produces one durable
degradation and leaves the run active without claiming that stage completed.

## Acceptance criteria

- [x] Extraction completes only after accepted nonempty selection, terminal work, at least one successful attempt per
      selected key, positive aggregate schema-valid drafts, and no refusal or mandatory failure.
- [x] A mandatory stage failure requests root failure and cannot terminalize Evolution before that linked root is
      durably terminal and correlated to the exact `ExecutionFailure`.
- [x] Crash/retry between failure evidence, root failure, and domain terminalization produces one immutable account.
- [x] The terminal account is `terminal/failed/mandatory_stage_failed` with the exact failed stage and original trace.
- [x] An optional failure creates one `OptionalStageDegradation`, projects its stage in `degraded_stages`, leaves the
      run active, and does not add the stage to `completed_stages`.
- [x] Public run/failure/degradation projections and ORC root/child traces prove event ordering and correlation.
- [x] The deterministic published canonical fixture exercises the reusable EV-7 subtree through `run-evolution!`;
      final production-root composition remains EV-14.

## Blocked by

- EV-7B — satisfied; its real failure, refusal, retry, and attempt-ledger signatures are landed and independently inspected.

## Spec obligations covered

Exactly **33** stable obligations:

- `entity-fields.ExecutionFailure`
- `entity-fields.OptionalStageDegradation`
- `entity-fields.EvolutionRootFailureRequest`
- `rule-success.RequestMandatoryStageRootFailure`
- `rule-failure.RequestMandatoryStageRootFailure.1`
- `rule-failure.RequestMandatoryStageRootFailure.2`
- `rule-failure.RequestMandatoryStageRootFailure.3`
- `rule-failure.RequestMandatoryStageRootFailure.4`
- `rule-entity-creation.RequestMandatoryStageRootFailure.1`
- `rule-success.FailRunOnMandatoryStageFailure`
- `rule-failure.FailRunOnMandatoryStageFailure.1`
- `rule-failure.FailRunOnMandatoryStageFailure.2`
- `rule-failure.FailRunOnMandatoryStageFailure.3`
- `rule-failure.FailRunOnMandatoryStageFailure.4`
- `rule-failure.FailRunOnMandatoryStageFailure.5`
- `rule-failure.FailRunOnMandatoryStageFailure.6`
- `rule-success.SurfaceOptionalStageDegradation`
- `rule-failure.SurfaceOptionalStageDegradation.1`
- `rule-failure.SurfaceOptionalStageDegradation.2`
- `rule-failure.SurfaceOptionalStageDegradation.3`
- `rule-failure.SurfaceOptionalStageDegradation.4`
- `rule-entity-creation.SurfaceOptionalStageDegradation.1`
- `rule-success.CompleteAttributedExtractionStage`
- `rule-failure.CompleteAttributedExtractionStage.1`
- `rule-failure.CompleteAttributedExtractionStage.2`
- `rule-failure.CompleteAttributedExtractionStage.3`
- `rule-failure.CompleteAttributedExtractionStage.4`
- `rule-failure.CompleteAttributedExtractionStage.5`
- `rule-failure.CompleteAttributedExtractionStage.6`
- `rule-failure.CompleteAttributedExtractionStage.7`
- `rule-failure.CompleteAttributedExtractionStage.8`
- `rule-failure.CompleteAttributedExtractionStage.9`
- `invariant.OptionalStageDegradationDoesNotCompleteStage`

## Handoff dependency

After EV-7B `/inspect-orc` acceptance, the orchestrator propagates only these IDs, witnesses the public RED, and
writes the handoff from the landed failure and attempt APIs. EV-7C acceptance reopens EV-8, EV-9, and EV-5B per the
arc dependency graph.

## Do NOT touch

- Do not edit `specs/*.allium`, generated tests, earlier EV-7 contracts, EV-5B exit-gate policy, or EV-14 assembly.
- Do not terminalize from caller-authored lifecycle fields or a lossy bubbled root error.
- Do not mark an optional failed stage completed, or turn a Source refusal into a stage failure.
- Do not touch behavior-memory, R-inject, harvesting, minting, self-learning, CQ, retrieval, identity, RDF, or review.
- Do not commit, stage, or deploy.

## Report back

- Report exact RED/GREEN counters, event ordering, root/child/failure identities, and public projection readback.
- Include `33 obligations, M covered, K uncovered`; list all mocks/stubs/TODOs/skips and divergence classifications.
- Report missteps and anything not verified.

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

Project binding: use `/inspect-orc`; read projections and returned values; generated tests are immutable contract;
no commit, stage, or deploy unless explicitly requested.
