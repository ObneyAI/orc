# Handoff — GC-6: Shared discovered entity-type + key vocabulary (the keystone)

**Issue:** [`../issues/multi-container-graph-correctness/GC-6-shared-discovered-vocabulary.md`](../issues/multi-container-graph-correctness/GC-6-shared-discovered-vocabulary.md)
**Type:** HITL → AFK · **Prototype FIRST** (lock the synthesis output schema + model-constraint prompt) · **Blocked by:** GC-1 (✅ landed)
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

---

## The problem, grounded in the REAL code

`run-evolver-pipeline!` (`central_evolver.clj`) runs PER SOURCE with no shared identity vocabulary:
- **STEP 2** (`~773`): `surveys (mapv (fn [src] (survey-fn …)) sources)` → `profiles (mapv :profile surveys)` — one profile per source.
- **STEP 3** (`~785`): `derive-cqs-fn … :profile profiles` — already consumes the FULL profiles vector (the aggregation precedent GC-6 mirrors).
- **STEP 4** (`~796–822`): `(mapv (fn [src profile] (model-extract-fn ctx {:source src :goal goal :profile profile …})) sources profiles)` — each source's Model gets ONLY its own profile.

Each source's Model `:llm` node (`model_subbehavior.clj`) names its `:type`s freely from its own profile (`:type` is `:any`, no controlled vocabulary). So source A mints `field_of_study`, source B mints `field` for the same entity → GC-1 canonicalizes each from its own type name → `fieldofstudy/47` vs `field/47` → two nodes, never merged (the live path keys identity by exact `:uri`; nothing rewrites same-entity-different-URI nodes). Proven in the real artifact: 37 field pairs, identical labels, different URIs, zero bridging edges.

## DECIDED (locked) — prevent at source via a shared DISCOVERED vocabulary

Make identity correct BEFORE the URI is minted. Two parts, re-orchestrating the existing pipeline (NOT a fork):

1. **New synthesis subbehavior + STEP 3.5.** A new `:llm` subbehavior (model it on `derive-cqs` — its own subbehavior that already aggregates all profiles) that `:reads [:goal :profile]` (the full `profiles` vector) and `:writes [:vocabulary]`. Insert a `synthesize-vocabulary-fn` call in `run-evolver-pipeline!` right after STEP 3 (or folded with it), consuming `profiles`. It DISCOVERS one canonical vocabulary from the cross-source profiles. Honest failure terminal `:failed-at-synthesize-vocabulary` mirroring the existing `:failed-at-derive-cqs` shape.
2. **Thread `:vocabulary` into the per-source Model.** STEP 4's `model-extract-fn` call gains `:vocabulary vocab`; `delegate-model-extract!` adds `"vocabulary"` to the pipeline `:inputs`; the Model subbehavior `:reads` it and its prompt CONSTRAINS type-naming: when this source's entity matches a vocabulary entry (by alias/description), use that entry's canonical `:type` + `:uri-keying-fields`; mint a NEW type ONLY when genuinely novel (do not suppress real discovery).

The same real entity then resolves to the same `(type, keys)` across sources → GC-1 mints ONE URI → EB5 reconcile merges → connected.

## PROTOTYPE DONE — locked shapes (start the TDD build from these)

The prototype pass ran a real-LLM smoke that VALIDATED the approach: two real IPEDS profiles naming the same entity differently (`field_of_study` vs `instructional_program`) unified into ONE canonical `academic_program` (both names + both key-columns as `:aliases`, one canonical key), distinct `institution` kept separate (no over/under-merge). Use these locked shapes:

- **Synthesis output schema (C1)** — modeled on `model-spec-contract-schema` / `candidate-axioms-schema` (`model_subbehavior.clj:132-165`): a `[:map {:closed false}]` wrapper with a concrete `[:vector [:map {:closed false} …]]` (the C1 parse fixes), leaf values `:any`:
  ```clojure
  (def vocabulary-key :vocabulary)
  (def vocabulary-schema
    [:map {:closed false}
     [:canonical-entity-types {:optional true}
      [:vector [:map {:closed false}
                [:type {:optional true} :any]
                [:uri-keying-fields {:optional true} [:vector :any]]
                [:aliases {:optional true} [:vector :any]]
                [:description {:optional true} :any]]]]])
  ```
- **Insertion + threading** — new `synthesize-vocab` subbehavior (clone `validate_cq_subbehavior.clj`'s single-`:llm`-node shape; reuse `normalize-profiles` + `profile-read-schema` `:161-185`; name `"ontology-synthesize-vocab/synthesize@v1"`; `:reads [:goal :profile]` → `:writes [:reasoning :vocabulary]`). New `delegate-synthesize-vocab!` cloned from `delegate-derive-cqs!` (`central_evolver.clj:422-449`). STEP 3.5 in `run-evolver-pipeline!` after the STEP 3 derive guard (`:783-792`), consuming the SAME `profiles`, honest terminal `:failed-at-synthesize-vocabulary`. Thread `vocab (:vocabulary synth)` into STEP 4's per-source `model-extract-fn` (`:799-802`) AND the focal-close re-invokes inside `cq-objective-loop!`. `delegate-model-extract!` (`:327-357`) + `model-extract-pipeline-def` (`:120-151`) + `model-subbehavior-def` (`:399-409`) gain `:vocabulary [:maybe vocabulary-schema]` on bb-schema + `:reads`; `model-prompt` gains the constraint block. Add `synthesize-vocab-fn` to the seam defaults (`:752-761`).

## DECIDED (HITL, locked) — canonical key from REAL source columns + mint-not-degrade guard

The prototype surfaced (and the user resolved) the key-naming fork: the synthesis MUST choose each canonical entity-type's `:uri-keying-fields` from the ACTUAL column / identifying-key NAMES the profiles report — **NOT invented canonical names**. This guarantees GC-1's `recover-via-value` (which normalizes via `normalize-key-name`) can always recover the value from the draft's `:attributes`, so the URI MINTS instead of silently degrading back into fragmentation. Bake this into the synthesis prompt explicitly: "`:uri-keying-fields` MUST be drawn from the identifying-key / column names the profiles actually report for that entity (pick the shared/linking one when sources differ); do NOT invent a new key name." AND the real read-back test (cycle 4) MUST assert the canonical URI actually minted — i.e. the unified entity is NOT in GC-1's `:degraded` set / its `:uri` is the canonical `<type>/<keys>` form — never a silent degrade.

The Model-constraint block (locked wording from the prototype) maps a source's entity onto a vocabulary entry by its `:description` + `:aliases` (not exact-label) using the canonical `:type` + `:uri-keying-fields`, while REQUIRING genuinely-novel entities still be minted (the discovery-preservation guard — Discipline 10). `:reasoning` FIRST (Discipline 13).

## Read-first list (real signatures)

1. `central_evolver.clj` — `run-evolver-pipeline!` STEP 2/3/4 (`~772–826`), `delegate-model-extract!` (`~327–357`), `register-pipeline-sheets!`, and how `derive-cqs-fn` / its subbehavior is registered + delegated (the precedent to copy).
2. The `derive-cqs` subbehavior (its def + schema + prompt) — GC-6's synthesis subbehavior mirrors its all-profiles-aggregation structure.
3. `survey_subbehavior.clj` `profile-contract-schema` (`~83–102`) — `:entity-candidates`, `:identifying-keys` (the raw material the synthesis reads).
4. `model_subbehavior.clj` — the Model `:llm` node def, `model-prompt`, and the `:model-spec` schema (`~134–138` entity-types) the constraint must produce.
5. GC-1's `mint-canonical-uri` / `canonicalize-drafts` (`extract_subbehavior.clj ~712–815`) — so the canonical `:type` + `:uri-keying-fields` from the vocabulary feed it.

## TDD cycle list (tests FIRST, red→green, one at a time)

1. **RED→GREEN — synthesis unifies aliases:** ≥2 synthetic profiles describing the SAME entity under DIFFERENT names → the synthesis subbehavior emits ONE canonical entity-type carrying BOTH names as `:aliases` + one canonical `:uri-keying-fields`. Assert via the subbehavior's `:writes [:vocabulary]` (read back). Synthetic, no real fields.
2. **RED→GREEN — model maps onto the vocabulary:** a source whose raw entity matches a vocabulary alias → the model-spec entity-type uses the CANONICAL `:type` + key (not the source's free name); a genuinely novel entity still mints a new type (discovery preserved).
3. **RED→GREEN — pipeline wiring:** `run-evolver-pipeline!` calls synthesis after the surveys and threads `:vocabulary` into every per-source `model-extract-fn` (assert via a stubbed `model-extract-fn` capturing its args, or the real delegation inputs); a synthesis failure yields `:failed-at-synthesize-vocabulary` (honest terminal).
4. **Integration / read-back (REAL, Discipline 7):** two real sources naming the same entity differently build through `survey → synthesis → model → extract → reconcile`; assert by reading the PROJECTION that the same real entity resolves to ONE concept across both sources — pre-GC-6 it was two. **MINT-NOT-DEGRADE guard (the locked decision):** assert the unified concept's `:uri` is the canonical `<type>/<keys>` form AND the entity is NOT in GC-1's `:degraded` set — proving the canonical key's value was recoverable, never a silent degrade back into fragmentation. Reverting the model-constraint re-fragments (RED).

Each test must go RED with the change reverted — prove it.

## Do NOT touch

- GC-1 canonicalizer / GC-2 bound / GC-3 measurement.
- The old `entity_resolver` / `graph_evolver` canonical-rewrite path (that's the REJECTED resolve-after-the-fact approach — do not wire it in).
- Reconcile's merge logic; the survey/extract contracts.
- Cross-GRAIN rollup (CIP family vs detail; `STATE:CIP:LEVEL` compounds) — explicitly OUT of scope (a separate follow-up). Do not half-solve it.

## Live-QA the orchestrator (me) will run after you return

Independent `/inspect-orc`: re-run cycles 1–4; revert the model-constraint MYSELF and confirm cycle 2 + the real read-back re-fragment (RED); run the real 2-source build and read the projection to confirm the unified single concept; verify the synthesis vocabulary is DISCOVERED (no domain leakage in the impl — scan it); confirm `:reasoning`-first on both new/changed `:llm` nodes; full poly gate (`:all-bricks`) incl. survey/derive-cqs/model/extract/EB5 unregressed; 0 orphan this-repo JVMs; nothing committed until it holds.

## Dependency rule

GC-5 (acceptance) consumes GC-6's connected output. I'll craft GC-5's handoff from GC-6's REAL produced vocabulary + the real connected build AFTER GC-6 lands and is inspected.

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
