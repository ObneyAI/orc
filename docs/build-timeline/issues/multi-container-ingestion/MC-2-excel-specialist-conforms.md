# MC-2 — Excel specialist conforms to the container contract

**Type:** AFK · **Prototype:** NO · **Parent:** `README.md`

## What to build
Make the Excel V06 specialist (`source_tools_excel.clj`, the V05 tools) fully
implement the uniform container contract from MC-1:

- `sample-rows` and `stream-all` return **keyed row maps** (column-name → value),
  reusing the V05 `sheet-columns` header-detection (which already handles
  Census/PSEO title-rows-before-header) to derive the keys — NOT positional cell
  vectors. This closes the gap where Excel grounded to `[]`.
- `list-containers` enumerates a workbook's sheets AND, for a directory path,
  every workbook's sheets (reuse `excel-dir-sheets`).

## Acceptance criteria
- [ ] `sample-rows`/`stream-all` over a real `.xlsx` return keyed maps whose keys are the detected column headers (verified on PSEO `pseo_la.xlsx` — the title-row case — and an O*NET workbook).
- [ ] `list-containers` enumerates sheets of a single workbook AND workbooks-of-a-directory (verified on `db_30_1_excel`).
- [ ] Conformance tests (skip-if-fixture-absent like V05) prove the contract shapes on REAL O*NET + PSEO files — no synthetic-only pass.
- [ ] Existing V05 tests still green.

## Prototype (NO)
Conforming an existing specialist to the MC-1 contract — no new design.

## Blocked by
MC-1.

## Handoff focus
`source_tools_excel.clj` (V05) + its V05 test fixtures. The keying logic already exists in `sheet-columns`; route `sample-rows`/`stream-all` through it. Re-orchestrate (P8) — extend V05, don't fork.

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
