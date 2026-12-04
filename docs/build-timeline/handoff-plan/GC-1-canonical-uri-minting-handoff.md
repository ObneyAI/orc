# Handoff — GC-1: Canonical URI minting (the keystone)

**Issue:** [`../issues/multi-container-graph-correctness/GC-1-canonical-uri-minting.md`](../issues/multi-container-graph-correctness/GC-1-canonical-uri-minting.md)
**Type:** HITL → AFK · **Prototype FIRST** (lock the model-spec→URI mapping shape before TDD) · **Blocked by:** none
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

---

## The problem, in one paragraph (grounded in the real code)

Each per-container AUTHOR writes its OWN `:extraction-transform` Clojure source — a `(fn [row] -> {:concept-drafts [...] :relationship-drafts [...]})`. The AUTHOR prompt (rlm_discovery.clj) only *suggests* keying the `:uri` off the entity's `uri-keying-fields`, and even shows free-form examples like `{:uri (str "cip:" (get r "CIP_Code"))}`. So nothing enforces a shared convention: container A mints `degree_program:22:52.03:03`, container B mints `program/01.0901` for the SAME CIP program. EB5 reconcile merges by canonical URI, so these never merge → the graph fragments into two disconnected subgraphs and the program→occupation chain (which exists, via the crosswalk's 500 `prepares_for` edges) is stranded. **Fix: stop trusting the AUTHOR's free `:uri` for IDENTITY — derive each draft's URI deterministically from (model-spec entity-type + its `uri-keying-fields` values) in ONE canonical format, as a post-step over the collected drafts.**

## Read-first list (real signatures — read these before designing)

1. **Draft shape** — `rlm_discovery.clj` ~line 128: `:concept-drafts [{:uri <str> :label <str> :description <str> :scope <kw> :attributes {...}}]`; `:relationship-drafts [{:source-uri <str> :target-uri <str> :predicate <str> ...}]`. **CRITICAL GAP:** a concept-draft carries NO explicit `:entity-type`. The post-step needs to know each draft's entity-type to pick the right `uri-keying-fields`.
2. **Model-spec schema** — `model_subbehavior.clj` ~line 137: `:entity-types [{:type <str> :uri-keying-fields [<field> ...] :grain-strategy <kw>}]`. This is the source of truth for the canonical type + which fields key it. Also `discovery_tree.clj` ~line 371 (the entity-types spec the model fills) and ~690/760 (the URI-keying instruction).
3. **MC-6's proven attribute-recovery pattern** — `extract_subbehavior.clj` lines 607–657. MC-6 recovers a key's VALUE from a draft's `:attributes` (the AUTHOR is prompted to "carry the row's measures as :attributes"), case/type-tolerantly, and **deliberately does NOT parse the URI** (lines 622–624: parsing a composite URI "ties recovery to a minting convention … brittle"). **Reuse this pattern + its helpers** — don't reinvent: `normalize-key-name` (~648) and `normalize-value` (~659).
4. **Where drafts are collected** — `apply-extraction-transform!` (`rlm_discovery.clj` ~991): runs the transform over the streamed rows and returns the FULL collected `:concept-drafts`/`:relationship-drafts` (persisted at ~1176). `compile-discovery-source!` (~1246) validates each draft has `:uri`+`:label`. The canonicalization post-step hooks AFTER collection, BEFORE persistence/reconcile.
5. **EB5 reconcile** — confirm it merges by canonical `:uri` (it does — it just never received canonical URIs). DO NOT change its merge logic; GC-1 only feeds it canonical URIs.
6. **The MC-7 artifact** — `docs/build-timeline/live-verify/EB12-graph-b-central-evolver-artifact.edn` — real fragmented data to test the post-step against (programs as both `degree_program:` and `program/`).

## DECIDED (HITL, locked) — entity-type tagging

The one HITL fork is **resolved**: extend the draft contract so each concept-draft carries an explicit **`:entity-type`** emitted by the AUTHOR's `:extraction-transform` (the transform already knows it — it's the thing deciding "this row → a program entity"). The post-step then does a trivial reliable lookup: `(uri-keying-fields-for spec entity-type)`. Do NOT infer the type from which attribute keys are present (rejected — ambiguous when key-sets overlap). This means a small, explicit addition to:
- the AUTHOR prompt (rlm_discovery.clj) — instruct the transform to emit `:entity-type <the model-spec :type this draft is>` on every concept-draft;
- the draft validation (`compile-discovery-source!` ~1246 currently requires `:uri`+`:label`) — tolerate/confirm `:entity-type`;
- any draft schema.

A draft with NO `:entity-type` (older transforms) must degrade honestly — keep its existing URI rather than silently mis-key it (Discipline 4/5); surface it so it's visible, not a fabricated canonical URI.

## Prototype the remaining mechanics (inline during TDD is fine — these are not HITL)

On the REAL 2-source slice — crosswalk CSV (`/Users/darylroberts/Downloads/cip_soc_crosswalk.csv`) + matching IPEDS program container (`/Users/darylroberts/Downloads/output.db`) — settle:

- **(b) Keying-field VALUE recovery.** Reuse MC-6's `:attributes` recovery + `normalize-key-name`/`normalize-value` (the AUTHOR already carries row fields into `:attributes`). Do NOT parse the old URI (MC-6's documented rule).
- **(c) Canonical URI string format.** e.g. `<normalized-entity-type>/<normalized-key-1>[/<normalized-key-2>…]` — fix separator, field order, and per-value normalization (casing, zero-padding) so the SAME entity is byte-identical across containers.
- **(d) Sequencing with edges (correctness-critical).** Canonicalizing a concept's `:uri` MUST also rewrite every `:source-uri`/`:target-uri` that pointed at the old URI (build an old→canonical map from the concept drafts, apply to relationship-drafts) — else edges dangle. The post-step runs BEFORE MC-6 cross-container relating so MC-6 operates on canonical URIs.

## The exact change (after the prototype locks the shape)

A deterministic canonicalization step over the collected drafts: for each concept-draft, look up its entity-type's `uri-keying-fields` in the model-spec, recover those values from `:attributes` (MC-6 helpers), mint the canonical URI, and build an old→canonical rewrite map; apply that map to concept-draft `:uri` and to relationship-draft `:source-uri`/`:target-uri`. Keep it a PURE fn (model-spec + drafts → rewritten drafts) so it's unit-testable without Grain or an LLM. Hook it into the MC-5 per-container accumulation so EVERY container's drafts are canonicalized before reconcile. The AUTHOR prompt's URI examples become explicitly soft hints (identity now comes from the post-step) — keep `:reasoning`-first intact (Discipline 13).

## TDD cycle list (tests FIRST, red→green→refactor, one at a time)

1. **RED→GREEN — pure canonicalizer, same entity → same URI:** given a model-spec with entity-type `X` keyed by field `k`, two drafts (from "different containers") with the SAME `k` value in `:attributes` but DIFFERENT free-form `:uri` → canonicalizer rewrites BOTH to the IDENTICAL canonical URI. Synthetic, NO real-world field names (Discipline 12).
2. **RED→GREEN — edge endpoints rewritten:** a relationship-draft whose `:source-uri`/`:target-uri` are the old free-form URIs → after canonicalization the endpoints equal the concepts' canonical URIs (no dangling).
3. **RED→GREEN — multi-field key:** entity keyed by two fields → canonical URI composes both deterministically (order/separator stable); two drafts agreeing on both collapse to one URI.
4. **RED→GREEN — distinct entities stay distinct:** different key values → different canonical URIs (no over-merge).
5. **RED→GREEN — honest degrade:** a concept-draft with NO `:entity-type` (or whose `:entity-type` isn't in the model-spec) is NOT silently mis-keyed — it keeps its original URI and is surfaced (Discipline 4/5), never given a fabricated canonical URI.
6. **Integration (real, read-back — Discipline 7):** run Extract → EB5 reconcile on the crosswalk + matching IPEDS program container; assert by reading the PROJECTION that the two same-CIP drafts merged to ONE concept and the crosswalk `prepares_for` edge now connects to the IPEDS program (a program→occupation hop reads back). This exercises the full path including the AUTHOR now emitting `:entity-type`. Reverting the canonicalization step makes this RED (re-fragments).

Each test must go RED with the change reverted — prove it, don't assume it.

## Do NOT touch

- EB5 reconcile's merge logic (it already merges by canonical URI).
- MC-6's edge-emission logic (that's GC-2). You MAY reuse its helpers.
- The container contract / source tools (MC-1…MC-4 are committed and green).
- Any baked domain literal — the canonical scheme is derived from the model-spec ONLY (no CIP/SOC/IPEDS in the impl; scan the impl, not the driver).

## Live-QA the orchestrator (me) will run after you return

Independent `/inspect-orc`: re-run all 5 tests; revert the canonicalization step MYSELF and confirm test 1 and test 5 go RED; run the real 2-source build and read the projection to confirm the merge + the program→occupation hop; confirm NO new domain leakage (scan impl); full poly gate (`clj -M:poly test :all-bricks`) incl. reused EB5/V20/MC-5 suites unregressed; 0 orphan this-repo JVMs after the live run; nothing committed until it holds.

## Dependency rule

GC-2 and GC-5 depend on this slice's REAL produced canonical-URI format. Do NOT pre-write their handoffs — I'll craft them from the real signature AFTER GC-1 lands and is inspected.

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
