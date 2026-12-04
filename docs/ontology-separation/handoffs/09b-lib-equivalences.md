# Handoff: library slice 09b (equivalent classes and properties; same-as links that never merge)

You are a fresh implementation agent in the **ontology library** (`ObneyAI/ontology`), a standalone Clojure library on Grain. The worktree is `/Users/darylroberts/Desktop/Code/ontology-sep-09b`, branch `slice/09b-equivalences`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
Slice 09a made the schema's implying rules apply on read: property reads include refinements, class reads include subclasses, and transitive closures can be read on request. This slice adds **equivalence**:
- A class may be declared equivalent to other classes, and a property equivalent to other properties.
- Equivalent classes have **the same instances**, and equivalent properties **the same relationships**, for **every read and every rule**.
- An equivalence holds both ways, whichever side declares it.
- `owl:sameAs` becomes transitive by default (it is already symmetric), so its closure can be read. Same-as links never merge, rename or change the concepts they link.

**Generality.** Tests use a non-ORC fixture (a library catalogue). No ORC vocabulary enters the library.

**The spec** (`specs/ontology.allium`, already tended; `specs/test-coverage.json` maps the obligations), verbatim:

```
entity PredicatePolicy { ... transitive: Boolean
    equivalent_to: List<String> }
entity ClassDeclaration { ... identity_stable: Boolean
    equivalent_to: List<String> }

    @guidance (CreateOntology)
        -- ... skos:related is symmetric, and owl:sameAs is symmetric
        -- and transitive; rdfs:subClassOf is hierarchical. ...

rule RegisterPredicate { when: PredicateRegistrationRequested(..., transitive, equivalent_to)
    ...
    requires: equivalent_to.all(other => registered_policy(ontology, other) != null)
    requires: graph_satisfies_policy(ontology, predicate, domain, range, functional,
        inverse_functional, equivalent_to)
    ensures: PredicatePolicy.created(..., equivalent_to: equivalent_to) }

rule DeclareClass { when: ClassDeclarationRequested(..., identity_stable, equivalent_to)
    ...
    requires: equivalent_to.all(other => declared_class(ontology, other) != null)
    ...
    requires: graph_satisfies_class(ontology, name, superclasses, disjoint_with, exactly_once,
        equivalent_to)
    ensures: ClassDeclaration.created(..., equivalent_to: equivalent_to) }

rule UpdateClassDeclaration { ... ensures: declaration.equivalent_to = updated_equivalent_to(declaration, changes) }
rule UpdatePredicatePolicy { ... ensures: policy.equivalent_to = updated_equivalent_to(policy, changes) }

    @invariant SchemaImplicationsAppliedOnRead
        -- ... Equivalent classes have the
        -- same instances, and equivalent properties the same relationships,
        -- for every read and every rule: each includes the other's, with its
        -- subclasses or refinements, and the rules of each bind both. An
        -- equivalence holds both ways whichever side declares it. Declaring
        -- one that the existing graph breaks, or one that makes a class
        -- equivalent to a class it is disjoint with, is rejected. Same-as
        -- links never merge, rename or change the concepts they link.
```

## What exists (written by the orchestrator, do not edit)
`test/ai/obney/ontology/equivalence_test.clj`: 7 tests, all red today, because `:equivalent-to` is rejected as an unknown key and `owl:sameAs` is not transitive. Each rejection assertion also checks the **reason**: the rejection must name the breaking concept, field, or "disjoint", so an unknown-key rejection never passes it. Read the file in full; it is the contract.

## The design (decided; implement it this way)
1. **Requests.**
   - `declare-class!` and `update-class!` accept `:equivalent-to`, a vector of declared class names.
   - `register-predicate!` and `update-predicate!` accept `:equivalent-to` in the policy, a vector of registered properties.
   - An undeclared or unregistered name is `incorrect`.
   - **Reading back:** a class declaration includes `:equivalent-to`, defaulting to `[]` as the other vectors do. A policy reads back exactly as registered.
   - `update-class!` and `update-predicate!` replace `:equivalent-to` when named. An empty vector is allowed and reads back as `[]`.
2. **One closure for each kind.** Every read and every rule already goes through two functions in `core/constraints.clj`:
   - `closure` (a class and its superclasses)
   - `generalisations` (a property and what it refines), from which `refinements` is derived

   Make each walk also follow equivalence **in both directions**: from a class or property, step to the names its own declaration lists under `:equivalent-to`, and to every declaration that lists it. Keep the `seen` set, so the walk terminates.

   Then grep the whole `src` for every other place that computes a class's superclasses or instances, or a property's refinements or generalisations, without these functions. Make each use them, or the same equivalence-aware walk, and list each such place in your report. That includes the class-read filter, instance checks, disjointness, restrictions, write-once, identity-stable, domain and range, functional and inverse-functional, and the footprint guard's property closure (`core/footprint.clj`).

   The existing cycle checks (`class-cycles`, `property-cycles`) look only at `:super-classes` and `:refines`. Equivalence is not a cycle; leave them.
3. **Checks against the schema and the existing graph.** An equivalence widens what a class's rules bind, or a property's rules count, so:
   - **Disjointness:** declaring or updating an equivalence that makes a class equivalent to (or a subclass of) a class it is disjoint with is rejected, naming "disjoint". `disjoint-pair` over the equivalence-aware closure already detects this.
   - **Existing data:** `declare-class!`, `update-class!`, `register-predicate!` and `update-predicate!` with `:equivalent-to` are rejected when the graph the change leaves breaks any rule. This uses the mechanism `update-class!` and `update-predicate!` already use for schema changes (`schema-violations`, "graph satisfies schema after").
     - `register-predicate!` gains this check (rule `RegisterPredicate`, requirement 7), because a new property's functional, domain or range rule now binds its equivalent's relationships.
     - The rejection names the violations, and records nothing.
4. **`owl:sameAs`.** Add `:transitive? true` to its default policy beside `:symmetric? true`. It shapes reads only. Supplied policies still override defaults, and an existing ontology keeps the policies it recorded at creation.
5. **No projection change.** Equivalence is new data that no recorded event carries, so reducer output for existing history is unchanged. Do not raise `projection-generation`, unless you find a reducer whose output for existing events changes; if you do, report it.
6. **Out of scope:** RDF export and import of `owl:equivalentClass` and `owl:equivalentProperty`. That is slice 14 (export fidelity); note it in your report.

## Read first
1. **`src/ai/obney/ontology/core/constraints.clj`** (whole file): `closure`, `disjoint-pair`, `generalisations`, `refinements`, `violation`, `restrictions`, `write-once-violation`, `identity-holder`, `schema-violations`.
2. **`src/ai/obney/ontology/interface.clj`:** the `register-predicate!`, `declare-class!`, `update-class!` and `update-predicate!` docstrings (around 230–420). Document `:equivalent-to` in each, and add the equivalence sentences beside the subclass and refinement ones.
3. **`src/ai/obney/ontology/core.clj`** and **`src/ai/obney/ontology/core/commands.clj`:** how these four commands validate, check the graph, and record.
4. **`src/ai/obney/ontology/core/schemas.clj`:** the request, policy and declaration schemas.
5. **The default predicate policies** (grep `owl:sameAs` in `src`).
6. **`src/ai/obney/ontology/core/footprint.clj`:** how a write's footprint includes a property's closure.
7. **The tests to keep green:**
   - `test/ai/obney/ontology/schema_implications_test.clj`
   - `schema_constraints_test.clj`, `schema_constraints_more_test.clj`
   - `exactly_once_test.clj`, `exactly_once_more_test.clj`
   - `immutability_test.clj`, `immutability_more_test.clj`
   - the footprint tests
8. **`README.md` and `docs/usage.md`:** where the schema is described. Add equivalence there.

## TDD
Make one test at a time go red to green, in the file's order; report each:
1. `equivalent-classes-have-the-same-instances`
2. `equivalent-properties-have-the-same-relationships`
3. `the-rules-of-either-equivalent-bind-both`
4. `an-equivalence-the-schema-or-the-graph-contradicts-is-rejected`
5. `declaring-an-equivalence-the-graph-breaks-is-rejected`
6. `an-equivalence-names-declared-classes-and-registered-properties`
7. `same-as-links-never-merge-or-change-the-concepts-they-link`

If an expectation looks wrong after you trace it, stop and report it with the trace. Never change the test.

## Environment and runs
- **Focused tests:** `clojure -M:test ai.obney.ontology.equivalence-test`, plus the neighbours above, plus `ai.obney.ontology.api-schemas-test`, `errors-test`, `traversal-test` and `paths-and-subgraph-test` (all under `ai.obney.ontology.`).
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `python3 scripts/check_obligations.py` (`"status": "pass"`)
  - `allium check specs/ontology.allium`
- You may run the whole suite once at the end (`clojure -M:test`).
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`.
- **JVMs:** one at a time, and leave none running (check each Java process's cwd with `lsof -p <pid> -a -d cwd`; only one whose cwd is this worktree is yours).

## Do NOT touch
- `specs/ontology.allium` and `specs/test-coverage.json`: report a spec problem, classified.
- The orchestrator's test file.
- Other repositories.

## Live QA the orchestrator will run
- The whole library suite, and `scripts/mutation_audit.clj`.
- **Mutation tests:**
  - equivalence followed one way only
  - class equivalence ignored by rules but kept in reads
  - property equivalence ignored by rules
  - the registration graph check dropped
  - `owl:sameAs` not transitive
  - the disjointness check skipping equivalence
  - the footprint ignoring equivalence
- **A concurrency probe:** two writers each adding a value of one of two equivalent functional properties to the same concept. Exactly one may commit.

## Report back
1. Files changed, and every closure site you found and changed.
2. Outputs, pasted: focused tests, lint, obligation check, `allium check`, and the full suite if you ran it.
3. Red to green per test, honestly.
4. Any spec divergence, classified.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Never edit `.allium` files.
- Report divergences classified.
- Never weaken a test.
- A test green before implementation is a finding.

**Generality (library slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the library (P2).
