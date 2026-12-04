# Multi-Container Source Ingestion — hardening sprint (EB12 prerequisite)

The thing that blocks a clean BRYC-5 graph-B build is NOT a pile of one-off bugs —
it is ONE missing capability surfacing per medium: **the extract path is
single-container.** A SQL database is a *collection of related tables*; an Excel
directory is a *collection of related workbooks/sheets* — the SAME pattern,
different entry point. The builder extracts from exactly ONE container per source
and never traverses/relates the rest. This sprint makes ingestion
**multi-container**, unifying SQL (multi-table) and Excel (multi-sheet/directory)
under one abstraction.

## Confirmed root cause (live-traced, not assumed)

- IPEDS (60 tables) → extraction streamed **one** table (`C2022_A`, the largest);
  no table iteration, no FK traversal. The code is explicit ("a single discovery
  session explores ONE source's format").
- O*NET (`db_30_1_excel`, ~50 workbooks) → `apply-extraction-transform!: no source
  tools for descriptor {:type :excel …}` because `source-tools-for` resolves format
  by **file extension** and a directory has none; AND `mechanical-sample-rows`
  returns `[]` for Excel (it only builds keyed-row maps for csv/sql; Excel rows are
  positional cell vectors).
- Cross-container relating today happens ONLY at the cross-**source** reconcile
  level (shared CIP/SOC canonical URIs) — never WITHIN a multi-table/multi-sheet
  source.

## The ORC standard this MUST be grounded in (no rewrite — re-orchestrate, P7)

The medium-specific behavior is the **V06 per-format source-tool specialist**
(`orc_service/core/source_tools{,_csv,_sql,_excel,_text}.clj`, dispatched by
`source-tools-for`). The Extract subbehavior + `mechanical-sample-rows` (DT4
grounding) + `apply-extraction-transform!` (V20 apply) are **format-agnostic
consumers** of those tools. So:

1. **The fix belongs in the per-medium specialist + a UNIFORM tool contract — not
   in format-specific branches in the consumers.** Principle 11 (domain/-format
   reusable): format-specifics live in the specialist; the pipeline stays generic.
2. **Subbehavior standard (P2/P4):** every subbehavior keeps its registry shape —
   `<family>/<behavior>@vN` name, `register-…!` → deterministic sheet-id,
   `…-sheet-id-for`, `…-subbehavior-def`; STRUCTURED Malli C1 schemas on every
   `:delegate`-crossing key (P10); `:reasoning` first on `:llm` nodes (P9);
   `with-resilience` on the failure-prone `:llm` legs (now that `:llm-condition`
   actually works); ONE sheet serves every source.
3. **Re-orchestrate (P7):** reuse `mechanical-sample-rows`, `apply-extraction-
   transform!`, the EB5 reconcile, the EB6 axioms — route them through the uniform
   contract; do NOT fork a parallel Excel pipeline.
4. **Fitness-gate-as-objective (P5) + adversarial verification (P12):** the
   acceptance is the CQ-gated full BRYC-5 build reaching `:complete` with every
   source contributing — verified by reading the graph back, no false-green.

## The uniform "container" tool contract (the heart of the sprint)

Every per-format specialist implements the SAME contract; the pipeline calls only
this, so SQL and Excel become one code path:

| tool | sql | excel | csv | text |
|---|---|---|---|---|
| `list-containers` → `[{:name …}]` | tables | sheets across workbook(s)/dir | the one file | n/a |
| `sample-rows` *(container, n)* → **`[keyed-map]`** | rows | rows keyed via header-detect (V05 `sheet-columns`) | rows | n/a |
| `stream-all` *(container, opts)* → **keyed-map windows** | paged | per-sheet paged | windowed | n/a |
| `relations` *(container)* → `[{:from :to :via}]` | foreign-keys | shared-column heuristic | — | — |

## Slices (tracer bullets — each `/handoff` → `/tdd` (tests first) → `/inspect-orc`)

| # | Slice | Grounded in |
|---|---|---|
| **MC-0** | Land the 5 already-proven fixes with **regression tests** (the gap that let these ship): `:llm-condition` `:with-metadata?`; selector validate-vs-tables; APPLY `:max-windows`; row dual-key; survey `:max-iterations`. | the fixes verified this session |
| **MC-1** | Define + document the **uniform container contract**; make `source-tools-for` resolve by explicit `:format` (as the survey's `:granted-source` already does) AND recognize a directory-of-workbooks. Contract tests per format. | V06 registry standard |
| **MC-2** | **Excel specialist conforms:** `sample-rows`/`stream-all` return **keyed** rows (reuse V05 `sheet-columns` header-detect); `list-containers` enumerates a workbook's sheets AND a directory's workbooks. Real-fixture tests (O*NET dir, PSEO). | `source_tools_excel` (V05) |
| **MC-3** | **SQL specialist conforms:** `list-containers` = all tables (largest-table becomes a fallback only); `relations` from `foreign-keys`. Real-fixture tests (IPEDS). | `source_tools_sql` |
| **MC-4** | Make `mechanical-sample-rows` + `apply-extraction-transform!` **container-agnostic** — ground/stream ANY container via the contract. Re-orchestrate; keep DT4-grounding + V20 apply. | `discovery_tree`, `rlm_discovery` |
| **MC-5** | **Extract subbehavior → multi-container.** Re-orchestrate `ontology-extract/extract@v1` to `list-containers` → per-container SAMPLE→AUTHOR→APPLY (model-spec entity-types map to containers) → accumulate drafts. Keep `with-resilience` + the `:reads`/`:writes` C1 contract. Behavior tests via the contract (IPEDS multi-table, O*NET multi-sheet). | `extract_subbehavior` |
| **MC-6** | **Within-source relating:** feed `relations` (FKs / shared keys) into relationship-drafts → EB5 reconcile, so entities across containers in one source join (the multi-table traversal). Read-back tests. | EB5 reconcile |
| **MC-7** | **Acceptance (EB12 tie-back):** full BRYC-5 build reaches `:complete`; all 5 sources contribute; IPEDS multi-table + O*NET multi-sheet extracted; cross-source links form; CQ-gate verdict captured; HITL sign-off. | EB12 |

## Sequencing & dependencies

MC-0 first (commit the proven fixes + tests — they unblock everything and prevent
regressions during the refactor). MC-1 defines the contract; MC-2/MC-3 make the
specialists conform (parallelizable); MC-4 routes the consumers through it; MC-5
makes Extract multi-container (depends on MC-1–MC-4); MC-6 adds within-source
relating; MC-7 is the acceptance. The CSV-conversion path (convert O*NET workbooks
→ CSV) remains available as a non-architectural unblock if a graph B is needed
before MC-2/MC-5 land — it routes Excel through the already-working CSV contract.

## Core Disciplines (binding on every implementer — verbatim, no reinterpretation)

1. NEVER assume; NEVER explain an LLM-node result as "variance/transient/flaky" — root-cause every unexpected behavior first. (This sprint exists because we DIDN'T, then did.)
2. Verify QUALITY not just completion — "how could this pass while still being wrong?" (e.g. 15k drafts with empty URIs is a FAIL, not a pass).
3. Deeply debug to root cause with explicit instrumentation.
4. Synthetic/"it ran" is the FLOOR. Live REAL Grain + REAL LLM + REAL source files is mandatory; no false green (0 concepts / dangling / empty-URI drafts / one-container-of-many = FAIL).
5. Never bypass a bug with a silent fallback; fix the root cause. (The `(boolean nil)→false` and `"null"`-as-table-name were exactly this.)
6. TDD: vertical tracer bullets, tests FIRST, behavior through public interfaces (a subbehavior via its `:reads`/`:writes`; a specialist via the uniform tool contract).
7. Grain/ORC: commands→schema-validated events; assert events LANDED by reading projections; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, not rewrite — reuse the V06 tools, DT4 grounding, V20 apply, EB5/EB6, with-resilience; do NOT fork a parallel Excel pipeline.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives (under-coverage, missed containers) rather than masking them.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH the contracts AND the LLM-reasoning quality.
11. Real key = shell env var ONLY; never truncate model output; JVM hygiene — bounded runs (future + deref timeout + System/exit), kill orphans, confirm 0 this-repo orphan JVMs after.
12. Domain/format-agnostic — format-specifics live in the per-medium specialist; the pipeline + Extract sheet stay generic. No baked CIP/SOC/IPEDS knowledge.
13. Every `:llm` node writes `:reasoning` FIRST (node-scoped in concurrent contexts).
