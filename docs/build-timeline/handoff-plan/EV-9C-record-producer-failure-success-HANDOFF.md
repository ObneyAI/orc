# EV-9C Record Producer failure-success implementation handoff

**Scope:** implement only `rule-success.RecordCompetencyQuestionProducerFailure` from its independently accepted
assertion-level RED. This is a fresh-context, just-in-time implementation brief written after EV-9B Complete and the
EV-9C cycle-zero public surface passed independent `/inspect-orc`.

## Read first, in order

1. `AGENTS.md` and `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`.
3. `specs/ontology.allium`: `RecordCompetencyQuestionProducerFailure` and its three failure rules.
4. `docs/build-timeline/issues/ontology-evolution-contract/EV-9C-producer-exhaustion-and-automatic-close.md`.
5. `components/ontology/test/ai/obney/orc/ontology/ev9c_record_competency_question_producer_failure_success_regression_test.clj`.
6. The accepted EV-9B Start/Complete handlers and Question projection in `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`
   and `core/read_models.clj`, then the command/event registries in `interface/schemas.clj` and the public adapter in
   `interface.clj`.
7. The EV-7 `:ontology/execution-failure-recorded` command, event schema, and projection seams. Reuse their real
   identities and tenant-scoped v3 reads; do not reconstruct failure truth from ORC return values.

## Accepted RED and frozen inputs

- Generated tracer SHA-256:
  `c430deb0561700074ee35b216f908d52b0eb671d34210bb52141831195c148d6`.
- Unchecked checklist item: `DET-E2E-188` in `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`.
- Accepted cycle-zero production hashes:
  - `interface.clj`: `ec7c4fb468108a4401a1e4eb25a47b8d325aa79c1bed8752b4979ee9dc59f668`
  - `interface/schemas.clj`: `b609179455803453338d4a59f5af76b5beec85675e65a81f9596fc061598b103`
  - `core/commands.clj`: `f210ce390a4e1561158d2fe15f92cebd4b7985967ecc6032225dffc81a062a6b`
  - `core/read_models.clj`: `0ba7a9fce212ea90155f79b06737af609aa06633d4d1ad857f5acbe569aa9ce9`
  - `specs/ontology.allium`: `fd06cbb33d23c275a3c750f366d31ab35040356ca09549cc7e0355554b4d0b40`
- Focused command:

  ```bash
  clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test)(clojure.test/run-tests 'ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test)(shutdown-agents)"
  ```

- Accepted result: `1 test / 47 assertions`, `36 pass / 11 fail / 0 errors`. Every failure is after the behavioral
  RED marker. The first failure receives `:cognitect.anomalies/not-found` with `"Unknown Command"` from the real
  Grain command router instead of a successful result. The preceding public EV-9B Start, failed ORC focal execution,
  and EV-7 durable ExecutionFailure assertions all pass.
- Harness trap: this `clojure.test/run-tests` expression exits zero even when assertions fail. Judge the summary,
  never the shell exit alone.
- Cycle zero already landed the permanent closed command schema and tenant-denying public adapter. Do not redo,
  replace, widen, or bypass them.
- Current accounting is `23 obligations, 0 covered, 23 uncovered`. Surface presence earns no behavioral credit.

## Exact change

Implement the normal authorized Grain command for
`:ontology/record-competency-question-producer-failure`. It must derive eligibility from tenant-scoped durable facts
and the public Question projection, then emit exactly one appendable
`:ontology/competency-question-producer-failed` event. The event-store assigns UUIDv7 identity and timestamp.

The command must establish one exact owning tuple: run, Question, claimed Producer, its incomplete Intervention, the
Intervention focal trace, and the named durable EV-7 ExecutionFailure. The failure must belong to the same run and be
at or strictly below that exact focal trace using unambiguous durable tick ancestry. On success, return the run,
Question, Producer, Intervention, and failure identities and the exact landed event; project the Producer status to
`:failed` in every public Question navigation while preserving all frozen Producer fields and leaving the
Intervention, reservation, ORC trace, and ExecutionFailure unchanged.

Register the event schema and add it to the existing Question evidence read model. Use `event-store-v3/->event`, an
explicit `:authorized?` predicate, `:tenant-id` on every direct v3 read, and exact event tags for ontology, run,
Question, Producer, Intervention, ExecutionFailure, focal tick, and command. If a concurrent fact can invalidate the
success decision, use the repository's event-store CAS pattern over the complete eligibility coordinate rather than
an in-process assumption.

## TDD cycles

1. Re-run the unchanged tracer and preserve the accepted `36/11/0` assertion RED.
2. Add the event schema and the smallest authorized command handler that validates the exact durable ownership and
   lineage tuple and emits one event. Re-run; observe which assertions become green.
3. Add the Question projection reducer for available/claimed/completed-style Producer occurrences, changing only the
   exact Producer to `:failed`. Re-run to GREEN.
4. Refactor only after GREEN. Re-run DET188 twice, then run the safe EV-9B plus EV-9C aggregate selected explicitly by
   namespace—never the forbidden stale EV-9A contract or its structural supersets.
5. Run `allium check specs`, `allium analyse specs`, `/weed` in check mode, and `git diff --check`. Compare diagnostics
   with the recorded warning-bearing baseline; do not call it clean.
6. Stop and report. Leave DET188 unchecked and do not update coverage accounting; the main-thread `/inspect-orc`
   pass owns acceptance and closure.

## Do NOT touch

- Do not edit or weaken the generated DET188 tracer, `specs/*.allium`, EV-9B tests, or the cycle-zero public signature.
- Do not implement Refuse, RecordFailure failures `.1`–`.3`, replay semantics not required by this success rule,
  automatic close, Review closure, or EV-9B Complete failure `.2`.
- Do not use reflection, fallbacks, sentinels, bare event appends, caller-authored failure facts, sleeps, timestamps
  for ordering, tenantless storage, or test-only production branches.
- Do not commit, stage, deploy, or clean unrelated dirty files.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or any known structural superset containing it.

## Live QA owned by the orchestrator

The main thread will independently run `/inspect-orc`: re-read the implementation, rerun DET188 twice, verify the
returned event equals the landed Grain event, mutate the failure lineage/identity to try to break success, audit all
public Producer occurrences and unchanged neighboring projections, run the safe aggregate, compare Allium diagnostic
counts, execute `/weed`, check patch hygiene, and verify no orphan JVM. No browser or hardware path applies to this
library-only event-store slice.

## Dependency rule

This handoff uses the real, independently accepted EV-9B Start and EV-7 failure APIs plus the independently accepted
EV-9C cycle-zero signature. After this implementation passes fresh `/inspect-orc`, craft the EV-9B Complete failure
`.2` tracer and every later EV-9C handoff from the landed event/projection signatures. Do not pre-write those briefs.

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

Repository extension: use `/inspect-orc`; independently compare `allium check` and `allium analyse` with
`specs/COVERAGE.md`; run `/weed` in check mode; preserve the `23 obligations, M covered, K uncovered` line with a
reason for every uncovered obligation and every generated mock, stub, TODO, or skeleton; confirm the generated test
was not weakened after RED.
