# Handoff: slice 06 (lib: footprint guard; one revision per append)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the red tests in `test/ai/obney/ontology/footprint_test.clj` pass, on the in-memory AND SQLite stores, while the whole suite stays green. They encode this spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant FootprintConflicts
        -- A write conflicts only with concurrent changes to its footprint: the
        -- concepts it read or changed, the relationships it touched, the
        -- identifiers and URIs it claims, and the hierarchy it validated, which
        -- is the outgoing hierarchical relationships of every ancestor it
        -- visited. Concurrent writes with disjoint footprints in one ontology
        -- both commit.
        -- Predicate registration, schema changes, imports that resolve by label
        -- or embedding, and any write pinned to an expected revision conflict
        -- with every concurrent change to their ontologies. Every footprint also
        -- conflicts with a concurrent predicate registration or schema change.

    @invariant OneRevisionPerAppend
        -- An ontology's revision counts the appends that changed it, in commit
        -- order. Every append advances each ontology it changed exactly once,
        -- however many changes it holds, so revisions are dense. Writers never
        -- stamp revisions: results and retries read the revision of their
        -- append from the log. A snapshot at a revision contains every change
        -- of the appends up to it and none of the later ones.
```

Three tests are already green: `overlapping-writes-conflict`, `a-concurrent-hierarchy-cycle-is-caught` and `whole-ontology-guards-remain-where-required`. Today's whole-ontology guard catches every overlap. They guard against making the new guard too permissive, and must stay green.

Functional and disjointness footprints arrive in slice 08, with those schema checks. They are not part of this slice.

## Constraints from Grain
Read from Grain's source by prototype P-A and verified on both stores.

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



## Design you must follow
1. **Footprints are computed during preparation.** `prepare-change` and the `*-change` constructors know exactly what each operation read and changed:
   - **concepts:** qualified keys and identifiers, including relationship endpoints that were read
   - **relationships:** keys and identifiers touched
   - **claims:** the URIs and identifiers claimed, for concept, relationship and ontology creation
   - **hierarchy:** every ancestor visited during hierarchy validation; a concurrent change to any visited ancestor's outgoing hierarchical relationships is an overlap
2. **The guard stays one Grain `:cas`.**
   - Query: the ontology's graph events since the read head, as today.
   - Predicate: does any event overlap the footprint? Decide overlap from each event's recorded changes or tags. Grain tag filters are AND, so "any of these concepts" must live in the predicate, not the query.
   - The guard must stay mergeable by slice 05's `merge-guards`: a leaf with `:types`, `:tags`, `:after` and a `:predicate-fn`.
3. **These keep the whole-ontology guard:**
   - predicate registration
   - schema changes (imports carrying `:tbox`)
   - imports with a resolution policy that matches by label or similarity
   - any operation carrying `:expected-revision`
   Every footprint guard ALSO conflicts with any concurrent predicate registration or schema change on its ontologies.
4. **One revision per append.**
   - An ontology's revision is the number of appends that changed it, in commit order. Every append ends with one `:grain/tx` marker listing its event IDs, and the events of an append precede their marker. Counting appends from the log is therefore exact. Choose a mechanism that is exact on both stores and with cached projections, and say which.
   - Writers never stamp revisions. Remove precomputed `:revision` values from events and from stored retry results, or stop trusting them.
   - Single-operation results (`create-concept!` and the rest) report the revision of their own append, read from the log after the append. Four concurrent disjoint writes must get four distinct revisions.
   - A retry by `:request-id` reports the original append's revision.
   - Results returned by `grain/prepare` cannot know their revision before the host appends. Document that, and either omit `:revision` from batch results or mark it unknown.
   - `export-snapshot` at revision N contains exactly the appends up to N.
5. **Keep `prepare-vocabulary`, chained batches and merged host guards working.** Today's `prepare_test`, `grain_test`, `identity_test`, `relationship_test` and `durable_test` must stay green unchanged.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-06`, branch `slice/06-footprint-guard`. The spec, the ledger and the red tests are committed there. Work only there and **do not commit**.
- **Commands:** `clojure -M:test`, `clojure -M:test ai.obney.ontology.footprint-test`, `./scripts/lint.sh` and `python3 scripts/check_obligations.py`.
- **JVMs:** one at a time, and leave none running. Another agent works in the ORC repository.

## Read first
- `src/ai/obney/ontology/core/commands.clj`: `prepare-change`, `mutation-guard` and every `*-change` constructor.
- `src/ai/obney/ontology/core/prepare.clj` and `grain.clj`: slice 05's prepare and merge.
- `src/ai/obney/ontology/core/state.clj`:
  - `revision`, `read-state`, `read-head`, `apply-event`
  - how `:revisions` is maintained
  - `metadata-state` and `history-state` (historical reads by revision)
- `src/ai/obney/ontology/core/streams.clj`: `event-tags`.
- `src/ai/obney/ontology/core/projection.clj`: caching.
- `src/ai/obney/ontology/core/operations.clj`: `dispatch!`, the single-operation result path.
- `test/ai/obney/ontology/durable_test.clj`: competing-writes and revision tests that must keep passing.

## TDD cycle list (one test at a time, red then green)
1. `unrelated-concurrent-writes-both-commit`
2. Keep `overlapping-writes-conflict`, `a-concurrent-hierarchy-cycle-is-caught` and `whole-ontology-guards-remain-where-required` green after each change.
3. `revisions-advance-once-per-append`
4. `snapshots-never-show-half-an-append`
5. `results-and-retries-read-their-revision-from-the-log`

## Do NOT touch
- `specs/`, `specs/test-coverage.json` and `docs/adr/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions. Never weaken a test.
- The ORC repository.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- Racing probes on both stores.
- Mutation tests:
  - drop the hierarchy footprint
  - drop the endpoint-read footprint
  - drop the predicate-registration conflict
  - count revisions per event instead of per append

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. The footprint representation, and how the predicate decides overlap.
4. The revision mechanism, including how retries and historical snapshots get theirs.
5. Anything surprising, including your own mis-steps. Follow the TDD cycle one test at a time and report it honestly.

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

