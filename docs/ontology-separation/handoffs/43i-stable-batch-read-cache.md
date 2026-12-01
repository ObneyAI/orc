# Handoff: library slice 43i (a batch concept read keeps a stable cache name)

You are a fresh implementation agent in the **ontology library** (`ai.obney/ontology`), a Clojure library on Grain. Worktree: `/Users/darylroberts/Desktop/Code/ontology-sep-43i`, branch `slice/43i-stable-batch-cache`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## The defect
`get-concepts` and `get-concept-map` with `:uris` read a set of named concepts of one ontology in one read (`src/ai/obney/ontology/core/state.clj`, `concepts-state`). It projects them through `projection/project` (`src/ai/obney/ontology/core/projection.clj`), whose cache name is a digest of the queries and options. The queries are one per named URI, so **the cache name changes whenever the set changes.**

A host that reads a growing set (a target's claims, one more after each decision) therefore:
- misses every cache tier on every read and replays every named concept's events from the event store;
- writes a new cache entry holding every named concept.

Read time grows with the set, and cache storage with its square. Measured in a host: every write failed after about 150 reads, when Grain's 10 MB LMDB cache filled.

## The change
Make a read of named concepts reuse what earlier reads of those concepts stored. Grain's read models are designed for this (read `ai.obney.grain.read-model-processor-v2.interface`'s namespace docstring in the Grain checkout on the classpath; `clojure -Spath` shows it):
- **stable names** give incremental updates by watermark;
- an in-process **L1** holds deserialized states;
- **L2** writes are deferred;
- **partitioned** read models keep one entry per partition under a manifest.

Choose the design with evidence. Two candidates:
1. Compose the read from the existing per-concept point projection (one stable name per concept key, as `get-concept-by-uri` uses), then apply the ontology's policies once.
2. One stable, partitioned projection per ontology, keyed by concept, that reads only the named partitions.

**Constraints:**
- Results are identical to today's, each record as `get-concept-by-uri` returns it, in `get-concepts` order. The existing tests prove it.
- No cache name is derived from the requested set.
- Tenant and store isolation, and the projection generation, stay part of every cache name.
- Event tagging and every other read are unchanged.
- The library stays general: no host vocabulary (principle P2).

## What exists (written by the orchestrator, do not edit)
- `test/ai/obney/ontology/concepts_by_uri_cache_test.clj`, `a-growing-set-of-named-concepts-reuses-what-earlier-reads-stored`. It makes sixty reads, each naming one more concept. It bounds the bytes the reads write to the cache and the events they read back. It is red today:
  - 381,360 bytes written, where the bound is about 19,500;
  - 1,889 events read back from a store holding 61.
- The spec sentence in `BoundedReads` and the ledger entry for the test.

## TDD
1. Run the test and see it red: `clojure -M:test ai.obney.ontology.concepts-by-uri-cache-test`.
2. Make it green.
3. Refactor.

## Runs (focused only)
- `clojure -M:test` for:
  - `concepts-by-uri-cache-test`
  - `concepts-by-uri-test`
  - `bounded-reads-test`
  - `bounded-reads-more-test`
  - `projection-generation-test`
  - any namespace whose tests exercise code you change
- `./scripts/lint.sh` (exit 0) and `python3 scripts/check_obligations.py` (pass).
- **Timing:** measure the sixty-read sequence before and after: median and last-ten read times. Use a scratch script under a temporary directory in the worktree, and delete it afterwards.
- One JVM at a time; leave none running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `specs/test-coverage.json`, the orchestrator's test file, other repositories, any `.allium` file.

## Report back
1. The diff.
2. Red, then green, with outputs.
3. Before-and-after timings.
4. The design you chose and why, with evidence.
5. Lint and obligation-check output.
6. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified (spec bug / code bug / aspirational / intentional gap); never weaken a test; a test green before implementation is a finding.
