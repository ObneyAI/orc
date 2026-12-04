# Handoff: slice 08a (lib: declared classes and properties, checked on write)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the red tests in `test/ai/obney/ontology/schema_constraints_test.clj` pass, on the in-memory AND SQLite stores, while the whole suite stays green. Slice 08b adds the exactly-once restrictions later: `test/ai/obney/ontology/exactly_once_test.clj` stays red in this slice, and you must not edit it.

The tests encode this spec, excerpted verbatim from `specs/ontology.allium`:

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
        -- them, and an exactly-once restriction counts all of them.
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

rule RegisterPredicate {
    when: PredicateRegistrationRequested(ontology, predicate, cross_ontology, symmetric, inverse, hierarchical,
        refines, domain, range, functional, inverse_functional)
    requires: nonblank(predicate)
    requires: registered_policy(ontology, predicate) = null
    requires: refines.all(general => registered_policy(ontology, general) != null)
    requires: domain = null or declared_class(ontology, domain) != null
    requires: range = null or declared_class(ontology, range) != null
    ensures: PredicatePolicy.created(ontology: ontology, predicate: predicate,
        cross_ontology: cross_ontology, symmetric: symmetric, inverse: inverse, hierarchical: hierarchical,
        refines: refines, domain: domain, range: range, functional: functional,
        inverse_functional: inverse_functional)
    ensures: ontology.revision = ontology.revision + 1
}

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

In this slice:
- **Exactly-once is out of scope.**
  - A class declaration reads back with `:exactly-once []`, and its request schema does not accept `:exactly-once` yet.
  - The `restricted_properties_registered` requirement and the exactly-once part of `graph_satisfies_class` belong to 08b.
- **`imported-schema-records-are-not-checked` already passes today.** It guards today's behaviour and must stay green.

## Decisions already made (do not revisit)
- **A concept's class is its `:entity-type`.**
  - There is one class per concept. Its declared superclasses, followed transitively, make it an instance of those classes too.
  - A keyword entity type such as `:domain` is compared by its string form without the colon, so `:domain` and `"domain"` are one class.
  - An entity type nobody declared is a class with no rules and no superclasses.
- **A property's rules live in its registered predicate policy.** The new policy keys are:
  - `:refines`: a vector of registered predicates
  - `:domain` and `:range`: declared class names
  - `:functional?` and `:inverse-functional?`
  - A policy reads back exactly as registered.
- **A class's rules live in a class declaration:** `{:class name :super-classes [...] :disjoint-with [...]}`, read back with `:exactly-once []`.
  - Declare it with a new `o/declare-class!` `[ctx ontology-id request]`, or with the `grain/prepare` operation `[:declare-class {:ontology-id ... :class ...}]`.
  - A class is declared once; a second declaration is a `:cognitect.anomalies/conflict`.
  - Superclasses and disjoint classes must already be declared. An unknown reference is `:cognitect.anomalies/incorrect`.
  - Hierarchies therefore cannot cycle.
  - `get-ontology` returns the declarations under `:classes`, keyed by class name.
- **Disjointness is checked on class declaration.** Reject a class whose closure contains two classes declared disjoint, in either direction. A concept can then never be an instance of two disjoint classes, because its class is a declared, satisfiable class or an undeclared one with no rules.
- **Imported TBox and ABox records stay descriptive.** They are stored and exported as today, never checked.

## Design you must follow
1. **Where declarations live.**
   - Store class declarations next to predicate policies, under the ontology in graph and metadata state, for example `[:ontologies oid :classes name]`.
   - The `policies` read model and `with-policies` then carry them to every state that validates writes.
   - Record a new event type, for example `:ontology/class-declared`, registered with `defschemas` like the other events.
2. **The checks**, in `commands/validate-graph!` or a new namespace it calls. Use the state the change leaves.
   - **Domain and range.** For every affected relationship with predicate q, take each property p in q and its generalisations, which are `:refines` followed transitively.
     - If p declares a domain, the subject's class closure must contain it.
     - If p declares a range, the object's class closure must contain it.
     - Compute each concept's closure from its own ontology's declarations.
   - **Functional.** For each functional p among q and its generalisations, the subject has at most one distinct object over the outgoing relationships whose predicate is p or any property refining p, transitively.
   - **Inverse-functional:** the same, for distinct subjects of the object's incoming relationships.
   - **Affected relationships** include:
     - the relationships a change creates, moves (merge, rename) or re-validates
     - every relationship incident to a concept whose entity type changes, so that a change of class is checked against the concept's relationships
   - **Violations** return an anomaly and record nothing. Follow the categories the tests pin.
3. **Footprints (slice 06's guard, in `core/footprint.clj`).**
   - `:ontology/class-declared` is a whole-ontology change in `changed-sets`, like `:ontology/predicate-registered`, and a class declaration takes the whole-ontology guard.
   - A write that checked a functional rule records "the outgoing relationships of subject s whose predicate is in P". It overlaps a concurrent event that changed a relationship from s with a predicate in P.
   - An inverse-functional check records the same for the incoming relationships of the object.
   - Domain and range checks already read the endpoints, which slice 06 records, so a concurrent change of an endpoint's class conflicts.
4. **Raise `projection/projection-generation` to 2.** The policy, metadata and state reducers now output class declarations. Hosts' persistent caches must not serve the old output.
5. **API and docs.**
   - Add `declare-class!` to `interface.clj` with a docstring in the style of its neighbours, and add its schema.
   - Extend the `policy` schema and the `register-predicate!` docstring, the `get-ontology` output, the `grain/prepare` docstring and `operation-plan`.
   - Closed schemas (slice 03) must keep rejecting unknown keys.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-08a`, branch `slice/08a-schema-declarations`. The spec, ledger and red tests are committed there. Work only there and **do not commit**.
- **Commands:**
  - `clojure -M:test ai.obney.ontology.schema-constraints-test`, plus any namespace you touch
  - `./scripts/lint.sh`, which must report 0 findings
  - `python3 scripts/check_obligations.py`

  Run the full `clojure -M:test` once at the end. Only `exactly_once_test` may fail there.
- **JVMs:** one at a time, and leave none running.

## Read first
- `src/ai/obney/ontology/core/commands.clj`: `validate-relationship!`, `validate-graph!`, `register-predicate-change`, `whole-ontology?`, `write-guard`, `prepare-change` and `operation-plan`.
- `src/ai/obney/ontology/core/state.clj`:
  - `metadata-event`, `with-policies`, `apply-graph-event` (its `:ontology/predicate-registered` branch) and `graph-keys`
  - the `defreadmodel` declarations
- `src/ai/obney/ontology/core/footprint.clj`: the whole file.
- `src/ai/obney/ontology/core/projection.clj`: `projection-generation`.
- `src/ai/obney/ontology/core/schemas.clj`: `policy`, the event schemas and `::api` request and result schemas.
- `src/ai/obney/ontology/core/operations.clj`, `prepare.clj`, `grain.clj` and `interface.clj`: how `register-predicate!` is wired end to end. Follow the same path for `declare-class!`.
- `test/ai/obney/ontology/schema_constraints_test.clj` and `footprint_test.clj`.

## TDD cycle list (one test at a time, red then green; really one at a time)
1. `declared-classes-and-properties-are-readable`
2. `class-declarations-are-checked`
3. `property-registrations-are-checked`
4. `relationships-respect-domain-and-range-across-refinements`
5. `functional-properties-allow-one-value-across-refinements`
6. `inverse-functional-properties-allow-one-subject`
7. `a-batch-may-declare-the-schema-its-data-needs`
8. `concurrent-writes-that-break-a-rule-together-conflict`
9. Keep `imported-schema-records-are-not-checked` green.
10. **New tests of your own,** each red first, in `test/ai/obney/ontology/schema_constraints_more_test.clj`:
    - a merge that would give a subject two values of a functional property is rejected
    - a keyword entity type such as `:domain` is an instance of the class `"domain"`
    - a cross-ontology relationship checks its object's class against the object ontology's declarations
    - an ontology with no declarations accepts exactly what it accepted before, for example an existing slice's fixture

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `docs/adr/` and `scripts/lint/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the red tests and `exactly_once_test.clj`. Never weaken a test.
- The ORC repository.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- A replay check.
- Mutation tests:
  - drop superclass closure
  - drop domain inheritance through `:refines`
  - count only the exact predicate for functional rules
  - skip inverse-functional checks
  - allow a class under two disjoint classes
  - drop the functional footprint
  - drop the whole-ontology treatment of class declarations
  - skip the re-check on a change of entity type

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. Where declarations live, and how closures are computed and cached.
4. The functional and inverse-functional footprint representations, and how overlap is decided.
5. Anything surprising, including your own mis-steps. Report honestly whether each test went red before green.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: an ontology that declares no classes and registers no policy with the new fields behaves exactly as today. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
