# EV-9B exact Start-replay implementation handoff

**Scope:** implement only the independently accepted RED for
`rule-success.ReplayCompetencyQuestionIntervention`. This brief was authored after the replay omission was tended,
propagated, and inspected against the real accepted EV-9B Start API.

## Accepted RED

- Test: `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_replay_regression_test.clj`
- DET checklist: unchecked `DET-E2E-171` in `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`.
- Test SHA-256: `84e9daa41bc6f97403c44c5248f1c1f4b0ed5dbbbb0215d634e337816489c11f`
- Commands SHA-256: `45aa61120f08db4669be7de0a18dc5c75848fd1c61c12222d2fb1a946d05d099`
- Interface SHA-256: `2921832ef6ec6114d26ff59df2741df8b92500b58a848d2ea64a83791f4ea5fe`
- Ontology-spec SHA-256: `869e421d5ace91ef26a7148ffefd9da4edb5eea26436f8a800eb52be7b421f95`
- RED twice: `1 test / 28 assertions / 26 pass / 2 fail / 0 errors`.
- Sole root cause: the exact retry re-enters fresh-Start eligibility, observes the Producer as `:claimed`, and returns
  `::anom/conflict`; it therefore does not return the original stable Intervention identity. The durable assertions
  already prove exactly one start event, one projected Intervention, and one claimed Producer.

## Read first

1. `AGENTS.md` and `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`, especially events-first behavior and public projection verification.
3. `specs/ontology.allium`: `StartCompetencyQuestionIntervention` and the adjacent tended
   `ReplayCompetencyQuestionIntervention` rule.
4. `docs/build-timeline/issues/ontology-evolution-contract/EV-9B-reservation-bound-question-intervention.md`.
5. The accepted RED above; do not change it during GREEN.
6. The real public wrapper `start-competency-question-intervention!` in
   `components/ontology/src/ai/obney/orc/ontology/interface.clj`.
7. The real handler `:ontology/start-competency-question-intervention` and its current CAS in
   `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`.
8. Existing exact replay branches, especially Container extraction, Question evaluation, and Review decision.

## Exact change

Before fresh-Start eligibility rejects the already-claimed Producer, derive the existing stable Intervention identity
from the real Producer and reservation coordinates and read its durable/projected facts. If and only if that existing
Intervention is the exact immutable replay tuple—same run, Question, Producer, reservation, and focal execution
trace—return its original `:intervention-id` as a successful no-op with `:events []`. Do not append, re-run focal
work, resample the clock, or alter the Intervention or Producer projection.

An existing stable identity with any conflicting tuple fact must continue to fail closed. The fresh Start rule's
`not exists` failure (`rule-failure.StartCompetencyQuestionIntervention.12`) and the tended replay failures `.1/.2`
remain separate uncovered obligations; do not weaken or claim them in this success slice.

## TDD cycle list

1. Verify the frozen hashes and inspect unexpected drift before editing.
2. Re-run the unchanged replay test twice and reproduce exact `1/28`, `26 pass / 2 fail / 0 errors`.
3. Add the smallest replay-first branch through existing read-model/public component APIs. Do not add an event.
4. Compare the complete immutable replay tuple explicitly; an identity lookup alone is insufficient.
5. Return the original stable Intervention identity and zero events for the exact tuple.
6. Re-run the unchanged replay test to GREEN twice; never edit or weaken it to pass.
7. Re-run accepted EV-9B Start-success/integrity/clock proof (`6/134`) twice, the exact adjacent EV-6/EV-9A set
   (`17/293`), and the cache guard (`1/27`).
8. Refactor only after GREEN; rerun the smallest proof after every change.
9. Run `/weed`, `allium check specs`, `allium analyse specs`, `git diff --check`, and process hygiene.
10. Report exact counts, hashes, durable event/projection readback, uncovered obligations, and every harness misstep.

## Do NOT touch

- Do not edit `specs/*.allium`, the accepted replay/Start tests, EV-9C/D/I, or any checked checklist item.
- Do not implement the two replay failure partitions, the eleven Start failures, completion, refusal/failure, or
  Question closure.
- Do not remove or loosen the existing append CAS, tenant authorization, focal terminal/evaluation race guards,
  stable identity, injected clock, or before-append capability.
- Do not add reflection, compatibility fallbacks, query-time synthesis, bare appends, sleeps, retries, locks, or
  caller-authored immutable facts.
- Do not stage, commit, deploy, clean, delete, or rewrite unrelated dirty-worktree files.

## Live QA the orchestrator will run

- Independently rerun the exact replay proof twice and inspect the real event/projection readback.
- Mutate the retry tuple in later dedicated failure tracers; this slice must not pre-claim those obligations.
- Re-run the existing cancellation, completion, and newer-evaluation CAS races and clock projection proof.
- Run fresh `/inspect-orc`, authorization, cache, Allium/weed, diff-hygiene, and JVM-hygiene gates.
- Preserve `EV-9B: 32 obligations, 7 covered, 25 uncovered` until this replay success passes inspection.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project extension: use `/inspect-orc`; verify returned values and projections; preserve generated tests; compare the
warning-bearing Allium baseline exactly; run `/weed` in check mode; audit every named obligation, mock, stub, TODO and
skeleton; keep DET-E2E-170 dependency-blocked.

## Dependency rule

If a slice's handoff needs an earlier subagent's *real produced API*, do NOT pre-write it; craft it **after** the
blocker lands and is inspected, from the real signatures. This handoff satisfies that rule: Start success and its
repairs were independently accepted, the replay spec was tended, and the remapped assertion RED was independently
accepted before this brief was written.

## Suggested skills

- `/tdd` for the unchanged RED → minimal GREEN cycle.
- `/inspect-orc` for the mandatory fresh acceptance pass.
- `/weed` and `/allium` for reconciliation before the next EV-9B tracer.
