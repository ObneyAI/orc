# EV-3D handoff — server-owned prior on addressed Source passes

## Status

EV-3C made Source-pass identity authoritative for Source/Ontology/run. Final `/inspect-orc` found that the inner
Model→Extract seam still falls back to caller-supplied `:prior-model-spec-revision` when the addressed pass has no
projected current revision. A true first pass can therefore receive a fabricated prior while its durable projection
honestly records no prior offer.

## Read first

Read completely: `AGENTS.md`, onboarding memory, `docs/ORC-PRINCIPLES.md`, `/tdd`, EV-3 issue and EV-3B/3C
handoffs, Carry-forward rules/invariant in `specs/ontology.allium`, ADR-0002, `central_evolver.clj`, EV-1 revision
projection, and the protected RED below.

## Protected RED

`components/ontology/test/ai/obney/orc/ontology/ev3_first_pass_prior_injection_inspection_test.clj`

Record its exact SHA-256 before work. It has been reproduced twice:

```text
1 test / 7 assertions / 1 failure / 0 errors
expected Model-observed prior [nil], actual caller-fabricated prior map
```

The other assertions prove the run succeeds, Extract executes once, and no prior-offer/decision/proposal fact exists,
so the fabricated context is otherwise invisible.

## Exact change and vertical cycles

1. Verify the protected hash and reproduce unchanged RED.
2. When `:source-pass-id` is supplied, derive prior context exclusively from the pass-owned Ontology+Source revision
   projection. If none exists, Model receives nil and no offer fact is created. Ignore/remove caller prior and landed
   fallbacks only inside this addressed-pass path; preserve the legacy no-pass injected seam unless its contract says
   otherwise.
3. Make the protected first-pass test GREEN through the registered/published pipeline.
4. Add one public durable tracer at a time proving: later pass gets the exact EV-1 revision despite a conflicting caller
   prior; true first pass cannot smuggle caller `:landed-model-spec` either; pass-owned prior and landed comparison remain
   consistent for pre-Extract keying.
5. Reject or neutralize any caller ownership field that could reintroduce mixed evidence. Verify zero fabricated offer,
   decision, or proposal facts on first pass.
6. Run cumulative EV-3/3A/3B/3C, EV-1/EV-2, IK/refusal/Model/pipeline tests, ontology brick, poly check, hashes/diff,
   and JVM hygiene.

Stop on ambiguity. Do not broaden into EV-14 or change the protected test.

## Do NOT touch

- `specs/*.allium`, docs/ledgers/issues/ADRs/glossary, protected tests.
- EV-1/EV-2 semantics, ORC/SIO, EV-14, R-inject/harvesting, behavior-memory ontology/routing.
- Unrelated dirty work; stage/commit/push/deploy/cleanup.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Use real Grain commands/events/projections. Report exact Model-observed prior, offer/decision/proposal projection state,
RED/GREEN, divergences, missteps, and gaps. No EV-3 acceptance claim.
