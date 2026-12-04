# EV-5B terminal exit-evaluation dispatch handoff

**Scope:** implement only DET-E2E-225's durable dispatch of one exit evaluation
after the linked ORC trace is terminal. The run-only public boundary derives the
run and trace correlation from projections and emits one schema-valid
`:ontology/evolution-exit-evaluated` fact. It does not classify or terminalize
the Evolution run.

This fresh-context brief was written after propagation produced, and fresh
`/inspect-orc` independently accepted and hardened, the genuine assertion RED.
It is the repository's custom per-slice implementation handoff, not the vendored
whole-conversation `handoff` skill.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/EV-5B-projection-derived-exit-gate.md`.
3. `components/ontology/CONTEXT.md`, especially **Exit gate evaluation**.
4. `specs/ontology.allium`: `EvaluateEvolutionExitAfterExecutionTerminates`,
   its neighboring unlinked/in-flight readiness rules, and the downstream
   `ExitGateEvaluated` classifiers. Read downstream rules only to preserve their
   ownership; do not implement them.
5. Frozen tracer
   `components/ontology/test/ai/obney/orc/ontology/ev5b_terminal_exit_evaluation_dispatch_regression_test.clj`.
6. Accepted DET-E2E-224 tracer
   `components/ontology/test/ai/obney/orc/ontology/ev5b_exit_evaluation_not_ready_regression_test.clj`.
7. `components/ontology/src/ai/obney/orc/ontology/interface.clj`:
   `evaluate-evolution-exit! [ctx run-id]` and the command adapter.
8. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`:
   `evaluate-evolution-exit`, `tenant-scoped?`, `now-str`, `->event`, and the
   neighboring tenant-scoped CAS event conventions.
9. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`:
   the closed Evolution event schemas around `evolution-execution-linked`,
   `evolution-cancellation-*`, and `evolution-run-terminal`.
10. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`:
    Evolution projection event set and terminal reducer, to confirm the dispatch
    fact must not mutate the Evolution record or increment a projection version.

## Accepted RED and frozen inputs

- DET-E2E-225 SHA-256:
  `199a9553b2ae388c6eb840c78108eb525256a7e38498e47d680266f2fcf92a18`.
- Current production/spec SHA-256 values:
  - `core/commands.clj`:
    `d759237ac1cf46ffac3cbf68663ba09d2ca0bcfda60cd5be7aa77eebeb423d7c`
  - `interface.clj`:
    `0cba33b65e3149379d56db9cc5ff926951bfbeb65de18e68442679b8e08e6009`
  - `interface/schemas.clj`:
    `b9feb37fcc1dd2f63cc3711bded3d0f7b1e0f63f71f694536008d58a9fc0820a`
  - `specs/ontology.allium`:
    `c94f4ca3480b3a05a74d2db271dfb657b424dff2f729853e137ccd59f404fd21`
- Fresh propagation and inspection independently reproduce in fresh JVMs:
  `1 test / 10 assertions / 8 pass / 2 fail / 0 errors`.
- The first six assertions prove a real published canonical workflow completed
  with a durable `:completed/:success` ORC tick, the Evolution record remains
  `:running`, owns the exact trace UUID, and has no preexisting dispatch fact.
- Failure one is the exact current product result:
  `conflict / "Evolution execution trace is terminal"` from the terminal branch
  of `evaluate-evolution-exit`.
- Failure two proves the command returned and landed zero dispatch events rather
  than the one required event. The hardened oracle requires exactly one total
  returned appendable event, exactly one new run-tagged durable event, equality
  after removing only Grain-assigned `:event/id` and `:event/timestamp`, exact
  run/tick tags and fields, and valid store metadata on the durable form.
- The complete before/after Evolution projection is already equal. That green
  assertion is a requirement: dispatch is durable evidence, not classification.
- `/inspect-orc` found and repaired one original oracle gap: filtering only the
  expected event type could have missed an extra terminal/classification event.
  Do not weaken the total-event and full-projection assertions.
- DET-E2E-224 remains green at `1 / 12`.
- Accounting before implementation is EV-5B
  **29 obligations, 2 covered, 27 uncovered**. DET-E2E-225 is still uncovered;
  its failing contract maps only
  `rule-success.EvaluateEvolutionExitAfterExecutionTerminates`.

## Exact change

1. Register one closed event schema for
   `:ontology/evolution-exit-evaluated`. It must accept exactly Grain event
   envelope type/tags plus:

   ```clojure
   [:run-id :uuid]
   [:execution-trace-id :uuid]
   [:evaluated-at :string]
   ```

   It must not admit outcome, Termination reason, Failed stage, CQ metrics,
   iteration, completed stages, Source state, fragmentation, precedence, or any
   caller/model classification.
2. In the existing tenant-authorized `evaluate-evolution-exit` command, preserve
   every accepted DET-E2E-224 branch exactly:
   - unknown/foreign run remains not-found;
   - non-running run fails closed;
   - nil trace returns only `execution-not-linked` and authors no transaction;
   - a genuinely running linked tick returns only `execution-still-running` and
     authors no transaction;
   - missing/corrupt/invalid tick fails closed.
3. Replace only the terminal-tick conflict branch. For an established terminal
   ORC status (`:completed` or `:cancelled`), construct one appendable event with
   `event-store-v3/->event` through the existing `->event` alias. The v3 store,
   not the caller, assigns event ID and timestamp.
4. Derive `:run-id` from the projected run requested by the closed run-only
   command and `:execution-trace-id` from that run's projected link. Set
   `:evaluated-at` through the repository's Grain time seam (`now-str`). Do not
   read a workflow blackboard exit marker or accept either field from the caller.
5. Tag the event with the exact run and tick coordinates:

   ```clojure
   #{[:evolution-run run-id] [:tick trace-id]}
   ```

   An additional stable dispatch tag is permitted only if it is necessary for
   the event CAS and is derived from the same run identity; it may not introduce
   a caller-provided identity.
6. Return that single appendable event as the sole `:command-result/events`
   member through the ordinary `process-ontology-command` behavior. Do not add
   a special durable-readback adapter. Grain v2 returns the handler's appendable
   event unchanged; v3 storage adds `:event/id` and `:event/timestamp`. Returned
   and durable forms must be identical after removing exactly those two
   store-owned fields. Do not return a second routing, classification, or
   terminal event.
7. Fence the run-level dispatch with tenant-scoped v3 CAS over the immutable
   event/tag coordinate so simultaneous first evaluations cannot both append.
   Do not use a process-local lock, cache, random sentinel, or bare event append.
   This slice need not invent replay data beyond existing Grain semantics; do
   not broaden DET-E2E-225 to claim later duplicate/concurrency obligations.
8. Do **not** add the dispatch event to `evolution-run-events`, add a reducer, or
   increment the Evolution read-model version. The complete Evolution projection
   must remain byte-equal before and after dispatch. Durable evidence is read
   through the tenant-scoped v3 event store in this tracer.
9. Do not call `finalize-evolution-terminal`, infer a classification, or emit
   `:ontology/evolution-run-terminal`. Downstream classifications each get their
   own public RED/GREEN tracer after this dispatch seam is inspected.

## TDD cycles — one vertical cycle at a time

1. **RED already accepted:** run only DET-E2E-225. Confirm `1 / 10`, exactly two
   failures, exact terminal conflict, zero dispatch facts, and eight passes.
2. **GREEN schema/event:** add only the closed dispatch event schema and the
   terminal branch event/CAS. Run DET-E2E-225; require `1 / 10` green.
3. **Preserve read-only readiness:** run DET-E2E-224; require `1 / 12` green and
   verify its instrumented no-append/no-empty-transaction guarantees remain.
4. **Refactor only after green:** remove duplication only if behavior and both
   focused hashes/oracles remain stable. Do not extract a speculative classifier.
5. **Bounded adjacent proof:** run the cycle-zero DET-E2E-223 namespace plus
   DET-E2E-224 and DET-E2E-225 explicitly. Do not run the forbidden EV-9A broad
   catalog namespace or any structural superset.
6. **Production verification:** validate the new event against the registered
   schema, read it back from tenant-scoped v3 storage, verify the Evolution
   projection remains identical, run `git diff --check`, and confirm zero orphan
   repository JVMs.

## Do NOT touch

- `specs/*.allium`, `components/ontology/CONTEXT.md`, ADRs, glossary terms, or
  the accepted public `evaluate-evolution-exit! [ctx run-id]` signature.
- DET-E2E-225 expectations, total-event/new-event equality checks, complete
  projection equality, or the accepted DET-E2E-224 no-effect assertions.
- CQ/iteration rates, Source-pass reconciliation, mandatory-stage ordering,
  fragmentation precedence, `finalize-evolution-terminal`, or any final Run
  outcome/Termination reason/Failed stage.
- Cancellation, timeout, budget, safety-cap, Review-hold, EV-11 completion, EV-9PI,
  DET-E2E-170, legacy central-evolver parsing, unrelated tests, or build harness.
- No mock, stub, TODO, skeleton, fallback, sentinel, sleep, process-local lock,
  bare append, caller-authored event ID/timestamp, commit, stage, deploy, or publish.
- Never run
  `ev9a_run_owned_question_catalog_contract_test.clj` or a structural superset.

## Live QA the orchestrator will run

- Re-run the frozen DET-E2E-225 twice in fresh JVMs and require `1 / 10` green.
- Re-run DET-E2E-224 at `1 / 12` and inspect its zero-append instrumentation.
- Read the exact returned appendable and durable event, require valid v3
  persistence metadata only on the durable form, compare them after removing
  only ID/timestamp, and compare the full Evolution projection before/after.
- Mutate or temporarily remove the terminal event branch and confirm only the
  intended DET-E2E-225 assertions fail, then restore byte-for-byte.
- Exercise or instrument the CAS coordinate to ensure it is tenant/run scoped,
  not global or process-local. Concurrency receives no extra obligation credit
  unless a durable public test is added and independently inspected.
- Run `/weed` check-only, Allium check/analyse against the recorded warning
  baseline, patch hygiene, and JVM hygiene.

## Dependency rule

This handoff is valid only against the exact hashes and signatures above. If a
real producer, event schema convention, command processor contract, or terminal
status shape differs when implementation begins, stop and report the mismatch.
Do not adapt by inventing a parallel API. Any later handoff that consumes the
real dispatch fact must be written only after this implementation lands and
passes fresh `/inspect-orc`, using the actual produced event signature.

## Report back

- Exact changed files and hashes; RED/GREEN output for DET-E2E-225 and DET-E2E-224.
- Exact event schema/body/tags/CAS and tenant-scoped durable readback.
- Proof no classification or Evolution projection mutation landed.
- `29 obligations, M covered, K uncovered`, `/weed` classifications, and every
  mock/stub/TODO/skip/skeleton or misstep (expected inventory: none).
- JVM hygiene and confirmation that forbidden namespaces were not run.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding: use real authorized tenant-scoped Grain
commands, schema-valid v3 events, and projection/event-store readback; never
bare append. Verify linked ORC facts as well as returned values. Confirm tests
actually ran, check JVM hygiene, and do not claim provider/live behavior not
exercised. The main orchestrator alone may edit `specs/*.allium`; `/weed` is
check-only during implementation.
