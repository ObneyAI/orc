# Handoff: slice 09a (lib: implying rules applied on read)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the 6 red tests in `test/ai/obney/ontology/schema_implications_test.clj` pass while the whole suite stays green. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant SchemaImplicationsAppliedOnRead
        -- Reading a property's relationships returns those of the property and
        -- of every property that refines it, each with its own property,
        -- including the symmetric and inverse views a read shows. Reading a
        -- class's instances returns the instances of the class and of its
        -- subclasses. A transitive property's relationships may be read with
        -- their transitive closure; each inferred relationship is marked as
        -- inferred and is never stored. Asking for the closure of a property
        -- that is not transitive is rejected. Reads that name no property or
        -- class return what they returned before.

value ConceptSelection {
    ontology_identifier: String?
    ontology_identifiers: List<String>?
    scope: Any?
    broader_uri: String?
    class_name: String?
}

value RelationshipSelection {
    property: String?
    concept_uri: String?
    direction: Any?
    transitive: Boolean?
```

The tests are red today because the predicate policy schema rejects `:transitive?` (their fixture registers it). After that, the selection arguments do not exist yet.

**Equivalences (equivalent classes and properties) are slice 09b, not this slice.**

## What earlier slices built (read before you change it)
- **`core/constraints.clj`:**
  - `concept-class` (the entity type, else the scope, else "Concept") and `closure`, which follows superclasses
  - `generalisations` and `refinements`, which follow `:refines`
  - `distinct-values` and `view-violation`, which use `state/edge-views` for symmetric and inverse views
- **`core/state.clj`:** `edge-views`, `canonical-edge` and the concept-edge indexes (`[:indexes :concept-edges [oid uri]]`).
- **`core/operations.clj`** `get-relationships` and `get-concepts`, plus their wrappers in `core.clj` and `interface.clj`.
- **`core/schemas.clj`:**
  - `policy`, a closed schema
  - `rule-changes`, the keys `update-predicate!` may change
  - the read signatures
- **`projection-generation`** is 3. Only raise it if a reducer's output for recorded events changes. This slice adds reads and a stored policy key, so it should not need a raise.

## Design you must follow
1. **`:transitive?`** is a boolean policy key.
   - Accept it in `register-predicate!`, in `create-ontology!`'s initial policies, and as a changeable rule in `update-predicate!` (add it to `rule-changes`).
   - Changing it needs no data check, because it only shapes reads. It reads back as registered.
2. **`get-relationships`** gains an optional selection: `[ctx ontology-id]` and `[ctx ontology-id selection]`, with a closed schema.
   - **Keys:**
     - `:property` is a predicate name.
     - `:concept` is a URI in `ontology-id`.
     - `:direction` is `:outgoing`, the default, or `:incoming` or `:both`. It applies only with `:concept`.
     - `:transitive?` is a boolean. It requires both `:property` and `:concept`.
   - **No selection, or an empty one,** returns exactly what it returns today.
   - **With `:property` p:** return the views a read shows whose predicate is p or any property that refines p, transitively. Use `constraints/refinements` with the queried ontology's policies. Each record keeps its own `:predicate` and its relationship's `:relationship-id`, as today.
   - **With `:concept`:** only views where the concept is the subject (`:outgoing`) or the object (`:incoming`). Read the concept's edges through the concept-edge index, never by scanning every edge.
   - **With `:transitive? true`:**
     - p must be declared `:transitive?`. Otherwise the selection is `:cognitect.anomalies/incorrect`.
     - Return the closure from the concept, in the selection's direction, over the views of p and its refinements.
     - Stored and view records are returned as above.
     - Each inferred pair the read reaches but no relationship states is returned once, as `{:source-ontology-id :source-uri :target-ontology-id :target-uri :predicate p :inferred? true}`, with no `:relationship-id`. A pair that a view also states is not repeated as inferred.
     - The walk terminates on cycles.
     - Nothing is ever stored.
3. **`get-concepts`** gains `:class` in its selection.
   - It returns the concepts whose class closure, computed from their own ontology's declarations, contains the class.
   - An undeclared class has only its own instances.
   - Without `:class`, results are unchanged.
4. **Docs:** update the docstrings of `get-relationships`, `get-concepts`, `register-predicate!` and `update-predicate!`, and the API schemas.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-09a`, branch `slice/09a-implications-on-read`. Work only there and **do not commit**.
- **Do not touch the lib's main checkout** at `/Users/darylroberts/Desktop/Code/ontology-orc-support`. ORC builds against it while another agent works there.
- **Commands:**
  - `clojure -M:test ai.obney.ontology.schema-implications-test`, plus the namespaces you touch
  - `./scripts/lint.sh`, which must report 0 findings
  - `python3 scripts/check_obligations.py`

  Run the full `clojure -M:test` once at the end; it must have 0 failures and 0 errors.
- **JVMs:** one at a time, and leave none running. Other JVMs on this machine are not yours.

## Read first
- `src/ai/obney/ontology/core/operations.clj`: `get-relationships`, `get-concepts` and how relationship views are built today.
- `src/ai/obney/ontology/core/constraints.clj`: the closure helpers.
- `src/ai/obney/ontology/core/state.clj`: `edge-views` and the indexes.
- `src/ai/obney/ontology/core/schemas.clj`: `policy`, `rule-changes`, `::api/concept-selection`-style read schemas and the read signatures.
- `test/ai/obney/ontology/schema_implications_test.clj`.

## TDD cycle list: one test at a time, red then green
Watch each single test pass before writing code for the next, and report each transition honestly. Every agent so far has skipped this.
1. `reading-a-class-returns-its-subclass-instances`. It needs `:transitive?` accepted first, because of the shared fixture.
2. `reading-a-property-returns-its-refinements`
3. `property-reads-follow-symmetric-and-inverse-views`
4. `a-transitive-property-reads-with-its-closure-on-request`
5. `transitivity-can-be-declared-later`
6. `reads-that-name-no-property-or-class-are-unchanged`
7. **New tests of your own,** each red first, in `test/ai/obney/ontology/schema_implications_more_test.clj`:
   - an unknown selection key is rejected
   - `:transitive?` without `:concept` or `:property` is rejected
   - `:direction :both`
   - a property read across a cross-ontology relationship, using the queried ontology's policies
   - a concept read with `:class` across two ontologies in one selection
   - a read with `:concept` does not scan every edge: bound the work, as 08b's probe test does

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `docs/adr/` and `scripts/lint/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the 6 red tests. Never weaken a test.
- The ORC repository and the lib's main checkout.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- Mutation tests:
  - only direct refinements
  - ignore views
  - default the direction to both
  - repeat inferred pairs a view already states
  - skip the transitive check
  - scan every edge for a concept read
  - ignore subclasses

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. How the property set, the views and the closure are computed, and what a concept read touches.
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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: a read that names no property, class or selection returns exactly what it returns after slice 10b. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
