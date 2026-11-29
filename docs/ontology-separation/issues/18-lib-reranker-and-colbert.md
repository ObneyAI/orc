# 18. Reranker protocol and the ColBERT companion moved into the lib

**Type:** AFK
**Repo / lane:** lib
**User stories:** 27, 28 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
A Reranker protocol returning per-call status. ColBERT moves from ORC into a lib companion:
- the ORC registry dependency is removed
- it is both an index (the `:colbert` signal) and a reranker
- incremental add and remove, with compaction into generations
- tenant-scoped generations
- correct lifecycle events and true model label
- its own JVM test run

## Acceptance criteria
- [ ] E12: the ColBERT signal works alone and fused; core-only has no ONNX
- [ ] E9: tenant isolation
- [ ] The ColBERT golden parity fixtures still match
- [ ] The P-D measurement is recorded

## Spec obligations covered
prose.RerankerProtocol, prose.OptionalCompanions (prose IDs fixed when slice 02 tends the lib spec)

## Blocked by
15

## Prototype gate
P-D: measure incremental update against generation rebuild latency before the handoff (informs, does not change, the recorded decision).

## Handoff dependency
Write the handoff after slice 15 lands, using its real Index protocol.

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

## Split (after P-D)
- **18a: the Reranker protocol (core).** It defines `:ontology/rerankers`, the request keys `:rerank` and `:rerank-depth`, statuses per call, and loud failure unless the search is `:partial`.
- **18b: the late-interaction index kind (core).**
  - A late-interaction model protocol: a document gives passages of token rows with a skip mask, and a query gives token rows.
  - Exact MaxSim in primitive loops over arrays prepared once. P-D found today's loop about eight times slower than the arithmetic.
  - A compact binary encoding for index entries, which EDN cannot hold at the size of token rows.
  - The `:late-interaction` signal is served from such an index.
- **18c: the ColBERT companion.**
  - The DJL OnnxRuntime encoder, passage splitting and skiplist, implementing the model protocol.
  - A ColBERT reranker.
  - It is held to the ColBERT golden parity fixtures, and its own JVM test run covers E12 and E9.
- **The ORC side** (removing `colbert-service` and repointing to the companion) stays in ORC's O1b slice and slice 31.

