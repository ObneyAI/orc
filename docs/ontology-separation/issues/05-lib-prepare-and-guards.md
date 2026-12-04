# 05. Batch `prepare` with chaining, a combinable guard and the merge helper (G2)

**Type:** AFK
**Repo / lane:** lib
**User stories:** 5, 6, 7 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
A general `prepare` validates any batch of lib operations against current state. It returns events, results and a combinable guard, and accepts an earlier prepared batch (chaining).

The merge helper combines guards into Grain's single compare-and-set check:
- types are the union; tags are the intersection
- `:after` is required on every guard, and the minimum is used
- limit and reverse apply only after each guard re-filters its view
- merged guards can be merged again

`prepare-vocabulary` and the single-operation functions are rebuilt on `prepare`.

## Acceptance criteria
- [ ] A host command commits lib events plus its own events in one append under a merged guard (in-memory and SQLite)
- [ ] A chained batch can link a concept created earlier in the same batch
- [ ] Merged guards can be merged again and reject exactly when any input guard would
- [ ] Every existing lib test still passes through the rebuilt single-operation functions

## Spec obligations covered
prose.PreparedBatchesChain, prose.GuardsMerge (prose IDs fixed when slice 02 tends the lib spec)

## Blocked by
03, 04

## Prototype gate
P-A: prototype the guard merge, footprint guard and revision derivation against Grain's in-memory and SQLite stores before writing the handoff.

## Handoff dependency
Write the handoff after P-A, using its findings.

## Process
Lib process: spec obligations are mapped in `specs/test-coverage.json` (`python3 scripts/check_obligations.py`), plus `./scripts/lint.sh` and `clojure -M:test`.

## Disciplines
These are the Core disciplines from the global CLAUDE.md, copied verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Subagents never edit `.allium` files. The orchestrator is the only spec writer.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A generated test that passes before implementation is a finding, not a success.

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
