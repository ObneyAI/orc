# GC-2 — Bound within-source / cross-container relating

**Type:** AFK · **Prototype:** no · **Blocked by:** GC-1
**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md) — stories 8, 9
**Related filed issue:** [`../mc6-cross-container-edges-unbounded.md`](../mc6-cross-container-edges-unbounded.md)

## What to build

`cross-container-relationship-drafts` (MC-6) emits one edge per (A×B) pair for every shared `:via` value across two containers. For a high-cardinality key with many rows per value (a completions-style table with dozens of rows per institution id), the count per value is `countA(v) × countB(v)` and the total is a combinatorial blow-up — this caused the build-#1 `OutOfMemoryError` at 9 GB. MC-6's tests only exercised a small case (20×100), so it was invisible.

Bound it: emit cross-container edges at the CANONICAL-ENTITY level — dedupe each side to one entity per key value BEFORE pairing, so the product is bounded by DISTINCT key values, not rows. This composes naturally with GC-1: once URIs are canonical, two rows for the same key value ARE the same entity and pre-merge, so the explosion collapses on its own — this slice makes that bound explicit and guarded. Where a many-per-value join genuinely remains, cap pairs-per-value and emit an HONEST truncation report (never silently drop — Discipline 4); prefer an entity-merge hint over N×M edges.

## Acceptance criteria

- [ ] **Scale regression (RED→GREEN, live):** a synthetic many-rows-per-key source (e.g. 50 rows × 50 rows sharing one key value) yields a BOUNDED edge count (≈ distinct key values, not rows²). Reverting the bound makes the edge count explode (test RED).
- [ ] Edges are emitted at the canonical-entity level (deduped per key value before pairing) — verified the count reflects distinct entities, not raw rows (story 9).
- [ ] Any pairs-per-value cap that IS applied is reported honestly (count truncated surfaced, not silent — Discipline 4); no silent top-N.
- [ ] The MC-6 small-case behavior is preserved (existing MC-6 tests stay green — re-orchestrate, not rewrite).
- [ ] Full poly gate green; no regression in MC-5/MC-6/EB5 suites.

## Handoff focus

Read-first: `extract_subbehavior.clj` `cross-container-relationship-drafts` + the MC-6 test, GC-1's landed canonical-URI seam (craft this handoff from GC-1's REAL produced URI format — do NOT pre-write it before GC-1 is inspected). The change is the edge-emission/dedup logic; keep it pure and unit-testable. Live-QA: the synthetic many-rows-per-key probe above, plus confirm the real BRYC slice's within-source edge count is sane. Dependency rule: this slice's bound must hold under GC-1's canonical entities — verify with the real URI format, not a guess.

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
