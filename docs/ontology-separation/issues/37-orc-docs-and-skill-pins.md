# 37. Rewrite the docs; fix the skill pins

**Type:** AFK
**Repo / lane:** orc
**User stories:** 54 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
Rewrite the ontology docs, RLM guide, pattern-recording doc, ontology-service README and ColBERT integration doc for the separated design. Fix the skill references and pins.

## Acceptance criteria
- [ ] No doc describes a removed path
- [ ] Skill pins point at existing roots

## Spec obligations covered
none

## Blocked by
31, 34, 35, 36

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

## Found in slice 31c: docs that still describe the deleted reindex machinery
- `docs/GETTING-STARTED.md` (`bootstrap-reindex!`, around lines 1162 and 1373) and `docs/SELF-IMPROVING-LOOP.md` (around 905 and 923).
- `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`: DET-E2E-089 and 090 were deleted with their tests, and DET-E2E-286 cites the forced-reindex processor.
- `orc-skills/orc-researcher-pattern-reuse/references/corpus-and-controls.md` (lines 40, 43 and 130), and its copy in the standalone orc-skills experiments.
- `specs/COVERAGE.md` (around 969 to 979, the RR-24 forced reindex).
- `docs/COLBERT-INTEGRATION.md` (line 105) and `docs/RLM-GUIDE.md`.
- `development/bench/SETUP.md` (line 158): `seed-corpus-and-build-index!` is now `seed-corpus!`.
- `components/ontology-service/deps.edn`: comments on lines 17 to 23 about the reindex paths and the deleted `reindex_processor` test.
- These are history, kept as written: the ADRs, PRDs, issues and build-timeline records that mention the reindex.

## Found in slice 24: docs that still describe `colbert-service` or the `orc-colbert` package
- `docs/COLBERT-INTEGRATION.md`: the whole guide describes the retired service (creating an index, `:colbert-index-id`, three-signal hybrid search). Rewrite it for the library companion: a host declares the description and family indexes on the companion's model.
- `docs/PACKAGES.md`, `docs/COMPONENT-MAP.md`, `docs/ARCHITECTURE.md`, `docs/GETTING-STARTED.md` (hybrid search around line 1092) and `README.md`: the `orc-colbert` package, the `colbert-service` brick and the third retrieval signal.
- `docs/adr/0002-pure-jvm-colbert-signal.md`: history, kept as written, with a status line naming its successor (the library's ColBERT companion, decision D1).
- `orc-skills/orc-runtime-bootstrap/SKILL.md` and `references/runtime.md`, `orc-skills/SOURCE-STATUS.md`, `orc-skills/orc-researcher-pattern-reuse/references/corpus-and-controls.md`: the service and its package.
- `.claude/skills/grain-command-handler/SKILL.md` and `.claude/skills/grain-service/SKILL.md`: examples that use `colbert-service` as the sample component.
- `development/bench/SETUP.md`: the ColBERT setup steps.
- These are history, kept as written: the build-timeline records, handoffs, issues and the LMDB crash dossier.

## Found in slice 23b and the dead-code re-grep: docs that describe deleted functions
- **ORC's own embedding functions are gone.** ORC's public `embed-text`, `embed-texts-batch` and `cosine-similarity` were deleted in 23b; text embedding is the library's `Embedder` protocol and its `embed-djl` companion, and cosine is the library's `cosine-similarity`. Docs that still show them:
  - `docs/GETTING-STARTED.md` (the `embed-text` section, around 1020–1041)
  - `docs/ONTOLOGY.md` (around 40–45, 2096–2104 and 2356)
- **The domain penalty's embedding backend** takes a host embedder from the context (`:domain-penalty-embedder`), else the companion. Document this where the penalty's configuration is described.
- **`docs/ONTOLOGY.md` still describes deleted features as current:**
  - the legacy context API: `build-ontology-context`, `build-ontology-context-with-embeddings` and `format-context-for-llm`
  - the deleted retrieval functions (`find-similar-trees` and its group)
  - hybrid pattern search, tree-profile embeddings, learned rules, temporal scoring
  - "Pattern D"
- **`docs/PATTERN-RECORDING.md`:** the retrieval functions, `:self-learning?` and learned rules.
- **`docs/RLM-GUIDE.md` (around 687–749)** still says `:self-learning?` turns on retrieval. Nothing reads that key now, and a user-written `:context` is dropped (slice 35).
- **`components/ontology-service/README.md`:**
  - the legacy context API (around 63–69)
  - the retrieval functions (around 144–174)
  - `propose-failure-subtype` (181)
  - the "MCP Server" section (222–236), which names a `:ontology-server` alias that exists in no `deps.edn`
  - line 248
- **The deleted MCP doc** is still linked from `docs/README.md:68` and `components/ontology-service/README.md:8,236`.
- **A false claim about schemas.** `D10-ALIAS-TABLE.md` (around line 86) says the `tree-profile-embedded` schema stays readable, but slice 23 deleted it, with `concept-embedded`, `evaluation-embedded` and `embedding-model-configured`. Legacy events of those types still read, because Grain validates only on append. Correct the table, which is a living reference. `handoffs/34` is history and stays as written.
- **`docs/issues/doc-overhaul/DOC-21-pattern-recording.md`** names the deleted retrieval functions. It is history, so keep it as written.
