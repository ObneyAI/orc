# GC-11d — Label/embedding resolution backup (for concepts lacking a linking-key value)

**Type:** AFK · **Prototype:** no · **Blocked by:** GC-11b · **Optional** (the D1 BACKUP path; only build if GC-11c shows real cross-source entities that the spine can't join because they carry no linking-key value)
**Parent scope:** [`../../prd/cross-source-identity-spine.md`](../../prd/cross-source-identity-spine.md)

## What to build

The linking-key spine (GC-11b) joins concepts that CARRY a shared linking-key value. Per decision D1, when a cross-source entity genuinely has NO linking-key value (so the spine can't attach it), the BACKUP signal is label/embedding resolution. Wire the EXISTING `entity_resolver` (cross-source match by exact normalized-label OR embedding cosine ≥ threshold → canonical-URI resolution) into the central-evolver path as the SECONDARY signal — applied only to concepts the spine did NOT join. Reuse, do not reinvent: `entity_resolver` already implements `concepts-from-different-sources?` / `select-canonical-uri` / `compute-canonical-uris` / `resolve-incremental` / `emit-entities-resolved-event`.

This is OPTIONAL / conditional: build it only if the real GC-11c acceptance run surfaces genuine cross-source entities that lack any linking-key value (an honest gap the spine reports). If the spine + carried linking-key values cover the real cross-source joins, GC-11d may be unnecessary — confirm from the real run before building.

## Acceptance criteria

- [ ] **Conditional trigger:** only proceed if GC-11c's real run shows cross-source entities the spine could not join for lack of a linking-key value (Discipline 2/9 — confirm the NEED, don't add machinery speculatively).
- [ ] **RED→GREEN:** two cross-source concepts with NO shared linking-key value but matching label/embedding → resolved to one node by `entity_resolver`; concepts that DON'T match stay distinct (no over-merge — the threshold is honest).
- [ ] **Secondary only:** runs AFTER / ALONGSIDE the spine, on concepts the spine did not join (the value-join is primary, D1). No double-merge conflict.
- [ ] Domain-agnostic; deterministic where possible (label-exact) + the embedding threshold reported honestly; real read-back (Discipline 7); no false-green (a wrong merge is a FAIL — Discipline 4). Full poly gate green; no regression.

## Handoff focus

Read-first: `entity_resolver.clj` (the cross-source matching + canonical-URI machinery), `reconcile_subbehavior.clj` (the S08 equivalence / dedup cascade — how it composes), the GC-11b spine (the primary join, to run first). Wire `entity_resolver` into the central evolver as the backup signal, after the spine, only on un-joined concepts.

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
