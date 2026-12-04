# System split — the self-improving system becomes its own Polylith component

> **Status:** design memo + slice index. Local working notes — NOT committed.
> Produced by a research-only pass (no code changed, no JVM launched). Every
> claim below carries file:line evidence read during that pass.

## The frame

The **self-improving system** (workflow classification, living descriptions,
behavioral mints — the system that uses an ontology *internally* to learn node
and behavior-tree design) is an **application** of the **evolutionary ontology
system** (the general-purpose graph substrate + central-evolver builder). Today
both live interleaved inside `components/ontology`. This initiative splits the
application out into its own Polylith component with its own
schemas/commands/events/read-models/docs.

This is not a new idea — `docs/ARCHITECTURE-ONTOLOGY.md:16-20` already rules
"Everything else that ships in the component … is an **application** of that
substrate", and its Strategic Direction section (`:246-272`) names
`orc-self-improving — Living Descriptions, R-Inject, consolidator, mints`
(`:261`) as a target unit. That doc planned a `projects/` carve; this
initiative does the **component**-level split first, which is the prerequisite
either way (the projects carve needs a brick boundary to package).

## Vocabulary footprint (verified against `interface/schemas.clj`)

`docs/EVOLUTIONARY-PIPELINE.md`'s appendix buckets the vocabulary; verified
line-by-line against
`components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`:

### Self-improving commands — 23 (appendix rows: EVOLUTIONARY-PIPELINE.md:645-667)

All verified present in `schemas.clj` (line numbers from this pass):

| Command | schemas.clj | handler in commands.clj |
|---|---|---|
| `:ontology/record-tree-strength` | 1111 | 110 |
| `:ontology/record-tree-weakness` | 1128 | 143 |
| `:ontology/record-problem-mapping` | 1146 | 178 |
| `:ontology/record-node-pattern` | 1153 | 232 |
| `:ontology/add-domain-knowledge` | 1164 | 209 |
| `:ontology/record-node-type-description` | 1179 | 804 |
| `:ontology/record-node-instance-description` | 1184 | 818 |
| `:ontology/record-tree-description` | 1189 | 836 |
| `:ontology/record-tree-class-description` | 1196 | 851 |
| `:ontology/record-anti-recency-rejection` | 1212 | 869 |
| `:ontology/record-anti-recency-clamp` | 1223 | 892 |
| `:ontology/assign-task-class` | 1244 | 1052 |
| `:ontology/mint-behavioral-subtree` | 1288 | 1112 |
| `:ontology/request-consolidation` | 1311 | 928 |
| `:ontology/set-consolidation-threshold` | 1319 | 984 |
| `:ontology/set-consolidation-budget` | 1324 | 1013 |
| `:ontology/set-living-description-enabled` | 1331 | 998 |
| `:ontology/set-reindex-config` | 1335 | 1028 |
| `:ontology/extract-learned-rules` | 1340 | 734 |
| `:ontology/classify-evaluation` | 1348 | 259 |
| `:ontology/embed-tree-profile` | 1380 | 626 |
| `:ontology/embed-evaluation-feedback` | 1384 | 655 |
| `:ontology/run-pattern-discovery` | 1393 | 687 |

**Boundary cases the appendix does NOT bucket as self-improving:**

- `:ontology/initialize-static-ontology` (schemas 1107, commands.clj:41) —
  appendix calls it "static seed ontology loading", but the handler seeds the
  *"Three-layer ontology system: Failure, Success, Problem Domain"*
  (commands.clj:58-64), which ARCHITECTURE-ONTOLOGY.md:88-90 rules is "the
  *seed corpus of the self-improving loop*". **Ruling: it moves.**
- `:ontology/propose-failure-subtype` (commands.clj:465) — **defcommand with
  NO schema entry in schemas.clj** (grep confirms only the event
  `:ontology/failure-subtype-discovered` at schemas 618 exists). A live,
  pre-existing instance of the colbert schema-gap class. It emits the
  self-improving `failure-subtype-discovered` event → **moves**, and SS-2
  must root-cause + close the schema gap while moving it.
- The `:site/*` family (3 commands schemas 1441-1458, 3 events 674-697,
  3 queries 1816-1825, registry 2452; handlers commands.clj:1184-1301;
  interface fns interface.clj:2101-2141) — the dormant site registry,
  which ARCHITECTURE-ONTOLOGY.md:184-193 says is "likely reabsorbed by the
  self-improving loop". **Open user decision** (default: leave in ontology,
  dormant, untouched by this split).

### Self-improving events — 22 (appendix rows: EVOLUTIONARY-PIPELINE.md:697-718)

All verified in schemas.clj: `tree-strength-recorded` 297,
`tree-weakness-recorded` 315, `tree-problem-mapping-created` 334,
`tree-problem-mapping-updated` 342, `learned-rule-extracted` 354,
`domain-knowledge-added` 368, `node-type-description-updated` 387,
`node-instance-description-updated` 394, `tree-description-updated` 401,
`task-classified` 434, `behavioral-subtree-minted` 478,
`anti-recency-rejection` 510, `anti-recency-clamp-applied` 522,
`consolidation-requested` 544, `consolidation-threshold-set` 557,
`living-description-enabled-set` 568, `consolidation-budget-set` 573,
`reindex-config-set` 589, `node-pattern-learned` 599,
`failure-subtype-discovered` 618, `tree-profile-embedded` 652,
`evaluation-embedded` 660. (The count matches the appendix's 22.)

### Self-improving queries — 4 + statistics variants

`:ontology/get-tree-profile` (schemas 1761), `:ontology/find-similar-trees`
(1765), `:ontology/find-failure-patterns` (1772),
`:ontology/get-node-type-learnings` (1777) — plus queries.clj defqueries not
in schemas' query section: `get-static-concepts` 61, `list-tree-profiles` 94,
`tree-profile-statistics` 100, `list-node-learnings` 186,
`node-learning-statistics` 192, `build-context` 237 (self-improving:
composes similar-trees + failure patterns + node learnings).

### Shared schema shapes that move with the split

`schemas.clj:39-120` — "Living Descriptions — shared shapes for C-2
description events" (description-body, strengths/weaknesses principle shapes,
behavioral-subtree id derivation). `schemas.clj:147+` — "C-2b-2 — Reranker
output shape". Both are self-improving-only and move. The ORSD body
(`schemas.clj:121-146`, S14) is substrate and **stays**.

## Code footprint

### Wholly self-improving namespaces (move whole-file)

All under `components/ontology/src/ai/obney/orc/ontology/core/` unless noted.
Evidence: ns docstrings read this pass.

| File | Lines | What it is |
|---|---|---|
| `task_classifier.clj` | 839 | classify-task / classify-behaviors, walk-down (C-2c/C-2d/R05b) |
| `consolidator.clj` | 909+ | living-description reflection processor (`consolidate-on-request` :909) |
| `harvest.clj` | 248 | EL-4 harvest processor (`on-tree-class-check-harvest` :232) |
| `classifier.clj` | — | judge-dimension → failure-URI mapping |
| `discovery.clj` | — | pattern discovery over evaluation feedback (requires orc-service :12) |
| `rule_extraction.clj` | 330 | condition-action rule extraction from strengths |
| `static_ontology.clj` | 532 | the Failure/Success/Problem seed taxonomy |
| `domain_penalty.clj` | — | EL-5 contrastive domain penalty (requires core.embedding) |
| `reranker.clj` | 209 | C-2b-2 intent-aware reranker over the description corpus |
| `seeds.clj` + `resources/seeds/*` | 169 | baseline corpus loader (node-types, tree-classes, behavioral subtrees, ontology-discovery-patterns) |

### Shared files with both concerns interleaved (split line-ranges)

- `core/commands.clj` (1806+ lines): self-improving handlers listed above;
  substrate/evolutionary handlers stay (`create-concept` 308,
  `record-ontology-spec` 365, `record-ontology-metadata` 388,
  `create-relationship` 407, `configure-embedding-model` 488, `embed-concept`
  509, `embed-concepts-batch` 573, axiom family 1303-1383, alignment 1414-1438,
  equivalence 1479, dedup 1552, contradiction 1720, evidence 1768, cq 1806).
- `core/read_models.clj` (2787 lines): substrate projections stay (concepts
  254, concepts-by-section 492, relationships 585, metadata 661, axioms 786,
  alignment-registry 874, equivalences 988, ontology-specs 1083,
  concept-evidence 1198). Self-improving projections move: tree-profiles
  1364, descriptions 1416, consolidation-thresholds 1471,
  living-description-enabled 1504, consolidation-budgets 1541,
  reindex-config 1578, reindex-state 1637, recent-consolidations 1685,
  consolidation-delta-counters 1784, tree-class-judge-averages 1873,
  node-experiences 1938. NOTE: the concepts projection itself handles
  BOTH `:ontology/*` and `:evolutionary/*` events (read_models.clj:192
  "Evolutionary Event Handlers") — it stays whole in ontology.
- `core/todo_processors.clj` (844 lines): **every processor in this file is
  self-improving** — on-trace-evaluated 138, threshold check 231,
  enrich-tree-class 323, description-corpus reindex 611/621,
  description→concept projections 721/837. The file moves near-whole;
  verify no substrate helper is stranded.
- `core/queries.clj` (306 lines): self-improving defqueries move (see above);
  substrate queries stay (get-concepts 21, get-concept 42, export-ttl 202,
  concept-statistics 69).
- `interface/schemas.clj` (2476 lines): split per the vocabulary tables.
- `interface.clj` (2595 lines): split along its own section headers — Static
  Ontology 67, Tree Profile Queries 163, C-2b-1 search-descriptions 599,
  classify-task 882, Node Learning 928, Classification 989, Few-Shot
  Retrieval 1126, Pattern Discovery 1823, Self-Learning Retrieval 1930,
  Learned Rules 2009, Rule Extraction 2068, Site Registry 2094 (decision
  pending), Action Outcome Learning 2144 (decision pending) all move;
  Concept Graph Queries 98, S13/S15/S03 sections, Embedding 1369,
  Hybrid Search 1552, S18 Recursive-RLM Discovery 482, Evolutionary
  Building 2418 stay.
- `core/retrieval.clj`: mostly substrate (hybrid-search, BFS, RRF) but its
  self-improving fns use `static/` (retrieval.clj:103,109,432,491,561,
  595-603,782 — find-failure-patterns / find-success-patterns /
  build-ontology-context territory). Those fns move; hybrid-search stays.
- `core/serialization.clj`: `tree-profile->turtle` / `node-experiences->turtle`
  (interface.clj:958-972) are self-improving exports; concept TTL stays.

### Tendrils (files that stay put but touch the moving surface)

- `ontology/core/rlm_discovery.clj` — evolutionary discovery sessions default
  `:auto-classify? true` (:415-416, rationale :411-412) and instruct the model
  to call `classify-behaviors` first (:110-118); hard-requires `core.seeds`
  (:54) for exactly one call: `seeds/ontology-discovery-patterns` (:681).
- `ontology/core/discovery_tree.clj` — already carries a DESIGNED clean seam:
  the discovery-behavior source is invoked as a plain 2-arg fn and "depends on
  NO classify/mint symbol … proof the boundary is clean" (:946-966, :1012-1017).
- `orc-service/core/todo_processors.clj` — the R-Inject wedge:
  `requiring-resolve` of `'ai.obney.orc.ontology.interface/get-description`
  (:149), `classify-task` (:191-192), `classify-behaviors` (:193-194), and —
  boundary violation — `'ai.obney.orc.ontology.core.task-classifier/build-task-signature`
  (:196); dispatches `:ontology/assign-task-class` (:239) and
  `:ontology/record-tree-class-description` (:287).
- `orc-service/core/rlm_sandbox.clj` — `mint-behavior!` dispatches
  `:ontology/mint-behavioral-subtree` (:584,628) and reads back the
  `behavioral-subtree-minted` event (:661); `requiring-resolve` of
  `get-description` (:695-699, comment :688 documents the cycle it avoids);
  S19 tool bindings include classify-task/classify-behaviors
  (sandbox_tools.clj header, "The eight tools").
- `orc-service/core/runtime.clj` — queries `:ontology/task-classified` events
  by type (:23-32, :311). Event-NAME coupling only.
- `evaluation/core/judge_runtime.clj` — `requiring-resolve` of
  `'ai.obney.orc.ontology.interface/get-living-description-enabled?` (:47;
  rationale :36-43).
- `ontology/core/task_classifier.clj` itself `requiring-resolve`s
  `'ai.obney.orc.ontology.interface/search-descriptions` (comment + call around
  :35-46 of the fn block) to break a compile-time cycle — the string must
  follow `search-descriptions` to the new interface.

### Cross-core requires that become illegal after the split

Polylith forbids cross-component `core.*` access (the poly Error 101
brick-boundary gate — and remember `:dev:test` bypasses it; only
`clj -M:poly test` proves it):

- `task_classifier.clj` requires `core.read-models` + `core.reranker` (grep
  this pass) — reranker moves too (fine); read-models access must route
  through `ontology.interface`.
- `harvest.clj` requires `core.read-models` (:12).
- `domain_penalty.clj` requires `core.embedding` — route through
  `ontology.interface/embed-text` (exported at interface.clj:1372).
- `consolidator.clj` already goes through `ai.obney.orc.ontology.interface`
  (:20) — the model citizen; its pattern is the target for the others.

## Dependency direction (established)

**`self-improving` → depends on → `ontology` + `orc-service` (+ `evaluation`
test-only). Never the reverse.** Evidence:

- `components/orc-service/deps.edn` declares NO ontology dep (only DSCloj,
  mulog, sci, langfuse) — the engine reaches the classifier surface only via
  `requiring-resolve` (todo_processors.clj:149-196, rlm_sandbox.clj:695-699).
  The wedge is already an optional, lazily-resolved capability.
- `components/ontology/deps.edn` declares `orc/orc-service` (with an explicit
  comment) and test-only `colbert` + `evaluation` ("the consolidator test
  exercises the evaluation judges the self-improving loop uses").
- The central evolver + ALL subbehaviors + deterministic_skeleton +
  dedup_cascade + cq_runner require ZERO self-improving namespaces (grep this
  pass; only `retrieval.clj` touches `static_ontology`, and only inside fns
  that move). The evolutionary spine is already clean.
- The evolutionary path calls INTO self-improving code at exactly three
  seams, each already opt-in or designed for injection:
  1. `rlm_discovery.clj:415-416` — `:auto-classify?` default-true on discovery
     sessions (suppressible per :34).
  2. `rlm_discovery.clj:681` — `seeds/ontology-discovery-patterns` (the only
     `seeds/` call).
  3. `discovery_tree.clj:1012-1017` — the discovery-behavior source seam
     (currently returns the static prompt; designed to later source from
     classify-behaviors without symbol coupling).

## Event-type permanence — RULING

**Keep every command/event/query name verbatim; move only the code.**

- Event types are PERSISTED in consumer stores; renaming
  `:ontology/behavioral-subtree-minted` et al. would orphan every existing
  store's history (projections key on `:type` — e.g. read_models.clj event-type
  sets at :16-18) and break `runtime.clj:23-32`'s by-type query.
- The keyword prefix does not encode the owning component — precedent: the
  `:site/*` and `:evolutionary/*` families already live inside the ontology
  component (schemas.clj 674-697, 1877+). `defcommand :ontology <name>` in the
  new component keeps producing `:ontology/<name>` — the registration is by
  keyword, not by namespace.
- NEW vocabulary minted after the split MAY use a fresh prefix (e.g.
  `:self-improving/*`) — but nothing existing is renamed, and no migration is
  designed or needed.

## Polylith mechanics baked into every slice (this repo's learned lessons)

1. **The commands ns MUST require its own interface/schemas ns.** The colbert
   lesson, verbatim in `components/colbert/src/.../core/commands.clj:9-19`:
   "defcommand only registers the HANDLER … Without this require a consumer
   who loads the interface gets registered commands whose schemas are absent →
   `:malli.core/invalid-schema` at dispatch (witnessed live on the 2026-07-10
   bounded O*NET build)". Note the split touches a live instance of the same
   class: `propose-failure-subtype` has a handler and NO schema at all.
2. **deps.edn declares REAL deps.** The langfuse lesson, verbatim in
   `components/langfuse/deps.edn`: "These were previously UNDECLARED
   (`:deps {}`) and the brick only loaded because the `:dev` alias's other
   deps pulled clj-http transitively … A brick declares what it uses."
3. **workspace.edn packaging family.** If a packaging project is added, it
   joins the deps-only test-exclusion family (`workspace.edn` — orc-colbert /
   orc-ontology / orc-evaluation / orc-gepa / orc-mcp-sheet-builder /
   orc-service all `{:test {:include []}}`; "ALL brick tests run under the orc
   umbrella project — the only context composing every test dependency").
4. **Consumers eagerly require the interface BEFORE ctx builds** (registry
   snapshot). Schemas/commands/read-models/processors register at namespace
   load; a ctx snapshot taken before the new component's interface loads sees
   none of them. Every entry point (projects/orc consumers, development
   runners, tests) requires `<new>.interface` alongside `ontology.interface`.

## Naming

| Candidate | Rationale | Against |
|---|---|---|
| **`self-improving`** (recommended) | The established ubiquitous term across the ENTIRE doc surface: `docs/SELF-IMPROVING-LOOP.md`, CLAUDE.md § "Self-Improving Loop", EVOLUTIONARY-PIPELINE.md's appendix legend ("*self-improving loop* means…"), and ARCHITECTURE-ONTOLOGY.md:261 already names the target unit `orc-self-improving`. Zero glossary churn; docs point at a component whose name matches their titles. | Adjective-shaped; slightly abstract about WHAT improves. |
| `behavior-learning` | Most descriptive of the mechanism (learns node & behavior-tree design from execution evidence). | Introduces a THIRD term next to "self-improving loop" and "living descriptions" — violates the one-ubiquitous-language discipline unless all docs are renamed with it. |
| `workflow-ontology` | Says it's the workflow-classification ontology application. | Actively confusing next to the `ontology` component — two components with "ontology" in the name, one of which is not the ontology substrate. |

**Recommendation: `self-improving`** — component
`components/self-improving`, top ns `ai.obney.orc.self-improving`, interface
`ai.obney.orc.self-improving.interface`. **USER RATIFICATION REQUIRED before
SS-1 lands** (a different pick renames paths only; nothing else in the slices
changes).

## Seam decisions (each becomes issue work)

| # | Coupling today | Seam decision |
|---|---|---|
| 1 | `rlm_discovery` `:auto-classify?` default-true (:415) | Stays an opt-in flag; the CLASSIFIER IMPLEMENTATION becomes an injected capability resolved from the new interface, defaulting to the real impl when the component is on the classpath, degrading loudly-but-gracefully when absent (mirror judge_runtime.clj:36-47's posture). |
| 2 | `rlm_discovery.clj:681` → `seeds/ontology-discovery-patterns` | The discovery-pattern source becomes an injection point per discovery_tree.clj:1012-1017's already-designed seam; the ontology-discovery-patterns.edn resource ships with the self-improving corpus (it IS corpus content — about discovery tasks, owned by the corpus system). |
| 3 | orc-service wedge requiring-resolve strings (todo_processors.clj:149-196, rlm_sandbox.clj:695-699) | Strings update to the new interface ns IN THE SAME SLICE that moves each symbol; the `core.task-classifier/build-task-signature` resolve (:196) is promoted to an interface export (it reaches past the interface today — fix, don't preserve). |
| 4 | evaluation judge_runtime.clj:47 resolve | Same-slice string update (SS-1, since the enabled-flag read model moves first). |
| 5 | S19 sandbox tools classify-task/classify-behaviors (sandbox_tools.clj) | Same-slice string/require audit when task_classifier moves (SS-3). |
| 6 | seeds ship both corpora (seeds.clj docstring: node-types + tree-classes + behavioral subtrees + ontology-discovery-patterns) | ALL seed resources move with the corpus loader (they are all self-improving corpus content); rlm_discovery consumes discovery patterns via seam #2. |

## Slice index (order = dependency order)

| Slice | Title | Blocked by |
|---|---|---|
| [SS-1](SS-1-component-skeleton-living-descriptions-vertical.md) | Component skeleton + the living-descriptions/consolidation vertical | naming ratification |
| [SS-2](SS-2-learning-verticals-move.md) | Tree-profile / static-taxonomy / learned-rules verticals move | SS-1 |
| [SS-3](SS-3-classifier-mint-harvest-vertical.md) | Classifier + minting + harvest + seeds vertical | SS-2 |
| [SS-4](SS-4-tendril-seams.md) | Tendrils behind injection seams (rlm-discovery, discovery-tree, wedge audit) | SS-3 |
| [SS-5](SS-5-docs-reference-separation.md) | Docs/reference separation | SS-4 (coordinates with ED-4) |
| [SS-6](SS-6-poly-gates-packaging.md) | Poly gates + packaging project + workspace.edn family | SS-5 |

## The three most dangerous risks

1. **`requiring-resolve` string coupling is compiler-invisible.** The wedge
   resolves symbols BY STRING (orc-service todo_processors.clj:149,191-196;
   rlm_sandbox.clj:695-699; evaluation judge_runtime.clj:47; task_classifier's
   own search-descriptions resolve) — including one that bypasses the
   interface entirely (`core.task-classifier/build-task-signature`, :196).
   Moving a namespace breaks these ONLY at runtime, and the wedge tests may
   stub them. Mitigation: every moving slice greps the whole repo for
   `requiring-resolve.*ontology` and updates strings in the SAME slice; live
   QA drives the real wedge (a real `:auto-classify? true` run), not just the
   unit suite.
2. **Schema-registry split = the colbert incident at 23-command scale.**
   Schemas register at namespace LOAD (colbert commands.clj:9-19, witnessed
   live 2026-07-10); after the split, any consumer that dispatches a
   self-improving command without having loaded the NEW interface gets
   `:malli.core/invalid-schema` at dispatch while its own tests stay green.
   The pre-existing `propose-failure-subtype` schema gap (commands.clj:465,
   absent from schemas.clj) proves this class is live in this exact surface.
   Mitigation: mechanics rules 1 + 4 embedded in every slice; SS-6's live QA
   boots a consumer-shaped ctx from the packaged deps alone.
3. **The corpus lives INSIDE the substrate graph — the split is code motion,
   NOT data separation.** Self-improving descriptions are projected into the
   ontology CONCEPTS projection as concepts + `skos:broader` edges
   (todo_processors.clj:686-721, 784-837), and the walk-down classifier
   descends the tree-class concept graph (task_classifier.clj docstring).
   Both components read/write the SAME projections and the SAME event stream.
   Any attempt to give the new component "its own" concepts projection forks
   the graph; any duplicated `defreadmodel` on the same events double-projects.
   Corollary: the cross-core requires (task_classifier/harvest →
   `core.read-models`; domain_penalty → `core.embedding`) must be routed
   through `ontology.interface` — an interface-surface expansion that only
   `clj -M:poly test` (not `:dev:test`) will actually gate.

## Open user decisions

1. **Component name** — recommendation `self-improving` (above).
2. **`:site/*` registry + Action Outcome Learning disposition** — dormant
   application (ARCHITECTURE-ONTOLOGY.md:184-193; interface.clj:2094-2416).
   Default in these issues: LEAVE in ontology untouched; revisit when
   agent-browser tooling lands.
3. **Packaging project now or later** — SS-6 drafts `projects/orc-self-improving`;
   shipping it (vs. bundling in `projects/orc` only) is a packaging-strategy
   call tied to ARCHITECTURE-ONTOLOGY's projects-carve sequence.
4. **`propose-failure-subtype`** — close the schema gap by adding the schema
   (default) or retire the command if unused (grep found no non-test callers;
   SS-2 verifies before choosing).
5. **`ontology-mcp-server`** — the component directory contains NO source
   (only .DS_Store files; no deps.edn) while ONTOLOGY-MCP.md documents 13
   tools. Not this initiative's job, but doc placement (SS-5/ED-1) needs a
   ruling: archive the doc or mark the server as external/removed.

## What was NOT determined this pass (report faithfully)

- The per-fn bucket for every one of interface.clj's ~150 exports — the
  section-level map above is verified; SS slices carry a fn-level inventory
  step with the poly gate as the checker.
- The appendix's ◇-marked rows were not re-traced (the appendix itself flags
  them as un-retraced attributions).
- Whether any external consumer (obney-ops-workshop, daryls-area51) resolves
  ontology symbols by string — unverifiable from this repo; the migration note
  in SS-5 must warn them.
- `interface/evolutionary.clj` + the 5 legacy builder sheets + legacy
  `:evolutionary/*` vocabulary are UNTOUCHED by this split (legacy builder,
  EVOLUTIONARY-PIPELINE.md:720-744) — confirmed stays in ontology.

## Decisions ratified (orchestrator session, post-research)

1. **Component name: `self-improving`** (`components/self-improving`, `ai.obney.orc.self-improving.interface`) — the established ubiquitous term; zero new vocabulary. Use verbatim in every slice/doc.
2. **ONTOLOGY-MCP.md: mark aspirational + park.** ED-1 stamps it design-not-implemented (or relocates to a designs area) and deletes the empty `components/ontology-mcp-server/` dir (only .DS_Store inside). Building the server is a separate future initiative.
3. **`:site/*` + Action Outcome Learning: stay in ontology, dormant.** Investigated: it is a web-scraping site-knowledge registry (site registration, trust scores, learned navigation/bot-bypass/pagination tactics) — a THIRD concern belonging to neither split side, with no active pipeline callers. Revisit only if it wakes.
4. **Sequencing: SS-1 starts after the accretion series completes** (full poly gates available; the proof-run owns the machine). ED-1/ED-2 may start earlier (markdown-only), with ED-2's live verification deferred to a quiet machine.

Also ratified by prior session evidence: `propose-failure-subtype` gets a schema (the schema-less-command class already caused one live incident); guide title `USING-EVOLVING-GRAPHS.md` accepted as proposed; accretion-runner promotion to a component API deferred (revisit after the series proves the mode).
