# GC-12 — Incremental embed (skip already-embedded) + skip structural code-nodes

**Type:** AFK · **Blocked by:** GC-11b · **Blocks:** GC-11c (the comprehensive build must complete)
**Parent:** the multi-container-graph-correctness line. Root-caused during GC-11b's inspection.

## Root cause (confirmed, sourced — no assumptions)

GC-11b's reduced-cap read-back build did NOT complete (two exit-1 deaths at default heap, then a TIMEOUT at 18g heap — so NOT a heap OOM and NOT the SQLite pool; those were symptoms). The real bottleneck is the EMBED step:
- `embedding/embed-concepts-batch!` (`embedding.clj:453`) embeds EVERY concept it is handed (its `:skipped-count` is for blank-text only, NOT already-embedded).
- the EB7 caller `embed_index_subbehavior.clj:193` passes ALL concepts for the ontology on EVERY per-source call: `(filterv #(= ontology-id (:ontology-id %)) (rm/get-concepts ctx {}))`.
- So the whole accumulating graph is RE-EMBEDDED per source × per CQ-loop iteration — O(N × calls). GC-10 survived at ~3k concepts; GC-11 added ~2,500 spine code-nodes (they carry a label+description → pass the embed filter) + bigger linking-key attributes → ~14.6k embed texts → exceeded the time budget.

## What to build (the root-cause repair, NOT a band-aid)

1. **Incremental embed:** EB7 only embeds concepts that do NOT already have an embedding. Read the already-embedded set (the `:ontology/concept-embedded` projection) and skip them — so a per-source / per-iteration call embeds only the NEW concepts. Behavior-preserving (the final embedded set is identical); just no redundant re-embedding. Report the skipped-already count honestly.
2. **Skip structural code-nodes:** the spine's code-nodes (`:scope :reference`, GC-11b) are reached via graph traversal (`identified-by`), never embedding similarity — they must NOT be embedded. Exclude them from the embed selection. (Confirm `:reference` scope is the spine's marker and not used by semantic concepts that SHOULD be embedded; if ambiguous, mark code-nodes explicitly.)

## Acceptance criteria

- [ ] **RED→GREEN incremental:** given a graph where K concepts already have embeddings and M are new, an EB7 embed call embeds only the M new ones (assert via the embed report / the landed `concept-embedded` events read back — Discipline 7). Reverting → it re-embeds all K+M (RED). Behavior-preserving: every concept ends up embedded exactly once.
- [ ] **RED→GREEN skip code-nodes:** the spine's `:reference` code-nodes are NOT embedded (assert no `concept-embedded` for them); semantic concepts still ARE.
- [ ] **The build COMPLETES:** the reduced-cap real build (`:ipeds :crosswalk :onet`, GC-9 caps, SQLite, a sane heap) reaches a terminal status WITHOUT timing out / OOM (the GC-11c-unblocking proof — read the terminal + concept counts from the projection). Embed-text volume is now ~O(distinct concepts), not O(N × calls).
- [ ] Domain-agnostic; no false-green (an incomplete/0-concept build is a FAIL); JVM hygiene (bounded run, 0 this-repo orphans); ontology brick gate green (embed/EB7 + reused suites unregressed).

## Read-first list

1. `embed_index_subbehavior.clj` (the EB7 orchestration: `~193` the all-concepts read, the embed-concepts step `~196-237`, the report). 
2. `embedding.clj` `embed-concepts-batch!` (`~453`) + the `:ontology/concept-embedded` event/projection (how to read the already-embedded set).
3. `read_models.clj` (the concept-embedded projection — the already-embedded lookup).
4. GC-11b spine code-nodes (`:scope :reference`, `extract_subbehavior.clj` `linking-key-relationship-drafts` ~1337-1346).

## Handoff focus

The change is in EB7 (the embed selection): filter out already-embedded concepts (read the embedded projection) AND structural `:reference` code-nodes, before the batch. Reuse the existing embed command path; assert via the projection. The orchestrator runs the reduced-cap completion build during `/inspect-orc`.

## Core Disciplines (binding — verbatim, no reinterpretation, no exceptions)
1. NEVER make assumptions; NEVER explain an LLM-node result as "variance/transient/flaky" — root-cause every unexpected behavior before proceeding.
2. Verify QUALITY not just completion — ask "how could this pass while still being wrong?" and test that.
3. Deeply debug to root cause with explicit instrumentation when a symptom resists hypothesis cycles.
4. Synthetic / "it ran" is the FLOOR. Live REAL Grain + REAL LLM + REAL source files is mandatory; no false green (0 concepts / dangling / empty-URI drafts / one-container-of-many = FAIL).
5. Never bypass a bug with a silent fallback; fix the root cause.
6. TDD: vertical tracer bullets, tests FIRST (red→green→refactor); behavior through PUBLIC interfaces, not implementation details.
7. Grain/ORC: commands→schema-validated events; assert events LANDED by reading projections; no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, NOT rewrite — reuse V06 tools, DT4 grounding, V20 apply, EB5/EB6, with-resilience; do NOT fork a parallel Excel pipeline.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives, not masking.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH the contracts AND the LLM-reasoning quality.
11. Real key = shell env var ONLY, never committed; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — format-specifics live in the per-medium V06 specialist; pipeline stays generic.
13. Every `:llm` node writes `:reasoning` FIRST (node-scoped in concurrent contexts).
