# MC-3 — SQL specialist conforms to the container contract

**Type:** AFK · **Prototype:** NO · **Parent:** `README.md`

## What to build
Make the SQL V06 specialist (`source_tools_sql.clj`) fully implement the uniform
container contract from MC-1:

- `list-containers` → ALL user tables (the "pick the largest table" heuristic
  becomes a FALLBACK only, used when a caller wants a single representative
  container — not the ceiling on what gets extracted).
- `relations` *(container)* → `[{:from :to :via}]` derived from the existing
  `foreign-keys` tool (declared FK edges → the within-source relationships).
- `sample-rows`/`stream-all` already return keyed maps — confirm they satisfy the
  contract for an arbitrary container (table), and keep the JDBC-level row cap +
  `:offset` paging.

## Acceptance criteria
- [ ] `list-containers` returns every user table of IPEDS `output.db` (~60), excluding `sqlite_%`.
- [ ] `relations` returns the FK edges (`{:from :to :via}`) for tables that declare them, derived from `foreign-keys`.
- [ ] Conformance tests prove the contract on REAL IPEDS (skip-if-absent) — list all tables, sample a named table, read its relations.
- [ ] Existing SQL-tool tests still green; the largest-table fallback still available for single-container callers.

## Prototype (NO)
Conforming an existing specialist to the MC-1 contract — no new design.

## Blocked by
MC-1.

## Handoff focus
`source_tools_sql.clj` — `list-tables`, `foreign-keys`, `sample-rows`, `query` already exist; assemble them into the contract. Re-orchestrate (P8).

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
