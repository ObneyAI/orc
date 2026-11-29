# 13. Bounded reads at scale (G5)

**Type:** AFK
**Repo / lane:** lib
**User stories:** 29 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
Reads and traversals no longer rebuild full state on every call.

## Acceptance criteria
- [ ] E18: reads at about 40k concepts plus claims stay within a stated budget, measured on in-memory and SQLite

## Spec obligations covered
prose.BoundedReads (prose IDs fixed when slice 02 tends the lib spec)

## Blocked by
11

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

## Split (from the first E18 measurement)
- **13a: bounded writes.** Event tagging diffs whole state maps on every non-delta write, so a write grows from 3 ms to 37 ms between 4k and 40k concepts. Reads are already flat in a running process.
- **13b: incremental index catch-up and persistence.** Each catch-up recomputes every covered entry and rewrites the whole index snapshot, at 275 ms per change at 20k concepts. It needs change files over a base generation, with compaction, keeping the P-B atomicity and cross-process locking.

