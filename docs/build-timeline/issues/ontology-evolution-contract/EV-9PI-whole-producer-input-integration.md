# EV-9PI — Whole Producer-input attribution integration proof

**Parent:** [EV-9P PRD](../../prd/ev9p-durable-producer-input-attribution.md)  
**Type:** SOLO integration  
**Status:** blocked pending EV-9P1 through EV-9P5, EV-9C and EV-11  
**Blocked by:** EV-9P1, EV-9P2, EV-9P3, EV-9P4, EV-9P5, EV-9C, and EV-11

## What to prove

Run the complete real contract from Model output and per-Container extraction through durable bounded intake,
failure/recovery, canonical ledger, settled Question-evaluation frontier, and EV-9A catalog consumption. Reconcile
all 84 EV-9P-introduced obligations across the five protected contracts plus EV-9C's automatic-close contract,
EV-11's public completion contract and the current whole-spec plan without weakening.

## Acceptance criteria

- [ ] All five protected namespaces and their adversarial regressions pass unchanged.
- [ ] One real local file-store run proves value externalization, exact public hydration, projection replay parity,
      failure/recovery, ledger grouping, frontier freezing, and catalog membership.
- [ ] Competing intake/evaluation/replay schedules prove one complete frontier and no duplicate or partial facts.
- [ ] `allium check`, `allium analyse`, `/weed`, focused bricks, and the whole ontology ledger have no unresolved divergence.
- [ ] Coverage records `84 obligations, 84 covered, 0 uncovered`; EV-9A may already have proceeded after EV-9P5,
      independently of this integration proof.

## User stories covered

Story 44, while re-verifying Stories 1–43.

## Spec obligations covered

This final slice owns **1 cross-slice ID**:

- `invariant.ProducerInputIntakeIsAtomicAndFailureIsNotAbsence`

It re-verifies the exact **84** EV-9P-introduced IDs: **79** owned by EV-9P1 through EV-9P5,
`rule-failure.CloseUnanswerableQuestion.10/.11` owned by EV-9C,
`rule-failure.CompleteEvolverRun.7/.8` owned by EV-11. EV-9PI runs only after both downstream
owners are independently accepted. It also reconciles the current
**912-obligation** ontology plan.

## Handoff dependency

This is a SOLO checklist, not a dispatched implementation handoff. Author it only after EV-9P1 through EV-9P5 and
EV-9C and EV-11 are independently accepted from their real APIs. EV-9P5 is accepted; EV-9A regeneration is in
progress and may continue before EV-9PI runs.

## Do NOT touch

- Do not weaken generated tests, rewrite historical facts, stage/commit/deploy, or substitute narrow unit greens for
  the complete public file-backed proof.

## Report back

Report exact focused/brick/Allium counters, all public boundaries/events/projections/traces, filesystem evidence,
race outcomes, obligation audit, divergences, missteps, and anything not independently verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify returned values plus projections; no commit/stage/deploy/cleanup.
