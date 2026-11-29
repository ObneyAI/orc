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
