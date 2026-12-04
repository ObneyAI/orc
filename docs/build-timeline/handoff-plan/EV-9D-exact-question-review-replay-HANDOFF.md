# EV-9D exact Question Review replay handoff

**Scope:** implement only DET-E2E-216's exact immutable ReviewDecision replay. After one authorized first write has
landed, retrying the same decision identity, run, Question, trusted reviewer, `unanswerable` decision, and verbatim
reason returns the stored decision as an effect-free successful replay.

This fresh-context brief was written only after propagation produced a genuine behavioral RED and fresh
`/inspect-orc` accepted it unchanged. It is the repository's custom per-slice implementation handoff, not the
vendored whole-conversation `handoff` skill.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and `docs/ORC-PRINCIPLES.md`.
2. `specs/ontology.allium`: entity `CompetencyQuestionReviewDecision`, rule
   `RecordCompetencyQuestionUnanswerableReviewDecision`, and exact obligation
   `rule-success.ReplayCompetencyQuestionUnanswerableReviewDecision`.
3. `docs/build-timeline/issues/ontology-evolution-contract/EV-9D-authorized-question-review-closure.md` and the
   DET-E2E-208 through DET-E2E-215 entries in `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`. They establish the
   independently accepted first-write API, guards, entity shape, tenant-wide identity scope, and CAS behavior.
4. The frozen tracer
   `components/ontology/test/ai/obney/orc/ontology/ev9d_review_exact_replay_regression_test.clj`.
5. `components/ontology/src/ai/obney/orc/ontology/interface.clj`:
   `declare-competency-question-unanswerable!` and `process-ontology-command`. Preserve this public boundary.
6. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`: `question-review-snapshot-types`,
   `question-review-coordinate`, and command `declare-competency-question-unanswerable`. Also read the neighboring
   exact replay branches for implementation conventions, but preserve this command's real Review event and CAS.
7. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`: the closed
   `:ontology/declare-competency-question-unanswerable` command and
   `:ontology/competency-question-unanswerable-review-decision-recorded` event schemas.
8. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`: the Review event reducer and Question
   projection. Replay returns immutable evidence; it does not author or reduce another event.

## Accepted RED and frozen inputs

- DET-E2E-216 SHA-256:
  `4ecf7caa55cc3ec3b4edb6dccde8484b5b834680579997b8af0f00ff580098dc`.
- Current production/context SHA-256 values:
  - `core/commands.clj`: `125b2f877eb8760e158104c7eefbb555a665c19bc8bad4fdbf5caaf226ede033`
  - `interface.clj`: `2f24e1b8122458e3116966c598a973c437522d14304e3be910c37baa6bdf39ff`
  - `interface/schemas.clj`: `ada64e6fe2d22e8892e5285c88db2b4e3d7a6db15a8c37a0c4a1e60accd06035`
  - `core/read_models.clj`: `f252865a42b6eb548714a3208a47274f796492743d50fd91015ae79f77c7315b`
  - `specs/ontology.allium`: `78e9e440a1ff6ce25b0f14d9b64a764891e1fbfadf8513dfbe03e6c7e5ca41e1`
- Fresh `/inspect-orc` ran the frozen tracer in two fresh JVMs; both were exactly
  `1 test / 21 assertions / 17 pass / 4 fail / 0 errors`. A further handoff-author reproduction had the same
  summary. The four isolated failures are the retry anomaly, exact replay result, equality with the stored
  ReviewDecision, and a second mutable authorization call. The first write, durable event, projections, clock, and
  append seam are green. This is missing replay behavior, not a fixture or test-runner failure.
- The focused Clojure command exits zero even while assertions fail. Judge the printed summary, not process status.
- Exact obligation accounting is `1 obligation, 0 covered, 1 uncovered`. Current wider accounting remains EV-9D
  `20 obligations, 13 covered, 7 uncovered`; EV-9 `107 obligations, 95 covered, 12 uncovered`.

The landed immutable event is exactly
`:ontology/competency-question-unanswerable-review-decision-recorded`. Its body contains `:decision-id`, `:run-id`,
`:ontology-id`, `:question-id`, `:reviewer`, `:decision :unanswerable`, verbatim `:reason`, `:decided-at`, and
`:answerable-by-landed-graph false`; Grain owns `:event/id` and `:event/timestamp`. The Question reducer projects one
ReviewDecision with `:decision-id`, `:run`, `:question`, `:reviewer`, `:decision`, `:reason`, and `:decided-at`, and
sets the exact Question answerability to false.

## Exact change

1. At the beginning of `declare-competency-question-unanswerable`, perform a tenant-scoped v3 raw-event lookup for
   immutable ReviewDecision events with the requested `:command/id` as `:decision-id`. This identity lookup and its
   routing must occur before resolving the run or Question and before authorization, failure-status, clock, append
   seam, or append/CAS work. Do not derive replay from a mutable projection.
2. Fail closed if more than one raw ReviewDecision has that decision identity. Exactly one durable fact is the only
   possible replay candidate; zero candidates continues into the existing Record path unchanged.
3. Compare the one stored candidate against the exact immutable request tuple:
   - stored `:run-id` equals requested `:run-id`;
   - stored `:question-id` equals requested `:question-id`;
   - stored `:reviewer` equals the trusted `:reviewer-id` from `ctx`;
   - stored `:decision` is exactly `:unanswerable`; and
   - stored `:reason` equals the caller's verbatim reason, with no trim, normalization, or reinterpretation.
4. On an exact tuple, return data reconstructed only from that stored event:

   ```clojure
   {:decision-id (:decision-id stored)
    :run-id (:run-id stored)
    :question-id (:question-id stored)
    :reviewer (:reviewer stored)
    :decision (:decision stored)
    :reason (:reason stored)
    :decided-at (:decided-at stored)
    :answerable-by-landed-graph false
    :replayed? true
    :events []}
   ```

   Do not call `:ontology-review-authorized?`, the decision clock, the before-append seam, or the event store's append
   path. Do not emit an appendable event or CAS clause. Preserve the complete tenant log and every live, list,
   run-nested, and rebuilt Question view byte-for-value.
5. If the identity is absent, enter the existing first-write Record flow with its current ordering, trusted
   authorization, guards, server clock, exact event/body/tags, result, tenant-scoped v3 CAS coordinate, and public
   projections unchanged.
6. If one existing identity does not match the complete tuple, retain fail-closed conflict behavior. That behavior
   is required to keep this branch safe, but its exact anomaly/message and changed-tuple semantics belong to the
   next slice and receive no DET216 credit.
7. A trusted reviewer is part of the replay trigger. `nil` or a different trusted reviewer is not exact replay.
   DET216 does not pin the precise anomaly or routing for a missing reviewer, so do not add an assertion or special
   contract for it in this slice. It does pin that the mutable authorization callback is never invoked for an exact
   replay.

## TDD cycles — one vertical cycle at a time

1. Reproduce the frozen RED without editing the tracer:

   ```bash
   clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9d-review-exact-replay-regression-test)(clojure.test/run-tests 'ai.obney.orc.ontology.ev9d-review-exact-replay-regression-test)(shutdown-agents)"
   ```

   Require `1 / 21`, `17 pass / 4 fail / 0 errors`, and the frozen test hash.
2. Add only the tenant-scoped exact-one raw ReviewDecision lookup and pure stored-tuple comparison ahead of the
   Record flow. Route duplicate identity facts and a single mismatching identity to conflict without consulting
   authorization, clock, or append. Rerun DET216; do not alter its oracle.
3. Add the smallest exact replay return from stored fields with `:answerable-by-landed-graph false`,
   `:replayed? true`, and `:events []`. Rerun DET216 to `1 / 21` GREEN, then rerun in a fresh JVM.
4. Prove the exact branch does not call mutable effects by temporarily replacing authorization, clock, and
   before-append capabilities with throwing/counting seams after the first write. The exact retry must still return
   stored data and the complete event/projection snapshot must remain unchanged. Keep durable coverage only if it
   strengthens the existing public contract without changing the frozen generated test; otherwise delete the probe.
5. Reversibly disable only the new exact-tuple predicate or replay branch. DET216 must return to the accepted four
   failures while first-write assertions remain green. Restore production byte-for-byte except for the intended
   implementation and rerun GREEN.
6. Rerun the bounded Review surface DET-E2E-208 through DET-E2E-216 explicitly. Confirm the six first-write guards,
   exact entity creation, tenant-wide identity uniqueness, public projections, and first-write CAS behavior remain
   unchanged. Do not run the forbidden stale `ev9a_run_owned_question_catalog_contract_test.clj` or any structural
   superset containing it.
7. Run `allium check specs`, `allium analyse specs`, `/weed` in check mode, `git diff --check`, hashes, and a scoped
   JVM audit. Compare exact warning-bearing diagnostic counts with `specs/COVERAGE.md`; never describe the baseline
   as clean merely because it has zero errors/findings.
8. Stop and report. Leave DET216 unchecked and accounting at `1 obligation, 0 covered, 1 uncovered` for fresh
   main-thread `/inspect-orc`.

## Do NOT touch

- Do not edit or weaken DET216 or another generated test. Do not edit `specs/*.allium`, the checklist, COVERAGE,
  issues, prior handoffs, or other documentation during implementation.
- Do not change command/event schemas, the public wrapper or command keyword, the immutable event body/tags, the
  ReviewDecision reducer, Question projection, read-model version, or existing first-write result/CAS behavior.
- Do not create a replay event, projection, timestamp, authorization decision, or append. Do not use the current
  mutable Question answerability as replay authority.
- Do not accept caller-supplied reviewer, decision, time, answerability, ontology, event metadata, or tags. Reviewer
  remains trusted context; decision remains exactly `unanswerable`.
- Do not implement or claim changed-tuple replay rejection, concurrent identical/conflicting delivery, the Review
  identity invariant, automatic-Close behavior, or any post-close Start/Evaluate/Close fence. They are separate
  obligations. The necessary mismatch conflict and duplicate fail-closed branch receive no credit here.
- Do not add generated mocks, stubs, TODOs, skeletons, reflection, dynamic resolution, fallbacks, placeholders,
  sentinels, generic message matching, sleeps, timestamp ordering, tenantless reads, in-process locking as authority,
  bare appends, or test-only production branches.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or a structural superset containing it.
- Do not commit, stage, deploy, clean, remove, or revert unrelated dirty files.

## Orchestrator live QA and adversarial inspection

Fresh `/inspect-orc` will re-read the implementation and frozen test, rerun DET216 twice in fresh JVMs, and verify
the exact-one tenant-scoped raw-event lookup occurs before run/Question/auth/failure/clock/append behavior. It will
make the mutable authorization, clock, and append seams hostile after the first write; exact replay must still return
the stored body with `:replayed? true` and `:events []`. It will compare the complete raw Grain log and live,
list, run-nested, and rebuilt Question/ReviewDecision projections before and after replay, exercise duplicate and
mismatching identity fail-closed paths without awarding their future obligations, mutation-test only the replay
branch, and rerun the bounded DET208–216 Review surface. It will run `/weed`, compare Allium diagnostics with the
warning-bearing COVERAGE baseline, check patch hygiene and hashes, and verify zero orphan JVMs.

No browser, model, network, or hardware path applies to this library-only event-store slice. The live QA boundary is
real in-memory Grain v3 with public command dispatch, immutable event readback, and projection rebuild. Postgres
compatibility comes from preserving the tenant-scoped v3 event-store protocol and append/CAS contract; this slice
does not claim a live Postgres execution.

## Dependency rule

The changed-tuple conflict, concurrent-delivery, Review identity-invariant, and post-close-fence handoffs must be
written only after this exact replay implementation lands and passes fresh `/inspect-orc`, using its real raw-event
lookup, exact-tuple predicate, conflict routing, and public replay result. If a later handoff needs an earlier
subagent's real produced API, do not pre-write it; craft it only after the blocker lands and is inspected from the
actual signatures.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Repository extension: use `/inspect-orc`; independently compare `allium check` and `allium analyse` with
`specs/COVERAGE.md`; run `/weed` in check mode; preserve the report's `1 obligation, M covered, K uncovered` line
with a reason for every uncovered obligation and every generated mock, stub, TODO, or skeleton; confirm no generated
test or `specs/*.allium` file changed after the accepted RED.
