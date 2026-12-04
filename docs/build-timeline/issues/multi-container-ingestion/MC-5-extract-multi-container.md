# MC-5 — Extract subbehavior → multi-container

**Type:** AFK · **Prototype:** YES (the multi-container loop shape) · **Parent:** `README.md`

## What to build
Re-orchestrate the Extract subbehavior (`ontology-extract/extract@v1`) from
single-container to MULTI-container — the core of the sprint. Instead of grounding
+ streaming ONE container, it `list-containers` for the source and runs a
SAMPLE→AUTHOR→APPLY pass PER container, accumulating the drafts. The model-spec's
entity-types map to the containers they live in. Keep the subbehavior's identity:
the `<family>/<behavior>@vN` name, the `:reads [:model-spec :source]` /
`:writes [:concept-drafts :relationship-drafts :extraction-report]` C1 contract,
`:reasoning`-first AUTHOR (#13/P9), and the `with-resilience` wrapper on the
failure-prone AUTHOR→APPLY legs (now that `:llm-condition` works).

## Acceptance criteria
- [ ] IPEDS (multi-table) extracts from MORE THAN ONE table (e.g. institutions from HD2022 + programs/completions from C2022_A), not just the largest — concept drafts carry real URIs from multiple containers.
- [ ] O*NET (multi-sheet directory) extracts from multiple sheets/workbooks — real keyed-row drafts, not 0.
- [ ] csv/sql single-container sources still extract correctly (no regression) — the single-container case is just `list-containers` of size 1.
- [ ] `:extraction-report` honestly records per-container coverage (containers seen / streamed / rows) — no false-green; a 0-draft container surfaces.
- [ ] Verified through the subbehavior's `:reads`/`:writes` contract via `:delegate` on REAL sources (no mocks).

## Prototype (YES)
Prototype the loop SHAPE: how containers are enumerated + iterated inside the
existing 3-node sequence, how per-container drafts accumulate onto the blackboard,
where `with-resilience` wraps (per-container vs whole), and how the
`:extraction-report` aggregates. A runnable sketch of the control flow — confirm
the shape before wiring it into the @v1 sheet.

## Blocked by
MC-4.

## Handoff focus
`extract_subbehavior.clj` (`extract-subbehavior-def`, the `:code`→`:llm`→`:code` body, `with-resilience`). Re-orchestrate (P8) — reuse the three node fns + the contract; only the iteration changes. Do NOT bake source paths into the sheet (one sheet serves every source).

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
