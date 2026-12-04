# Handoff: library slices 10c and 10d (URI-stable classes; predicate characteristics changeable)

You are a fresh implementation agent in the **ontology library** (`ObneyAI/ontology`), a standalone Clojure library on Grain. The worktree is `/Users/darylroberts/Desktop/Code/ontology-sep-10cd`, branch `slice/10cd-uri-stable-and-predicate-characteristics`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
Two schema additions the user decided.

**10c: a class may declare its instances URI-stable** (`:uri-stable? true`), for hosts whose URIs encode identity.
- A URI-stable instance is never renamed, whoever writes: the single operation, a prepared batch, any path.
- Its class cannot change to one whose instances are not URI-stable, because that would be a way out of the rule.
- It may still be merged into another concept, and it may be deleted. That is the difference from `:identity-stable?`, which keeps forbidding all three.
- The rule binds instances of the class and of its subclasses, including instances that existed before the declaration.
- The flag is set with `declare-class!` and changed with `update-class!`. A declaration reads it back, defaulting to false, as `:identity-stable?` does.

**10d: a registered property's characteristics may change.** `update-predicate!` accepts `:symmetric?`, `:inverse`, `:hierarchical?` and `:cross-ontology?` in its policy changes. It rejects them by name today.
- Like every schema change, the change is checked against the whole graph it leaves. Making a functional property symmetric when its reverse views would give a concept two values, or turning off `:cross-ontology?` while a cross-graph relationship of the property exists, is rejected with the violations, and records nothing.
- An `:inverse` must name a registered property.

**The spec** (`specs/ontology.allium`, already tended; `specs/test-coverage.json` updated for the spec hash), verbatim:

```
    @invariant UriStableClasses
        -- A class may declare its instances URI-stable, for hosts whose URIs
        -- encode identity. Such an instance cannot be renamed, whoever writes,
        -- and its class cannot change to one whose instances are not
        -- URI-stable; it may still be merged into another concept or deleted.
        -- An identity-stable instance is also never renamed. The rule binds
        -- instances of the class and of its subclasses, including instances
        -- that existed before the declaration.

    @invariant SchemaEvolutionValidated
        -- A class declaration, a property's schema rules (its refinements,
        -- equivalents, domain, range, functional and transitive rules, and
        -- whether it is symmetric, hierarchical or cross-ontology and which
        -- property is its inverse) and an ontology's metadata may change after
        -- they are first written, ... checked against every rule the changed
        -- schema implies, over the whole graph the append leaves ... A change
        -- the graph breaks is rejected, listing every violation, and records nothing.

entity ClassDeclaration { ... uri_stable: Boolean }
rule DeclareClass { ... uri_stable ... }
rule UpdateClassDeclaration { ... ensures: declaration.uri_stable = updated_uri_stable(declaration, changes) }
rule UpdatePredicatePolicy { ...
    ensures: policy.symmetric = updated_symmetric(policy, changes)
    ensures: policy.inverse = updated_inverse(policy, changes)
    ensures: policy.hierarchical = updated_hierarchical(policy, changes)
    ensures: policy.cross_ontology = updated_cross_ontology(policy, changes) }
```

## What exists (written by the orchestrator, do not edit)
`test/ai/obney/ontology/uri_stable_and_predicate_change_test.clj`: 7 tests on a non-ORC fixture (a registry of stations).
- **URI-stable:** rename refused (directly, through a subclass and through a prepared batch); the class-change escape refused; merge and delete allowed; a class without the rule renames as before; existing instances bound when the flag is set later; the flag reads back; identity-stable unchanged.
- **Characteristics:** a property made symmetric, given an inverse and made hierarchical after its relationships landed, with the views and ancestors that follow; cross-ontology turned on, then refused off while a cross link exists; a symmetric change refused because a functional rule breaks; an unregistered inverse rejected.

Read it in full; it is the contract.

## Read first
1. **`src/ai/obney/ontology/core/constraints.clj`:**
   - `identity-holder` and `identity-class-violation`: how identity-stable binds rename, merge, delete and class change, and how subclasses inherit it
   - `schema-violations`
   - `write-once-violation`
2. **`src/ai/obney/ontology/core/commands.clj`:** where rename, merge, delete and update-concept check identity stability; `declare-class-change` and `update-class-change`; `update-predicate-change`; `changeable-rules`; `checked-schema-change?`; how `check-schema!` validates the whole graph after a schema change.
3. **`src/ai/obney/ontology/core/schemas.clj`:** the class, update-class and policy-changes schemas and the `class-declared` event.
4. **`src/ai/obney/ontology/core/state.clj`:** `class-declaration` read-back defaults; where predicate policies apply to views (`edge-views`) and to hierarchy; how cross-ontology permission is checked when a relationship is created.
5. **`src/ai/obney/ontology/interface.clj`:** the `declare-class!`, `update-class!`, `register-predicate!` and `update-predicate!` docstrings. Document the new flag and the newly changeable characteristics there.
6. **Tests to keep green:** `immutability_test.clj`, `immutability_more_test.clj`, `schema_evolution_test.clj`, `schema_constraints_test.clj`, `equivalence_test.clj`, `traversal_test.clj`.

## Points to get right
- **Rename prohibition:** `:uri-stable?` instances are URI-stable, and identity-stable instances stay never renamed. Implement it beside the identity-stable check with the same reach: every writer, subclasses, existing instances.
- **Whole-graph checks for each characteristic change:**
  - symmetric and inverse changes add views, so functional, inverse-functional, domain, range and exactly-once rules must be re-checked over the views a read would show
  - a hierarchical change can create a cycle in the hierarchy
  - turning off cross-ontology makes every existing cross-graph relationship of the property a violation

  If the existing schema check does not see one of these (for example, if cross-ontology permission is only checked when a relationship is created), add it to the violations, named, so a refused change lists it.
- **Index catch-up:** a characteristic change changes what reads show, not stored data. Check whether any derived index or footprint caches a view that would go stale, and report what you find.
- **Projection generation:** raise it only if a reducer's output for existing history changes; report either way.
- **Docs:** add both to `docs/usage.md`'s schema section.

## TDD
One test at a time, in the file's order; report each red to green. If an expectation looks wrong after tracing it, stop and report it with the trace. Never change the test.

## Environment and runs
- **Focused tests:** `clojure -M:test ai.obney.ontology.uri-stable-and-predicate-change-test`, plus the neighbours listed above, plus `api-schemas-test` and `errors-test` (both under `ai.obney.ontology.`).
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `python3 scripts/check_obligations.py` (it fails until the orchestrator maps `prose.UriStableClasses`; report its output)
  - `allium check specs/ontology.allium`
- **Full suite:** run it once at the end (`clojure -M:test`).
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`.
- **JVMs:** one at a time, and leave none running (check each Java process's cwd; only one whose cwd is this worktree is yours).

## Do NOT touch
- `specs/ontology.allium` and `specs/test-coverage.json`: report a spec problem, classified.
- The orchestrator's test file.
- Other repositories.

## Report back
1. Files changed.
2. Outputs: focused tests, lint, obligation check, `allium check`, the full suite.
3. Red to green per test, honestly.
4. What you found about index and footprint staleness, and the projection generation.
5. Any spec divergence, classified.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.

**Generality (library slices).** Tests use a non-ORC fixture. No ORC vocabulary enters the library (P2).
