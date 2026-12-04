# MC-1 · /handoff — Uniform container tool contract + format/directory resolution

Fresh-context brief. Issue: `docs/build-timeline/issues/multi-container-ingestion/MC-1-uniform-container-contract.md` (disciplines there are binding). Sprint plan: `…/multi-container-ingestion/README.md`. **Blocked by MC-0 — DONE + committed (`ef25150b`).** This is a **/prototype-first** slice.

## The goal
Define the ONE uniform "container" tool contract every per-format V06 specialist
implements, so the extract pipeline (MC-4/MC-5) becomes format-agnostic — AND fix
source resolution so an Excel **directory** / a `:type`-keyed descriptor resolves
to real tools instead of throwing "no source tools for descriptor".

The contract (every specialist returns the SAME shapes):
- `list-containers` → `[{:name … }]` (sql: tables; excel: sheets across workbook(s)/dir; csv: the one file; text: n/a)
- `sample-rows` *(container, n)* → `[keyed-map]` (column-name→value maps — UNIFORM across media)
- `stream-all` *(container, opts)* → keyed-map windows
- `relations` *(container)* → `[{:from :to :via}]` (sql: foreign-keys; excel/csv: shared-column heuristic; optional)

## Read first
- `components/orc-service/.../core/source_tools.clj` — `detect-format` (line 53), `known-formats` (72), `source-tools-for` (77), `source-tool-docs-for` (123). NOTE: `detect-format` ALREADY honors an explicit `:format`; the gap is (a) extract descriptors pass **`:type`** not `:format`, and (b) a **directory** path has no extension → falls through to `:text` → nil tools.
- `components/orc-service/.../core/source_tools_{csv,sql,excel,text}.clj` — the per-format specialists + their CURRENT tool symbols (csv: peek-columns/sample-rows; sql: list-tables/table-schema/foreign-keys/sample-rows/query; excel: list-sheets/sheet-columns/sample-rows/count-rows/stream-all/excel-dir-sheets). The contract maps onto these.
- `docs/ORC-PRINCIPLES.md` §11 (domain/format reusable) — format-specifics live in the specialist; consumers stay generic.

## /prototype FIRST (the contract shape — do this before any production edit)
Sketch (REPL or a throwaway EDN) what the 4 contract fns RETURN for each format,
against the REAL fixtures: IPEDS `~/Downloads/output.db` (sql), `cip_soc_crosswalk.csv`
(csv), an O*NET workbook + the `~/Downloads/db_30_1_excel` directory (excel). Nail:
the exact `list-containers` shape, the keyed-row-map shape `sample-rows`/`stream-all`
emit (keys = real column names, NOT positional), and what `relations` looks like
(sql FK vs the csv/excel shared-column heuristic). Confirm the shape is uniform
across all three before committing the protocol. Capture the prototype's decided
shape (inline it into the contract docstring).

## The change (after the prototype locks the shape)
1. **Define + document the contract** — one place (a namespace/protocol/spec) declaring the 4 tool shapes + return schemas, format-agnostic.
2. **Resolution fix** in `source_tools.clj`: `detect-format`/`source-tools-for` must resolve `{:type :excel :path <dir>}` AND an explicit `{:format :excel}` with no extension → `:excel` (honor `:type` as a fallback for `:format`; recognize a directory-of-workbooks). Keep the loud-throw on a genuinely-unknown format / blank path (Discipline #5).
3. **MC-1 stops at the contract + resolution** — MC-2 (excel) and MC-3 (sql) make the specialists FULLY conform; MC-4 routes the consumers through it. Add only what's needed to declare the contract + prove the existing specialists can be queried through it.

## TDD cycle (tests FIRST, one at a time)
1. resolution: `source-tools-for {:type :excel :path <db_30_1_excel directory>}` returns the excel tool-map (not a throw); same for `{:format :excel}` with no extension. RED on current code.
2. resolution: an unknown `:type`/`:format` still throws (no silent skip) — keep Discipline #5.
3. contract conformance: each existing specialist (csv/sql/excel) exposes the 4 contract tools with the declared return shapes (keyed maps, not positional vectors). (Excel's keyed-rows full conformance is MC-2 — here, assert the contract is DECLARED + the resolvable surface.)

## Do NOT
- Do NOT implement the Excel keyed-row conversion (that is MC-2) or SQL all-tables/relations internals (MC-3) — MC-1 declares the contract + fixes resolution.
- Do NOT touch the consumers (`mechanical-sample-rows`, `apply-extraction-transform!`) — that is MC-4.
- Do NOT fork a parallel registry — extend `source_tools.clj` (P8).
- Do NOT commit or push — the orchestrator inspects + commits.

## Live-QA the orchestrator will re-run
`source-tools-for` resolves the real O*NET directory + a `:type`-keyed descriptor; the unknown-format throw still fires; contract conformance tests green; `clj -M:poly test brick:orc-service` (modulo the known pre-existing s20 cache failure) + `brick:ontology` no new failures; 0 orphan JVMs.

## Dependency rule
MC-1 produces the REAL container-contract API. MC-2/MC-3/MC-4 handoffs are crafted AFTER MC-1 lands + is inspected, from MC-1's real signatures — NOT pre-written.

## Core Disciplines (binding — verbatim, no exceptions)
1. NEVER assume; never explain an LLM-node result as "variance/transient/flaky" — root-cause first.
2. Verify QUALITY not just completion — "how could this pass while still being wrong?"
3. Deeply debug to root cause with explicit instrumentation.
4. Synthetic / "it ran" is the FLOOR; live REAL Grain + REAL source files mandatory; no false green (one-container-of-many, positional-not-keyed, = FAIL).
5. Never bypass a bug with a silent fallback; fix the root cause (keep the loud unknown-format throw).
6. TDD: tracer bullets, tests FIRST; behavior through public interfaces (the specialist via the uniform contract).
7. Grain/ORC: commands→schema-validated events; assert via projections; no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, not rewrite — extend the V06 registry; do NOT fork.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH contracts AND reasoning quality.
11. Real key = shell env var ONLY; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — format-specifics live in the per-medium specialist; pipeline stays generic.
13. Every `:llm` node writes `:reasoning` FIRST (node-scoped in concurrent contexts).

## Report back (data for the orchestrator)
The prototype's decided contract shape; the resolution-fix diff; each test path + red/green; the poly results (note the pre-existing s20); 0 orphan JVMs; nothing committed; anything you couldn't verify.
