# EV-2 handoff — Durable Keying proposal

## Status and dependency gate

EV-2 is unblocked. EV-4's canonical Evolution run and producer-owned Source-pass seam passed independent
inspection. The orchestrator propagated only EV-2's three Allium obligations into
`ev2_keying_proposal_contract_test.clj` and witnessed a behavioral RED before writing this brief:

```text
Ran 2 tests containing 19 assertions.
13 failures, 0 errors.
```

The fixture itself creates the Ontology, starts one real tenant-scoped Evolution aggregate with two Source passes,
and reads both passes back. Six setup and sibling-isolation assertions pass. Every RED is downstream of the absent
public `record-keying-proposal!` command/event/projection seam; this is not a compile, fixture, or empty-suite failure.

Do not start EV-3 from this report. EV-2 opens that dependency only after the orchestrator independently runs
`/inspect-orc` and accepts the slice.

## Read first

Read these completely before editing:

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `components/ontology/CONTEXT.md`
5. `components/ontology/docs/adr/0002-identity-keying-is-gated-and-landed-keying-is-immutable.md`
6. `docs/build-timeline/issues/ontology-evolution-contract/EV-2-durable-keying-proposal.md`
7. `components/ontology/test/ai/obney/orc/ontology/ev2_keying_proposal_contract_test.clj`
8. `components/ontology/test/ai/obney/orc/ontology/ev4_canonical_evolution_run_test.clj`
9. `components/ontology/test/ai/obney/orc/ontology/ik3a_keying_gate_test.clj`
10. `components/ontology/test/ai/obney/orc/ontology/ref1_source_refusal_events_test.clj`
11. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`
12. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`
13. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`
14. `components/ontology/src/ai/obney/orc/ontology/interface.clj`
15. The current keying gate in `components/ontology/src/ai/obney/orc/ontology/core/central_evolver.clj` and
    `components/ontology/src/ai/obney/orc/ontology/core/vocabulary_binding.clj` before adding any wiring.

## Verbatim specification excerpt

This excerpt is the contract. Do not edit the `.allium` file; report any divergence to the orchestrator.

```allium
value IdentityKeyingScheme {
    entity_type: String
    keying_fields: Set<String>
}

entity SourcePass {
    run: EvolverRun
    source: SourceInput
    model_spec: ModelSpec?
    selected_containers: List<String>
    outcome: SourceOutcome
    drafts_extracted: Integer
    concepts_committed: Integer
    -- Recorded and surfaced, never silently accepted (component-ADR-0002).
    keying_proposals: List<KeyingProposal>

    windows: ReconcileWindow with pass = this
    refusals: SourceRefusal with pass = this
    extraction_attempts: ContainerExtractionAttempt with pass = this
    -- Present only when the builder REFUSED this source at the model-extract
    -- seam; absent for a delegate-level fault, which is a different failure.
    refusal_reason: RefusalReason?
}

-- The Identity keying scheme equivalent of a Vocabulary proposal: the Model's
-- explicit, justified declaration that a type's keying should differ from the
-- vocabulary's. Recorded and surfaced; never silently accepted.
value KeyingProposal {
    entity_type: String
    proposed_keying: IdentityKeyingScheme
    justification: String
}

-- The Model keeps full modelling freedom through an explicit, justified
-- proposal; the deterministic layer records and surfaces it, and never
-- rewrites the Model-spec.
rule RecordKeyingProposal {
    when: KeyingProposalEmitted(pass, proposal)

    ensures: pass.keying_proposals.add(proposal)
    ensures: KeyingProposalRecorded(pass: pass, proposal: proposal, surfaced: true)
}
```

## Exact change

Implement one narrow vertical public path:

- Add authorized public `record-keying-proposal!` taking `ctx` and
  `{:pass-id <uuid> :proposal <KeyingProposal>}`.
- Add a closed Keying-proposal command schema and schema-valid recorded event. Require a nonblank entity type,
  nonblank justification, a matching proposed-keying entity type, and a nonempty set of nonblank keying fields.
- Resolve the existing Source pass by ID. Derive its run, Ontology and Source scope from projections; callers do not
  get to forge those relationships. Unknown or cross-tenant pass IDs reject before append.
- Tag the fact by Ontology, Evolution run, and Source pass. Extend the existing Source-pass read model so only that
  pass accumulates the proposal as `{:entity-type ... :proposed-keying ... :justification ... :surfaced true}`.
- Preserve the set-valued keying scheme exactly. Declaration order is non-semantic; do not convert this into a
  sequence whose order changes equality.
- The command records an auditable exception request only. It does not accept a Model-spec, change vocabulary,
  bypass the keying gate, fuzzy-match names, or infer a proposal from disagreement evidence.
- Wire the current Model/keying seam only if a real explicit proposal is already emitted there. If the Model output
  has no unambiguous proposal field, stop and classify the missing producer instead of inventing one. The command and
  projection are still the required EV-2 tracer.

This slice stays inside the caller-supplied goal-specific Ontology. Do not read or write the separate behavior-memory
Ontology used by harvesting/R-inject work.

## TDD cycle list

The generated file accounts for all three obligations. Work one test at a time.

1. **RED already witnessed:** `explicit-justified-proposal-is-recorded-on-exact-source-pass`.
   Run only this var. Add the public command → validation → schema-valid event → Source-pass projection path and read
   it back. Stop at GREEN before cycle 2.
2. **RED already witnessed:** `bare-disagreement-cannot-fabricate-a-keying-proposal`.
   Run only this var. Make the public boundary reject mismatch-shaped fields that are not an explicit complete
   proposal and prove the projection stays empty. Stop at GREEN.
3. Re-run `keying-conformance-is-order-independent-test`, `persistent-disagreement-fails-source-loudly-test`, and
   the source-refusal event tests. They are the existing guard that bare mismatch still re-asks/refuses and that
   proposal work did not become silent acceptance.
4. Add one public RED tracer only if production integration reveals an already-authored explicit proposal field that
   must be routed from the Model result to the correct Source pass. Do not guess a producer shape.
5. Refactor while green, then run the required gates below.

Use test-var selection rather than commenting out sibling tests. Never change a generated assertion merely to make
implementation pass.

## Required verification before report-back

- EV-2 propagated namespace: exactly 2 tests and all 19 assertions green.
- Existing keying gate/order/refusal regressions green with actual counts.
- Public projection witness: two Source passes, one proposal on the selected pass, zero on its sibling; event tags and
  schema read back.
- `clojure -M:poly test brick:ontology`; record completion and failures/errors rather than only exit code.
- `clojure -M:poly check`; distinguish the existing W205/W207 baseline from new diagnostics.
- `git diff --check`; staged-file list empty.
- Confirm the protected hashes remain exact:
  - `specs/ontology.allium`: `3306aefb9a456eedbfa2dad41cd558319b2b0d8f45af406fc2539512e8b10b86`
  - generated EV-2 test: `2a6c6fcc77384947f11dcb61878aed401983ead834ea55b603248d276bcd6c08`

No external provider call is required: durability and explicitness are deterministic. EV-15 owns the real five-source
SIO proof. The orchestrator owns `/weed`, Allium convergence, the obligation audit, and final acceptance.

## Do NOT touch

- `specs/*.allium` — the orchestrator is the only spec writer.
- `components/ontology/CONTEXT.md` or ontology ADRs.
- `components/ontology/test/ai/obney/orc/ontology/ev2_keying_proposal_contract_test.clj` — generated contract; never
  weaken, delete, skip, narrow, or over-mock it.
- EV-1 and EV-3 through EV-15 behavior, tests, issue files, handoffs, or status ledgers.
- ORC workflow engine, SIO/LLM, harvesting/R-inject, behavior-memory Ontology, ontology routing, or minting-revision
  behavior.
- Existing keying re-ask/refusal semantics except the minimum additive explicit-proposal routing proven necessary.
- User changes, benchmark artifacts, untracked development harnesses, or unrelated dirty files.
- Git staging, commits, pushes, deploys, cleanup, or deletion.

## Report back

Report only evidence personally observed:

- Files changed and why.
- Every RED and GREEN in order, with exact command/result.
- Command, schema-valid event, tags, and Source-pass projection readback.
- `3 obligations, M covered, K uncovered`, with a reason for each uncovered obligation.
- Every mock, stub, TODO, skeleton, skip, or infrastructure gap.
- Every divergence classified as `spec bug`, `code bug`, `aspirational design`, or `intentional gap`.
- Whether the current Model path has an explicit proposal producer; never claim wiring that was not observed.
- Missteps and anything not verified.
- Do not claim `/weed`, Allium convergence, full acceptance, or completion; the orchestrator independently owns them.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific additions:

- Use real Grain commands, schema-valid events, and projection readback; no bare append.
- Keep direct event-store work tenant-scoped and adapter-exposed commands deny-by-default.
- Generated tests are contract and must remain byte-identical.
- The orchestrator's Discipline 13 overlay re-runs `/weed` check mode, `allium check`, `allium analyse`, and the
  obligation audit after the subagent returns.

## Inspection continuation — public authorization result

Independent inspection added the protected public regression
`ev2_keying_proposal_inspection_test.clj` (SHA-256
`127e12a4f6e8a060a3798f1f249334444b60cdc54a3b658fc88020aec235505c`) and witnessed a genuine RED:

```text
Ran 34 tests containing 141 assertions.
1 failure, 0 errors.
```

The failing assertion removes `:tenant-id` from the otherwise valid public call. The result is `not-found`, not the
required `forbidden`. Cross-tenant and unknown-pass calls return `not-found`, malformed proposals reject, no proposal
lands, and all other EV-2/keying/refusal/W2b assertions pass. Root cause evidence: the command carries
`{:authorized? tenant-scoped?}`, but the public wrapper lacks the explicit tenant guard already used by
`run-evolution!`; the handler reaches tenant-scoped projection lookup and reports absence.

Repair exactly this public-boundary result with one RED→GREEN cycle. Prefer the same additive public guard pattern as
the canonical Evolution operation. Do not change Grain authorization semantics, the command handler, generated or
inspection tests, proposal validation, event/projection behavior, specs, ontology routing, or downstream slices.
Re-run the inspection namespace, generated EV-2 namespace, and the focused keying/refusal set before reporting.
