# EV-7A handoff — Durable Container selection and attributed attempt

## Why this slice exists

Existing Extract code already launches real bounded per-Container child ticks and preserves mixed results, but those
executions never become durable, goal-scoped Evolution facts. Every Source pass starts with
`:selected-containers []` and `:extraction-attempts []`; no command, event, processor, projection reducer, or public
boundary can change them. EV-7A closes the first producer seam only: accepted selection plus one successful,
server-derived attempt. Failure/retry/refusal is EV-7B; mandatory/optional stage policy is EV-7C.

The orchestrator ran `/distill`, grilled the boundary one decision at a time, tended the ratified behavior, ran
`allium check`/`analyse`, split EV-7 into three dependency-ordered issues, and ran scoped `/propagate`.

## Protected RED

Do not edit or weaken:

`components/ontology/test/ai/obney/orc/ontology/ev7a_attributed_extraction_contract_test.clj`

SHA-256:

`a20caa0cc8ffd6abce863f8d0ea27f5446b72f467a45f310a68abdf4f04aa18c`

The first corrected public tracer is genuine RED:

```text
1 test / 19 assertions / 11 failures / 0 errors
```

Passing controls prove the published canonical root and real delegate child execute, the child tick is terminal,
its value log contains exact `source-pass-id`, exact Container key `"people"`, and one authored draft, and the public
trace family contains the root and child. Failures are exactly: missing admitted default bound, missing two public
boundaries, absent selection/attempt projection, absent schema-valid domain events, and absent selection-before-child
ordering.

Tended spec SHA-256:

`494194496ce55d985afb88416d4afde453ff038f511ceaa17574309eb4b1574c`

## Suggested skill

Use `/tdd`. Work one test var at a time. The orchestrator will independently run `/inspect-orc` and `/weed` after
you freeze the implementation.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `components/ontology/CONTEXT.md`
5. `docs/build-timeline/grill-sessions/ev7-attributed-extraction-dossier.md`
6. `components/ontology/docs/adr/0008-extraction-fan-out-is-an-observable-contract-not-a-fixed-topology.md`
7. `components/ontology/docs/adr/0010-domain-history-and-execution-traces-are-linked-not-conflated.md`
8. `components/ontology/docs/adr/0011-run-lifecycle-outcome-reason-and-stage-are-orthogonal.md`
9. `docs/build-timeline/issues/ontology-evolution-contract/EV-7A-durable-container-selection-and-attempt.md`
10. The exact EV-7A declarations in `specs/ontology.allium`; never edit that file.
11. The protected generated test above, including its real published root/child fixture and value-log assertions.
12. Current Evolution command schemas, commands, read models, queries, processors, and public interface.
13. `extract_subbehavior.clj` around the existing bounded per-Container child execution and its discarded child ID.
14. ORC `tree-tick-started`, `node-execution-completed`, `tree-tick-completed`, tick/blackboard/value-log read models,
    `get-trace-family`, and the existing descendant-trace validation used by budget reservation.
15. Cameron's durable tool-failure propagation regression in `deterministic_mcp_tools_e2e_test.clj`; reuse exact child
    evidence and lineage, but do not rely on the lossy bubbled root error.
16. EV-4 canonical run/source-pass tests and EV-6 parent-budget attribution tests for current public patterns.

## Verbatim tended behavior

```allium
rule BeginAttributedExtraction {
    when: EvolutionExtractionRequested(pass, profile)
    requires: pass.run.lifecycle = running
    requires: profile_belongs_to_run(profile, pass.run)

    ensures: ContainerSelectionRequested(pass: pass, profile: profile)
}

rule ReconcileContainerExtractionAttempt {
    when: ContainerExtractionChildTerminated(pass, container_key, execution_trace)
    let run = pass.run
    requires: run.lifecycle = running
    requires: pass.selection_recorded = true
    requires: container_key in pass.selected_containers
    requires: execution_trace_is_terminal(execution_trace)
    requires: execution_trace_is_container_child_of(execution_trace, run.execution_trace, pass, container_key)
    requires: pass.extraction_attempts.count(attempt => attempt.container_key = container_key) < run.max_container_extraction_attempts
    requires: not exists ContainerExtractionAttempt{run: run, pass: pass, container_key: container_key, execution_trace: execution_trace}

    ensures:
        let attempt = ContainerExtractionAttempt.created(
            run: run,
            pass: pass,
            container_key: container_key,
            execution_trace: execution_trace,
            outcome: container_attempt_outcome(execution_trace),
            drafts_produced: schema_valid_authored_drafts(execution_trace).count,
            failure_reason:
                if container_attempt_outcome(execution_trace) = failed:
                    execution_failure_reason(execution_trace)
                else: null,
            started_at: execution_started_at(execution_trace),
            completed_at: execution_completed_at(execution_trace)
        )
        if attempt.outcome = failed:
            let failure = ExecutionFailure.created(
                run: run,
                pass: pass,
                attempt: attempt,
                stage: extraction,
                execution_trace: execution_trace,
                failed_node_id: terminal_failure_node_id(execution_trace),
                reason: execution_failure_reason(execution_trace),
                failed_at: execution_completed_at(execution_trace)
            )
}

rule SelectContainersByRole {
    when: ContainerSelectionRequested(pass, profile)
    requires: pass.selection_recorded = false
    requires: selected_container_descriptors(pass, profile).all(container => valid_container_name(container.name))
    requires: selected_container_names_are_unique(selected_container_descriptors(pass, profile))

    ensures: pass.selected_containers = selected_container_descriptors(pass, profile).name
    ensures: pass.selection_recorded = true
    ensures: ContainerSelectionRecorded(pass: pass)
}

invariant EverySelectedContainerHasABoundedAttributedAttempt {
    for pass in SourcePasses:
        pass.selected_containers.all(container_key =>
            pass.extraction_attempts.count(attempt => attempt.container_key = container_key) <= pass.run.max_container_extraction_attempts)
        and
        (extraction_attempt_accounting_is_settled(pass) implies
            pass.selection_recorded and
            pass.selected_containers.all(container_key =>
                pass.extraction_attempts.any(attempt => attempt.container_key = container_key)))
}
```

Also enforce `AcceptedContainerKeysAreUnique`, `ContainerSelectionPrecedesAttemptWork`, and
`ContainerAttemptEvidenceIsConsistent` exactly as tended.

## Exact public change

1. Admit optional `:max-container-extraction-attempts` on `run-evolution!`; persist the accepted positive immutable
   value on `EvolverRun`, defaulting to `2`. Reject nonpositive values before any run/root fact.
2. Initialize every new Source pass with `:selection-recorded false`.
3. Add public `record-container-selection! [ctx params]`. Its closed, authorized command accepts caller command ID,
   producer-owned Source-pass ID, and selected Container descriptor vector. Derive run and target Ontology from the
   tenant-scoped Source-pass projection; validate running run, first selection only, exact nonblank string `:name` on
   every descriptor, and uniqueness. Emit one schema-valid `:ontology/container-selection-recorded` event storing
   only ordered keys; use Grain CAS/idempotency, not a process lock.
4. Add public `reconcile-container-extraction-attempt! [ctx params]`. Its closed, authorized command accepts only
   command ID, Source-pass ID, Container key, and real execution trace ID. Derive run/Ontology/outcome/draft count/
   failure reason/timestamps from tenant-scoped durable ORC evidence. Validate terminal status, linked-root descendant
   lineage, exact child value-log `source-pass-id` and `container-key`, selected membership, run lifecycle, bound, and
   duplicate tuple. Emit one schema-valid `:ontology/container-extraction-attempt-recorded` fact.
5. Project selection and attempts into the existing public Source-pass read. Preserve attempt order and exact fields.
6. Add an event-driven producer that observes terminal attributed children and calls the same reconciliation command
   exactly once. The protected fixture records selection in a real parent code node before the delegate; after the
   child terminates, its attempt must appear without a test/manual reconciliation call.
7. Register all command/event/query schemas and interfaces through normal Grain boundaries. No bare event append.

Failure-attempt `ExecutionFailure`, retry, refusal, and stage policy are intentionally deferred to EV-7B/C. It is
acceptable for this slice's reconciliation command to support only the successful child path needed by EV-7A if it
fails loudly rather than misrecording failed evidence; do not partially invent EV-7B semantics.

## One-test-at-a-time TDD cycles

Use explicit counters, nonzero exit on failures/errors, and bounded JVMs. Do not run all three protected vars until
each earlier cycle is green.

1. **Protected successful tracer RED → GREEN.** Reproduce `1/19/11F/0E` with the exact hash. Add admitted default,
   selection command/event/projection, attempt reconciliation, automatic terminal-child producer, and ordering. The
   final result must be `1 test / 19 assertions / 0 failures / 0 errors` with the protected hash unchanged.
2. **Ownership failure tracer RED → GREEN.** Run only `selection-and-attempt-ownership-fail-closed`. Reject missing
   names, duplicate exact names, other tenant, unselected key, and nonexistent/nonterminal trace; projection remains
   `selection-recorded false`, empty keys, empty attempts. Add one new public test at a time if a guard is not actually
   isolated by this generated matrix; do not count short-circuiting one guard as proof of all guards.
3. **Idempotency/bound tracer RED → GREEN.** Run only
   `reconciliation-is-idempotent-and-bounded-by-the-accepted-run`. Accept override `1`; same command retries append
   nothing; a different command cannot duplicate the same tuple; projection count remains one.
4. **Adversarial attribution tests, one at a time.** Add public tests for a terminal child under another root, same key
   on a sibling Source pass, child whose durable pass/key inputs disagree, a still-running child, terminal run, and a
   second real child beyond the per-key ceiling. Each rejection produces no attempt.
5. **Crash/retry producer test.** Inject failure only after the real reconciliation command appends but before the
   processor acknowledges completion; retry/replay must leave exactly one attempt and one event.
6. **Focused closure.** Run all EV-7A generated/implementation tests, EV-4 canonical/source-pass/concurrency suites,
   EV-5A terminal suites, EV-6 reservation ancestry suites, Extract per-container tests, and ORC trace/value-log/
   delegate/failure-propagation tests. Verify the generated hash and spec hash exactly.
7. **Broad gates.** Headless Ontology brick, proportionate headless ORC brick, `poly check`, `allium check specs`,
   `allium analyse specs`, diff/staging/JVM hygiene. Do not call the warning-bearing baseline clean.

## Orchestrator live/public QA after freeze

- Independently run the protected fixture and read all selection/attempt events, Source-pass projection, child tick,
  child value log, and trace family.
- Reverse event ordering assumptions and wait for projections to settle; prove work cannot start before selection.
- Attack tenant, run, pass, key, lineage, terminality, duplicate tuple, and bound independently.
- Crash/retry the processor around append/ack and rebuild the Source-pass projection from events.
- Confirm no event or query touches behavior-memory, R-inject, harvesting, minting, or self-learning Ontology state.
- Run `/inspect-orc`, `/weed` check mode, exact 33-obligation audit, check/analyse, and checklist update only after
  acceptance.

## Do NOT touch

- `specs/*.allium`, the protected generated test, EV-7B/EV-7C issue contracts, or the parent EV-7 issue.
- Source refusal, failed-attempt `ExecutionFailure`, retry, zero-draft recovery, mandatory/optional stage policy,
  EV-5B exit evaluation, EV-8 review/quarantine, EV-9 CQ evidence, or EV-14 root assembly.
- ORC engine semantics, a new node kind, private/bare event append, process-local correctness lock, or fixed
  `:map-each` topology.
- Behavior-memory, R-inject, harvesting, behavior minting, self-learning, or any Ontology other than the addressed
  goal-scoped Evolution run.
- Unrelated dirty-tree files. Do not stage, commit, push, deploy, clean, or remove files.

## Report back

- Exact RED/GREEN counters and root cause for every cycle, including harness missteps.
- Changed files and exact protected/spec hashes.
- Public commands, schemas, emitted events, CAS behavior, projection readback, child tick/value-log/trace evidence,
  and event ordering.
- `33 obligations, M covered, K uncovered`, naming and explaining every uncovered ID.
- Every mock, injected capability, stub, TODO, skeleton, skip, infrastructure gap, and unverified live/provider claim.
- Every divergence classified **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Explicit statement that behavior-memory, R-inject, harvesting, minting, and self-learning were untouched.
- Coverage line:
  `EV-7A — durable Container selection and attributed attempt: <implemented/partial/blocked>; 33 obligations, M covered, K uncovered; public Grain projection + exact ORC child evidence read back <yes/no>.`

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; preserve events-first commands, schema-valid events, tenant-scoped v3 access,
public projections, exact child trace evidence, and immutable generated contracts. No stage/commit/deploy.
