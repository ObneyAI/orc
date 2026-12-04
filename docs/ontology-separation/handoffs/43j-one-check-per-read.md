# Handoff: library slice 43j (a read checks the store for changes a fixed number of times, on every store)

You are a fresh implementation agent in the **ontology library** (`ai.obney/ontology`), a Clojure library on Grain. Worktree: `/Users/darylroberts/Desktop/Code/ontology-sep-43j`, branch `slice/43j-one-check-per-read`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## What is wrong (measured)
**1. A batch read of n named concepts makes n + 1 store calls.**
- `get-concepts`/`get-concept-map` with `:uris` go through `state/concepts-state` (`src/ai/obney/ontology/core/state.clj`). Slice 43i composes that read from each named concept's own projection (`raw-point-state`).
- Grain's read models check the store for new events once per read model per read (L1 TTL 0). So n projections make n checks.
- On Postgres each check is a network round trip. A point read with two or three calls already takes 4.7 ms there.

**2. The schema check scans on SQLite.**
- Every read that applies policies (`with-policies`, through `schema-state`) checks the ontology's schema events. It filters the ontology-wide tag `[:ontology oid]`, which every event of the ontology carries, by event type.
- SQLite's tag index (`event_tags` primary key `(tenant_id, tag, event_id)`) cannot filter by type.
- The check's watermark only moves when a schema event arrives, which is rare. So each check scans every event since the last schema change: 8,000 rows for 0 matches, 9.4 ms at 8,000 concepts, 13.7 ms at 20,000.
- Postgres plans the same query on its `(tenant_id, type)` index, 0.06 ms to execute, but it is still a round trip.

## The decision (decision 4, option A)
- **A batch read of named concepts selects from the ontology's one stable read model**, Grain's ordinary pattern: one check for changes per read, whatever the number of concepts named. The whole-ontology projection already exists, `graph-state` (stable cache name for a given ontology). At 20,000 concepts on SQLite its read costs 0.22 ms and writes nothing to the cache.
- **The batch read applies policies from that same state**, so there is no second check.
- **The schema check that point reads make asks for schema events by type**, which both SQL stores index (SQLite `idx_events_tenant_type_id`, Postgres `idx_events_tenant_type`), instead of filtering the ontology-wide tag by type. It must work for existing stores, so add no new tags.
- **Point reads keep their per-concept projection.** Measure them and report: if serving them from the ontology's read model is clearly better on all three stores, say so, but do not change them in this slice.
- **No Grain change.** Grain already checks a read model for changes once per read.

**Constraints:**
- Results are identical to today's: each record as `get-concept-by-uri` returns it, in `get-concepts` order, with every filter and option `get-concepts` accepts with `:uris`, including any as-of behaviour.
- Tenant and store isolation and the projection generation stay part of every cache name.
- Cache storage stays bounded: `concepts_by_uri_cache_test` stays green.
- Event tagging is unchanged.
- The library stays general (principle P2).

## What exists (written by the orchestrator, do not edit)
- `test/ai/obney/ontology/one_check_per_read_test.clj`. It makes 40 reads, adding one concept before each, and asserts that every read makes the same small number of store calls. It runs on the in-memory and SQLite stores always, and on Postgres when `ONTOLOGY_TEST_POSTGRES=host:port:database:user:password` is set. It is red on all three today: calls run 2, 3, …, 41.
- The Postgres store is a test dependency in `deps.edn`.
- The spec sentence in `BoundedReads` and the ledger entry.

## Postgres
A throwaway Postgres 17 runs at `127.0.0.1:55432`, database `ontology`, user `postgres`, password from the container's environment (`docker inspect`). Run tests with `ONTOLOGY_TEST_POSTGRES=127.0.0.1:55432:ontology:postgres:<password>`. Do not stop or remove it. Tests use fresh random tenants.

## TDD
1. Run `one-check-per-read-test` with the Postgres variable set, and see it red on all three stores.
2. Make it green on all three.
3. Refactor.

## Measurements (required; record each output in the library's `evidence/` as a new dated-free file under a `43j` directory)
Extend `bench/ai/obney/ontology/benchmark.clj`, or add a bench namespace beside it, so it runs on `:in-memory`, `:sqlite` and `:postgres`. Postgres takes its connection from the same variable. Measure on each store, before your change (on the branch base) and after:
1. **A growing batch read.** An ontology with 2,000 and with 20,000 extra concepts; one target; 160 reads, each after adding one more named concept. Report the median time and store calls per read for reads 1–80 and 81–160.
2. **A point read** at 2,000 and at 20,000 extra concepts: median time and store calls.
3. **Memory:** the heap held by the ontology's read model at 20,000 and at 59,000 concepts (in-memory store is enough). Measure after a full GC, for example from `Runtime` totals before and after the first read.

## Runs (focused only)
- `clojure -M:test` with the Postgres variable for:
  - `one-check-per-read-test`
  - `concepts-by-uri-cache-test`
  - `concepts-by-uri-test`
  - `bounded-reads-test`
  - `bounded-reads-more-test`
  - `projection-generation-test`
  - every test namespace that exercises policies, schema or as-of reads you touch (grep the test directory)
- `./scripts/lint.sh` (exit 0; check the exit code itself, not a piped tail) and `python3 scripts/check_obligations.py` (pass).
- One JVM at a time; leave none running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `specs/test-coverage.json`, the orchestrator's test files, Grain, other repositories, any `.allium` file, the Postgres container's lifecycle.

## Report back
1. The diff.
2. Red, then green, on all three stores, with outputs.
3. The measurement tables, before and after, per store.
4. Memory figures.
5. Your point-read finding.
6. Lint and obligation-check output.
7. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified (spec bug / code bug / aspirational / intentional gap); never weaken a test; a test green before implementation is a finding.
