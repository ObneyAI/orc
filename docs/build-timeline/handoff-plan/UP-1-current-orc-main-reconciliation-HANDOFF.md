# UP-1 — current ORC main reconciliation handoff

Fresh-context implementation brief. This handoff is valid only against the exact working tree and hashes below.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `docs/build-timeline/issues/ontology-evolution-contract/UP-1-current-orc-main-reconciliation.md`
5. `/tmp/orc-latest-orc-sio-audit-handoff.md`
6. `/tmp/orc-up1-main-reconciliation-handoff.md`
7. `/tmp/orc-up1-merge-tree.txt`
8. The inspected rehearsal at `/tmp/orc-up1-rehearsal.NDWgzU/repo`
9. `docs/build-timeline/issues/ontology-evolution-contract/EV-4R-durable-requested-execution-start-or-join.md`
10. `docs/build-timeline/handoff-plan/EV-4R-durable-requested-execution-start-or-join-HANDOFF.md`

## Exact state

- Shared committed HEAD: `c00bda7e4aa509602b47419a7d9b4f579568a89f`
- ORC main to integrate: `5cce483d6c262b5b19dede47421916f769fdf437`
- Merge base: `1e448b026ed85d04cd149000d99fcdcb17bde11a`
- Rehearsal: no-hardlink clone, merge staged/uncommitted, 43 files, 2,219 insertions, 328 deletions.
- Rehearsal independent brick: exit 0, 5m29s; independent `poly check` exit 0 with only warnings 205/207.
- Shared specs are already tended. Current hashes:
  - `specs/orc-service.allium`: `52a39f0cf96cda771ac16a06323372ca70ca15e0a6d97187f2e885e4f62245ef`
  - `specs/ontology.allium`: `3306aefb9a456eedbfa2dad41cd558319b2b0d8f45af406fc2539512e8b10b86`
  - `specs/llm.allium`: `df84955941c47740dd4c1e8cb039473a5a54f12176dc49b5aee5a6e90b7e013b`
  - `specs/mcp-client.allium`: `96f72cb4d65afc93d8e0347615046d1a90cc4120f0054b81a261a4c24b1b3206`
- Protected EV-4R generated test hash:
  `77bfa7a953c8e77268f036e3674cc1ef59e8195a49dee0d22259e6692ea03d5f`
- Live shared Allium baseline after tending: 12 specs, 171 diagnostics = 140 info + 31 warnings, zero errors,
  zero findings. `allium check` exits 1; `allium analyse` exits 0.

## Exact change

Port the rehearsal's staged upstream integration to the shared working tree, excluding all `.allium` files and
`specs/COVERAGE.md`. Use only `apply_patch`; never copy whole shared files from the rehearsal. Resolve each hunk
against current shared content so the paused EV-4R implementation survives.

The only dirty target overlaps in the upstream slice are:

- `core/commands.clj`
- `core/runtime.clj`
- `core/streaming.clj`
- `interface/schemas.clj`
- `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`
- `specs/COVERAGE.md` — orchestrator-owned; do not edit it

All other rehearsed upstream files were clean relative to the shared tree at handoff time. Still inspect before each
patch; if that changes, stop and report rather than overwriting.

Preserve these EV-4R rules while adapting to main:

- fingerprint stable caller intent, excluding derived `:execution-deadline-ms`, clocks, functions, and process-local
  handles;
- durable result reconstruction must match the public terminal result, including aggregate/by-node usage, timeout
  history, structured failure kind/evidence, hydrated writes, version, sources, and trace identity;
- use canonical timestamp comparison/tie-breaking from main rather than a duplicate raw timestamp sort;
- local multi-waiter delivery is an optimization; durable recovery is correctness;
- CAS protects only initial requested root creation; root re-ticks, child ticks, and delegate ticks are unchanged;
- preserve tenant and exact workflow/version/input/behavior-option compatibility.

## TDD integration cycles

Work one vertical mechanism at a time. For each, apply its upstream public test first and run it RED against the
current shared implementation; then apply the minimum production/docs change and run GREEN. If a test is already
green, investigate whether the behavior is already covered, the test is vacuous, or the harness is wrong.

1. Provider controls and sanitized failure evidence: LLM test → LLM boundary → public ORC value/trace readback.
2. Shared provider/node retries and authoritative deadline: executor/runtime tests → budget helper/executor/runtime.
3. Portable MCP transports: registry/transport tests → MCP client/interface/builders → deterministic MCP workflow.
4. Canonical trace chronology and timeout evidence: deterministic + SQLite tests → trace-time/read-model/query/runtime.
5. Dirty runtime overlap: integrate main deadline/cancellation behavior with EV-4R CAS, multi-waiter, polling, and
   durable result reconstruction; run the protected generated EV-4R tests without editing them.
6. Checklist: retain main DET-E2E-130–147; remap the complete live ontology block and every reference:
   130→148, 131→149, 132→150, 133→151, 134→152, 135→153.
7. Broad verification: focused suites, `brick:llm`, `brick:mcp-sheet-builder`, headless `brick:orc-service`, and
   `poly check`.

The old `duplicate-completion-repro-test` is not success/effect evidence: under `run-tests` its named test function
cannot resolve in the executor future and it reports zero leaf effects while passing one no-overcompletion assertion.
Do not cite it for EV-4R.

## Obligations

UP-1 owns exactly twelve ORC obligations:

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

`entity-fields.WorkflowExecution` remains EV-4R-owned and must be re-propagated after UP-1 inspection.

## Do NOT touch

- `specs/*.allium` or `specs/COVERAGE.md`.
- The protected generated EV-4R test, except to run it.
- Ontology production/tests or the EV-4 concurrency regression.
- Behavior-tree structure, native root re-ticks, graph BFS/retrieval, or a new loop primitive.
- Dependencies beyond the exact ORC-main range; do not evaluate or bump SIO current main here.
- Unrelated dirty/untracked files, staging, commits, pushes, deploys, cleanup, merge, stash, checkout, or worktree-wide
  formatting.

## Live QA the orchestrator will run

- Independent focused/brick/poly reruns and code review.
- Public trace/detail readback for timeout chronology and structured provider evidence.
- Protected EV-4R tests and SQLite multi-context proof after re-propagation/adaptation.
- `/weed` check-only, Allium check/analyse against the live baseline, and the twelve-obligation audit.

## Report back

- Exact files and hunks changed; exact upstream commit/mechanism for each.
- Every RED/GREEN command and total, including tests that were already green and why.
- Protected hashes before/after.
- `12 obligations, M covered, K uncovered`, with reasons.
- Projection/result evidence; every mock, stub, TODO, skip, and harness limitation.
- Divergences classified as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Missteps and anything not verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

