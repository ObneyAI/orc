# Handoff: slice 15a (lib: derived indexes and checkpointed catch-up)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the 9 red tests in `test/ai/obney/ontology/index_layer_test.clj` pass while the whole suite stays green. The spec, excerpted verbatim from `specs/ontology.allium`:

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
```

The tests are red today because the namespaces `ai.obney.ontology.embedder` and `ai.obney.ontology.index-store` and the function `o/catch-up-index!` do not exist.

**Not in this slice:** removing `:embedding` and `:embedding-model` from concepts, and moving import resolution onto the index, are slice 15b. Contexts that define no index keep today's `:embed-query` behaviour exactly.

## The mechanism is already proven: prototype P-B
Prototype P-B ran it with two processes and a concurrent reader: 0 checkpoint regressions, each event applied exactly once, and 0 torn reads in 400. Its write-up, verbatim:

```
# Prototype P-B: checkpointed catch-up across two processes

Gates slice 15. It answers three questions:
1. Can a derived index store its checkpoint with its snapshot so that two processes catching up the same index never move the checkpoint backwards and never apply an event twice?
2. Can a new generation be activated so that a reader never sees a half-written one?
3. What does the lib need from the host for this?

**Answer: yes to the first two, with a directory-backed store, a per-key lock and an atomic generation pointer. The host must give a stable store identifier.** The throwaway script ran against the lib branch and Grain's SQLite store at the lib's pin.

## The setup
- **Shared state:** one SQLite event store file and one index root directory, both shared by every process.
- **Two writer processes:**
  - Each creates 40 concepts in the same ontology, and runs catch-up after every third write and once at the end.
  - The fake embedder is a deterministic function of the model and the label.
- **One reader process:** reads the current snapshot 400 times during the race and checks each one against the event log up to its own checkpoint.
- **A verifier:** compares the final snapshot with a sequential build from the whole log.

## The mechanism exercised
- **Index key:** `store-id / tenant / index-definition / model`. Each key has generation directories, a `current` pointer file and a `lock` file.
- **One catch-up runs under the key's lock:**
  - an in-process `ReentrantLock` per key, because Java file locks belong to the whole process and throw when one process takes the same lock twice
  - then a `FileChannel` lock on the key's lock file
  - **The steps:**
    1. Read the current snapshot (the vectors plus the checkpoint, in one file).
    2. Read the events after the checkpoint (Grain `:after`).
    3. Apply them.
    4. Write a new generation directory with its snapshot, through a temporary file and an atomic move.
    5. Atomically move the `current` pointer to it.
- **The checkpoint lives inside the snapshot file,** so the two always change together.

## Results

| Check | Result (3 runs, plus 1 run with a reader) |
|---|---|
| Events applied across both writers | 80 of 80, each exactly once (40 per process) |
| Checkpoint regressions | 0 |
| Final snapshot equals a sequential build | yes, every run |
| Final checkpoint is the last event | yes, every run |
| Reader snapshots torn or inconsistent with their checkpoint | 0 of 400 |

## Consequences for slice 15
1. **Catching up by `:after` the checkpoint is safe on every Grain store.** Event identifiers are assigned inside the serialised write (in-memory `dosync`, SQLite `BEGIN IMMEDIATE`, Postgres per-tenant advisory lock), so no event with a smaller identifier commits later.
2. **The index store is a lib protocol with a directory-backed default.** A host may supply another implementation; storage policy is the host's (P3). The default needs a root directory from the host.
3. **A stable store identifier is required.** The projection cache keys stores by a process-local random identifier when `:ontology/store-id` is absent. Two processes would then build separate indexes. An index read or catch-up without a stable `:ontology/store-id` must be rejected.
4. **Index lifecycle never touches graph events or revisions.** The prototype wrote nothing to the event store during catch-up.
5. **Cost, measured but not solved here:**
   - The prototype rewrote the whole snapshot on every catch-up (28 generations for 80 events).
   - Slice 15 should batch the events a catch-up applies into one generation, which it already does.
   - It should collect superseded generations after a grace period that covers in-flight readers.
   - For large indexes it should write delta segments with periodic compaction. That is the incremental model D11 asks of the ColBERT companion.
6. **The lock order is fixed:** in-process lock, then file lock. Taking only the file lock in one process with two threads throws.
```

## Design you must follow
1. **`ai.obney.ontology.embedder`** (public): `(defprotocol Embedder (model-id [this]) (embed-texts [this texts]))`. `embed-texts` returns one vector per text, in order. It has no implementation in the core; companions such as `embed-djl` provide one later.
2. **`ai.obney.ontology.index-store`** (public):
   - An `IndexStore` protocol: reading a key's current snapshot, writing a new generation and activating it atomically, and running a function under the key's lock.
   - `(directory-index-store root)`, the default implementation, exactly as P-B describes:
     - per-key in-process `ReentrantLock`, then a `FileChannel` lock
     - snapshot and checkpoint in one file per generation, written through a temporary file and an atomic move
     - a `current` pointer file moved atomically
   - Keep the newest two generations and remove older ones after activation.
3. **Index definitions are host configuration** in the context: `:ontology/indexes {index-id {:kind :vector :fields [...] :classes [...]? :embedder <Embedder>}}`, plus `:ontology/index-store` and `:ontology/store-id`.
   - The key is store id, tenant, ontology, index id, a stable hash of `{:kind :fields :classes}`, and `(model-id embedder)`.
   - A missing store id or an undefined index is `:cognitect.anomalies/incorrect`. Never fall back to the projection cache's process-local identity.
4. **`o/catch-up-index!`** `[ctx ontology-id index-id]`, run under the key's lock:
   1. Read the snapshot (`{:checkpoint :entries {[oid uri] {:text :vector}}}`).
   2. Read the ontology's graph events after the checkpoint (Grain `:after`, the ontology's events).
   3. Find the concepts they affect, read each one's current state, and work out what the index should hold for it.
   4. **Update the entries:**
      - **A covered concept whose text changed:** re-embed it. Embed in one `embed-texts` batch per catch-up.
      - **A concept deleted, merged away or no longer covered:** remove it.
      - **A rename:** move the entry.
      - **Class or schema events:** re-evaluate coverage for the ontology's concepts. Re-embed only texts not already held.
   5. Write a new generation only when something changed.
   - It returns `{:checkpoint event-id :applied n}`.
   - It never appends graph events and never changes revisions.
   - **The covered text** is the defined fields joined in order. **The covered concepts** are those whose class closure meets `:classes`, or every concept when `:classes` is absent.
5. **Search's embedding signal.**
   - When the context defines a `:vector` index and the request has no `:embed-query`, the embedding signal is servable with `:query-text` alone.
   - It embeds the query with the index's embedder, then ranks the index's entries by `cosine-similarity`, ties broken by URI.
   - **Which index:** the request may name one with `:index`. With exactly one vector index, that one is used. With several and none named, the signal cannot be served.
   - **`:freshness`:** `:latest` (the default) catches up first; `:available` reads the snapshot as it stands.
   - An embedder failure during the catch-up or the query embedding is a signal failure under slice 12a's rules.
   - The `:embed-query` path is unchanged when the context defines no index.
6. **Docs** for the new namespaces, `catch-up-index!` and the search options.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-15a`, branch `slice/15a-index-layer`. Work only there and **do not commit**.
- **Do not touch the lib's main checkout,** which ORC builds against.
- **Commands:**
  - `clojure -M:test ai.obney.ontology.index-layer-test`, plus `signals-test` and the namespaces you touch
  - `./scripts/lint.sh`, which must report 0 findings
  - `python3 scripts/check_obligations.py`

  Run the full `clojure -M:test` once at the end; it must have 0 failures and 0 errors.
- **JVMs:** one at a time, and leave none running. Other JVMs on this machine are not yours.

## Read first
- `src/ai/obney/ontology/core/operations.clj`: `search`, its signals, and `cosine-similarity`.
- `src/ai/obney/ontology/core/state.clj`: point reads, the graph event types and lifecycle events.
- `src/ai/obney/ontology/core/projection.clj`: `store-key`, which shows why a stable store id is needed.
- `src/ai/obney/ontology/core/constraints.clj`: class closures.
- `test/ai/obney/ontology/index_layer_test.clj` and `signals_test.clj`.

## TDD cycle list: one test at a time, red then green
First create the two namespaces with thin stubs, so the test namespace compiles. Then:
1. `index-work-needs-a-stable-store-identity-and-a-defined-index`
2. `catch-up-is-idempotent-and-never-touches-the-graph`
3. `search-finds-a-concept-written-just-before-it`
4. `a-search-may-read-the-index-as-it-stands`
5. `deletions-renames-and-text-changes-reach-the-index`
6. `an-index-covers-only-the-classes-it-names`
7. `a-model-change-builds-a-new-index-without-touching-concepts`
8. `tenants-have-isolated-indexes`
9. `a-failing-embedder-fails-the-search-unless-partial-results-are-chosen`
10. **New tests of your own,** each red first, in `test/ai/obney/ontology/index_layer_more_test.clj`:
    - two threads catching up one index concurrently, through two `directory-index-store` instances on the same root, apply each change once and never move the checkpoint backwards
    - a reader during a catch-up never sees a half-written generation
    - old generations beyond two are removed
    - a class re-declaration changes coverage

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `docs/adr/` and `scripts/lint/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the red tests. Never weaken a test.
- The concept `:embedding` fields and import resolution (slice 15b), the existing public functions ORC calls, the ORC repository, and the lib's main checkout.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- A two-process catch-up probe.
- Mutation tests:
  - write the checkpoint separately from the snapshot
  - skip the file lock
  - catch up on `:available`
  - forget deletions
  - re-embed unchanged texts
  - key without the model
  - key without the tenant

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. The key layout, the lock order, and how affected concepts are found and re-evaluated.
4. Red-to-green per test, honestly, and anything surprising, including your own mis-steps.

## Disciplines
These are the Core disciplines from the global CLAUDE.md, copied verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Subagents never edit `.allium` files. The orchestrator is the only spec writer.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A generated test that passes before implementation is a finding, not a success.

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: a context that defines no index behaves exactly as after slice 12a, including the `:embed-query` embedding path and every concept field (removing `:embedding` from concepts is slice 15b, not this slice). Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
