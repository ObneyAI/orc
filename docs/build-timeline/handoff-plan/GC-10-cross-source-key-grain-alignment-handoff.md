# Handoff — GC-10: degrade coercion (Fix A) + family↔detail hierarchy (Fix B2)

**Issue:** [`../issues/multi-container-graph-correctness/GC-10-cross-source-key-grain-alignment.md`](../issues/multi-container-graph-correctness/GC-10-cross-source-key-grain-alignment.md)
**Type:** AFK (code + unit test; orchestrator runs the connectivity build) · **Blocked by:** GC-9 (✅) · **Blocks:** GC-5
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

## Root cause (investigated + verified — three compounding causes)

The GC-5 chain dead-ends: `educationalprogram → belongs_to_field → fieldofstudy/01` (2-digit family) but the 500 `leads to`→occupation edges come from `field-of-study/09.0407` (6-digit detail, hyphenated). Verified:
1. **DEGRADE (C1 model-spec string-parse):** `entity-type-keying-fields` (`extract_subbehavior.clj` ~712) does `(reduce … (or (:entity-types model-spec) []))`. When the `:llm` Model node's `:entity-types` intermittently arrives as a STRING (the same C1 fragility GC-6's `normalize-vocabulary` defends — but this boundary was undefended), the reduce runs over the string's CHARACTERS → empty type-index → 100% of that source's drafts degrade to the AUTHOR's free-form URI (the hyphenated `field-of-study/…`).
2. **GRAIN split (dominant):** `belongs_to_field` targets are 911× 2-digit / 74× 4-digit / 15× 6-digit (IPEDS keys fields at family); `leads to` sources are 500× 6-digit (crosswalk keys at detail). Overlap ≈ ∅ → the chain can't connect even with the degrade fixed.
3. (The type-name `field-of-study`/`fieldofstudy` split is a CONSEQUENCE of #1 — fixing the degrade unifies the type name.)

**Decided (HITL):** Fix A (degrade) regardless; Fix B2 (SKOS family↔detail hierarchy + traversal) for the grain — keep both grains as real nodes, bridge them, don't destroy the family-level info IPEDS legitimately models.

## Fix A — defend the model-spec→GC-1 boundary (degrade)

Add a `normalize-model-spec` coercion (MIRROR GC-6's `normalize-vocabulary` in `synthesize_vocab_subbehavior.clj`): if `:entity-types` is a STRING, `edn/read-string` it back to a vector of maps (tolerate non-parse → `[]`); if any entry is malformed, drop it honestly. Apply it where GC-1 reads the model-spec — either inside `entity-type-keying-fields` (coerce `(:entity-types model-spec)` before the reduce) or at the `delegate-model-extract!` model-spec read-back (`central_evolver.clj` ~436). This is low-risk + behavior-preserving for an already-parsed vector. A 100%-degrade on a source is now impossible from this parse failure.

## Fix B2 — family↔detail hierarchy (domain-agnostic, bounded)

Once Fix A unifies the type name (both sources → `fieldofstudy/…`), add a DETERMINISTIC step (no LLM; like MC-6/GC-2's deterministic relating) that, for concepts of the SAME canonical type, detects the structural PREFIX-CONTAINMENT hierarchy on their normalized keys and emits `skos:broader`/`skos:narrower` relationships (REUSE the existing vocabulary — `graph.clj` already handles `skos:broader` 0.9 / `skos:narrower` 0.85 from a concept's `:broader`/`:narrower`; emit the edges as relationship-drafts so they land via the normal command path):
- **Domain-agnostic detection:** for two same-type concepts A, B, if A's key is a strict PREFIX of B's key at a code-system SEPARATOR boundary (e.g. `01` is a prefix of `01.0407` at the `.`), then A is `broader` of B (B `narrower` of A). NO baked CIP — purely structural prefix-at-separator over the normalized key tails. Bound it (only adjacent levels, or cap per-prefix fan-out + honest report — like GC-2) so it can't explode.
- **Connectivity traversal:** the eb12 `connectivity-proof` (and the GC-5 chain criterion) must traverse `skos:broader`/`skos:narrower` when matching the program→field→occupation chain — i.e. a program's field (family) connects to the crosswalk's field (detail) via the `narrower` edge, then detail→occupation. Update `connectivity-proof` to follow the hierarchy hop (and tolerate the predicate variant `"leads to"` ↔ `"prepares_for"` — minor).

## Acceptance (code + unit test; orchestrator runs the build)

- [ ] **Fix A RED→GREEN:** `normalize-model-spec` parses a string `:entity-types` → data so `entity-type-keying-fields` builds a non-empty index (→ drafts canonicalize, not degrade). A synthetic string-form model-spec → 0 degraded; reverting the coercion → 100% degraded (RED).
- [ ] **Fix B2 RED→GREEN (hierarchy detection):** synthetic same-type concepts with prefix-nested keys (`x/01`, `x/01.0407`) → a `skos:narrower` edge `x/01 → x/01.0407` (and the inverse). Domain-agnostic (synthetic keys, no CIP). Distinct keys with no prefix relation → NO edge.
- [ ] **Fix B2 RED→GREEN (traversal):** `connectivity-proof` returns a real chain when program→field(family) + field(family) `narrower` field(detail) + field(detail)→occupation exist (on a fixture). Pre-fix (no traversal) → `:no-complete-chain`.
- [ ] Bounded hierarchy emission (no O(n²) explosion — cap + honest report like GC-2). Domain-agnostic; deterministic (no LLM); no hardcoded phrase matching.
- [ ] Ontology brick + EB10/EB11 + reconcile/extract suites green; JVM hygiene; no false-green. Do NOT run the long build — the orchestrator runs the reduced-cap connectivity build (the GC-5 chain criterion) + inspects.

## Read-first list

1. `extract_subbehavior.clj` `entity-type-keying-fields` (~712) + GC-1 `canonicalize-drafts`/`mint-canonical-uri` (~731-815); `synthesize_vocab_subbehavior.clj` `normalize-vocabulary` (the coercion precedent).
2. `central_evolver.clj` `delegate-model-extract!` (~398-440, the model-spec read-back boundary).
3. `graph.clj` (~23, 94-105 — the existing `skos:broader`/`skos:narrower` handling to reuse); the relationship-draft / record-relationship command path.
4. `eb12_graph_b_central_evolver.clj` `connectivity-proof` (the chain detection to extend with hierarchy traversal); the artifact for the real grain numbers.
5. GC-2 `cross-container-relationship-drafts` (the bounded deterministic-relating pattern to mirror for the hierarchy emission).

## Do NOT
- Do NOT run the long/full or default-cap build (OOM). The orchestrator runs the bounded reduced-cap connectivity build + inspects. Your live surface is fast unit tests only.
- Do NOT bake CIP/SOC/domain literals — the hierarchy is structural prefix-at-separator. Do NOT change GC-1..GC-9 beyond the Fix-A coercion + the new hierarchy step + the connectivity traversal. Do NOT commit/push. Leave the orchestrator's uncommitted GC-5 changes alone.
- JVM hygiene: any test run exits; confirm 0 this-repo orphans after.

## Core Disciplines (binding — verbatim)
1. NEVER assume; never "variance/transient/flaky" — root-cause.
2. Verify QUALITY not completion — "how could this pass while still being wrong?"
3. Deeply debug to root cause with instrumentation.
4. Synthetic is the FLOOR; real Grain/LLM/files; no false green.
5. Never bypass a bug with a silent fallback.
6. TDD: tests FIRST, behavior through public interfaces.
7. Grain/ORC: commands→schema-validated events; assert via projections; no bare appends.
8. Re-orchestrate, NOT rewrite — reuse the skos:broader/narrower vocabulary + the deterministic-relating pattern.
9. Adversarial qualitative verdict — surface honest negatives.
10. Deterministic-skeleton ≠ LLM-free — verify both contracts AND reasoning.
11. Real key = env var only; never truncate model output; JVM hygiene (0 this-repo orphans).
12. Domain/format-agnostic — the hierarchy is structural, names no domain.
13. Every `:llm` node writes `:reasoning` FIRST.
