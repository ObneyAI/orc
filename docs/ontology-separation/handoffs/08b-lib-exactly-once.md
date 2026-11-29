# Handoff: slice 08b (lib: exactly-once restrictions)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the 5 red tests in `test/ai/obney/ontology/exactly_once_test.clj` pass, on the in-memory AND SQLite stores, while the whole suite stays green. Slice 08a already built class declarations, property rules, and their checks and footprints; this slice adds the exactly-once part. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant SchemaConstraintsCheckedOnWrite
        -- An ontology declares classes and properties through its own
        -- commands, at any time, including in one batch with the data that
        -- needs them. A concept's class is its entity type; a class's declared
        -- superclasses make its instances instances of those too.
        -- A property may refine more general properties, and may declare a
        -- domain, a range, and that it is functional or inverse-functional. A
        -- class may declare the classes it is disjoint with, and properties its
        -- instances hold exactly once, outgoing or incoming.
        -- The rules hold for every writer, checked against the graph as each
        -- append leaves it, so one batch may create an instance together with
        -- the relationship it requires. A property's rules cover its
        -- refinements: a functional property allows one value across all of
        -- them, and an exactly-once restriction counts all of them. They also
        -- cover every relationship a read shows for the property, including
        -- symmetric and inverse views. Initial predicate policies follow the
        -- same rules as registration.
        -- A relationship's subject is an instance of its property's domain and
        -- its object of its range. No concept is an instance of two disjoint
        -- classes, and a class that would make its instances so cannot be
        -- declared. Class and property hierarchies have no cycles.
        -- A declaration the existing graph already breaks is rejected.
        -- Declarations conflict with every concurrent change to their
        -- ontology. A write that checked a functional, inverse-functional or
        -- exactly-once rule conflicts with a concurrent change to the
        -- relationships it counted.
        -- Schema records carried by imports describe and export the schema;
        -- they are not checked.

rule DeclareClass {
    when: ClassDeclarationRequested(ontology, name, superclasses, disjoint_with, exactly_once)
    requires: nonblank(name)
    requires: declared_class(ontology, name) = null
    requires: superclasses.all(general => declared_class(ontology, general) != null)
    requires: disjoint_with.all(other => declared_class(ontology, other) != null)
    requires: restricted_properties_registered(ontology, exactly_once)
    requires: graph_satisfies_class(ontology, name, superclasses, disjoint_with, exactly_once)
    ensures: ClassDeclaration.created(ontology: ontology, name: name, superclasses: superclasses,
        disjoint_with: disjoint_with, exactly_once: exactly_once)
    ensures: ontology.revision = ontology.revision + 1
}
```

The tests are red today because `declare-class!` rejects the `:exactly-once` key.

## What slice 08a built (read it before you change it)
- **`core/constraints.clj`:**
  - `class-name` and `concept-class`, where a concept's class is its entity type, else its scope, else "Concept"
  - `closure` over `:super-classes`
  - `generalisations` and `refinements` over `:refines`
  - `distinct-values`, which counts distinct endpoints over relationship views (`state/edge-views`, covering symmetric and inverse views)
  - `violation`, plus `counted-reads`, the footprint entries for a counted set
- **`core/commands.clj`:**
  - `declare-class-change`, which writes `:exactly-once []` today
  - the checks in `validate-graph!`, which runs per change, re-checking the relationships of a concept whose class changed
  - `validate-initial-policies!`
- **`core/footprint.clj`:** `counted`, the `:outgoing` and `:incoming` footprint sets, and the overlap rules.
- **`core/state.clj`:** `class-declaration`, which already stores `:exactly-once` from the event, and the `:ontology/class-declared` branch. The reducer's output for recorded events does not change in this slice, so do **not** raise `projection-generation`.
- **`core/prepare.clj`:** `prepare` and `stage-validated`. A batch stages each operation through the single-operation path, so `validate-graph!` runs after every operation.

## Design you must follow
1. **Declaring a restriction.**
   - `:exactly-once` is a vector of `{:property p :direction :outgoing|:incoming}`.
   - Add it to the `declare-class!` request schema (closed), and to the `[:declare-class ...]` operation.
   - p must be a property registered in the ontology, and the direction must be one of the two. Otherwise the request is `:cognitect.anomalies/incorrect`.
   - The declaration reads back with its restrictions.
2. **What the restriction means.**
   - Every instance of the class has exactly one distinct endpoint over its views of p and of every property refining p: one object for `:outgoing`, one subject for `:incoming`.
   - An instance of a subclass is an instance of the class. Use `closure` with the concept's own ontology's declarations.
   - Count with `distinct-values`, so symmetric and inverse views count as they do for functional rules.
3. **When it is checked: against the graph each prepared batch would leave, never in between.**
   - **A single operation is one append.** Check the restrictions after its change: create, update, delete, rename, merge, relationship create, update or retract, and import.
   - **A batch from `grain/prepare` is one append.** Check the restrictions once, against the batch's final state, after its last operation. Operations inside the batch may pass through states that break a restriction, for example a chapter created before its relationship.
   - **A chained batch** (`prepare` with a prior batch) is checked against its own final state, which includes the prior batch. Each prepared batch can be appended on its own, so each one must satisfy the restrictions when it is returned.
   - **Which concepts to check:** every concept the append affects, meaning:
     - concepts created or upserted (including a merge survivor and a rename's new URI)
     - concepts whose class changed
     - both endpoints of every relationship and view the append created, moved or removed, including relationships removed with a deleted or merged concept
   - Never scan the whole ontology on an ordinary write.
   - A violation returns an anomaly naming the instance, the property and the count, and records nothing. Use the category the tests pin, or `:cognitect.anomalies/incorrect` where they pin none.
4. **Declaring a restriction the graph already breaks is rejected.** This is the `graph_satisfies_class` requirement.
   - When a class is declared with restrictions, or with superclasses that carry restrictions, check every existing instance that the declaration brings under a restriction.
   - The existing instances are the concepts whose class closure, including the new declaration, contains a restricted class.
   - This check may scan the ontology's concepts, because declarations are rare.
5. **Footprints.**
   - A write that checked an instance's restriction records the counted sets for that instance, in the restricted direction, over p's refinements and both stored directions of their views. Reuse `counted-reads`.
   - A concurrent change to those relationships then conflicts. That is the test `a-concurrent-relationship-that-breaks-a-restriction-conflicts`, on both stores.
6. **Docs.** Update the `declare-class!` docstring, the `grain/prepare` docstring (restrictions are checked per prepared batch) and the API schemas.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-08b`, branch `slice/08b-exactly-once`. Work only there and **do not commit**.
- **Commands:**
  - `clojure -M:test ai.obney.ontology.exactly-once-test`, plus the namespaces you touch (`schema-constraints-test`, `schema-constraints-more-test`, `prepare-test`, `footprint-test`)
  - `./scripts/lint.sh`, which must report 0 findings
  - `python3 scripts/check_obligations.py`

  Run the full `clojure -M:test` once at the end; it must have 0 failures and 0 errors.
- **JVMs:** one at a time, and leave none running.

## Read first
- `src/ai/obney/ontology/core/constraints.clj`, `footprint.clj` and `prepare.clj`: the whole files.
- `src/ai/obney/ontology/core/commands.clj`: `validate-graph!`, `declare-class-change`, `prepare-change`, `operation-plan` and `run-plan`.
- `src/ai/obney/ontology/core/lifecycle.clj`: `prepare`, for how deletes and merges remove and move relationships.
- `test/ai/obney/ontology/exactly_once_test.clj` and `schema_constraints_test.clj`.

## TDD cycle list: one test at a time, red then green
The two previous agents wrote several tests' worth of code in one pass. Do not: make each test go red to green before starting the next, and report each transition.
1. `exactly-once-restrictions-are-declared-and-readable`
2. `an-instance-is-created-together-with-its-required-relationship`
3. `a-second-or-a-missing-relationship-is-rejected`
4. `declaring-a-restriction-the-graph-breaks-is-rejected`
5. `a-concurrent-relationship-that-breaks-a-restriction-conflicts`
6. **New tests of your own,** each red first, in `test/ai/obney/ontology/exactly_once_more_test.clj`:
   - a chained batch whose first part breaks a restriction is rejected when that part is prepared, and the same changes in one batch commit
   - an incoming restriction over a symmetric property counts both directions
   - renaming the class's only required partner keeps the restriction satisfied
   - an import whose relationship gives an instance a second partner is rejected
   - an ordinary write to an ontology with thousands of instances does not read them all: count concept reads through a probe of the state, or bound the work the check does

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `docs/adr/` and `scripts/lint/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the 5 red tests. Never weaken a test.
- The ORC repository.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- A replay check.
- Mutation tests:
  - check after every operation instead of per batch
  - skip the check on delete, on retract, or on change of class
  - count the exact property only
  - ignore subclass instances
  - skip the declaration-time scan
  - drop the restriction footprint

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. Where the per-append check runs for single operations, batches and chained batches, and how the affected concepts are gathered.
4. The restriction footprint representation.
5. Red-to-green per test, honestly, and anything surprising, including your own mis-steps.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: an ontology that declares no exactly-once restriction behaves exactly as it does after slice 08a. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
