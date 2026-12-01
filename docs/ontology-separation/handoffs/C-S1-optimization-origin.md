# Handoff: consolidation port S1 (runs carry an optimization origin)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-port-s1`, branch `port/s1-optimization-origin`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The consolidation redesign is being ported from branch `feat/gepa-as-trees` (commit `22cf12469`, readable here with `git show <sha>:<path>`) onto this branch. One of its rules: work done for an optimization never counts toward learning and is never assessed automatically. That needs a run to carry an **optimization origin**, recorded when it starts and inherited by its child runs. This branch already has the same mechanism for assessments (`assessment-origin`).

The spec text is tended:
- `specs/orc-service.allium`, contract `RunOrigin`, `OriginIsRecordedAndInherited`: recorded at start, inherited, read back from the recorded start, never from process memory.
- `specs/evaluation.allium`, `OptimizationWorkIsNotAutoAssessed`.
- `specs/gepa.allium`, `OptimizationRunsCarryTheirOrigin`.

## The change
1. **The engine half of `b48a3b051` (LD-1).** Read `git diff b48a3b051^1 b48a3b051 -- components/orc-service components/evaluation-service`. It adds:
   - a run option `:optimization-origin {:optimization-id uuid}`, recorded on the run's start event and inherited by child runs (`inherit-optimization-origin` in orc-service `core/read_models.clj`, `core/commands.clj`, `interface.clj`, `interface/projections.clj`);
   - a reader, `orc/optimization-origin`;
   - in evaluation-service `core/todo_processors.clj`, skipping assessment and learning-judge work under it, as under an assessment.
2. **The fix in `22cf12469`:** a run's origin is read from its start event, so a context without a read-model cache can resolve it. Read `git show 22cf12469`.
3. **The origin-window parts of `29cb741b2`** that live in orc-service or evaluation-service (`git diff 29cb741b2^1 29cb741b2 --stat`, then the hunks). The ontology-service parts of that merge belong to a later slice; list them in your report and do not port them.
4. **New code for this branch's GEPA (no source to port).** The source's producer (`66097d583`) was written for a different GEPA runtime. On this branch, GEPA runs workflows at three sites: `components/gepa-service/src/ai/obney/orc/gepa/core/logic.clj` (the `sheet/execute` call), and `core/todo_processors.clj` (the `:sheet/tick-tree` run and `execute-workflow-with-instructions`). Find them with grep, since line numbers drift. Each must start its runs with `:optimization-origin {:optimization-id <the optimization's id>}`.

Before porting, confirm that `inherit-optimization-origin` covers the same child-run paths that assessment origin propagation covers on this branch (grep `assessment-origin` in orc-service `core/todo_processors.clj`). Report any path one covers and the other does not.

Keep event and command names as this branch spells them; `components/orc-service/src/ai/obney/orc/orc_service/core/names.clj` lists the renames. On this branch the learning switch is `:evaluation/learning-judges-enabled`, and the evaluation guard is `queries/learning-judges-enabled?`.

## Tests (red first)
- Port orc-service `optimization_origin_test.clj` and evaluation `optimization_origin_test.clj` from `b48a3b051`, plus any origin tests from `29cb741b2` and `22cf12469` that touch orc-service or evaluation.
- New: a GEPA test proving that each of the three run sites starts its run with the optimization's origin, and that a child run inherits it.
- Existing suites stay green, unchanged: the evaluation suites that cover assessment-origin skipping (grep `assessment-origin` under `components/evaluation-service/test`), and the gepa-service tests that run optimizations (grep `sheet/execute` under `components/gepa-service/test`).

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, `components/ontology-service/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back
1. The diff, and each hunk you adapted, with the reason.
2. The child-run coverage comparison.
3. Red, then green, with outputs.
4. Lint output.
5. The ontology-service parts of `29cb741b2`, listed.
6. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
