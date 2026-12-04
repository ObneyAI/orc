# SS-1 — Component skeleton + the living-descriptions/consolidation vertical

> Component name used below: `self-improving` (pending user ratification —
> see README § Naming; a different pick renames paths only).
> **Blocked by:** the naming decision. **Blocks:** SS-2.

## Goal (tracer bullet)

Create `components/self-improving` and move ONE complete end-to-end vertical
into it — the living-descriptions/consolidation cluster — proving every
split mechanic at once: schemas move with names kept, commands ns requires its
schemas ns, real deps.edn, eager interface require, processors re-register,
the poly brick-boundary gate passes, and a live consolidation run works.

## Read first

- `docs/build-timeline/issues/system-split/README.md` (the design memo — all
  of it, especially Event-type permanence, Polylith mechanics, Risks)
- `components/colbert/src/ai/obney/orc/colbert/core/commands.clj:1-25` (the
  load-bearing schemas-require comment — replicate it verbatim-in-spirit)
- `components/langfuse/deps.edn` (the declared-deps lesson comment)
- `components/ontology/src/ai/obney/orc/ontology/core/consolidator.clj`
  (whole file — note it already routes through `ontology.interface`, the
  model citizen)
- `components/ontology/src/ai/obney/orc/ontology/core/todo_processors.clj`
  (whole file — every processor here is self-improving)
- `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj:379-598`
  (the C-2 description/consolidation/reindex event+command sections) and
  `:39-120` (shared living-description shapes)
- `components/evaluation/src/ai/obney/orc/evaluation/core/judge_runtime.clj:36-47`
  (the lazy resolve whose string this slice updates)
- `components/ontology/deps.edn` + `workspace.edn` (test-classpath comments)

## Exact change

1. **Skeleton**: `components/self-improving/{deps.edn,src,test}` with
   `ai.obney.orc.self-improving.{interface,interface/schemas,core/*}`.
   deps.edn `:deps`: `orc/ontology`, `orc/orc-service` (both `:local/root`),
   malli/cheshire/mulog as actually required — copy NOTHING transitively-hoped
   (langfuse lesson). `:test` alias adds `orc/evaluation` + `orc/colbert`
   (mirroring ontology/deps.edn's test-only comment rationale).
2. **Schemas move** (cut from ontology `interface/schemas.clj`, paste into
   `self-improving/interface/schemas.clj`, names VERBATIM):
   shared shapes :39-120 and reranker shape :147+; events
   `node-type-description-updated` 387 / `node-instance-description-updated`
   394 / `tree-description-updated` 401 / `anti-recency-rejection` 510 /
   `anti-recency-clamp-applied` 522 / `consolidation-requested` 544 /
   `consolidation-threshold-set` 557 / `living-description-enabled-set` 568 /
   `consolidation-budget-set` 573 / `reindex-config-set` 589; commands
   `record-node-type-description` 1179 / `record-node-instance-description`
   1184 / `record-tree-description` 1189 / `record-tree-class-description`
   1196 / `record-anti-recency-rejection` 1212 / `record-anti-recency-clamp`
   1223 / `request-consolidation` 1311 / `set-consolidation-threshold` 1319 /
   `set-consolidation-budget` 1324 / `set-living-description-enabled` 1331 /
   `set-reindex-config` 1335.
3. **Code move**: `consolidator.clj`, `reranker.clj`, `domain_penalty.clj`
   (its `core.embedding` require → `ontology.interface/embed-text`), the
   description/consolidation/reindex command handlers from ontology
   `core/commands.clj` (:804-1050 range per README table), the
   description-cluster read models from `core/read_models.clj` (descriptions
   1416, consolidation-thresholds 1471, living-description-enabled 1504,
   consolidation-budgets 1541, reindex-config 1578, reindex-state 1637,
   recent-consolidations 1685, consolidation-delta-counters 1784), and
   `core/todo_processors.clj`'s description/reindex processors (611, 621,
   721, 837 — NOTE 721/837 write into the ontology CONCEPTS projection via
   commands; they keep doing so through `ontology.interface` / command
   dispatch, never a duplicated projection).
4. **Interface**: new `self-improving/interface.clj` exports the moved
   surface (`get-description`, `get-description-history`,
   `search-descriptions`, `get-consolidation-*`,
   `get-living-description-enabled?`, `get-reindex-*`, `bootstrap-reindex!`);
   the new commands ns REQUIRES the new schemas ns with the colbert comment;
   the interface requires commands + read-models + processors so ONE require
   registers everything. ontology's `interface.clj` DROPS the moved exports
   and requires.
5. **Resolve-string updates (same slice, grep-driven)**:
   `evaluation/core/judge_runtime.clj:47` →
   `'ai.obney.orc.self-improving.interface/get-living-description-enabled?`;
   `orc-service/core/todo_processors.clj:149` + `rlm_sandbox.clj:695-699`
   (`get-description`) likewise. Grep `requiring-resolve` repo-wide; update
   every string whose target moved. **Update the resolve-failure branches'
   messages too** — they name the old ns.
6. **Eager-require wiring**: `projects/orc/deps.edn` adds
   `orc/self-improving`; `development` project/alias likewise; every entry
   point that required `ontology.interface` for the loop now also requires
   `self-improving.interface` BEFORE ctx construction. Move the ontology
   tests for this cluster (`consolidator_test`, `consolidation_trigger_test`,
   `description_events_test`, `reindex_processor_test`,
   `rerank_failure_surfacing_test`, `el5_domain_penalty_test`, relevant
   `test_support/*`) into the new component's test tree.

## TDD cycle list (red → green → refactor, one at a time)

1. RED: new-component test asserting `(require 'ai.obney.orc.self-improving.interface)`
   registers the `:ontology/record-tree-description` schema in the malli
   registry AND its command handler (the colbert-lesson guard, as a test).
   GREEN: skeleton + schemas + commands wiring.
2. RED: moved `description_events_test` runs against the new component's
   paths. GREEN: read-model moves.
3. RED: a consumer-shaped test that builds a ctx WITHOUT requiring the new
   interface and asserts dispatch fails LOUDLY (documents the boundary),
   then with the require and asserts success.
4. RED→GREEN per moved processor (consolidate-on-request, reindex,
   description→concept projection) via the existing tests relocated.
5. REFACTOR: delete the moved sections from ontology; `clj -M:poly test`
   (NOT `:dev:test` — it bypasses the Error 101 brick-boundary gate).

## Do NOT touch

- Any event/command/query KEYWORD NAME (permanence ruling — README).
- The ontology concepts/relationships projections (read_models.clj ≤1358).
- `task_classifier.clj`, `harvest.clj`, `seeds.clj`, `static_ontology.clj`,
  tree-profile anything (SS-2/SS-3).
- `rlm_discovery.clj` / `discovery_tree.clj` (SS-4).
- `/tmp`, any running build, any live store.

## Live QA (orchestrator runs after the slice)

- Fresh REPL from `projects/orc` deps only: require BOTH interfaces, build a
  ctx, `set-living-description-enabled` → `record-tree-description` →
  `request-consolidation`, watch `consolidate-on-request` fire a REAL LLM
  reflection and `get-description` return the updated body; verify the
  description ALSO surfaces via `ontology.interface` concept queries (the
  shared-graph invariant).
- `clj -M:poly test` full pass; confirm poly recognizes the new brick.

## Handoff dependencies

- Blocked by: user's naming call.
- Blocks: SS-2 (which needs the skeleton + the interface pattern), and the
  ED-4 docs cross-reference pass (transitively).
- After the slice: orchestrator runs `/inspect-orc` before commit.

## Disciplines (verbatim — from the global Core)

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never
  horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive
  refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this. *(In this repo: `/inspect-orc`.)*
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
