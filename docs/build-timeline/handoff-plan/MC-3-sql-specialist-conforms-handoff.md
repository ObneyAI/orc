# MC-3 · /handoff — SQL specialist conforms to the container contract

Fresh-context brief. Issue: `docs/build-timeline/issues/multi-container-ingestion/MC-3-sql-specialist-conforms.md` (disciplines binding). **Blocked by MC-1 — DONE + committed (`80a6786d`).** Runs in parallel with MC-2 (different file).

## The goal
Make the SQL V06 specialist conform to the MC-1 container contract:
- `list-containers` → ALL user tables (the largest-table pick stays a single-
  container FALLBACK only — not the ceiling on what gets extracted).
- `relations` *(container)* → `[{:from :to :via}]` — from declared **foreign-keys**
  AND, for FK-less databases, a **shared-key heuristic** (IPEDS declares NO FKs —
  `foreign-keys` returns `[]` — so its tables link by shared CODE COLUMNS like
  `UNITID`/`CIPCODE` appearing in multiple tables; without the heuristic the
  within-source relating MC-6 needs would have nothing).

## The real MC-1 API you build on (verified)
- `source_tools.clj` `container-contract` (descriptor) → `{:format :list-containers :sample-rows :stream-all :relations}`. For sql, `:list-containers` already wraps `list-tables` → `[{:name …}]`; `:relations` is bound to `foreign-keys` today (raw shape, and `[]` on IPEDS).
- `contract->tool-symbol` (source_tools.clj ~220): sql maps list-containers→list-tables, sample-rows→sample-rows, stream-all→stream-all, relations→foreign-keys.

## Read first
- `components/orc-service/.../core/source_tools_sql.clj` — `list-tables`, `foreign-keys`, `table-schema` (column names per table — the input to the shared-key heuristic), `sample-rows`, `query`. The JDBC row cap + `:offset` paging.
- `components/orc-service/.../core/source_tools.clj` — the `container-contract` sql branch + `contract->tool-symbol`.
- The MC-1 contract docstring (the `[{:from :to :via}]` relations shape you must match).

## The change
1. `relations` returns `[{:from <table/col> :to <table/col> :via <key>}]`: convert declared `foreign-keys` to this shape, AND add a shared-key heuristic — for a column name (e.g. `UNITID`) that appears in ≥2 tables' `table-schema`, emit a relation linking those tables `:via` that column. Keep it DOMAIN-AGNOSTIC (it reads column names that co-occur — it does NOT hardcode UNITID/CIPCODE/SOC; #12).
2. Confirm `list-containers` returns ALL tables (already via `list-tables`); keep the largest-table fallback for single-container callers.
3. `sample-rows`/`stream-all` already return keyed (keyword-keyed) maps — confirm they satisfy the contract for an arbitrary named table.

## TDD cycle (tests FIRST; REAL IPEDS + synthetic)
1. `relations` over a synthetic SQLite with a DECLARED FK → the `{:from :to :via}` edge. RED if relations isn't shaped.
2. `relations` over IPEDS (`~/Downloads/output.db`, skip-if-absent) → the shared-key heuristic finds tables co-sharing a column (e.g. the institution id) and emits relations — NON-empty where `foreign-keys` returns `[]`.
3. `list-containers` returns every IPEDS user table (~59), excluding `sqlite_%`.
4. Heuristic is domain-agnostic: a synthetic DB with two tables sharing an arbitrary column name yields a relation `:via` that column — no baked field names.

## Do NOT
- Do NOT touch the Excel specialist (MC-2), the consumers (MC-4), or `source_tools.clj` resolution (MC-1, done).
- Do NOT hardcode CIP/SOC/UNITID — the heuristic reads co-occurring column names generically (#12).
- Do NOT fork — extend the sql specialist (P8). Do NOT commit/push.

## Live-QA the orchestrator will re-run
`container-contract` over real IPEDS: `list-containers` all tables; `relations` non-empty via the shared-key heuristic; `relations` over a declared-FK synthetic DB shaped correctly; SQL-tool tests green; `brick:orc-service` no NEW failures (s20 pre-existing); 0 orphan JVMs.

## Dependency rule
MC-2 + MC-3 land the specialist conformance MC-4 consumes. MC-4's handoff is crafted AFTER both land + are inspected.

## Core Disciplines (binding — verbatim, no exceptions)
1. NEVER assume; never explain an LLM result as "variance/transient/flaky" — root-cause first.
2. Verify QUALITY not just completion — "how could this pass while still being wrong?"
3. Deeply debug to root cause with explicit instrumentation.
4. Synthetic / "it ran" is the FLOOR; live REAL source files mandatory; no false green (empty relations where the heuristic should find some = FAIL).
5. Never bypass a bug with a silent fallback; fix the root cause.
6. TDD: tests FIRST; behavior through public interfaces (the specialist via the uniform contract).
7. Grain/ORC: commands→events→projections; no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, not rewrite — reuse `foreign-keys`/`table-schema`/`list-tables`; do NOT fork.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH contracts AND reasoning quality.
11. Real key = shell env var ONLY; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — format-specifics live in the per-medium specialist; the shared-key heuristic bakes in NO field names.
13. Every `:llm` node writes `:reasoning` FIRST (node-scoped in concurrent contexts).

## Report back
The relations + heuristic diff; each test path + red/green; the IPEDS live verification (tables count, non-empty heuristic relations); poly results (flag pre-existing s20); 0 orphan JVMs; nothing committed; anything unverified.
