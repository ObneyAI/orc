# EV-5B missing mandatory stage handoff

**Scope:** implement only DET-E2E-235 and exactly
`rule-success.FailRunOnMissingMandatoryStage`. A naturally completed linked ORC
execution whose SourcePass is reconciled but whose mandatory-stage ledger is
incomplete must terminalize as `failed / mandatory-stage-failed` with the first
missing stage.

This brief was written only after `/propagate` and independent `/inspect-orc`
accepted the RED against the real public exit-evaluation and reconciliation APIs.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/EV-5B-projection-derived-exit-gate.md`.
3. `specs/ontology.allium`, especially `FailRunOnMissingMandatoryStage`.
4. Frozen DET-E2E-235 in
   `components/ontology/test/ai/obney/orc/ontology/ev5b_missing_mandatory_stage_regression_test.clj`.
5. Accepted DET-E2E-225/226/227 and DET-E2E-228/234 public-boundary tracers.
6. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`, especially
   `finalize-evolution-terminal` and `natural-unreconciled?`.
7. `components/ontology/src/ai/obney/orc/ontology/core/extraction_attribution.clj`,
   especially `finalize-evaluated-evolution-exit`.
8. The Evolver Run reducer/projection for `:mandatory-stages` and
   `:completed-stages`.

## Accepted RED

- DET235 SHA-256:
  `0de4dc46b1d56433ff4b9029735c8bca0eac52a8405d224772755c27ee74b187`.
- Commands SHA-256:
  `f46d1d1ce48f02caa72aa3d56a63065a08a4611052914e62c4cdbfe74b521f4e`.
- Spec SHA-256:
  `31b1abcfc69f06d73a02c35fbc04bb5bb81ea4495c914e8c37745d2d4ceac2f5`.
- Twice fresh: `29 assertions / 27 pass / 2 fail / 0 errors`.
- Public setup proves SourcePass `reconciled / 1 / 1`, no Review, no confirmed
  Fragmentation, mandatory stages `#{:export :survey}`, completed `:export`, and
  `:survey` as the sole missing stage before exit evaluation.
- The durable classifier incorrectly records `complete / goal-satisfied / nil`.
  Root cause is confirmed: natural terminal classification never compares the
  projected mandatory and completed stage sets.
- Accounting stays **29 obligations, 5 covered, 24 uncovered** until GREEN.

## Exact change

1. In the server-owned natural-completion classification, derive the missing
   mandatory stages from the projected Run; never accept a caller-authored stage.
2. Preserve existing higher-priority Review/unreconciled-Source handling.
3. When at least one mandatory stage is missing and no higher-priority cause
   applies, emit the existing Terminal event as `:outcome :failed`,
   `:termination-reason :mandatory-stage-failed`, and `:failed-stage` equal to
   the deterministic first missing mandatory stage.
4. Use the repository's canonical mandatory-stage order. Do not rely on set
   iteration. DET235 has one missing stage and therefore earns no ordering-
   invariant credit; a later multi-missing tracer will prove that invariant.
5. Preserve event schema, public signatures, processor topology, CAS, and
   singleton transaction behavior. If the real projection lacks enough data,
   stop and report rather than inventing caller input.

## TDD cycles

1. Reproduce accepted RED twice: `27 pass / 2 fail`.
2. Make only the minimal server-derived classifier change and turn DET235 GREEN
   without editing the test.
3. Run DET225-227, DET234, and focused reconciliation coverage needed to prove
   existing Source/Review precedence remains intact.
4. Mutation proof: remove only the missing-stage classifier branch, reproduce
   DET235's two failures, then restore byte-for-byte.
5. Run `/weed`, warning-aware Allium checks, Polylith check, diff/hash/JVM
   hygiene. Never run the forbidden EV9A namespace or a broad structural suite.

## Do NOT touch

- DET235 or other generated tests, `specs/*.allium`, public interface, event
  schemas, reducers, Grain, glossary, or ADRs.
- Canonical-order obligation/tests, other missing-stage failure clauses, CQ,
  Fragmentation, producer-input, Review remediation, EV11, EV9PI, or DET170.
- No mock, stub, TODO, skeleton, sleep, process-local lock, bare append,
  caller-authored classification, commit, stage, deploy, or publish.

## Live QA the orchestrator will run

- DET235 twice fresh and bounded adjacent exit/reconciliation tracers.
- Exact preconditions: reconciled SourcePass, no competing cause, one missing
  stage, public dispatch, registered processor, singleton Terminal transaction,
  raw/projection parity.
- Missing-stage-branch mutation RED and byte-exact restoration.
- `/weed`, Allium baselines, Polylith check, diff/hash/JVM hygiene.

## Dependency rule

This handoff uses the actual accepted EV-8R attempt-only reconciliation and
projected `reconciled / 1 / 1` contract. Any later failure-clause or canonical-
ordering handoff must be written only after this slice lands and is independently
inspected, from its real classifier signatures.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

## Report back

- Exact files/hashes and RED/GREEN/mutation/adjacent results.
- Proof the stage is projection-derived and higher-priority causes remain intact.
- `29 obligations, M covered, K uncovered`; explain every uncovered obligation
  and every mock, stub, TODO, skip, skeleton, bare append, misstep, or unverified
  claim.
