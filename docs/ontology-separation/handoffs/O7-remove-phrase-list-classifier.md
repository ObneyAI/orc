# Handoff: ORC slice O7 (remove the phrase-list failure classifier)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o7`, branch `slice/o7-remove-phrase-classifier`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## The decision (decision 7)
ORC classifies judge feedback into failure subtypes by matching hard-coded phrase lists. That code has no production caller since the automatic evaluation feeder was retired. **Remove it:**
- `subtype-indicators`, `score-indicator-match` (if only it uses it), `find-specific-subtype`;
- `classifier-classify-evaluation`, `interface-classify-evaluation` and the batch `classify-trace-evaluations` in `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`;
- `classify-evaluation` and `classify-trace-evaluations` on `components/ontology-service/src/ai/obney/orc/ontology/interface.clj`, and any capability or registry entry that names them;
- `static-ontology-get-narrower-concepts`, used only by `find-specific-subtype`;
- any helper that only these use (the dimension-to-failure maps included, if nothing else uses them).

**Keep:**
- the static failure, success and problem concepts;
- `get-static-concepts`, `get-static-concept-by-uri`, `static-ontology-get-concept-by-uri` (used by the `:ontology/get-concept` query fallback);
- everything any non-test code uses.

Grep every name across `components/*/src`, `bases/*/src` and `development/src` before deleting it. If something has a production caller, keep it and report it.

## Tests
Remove the tests that pin only the removed code:
- in `components/ontology-service/test/ai/obney/orc/ontology/core_test.clj`, the `test-classify-evaluation-*` tests;
- in `rr32_no_trace_evaluated_feeder_test.clj`, the classify-evaluation and dimension-dictionary tests, if the dictionary goes;
- in `components/evaluation-service/test/ai/obney/orc/evaluation/rr30_default_judge_dimensions_test.clj`, the assertion around line 434 that calls `ontology/classify-evaluation`. Keep the rest of that test.

Add one test, red first: the ontology interface no longer exposes `classify-evaluation` or `classify-trace-evaluations` (resolve the vars by name and assert they are absent). Keep every other test.

## Runs (focused only)
- Through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards:
  - `core-test`
  - `rr32-no-trace-evaluated-feeder-test`
  - `rr30-default-judge-dimensions-test`
  - your new test
  - every test namespace that requires the ontology interface and could reference a removed name (grep, then list what you ran)
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees.

## Report back
1. The diff.
2. The grep evidence for every removed name.
3. Red, then green, with outputs.
4. Lint output.
5. Anything kept because it has a production caller.
6. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
