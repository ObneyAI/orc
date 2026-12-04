# MC-4 — Make the grounding + apply consumers container-agnostic

**Type:** AFK · **Prototype:** NO · **Parent:** `README.md`

## What to build
Route the two extract-pipeline consumers through the uniform container contract so
they work for ANY format and ANY container, deleting the format-specific branches:

- `mechanical-sample-rows` (DT4 grounding): take a container (or pick a default
  via `list-containers`) and return keyed rows via the specialist's `sample-rows`
  — for EVERY format including Excel (no more `:else []`).
- `apply-extraction-transform!` (V20 apply): stream the named container via the
  specialist's `stream-all`; resolve a directory/explicit-format descriptor via
  MC-1; keep the MC-0 selector-validation, `:max-windows` bound, and row dual-key.

## Acceptance criteria
- [ ] `mechanical-sample-rows` returns non-empty keyed rows for csv AND sql AND excel (single file) — verified on real crosswalk.csv, IPEDS table, O*NET sheet.
- [ ] `apply-extraction-transform!` streams + applies a transform for csv/sql/excel and an excel DIRECTORY descriptor without "no source tools" / SQLITE errors.
- [ ] No format-conditional `:else []` / extension-only logic remains in the consumers — format-specifics are entirely in the specialists (P12).
- [ ] Existing csv/sql apply behavior unchanged (regression green).

## Prototype (NO)
Re-routing existing consumers through the MC-1 contract.

## Blocked by
MC-1, MC-2, MC-3.

## Handoff focus
`discovery_tree.clj` (`mechanical-sample-rows`) + `rlm_discovery.clj` (`apply-extraction-transform!`). Re-orchestrate (P8) — keep DT4 grounding + V20 apply; only change HOW they obtain rows (via the contract). The MC-0 fixes in `apply-extraction-transform!` must survive.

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
