# EV-11 — Fragmentation persistence and completion gate

**Parent PRD:** docs/build-timeline/prd/ontology-evolution-contract.md  
**Specification source:** specs/ontology.allium, especially FragmentationFinding, RecordFragmentationFinding,
CompleteEvolverRun, BlockCompletionOnConfirmedFragmentation, and CompleteRunHasNoConfirmedFragmentation.  
**Type:** AFK  
**Status:** blocked pending EV-5B and EV-9 implementation and independent inspection.  
**Blocked by:** EV-5B and EV-9

## What to build

Deliver one end-to-end path through the canonical authorized run-evolution! operation that detects identity
fragmentation, records each finding as a durable run-owned fact, projects it for inspection, and makes the same
projected facts part of terminal evaluation.

Confirmed and suspected findings are different facts with different consequences. Confirmed fragmentation must
complete the fragmentation_check mandatory stage but prevent complete, producing partial with Termination reason
confirmed_fragmentation. Suspected fragmentation remains visible health/review evidence and must not automatically
fail an otherwise complete run. A nominal CQ pass, unrelated graph growth, or an unpersisted helper result may not
launder confirmed fragmentation. Detection and confirmation must be reconstructible from durable evidence and
tenant/ontology/run scoped.

The slice is complete only when the public result, Grain projection, linked ORC execution, stage ledger, and
termination record tell the same story.

## Acceptance criteria

- [ ] The public canonical Evolution path records suspected and confirmed Fragmentation findings with run, Identity
      scheme, confidence, evidence, and detection time.
- [ ] Replaying/rebuilding projections reproduces the findings without provider calls or transient process state.
- [ ] A confirmed finding prevents complete even when CQ thresholds pass and all other mandatory stages completed.
- [ ] That path ends terminal/partial with Termination reason confirmed_fragmentation and no unrelated Failed stage.
- [ ] A suspected-only finding remains queryable and does not by itself prevent complete.
- [ ] fragmentation_check is declared and recorded as a mandatory stage under the default profile.
- [ ] Tenant, ontology, and run isolation prevent one run's finding from changing another run's terminal outcome.
- [ ] Duplicate/retried detection is idempotent under command identity and cannot create contradictory completion.
- [ ] `evaluate-evolution-exit! ctx run-id` rejects without mutation while any Producer-input intake failure lacks a
      recovery or any causally preceding successful Producer output remains unreconciled; after distinct valid
      recovery and reconciliation, the same public exit operation may complete when every other guard is true.
- [ ] Tests drive run-evolution! and read both the Evolution projection and linked ORC execution back.

## Stable Allium obligations

Exact stable IDs from the current 914-obligation Allium plan:

- enum-comparable.FragmentationConfidence
- entity-fields.FragmentationFinding
- entity-relationship.EvolverRun.fragmentation_findings
- rule-success.RecordFragmentationFinding
- rule-entity-creation.RecordFragmentationFinding.1
- rule-success.CompleteEvolverRun
- rule-failure.CompleteEvolverRun.1
- rule-failure.CompleteEvolverRun.2
- rule-failure.CompleteEvolverRun.3
- rule-failure.CompleteEvolverRun.4
- rule-failure.CompleteEvolverRun.5
- rule-failure.CompleteEvolverRun.6
- rule-failure.CompleteEvolverRun.7
- rule-failure.CompleteEvolverRun.8
- rule-success.BlockCompletionOnConfirmedFragmentation
- rule-failure.BlockCompletionOnConfirmedFragmentation.1
- rule-failure.BlockCompletionOnConfirmedFragmentation.2
- invariant.CompleteRunHasNoConfirmedFragmentation
- invariant.CompleteRunFinishedEveryMandatoryStage

## Prototype decision and cadence

No prototype. The confidence split and completion consequence are ratified in the specification. If implementation
reveals ambiguity in how a finding becomes confirmed, stop and report it; do not invent a heuristic gate or widen
this slice.

## Handoff dependency rule

Do not author or dispatch the EV-11 implementation handoff until EV-5B and EV-9 have landed and passed independent
/inspect-orc. The handoff must cite EV-5B's real `evaluate-evolution-exit! ctx run-id` signature plus the real
terminal-state, intervention, run identity, Producer-input settlement, event and projection signatures. Do not
pre-write against planned APIs.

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
