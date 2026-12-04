# MC-1 — Uniform container tool contract + format/directory resolution

**Type:** AFK · **Prototype:** YES (contract shape) · **Parent:** `README.md`

## What to build
Define the ONE uniform "container" tool contract every per-format V06 specialist
implements, so the extract pipeline becomes truly format-agnostic. A SQL DB's
tables, an Excel workbook's sheets / a directory's workbooks, and a CSV's single
file are all "containers". The contract (every specialist returns the SAME shapes):

- `list-containers` → `[{:name … }]` (sql: tables; excel: sheets across workbook(s)/dir; csv: the one file; text: n/a)
- `sample-rows` *(container, n)* → `[keyed-map]` (a vector of column-name→value maps — UNIFORM across media)
- `stream-all` *(container, opts)* → keyed-map windows
- `relations` *(container)* → `[{:from :to :via}]` (sql: foreign-keys; excel/csv: shared-column heuristic; optional)

Also: make `source-tools-for` resolve a source by an EXPLICIT `:format` (the survey's
`:granted-source` already passes one) AND recognize a directory-of-workbooks as
`:excel` — not only by file extension (the gap that threw "no source tools for
descriptor" on the O*NET directory).

## Acceptance criteria
- [ ] The contract is documented (a single doc/namespace docstring) — the 4 tool shapes + their return schemas, format-agnostic.
- [ ] `source-tools-for` returns the `:excel` tool-map for `{:type :excel :path <directory>}` AND for an explicit `{:format :excel}` with no resolvable extension.
- [ ] Contract conformance tests assert each existing specialist (csv/sql/excel) exposes the 4 tools with the declared return shapes (keyed maps, not positional vectors).
- [ ] `known-formats`/`detect-format` updated; no regression to existing single-file resolution.

## Prototype (YES)
Prototype the tool-map SHAPE before committing the protocol: what `list-containers`
returns per format, the exact keyed-row-map shape `sample-rows`/`stream-all` emit,
and what `relations` looks like (sql FK vs excel/csv heuristic). A small EDN/state
sketch that nails the contract shape — not a working demo.

## Blocked by
MC-0.

## Handoff focus
`orc_service/core/source_tools{,_csv,_sql,_excel,_text}.clj` + the `source-tools-for`/`detect-format`/`extension->format` dispatch. This slice defines the protocol + the resolution fix; MC-2/MC-3 make the specialists fully conform. Re-orchestrate (P8) — extend the existing registry, don't fork it.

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
