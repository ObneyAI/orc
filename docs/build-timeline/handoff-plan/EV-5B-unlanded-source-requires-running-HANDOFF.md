# EV-5B unlanded-Source requires-running handoff

**Scope:** implement only DET-E2E-227 and exactly
`rule-failure.FailRunOnUnlandedSource.1`. A redelivered durable
`:ontology/evolution-exit-evaluated` fact must not dispatch the Terminal writer
when the projected Evolver Run is no longer `running`.

This fresh-context slice brief was written only after `/propagate` and an
independent `/inspect-orc` pass accepted the RED against the real DET226
processor API.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/EV-5B-projection-derived-exit-gate.md`.
3. `components/ontology/CONTEXT.md`: Evolver Run, SourcePass, Exit gate
   evaluation, Outcome, and Termination reason.
4. `specs/ontology.allium`, especially `FailRunOnUnlandedSource` and its first
   `requires` clause.
5. Frozen DET-E2E-227:
   `components/ontology/test/ai/obney/orc/ontology/ev5b_unlanded_source_requires_running_regression_test.clj`.
6. Accepted DET-E2E-226 and DET-E2E-225 tests.
7. `components/ontology/src/ai/obney/orc/ontology/core/extraction_attribution.clj`,
   especially `finalize-evaluated-evolution-exit` and its sole `defprocessor`.
8. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`,
   especially the public-component function `get-evolver-run`.
9. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`, especially
   `finalize-evolution-terminal`, only to understand why a late no-op command
   still reaches Grain append.

## Accepted RED and frozen inputs

- DET227 SHA-256:
  `c9542a739789189d9fdbbb006e68a275c0128da1b1382c9df4f6b270179ce8a5`.
- Production/spec hashes:
  - extraction/processors:
    `454ab25e3843da55d0ef4b85ef6460c85329be51aa902afbaeb5f85b754cb374`
  - commands:
    `77a2ac410e2171c8c23b51c50e9af47798433e3471447d876988c07a632341a8`
  - read models:
    `f252865a42b6eb548714a3208a47274f796492743d50fd91015ae79f77c7315b`
  - ontology spec:
    `c94f4ca3480b3a05a74d2db271dfb657b424dff2f729853e137ccd59f404fd21`
- Independent `/inspect-orc` reproduced twice in fresh JVMs:
  `1 test / 22 assertions / 18 pass / 4 fail / 0 errors`.
- All four failures have one root cause. The processor unconditionally invokes
  `cp/process-command` while the projected Run is `terminal`. The existing
  finalizer returns `:command-result/events []`; Grain treats that vector as
  truthy and appends exactly one empty `:grain/tx` with `:event-ids #{}`.
- The transparent wrappers delegate unchanged through real Grain pubsub and the
  exact registered handler. The exact stored dispatch is delivered once, and
  lifecycle is `terminal` both at delivery and at the real command call.
- Accounting stays **29 obligations, 4 covered, 25 uncovered** until GREEN is
  independently accepted.

## Exact change

1. In `finalize-evaluated-evolution-exit`, read the event's Run through the
   existing tenant-scoped `rm/get-evolver-run` capability in the supplied
   processor context.
2. Dispatch the existing `:ontology/finalize-evolution-terminal` command only
   when the current projected `:lifecycle` is exactly `:running`.
3. For missing, terminal, or any other lifecycle, return without invoking
   `cp/process-command`. This must prevent both a domain fact and Grain's empty
   transaction.
4. Preserve the existing deterministic command ID, event-derived run/trace
   identities, server-owned `:cause :natural-completion`, sole processor name
   and topic, and all DET226 behavior.
5. Make no schema, command-handler, event, reducer, public-interface, or spec
   change. If the real API makes this impossible, stop and report the mismatch.

## TDD cycles

1. Reproduce the frozen accepted RED: `18 pass / 4 fail`.
2. Add only the processor-side current-lifecycle guard and make DET227 fully
   GREEN. Do not change the test.
3. Run DET226 to prove a running Run still dispatches exactly once and reaches
   its immutable Terminal account through real catch-up.
4. Run DET225 and DET224 to preserve synchronous dispatch/readiness behavior.
5. Mutation proof: remove or invert only the lifecycle guard, reproduce the
   accepted four-failure RED, then restore byte-for-byte.
6. Run focused adjacent namespaces, `/weed` check mode, Allium warning-bearing
   baselines, `clojure -M:poly check`, `git diff --check`, hashes, and JVM
   hygiene. Never run the forbidden EV9A structural suite.

## Do NOT touch

- DET224/225/226/227, any `specs/*.allium`, glossary, ADR, schema, reducer,
  command handler, public interface, or event-store implementation.
- Other `FailRunOnUnlandedSource` clauses, other exit classifiers, precedence,
  Fragmentation, MissingMandatoryStage, Questions, EV11, EV9PI, or DET170.
- No direct handler test, mock return, stub, TODO, skeleton, sleep, process-local
  lock, bare append, new processor, caller classification, commit, stage,
  deploy, or publish.
- Never run `ev9a_run_owned_question_catalog_contract_test.clj` or a structural
  superset containing it.

## Live QA the orchestrator will run

- DET227 twice in fresh JVMs.
- DET226 plus DET224/225 and the bounded dispatch inspection namespaces.
- Exact-history verification that terminal redelivery adds no domain fact and
  no empty transaction, while the Terminal account, full Run projection, and
  linked Tick remain byte-equal.
- Guard mutation RED and byte-exact restoration.
- `/weed`, Allium check/analyse against the recorded warning baselines,
  Polylith check, diff/hash/JVM hygiene.

## Dependency rule

This handoff depends on the real DET226 processor and `rm/get-evolver-run`
signatures inspected above. Do not invent a parallel API. A later handoff must
be written only after this slice lands and passes fresh `/inspect-orc`, using
the actual resulting signatures.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

## Report back

- Exact changed file/hash; RED, GREEN, mutation, and adjacent results.
- Proof the lifecycle read occurs before command dispatch and prevents the empty
  Grain transaction.
- `29 obligations, M covered, K uncovered`; all divergence classifications;
  every mock, stub, TODO, skip, skeleton, bare append, and misstep.
