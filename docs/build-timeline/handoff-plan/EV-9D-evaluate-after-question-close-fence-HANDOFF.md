# EV-9D Evaluate-after-Question-close fence handoff

**Scope:** implement only DET-E2E-220's atomic fence for
`rule-failure.EvaluateCompetencyQuestion.3`. Once either authorized Review or
automatic Close makes a Question unanswerable, neither a fresh Evaluation nor
an Evaluation selected from a stale open snapshot may append.

This fresh-context brief was written after the public tracer reached a stable
assertion RED. It is the repository's custom per-slice implementation handoff,
not the vendored whole-conversation `handoff` skill.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `specs/ontology.allium`: `EvaluateCompetencyQuestion`, especially the
   `question.answerable_by_landed_graph != false` guard, plus both closure rules.
3. `docs/build-timeline/issues/ontology-evolution-contract/EV-9D-authorized-question-review-closure.md`
   and DET-E2E-219/220 in `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`.
4. Frozen tracer
   `components/ontology/test/ai/obney/orc/ontology/ev9d_evaluation_after_question_close_fence_regression_test.clj`.
5. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`:
   `producer-frontier-initial-snapshot-types`,
   `question-completion-fingerprint`, and the full
   `reconcile-competency-question-evaluation` command, including its initial
   snapshot, ordinary guard, policy seam, and CAS.
6. The accepted automatic-Close and Review event constructors and reducers in
   `core/commands.clj` and `core/read_models.clj`.
7. Accepted focused EV-9A evaluation tests/helpers, DET208 Review success,
   DET196 automatic Close success, and DET219's exact closure-coordinate repair.
   Never run the forbidden EV-9A catalog contract or a structural superset.

## Accepted RED and frozen inputs

- DET-E2E-220 SHA-256:
  `b78f715c725e2e36ddedd4283d5fe09dd3d1c4aecb7cae163a69060ef92a2364`.
- `core/commands.clj` SHA-256:
  `13cd9d5563dccae744bdd5ef196b18cc42910dab9747c5ff1256a44bc8fabbbe`.
- `specs/ontology.allium` SHA-256:
  `8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`.
- Stable result: `1 test / 40 assertions / 33 pass / 7 fail / 0 errors`.
- Direct post-Review Evaluate already conflicts before policy or append seam.
- The open equivalent control succeeds with exactly one Evaluation, one
  frontier, one catalog, and four Producers.
- The stale Evaluate pauses after lawful policy selection at
  `:ontology/before-competency-question-evaluation-append!`. Review then closes
  the exact Question. Releasing Evaluate incorrectly succeeds and changes all
  seven owned assertions: anomaly, stable state, returned events, Evaluation,
  frontier, catalog, and Producers.
- Root cause: the ordinary projected guard is correct, but the append-time CAS
  coordinate does not include either immutable Question-closure fact. Its
  `question-completion-fingerprint` currently tracks only
  `:ontology/competency-question-intervention-completed`.
- Automatic Close is a reachable concurrent closure path. Do not assume its
  Intervention completion always occurs after Evaluate selection: all required
  completions can already exist while the Question is still open and a delayed
  automatic Close lands during policy work. Therefore the automatic-Close fact
  itself must participate in the answerability coordinate.
- `/weed` classification: code bug; spec and harness are correct.
- Acceptance accounting remains EV-9D `19 / 17 / 2`, EV-9 `106 / 99 / 7` until
  implementation and fresh inspection.

The test runner exits zero despite assertion failures. Judge the printed
summary.

## Exact change

1. Preserve the existing direct projected-answerability guard and all frontier,
   terminal, completion, replay, settlement, and CAS checks.
2. Extend Evaluate's immutable initial snapshot and CAS coordinate as needed so
   it reads both exact closure event types:
   - `:ontology/competency-question-unanswerable-review-decision-recorded`
   - `:ontology/competency-question-unanswerable-recorded`
3. Capture an ordered immutable answerability/closure fingerprint for the exact
   submitted `run-id` and `question-id` before policy work. At CAS, reconstruct
   the same fingerprint from the CAS events and require byte-for-value equality.
   A Review or automatic Close that lands between selection and append must
   change the fingerprint and reject the whole append atomically.
4. It is acceptable to expand/rename `question-completion-fingerprint` into one
   exact Question-state fingerprint, provided the existing Intervention-
   completion behavior is preserved. Do not drop its ordering, event identity,
   or timestamp-independent comparison.
5. Scope precisely. Closure in an unrelated run, a sibling Question, or another
   tenant must not make the candidate lose CAS. Multiple target closure facts
   must fail closed through fingerprint change.
6. On CAS loss, return the existing conflict contract and append no Evaluation,
   frontier, catalog, Producer, exclusion, or transaction. Preserve all raw,
   live/list/run-nested/rebuilt/frontier/catalog/reservation/tick state.
7. Do not change public wrappers, schemas, event bodies/tags, reducers, Review,
   automatic Close, or the frozen tracer.

## TDD cycles — one vertical cycle at a time

1. Reproduce the frozen RED and hash:

   ```bash
   clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9d-evaluation-after-question-close-fence-regression-test)(clojure.test/run-tests 'ai.obney.orc.ontology.ev9d-evaluation-after-question-close-fence-regression-test)(shutdown-agents)"
   ```

   Require `1 / 40`, `33 pass / 7 fail / 0 errors`.
2. Add only the exact closure types/fingerprint to initial selection and CAS.
   Rerun DET220 unchanged to `1 / 40` green twice in fresh JVMs.
3. Add a temporary or durable no-credit public automatic-Close stale race:
   establish all lawful Close prerequisites while still open, pause Evaluate
   after policy, invoke real public Close, then release Evaluate. The Close must
   land and stale Evaluate must lose CAS with no result append. Do not use a
   bare event or private selector.
4. Test unrelated same-run sibling Question, unrelated run, and cross-tenant
   closures between selection and append; target Evaluate must still succeed.
5. Reversibly remove the Review arm: DET220 must return to exactly seven
   failures. Remove the automatic-Close arm: the public Close race must fail.
   Widen the coordinate tenant-globally: an unrelated closure control must fail.
   Restore production byte-exact except for the intended exact fence.
6. Rerun bounded explicit evaluation, Review, automatic-Close, and DET219
   namespaces. Never run `ev9a_run_owned_question_catalog_contract_test.clj`
   or a structural superset.
7. Run `/weed` check mode, `allium check specs`, `allium analyse specs`,
   `git diff --check`, hashes, and scoped JVM audit. Preserve the warning-bearing
   baselines: ontology `94 = 89 info + 5 warnings`, all specs
   `168 = 135 info + 33 warnings`, zero errors/findings.
8. Stop. Leave DET220 unchecked and accounting unchanged for independent
   `/inspect-orc`.

## Do NOT touch

- Do not edit `specs/*.allium`, DET220, checklist/accounting docs, prior tests,
  schemas, reducers, public interfaces, or unrelated dirty files.
- Do not weaken, narrow, skip, delete, or over-mock the generated test.
- Do not rely on another pre-check, a mutable projection/cache, timestamps,
  in-process locks, retry, or automatic-Close's Intervention completion as a
  substitute for tracking the immutable closure fact itself.
- Do not use tenant-global closure rejection; match exact run and Question.
- Do not add reflection, dynamic resolution, generic message matching, sleeps,
  bare appends, test-only branches, mocks, stubs, TODOs, skeletons, fallbacks,
  placeholders, or sentinels.
- Do not implement or claim Start fencing, automatic-Close success, Review
  success, other Evaluate guards, or `CloseUnanswerableQuestion.9`.
- Do not commit, stage, deploy, clean, remove, or revert unrelated work.

## Orchestrator live QA and adversarial inspection

Fresh `/inspect-orc` will rerun DET220 twice, reproduce the seven-failure Review
mutation, execute a real public delayed automatic-Close race, and attack exact
run/Question/tenant scoping with sibling and unrelated controls. It will verify
the initial and CAS type sets, ordered closure fingerprint, preservation of all
existing fingerprints, direct rejection ordering, result/transaction absence,
and projection rebuild equality. It will rerun a bounded explicit surface,
`/weed`, Allium diagnostics, patch hygiene, hashes, and JVM audit.

No browser, network, model, or hardware path applies. Live QA is the public ORC
boundary over real in-memory Grain v3. Postgres compatibility comes from the
same tenant-scoped v3 read/append/CAS protocol; no live Postgres claim is made.

## Dependency rule

Do not pre-write the final automatic-Close-after-close handoff. Propagate it
only after DET220 is implemented and independently inspected using the actual
landed closure fingerprint. EV-9I stays blocked until that final EV-9D fence is
accepted.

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

Repository extension: use `/inspect-orc`; independently compare Allium checks
with `specs/COVERAGE.md`; run `/weed` in check mode; preserve
`1 obligation, M covered, K uncovered` and reasons for every uncovered item or
generated mock/stub/TODO/skeleton; confirm DET220 and `specs/*.allium` remained
unchanged after RED.
