# EV-3 continuation handoff — one-turn Carry-forward reconciliation

## Status and dependency gate

EV-1 and EV-2 are independently inspected. EV-3's durable offer/decision fact layer is green, but independent
inspection proved that no prior reaches the actual Model request and no decision is consumed. P-4 then falsified
nested decisions and a second decision LLM and ratified one Model turn with sibling outputs followed by a
deterministic reconciliation node before Extract. The orchestrator tended that protocol into the spec, ran Allium
check/analyse, re-propagated the expanded 20-obligation seam, and personally witnessed the new runtime contract RED.

Do not start EV-9 from a subagent report. EV-3 opens that dependency only after independent `/inspect-orc`.

## Read first

Read these completely before editing:

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `components/ontology/CONTEXT.md`
5. `components/ontology/docs/adr/0002-identity-keying-is-gated-and-landed-keying-is-immutable.md`
6. `docs/build-timeline/issues/ontology-evolution-contract/EV-3-carry-forward-and-abstention.md`
7. `components/ontology/test/ai/obney/orc/ontology/ev3_carry_forward_contract_test.clj`
8. `components/ontology/test/ai/obney/orc/ontology/ev3_carry_forward_inspection_test.clj`
9. `components/ontology/test/ai/obney/orc/ontology/ev3_carry_forward_runtime_contract_test.clj`
10. EV-1's revision tests and the real revision command/read-model/public interfaces.
11. EV-2's generated/inspection tests and the real `record-keying-proposal!` command/read-model/public interface.
12. `core/model_subbehavior.clj`, especially its blackboard schemas, both resilient/non-resilient Model nodes,
    prompt, reads, and writes.
13. `core/central_evolver.clj`, especially `model-extract-pipeline-def`, `landed-model-spec-for`,
    `delegate-model-extract!`, the keying gates, and every production caller.
14. `ik3a_keying_gate_test.clj`, `ik4_landed_keying_wiring_test.clj`,
    `ik4_landed_keying_immutability_test.clj`, and Source-refusal regressions.

## Verbatim specification excerpt

This is the contract. Do not edit `specs/*.allium`; report a divergence to the orchestrator.

```allium
enum CarryForwardDecision { keep | update | retire | uncertain }

value CarryForwardDisposition {
    entity_type: String
    decision: CarryForwardDecision
}

value KeyingProposalIntent {
    entity_type: String
    proposed_keying_fields: List<String>
    justification: String
}

value ModelSpecProposal {
    specification: ModelSpec
    carry_forward_decisions: List<CarryForwardDisposition>
    keying_proposal_intents: List<KeyingProposalIntent>
}

rule CarryForwardPriorModelSpec {
    when: ModelSpecRequested(pass)
    requires: current_model_spec_revision(pass.run.ontology, pass.source) != null

    ensures: PriorModelSpecOffered(
        pass: pass,
        prior: current_model_spec_revision(pass.run.ontology, pass.source),
        current_evidence: complete_current_model_evidence(pass)
    )
    ensures: pass.prior_model_spec_revision = current_model_spec_revision(pass.run.ontology, pass.source)
}

rule ReconcileCarryForwardModelSpec {
    when: ModelSpecProposed(pass, proposal)
    requires: pass.prior_model_spec_revision != null
    requires: proposal_is_structurally_valid(proposal)
    requires: decisions_are_unique_and_exhaustive_for_prior(
        proposal.carry_forward_decisions,
        pass.prior_model_spec_revision.specification
    )
    requires: decisions_agree_with_complete_current_spec(
        proposal.carry_forward_decisions,
        pass.prior_model_spec_revision.specification,
        proposal.specification
    )

    ensures: pass.carry_forward_decisions = proposal.carry_forward_decisions
    ensures: CarryForwardProposalValidated(pass: pass, proposal: proposal)
    ensures:
        for disposition in proposal.carry_forward_decisions:
            CarryForwardDecided(
                pass: pass,
                proposal: proposal,
                entity_type: disposition.entity_type,
                decision: disposition.decision
            )
}

rule AbstainRatherThanMintOnUncertainty {
    when: CarryForwardDecided(pass, proposal, entity_type, decision)
    requires: decision = uncertain
    requires: prior_declaration_is_retained_exactly(
        pass.prior_model_spec_revision.specification,
        proposal.specification,
        entity_type
    )

    ensures: PriorEntityTypeRetained(pass: pass, entity_type: entity_type)
}

rule ApplyCertainCarryForwardDecision {
    when: CarryForwardDecided(pass, proposal, entity_type, decision)
    requires: decision = keep or decision = update or decision = retire

    ensures:
        if decision = keep:
            PriorEntityTypeKept(pass: pass, entity_type: entity_type)
        if decision = update:
            PriorEntityTypeUpdated(pass: pass, entity_type: entity_type)
        if decision = retire:
            PriorEntityTypeRetired(pass: pass, entity_type: entity_type)
}

invariant CarryForwardDoesNotBypassCurrentEvidence {
    for pass in SourcePasses:
        prior_model_spec_is_context_not_filter_or_acceptance_bypass(pass) and
        carry_forward_uses_same_model_turn_with_complete_current_evidence(pass) and
        extract_receives_only_reconciled_current_model_spec(pass) and
        keying_proposal_intents_use_record_keying_proposal_without_authorizing_rekey(pass)
}
```

## Exact change

Complete EV-3 through the existing goal-specific Ontology and Model→Extract behavior tree:

- Add optional structured `:prior-model-spec-revision` to the Model blackboard and to both resilient and
  non-resilient Model reads. It is the exact current EV-1 revision body resolved from the addressed Source pass;
  server-held tenant/Ontology/run/pass/Source/revision identities never enter model-authored output.
- In the same existing Model LLM turn, add structured sibling outputs `:carry-forward-decisions` and
  `:keying-proposal-intents`. Preserve the existing complete `:model-spec`, reasoning, candidate axioms, and every
  current evidence input unchanged. Do not create a second LLM node.
- Extend the fixed pipeline blackboard/delegate mappings and insert one deterministic `:code` node named
  `reconcile-carry-forward-model-spec` after `delegate-model` and before canonicalization/Extract. Its function is
  `ai.obney.orc.ontology.core.central-evolver/reconcile-carry-forward-model-spec-node`.
- The reconciliation node must be pure, total, and fail closed. With a prior, require a structurally valid complete
  current proposal and exactly one unique decision for each and only each prior type. `keep` and `uncertain` retain
  the exact prior declaration, `update` retains that type with a real change, and `retire` omits it. New types
  grounded in current evidence remain allowed. No prior means empty decision/proposal ledgers and existing first-pass
  behavior.
- Follow reconciliation with an explicit `:condition` node named `carry-forward-reconciliation-passed`, checking
  `:carry-forward-status = :validated` with `:on-fail :failure`. Move the landed/vocabulary keying verdict needed by
  this proposal into the pre-Extract deterministic boundary as well: an invalid or unresolved proposal must stop the
  sequence before `delegate-extract`, not merely refuse after extraction has already run. Preserve its attributable
  outputs so the outer boundary can record or surface the appropriate decision/proposal/refusal facts.
- `delegate-model-extract!` must resolve/offer the exact current prior for an addressed `:source-pass-id`, pass only
  its body to the Model, retain the exact revision ID server-side, and surface the validated sibling ledgers. Keep
  the direct optional `:prior-model-spec-revision` input used by the generated seam test, but never accept a
  caller-chosen revision ID as ownership authority.
- After a successful deterministic reconciliation, record decisions through EV-3's existing public command against
  the exact offered revision. A malformed/stale/wrong-scope prior or rejected ledger must append nothing.
- Normalize a validated Keying-proposal intent into EV-2's exact public shape:
  `{:entity-type t :proposed-keying {:entity-type t :keying-fields #{...}} :justification ...}`. Only an explicit,
  nonblank, matching intent for an unlanded keying disagreement is recorded. It remains surfaced unresolved evidence
  and does not authorize the pass. A landed re-key is refused before proposal routing and records zero proposals.
- Preserve every existing vocabulary, graph/BFS context, selection, grain-floor, bounded re-ask, refusal, empty
  extraction, and landed-keying behavior. The deterministic reconciliation node validates; it does not rewrite the
  Model-spec.

This is not behavior-memory/minting or R-inject harvesting work. It reads and writes only the caller's goal-specific
Ontology/Source pass and must not touch the separate searchable behavior-memory Ontology or its routing.

One integration limit is explicit: `run-evolution!` currently passes `:evolution-run-id` to a consumer-published
canonical root, while the older imperative `run-central-evolver!` accepts no run/pass identity. Do not hide that gap
by wrapping the imperative evolver in one mega `:code` node or by matching duplicate Source descriptors. This slice
must make the per-Source-pass Model→reconcile→Extract subtree genuinely composable using its real pass ID. EV-14 owns
the whole canonical-root composition/live proof and must iterate the projected Source passes in request order.

## Personally witnessed RED

The existing fact contract is green (`3 tests / 27 assertions`). The independent inspection probe is RED (`1 test /
1 assertion / 1 failure`) because the actual delegate request has no prior. The new generated runtime namespace is
RED at `6 tests / 43 assertions / 30 failures / 0 errors`; thirteen setup/current-behavior assertions pass.

Per test:

1. `one-model-turn-receives-prior-beside-unchanged-current-evidence`: 1 test, 5 pass, 1 fail.
2. `behavior-tree-reconciles-between-one-model-author-and-extract`: 1 test, 2 pass, 8 fail.
3. `deterministic-reconciliation-accepts-exhaustive-consistent-decisions`: 1 test, 0 pass, 5 fail.
4. `deterministic-reconciliation-fails-closed-on-invalid-ledgers`: 1 test, 0 pass, 10 fail.
5. `first-pass-remains-prior-free-and-cannot-fabricate-decisions`: 1 test, 2 pass, 2 fail.
6. `runtime-records-decisions-and-routes-proposals-without-authorizing-rekey`: 1 test, 4 pass, 4 fail.

## TDD cycle list

Work one named test at a time in the order above. Re-run the exact test and stop at GREEN before the next cycle.
Generated assertions are immutable. A compile/harness failure is not behavioral RED; correct the harness and
re-establish the intended RED before implementing.

After cycle 6, run the preexisting inspection probe and original generated EV-3 contract. Then run EV-1, EV-2,
IK-3a, IK-4, refusal, Model-subbehavior, central-evolver, and Model→Extract regressions. Refactor only while green.

## Required verification before report-back

- Original generated EV-3: exactly 3 tests/27 assertions green.
- Generated EV-3 runtime: exactly 6 tests/44 assertions green. The orchestrator
  superseded the original 43-assertion fixture after EV-3E made landedness a
  server-owned graph fact: the landed-rekey case now creates a real concept
  through the public API instead of treating caller `:landed-types` as proof.
- Independent prior-binding probe: 1 test/1 assertion green.
- Focused regressions with actual namespace/test/assertion counts.
- Real event/projection witness for exact prior offer, exhaustive decisions, retained uncertainty, separate surfaced
  EV-2 proposal, zero proposal for landed re-key, and rejected payloads appending nothing.
- `clojure -M:poly test brick:ontology`, confirming the suite actually ran.
- `clojure -M:poly check`, distinguishing existing W205/W207.
- `git diff --check`; staged list empty.
- Protected hashes remain exact:
  - `specs/ontology.allium`: `a545ddfbfedaebf1238b5aba58a8ebe3a9657320a2d975c709af6d9e9a7d0a41`
  - original generated EV-3: `e749a31fddf99bfaa8ab45c069da4fcc658e5899d61ccc62f511acd1abf36f40`
  - independent prior probe: `28de9c2e70bb49598225cd08559ccff97597760f4ec0124bdf21f69c1b4ad885`
  - generated runtime contract: `5614582a9f5b1f708358de2f2c2997eb853881c6808153c5c03e912cc6056512`
    (orchestrator-propagated supersession; the original `91a9148...` contract
    was restored first, reproduced RED at the landed-rekey assertions, then
    strengthened with a public real-concept fixture without weakening any
    behavioral assertion)

No external provider call is required; EV-15 owns real five-source SIO/embedding/store evidence. The orchestrator owns
independent `/inspect-orc`, `/weed` check mode, Allium convergence, obligation audit, and acceptance.

## Do NOT touch

- `specs/*.allium`; report divergences—the orchestrator is the only spec writer.
- `components/ontology/CONTEXT.md`, ontology ADRs, PRD, issue/README, coverage, or checklist.
- The three protected EV-3 test files named above; never weaken/delete/skip/narrow/over-mock them.
- EV-1/EV-2 public contracts except to consume their exact APIs.
- EV-4 through EV-15 lifecycle, budget, extraction-attempt, review, CQ, retrieval, SHACL, fragmentation, RDF, or
  live-proof territory.
- ORC engine, SIO/LLM library boundary, harvesting/R-inject, behavior-memory Ontology, or ontology routing.
- User changes, benchmark artifacts, untracked development harnesses, unrelated dirty files, staging, commits,
  pushes, deploys, cleanup, or deletion.

## Report back

- Files changed and why; every RED/GREEN in order with exact counts.
- Commands/events/tags/projections actually observed.
- `20 obligations, M covered, K uncovered`, with every uncovered obligation named and explained.
- Every mock/stub/TODO/skeleton/skip/infrastructure gap.
- Every divergence classified as `spec bug`, `code bug`, `aspirational design`, or `intentional gap`.
- Evidence that prior and unchanged current evidence entered the same Model turn, reconciliation preceded Extract,
  and proposals did not authorize keying.
- Missteps and anything not verified. Do not claim `/inspect-orc`, Allium convergence, or acceptance.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding:

- Use real Grain commands, schema-valid events, and projection readback; no bare event-store appends.
- Keep direct event-store work tenant-scoped and adapter-exposed commands deny-by-default.
- Preserve graph BFS as a first-class retrieval input beside, not instead of, other declared retrieval signals.
- Generated tests are contract and must remain byte-identical.
- Commit, stage, deploy, or publish only when explicitly asked.
