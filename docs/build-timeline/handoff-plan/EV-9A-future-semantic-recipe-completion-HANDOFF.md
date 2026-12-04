# EV-9A future semantic-recipe completion handoff

**Scope:** implement DET-E2E-195, the opposite temporal-order tracer. A durable Intervention completion already exists;
when a later Evaluation records a byte-identical, integrity-valid `semantic-recipe-v1` Producer, the new Producer fact,
command result, live projection, and replay must all say `completed`. This handoff was written only after the tended
Allium contract and the strengthened RED passed independent `/inspect-orc`.

No new throwaway prototype is required for this slice. DET-E2E-194 already proved and inspected the exact semantic
body/integrity matcher, collision resistance, changed-input rejection, and lifecycle protection. DET-E2E-195 isolates
the remaining authoring order and its CAS fence against a concurrent completion.

## Read first, in order

1. `AGENTS.md` and `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`.
3. `docs/build-timeline/grill-sessions/ev9c-automatic-close-reachability-dossier.md`.
4. `specs/ontology.allium`: `CompetencyQuestionProducer`, `EvaluateCompetencyQuestion`,
   `CompleteCompetencyQuestionIntervention`, and `CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest`.
5. `components/ontology/test/ai/obney/orc/ontology/ev9a_future_semantic_recipe_completion_regression_test.clj`.
6. The five accepted DET-E2E-194 tests, especially
   `ev9b_intervention_complete_success_regression_test.clj` and
   `ev9b_semantic_recipe_lifecycle_cas_regression_test.clj`.
7. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`, lines defining
   `competency-question-producer-semantic-recipe-body` and the completion reducer.
8. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`, `with-semantic-recipe` and
   `reconcile-competency-question-evaluation`.
9. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`, the closed Producer-recorded schema.
10. `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`, DET-E2E-195; `specs/COVERAGE.md`; and the EV-9A issue.

## Accepted RED and frozen inputs

- Ratified ontology spec SHA-256:
  `84458d3ec612680dc11a04c031564c9052302abec1182bee4cfc687c27e493ee`.
- Independently repaired DET-E2E-195 SHA-256:
  `9c3f007d9dbc2240f22535edbebda8a781df883da1c6db2846c4b1b5a1bf06d5`.
- Checklist SHA-256:
  `2e1b5b608431c3cc811985a2c20665a466d4d4260024561dc108a468055d509b`.
- Coverage ledger SHA-256:
  `08a07a3176d6a4335fe812cab24f5c318dd30a82a44f9fedcadd02cdff119782`.
- EV-9A issue SHA-256:
  `91bc6beda3fc4db530c7fc42508f2e3c448dc4b9c3579ab26a7c2b2519f3bed2`.
- Pre-implementation production hashes:
  - `core/commands.clj`: `80a72699d618199fdb0be406f76fd6e12e4e50bf52896fdb07005ca4657f738d`
  - `core/read_models.clj`: `f81161f7a2b054ed4142ff3c4a147f6f306ff1f885973a731ad432fae9ac315e`
  - `interface/schemas.clj`: `e60ef245f8d0156f34c41103332d3f8adbacd4e91cc004630e9b7626702ffe6b`
  - `interface.clj`: `02347b784d64c7fba37b94c15b507dd3a65aff5945cb2da458d0103a2f13c2a4`
- Focused command:

  ```bash
  clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.ontology.ev9a-future-semantic-recipe-completion-regression-test) (let [r (clojure.test/run-tests 'ai.obney.orc.ontology.ev9a-future-semantic-recipe-completion-regression-test)] (shutdown-agents) (System/exit (if (clojure.test/successful? r) 0 1)))"
  ```

- Independently reproduced three times after oracle repair:
  `1 test / 69 assertions / 65 pass / 4 fail / 0 errors`.
- The four failures are exactly the future exact Producer status in the public command result, immutable raw Producer
  fact, live projection, and reducer replay: `available` instead of `completed`.
- The other 65 assertions prove completion precedes the future Producer by stream position and UUIDv7 ordering; the
  exact future recipe has distinct Evaluation/catalog/Producer identities and `input-digest`; version/body/digest/bytes
  match independently; changed-gap and three nonmatching future recipes stay available; historical completed Producers
  remain completed. Claimed/failed preservation remains companion-covered by the accepted DET-E2E-194 matrix.
- Root cause is confirmed: `commands.clj` authors and returns `:available` unconditionally, and the closed event schema
  accepts only `:available`.
- Accounting before implementation: EV-9A `38 obligations, 36 covered, 2 uncovered`; EV-9 aggregate `109/67/42`.

## Exact change

1. Refactor the already-inspected semantic recipe logic into one shared pure comparison surface in `read_models.clj`.
   Both the completion reducer and Evaluation authoring must use the same rules: explicit version equality; independent
   reconstruction from each Producer's exact frozen frontier; each stored digest must match its own reconstructed body;
   digest equality; exact body equality; and exact canonical byte equality. Preserve fail-closed exact-one evaluation
   and frontier resolution. Do not introduce a second, weaker command-only matcher.
2. Add a pure helper that determines whether a newly authored candidate plus its new frozen frontier has an earlier
   `completed` semantic equivalent in the same run-owned Question. It may return true when any integrity-valid completed
   occurrence matches exactly. It must ignore evaluation/catalog/Producer IDs, timestamps, traces, cutoff/frontier IDs,
   lifecycle/result fields, and evaluation-bound `input-digest`, exactly as the ratified recipe requires.
3. In `reconcile-competency-question-evaluation`, compute semantic fields exactly as today, then determine each Producer
   event's status from the Question's already-durable completion-derived state and the new frozen frontier:
   `completed` only for an exact match, otherwise `available`. Author that status in the immutable Producer event and
   return the event's actual status in `:producer-catalog :producers`; do not hardcode the command-result status.
4. Expand the closed `:ontology/competency-question-producer-recorded` schema status to exactly
   `[:enum :available :completed]`. Do not permit `claimed`, `failed`, or arbitrary keywords at Producer-recording time.
5. Preserve event-order correctness under concurrency. Include
   `:ontology/competency-question-intervention-completed` in the Evaluation command's initial/CAS snapshot and compare a
   run-and-Question-scoped completion-event fingerprint between decision and append. Add an injected pre-append
   capability seam, defaulting to a no-op, only if needed to prove the fence. If a completion lands after the status
   decision but before append, the stale Evaluation append must lose CAS rather than recording `available` after that
   completion. Conversely, a completion appended after the Producer is handled by the existing DET-E2E-194 reducer.
6. Preserve the existing Producer identity, catalog membership, `input-digest`, semantic recipe body/digest, catalog
   `result-digest`, exclusions, and replay/idempotency behavior. Status is derived after catalog candidate validation;
   do not make completion state part of candidate identity or policy output.
7. Keep the Intervention completion event as the sole durable domain cause. The later Producer fact may snapshot the
   derived `completed` status, but do not emit a new carry-forward event, rewrite historical/Postgres events, consult a
   mutable current ledger, or infer completion from digest equality alone.
8. Do not bump the Question evidence read-model version merely for the new raw Producer status: the existing reducer
   already projects the event status. Bump only if inspection finds an actual persisted projection-shape/semantics
   change requiring rebuild, and report the evidence.

## TDD cycles

1. Reproduce the accepted `65 pass / 4 fail / 0 error` RED with the unchanged test and confirm all four failures remain
   the same status gap.
2. Expand only the closed event schema and shared exact matcher; rerun. The RED may remain four failures, but no existing
   DET-E2E-194 semantic safeguard may regress.
3. Derive the future Producer event status and return that exact event status in command data. Rerun to `1/69` GREEN,
   then rerun from a fresh test context.
4. Run the full five-test DET-E2E-194 matrix. It must remain `5/338` GREEN, proving later-on-completion behavior,
   frozen-ledger resolution, collision rejection, changed-input rejection, and claimed/failed preservation.
5. Run a reversible negative mutation that removes exact body/byte comparison from the shared matcher. The changed-gap or
   collision controls must detect false inheritance; restore production byte-for-byte and rerun GREEN.
6. Exercise the completion/Evaluation race through the injected pre-append seam. A completion inserted after the stale
   status decision must make the Evaluation CAS fail with no Producer append; a fresh retry must author `completed`.
   Keep this as a temporary inspector probe unless the main thread separately propagates it into a durable test.
7. Run safe Producer-field, Evaluation-authorization, frontier, and explicitly enumerated EV-9A/EV-9B regressions, never
   the forbidden stale catalog namespace or a structural superset.
8. Run `allium check specs`, `allium analyse specs`, `/weed` in check mode, `git diff --check`, and a scoped JVM audit.
9. Stop and report. Leave DET-E2E-195 unchecked and EV-9A accounting unchanged for main-thread `/inspect-orc`; only the
   independent inspection may accept closure of the two named obligations.

## Do NOT touch

- Do not edit or weaken the accepted DET-E2E-195 test, DET-E2E-194 tests, `specs/*.allium`, checklist, issues, or COVERAGE.
- Do not redefine/remove `input-digest`, semantic recipe fields, Producer identity, catalog membership, policy expansion,
  exclusions, frontier admission, or `result-digest` semantics.
- Do not make digest equality sufficient; do not consult mutable ledger state or reconstruct from current inputs.
- Do not overwrite historical `claimed`, `failed`, or `completed` occurrences.
- Do not implement automatic Question Close, Review closure, or unrelated EV-9C behavior.
- Do not add a carry-forward event, bare append, compatibility output, historical-event rewrite, or Postgres-specific
  branch. Continue using Grain's tenant-scoped v3 protocol.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or any structural superset containing it.
- Do not commit, stage, deploy, or clean unrelated dirty files.

## Live QA owned by the orchestrator

The main thread will run `/inspect-orc` to rerun DET-E2E-195 twice; inspect raw facts, command result, live projection,
and replay; recompute both semantic bodies/digests/bytes independently; attack digest-only and changed-input matching;
rerun the full DET-E2E-194 matrix; verify the completion/Evaluation CAS race and fresh retry; confirm the completion fact
remains the sole cause; compare exact Allium baselines; run `/weed`; check patch hygiene; and verify zero orphan ORC JVMs.
No browser or hardware path applies. The active test store is Grain's real in-memory v3 adapter; Postgres compatibility
is preserved through the same tenant-scoped immutable append/CAS/replay protocol, not claimed from a live Postgres run.

## Dependency rule

This handoff uses the actual inspected DET-E2E-194 implementation and independently accepted DET-E2E-195 RED.
Automatic Close and any later handoff must wait until DET-E2E-195 lands and passes fresh `/inspect-orc`; write that later
handoff from the real authoring/matcher/CAS signatures, not from this proposed design.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Repository extension: use `/inspect-orc`; independently compare exact Allium diagnostics with `specs/COVERAGE.md`; run
`/weed` in check mode; preserve the exact `N obligations, M covered, K uncovered` line with reasons; report every
generated mock, stub, TODO, or skeleton; confirm no generated test or spec was edited after the accepted RED.
