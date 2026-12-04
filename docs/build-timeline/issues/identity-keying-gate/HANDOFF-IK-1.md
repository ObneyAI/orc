# Handoff — IK-1: Model-spec revision persistence

Implementation brief for a fresh agent. Isolated worktree off
`feature/ontology-architecture` @ `287b4acf`. Self-contained — do not dereference
`specs/`. Runs in PARALLEL with IK-3a; you share no files with it.

## Read first (in this order)

1. `components/ontology/test/ai/obney/orc/ontology/s14_orsd_spec_storage_test.clj`
   — **your structural template.** Append-only, current + history, per-ontology,
   with the Malli command gate firing through `cp/process-command`. Your slice is
   the same shape keyed per (ontology, source).
2. `components/ontology/src/.../core/commands.clj` — `record-ontology-spec` (S14,
   ~:372) for the append-only command shape, and `record-container-shape` (W1b,
   ~:406) for the persisted-decision discipline: *"append-only side-channel — it
   changes no decision"*, defensive caps, and a dropped-count surfaced rather
   than a silent drop.
3. `components/ontology/src/.../core/read_models.clj` — how the ORSD projection
   holds `:current` + `:history`.
4. `components/ontology/src/.../core/model_subbehavior.clj` —
   `model-spec-contract-schema` (:126). This is the shape you are persisting.

## The change

The Model-spec decided every entity type, Identity keying scheme and Declared
grain for a source — and is written **nowhere**: not an event, not a read model,
not a query. Consequences: an operator cannot ask "under what contract was this
concept minted?" without re-running the LLM, and Carry-forward (IK-5) has no
prior to carry.

Add an append-only `:ontology/record-model-spec` command emitting one
`:ontology/model-spec-recorded` event, projecting to `:current` + `:history` per
**(ontology-id, source-id)**, with public-interface accessors. The body schema is
closed, so a garbage shape is rejected by the command processor's pre-handler
Malli gate before your handler runs — no defensive parsing inside the handler.

**This changes no decision.** It records what the Model already chose. A build
must produce the identical graph with and without it.

## Prototype findings — binding, already verified against real code

Do not re-derive these; they are why the issue is shaped as it is.

1. **The Declared grain is NOT a separate field. Persist the spec AS AUTHORED.**
   An entity-type entry carries `:type` + `:kind` + `:uri-keying-fields`, and for
   `:kind "observation"` **the keying IS the Grain-tuple**. `get-declared-grain`
   therefore *reads* the persisted spec — it does not store a parallel structure.
   This falsified an earlier design that carried `declared_grains` alongside
   `entity_types`; that was two sources of truth for one fact, the exact failure
   mode this whole arc exists to remove. The spec was corrected accordingly.
2. **Persist-as-authored is safe** — a realistic spec round-trips through
   `extract/normalize-model-spec` with entity-type count and keying preserved
   verbatim.
3. **The gate already has its reader** — `vb/canonical-types` exposes exactly
   `:type` + `:kind` + `:uri-keying-fields`. IK-3a will consume revisions through
   it; you do not need to build a new accessor for that.
4. **Cap on entity-type COUNT, not bytes.** Measured: a realistic spec ~410
   bytes; a pathological 50-type × 8-keying-field spec ~6.4 KB. Byte bloat is not
   a credible risk, so do **not** copy the container-shape event's
   column-oriented cap wholesale. Bound the number of entity-type entries and
   surface `:entity-types-truncated` when the bound fires. Choose the cap value
   yourself and justify it in your report — it is a defensive backstop against a
   runaway model, not a tuned constant.

## TDD cycle list

Propagated tests:
`docs/build-timeline/issues/identity-keying-gate/propagated-tests/ik1_model_spec_revision_test.clj`.
Copy it into `components/ontology/test/ai/obney/orc/ontology/` as your first act.

**Verified RED before dispatch:** fails to load with
`No such var: ontology/get-current-model-spec` — red for the right reason, not a
syntax error. Confirm that yourself before starting.

One at a time, red → green → refactor:

1. `record-model-spec-emits-event-and-projects-current` — command, event,
   projection, read back through the public interface.
2. `revisions-are-append-only-with-full-history` — two distinct events land;
   history is chronological; current advances.
3. `revisions-are-scoped-per-source` — two sources, independent streams.
4. `unrecorded-source-returns-nil-not-an-empty-spec` — nil, never an empty spec
   (IK-5 would misread `{}` as "the Model declared nothing").
5. `declared-grain-is-read-from-the-persisted-spec` — the grain is derived from
   an Observation's keying; an entity has none.
6. `malformed-body-is-rejected-loudly-and-lands-no-event` — the anomaly category
   plus belt-and-braces: no event, no projection mutation.
7. `entity-type-cap-drops-are-surfaced-never-silent`.

Then hand-authored cycles for anything you find: a spec with no entity types, a
source-id that is nil, recording the identical spec twice (is that a no-op or a
second revision? decide, test it, and say which in your report).

**These tests are contract. Never weaken one to make it pass.** A test that is
green before you implement is a finding, not a success — report it.

## Spec excerpt (verbatim — the obligation you are discharging)

```
-- The Model-spec, persisted append-only per (ontology, source) so a later
-- pass has a prior to carry forward and the Declared grain is recoverable
-- from the store rather than inferred from URI shape.
entity ModelSpecRevision {
    ontology: Ontology
    source: RegisteredSource
    specification: ModelSpec
    supersedes: ModelSpecRevision?
    recorded_at: Timestamp
}

rule RecordModelSpecRevision {
    when: ModelSpecAccepted(pass, specification)

    ensures: ModelSpecRevision.created(
        ontology: pass.run.ontology,
        source: pass.source,
        specification: specification,
        recorded_at: now
    )
}

-- An Observation's keying IS its Grain-tuple, so the Declared grain is READ
-- from this declaration, never authored or stored separately.
value EntityTypeDeclaration {
    entity_type: String
    kind: ConceptKind
    keying: IdentityKeyingScheme
}

value ModelSpec {
    entity_types: List<EntityTypeDeclaration>
    linking_keys: List<String>
}
```

**Obligations covered:** `rule-success.RecordModelSpecRevision`,
`rule-entity-creation.RecordModelSpecRevision.1`, `entity-fields.ModelSpecRevision`,
`entity-optional.ModelSpecRevision.supersedes`, `entity-fields.DeclaredGrain`,
`value-equality.DeclaredGrain`.

## Do NOT touch

- `specs/*.allium` — **report divergences, never edit.**
- `CONTEXT.md` — the orchestrator owns the glossary.
- Any existing test file, including `s14_orsd_spec_storage_test.clj`. Read it; do
  not modify it. If it starts failing, that is a regression you caused —
  root-cause it, never adjust the test.
- The **wiring** that calls this command from the pipeline. Persisting is this
  slice; making the pipeline call it on acceptance belongs with IK-5 and the
  gate. Build the capability and its tests; leave the caller alone.
- Stamping concepts with the revision — that is IK-2.
- `vocabulary_binding.clj` and `central_evolver.clj`'s delegate seam — IK-3a is
  editing those **in parallel**. Touching them will conflict.

## Live QA the orchestrator will run

- A real single-source build, confirming the revision is present and readable
  from the store, and that an Observation resolves to its Declared grain with no
  LLM call.
- A byte-comparison that the persisted spec equals what the Model authored.
- Confirmation the build produces the identical graph with and without recording
  (it changes no decision).
- `clj -M:poly test brick:ontology` from the repo root, with the suite asserted
  to have ACTUALLY run (namespace count > 0 and a completion marker — zero output
  is a harness fault, not a pass).

## Disciplines (binding — verbatim, do not summarise)

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no
  "probably," no jumping to conclusions. Reproduce → minimize → fix the actual
  cause. And rule out the *harness itself* — distinguish "the work is wrong" from
  "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical
  tracer bullets. Test **behavior through public interfaces**.
- **Real Grain:** commands → schema-validated events → projections. **No bare
  appends.** Assert events LANDED by reading the projection back — never a return
  value, never a byte-regex over stored blobs.
- **Injected-capability seam pattern** — effects default to the real impl, faked
  in tests.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient.
- **No hardcoded phrase lists, per-source rules, domain names or tuned
  constants.** The cap is a defensive backstop — justify it, don't tune it.
- **Gate via `clj -M:poly test brick:ontology` from the repo root.** Never
  `:dev:test` alone — false-green.
- **Report faithfully**, including your own mis-steps.
- **Commit only when asked.**

## Report back

- What you **independently** verified — which suites, what output. Not what you
  assumed.
- The coverage line: `N obligations, M covered, K uncovered`, reason per
  uncovered. No silent caps.
- The cap value you chose and **why**.
- Your answer to "recording the identical spec twice: no-op or second revision?"
- Any mock/stub/TODO left behind, declared as a tracked gap.
- Proposed divergence classifications where the spec excerpt and the code
  disagree.
- Your own mis-steps and anything unverified.
