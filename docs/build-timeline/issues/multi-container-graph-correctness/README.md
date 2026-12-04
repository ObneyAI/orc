# Multi-Container Graph Correctness — issue index

**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md)
**Capstone of:** the multi-container-ingestion sprint (MC-0…MC-6 committed local; MC-7 acceptance build proved the architecture and exposed the fragmentation this line fixes).
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push.

## The one-line thesis (refined after GC-1 + research)

The MC-7 build is architecturally sound and far more complete than first measured (1456 institutions, 581 occupations, 500 CIP→SOC `prepares_for` edges all exist) — but it is **fragmented into two disconnected subgraphs**. Canonical URI FORMAT (GC-1) is the necessary floor, but research showed the REAL cause is deeper: the central evolver runs `survey → model → extract` PER SOURCE, and each source's Model `:llm` names its entity-types freely, so the same real entity is named differently across sources (`field_of_study` vs `field`, `degree_program` vs `program`). GC-1 mints the URI FROM that per-source type name, so divergent names → divergent URIs → still two nodes. **The keystone is GC-6: a shared DISCOVERED entity-type+key vocabulary that makes every source speak one identity, so the same entity gets the same `(type,keys)` → one URI → connected.** GC-1 is the floor beneath it.

The CIP→SOC crosswalk CSV is already a first-class ingest source — its 500 bridge edges already exist; they connect once the cross-source identities unify (GC-6) on top of canonical URIs (GC-1). No new source needed.

## Slices

| # | Slice | Type | Status | Blocked by |
|---|---|---|---|---|
| GC-1 | [Canonical URI minting (URI-format floor)](GC-1-canonical-uri-minting.md) | HITL → AFK | ✅ committed `5c597359` | none |
| GC-2 | [Bound within-source / cross-container relating](GC-2-bound-cross-container-relating.md) | AFK | ✅ committed `301cd7b2` | GC-1 |
| GC-3 | [Measurement hardening (uri-kind) + graph-health diagnostic](GC-3-measurement-and-graph-health.md) | AFK | ✅ committed `cc538157` | none |
| **GC-6** | [**Shared discovered entity-type + key vocabulary (KEYSTONE)**](GC-6-shared-discovered-vocabulary.md) | HITL → AFK | ✅ committed `7b370a83` | GC-1 |
| GC-4 | [Persistent (SQLite-v3) event store + scale root-cause](GC-4-persistent-store-scale.md) | AFK | ✅ committed `b69e9101` | none |
| GC-7 | [Bound reconcile O(n²) + extract draft volume](GC-7-bound-reconcile-and-extract-scale.md) | AFK | ✅ committed `0f413dc0` | GC-4 |
| GC-8 | [Model-extract delegate budget (serial-containers vs flat 180s)](GC-8-model-extract-authoring-timeout.md) | AFK | ✅ committed `5b003bb0` | GC-7 |
| GC-9 | max-containers/max-windows passthrough (bounded build) | AFK | ✅ committed `e0e82639` | GC-8 |
| GC-10 | [Degrade coercion + family↔detail SKOS hierarchy](GC-10-cross-source-key-grain-alignment.md) | AFK | ✅ committed `fbc78819` | GC-9 |
| **GC-11a** | [Carry discovered linking-key VALUES into attributes](GC-11a-carry-linking-key-values.md) | AFK | next | GC-10 |
| **GC-11b** | [Deterministic linking-key code-node SPINE](GC-11b-linking-key-spine.md) | AFK | pending | GC-11a |
| **GC-11c** | [CQ-gate traverses spine; connectivity-proof demoted; acceptance](GC-11c-cq-gate-traversal-acceptance.md) | HITL | pending | GC-11a,b |
| GC-11d | [entity_resolver label/embedding backup (conditional)](GC-11d-entity-resolver-backup.md) | AFK | pending (conditional) | GC-11b |
| GC-5 | [Acceptance — comprehensive connected graph-B build](GC-5-acceptance-connected-graph-b.md) | HITL | met-via GC-11c (CQ-gate) | GC-11 line |

## Sequencing

GC-1/2/3/6/4/7 are LANDED. GC-7 bounded the reconcile O(n²) (key-pair memoization — jaro-winkler flat at 49 as the graph grows 1000→5000; deterministic reconcile-scale build COMPLETES on the SQLite store, 0 dangling) + the probe + extract caps, behavior-preserving. But GC-7's live verify surfaced the NEXT blocker: the full LLM build now reaches a TERMINAL status (no hang) but **times out in the model-extract LLM-authoring node, UPSTREAM of reconcile** — so 0 drafts land. **GC-8 (next) root-causes + fixes that LLM-authoring timeout** so the per-source model→extract actually produces drafts at real-table scale. A secondary residual per-batch reconcile/snapshot growth (gentler than the killed attribute-links explosion) is also noted for GC-8/GC-5. THEN GC-5 is the gated acceptance — the comprehensive `survey → synthesis → model → extract → reconcile` build producing the ONE connected graph B (end-to-end defragmentation finally proven on the full corpus) for the A2-vs-B head-to-head. Cross-GRAIN rollup remains an explicit follow-up.

## Per-slice build loop

`/handoff` → `/prototype` (where flagged) → `/tdd` (tests FIRST, red→green) → `/inspect-orc` (independent re-run, revert-to-confirm-RED, live verify, full poly gate, JVM hygiene) → commit-LOCAL. The 13 Core Disciplines are embedded verbatim in every slice below.
