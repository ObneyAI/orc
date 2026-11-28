# Handoff: slice 07 (lib: import options, conflict report, redirects)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the 10 red tests in `test/ai/obney/ontology/import_options_test.clj` pass while the whole suite stays green. They encode this spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant ImportConflictOptions
        -- An import chooses what happens when an entry's incoming value for a
        -- field differs from a stored one: replace it, the default; keep every
        -- stored value and fill only fields that have none; or fail the whole
        -- import, recording nothing. A field's incoming value is the value
        -- replacing would store.
        -- It also chooses what happens when an entry names a deleted URI:
        -- recreate it with a fresh identity, the default; or skip the entry,
        -- together with the parent links and relationships that name it.
        -- A URI that was renamed or merged away leads to the surviving concept
        -- wherever the import names it, unless a live concept holds that URI
        -- again. The way follows the survivor's own later renames and merges,
        -- never a later concept at a URI it passed through. A URI whose
        -- survivor was later deleted counts as deleted.
        -- The result reports every field whose incoming value differs from the
        -- stored one, with both values; every deleted URI the import named,
        -- with the event that deleted it; and every redirected URI with its
        -- survivor. A failed import reports its conflicts the same way. A
        -- deletion prepared in the same batch has no recorded event yet, so the
        -- report names that URI without one. A relationship's metadata is one
        -- field.
```

All 10 tests are red for the right reason today. The options are rejected as unsupported fields, a renamed or merged URI is re-created as a duplicate, and results carry no report.

## What today's code does (probed by the orchestrator)
- **A re-import replaces stored concept values.** `state/put-concept` merges the stored record with the entry, so fields the entry omits keep their stored values. Fields the lib defaults still overwrite: `:entity-type` comes from the entry, else `:scope`, else `"Concept"`.
- **A re-import replaces a relationship record whole.** `state/put-edge` stores the new edge. An entry without `:metadata` removes stored metadata, and the relationship's `:created-at` is reset. Keep both under `:replace`, the default.
- **A deleted URI is re-created with a fresh identifier.** A chosen identifier that was retired is rejected (slice 03, `:retired-ids`).
- **A renamed or merged URI is re-created as a duplicate concept at the old URI.** This slice changes that, as decided.
- **Lifecycle events** (`:ontology/concept-deleted`, `:ontology/concept-renamed`, `:ontology/concepts-merged`, built in `core/lifecycle.clj` `prepare`) carry `:old-uri`, `:new-uri` (nil for a delete; the target's URI for a merge), `:changes` and `:result {:concept-id :uri}`. In `state/apply-graph-event` the event map also carries its stored `:event/id`.

## Design you must follow
1. **Options.**
   - `:on-existing`: `:replace` (the default), `:keep` or `:fail`.
   - `:on-deleted`: `:recreate` (the default) or `:skip`.
   - Add them to `::api/import-fields` in `core/schemas.clj`, so that `import-contribution!`, `import-rdf!` and `grain/prepare`'s `:import-contribution` operation all accept them.
   - An unknown value is `:cognitect.anomalies/incorrect`.
   - The options are part of the request, so a retry with different options is a different payload. Keep slice 03's payload rule.
2. **Incoming values and conflicts.**
   - A field's incoming value is what `:replace` would store. That covers lib defaults such as `:entity-type`, and, for a relationship, the entry's `:metadata` or nil.
   - A conflict is a field where the stored record has a value and the incoming value differs.
   - Compare every top-level stored field except identity and bookkeeping: `:concept-id`, `:uri`, `:ontology-id`, `:relationship-id`, endpoints and predicate, `:source-id`, `:provenance`, `:created-at` and `:updated-at`. Derived views (`:narrower`, `:related`, `:relations`) are not stored fields.
   - A map or vector value compares as a whole. `:broader` compares as a set of parent URIs, after redirects.
   - A field "has none" when the stored record lacks it, or holds nil or an empty collection.
3. **The three behaviours.**
   - **`:replace`:** today's outcome exactly, plus the report.
   - **`:keep`:**
     - Keep every stored value and fill only fields that have none.
     - A concept that gains nothing is left unchanged: no upsert in the delta.
     - A concept that gains a field keeps its stored bookkeeping, apart from `:updated-at`.
     - A stored relationship's metadata is kept, but filled when it has none.
   - **`:fail`:**
     - If there is any conflict, return a `:cognitect.anomalies/conflict` anomaly, whose message names every conflicting URI, plus `:conflicts`, the same report.
     - Record nothing.
     - Deleted URIs are not conflicts; `:on-deleted` governs them.
4. **The report.** Every import result, including a retry's stored result, carries three vectors. Each is always present, possibly empty, and sorted deterministically:
   - `:conflicts`
     - For a concept: `{:uri <stored concept's URI> :field <k> :stored <v> :incoming <v>}`. For a redirected entry, the stored concept is the survivor.
     - For a relationship: `{:relationship-id <id> :subject <uri> :predicate <p> :object <uri> :field :metadata :stored <v> :incoming <v>}`, in the stored orientation.
   - `:deleted`: `{:uri <named URI> :deleted-by <event id>}`. Omit `:deleted-by` when the deleting event is in the same unappended batch (chained `grain/prepare`).
   - `:redirected`: `{:uri <named URI> :survivor <survivor's current URI>}`.
5. **URI fates.** Add a derived index to the graph state, maintained by the lifecycle branch of `apply-graph-event`, next to `:retired-ids`.
   - **Following identities.**
     - Record which concept identity last held each removed URI.
     - Record each retired identity's fate: merged into identity X, or deleted by event E.
     - A rename keeps its identity, so a renamed URI's identity stays live at its new URI.
   - **Resolving a URI the import names:**
     - If a live concept holds the URI, use it, with no redirect.
     - Otherwise follow identities: a live identity redirects to its current URI; a merged one follows its target; a deleted one makes the URI deleted, with that event.
     - Never follow a URI chain. A later concept at an intermediate URI must not capture the redirect.
   - **Keep the index in the cached state.** It must survive `indexes/ensure-indexed` and the `graph-keys` selection.
   - **Bump the `:version` of `:ontology.graph/state`, and of any other read model whose output changes.** Hosts may keep a persistent projection cache whose key includes the query and the version, but not the reducer. Without the bump, a host's cached state from before this slice would never gain the index.
6. **Redirects reach every URI the import names.**
   - Fold the redirect into the same `rewrite` function that `prepare-contribution` already applies for label resolution. It then reaches entries, `:broader`, relationship endpoints, the TBox and ABox, and triples alike.
   - Redirect before label resolution, so resolution sees surviving URIs.
   - Keep today's handling when two entries land on one concept.
7. **Skipping.**
   - Under `:skip`, drop:
     - every entry whose URI resolves to deleted
     - those URIs from other entries' `:broader`
     - every relationship that names them
   - Under `:recreate`, an entry creates a fresh identity, as today.
   - A deleted URI named only in a parent link or relationship is still reported in `:deleted`. Under `:recreate` it is otherwise handled as today.
8. **Footprints (slice 06) stay exact.**
   - An import already reads the URIs its entries and relationships name, and it changes the survivors it writes.
   - Make sure the footprint covers every URI the import named, including redirected and skipped ones. A concurrent change to a named URI or to a survivor must then conflict.
   - Imports that resolve by label keep the whole-ontology guard.
9. **Docs.** Update the docstrings of `import-contribution!` and `import-rdf!` in `interface.clj`, plus the input and output API schemas. Mention the options in `grain/prepare`'s docstring.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-07`, branch `slice/07-import-options`. The spec, the ledger and the red tests are committed there. Work only there and **do not commit**.
- **Commands:**
  - `clojure -M:test ai.obney.ontology.import-options-test`, plus any test namespace you touch
  - `./scripts/lint.sh`
  - `python3 scripts/check_obligations.py`

  Run the full `clojure -M:test` once, at the end.
- **JVMs:** one at a time, and leave none running. Another agent may work in the ORC repository.

## Read first
- `src/ai/obney/ontology/core/commands.clj`: `prepare-contribution`, `matching-edge` and `merge-records`.
- `src/ai/obney/ontology/core/state.clj`:
  - `put-concept`, `put-edge`
  - `apply-graph-event`, especially its lifecycle branch, plus `retired-ids` and `graph-keys`
  - the `defreadmodel` declarations
- `src/ai/obney/ontology/core/lifecycle.clj`: `prepare` and the lifecycle event bodies.
- `src/ai/obney/ontology/core/footprint.clj`: `of-event` and `read-concepts`.
- `src/ai/obney/ontology/core/schemas.clj`: `::api/import-fields`, `::api/contribution-request`, `::api/rdf-request` and the import result schema.
- `src/ai/obney/ontology/core/prepare.clj` and `grain.clj`: chained batches.
- `test/ai/obney/ontology/import_options_test.clj` and `support.clj`.

## TDD cycle list (one test at a time, red then green)
1. `unknown-option-values-are-rejected`
2. `replacing-is-the-default-and-every-conflict-is-reported`
3. `keeping-keeps-stored-values-and-fills-empty-fields`
4. `failing-rejects-the-import-and-records-nothing`
5. `relationship-metadata-is-one-field`
6. `deleted-uris-are-recreated-by-default-or-skipped-and-always-reported`
7. `renamed-and-merged-uris-land-on-the-surviving-concept`
8. `redirects-follow-the-survivor-never-a-later-holder-of-a-passed-uri`
9. `a-uri-whose-survivor-was-deleted-counts-as-deleted`
10. `redirects-and-skips-apply-wherever-the-import-names-a-uri`
11. **New tests of your own,** each red first. Put them in a new namespace, `test/ai/obney/ontology/import_options_more_test.clj`:
    - a chained `grain/prepare` batch that deletes a URI and then imports it: the report names the URI without `:deleted-by`
    - one redirect and one deleted report on BOTH the in-memory and the SQLite store (follow `footprint_test.clj`'s `on-each-backend`)
    - a concurrent rename of a survivor makes a prepared import that was redirected to it conflict

## Do NOT touch
- `specs/`, `specs/test-coverage.json` and `docs/adr/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the 10 red tests. Never weaken a test.
- The ORC repository.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- Probes of `:keep` and `:fail` on real re-import shapes, and redirect chains through rename, merge and delete.
- A replay check: export a snapshot, replay the log into a fresh store, and compare snapshots and reports.
- Mutation tests:
  - follow URI chains instead of identities
  - let a redirect win over a live holder
  - report conflicts under `:keep` only
  - compare bookkeeping fields
  - skip an entry without dropping its relationships
  - drop the read-model version bump

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. The fate index's representation, and how resolution walks it.
4. How each option changes the prepared delta, and where the report is computed.
5. Which read-model versions you bumped, and why.
6. Anything surprising, including your own mis-steps. Follow the TDD cycle one test at a time and report it honestly.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: the options, the report, and redirects to survivors. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
