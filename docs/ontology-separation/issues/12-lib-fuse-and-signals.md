# 12. `fuse`, BM25, and search with selectable signals and failure semantics

**Type:** AFK
**Repo / lane:** lib
**User stories:** 18, 19, 20, 21 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
Search takes:
- public weighted RRF `fuse` over any result lists
- public BM25
- `:signals`: any subset of graph, lexical, embedding and ColBERT; the ColBERT and embedding signals are wired later
- multiple ontologies
- `:on-signal-failure` (fail, or partial with per-signal status)

Also included: generic recipes, and the pure helpers ORC still needs promoted to a public namespace.

## Acceptance criteria
- [ ] Search and read options follow the unsupported-field rule from slice 03: an unknown option is rejected by name, never ignored
- [ ] E12 (graph and lexical part): each signal alone and both fused
- [ ] An explicitly requested missing signal returns an anomaly naming it
- [ ] A failed signal fails the search unless partial is chosen
- [ ] Fusion weights are effective

## Spec obligations covered
prose.SignalSelection, prose.SignalFailureIsLoud (prose IDs fixed when slice 02 tends the lib spec)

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
