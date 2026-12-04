# EV-9C automatic Close cycle-zero boundary handoff

**Scope:** land only the real tenant-scoped public forwarding function required to move DET-E2E-196 from its accepted
compile-surface RED to an assertion-level behavioral RED. Do not implement the Close command, event, schema, reducer,
or any precondition in this cycle.

## Read first

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and `docs/ORC-PRINCIPLES.md`.
2. `specs/ontology.allium`, rule `CloseUnanswerableQuestion`.
3. `docs/build-timeline/issues/ontology-evolution-contract/EV-9C-producer-exhaustion-and-automatic-close.md`.
4. `docs/build-timeline/grill-sessions/ev9c-automatic-close-reachability-dossier.md`.
5. `components/ontology/test/ai/obney/orc/ontology/ev9c_automatic_close_success_regression_test.clj`.
6. `components/ontology/src/ai/obney/orc/ontology/interface.clj`, especially the Start, Complete, and RecordFailure wrappers.

## Accepted compile RED

- Strengthened test SHA-256:
  `00c0578e708d4ea94e448aea0af0eddfd8a769549b7878c94754df9a52692bf2`.
- Checklist SHA-256:
  `15e4f07c0b03d812ad1a02bf9030d5d6c366410e49a46adddb5e9ce87648d5a0`.
- Public interface pre-cycle-zero SHA-256:
  `02347b784d64c7fba37b94c15b507dd3a65aff5945cb2da458d0103a2f13c2a4`.
- Focused require exits 1 at test line 231 with exactly:
  `No such var: ontology/close-unanswerable-competency-question!`.
- The compiler read the complete enclosing test form. Independent inspection removed count-only and first-match vacuity.
- Zero behavioral credit: named slice `2 obligations, 0 covered, 2 uncovered`; EV-9C `18 / 4 / 14`.

## Exact cycle-zero change

1. Add public `close-unanswerable-competency-question!` to `ontology/interface.clj` beside the existing Intervention
   wrappers.
2. Its only responsibility is the real deny-by-default adapter contract:
   - if `:tenant-id` is nil, return the same `::anom/forbidden` category and
     `"A tenant-scoped context is required"` message used by Start, Complete, and RecordFailure;
   - otherwise forward the unchanged caller params through `process-ontology-command` to
     `:ontology/close-unanswerable-competency-question`.
3. Do not add reflection, dynamic resolution, fallback values, sentinels, a not-implemented result, fake events, or a
   command handler. The public wrapper is a real stable boundary; the still-absent command behavior is the intended
   next RED.
4. Caller input remains exactly `:command/id`, `:run-id`, `:question-id`, and `:intervention-id`. Do not add caller-owned
   result, evaluation, answerability, ontology, event, or timestamp fields.

## TDD cycle

1. Reproduce the exact compile RED with the unchanged test.
2. Add only the public function above.
3. Re-run the unchanged namespace. It must compile and execute the real four-Intervention journey, then fail at
   assertion level because no Close command behavior/event/projection exists. Record exact assertion counts and the
   returned anomaly/shape. A compiler error, fixture error, or green result is not acceptable.
4. Run direct tenantless invocation and require the exact forbidden result without entering command processing.
5. Run `git diff --check`, exact hashes, Allium check/analyse, and a scoped JVM audit. Stop for fresh `/inspect-orc`.

## Do NOT touch

- Do not edit the DET-E2E-196 test, checklist, COVERAGE, issues, dossier, or `specs/*.allium`.
- Do not add the Grain command handler, event/schema, reducer/query change, automatic-close logic, clock, CAS, lock, or
  any failure guard.
- Do not run the forbidden `ev9a_run_owned_question_catalog_contract_test.clj` or a structural superset.
- Do not commit, stage, deploy, or clean unrelated dirty files.

## Main-thread QA and dependency rule

The main thread will run fresh `/inspect-orc` to verify the wrapper, tenant denial, unchanged params, direct command
name, unchanged test hash, and genuine assertion-level RED. Only after that inspection may it write the behavioral
handoff from the actual returned anomaly and landed interface signature. EV-9D and automatic-close failure guards wait.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Repository extension: use `/inspect-orc`; compare exact warning-bearing Allium baselines; run `/weed` in check mode;
preserve `2 obligations, 0 covered, 2 uncovered` and EV-9C `18 / 4 / 14`; report every mock/stub/TODO/skeleton; confirm
no generated test or spec changed.
