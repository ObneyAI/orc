# Handoff: slice 04 (lib: relationship identifiers, metadata update, retraction)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the red tests in `test/ai/obney/ontology/relationship_test.clj` pass while the whole suite stays green. They encode this spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant RelationshipLifecycle
        -- Every relationship has an identifier, unique within its source
        -- ontology. This includes relationships an import creates and the
        -- hierarchy relationships that mirror a concept's parents.
        -- A caller may choose the identifier of a relationship it creates,
        -- directly or through an import entry, under the rules for concept
        -- identifiers: the same identifier and definition replay the original
        -- result, any other reuse is a conflict, and a retired identifier is
        -- never reused. An import entry for an existing relationship under a
        -- different identifier is a conflict.
        -- Identifiers are fixed when a change is prepared and recorded with it,
        -- so replaying history reproduces them. A relationship recorded before
        -- identifiers existed receives a stable identifier derived from what
        -- recorded it.
        -- Updating a relationship's metadata replaces that metadata. Retracting
        -- a relationship removes it and retires its identifier. Retracting a
        -- relationship that mirrors a concept's parent removes that parent, as
        -- a parent update would. Each records its own change, advances each
        -- affected ontology once and replays its original result on retry.
        -- Delete retires the identifiers of the relationships it removes.
        -- Rename keeps every relationship identifier. Merge keeps the
        -- identifiers of redirected relationships and retires those it drops as
        -- self-links or collisions.
        -- There is at most one relationship per source, predicate and target.
```

```
rule UpdateRelationshipMetadata {
    when: RelationshipMetadataUpdateRequested(relationship, metadata)
    requires: exists relationship
    ensures: relationship.metadata = metadata
    ensures: relationship.source.ontology.revision = relationship.source.ontology.revision + 1
    ensures:
        if relationship.target.ontology != relationship.source.ontology:
            relationship.target.ontology.revision = relationship.target.ontology.revision + 1
}

rule RetractRelationship {
    when: RelationshipRetractionRequested(relationship)
    requires: exists relationship
    ensures: not exists relationship
    ensures: relationship.source.ontology.revision = relationship.source.ontology.revision + 1
    ensures:
        if relationship.target.ontology != relationship.source.ontology:
            relationship.target.ontology.revision = relationship.target.ontology.revision + 1
}
```

`LinkConcepts` also gained a final precondition:

```
requires: requested_relationship_id = null or not relationship_identifier_taken(source.ontology, requested_relationship_id)
```

## Public API to add
Signatures follow `delete-concept!` and `update-concept!`:
- `(update-relationship! ctx ontology-id relationship-id request)`
  - The request is `{:metadata m}` plus the command options `:request-id` and `:expected-revision`.
  - It replaces the metadata.
- `(retract-relationship! ctx ontology-id relationship-id request)`
  - The request is command options only.

For both:
- `ontology-id` is the relationship's **source** ontology.
- They return the relationship result: `:relationship-id`, the endpoints, the predicate, the metadata, `:ontology-id` (the source) and `:revision`.
- A missing relationship returns not-found.
- Each records its own new event type, `:ontology/relationship-metadata-updated` or `:ontology/relationship-retracted`. Register both wherever the existing graph event types are listed: state events, `graph-event-types` and the event schemas.

Also:
- `create-relationship!` accepts an optional `:relationship-id` (a UUID).
- Import relationship entries accept an optional `:relationship-id`.
- Every record from `get-relationships` carries `:relationship-id`. Inverse and symmetric views carry the identifier of the stored relationship they show.
- Each new request schema is closed, so slice 03's schema-derived unsupported-field check covers it. Use the `closed` helper and add schemas next to `delete-request` in `core/schemas.clj`.
- Update the docstrings in `interface.clj` and `docs/usage.md`.

## Constraints you must design for (read the code first)
1. **Identifiers are fixed when a change is prepared, and recorded in the event body.** Grain assigns `:event/id` only at append, so an identifier derived from the event id during `prepare-change` would differ from the one seen on replay. Check `es/->event` and how `prepare-change` uses it to confirm.
   - **Concern:** `:ontology/concept-created` and `:ontology/concept-updated` events build hierarchy (`skos:broader`) edges at apply time, from the concept's `:broader` (`state/add-parents`, `replace-parents`). Those events must carry the identifiers of the edges they create. `replace-parents` already preserves surviving edges.
   - Delta events (`contribution-imported` and the lifecycle events) carry full edge maps in `:changes`, so identifiers ride along.
2. **Legacy events have no edge identifiers.** For each relationship recorded without one, derive a stable identifier from content that is identical on every replay, such as the recording concept's id, the edge key and the recorded timestamp. Never use randomness at apply time. Say which you chose.
3. **Retired relationship identifiers** go in state, next to slice 03's `:retired-ids` for concepts:
   - retraction retires the identifier
   - delete retires the identifiers of the edges it removes
   - merge retires the ones it drops as collisions or self-links (`lifecycle/edge-delta`)
   - rename and merge redirects keep identifiers
4. **Retracting `skos:broader` or `skos:narrower`** removes that parent from the child concept, using the same state path as a parent update, so concept `:broader` and `:narrower` stay consistent with edges (`HierarchyConsistency`).
5. **Imports:**
   - re-importing an existing edge keeps its identifier (today `put-edge` overwrites the edge map)
   - an entry whose `:relationship-id` differs from the existing edge's identifier is a conflict
   - an entry reusing a taken or retired identifier is a conflict
   - so is a duplicate within one import
   - a conflict records nothing
6. **Replay by definition,** for a chosen relationship identifier, mirrors slice 03's `definition-hash` and `claim-identifier` in `core/commands.clj`. Reuse them.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-04`, branch `slice/04-relationship-lifecycle`. The spec, the ledger and the red tests are committed there. Work only there and **do not commit**.
- **Commands:** `clojure -M:test`, `clojure -M:test ai.obney.ontology.relationship-test`, `./scripts/lint.sh` and `python3 scripts/check_obligations.py`.
- **JVMs:** one at a time, and leave none running. Another agent is working in a different repository.

## Read first
- `src/ai/obney/ontology/interface.clj`: `create-relationship!`, `get-relationships`, `delete-concept!`.
- `src/ai/obney/ontology/core.clj`: the slice 03 `supported!` and `schema-keys` derivation.
- `src/ai/obney/ontology/core/commands.clj`: `prepare-change`, `create-relationship` (it already mints a `relationship-id`), `prepare-contribution` (import edges), `definition-hash`, `claim-identifier`, `mutation-guard`.
- `src/ai/obney/ontology/core/state.clj`: `edge-key`, `put-edge`, `remove-edge`, `add-parents`, `replace-parents`, `apply-event`, `retired-ids`, `graph-keys`.
- `src/ai/obney/ontology/core/lifecycle.clj`: `edge-delta`, `redirected-edge`.
- `src/ai/obney/ontology/core/delta.clj` and `indexes.clj`: edge indexes.
- `src/ai/obney/ontology/core/schemas.clj` and `api_schemas.clj`.

## TDD cycle list (one test at a time)
1. `every-relationship-carries-a-stable-identifier`
2. `caller-chosen-relationship-identifier-is-honoured`
3. `chosen-relationship-identifier-already-taken-is-a-conflict`
4. `same-relationship-identifier-and-definition-replays`
5. `a-second-identifier-cannot-duplicate-a-relationship`
6. `import-honours-and-guards-relationship-identifiers`
7. `updating-metadata-replaces-it`
8. `missing-relationships-are-not-found`
9. `retracting-removes-and-retires`
10. `retracting-a-parent-relationship-removes-the-parent`
11. `cross-ontology-retraction-advances-both-ontologies`
12. `lifecycle-keeps-or-retires-relationship-identifiers`
13. `relationship-operations-reject-unsupported-fields`

`merge-keeps-the-identifier-of-a-redirected-relationship` was already green before implementation. It is a guard and must stay green.

The namespace does not compile until `update-relationship!` and `retract-relationship!` exist, so add them as anomaly-returning stubs first.

## Do NOT touch
- `specs/`, `specs/test-coverage.json` and `docs/adr/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions. Never weaken a test.
- The ORC repository.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- A probe of every identifier path: direct, hierarchy, import, legacy-derived, chosen, replay, retire.
- Mutation tests on the retire and keep rules.

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. Where each path's identifier is generated and recorded: direct, hierarchy from create and update, import, lifecycle.
4. The legacy derivation you chose.
5. Anything surprising, including your own mis-steps.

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

