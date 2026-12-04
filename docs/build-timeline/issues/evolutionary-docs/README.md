# Evolutionary-system docs overhaul — staleness inventory + the consumer guide

> **Status:** design memo + slice index. Local working notes — NOT committed.
> Produced by the same research-only pass as
> `../system-split/README.md` (read that first — the two initiatives share
> boundaries and a cross-reference pass).

## Why

The evolutionary system changed dramatically — central evolver + CQ-objective
loop (`central_evolver.clj` header, "EB10 … CQ-satisfaction as the
OBJECTIVE"), incremental accretion as the intended operating mode
(EVOLUTIONARY-PIPELINE.md:565-574), pure-JVM ColBERT, per-source honest
statuses, sized budgets, MS-4 idempotent landing — and the docs must catch up
AND become genuinely user-facing: a consumer wiring blackboards/nodes to
MULTIPLE evolving graphs.

## Staleness inventory (per doc, evidence from this pass)

**Legend:** WRONG = states something now false · MISSING = current capability
absent · SURVIVES = keep.

### `docs/ARCHITECTURE-ONTOLOGY.md` (304 lines)
- WRONG: Write-Side Adapters (:110-116) presents the legacy 5-sheet builder
  (`build-ontology-from-sources` routing to csv/json/sql/text/unified sheets)
  as "the front door" — EVOLUTIONARY-PIPELINE.md:720-726 rules that whole
  path "a predecessor architecture the central evolver replaced". Integration
  Surface (:222-225) shows `build-ontology-from-sources` as the greenfield
  entry.
- WRONG-in-part: Strategic Direction (:246-272) predates the central evolver
  and (after Initiative A) the component split; the "known blocker" text
  (:264-272) describes the sheets→orc-service circularity as unresolved.
- MISSING: central evolver / `run-central-evolver!`, greenfield-vs-maintain
  (EB11 — maintain arm live, central_evolver.clj:1859-1861), accretion mode,
  per-source reports, ORSD/CQ objective, budgets, MS-4 idempotent landing.
- SURVIVES: the substrate-vs-application frame (:9-104), invariants
  (:195-211), vocabulary, onboarding-paths sovereignty story, gap matrix as
  historical record.
- Also: header carries a date ("Authoritative as of 2026-06-10") — date-free
  discipline says order by story, not timestamp.

### `docs/ONTOLOGY.md` (2358 lines)
- WRONG: "The evolutionary builder" section (:186-202) documents
  `interface/evolutionary.clj`'s `build-from-sources` / `evolve` as THE
  builder entry ("uses ORC behavior trees to LLM-discover…") — the legacy
  path. "Known issues … BFS scoping limitation" pointer (:202) — S02
  section-keyed projection + scoped BFS landed (read_models.clj:258-274;
  hybrid-search docstring "S02: … closing the BFS isolation leak",
  interface.clj:1598-1601) — verify the Known-issues section then fix.
- WRONG-framing (already ruled): the three-layer framing as the system
  (ARCHITECTURE-ONTOLOGY.md:5-7 supersedes) — and after Initiative A most of
  its self-improving API reference (:271-446+) belongs to the OTHER
  component's docs.
- MISSING: central evolver, accretion, hybrid-search's full scoping surface
  (`:ontology-ids`, `:auto-widen-alignments?`, `:per-source-cap` —
  interface.clj:1555-1613), orientation cards, S19 grants.
- SURVIVES: the six-step "memory for your behavior trees" on-ramp (:27-173 —
  good user-facing shape worth extending, not deleting), multi-memory
  `ontology-id` step (:122+).

### `docs/SELF-IMPROVING-LOOP.md` (970 lines)
- WRONG: "Harvest (durable promotion) … **not yet shipped on this branch**"
  (:280 table row) — `core/harvest.clj` EXISTS on this branch (EL-4,
  `on-tree-class-check-harvest` processor :232) and is registered by the
  interface (interface.clj:36 "EL-4: register the harvest processor").
  GETTING-STARTED.md:1370 repeats the same stale claim.
- MISSING: harvest's live behavior + its conservative gate; (post-A) the new
  component's require surface.
- SURVIVES: the opt-in boundary story, detect-and-defer, the 7-stage
  operations section, troubleshooting.

### `docs/GETTING-STARTED.md` (1434 lines)
- WRONG: harvest row (:1370, "Designed, not yet shipped on this branch").
- STALE-framing: "Python required" table columns (:94, :373, :553, :795,
  :810, :946, :964, :1141) — all correctly say "No", but the column itself
  memorializes the retired Python-bridge era; fold into the DJL/heavy-JVM
  column on the next content pass (low priority, cosmetic).
- SURVIVES: the progressive walkthrough structure — it is the house style
  the new guide must match (real, runnable, no pseudo-API).

### `docs/LIVING-DESCRIPTIONS.md` (163 lines)
- WRONG: "Judge integration (added 2026-06)" heading (:126) — date in a
  living doc.
- MISSING: harvest as the loop's terminus; post-A component ownership.
- SURVIVES: the three-granularity model, anti-recency story.

### `docs/RLM-GUIDE.md` (1031 lines)
- Largely current on `:auto-classify?` (:244, :314-425) and `mint-behavior!`
  (:759). MISSING: the S19 granted-ontology tools + S20 orientation card as
  a consumer-facing section (they are documented in ns docstrings —
  sandbox_tools.clj, orientation_card.clj — but thinly in this guide;
  verify what :505+ covers before writing).
- Post-A: pointer updates only (SS-5 owns).

### `docs/COLBERT-INTEGRATION.md` (438 lines)
- Current (pure-JVM story, parity provenance, loud legacy-artifact failure).
  SURVIVES nearly whole. Verify the ontology-side reindex mentions against
  the post-split component names (ED-4).

### `docs/PATTERN-RECORDING.md` (526 lines)
- Structurally two docs concatenated (a modern user-facing top, :1-203, and
  an older "Manual Self-Learning" reference, :204-526, with overlapping
  Quick Starts). Post-A it documents the split component's surface. Needs a
  dedupe pass; no factual errors found in this pass (shallow read —
  re-verify in-slice).

### `docs/ONTOLOGY-MCP.md` (480 lines)
- WRONG at the root: documents a running 13-tool MCP server, but
  `components/ontology-mcp-server/` contains NO source at all (only
  `.DS_Store` files; no `deps.edn`) — verified by `find` this pass. Either
  the server lives in another repo (then the doc must say so) or it was
  removed (then the doc archives). **User ruling required** (shared with
  system-split open decision 5).

### `docs/EVOLUTIONARY-PIPELINE.md` (823 lines)
- FRESH — the anchor. New docs LINK to its charts (README classDef mermaid
  style); nothing redraws them. Only the appendix legend's "sibling
  capability of the ontology component" phrasing changes after A (SS-5).
- One gap worth an in-place line: the accretion section (:565-574) names
  `development/src/incremental_graph_b.clj` — a dev runner, not a component
  API. The consumer guide must be honest about that boundary (see open
  decisions).

### `README.md` + `CLAUDE.md` + `docs/COMPONENT-MAP.md` + `docs/PACKAGES.md`
- README ontology row (:169) still reads "Three-layer concept graph with
  embeddings and pattern discovery" — the superseded framing; CLAUDE.md's
  ontology row is better ("also a general-purpose evolutionary ontology
  extractor…") but predates the central-evolver/accretion story and (post-A)
  the component split. All four are surface-refresh targets (ED-3).

## The new consumer guide — skeleton

Working title: **`docs/USING-EVOLVING-GRAPHS.md`** — "Wiring workflows to
evolving knowledge graphs". The user's explicit story: one consumer, MANY
graphs — a user-memory graph, a domain-knowledge graph, an HR-documentation
graph, a customer-service-docs graph — each built and continuously evolved by
the evolutionary system, each granted to nodes via the real scoping
machinery. House style: GETTING-STARTED's progressive, runnable,
no-pseudo-API discipline; date-free; story-ordered; mermaid via LINKS to
EVOLUTIONARY-PIPELINE.md plus at most ONE new overview chart in the README
classDef style.

Grounding (every section names its code anchor):

1. **One store, many graphs** — `ontology-id` scoping
   (ARCHITECTURE-ONTOLOGY.md:75; ONTOLOGY.md Step 4). Runnable: create two
   ontology-ids, write to both, query each in isolation.
2. **Build a graph from your sources** — the central evolver
   (`run-central-evolver!`, central_evolver.clj:1798+): one HR-docs source →
   a validated graph; link the pipeline chart. Honest per-source
   reports/statuses shown as REPL output.
3. **Keep it growing** — the accretion mode (EVOLUTIONARY-PIPELINE.md:565-595):
   greenfield run 1, maintain runs 2+ (EB11), reconcile-success advancement,
   partial-reconcile retry. Runnable manifest-driven loop patterned on
   `development/src/incremental_graph_b.clj` (with the honest caveat that
   the runner is a development harness today — see open decisions).
4. **Grant graphs to your nodes** — `:rlm {:granted-ontology-id(s)}`
   (rlm_sandbox.clj:309-313, :765-775): the seven-to-eight S19 tools
   (sandbox_tools.clj header), the isolation invariant ("the grant is the
   AUTHORITATIVE scope — any :ontology-id the model passes is ignored"),
   the orientation card rendered per granted id (orientation_card.clj
   header: identity / T-Box digest / content sample / tool affordances).
   Runnable: a `:repl-researcher` node granted the HR graph answering a
   question with `graph-search` + `neighborhood`.
5. **Blackboard nodes reading memory directly** — non-RLM access:
   `:code` nodes calling `hybrid-search` with `:ontology-id(s)`
   (interface.clj:1555-1613), ONTOLOGY.md Step-3 pattern generalized to the
   four-graph story.
6. **Many graphs, one workflow** — multi-grant (`:granted-ontology-ids`,
   primary-grant orientation note rlm_sandbox.clj:795-799) + alignment
   auto-widening (`widen-ontology-ids`, read_models.clj:901-927: single-hop,
   registry-driven; `:auto-widen-alignments?` default-on) — e.g. the
   customer-service graph aligned to the domain-knowledge graph so support
   answers ground in product truth.
7. **Where the self-improving loop fits** — one short section: the flagship
   application of the same machinery, LINK to SELF-IMPROVING-LOOP.md (post-A:
   the new component). No redocumentation.
8. **Operational honesty** — budgets, per-source outcomes, partial
   reconcile, idempotent re-landing (MS-4), what failure looks like and what
   survives it.

## Slice index

| Slice | Title | Blocked by |
|---|---|---|
| [ED-1](ED-1-staleness-fix-pass.md) | Staleness-fix pass across the evolutionary/ontology docs | — (start anytime) |
| [ED-2](ED-2-using-evolving-graphs-guide.md) | The consumer guide: USING-EVOLVING-GRAPHS.md | — (start anytime; live-verify needs a quiet machine) |
| [ED-3](ED-3-surface-refresh.md) | README / CLAUDE.md / COMPONENT-MAP / PACKAGES surface refresh | ED-1, ED-2; component NAMING decision for final tables |
| [ED-4](ED-4-cross-reference-pass.md) | Cross-reference pass once split boundaries exist | SS-5 (and ideally SS-6) |

## Open user decisions (Initiative B)

1. **ONTOLOGY-MCP.md fate** — archive vs. rewrite-as-external (the component
   directory is source-less; shared with system-split decision 5).
2. **Accretion promotion** — the guide documents the dev-runner pattern
   honestly; promoting `incremental_graph_b` into a component API is a CODE
   initiative outside this docs overhaul. Does the user want that filed?
3. **Guide filename/title** — `USING-EVOLVING-GRAPHS.md` proposed; ratify or
   rename before ED-2 lands (glossary discipline: the chosen term is then
   used verbatim everywhere).
4. **ONTOLOGY.md's future** — after ED-1 + SS-5 it shrinks to the substrate
   on-ramp + API reference; alternative is folding the on-ramp into the new
   guide and pointing ONTOLOGY.md at it. Default: keep both, cross-linked.

## Not determined this pass (report faithfully)

- PATTERN-RECORDING.md and ONTOLOGY-MCP.md were read at heading depth, not
  line-by-line — their slices carry a full-read verification step.
- ONTOLOGY.md "Known issues" exact current text (:202 pointer) was not read;
  ED-1 verifies the S02 fix against it before editing.
- Whether RLM-GUIDE.md :505+ already covers S19/S20 adequately — flagged for
  in-slice verification rather than assumed missing.
