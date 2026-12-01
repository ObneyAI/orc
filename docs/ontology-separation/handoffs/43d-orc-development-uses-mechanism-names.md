# Handoff: ORC slice 43d (development code uses the mechanism names)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Goal
ORC's learning events and commands moved from `:ontology/*` names to the names of the mechanisms that own them: `:living-description/*`, `:classification/*` and `:harvest/*`.
- New writes use the new names.
- History recorded under the legacy names stays readable: every event-type filter is built from the alias table, so it matches both names.
- `scripts/lint_legacy_ontology_names.bb` refuses a mapped legacy name written as a literal. Today it reads only `components/*/src` and `bases/*/src`.

The `development/` scripts were left out. They still filter the store on legacy names, for example `{:types #{:ontology/task-classified}}` in `development/src/rs6_specialisation_sweep.clj`. Since the rename, new history carries the new names, so these scripts find nothing and say nothing.

**The change:**
1. **The lint reads development code.** It checks `development/src/**` and the code under `development/bench/` (for example `development/bench/runner.clj`). It does not check recorded results under `development/bench/ood-stress-results/`: they are data, recorded under the names of their time, and stay as they are. Choose how the lint selects these files; the test below states what must hold.
2. **Every finding in development code is fixed:**
   - a filter or comparison over stored events or read models uses the public alias helpers in `ai.obney.orc.orc-service.interface`, so it matches old and new history:
     - `(orc/name-types :classification/task-classified ...)` for every event-type set
     - `orc/same-name?` to compare a name
     - `orc/canonical-name` to map a name
   - a command a script sends uses the new command name;
   - keep each script's behaviour otherwise unchanged.

The legacy-name findings in development code today (from the lint's own matcher):

| File | Findings |
|---|---|
| `development/src/rs6_specialisation_sweep.clj` | 16 |
| `development/src/c_loop_1_live_verify.clj` | 12 |
| `development/src/gap3_loop_live_verify.clj` | 12 |
| `development/src/rs7_traffic_sweep.clj` | 10 |
| `development/src/gap3_live_verify.clj` | 8 |
| `development/src/c_loop_2_live_verify.clj` | 5 |
| `development/src/c_loop_3_live_verify.clj` | 4 |
| `development/src/gap6_live_verify.clj` | 3 |
| `development/src/rs6_usefulness_bench.clj` | 3 |
| `development/src/c2d_ood_specialized_seeds_experiment.clj` | 2 |
| `development/bench/runner.clj` | 1 |

## What exists (written by the orchestrator, do not edit)
`scripts/tests/lint_legacy_ontology_names_test.bb` has a new test, `development-code-is-checked-and-recorded-results-are-not`: the lint's file list includes `development/src/rs6_specialisation_sweep.clj` and `development/bench/runner.clj`, and nothing under `development/bench/ood-stress-results/`. It is red. When it is green, the existing `the-source-tree-is-clean` turns red on the findings above, until step 2 is done.

## TDD
1. Run `bb scripts/tests/lint_legacy_ontology_names_test.bb`: see the new test red.
2. Make the lint read development code: the new test green, `the-source-tree-is-clean` red.
3. Fix the findings file by file until `the-source-tree-is-clean` is green.

## Runs
- `bb scripts/tests/lint_legacy_ontology_names_test.bb` (all green).
- `./scripts/lint.sh` (exit 0).
- `python3 -m unittest scripts.tests.pre_commit_test` (its fixture repository copies this lint).
- **Load check:** one JVM, `clojure -M:dev:test` with a small script under the worktree that requires every development namespace you changed, then exits. Each must load. Do not run the scripts' live experiments; they call real models.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
`specs/**`, `docs/ontology-separation/**`, `development/bench/ood-stress-results/**`, the orchestrator's test, the library checkout, other repositories.

## Report back
1. Files changed, and how the lint selects development code.
2. For each changed script: which filters now use `orc/name-types` (or `same-name?` / `canonical-name`) and which commands now use new names.
3. Outputs of every run, red to green.
4. Any script that already did not load before your change, or that reads a name the alias table does not map. Report it; do not delete it.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
