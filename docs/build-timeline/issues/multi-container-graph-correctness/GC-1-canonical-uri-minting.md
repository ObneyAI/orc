# GC-1 — Canonical URI minting (the keystone)

**Type:** HITL → AFK · **Prototype:** YES (lock the model-spec→URI mapping shape on a real 2-source slice first) · **Blocked by:** none
**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md) — stories 1, 2, 3, 11, 13, 14

## What to build

Make the SAME real-world entity get the SAME URI no matter which container or source extracted it. Today each per-container AUTHOR `:llm` node freely chooses a URI scheme, so the same entity type is minted under divergent conventions (`degree_program:22:52.03:03` in one container, `program/01.0901` in another) and the graph fragments into disconnected parallel subgraphs that reconcile cannot merge.

Derive each draft's `:uri` DETERMINISTICALLY from the model-spec's entity-type + its `uri-keying-fields` value(s), in ONE canonical format, applied as a deterministic step over the AUTHOR's drafts (the AUTHOR prompt remains a soft hint only — do NOT rely on it for identity). The canonical-entity-type comes from the model-spec (EB3); the scheme is domain-agnostic (NO baked CIP/SOC/IPEDS). Once URIs are canonical, the crosswalk's `program/<cip>` ≡ IPEDS's `<cip>` program, occupations/institutions unify across containers, EB5 reconcile (which already merges by canonical URI — it just never received canonical URIs) merges the duplicates, and the program→field→occupation→institution→earnings chain connects.

**HITL design lock (prototype, then confirm):** deterministic POST-AUTHOR canonicalization (re-key every draft's URI from entity-type + keying-fields) over merely constraining the AUTHOR prompt — the post-step is reliable and convention-free. Prototype the exact mapping (entity-type + which keying-field value(s) → normalized key → canonical URI string) on a real 2-source slice (the crosswalk CSV + the matching IPEDS program container) and confirm the shape before the full TDD build.

## Acceptance criteria

- [ ] **Draft seam (domain-agnostic, RED→GREEN):** a synthetic 2-container source where both containers describe the same entity (same model-spec entity-type + same keying-field value) produces the IDENTICAL canonical `:uri` for that entity — proven with NO baked real-world field names. Reverting the canonicalization step makes this test RED.
- [ ] **Integration / read-back seam (Discipline 7):** after Extract → EB5 reconcile on a small REAL slice (crosswalk CSV + matching IPEDS program container), the two same-CIP drafts MERGE to one concept (read back from the projection, not a return value), and the crosswalk's `prepares_for` edge now connects to the IPEDS program (a program→occupation hop reads back) — where pre-fix it landed in a different subgraph.
- [ ] Canonical URI is derived from the model-spec entity-type + `uri-keying-fields` ONLY — no industry/domain literal in the implementation (scan the impl, not the driver — Discipline 12).
- [ ] AUTHOR `:llm` node still writes `:reasoning` first (Discipline 13); the canonicalization is a deterministic post-step, not a prompt change that removes reasoning.
- [ ] Re-orchestration, not rewrite: reuses the EB3 model-spec, the MC-5 orchestrator accumulation seam, and EB5 reconcile unchanged in contract (Discipline 8). No fork.
- [ ] Full poly gate green (`clj -M:poly test :all-bricks`); reused-capability suites (build!/EB5/V20/MC-5) unregressed.

## Prototype focus

On a real 2-source slice, decide and demonstrate: (a) the canonical URI string format; (b) how multi-field `uri-keying-fields` compose into the normalized key (order, separator, normalization — e.g. casing/zero-padding); (c) where the deterministic step hooks into the MC-5 per-container accumulation so EVERY container's drafts are canonicalized before reconcile. Trim the prototype to the decision-rich mapping; it is not the shipped impl.

## Handoff focus

Read-first: `extract_subbehavior.clj` (the MC-5 orchestrator + draft accumulation), `rlm_discovery.clj` (`apply-extraction-transform!` draft shape), the EB3 model-spec schema (entity-type + `uri-keying-fields`), EB5 reconcile (canonical-URI merge). The change is a deterministic re-key over AUTHOR drafts — keep logic pure/testable. Do NOT touch reconcile's merge logic. Live-QA the orchestrator will run: the real 2-source read-back above. Dependency rule: if downstream slices need this slice's real produced URI format, craft their handoffs from the real signature AFTER this lands and is inspected.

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
