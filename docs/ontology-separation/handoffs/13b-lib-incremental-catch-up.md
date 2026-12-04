# Handoff: lib slice 13b (an index catch-up stores what changed)

You are a fresh implementation agent in the **ontology library** repository: a general Clojure library for building, keeping and searching knowledge graphs on Grain. This brief is self-contained.

## Goal
An index catch-up after one graph change must cost about the same on a graph ten times larger. Today it costs 29 ms at 2k concepts and 275 ms at 20k. Keep every guarantee the index already has: atomic visibility, a checkpoint that never moves backwards, locking across processes, and vector reuse by text. The spec, excerpted verbatim from `specs/ontology.allium` (CheckpointedCatchUp through BoundedReads and OptionalCompanions):

```
    @invariant CheckpointedCatchUp
        -- Each index records the last graph change it absorbed, stored with
        -- the index itself so the two change together. Catching up applies the
        -- changes since that point, including deletions and renames, and is
        -- idempotent: a change is never applied twice and the recorded point
        -- never moves backwards, even when several processes catch up the same
        -- index. A new generation becomes visible all at once. A search catches
        -- its indexes up before reading by default, so a concept written before
        -- the search is found; a search that asks for what is available reads
        -- the index as it stands. Index work needs a stable store identity.
        -- A host may also keep an index caught up continuously with a processor
        -- that reacts to graph changes. It runs the same catch-up, so a change
        -- it receives twice, or one that another process absorbs first, is
        -- applied once. A failed catch-up leaves the index where it was, and a
        -- later catch-up absorbs what it missed.

    @invariant BoundedReads
        -- The work a read or a write does is proportional to what it reads,
        -- returns or changes, not to the size of the graph. A point read, a
        -- concept's relationships, a one-hop traversal, a write of one concept
        -- or relationship, and an index catch-up after one change each cost
        -- about the same on a graph ten times larger. A read that returns n
        -- items does work proportional to n. The first read of a projection in
        -- a new process may replay its events once.

    @invariant OptionalCompanions
        -- Model-backed capabilities, such as a text embedder or a
        -- late-interaction index, ship as optional companions with their own
        -- dependencies. A host that uses only the core library carries none of
        -- their dependencies. A companion implements the core's protocols and
        -- adds no behaviour the core does not specify. When a companion's model
        -- fails, the failure surfaces as an error, never as a missing, empty or
        -- substitute result.
```

## Where the cost is (read the code to confirm)
- **`core/index_layer.clj`, `catch-up!`.** On every catch-up with new changes it:
  1. reads the whole snapshot (`store/read-snapshot`)
  2. recomputes the covered text of **every** concept in the ontology (`wanted`)
  3. compares the full entry maps
  4. writes a **whole new generation** with every entry (`store/write-generation!`)
- **`index_store.clj`, `directory-index-store`.**
  - Each generation is one `snapshot.edn` holding `{:checkpoint :entries}`, plus a `current` pointer file written by an atomic move.
  - Only the newest two generations are kept.
  - A key's lock is an in-process `ReentrantLock` followed by a file lock.
  - Every `read-snapshot` reads and parses the whole file from disk.

## Design you must follow
1. **A new protocol method, `append-changes! [store key changes]`, on `IndexStore`.**
   - `changes` is `{:checkpoint event-id :upserts {entry-key entry} :removals #{entry-key}}`. It is called under `with-key-lock`, and it records the changes on top of the current snapshot in one atomic step.
   - Like `write-generation!`, it rejects a checkpoint behind the current one with a `:conflict` fault.
   - After it, `read-snapshot` returns the current snapshot with the changes applied.
   - Entry keys stay `[ontology-id uri]` and entries stay `{:text :vector}`, so `read-snapshot`'s value has the same shape as today.
   - `write-generation!` stays for a full rebuild.
2. **The directory store implements `append-changes!` without rewriting the snapshot.**
   - Write a change file in the current generation's directory with an atomic move, then atomically move a new `current` pointer that names the generation and its change count. A reader sees either the old pointer or the new one, never half of it.
   - **Fold changes into a new generation** (a full snapshot) once a generation holds more than a bounded number of change files. Choose the bound, document it, and make it a `directory-index-store` option with a default. Folding happens inside the store, under the same lock. Only the newest two generations are kept, as now.
   - **Keep an in-process cache of the current snapshot per key.** When the pointer names the same generation with more changes, read only the new change files. When it names another generation, reload. When it is unchanged, reuse the cache.
   - **Concurrent readers still never see a half-written state.** The existing generation-reader retry (a generation collected while being read) must cover change files too.
3. **`catch-up!` applies only what changed since the checkpoint.**
   - From the changes since the checkpoint (`state/read-changes-after`), find the concepts they touch. Read the event data for that, or the events' `[:concept-id id]` tags with the current state. Include the old key of a renamed or merged concept and the key of a deleted one.
   - Recompute covered text only for those concepts.
   - Upsert entries whose text changed or are new, remove entries for concepts that left coverage or the graph, and call `append-changes!`. When nothing covered changed, still record the new checkpoint with empty upserts and removals.
   - **When the changes include a class or schema event that can change coverage** (a class declaration or update, or a subclass change), recompute coverage for the whole ontology as today and write a new generation. That is rare, and correct.
   - **Vector reuse by text stays global.** A new concept whose text any indexed entry already has is not embedded again. Keep a text-to-vector map in the cached snapshot, maintained as changes are applied, not rebuilt per catch-up.
4. **Search reads the cached snapshot**, so a search does not re-parse the index from disk when nothing changed.
5. **Status, freshness, tenant isolation, model change and the processor adapter behave exactly as now.** All existing index tests must pass unchanged.

## Tests (the orchestrator's; do not edit them)
- `test/ai/obney/ontology/index_changes_test.clj` is red, because `append-changes!` does not exist. Its tests:
  - a catch-up stores only what changed
  - every process sees the changes another wrote
  - changes are folded into a new generation
  - a known text reuses its vector
  - a class declaration recomputes coverage
- `bounded_reads_test.clj`, `an-index-catch-up-after-one-change-costs-about-the-same-on-a-graph-ten-times-larger`, is red at 9.5×. The allowed ratio is 2×.
- All existing index tests are guards that must stay green: `index_layer_test`, `index_layer_more_test`, `index_processor_test`, `index_processor_more_test` and `signals_test`.

Add your own tests in `index_changes_more_test.clj`, red first, where your design has edges. For example:
- a reader during an `append-changes!` sees the state before or after, never between
- a fold keeps every entry
- the cache notices a change file written by another store instance

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-13b`, branch `slice/13b-incremental-catch-up`. Work only there and **do not commit**.
- **Focused runs:**
  ```
  clojure -M:test ai.obney.ontology.index-changes-test ai.obney.ontology.bounded-reads-test ai.obney.ontology.index-layer-test ai.obney.ontology.index-layer-more-test ai.obney.ontology.index-processor-test ai.obney.ontology.index-processor-more-test ai.obney.ontology.signals-test
  ```
  plus your own namespace.
  - Also run `./scripts/lint.sh` (0 findings) and `python3 scripts/check_obligations.py` (pass).
  - The orchestrator runs the whole suite and the companion suite.
- **Timing tests:** run them with no other heavy JVM of yours running.
- **JVMs:** one at a time, and leave none running. Other JVMs are not yours.

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `scripts/`, `deps.edn`, `companions/`, and the orchestrator's test files and every other existing test.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The whole suite.
- A two-store-instance run.
- Mutation tests:
  - changes appended without the atomic pointer move
  - a fold that drops entries
  - a stale cache after another instance's change
  - the rename's old key not removed
  - a class change not recomputing coverage
  - the checkpoint not recorded on an empty change

## Report back
1. Files changed.
2. The change-file and pointer format, the fold bound, and the cache rule.
3. Focused-run, lint and obligation output, pasted.
4. Red-to-green per test, honestly, including your own mis-steps.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
