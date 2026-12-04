# EV-5A continuation — Durable timeout crash recovery

## Status

EV-5A's seven generated behaviors were reported GREEN, but independent `/inspect-orc` identified an untested crash
window. The first inspector's full-suite harness was interrupted before completion; its code-reading suspicion was
then minimized by the orchestrator into this durable public regression:

`components/ontology/test/ai/obney/orc/ontology/ev5a_timeout_crash_recovery_inspection_test.clj`

Protected hashes:

- regression: `25b08a6e521dd9893eb0161df9abad2e0044de6689947114be518be1512e50f7`
- generated EV-5A: `2d15adae153c593a3c1eecbfbb4e35514cd82407662a6a2cf7b0788712789145`
- ontology spec: `2ce16c1043dd324375343ede91acf0a0a077e92186e0820c4df6f08063ee21a8`

Exact RED:

```text
Ran 1 tests containing 5 assertions.
3 failures, 0 errors.
```

The test uses the real published canonical workflow and public `run-evolution!`. It interrupts after durable ORC
dispatch but before the domain link, records a real authorized `:sheet/cancel-tick` with reason
`"Execution timed out"`, then retries. Retry links the existing trace and returns ORC failure, but the Evolver-run
projection remains `running` with nil outcome/reason. This is a **code bug** in timeout reconciliation, not timing or
fixture behavior.

## Read first

Read completely: `AGENTS.md`, onboarding memory, `docs/ORC-PRINCIPLES.md`, the main EV-5A handoff and issue, the new
regression, generated contract, and `interface.clj`'s `existing-evolution-result`, `wait-for-existing-execution`,
`reconcile-dispatch-result`, `dispatch-and-link-evolution!`, and `run-evolution!` paths.

## Exact change and TDD cycle

1. Reproduce the unchanged regression RED.
2. Make every already-linked existing-execution result pass through the same durable timeout reconciler used by the
   initial dispatch path. Reconcile only when the linked tick has the exact durable timeout cause; caller-wait
   timeout and caller cancellation must remain distinct.
3. Run the same regression GREEN. Then rerun generated timeout, caller-wait, crash recovery, and terminal
   immutability tests, followed by all seven generated EV-5A tests with an explicit sufficiently long bound.
4. Run EV-4 retry/concurrency regressions, relevant ORC timeout/cancellation tests, poly check, diff/hash/staging and
   JVM hygiene. Do not rerun an unbounded custom timeout witness.

## Do NOT touch

Do not edit either protected test, `specs/*.allium`, docs/plans/ledgers, ORC engine code, other Evolution slices, or
git state. Modify only the minimum ontology public reconciliation seam and add no new semantics.

## Report back

Exact RED/GREEN totals, files/hunk, projection evidence, regressions, hashes, divergences, missteps, and unverified
gates. Do not claim independent acceptance.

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
