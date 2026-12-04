# GC-6 — Shared discovered entity-type + identifying-key vocabulary (the keystone)

**Type:** HITL → AFK · **Prototype:** YES (the synthesis output shape + the model-constraint prompt) · **Blocked by:** GC-1 (✅ landed — the URI-format floor)
**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md) — see "Root-cause refinement"

## Why this is the keystone (not GC-1)

GC-1 makes the same `(type, keys)` mint one byte-identical URI — necessary, but it canonicalizes FROM the per-source model-spec `:type`. The central evolver runs `survey → model → extract` ONCE PER SOURCE, and each source's Model `:llm` node names its `:type`s freely from its own profile with NO shared vocabulary. So two sources naming the same real entity `field_of_study` vs `field` (or `degree_program` vs `program`, `higher_education_institution` vs `inst`/`institution`) mint `fieldofstudy/47` vs `field/47` — two nodes, never merged (the live path keys identity by exact `:uri`; nothing rewrites/merges different-URI same-entity nodes). The real BRYC artifact proves this: 37 field pairs with IDENTICAL labels but different URIs, two subgraphs with zero bridging edges. **The fix is to make identity correct at source, before the URI is minted.**

## What to build

A cross-source vocabulary-synthesis step that makes every source speak ONE discovered identity vocabulary:

1. **Synthesis step (new, between survey and model).** Mirroring the existing all-profiles `derive-CQs` aggregation, a new step takes ALL source profiles (their `:entity-candidates` + `:identifying-keys`) and DISCOVERS one shared canonical vocabulary: `{:canonical-entity-types [{:type <canonical-name> :uri-keying-fields [<canonical-key> …] :aliases [<other names seen across sources> …] :description <self-contained>}]}`. Discovered by an `:llm` from the profiles — domain-agnostic, NO baked CIP/SOC/IPEDS. Descriptions self-contained (no file paths / slice names / SHAs).
2. **Per-source model constraint.** Each source's Model step receives the shared vocabulary and MAPS its source's entities onto the canonical `:type` + `:uri-keying-fields` when they match an entry (use the canonical name + key); mint a NEW type only when the source has a genuinely novel entity not in the vocabulary. So the same real entity resolves to the same `(type, keys)` across sources → GC-1 mints one URI → reconcile merges → ONE connected graph.

Re-orchestration, not rewrite: reuse the survey profiles, the `derive-CQs` aggregation precedent, the Model subbehavior, and GC-1's canonical minting. Do NOT fork the evolver or the old entity-resolver path.

## Scope boundary (explicit — do NOT silently exceed)

GC-6 aligns **type names + same-grain identifying keys**. Cross-GRAIN rollup (a source carrying only 2-digit CIP families vs another with 6-digit detail; `STATE:CIP:LEVEL` compound keys) is a deeper hierarchy concern and is an EXPLICIT follow-up — NOT folded into GC-6. A source at a coarser grain maps to the coarser node honestly; do not fabricate finer keys.

## Acceptance criteria

- [ ] **Synthesis (RED→GREEN):** given ≥2 synthetic source profiles that describe the SAME entity under DIFFERENT names (e.g. profile A "alpha_thing", profile B "alpha"), the synthesis step emits ONE canonical entity-type carrying BOTH names as `:aliases` + a single canonical `:uri-keying-fields`. Domain-agnostic — synthetic names, no real fields.
- [ ] **Model constraint (RED→GREEN):** a source whose raw entity matches a vocabulary alias produces a model-spec entity-type using the CANONICAL `:type` + key (not the source's own free name). A genuinely novel entity still mints a new type (the vocabulary doesn't suppress real discovery).
- [ ] **Integration / read-back (Discipline 7, real):** two real sources that name the same entity differently (a small real slice — e.g. the IPEDS `CIPCodes` table + a second source describing fields/programs) build through `survey → synthesis → model → extract → reconcile`; assert by reading the PROJECTION that the same real entity resolves to ONE concept (one canonical URI) across both sources, where pre-GC-6 it was two.
- [ ] **No fragmentation on the real slice:** the GC-3 graph-health diagnostic shows no same-label-different-canonical-type split for the aligned types; GC-1 `:degraded-count` stays low (entities canonicalized, not degraded).
- [ ] Domain/format-agnostic — the vocabulary is DISCOVERED from profiles; scan the implementation (not the driver) for industry/domain leakage.
- [ ] Every `:llm` node (synthesis + model) writes `:reasoning` FIRST (Discipline 13); descriptions self-contained.
- [ ] Full poly gate green (`clj -M:poly test :all-bricks`); reused suites (survey/derive-CQs/model/extract/EB5) unregressed.

## Prototype focus (HITL — confirm before the full TDD build)

On a real 2-source slice, settle: (a) the synthesis output schema (`:canonical-entity-types` shape, how aliases + canonical key are represented — a STRUCTURED Malli C1 schema crossing `:delegate`); (b) where the synthesis step inserts in `run-central-evolver!` (after the per-source survey/profiles, before the per-source model loop — it consumes the full profiles vector, like `derive-CQs`); (c) the Model-prompt change that constrains type-naming to the vocabulary WITHOUT killing genuine novel discovery. Trim to the decision-rich shape; bring it back for confirmation.

## Blocked by

- GC-1 (✅ landed — the URI-format floor GC-6 relies on).

## Handoff focus

Read-first: `central_evolver.clj` (`run-central-evolver!` / `run-evolver-pipeline!` STEP 2 per-source survey, STEP 3 `derive-CQs` all-profiles aggregation precedent, STEP 4 per-source model loop), `survey_subbehavior.clj` (`profile-contract-schema` — `:entity-candidates` / `:identifying-keys`), `model_subbehavior.clj` (the Model `:llm` node + prompt + `:model-spec` schema), `discovery_tree.clj` (where entity-types are authored), GC-1's `mint-canonical-uri` (so the canonical key feeds it). Craft the per-source-model-constraint detail AFTER the synthesis output shape is locked by the prototype.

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
