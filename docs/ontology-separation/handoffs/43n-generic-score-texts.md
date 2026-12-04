# Handoff: library slice 43n (a generic `score-texts` over any late-interaction model)

You are a fresh implementation agent in the **ontology library** (`ai.obney/ontology`). Worktree: `/Users/darylroberts/Desktop/Code/ontology-sep-43n`, branch `slice/43n-score-texts`. Do not commit; do not use `git stash`. Other agents run in other worktrees on this machine at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The ColBERT companion has `score-texts` (`companions/colbert/src/ai/obney/ontology/colbert.clj:497`). It scores texts against a query with any `LateInteractionModel`: encode the query once, the texts in one `encode-documents` call, and score each by `li/score`. Nothing in it is ColBERT-specific. A host that needs it for another model, as ORC's domain penalty does, copies it. The protocol's `encode-query` docstring (`src/ai/obney/ontology/late_interaction.clj`) promises only `:rows`, but the companion returns a truncation report under `:truncation` and hosts read it.

## The change
1. **Add `score-texts` to the core's `ai.obney.ontology.late-interaction` namespace:** `(score-texts model query texts)`.
   - It returns `{:scores [double ...]}`, aligned with `texts`, plus `:truncation` holding the query encoding's report when the encoding carries one.
   - The query is encoded once, and the texts in one `encode-documents` call. An empty `texts` gives `{:scores []}` and still encodes nothing for the documents.
2. **Document the optional truncation report on `encode-query`:** `{:query-token-count :maximum-query-tokens :truncated? :discarded-token-count}`, as the ColBERT companion fills it. A model without one returns only `:rows`.
3. **The companion's `score-texts` delegates to the core function**, with identical results. Its existing tests prove it.
4. **`docs/usage.md`** shows the core function. The companion's section points to it.

**Constraints:** no host vocabulary (P2); nothing else changes.

## Tests (you write them, red first)
`test/ai/obney/ontology/late_interaction_score_texts_test.clj`, with a docstring ending "Derived from LateInteractionIndexes." (or the spec block that names late-interaction scoring; grep `specs/ontology.allium`). Use a fake `LateInteractionModel` defined in the test:
- scores equal `li/score` of each text, in order;
- one query encoding and one document encoding per call (count them);
- the truncation report passes through when the encoding has one, and is absent when it does not;
- empty texts.

Run them red before implementing, and keep the output.

## Runs (focused only)
- `clojure -M:test` for the new test and `ai.obney.ontology.late-interaction-score-test`.
- `(cd companions/colbert && clojure -M:test)`, the companion's whole suite.
- `./scripts/lint.sh` (check its exit code) and `python3 scripts/check_obligations.py`.
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `specs/test-coverage.json`, any `.allium` file, existing tests, Grain, other repositories or worktrees.

## Report back
1. The diff.
2. Red, then green, with outputs.
3. The companion suite's result.
4. Lint and obligation-check output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified (spec bug / code bug / aspirational / intentional gap); never weaken a test; a test green before implementation is a finding.
