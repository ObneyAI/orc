# 38. Migrate sormo

**Type:** HITL
**Repo / lane:** sormo
**User stories:** 56 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
sormo moves to the lib's public read API and the vector index, replacing the deleted ORC read models and its embed commands.

## Acceptance criteria
- [ ] E6: sormo's real read paths work on the new lib

## Spec obligations covered
none (outside repo)

## Blocked by
01, 15

## Handoff dependency
The handoff is written when this slice is picked up, from the real APIs of its blockers. It is never pre-written.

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

## Found in slice 23
- **What sormo uses from ORC today:**
  - `orc-ontology/hybrid-search` with `{:signals #{:embedding}}`, in `defquery :knowledge relevant-beliefs`
  - the command `:ontology/embed-concepts-batch`, from the processors `index-semantic-concept` and `repair-semantic-index`
  - a projection named `:ontology/concept-embeddings`, which no ORC or library read model provides
- **What slice 23 removes from ORC:** `hybrid-search` and the embedding commands. Library slice 15b then removes `:embedding` from concepts.
- **The migration:** sormo defines a vector index over its concepts with an Embedder (the library's `embed-djl` companion) and searches with `ontology/search` and `:signals #{:embedding}`. The index catches up on read, so the two processors that embed on create and repair have nothing left to do.


## Decided in the end-of-arc grill: ORC no longer re-exports library functions
Slice 36d deletes ORC's re-exports of generic library functions (`create-ontology!`, `create-concept!`, `update-concept!`, `get-ontology`, `get-concept-by-uri` and the rest). Every call this consumer makes to them through `ai.obney.orc.ontology.interface` switches to `ai.obney.ontology.interface` directly. Find them with `grep -rn 'ontology/\(create-ontology!\|create-concept!\|update-concept!\|get-ontology\|get-concept-by-uri\|get-concepts\)'` in the consumer's `src`.
