# Handoff: library slice 43o (host-defined index kinds)

You are a fresh implementation agent in the **ontology library** (`ai.obney/ontology`). Worktree: `/Users/darylroberts/Desktop/Code/ontology-sep-43o`, branch `slice/43o-host-index-kinds`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
A host that keeps its own data per concept has no way to keep it current as the graph changes. Examples: a duplicate-detection fingerprint, a feature vector from its own model, a sync marker. Today it has to rebuild that data from full reads. The library already does exactly this for its own indexes (`src/ai/obney/ontology/core/index_layer.clj`):
- a `kinds` table (`:vector`, `:late-interaction`), where each kind computes a value per concept from its covered text;
- checkpointed catch-up that recomputes only the concepts a change touches;
- generations, and isolation per tenant and store (`src/ai/obney/ontology/index_store.clj`).

## The change (decision 10)
1. **An `Indexer` protocol** in a new public namespace, modelled on `ai.obney.ontology.embedder`: an id (part of the index's key, as `model-id` is), and the values for a batch of covered texts, aligned with them.
2. **A third index kind** whose definition names an `Indexer`, with `:fields` and `:classes` as the other kinds take. The catch-up, generations, isolation and the processor adapter (`index-processor`) all work for it unchanged.
3. **A public read of an index's entries,** for any kind: per concept, its covered text and its value. It catches the index up first by default, and offers `:freshness :available` to read without catching up, as `search` does. Document it in `interface.clj` and `docs/usage.md`.
4. **While you are in `index_layer.clj`:** `append!` reads each touched concept with its own `state/point-state` call. Read the touched concepts in one read instead (`state/concepts-state` over the touched URIs), so a catch-up makes one check whatever it touches. Entries must stay identical.

**Constraints:** existing index kinds behave identically. Non-ORC fixtures only (P2).

## Tests (you write them, red first)
`test/ai/obney/ontology/host_index_kinds_test.clj`, with a docstring ending "Derived from DerivedIndexes." (check the spec block name in `specs/ontology.allium` for derived indexes and catch-up):
- With a fake `Indexer` that counts calls: a host index covers every concept of its classes; one change recomputes only the touched concept; a delete removes its entry; the entries read equals the covered texts mapped through the indexer.
- A changed indexer id builds a new index, as a changed model id does.
- Tenant isolation: two tenants, separate entries.
- A catch-up after changing k concepts makes a fixed number of store calls, whatever k is (counting store).
- Run the entries test on the in-memory and SQLite stores, and on Postgres when `ONTOLOGY_TEST_POSTGRES=host:port:database:user:password` is set (backend helper in `test/ai/obney/ontology/one_check_per_read_test.clj`).

## Postgres
A throwaway Postgres 17 runs at `127.0.0.1:55432`, database `ontology`, user `postgres`, password from the container's environment (`docker inspect`). Do not stop it.

## Runs (focused only)
- `clojure -M:test` with the Postgres variable for your test and every `index_*` test namespace plus `bounded-reads-test`.
- `(cd companions/embed-djl && clojure -M:test)` and `(cd companions/colbert && clojure -M:test)`.
- `./scripts/lint.sh` (check its exit code itself) and `python3 scripts/check_obligations.py`.
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `specs/test-coverage.json`, any `.allium` file, existing tests (report a conflict instead), Grain, other repositories or worktrees, the Postgres container.

## Report back
1. The diff.
2. Red, then green, with outputs.
3. The protocol and option names, and why.
4. Lint and obligation-check output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified (spec bug / code bug / aspirational / intentional gap); never weaken a test; a test green before implementation is a finding.
