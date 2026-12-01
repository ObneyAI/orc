# Ontology separation: issue index

This index lists the slices of the official separation and their order. Each slice is a tracer bullet, and each issue file carries:
- what to build
- acceptance criteria
- the spec obligations it covers
- what blocks it
- its prototype gate, if any
- its behaviour-preservation notes
- its handoff dependency
- the Core disciplines, verbatim

Source documents:
- [PRD](../PRD.md)
- [Decision ledger](../DECISIONS.md)
- [Behaviour preservation](BEHAVIOR-PRESERVATION.md)
- [Capability matrix](CAPABILITY-MATRIX.md)

## Slices

Status comes from FINDINGS.md, which records each slice as it merged.

| # | Slice | Type | Lane | Blocked by | Status |
|---|---|---|---|---|---|
| 01 | [Step 0: agree the breaking lib changes](01-step0-coordination.md) | HITL | both | — | Open: no answers recorded in DECISIONS.md |
| 02 | [Lib ADRs and lib specification](02-lib-spec-and-adrs.md) | AFK, orchestrator | lib | 01 | Done |
| 03 | [Caller-chosen identifiers; unknown keys rejected](03-lib-caller-ids.md) | AFK | lib | 02 | Done |
| 04 | [Relationship lifecycle](04-lib-relationship-lifecycle.md) | AFK | lib | 03 | Done |
| 05 | [Batch `prepare`, guards and merge](05-lib-prepare-and-guards.md) | AFK | lib | 03, 04 | Done |
| 06 | [Footprint guard; one revision per append](06-lib-footprint-guard.md) | AFK | lib | 05 | Done |
| 07 | [Import options and conflict report](07-lib-import-options.md) | AFK | lib | 05 | Done |
| 08 | [Schema constraints on write](08-lib-schema-constraints.md) | AFK | lib | 06 | Done |
| 09 | [Schema implications on read; equivalences](09-lib-schema-implications.md) | AFK | lib | 08 | Done |
| 10 | [Immutability, schema evolution and metadata](10-lib-immutability-and-evolution.md) | AFK | lib | 08 | Done |
| 11 | [Typed traversal over all predicates](11-lib-typed-traversal.md) | AFK | lib | 09 | Done |
| 12 | [`fuse`, BM25 and signals](12-lib-fuse-and-signals.md) | AFK | lib | 11 | Done |
| 13 | [Bounded reads](13-lib-bounded-reads.md) | AFK | lib | 11 | Done |
| 14 | [Export fidelity](14-lib-export-fidelity.md) | AFK | lib | 04, 08 | Done |
| 15 | [Index layer, Embedder and catch-up](15-lib-index-layer-embedder.md) | AFK | lib | 12 | Done |
| 16 | [Processor adapter; catch-up across processes](16-lib-processor-adapter.md) | AFK | lib | 15 | Done |
| 17 | [The `embed-djl` companion](17-lib-embed-djl.md) | AFK | lib | 15 | Done |
| 18 | [Reranker protocol and the ColBERT companion](18-lib-reranker-and-colbert.md) | AFK | lib | 15 | Done |
| 19 | [Lib PR readiness](19-lib-pr-readiness.md) | AFK | lib | 03–18 | Done |
| 20 | [Judge switch to evaluation; fix the broken tests](20-orc-judge-switch-and-tests.md) | AFK | orc | — | Done |
| 21 | [Freeze the learning oracle (E13, E17)](21-orc-freeze-oracle-fixtures.md) | AFK | orc | — | Done |
| 21b | [Freeze the behaviour goldens](21b-orc-freeze-behavior-goldens.md) | AFK | orc | — | Done |
| 22 | [Namespace move with alias table](22-orc-namespace-move.md) | AFK | orc | 21 | Done |
| 22b | [ORC consumes the separation lib](22b-orc-consume-separation-lib.md) | AFK, orchestrator | orc | 03–07 | Done |
| 23 | [S0: no private requires](23-orc-s0-no-private-requires.md) | AFK | orc | 12, 15, 34 | Done |
| 24 | [Remove `colbert-service`](24-orc-remove-colbert-service.md) | AFK | orc | 18 | Done |
| 25 | [Learning-ontology schema](25-orc-learning-ontology-schema.md) | AFK | orc | 03, 10, 22b | Done |
| 26 | [Replay-parity harness](26-orc-replay-parity-harness.md) | AFK | orc | 21, 25 | Done |
| 27 | [Claim write path](27-orc-claim-write-path.md) | AFK | orc | 05, 06, 26 | Done |
| 28 | [Read path](28-orc-read-path.md) | AFK | orc | 27 | Done |
| 29 | [Classification as one batch](29-orc-classification-batch.md) | AFK | orc | 27 | Done |
| 30 | [Learning graph operations on the public API](30-orc-learning-graph-ops.md) | AFK | orc | 12, 28 | Done |
| 31 | [Description index and reranker plug-ins](31-orc-description-index.md) | AFK | orc | 18, 28 | Done |
| 32 | [Lifecycle reactions](32-orc-lifecycle-reactions.md) | AFK | orc | 07, 28 | Done |
| 33 | [Cutover](33-orc-cutover.md) | AFK | orc | 27–32 | Done |
| 34 | [Delete A1, tree profiles and static initialisation](34-orc-delete-a1-tree-profiles.md) | AFK | orc | — | Done |
| 35 | [Retire `:context`](35-orc-retire-context.md) | AFK | orc | — | Done |
| 36 | [Delete dead groups](36-orc-delete-dead-groups.md) | AFK | orc | — | Done |
| 37 | [Docs and skill pins](37-orc-docs-and-skill-pins.md) | AFK | orc | 31, 34–36 | Done |
| 38 | [Migrate sormo](38-sormo-migration.md) | HITL | sormo | 01, 15 | Open: the coworker's migration |
| 39 | [Migrate orc-sessions](39-orc-sessions-migration.md) | HITL | orc-sessions | 01, 22, 24, 34 | Open: the coworker's migration |
| 40 | [Builder landing proof (E7)](40-builder-landing-proof.md) | AFK | both | 07, 10, 14 | Done |
| 41 | [Builder port dossier](41-builder-port-dossier.md) | AFK, orchestrator | docs | 40 | Done; under revision (the builder audit found stale rows) |
| 42 | [`orc-ontology-graph` skill and E4](42-orc-ontology-graph-skill.md) | AFK | orc | 12, 15 | Done |
| 43 | [Whole-spec integration](43-whole-spec-integration.md) | AFK, orchestrator | both | 01–42 | Done, except the live runs that wait on the consolidation lane (E2, E3, E8). Its follow-ups 43a to 43h are done (FINDINGS) |
| 44 | [Release](44-release.md) | HITL | both | 43 | Open |

## Parallel schedule

The waves below are computed from the dependency graph. A slice can start as soon as its blockers have landed and been inspected.

| Wave | Lib lane | ORC lane | Other |
|---|---|---|---|
| 0 | — | 21 ‖ 21b first; then 34, 35, 20, 36 | 01 (you) |
| 1 | 02 (orchestrator) | 22 | |
| 2–4 | 03 → 04 → 05 | (finish wave-0 work) | **P-A prototype** during 03 and 04 |
| 5 | 06 ‖ 07 | | |
| 6 | 08 | | |
| 7 | 09 ‖ 10 ‖ 14 | | |
| 8 | 11 | 25 | 40 |
| 9 | 12 ‖ 13 | 26 | 41; **P-B prototype**; **P-C prototype** (needs 05 and 06) |
| 10 | 15 | 27 | **P-D prototype** |
| 11 | 16 ‖ 17 ‖ 18 | 28, then 29 ‖ 23 ‖ 42 | 38 |
| 12 | 19 | 30 ‖ 31 ‖ 32, then 24 | |
| 13 | | 33, 37 | 39 |
| 14 | 43 | 43 | |
| 15 | 44 | 44 | |

**Critical path:** 01 → 02 → 03 → 04 → 05 → 06 → 08 → 10 → 25 → 26 → 27 → 28 → 32 → 33 → 43 → 44. The lib foundation (03–10) gates ORC's learning-ontology work, so wave 0's ORC slices run during the lib build-up.

**Concurrency rules:**
- **At most two implementation subagents in flight**, because of JVM contention. Each runs on Sonnet, in its own slice worktree under `~/Desktop/Code`, branched from its lane head. The orchestrator inspects each slice before merging it into the lane branch.
- **ORC hotspot.** On the port, nearly all of ontology-service lives in one very large logic namespace. ORC slices that edit it run in series: 34 → 36 → 22 → 23 → 25 → 27 → 28 → 29 → 30 → 31 → 32 → 33. Slices touching other files run beside them: 20 (evaluation and orc-service tests), 21 (fixtures only), 35 (orc-service), 24 (workspace and projects), and 42 (skills, plus a test namespace).
- **Lib slices** share the lib's commands and state namespaces, so overlapping slices also run in series. The parallel pairs (06 ‖ 07, 09 ‖ 10 ‖ 14, 12 ‖ 13, 16 ‖ 17 ‖ 18) touch different namespaces.
- **Handoff rule.** A slice's handoff is written only after its blockers land and are inspected, from their real APIs. It is never pre-written.

## Prototype gates (`/prototype`, throwaway)

Each gate runs before its slice's handoff is written. Its findings go into that slice's issue. Prototype code is never merged.

| Gate | Before | Question it answers |
|---|---|---|
| P-A | 05, 06 | Can one Grain compare-and-set express a merged lib-footprint guard plus a host guard, with acceptable read cost? Does it behave the same on the in-memory and SQLite stores? How are revisions derived per append? |
| P-B | 15, 16 | Where is the catch-up checkpoint stored? Is it safe across processes? Does the atomic generation swap work? |
| P-C | 27 | Does one real consolidation decision map cleanly to chained `prepare`, a decision event and the derived description? Does claim identity hold before commit? Does assembly parity hold on one fixture? |
| P-D | 18 | What does incremental ColBERT update cost, compared with a generation rebuild? This informs the recorded decision; it does not change it. |

## Experiments

S0 and E1–E21 are defined in the PRD and the plan. Each slice's acceptance criteria name the experiments it advances. Slice 43 runs all of them live, and each becomes a durable test.

## Follow-ups found during the build
- **Lint: library calls banned in `logic.clj`.** Turn on the ban once slice 23, the managed-graph retirement and O3 have deleted the managed-graph, embedding and hybrid-search code that still calls the library from ORC's `logic.clj`. Then move the survivors to their orchestration files. The orchestration-side rule landed in slice 28.
  - **Scope measured after slices 23 and 23b, now slice 23c.** Eleven `logic.clj` functions call an effectful library read directly:
    - `learning-families`, `learning-family-target`, `learning-parent-family-concepts`, `learning-incoming-source-ids`, `learning-behavior-parent-id`, `learning-concept-exists?`
    - `family-index-similar` (`search`), `nearest-families` (`expand`)
    - the re-exports `get-concepts`, `get-concept-by-uri`, `get-concept-map`
  - Their callers reach some of them as injected defaults (`default-domain-family-parent-fn` and the others).
  - Slice 23b also put the companion embedder's shared state in `logic.clj`. It is model state, not an event-store read, but it belongs with the effects.
  - **Measured scope.** 67 of `logic.clj`'s 477 definitions reach an effect through their transitive callees.
    - The effects are library reads, integrations capabilities, and command or query processing. Most predate the separation.
    - Making `logic.clj` pure is therefore an ORC-wide refactor, not separation work.
    - **Recommendation for the end-of-arc grill:** defer it to its own arc, with the lint ban landing at the end of that arc.


## Added in the end-of-arc grill
- **14:** export fidelity, the full G6 encoding set (decided).
- **18e (lib):** rerankers may annotate what they rank and explicitly exclude candidates.
- **31f (orc):** the classifier defers as uncertain when its only retrieval signal fails.
- **42c (orc):** a `tree-reranker` helper that turns any ORC tree into a library reranker from its declared contract. Blocked by 18e.
- **36c (orc):** delete the unused add-on package overlap rule and the declared-capabilities loader; keep the add-on component rule.
- **10c (lib):** the `:uri-stable?` class flag (rename forbidden; merge and delete allowed).
- **25b (orc):** declare the learning-target classes URI-stable. Blocked by 10c.
- **11c (lib):** `subgraph` with an optional `:rank :activation` (expand's decay and weights; the cap keeps the strongest; concepts carry their score).
- **36d (orc):** delete ORC's re-exports of generic library functions; ORC's internal calls use the library directly. The logic purity refactor is deferred to its own arc.
- **10d (lib):** `update-predicate!` changes symmetric, inverse, hierarchical and cross-ontology settings, with whole-graph validation.
