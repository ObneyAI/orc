# Handoff: ORC slice O6 (remove the exact-token shortcut from behaviour classification)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o6`, branch `slice/o6-remove-exact-token`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## The decision (decision 5)
`classify-behaviors` (`components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`, around `exact-token-candidate`, lines 8472–8500) has a shortcut. When the reranker falls back (`rerank-fallback?`), and every task-signature word of three or more characters appears in one candidate's content, it returns `:matched` with confidence 1.0 and `:rerank-source :exact-token-fallback`.

**Remove it.** On a reranker fallback, behaviour classification reports uncertainty, as the code's own default branch does: the top candidates as context only, `:rerank-fallback? true`, no confident match. Remove the regex tokenizing and the subset check with it. Nothing else in classification changes.

## Tests
- `components/ontology-service/test/ai/obney/orc/ontology/el3_three_state_outcome_test.clj`, `classify-behaviors-exact-token-identity-survives-reranker-fallback`, pins the shortcut. Replace it, red first, with a test that the same input (full token coverage, reranker fallback) gives the fallback outcome: no `:matched`, `:rerank-fallback? true`, and no candidate claiming confidence 1.0 from string containment. Keep the rest of the file.
- `components/orc-service/test/ai/obney/orc/orc_service/real_llm_adaptive_loop_e2e_test.clj`, `det-e2e-102-real-llm-mint-index-retrieve-and-reuse`. A live model mints a behaviour whose summary starts with a sentinel. The test then expects `classify-behaviors` to match it with confidence 0.6 or higher. When the reranker falls back, only the shortcut produced that match. Change the test so it proves what it means to prove, without relying on string containment:
  - **Retrieval:** after the mint, `search-descriptions` for the signature ranks the minted behaviour first among behavioural candidates.
  - **Classification:** when the reranker answers, the match comes from the reranker (no `:rerank-source :exact-token-fallback`; the field is gone anyway). When the reranker falls back, the test fails with a clear message naming the fallback, never passes silently.
  - The rest of the test (mint audits, injection of the description into a later run) stays.

## Runs
- Focused: `el3-three-state-outcome-test`, `r05b-classify-behaviors-test`, `classifier-test`, `classifier-retrieval-failure-test`, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- Live: run `det-e2e-102` once if an OpenRouter key is available in the environment (`live/with-real-openrouter`). Report the outcome faithfully, including a reranker fallback if one happens. If no key is available, say so; do not fake it.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees.

## Report back
1. The diff.
2. Red, then green, with outputs.
3. The live run's outcome, or why it did not run.
4. Lint output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
