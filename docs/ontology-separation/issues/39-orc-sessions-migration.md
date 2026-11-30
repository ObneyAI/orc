# 39. Migrate orc-sessions

**Type:** HITL
**Repo / lane:** orc-sessions
**User stories:** 56 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
orc-sessions moves to the companion ColBERT dependency, migrates its ORC command sends (or relies on the aliases), and drops its tree-weakness assertion.

After slice 22, orc-sessions must also read ORC's learning events and read models under both name generations, through ORC's alias table (`name-aliases`, `name-types`):
- **Events read by legacy name only, which now miss new writes:** tree, node-type and node-instance description updates, consolidation requested, reflection evidence excluded, behavioural subtree minted, and task classified. They are read in its `pa6_*`, `pa8_*`, `ce7_*`, traffic and `pr5_w39` scripts.
- **A read model by legacy name, which is renamed to `:living-description/recent-consolidations`:** `:ontology/recent-consolidations`.
- **Commands sent by legacy name, which still work through the aliases:** request consolidation, assign task class, set evidence token budget, record tree-class description.
- Its build, end-to-end and description tests drop `build-ontology-context` and the tree-weakness command.

## Acceptance criteria
- [ ] Its end-to-end test passes against the split
- [ ] Every read of an ORC learning event or read model covers both name generations

## Spec obligations covered
none (outside repo)

## Blocked by
01, 22, 24, 34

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

## Found in slices 24 and 33a
- **Cut over before serving.** Run `ontology/cut-over!` for each orc-sessions tenant before it serves traffic; see `docs/ontology-separation/CUTOVER.md`. Readers see none of the earlier history until the cutover runs.
- **Stale ColBERT wiring.** orc-sessions still wires the retired `colbert-service` (`maybe-wire-colbert!`, `warm-colbert-corpus!`, the `:colbert` deps alias) and calls `bootstrap-reindex!`, which slice 31c deleted. Its host context must instead declare the description and family indexes on the library's ColBERT companion, as orc-dev's `ontology-host-context` does.


## Decided in the end-of-arc grill: ORC no longer re-exports library functions
Slice 36d deletes ORC's re-exports of generic library functions (`create-ontology!`, `create-concept!`, `update-concept!`, `get-ontology`, `get-concept-by-uri` and the rest). Every call this consumer makes to them through `ai.obney.orc.ontology.interface` switches to `ai.obney.ontology.interface` directly. Find them with `grep -rn 'ontology/\(create-ontology!\|create-concept!\|update-concept!\|get-ontology\|get-concept-by-uri\|get-concepts\)'` in the consumer's `src`.
