# Handoff: library slice 43m (search options: a class filter and graph-signal options)

You are a fresh implementation agent in the **ontology library** (`ai.obney/ontology`). Worktree: `/Users/darylroberts/Desktop/Code/ontology-sep-43m`, branch `slice/43m-search-options`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
Hosts work around two gaps in `search` (`src/ai/obney/ontology/interface.clj`, `search` docstring; the code behind it):
1. **No class filter.** A host that wants only concepts of some classes over-fetches three times and filters afterwards. ORC's description search does this, and it can still miss results past the over-fetch.
2. **No graph-signal options.** The `:graph` signal follows every property from `:seed-uris` with fixed settings. A host that needs its own properties, direction, decay, depth or per-property weights composes `expand` and `fuse` itself instead of calling `search`. ORC's nearest-families does this.

## The change
1. **`search` accepts `:classes`,** a collection of class names.
   - Only concepts that are instances of one of them, or of a sub-class (as `get-concepts :class` means it), are candidates, for every signal, before fusion, reranking and `:limit`.
   - An empty or invalid value is rejected, naming the option.
2. **`search` accepts graph-signal options mirroring `expand`'s request keys:** `:properties`, `:direction`, `:decay`, `:max-depth`, `:min-activation` and the per-property `:weights`.
   - Choose a name that cannot be confused with the signal `:weights` `search` already takes. For example, a nested map under one key, `:graph-options`, holding `expand`'s keys. Document it.
   - With these options, the graph signal ranks exactly as `expand` with the same options does.
   - Without them, it is unchanged.
3. Malli request schemas, docstrings and `docs/usage.md` describe both.

**Constraints:**
- Every existing result is unchanged when the new options are absent.
- Non-ORC fixtures only (P2).
- Search stays bounded and follows the read path of slices 43j–43l: the ontology's one read model, one check per read.

## Tests (you write them, red first)
`test/ai/obney/ontology/search_options_test.clj`, with a docstring ending "Derived from SearchSignals." (check the spec block name in `specs/ontology.allium`):
- `:classes` with the lexical and the graph signal: only those classes' instances and sub-class instances appear, and `:limit` counts after the filter.
- With a vector index (use the counting or fake embedder the existing tests use): the embedding signal honours `:classes` too.
- The graph-signal options produce the same order and scores as `expand` with the same options, for each option.
- Rejections, naming the option.
- Run the class-filter test on the in-memory and SQLite stores, and on Postgres when `ONTOLOGY_TEST_POSTGRES=host:port:database:user:password` is set. Copy the backend helper from `test/ai/obney/ontology/one_check_per_read_test.clj`.

## Postgres
A throwaway Postgres 17 runs at `127.0.0.1:55432`, database `ontology`, user `postgres`, password from the container's environment (`docker inspect`). Do not stop it.

## Runs (focused only)
- `clojure -M:test` with the Postgres variable for your test and every test namespace that exercises `search`, `expand` or `fuse` (grep, then list what you ran).
- `./scripts/lint.sh` (check its exit code itself) and `python3 scripts/check_obligations.py`.
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `specs/test-coverage.json`, any `.allium` file, existing tests (report a conflict instead), Grain, other repositories or worktrees, the Postgres container.

## Report back
1. The diff.
2. Red, then green, with outputs.
3. The option names, and why.
4. Lint and obligation-check output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified (spec bug / code bug / aspirational / intentional gap); never weaken a test; a test green before implementation is a finding.
