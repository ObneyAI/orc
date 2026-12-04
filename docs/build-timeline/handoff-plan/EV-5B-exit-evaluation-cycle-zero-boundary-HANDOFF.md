# EV-5B exit-evaluation cycle-zero boundary handoff

**Scope:** land only the permanent cause-shaped public
`evaluate-evolution-exit!` boundary required before EV-5B behavioral
propagation can execute. The function accepts exactly `ctx` and one Evolution
run identity, enforces tenant presence, and forwards to the still-missing Grain
command. It does not implement exit evaluation.

This fresh-context brief was written only after DET-E2E-223 reached the direct
compile-time RED. It is the repository's custom per-slice implementation
handoff, not the vendored whole-conversation `handoff` skill.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/EV-5B-projection-derived-exit-gate.md`.
3. `specs/ontology.allium` rules
   `EvaluateEvolutionExitAfterExecutionTerminates`,
   `RejectUnlinkedEvolutionExitEvaluation`,
   `RejectInFlightEvolutionExitEvaluation`, and
   `RejectCauseSpecificEvolutionExitEvaluation`. Read for naming only; none of
   their behavior belongs to cycle zero.
4. Frozen compile tracer
   `components/ontology/test/ai/obney/orc/ontology/ev5b_exit_evaluation_surface_regression_test.clj`.
5. `components/ontology/src/ai/obney/orc/ontology/interface.clj`:
   private `process-ontology-command`, `get-evolver-run`,
   `start-competency-question-intervention!`,
   `close-unanswerable-competency-question!`, and
   `cancel-evolution-run!` for public boundary conventions.
6. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj` and
   `interface/schemas.clj` only to confirm that no exit-evaluation command or
   schema already exists. Do not add either.

## Accepted RED and frozen inputs

- DET-E2E-223 SHA-256:
  `32e22dee81ce57bf363352a1a0c65dd2e6cf2a519df8abcca44db31c5f28edf8`.
- Public interface SHA-256:
  `bf0e8006bafea860696900a8037c6e5ff28a09bd7a6705f6edfeb550ad0e4def`.
- Ontology spec SHA-256:
  `8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`.
- The focused namespace require fails twice with exit `1` at line 9:3:

  ```text
  No such var: ontology/evaluate-evolution-exit!
  ```

- `/weed` classification: aspirational design. The public trigger boundary is
  absent; no handler behavior has been tested.
- Exact accounting remains `34 obligations, 0 covered, 34 uncovered`.
  Cycle-zero compilation receives no obligation credit.

## Exact change

Add one public function to `ontology/interface.clj`, near the other canonical
Evolution boundaries:

```clojure
(defn evaluate-evolution-exit!
  "Evaluate one Evolution run's exit from durable projected causes."
  [ctx run-id]
  (if (nil? (:tenant-id ctx))
    {::anom/category ::anom/forbidden
     ::anom/message "A tenant-scoped context is required"}
    (process-ontology-command
     ctx :ontology/evaluate-evolution-exit {:run-id run-id})))
```

Preserve the exact two-argument shape. `process-ontology-command` supplies the
transport command identity and timestamp; callers provide only the run
identity. The keyword is permanently
`:ontology/evaluate-evolution-exit` so subsequent propagation observes the
real unknown-command result and writes the next handoff from that result.

Do not add a schema, command handler, reducer, query, event, projection,
fallback, sentinel, feature flag, or special return value. Tenantless calls
must return the established forbidden anomaly without entering command
dispatch. Tenantful calls are expected to reach Grain and report the real
unknown command until the behavioral slice lands.

## TDD cycles — one vertical cycle at a time

1. Confirm the frozen test hash and reproduce the exact compile RED without
   editing it:

   ```bash
   clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev5b-exit-evaluation-surface-regression-test)"
   ```

2. Add only the function above. Rerun the frozen namespace; require it to
   compile and pass its sole assertion in a fresh JVM.
3. Add a separate durable no-Allium-credit inspection test if needed to prove:
   - tenantless invocation returns exact forbidden and never dispatches;
   - tenantful invocation forwards exactly the submitted `run-id` to exactly
     `:ontology/evaluate-evolution-exit`; and
   - no caller outcome, reason, stage, lifecycle, trace, CQ rate, iteration,
     Source, timestamp, or command identity enters the two-argument API.
4. Through real in-memory Grain, call the tenantful boundary and record the
   exact unknown-command anomaly. Do not encode that temporary absence as the
   eventual product contract; it seeds the next propagation cycle.
5. Reversibly remove only the new wrapper and confirm the original compile RED
   returns. Restore the wrapper byte-for-byte and rerun green.
6. Run a bounded interface compile/regression surface, `allium check specs`,
   `allium analyse specs`, `/weed` in check mode, `git diff --check`, hashes,
   and a scoped JVM audit. Never run the forbidden EV-9A catalog namespace or a
   structural superset.
7. Stop. Leave DET223 unchecked and accounting at `34 / 0 / 34` for fresh
   `/inspect-orc`.

## Do NOT touch

- Do not edit DET223, `specs/*.allium`, checklist/accounting docs, the issue,
  prior handoffs, schemas, commands, read models, processors, or unrelated
  dirty files.
- Do not add behavioral implementation, an Unknown-Command fallback, a fake
  success/not-ready result, a placeholder event, a schema shell, or a handler
  skeleton.
- Do not accept params or caller-authored command identity, timestamp,
  lifecycle, outcome, reason, failed stage, linked trace, CQ counts/rates,
  iteration count, Source state, fragmentation, or precedence.
- Do not use reflection, `resolve`, dynamic dispatch, private handlers, bare
  appends, mocks as behavioral authority, TODOs, sleeps, retries, fallbacks,
  placeholders, sentinels, or test-only production branches.
- Do not implement or claim any of EV-5B's 34 obligations, EV-11
  fragmentation/success behavior, EV-6 budget/safety termination, EV-7
  producer semantics, or EV-8 Review behavior.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or any
  structural superset containing it.
- Do not commit, stage, deploy, clean, remove, or revert unrelated work.

## Orchestrator live QA and adversarial inspection

Fresh `/inspect-orc` will rerun the frozen compile test, inspect the exact public
arity and forwarded keyword/payload, attack tenantless dispatch, and invoke the
tenantful boundary through real in-memory Grain to capture the next
unknown-command shape. It will prove no schema/handler/reducer/event/projection
or fallback landed and that removal restores the compile RED. It will run
`/weed`, compare Allium diagnostics with the warning-bearing baseline, check
patch hygiene/hashes, and audit JVMs.

No browser, network, model, or hardware path applies. Live QA is the public
component boundary and real in-memory Grain v3. Postgres compatibility is not
claimed until the real tenant-scoped v3 handler/CAS exists.

## Dependency rule

Do not pre-write the behavioral EV-5B handoff. After this boundary passes fresh
inspection, rerun propagation against the actual tenantful unknown-command
result, first for unlinked/in-flight not-ready behavior. Only an independently
accepted assertion RED may seed that implementation handoff.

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

Repository extension: use `/inspect-orc`; compare `allium check` and
`allium analyse` with `specs/COVERAGE.md`; run `/weed` in check mode; preserve
`34 obligations, M covered, K uncovered` with reasons for every uncovered item
and generated mock/stub/TODO/skeleton; confirm DET223 and `specs/*.allium`
remain unchanged.
