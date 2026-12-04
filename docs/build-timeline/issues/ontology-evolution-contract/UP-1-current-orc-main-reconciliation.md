# UP-1 — Current ORC main reconciliation

**Type:** AFK prerequisite integration  
**Blocked by:** P-3 complete; latest ORC/SIO audit and private merge rehearsal independently inspected  
**Blocks:** EV-4R, EV-4, EV-4Q, and the whole-spec EV-14 proof

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/orc-service.allium`](../../../../specs/orc-service.allium), plus the exact upstream range from merge base
`1e448b026ed85d04cd149000d99fcdcb17bde11a` through ORC main
`5cce483d6c262b5b19dede47421916f769fdf437`.

## What to build

Integrate the twelve audited ORC-main commits into the ontology branch without overwriting the paused EV-4R work.
Preserve both the ontology branch's SIO migration, recursive structured-output salvage, and published delegate repair,
and main's provider request controls, execution deadlines and shared budgets, portable MCP transports, canonical trace
chronology, and structured provider-failure evidence.

This is a vertical compatibility slice: the public provider boundary, workflow execution, durable trace projections,
tests, E2E ledger, and Allium coverage ledger must agree in one integrated baseline. The merge rehearsal under `/tmp`
is evidence, not the deliverable. The real working tree must be reconciled with `apply_patch`, preserving unrelated and
uncommitted user work. No merge commit, stash, broad checkout, or ours/theirs replacement is allowed.

## Acceptance criteria

- [x] Every upstream file is present at the audited behavior, with the six dirty overlaps resolved field-by-field.
- [x] Provider retries consume the shared call/time budgets and cannot begin after the execution deadline.
- [x] Timeout traces preserve durable starts, partial node history, chronological ordering, canonical timestamps, and
      structured provider-failure evidence through public query readback.
- [x] Published delegate fidelity, PF-2/PF-3 recursive salvage, and SIO-backed provider selection remain green.
- [x] Main's DET-E2E-130–147 remain unchanged; ontology DET-E2E-130–135 are remapped to 148–153 and every issue,
      handoff, coverage, test, and fixture reference is audited.
- [x] `specs/orc-service.allium` contains the ratified semantic union; `allium check` and `allium analyse` introduce no
      new unclassified diagnostics or process findings.
- [x] `COVERAGE.md` states the measured diagnostic baseline accurately, distinguishes `check` exit 1 from `analyse`
      exit 0, and does not call a checked obligation open.
- [x] Focused LLM, MCP, deadline, chronology, provider-evidence, published-delegate, and PF tests pass, followed by the
      complete headless `orc-service` brick and `poly check`.
- [x] The existing duplicate-completion repro is not counted as exactly-once evidence because its leaf effect cannot
      resolve under `run-tests`; EV-4R retains its protected public-effect and SQLite proofs.
- [x] No shared `.allium` file is written by a subagent, no generated test is weakened, and no files are staged or
      committed.

## Spec obligations covered

Exactly **twelve** ORC obligations are owned by this upstream integration seam:

- `value-equality.ProviderFailureEvidence`
- `entity-fields.ProviderFailureEvidence`
- `enum-comparable.StructuredFailureKind`
- `entity-fields.NodeExecution`
- `rule-success.NodeFails`
- `rule-success.WorkflowSucceeds`
- `rule-success.WorkflowFails`
- `rule-success.WorkflowPartiallySucceeds`
- `rule-success.WorkflowTimesOut`
- `rule-success.WorkflowBlocks`
- `rule-success.CancelWorkflowExecution`
- `rule-success.DelegateToWorkflow`

`entity-fields.WorkflowExecution` is exercised here for terminal timing but remains owned by EV-4R because the same
stable obligation also carries requested-execution identity. EV-4R must be re-propagated from the integrated spec.

## Handoff and inspection cadence

The clean-clone rehearsal and independent `/inspect` pass are complete. The implementation handoff must carry their
exact conflict matrix, the six dirty overlaps, protected hashes, the twelve obligations above, and a one-file-at-a-
time application/readback sequence. After the fresh subagent reports, the orchestrator independently reruns focused
and brick tests, reads the provider/deadline/trace projections, runs `/weed` in check mode, reruns Allium check and
analyse, and performs the obligation audit before reopening EV-4R.

## Do NOT touch

- The meaning of the protected EV-4R generated tests or the requested-execution contract.
- Behavior-tree composition, native root re-ticks, delegate identity, or graph retrieval.
- Dependency versions beyond the exact audited ORC-main range.
- Unrelated dirty or untracked files, Git staging, commits, pushes, deployments, or cleanup.

## Report back

- Exact upstream SHAs and changed-file list; exact resolutions for all dirty overlaps.
- RED/GREEN commands, totals, public projection readback, and diagnostic counts/exit codes.
- `12 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Every divergence classified as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Every harness limitation, generated fixture, mock, skip, misstep, and anything not verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
