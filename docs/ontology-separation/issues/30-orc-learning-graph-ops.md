# 30. Learning graph operations on the public API

**Type:** AFK
**Repo / lane:** orc
**User stories:** 42 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
These move to the public lib API:
- classifier children
- incoming `composesInto` through the inverse
- the harvest ancestor walk and `harvest-body`
- domain-family nearest, through search with graph and embedding signals at the current settings

## Acceptance criteria
- [ ] The domain-child mint's birth embedding goes through the lib Embedder and index; ORC's `:ontology/concept-embedded` write in the mint is removed (moved here from slice 36)
- [ ] Classifier and harvest outcomes match the fixtures
- [ ] Domain-family nearest is identical

## Spec obligations covered
WorkedPatternsAreProvenNotMerelyRecent, OfferedPatternsAreUsable (CustomOntologyMutation)

## Blocked by
12, 28

## Behaviour preservation
Parity is required: identical rankings and outcomes.

## Handoff dependency
The handoff is written when this slice is picked up, from the real APIs of its blockers. It is never pre-written.

## Process
ORC process: focused tests plus live QA. The port's strict `scripts/lint.sh`. Refresh `target/ontology-spec` after any lib change, then run `allium check` and `allium analyse` (zero errors). Run both `clojure -M:poly test` and the `:dev` focused runs.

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

## Split (from a full map of ORC's managed-graph reads)
- **30a: a family's identity in the learning ontology.**
  - The family's target carries its domain label and birth description, and the mint event carries the birth description for replay.
  - The six family reads use the `DomainFamily` class and its `skos:broader` parent: the family list, a parent's families and their labels, a class's label, a family's parent, and newborn status.
- **30b: structure.**
  - The walk-down children are incoming `instanceOf` on the tree class.
  - The `classify-behaviors` composers are incoming `composesInto` on both the tree-class and the observed-tree target of the context id, because the managed graph conflated the two.
  - The harvest ancestor walk follows `skos:broader` between behaviors.
- **30c: domain-family nearest.**
  - It uses the library's search over the learning ontology: graph from the seed classes, plus embedding over a vector index of family birth descriptions through the `embed-djl` companion.
  - ORC's context gains the index keys, which ORC sets nowhere today.
  - It may need two library request options so results stay identical: graph traversal limited to hierarchy relations, and an embedding similarity floor of 0.0.
  - The mint's `:ontology/concept-embedded` write and the managed birth embedding go.

