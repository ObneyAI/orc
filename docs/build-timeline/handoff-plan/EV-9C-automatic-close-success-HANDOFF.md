# EV-9C automatic Close success handoff

**Scope:** implement DET-E2E-196's first behavioral vertical slice: one completed no-growth/no-improvement Intervention
whose exact resulting Evaluation remains latest and honestly exhausted records one immutable unanswerability account and
projects the open Question's optional answerability field to `false`.

The reachability prototype was already independently accepted and deleted, and DET-E2E-194/195 now provide both real
semantic completion orders. No new throwaway prototype is needed. This brief was written only after cycle zero landed
the real public wrapper and fresh `/inspect-orc` accepted the unchanged assertion RED.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and `docs/ORC-PRINCIPLES.md`.
2. `specs/ontology.allium`, rule `CloseUnanswerableQuestion` and invariant
   `CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest`.
3. `docs/build-timeline/issues/ontology-evolution-contract/EV-9C-producer-exhaustion-and-automatic-close.md`.
4. `docs/build-timeline/grill-sessions/ev9c-automatic-close-reachability-dossier.md`.
5. `components/ontology/test/ai/obney/orc/ontology/ev9c_automatic_close_success_regression_test.clj`.
6. The accepted DET-E2E-194 five-test matrix and DET-E2E-195 future-order tracer.
7. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`: Intervention completion snapshot, pure selector,
   `completion-coordinate`, and Complete command.
8. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`: Question evidence event set/reducers/version.
9. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`: CQ events and command schemas.
10. `components/ontology/src/ai/obney/orc/ontology/interface.clj`: landed Close wrapper.

## Accepted assertion RED and frozen inputs

- DET-E2E-196 SHA-256:
  `00c0578e708d4ea94e448aea0af0eddfd8a769549b7878c94754df9a52692bf2`.
- Checklist SHA-256:
  `15e4f07c0b03d812ad1a02bf9030d5d6c366410e49a46adddb5e9ce87648d5a0`.
- Ontology spec SHA-256:
  `84458d3ec612680dc11a04c031564c9052302abec1182bee4cfc687c27e493ee`.
- Pre-behavior production hashes:
  - `core/commands.clj`: `fca84991390a127064a20e1bba3a959c92254b377a2375cb3945939cf4ca3d4d`
  - `core/read_models.clj`: `d9f78ea6aea1bcb60e2a37533db6a29d135cb87091bd3bbf0143a8db38e4c735`
  - `interface/schemas.clj`: `c9db7d6b68fae53767cb786a242811bb230aedf89b246730028b72e8f5a572f8`
  - `interface.clj`: `62dd5b6089f12c41e37bc69ec704494fb4cb9b7b3a987680f3be74665cbaf707`
- Independently reproduced twice:
  `1 test / 76 assertions / 62 pass / 14 fail / 0 errors`.
- Tenantful result is exactly `::anom/not-found`, message `Unknown Command`.
- The first 56 assertions prove the real four-Intervention public ORC/Grain setup before any Close assertion; later
  green assertions prove the unknown command mutates no durable or public neighbor state. All 14 failures are the
  missing command/event/result/live/replay account, not fixture failure.
- Tenantless invocation returns exact forbidden without dispatch.
- Zero current credit: DET196 `2 obligations, 0 covered, 2 uncovered`; EV-9C `18 / 4 / 14`.

## Exact change

1. Register closed command schema `:ontology/close-unanswerable-competency-question` with only Grain command metadata
   plus caller-owned `:run-id`, `:question-id`, and `:intervention-id`. Preserve the landed public wrapper unchanged.
2. Register closed event schema `:ontology/competency-question-unanswerable-recorded` with exactly event metadata and
   server-derived `:run-id`, `:ontology-id`, `:question-id`, `:intervention-id`, `:resulting-evaluation-id`, and
   `:answerable-by-landed-graph [:= false]`. Do not invent a domain `closed-at`; Grain owns event ID/timestamp.
3. Add one pure, fail-closed Close decision over the public run-owned Question plus one immutable tenant snapshot. It
   must select exactly one requested Intervention and exactly one durable completion fact, then require every Allium
   precondition:
   - Question and Intervention belong to the requested run/Question;
   - the Intervention is completed and its raw completion fact agrees;
   - `new-distinct-concepts` is exactly zero;
   - the verdict did not improve. Match the established CQ-loop semantics: fail/unknown are both gaps, so improvement
     is exactly a baseline non-pass becoming pass; equality and regression are not improvement;
   - the completion fact's unique `resulting-evaluation-id` names the exact latest Question Evaluation and is causally
     bound to the Intervention focal;
   - no Producer anywhere on the Question is `claimed`;
   - the latest Evaluation has a nonempty, unique, internally consistent frozen Producer/catalog set and every member
     is `completed`; exclusions do not count as exhausted Producers;
   - no exact Question-attributed system failure exists. Reuse the durable exact-lineage semantics already used by
     Complete; foreign/sibling failures are not Question system failure, while ambiguous attribution fails closed;
   - no unresolved intake and no unrecovered intake failure at or before the Intervention focal cutoff. Use immutable
     event order/lineage and the existing intake/frontier semantics; do not query a mutable current source or let a
     post-cutoff occurrence poison the decision;
   - the Question is not already false/closed.
   Return one explicit internal reason for each rejection, but do not award those guards coverage in this success slice.
4. On success emit exactly one `:ontology/competency-question-unanswerable-recorded` appendable event with tags for
   ontology, run, Question, Intervention, resulting Evaluation, and command. Return exact result keys
   `:run-id`, `:question-id`, `:intervention-id`, `:resulting-evaluation-id`,
   `:answerable-by-landed-graph false`, and `:events` from the existing public command path.
5. Add the event to Question evidence and a reducer that changes only the exact Question's
   `:answerable-by-landed-graph` to false. Preserve every Evaluation/catalog/Producer/Intervention fact. Bump
   `:ontology/evolution-question-evidence` from version 8 to 9 because persisted projections must rebuild for the new
   event semantics.
6. Make replay and duplication exact and immutable. At most one automatic-close account may exist per run/Question.
   An exact replay of the same command/Question/Intervention returns the existing server-derived account with no new
   event; conflicting command identity or a different Intervention cannot create another account.
7. Fence every decision input with Grain CAS. Build an automatic-close snapshot from the Question evidence events plus
   the exact run-owned ticks, ExecutionFailures, accepted contributions, Producer-input intake failure/recovery facts,
   and existing Close accounts. Reuse/refactor the existing run-scoped `completion-coordinate` rather than inventing a
   timestamp fence. A new Evaluation/catalog/Producer, Start/claim, Complete, Producer failure, attributable system
   failure, relevant intake fact/recovery, run terminal, or competing Close between decision and append must make the
   stale append lose CAS with no partial fact. Add injected `:ontology/before-unanswerable-close-append!`, default no-op,
   for deterministic race proof.
8. Keep this an explicit authorized command invoked through the public wrapper. Do not add a processor, timer, bare
   append, automatic Review decision, run termination, or caller-authored closure fields in this slice.

## TDD cycles

1. Reproduce exact `1/76`, `62 pass / 14 fail / 0 error` with unchanged production/test.
2. Add closed command/event schemas and the event reducer/version bump. Rerun: the test must remain a behavioral RED;
   do not fake a success event without the real selector.
3. Add the pure selector, command, exact result/event tags/body, and CAS coordinate. Rerun DET196 to `1/76` GREEN,
   then rerun from a fresh test context.
4. Re-run DET-E2E-194 `5/338`, DET-E2E-195 `1/69`, Complete-success, RecordFailure success, and focused Question replay.
5. Reversibly remove the Close reducer update; DET196 must fail only returned/raw versus live/replay false agreement and
   projection immutability assertions. Restore byte-for-byte and rerun GREEN.
6. Run a temporary public race probe through the injected seam: append a new authorized resulting Evaluation after a
   stale successful decision. The Close must return exact CAS conflict with zero Close event; a fresh invocation must
   re-evaluate the new latest catalog rather than close stale evidence. Also prove an unrelated run/Question event does
   not cause a semantic false close. Delete the temporary probe after recording proof.
7. Probe exact duplicate/replay: same command produces no second fact; a different command/Intervention cannot append a
   second account. These are not durable failure-guard credit until propagated separately.
8. Run safe explicitly enumerated EV-9A/EV-9B/EV-9C dependencies without the forbidden stale catalog namespace or a
   structural superset. Run Allium check/analyse, `/weed`, `git diff --check`, and scoped JVM audit.
9. Stop and report. Leave DET196 unchecked and accounting unchanged for fresh main-thread `/inspect-orc`.

## Do NOT touch

- Do not edit/weaken DET196, DET194/195 tests, checklist, COVERAGE, issues, dossier, handoffs, or `specs/*.allium`.
- Do not implement or claim the twelve Close failure obligations or the whole frozen/exhaustion invariant from one
  success fixture; their subsequent slices must mutate one precondition at a time.
- Do not treat exclusions, budget exhaustion, Producer failure, or digest equality as domain unanswerability.
- Do not use latest ontology-wide CQ state, total graph growth, timestamps, mutable ledger reads, sleeps, reflection,
  bare appends, a processor, or a mock Close event.
- Do not implement EV-9D human Review closure, run terminal behavior, or automatic Close scheduling/orchestration.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or a structural superset.
- Do not commit, stage, deploy, or clean unrelated dirty files.

## Orchestrator live QA

Fresh `/inspect-orc` will rerun DET196 twice; inspect command authorization/schema, raw event/tx/result, live projection
and full replay; independently reconstruct all exact Close preconditions; mutate the reducer; drive the CAS/latest race;
attack duplicate closure and false exhaustion; rerun DET194/195 and safe dependencies; compare exact warning-bearing
Allium baselines; run `/weed`; check patch hygiene and zero orphan JVMs. No browser/device path applies. The test uses
Grain's real in-memory v3 store; Postgres compatibility is preserved via tenant-scoped immutable append/CAS/replay, not
claimed from a live Postgres run.

## Dependency rule

Failure-guard and exhaustion-invariant handoffs must be written only after this success command/event/reducer passes
fresh inspection, using the real landed selector reasons and snapshot/CAS signatures. EV-9D waits for accepted Close.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Repository extension: use `/inspect-orc`; compare exact warning-bearing Allium baselines; run `/weed`; preserve exact
obligation accounting with reasons; report every mock/stub/TODO/skeleton; confirm no generated test/spec was changed.
