# Handoff: library slice 43k (point reads use the ontology's one read model)

You are a fresh implementation agent in the **ontology library** (`ai.obney/ontology`), a Clojure library on Grain. Worktree: `/Users/darylroberts/Desktop/Code/ontology-sep-43k`, branch `slice/43k-point-reads-one-model`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## What is wrong (measured)
Point reads keep one projection per concept:
- `get-concept-by-uri` goes through `state/point-state` → `raw-point-state` (the `:ontology.graph/concept` projection, one cache name per concept);
- `get-concept` goes through `state/point-id-state` (the `:ontology.graph/concept-by-id` projection, one per concept id);
- index catch-up calls `point-state` for each touched concept (`src/ai/obney/ontology/core/index_layer.clj`, around line 213).

So every distinct concept a process reads becomes an entry in Grain's in-process read-model cache (L1). Grain's L1 is built for a few read models per process. Once it holds more than 10,000 entries, `put-entry!` (`ai.obney.grain.read-model-processor-v2.l1-cache`) sorts every entry to evict the oldest, on every insert.

**Measured on Postgres**, 20,000 concepts read, a write before each point read: 7.6 ms per point read with the cache full, 2.5 ms after clearing it below its limit. The store's share was about 2.1–2.4 ms either way. The same happens on SQLite. Grain's eviction alone measured 0.001 ms per insert below the limit and 1.06 ms past it.

## The decision (decision 6)
Point reads by URI and by id, and index catch-up, select from the ontology's one stable read model, `graph-state`, as batch reads do since slice 43j (`concepts-state`).
- The library then keeps a few L1 entries per ontology, not one per concept read.
- Policies come from the same state, as `concepts-state` does.
- No Grain change.

**Constraints:**
- Records are identical to today's, for every option `get-concept-by-uri` and `get-concept` take, including any as-of behaviour, a concept renamed, merged or deleted, and a missing concept or ontology.
- Index catch-up computes exactly the same entries.
- Tenant and store isolation and the projection generation stay part of every cache name.
- Event tagging is unchanged.
- The library stays general (principle P2).
- Remove read models and functions that nothing uses after the change (`raw-point-state`, the `:ontology.graph/concept` and `:ontology.graph/concept-by-id` read models), if nothing else uses them. Grep first.

## What exists (written by the orchestrator, do not edit)
- `test/ai/obney/ontology/point_reads_one_model_test.clj`. It reads 300 concepts by URI and by id after clearing L1, and asserts the L1 entry count grows by at most 4. It runs on the in-memory and SQLite stores, and on Postgres with `ONTOLOGY_TEST_POSTGRES=127.0.0.1:55432:ontology:postgres:<password>`. It is red on all three today: 599 entries added.
- The spec sentence in `BoundedReads` and the ledger entry.
- **Existing tests that may assert the per-concept design** (for example `structural_test.clj`, `point-streams-use-grain-and-incremental-watermarks`, which asserts which events a point read consumes). If one conflicts with the decision, do not edit it. Report the assertion and why it conflicts; the orchestrator updates it.

## Postgres
A throwaway Postgres 17 runs at `127.0.0.1:55432`, database `ontology`, user `postgres`, password from the container's environment (`docker inspect`). Do not stop or remove it.

## TDD
1. Run `point-reads-one-model-test` with the Postgres variable set, and see it red on all three stores.
2. Make it green on all three.
3. Refactor.

## Measurements (required; outputs under the library's `evidence/43k/`)
Use `bench/ai/obney/ontology/read_bench.clj` (from 43j; run it with `clojure.main -m ai.obney.ontology.read-bench …` on a `java -cp` classpath, since `-M:test` forces the test runner). Extend it where needed. Measure on `:in-memory`, `:sqlite` and `:postgres`, before (branch base) and after:
1. **A point read after a write**, at 2,000 and at 20,000 concepts, where every concept has been read once beforehand, so a per-concept design fills L1: median time and store calls.
2. **The first read in a new process,** at 20,000 and at 59,000 concepts: with a cold L1 and an empty L2 (replay), and with a cold L1 and a warm L2 (restore). Time to the first `get-concept-by-uri` result.
3. **L1 entries after reading every concept once**, at 20,000.

## Runs (focused only)
- `clojure -M:test` with the Postgres variable, for:
  - `point-reads-one-model-test`
  - `one-check-per-read-test`
  - `concepts-by-uri-cache-test`
  - `concepts-by-uri-test`
  - `structural-test`
  - `bounded-reads-test`
  - `bounded-reads-more-test`
  - `projection-generation-test`
  - every test namespace that exercises point reads, renames, merges, deletes, as-of reads or index catch-up (grep the test directory and list what you ran)
- `./scripts/lint.sh` (check its exit code, not a piped tail) and `python3 scripts/check_obligations.py`.
- One JVM at a time; leave none running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `specs/test-coverage.json`, the orchestrator's tests, any existing test (report conflicts instead), Grain, other repositories, any `.allium` file, the Postgres container.

## Report back
1. The diff.
2. Red, then green, on all three stores, with outputs.
3. The measurement tables, before and after, per store.
4. Every existing assertion that conflicts with the decision, with why.
5. Lint and obligation-check output.
6. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified (spec bug / code bug / aspirational / intentional gap); never weaken a test; a test green before implementation is a finding.
