# 10. Write-once and identity-stable rules (G4); schema evolution; metadata update

**Type:** AFK
**Repo / lane:** lib
**User stories:** 14, 15, 16 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
Write-once properties and identity-stable classes are enforced against every writer. Schema and ontology metadata change through `prepare`, in the same commit as the data that needs them. A change that would invalidate existing data is rejected, with the violations listed.

## Acceptance criteria
- [ ] E20: rename, merge and delete of an identity-stable concept are rejected
- [ ] A write-once value cannot change
- [ ] An invalidating schema change is rejected with its violations
- [ ] Inline predicates commit with their data

## Split (decided while preparing the slice)
- **10a:** write-once fields and identity-stable classes. Tests: `immutability_test`. Handoff: `handoffs/10a-lib-immutability.md`.
- **10b:** changing existing class declarations and predicate policies, validated against existing data with every violation listed; cycle checks for changed hierarchies; updating ontology metadata through `prepare`. Its handoff is written after 10a lands.

## Spec obligations covered
prose.WriteOnceProperties, prose.IdentityStableClasses, prose.SchemaEvolutionValidated (prose IDs fixed when slice 02 tends the lib spec)

## Blocked by
08

## Handoff dependency
The handoff is written when this slice is picked up, from the real APIs of its blockers. It is never pre-written.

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
