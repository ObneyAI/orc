# EV-5B reactive unreconciled-Source exit handoff

**Scope:** implement only DET-E2E-226. Preserve the accepted synchronous
`evaluate-evolution-exit! [ctx run-id]` contract, then react to its durable
`:ontology/evolution-exit-evaluated` fact through one real Grain todo processor.
The processor dispatches the existing server-side Terminal writer, which derives
`terminal / partial / unreconciled-source` from the projected pending SourcePass.

This is the repository's fresh-context per-slice implementation brief. It was
written after `/propagate`, a throwaway mechanism prototype, and `/inspect-orc`
accepted the reactive RED. The earlier atomic handoff was deleted because it
contradicted DET-E2E-225.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/EV-5B-projection-derived-exit-gate.md`,
   including **Exit cascade mechanism prototype**.
3. `components/ontology/CONTEXT.md`: Exit gate evaluation, Evolver Run,
   SourcePass, Outcome, Termination reason, and Failed stage.
4. `specs/ontology.allium`: `EvaluateEvolutionExitAfterExecutionTerminates`,
   `FailRunOnUnlandedSource`, and the neighboring Fragmentation and
   MissingMandatoryStage rules. Preserve their ownership.
5. Frozen DET-E2E-226:
   `components/ontology/test/ai/obney/orc/ontology/ev5b_unlanded_source_exit_regression_test.clj`.
6. Accepted DET-E2E-225, DET-E2E-224, and terminal-dispatch inspection tests.
7. `components/ontology/src/ai/obney/orc/ontology/core/extraction_attribution.clj`:
   `finalize-natural-evolution-completion`, `finalize-mandatory-stage-failure`,
   the neighboring `defprocessor` registrations, deterministic command IDs,
   and `cp/process-command` conventions.
8. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`:
   `evaluate-evolution-exit` and `finalize-evolution-terminal`, especially the
   natural-completion evidence and `natural-unreconciled?` derivation.
9. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`:
   `get-source-passes`, SourcePass outcomes, and the existing Terminal reducer.
10. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`:
    existing finalize command and Terminal event schemas.
11. `docs/contributors/CONTRIBUTOR-GRAIN-PATTERNS.md`: todo processors and
    persisted catch-up-before-subscribe behavior.

## Accepted RED and frozen inputs

- DET-E2E-226 SHA-256:
  `8453bcf7638c8b6102cfc9825b9d33ed14a2342fe1a45d7b364f2ecf7665207d`.
- Current production/spec hashes:
  - commands: `702f312915429e3c8565e6c6299f55baade7ce5e7b62d3fd56f8a36028059ed4`
  - extraction attribution/processors:
    `f55b33afee157279e69ad7b68cb2dd1d3314ac55e711b163bd776bb277d64294`
  - interface: `0cba33b65e3149379d56db9cc5ff926951bfbeb65de18e68442679b8e08e6009`
  - schemas: `b8a81f880fce6581d6d6bed3284d3ed89789794a69f170f79a447769246a63b6`
  - ontology spec: `c94f4ca3480b3a05a74d2db271dfb657b424dff2f729853e137ccd59f404fd21`
- Fresh propagation and independent `/inspect-orc` each reproduce the hardened
  RED twice: `1 test / 22 assertions / 21 pass / 1 fail / 0 errors`.
- Sole failure: exactly zero registered Grain processors subscribe to
  `:ontology/evolution-exit-evaluated`; exactly one is required.
- The 21 passes prove the real canonical execution, completed/successful linked
  Tick, one exact pending SourcePass, no confirmed Fragmentation, one returned
  appendable dispatch, one persisted dispatch plus its singleton transaction,
  correct appendable/durable schemas, no classification fields, and immediately
  unchanged full Run and Tick.
- The test selects the processor by public registry topic, stops the harness-started
  consumer, emits the dispatch, then starts the named Grain processor. Grain's
  real persisted catch-up path—not a direct handler call—must consume the fact.
- Inspection hardened the immediate delta to exact frequencies
  `{evolution-exit-evaluated 1, grain/tx 1}`. Do not weaken it.
- Once the processor exists, gated assertions become active and require one later
  Terminal fact in its own singleton transaction, eventual projection agreement,
  and unchanged Tick.
- Accounting remains **29 obligations, 3 covered, 26 uncovered** until GREEN is
  independently accepted. This tracer maps only
  `rule-success.FailRunOnUnlandedSource`.

## Exact change

1. Add exactly one `defprocessor :ontology ...` subscribed to
   `#{:ontology/evolution-exit-evaluated}` in the established ontology processor
   namespace. Do not add a second subscriber, direct event append, or pubsub-only
   reaction.
2. Its handler receives the durable dispatch event, derives `run-id` and
   `execution-trace-id` from that event, and dispatches a Grain command with a
   deterministic command ID and `time/now`. Mark it as the established internal
   ontology public-API context; do not expose a new caller classification surface.
3. Reuse the existing `:ontology/finalize-evolution-terminal` command as the one
   Terminal writer if its real contract remains compatible. The processor fixes
   `:cause :natural-completion`; neither caller nor dispatch event supplies
   outcome, Termination reason, Failed stage, or completion time.
4. Correct `finalize-evolution-terminal`'s natural Source derivation so a projected
   SourcePass counts reconciled only when its outcome is exactly `:reconciled`.
   The accepted witness has one `:pending` pass and must therefore be classified
   unreconciled. Do not infer reconciliation from zero drafts, zero commits, root
   success, or absence of a failure.
5. Preserve the existing durable linked-root success check before any natural
   Terminal write. Do not let a forged dispatch or foreign Tick authorize a result.
6. Emit the existing `:ontology/evolution-run-terminal` event through the existing
   writer/reducer with server-derived values:

   ```clojure
   {:lifecycle :terminal
    :outcome :partial
    :termination-reason :unreconciled-source
    :failed-stage nil}
   ```

   Preserve established Run, Tick, ontology, stable terminal identity, completion
   time, schema fields, and tenant-scoped CAS conventions.
7. The original evaluate command still returns/persists only its dispatch in the
   first transaction and leaves the Run immediately unchanged. The processor's
   follow-up command persists only Terminal in a distinct later transaction.
8. Ensure retry, startup catch-up, and duplicate delivery converge on the first
   immutable Terminal account through deterministic command identity and v3 CAS.
   Do not use process-local locks or test-specific discrimination.
9. Do not implement general precedence, MissingMandatoryStage, exhausted Questions,
   Fragmentation, or successful completion in this slice. If the existing finalizer
   cannot be reused without changing those behaviors, stop and report the concrete
   mismatch rather than growing the slice.

## TDD cycles — one vertical cycle at a time

1. **RED accepted:** DET226 must be `1 / 22`, `21 pass`, `1 fail`, with only the
   missing topic subscriber failure.
2. **GREEN registration/catch-up:** add the handler and exactly one processor;
   run DET226. The gated eventual assertions must execute and all pass.
3. **GREEN projected cause:** minimally correct natural Source reconciliation
   derivation if needed for exact `partial / unreconciled-source`.
4. **Preserve synchronous contract:** DET225 `1 / 10`, DET224 `1 / 12`, and the
   dispatch schema/cancelled/concurrency tests `3 / 34` remain green.
5. **Refactor only after green:** extract only a deterministic command-ID helper or
   pure Source predicate if it removes real duplication without widening behavior.
6. **Adversarial proof:** remove only the processor registration and reproduce the
   exact one-failure RED; restore byte-for-byte. Probe duplicate catch-up/CAS without
   claiming separate obligations.
7. **Repository gates:** `/weed` check-only; Allium check/analyse against the
   warning-bearing baseline; focused Polylith check/test; `git diff --check`; hashes;
   JVM hygiene. Never run a forbidden broad structural suite.

## Do NOT touch

- `specs/*.allium`, `components/ontology/CONTEXT.md`, ADRs, glossary, public
  `evaluate-evolution-exit! [ctx run-id]`, or caller input schemas.
- DET224/225/226, their exact immediate history/transaction/projection assertions,
  or appendable-versus-durable envelope semantics.
- The rejected atomic DET226 contract or deleted atomic handoff.
- MissingMandatoryStage, Question/iteration classifiers, Fragmentation, completion,
  EV-11, EV-9PI, DET170, or legacy status parsing.
- No direct processor handler invocation in tests, mock processor, stub, TODO,
  skeleton, fallback, sentinel, sleep, process-local lock, bare append, caller event
  ID/timestamp, commit, stage, deploy, or publish.
- Never run `ev9a_run_owned_question_catalog_contract_test.clj` or a structural
  superset containing it.

## Live QA the orchestrator will run

- DET226 twice in fresh JVMs with all synchronous and gated eventual assertions.
- DET225, DET224, and the dispatch inspection suite unchanged.
- Stop/restart the named processor around an already-durable dispatch to verify
  catch-up, exact two singleton transactions, and eventual projection agreement.
- Remove only processor registration to reproduce the accepted one-failure RED,
  then restore exact hashes.
- Exercise duplicate/retry delivery and verify one immutable Terminal account.
- `/weed`, Allium warning baselines, Polylith check, diff/hash/JVM hygiene.

## Dependency rule

This handoff depends on the actual DET225 dispatch event and the current Grain
processor registry/start/catch-up interfaces. If those signatures differ, stop and
report the mismatch; do not invent a parallel API. Any later classifier handoff is
written only after this processor lands and passes fresh `/inspect-orc`, using its
real command/event/projection signatures. A MissingMandatoryStage handoff remains
blocked until a public fixture can prove every SourcePass successfully reconciled.

## Report back

- Exact files/hashes and DET226 RED/GREEN plus adjacent test output.
- Processor name/topic, deterministic command identity, projected Source predicate,
  and existing Terminal writer/CAS evidence.
- Exact first dispatch transaction, later Terminal transaction, projection, and
  catch-up/retry behavior.
- `29 obligations, M covered, K uncovered`, `/weed` classifications, all uncovered
  obligations, and every mock/stub/TODO/skip/skeleton or misstep.
- JVM hygiene and confirmation forbidden namespaces were not run.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding: use real authorized tenant-scoped Grain commands,
schema-valid events, processors, and projection/event-store readback; never bare append.
Confirm tests actually ran, inspect JVM hygiene, and do not claim provider/live behavior
not exercised. Root alone edits `specs/*.allium`; `/weed` is check-only during delegation.
