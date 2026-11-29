# 15. Index definitions, Embedder, derived vector index and checkpointed catch-up

**Type:** AFK
**Repo / lane:** lib
**User stories:** 22, 23, 24, 26, 31 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
The index layer:
- **Index definitions:** which fields of which classes are covered, derived fields included.
- **Embedder protocol** with a fake for tests.
- **Derived vector index:** `:embedding` is removed from concepts and stripped from legacy events (read-model version bump). Import resolution embeds incoming text and reads the caught-up index.
- **Checkpointed catch-up:** the checkpoint is stored with the snapshot and keyed by store, tenant, definition, model and generation. It is atomic and never moves backwards. Generations are activated by atomic swap. A stable `:ontology/store-id` is required.

Search catches up before reading by default (`latest`, or `available`).

## Acceptance criteria
- [ ] E5: auto-embed; a model change re-embeds with no concept events; the rebuilt top-k matches
- [ ] E9: tenants have isolated indexes
- [ ] E15 (lib part): a just-written concept is searchable immediately
- [ ] Index lifecycle never touches revisions or guards

## Split (decided while preparing the slice)
- **15a (additive):**
  - the Embedder protocol, with a fake for tests
  - index definitions, which fields of which classes, as host configuration
  - the directory-backed index store with checkpointed catch-up, following prototype P-B (per-key in-process and file lock, snapshot and checkpoint in one file, atomic generation pointer, stable `:ontology/store-id` required)
  - the search embedding signal reading the caught-up index, `latest` by default or `available`
  - an explicit catch-up call for hosts
  - The existing `:embed-query` path keeps working until 15b.
- **15b (breaking, coordinated):** `:embedding` and `:embedding-model` leave concepts, legacy events are stripped on apply (projection generation raised), and import resolution embeds through the index.
  - ORC writes embeddings onto concepts today (`embed-stored-concept!`), and only slice 23 removes that.
  - So 15b merges in the same step as ORC's removal of its embedding writes. ORC builds against the lib checkout, and an earlier merge would break it.

## Spec obligations covered
prose.DerivedIndexes, prose.CheckpointedCatchUp (prose IDs fixed when slice 02 tends the lib spec)

## Blocked by
12

## Prototype gate
P-B: prototype checkpoint storage and atomic generation swap across two processes before writing the handoff.

## Handoff dependency
Write the handoff after P-B and slice 12.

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
