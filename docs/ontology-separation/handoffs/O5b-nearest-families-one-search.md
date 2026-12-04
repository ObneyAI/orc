# Handoff: ORC slice O5b (nearest families is one library search; the domain penalty reads the query's rows)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o5b`, branch `slice/o5b-nearest-families-search`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
ORC's `nearest-families` (`components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`) composes the ontology library's `expand`, a late-interaction `search` and `fuse` by hand. It does so because `search` lacked a floor and a window per signal. The library (at `/Users/darylroberts/Desktop/Code/ontology-orc-support`, read through `:local/root`) now has both. Read the `search` docstring in its `src/ai/obney/ontology/interface.clj`:
- `:min-scores`: a map of signal to floor. Candidates scoring below it leave that signal.
- `:windows`: a map of signal to n. Only a signal's top n candidates enter fusion.
- Within a signal: class filter, then floor, then window, then fusion.

`ai.obney.ontology.late-interaction/score-texts` now returns `:query-rows`, the row count of the query's encoding.

A library test already proves that `search` with these options returns exactly what `fuse` returns over `expand` (`:max-results w`) and a late-interaction search (`:limit w`, scores at least 0.0).

## The change
1. **`nearest-families` becomes one `search`** on the learning ontology:
   - `:seed-uris`: the same seeds;
   - `:query-text`: the same query text;
   - `:late-interaction-index`: `family-index-id`;
   - `:graph-options`: the current expand options (`nearest-families-expand-properties`, `:direction :both`, `:decay 0.6`, `:max-depth 2`, `:min-activation 0.01`, `nearest-families-expand-weights`);
   - `:min-scores {:late-interaction 0.0}`;
   - `:windows`: 2 × limit for each signal;
   - `:limit limit`.

   Select the signals exactly as the current code computes its lists: the graph signal only when there are seeds; the late-interaction signal only when the context defines `family-index-id` and the query text is not blank; nothing when neither applies. `search` ignores unknown seeds, so the `learning-concept-exists?` filter can go. The current code skips the graph list when every seed is unknown, and `search` returns an empty graph list then; check that the two give the same ranking. Keep everything after the fused list unchanged: the family filter, `merge-candidate-count`, and the `:proposed` rule.
2. **The per-hit family read.** For each fused URI, `family` calls `learning-family-concept`, a point read, although each search result is already the concept record. Use the record, with the same discriminator `learning-family-concept` applies; read it to find what it checks, including the `:described?` marker. Keep the read for `:proposed`, which may not be among the results.
3. **The domain penalty.** `penalty-model-rerank` wraps the model in a `reify` to count the query's rows. Remove the wrapper and use `score-texts`' `:query-rows`. The `:query-truncation` metadata stays identical: `(merge truncation {:maximum-query-tokens query-rows})`.

## Tests
- Existing suites stay green, unchanged. They are the parity proof:
  - `learning-nearest-families-test`, including `a-family-below-the-similarity-floor-is-not-ranked-by-meaning` and `a-step-down-an-instance-link-weighs-as-a-step-down-a-hierarchy-link`;
  - `separation-goldens-test`, the `:nearest/domain-families-ranking` golden;
  - `rs7-domain-family-merge-test`, `rs3-domain-child-birth-test`, `o4-attribution-fixes-test`, `o5-library-options-test`;
  - `domain-penalty-real-encoder-test`, `learning-domain-penalty-model-test`, `el5-domain-penalty-test`.
- New, red first: a test that counts library calls in `nearest-families`. Today: one `expand`, one `search`, one `fuse`, and a point read per seed and per fused family. After: one `search`, and point reads only for `:proposed` when it is not among the results.

## Runs (focused only)
- Your test and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back
1. The diff.
2. Calls before and after.
3. Red, then green; the parity suites' results.
4. Lint output.
5. Anything you could not confirm. If a parity test fails, find the root cause and report it before changing anything else. Never change a test or golden.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
