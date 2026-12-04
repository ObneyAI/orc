# Handoff: slice 21b (freeze the behaviour goldens)

You are a fresh implementation agent. This brief is self-contained.

## Goal
Later slices move ORC's retrieval, classification and graph operations onto a graph library's public API. They must produce **identical** behaviour. You capture **golden outputs** from today's unmodified code, through the seams those later slices will replay, and commit them with a self-check test proving today's code reproduces them.

**This slice adds fixtures and tests only. It must not change any source file.**

## Environment
- **Your worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-21b`, branch `slice/21b-behavior-goldens`, branched from the port (main-line ORC with the ontology rewired onto the standalone lib).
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

**R-Inject:** in `components/orc-service/src/ai/obney/orc/orc_service/core/`, both `logic.clj` and `todo_processors.clj`. The entry point is `apply-r05-classifier-context` (todo_processors around 5518). Also read its helpers `format-structural-section`, `format-seed-body`, `strip-claim-summary-section` (logic around 9946-9998), the domain-child line formatting (around 10112-10183), and `current-node-type-guidance`. Note the arms: treatment, claim-holdout and holdout.

**Classification:** `classify-task` and `classify-behaviors` in `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj` and `queries.clj`. Read:
- the reranker (around 5591-6248)
- the walk-down (around 6310-6528)
- the domain step and families (around 6923-7117, plus `nearest-families` near 6758)
- the domain penalty (around 7478-8168)
- `search-descriptions` (queries around 273)

Existing tests show how ColBERT and the reranker are stubbed: `classifier_test`, `walk_down_classifier_test`, `rs2_domain_child_classifier_test`, `rs7_domain_family_merge_test`, `domain_penalty_*_test`, `reranker_test`. Reuse those seams.

**Domain-family nearest:** `hybrid-search` (logic around 14317), called by `nearest-families` with `{:seed-uris … :query-text … :scope :tree-class :min-similarity 0.0 :limit …}`. Use deterministic fake embeddings through the existing injection seam.

**Harvest:** `harvest-body` (logic around 14591) and the worked-pattern ranking (around 5197), plus `maybe-harvest!` in ontology `todo_processors.clj`. See `el4_harvest_test` for fixtures.

## Exact change
1. **Golden locations.**
   - Ontology-side goldens go in `components/ontology-service/test/ai/obney/orc/ontology/fixtures/separation_goldens/`.
   - R-Inject goldens go in an orc-service test resources location of your choice, documented.
   - Each golden is EDN: `{:golden <kw> :seam <the public function or command it replays through> :inputs <everything needed to replay, including seeded store state as events or seed calls, stub definitions and fake vectors> :output <exact output>}`.
2. **A capture namespace** per component, plus **a self-check test** per component that replays every golden's inputs through the current code and asserts the exact output.
   - R-Inject outputs are compared **byte for byte**.
   - A coverage map in each test fails if a required golden is missing.
3. **Required goldens:**
   - **R-Inject prepends:**
     - (a) a top structural match with behavioural candidates
     - (b) a fresh-mint (no high-confidence match) payload
     - (c) a rerank-fallback caution
     - (d) domain-child lines, consolidated and newborn
     - (e) the claim-holdout arm
     - (f) the holdout arm
     - (g) node-type guidance present
   - **Classification outcomes:** a matched assignment, a deferral, a walk-down, a domain-family landing (merge judged *same*), a domain-family mint (judged *new*), covered-seed protection, and a behaviour classification with a composes-into reorder.
   - **Domain-family nearest:** the ranking at the current settings.
   - **Description search:** the ranking with a granularity filter and exclusion.
   - **Harvest:** the harvest body and the worked-pattern choice.

## TDD cycle list (one at a time)
1. The self-check tests over empty golden sets fail on their coverage maps (red).
2. Then one golden per cycle, in the order listed above. Each golden is captured, then the self-check goes green for it.

## Do NOT touch
- Any `src/` file: fixture-only.
- Any `.allium` file.
- The arc worktree.

No real LLM calls and no model downloads: use the existing stubs and fake vectors.

## Live QA the orchestrator will run
- Re-run both self-check tests.
- Re-capture one golden of each kind and compare.
- Confirm no `src/` file changed.
- Confirm every BEHAVIOR-PRESERVATION row citing 21b has a golden.

## Report back
1. Files created.
2. Test output, pasted.
3. The coverage table (golden, seam, how it was stubbed).
4. Anything not captured, and why.
5. Surprising current behaviour, recorded as findings.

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

