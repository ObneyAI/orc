# Handoff — GC-7: Bound the reconcile O(n²) + extract draft volume

**Issue:** [`../issues/multi-container-graph-correctness/GC-7-bound-reconcile-and-extract-scale.md`](../issues/multi-container-graph-correctness/GC-7-bound-reconcile-and-extract-scale.md)
**Type:** AFK · **Prototype:** measure-on-real (inline) · **Blocked by:** GC-4 (✅) · **Blocks:** GC-5
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

---

## The problem (root-caused in GC-4 — real line anchors)

GC-5's comprehensive build never finishes. Compute, not memory (GC-4's SQLite store fixed memory):
- **Extract** streams a ~1.6M-row table (IPEDS `C2022_A`) at `:max-windows 50` (`extract_subbehavior.clj:366,428`) / `default-max-containers` (`:92`) → ~125k drafts.
- **`attribute-links`** (`reconcile_subbehavior.clj:225`): `existing-attrs` (line 263, every existing concept × its attrs) × `(new-concepts × their-attrs)` (line 267) with a **jaro-winkler compare per pair** (line 273). 125k drafts × several attrs → billions of comparisons. Called at `:365`.
- **check-before-mint probe** (the `:code` PROBE step, docstring ~34): a per-draft `hybrid-search` → ~125k searches.

## The change (behavior-preserving — cut the WORK, not the output)

1. **`attribute-links` — bucket, don't cross-product.** Index `existing-attrs` into a map keyed by the NORMALIZED attribute key (`attr-key-str`). For each new attribute, look up its bucket(s) by exact-normalized key (hash) and run the jaro-winkler near-match ONLY within the small candidate set the bucketing yields — instead of scanning ALL existing-attrs. The emitted `:links` (same `:new-uri`/`:existing-uri`/`:new-attr-key`/`:existing-attr-key`/`:value`/`:kind`) MUST be identical to today's on the same input. Reuse `dedup/jaro-winkler-similarity` + `attr-key-str` (no fork). For the jaro-winkler "near but not exact key" case, derive candidate buckets structurally (e.g. by a cheap blocking key — a prefix / length band — so near-matches still land in the same bucket) rather than a global scan; if a bucket is still huge, cap + report (Discipline 4). Settle the blocking scheme in the inline prototype so links stay identical.
2. **Probe — bound at scale.** Batch / threshold the per-draft `hybrid-search` so it is not unbounded × draft-count; surface any coverage reduction honestly (never a silent skip).
3. **Extract — bound the draft volume.** Tighter per-source row caps / `:max-windows` / `:max-containers` for large tables so the draft count stays tractable, honest truncation reporting. The model's `:canonical-row-filter` grain should already collapse breakdown rows; the cap is the backstop.

## Prototype (inline, measure-on-real — informs the blocking scheme + thresholds)

On a capped real slice of `C2022_A`, measure: existing-attr count, new-attr count, comparisons in the current `attribute-links`. Confirm the bucketed version produces the IDENTICAL `:links` set with a fraction of the comparisons. Pick the blocking key + bucket cap from the measurement. Trim to the decision; not the shipped impl.

## TDD cycle list (tests FIRST, red→green)

1. **RED→GREEN — behavior-preserving:** on a small fixture (a handful of new + existing concepts with overlapping/near attribute keys + values), the bounded `attribute-links` emits the SAME `:links` (set-equal) as the current implementation. (Capture the current output first as the golden, then refactor.) A bug in the bucketing that drops/changes a link makes this RED.
2. **RED→GREEN — scale bound:** a synthetic large draft set (5–10k concepts × several attrs) reconciles with BOUNDED work — assert a comparison-count / wall-clock ceiling. Reverting the bucketing (back to the full cross-product) blows the metric past the ceiling (RED).
3. **GREEN — probe bounded:** the check-before-mint probe count is bounded at scale; coverage reduction is reported.
4. **Live — comprehensive build COMPLETES:** a real multi-container build over the large IPEDS table(s) on the GC-4 `:sqlite` store reaches a TERMINAL status (no never-finishing, no OOM). Bounded run (future + deref timeout + System/exit). Capture the terminal status + projection counts read from disk. THIS is the proof GC-4 could not produce.

Each test must go RED with the change reverted — prove it.

## Do NOT touch

- Reconcile MERGE semantics: `reconcile-graph!` entity-level merge, the dedup cascade verdicts (`dedup_cascade.clj`), the S08 equivalence recording. GC-7 only bounds the `attribute-links` + probe WORK + the extract caps.
- GC-1/GC-2/GC-3/GC-6 logic. The canonical-URI minting, the cross-container relating bound, the vocabulary.

## Live-QA the orchestrator (me) will run after you return

Independent `/inspect-orc`: re-run cycles 1–3; capture the current `attribute-links` output on the fixture MYSELF and diff against the bounded version (identical links); revert the bucketing and confirm the scale metric explodes (RED); run the real comprehensive build on the `:sqlite` store and confirm it reaches a terminal status with a connected read-back; full poly gate (`:all-bricks`) incl. reconcile/dedup suites unregressed; 0 orphan this-repo JVMs (I have had to kill stuck builds twice — VERIFY your runs are bounded); nothing committed until it holds.

## Dependency rule

GC-5 (acceptance) runs the comprehensive build that GC-7 makes completable. I'll craft GC-5's handoff once GC-7 lands and a real build actually completes connected.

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
