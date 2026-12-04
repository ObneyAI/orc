# EV-1 handoff — Minting-revision pointer

## Status and dependency gate

EV-1 is unblocked. The orchestrator propagated its six EV-1 Allium obligations into
`ev1_minting_revision_pointer_test.clj` and witnessed RED before this brief was written:

```text
Ran 5 tests containing 18 assertions.
9 failures, 0 errors.
```

The failures are the missing behavior: the pointer is dropped, missing pointers are accepted, and cross-Ontology
and cross-Source pointers are accepted. The fixture itself successfully records Model-spec revisions, creates
Ontologies, dispatches public commands, and reads projections, so this is not a setup or empty-suite false green.

Do not start EV-3 from this report. EV-1 opens that dependency only after the orchestrator independently runs
`/inspect-orc` and accepts the slice.

## Read first

Read these completely before editing:

1. `AGENTS.md`
2. `docs/ORC-PRINCIPLES.md`
3. `components/ontology/CONTEXT.md`
4. `components/ontology/docs/adr/0002-identity-keying-is-gated-and-landed-keying-is-immutable.md`
5. `docs/build-timeline/issues/ontology-evolution-contract/EV-1-minting-revision-pointer.md`
6. `components/ontology/test/ai/obney/orc/ontology/ev1_minting_revision_pointer_test.clj`
7. `components/ontology/test/ai/obney/orc/ontology/ik1_model_spec_revision_test.clj`
8. `components/ontology/test/ai/obney/orc/ontology/ik4_landed_keying_wiring_test.clj`
9. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`
10. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`
11. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`
12. `components/ontology/src/ai/obney/orc/ontology/interface.clj`
13. The real landing chain in `core/central_evolver.clj`, `core/reconcile_subbehavior.clj`, and
    `core/rlm_discovery.clj`.

## Verbatim specification excerpt

This excerpt is the contract. Do not edit the `.allium` file; report any divergence to the orchestrator.

```allium
entity Concept {
    ontology: Ontology
    uri: String
    label: String
    description: String
    scope: ConceptScope
    provenance: ConceptProvenance
    broader_uris: List<String>
    indicators: List<String>
    embedding: List<Decimal>?
    -- Present for concepts minted by Evolution; absent for manual and legacy
    -- concepts. Never inferred from URI shape or mutable current state.
    minting_revision: ModelSpecRevision?
    created_at: Timestamp
    updated_at: Timestamp?

    outgoing: ConceptRelationship with source = this
    incoming: ConceptRelationship with target = this
}

-- IK-2: an evolution-minted concept directly and immutably identifies the
-- accepted Model-spec revision that supplied its identity and Declared grain.
rule MintResolvedConceptWithRevision {
    when: ResolvedDraftCommitted(draft, revision, definition)
    requires: draft.identity_resolved = true
    requires: revision.ontology = draft.pass.run.ontology
    requires: revision.source = draft.pass.source

    ensures: Concept.created(
        ontology: draft.pass.run.ontology,
        uri: definition.uri,
        label: definition.label,
        description: definition.description,
        scope: definition.scope,
        provenance: definition.provenance,
        broader_uris: definition.broader_uris,
        indicators: definition.indicators,
        embedding: null,
        minting_revision: revision,
        created_at: now,
        updated_at: null
    )
}

invariant EvolutionMintingRevisionIsImmutableAndDirect {
    for concept in Concepts:
        concept.provenance.kind = source_extracted implies concept.minting_revision != null
}
```

## Exact change

Implement the narrow end-to-end behavior through the existing public and production boundaries:

- An Evolution-created Concept carries one direct UUID pointer to the exact append-only Model-spec revision event
  that minted it. Use the ubiquitous Clojure field `:minting-revision-id` consistently in command, event, and
  projection shapes.
- The pointer resolves to a revision in the same Ontology and for the same Source named by the Concept provenance.
  Missing, unknown, cross-Ontology, and cross-Source pointers reject before a Concept event can land.
- Manual, imported, system-static, and legacy concepts remain valid without this optional field. Do not infer a
  pointer for them and do not infer one from a URI or from the current revision.
- A later Model-spec revision never repoints an existing Concept.
- Thread the recorded revision ID through the current central-evolver → Reconcile → universal landing path so a
  real Evolution landing supplies the pointer. Do not introduce a second landing path or a bare append.
- Keep validation behind a small public/read-model seam; do not make every caller scan the raw event store.

The generated tests do not authorize work on EV-2 or later slices.

## TDD cycle list

The generated file contains all contract tests because `/propagate` must account for all six obligations. Work
them one at a time; do not implement the whole batch before observing each cycle.

1. **RED already witnessed:** `evolution-concept-persists-a-resolvable-minting-revision`.
   Run only this var. Make command schema → command handler → event schema → Concept projection preserve the direct
   pointer, and make the persisted revision resolve through the public read surface. Stop at GREEN.
2. **RED:** `source-extracted-concept-without-a-revision-is-rejected`.
   Add the narrow conditional guard for Evolution/source-extracted creation. Verify no event and no projected
   Concept. Preserve pointer-free manual/imported/legacy behavior. Stop at GREEN.
3. **RED:** `revision-from-another-ontology-cannot-mint-the-concept`.
   Add projection-backed revision lookup/scoping; reject before append. Stop at GREEN.
4. **RED:** `revision-from-another-source-cannot-mint-the-concept`.
   Compare the revision's persisted Source with provenance `:source-reference`; reject mismatch. Stop at GREEN.
5. **RED:** `later-model-spec-revision-does-not-repoint-an-existing-concept`.
   Prove append-only immutability. Prefer no new mutation path; make only the minimal change needed. Stop at GREEN.
6. **New hand-authored tracer cycle:** drive the real current central evolver with the existing injected Model seam,
   a real in-memory Grain store, and the real Reconcile/landing path. Read back the Model-spec revision and landed
   Concept projections and prove their IDs match. This test must fail before production threading is added.
7. Add narrowly necessary regression cases discovered during cycles, one RED at a time. Then refactor while green.

For a single test var, use the repository's Clojure test tooling rather than commenting out sibling tests. Never
change an assertion merely to obtain GREEN.

## Required verification before report-back

- Targeted EV-1 namespace: 5 tests, all assertions green after implementation.
- The new production-wiring tracer test green with real command/event/projection readback.
- Existing IK-1 and IK-4 namespaces green.
- `clojure -M:poly test brick:ontology`; confirm tests actually ran and record totals/completion, not only exit code.
- `git diff --check` on every touched file.
- No bare event-store append, no direct cross-component private call, and every direct store operation tenant-scoped.

Do not run live providers for this slice: the behavior is deterministic and the Model is an injected capability.
The orchestrator—not the implementation subagent—will independently run the broader `/inspect-orc` and live
projection probes.

## Do NOT touch

- `specs/*.allium` — only the orchestrator writes the spec.
- `components/ontology/CONTEXT.md` and ontology ADRs.
- The generated assertions in `ev1_minting_revision_pointer_test.clj`; they are contract and must not be weakened,
  deleted, skipped, narrowed, or over-mocked.
- EV-2 through EV-15 behavior, tests, or issue files.
- Legacy public APIs except the minimum additive compatibility needed to keep their existing tests green; do not
  silently redirect a legacy builder to the central evolver.
- Provider configuration, docs outside this handoff, benchmark artifacts, untracked development harnesses, or user
  changes already in the working tree.
- Git staging, commits, pushes, deploys, cleanup, or deletion.

## Report back

Report only evidence you actually observed:

- Files changed and why.
- Each TDD cycle in order, including the RED and GREEN command/result.
- Commands/events/projections read back, including the revision ID and Concept pointer from the real production
  tracer.
- `6 obligations, M covered, K uncovered`, with one reason for every uncovered obligation.
- Any generated mock, stub, TODO skeleton, skipped path, or harness limitation as a tracked gap.
- Every spec/code mismatch classified as exactly one of: `spec bug`, `code bug`, `aspirational design`, or
  `intentional gap`.
- Missteps and anything not verified.
- Do not claim `/weed`, Allium convergence, full-brick acceptance, or slice completion unless you personally ran the
  named proof. The orchestrator owns final `/inspect-orc` acceptance.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific additions:

- Real Grain means command → schema-valid event → projection readback. No bare appends.
- Generated tests are contract and are never weakened to pass.
- Use right-sized ORC nodes and the existing Reconcile/landing path; this slice does not add a workflow or loop.
- The orchestrator's Discipline 13 overlay re-runs `allium check`/`analyse`, runs `/weed` in check mode with classified
  divergences, and performs the obligation audit after the subagent returns.
