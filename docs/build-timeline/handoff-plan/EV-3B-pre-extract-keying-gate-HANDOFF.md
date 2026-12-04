# EV-3B handoff — pre-Extract keying gate

## Status

EV-3A repaired the real published reconciliation schema. Renewed `/inspect-orc` then proved the next real defect:
the pipeline's deterministic reconciliation/condition knows only Carry-forward consistency. Vocabulary and landed
keying are checked by the outer wrapper only after Extract returns, so an unresolved mismatch extracts once per
Model re-ask before being refused.

## Read first

Read completely: `AGENTS.md`, onboarding memory, `docs/ORC-PRINCIPLES.md`, `/tdd`, EV-3 issue + continuation
handoff, `specs/ontology.allium` Carry-forward/keying rules, ADR-0002, `model_subbehavior.clj`,
`central_evolver.clj`, EV-2 public contract/tests, IK-3a/IK-4 tests, and the protected RED below.

## Protected RED

`components/ontology/test/ai/obney/orc/ontology/ev3_pre_extract_keying_order_inspection_test.clj`

Hash: `47f83cecfbec0030f7aa0a98826cedcfa56c3eb31d7543711f979e12c9c030fc`

Real registered/published pipeline + real EV-1/SourcePass/EV-2 projections. Result correctly refuses and records the
decision/proposal, but Extract count is 2 instead of 0:

```text
1 test / 6 assertions / 1 failure / 0 errors
expected Extract count 0, actual 2
```

## Exact change and vertical cycles

1. Reproduce the unchanged RED.
2. Move the deterministic vocabulary-keying and landed-keying verdicts required by EV-3 into the actual
   pre-Extract reconciliation boundary. Thread the necessary vocabulary, landed prior, and landed-type context into
   that node without letting the Model author ownership state.
3. The condition must block Extract for any unresolved vocabulary mismatch or landed re-key. Preserve enough
   structured output for the outer boundary to spend its bounded Model re-ask and, after exhaustion, record the
   exact EV-3 decisions and matching EV-2 proposal/refusal facts. Do not treat a proposal as authorization.
4. Make the protected unlanded test GREEN: final `:failed-at-keying-gate`, decision projected, EV-2 proposal surfaced,
   Extract count exactly 0 across all attempts.
5. Add one public/registered durable tracer for landed re-key + matching intent: final
   `:failed-at-landed-keying`, zero EV-2 proposals, Extract count 0. Witness RED then GREEN one test at a time.
6. Attack malformed/mismatching intents and command rejection for partial side effects. A proposal is recorded only
   when it exactly matches an actual unlanded disagreement and carries nonblank justification.
7. Run all EV-3/EV-3A, IK-3a/IK-4, EV-2, Model/pipeline/refusal regressions, ontology brick, poly check, hashes/diff.

Do not delete the existing outer refusal/re-ask machinery blindly: refactor so one verdict is computed consistently
and surfaced through the real pipeline, while the wrapper owns authorized domain facts. Reconciliation remains
deterministic `:code` plus condition; no second LLM, no mega code node, no host loop.

## Do NOT touch

- `specs/*.allium`, docs/ledgers/issues/ADR/glossary, protected tests.
- EV-1/EV-2 public command semantics, ORC engine, SIO library, EV-14 canonical root.
- R-inject/harvesting, behavior-memory Ontology/routing, unrelated dirty work.
- Stage/commit/push/deploy/cleanup.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Use real Grain commands/events/projections, explicit tenant authorization, reasoning-first Model output, no
truncation/domain leakage. Report exact RED/GREEN, projection facts, divergences, missteps, and gaps. Do not claim
EV-3 acceptance; the orchestrator must independently inspect again.
