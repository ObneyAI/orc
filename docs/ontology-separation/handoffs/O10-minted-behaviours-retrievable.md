# Handoff: ORC slice O10 (a behaviour an agent mints is found by description search)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o10`, branch `slice/o10-minted-behaviours-retrievable`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours, except reading (never editing) the main baseline below. This brief is self-contained.

## The defect (observed live)
`det-e2e-102` (`components/orc-service/test/ai/obney/orc/orc_service/real_llm_adaptive_loop_e2e_test.clj`):
- A live researcher calls the sandbox's `mint-behavior!`.
- The mint is recorded (`:classification/behavioral-subtree-minted`), and `get-description` of the minted behaviour returns its summary.
- But `search-descriptions` with `:granularity :behavioral-subtree` returns `[]`, even after a 60-second wait. So `classify-behaviors` finds no candidate, and a later researcher never sees the behaviour.

On main (`bc8cbe90c`) this test passed. Agent-minted behaviours were never exercised live in the separation's parity runs. So this is very likely a separation regression, and it must be found to its root cause.

## Leads, unverified
- **Granularity mismatch.** Description search builds each row from the hit's URI (`logic/learning-target-ref` in `description-row`, `components/ontology-service/src/ai/obney/orc/ontology/core/queries.clj`) and filters rows by granularity (`granularity-name`). If a minted behaviour lives under a URI that maps to `:tree-fingerprint` (or anything but `:behavioral-subtree`), the filter drops it.
- **The index covers only some targets.** The index definition (`logic/description-index-definition`) covers the `[:attributes :living-description :summary]` of class `learning/target-class`. Check whether a minted behaviour's concept is of that class or a subclass the index counts, and whether its description attribute has that path.
- **The mint path differs from the classification commit.** The sandbox `mint-behavior!` path (orc-service RLM sandbox, then the mint command) may write the behaviour differently from the researcher classification commit, which the existing E15 and newborn-reach tests (`rs7_newborn_reach_test`) cover.

## What to do
1. **Reproduce deterministically, without a live model.** Drive what the sandbox's `mint-behavior!` does: the same command and body. Find its code in the orc-service sandbox and follow it. Then call `search-descriptions` with `:granularity :behavioral-subtree` on the minted summary text. The new test must be red on this branch.
2. **Run the same reproduction on main**, read-only, in the existing worktree `/Users/darylroberts/Desktop/Code/orc-main-baseline` (`bc8cbe90c`). Put the script in a temporary directory outside that worktree and run it with that worktree's classpath, so you change nothing there. Report whether main finds the behaviour, and how, meaning which granularity and which document.
3. **Find the root cause:** where the branch's path diverges from main's, with file:line. Fix it so the minted behaviour is found by description search exactly as on main: the same granularity in the row, the same document metadata. Keep the learning ontology's decided shape (`docs/ontology-separation/DECISIONS.md`, D2 and D12). If the fix needs a decision, stop and report.
4. Check whether behaviours minted by the researcher classification commit and by harvest are affected too, and cover each path with a test.
5. **Live:** run `det-e2e-102` once with `ORC_OPENROUTER_E2E_TESTS=true`, if `OPENROUTER_API_KEY` is set. Report every assertion's outcome, including whether the reranker answered or fell back.

## Runs (focused only)
- Your new tests, `rs7-newborn-reach-test`, `r05c-mint-behavior-sandbox-test`, `r05c-minting-affordance-test`, `learning-description-search-test`, `search-descriptions-shape-test` and `classifier-test`, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees (the main baseline is read-only), existing tests (report a conflict instead).

## Report back
1. The reproduction on the branch and on main, with outputs.
2. The root cause, with file:line.
3. The diff.
4. Red, then green, with outputs.
5. The live run.
6. Lint output.
7. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
