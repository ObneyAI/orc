# GC-11c — CQ-gate traverses the spine; connectivity-proof demoted; acceptance

**Type:** HITL · **Prototype:** no · **Blocked by:** GC-11a, GC-11b · **Blocks:** (the GC-5 connected-graph acceptance)
**Parent scope:** [`../../prd/cross-source-identity-spine.md`](../../prd/cross-source-identity-spine.md)

## What to build

Make the GENERAL semantic acceptance pass on the spine-connected graph, and remove the BRYC-shaped check from the correctness path:

1. **CQ-gate retrieval traverses the spine.** The CQ-gate (`evaluate-cqs!`) gathers evidence via `hybrid-search` graph traversal. Ensure that traversal follows the spine's `identified-by`/`classified-as` attach edges (reuse `graph.clj`'s relationship traversal — the same path that already handles `skos:broader/narrower`), so a competency question that spans sources (e.g. "what occupations does a program lead to") can retrieve the program → code-node → mapping → code-node → occupation path.
2. **Demote `connectivity-proof`.** Refactor the eb12 `connectivity-proof` to be spine-aware but make it ONLY a debug/observability aid surfaced in the capture — NEVER the acceptance gate. The acceptance is the CQ-gate verdict.
3. **Acceptance (HITL):** on the real reduced-cap build (`:ipeds :crosswalk :onet`, GC-9 caps, SQLite store), the CQ-gate PASSES — i.e. the discovered competency questions about the cross-source link are ANSWERED over the spine-connected graph (status no longer `:failed-cq` for that reason). Captured for sign-off.

## Acceptance criteria

- [ ] **Traversal (RED→GREEN):** the CQ-gate retrieval reaches a cross-source target through the spine on a fixture (program reaches occupation via the code-nodes) — where pre-change it could not. Reverting the spine-traversal → unreachable (RED).
- [ ] **Connectivity-proof is NOT the gate:** the acceptance reads the CQ-gate verdict; `connectivity-proof` is debug-only (assert the gate decision does not depend on it). No domain shape in the acceptance.
- [ ] **REAL acceptance (Discipline 4/7/9):** the real reduced-cap build's CQ-gate ANSWERS the cross-source competency question (read the gate verdict + the retrieved evidence; the program→occupation question is answered) — NOT a false-green; if it still fails, root-cause WHERE (which CQ, which missing spine attach) and report honestly, do NOT fake a pass.
- [ ] Domain-agnostic (the gate + traversal name no domain); recursive-only RLM; JVM hygiene (bounded run, 0 this-repo orphans); no brick regression.

## Handoff focus

Read-first: `validate_cq_subbehavior.clj` / `evaluate-cqs!` (the gate's retrieve-then-judge), `graph.clj` (the `hybrid-search` traversal — confirm it follows the spine predicates), the GC-11b spine attach predicates, the eb12 `connectivity-proof` + the GC-9 capped runner the orchestrator uses. This slice is run + adversarial-verify + capture — apply `/inspect-orc` in full: re-run, read the CQ-gate verdict + the retrieved evidence from the REAL build, confirm the cross-source question is answered through the spine, rule out a false-green. On sign-off the GC-5 connected-graph acceptance is met (the chain question is answerable).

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
