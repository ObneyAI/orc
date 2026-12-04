# EV-9C remove legacy Producer refusal field handoff

**Scope:** reconcile the ratified completion-only v1 Producer shape by removing only the inert nullable
`:refusal-reason` field from the Producer-recorded event, evaluation result, and Question projection. This brief was
written after the Allium tend pass and DET-E2E-193 assertion RED passed independent `/inspect-orc`.

## Read first, in order

1. `AGENTS.md` and `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`.
3. `docs/build-timeline/grill-sessions/ev9c-producer-refusal-dossier.md`.
4. `specs/ontology.allium`: `QuestionProducerStatus`, `CompetencyQuestionProducer`, evaluation/catalog creation,
   `CloseUnanswerableQuestion`, and `CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest`.
5. `components/ontology/test/ai/obney/orc/ontology/ev9a_producer_fields_regression_test.clj`.
6. Producer-recorded event schema, evaluation command event/result construction, and Question evidence reducer in
   `interface/schemas.clj`, `core/commands.clj`, and `core/read_models.clj`.
7. `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`, DET-E2E-193.

## Accepted RED and frozen inputs

- Ratified spec SHA-256:
  `06d4c4886dbb25f7b2772034b6e4e40e248d92f136ac85e4339a482d28144c41`.
- Generated public/raw Producer tracer SHA-256:
  `ed1ea951196645850127a8194189ad7b46036346a6023869b8258b9489aa0842`.
- Unchecked checklist SHA-256:
  `dda22937f8938c0a10d6fd0174a22da4c90528e3747f9c45a2e0e627feeb4d52`.
- Pre-implementation source hashes:
  - `interface/schemas.clj`: `b1f4ffc296d9ea6ccd4e27820e8b56f860da5679209a2d9798c621079494336f`
  - `core/commands.clj`: `6a38a79667aba5e3c0a8856791493fa93784567d0a13fece84407f9d273aa288`
  - `core/read_models.clj`: `d4ac36b851fac240f4868362ccb974fdd3487ff1e567fd5ee7f1bd8aa147b35d`
  - `interface.clj`: `02347b784d64c7fba37b94c15b507dd3a65aff5945cb2da458d0103a2f13c2a4`
- Focused command:

  ```bash
  clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9a-producer-fields-regression-test 'clojure.test)(let [r (clojure.test/run-tests 'ai.obney.orc.ontology.ev9a-producer-fields-regression-test)] (shutdown-agents) (System/exit (if (clojure.test/successful? r) 0 1)))"
  ```

- Accepted result twice: `1 test / 27 assertions / 5 failures / 0 errors`. The five failures are exactly public key
  set, public value equality, raw event-body key set, raw event-body equality, and explicit key absence. Every other
  identity, recipe, ordering, provenance, frozen digest, and status assertion passes.
- Allium current plan is `915`; diagnostics remain ontology `94 = 89 info + 5 warnings`, all specs
  `168 = 135 info + 33 warnings`, zero errors, and zero analysis findings.

## Exact change

1. Remove the Producer-only `[:refusal-reason [:maybe :string]]` member from the closed
   `:ontology/competency-question-producer-recorded` event schema. Do not change the separate SourcePass refusal
   schema or shared Source-refusal reason vocabulary.
2. Remove `:refusal-reason nil` from both Producer event construction and returned catalog/Producer data in the
   evaluation command.
3. Remove `:refusal-reason (:refusal-reason event)` from the public Producer map projected by Question evidence.
4. Bump `:ontology/evolution-question-evidence` read-model version from `6` to `7`, because replayed public state has
   a deliberately changed exact shape.
5. Do not edit the generated tests, spec, checklist, accounting, or public command signatures.

## TDD cycles

1. Reproduce the accepted `22 pass / 5 fail / 0 error` assertion RED with the unchanged tracer.
2. Remove the field from the closed event schema and command event/result construction; rerun and classify the
   remaining projection failure.
3. Remove it from the Question reducer and bump the projection version; rerun to GREEN.
4. Rerun DET193 twice. Run the four accepted EV9C RecordFailure namespaces and the explicitly enumerated safe EV9B +
   DET188–DET193 aggregate. Do not load the forbidden stale EV9A catalog namespace or a structural superset.
5. Run `allium check specs`, `allium analyse specs`, `/weed` in check mode, `git diff --check`, and a scoped JVM audit.
6. Stop and report. Leave DET193 unchecked and accounting unchanged for main-thread `/inspect-orc`.

## Do NOT touch

- Do not change any SourcePass `refusal-reason`, `source-refused`, `refused-at`, extraction refusal, or REF1/EV7 test.
- Do not remove Producer `failed`; system failure remains durable evidence and blocks automatic unanswerability.
- Do not implement automatic close, human Review closure, another Producer lifecycle, or compatibility output.
- Do not edit or weaken generated DET193, the four accepted EV9C tests, or `specs/*.allium`.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or any structural superset containing it.
- Do not commit, stage, deploy, or clean unrelated dirty files.

## Live QA owned by the orchestrator

The main thread will use `/inspect-orc` to rerun DET193 twice, validate the closed event schema, replay the Question
projection at version 7, confirm raw/public shape equality, search for every remaining Producer-only refusal key,
run the safe aggregate, compare Allium baselines, run `/weed`, check patch hygiene, and verify no orphan JVM. No
browser or hardware path applies to this library-only schema/event/projection slice.

## Dependency rule

This handoff uses the actual tended v1 spec and independently accepted RED. Automatic-close propagation must wait
until this removal passes fresh `/inspect-orc`, then derive tests from the weed-clean completion-only public shape.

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

Repository extension: use `/inspect-orc`; compare exact Allium diagnostics with `specs/COVERAGE.md`; run `/weed` in
check mode; report every generated mock, stub, TODO, or skeleton; confirm no generated test was weakened after RED.
