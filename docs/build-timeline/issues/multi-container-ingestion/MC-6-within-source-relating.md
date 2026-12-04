# MC-6 — Within-source relating via the relations contract

**Type:** AFK · **Prototype:** NO · **Parent:** `README.md`

## What to build
Use each source's `relations` (MC-1 contract: sql foreign-keys / excel-csv shared
keys) to emit relationship-drafts that JOIN entities ACROSS containers within ONE
source — the actual multi-table traversal — and feed them into the EB5 reconcile
so the within-source edges land. This is the complement to cross-SOURCE reconcile
(shared canonical URIs): it connects, e.g., an IPEDS institution (HD2022) to its
completions/programs (C2022_A) by their declared FK, not just by minting shared
codes across the 5 sources.

## Acceptance criteria
- [ ] For a multi-table source (IPEDS), within-source relationship-drafts are emitted from `relations` (FK edges) and LAND as graph edges (read back from the projection, P7).
- [ ] A multi-hop path WITHIN the source reads back (e.g. institution → program/completion), proving the traversal — not just isolated per-container concepts.
- [ ] The within-source edges compose with the existing cross-source reconcile (no duplication; idempotent).
- [ ] Honest negative surfaced if a source declares no usable relations (e.g. a flat CSV) — not a fabricated edge.

## Prototype (NO)
Wiring the existing `relations` output into relationship-drafts + EB5 reconcile.

## Blocked by
MC-5.

## Handoff focus
The Extract subbehavior's relationship-draft emission + EB5 reconcile (`delegate-reconcile!`, the reconcile subbehavior). Re-orchestrate (P8) — reuse EB5; only add the relations-derived edges. Do NOT hardcode CIP/SOC/UNITID join keys — the relations come from the source's own declared FKs/shared keys (P12).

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
