# EV-9D authorized Question Review success handoff

**Scope:** implement only DET-E2E-208's first behavioral vertical tracer: one exactly authorized human reviewer records
one immutable `unanswerable` decision for an open run-owned Question with no Evaluation, Producer catalog, or Producer,
and that decision projects the Question's optional answerability field to `false`.

This fresh-context brief was written only after cycle zero landed the real public wrapper and fresh `/inspect-orc`
accepted the unchanged assertion-level RED. It is the repository's custom per-slice implementation handoff, not the
vendored whole-conversation `handoff` skill.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and `docs/ORC-PRINCIPLES.md`.
2. `specs/ontology.allium`: surface `EvolutionCompetencyQuestionReview`, entity
   `CompetencyQuestionReviewDecision`, rule `RecordCompetencyQuestionUnanswerableReviewDecision`, and rule
   `ReplayCompetencyQuestionUnanswerableReviewDecision`. The replay rule is context for identity boundaries only; it
   is not implemented or credited in this slice.
3. `docs/build-timeline/issues/ontology-evolution-contract/EV-9D-authorized-question-review-closure.md`.
4. `components/ontology/test/ai/obney/orc/ontology/ev9d_authorized_question_review_success_regression_test.clj`.
5. `components/ontology/src/ai/obney/orc/ontology/interface.clj`: `process-ontology-command`,
   `declare-competency-question-unanswerable!`, and the neighboring automatic-Close wrapper.
6. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`: `tenant-scoped?`, `nonblank?`, `anomaly`,
   `now-str`, the existing EV-8 authorization-capability calling convention, and
   `close-unanswerable-competency-question`. Reuse conventions, not EV-8 Review cases or facts.
7. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`: the closed CQ command/event schemas and
   their `defschemas` registries.
8. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`: `question-evidence-events`,
   `question-evidence*`, `evolution-question-evidence`, and `get-evolver-run`'s live Question nesting.
9. The independently accepted EV-9C Close surface, especially DET-E2E-196, DET-E2E-202, DET-E2E-204, and
   DET-E2E-207. They establish the real Question projection, claimed-Producer semantics, attributed system-failure
   semantics, immutable event-store snapshot/CAS conventions, and `answerable-by-landed-graph=false` projection.

## Accepted assertion RED and frozen inputs

- DET-E2E-208 SHA-256:
  `86eae80324cba64110f02f7f2bfb4f209b2d46d0c0b5ce7c03eda644c89170a6`.
- Cycle-zero `interface.clj` SHA-256:
  `2f24e1b8122458e3116966c598a973c437522d14304e3be910c37baa6bdf39ff`.
- Current production context hashes:
  - `core/commands.clj`: `bb46e3523f44085b6e627d04e77aa83ba5c5ffa3c30558b5dceff2db91ef1cef`
  - `core/read_models.clj`: `1191b734e67ac2a780c895aa1c8d540299f9de479edd90899f128e514f0c0eaf`
  - `interface/schemas.clj`: `cb3d4db4491dae70fa402cc1d68c51cce40e76db99d2819cc51bfbaa3dba10f0`
  - `specs/ontology.allium`: `77acc279f3b307fe25dcf55f65988ecddec2050a906bb47dc0b64d40dc6c07a6`
- Independently accepted result:
  `1 test / 36 assertions / 20 pass / 16 fail / 0 errors`.
- The tenantless invocation is exact `::anom/forbidden`. The unauthorized tenantful invocation is also exact
  `::anom/forbidden` and appends nothing. The authorized invocation reaches the real Grain router and returns
  `::anom/not-found` with `"Unknown Command"`; every failure is the absent command/event/result/projection behavior,
  not fixture or wrapper failure.
- The public request contains exactly `:command/id`, `:run-id`, `:question-id`, and `:reason`. The wrapper forwards to
  the real command keyword `:ontology/declare-competency-question-unanswerable`.
- The expected event keyword is exactly
  `:ontology/competency-question-unanswerable-review-decision-recorded`.
- Zero current behavioral credit: `6 obligations, 0 covered, 6 uncovered`:
  - `surface-actor.EvolutionCompetencyQuestionReview`
  - `surface-provides.EvolutionCompetencyQuestionReview`
  - `surface-exposure.EvolutionCompetencyQuestionReview`
  - `entity-relationship.CompetencyQuestion.review_decisions`
  - `entity-fields.CompetencyQuestionReviewDecision`
  - `rule-success.RecordCompetencyQuestionUnanswerableReviewDecision`
- Harness trap: the focused `clojure.test/run-tests` expression can exit zero while assertions fail. Judge the
  printed test summary, not the shell status alone.

## Exact change

1. Preserve the landed `declare-competency-question-unanswerable!` wrapper and its exact public signature. Register a
   closed command schema for `:ontology/declare-competency-question-unanswerable` containing only Grain command
   metadata plus caller-owned `:run-id`, `:question-id`, and nonblank `:reason`. The caller's `:command/id` is the
   immutable `decision-id`.
2. Add one normal Grain command using the real macro/signature:
   `defcommand :ontology declare-competency-question-unanswerable`, with explicit
   `{:authorized? tenant-scoped?}`. Derive `reviewer-id` only from trusted `ctx`, and invoke the existing injected
   `:ontology-review-authorized?` capability with exactly:
   `{:tenant-id tenant-id, :reviewer-id reviewer-id, :ontology-id ontology-id, :run-id run-id,
   :question-id question-id, :action :ontology/declare-competency-question-unanswerable}`. Missing capability,
   missing reviewer, false authorization, or a non-true capability result is forbidden.
3. Resolve the exact owning Evolution run and its run-scoped Question from durable tenant state. Require the Question
   to belong to that run, the reason to be nonblank, no Question-attributed system failure, no `:claimed` Producer
   anywhere on that Question, `:answerable-by-landed-graph` not already false, and no prior ReviewDecision with that
   decision identity. The empty-Producer case is lawful: do not require an Evaluation, catalog, Producer,
   Intervention, automatic-Close account, or exhaustion proof. These necessary fail-closed checks do not earn their
   separate failure/replay obligations in this success slice.
4. Derive all outcome fields on the server. `:decision` is exactly `:unanswerable`; `:reviewer` comes from trusted
   context; `:decided-at` comes from injected `:ontology/question-review-now` with a real production-time default;
   `:answerable-by-landed-graph` is exactly false; ontology and event metadata come from durable ownership and Grain.
   The caller must not supply reviewer/reviewer-id, decision/action, decided-at/time, answerability, ontology, event,
   or tags.
5. Register the closed event schema and emit exactly one event-store-v3 appendable event via `->event`:
   `:ontology/competency-question-unanswerable-review-decision-recorded`, with exactly body fields
   `:decision-id`, `:run-id`, `:ontology-id`, `:question-id`, `:reviewer`, `:decision`, `:reason`, `:decided-at`, and
   `:answerable-by-landed-graph`. Grain assigns UUIDv7 `:event/id` and `:event/timestamp` atomically on append. Tag the
   event with exactly the established identities: ontology, Evolution run, competency Question,
   competency-Question ReviewDecision, ontology reviewer, and command/decision identity. Every direct v3 read and
   append/CAS scope must include `:tenant-id`; never bare-append.
6. Return exact result keys `:decision-id`, `:run-id`, `:question-id`, `:reviewer`, `:decision`, `:reason`,
   `:decided-at`, `:answerable-by-landed-graph`, `:replayed?`, and `:events`. This first creation returns
   `:replayed? false`, and its appendable returned event must correspond exactly to the event Grain stored, excluding
   only store-owned ID/timestamp in the test's established comparison.
7. Extend the Question evidence read model with this event. Initialize every derived Question with
   `:review-decisions []`; reduce the event into exactly one public ReviewDecision map with keys `:decision-id`,
   `:run`, `:question`, `:reviewer`, `:decision`, `:reason`, and `:decided-at`; and set only the exact Question's
   `:answerable-by-landed-graph` to false. Preserve every neighboring Question/run fact. Bump the persisted
   `:ontology/evolution-question-evidence` version because the event set and replay semantics change.
8. The same reducer is the single projection seam for the raw event replay, live Question query, and the full Question
   nested by `get-evolver-run`; do not create a second Review projection or special-case the run query. Returned,
   raw, live, nested, and replayed ReviewDecision/Question views must agree, while a Question with no Evaluation,
   catalog, or Producer remains valid.
9. Make selection and append one atomic tenant-scoped event-store-v3 decision using the repository's CAS pattern over
   the complete eligibility snapshot. Do not use an in-process lock as authority. This success tracer does not credit
   replay, conflict, concurrency, failure guards, or later-operation fences; subsequent slices will propagate those
   behaviors from the real landed event, reducer, and CAS signatures.

## TDD cycles — one vertical cycle at a time

1. Reproduce the unchanged accepted RED exactly:

   ```bash
   clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9d-authorized-question-review-success-regression-test)(clojure.test/run-tests 'ai.obney.orc.ontology.ev9d-authorized-question-review-success-regression-test)(shutdown-agents)"
   ```

   Require `1 / 36`, `20 pass / 16 fail / 0 errors`, the exact tenantful `Unknown Command`, and unchanged test hash.
2. Add only the closed command/event schemas and the authorized `defcommand` registration with durable run/Question
   lookup and exact trusted authorization request. Rerun DET208. It must remain a behavioral RED; do not fake an
   event, return shape, or projection.
3. Add the smallest server-derived successful command body, injected clock default, exact `->event` body/tags,
   result shape, and tenant-scoped eligibility CAS. Rerun DET208 and record which raw/result assertions turn green.
4. Add the one Question reducer, `:review-decisions []` initialization, and read-model version bump. Rerun DET208 to
   GREEN, then rerun it from a fresh test context.
5. Reversibly remove only the new reducer method. DET208 must fail the live, nested, and replayed ReviewDecision and
   answerability assertions while the command result/raw event remains correct. Restore production byte-for-byte and
   rerun GREEN.
6. Re-run the accepted empty-Producer fixture and prove no Evaluation, catalog, Producer, Intervention, automatic
   Close, EV-8 Review case, or budget reservation was created or required. Preserve prior raw event IDs and all
   non-Question run fields exactly.
7. Run the focused EV-9C closure/claim/failure/invariant dependencies explicitly: DET-E2E-196, DET-E2E-202,
   DET-E2E-204, and DET-E2E-207, plus the focused Question replay/query surface. Never run the forbidden stale
   `ev9a_run_owned_question_catalog_contract_test.clj` or a structural superset.
8. Run `allium check specs`, `allium analyse specs`, `/weed` in check mode, `git diff --check`, exact hashes, and a
   scoped JVM audit. Compare the exact warning-bearing diagnostics with `specs/COVERAGE.md`; do not call the baseline
   clean merely because it has zero errors.
9. Stop and report. Leave DET208 unchecked and accounting at `6 obligations, 0 covered, 6 uncovered` for fresh
   main-thread `/inspect-orc`.

## Do NOT touch

- Do not edit or weaken DET208, any other generated test, `specs/*.allium`, the checklist, COVERAGE, issues, prior
  handoffs, or any documentation. This implementation slice changes production code only.
- Do not change the landed wrapper signature or public command/event keywords.
- Do not accept caller-supplied reviewer/reviewer-id, decision/action, decided-at/time, answerability, ontology,
  event metadata, or tags.
- Do not reuse, create, dismiss, resolve, or reinterpret an EV-8 Review case, Review hold, quarantine, correction, or
  failure waiver. CQ ReviewDecision is its own durable entity and surface.
- Do not require a nonempty Producer set or automatic-Close exhaustion. Empty Producer is explicitly lawful.
- Do not implement or claim the separate Record failure guards, replay success/failures, identity invariant,
  concurrency races, or post-close Start/Evaluate/Close fencing in this slice.
- Do not use reflection, dynamic resolution, fallbacks, placeholders, sentinels, generic message matching, sleeps,
  timestamps for causal ordering, tenantless reads, in-process locking as cross-process authority, bare appends, or
  test-only production branches.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or any structural superset containing it.
- Do not commit, stage, deploy, clean, remove, or revert unrelated dirty files.

## Orchestrator live QA and adversarial inspection

Fresh `/inspect-orc` will re-read the implementation, rerun DET208 twice, inspect the exact authorization request and
deny-by-default paths, read the event back from real in-memory Grain v3, compare its transaction/event tags/body with
the returned account, and rebuild the Question from the complete raw event log. It will compare live, run-nested, and
replayed Question/ReviewDecision projections, mutate the reducer, verify empty-Producer success, preserve every prior
fact and neighboring projection, exercise the eligibility CAS, rerun the explicitly safe EV-9C dependencies, compare
Allium diagnostics, run `/weed`, check patch hygiene, and verify zero orphan JVMs. No browser or hardware path applies
to this library-only event-store slice. Postgres compatibility is preserved by the tenant-scoped v3 protocol and
immutable append/CAS/replay contract; a live Postgres run is not claimed by the in-memory proof.

DET208 contains one known vacuous assertion hazard: when both the selected raw Review event and the returned event are
nil, their transformed values can compare equal. Inspection must add a temporary or durable independent exact-one
event/return attack that cannot pass with nil on either side, without editing, weakening, or replacing the generated
test. Report the probe and delete it if temporary.

## Dependency rule

The replay, conflict, race, failure-guard, and post-close fencing handoffs must be written only after this success
slice lands and passes fresh `/inspect-orc`, using the real produced command result, ReviewDecision event/projection,
selector reasons, and CAS signatures. EV-9I must likewise wait for the inspected real Review-decision API. Do not
pre-write downstream handoffs from anticipated signatures.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Repository extension: use `/inspect-orc`; independently compare `allium check` and `allium analyse` with
`specs/COVERAGE.md`; run `/weed` in check mode; preserve `6 obligations, M covered, K uncovered` with a reason for
every uncovered obligation and every generated mock, stub, TODO, or skeleton; confirm no generated test or
`specs/*.allium` file was changed after the accepted RED.
