# Handoff: slice 21 (freeze the learning oracle, E13 and E17)

You are a fresh implementation agent. This brief is self-contained.

## Goal
Capture the **oracle** that later slices must reproduce exactly. Later slices move ORC's description claims and Living Descriptions into a graph library. They must produce byte-for-byte the same results today's code produces.
- You capture **logs**: the ordered events today's real write paths emit.
- You capture **outputs**: what today's read models fold those logs into.
- You commit both as test fixtures, with a self-check test proving that folding each frozen log through **today's** read model reproduces its frozen outputs.

Today's event names are the "legacy" names a later slice renames, so these logs also serve as the legacy-name oracle (E17).

**This slice adds fixtures and tests only. It must not change any source file.**

## Environment
- **Your worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-21`, branch `slice/21-learning-oracle`, branched from the port (main-line ORC with the ontology rewired onto the standalone lib).
  - Work ONLY in this worktree.
  - Do **not** commit. Leave every change uncommitted; the orchestrator inspects and commits.
- **Reference docs** (read-only, in the arc worktree):
  - `/Users/darylroberts/Desktop/Code/orc-ontology-separation/docs/ontology-separation/` (DECISIONS.md, PRD.md, issues/)
  - `/Users/darylroberts/Desktop/Code/orc-ontology-separation/CONTEXT.md` (glossary: use its terms, e.g. **Description claim**, **Living Description**, **Description target**)
- **Running tests** from the worktree root: `clojure -M:dev:test -e "(require 'clojure.test '<ns>) (clojure.test/run-tests '<ns>)"`. The `:dev` alias carries the required JVM flags. Keep one JVM at a time; don't leave REPLs or JVMs running.
- **Test infrastructure:**
  - `components/ontology-service/test/ai/obney/orc/ontology/test_helpers.clj` provides `create-test-context`, a real in-memory Grain store.
  - The consolidation reflection LLM is stubbed with the `with-reflection` macro in `components/ontology-service/test/ai/obney/orc/ontology/cc5_consolidator_deltas_test.clj`. Reuse that pattern.
  - Never call real LLMs or download models in this slice.

## Read first (paths relative to your worktree)

All write paths share one choke point for claims: the `record-claim-deltas` command handler in `components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj` (around line 1043). Its compare-and-set (CAS) on the claim-set version is near line 426.

The fold: `assemble-body` is in `core/logic.clj` (around 11037). The claim-delta fold is near 10258, the claim-id derivation near 10496, retirement near 10738-10803, and status gating near 10524-10632. The read models are in `core/read_models.clj`: `descriptions` (near 33) and `claim-guard` (near 9). The public accessors are in `interface.clj`.

**Producers to drive:**
- **The consolidator claim path:** `consolidate!` → `consolidate-claims!` → `record-claim-deltas!` in `core/todo_processors.clj` (around 990-1250, entry `consolidate-on-request` near 1508). Also the legacy backfill (`maybe-backfill-legacy-body!` near 1019), the body path (`consolidate-body!` near 1164), the evidence guard and promotion exclusions, and stale-version refusals.
- **Classification-time capture** in `components/orc-service/src/ai/obney/orc/orc_service/core/todo_processors.clj`:
  - CV-1 `capture-classification-signature!` (near 5126)
  - family-birth claims `birth-description-claims!` (near 5172)

  Drive them through their real functions where practical. Otherwise send `record-claim-deltas` with exactly the delta shapes those functions build, and say which you did.
- **Emitted-tree enrichment** (`on-emit-enrich-tree-class`, ontology `todo_processors.clj` near 161/1391) and **campaign corroboration** (near 262/1400).
- **Wholesale bodies:** the `record-*-description` commands (`commands.clj` 970-1021) at node-type, node-instance and tree-fingerprint granularity, including a behavioural-subtree body.
- **Mints:** `mint-behavioral-subtree` (near 1586), `mint-domain-child` (near 739), and a small subset of `seed-baseline-corpus!` (near 371).

## Exact change
1. **Fixtures directory:** `components/ontology-service/test/ai/obney/orc/ontology/fixtures/separation_oracle/`.
   - One EDN file per scenario: `{:scenario <kw> :covers [<write paths>] :events [<full event maps in append order, INCLUDING :event/id, :event/type, :event/tags, timestamps and body>] :outputs {:descriptions <the folded descriptions read-model state for every target touched: current body, claims, retired claims, claim-set version, history> :claim-guard <state>}}`.
   - Keep `:event/id`, because claim identities derive from it.
2. **Capture namespace** (test source): `ai.obney.orc.ontology.separation-oracle-capture`.
   - Drives each scenario on a fresh `create-test-context` store with the reflection stubbed.
   - Reads the resulting events back from the store in order, folds them, and writes the scenario file.
   - Document at the top how to regenerate. Regeneration is a deliberate act, and the frozen files are the oracle.
3. **Self-check test:** `ai.obney.orc.ontology.separation-oracle-test`.
   - For every scenario file, fold `:events` with the **same fold functions the read models use**: a pure reduce, no store.
   - Assert equality with `:outputs`.
   - Also assert the scenario set covers every write path listed above. Keep a coverage map in the test and fail if a path is missing.

## TDD cycle list (one at a time: red, then green)
1. The self-check test over an empty scenario index fails on the coverage map (red).
2. Scenario A, consolidator claim path: add, support, contradict and edit operations over several consolidations (reflection stubbed).
3. Scenario B, legacy backfill: a body becomes claims.
4. Scenario C, classification-time deltas: CV-1 capture plus family-birth claims.
5. Scenario D, emitted-tree enrichment (strength on success, weakness on failure, edit and support) plus campaign corroboration (verdict-corroborations).
6. Scenario E, the claim lifecycle edges:
   - retirement at exhausted support
   - an authored claim validated at creation
   - status demotion and validation
   - a stale-version refusal
   - an excluded ungrounded delta (claim-guard)
7. Scenario F, wholesale bodies (node-type, node-instance, tree-fingerprint, behavioural subtree) plus a behaviour mint plus a domain-child mint plus a seed subset.
8. Scenario G, interleaved targets with several versions, so history accumulates.

## Do NOT touch
- Any file under any `src/` directory: this slice is fixture-only.
- Any `.allium` file.
- The arc worktree.
- Other slices' areas.

Do not change production behaviour to make capture easier. If a producer cannot be driven, say so.

## Live QA the orchestrator will run
- Re-run the self-check test.
- Re-run one capture, and check the new file folds consistently.
- Spot-check fixtures against the source.
- Confirm no `src/` file changed (`git status`).
- Confirm coverage of every write path.

## Report back
1. Files created.
2. Test output, pasted.
3. The coverage table (write path, scenario, driven how: real producer or equivalent command).
4. Anything not captured, and why.
5. Any surprising current behaviour you observed, recorded as a finding and not "fixed". Example: a wholesale write replacing a claim-backed body.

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

