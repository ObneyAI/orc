# EV-5A continuation — Cancellation command identity

## Status

Final independent inspection found a public fail-closed defect after the core and timeout-recovery contracts were
green. Durable regression:

`components/ontology/test/ai/obney/orc/ontology/ev5a_cancellation_identity_inspection_test.clj`

Protected SHA: `658478eeb2965d2ff008ae1df3fd26d940f93c287845dd61135e9256a52702f7`.

Exact RED: 1 test / 4 assertions / 4 failures / 0 errors. A linked running request with
`:command/id "not-a-uuid"` cancelled the real ORC tick and terminalised the Evolution run.

## Read first

Read `AGENTS.md`, onboarding memory, ORC principles, EV-5A issue/main handoff, this regression, the generated EV-5A
contract, and `interface.clj`'s `process-ontology-command` plus `cancel-evolution-run!`. Use `/tdd`.

## Exact change and cycle

1. Reproduce the protected RED unchanged.
2. At the public boundary, require UUID `:run-id` and UUID caller `:command/id` before any projection read or effect.
3. Preserve the caller command identity on the initial durable cancellation-request command rather than replacing
   it with a random UUID. Internal follow-up commands may retain their own identities.
4. Run the regression GREEN, then generated EV-5A 7/52 and timeout-recovery 1/5, plus focused authorization,
   cancellation-crash and immutable-terminal regressions.

## Do NOT touch

Do not edit protected tests, specs, docs/plans/ledgers, ORC engine, other slices, or git state. Change only the
minimum ontology public interface seam. Stop on ambiguity.

## Report back

Exact RED/GREEN totals, public/effect readback, hunk, hashes, regressions, divergences, missteps, and limitations. No
acceptance claim.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal
  (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects that default to real
  implementations and are faked only at explicit test boundaries.
- **Durable tests AND live QA.** Verify the real public Grain/ORC path and preserve it as a durable regression.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  report; re-run and try to break it with `/inspect`.
- **Report faithfully** — including missteps and anything unverified.
