# Handoff: ORC slice O2 (`get-description` reads only the target)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o2`, branch `slice/o2-description-point-read`. Do not commit; do not use `git stash`. Other agents run in other worktrees on this machine at the same time; touch nothing outside yours. This brief is self-contained.

## Why
`ai.obney.orc.ontology.interface/get-description` is ORC's hottest learning read: R-Inject, the researcher sandbox and the classifier's candidates all use it.
- It calls `read-models/learning-current-description` (`components/ontology-service/src/ai/obney/orc/ontology/core/read_models.clj`). That calls `learning-description`, which calls `read-representation`.
- `read-representation` reads the target concept, its claim relationships, and every claim concept, in one batch read.
- `learning-current-description` then keeps only `:current`. That comes from the target concept's stored `:living-description` attribute (`logic/representation->description`). The claims are read and thrown away.

## The change
- `learning-current-description` reads only the target concept: one library point read, `ai.obney.ontology.interface/get-concept-by-uri` on the learning ontology, at `logic/learning-target-uri`.
- It returns the same value as today. The `:living-description` attribute when the target exists and holds one (as `representation->description` decides: no description for a minimal target), and nil otherwise.
- `learning-description` (with claims) and every other reader are unchanged.
- Keep each library call through the public interface, with no private requires (the lint enforces it).

## Tests (you write them, red first)
In `components/ontology-service/test/ai/obney/orc/ontology/learning_read_path_test.clj` (or a new `learning_description_point_read_test.clj`), using that file's real-command fixtures:
- A `get-description` of a claim-backed target makes exactly one library point read and no `get-relationships` or `get-concepts` call (count them with `with-redefs` on the `ai.obney.ontology.interface` vars, as `learning_live_path_test.clj` does). Run it red first.
- It returns exactly what `(:current (learning-description …))` returns, for:
  - a claim-backed target;
  - a wholesale target;
  - a minimal target (created by a link or a mint, with no description);
  - a missing target.

## Runs (focused only)
- `clojure -M:dev:test` with a small runner script, in a temporary directory you delete afterwards. Run:
  - your test namespace
  - `learning-read-path-test`
  - `learning-representation-test`
  - `learning-live-path-test`
  - `r-inject-classifier-context-test` (orc-service)
  - `separation-goldens-test`
- `./scripts/lint.sh` (check its exit code itself, not a piped tail).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees.

## Report back
1. The diff.
2. Red, then green, with outputs.
3. Lint output.
4. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
