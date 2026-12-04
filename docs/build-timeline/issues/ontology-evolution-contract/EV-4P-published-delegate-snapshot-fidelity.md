# EV-4P — Published delegate snapshot fidelity

**Type:** AFK prerequisite repair
**Blocked by:** P-1
**Blocks:** EV-4
**Status:** independently inspected and complete

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/orc-service.allium`](../../../../specs/orc-service.allium), specifically `WorkflowVersion`,
`PublishWorkflow`, `StartWorkflowExecution`, and `DelegateToWorkflow`.

## Root cause

P-1 proved native re-tick and delegation using a draft parent, but EV-4's required published-parent execution
failed. ORC's version serializer omits the delegate target, read/write mapping, timeout, and inheritance choice;
the published-version parser therefore reconstructs an invalid delegate. Draft execution bypasses both paths and
masked the defect. This is implementation drift from the existing immutable-snapshot contract, not a new loop or
node semantic.

## Acceptance criteria

- [x] Publishing a workflow containing a delegate preserves `:target-sheet-id`, `:reads`, `:writes`,
      `:timeout-ms`, and explicit `:inherit-ontology? false` in the immutable version definition.
- [x] Executing that exact version delegates successfully and returns the child's mapped output.
- [x] The published execution returns its durable trace identity and uses the requested version.
- [x] Existing draft delegate, version lifecycle, and published-version execution tests remain green.
- [x] No draft fallback, ontology special case, runtime mutation, or new behavior-tree primitive is introduced.

## Inspection result

The orchestrator reran the generated contract twice after strengthening it to assert
`:executed-version = 1`; both runs passed with 1 test and 6 assertions. The focused delegate,
control-flow, lifecycle, and version suites passed with 58 tests and 422 assertions. The complete
`orc-service` brick passed with the macOS test JVM in headless mode, and Polylith check reported only
the established warnings 205/207. Allium check/analyse remained at the recorded 166-diagnostic
baseline with zero errors and zero process findings, and no repository JVM remained after the run.

The first propagated test incorrectly read Allium's conceptual `definition` field as an ORC public
`:definition` key. ORC's stable public vocabulary is `:snapshot`; correcting that translation exposed
the precise parser failure. The orchestrator also added the exact-version assertion only during
inspection, after implementation, because passing `:use-version` alone could have false-greened via a
draft fallback. Both are reported harness/TDD missteps rather than hidden.

This repair deliberately covers delegate round-trip fidelity only. Inspection found a separate,
broader published-node configuration divergence, including missing `:repl-researcher` fields. That
code bug is tracked in EV-4Q and does not invalidate this delegate tracer.

## Spec obligations covered

Exactly four stable obligations from `allium plan specs/orc-service.allium`:

- `entity-fields.WorkflowVersion`
- `rule-success.PublishWorkflow`
- `rule-success.StartWorkflowExecution`
- `rule-success.DelegateToWorkflow`

## Handoff and TDD gate

The orchestrator propagates only these obligations, confirms RED, and hands the immutable generated regression to
a fresh repair agent. Work one tracer test at a time: published definition fidelity first, then exact-version
execution, then focused regressions. EV-4 remains paused until independent `/inspect-orc` accepts this repair.

## Do NOT touch

- `specs/*.allium`; the existing spec is already authoritative.
- Generated contract tests.
- Ontology production code or EV-4 behavior.
- Delegate runtime semantics, node types, re-tick behavior, or draft execution.
- Unrelated snapshot fields except a directly evidenced companion omission that receives its own RED assertion.
- Git staging, commits, pushes, deploys, or publication.

## Report back

- Exact RED/GREEN commands and totals.
- The serialized delegate definition and published execution readback.
- `4 obligations, M covered, K uncovered`, with reasons for uncovered obligations.
- Every divergence classified as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Missteps and anything not verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
