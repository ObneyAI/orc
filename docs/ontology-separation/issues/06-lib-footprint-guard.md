# 06. Footprint guard and one revision per append (D8)

**Type:** AFK
**Repo / lane:** lib
**User stories:** 8, 9 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
A write conflicts only with concurrent changes to its footprint: the concepts it read or changed, the relationships it touched, the identifiers and URIs it claims, and the hierarchy it validated (the outgoing hierarchical edges of the visited ancestors). The functional and disjointness footprints arrive with those checks in slice 08.

Schema writes, policy writes, resolution imports and an explicit `:expected-revision` keep the whole-ontology guard. Revisions advance once per append; results and retries read their revision from the log.

## Acceptance criteria
- [ ] E14 (lib part): unrelated concurrent writes both commit
- [ ] Overlapping writes conflict
- [ ] A concurrent X→Y / Y→X cycle is caught
- [ ] Revisions are dense and advance once per append
- [ ] Snapshots never show half an append

## Spec obligations covered
prose.FootprintConflicts, prose.OneRevisionPerAppend (prose IDs fixed when slice 02 tends the lib spec)

## Blocked by
05

## Prototype gate
Uses the P-A findings.

## Handoff dependency
Write the handoff after slice 05 lands, using its real guard API.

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
