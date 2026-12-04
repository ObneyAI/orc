# EV-4R repair handoff — explicit missing version must fail closed

## Read first

1. `AGENTS.md` and `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`.
3. `docs/build-timeline/issues/ontology-evolution-contract/EV-4R-durable-requested-execution-start-or-join.md`.
4. `components/orc-service/test/ai/obney/orc/orc_service/requested_execution_contract_test.clj`, especially
   `requested-nonexistent-version-fails-before-root-or-effect`.
5. `components/orc-service/src/ai/obney/orc/orc_service/core/runtime.clj`, especially
   `build-execution-snapshot` and `requested-execution-request`.
6. `components/orc-service/src/ai/obney/orc/orc_service/core/commands.clj` at `:sheet/tick-tree`.
7. Existing lifecycle/version tests for unknown versions, draft selection, and published execution.

## Exact divergence and change

Independent EV-4R inspection proved that `orc/execute :use-version 999` against a sheet with only v1 silently loads
and executes the draft. `build-execution-snapshot` computes a missing `version-snapshot`, then falls through to the
draft branch. This starts a root and runs its externally visible leaf.

Make an explicitly requested missing version return a not-found/incorrect anomaly before root creation, seed writes,
or effects. Preserve intentional draft behavior when no version is requested or `:force-draft true`, published-mode
default selection, valid exact-version execution, requested-execution CAS/join, native root re-tick, and delegates.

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
}
```

## Witnessed RED

```bash
clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.orc-service.requested-execution-contract-test) (let [r (clojure.test/run-tests 'ai.obney.orc.orc-service.requested-execution-contract-test)] (shutdown-agents) (System/exit (if (zero? (+ (:fail r) (:error r))) 0 1)))"
```

Result: 5 tests, 25 assertions, **3 failures**, 0 errors. The missing-version case returned success, ran the effect once,
and persisted one root start. The preceding four adversarial cases remained green.

## TDD cycles

1. Run only `requested-nonexistent-version-fails-before-root-or-effect`; make it green through the public boundary.
2. Add or extend one focused runtime/version regression proving the snapshot builder distinguishes explicit missing
   version from intentional draft. Witness RED first only if the propagated public test does not fully guard the seam.
3. Rerun the full requested-execution contract namespace.
4. Rerun exact-version, published default, force-draft, root re-tick, and published delegate focused suites.
5. Run the complete headless ORC brick, `poly check`, and diff hygiene.

## Do NOT touch

- `specs/*.allium` or any generated/propagated test assertion.
- Ontology files/tests, Grain APIs/stores, requested-execution fingerprint/result logic, BT semantics, delegates,
  root re-ticks, or published leaf-options work.
- Unrelated dirty files, staging, commits, pushes, deploys, or cleanup.

## Orchestrator inspection

The orchestrator will independently rerun the RED/GREEN test, attack valid exact versions and deliberate drafts, read
zero root/effect facts for rejection, rerun EV-4R/SQLite/parity/delegate/re-tick suites, check-only weed, Allium
check/analyse, eight-obligation audit, protected hashes, full brick, diff hygiene, and orphan-JVM check.

## Report back

- Exact RED/GREEN commands/totals and zero-root/zero-effect readback.
- `1 obligation, M covered, K uncovered` for `rule-failure.StartWorkflowExecution.2`.
- Every mock/stub/TODO/skip, divergence classification, misstep, and unverified claim.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
