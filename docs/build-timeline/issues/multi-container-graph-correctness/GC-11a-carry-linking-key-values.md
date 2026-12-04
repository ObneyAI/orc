# GC-11a — Carry the discovered linking-key VALUES into concept attributes

**Type:** AFK · **Prototype:** no · **Blocked by:** none (GC-1…GC-10 landed) · **Blocks:** GC-11b
**Parent scope:** [`../../prd/cross-source-identity-spine.md`](../../prd/cross-source-identity-spine.md)

## What to build

The cross-source linking-key spine (GC-11b) can only attach a concept to a code-node if that concept CARRIES the linking-key VALUE in its `:attributes`. The survey already discovers `:linking-keys` ("code/key field names that likely link to other sources"); the synthesis aggregates them. Make the per-source extraction CAPTURE those discovered linking-key values into every concept's `:attributes` — even when the linking key is NOT that entity's own `:uri-keying-fields`. So an IPEDS program concept carries its CIP value, an O*NET occupation carries its SOC value, etc. — whatever the SURVEY discovered as a linking key for that source.

End-to-end: thread the synthesized/aggregated linking-key field names into the AUTHOR/Model so the authored `:extraction-transform` carries those columns' values into each draft's `:attributes`; a draft whose row genuinely lacks a linking-key value carries none for it (honest — no fabrication).

## Acceptance criteria

- [ ] **RED→GREEN (real, Discipline 7):** on a real source whose survey discovered a linking key, the landed concepts carry that linking-key's VALUE in `:attributes` (read back from the projection) — where pre-change they did not. Reverting the change → the value is absent (RED).
- [ ] Domain-agnostic: the linking-key field NAMES come from the survey/synthesis at runtime; the implementation bakes NO domain column (scan the impl, not the driver — Discipline 12).
- [ ] Honest absence: a concept whose row lacks a linking-key value carries none for it (no fabricated value — Discipline 4/5).
- [ ] Behavior-preserving for the entity's own keying fields (GC-1 canonicalization still works); the AUTHOR `:llm` node still writes `:reasoning` first (Discipline 13).
- [ ] Re-orchestrate, not rewrite: reuse the survey `:linking-keys` + the synthesis aggregation + the existing AUTHOR/Model + V20 apply seam (Discipline 8). No fork.
- [ ] Full poly gate green; reused survey/synthesis/model/extract suites unregressed.

## Handoff focus

Read-first: `survey_subbehavior.clj` (`:linking-keys` in the profile, ~99/191), `synthesize_vocab_subbehavior.clj` (the aggregated vocabulary + the linking-key instruction), `model_subbehavior.clj` + `discovery_tree.clj` (the AUTHOR/transform prompt that authors `:extraction-transform` + carries `:attributes`), `extract_subbehavior.clj` (how drafts' `:attributes` are populated; GC-1 `recover-via-value`). The change threads the discovered linking-key field names to the AUTHOR so the transform carries their values into `:attributes`. Live-QA the orchestrator runs: a real bounded build → read concepts back → assert the linking-key value present.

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
