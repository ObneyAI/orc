# EV-7A — Durable Container selection and attributed attempt

**Type:** AFK  
**Blocked by:** EV-4, EV-5A  
**Status:** implemented and independently inspected; 33 obligations covered, 0 uncovered.

## Parent

[EV-7 — Attributed extraction attempts and failures](EV-7-attributed-extraction-attempts-and-failures.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium), especially `EvolutionExecutionEvidence`,
`ContainerExtractionAttempt`, `BeginAttributedExtraction`, `SelectContainersByRole`,
`StartSelectedContainerExtraction`, `ReconcileContainerExtractionAttempt`,
`ReconcileTerminalExtractionWave`, and the Container-attribution invariants.

## What to build

Through a deterministic published Evolution fixture invoked by the canonical public `run-evolution!` boundary,
record the exact accepted Container-key set before work starts, execute one real descendant child trace for each
selected Container, and reconcile one successful terminal child into a durable, tenant- and Ontology-scoped
`ContainerExtractionAttempt`. Outcome, draft count, timestamps, and trace identity are derived from durable ORC
evidence rather than supplied by the caller or model.

## Acceptance criteria

- [x] The accepted run persists a positive immutable `max_container_extraction_attempts` value, defaulting to two.
- [x] The Source pass records one accepted, unique set of exact Container `:name` keys before any child work starts.
- [x] Missing or duplicate keys fail before child execution and create no attempt.
- [x] A real terminal child appears under the linked root trace and produces exactly one attributed attempt.
- [x] Retrying reconciliation for the same run/pass/key/child trace creates no duplicate attempt.
- [x] Public queries expose the selected keys and attempt, and ORC readback exposes the exact child tick, blackboard,
      timestamps, terminal outcome, and schema-valid authored draft count.
- [x] The target Ontology is derived from Source pass → Evolution run; no fact touches behavior-memory, R-inject,
      harvesting, minting, or self-learning Ontology state.

## Blocked by

- EV-4 — inspected canonical Evolution run/root-trace boundary.
- EV-5A — inspected linked terminal and immutable first-terminal foundation.

## Spec obligations covered

Exactly **33** stable obligations from `allium plan specs/ontology.allium`:

- `surface-actor.EvolutionExecutionEvidence`
- `surface-provides.EvolutionExecutionEvidence`
- `surface-exposure.EvolutionExecutionEvidence`
- `config-default.max_container_extraction_attempts`
- `enum-comparable.AttemptOutcome`
- `entity-fields.ContainerExtractionAttempt`
- `entity-optional.ContainerExtractionAttempt.failure_reason`
- `rule-success.BeginAttributedExtraction`
- `rule-failure.BeginAttributedExtraction.1`
- `rule-failure.BeginAttributedExtraction.2`
- `rule-success.ReconcileContainerExtractionAttempt`
- `rule-failure.ReconcileContainerExtractionAttempt.1`
- `rule-failure.ReconcileContainerExtractionAttempt.2`
- `rule-failure.ReconcileContainerExtractionAttempt.3`
- `rule-failure.ReconcileContainerExtractionAttempt.4`
- `rule-failure.ReconcileContainerExtractionAttempt.5`
- `rule-failure.ReconcileContainerExtractionAttempt.6`
- `rule-failure.ReconcileContainerExtractionAttempt.7`
- `rule-success.ReconcileTerminalExtractionWave`
- `rule-failure.ReconcileTerminalExtractionWave.1`
- `rule-failure.ReconcileTerminalExtractionWave.2`
- `rule-failure.ReconcileTerminalExtractionWave.3`
- `rule-success.SelectContainersByRole`
- `rule-failure.SelectContainersByRole.1`
- `rule-failure.SelectContainersByRole.2`
- `rule-failure.SelectContainersByRole.3`
- `rule-success.StartSelectedContainerExtraction`
- `rule-failure.StartSelectedContainerExtraction.1`
- `rule-failure.StartSelectedContainerExtraction.2`
- `invariant.EverySelectedContainerHasABoundedAttributedAttempt`
- `invariant.AcceptedContainerKeysAreUnique`
- `invariant.ContainerSelectionPrecedesAttemptWork`
- `invariant.ContainerAttemptEvidenceIsConsistent`

## Handoff dependency

The orchestrator must first run `/propagate` for only these obligations, personally confirm the first public-boundary
test is genuinely RED, and then author the implementation brief from the generated contract and current landed API.
EV-7B's handoff must not be written until EV-7A is implemented and independently accepted by `/inspect-orc`.

## Do NOT touch

- Do not edit `specs/*.allium`, generated tests, the EV-7 parent issue, or later EV-7B/EV-7C contracts.
- Do not mandate a private fan-out topology or replace the existing ORC delegate/child-trace seam.
- Do not accept caller-authored outcome, timestamps, draft count, run ownership, or target Ontology identity.
- Do not change Source refusal, stage policy, review, CQ, retrieval, identity, RDF, behavior-memory, R-inject,
  harvesting, minting, or self-learning behavior in this slice.
- Do not commit, stage, or deploy.

## Report back

- Report exact RED and GREEN commands/counters, public commands, emitted events, projections, and child trace IDs.
- Include `33 obligations, M covered, K uncovered` with a reason for each uncovered obligation.
- Report every mock, stub, TODO, skeleton, skip, infrastructure gap, and misstep.
- Classify divergences as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.

## Disciplines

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

Project binding: use `/inspect-orc`; verify projections and returned values; generated tests are immutable contract;
no commit, stage, or deploy unless explicitly requested.
