# GC-7 — Bound the reconcile O(n²) + extract draft volume (make the comprehensive build complete)

**Type:** AFK · **Prototype:** measure-on-real · **Blocked by:** GC-4 (✅ persistent store, where this was root-caused) · **Blocks:** GC-5
**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md)

## Why this exists (root-caused in GC-4)

GC-5's comprehensive build cannot complete — and it is NOT a memory problem (GC-4's persistent SQLite store fixed that). It is compute:

- **(a) Extract draft volume.** Streaming a large table (IPEDS `C2022_A`, ~1.6M rows) at the default caps (`:max-windows 50`, `default-max-containers`) produces ~**125k drafts** — deterministic from caps × table size.
- **(b) O(n²) reconcile.** Those drafts hit two quadratic passes in `reconcile_subbehavior.clj`:
  - `attribute-links` (line 225): builds `existing-attrs` = every existing concept × its attributes, then loops `(new-concepts × their-attrs) × existing-attrs` with a **jaro-winkler string compare per pair** (line 273). With 125k drafts × several attrs each → billions of comparisons.
  - the check-before-mint **probe**: a per-draft `hybrid-search` over the current graph (~125k searches).

Quadratic → the build never finishes (two stuck builds killed during GC-4 inspection).

## What to build

Make a comprehensive multi-container build COMPLETE without changing WHAT reconcile produces (same links, same merges) — only bound the WORK:

1. **Bound `attribute-links` (preserve output, cut the cross-product).** Replace the full `(new × existing)` jaro-winkler scan with a bucketed approach: index `existing-attrs` by NORMALIZED attribute key (a hash bucket), so a new attribute only compares against existing attributes in its candidate bucket(s) — exact/normalized-key matches become a hash lookup, and the jaro-winkler near-match runs only within a bounded candidate set (reuse the S12 jaro-winkler primitive — no fork). Same links emitted; work drops from O(N×M) to ~O(N+M) for the common case. Where a genuinely large bucket remains, cap + report honestly (Discipline 4).
2. **Bound the check-before-mint probe at scale.** Batch / skip-above-threshold / sample the per-draft hybrid-search so it is not 1 search × 125k drafts unbounded — with an HONEST report of any probe coverage reduction (never a silent skip).
3. **Bound the extract draft volume.** Tighter per-source row caps / `:max-windows` / `:max-containers` for large tables so the draft count stays tractable, with honest truncation reporting (no silent drop). Prefer the model's `:canonical-row-filter` grain collapsing breakdown rows; the cap is the backstop.

## Scope boundary

GC-7 is a SCALING/PERF fix that must be behavior-preserving on the data that fits today. It does NOT change reconcile's merge SEMANTICS, the dedup cascade verdicts, GC-1/2/3/6 logic, or the entity-level reconcile-graph!. Cross-grain rollup remains a separate follow-up.

## Acceptance criteria

- [ ] **Behavior-preserving (RED→GREEN):** on a SMALL fixture, the bounded `attribute-links` emits the IDENTICAL `:links` set (same `:new-uri`/`:existing-uri`/`:kind`) as the current implementation — proven by a test comparing old-vs-new output on the same input. Reverting the bound must NOT change the small-fixture output (so the test guards correctness, and a separate scale test guards the bound).
- [ ] **Scale regression (live):** a synthetic large draft set (e.g. 5–10k concepts each with several attributes) reconciles in BOUNDED time/work (assert a work metric — comparisons or wall-clock under a ceiling) where the current cross-product would blow up. Reverting the bucketing makes it explode (RED).
- [ ] **Probe bounded:** the check-before-mint probe count is bounded at scale, with any coverage reduction surfaced honestly.
- [ ] **Comprehensive build COMPLETES:** a real multi-container build over the large IPEDS table(s) on the GC-4 SQLite store reaches a terminal status (no never-finishing, no OOM) — the proof GC-4 could not produce.
- [ ] Domain-agnostic; deterministic (no LLM in these passes); no hardcoded phrase matching. Real Grain (assert via projection). JVM hygiene (bounded run, 0 orphans). Full poly gate green; reused reconcile/dedup suites unregressed.

## Prototype focus

Measure the real `attribute-links` blowup (existing-attr count × new-attr count × comparisons) on a capped real slice, confirm the bucketed version produces identical links with a fraction of the comparisons, and pick the bucket/cap thresholds from the measurement.

## Blocked by

- GC-4 (✅ persistent store — needed to run the completing build).

## Handoff focus

Read-first: `reconcile_subbehavior.clj` `attribute-links` (225–284), its call site (~365), the check-before-mint probe orchestration (~34, the `:code` PROBE step + `hybrid-search`), `dedup/jaro-winkler-similarity` + `attr-key-str` (the S12 primitives to reuse), and the extract caps (`extract_subbehavior.clj` `:max-windows 50` at 366/428, `default-max-containers` at 92). Do NOT change the merge cascade or entity-level reconcile.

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
