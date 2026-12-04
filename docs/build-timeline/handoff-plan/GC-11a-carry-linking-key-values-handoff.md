# Handoff — GC-11a: carry the discovered linking-key VALUES into concept attributes

**Issue:** [`../issues/multi-container-graph-correctness/GC-11a-carry-linking-key-values.md`](../issues/multi-container-graph-correctness/GC-11a-carry-linking-key-values.md)
**Type:** AFK · **Prototype:** YES (smoke that the AUTHOR reliably carries linking-key values on a real source) · **Blocked by:** none · **Blocks:** GC-11b
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

## The gap (grounded in the real code)

The GC-11 spine recovers each concept's cross-source linking-key VALUE from its `:attributes`. For that to work the value must BE there. Today:
- The SURVEY discovers `:linking-keys` ("CODES or KEYS that likely identify the SAME entity in OTHER sources") — `discovery_tree.clj:265-267`, landed on the profile (`survey_subbehavior.clj` `:linking-keys`).
- BUT the EXTRACT AUTHOR (the `:llm` that authors the `:extraction-transform` deciding each draft's `:attributes`) reads `[:model-spec :source]` — NOT the profile — so the discovered linking-keys don't reach it. GC-1's AUTHOR prompt mandates carrying the entity's KEYING-FIELD values + measures into `:attributes`, but a LINKING key is often NOT that entity's keying field (e.g. IPEDS keys a program by local-num; its linking key is the CIP code) → the linking value isn't carried → the spine has nothing to recover.

## What to build

Thread the discovered linking-keys to the Extract AUTHOR and have its transform carry their VALUES into every draft's `:attributes`:
1. **Carry the linking-keys forward** so the Extract AUTHOR sees them. Cleanest: the Model copies the profile's `:linking-keys` (optionally normalized via the synthesized vocabulary's `:aliases`) onto the `model-spec` (a new optional `:linking-keys` field on the model-spec C1 schema), so the Extract reads it alongside `:model-spec`. (Confirm in the prototype whether model-spec-borne vs profile-threaded is cleaner — the model-spec already crosses to Extract.)
2. **Instruct the Extract AUTHOR** (the transform-node prompt) to carry the model-spec's linking-key columns' VALUES into EVERY draft's `:attributes` (in addition to keying + measures), so a draft built from a row that has the linking-key column carries its value. A row genuinely lacking the column carries none (honest — Discipline 4/5).
3. Result: a concept lands with its linking-key value(s) in `:attributes`, recoverable by GC-1 `recover-via-value` (which GC-11b reuses).

## Prototype FIRST (real smoke — confirm the AUTHOR reliably carries the values)

On a REAL source whose survey discovers a linking key (the IPEDS `output.db` + the crosswalk CSV at the GC-9 reduced caps, OR a bounded single source), run `survey → model → extract` and READ the landed concepts: do they carry the discovered linking-key VALUE in `:attributes`? Judge honestly (Discipline 9) — the spine's whole robustness rests on this. If the AUTHOR is unreliable, that's the finding to surface (strengthen the prompt / make it a deterministic post-step that copies the linking-key column value into `:attributes`). Bring the shape back before the full TDD build.

## Acceptance criteria

- [ ] **REAL read-back (Discipline 7):** on a real bounded build, landed concepts carry the SURVEY-discovered linking-key VALUE in `:attributes` (read from the projection); reverting the change → absent (RED).
- [ ] Domain-agnostic: the linking-key field NAMES are the survey's runtime discovery; NO baked column in the impl (scan the impl, Discipline 12).
- [ ] Honest absence: a row lacking the linking-key column → no fabricated value (Discipline 4/5).
- [ ] Behavior-preserving: GC-1 canonicalization of the entity's own keying fields still works; `:reasoning`-first preserved (Discipline 13); the model-spec C1 schema addition is `[:maybe …]`/optional (no break to the no-linking-key path).
- [ ] Re-orchestrate, not rewrite: reuse the survey `:linking-keys`, the synthesis aggregation, the Model + Extract AUTHOR + V20 apply seam (Discipline 8). No fork.
- [ ] Full poly gate green; survey/synthesis/model/extract suites unregressed.

## Read-first list (real signatures)

1. `discovery_tree.clj` — the SURVEY prompt's LINKING KEYS instruction (~265), the transform-node/AUTHOR prompt (~340-396 + the `:attributes` carry at ~679-685 — the insertion point for "carry the linking-key values").
2. `survey_subbehavior.clj` `:linking-keys` (the profile field).
3. `model_subbehavior.clj` — the model-spec C1 schema (`~132-149`, where an optional `:linking-keys` field goes) + the Model prompt; `synthesize_vocab_subbehavior.clj` `:aliases` (alternate column names).
4. `extract_subbehavior.clj` — how the Extract AUTHOR reads `:model-spec`, how the transform populates `:attributes`, GC-1 `recover-via-value` (what GC-11b will use to read the value back).

## Live-QA the orchestrator (me) will run after you return

Independent `/inspect-orc`: a real bounded build → read the projection → confirm the linking-key value is in `:attributes` for real concepts; revert the change → confirm absent (RED); confirm NO domain column baked in the impl; confirm the no-linking-key path unaffected (behavior-preserving); full poly gate; 0 this-repo orphan JVMs.

## Dependency rule

GC-11b (the spine) recovers these values. Do NOT pre-write GC-11b's handoff — I craft it from GC-11a's REAL produced `:attributes` shape after this lands + is inspected.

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
