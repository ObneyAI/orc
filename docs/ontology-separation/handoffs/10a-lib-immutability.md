# Handoff: slice 10a (lib: write-once fields and identity-stable classes)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the 6 red tests in `test/ai/obney/ontology/immutability_test.clj` pass while the whole suite stays green. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant WriteOnceProperties
        -- A class may declare fields of its instances write-once: a concept
        -- field, or one key of its attributes. Once an instance holds a value
        -- for such a field, no write changes or removes it, whoever writes;
        -- an instance without a value may gain one. The rule binds instances
        -- of the class and of its subclasses, including instances that existed
        -- before the declaration.

    @invariant IdentityStableClasses
        -- A class may declare its instances identity-stable. Such an instance
        -- cannot be renamed, merged into another concept or deleted, whoever
        -- writes, and its class cannot change to one whose instances are not
        -- identity-stable. Merging another concept into it keeps its identity
        -- and is allowed. The rule binds instances of the class and of its
        -- subclasses.

rule DeclareClass {
    when: ClassDeclarationRequested(ontology, name, superclasses, disjoint_with, exactly_once,
        write_once, identity_stable)
    requires: nonblank(name)
    requires: declared_class(ontology, name) = null
    requires: superclasses.all(general => declared_class(ontology, general) != null)
    requires: disjoint_with.all(other => declared_class(ontology, other) != null)
    requires: restricted_properties_registered(ontology, exactly_once)
    requires: write_once_fields_valid(write_once)
    requires: graph_satisfies_class(ontology, name, superclasses, disjoint_with, exactly_once)
    ensures: ClassDeclaration.created(ontology: ontology, name: name, superclasses: superclasses,
        disjoint_with: disjoint_with, exactly_once: exactly_once, write_once: write_once,
        identity_stable: identity_stable)
    ensures: ontology.revision = ontology.revision + 1
}
```

The tests are red today because `declare-class!` rejects `:write-once` and `:identity-stable?`.

## What slices 08a and 08b built (read it before you change it)
- **`core/constraints.clj`:**
  - `concept-class` (the entity type, else the scope, else "Concept") and `closure`
  - `generalisations` and `refinements`
  - the relationship `violation`
  - the exactly-once `restrictions` and `check-restrictions`
- **`core/commands.clj`:**
  - `declare-class-change`
  - `validate-graph!`, which runs per change and receives `before` and the state the change leaves
  - `check-restrictions!`
  - `prepare-change`, which takes a deferral option for batches
- **`core/lifecycle.clj`:** `prepare`, for delete, rename and merge.
- **`core/state.clj`:** `class-declaration`, which reads back `:class :super-classes :disjoint-with :exactly-once`.
- **`core/projection.clj`:** `projection-generation`, at 2.

## Design you must follow
1. **Declaration keys.**
   - `:write-once` is a vector of paths; `:identity-stable?` is a boolean. Add them to the closed request schema and to the `[:declare-class ...]` operation.
   - A path is valid in exactly two forms:
     - `[field]`, where field is a mutable concept field (see `mutable-fields` in `core/schemas.clj`), except `:attributes` on its own
     - `[:attributes k]`, where k is a keyword or a string
   - Anything else is `:cognitect.anomalies/incorrect`, including `[:uri]`, `[:concept-id]`, `[:attributes]`, `[:label :x]`, `[:attributes :a :b]` and `[]`.
   - Every declaration reads back with `:write-once []` and `:identity-stable? false` when not given, old declarations included. That changes the reducer's output for recorded events, so **raise `projection-generation` to 3**.
2. **Write-once.**
   - When a change alters a concept, take the write-once paths of every class in the closure of the concept's class **before** the change.
   - For each path where the concept held a non-nil value before, the concept after the change must hold the same value.
   - Compare by concept identity (`:concept-id`), not by URI, so a rename carries its values and is not a change.
   - Removing a value is a change.
   - Checking per change in `validate-graph!` is enough. Each change compares with the state it was prepared from, so a batch that changes a value is rejected at that change.
   - This covers update, import (`:replace` changes values; `:keep` does not) and merge, where the survivor keeps its values.
   - Deleting a concept is not a change of value. Identity-stable classes govern deletion.
3. **Identity-stable.**
   - A concept is identity-stable when any class in its class closure declares `:identity-stable? true`.
   - In `lifecycle/prepare`, or wherever its checks run, reject renaming, deleting, or merging away (as the merge source) an identity-stable concept. Merging another concept into one, as the merge target, is allowed.
   - A change of an identity-stable concept's class is allowed only to a class whose closure also has the rule.
   - Violations return `:cognitect.anomalies/incorrect` with a message naming the concept and the class that holds the rule, and record nothing.
4. **Earlier instances.** Both rules bind concepts that existed before the declaration. A declaration takes the whole-ontology guard (slice 08a), so a write prepared before it conflicts.
5. **Docs.** Update the `declare-class!` docstring and the API schemas.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-10a`, branch `slice/10a-immutability`. Work only there and **do not commit**.
- **Commands:**
  - `clojure -M:test ai.obney.ontology.immutability-test`, plus the namespaces you touch
  - `./scripts/lint.sh`, which must report 0 findings
  - `python3 scripts/check_obligations.py`

  Run the full `clojure -M:test` once at the end; it must have 0 failures and 0 errors.
- **JVMs:** one at a time, and leave none running.

## Read first
- `src/ai/obney/ontology/core/constraints.clj` and `lifecycle.clj`: the whole files.
- `src/ai/obney/ontology/core/commands.clj`: `declare-class-change`, `validate-graph!`, `update-concept-change` and `prepare-contribution`.
- `src/ai/obney/ontology/core/state.clj`: `class-declaration`, `put-concept` and the lifecycle branch of `apply-graph-event`.
- `src/ai/obney/ontology/core/schemas.clj`: `mutable-fields`, `::api/class-request` and the `:ontology/class-declared` event schema.
- `test/ai/obney/ontology/immutability_test.clj`.

## TDD cycle list: one test at a time, red then green
Each of the last three agents wrote several tests' worth of code in one pass. Finish each test's red-to-green before writing code for the next, run that one test to watch it go green, and report each transition.
1. `write-once-and-identity-stable-declarations-are-readable`
2. `a-write-once-value-is-set-once-and-never-changed`
3. `write-once-holds-for-every-writer`
4. `write-once-binds-subclass-instances-and-earlier-instances`
5. `identity-stable-instances-cannot-be-renamed-merged-or-deleted`
6. `identity-stability-holds-for-every-writer`
7. **New tests of your own,** each red first, in `test/ai/obney/ontology/immutability_more_test.clj`:
   - a rename followed by a change of the value is still rejected
   - a batch that sets a value and then changes it is rejected
   - a concept that leaves the class (its entity type is not write-once) is no longer bound
   - a string attribute key is protected
   - a merge that would replace the target's write-once value is impossible: the target keeps its own values

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `docs/adr/` and `scripts/lint/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the 6 red tests. Never weaken a test.
- The ORC repository.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- A replay check.
- Mutation tests:
  - compare by URI instead of identity
  - use the class after the change instead of before
  - treat removal as allowed
  - ignore superclasses for either rule
  - allow merging away
  - allow a change of class that loses identity stability
  - leave the generation at 2

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. Where each check runs, and how before and after values are paired.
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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: an ontology whose classes declare no write-once field and no identity-stable rule behaves exactly as it does after slice 08b. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
