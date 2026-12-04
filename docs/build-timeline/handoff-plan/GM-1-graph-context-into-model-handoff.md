# Handoff — GM-1: graph-context preview into the Model + grain/reify prompt

> ## ⚠ ROUND 2 (2026-07-01) — this is a TUNING pass on EXISTING code, not a fresh build
>
> Round 1 built the code and it is IN the working tree (uncommitted): `graph_context_snapshot.clj` (pure, read-only, sound — KEEP), threading in `central_evolver.clj` + `model_subbehavior.clj` (KEEP), `gm1_graph_context_test.clj` (10 tests green — KEEP), and a `grain-reify-block` prompt in `model_subbehavior.clj`. Do NOT rewrite it — TUNE it.
>
> **What round-1 got RIGHT (verified live by the orchestrator, keep this behavior):** the modeling decision is CORRECT — for pseo-after-ipeds the Model authored an Observation ("Career Outcome") keyed on the grain, with edges to the EXISTING Institution + Field-of-Study entities (not a per-row explosion). That is the win; preserve it.
>
> **The BUG to fix (verified live): the grain/reify prompt OVER-REIFIES the CLEAN sources.** The 3-source (ipeds/crosswalk/onet) 2/2 in-memory build went from the baseline **447 concepts / 338 relationships / 0 dangling** to **701 / 992 / 0** — a ~3× relationship jump = spurious reification (extra Observation nodes + dimension edges) on sources that should be UNCHANGED. The grain/reify block applies to ALL sources and is too eager.
>
> **The tune:** make the prompt reify ONLY genuinely MULTI-subject-qualified measures. Be explicit + strong that (a) a single-subject entity with many numeric columns (e.g. an occupation with dozens of ratings) stays FLAT data-property attributes — NO Observation, NO new edges; (b) normal entity sources (institutions, programs, code crosswalks) are modeled EXACTLY as before — the grain/reify rule changes NOTHING for them; (c) the graph-context should make it ATTACH to existing entities (reducing dup mints), never ADD spurious nodes/edges. When in doubt, do NOT reify.
>
> **ACCEPTANCE — BOTH gates, LIVE, verify YOURSELF on CLEAN JVMs:**
> - **GATE B (regression — currently FAILING at 701/992):** 3-source `{:only [:ipeds :crosswalk :onet] :max-containers 2 :max-windows 2 :store :in-memory}` → back to ~447 concepts / ~338 rels / 0 dangling (baseline). Run it ≥2× to rule out LLM variance vs a real fix.
> - **GATE A (pseo — the win to preserve):** `{:only [:ipeds :pseo] …}` → the Model authors the Observation shape (grain-keyed, dimensions edged to existing entities) AND earnings-bearing > 0 (measures land as native-number attributes), sane concept count (no explosion), 0 dangling.
>
> **CRITICAL PROCESS (the round-1 agent FAILED here):** do NOT use a Monitor / polling-wait loop — the prior agent stalled in one for ~240k tokens and NEVER reported, and left ORPHANED builds running. Instead: run each build as a bounded `(future …)` + `(deref fut <ms> :timeout)` + `(.halt (Runtime/getRuntime) …)`, redirect to a log file, and READ the file directly. Full builds are ~10-20 min at 2/2 (embed+ColBERT+CQ-gate tail); budget bounds accordingly, or read graph-stats from the landed graph if you stub the tail — but if you stub, VERIFY the stub doesn't error (a broken stub silently kills the build). After EVERY build: `ps aux | grep -i 'Desktop/Code/orc' | grep -vE 'orc-main|orc-rinject|colbert|grep'` → kill any by PID; confirm 0 before you finish. Report the ACTUAL numbers for BOTH gates (before/after the tune) — no monitor, no stall, just bounded runs you read yourself.

**Issue:** [`../issues/graph-grounded-modeling/GM-1-graph-context-into-model.md`](../issues/graph-grounded-modeling/GM-1-graph-context-into-model.md) · **PRD:** [`../prd/graph-grounded-modeling-and-reformation.md`](../prd/graph-grounded-modeling-and-reformation.md) · **Design:** [`../grill-sessions/wide-stats-observation-modeling.md`](../grill-sessions/wide-stats-observation-modeling.md)
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only — never printed/committed.

## Why (the resolved insight)

The prior GC-16 guardrail failed because a deterministic checker can't tell pseo (a real per-row measure-explosion) from O\*NET (a legitimately multi-numeric entity), and it mutated the plan → regressed clean sources. The fix: **the Model `:llm` decides, front-loaded with (a) a preview of the graph built so far and (b) the grain/reify principle**, so it reasons LOGICALLY ("does a `program` entity already exist that these earnings attach to? are the measures qualified by >1 subject dimension?") instead of a blind checker rewriting afterward. Deterministic code only PROVIDES context and MEASURES — never mutates.

## The exact change (3 pieces, all DOMAIN-AGNOSTIC — name NO pseo/O\*NET column)

1. **Graph-context snapshot (deterministic, read-only).** A pure fn that, given the current ontology-id, computes a compact schema-focused snapshot from projections: existing entity TYPES + their uri-keying-fields + predicates (+ a small representative concept sample). REUSE the S20 orientation-card's TBox-digest + content-sample logic (`orientation_card.clj`) — do not reinvent. Prefer a STRUCTURED map (C1 schema) so it crosses `:delegate` cleanly (mirror GC-6's `vocabulary` write), NOT a bare string.

2. **Thread it into the Model** as a pre-Model step + a `:reads` input, mirroring GC-6: a `delegate-graph-context` step writes `:graph-context`; the Model delegate's `:reads` gains `:graph-context` (optional `[:maybe …]` so the empty-graph first-source path still runs). See `central_evolver.clj` `delegate-model-extract!` / the fixed pipeline (`register-pipeline-sheets!`).

3. **Grain/reify prompt block** in the Model prompt (DT3 `model-node-prompt` in `discovery_tree.clj`, surfaced via `model_subbehavior.clj` `model-prompt`). Teach it: numeric/aggregate columns are MEASURES of a grain; **reify as an Observation node per grain-tuple IFF qualified by >1 subject dimension** (entity-dimensions link to EXISTING entities from `:graph-context`; measures are attributes); if qualified by a SINGLE subject → flat data-property attributes; attach to existing entities from `:graph-context`, do not mint duplicates. Keep the existing grain-strategy guidance.

Layer-A only — runs on the CURRENT build path (no mention log; that's GM-2).

## /prototype FIRST — REQUIRED, this is the gate (do NOT skip to TDD)

The prior attempt was killed by model variance passing one lucky run. Before any TDD:
- Build a script that runs `eb12-graph-b-central-evolver/run!` with the graph-context + prompt in place, on a **pseo-AFTER-ipeds** order (so `program` exists in `:graph-context`), and DUMPS the pseo model-spec + the per-kind draft counts (wrap the Model/extract seam, `.halt` after). Keep caps at 2/2 in-memory.
- CONFIRM ACROSS ≥2–3 RUNS (not one) that the Model reliably: emits earnings as Observations whose dimensions resolve to the existing program/institution (not per-row entities, not duplicated), and leaves O\*NET as flat attributes. Tune the `:graph-context` content + the prompt until it's reliable. Capture the before/after model-specs.
- Only then write tests. If it is NOT reliable across runs, STOP and report — do not paper over variance (#1).

## TDD cycle list (tests FIRST, red→green, behavior through public fns)
1. **Graph-context snapshot (pure):** given projections with entity types X/Y + predicates, the snapshot lists them with keying-fields + a bounded sample; empty graph → empty/degraded snapshot (no crash). Deterministic (same projections → same snapshot).
2. **Threading (integration, stubbed Model):** the pre-Model step writes `:graph-context`; the Model delegate reads it (assert it arrives as parsed data, not a string — C1).
3. **Prompt assembly:** the grain/reify block is present in the Model instruction when `:graph-context` is present; absent-graph path still assembles a valid prompt.

(The LIVE pseo-Observation + clean-source-parity proof is the orchestrator's `/inspect-orc`.)

## Do NOT touch
- The mention log / re-derived view (GM-2) — not in this slice.
- Reconcile/spine internals, the CQ-gate, embed/index, the eb12 driver's analysis.
- No deterministic MUTATION of the model-spec (that was GC-16's failure — this slice is context + prompt only).
- No baked pseo/O\*NET column names anywhere.

## Live-QA the orchestrator (me) will run after you return (`/inspect-orc`)
Reproduce the pseo-after-ipeds model-spec dump MYSELF and confirm Observations w/ resolved dimensions + earnings-bearing > 0 across runs; run the **clean-source regression gate** (3-source IPEDS/crosswalk/O\*NET 2/2 in-memory MUST stay at the GC-13 baseline 447 concepts / 338 rels / 0 dangling — the exact thing GC-16 broke); revert the prompt/context to confirm the pseo behavior regresses (RED); ontology brick gate green; 0 orphan this-repo JVMs. Keep all live runs at 2/2 (avoid the GC-17 embed crash).

## Core Disciplines (binding — verbatim, no reinterpretation, no exceptions)
1. NEVER make assumptions; NEVER explain an LLM-node result as "variance/transient/flaky" — root-cause every unexpected behavior before proceeding.
2. Verify QUALITY not just completion — ask "how could this pass while still being wrong?" and test that.
3. Deeply debug to root cause with explicit instrumentation when a symptom resists hypothesis cycles.
4. Synthetic / "it ran" is the FLOOR. Live REAL Grain + REAL LLM + REAL source files is mandatory; no false green.
5. Never bypass a bug with a silent fallback; fix the root cause.
6. TDD: vertical tracer bullets, tests FIRST (red→green→refactor); behavior through PUBLIC interfaces.
7. Grain/ORC: commands→schema-validated events; assert events LANDED by reading projections; no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, NOT rewrite — reuse the orientation-card + GC-6 threading; do NOT fork the pipeline.
9. Adversarial qualitative verdict — hunt for earnings lost/duplicated/mis-grained + clean-source inflation; surface honest negatives.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH the snapshot contract AND the Model's reasoning quality.
11. Real key = shell env var ONLY, never committed; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — name NO pseo/O\*NET column; graph/profile/model-spec-driven at runtime; NO hardcoded column lists or phrase matching.
13. Every `:llm` node writes `:reasoning` FIRST (node-scoped in concurrent contexts).
