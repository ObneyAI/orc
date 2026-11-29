# Handoff: lib slice 18b (late-interaction indexes and the late-interaction signal)

You are a fresh implementation agent in the **ontology library** repository: a general Clojure library for building, keeping and searching knowledge graphs on Grain. This brief is self-contained.

## Goal
The `:late-interaction` search signal becomes servable.
- A host supplies a late-interaction model, such as ColBERT, which a later companion provides.
- An index of kind `:late-interaction` holds each covered concept's token rows.
- The signal ranks by exact MaxSim, in tight primitive loops.
- The index is derived data like the vector index: checkpointed catch-up, incremental change files, rows reused by text, isolation.
- It is stored in a compact binary form, because EDN cannot hold float arrays.

The spec, excerpted verbatim from `specs/ontology.allium` (DerivedIndexes through LateInteractionIndexes):

```
    @invariant DerivedIndexes
        -- An index is derived data, never a fact about a concept. A host
        -- defines each index: which fields of which classes it covers, and the
        -- embedder that turns their text into vectors. Building, catching up
        -- or rebuilding an index never writes a graph event and never changes a
        -- revision or a guard. A change of embedding model builds a new index
        -- from the concepts' text, with no event written to any concept.
        -- Indexes are isolated by store, tenant, definition and model.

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

    @invariant LateInteractionIndexes
        -- An index may hold, for each covered concept, the token-level rows a
        -- host-supplied late-interaction model gives its text, split into
        -- passages the model chooses. The late-interaction signal ranks such an
        -- index by exact MaxSim: for each query row, the best dot product over a
        -- passage's rows, with positions the model marks skipped counting zero,
        -- summed over the query rows; a concept scores its best passage. Ties
        -- break by URI. Such an index is derived data like any other: kept fresh
        -- by checkpointed catch-up, reusing rows by text, isolated by store,
        -- tenant, definition and model, and stored without loss of precision.
```

## What exists
- **The vector index layer** (`src/ai/obney/ontology/core/index_layer.clj`, `src/ai/obney/ontology/index_store.clj`, `src/ai/obney/ontology/embedder.clj`).
  - Index definitions live in `:ontology/indexes {id {:kind :vector :fields [...] :classes [...] :embedder e}}`.
  - Catch-up appends change files over generations (`append-changes!`), with an in-process snapshot cache per store instance and a text-to-vector lookup kept as metadata.
  - The embedding signal is served from a vector index in `core/operations.clj` (`search`).
  - Read all of these first. The late-interaction kind must reuse this machinery, not copy it.
- **Today `:late-interaction` is never servable.** `operations.clj` reports "no late-interaction provider is configured".
- **The directory store writes EDN** (`pr-str` and `edn/read-string`) for snapshots and change files.
- **Fressian** (`org.clojure/data.fressian` 1.1.0) is already on the classpath through Grain. Declare it explicitly in `deps.edn` if you use it; Fressian writes float arrays natively.
- **P-D measurement.** ORC's current MaxSim (`max-sim` in ORC's colbert-service) is about eight times slower than its arithmetic. It builds `[skip? row]` pairs and destructures them inside a boxed `reduce`. Do not copy that shape.
- **The orchestrator's tests:** `test/ai/obney/ontology/late_interaction_test.clj`, **red now** (the namespace `ai.obney.ontology.late-interaction` is missing). They are mapped in the coverage ledger.

## Design you must follow
1. **New namespace `ai.obney.ontology.late-interaction`** with the protocol `LateInteractionModel`:
   - `(model-id [this])`: a string.
   - `(encode-documents [this texts])`: one value per text, a vector of passages, each `{:rows [float-array ...] :skip boolean-array}` with `:skip` aligned with `:rows`.
   - `(encode-query [this text])`: `{:rows [float-array ...]}`.
   - It may throw.
2. **Index kind `:late-interaction`.**
   - Definition: `{:kind :late-interaction :fields [...] :classes [...] :model m}`. A missing model returns incorrect, as an embedder-less vector index does.
   - Entries are `{:text t :passages [...]}`.
   - Catch-up, change files, folding, the cache, reuse by text, tenant, store and model isolation, and status all go through the existing index layer, generalized by kind, not duplicated.
   - The model id is part of the key, as the embedder's is.
3. **Exact MaxSim, in a namespace of its own** (for example `core/max_sim.clj`):
   - For each query row, take the maximum over a passage's rows of their dot product, where a skipped position offers `0.0` instead of its dot. Sum those maxima. An empty passage scores `0.0`.
   - A concept scores its best passage. Ties break by URI.
   - Implement it with primitive loops over arrays prepared once per stored entry: rows as `float[]`, the mask as `boolean[]`. Use `^floats` and `^booleans` hints, `aget`, primitive `double` accumulators, and no `reduce` over boxed values or destructuring in the inner loops. Turn on `*warn-on-reflection*` for that namespace.
4. **The `:late-interaction` signal** is served when the context defines a late-interaction index.
   - A new request key `:late-interaction-index` names it; it is optional when exactly one is defined.
   - The signal encodes the query with the index's model (`:freshness` behaves as for the embedding signal) and ranks the entries by MaxSim.
   - A model failure is a signal failure (the fault naming the signal, or `:partial`).
   - Without an index, `:signals #{:late-interaction}` returns incorrect naming the signal.
   - Update the `search` docstring and schemas.
5. **Binary storage.**
   - The directory store writes snapshots and change files in a binary form that round-trips float arrays exactly (Fressian, declared in `deps.edn`). This applies to vector entries too.
   - Old EDN index directories must not be misread. Include a storage-format version in the key's digest, so a new format builds a fresh index, which is derived data.
   - Keep the atomic writes, pointer, fold, cache and retry semantics as they are.
6. **Update the docstrings** for `catch-up-index!`, `index-status` and `search`.

## TDD
- Make the orchestrator's tests pass **one at a time**, in file order, and report each red-to-green transition honestly. A whole implementation in one pass is not test-by-test; say so if it happens.
- Add your own tests in `late_interaction_more_test.clj`, red first. For example:
  - a property test that the primitive MaxSim equals a plainly written reference on random rows, masks and passage counts;
  - an EDN-era index directory is not read under the new format;
  - catch-up after one change touches only that concept, using the recording-store pattern from `index_changes_test.clj`.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-18b`, branch `slice/18b-late-interaction`. Work only there and **do not commit**.
- **Focused runs:**
  ```
  clojure -M:test ai.obney.ontology.late-interaction-test ai.obney.ontology.index-layer-test ai.obney.ontology.index-layer-more-test ai.obney.ontology.index-changes-test ai.obney.ontology.index-processor-test ai.obney.ontology.signals-test ai.obney.ontology.reranker-test ai.obney.ontology.api-schemas-test ai.obney.ontology.bounded-reads-test
  ```
  plus your own namespace.
  - Also run `./scripts/lint.sh` (0 findings) and `python3 scripts/check_obligations.py` (pass).
  - The orchestrator runs the whole suite.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `scripts/`, `companions/`, the orchestrator's test, and every other existing test.
- Report any divergence with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The whole suite.
- Mutation tests:
  - a skipped position counted by its dot
  - a document scored by its first rather than its best passage
  - a reference-divergent MaxSim
  - EDN storage restored
  - rows re-encoded for a known text
  - the model id left out of the key
- A timing comparison of the new MaxSim against ORC's.

## Report back
1. Files changed.
2. The storage format and its version.
3. How the index layer generalizes by kind.
4. The MaxSim implementation.
5. Focused-run, lint and obligation output, pasted.
6. Red-to-green per test, honestly.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
