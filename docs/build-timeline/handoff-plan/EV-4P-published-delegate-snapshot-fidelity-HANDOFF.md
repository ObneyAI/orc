# EV-4P handoff — Published delegate snapshot fidelity

## Status

EV-4 was paused while the orchestrator independently reproduced the prerequisite failure through the public ORC
build, publish, version-read, and execute surfaces:

```text
Ran 1 tests containing 5 assertions.
3 failures, 0 errors.
```

The initial propagation translated Allium's conceptual `definition` field to an ORC `:definition` key, but the
stable public version key is `:snapshot`. After correcting that harness defect, the precise RED was 1 test,
5 assertions, 2 failures, and 0 errors: the serialized delegate fields were present after the serializer repair,
but published parsing still produced an invalid delegate. Draft delegation was already green and was not an
acceptable workaround.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `docs/build-timeline/issues/ontology-evolution-contract/EV-4P-published-delegate-snapshot-fidelity.md`
5. `components/orc-service/test/ai/obney/orc/orc_service/published_delegate_snapshot_test.clj`
6. `components/orc-service/src/ai/obney/orc/orc_service/core/commands.clj`, especially `build-node-tree`
7. `components/orc-service/src/ai/obney/orc/orc_service/core/runtime.clj`, especially `parse-snapshot-nodes`
8. Existing delegate-composition, deterministic control-flow, and deterministic lifecycle/version tests.

## Verbatim specification excerpt

```allium
entity WorkflowVersion {
    workflow: Workflow
    number: Integer
    description: String?
    published_at: Timestamp
    definition: Any
}

rule PublishWorkflow {
    when: PublishWorkflow(consumer, workflow, description)
    let next_number = (workflow.published_version_number ?? 0) + 1

    ensures: WorkflowVersion.created(
        workflow: workflow,
        number: next_number,
        description: description,
        published_at: now,
        definition: snapshot(workflow)
    )
    ensures: workflow.published_version_number = next_number
    ensures: workflow.draft_dirty = false
}

rule StartWorkflowExecution {
    when: RunWorkflow(consumer, workflow, inputs, options)
    requires: inputs_valid_for(workflow, inputs)
    requires: options.version_number = null or exists WorkflowVersion{workflow: workflow, number: options.version_number}

    ensures:
        let execution = WorkflowExecution.created(
            workflow: workflow,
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

rule DelegateToWorkflow {
    when: ExecuteDelegateNode(node_execution, target_workflow, mapped_inputs, options)
    requires: node_execution.status = running
    requires: node_execution.node.kind = delegate
    requires: inputs_valid_for(target_workflow, mapped_inputs)

    ensures: WorkflowExecution.created(
        workflow: target_workflow,
        status: running,
        started_at: now,
        version_number: selected_version(target_workflow, options),
        parent: node_execution.execution,
        correlation_identifier: node_execution.execution.correlation_identifier,
        options: options,
        error: null
    )
}
```

## Exact change and TDD cycles

1. Run only `published-delegate-preserves-configuration-and-executes`; confirm the corrected 1/5/2/0 parser RED.
2. Make the immutable snapshot preserve the five asserted delegate fields. Stop at GREEN for the definition
   assertion before relying on execution.
3. Make published-version parsing restore those fields into the executable node record. Stop when exact-version
   execution returns the child's mapped output and a trace ID.
4. Run existing delegate composition, version lifecycle/published execution, and the full orc-service brick. Fix
   only regressions caused by the repair.

Use the existing representation and public interfaces. This is round-trip fidelity, not a second delegate model.

## Required verification

- Generated namespace: 1 test / 6 assertions green, including exact `:executed-version` readback.
- Relevant existing delegate and version namespaces green.
- `clojure -M:poly test brick:orc-service` completes.
- `clojure -M:poly check` and `git diff --check` clean relative to baseline.
- Immutable generated test and all `.allium` hashes unchanged.
- No ontology production edits, bare events, new runtime semantics, draft fallback, or orphan repo JVM.

The orchestrator added the exact-version assertion during independent inspection, after the implementation agent
returned. That late test strengthening was a TDD-ordering misstep, but it closes the false-green route where an API
could accept `:use-version` while executing a draft.

## Do NOT touch

- `specs/*.allium` or the generated `published_delegate_snapshot_test.clj`.
- Ontology production/tests, EV-4, its handoff, issue, checklist, or coverage ledger.
- Runtime delegate/re-tick semantics beyond restoring existing snapshot fields.
- Git staging, commit, push, deployment, or unrelated dirty-tree files.

## Report back

- Exact cycle commands/results and serialized definition/readback.
- `4 obligations, M covered, K uncovered` with reasons.
- Divergences as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Missteps, skipped proof, and all changed files.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
