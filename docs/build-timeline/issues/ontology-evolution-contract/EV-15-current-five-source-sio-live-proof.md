# EV-15 — Current five-source SIO live proof

**Parent PRD:** docs/build-timeline/prd/ontology-evolution-contract.md  
**Specification source:** specs/ontology.allium plus EV-14's final audited 844-obligation ledger.  
**Type:** HITL / SOLO — orchestrator-run capstone; not a subagent implementation handoff.  
**Blocked by:** EV-14 accepted with its final audited ledger complete.

## What to build

Run and inspect the cheapest current five-source accretion proof through the canonical authorized run-evolution!
operation and the current SIO structured-output path. Use the real five-source order: IPEDS, O*NET, and the
crosswalk as entity-defining sources, then wages and PSEO as enrichment, into one persistent ontology.

Use one bounded parent Evolution budget, real configured model/provider, real event store, real embedding and
configured retrieval signals, ontology-scoped BFS, real CQ evidence, current SHACL profile, fragmentation checking,
and RDF export. Read the final Evolution projection and linked ORC execution from the store. Report every Source
pass, selected container and attributed attempt, reconciliation/commit count, degradation, intervention,
reservation, stage, finding, CQ verdict, and terminal fact.

This issue proves the current architecture; a legacy builder, old DSCloj capture, mocked provider, return-value-only
report, partial three-source run, or pre-SIO structured-output path cannot satisfy it. A failed or partial honest run
is a valid finding but not a successful capstone. The human reviews the captured graph quality and proof ledger
before acceptance.

## Acceptance criteria

- [ ] EV-14's final ledger is cited by artifact/path and still accounts for exactly 737 obligations.
- [ ] The run enters through authorized run-evolution!, owns one Evolution run and one linked parent ORC execution,
      and uses current SIO.
- [ ] IPEDS → O*NET → crosswalk → wages → PSEO all receive Source passes in the intended spine-then-enrich order.
- [ ] Every selected container has a bounded attributed attempt; no compacted/missing failure is reported complete.
- [ ] The shared parent budget accounts for delegate and CQ work and never exceeds an enforced limit.
- [ ] The persistent graph contains non-zero meaningful concepts/relationships from all five sources, with source
      provenance and immutable Minting revisions readable from projections.
- [ ] Keying proposals, carry-forward decisions, abstentions/refusals, and any CQ interventions are durable and
      bound to the relevant Source pass/question/evidence baseline.
- [ ] Ontology-scoped BFS contributes persisted CQ evidence and all mandatory retrieval signals run; optional
      degradation is explicit.
- [ ] No confirmed fragmentation exists on a successful capstone; suspected findings, if any, remain visible.
- [ ] Every mandatory stage completes, including fragmentation_check and export; SHACL and RDF artifacts parse
      externally and metadata-rich edges retain ordinary triples plus stable statements.
- [ ] The terminal outcome is complete/goal_satisfied only if CQ thresholds, mandatory stages, reconciliation,
      budget, and fragmentation gates all pass.
- [ ] The operator and human reviewer inspect source coverage, connectivity, graph quality, CQ evidence, projection
      state, linked trace, and exported RDF before sign-off.
- [ ] The run is bounded, all processes shut down cleanly, and zero orphan JVMs remain.
- [ ] The final report includes the exact coverage line and every honest negative; no old capture is substituted.

## Stable Allium obligations — capstone proof anchors

EV-15 consumes EV-14's complete final audited ledger for all 737 obligations. Its live evidence must explicitly cite
that ledger and visibly prove at least these stable capstone obligations:

- rule-success.StartCanonicalEvolutionRun
- rule-entity-creation.StartCanonicalEvolutionRun.1
- rule-success.LinkEvolutionRunToExecutionTrace
- invariant.ExecutionTraceAndEvolutionRecordStayLinked
- rule-success.ReserveSharedEvolutionBudget
- invariant.ParentBudgetBoundsAllReservations
- invariant.BudgetedEvolutionWorkUsesParentReservations
- rule-success.ReconcileContainerExtractionAttempt
- invariant.EverySelectedContainerHasABoundedAttributedAttempt
- rule-success.MintResolvedConceptWithRevision
- invariant.EvolutionMintingRevisionIsImmutableAndDirect
- rule-success.RecordKeyingProposal
- rule-success.CarryForwardPriorModelSpec
- rule-success.AbstainRatherThanMintOnUncertainty
- invariant.CarryForwardDoesNotBypassCurrentEvidence
- rule-success.StartCompetencyQuestionIntervention
- invariant.CompetencyQuestionProgressIsTargetSpecific
- rule-success.RetrieveEvolutionContext
- invariant.DefaultProfileIncludesGraphAndRequiredStages
- rule-success.RecordFragmentationFinding
- rule-success.BlockCompletionOnConfirmedFragmentation
- invariant.CompleteRunHasNoConfirmedFragmentation
- rule-success.AcceptShapeWithinDeclaredCapabilityProfile
- rule-success.VerifyPortableShapeRoundTrip
- rule-success.ExportRelationshipAsRdf
- rule-success.CompleteEvolverRun
- invariant.CompleteRunFinishedEveryMandatoryStage
- invariant.PartialOutcomeIsNotSuccess
- invariant.EvolutionIsAssertionDrivenAtRuntime

## Prototype decision and cadence

No prototype. This is the accepted architecture's current live proof. If the run exposes a product ambiguity or a
missing external capability, stop, classify the finding, and return to the appropriate grill/tend/slice gate. Do not
patch the capstone harness to manufacture success.

## Handoff dependency rule

There is no subagent handoff. The orchestrator authors the final run checklist from EV-14's accepted ledger and the
real current public/provider/store signatures, then performs the bounded run SOLO. HITL review occurs on the
captured projections, trace, source coverage, graph quality, CQ evidence, and exports before acceptance.

## TDD and /inspect-orc stage gate

1. The orchestrator runs /propagate only for the stable IDs owned by this issue and records the original generated output.
2. Run the first generated test before implementation and witness a genuine RED. An already-green test is a finding to investigate.
3. Only after RED is witnessed may the orchestrator write its live-proof execution brief from EV-14's real audited ledger; no subagent handoff is created.
4. Implement one public-interface behavior at a time: RED → GREEN → REFACTOR.
5. Run focused tests, then clojure -M:poly test brick:ontology and any other affected brick; prove the suites actually ran.
6. The orchestrator independently runs /inspect-orc: re-read the implementation, re-run proof, adversarially exercise failures, and read projections/events back.
7. Re-run allium check specs, allium analyse specs, and /weed in check-only mode; compare with specs/COVERAGE.md and classify every divergence.
8. The next dependent edge opens only after inspection accepts this slice.

## Do NOT touch

- specs/*.allium — report every divergence; do not edit the specification. Only the orchestrator may use /tend.
- components/ontology/CONTEXT.md — glossary changes belong to the orchestrator.
- Another EV slice's behavior or API. If a required blocker API is absent or differs from its issue, stop and report.
- Legacy builders except for a narrowly required deprecation assertion; do not create a compatibility redirect.
- Unrelated tests, docs, ADRs, provider configuration, or generated artifacts.

## Report back

- Classify every spec/code disagreement as exactly one of: spec bug, code bug, aspirational design, or intentional gap.
- Include the propagation coverage line exactly as: N obligations, M covered, K uncovered.
- Give one explicit reason for every uncovered obligation; no silent caps.
- Identify every generated mock, stub, TODO, skipped provider path, or harness limitation as a tracked gap.
- Report commands actually run, projection/event evidence actually read, missteps, and anything not verified.

## Disciplines

The Core disciplines from AGENTS.md are binding and reproduced verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never
  horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive
  refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific additions:

- Assert Grain events landed by reading projections back; never trust only a function return.
- Use public Polylith interfaces and the command → event → projection path; no bare event-store appends.
- Generated tests are contract. Never weaken, delete, narrow, skip, or over-mock one to obtain green.
- Compare Allium diagnostics with specs/COVERAGE.md; an exit code alone is not a verdict.
- Use /inspect-orc for the independent stage gate after any dispatched ORC/Grain slice.
- Commit, stage, push, deploy, clean, or remove files only when explicitly asked.
