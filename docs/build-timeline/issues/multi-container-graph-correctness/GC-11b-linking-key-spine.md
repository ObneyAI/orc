# GC-11b — The deterministic linking-key code-node spine

**Type:** AFK · **Prototype:** no · **Blocked by:** GC-11a · **Blocks:** GC-11c
**Parent scope:** [`../../prd/cross-source-identity-spine.md`](../../prd/cross-source-identity-spine.md)

## What to build

A new DETERMINISTIC post-extraction step (NO LLM — mirrors the MC-6 cross-container + GC-10 hierarchy deterministic-relating pattern, landed at the same STEP-4.x seam after all sources reconcile) that builds the cross-source JOIN on the linking-key VALUES, robust to however the LLM modeled the carriers:

1. **Aggregate the discovered linking-keys** across sources (from the survey/synthesis — NO baked key names).
2. **Recover each concept's linking-key values** from its `:attributes` (reuse GC-1 `recover-via-value` / `normalize-value` — case/type-tolerant; NOT URI parsing).
3. **Mint ONE canonical CODE NODE per distinct (linking-key, normalized-value)** — a generic identifier/code concept with a stable, idempotent URI derived from the linking-key NAME + value (domain-agnostic; the name comes from the survey). Same value across sources → the SAME node.
4. **Attach** every concept carrying that value to the code-node via a domain-agnostic predicate (e.g. `identified-by`/`classified-as`), emitted as relationship-drafts landed via the normal `create-relationship` command path (events-first; assert via projection).
5. **Bounded + honest** (like GC-2): cap per-code attach fan-out if a value is carried by a huge number of concepts; surface any truncation — never a silent drop.

The cross-source chain then traverses the spine — `programConcept →(CIP value)→ cip-node ←(CIP value)← crosswalkConcept →(SOC value)→ soc-node ←(SOC value)← occupationConcept` — REGARDLESS of the carriers' types/shapes (which vary run-to-run).

## Acceptance criteria

- [ ] **RED→GREEN (detection, synthetic):** synthetic concepts from DIFFERENT sources carrying the SAME linking-key value (in `:attributes`) → ONE code-node minted + BOTH attached to it. Two concepts with different values → different nodes, not joined. Domain-agnostic (synthetic linking-key names + values, NO CIP/SOC).
- [ ] **Idempotent + cross-source:** the same (linking-key, value) from N sources → the SAME single code-node URI (the cross-source join).
- [ ] **Bounded:** a many-concepts-per-value fixture → bounded attach edges + an honest truncation report (no O(n²) explosion).
- [ ] **Honest absence (Discipline 4/5):** a concept with no recoverable linking-key value attaches to nothing (no fabricated node/edge).
- [ ] **Real read-back (Discipline 7):** on a real bounded build, the code-nodes + attach edges LAND (read from the projection); two real cross-source concepts sharing a linking-key value attach to one code-node.
- [ ] Deterministic (NO LLM in the spine), domain-agnostic (scan the impl), no hardcoded phrase matching. Reuse the GC-2/GC-10 bounded-relating pattern + GC-1 value recovery (Discipline 8). Full poly gate green; no regression.

## Handoff focus

Read-first: `extract_subbehavior.clj` (`recover-via-value`/`normalize-value`, the MC-6 `cross-container-relationship-drafts` + GC-2 bound, the GC-10 `hierarchy-relationship-drafts`), `central_evolver.clj` (the STEP-4.5 `land-family-detail-hierarchy!` landing seam to mirror), `graph.clj` (how relationships are represented for traversal), the survey/synthesis linking-keys. Land the spine as another deterministic STEP after reconcile (alongside GC-10's hierarchy). Live-QA: a real bounded build → read the code-nodes + attach edges back, confirm one node per cross-source value.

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
