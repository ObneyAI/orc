# EV-9D Start-after-Question-close fence handoff

**Scope:** implement only DET-E2E-219's atomic fence for
`rule-failure.StartCompetencyQuestionIntervention.3`. A Question whose durable
`answerable-by-landed-graph` state becomes `false` must reject both a newly
selected Intervention Start and a Start that selected lawful open state before
either Review or automatic Close landed.

This fresh-context brief was written only after propagation reached a stable
assertion RED against the real public API. It is the repository's custom
per-slice implementation handoff, not the vendored whole-conversation
`handoff` skill.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `specs/ontology.allium`: `StartCompetencyQuestionIntervention`, especially
   `question.answerable_by_landed_graph != false`, and the Review and automatic
   Close rules that can make that state false.
3. `docs/build-timeline/issues/ontology-evolution-contract/EV-9D-authorized-question-review-closure.md`
   and DET-E2E-218/219 in `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`.
4. The frozen tracer
   `components/ontology/test/ai/obney/orc/ontology/ev9d_intervention_start_after_question_close_fence_regression_test.clj`.
5. `components/ontology/src/ai/obney/orc/ontology/interface.clj`:
   `start-competency-question-intervention!` and
   `declare-competency-question-unanswerable!`.
6. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`: the full
   Intervention Start handler and CAS at the current lines around 3702-3759;
   then the Review and automatic Close event construction and CAS logic.
7. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`: both
   reducers that project `:answerable-by-landed-graph false`.
8. The accepted EV-9B Start success/integrity tests, DET-E2E-208 Review success,
   and DET-E2E-196 automatic Close success. Reuse their public contracts; do
   not run the forbidden EV-9A catalog contract or a structural superset.

## Accepted RED and frozen inputs

- DET-E2E-219 SHA-256:
  `ce14b498dab66d18dbf7aaf94041ae94b5be505242bc1f8ed73f82d15b5f456a`.
- Production/context SHA-256:
  - `core/commands.clj`:
    `4c21b85319ebed6a407f6de737d062ac7904c2b4663720a71f2ebe0489aac0cc`
  - `specs/ontology.allium`:
    `8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`
- Stable focused result: `1 test / 86 assertions / 81 pass / 5 fail / 0 errors`.
- The direct post-Review Start is already correct: it conflicts before the
  injected append seam or clock and preserves all state.
- The defect is isolated to a stale Start. The test pauses Start in
  `:ontology/before-intervention-start-append!` after it selected an open,
  otherwise-lawful Question. Authorized Review then closes that Question.
  Releasing Start incorrectly appends one
  `:ontology/competency-question-intervention-started` plus a transaction,
  creates an Intervention, claims its Producer, and changes raw, live, list,
  run-nested, rebuilt, catalog, and Producer views.
- Root cause: the Start CAS `:types` omits both
  `:ontology/competency-question-unanswerable-review-decision-recorded` and
  `:ontology/competency-question-unanswerable-recorded`; its predicate never
  rechecks that the exact run-owned Question is still open.
- `/weed` classifies this as a code bug, not a spec or harness bug. The ordinary
  pre-selection guard is correct but is not atomic with append.
- Exact obligation accounting remains `1 obligation, 0 accepted, 1 pending`
  until implementation and fresh inspection. EV-9D remains `19 / 16 / 3` and
  EV-9 remains `106 / 98 / 8`.

The Clojure runner exits zero even when assertions fail. Judge the printed
summary, not process status.

## Exact change

1. Keep the existing Start selection and ordinary direct closed-Question guard
   unchanged.
2. Add both closure event types to the Start command's tenant-scoped v3 CAS
   `:types` set:
   - `:ontology/competency-question-unanswerable-review-decision-recorded`
   - `:ontology/competency-question-unanswerable-recorded`
3. In the same CAS predicate, reject when any selected closure fact belongs to
   the exact submitted `run-id` and `question-id`. Use immutable event fields,
   not a mutable cache/projection, timestamps, or in-process locking.
4. Scope the predicate exactly. A closure in an unrelated run or Question must
   not make this Start lose CAS. Both Review and automatic Close of the target
   Question must make it lose CAS.
5. Preserve all existing Start CAS checks: exact running focal child, latest
   Evaluation, exact Producer, running run, and unique Intervention,
   reservation, trace, and Producer use.
6. Preserve the public anomaly/result contract. A stale target closure must
   return the existing eligibility conflict, append no domain event or
   transaction, allocate no second timestamp, and leave every projection and
   reservation/tick view unchanged.
7. Do not change Review, automatic Close, reducers, schemas, public wrappers,
   or the frozen tracer. This is a CAS dependency repair only.

## TDD cycles — one vertical cycle at a time

1. Reproduce the frozen RED without editing the test:

   ```bash
   clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9d-intervention-start-after-question-close-fence-regression-test)(clojure.test/run-tests 'ai.obney.orc.ontology.ev9d-intervention-start-after-question-close-fence-regression-test)(shutdown-agents)"
   ```

   Require `1 / 86`, `81 pass / 5 fail / 0 errors`, and the frozen hash.
2. Add the two closure types to the Start CAS coordinate and the smallest exact
   run/Question closure predicate. Rerun DET219. Require `1 / 86` green twice in
   fresh JVMs without changing the test.
3. Add a temporary public stale-race probe for automatic Close using the
   accepted DET196 journey or its public fixture. It must also lose CAS without
   append. Keep it durable only if it is focused and deterministic; otherwise
   remove it after proof. Do not award another obligation.
4. Add an unrelated-closure sensitivity probe. Close another run/Question
   between selection and append; the target Start must still succeed. This
   rules out a tenant-wide false fence.
5. Reversibly remove only one closure event type/predicate arm at a time.
   Review closure must restore the accepted five DET219 failures when its arm is
   absent; the automatic-Close probe must fail when its arm is absent. Restore
   production byte-exact except for the intended two-source fence.
6. Rerun the bounded Start surface explicitly, DET208 Review success, and the
   focused automatic-Close success contract as safe. Never run
   `ev9a_run_owned_question_catalog_contract_test.clj` or a structural
   superset containing it.
7. Run `allium check specs`, `allium analyse specs`, `/weed` in check mode,
   `git diff --check`, hashes, and scoped JVM audit. Compare with the
   warning-bearing COVERAGE baseline: ontology `94 = 89 info + 5 warnings`, all
   specs `168 = 135 info + 33 warnings`, zero errors and zero findings.
8. Stop and report. Leave DET219 unchecked and accounting unchanged for a fresh
   main-thread `/inspect-orc` pass.

## Do NOT touch

- Do not edit `specs/*.allium`, DET219, the checklist, COVERAGE, issues, prior
  handoffs, schemas, reducers, event bodies/tags, public wrappers, or unrelated
  dirty files during implementation.
- Do not weaken, delete, skip, over-mock, or narrow the generated test.
- Do not add a second pre-check and call it atomic; the fix belongs in Grain's
  append CAS coordinate and predicate.
- Do not use a tenant-global closure rejection. Match the exact run and
  Question so unrelated closure remains non-interfering.
- Do not add retries, sleeps, timestamp ordering, mutable cache authority,
  in-process locks, reflection, dynamic resolution, generic message matching,
  bare appends, test-only production branches, mocks, stubs, TODOs, skeletons,
  fallbacks, placeholders, or sentinels.
- Do not implement or claim the later Evaluate-after-close or
  automatic-Close-after-close obligations. DET219 owns only Start failure `.3`.
- Do not commit, stage, deploy, clean, remove, or revert unrelated work.

## Orchestrator live QA and adversarial inspection

Fresh `/inspect-orc` will independently rerun DET219 twice, re-read the CAS,
reproduce the Review stale race, and verify the immutable closure types and
exact run/Question predicate. It will attack unrelated-run and unrelated-
Question non-interference, automatic-Close stale selection, both one-arm
mutations, direct post-close rejection ordering, exact event/transaction counts,
and raw/live/list/run-nested/rebuilt/catalog/Producer/reservation/tick
preservation. It will rerun a bounded explicit Start/Review/Close surface,
`/weed`, Allium diagnostics, patch hygiene, hashes, and JVM audit.

No browser, model, network, or hardware path applies. Live QA is the public ORC
boundary over real in-memory Grain v3. Postgres compatibility is preserved by
using the tenant-scoped v3 CAS protocol; this slice does not claim a live
Postgres execution.

## Dependency rule

Do not pre-write the Evaluate or automatic-Close fence handoff. Propagate each
only after DET219 lands and passes fresh `/inspect-orc`, using the actual CAS
signatures and event coordinate produced here. EV-9I remains blocked until all
three post-close fences are accepted.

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

Repository extension: use `/inspect-orc`; independently compare `allium check`
and `allium analyse` with `specs/COVERAGE.md`; run `/weed` in check mode;
preserve `1 obligation, M covered, K uncovered` with a reason for every
uncovered obligation and every generated mock, stub, TODO, or skeleton; confirm
the frozen test and `specs/*.allium` did not change after RED.
