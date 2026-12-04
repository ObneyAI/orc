# EV-6P — Ordinary delegates inherit the root LLM-call budget

**Type:** AFK prerequisite repair  
**Blocked by:** EV-4Q, landed and independently inspected.  
**Blocks:** EV-6.

## Parent and source of truth

Parent: [EV-6 — shared budget and native CQ re-tick](EV-6-shared-budget-and-native-cq-retick.md). Behavioral source:
[`specs/orc-service.allium`](../../../../specs/orc-service.allium), specifically `DelegateToWorkflow` and the
`SharedLlmCallBudget` guarantee. The ownership decision is recorded in ontology ADR 0003.

## What to build

Make an ordinary published `:delegate` child inherit the root Execution's LLM-call allowance and stable root-budget
identity. Provider calls anywhere in the ordinary delegate trace family consume the one root allowance; a child never
starts with a fresh or unlimited allowance. Exhaustion prevents the next provider invocation and durably cancels the
active child and root through the existing ORC cancellation contract.

This is generic ORC execution-limit propagation. It does not implement the Ontology reservation ledger, change the
budget counter's durability model, add a behavior-tree node, or touch Evolution code.

## Acceptance criteria

- [x] A published root → ordinary delegate → two-LLM child with root budget one invokes the provider exactly once.
- [x] The child execution projection retains the root allowance, root tick identity, and root sheet identity.
- [x] Exactly one linked child Execution and one provider-backed child completion are durable.
- [x] Budget exhaustion cancels both active child and root without a second provider call.
- [x] Nested and parallel ordinary delegates cannot multiply the root allowance; RLM propagation remains unchanged.
- [x] Public returned results and durable tick/execution projections agree.

## Inspection result

Accepted after independent `/inspect-orc`: **3 obligations, 3 covered, 0 uncovered**. Protected plus nested/parallel
contracts pass 3 tests/23 assertions; adversarial retry/join and no-budget probes pass 2/9; focused ORC regressions
pass 103/540; the headless ORC brick passes. Nested and parallel children retain the original root identity, retries
remain request-compatible without duplicated effects, and omitting a budget remains unlimited. Allium matches the
recorded warning-bearing baseline with zero errors/findings. Counter durability and external-provider proof remain
explicitly outside this prerequisite.

## Obligations covered

- `rule-success.DelegateToWorkflow`
- `rule-entity-creation.DelegateToWorkflow.1`
- `WorkflowRuntime` guarantee `SharedLlmCallBudget` (named guarantee; the current plan emits no separate stable ID)

`2 emitted stable obligations + 1 named guarantee, 3 covered by the propagated contract, 0 unmapped.`

## Handoff cadence

The orchestrator has propagated and witnessed the public RED. Implement from the generated contract through one
RED→GREEN cycle, then add only attacks learned from that seam one test at a time. EV-6 remains blocked until this repair
passes independent `/inspect-orc`; its handoff must be written afterward from the real landed options/signatures.

## Do NOT touch

- `specs/*.allium`, the generated contract, Ontology production/tests, EV-6 implementation, or behavior-memory/R-inject.
- The process-local versus durable implementation of ORC's generic LLM-call counter; that is not required to repair
  propagation and needs its own ratified behavior if changed.
- New loop/decorator nodes, RLM semantics, staging, commit, deployment, or unrelated dirty-tree files.

## Report back

- Exact RED/GREEN counts, provider-call count, child options, root/child tick projections, and trace family.
- `3 obligations, M covered, K uncovered`, with every gap explained.
- Existing/new mocks, stubs, TODOs, skips; divergence classifications; missteps and unverified claims.
- Exact files changed and protected hashes.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding: use public build/publish/execute surfaces and durable projection readback; do not
weaken the propagated contract; preserve events-first execution and delegate composition; run `/inspect-orc` before
opening EV-6.
