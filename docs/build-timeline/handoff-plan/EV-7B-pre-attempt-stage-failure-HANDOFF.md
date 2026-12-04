# EV-7B prerequisite — pre-attempt failure emits its stage-failure cause

## Objective

Repair the inspected EV-7B producer gap that blocks EV-7C: recording a real pre-attempt Evolution execution failure
must also durably emit exactly one `:ontology/evolution-stage-failed` cause linked to that same failure. Preserve the
existing exact-node, tenant, run, Source-pass, stage, trace, replay, and concurrency behavior.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `.agents/skills/grain-command-handler/SKILL.md`
5. `/Users/darylroberts/.agents/skills/tdd/SKILL.md`
6. `specs/ontology.allium`, especially `RecordPreAttemptExecutionFailure`
7. `docs/build-timeline/issues/ontology-evolution-contract/EV-7B-extraction-failure-retry-and-refusal.md`
8. `components/ontology/test/ai/obney/orc/ontology/ev7b_extraction_failure_retry_contract_test.clj`
9. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`
10. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`
11. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`
12. `components/ontology/src/ai/obney/orc/ontology/core/extraction_attribution.clj`

## Immutable inputs

- Protected contract SHA-256: `f9608f2e15efff25b537a8933acef09ff4a563722a7905f50d24dc35f1fcfd53`.
- Tended spec SHA-256: `b3eb289154ef716034ff91c22f377b9e8659feac35273a3f6ee53981d6fa05b6`.
- The protected tracer `pre-attempt-failure-emits-one-exact-linked-stage-failure` is contract evidence and must not
  be edited, weakened, skipped, or replaced.

## Witnessed RED

The protected public tracer drives a real published pre-attempt child to an exact listing-node failure, stops the
registered completion processor, and delivers the real terminal completion through the real handler eight times
concurrently. Exact result: `1 test, 27 assertions, 15 pass, 12 fail, 0 errors`. One durable/public Execution failure
lands and no attempt or refusal is fabricated, but zero `:ontology/evolution-stage-failed` facts exist. Every failed
assertion descends from that missing cause.

## Exact change

Fix the producer at the existing authorized Grain command/event boundary. The accepted command must durably record
the pre-attempt Execution failure and emit exactly one linked stage-failure cause using the same immutable
run/pass/stage/trace/failed-node identity and shared Execution-failure tag. Replay or concurrent delivery must not
duplicate either fact. Preserve cause-before-consumer ordering and tenant-scoped CAS.

This prerequisite does not implement EV-7C policy. Do not add root-failure requests, optional degradations, stage
completion, terminalization, or the newly strengthened public `failure_id` field here; EV-7C owns those behaviors.

## TDD cycle

1. Verify both immutable hashes exactly.
2. Run only `pre-attempt-failure-emits-one-exact-linked-stage-failure`; personally reproduce the exact genuine RED.
3. Identify the root cause from the real command result/event batch and CAS identity.
4. Make the smallest domain-correct change through the existing command/schema/event seams.
5. Rerun the protected tracer to GREEN and report exact counters.
6. Add one nonprotected public adversarial tracer only if needed to prove crash-after-first-fact cannot occur,
   same-command/different-facts conflicts, or a simultaneous delivery race cannot double-land either fact.
7. Run the full EV-7B protected and adversarial namespaces, then EV-7A adjacent contracts.
8. Run the headless Ontology brick, `poly check`, Allium check/analyse, diff/staging/hash/JVM hygiene in proportion to
   the change. Compare Allium diagnostics to `specs/COVERAGE.md`; do not call the warning-bearing check clean.
9. Freeze without staging, committing, or deploying. Report all missteps and anything not verified.

## Live verification the orchestrator will run

The orchestrator will independently rerun the exact protected tracer and full affected namespaces, inspect the
command/event/CAS implementation, attack replay/concurrency/cross-run/terminal-run behavior, read real Grain events
and public projections, and run `/inspect-orc` before EV-7C resumes.

## Do not touch

- `specs/*.allium`, EV-7C policy, issue ledgers, `specs/COVERAGE.md`, checklist, ADRs, glossary, or this handoff.
- Protected/generated tests, except no edits at all to the immutable EV-7B contract named above.
- ORC production behavior, behavior-memory, R-inject, harvesting, minting, self-learning, CQ, retrieval, identity,
  RDF, review, EV-5B, or EV-14.
- No staging, commit, deploy, temp-directory deletion, TODO, stub, skeleton, or skip.

## Dependency rule

EV-7C remains blocked until this real producer repair lands and passes independent inspection. Do not pre-write or
guess the EV-7C handoff from this repair; its handoff must be written afterward from the inspected real API/event
shape and propagated EV-7C contracts.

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
