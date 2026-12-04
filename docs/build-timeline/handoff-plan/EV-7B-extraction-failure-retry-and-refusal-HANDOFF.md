# EV-7B handoff — Extraction failure, retry, and refusal

## Why this slice exists

EV-7A durably records producer-owned Container selection, server-derived attributed attempts, and idempotent
terminal-wave facts. EV-7B has now added failure evidence, retry, refusal, and zero-draft recovery, but independent
inspection proved its durable retry/recovery causes could start stale work after the evidence changed. This repair
closes only cause-consumption revalidation without taking EV-7C's mandatory/optional stage-policy responsibility.

The orchestrator independently accepted EV-7A, tended stable attempt identity after propagation exposed the missing
relationship representation, reran `allium check`/`analyse`, and propagated the exact EV-7B obligations through the
real landed EV-7A API.

## Protected RED

Do not edit or weaken:

`components/ontology/test/ai/obney/orc/ontology/ev7b_extraction_failure_retry_contract_test.clj`

SHA-256:

`20c86b8ee82554419cb38e33a5b16b8e051ad5ad5d949a20fe8af2b9f77e14cb`

Full genuine RED:

```text
The predecessor protected contract is GREEN at `23 tests / 320 assertions / 0 failures / 0 errors`. The newly added
exact-original-input tracer is a genuine RED at `1 test / 20 assertions / 7 failures / 0 errors`; the full current
namespace is temporarily blocked at LMDB context setup by system `ENOSPC` and must not be called green.
```

The 313 passing assertions include the repaired cause-consumption matrix and nondegenerate controls. The seven
remaining failures prove retry/recovery children are seeded with prior output keys rather than only the original
inputs; recovery can therefore falsely succeed without rerunning extraction.

New failing cycles: retry later-success `1/12/2F`; successful/no-failure prior `1/11/2F`; retry ceiling `1/10/1F`;
recovery later-nonzero `1/10/2F`; failed prior `1/10/2F`; nonzero prior `1/10/2F`; recovery ceiling `1/10/1F`;
retry nonexistent prior `1/8/2F`; recovery nonexistent prior `1/8/2F`. All have zero errors. Retry/recovery
lifecycle and concurrent delivery are each nonvacuous `1/9/0F/0E` controls.

After cause revalidation went green, independent inspection added two input-boundary cycles: recovery `1/16/5F`
and retry `1/11/2F`. The recovery child must seed only the original descriptor/Model/current evidence plus exact
`:prior-extraction-report`; retry must seed only the original inputs. Neither may seed prior `:concept-drafts` or
current `:extraction-report` outputs.

Tended spec SHA-256:

`be75f2372c6594c43d8759fc30dd1bb6d9ef1097876c0034555de345059ae459`

EV-7A protected SHA-256:

`a20caa0cc8ffd6abce863f8d0ea27f5446b72f467a45f310a68abdf4f04aa18c`

## Suggested skill

Use `/tdd`. Run one protected test var at a time, implement only that vertical behavior, and keep the exact protected
hash unchanged. The orchestrator will independently run `/inspect-orc` and `/weed` after the implementation freezes.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `components/ontology/CONTEXT.md`
5. `docs/build-timeline/grill-sessions/ev7-attributed-extraction-dossier.md`
6. `components/ontology/docs/adr/0008-extraction-fan-out-is-an-observable-contract-not-a-fixed-topology.md`
7. `components/ontology/docs/adr/0010-domain-history-and-execution-traces-are-linked-not-conflated.md`
8. `components/ontology/docs/adr/0011-run-lifecycle-outcome-reason-and-stage-are-orthogonal.md`
9. `docs/build-timeline/issues/ontology-evolution-contract/EV-7B-extraction-failure-retry-and-refusal.md`
10. The exact EV-7B declarations in `specs/ontology.allium`; never edit that file.
11. The protected EV-7B contract above; read every fixture, durable control, and assertion before editing production.
12. The accepted EV-7A generated/adversarial tests and
    `docs/build-timeline/handoff-plan/EV-7A-durable-container-selection-and-attempt-HANDOFF.md`.
13. Landed EV-7A code in `core/commands.clj`, `core/read_models.clj`, `core/extraction_attribution.clj`,
    `interface/schemas.clj`, and `interface.clj`.
14. Existing Extract child launch/result code in `core/extract_subbehavior.clj`, including the exact descriptor,
    current-evidence, Model-spec, prior-report, sheet/version, and parent-tick inputs that recovery must preserve.
15. ORC `tree-tick-started`, `node-execution-completed`, `tree-tick-completed`, and `tick-cancelled` evidence;
    tick/value-log/trace-family reads; and Cameron's durable tool-failure regression in
    `deterministic_mcp_tools_e2e_test.clj`. Exact child evidence is authoritative; the bubbled root error is not.
16. Existing `:ontology/source-refused` command/event/schema/projection. Extend it compatibly for goal-scoped Source
    passes; do not create a second refusal ontology or conflate old source-level records with execution failures.
17. EV-5A terminal/cancellation and EV-6 cause-correlation tests. Timeout/cancellation must not fabricate a failed
    node or authorize retries.

## Verbatim tended behavior

```allium
entity ContainerExtractionAttempt {
    attempt_id: String
    run: EvolverRun
    pass: SourcePass
    container_key: String
    execution_trace: EvaluationTrace
    outcome: AttemptOutcome
    drafts_produced: Integer
    failure_reason: String?
    started_at: Timestamp
    completed_at: Timestamp
}

entity ExecutionFailure {
    run: EvolverRun
    pass: SourcePass?
    attempt: ContainerExtractionAttempt?
    stage: EvolutionStage
    execution_trace: EvaluationTrace
    failed_node_id: String
    reason: String
    failed_at: Timestamp
}

rule RecordPreAttemptExecutionFailure {
    when: EvolutionStageNodeFailed(run, pass, stage, execution_trace, failed_node_id)
    requires: run.lifecycle = running
    requires: pass.run = run
    requires: execution_trace_belongs_to_run(execution_trace, run.execution_trace)
    requires: execution_node_failed(execution_trace, failed_node_id)
    requires: not exists ExecutionFailure{run: run, stage: stage, execution_trace: execution_trace, failed_node_id: failed_node_id}

    ensures:
        let failure = ExecutionFailure.created(
            run: run,
            pass: pass,
            attempt: null,
            stage: stage,
            execution_trace: execution_trace,
            failed_node_id: failed_node_id,
            reason: execution_node_failure_reason(execution_trace, failed_node_id),
            failed_at: execution_node_failed_at(execution_trace, failed_node_id)
        )
        EvolutionStageFailed(run: run, failure: failure)
}

rule RetryFailedContainerExtraction {
    when: attempt: ContainerExtractionAttempt.created
    let pass = attempt.pass
    let run = attempt.run
    let failure = execution_failure_for(attempt)
    requires: run.lifecycle = running
    requires: attempt.outcome = failed
    requires: failure != null
    requires: pass.extraction_attempts.count(candidate => candidate.container_key = attempt.container_key) < run.max_container_extraction_attempts

    ensures: ContainerExtractionRetryRequested(
        pass: pass,
        container_key: attempt.container_key,
        prior_attempt: attempt
    )
}

rule FailExtractionAtAttemptCeiling {
    when: attempt: ContainerExtractionAttempt.created
    let pass = attempt.pass
    let run = attempt.run
    let failure = execution_failure_for(attempt)
    requires: run.lifecycle = running
    requires: attempt.outcome = failed
    requires: failure != null
    requires: pass.extraction_attempts.count(candidate => candidate.container_key = attempt.container_key) >= run.max_container_extraction_attempts
    requires: not pass.extraction_attempts.any(candidate => candidate.container_key = attempt.container_key and candidate.outcome = succeeded)

    ensures: EvolutionStageFailed(run: run, failure: failure)
}

rule RefuseSourceWithNoAddressableContainers {
    when: ContainerSelectionRecorded(pass)
    requires: pass.selected_containers.count = 0

    ensures: pass.outcome = failed
    ensures: pass.refusal_reason = no_addressable_containers
    ensures: SourceRefused(
        pass: pass,
        reason: no_addressable_containers,
        evidence: no_addressable_container_evidence(pass),
        reask_count: 0
    )
}

rule RetrySuccessfulZeroDraftContainer {
    when: ExtractionWaveReconciled(pass)
    requires: pass.run.lifecycle = running
    requires: pass.extraction_attempts.count > 0
    requires: pass.extraction_attempts.all(attempt => attempt.outcome = succeeded)
    requires: pass.extraction_attempts.all(attempt => attempt.drafts_produced = 0)
    requires: pass.extraction_attempts.all(attempt =>
        pass.extraction_attempts.count(candidate => candidate.container_key = attempt.container_key) < pass.run.max_container_extraction_attempts)

    ensures:
        for attempt in pass.extraction_attempts:
            ContainerExtractionRecoveryRequested(
                pass: pass,
                container_key: attempt.container_key,
                prior_attempt: attempt,
                corrective_feedback: zero_draft_extraction_feedback(attempt.execution_trace)
            )
}

rule FailSourceOnEmptyExtraction {
    when: ExtractionWaveReconciled(pass)
    let drafts = schema_valid_authored_drafts_for(pass)
    requires: pass.model_spec != null
    requires: pass.model_spec.entity_types.count > 0
    requires: drafts.count = 0
    requires: pass.extraction_attempts.all(attempt => attempt.outcome = succeeded)
    requires: pass.extraction_attempts.all(attempt =>
        pass.extraction_attempts.count(candidate => candidate.container_key = attempt.container_key) >= pass.run.max_container_extraction_attempts)

    ensures: pass.outcome = failed
    ensures: pass.refusal_reason = empty_extraction
    ensures: SourceRefused(
        pass: pass,
        reason: empty_extraction,
        evidence: empty_extraction_evidence(pass),
        reask_count: 1
    )
}
```

`ReconcileContainerExtractionAttempt` additionally creates `attempt_id` with
`stable_container_attempt_id(run, pass, container_key, execution_trace)` and, only for a true failed node, creates
the linked `ExecutionFailure`. Public projections serialize that relationship as the same `:attempt-id`; a
pre-attempt failure has `:attempt-id nil`.

## Exact public change

1. Promote EV-7A's existing deterministic tuple UUID into event/projection field `:attempt-id` for every attempt.
   Preserve its current run/pass/key/child-trace derivation and same-command/tuple CAS semantics.
2. Extend `reconcile-container-extraction-attempt!` to accept exact terminal failure evidence. Derive the failed node,
   reason, times, zero draft count, and failed outcome from the exact child events. Atomically emit one failed attempt
   and one linked `:ontology/execution-failure-recorded` fact. Do not accept caller-authored evidence and do not use
   the root's bubbled error as the sole source.
3. Add schema-valid `ExecutionFailure` event/projection behavior. Append failures to the addressed public
   `get-evolver-run` projection with exact run/pass, optional attempt ID, stage, trace, node, reason, and time.
   Pre-attempt failure has nil attempt ID. Use tenant/run/pass/trace/node CAS and stable command identities.
4. Extend the existing terminal-child producer: an attributed failed Container child reconciles through the same
   public attempt command; a failed pre-attempt stage child with pass/stage but no Container key records a pass-scoped
   failure without fabricating an attempt. Automatic and explicit crash replay must converge on one fact set.
5. Add durable failed-attempt retry intent and execution. Below the immutable per-key ceiling, emit exactly one
   `:ontology/container-extraction-retry-requested` fact, then start one new child under the same linked root using
   the exact original published sheet/version, descriptor, Container key, Model/current evidence, and other accepted
   child inputs. The retry receives a new child trace. When consuming the durable cause, re-read lifecycle, prior
   failure, current per-key attempt count, and same-key successes; stale intent starts no work. Do not add a
   Model/reasoning turn.
6. At the per-key ceiling, emit exactly one `:ontology/evolution-stage-failed` cause linked to the exact latest
   failure/trace and preserve successful siblings. Do not terminalize or degrade the run here; EV-7C consumes this
   cause and owns mandatory/optional policy.
7. Extend the existing refusal enum/event/projection compatibly with `:no-addressable-containers` and goal-scoped
   run/pass attribution. An accepted empty selection records pass outcome/refusal reason plus one public Source
   refusal with `reask-count 0`, explanatory evidence, no attempt, and no ExecutionFailure.
8. Consume terminal-wave facts for successful zero-draft recovery. Re-execute each affected Container at most once
   with the same published child, descriptor, Model spec, and current evidence plus the exact prior extraction report.
   Emit one `:ontology/container-extraction-recovery-requested` cause before work. On the second all-success/zero-draft
   wave, record `empty-extraction`, `reask-count 1`, and no ExecutionFailure. When consuming the recovery cause,
   re-read lifecycle, the zero-draft prior, current per-key count, and later nonzero same-key successes; stale intent
   starts no work.
9. Generalize EV-7A's pass-scoped wave identity to the immutable attempt frontier: replay of the same frontier emits
   no second wave, while a real retry/recovery attempt creates a new frontier that can reconcile exactly once. Keep
   all EV-7A single-wave concurrency/replay guarantees green.
10. Durable `:sheet/tick-cancelled` without an exact failed-node completion is suppression evidence only: start no
    retry and fabricate no attempt, ExecutionFailure, or Source refusal. Terminal/cancelled Evolution runs likewise
    suppress new retry/recovery work.
11. Register commands/events/processors/read-model changes through Grain's closed authorized boundaries. Derive the
    target Ontology only from Source pass → Evolution run. No bare append or process-local correctness lock.

## One-test-at-a-time TDD cycles

Use bounded JVMs, explicit counters, and nonzero exit on failures/errors. Do not run the full namespace until each
earlier var is green. Never modify the protected file.

1. **Failed child RED → GREEN.** Reproduce `1/31/20F/0E`. Promote stable attempt ID; atomically record the failed
   attempt and matching exact-node failure; project both; preserve zero Source refusal. Final `1/31/0F/0E`.
2. **Pre-attempt failure RED → GREEN.** Reproduce `1/19/9F/0E`. Add exact node/pass/run producer and nil attempt
   relationship. Replay/cross-scope guards must use durable evidence and CAS. Final `1/19/0F/0E`.
3. **Failed retry RED → GREEN.** Reproduce `1/20/13F/0E`. Emit one cause and execute one new child with unchanged
   descriptor/current evidence and a new trace; reconcile success. Final `1/20/0F/0E`.
4. **No-addressable refusal RED → GREEN.** Reproduce `1/17/7F/0E`. Extend the existing refusal seam and Source-pass
   projection without creating an attempt/failure. Final `1/17/0F/0E`.
5. **Zero-draft recovery RED → GREEN.** Reproduce `1/26/16F/0E`. Add frontier-specific waves, one recovery cause,
   exact prior-report replay, then one empty-extraction refusal. Final `1/26/0F/0E`.
6. **Scope/replay RED → GREEN.** Reproduce `1/23/11F/0E`. Reject foreign root/Ontology evidence and make explicit
   same-command replay append nothing while preserving the stable relationship. Final `1/23/0F/0E`.
7. **Timeout regression remains GREEN.** Run `timed-out-container-suppresses-retry-without-inventing-failed-node-evidence`
   and preserve `1/12/0F/0E`. If it turns red, do not fabricate node evidence; root-cause the regression.
8. **Ceiling and sibling RED → GREEN.** Reproduce `1/20/9F/0E`. Emit one exact stage-failure cause at the second
   failed attempt, one retry below the ceiling, and preserve the successful sibling. Final `1/20/0F/0E`.
9. **Queued retry revalidation RED → GREEN.** After a retry cause lands, let another real attempt for the same key
   succeed before cause delivery. Delivery must retain the cause but start no child. Cover lifecycle, prior-failure,
   ceiling, and later-success rejection independently.
10. **Queued recovery revalidation RED → GREEN.** After a zero-draft recovery cause lands, let another real attempt
    for the same key produce drafts before cause delivery. Delivery must retain the cause but start no child. Cover
    lifecycle, zero-draft prior, ceiling, and later-nonzero-success rejection independently.
11. **Retry/recovery input boundary RED → GREEN.** Reproduce recovery `1/16/5F` and retry `1/11/2F`. Resolve exact
    originating inputs from the durable tree-start fact. Recovery adds only the exact prior extraction report;
    neither path carries prior output keys. Prove the real extraction branch executes again.
12. **Read-write originating input RED → GREEN.** Reproduce `1/20/7F`. Preserve an originating caller-owned key that
    is declared/read and legitimately rewritten by a child; exclude only output-only seeds. The same partial writer
    must succeed again and the same later causative leaf must remain the exact failed node.
13. **Adversarial tests one at a time.** Add public tests for: same failure command ID with different facts; duplicate
   processor delivery; concurrent retry processors; crash after retry-cause append before child start; crash after
   child terminal before attempt/failure reconciliation; terminal/cancelled run before queued retry; stale wave
   replay after a newer frontier; and other-tenant/pass/node evidence. Each cause/fact/work item is at most once.
14. **Focused closure.** Run EV-7A and EV-7B, EV-4 canonical/concurrency/retry, EV-5A cancellation/terminal, EV-6
    cause-correlation, existing refusal suites, Extract per-container/zero-draft tests, and ORC failure/trace/value-log
    suites. Verify protected/spec hashes exactly.
15. **Broad gates.** Headless Ontology brick, proportionate headless ORC brick, `poly check`, `allium check specs`,
    `allium analyse specs`, diff/staging/JVM hygiene. Compare the warning-bearing baseline; never call it clean.

## Orchestrator live/public QA after freeze

- Independently rerun every protected var and read attempt/failure/retry/stage/refusal events and public projections.
- Read exact failed child/node and retry/recovery child value logs plus trace family; never trust return values alone.
- Race duplicate/concurrent processors and inject crashes around cause append, child start, and reconciliation.
- Rebuild run/pass/refusal projections from events and verify stable attempt/failure relationships.
- Attack tenant, run, pass, key, child ancestry, exact node, lifecycle, ceiling, and wave frontier separately.
- Prove timeouts/cancellation suppress work without fabricating node evidence.
- Confirm no event/query touches behavior-memory, R-inject, harvesting, minting, self-learning, or any Ontology other
  than the addressed goal-scoped Evolution run.
- Run `/inspect-orc`, `/weed` check mode, exact 48-obligation audit, check/analyse, and update DET-E2E-161/coverage only
  after independent acceptance.

## Do NOT touch

- `specs/*.allium`, the protected EV-7B test, EV-7A generated/adversarial contracts, EV-7C behavior, the parent EV-7
  issue, or orchestrator-owned checklist/coverage/issue ledgers.
- Mandatory/optional stage terminalization or degradation, EV-5B exit evaluation, EV-8 quarantine/review, EV-9 CQ,
  EV-14 production-root assembly, or external provider behavior.
- ORC engine semantics, a new node kind, private event append, process-local correctness locks, or forced map-each.
- Behavior-memory, R-inject, harvesting, behavior minting, self-learning, or another Ontology.
- Unrelated dirty-tree files. Do not stage, commit, push, deploy, clean, or delete files.

## Report back

- Exact RED/GREEN counters and root cause for every cycle, including first-green cases and harness missteps.
- Changed files plus exact protected/spec/EV-7A hashes.
- Public commands, schemas, event types/tags, processors, CAS/idempotency, projections, retry/recovery child identities,
  exact node/value-log/trace evidence, wave-frontier identity, and event ordering.
- Every fake/injected capability, mock, stub, TODO, skeleton, skip, infrastructure gap, and unverified provider claim.
- Every divergence classified **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Explicit statement that behavior-memory, R-inject, harvesting, minting, and self-learning were untouched.
- Coverage line:
  `EV-7B — extraction failure, retry, and refusal: <implemented/partial/blocked>; 48 obligations, M covered, K uncovered; exact failed-node evidence + public failure/refusal projections read back <yes/no>.`

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; preserve events-first commands, schema-valid events, tenant-scoped v3 access,
public projections, exact child/node evidence, and immutable generated contracts. No stage/commit/deploy.
