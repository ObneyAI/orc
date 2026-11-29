# Handoff: slice 10b (lib: schema evolution and ontology metadata)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the 7 red tests in `test/ai/obney/ontology/schema_evolution_test.clj` pass while the whole suite stays green. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant SchemaEvolutionValidated
        -- A class declaration, a property's schema rules and an ontology's
        -- metadata may change after they are first written, alone or in one
        -- batch with the data that needs the change. A change names only what
        -- it changes. It is checked against every rule the changed schema
        -- implies, over the whole graph the append leaves, including
        -- hierarchies that would cycle and classes whose instances would fall
        -- under two disjoint classes. A change the graph breaks is rejected,
        -- listing every violation, and records nothing. Changes conflict with
        -- every concurrent change to their ontology. A property's symmetric,
        -- inverse, hierarchical and cross-ontology rules shape how reads show
        -- its relationships, and stay as first registered.

rule UpdateClassDeclaration {
    when: ClassUpdateRequested(declaration, changes)
    requires: class_changes_valid(declaration, changes)
    requires: graph_satisfies_schema_after(declaration.ontology, changes)
    ensures: declaration.superclasses = updated_superclasses(declaration, changes)
    ensures: declaration.disjoint_with = updated_disjoint_with(declaration, changes)
    ensures: declaration.exactly_once = updated_exactly_once(declaration, changes)
    ensures: declaration.write_once = updated_write_once(declaration, changes)
    ensures: declaration.identity_stable = updated_identity_stable(declaration, changes)
    ensures: declaration.ontology.revision = declaration.ontology.revision + 1
}

rule UpdatePredicatePolicy {
    when: PredicateUpdateRequested(policy, changes)
    requires: predicate_changes_valid(policy, changes)
    requires: graph_satisfies_schema_after(policy.ontology, changes)
    ensures: policy.refines = updated_refines(policy, changes)
    ensures: policy.domain = updated_domain(policy, changes)
    ensures: policy.range = updated_range(policy, changes)
    ensures: policy.functional = updated_functional(policy, changes)
    ensures: policy.inverse_functional = updated_inverse_functional(policy, changes)
    ensures: policy.ontology.revision = policy.ontology.revision + 1
}

rule UpdateOntologyMetadata {
    when: OntologyUpdateRequested(ontology, name, description, scope, base_uri)
    requires: name = null or nonblank(name)
    ensures: ontology.name = name ?? ontology.name
    ensures: ontology.description = description ?? ontology.description
    ensures: ontology.scope = scope ?? ontology.scope
    ensures: ontology.base_uri = base_uri ?? ontology.base_uri
    ensures: ontology.revision = ontology.revision + 1
}
```

The tests are red today because `o/update-class!`, `o/update-predicate!` and `o/update-ontology!` do not exist.

## What earlier slices built (read before you change it)
- **`core/constraints.clj`:**
  - classes and closures (`concept-class`, `closure`, `disjoint-pair`)
  - property closures (`generalisations`, `refinements`)
  - relationship rules over views (`violation`, `distinct-values`)
  - exactly-once restrictions (`restrictions`, `restriction-violation`, `scope`, `check-restrictions`)
  - write-once and identity-stable rules
- **`core/commands.clj`:**
  - `declare-class-change` and `register-predicate-change` (including `validate-initial-policies!`), which validate references
  - `validate-graph!`, which runs per change
  - `check-restrictions!`, which runs per append
  - `whole-ontology?` and `write-guard`
- **`core/prepare.clj`:** batches defer the restriction check and run it once on the final state, using a merged scope.
- **`core/footprint.clj`:** `changed-sets` treats `:ontology/predicate-registered` and `:ontology/class-declared` as whole-ontology changes.
- **`core/state.clj`:** `class-declaration`, `metadata-event` and the policy and class branches of `apply-graph-event`, and `policy-events`.
- **`core/projection.clj`:** `projection-generation`, at 3.

## Design you must follow
1. **Three new commands,** each with a closed request schema, a public function in `interface.clj`, a `grain/prepare` operation, and an event type registered with `defschemas`. Each event records only what changed.
   - **`update-class!`** `[ctx ontology-id request]`
     - The request is `{:class name}` plus any of `:super-classes`, `:disjoint-with`, `:exactly-once`, `:write-once` and `:identity-stable?`. The named keys replace the old values; unnamed keys stay.
     - An undeclared class is `:cognitect.anomalies/not-found`.
     - Undeclared referenced classes, unregistered restricted properties and invalid write-once paths are `:cognitect.anomalies/incorrect`, exactly as for `declare-class!`.
     - It returns the declaration after the change.
   - **`update-predicate!`** `[ctx ontology-id {:predicate p :policy changes}]`
     - Only `:refines`, `:domain`, `:range`, `:functional?` and `:inverse-functional?` may change. A nil value removes the rule; unnamed rules stay.
     - Any other key, including `:symmetric?`, `:inverse`, `:hierarchical?` and `:cross-ontology?`, is `:cognitect.anomalies/incorrect`. Those keys shape the relationship views and indexes, so they stay as registered.
     - An unregistered predicate is `:cognitect.anomalies/not-found`.
     - Unregistered refinements and undeclared domain or range classes are `:cognitect.anomalies/incorrect`.
   - **`update-ontology!`** `[ctx ontology-id changes]`
     - Any of `:name`, `:description`, `:scope` and `:base-uri`. Unnamed fields stay. A blank name is `:cognitect.anomalies/incorrect`.
     - `get-ontology` and `list-ontologies` reflect the change.
2. **Validating a schema change over the whole graph, as the append leaves it.**
   - **When:** a class or predicate change marks its append for a whole-graph check, like the restriction scope 08b built. A single operation runs the check after its change. A batch runs it once on its final state, so a batch may change the schema first and fix the data after.
   - **What the check collects,** **every** violation, not the first:
     - `{:rule :cycle ...}` for a class or refinement hierarchy that cycles
     - `{:rule :disjoint :class name}` for every declared class whose closure holds a disjoint pair
     - `{:rule :domain|:range|:functional|:inverse-functional :uri subject-or-object :property p}` for relationships, over views, as in `violation`
     - `{:rule :exactly-once :uri instance :property p}` for restricted instances
   - Every violation map also carries a human `:message`.
   - The anomaly is `:cognitect.anomalies/incorrect`, with `:violations` holding the vector and a message giving the count. Nothing is recorded.
   - Write-once and identity-stable changes need no data check.
   - The whole-graph scan runs only for schema changes, never on ordinary writes.
3. **Guards.** All three events are whole-ontology changes in `footprint/changed-sets`, and the three commands take the whole-ontology guard, as class declarations do.
4. **State.**
   - Apply the new events in the graph state and in the metadata and policy read models.
   - If an existing event's projected output does not change, do **not** raise `projection-generation`. If it does change, raise it to 4 and say why.
5. **Docs.** Add docstrings for the three new functions, in the style of `declare-class!` and `register-predicate!`, and update the `grain/prepare` docstring.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-10b`, branch `slice/10b-schema-evolution`. Work only there and **do not commit**.
- **Commands:**
  - `clojure -M:test ai.obney.ontology.schema-evolution-test`, plus the namespaces you touch
  - `./scripts/lint.sh`, which must report 0 findings
  - `python3 scripts/check_obligations.py`

  Run the full `clojure -M:test` once at the end; it must have 0 failures and 0 errors.
- **JVMs:** one at a time, and leave none running.

## Read first
- `src/ai/obney/ontology/core/constraints.clj`, `prepare.clj` and `footprint.clj`: the whole files.
- `src/ai/obney/ontology/core/commands.clj`: `declare-class-change`, `register-predicate-change`, `validate-initial-policies!`, `validate-graph!`, `check-restrictions!`, `prepare-change`, `operation-plan` and `whole-ontology?`.
- `src/ai/obney/ontology/core/state.clj`: `class-declaration`, `metadata-event`, `apply-graph-event`, `policy-events`, `graph-keys` and the read models.
- `src/ai/obney/ontology/core/operations.clj`, `grain.clj` and `interface.clj`: how `declare-class!` is wired end to end.
- `test/ai/obney/ontology/schema_evolution_test.clj`.

## TDD cycle list: one test at a time, red then green
Every agent so far has written several tests' worth of code in one pass. Finish each test's red-to-green, and run that single test to watch it go green, before writing code for the next. Report each transition.
1. `class-declarations-can-change`
2. `property-rules-can-change`
3. `ontology-metadata-can-change`
4. `a-change-the-graph-breaks-is-rejected-with-every-violation`
5. `hierarchies-cannot-cycle-through-a-change`
6. `a-batch-may-change-the-schema-and-fix-the-data-together`
7. `changes-conflict-with-concurrent-changes-to-their-ontology`
8. **New tests of your own,** each red first, in `test/ai/obney/ontology/schema_evolution_more_test.clj`:
   - turning identity stability off lets a later delete commit
   - removing a restriction lets an instance lose its relationship
   - a violation lists the property and a message
   - a replayed log reproduces the changed schema: use `h/replay!` into a fresh store and compare `get-ontology`
   - an ordinary write after a schema change does not scan the ontology (bound the work, as 08b's probe test does)

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `docs/adr/` and `scripts/lint/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the 7 red tests. Never weaken a test.
- The ORC repository.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- A replay check.
- Mutation tests:
  - stop at the first violation
  - check per operation instead of per append
  - skip cycle checks
  - skip unsatisfiable-class checks after a change
  - allow view-shaping keys
  - drop the whole-ontology guard
  - replace unnamed keys with defaults

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. How the whole-graph check is triggered for single operations and batches, and what it reads.
4. Whether `projection-generation` changed, and why.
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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: an ontology that never changes a declaration, a policy or its metadata behaves exactly as it does after slice 10a. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
