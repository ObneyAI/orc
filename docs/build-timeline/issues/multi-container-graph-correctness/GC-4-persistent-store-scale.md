# GC-4 — Persistent (LMDB) event store + scale config

**Type:** AFK · **Prototype:** no · **Blocked by:** none (parallel with GC-1)
**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md) — story 10

## What to build

The EB12 dev driver uses an IN-MEMORY event store, so a comprehensive (uncapped) build can't hold the full event log — MC-7 build #2 only completed with a 20 GB heap + aggressive caps (max-windows 5, max-containers 6), which is NOT a real coverage build. Stand up the comprehensive/acceptance build on a PERSISTENT (LMDB) event store — the project already ships a persistent KV/event-store option — with adequate heap, so graph B reflects real coverage instead of a tiny sample.

Scope is the driver/infra seam ONLY: swap the in-memory store for the persistent one in the build path, confirm projections read back identically, and confirm a build that previously OOM'd (with GC-2's bound in place) now completes. No change to subbehavior logic.

## Acceptance criteria

- [ ] The EB12 comprehensive build path runs on a persistent (LMDB) event store, not the in-memory store.
- [ ] **Read-back parity:** projections (concepts/relationships) read back from the persistent store match what the in-memory path produced on a small fixture (a smoke proving the swap is behavior-preserving — Discipline 7, assert via projection read).
- [ ] A bounded but representative multi-container build COMPLETES on the persistent store within a sane heap (no OOM, no in-memory log blowup) — paired with GC-2's edge bound.
- [ ] Store path/config is a driver concern, not committed secrets; real key stays a shell env var (Discipline 11).
- [ ] JVM hygiene: the verify run is bounded (future + deref timeout + System/exit); 0 orphan this-repo JVMs after (Discipline 11).
- [ ] Full poly gate green.

## Handoff focus

Read-first: the `base-ctx` / processors / event-store construction in `eb12_graph_b_central_evolver.clj` (~lines 150–165), and the project's persistent event-store interface (grep `grain-event-store` / LMDB KV in deps + components). The change is wiring the persistent store into the build ctx. Live-QA: a small real multi-container build completing on the persistent store with projection read-back. Note: the FULL comprehensive build is GC-5's acceptance — this slice proves the store swap works at modest scale so GC-5 can run uncapped.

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
