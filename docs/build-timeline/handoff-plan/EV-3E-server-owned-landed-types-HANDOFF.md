# EV-3E handoff — server-owned landed types

## Status

EV-3D made prior and landed Model-spec revisions server-owned for addressed Source passes. Final `/inspect-orc`
proved the remaining ownership hole: `:landed-types` still comes from the caller. A real landed Account plus persisted
key `[account id]`, Model update to `[email]`, and caller `:landed-types #{}` returns success and runs Extract.

## Read first

Read `AGENTS.md`, onboarding memory, ORC principles, `/tdd`, EV-3B/C/D handoffs, Carry-forward/landed-keying spec,
ADR-0002, central evolver, graph-context/landed-type projection API, and protected RED completely.

## Protected RED

`components/ontology/test/ai/obney/orc/ontology/ev3_server_owned_landed_types_inspection_test.clj`

SHA-256 `55bde40f8dd51b976748bef0020600532164ebdb6b7dca36fdbde5eca300e6a0`.

RED: 1 test / 7 assertions / 2 failures. Actual success + Extract 1; expected landed-keying refusal + Extract 0.

## Vertical cycles

1. Verify hash and reproduce RED unchanged.
2. For addressed passes, derive landed entity types from the pass-owned ontology's real graph/read projection before
   Model→reconcile→Extract. Never trust caller `:landed-types`. Preserve the legacy no-pass seam.
3. GREEN protected test: `:failed-at-landed-keying`, Extract 0, no EV-2 proposal, correct decision/refusal facts.
4. Add one public tracer at a time for caller overstatement and understatement, empty graph, and type-name
   canonicalization. Server projection alone decides; no caller value may create or suppress a conflict.
5. Verify the same projection snapshot is used consistently with the pass-owned prior and pre-Extract verdict.
6. Run cumulative EV-3, EV1/2, IK/refusal/graph-context/model/pipeline suites, ontology brick, poly check, hashes/diff,
   JVM hygiene. Report no provider-live claim.

Stop on ambiguity. Do not broaden to EV-14.

## Do NOT touch

`specs/*.allium`, docs/ledgers/issues/ADRs/glossary, protected tests, EV1/EV2 semantics, ORC/SIO, EV14,
R-inject/harvesting, behavior-memory ontology, unrelated dirty work. No stage/commit/deploy.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Use real Grain commands/events/projections. Report exact RED/GREEN, landed projection, Extract calls, domain facts,
missteps, divergence and obligation coverage. No EV-3 acceptance claim.
