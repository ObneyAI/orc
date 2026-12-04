# EV-9C Close unresolved Producer-input intake at focal cutoff handoff

**Scope:** implement only DET-E2E-205 and
`rule-failure.CloseUnanswerableQuestion.10`: automatic Close must reject when exact successful Producer-input work is
terminal before the requested Intervention's focal cutoff but its matching public reconciliation is not yet durable at
that cutoff. This is a fresh-context, just-in-time brief written after the unchanged public tracer reached a genuine
assertion-level RED and passed independent `/inspect-orc`.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and `docs/ORC-PRINCIPLES.md`.
2. `specs/ontology.allium`: `CloseUnanswerableQuestion`, especially current failure `.10`, plus
   `EvaluateCompetencyQuestion` and `ProducerInputFrontierIsSettledAndImmutable` for the already-landed cutoff and
   terminal-owner vocabulary.
3. `docs/build-timeline/issues/ontology-evolution-contract/EV-9C-producer-exhaustion-and-automatic-close.md` and
   `docs/build-timeline/issues/ontology-evolution-contract/EV-9P5-frozen-producer-input-frontier.md`.
4. `docs/build-timeline/prd/ev9p-durable-producer-input-attribution.md` and
   `docs/build-timeline/grill-sessions/ev9p-durable-producer-input-attribution.md` for the ratified whole-input
   settlement semantics.
5. `components/ontology/test/ai/obney/orc/ontology/ev9c_close_rejects_unresolved_producer_input_intake_regression_test.clj`.
   This generated public tracer is frozen; do not edit it.
6. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`: `producer-frontier-coordinate`,
   `coordinate-settled?`, `trace-terminal-owner-id`, `completion-coordinate`, `automatic-close-snapshot-types`,
   `automatic-close-intake-status`, `select-automatic-close`, and the Close command.
7. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`: `get-source-passes`, the attributed Model and
   extraction projections, `get-producer-input-ledger`, `get-bounded-producer-input-ledger`, and
   `get-producer-input-intake-failures`.
8. `components/ontology/src/ai/obney/orc/ontology/interface.clj`: the existing public
   `reconcile-container-extraction-attempt!`, `reconcile-attributed-concept-drafts!`, Producer-input queries, and
   `close-unanswerable-competency-question!`; then their already-registered command/event/query schemas in
   `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`.
9. `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`, DET-E2E-205, and `specs/COVERAGE.md` for current accounting and the
   warning-bearing Allium baseline.

## Accepted problem, root cause, and frozen RED

- Generated DET-E2E-205 SHA-256:
  `5a6e0db2d63509a2c2ac0edf05443aacf3cfb271c5fc8ff2a0c7c177350e0870`.
- Pre-implementation production hashes:
  - `core/commands.clj`: `1338e28ca510b682d4efe5e327e6e5fd77294d552c57d24bd404215977e465ce`
  - `core/read_models.clj`: `1191b734e67ac2a780c895aa1c8d540299f9de479edd90899f128e514f0c0eaf`
  - `interface/schemas.clj`: `cb3d4db4491dae70fa402cc1d68c51cce40e76db99d2819cc51bfbaa3dba10f0`
  - `interface.clj`: `62dd5b6089f12c41e37bc69ec704494fb4cb9b7b3a987680f3be74665cbaf707`
  - `specs/ontology.allium`: `77acc279f3b307fe25dcf55f65988ecddec2050a906bb47dc0b64d40dc6c07a6`
- Focused command:

  ```bash
  clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9c-close-rejects-unresolved-producer-input-intake-regression-test)(clojure.test/run-tests 'ai.obney.orc.ontology.ev9c-close-rejects-unresolved-producer-input-intake-regression-test)(shutdown-agents)"
  ```

- Independently accepted and locally reproduced result: `1 test / 100 assertions`, `94 pass / 6 fail / 0 errors`.
  The six failures are one coherent missing behavior: the rejected journey incorrectly appends and projects a Close
  account. The public fixture, both reconciliation schedules, latest settled catalogs, all four completed semantic
  recipes, exact causal Evaluation, zero growth, unchanged verdict, absence of claims/system failures/intake failures,
  and the control Close are green.
- Harness trap: `clojure.test/run-tests` can exit zero with assertion failures. Read the summary; do not infer GREEN
  from the process exit status.
- Root cause: `automatic-close-intake-status` considers only
  `:ontology/producer-input-intake-failure-recorded` and
  `:ontology/producer-input-intake-recovery-recorded`. Both journeys intentionally have neither, so it returns
  `:settled` without asking whether successful terminal Producer-input work had a matching public reconciliation at
  the focal cutoff. Close therefore cannot distinguish the two lawful schedules.

## The two-cutoff chronology

Use immutable Grain event IDs/tenant-stream order, never timestamps or trace UUID order.

- Rejected schedule: successful empty Extract terminal `T` **before** target focal terminal `F`; its exact public
  Container-attempt reconciliation `A` lands **after** `F`; the target's causal Evaluation `E` lands after `A`.
  Therefore `T < F < A < E`. The Producer-input ledger is settled and unchanged at Evaluation cutoff `E`, but intake
  was unresolved at the earlier Close focal cutoff `F`.
- Control schedule: the identical successful empty Extract terminal and exact reconciliation both precede the target
  focal, then the causal Evaluation follows: `T < A < F < E`. Intake is settled at both `F` and `E`, so Close succeeds.
- The Evaluation frontier's trace-owned semantics correctly admit the same empty attempt in both journeys at `E`.
  Do not change that behavior. DET-E2E-205 isolates only whether reconciliation existed at `F`.

## Exact change

1. Extend the existing Close intake decision in
   `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`; no new public command, event, read model, query,
   schema, or projection field is required.
2. Derive a focal-cutoff Producer-input settlement status from the same immutable tenant snapshot already read by the
   Close command. Reuse or extract the established P5 run ownership, declared role/seed provenance, exact successful
   terminal, Source-pass/selected-Container, and public reconciliation matching rules. Do not classify every
   successful ORC tick as Producer-input work: Question focal/evaluation/sibling ticks are not intake.
3. For each exact run-owned successful Producer-input terminal whose terminal event is at or before focal terminal
   `F`, require the one matching public durable reconciliation to exist at or before `F`. In DET-E2E-205 the exact
   matching account is `:ontology/container-extraction-attempt-recorded`, joined by run, Source pass, selected
   Container, and `:execution-trace-id`. A missing reconciliation is unresolved; a reconciliation appended only after
   `F` remains unresolved at `F`, even though it lawfully settles a later Evaluation.
4. Fail closed on malformed or ambiguous ownership: missing/duplicate Starts or terminals, a multiply matching or
   ownership-inconsistent reconciliation, or unresolvable declared Producer-input provenance must not produce a
   false Close. Preserve the existing explicit `:ambiguous-producer-input-intake` rejection route for ambiguous
   evidence and `:unresolved-producer-input-intake` for one valid terminal whose matching account is absent at the
   cutoff.
5. Compose this successful-work status with the existing failure/recovery status without changing current `.11`:
   an unrecovered `:ontology/producer-input-intake-failure-recorded` still rejects specifically as
   `:unrecovered-producer-input-intake-failure`; a valid matching recovery at or before `F` still settles that failure;
   a recovery after `F` does not retroactively settle it. Successful unresolved intake is not an intake failure and
   must not be translated into `.11`.
6. Preserve condition ordering so genuine ambiguity fails closed, `.11` remains distinguishable, and DET-E2E-205's
   otherwise-lawful rejected journey reaches exactly `unresolved-producer-input-intake`.
7. Preserve the current Close CAS fence. `automatic-close-snapshot-types` already includes run-owned tick facts and
   the Producer-frontier coordinate types, including Container attempts and intake failure/recovery facts, while
   `completion-coordinate` fingerprints the complete run-owned subtree. Verify this remains true after refactoring;
   do not weaken or replace it with an in-process lock or timestamp check.
8. Keep the decision logic as small pure classifications over the already-read fact snapshot where practical. The
   existing `:ontology/before-unanswerable-close-append!` injected capability is the real deterministic race seam and
   defaults to no-op; use it for a temporary CAS probe if needed, but do not add another effect seam unless a new
   effect is genuinely introduced.

## Public and event-store contract

- Exercise only `ontology/reconcile-container-extraction-attempt!`,
  `ontology/reconcile-attributed-concept-drafts!`, the existing Producer-input/public Question queries, and
  `ontology/close-unanswerable-competency-question!` across component boundaries.
- All writes remain authorized Grain commands. Use no bare append and no private selector call as behavioral proof.
- Every direct v3 event-store read remains `:tenant-id` scoped. Preserve appendable events created with
  `event-store-v3/->event`; callers never provide `:event/id` or `:event/timestamp`.
- The focused test uses Grain's real in-memory v3 store and real projections. This proves the protocol-compatible
  event-sourced behavior, not a live Postgres deployment; preserve Postgres compatibility by retaining tenant scope,
  immutable event-order comparisons, CAS, and replay semantics.

## TDD cycles

1. Re-run the frozen DET-E2E-205 tracer and confirm exact RED: `1/100`, `94 pass / 6 fail / 0 errors`. Verify its
   SHA-256 before and after implementation.
2. Add the smallest focal-cutoff successful-work classification and join it into `automatic-close-intake-status`.
   Rerun DET-E2E-205. The rejected journey must return exact conflict/message with zero Close fact or transaction;
   the before-focal control must remain successful.
3. If the first change stays RED, minimize with temporary instrumentation over only `T`, `A`, `F`, their exact owning
   tuple, and event IDs. Distinguish a production mismatch from async projection or test-snapshot measurement. Remove
   all instrumentation before GREEN.
4. Refactor only after GREEN. Preserve the pure classification boundary and reuse real P5 provenance helpers rather
   than duplicating a second approximate settlement model.
5. Rerun DET-E2E-205 from fresh contexts twice. Confirm `1/100` GREEN, exact rejected raw/live/nested/replay and
   neighboring projection preservation, exact successful control account, and unchanged generated-test SHA.
6. Run a reversible sensitivity mutation that disables only the successful-unresolved predicate. It must recreate
   the coherent six-failure RED by allowing the rejected Close to land. Restore production byte-for-byte and rerun
   GREEN.
7. Through the existing injected before-append seam, temporarily introduce a related reconciliation/terminal change
   after decision and prove stale Close loses CAS with no partial event. Confirm an unrelated tenant/run fact cannot
   create a false rejection. Delete the temporary probe.
8. Run DET-E2E-204 to preserve `.8` and the focused EV-9P3 failure/recovery plus EV-9P5 cutoff tests to preserve `.11`
   and the Evaluation-frontier semantics. Then run the explicitly enumerated DET-E2E-196–205 Close surface. Never run
   the forbidden stale `ev9a_run_owned_question_catalog_contract_test.clj` or a structural superset containing it.
9. Run `allium check specs`, `allium analyse specs`, `/weed` in check mode, and `git diff --check`; compare exact
   diagnostics with `specs/COVERAGE.md`. Stop and report with DET-E2E-205 still unchecked and accounting unchanged;
   fresh main-thread `/inspect-orc` owns acceptance.

## Do NOT touch

- Do not modify or weaken DET-E2E-205, any other generated test, `specs/*.allium`, the checklist, COVERAGE, issue,
  PRD, dossier, or prior handoff.
- Do not change public command/query signatures, schemas, Question projections, Close result/event bodies, replay,
  Producer lifecycle, catalog semantics, or Evaluation frontier semantics.
- Do not implement or claim `.11` or the whole
  `CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest` invariant in this slice.
- Do not treat a post-focal reconciliation as pre-focal because its owning terminal is earlier. Do not let genuinely
  post-focal terminal work poison Close.
- Do not use wall-clock timestamps, event timestamp equality, trace UUID ordering, latest mutable ledger reads,
  reflection, sleeps, mocks, sentinels, bare appends, private test seams, or caller-authored domain facts.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or a structural superset.
- Do not commit, stage, deploy, clean, remove, or revert unrelated dirty work.

## Orchestrator live QA and inspection

Fresh main-thread `/inspect-orc` will independently rerun DET-E2E-205 twice; reconstruct and compare the exact
`T < F < A < E` and `T < A < F < E` histories; verify run/Question/Intervention/Source-pass/Container/trace and tenant
ownership; inspect raw Grain facts, transaction envelopes, public projections, nested Question, and durable replay;
prove `.10` versus `.11` isolation; attack duplicate/missing provenance and the CAS window; perform a reversible
sensitivity mutation; rerun focused EV-9P3/P5 and the explicitly enumerated Close surface; run `/weed`; and compare
Allium and diff hygiene. No browser or real-device path applies to this library-only slice.

Expected unchanged Allium baseline is plan `914 / 914`; ontology check `94` diagnostics (`89` information,
`5` warnings); all-spec check `168` (`135` information, `33` warnings); zero errors and zero analyse findings. This is
a warning-bearing baseline, not a clean check.

## Dependency rule

DET-E2E-205 depends only on the already-inspected public Close and EV-9P reconciliation APIs named above. Do not
pre-write the `.11` or exhaustion-invariant implementation handoff. If either later handoff depends on a real API or
classification produced here, craft it only after this implementation lands and fresh `/inspect-orc` accepts the
actual signatures and behavior.

## Accounting

- Before implementation and until fresh inspection: DET-E2E-205 owns
  `rule-failure.CloseUnanswerableQuestion.10`: `1 obligation, 0 covered, 1 uncovered`.
- Current slice accounting remains EV-9C `17 obligations, 14 covered, 3 uncovered` and EV-9 overall
  `108 obligations, 79 covered, 29 uncovered`.
- Only after fresh `/inspect-orc` acceptance may the main thread mark DET-E2E-205 checked and update accounting to
  EV-9C `17 / 15 / 2` and EV-9 `108 / 80 / 28`.
- The remaining EV-9C obligations would then be Close `.11` and
  `invariant.CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest`. Every mock, stub, TODO, skeleton, private
  selector call, or bare append receives zero coverage credit.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never
  horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive
  refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Repository extension: use `/inspect-orc`; independently compare the warning-bearing `allium check` and
`allium analyse` results with `specs/COVERAGE.md`; run `/weed` in check mode; preserve the
`17 obligations, M covered, K uncovered` line with a reason for each uncovered obligation and every generated mock,
stub, TODO, or skeleton; and confirm no generated test or `specs/*.allium` file changed after the accepted RED.
