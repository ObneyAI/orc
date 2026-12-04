# Handoff — GC-11c: CQ-gate answers the cross-source question over the spine (acceptance)

**Issue:** [`../issues/multi-container-graph-correctness/GC-11c-cq-gate-traversal-acceptance.md`](../issues/multi-container-graph-correctness/GC-11c-cq-gate-traversal-acceptance.md)
**Type:** HITL · **Blocked by:** GC-11a/b (✅) + GC-12 (✅) · **The finish line of the original goal.**
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

## What's already true (verified — so this is verification + acceptance, not heavy wiring)

- The spine's `identified-by` edges ARE traversable: `graph.clj` BFS (`bfs-spreading-activation` ~429) follows ALL predicates bidirectionally (`default-traversal-config` `:predicates nil`, `:bidirectional true`), and an unknown predicate like `identified-by` gets the default weight 0.5 (>0 → traversed).
- The CQ-gate (`cq_runner.clj` ~300) retrieves evidence via a `hybrid-search-fn` (embedding hits + graph expansion) and feeds it to the LLM judge.
- So the mechanism to answer a cross-source competency question over the spine EXISTS. The job is to PROVE it answers, tune the one risk, and make the acceptance honest + general.

## The one real risk to verify (no assumptions)

The BFS `:max-depth` is **3 hops**, but the spine path is multi-hop: `program →belongs_to_field→ field →identified-by→ cip-node →identified-by(rev)→ crosswalkConcept →identified-by→ soc-node →identified-by(rev)→ occupation` (4–5 hops). A single-seed BFS may NOT span the whole chain. The CQ-gate's retrieval typically seeds from MULTIPLE query-relevant concepts (the program side AND the occupation side), so they can MEET in the middle (each within 3 hops of the crosswalk bridge). VERIFY this on a fixture: does the gate's retrieval surface BOTH ends + the bridge so the judge can answer? If not, tune the retrieval (raise `:max-depth`/`:hops` for the gate's expansion, or seed-set) — a minimal, general change (NOT a baked CIP/SOC shape).

## What to build

1. **Verify (+ tune if needed) the gate retrieval spans the spine.** On a fixture graph with the spine, confirm the gate's hybrid-search surfaces the cross-source path (both ends + the code-node bridge) within reach. If the hop-depth blocks it, raise the gate's expansion depth (general config, no domain shape).
2. **Demote `connectivity-proof`.** It stays a spine-aware DEBUG/observability aid in the eb12 capture — NEVER the acceptance gate. The acceptance is the CQ-gate verdict (`evaluate-cqs!`).
3. **Acceptance (HITL, the orchestrator runs it):** a SMALL 3-source in-memory build (`:only [:ipeds :crosswalk :onet]`, tight caps e.g. `:max-containers 2 :max-windows 2`, `:store :in-memory`, `:evolver-config {:max-iterations 2}`) that COMPLETES (the 6/5 SQLite build is docked as a perf follow-on — see GC-13), and whose CQ-gate ANSWERS the cross-source competency question (the program→occupation link) over the spine-connected graph. Read the gate verdict + the retrieved evidence — no false-green; if it can't answer, root-cause WHERE (which CQ, missing seed/edge/hop) and report honestly.

## Acceptance criteria

- [ ] **Traversal verified (RED→GREEN, fixture):** the gate retrieval reaches a cross-source target through the spine's `identified-by` edges (both ends + the bridge surfaced). If a depth tune is needed, reverting it → unreachable (RED).
- [ ] **Gate is THE acceptance:** the verdict reads the CQ-gate, NOT `connectivity-proof` (assert the decision doesn't depend on it). No domain shape in the acceptance.
- [ ] **REAL acceptance (Discipline 4/7/9):** a SMALL completing build's CQ-gate ANSWERS the cross-source CQ (read the verdict + evidence) — proven on real LLM/Grain/sources. An honest negative (still can't answer) is root-caused + reported, never faked.
- [ ] Domain-agnostic (no baked predicate/shape; do NOT add to graph.clj's pre-existing `edu:` weight leak); recursive-only RLM; JVM hygiene (bounded run — future + deref-timeout + System/exit/.halt; 0 this-repo orphans — the orchestrator has killed many stuck builds); ontology brick gate green.

## Read-first list

1. `cq_runner.clj` (`evaluate-cqs!` / the gate retrieve-then-judge ~300, the `hybrid-search-fn` seam, the judge).
2. `graph.clj` (`bfs-spreading-activation` ~429, `default-traversal-config` ~57 — the depth/weights; the unknown-predicate 0.5).
3. `retrieval.clj` (`expand-concept-neighborhood` — BFS from seeds) + how `hybrid-search` seeds.
4. GC-11b spine `identified-by` edges (`extract_subbehavior.clj` `linking-key-relationship-drafts`); the eb12 `connectivity-proof` to demote; the small in-memory build the orchestrator runs.

## Live-QA the orchestrator (me) will run after you return

`/inspect-orc`: re-run the fixture traversal verification; revert any depth tune to confirm RED; run the SMALL completing build MYSELF and read the CQ-gate verdict + retrieved evidence to confirm the cross-source question is answered over the spine (no false-green); confirm `connectivity-proof` is not the gate; ontology brick gate; 0 orphan JVMs. On sign-off the original goal — a connected graph that ANSWERS the cross-source question — is met (on the completing build; 6/5 scale is the GC-13 perf follow-on).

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
