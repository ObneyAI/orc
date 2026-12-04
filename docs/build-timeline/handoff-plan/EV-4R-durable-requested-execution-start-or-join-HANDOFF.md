# EV-4R inspection handoff — durable requested-execution start-or-join

This brief supersedes the pre-UP-1 implementation handoff. UP-1 and the EV-4R TDD cycles have produced the real API;
the remaining work is independent adversarial inspection, not another implementation pass. The post-UP-1 propagated
tests were already green and were checked for non-vacuity, so no missing behavior currently justifies a TDD subagent.

## Read first

1. `AGENTS.md` and `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`, especially events-first execution, projection readback, and deterministic structure.
3. `docs/build-timeline/issues/ontology-evolution-contract/EV-4R-durable-requested-execution-start-or-join.md`.
4. `specs/orc-service.allium`: `ExecutionOptions`, `WorkflowExecution`, `StartWorkflowExecution`,
   `RequestedExecutionIdentifiersAreUnique`, and `ExecutionRecovery.DurableResultRecovery`.
5. `components/orc-service/test/ai/obney/orc/orc_service/requested_execution_start_or_join_test.clj`.
6. `components/orc-service/test/ai/obney/orc/orc_service/requested_execution_contract_test.clj`.
7. `components/orc-service/test/ai/obney/orc/orc_service/requested_execution_start_or_join_sqlite_test.clj`.
8. `core/runtime.clj`, `core/streaming.clj`, `core/commands.clj`, `core/execution_result.clj`, and
   `core/value_storage.clj` at the requested-execution seams.
9. Grain v3 tenant-scoped CAS and the in-memory/SQLite implementations used by the tests.

## Real produced API and mechanism

- Public caller identity remains `:tick-id` on `orc/execute` and `orc/execute-stream`.
- `runtime/requested-execution-request` resolves the exact selected snapshot before dispatch.
- `runtime/execution-request` records sheet identity, selected version/snapshot, canonical input hash, input sources,
  behavior-affecting options, lineage, correlation, and tool context. The derived absolute deadline and process-local
  Langfuse client are intentionally excluded.
- `:sheet/tick-tree` returns a tenant-scoped Grain v3 CAS for the complete initial root/seed batch.
- A CAS conflict joins only when `execution-result/compatible-request?` matches the durable accepted request.
- `execution-result/durable-result` is the one event-backed result assembler for live and recovered completion,
  including usage, structured failure evidence, cancellation, timeout, canonical trace order, and provenance policy.
- Process-local completion promises accelerate delivery but are not correctness.

## Verbatim specification excerpt

```allium
rule StartWorkflowExecution {
    when: RunWorkflow(consumer, workflow, inputs, options)
    requires: inputs_valid_for(workflow, inputs)
    requires: options.version_number = null or exists WorkflowVersion{workflow: workflow, number: options.version_number}
    requires: options.requested_execution_identifier = null or
        requested_execution_identity_is_unused_or_compatible(
            options.requested_execution_identifier,
            workflow,
            inputs,
            options
        )

    ensures:
        if options.requested_execution_identifier != null and
           exists WorkflowExecution{execution_identifier: options.requested_execution_identifier}:
            DurableExecutionResultRequested(
                execution: execution_with_identifier(options.requested_execution_identifier)
            )
        else:
            let execution = WorkflowExecution.created(
                workflow: workflow,
                execution_identifier: options.requested_execution_identifier ?? new_execution_identifier(),
                status: running,
                started_at: now,
                version_number: selected_version(workflow, options),
                parent: null,
                correlation_identifier: options.correlation_identifier ?? new_correlation_identifier(),
                options: options,
                error: null
            )
            for input in input_entries(inputs):
                ExecutionValue.created(
                    execution: execution,
                    node_execution: null,
                    key: input.key,
                    value: input.value,
                    written_at: now,
                    iteration_index: null
                )
            ExecuteRoot(execution: execution)
}

invariant RequestedExecutionIdentifiersAreUnique {
    for a in WorkflowExecutions:
        for b in WorkflowExecutions:
            a != b implies a.execution_identifier != b.execution_identifier
}

    @guarantee RequestedExecutionStartOrJoin
        -- A caller-supplied execution identity atomically creates at most one
        -- compatible root execution. Simultaneous identical requests join that
        -- execution and every caller obtains the same result from durable state,
        -- including after restart or on another replica. Reusing the identity
        -- for a different workflow, version, inputs or execution options fails
        -- loudly. Process-local promises may reduce latency but are never the
        -- source of correctness.
```

Read the protected spec directly for the complete recovery contract.

## Propagation result

The original protected three-test namespace was RED before implementation and is now green. Post-UP-1 propagation
added four public adversarial tests, one at a time, for different workflow, exact version, behavior-affecting options,
and tenant boundary. Each was already green. They are non-vacuous: every case asserts the accepted successful result,
loud rejection, exact durable recovery, one accepted effect, and one root start; the tenant test also proves zero root
starts in the attacking tenant.

Protected hashes before inspection:

- `specs/orc-service.allium`: `52a39f0cf96cda771ac16a06323372ca70ca15e0a6d97187f2e885e4f62245ef`
- original generated test: `77bfa7a953c8e77268f036e3674cc1ef59e8195a49dee0d22259e6692ea03d5f`
- post-UP-1 propagated test: `ae00ed60fefed1230e515a31d0200ecbf249f57f560e5bf8c1783c93addb160a`

## Independent inspection attacks

Run `/inspect-orc`; do not merely repeat the implementation report.

1. Rerun all three requested-execution namespaces with truthful failure exit behavior.
2. Read direct event/projection counts for one root and one visible effect under simultaneous in-memory callers.
3. Re-run SQLite multi-context concurrency and completed durable recovery without the original local waiter.
4. Attack incompatible workflow, exact version, canonical inputs, behavior-affecting options, and tenant boundary.
5. Read the canonical request representation and try map/set order, nested keyword/string distinction, record/map, and
   map-entry/vector collisions.
6. Verify live and recovered success, structured failure, usage, cancellation, timeout, trace order, and
   `:return-references?` have the same public shape.
7. Re-run root re-tick and published delegate suites; confirm the CAS applies only to initial requested execution.
8. Run `brick:orc-service`, `poly check`, `/weed` check mode, Allium check/analyse, obligation audit, protected hashes,
   diff hygiene, and orphan-JVM check.
9. Do not accept `duplicate-completion-repro-test` as effect proof while it reports zero leaf effects and only failure
   completions; classify that separately.

## Eight obligations

- `value-equality.ExecutionOptions`
- `entity-fields.ExecutionOptions`
- `entity-fields.WorkflowExecution`
- `rule-success.StartWorkflowExecution`
- `rule-failure.StartWorkflowExecution.1`
- `rule-failure.StartWorkflowExecution.2`
- `rule-failure.StartWorkflowExecution.3`
- `invariant.RequestedExecutionIdentifiersAreUnique`

Report `8 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.

## Do NOT touch

- `specs/*.allium`.
- The three requested-execution contract namespaces or their assertions.
- Ontology production/tests, including the EV-4 concurrency regression.
- Behavior-tree node semantics, root re-tick semantics, delegate/child identity, or a new loop primitive.
- Published leaf `:options` snapshot work tracked separately by EV-4Q/SIO-1.
- Grain public APIs/stores, unrelated dirty-tree files, staging, commits, pushes, deploys, or cleanup.

## Report back

- Exact commands/totals and direct event/projection readback.
- Every mock, stub, TODO, skeleton, skip, process-local optimization, or infrastructure gap.
- Divergences classified as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Protected hashes, files inspected, missteps, and anything not verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
