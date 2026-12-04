# Handoff — IK-3a: the keying gate

Implementation brief for a fresh agent. Isolated worktree off
`feature/ontology-architecture` @ `287b4acf`. Self-contained: everything you need
is inline — do not go dereferencing `specs/`.

## Read first (in this order)

1. `components/ontology/docs/adr/0001-canonical-vocabulary-binding.md` — the rule
   you are extending. Read the Considered Options; several approaches were
   already prototyped and rejected.
2. `components/ontology/docs/adr/0002-identity-keying-is-gated-and-landed-keying-is-immutable.md`
   — the decision you are implementing.
3. `components/ontology/test/ai/obney/orc/ontology/sl_a2_grain_floor_test.clj`,
   especially the `cycle5-*` tests. **This is your structural template** — the
   same injected-`:delegate-fn` seam driving a gate + re-ask deterministically.
4. `components/ontology/src/.../core/vocabulary_binding.clj` — `same-keying?`
   (:375), `keying-field-set`, `canonical-types` (:202).
5. `components/ontology/src/.../core/central_evolver.clj` — `delegate-model-extract!`
   (:763) and its existing bounded-retry precedent `max-vocabulary-recovery-retries`
   (:743).

## The change

The shared vocabulary constrains entity-type **names** and nothing else. The
fields that mint URIs are unguarded, so a Model-spec can key a type on one field
while its own constraining vocabulary declares another, and nothing objects.
Measured: 16,701 concepts under one scheme and 2,848 under a variant of it, in a
single run, permanently unmergeable.

Build the gate at Model-spec acceptance:

1. **A pure conformance predicate** in `vocabulary-binding`, public:
   `(keying-conformance model-spec vocabulary)` →
   `{:conforming? boolean :disagreements [{:type … :spec-keying … :vocabulary-keying …}]}`.
   For each type the spec declares that the vocabulary also declares, compare
   Identity keying schemes. **Reuse `same-keying?`** — do not write a second
   predicate. At this seam both sides expose `:uri-keying-fields` (the spec
   declares them; the vocabulary draws them from real reported columns), so the
   strong normalized field-SET path applies, and comparison is order-independent.
   Its keying-ARITY fallback must NOT be reachable from here — that path exists
   for `canonicalize-entity-types`, which compares against landed graph-context
   types carrying URI samples instead of field names.
   A type the vocabulary does not declare is **not** a disagreement — that is
   IK-3b's Keying-proposal territory, out of scope here.
2. **The gate + one re-ask** in `delegate-model-extract!`, alongside the existing
   grain-floor gate. On disagreement, re-ask the Model **once**, threading a
   specific reason as feedback (mirror how `:grain-floor-feedback` is threaded
   into `subordination-evidence`). Introduce `max-keying-reask-attempts` = **1**.
3. **Honest failure.** A disagreement surviving the re-ask returns
   `:status :failed-at-keying-gate` with `:keying-disagreements` surfaced on the
   result, so a failed source is diagnosable without re-running it. A failed
   source must not advance the manifest.

**The gate never rewrites the Model-spec.** It gates, re-asks, and refuses. The
accepted spec must be byte-identical to what the Model authored — assert it. A
post-model deterministic grain-repair guardrail once regressed clean sources and
was removed; do not reintroduce that shape.

### Note on the re-ask bound

The grain-floor path reuses `max-vocabulary-recovery-retries` (3). Keying is
deliberately **1** — ADR-0001's own wording is "one re-ask on mismatch, then
honest per-container failure," and ADR-0002 carries that forward. Do not collapse
the two bounds into one constant; they are different decisions that happen to
live at the same seam.

## TDD cycle list

The propagated tests are at
`docs/build-timeline/issues/identity-keying-gate/propagated-tests/ik3a_keying_gate_test.clj`.
Copy it into `components/ontology/test/ai/obney/orc/ontology/` as your first act.

**Verified RED before dispatch:** it fails to load with
`No such var: vb/keying-conformance` — red for the right reason, not a syntax
error. Confirm that yourself before you start.

Work them ONE AT A TIME, red → green → refactor, in this order:

1. `keying-conformance-equal-schemes-conform-test` — the predicate exists and
   conforming specs conform.
2. `keying-scheme-carries-type-and-keying-fields-test` — a disagreement names its
   type and carries both keyings.
3. `keying-conformance-detects-disagreement-test` — only disagreeing types are
   reported.
4. `keying-conformance-is-order-independent-test` — field order alone is not a
   disagreement. A false positive here burns the source's only retry.
5. `keying-reask-bound-is-exactly-one-test` — the constant.
6. `conforming-spec-accepted-with-no-reask-test` — first seam test; spec returned
   verbatim.
7. `disagreement-reasks-exactly-once-then-passes-test` — the re-ask carries a
   reason naming the keying problem.
8. `persistent-disagreement-fails-source-loudly-test` — bounded failure,
   disagreements surfaced, spec still verbatim.

Then add hand-authored cycles for anything you find: a vocabulary entry with no
keying fields, a spec type absent from the vocabulary, an empty vocabulary
(there is already a hard-stop path for that — do not duplicate it).

**These tests are contract. Never weaken one to make it pass.** If a test is
wrong, stop and report it as a proposed spec divergence — the orchestrator fixes
the spec and re-propagates. A test that is green before you implement is a
finding, not a success.

## Spec excerpt (verbatim — this is the obligation you are discharging)

```
-- T3: the deterministic layer owns identity and enforces by GATE + RE-ASK.
-- It never rewrites the model-spec — a post-model repair guardrail once
-- regressed clean sources and was removed.
rule BindKeyingToVocabulary {
    when: ModelSpecProposed(pass, specification)
    requires: vocabulary_for(pass.run) != null

    ensures:
        for scheme in specification.keying_schemes:
            scheme not in vocabulary_for(pass.run).keying_schemes implies
                ModelSpecReasked(pass: pass, reason: keying_disagrees_with_vocabulary)
}

-- Unjustified disagreement earns exactly one re-ask, then honest failure —
-- the same shape ADR-0001 ratified for entity-type names.
rule FailSourceOnUnresolvedKeyingDisagreement {
    when: ModelSpecReasked(pass, reason)
    requires: reask_count(pass) > 1

    ensures: pass.outcome = failed
}

-- The set of fields the shared vocabulary declares as identifying an
-- entity-type. Two concepts with the SAME scheme and DIFFERENT values are
-- distinct by definition.
value IdentityKeyingScheme {
    entity_type: String
    keying_fields: List<String>
}
```

**Obligations covered:** `rule-success.BindKeyingToVocabulary`,
`rule-failure.BindKeyingToVocabulary.1`,
`rule-success.FailSourceOnUnresolvedKeyingDisagreement`,
`rule-failure.FailSourceOnUnresolvedKeyingDisagreement.1`,
`value-equality.IdentityKeyingScheme`, `entity-fields.IdentityKeyingScheme`.

## Do NOT touch

- `specs/*.allium` — **report divergences, never edit.**
- `CONTEXT.md` — the orchestrator owns the glossary.
- Any existing test file, including `sl_a2_grain_floor_test.clj`,
  `vocabulary_binding_test.clj`, `vocabulary_proposal_test.clj`. Read them; do
  not modify them. If one of them starts failing, that is a regression you caused
  — root-cause it, do not adjust the test.
- The Keying **proposal** path (justified disagreement accepted + recorded) —
  that is IK-3b, a separate slice. Leave a seam, not an implementation.
- Landed-keying immutability — that is IK-4.
- `canonicalize-entity-types` and its arity fallback.

## Live QA the orchestrator will run

Do not attempt these yourself; know they are coming so you do not leave a gap:

- A real single-source build with a real model, with a keying disagreement
  deliberately induced, confirming exactly one re-ask and then an honest source
  failure — live, not only against the fake delegate.
- The failure reason read back **from the store**, not from a return value.
- `clj -M:poly test brick:ontology` from the repo root, with the suite asserted
  to have actually run (namespace count > 0 and a completion marker — zero output
  is a harness fault, not a pass).
- Confirmation that the accepted Model-spec in a real run is byte-identical to
  what the Model authored.

## Disciplines (binding — verbatim, do not summarise)

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no
  "probably," no jumping to conclusions. Reproduce → minimize → fix the actual
  cause. Don't blame the network or the model — the cause is in the code or the
  setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool
  that stores results oddly can fake a symptom): distinguish "the work is wrong"
  from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical
  tracer-bullet slices, never horizontal. Test **behavior through public
  interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject
  effects as capabilities that **default to the real impl and are faked in
  tests**. The `:delegate-fn` seam already exists — use it.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient.
- **Report faithfully** — including your own mis-steps and anything you couldn't
  verify.
- **No hardcoded phrase lists, per-source rules, domain names or tuned
  constants.** Structural and relational checks only.
- **Gate via `clj -M:poly test brick:ontology` from the repo root.** Never
  `:dev:test` alone — it bypasses the brick-boundary gate and runs a subset
  (false-green).
- **Commit only when asked.**

## Report back

- What you **independently** verified — which suites you ran, what output you
  read. Not what you assumed.
- The coverage line: `N obligations, M covered, K uncovered`, with a reason per
  uncovered (infrastructure gap / unmappable). No silent caps.
- Any mock, stub or TODO skeleton left behind, declared as a **tracked gap** —
  never inside a "done" claim.
- Proposed divergence classifications (spec bug / code bug / aspirational design
  / intentional gap) for anything where the spec excerpt above and the code
  disagree.
- Whether the arity fallback is reachable from your gate. If it is, say so — that
  is a finding.
- Your own mis-steps, and anything you could not verify.
