# EV-8R non-pending replay no-empty-transaction handoff

**Scope:** implement only DET-E2E-233 and exactly
`rule-failure.ReconcileSettledSourcePassWithLandedConcepts.2`. An exact replay
against an already failed SourcePass remains a successful idempotent no-op, but
must not call the v3 store append path or create an empty Grain transaction.

This brief was written only after `/propagate` and independent `/inspect-orc`
accepted the RED against the real public replay API.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/EV-8R-source-pass-successful-reconciliation.md`.
3. `specs/ontology.allium`, especially
   `ReconcileSettledSourcePassWithLandedConcepts` requirement `.2`.
4. Frozen DET-E2E-233 in
   `components/ontology/test/ai/obney/orc/ontology/ev8r_source_pass_successful_reconciliation_test.clj`.
5. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`, specifically
   the `(seq existing)` replay arm of `reconcile-attributed-concept-drafts`.
6. `components/ontology/src/ai/obney/orc/ontology/interface.clj`, specifically
   `reconcile-attributed-concept-drafts!` and result normalization.
7. Grain command-processor-v2 append dispatch and the tenant-scoped v3 memory,
   SQLite, and PostgreSQL transaction synthesis paths.

## Accepted RED

- Tracer SHA-256:
  `ce48b3631ca832c39e8c68054df4ad1e219b9e3041e5b902c676b3ca23bcefaa`.
- Commands SHA-256:
  `1acb72513503bd2ebd8f55d2607fbca6d49aa7f298ba74591dbcdbe87194b8fd`.
- Interface SHA-256:
  `0cba33b65e3149379d56db9cc5ff926951bfbeb65de18e68442679b8e08e6009`.
- Spec SHA-256:
  `31b1abcfc69f06d73a02c35fbc04bb5bb81ea4495c914e8c37745d2d4ceac2f5`.
- Twice fresh: `25 assertions / 23 pass / 2 fail / 0 errors`.
- The first public 26/50 settlement leaves the Run running and makes the pass
  failed with one systemic fact. The identical second attempt-only call returns
  success with `:events []`, changes no domain projection, and adds exactly one
  empty `:grain/tx` with `:event-ids #{}`.
- Root cause is confirmed: the command returns explicit
  `:command-result/events []`; Clojure treats it as truthy, Grain invokes append,
  and every v3 store synthesizes the transaction. This is not async fixture noise.
- Accounting remains **7 obligations, 4 covered, 3 uncovered** until GREEN is
  independently accepted.

## Exact change

1. In the exact-payload `(seq existing)` replay branch, when neither a systemic
   nor reconciliation settlement fact is newly derived, omit
   `:command-result/events` entirely. Preserve command-result data.
2. When a settlement fact is derived, return its singleton event vector and the
   existing tenant/run/pass CAS unchanged in meaning.
3. Preserve the public successful replay response normalized to `:events []`.
4. Do not turn exact replay into a conflict, rehydrate changed payload after
   acceptance, add adapter readback, or special-case an event-store backend.
5. Do not modify the fresh-settlement branch, event schemas, reducers, public
   API signatures, or Grain itself. If omission does not prevent append through
   the real processor, stop and report the mismatch.

## TDD cycles

1. Reproduce accepted RED twice: `23 pass / 2 fail`.
2. Make only the replay result-shape change and turn DET233 GREEN without editing
   the test.
3. Run DET228-232 to preserve success, mixed, non-running, zero-Concept, and
   systemic behavior.
4. Mutation proof: restore explicit empty events only in this replay branch,
   reproduce the two DET233 failures, then restore byte-for-byte.
5. Run `/weed`, warning-bearing Allium baselines, Polylith check, diff/hash/JVM
   hygiene. Never run the forbidden EV9A namespace or a broad structural suite.

## Do NOT touch

- DET228-233, `specs/*.allium`, schemas, reducers, interface, Grain stores or
  processor, glossary, ADRs, or unrelated commands.
- Replay payload-corruption behavior, mixed/systemic policies, identity
  convergence, Review completion, EV5B, EV11, EV9PI, or DET170.
- No mock, stub, TODO, skeleton, sleep, process-local lock, bare append, new
  processor, backend-specific workaround, commit, stage, deploy, or publish.

## Live QA the orchestrator will run

- DET233 twice fresh and the bounded DET228-233 surface.
- Exact history proof: successful `:events []` public replay, zero new fact and
  zero new transaction, unchanged complete history and projections.
- Explicit-empty-vector mutation RED and byte-exact restoration.
- Source audit of Grain truthiness and memory/SQLite/PostgreSQL append semantics.
- `/weed`, Allium warning baselines, Polylith check, diff/hash/JVM hygiene.

## Dependency rule

This handoff is derived from the actual accepted SourcePass reconciliation event,
replay branch and Grain v2/v3 signatures. Do not invent a parallel replay API.
Any Review-fence handoff must be written only after this slice lands and passes
fresh `/inspect-orc`, using the actual resulting command shape.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

## Report back

- Exact file/hash, RED/GREEN/mutation/adjacent results.
- Proof the handler omits the event key and Grain never calls append, while the
  public response remains a successful `:events []` replay.
- `7 obligations, M covered, K uncovered`; every divergence, mock, stub, TODO,
  skip, skeleton, bare append, misstep, and unverified claim.
