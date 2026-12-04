# GC-5 — Acceptance: comprehensive connected graph-B build

**Type:** HITL · **Prototype:** no · **Blocked by:** GC-1, GC-2, GC-3, GC-4
**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md) — stories 4, 5, 12

## What to build

The gated acceptance: ONE comprehensive (uncapped or high-cap) build over the real BRYC-5 corpus (IPEDS SQLite, CIP→SOC crosswalk CSV, O*NET Excel directory, LA-OEWS wages, PSEO) that produces a SINGLE CONNECTED, CORRECT graph B — the new-side artifact for the original A2-vs-B head-to-head. This is verification + capture, not new logic: it runs the EB12 driver with GC-1's canonical URIs, GC-2's bounded relating, GC-3's honest measurement, and GC-4's persistent store all in place, and a human signs off the result.

The build is auditable: the only per-source text handed to the builder remains the DOMAIN GOAL — no table/column/offset/LIMIT/join/key/crosswalk. Every cross-source link in graph B must be the builder's OWN discovery.

## Acceptance criteria

- [ ] The comprehensive build reaches a TERMINAL CQ verdict (an honest terminal — `:complete` or a diagnosed `:failed-cq`, not a crash/OOM).
- [ ] **ONE connected graph:** the graph-health check (GC-3) reports NO multi-convention fragmentation for any entity type; there are NOT two parallel subgraphs.
- [ ] **The chain reads back:** a program→field→occupation→institution→earnings multi-hop path reads back from the projection (the crosswalk's CIP→SOC bridge now connects IPEDS programs to occupations) — proven by reading the graph, not a return value.
- [ ] Reconcile actually merged duplicates: institution/program/occupation counts reflect DISTINCT real-world entities (no `degree_program:`/`program/` split remaining).
- [ ] Coverage is real, not a capped sample (GC-4 persistent store; GC-2 bound prevents OOM) — captured stats are convention-agnostic (GC-3).
- [ ] No false green (Discipline 4): a fragmented graph, an unmerged duplicate set, a dangling-edge blowup, or a raw-row dump is a FAIL.
- [ ] Captured artifact + CQ verdict written for HITL sign-off; JVM hygiene confirmed (bounded run, 0 orphan this-repo JVMs after).
- [ ] Full poly gate green at the commit.

## Handoff focus

Read-first: `eb12_graph_b_central_evolver.clj` (driver + read-back analysis), the BRYC-COMPARISON-RUN-DESIGN doc, and the landed GC-1…GC-4 seams. This slice is run + adversarial verify + capture — apply `/inspect-orc` in full: re-run, confirm the chain reads back from REAL projections, confirm 0 fragmentation, rule out measurement artifacts (GC-3), confirm honest terminal. Surface honest negatives (Discipline 9) — if any hop is still broken, root-cause WHERE (which source/URI) before declaring done. On sign-off this graph B feeds the A2-vs-B head-to-head (out of scope here).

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
