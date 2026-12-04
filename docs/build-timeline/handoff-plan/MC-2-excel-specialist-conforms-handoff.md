# MC-2 · /handoff — Excel specialist conforms to the container contract

Fresh-context brief. Issue: `docs/build-timeline/issues/multi-container-ingestion/MC-2-excel-specialist-conforms.md` (disciplines binding). **Blocked by MC-1 — DONE + committed (`80a6786d`).** Runs in parallel with MC-3 (different file).

## The goal
Make the Excel V06 specialist conform to the MC-1 container contract so the
`container-contract` surface returns **keyed row maps** for Excel (it returns
POSITIONAL cell vectors today — the one declared non-conformance MC-1 recorded,
and the root cause of the O*NET extract failure). After MC-2, an Excel source
grounds + streams exactly like CSV/SQL.

## The real MC-1 API you build on (verified)
- `source_tools.clj` `container-contract` (descriptor) → `{:format :list-containers :sample-rows :stream-all :relations}`. For excel, `:list-containers` is a 0-arg fn → one container per sheet across the workbook/dir, each carrying `:name` + `:path` + `:sheet`. `:sample-rows`/`:stream-all` are the bound excel tools — they emit POSITIONAL rows today.
- `contract->tool-symbol` (source_tools.clj ~220) maps excel's logical ops onto the existing excel tool symbols.

## Read first
- `components/orc-service/.../core/source_tools_excel.clj` (V05) — `sheet-columns` (header-detect, already handles the PSEO title-row-before-header case), `sample-rows`, `stream-all`, `list-sheets`, `excel-dir-sheets`. **`sheet-columns` is the existing keying logic — reuse it (P8).**
- `components/orc-service/.../core/source_tools.clj` — the `container-contract` excel branch + `contract->tool-symbol`.
- `components/orc-service/test/.../v05_excel_source_tools_test.clj` — the V05 tests + the skip-if-absent real-fixture pattern (PSEO `~/Downloads/pseo_la.xlsx`, O*NET `~/Downloads/db_30_1_excel`).
- The MC-1 contract docstring in `source_tools.clj` (the keyed-row shape you must match).

## The change
Make the excel `sample-rows`/`stream-all` (the ones the contract binds) return
`[{<column-header> <value>}]` keyed maps — key each row by the detected header
(via `sheet-columns`), addressing the specific sheet the contract container names
(`:path` + `:sheet`). Ensure `container-contract`'s excel `:sample-rows`/
`:stream-all` then yield keyed rows for both a single workbook and a directory
workbook+sheet. Do NOT change CSV/SQL (already keyed).

## TDD cycle (tests FIRST; REAL fixtures, skip-if-absent)
1. `sample-rows` over a real O*NET sheet returns keyed maps whose keys are the detected column headers (NOT positional vectors). RED on current code.
2. PSEO (title-row case): keys are the real headers, not the title row.
3. `container-contract`'s excel `:sample-rows`/`:stream-all` return keyed rows for a directory container (`:path`+`:sheet`).
4. **Flip the MC-1 `excel-conforms…` test** that currently asserts the POSITIONAL shape → assert keyed (this is the declared gap MC-1 left as a RED flag for you).
5. `list-containers` enumerates a single workbook's sheets AND a directory's workbooks (verify on `db_30_1_excel`).

## Do NOT
- Do NOT touch CSV/SQL specialists, the consumers (`mechanical-sample-rows`/`apply-extraction-transform!` — that's MC-4), or `source_tools.clj`'s resolution (MC-1, done).
- Do NOT fork — reuse `sheet-columns` (P8). Do NOT commit/push.
- Do NOT synthesize fake row shapes — if a fixture is absent, skip-if-absent (don't fabricate; Discipline #4).

## Live-QA the orchestrator will re-run
`container-contract` over the real O*NET directory yields keyed rows for a named sheet; the flipped conformance test is green; V05 tests still green; `brick:orc-service` no NEW failures (s20 cache failures are pre-existing/known); 0 orphan JVMs.

## Dependency rule
MC-2 + MC-3 land the specialist conformance MC-4 consumes. MC-4's handoff is crafted AFTER both land + are inspected.

## Core Disciplines (binding — verbatim, no exceptions)
1. NEVER assume; never explain an LLM result as "variance/transient/flaky" — root-cause first.
2. Verify QUALITY not just completion — "how could this pass while still being wrong?"
3. Deeply debug to root cause with explicit instrumentation.
4. Synthetic / "it ran" is the FLOOR; live REAL source files mandatory; no false green (positional-not-keyed = FAIL).
5. Never bypass a bug with a silent fallback; fix the root cause.
6. TDD: tests FIRST; behavior through public interfaces (the specialist via the uniform contract).
7. Grain/ORC: commands→events→projections; no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, not rewrite — reuse `sheet-columns`/the V05 tools; do NOT fork.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH contracts AND reasoning quality.
11. Real key = shell env var ONLY; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — format-specifics live in the per-medium specialist.
13. Every `:llm` node writes `:reasoning` FIRST (node-scoped in concurrent contexts).

## Report back
The keyed-row conformance diff; each test path + red/green; the flipped MC-1 conformance test; poly results (flag pre-existing s20); 0 orphan JVMs; nothing committed; anything unverified.
