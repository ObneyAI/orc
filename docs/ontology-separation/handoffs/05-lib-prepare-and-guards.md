# Handoff: slice 05 (lib: batch `prepare`, combinable guards, merge helper)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the red tests in `test/ai/obney/ontology/prepare_test.clj` pass, on the in-memory AND SQLite stores, while the whole suite stays green. They encode this spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant PreparedBatchesChain
        -- A host may prepare any batch of library operations against current
        -- state: ontology and concept creation, concept update, delete, rename
        -- and merge, relationship creation, metadata update and retraction,
        -- predicate registration and import. Each operation accepts the fields
        -- of its single-operation form and is validated the same way.
        -- Preparing validates the whole batch as one change and returns its
        -- events, each operation's result and one guard, without recording
        -- anything. Any invalid operation rejects the whole batch.
        -- A batch may extend an earlier prepared batch: its operations see the
        -- earlier ones, and the result carries the events of both and one guard
        -- covering both.
        -- Committing the events under the guard in the host's own append makes
        -- the batch visible together with the host's events. A stale batch
        -- fails as a unit.
        -- The library's single operations behave as one-operation batches that
        -- the library commits itself.

    @invariant GuardsMerge
        -- Guards combine into the single check one append allows. A merged guard
        -- rejects exactly when at least one of its guards would reject, and it
        -- can itself be merged again.
        -- Every guard records the read position it was validated against; a
        -- guard prepared against an empty history starts from the beginning.
        -- Read limits and ordering apply to each guard's own view, never to the
        -- combined read.
```

The contract gained `prepare: (operations: List<Any>, prior: Any?) -> Any` and `merge_guards: (guards: List<Any>) -> Any`.

## Public API to add, in `src/ai/obney/ontology/grain.clj`
- `(prepare ctx operations)` and `(prepare ctx operations prior)`
  - `operations` is a vector of `[operation args]`. The operations are `:create-ontology`, `:create-concept`, `:update-concept`, `:delete-concept`, `:rename-concept`, `:merge-concepts`, `:create-relationship`, `:update-relationship`, `:retract-relationship`, `:register-predicate` and `:import-contribution`.
  - `args` is the single-operation request. Positional identifiers go in the map: `:ontology-id`, `:concept-id`, `:relationship-id`. The tests show each shape.
  - Validate each operation exactly as its single-operation function does: slice 03's schema-derived unsupported-field check, identifier checks, then the command's own validation. Reuse; don't duplicate.
  - An unknown operation keyword returns an `incorrect` anomaly naming it.
  - Any failing operation rejects the whole batch with its anomaly.
  - It records nothing. It returns a Grain command result, `{:command-result/events [...] :command-result/data {:results [...]} :command-result/cas guard}`. Results are in operation order and include the earlier batch's results when chained.
  - **Chaining.** With `prior` (an earlier prepared result), the new operations validate against the state that includes the earlier batch's events. The result carries the earlier events plus the new ones, and one guard covering both. That guard's read position is the store position the earlier batch read, because the earlier events are not in the store yet. Merging the earlier guard with the new one is fine.
- `(merge-guards & guards)` returns one guard that is valid as a Grain `:cas`. Merged guards can be merged again: keep the children on the result and flatten.

## How Grain evaluates a compare-and-set
Read from Grain's source by prototype P-A. Verified on both stores.

## How Grain evaluates a compare-and-set (read from source)

- **The check is serialised with the write in both stores.**
  - In memory, `append` runs the guard read and the guard function inside one `dosync`.
  - In SQLite, `append-direct` runs them inside `BEGIN IMMEDIATE`, with a busy retry.
- **The query semantics match.**
  - `:types` is a set.
  - `:tags` is an AND filter: in SQLite, `HAVING COUNT(DISTINCT tag) = n`.
  - `:after` is the strict event-id position.
  - `:limit` and `:reverse?` are also supported.
- **Guard functions see tags in both stores.** SQLite rebuilds `:event/tags` from the stored body, so a merged guard's per-child re-filter works on both.
- **Tag values must be `[keyword uuid]`, and every event type needs a registered schema.** The lib already maps its keys to name-based UUIDs.
- **Every append writes a `:grain/tx` marker event listing the append's `:event-ids`.** Final event IDs are assigned only at append (`backend/prepare-append`), so an ID derived from an event ID during preparation differs from the stored one.

## The merge rule that was exercised

```clojure
(merge-guards g1 g2 ...)
;; :types        union, or nil when any child has nil types
;; :tags         intersection
;; :after        required on every child; the minimum is used
;; :predicate-fn realises the events once, then requires every child's own
;;               predicate over the child's re-filtered view: its types, tags,
;;               :after, then its :limit and :reverse?
;; The merged query never carries :limit or :reverse?.
```



## Prototype P-A consequences you must honour
## Consequences for slices 05 and 06

1. **The merged guard must never carry `:limit`.** The lib's current guard uses `:limit 1` with an emptiness predicate; under a merge, limits apply only per child.
2. **`:after` is required on every guard.** Today's creation guard, by request tag, has none. `prepare` must give every guard the read head it validated against.
3. **Read cost scales with the events since the read head,** not with store size. SQLite streams each type from `(tenant_id, type, id)` starting after the head. Even the worst case above is acceptable, because normal heads are recent.
4. **Revisions per append are derivable from `:grain/tx` markers.** A naive derivation reads every marker in the tenant, so slice 06 should keep a per-ontology count, or stamp a batch identity during preparation and count distinct batches. Either way the count comes from the log, never from the writer.
5. **Identifiers that must survive replay are chosen during preparation and recorded in the event body.** This is the slice 04 rule, now confirmed against Grain's source.


## Guard semantics in THIS slice
- Keep today's footprint, `mutation-guard` in `core/commands.clj`: whole ontology, connected ontologies, or the request tag for creation. Slice 06 replaces it with fine-grained footprints and one revision per append; do NOT do that here.
- Every guard must carry `:after`, the store read position its state was read at. For an empty history it is present and nil.
- **The merge:**
  - Merged `:types` is the union, or absent when any child has none. Merged `:tags` is the intersection.
  - Merged `:after` is the minimum, or nil when any child's is nil.
  - No `:limit` or `:reverse?` on the merged guard.
  - `:predicate-fn` realises the events once, then requires every child's predicate over that child's re-filtered view: its types, its tags as a subset, ids after its `:after`, then its `:limit` and `:reverse?`.
  - Event IDs are time-ordered UUIDs. Compare them in the store's order, and confirm how `es/read` applies `:after` so the re-filter matches it exactly.
- **The merge must not change any single guard's behaviour.** `(merge-guards g)` rejects exactly when `g` does.

## The rebuild
- `prepare-vocabulary` and the single-operation commands (the `defcommand` handlers behind `create-concept!` and the rest) are rebuilt on the same preparation path. One path validates every operation, whether single, batched or vocabulary.
- **Every existing lib test must stay green unchanged.** This includes `grain_test`, `mutation_test`, `durable_test` and `identity_test`.
- Do not change revision numbering in this slice (slice 06).

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-05`, branch `slice/05-prepare-and-guards`. The spec, the ledger and the red tests are committed there. Work only there and **do not commit**.
- **Commands:** `clojure -M:test`, `clojure -M:test ai.obney.ontology.prepare-test`, `./scripts/lint.sh` and `python3 scripts/check_obligations.py`. The `:test` alias includes the SQLite store.
- **JVMs:** one at a time, and leave none running.

## Read first
- `src/ai/obney/ontology/grain.clj`: `prepare-vocabulary` and `stage` (the pattern you are generalising).
- `src/ai/obney/ontology/core/commands.clj`: `prepare-change`, `mutation-guard`, `command-result`, every `*-change` constructor and every `defcommand`.
- `src/ai/obney/ontology/core.clj`: the public wrappers with slice 03's validation (`supported!`, `schema-keys`).
- `src/ai/obney/ontology/core/operations.clj`: `dispatch!`.
- `src/ai/obney/ontology/core/state.clj`: `read-state`, `read-request`, `apply-event`, and how `:read-head` and `:read-ontology-ids` are set.
- Grain's in-memory and SQLite append and read paths, under `~/.gitlibs/libs/obneyai/grain-core-v2/dbf5b5229aad09785e40f71e96adf65c90f971d5/components/event-store-v3/` and `event-store-sqlite-v3/`.

## TDD cycle list (one test at a time, red then green)
1. `every-guard-records-its-read-position`
2. `merged-guards-never-limit-the-combined-read`
3. `merged-guards-reject-exactly-when-any-input-would`
4. `prepared-batch-commits-with-host-events-in-one-append`
5. `stale-prepared-batch-fails-as-a-unit`
6. `chained-batch-sees-earlier-operations`
7. `prepare-validates-the-whole-batch`
8. `prepare-accepts-every-library-operation`
9. Rebuild `prepare-vocabulary` and the single operations on the shared path. Keep the full suite green.

The namespace won't compile until `prepare` and `merge-guards` exist, so add anomaly-returning stubs first.

## Do NOT touch
- `specs/`, `specs/test-coverage.json` and `docs/adr/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions. Never weaken a test.
- The ORC repository.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- A probe of chained batches, guard merging across stores, and racing commits.
- Mutation tests on the merge: drop a child's re-filter, keep a merged `:limit`, take the max `:after`.

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. The guard shape you emit, and how `:after` is chosen, including for chains and empty history.
4. How the single operations and `prepare-vocabulary` now share the path.
5. Anything surprising, including your own mis-steps. Follow the TDD cycle one test at a time; the last two slices did not.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).

