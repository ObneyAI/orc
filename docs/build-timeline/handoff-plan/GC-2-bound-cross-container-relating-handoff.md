# Handoff — GC-2: Bound within-source / cross-container relating

**Issue:** [`../issues/multi-container-graph-correctness/GC-2-bound-cross-container-relating.md`](../issues/multi-container-graph-correctness/GC-2-bound-cross-container-relating.md)
**Related filed issue:** [`../issues/mc6-cross-container-edges-unbounded.md`](../issues/mc6-cross-container-edges-unbounded.md)
**Type:** AFK · **Prototype:** measure-on-real (no HITL design lock) · **Blocked by:** GC-1 (✅ landed, commit `5c597359`)
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

---

## The problem, grounded in the REAL post-GC-1 code

`cross-container-relationship-drafts` (extract_subbehavior.clj ~835) joins entities across containers by a shared `:via` value. The explosion is the nested loop at ~882–895:

```clojure
(doseq [v shared
        a-d (get a-idx v)      ;; EVERY draft in A's bucket for value v
        b-d (get b-idx v)      ;; × EVERY draft in B's bucket for value v
        :let [su (:uri a-d) tu (:uri b-d) ...]]
  ... (swap! edges conj {...}))
```

For a `:via` value with many drafts per side this is `countA(v) × countB(v)` — and `index-by-via-value` (~817) buckets **drafts (rows)**, not distinct entities. The MC-7 build #1 OOM'd here (the IPEDS completions table carries dozens of rows per institution id). The existing `seen` set (~886–893) dedups the FINAL edge set, but only AFTER the full A×B iteration has run and after distinct (su,tu) pairs are already in the `edges` atom — it bounds neither the work nor the count of genuinely-distinct pairs.

**What GC-1 already changed (compose with it, don't redo it):** GC-1 runs per-container in `orchestrate-extract-containers` (~983) BEFORE this fn, so every draft's `:uri` is now CANONICAL. That means two ROWS for the same real entity now carry the SAME `:uri`. So the explosion now cleanly splits:
- **(a) many rows / one entity** — e.g. 40 completions rows for institution X that all describe the same program P → after GC-1 they share `:uri = programofstudy/<cip>`. This is pure row-multiplication and should collapse to ONE entity before pairing.
- **(b) many DISTINCT entities / one `:via` value** — e.g. institution X genuinely related to 50 distinct programs. A real 1:many fan-out; the distinct-pair count is legitimately large and is a scale + signal concern.

## The fix (recommended — confirm the cap on real data, no HITL needed)

1. **Dedupe each `:via` bucket to DISTINCT canonical `:uri` BEFORE pairing.** In `index-by-via-value` (or just before the nested loop), collapse each bucket to one draft per distinct `:uri`. This makes the loop iterate distinct-entities × distinct-entities, not rows × rows — case (a) disappears (it's the dominant OOM driver). This is the primary fix and it composes directly with GC-1's canonical URIs.
2. **Cap the genuine distinct-entity fan-out per `:via` value, honestly.** After dedup, if `distinctA(v) × distinctB(v)` (or the per-value edge count) exceeds a cap, do NOT silently drop: surface the truncation in the report (extend `:unmaterialized-relations` or add a `:truncated-relations` entry with the via value + the dropped count + reason), per Discipline 4/5. Pick the cap by MEASURING on the real BRYC completions table (the prototype below) — a value that admits real fan-out but blocks combinatorial blow-up. Prefer reporting an honest cap over emitting millions of weak `related-via-<key>` edges.
3. **The `seen` dedup stays**, but now it sits on top of an already-bounded distinct-entity loop.

This is re-orchestration, not rewrite: the change is local to `index-by-via-value` + the nested loop in `cross-container-relationship-drafts`. Do NOT touch GC-1's canonicalizer, EB5 reconcile, or the MC-5 orchestration shape.

## Prototype (measure on real data — informs the cap, not a HITL gate)

On the REAL IPEDS completions container (the many-rows-per-institution table in `/Users/darylroberts/Downloads/output.db`) joined against another IPEDS container, measure: rows-per-`:via`-value distribution, distinct-entities-per-value after GC-1 canonicalization, and the resulting distinct-pair count. Use it to (a) confirm entity-dedup collapses the row-multiplication and (b) choose a defensible per-value cap. Trim to the measurement; it is not the shipped impl.

## Read-first list (real signatures)

1. `extract_subbehavior.clj` ~817 `index-by-via-value`, ~835 `cross-container-relationship-drafts` (the nested loop + `seen` dedup + `:unmaterialized-relations` honesty), ~983 where GC-1 canonicalization runs BEFORE this fn, ~1003 where `cross` is called and ~1024 where its summary is reported.
2. GC-1's `canonicalize-drafts` / `mint-canonical-uri` (~731–815) — so you understand the canonical `:uri` shape (`<entity-type>/<keys>`, e.g. `programofstudy/01.0901`) the buckets now contain.
3. The MC-6 test `extract_subbehavior_test.clj` (the small 20×100 case that missed the explosion) — your scale test extends this.
4. `source_tools_sql.clj` `relations` (MC-3, FK + shared-PK heuristic) — the source of the `:via` keys, so your synthetic source mirrors a real many-per-key relation.

## TDD cycle list (tests FIRST, red→green, one at a time)

1. **RED→GREEN — entity-dedup collapses row-multiplication:** a synthetic 2-container case where side A has K ROWS all sharing ONE canonical `:uri` for a `:via` value (post-GC-1 shape) and side B has 1 entity → exactly ONE edge, not K. Reverting the dedup makes it K (RED).
2. **RED→GREEN — bounded distinct fan-out + honest report:** a synthetic many-DISTINCT-entities-per-value case exceeding the cap → edge count is bounded AND the truncation is surfaced in the report (count of dropped pairs visible), never silently dropped.
3. **GREEN (regression) — MC-6 small case preserved:** the existing 20×100 / self-pair-drop / `:unmaterialized` behaviors still hold (re-orchestrate, not rewrite).
4. **Live scale regression:** a synthetic source with many rows per `:via` value yields a BOUNDED edge count (≈ distinct-entity pairs, capped), completes without OOM at a sane heap. Reverting the bound blows the count up (RED).

Each test must go RED with the change reverted — prove it.

## Do NOT touch

- GC-1's `canonicalize-drafts` / the canonical URI format (GC-2 consumes it).
- EB5 reconcile; the MC-5 orchestrator shape; the source-tools container contract (MC-1…MC-4).
- The self-pair drop + `:unmaterialized-relations` honest-negative behavior (extend, don't remove).

## Live-QA the orchestrator (me) will run after you return

Independent `/inspect-orc`: re-run the unit + scale tests; revert the entity-dedup and the cap MYSELF and confirm cycles 1/2/4 go RED; run the real many-per-key slice and confirm the edge count is bounded with the truncation honestly reported; confirm the MC-6 small-case + GC-1 suites unregressed; full poly gate (`clj -M:poly test :all-bricks`); 0 orphan this-repo JVMs after the live run; nothing committed until it holds.

## Dependency rule

GC-2 depends on GC-1's REAL canonical `:uri` (landed). GC-5 (acceptance) depends on GC-2's real bound — I'll craft GC-5's handoff after GC-2 lands and is inspected.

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
