# EV-6P handoff — Ordinary delegates inherit the root LLM-call budget

## Status and witnessed RED

The orchestrator tended `DelegateToWorkflow` and `SharedLlmCallBudget`, then propagated one public contract. The exact
focused run is genuinely RED:

```text
1 test, 10 assertions, 6 failures, 0 errors
```

Publication and exactly-one-child assertions pass. The child projected options are `{}` rather than the root allowance
and identity; two provider calls and two durable LLM completions occur under a root allowance of one; root and child
complete instead of cancelling. This rules out workflow construction and isolates ordinary delegate option propagation.

Protected test SHA-256:
`744ae5811d465eb9783885a03834ded149794d662c7b754a9ed0434504f1720e`.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `docs/build-timeline/issues/ontology-evolution-contract/EV-6P-ordinary-delegate-shared-budget.md`
5. `specs/orc-service.allium`, `DelegateToWorkflow` and `SharedLlmCallBudget`
6. `components/orc-service/test/ai/obney/orc/orc_service/ordinary_delegate_shared_llm_budget_contract_test.clj`
7. `components/orc-service/src/ai/obney/orc/orc_service/core/todo_processors.clj`, especially
   `execute-delegate-node` and the root LLM-call reservation seam
8. `components/orc-service/src/ai/obney/orc/orc_service/core/runtime.clj`, public/internal execution options and
   requested-execution compatibility
9. `components/orc-service/src/ai/obney/orc/orc_service/core/rlm_tree_executor.clj`, only as the existing correct
   root-budget propagation comparison
10. Published delegate, nested delegate, parallel delegate, requested-execution, runtime budget, RLM budget, and
    cancellation regressions.

## Verbatim specification excerpt

```allium
rule DelegateToWorkflow {
    when: ExecuteDelegateNode(node_execution, target_workflow, mapped_inputs, options)
    requires: node_execution.status = running
    requires: node_execution.node.kind = delegate
    requires: inputs_valid_for(target_workflow, mapped_inputs)

    ensures: WorkflowExecution.created(
        workflow: target_workflow,
        execution_identifier: new_execution_identifier(),
        status: running,
        started_at: now,
        completed_at: null,
        duration: null,
        version_number: selected_version(target_workflow, options),
        parent: node_execution.execution,
        correlation_identifier: node_execution.execution.correlation_identifier,
        options: inherit_root_execution_limits(node_execution.execution.options, options),
        error: null
    )
}

@guarantee SharedLlmCallBudget
    -- An execution's LLM-call budget counts every provider invocation in
    -- its trace family, including ordinary delegated workflows, nested
    -- delegates, recursive researcher iterations, inline researcher
    -- primitives and descendant generated-tree leaves. A child inherits
    -- the root budget identity rather than creating a fresh allowance.
    -- Once exhausted, no branch can make a further provider call.
```

## Exact change

Preserve the two internal root-budget identity options through `runtime/execute`. In `execute-delegate-node`, read the
parent's projected tick options and derive an inherited root identity: retain an existing root identity for nested
delegates, otherwise establish the current parent tick/sheet as root. Forward that identity and the root
`:llm-call-budget` to the child. Reuse the existing cancellation and provider-boundary reservation behavior.

Do not create a second budget counter or infer identity from post-hoc traces. Do not copy Ontology reservation logic
into ORC.

## TDD cycles

1. Re-run only `published-ordinary-delegate-inherits-and-exhausts-one-root-llm-budget`; personally witness the exact
   behavioral RED. The raw runner may exit zero despite failures, so use explicit `clojure.test` counters and a bounded
   JVM.
2. Minimum GREEN: propagate root allowance and identity through one ordinary delegate. Read the child execution
   context back; prove one provider call/completion and cancelled root/child.
3. Add one public nested ordinary-delegate tracer RED→GREEN: the grandchild retains the original root identity and
   cannot obtain a new allowance.
4. Add one public parallel ordinary-delegate tracer RED→GREEN only if existing tests do not already exercise the
   shared atomic allowance across siblings. Prove the aggregate provider count never exceeds root allowance and no
   duplicate terminal events land.
5. Re-run RLM budget, requested-execution compatibility, ordinary delegate, runtime/cancellation, and the headless
   orc-service brick. Refactor only while green.

One test at a time. Do not prewrite cycles 3–4 together; first inspect what cycle 2 exposes and reuse adequate existing
coverage rather than duplicating it.

## Required verification

- Protected generated contract green with all 10 assertions.
- Child/grandchild execution contexts retain exact root allowance/root tick/root sheet.
- Provider-call count and durable LLM-completion count are bounded across the trace family.
- Root/child terminal results and projections agree; cancellation has one terminal fact per execution.
- Existing RLM propagation remains green.
- Requested-execution retry compatibility does not treat derived inherited identities as conflicting caller intent.
- `clojure -J-Djava.awt.headless=true -M:poly test brick:orc-service` terminal result.
- `clojure -M:poly check`, `git diff --check`, staged list, protected hashes, and JVM hygiene.

The orchestrator will independently run `/inspect-orc`, add adversarial nested/parallel/retry attacks as needed, rerun
Allium check/analyse, and audit `2 emitted stable obligations + 1 named guarantee` before EV-6 opens.

## Do NOT touch

- `specs/*.allium` or the protected generated test.
- Ontology source/tests/docs, EV-6 production, reservation ledgers, behavior-memory/R-inject, or harvesting work.
- Generic counter durability/process-restart semantics, RLM tree semantics, new behavior-tree node kinds, or public
  caller options for internal root identity.
- Existing tests merely to make them pass; staging, commit, push, deployment, or unrelated dirty-tree files.

## Report back

- Exact RED/GREEN sequence and commands; provider calls; root/child/grandchild options and tick projections.
- `3 obligations, M covered, K uncovered` with reasons.
- Files changed, hashes, divergence classification, mocks/stubs/TODOs/skips, missteps, and unverified claims.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding: preserve events-first execution, use public build/publish/execute boundaries and
durable projections, prove tests actually ran, do not weaken generated tests, and do not claim external-provider proof.
