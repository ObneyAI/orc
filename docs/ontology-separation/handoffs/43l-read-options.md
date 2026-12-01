# Handoff: library slice 43l (read options: named concepts across graphs, ordering and limit, relationships of several concepts)

You are a fresh implementation agent in the **ontology library** (`ai.obney/ontology`), a Clojure library on Grain. Worktree: `/Users/darylroberts/Desktop/Code/ontology-sep-43l`, branch `slice/43l-read-options`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Why
Hosts work around three missing read options today, with whole-tenant scans or one read per item. Each is general: any host of a graph library needs it.
1. **Named concepts across several graphs.** `get-concepts` and `get-concept-map` take `:uris` with `:ontology-id` only, and reject `:uris` with `:ontology-ids`. A host that must find a URI across its graphs reads every concept of the tenant instead.
2. **Ordering and a limit.** `get-concepts` returns concepts sorted by `[ontology-id uri]` with no limit. A host that wants "the 50 most recently created of a class" reads them all.
3. **Relationships of several concepts.** `get-relationships` takes one `:concept`. A host that needs the relationships of n concepts makes n reads.

## The change (public API, in `src/ai/obney/ontology/interface.clj` and the code behind it)
1. **`get-concepts` and `get-concept-map` accept `:uris` together with `:ontology-ids`.**
   - The result is every named concept present in any of those graphs, each record as `get-concept-by-uri` returns it, in `get-concepts` order.
   - A URI present in two graphs gives two records.
   - The read checks each named graph's read model once. Follow the read path slices 43j and 43k established: select from the ontology's one stable read model, with its policies from the same state.
   - `:uris` with neither `:ontology-id` nor `:ontology-ids` stays incorrect.
   - A missing graph among `:ontology-ids` behaves as `:ontology-ids` already does without `:uris`. Read the code and keep it.
2. **`get-concepts` accepts an ordering and a limit.**
   - Ordering by URI is the default and today's order. Ordering by creation, oldest first or newest first, means by the position of the event that created each concept, ties broken by `[ontology-id uri]`.
   - A positive integer `:limit` applies after every filter and the ordering.
   - Choose option names consistent with the library's existing request options (read the docstrings), and document them in the docstring. Validation rejects a bad value, naming it, as other options do.
3. **`get-relationships` accepts `:concepts`**, a collection of concept URIs.
   - The result is the relationships a read shows for any of them, with `:direction` and `:property` meaning what they mean for `:concept`.
   - `:concept` and `:concepts` together are incorrect. `:transitive?` still needs a single `:concept`.
   - The order is the documented sorted order.

**Constraints:**
- Every existing result is unchanged when the new options are absent.
- The library stays general: tests use a non-ORC fixture (principle P2).
- Reads stay bounded: no read model whose cache name depends on the named set; one check per graph.
- The malli schemas in `core/api_schemas.clj` (or wherever the request schemas live) and `docs/usage.md` describe the new options.

## Tests (you write them, red first; the orchestrator checks they were red on the base)
In a new namespace, `test/ai/obney/ontology/read_options_test.clj`, with a namespace docstring that ends "Derived from BoundedReads.":
- `:uris` across `:ontology-ids`: the records equal the point reads, including a URI held by two graphs; and a counting event store shows a fixed number of store calls per graph, however many URIs are named. Run this test on the in-memory and SQLite stores, and on Postgres when `ONTOLOGY_TEST_POSTGRES=host:port:database:user:password` is set; copy the backend helper from `test/ai/obney/ontology/one_check_per_read_test.clj`.
- Ordering by creation in each direction, the tie rule, `:limit` after filters (with `:class`, `:broader-uri` and `:uris`), and the rejection of a bad value.
- `:concepts` with each `:direction` and with `:property`, equal to the union of the single-`:concept` reads; and the rejections.
- Run each new test before implementing and keep its red output for the report.

## Postgres
A throwaway Postgres 17 runs at `127.0.0.1:55432`, database `ontology`, user `postgres`, password from the container's environment (`docker inspect`). Do not stop or remove it.

## Runs (focused only)
- `clojure -M:test` with the Postgres variable for:
  - `read-options-test`
  - `concepts-by-uri-test`
  - `concepts-by-uri-cache-test`
  - `one-check-per-read-test`
  - `point-reads-one-model-test`
  - `structural-test`
  - every test namespace that exercises `get-concepts` or `get-relationships` (grep the test directory and list what you ran)
- `./scripts/lint.sh` (check its exit code itself) and `python3 scripts/check_obligations.py`.
- One JVM at a time; leave none running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `specs/test-coverage.json`, any `.allium` file, existing tests (report a conflict instead), Grain, other repositories, the Postgres container.

## Report back
1. The diff.
2. Each new test red, then green, with outputs.
3. The option names you chose and why.
4. Lint and obligation-check output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified (spec bug / code bug / aspirational / intentional gap); never weaken a test; a test green before implementation is a finding.
