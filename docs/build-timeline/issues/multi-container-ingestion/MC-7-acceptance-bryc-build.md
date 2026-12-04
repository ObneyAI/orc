# MC-7 — Acceptance: clean full BRYC-5 build (EB12 tie-back)

**Type:** HITL · **Prototype:** NO · **Parent:** `README.md`

## What to build
The acceptance run: the full central evolver over all 5 BRYC sources — IPEDS
(SQLite, multi-table), CIP-SOC crosswalk (CSV), O*NET (Excel directory,
multi-sheet), LA-OEWS (CSV), PSEO (Excel) — via `run-central-evolver!` with
resilience ON, reaching `:complete`. This is where multi-container ingestion is
proven end-to-end and EB12 (the BRYC head-to-head) is unblocked.

## Acceptance criteria
- [ ] Build reaches a terminal `:complete` (or honest `:failed-cq`) — NOT `:failed-at-*`; every source contributes real concepts (captured verbatim).
- [ ] IPEDS contributes from MULTIPLE tables; O*NET contributes from MULTIPLE sheets — not one container each.
- [ ] Cross-source links FORM (IPEDS CIP ↔ crosswalk ↔ O*NET/wages SOC) AND within-source links form (MC-6); a program→field→occupation chain reads back; dangling-edge count surfaced honestly.
- [ ] Earnings/wage attributes are queryable; concepts auto-embedded + ColBERT-indexed (P2); 0 orphan ORC JVMs after.
- [ ] HITL: the user reviews the captured graph stats + CQ verdict and signs off. THEN the EB12 A2-vs-B comparison can run on this graph B.

## Prototype (NO)
This IS the acceptance run.

## Blocked by
MC-6.

## Handoff focus
The `development/src/eb12_graph_b_central_evolver.clj` driver (built this session — the read-back analysis + capture are reusable). Run the full 5 sources; capture verbatim; adversarially review where the graph is WRONG before declaring done. This is the new-side artifact for the EB12 head-to-head.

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
