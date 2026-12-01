# Handoff: library slice 43q (search signal floors and windows; score-texts reports the query's rows)

You are a fresh implementation agent in the **ontology library**. Worktree: `/Users/darylroberts/Desktop/Code/ontology-sep-43q`, branch `slice/43q-signal-floors-windows`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
A host composes `search`, `expand` and `fuse` by hand to rank "the families nearest to this work". It does this only because `search` cannot express two standard hybrid-search controls:
- **A floor per signal.** The host drops the late-interaction candidates scoring below 0.0 before fusing. Prior art: Elasticsearch kNN's `similarity` and Weaviate's distance threshold.
- **A window per signal.** Only each signal's top n candidates enter fusion. Prior art: Elasticsearch RRF's `rank_window_size`.

A host that normalises a MaxSim score also needs the number of rows in the query's encoding, because that is the ceiling of every score for normalised vectors. `score-texts` does not report it, so a host wraps the model protocol to count rows.

## The change
1. **`search` takes `:min-scores`.** A map of signal name (`:lexical`, `:graph`, `:embedding`, `:late-interaction`) to a finite number. A signal's candidates scoring below its floor are dropped before fusion, using the score that signal ranks by (its `:signal-scores` entry). A signal without an entry has no floor.
   - An unknown signal name is incorrect, naming it, as `:weights` does.
   - A non-finite or non-numeric value is incorrect, naming `:min-scores`.
   - A floor is at least, not exceeds: a score equal to the floor stays.
2. **`search` takes `:windows`.** A map of signal name to a positive integer. Only the signal's top n candidates, by its own rank, enter fusion. A signal without an entry has no window. Validation is as for `:min-scores`.
3. **Order within a signal:** class filter (`:classes`), then floor, then window, then fusion. `:graph-options :min-activation` keeps its meaning: it prunes during the walk. A graph floor filters the walk's results.
4. **`ai.obney.ontology.late-interaction/score-texts` returns `:query-rows`,** the number of rows in the query's encoding, beside `:scores` and the optional `:truncation`. Document it in the docstring.
5. Document all three in `interface.clj` (the `search` docstring and the late-interaction namespace) and `docs/usage.md`, in plain present tense.

## Code
- `search` is in `src/ai/obney/ontology/core/operations.clj` (`defn search`). Each signal's items are computed in `compute`, then `fuse` runs over the `:ok` outcomes.
- Request validation is in `src/ai/obney/ontology/core.clj` (`defn search`, near `graph-options!`).
- The request schema is `::api/search-request` in `src/ai/obney/ontology/core/schemas.clj`. The public `search` rejects keys not in that schema, so add both keys there.
- `score-texts` is in `src/ai/obney/ontology/late_interaction.clj`.

## Tests (red first, one at a time; on in-memory, SQLite, and Postgres when `ONTOLOGY_TEST_POSTGRES` is set, as `test/ai/obney/ontology/search_options_test.clj` does)
- **A floor drops a signal's candidates below it.** A late-interaction candidate scoring below the floor is not a result, and does not change any other candidate's fused rank. A candidate equal to the floor stays.
- **A window keeps a signal's top n.** A candidate ranked n+1 by a signal gets no fusion contribution from that signal.
- **The hand composition agrees.** A search with `:signals #{:graph :late-interaction}`, `:graph-options` (properties, `:both`, decay 0.6, max depth 2, min activation 0.01, property weights), `:min-scores {:late-interaction 0.0}` and `:windows {:graph 2n :late-interaction 2n}` returns the same URIs in the same order as `fuse` over `{:graph (expand … :max-results 2n) :embedding (late-interaction search, limit 2n, filtered to scores >= 0.0)}`. Use a graph whose late-interaction scores include negatives (a fake late-interaction model, as the existing late-interaction tests use).
- **Every rejection names the option.**
- **`score-texts` reports the query's rows.** `:query-rows` equals the row count of `encode-query`'s encoding, with and without a truncation report.

## Runs (focused only)
- Your new tests plus `search-options-test`, `late-interaction-score-texts-test` and the existing search tests (grep `test/` for `search`), through `clojure -M:test`, with `ONTOLOGY_TEST_POSTGRES=127.0.0.1:55432:ontology:postgres:<password>`.
- `./scripts/lint.sh` (check its exit code itself) and `python3 scripts/check_obligations.py`.
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `specs/test-coverage.json`, any `.allium` file, existing tests, Grain, other repositories or worktrees, the Postgres container.

## Report back
1. The diff.
2. Red, then green, per test.
3. The agreement test's two rankings.
4. Lint and obligation-check output.
5. Anything you could not confirm, and spec text that needs tending. I tend the spec.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
