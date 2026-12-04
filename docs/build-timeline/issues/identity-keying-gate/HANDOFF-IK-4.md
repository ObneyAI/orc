# Handoff — IK-4: a landed Identity keying scheme is immutable

Implementation brief for a fresh agent. Shared checkout at
`feature/ontology-architecture` @ `287b4acf` **plus uncommitted wave-1 work**.
Self-contained — do not dereference `specs/`.

## Dependency correction (read this first)

The issue originally said IK-4 was blocked by IK-3a alone. **It depends on IK-1
too, and the reason is load-bearing:**

The graph-context snapshot carries **URI samples, not keying field names**. Comparing
a proposed spec against it can therefore only compare keying **arity** — that is
`same-keying?`'s weak fallback, and it would report a false "same keying" for two
different single-field schemes. The landed keying must be read in **field names**,
from the Model-spec revision IK-1 persists
(`ontology/get-current-model-spec`), which keeps the comparison on the strong
normalized field-SET path — exactly where IK-3a's gate operates.

Both wave-1 slices have landed and are inspected, so nothing is blocked.

## Read first

1. `components/ontology/docs/adr/0002-identity-keying-is-gated-and-landed-keying-is-immutable.md`
   — the decision, especially the rejected "re-key and migrate" option and why.
2. `components/ontology/src/.../core/vocabulary_binding.clj` — `keying-conformance`
   (:410) and `keying-disagreement-feedback` (:473). **Mirror their shape.**
3. `components/ontology/src/.../core/central_evolver.clj` — the gate + re-ask
   block around :900-:1010, and `max-keying-reask-attempts` (:768). You are
   adding a second refusal reason to this same path, NOT a parallel mechanism.
4. `components/ontology/src/.../interface.clj` — `get-current-model-spec` (:222),
   `get-declared-grain` (:240).
5. `components/ontology/test/.../ik3a_keying_gate_test.clj` — the seam-test shape.

## The change

Once concepts exist under a keying scheme, changing it either splits the identity
or requires re-minting and superseding every affected concept. **Retraction does
not exist anywhere in this component** — no retract command, no tombstone, no
supersession — so refusal is the only honest option. Measured consequence of not
refusing: 16,701 concepts under one scheme and 2,848 under a variant, in a single
run, permanently unmergeable.

1. **A pure predicate** in `vocabulary-binding`:
   `(landed-keying-conflicts proposed-spec landed-spec landed-types)` →
   `[{:type … :landed-keying … :proposed-keying …} …]`.
   A conflict exists only when the type is in `landed-types` (it actually has
   concepts) AND `landed-spec` declares a keying for it AND that keying differs
   as a normalized field SET. Reuse `same-keying?` / `keying-field-set` — do not
   write a third comparison.
2. **Wire it into the existing gate** in `delegate-model-extract!`, alongside the
   vocabulary check. On conflict: re-ask **once** with a reason that says the
   keying is already *landed* (distinct from a vocabulary mismatch), then
   `:status :failed-at-landed-keying` with `:landed-keying-conflicts` surfaced.
   Reuse `max-keying-reask-attempts` — one budget, not two.
3. **Immutability is scoped.** A type with nothing landed stays fully open to
   keep / update / retire. The test is the graph, not a document.

The gate never rewrites the Model-spec. Assert the returned spec is verbatim.

## MANDATORY: this must be reachable from the production path

**Do not leave this as a capability nobody calls.** This repo has a live example
of exactly that failure — a landing gate whose only callers are in `/test/`, still
documented as active, producing an outcome nothing can emit. We are not adding a
second one.

So IK-4 includes the **production wiring**: `delegate-model-extract!`'s caller must
supply the landed keying and landed type-set from real state — the persisted
revision via `get-current-model-spec`, and the landed types from the graph the
build is accreting into. Add a test that fails if the gate becomes unreachable
from the production path (assert the caller threads them, not merely that the
predicate works in isolation).

If threading them cleanly proves impossible without touching another slice's
territory, **stop and report** — do not fake it, and do not leave it unwired.

## TDD cycle list

Propagated tests:
`docs/build-timeline/issues/identity-keying-gate/propagated-tests/ik4_landed_keying_immutability_test.clj`.
Copy into `components/ontology/test/ai/obney/orc/ontology/` as your first act.

**Verified RED before dispatch:** `No such var: vb/landed-keying-conflicts` —
unimplemented, not a syntax error. Confirm it yourself.

One at a time, red → green → refactor:

1. `rekeying-a-landed-type-is-a-conflict-test`
2. `a-type-with-nothing-landed-is-never-a-conflict-test` — both arms: unlanded
   type, and empty landed set.
3. `identical-keying-is-not-a-rekey-test`
4. `keying-order-alone-is-not-a-rekey-test` — a false positive here refuses a
   legitimate pass.
5. `no-persisted-revision-means-no-conflict-test` — first pass must not be blocked.
6. `rekey-reasks-once-then-fails-the-source-test`
7. `a-corrected-respec-passes-test`
8. `a-source-with-no-landed-types-is-behavior-preserving-test` — greenfield
   regression guard.

Then hand-authored cycles, including the mandatory reachability test above, and:
a type landed under a COMPOSITE keying re-proposed as single-field; a landed type
absent from the new spec entirely (retire — is that a conflict? decide, test it,
say which in your report).

**Tests are contract. Never weaken one.** Green-before-implementing is a finding.

## Spec excerpt (verbatim)

```
-- Once a type has landed concepts under a keying scheme, that scheme is
-- immutable for the life of the graph: re-keying would either fragment the
-- identity or require retraction, which does not exist.
rule RefuseRekeyOfLandedType {
    when: ModelSpecProposed(pass, specification)
    requires: type_has_landed_concepts(pass.run.ontology, proposed_entity_type(specification))
    requires: keying_differs_from_landed(pass.run.ontology, specification)

    ensures: KeyingChangeRefused(pass: pass, reason: landed_keying_is_immutable)
    ensures: ModelSpecReasked(pass: pass, reason: landed_keying_is_immutable)
}

invariant LandedKeyingSchemesAreImmutable {
    for a in ConceptDrafts:
        for b in ConceptDrafts:
            a.entity_type = b.entity_type and a.pass.run.ontology = b.pass.run.ontology
                implies a.keying_scheme = b.keying_scheme
}

invariant OneKeyingSchemePerEntityTypeInARun {
    for a in ConceptDrafts:
        for b in ConceptDrafts:
            a.pass.run = b.pass.run and a.entity_type = b.entity_type implies
                a.keying_scheme = b.keying_scheme
}

value IdentityKeyingScheme {
    entity_type: String
    keying_fields: Set<String>
}
```

**Obligations covered:** `rule-success.RefuseRekeyOfLandedType`,
`rule-failure.RefuseRekeyOfLandedType.1`, `rule-failure.RefuseRekeyOfLandedType.2`,
`invariant.LandedKeyingSchemesAreImmutable`,
`invariant.OneKeyingSchemePerEntityTypeInARun`.

## Do NOT touch

- `specs/*.allium` — **report divergences, never edit.**
- `CONTEXT.md`.
- Any existing test file, including `ik3a_keying_gate_test.clj` and
  `ik1_model_spec_revision_test.clj`. If either goes red, that is a regression you
  caused — root-cause it, never adjust the test.
- IK-1's command/projection internals (`commands.clj`, `read_models.clj`,
  `interface/schemas.clj`) — you are a *reader* of `get-current-model-spec`, not
  its author. Reading it is expected; changing it is not.
- The Keying **proposal** path (IK-3b) and Carry-forward (IK-5).

## Live QA the orchestrator will run

- A real two-pass build where pass 2's model proposes a different keying for an
  already-landed type — confirming one re-ask, then honest failure, live.
- Proof the gate is reachable from the production path (not test-only).
- `clj -M:poly test brick:ontology` from the repo root, suite asserted to have
  ACTUALLY run (namespace count > 0 + completion marker; expect ~139).

## Disciplines (binding — verbatim)

- **Never assume. Chase every bug to its ROOT CAUSE.** Reproduce → minimize → fix
  the actual cause. Rule out the *harness itself* — distinguish "the work is
  wrong" from "my measurement is wrong."
- **TDD: red → green → refactor, one test at a time.** Vertical tracer bullets.
  Test **behavior through public interfaces**.
- **Injected-capability seams** — effects default to the real impl, faked in tests.
- **Durable tests AND live QA.**
- **No hardcoded phrase lists, per-source rules, domain names or tuned constants.**
- **Gate via `clj -M:poly test brick:ontology` from the repo root.** Never
  `:dev:test` alone — false-green. Zero output is a harness fault, not a pass.
- **Report faithfully**, including your own mis-steps.
- **Commit nothing. Stage nothing.**

## Report back

- What you **independently** verified — suites run, output read.
- Coverage line: `N obligations, M covered, K uncovered`, reason per uncovered.
- **How you proved the gate is reachable from production**, not test-only.
- Your answer to "a landed type absent from the new spec — conflict or not?"
- Any mock/stub/TODO left behind as a tracked gap.
- Proposed divergence classifications where the spec excerpt and code disagree.
- Your own mis-steps and anything unverified.
