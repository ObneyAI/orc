# GC-3 — Measurement hardening + graph-health fragmentation check

**Type:** AFK · **Prototype:** no · **Blocked by:** none (parallel with GC-1)
**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md) — stories 6, 7

## What to build

Two measurement defects let the fragmentation read as success and produced a FALSE analyst read ("1 institution / no occupations") during MC-7 review:

1. **Convention-blind classifiers.** `uri-kind` and the connectivity role-detector split URIs on `:` only, so every slash-scheme URI (`program/01.0901`, `occupation/25-9021`) was bucketed as `:other`/absent. Make them classify by the scheme segment before `:` OR `/` (convention-agnostic). Mostly moot once URIs are canonical (GC-1), but harden anyway so measurement can never again hide a split.
2. **No fragmentation alarm.** Add a graph-health check that flags "≥2 distinct URI conventions map to the same logical entity type" as a fragmentation SMELL — so a build that fragments fails loudly (surfaced in the capture / health summary), never reads green.

This is the safety net for Discipline 2 (how could this pass while still being wrong?) and Discipline 9 (surface honest negatives) at the measurement layer.

## Acceptance criteria

- [ ] **Classifier (RED→GREEN):** mixed `:`- and `/`-scheme URIs classify into the correct kinds/roles (a `/`-scheme URI is NOT bucketed `:other`). Reverting to the `:`-only split makes this RED.
- [ ] **Graph-health (RED→GREEN):** a deliberately-fragmented graph (two URI conventions for one entity type) is FLAGGED by the graph-health check; a clean single-convention graph is NOT flagged.
- [ ] The fragmentation flag surfaces in the build capture / health summary (visible to a reviewer), not buried.
- [ ] Domain-agnostic — classification is by URI scheme structure, no baked entity names (Discipline 12).
- [ ] Full poly gate green; no regression in the EB12 analysis / stats path.

## Handoff focus

Read-first: the `uri-kind` / `kind-of` helpers + connectivity role-detector in `eb12_graph_b_central_evolver.clj` (the analysis section ~lines 190–270) and wherever graph stats are computed for the capture. These are pure functions over URIs — straightforward unit tests with mixed-scheme fixtures. Live-QA: re-run the analysis over the EXISTING MC-7 artifact EDN and confirm it now reports the real 1456 institutions / 581 occupations (not the false "1 / none") — this proves the measurement fix against real data. No event-store writes; keep pure.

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
