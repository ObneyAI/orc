# EV-7B — Extraction failure, retry, and refusal

**Type:** AFK  
**Blocked by:** EV-7A, independently inspected  
**Status:** implemented and independently inspected; 47 currently assigned obligations covered. The subsequently
strengthened public `ExecutionFailure` shape is assigned to EV-7C with its stable failure identity.

## Parent

[EV-7 — Attributed extraction attempts and failures](EV-7-attributed-extraction-attempts-and-failures.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium), especially `ExecutionFailure`,
`RecordPreAttemptExecutionFailure`, `RetryFailedContainerExtraction`,
`ExecuteRequestedContainerExtractionRetry`, `FailExtractionAtAttemptCeiling`,
`RefuseSourceWithNoAddressableContainers`, `RetrySuccessfulZeroDraftContainer`, and
`ExecuteRequestedContainerExtractionRecovery`, `FailSourceOnEmptyExtraction`.

## What to build

Extend the inspected attributed-attempt path so an exact failed ORC child or pre-attempt stage node produces one
durable, idempotent `ExecutionFailure` with run/stage/trace/node identity. Failed Containers retry deterministically
under the immutable per-key ceiling. Successful zero-draft extraction receives one bounded Extract-only recovery
using unchanged evidence; an exhausted zero-draft wave becomes a Source refusal, while execution faults never do.

## Acceptance criteria

- [x] A failed child creates one failed attempt and one exact-node `ExecutionFailure`; retry cannot duplicate either.
- [x] Pre-attempt listing/selection failure creates a pass-scoped failure without fabricating a Container attempt.
- [x] Failed Containers retry with the same descriptor and a new child trace only while capacity remains.
- [x] A durable retry or recovery cause is revalidated when consumed; intervening same-key success, exhausted
      capacity, or terminal lifecycle suppresses stale queued work without erasing the durable cause.
- [x] Attempt-ceiling exhaustion emits the exact extraction-stage failure and preserves successful siblings.
- [x] A successful empty listing records `no_addressable_containers` refusal with zero attempts/failures.
- [x] A wholly successful zero-draft wave retries each affected Container once with unchanged evidence and exact prior
      extraction report; a second zero-draft result records `empty_extraction` with `reask_count 1`.
- [x] Retry/recovery children seed only their original inputs; recovery adds the prior report under its dedicated
      input, and neither path reintroduces prior `concept-drafts` or current `extraction-report` outputs.
- [x] Cancellation, timeout, or terminal run suppresses retries; every fact stays in the addressed run/pass/Ontology.
- [x] Public projections and exact child/node trace evidence prove failure/refusal separation.

## Blocked by

- EV-7A — its real selected-set, attempt, query, and reconciliation signatures must be landed and inspected first.

## Spec obligations covered

Exactly **47** stable obligations:

- `enum-comparable.RefusalReason`
- `entity-optional.ExecutionFailure.pass`
- `entity-optional.ExecutionFailure.attempt`
- `rule-success.RecordPreAttemptExecutionFailure`
- `rule-failure.RecordPreAttemptExecutionFailure.1`
- `rule-failure.RecordPreAttemptExecutionFailure.2`
- `rule-failure.RecordPreAttemptExecutionFailure.3`
- `rule-failure.RecordPreAttemptExecutionFailure.4`
- `rule-failure.RecordPreAttemptExecutionFailure.5`
- `rule-success.RetryFailedContainerExtraction`
- `rule-failure.RetryFailedContainerExtraction.1`
- `rule-failure.RetryFailedContainerExtraction.2`
- `rule-failure.RetryFailedContainerExtraction.3`
- `rule-failure.RetryFailedContainerExtraction.4`
- `rule-success.ExecuteRequestedContainerExtractionRetry`
- `rule-failure.ExecuteRequestedContainerExtractionRetry.1`
- `rule-failure.ExecuteRequestedContainerExtractionRetry.2`
- `rule-failure.ExecuteRequestedContainerExtractionRetry.3`
- `rule-failure.ExecuteRequestedContainerExtractionRetry.4`
- `rule-failure.ExecuteRequestedContainerExtractionRetry.5`
- `rule-success.FailExtractionAtAttemptCeiling`
- `rule-failure.FailExtractionAtAttemptCeiling.1`
- `rule-failure.FailExtractionAtAttemptCeiling.2`
- `rule-failure.FailExtractionAtAttemptCeiling.3`
- `rule-failure.FailExtractionAtAttemptCeiling.4`
- `rule-failure.FailExtractionAtAttemptCeiling.5`
- `rule-success.RefuseSourceWithNoAddressableContainers`
- `rule-failure.RefuseSourceWithNoAddressableContainers.1`
- `rule-success.RetrySuccessfulZeroDraftContainer`
- `rule-failure.RetrySuccessfulZeroDraftContainer.1`
- `rule-failure.RetrySuccessfulZeroDraftContainer.2`
- `rule-failure.RetrySuccessfulZeroDraftContainer.3`
- `rule-failure.RetrySuccessfulZeroDraftContainer.4`
- `rule-failure.RetrySuccessfulZeroDraftContainer.5`
- `rule-success.ExecuteRequestedContainerExtractionRecovery`
- `rule-failure.ExecuteRequestedContainerExtractionRecovery.1`
- `rule-failure.ExecuteRequestedContainerExtractionRecovery.2`
- `rule-failure.ExecuteRequestedContainerExtractionRecovery.3`
- `rule-failure.ExecuteRequestedContainerExtractionRecovery.4`
- `rule-failure.ExecuteRequestedContainerExtractionRecovery.5`
- `rule-success.FailSourceOnEmptyExtraction`
- `rule-failure.FailSourceOnEmptyExtraction.1`
- `rule-failure.FailSourceOnEmptyExtraction.2`
- `rule-failure.FailSourceOnEmptyExtraction.3`
- `rule-failure.FailSourceOnEmptyExtraction.4`
- `rule-failure.FailSourceOnEmptyExtraction.5`
- `invariant.ExecutionFailuresStayInTheirEvolutionScope`

## Handoff dependency

EV-7A's inspected API was used to propagate and implement the IDs above. EV-7B has passed independent
`/inspect-orc`, so EV-7C may now be propagated and handed off from the real landed failure, refusal, retry, and
attempt-ledger signatures.

## Do NOT touch

- Do not edit `specs/*.allium`, generated tests, EV-7A contracts, or EV-7C behavior.
- Do not treat an execution fault as `SourceRefusal`, or a zero-draft semantic recovery as `ExecutionFailure`.
- Do not add a Model/reasoning turn, change the accepted Model spec/current evidence, or use root error text as the
  sole evidence when exact child/node evidence exists.
- Do not touch behavior-memory, R-inject, harvesting, minting, self-learning, stage terminal policy, CQ, or review.
- Do not commit, stage, or deploy.

## Report back

- Report exact RED/GREEN counters, commands/events/projections, child/node trace IDs, retry identities, and ordering.
- Include `47 obligations, M covered, K uncovered`; list all mocks/stubs/TODOs/skips and classify divergences.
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
