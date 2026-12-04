# EV-3C handoff — Source-pass ownership at the Model/Extract boundary

## Status

EV-3B moved vocabulary and landed-keying verdicts before Extract. Independent `/inspect-orc` then found a
cross-source ownership defect: `delegate-model-extract!` resolves the prior and records facts from the producer-owned
Source pass, but sends the independently supplied caller `:source` to Model/Extract. Pass A plus source B therefore
extracts B against A's prior and records the resulting decision on A.

## Read first

Read completely: `AGENTS.md`, the ORC/Grain onboarding memory, `docs/ORC-PRINCIPLES.md`, `/tdd`, EV-3 issue,
EV-3B handoff, the Carry-forward and Source-pass obligations in `specs/ontology.allium`, ADR-0009,
`central_evolver.clj`, EV-1/EV-2 command and projection seams, and the protected RED below.

## Protected RED

`components/ontology/test/ai/obney/orc/ontology/ev3_source_pass_ownership_inspection_test.clj`

SHA-256: `2881335c832d6d8a39fe5a28b2a7616b8b72bec6852abfd0632a436cc2afef49`

Reproduced twice through the real registered/published pipeline:

```text
1 test / 5 assertions / 1 failure / 0 errors
```

Pass A owns a real prior. The caller supplies Source B. The pipeline succeeds and records the decision on A, while
Extract observes B.

## Exact change and vertical cycles

1. Reproduce the unchanged protected RED and verify its hash.
2. Make the projected Source pass authoritative whenever `:source-pass-id` is supplied. Validate the pass and its
   owning Evolution run before Model, Extract, an offer, a decision, or a proposal can run. Do not combine pass-owned
   state with caller-owned source evidence.
3. Make the protected test GREEN through the public registered pipeline. Prefer a loud ownership rejection when a
   supplied source conflicts with the pass; if the existing public contract clearly defines authoritative rebinding,
   prove that exact behavior and explain why. Never silently accept the mismatch.
4. Add one public durable tracer at a time for missing pass, pass belonging to a different ontology/run context, and
   matching pass/source. Rejections must have zero Model/Extract calls and zero EV-3/EV-2 facts. The matching path must
   retain the EV-3B pre-Extract behavior.
5. Attack duplicate/equivalent source descriptors and map key ordering so ownership uses the producer's pass identity,
   not an ambiguous source search or unstable serialization.
6. Run EV-3/3A/3B, EV-1/EV-2, IK-3a/IK-4, refusal, Model/pipeline regressions, ontology brick in a fresh bounded JVM,
   poly check, protected hashes, diff/staging, and JVM hygiene.

Do not change the protected test merely to choose the implementation. Stop if the intended public mismatch outcome is
genuinely ambiguous in the spec/API. Do not broaden into EV-14 canonical-root composition.

## Do NOT touch

- `specs/*.allium`, docs/ledgers/issues/ADR/glossary, or protected tests.
- EV-1/EV-2 event semantics, ORC engine, SIO, EV-14 canonical-root work.
- R-inject/harvesting, behavior-memory ontology/routing, or unrelated dirty files.
- Stage, commit, push, deploy, or clean user-owned artifacts.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Use real Grain commands/events/projections and explicit tenant authorization. Report exact RED/GREEN, Model/Extract
call counts, projected facts, divergence classification, missteps, and gaps. Do not claim EV-3 acceptance; the
orchestrator independently inspects the repair.
