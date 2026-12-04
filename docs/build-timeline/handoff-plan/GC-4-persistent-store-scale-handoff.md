# Handoff — GC-4: Persistent (SQLite-v3) event store + scale

**Issue:** [`../issues/multi-container-graph-correctness/GC-4-persistent-store-scale.md`](../issues/multi-container-graph-correctness/GC-4-persistent-store-scale.md)
**Type:** AFK · **Prototype:** no · **Blocked by:** none (independent; a PREREQUISITE for GC-5)
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

---

## The problem, grounded in the REAL code

The EB12 graph-B driver builds its ctx in `make-ctx` (`development/src/eb12_graph_b_central_evolver.clj:143-162`). The KV *cache* already uses LMDB (line 148), but the **event store is IN-MEMORY** (line 146):

```clojure
store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
```

So the whole event log lives in heap — a comprehensive build can't fit (MC-7 build #2 only completed with a 20 GB heap + aggressive caps; the GC-6 full-build attempt hit OOM/never-finished). GC-5's acceptance (the full 5-source connected build) cannot run until the store is persistent.

## What to build

1. **Swap the event store to persistent SQLite-v3.** The project already ships `grain-event-store-sqlite-v3` (root `deps.edn:28`). Use the EXACT real precedent in `components/orc-service/test/.../build_atomicity_test.clj` (`sqlite-ctx`, ~line 65):
   ```clojure
   (es/start {:conn {:type :sqlite
                     :database-file db-file          ;; a persistent path
                     :maximum-pool-size 4}})         ;; >1 for genuine concurrency
   ```
   In `make-ctx`: replace the `:in-memory` conn with a `:sqlite` conn keyed on a per-run `:database-file` (e.g. under the same `dir` as the LMDB cache). Thread the db-file path on the ctx (e.g. `::db-file`) and clean it up in `stop-ctx` (which already stops the store + deletes `::cache-dir`). Keep a knob to choose in-memory vs sqlite (default sqlite for the comprehensive build; in-memory still fine for tiny smokes) so existing small drivers aren't forced onto disk.
2. **Heap/scale config** — document/provide the heap the comprehensive build needs (the driver is run via `clj -M:dev:test -m …`; note the `-J-Xmx…` the comprehensive build wants). Don't hardcode a giant heap into a shared alias.

## MANDATORY investigation (report back — informs GC-5 scope)

A persistent store fixes the MEMORY ceiling but NOT compute. The GC-6 full-build attempt hit a **~125k-draft extract/reconcile explosion** where an O(n²) reconcile over a large draft set never finished. ROOT-CAUSE it (Discipline 1/3 — instrument, don't guess): is the blowup (a) the per-row extract TRANSFORM fanning a small table out to 125k drafts (a transform/grain bug), or (b) the reconcile pairing being O(n²) in the draft count, or (c) both? Report the precise cause with evidence. Do NOT silently paper over it with a cap — say what's bounded and why. Whether the fix belongs in GC-4, GC-5, or a separate slice is the orchestrator's call from your findings.

## Acceptance criteria

- [ ] The comprehensive build path runs on a persistent SQLite-v3 event store (not in-memory); the db-file is created, used, and cleaned up by `stop-ctx`.
- [ ] **Read-back parity (Discipline 7):** a small real multi-container build on the SQLite store reads the SAME projections (concepts/relationships counts + a sample) as the in-memory path on the same fixture — proving the swap is behavior-preserving. Assert via projection read, not a return value.
- [ ] A bounded-but-representative multi-container build COMPLETES on the SQLite store within a sane heap (no OOM, no in-memory log blowup) — paired with the existing per-source caps (S01) / max-windows / max-containers.
- [ ] The 125k-draft explosion is ROOT-CAUSED + reported (cause + evidence), with an honest statement of what GC-4 bounds vs what remains for GC-5/follow-up.
- [ ] Store path/config is a driver concern; no committed secrets; real key stays a shell env var (Discipline 11).
- [ ] JVM hygiene: the verify run is bounded (future + deref timeout + System/exit); 0 orphan this-repo JVMs after (Discipline 11).
- [ ] No brick should move (this is a dev-driver change) — confirm the ontology brick poly gate still green.

## Where the tests live (READ THIS — not a brick)

`eb12_graph_b_central_evolver.clj` is in `development/src` (the `:dev` path), NOT a polylith brick. Put GC-4's read-back-parity test in a development test ns (e.g. `development/src/gc4_persistent_store_test.clj`) runnable via `clj -M:dev:test -e "(require '<ns> 'clojure.test) (clojure.test/run-tests '<ns>)"`. Do NOT claim a poly-gate green for GC-4's own test; the decisive proof is the parity read-back + a representative build completing on disk.

## Read-first list (real signatures)

1. `eb12_graph_b_central_evolver.clj` `make-ctx` (143-162) + `stop-ctx` (164-172) — the swap site + cleanup; note the LMDB cache pattern (148) to mirror for the db-file dir.
2. `components/orc-service/test/.../build_atomicity_test.clj` `sqlite-ctx` (~65) — the EXACT `es/start {:conn {:type :sqlite …}}` precedent.
3. The `event-store-sqlite-v3` / `event-store-v3` interface (`~/.gitlibs/.../grain-event-store-sqlite-v3/.../event_store_v3/interface.clj`) — confirm the `:conn` keys (`:database-file`, `:maximum-pool-size`) + `es/start`/`es/stop`.
4. The central evolver per-source caps (S01) / extract `:max-windows` / `:max-containers` — the volume knobs the bounded build uses.
5. RF3 note (`docs/build-timeline/issues/rlm-finalization/RF3-build-atomicity-sqlite-brick-dep.md`) — the sqlite dep is in ROOT deps.edn (so it's on the `:dev` classpath the driver uses), but is NOT a brick dep (irrelevant here since the driver isn't a brick).

## Do NOT touch

- The builder / subbehaviors / GC-1/GC-2/GC-3/GC-6 logic. GC-4 is the driver's ctx/store wiring + the scale investigation only.
- The source list / the domain goal / the read-back analysis fns.

## Live-QA the orchestrator (me) will run after you return

Independent `/inspect-orc`: re-run the parity test; confirm the SQLite db-file is created + cleaned; run a small real build on disk and read the projection myself; verify the 125k root-cause claim with my own instrumentation; confirm 0 orphan JVMs + no brick regressed; nothing committed until it holds.

## Dependency rule

GC-5 (acceptance) runs the comprehensive build ON GC-4's persistent store. I'll craft GC-5's handoff from GC-4's real store wiring + the 125k root-cause findings after GC-4 lands and is inspected.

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
