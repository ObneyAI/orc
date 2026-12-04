# EV-12 — Fail-closed SHACL capability profile

**Parent PRD:** docs/build-timeline/prd/ontology-evolution-contract.md  
**Specification source:** specs/ontology.allium, especially ShapeCapabilityStatus, ShapeCapability, ShaclProfile,
OntologyShape, AcceptShapeWithinDeclaredCapabilityProfile, RejectUnsupportedShapeConstruct, and
VerifyPortableShapeRoundTrip.  
**Type:** AFK after a HITL prototype decision gate  
**Blocked by:** EV-4 and P-2. P-2 is complete only after its empirically witnessed matrix is captured by the
orchestrator through /tend and allium check/analyse are accepted.

## What to build

Implement the exact versioned SHACL capability matrix established by P-2 through the canonical public ontology and
Evolution boundaries. Every submitted construct must resolve to exactly one witnessed status: portable, explicit
ORC extension, or unsupported.

Portable constructs must round-trip through the supported EDN → TTL → external validator → observed result path
without semantic loss. Extension constructs must remain explicitly marked and may not be advertised as portable.
Any unsupported or unknown construct must fail closed with its complete unsupported set; it may never be ignored,
partially installed, or reported as validated. The external validator/process is an injected capability with the
real implementation as default and a controlled test substitute.

This issue implements the tended matrix. It does not decide the matrix and does not promise all SHACL Core or
Advanced Features.

## Acceptance criteria

- [ ] P-2 empirically exercises the actual library stack and records the precise portable/extension/unsupported
      construct matrix plus TTL round-trip evidence.
- [ ] Before propagation or handoff, the orchestrator captures the P-2 answer with /tend and accepts allium check
      and allium analyse against the coverage baseline.
- [ ] A versioned ShaclProfile exposes every supported matrix entry with one status.
- [ ] A portable-only submission is accepted, projected, exported to TTL, processed by the external validator, and
      read back with equivalent constraint/verdict meaning.
- [ ] An extension submission is accepted only as an explicit extension and is never labeled portable.
- [ ] Any submission containing an unsupported or unknown construct is rejected atomically with the complete
      unsupported set and leaves no partially accepted shape.
- [ ] Retried submissions are idempotent and remain tenant/ontology scoped.
- [ ] External-validator absence/failure is surfaced honestly and cannot become a successful round-trip claim.
- [ ] Tests exercise public commands/queries and projection readback, not only EDN interpreter helpers.

## Stable Allium obligations

Exact stable IDs from the current 844-obligation Allium plan:

- enum-comparable.ShapeCapabilityStatus
- value-equality.ShapeCapability
- entity-fields.ShapeCapability
- value-equality.ShaclProfile
- entity-fields.ShaclProfile
- entity-fields.OntologyShape
- rule-success.AcceptShapeWithinDeclaredCapabilityProfile
- rule-failure.AcceptShapeWithinDeclaredCapabilityProfile.1
- rule-entity-creation.AcceptShapeWithinDeclaredCapabilityProfile.1
- rule-success.RejectUnsupportedShapeConstruct
- rule-failure.RejectUnsupportedShapeConstruct.1
- rule-success.VerifyPortableShapeRoundTrip
- rule-failure.VerifyPortableShapeRoundTrip.1
- rule-success.DeriveShapeInstructionsFromDeclaredSchema
- rule-failure.DeriveShapeInstructionsFromDeclaredSchema.1
- invariant.NoHandMaintainedShapeInstruction

## Prototype decision and cadence

P-2 is mandatory and precedes propagation/handoff. Its single question is: which constructs does the actual library
stack preserve through EDN → TTL → EDN as portable, which need a named ORC extension, and which must fail closed?

The prototype must use the real serializer/parser and at least one real external SHACL validator. It must report the
exact construct matrix and TTL round-trip result, including falsified assumptions. The prototype is throwaway.
Only the orchestrator may capture the answer with /tend. EV-12 remains blocked until that tended spec passes
check/analyse. No implementation agent may reinterpret or expand the matrix.

## Handoff dependency rule

Do not author or dispatch EV-12 until EV-4 is inspected and P-2's answer is tended and verified. The handoff must
quote the real accepted profile/matrix identifiers and actual public run/ontology signatures. If the tended
obligations differ from the stable list above, stop and re-slice rather than silently widening the issue.

## TDD and /inspect-orc stage gate

1. The orchestrator runs /propagate only for the stable IDs owned by this issue and records the original generated output.
2. Run the first generated test before implementation and witness a genuine RED. An already-green test is a finding to investigate.
3. Only after RED is witnessed may the orchestrator write the implementation handoff from the blockers' real inspected APIs.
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
