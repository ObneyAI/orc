# Handoff — GC-5: Acceptance — comprehensive connected graph-B build

**Issue:** [`../issues/multi-container-graph-correctness/GC-5-acceptance-connected-graph-b.md`](../issues/multi-container-graph-correctness/GC-5-acceptance-connected-graph-b.md)
**Type:** HITL · **Blocked by:** GC-1,2,3,4,6,7,8 (✅ ALL landed) · **The payoff.**
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

---

## What this proves

The original goal: **ONE connected graph B** from the real multi-source corpus — end-to-end defragmentation finally proven (GC-6's payoff), the program→field→occupation chain reading back, captured for the A2-vs-B head-to-head. All prerequisites landed: GC-6 unifies cross-source identity at source, GC-1 mints one canonical URI, GC-8 lets model→extract complete (148k drafts / 25 containers), GC-7 lets reconcile handle that volume, GC-4 persists it, GC-3 measures it honestly.

## The driver (already built — re-use, don't rebuild)

`development/src/eb12_graph_b_central_evolver.clj` `run!` is the acceptance driver: runs the 5 official sources through `run-central-evolver!` (which now carries GC-6 vocabulary + GC-7 reconcile + GC-8 budget automatically), on the `:sqlite` store (GC-4 default), then computes `graph-stats` (incl. GC-3 `:graph-health`), `connectivity-proof` (the program→cip→soc chain), `earnings-to-program-verdict`, `retrievability-probes!`, and saves a capture + artifact. It has an `:only` filter to run a SOURCE SUBSET. The ONLY per-source text is the domain goal (no hardcoded joins) — cross-source links are the builder's own discovery (auditable).

## Staged acceptance (run the cheap correctness proof FIRST)

A full 5-source maximal-coverage build is LONG and may surface the GC-7 carry-forward (residual per-batch entity-level reconcile/snapshot growth) at full scale. So stage it:

1. **STAGE 1 — connectivity proof (the core acceptance).** Run a FOCUSED subset that exercises cross-source unification — IPEDS + the CIP→SOC crosswalk + O*NET (`:only [:ipeds :crosswalk :onet]`) at a moderate cap — to PROVE the defragmentation: the same CIP program unifies across sources (GC-6) → ONE canonical URI (GC-1) → the **program→occupation chain reads back** and `:graph-health/:fragmented?` is clean. This is achievable in a bounded time and is the real correctness payoff. (Wages/PSEO add earnings coverage but are not needed to prove the chain.)
2. **STAGE 2 — full-coverage attempt (the artifact).** Then attempt the full 5-source build for the head-to-head artifact. If the residual reconcile scaling blocks it at full scale, that is an HONEST FINDING (scope a GC-9) — NOT a hidden failure. Report the terminal status + where it stalled. Do NOT fake a `:complete`.

## Acceptance criteria (the verdict — make it explicit PASS/FAIL, no false-green)

- [ ] **Honest terminal:** the build reaches a real terminal status (`:complete` or a diagnosed `:failed-cq`/honest terminal) — NOT a crash, NOT a timeout, NOT a fabricated complete.
- [ ] **Drafts + concepts landed (no 0-draft false-green):** non-zero concepts; per-source drafts landed (GC-8 working).
- [ ] **ONE connected graph (the GC-6 payoff):** GC-3 `:graph-health/:fragmented?` is false for the unified entity types (no same-label-different-canonical-type split); the two-subgraph fragmentation is GONE.
- [ ] **The chain reads back (Discipline 7):** `connectivity-proof` returns a real program→cip→soc chain (the crosswalk's CIP→SOC bridge connects the IPEDS program to the O*NET occupation) — read from the projection, with concrete URIs/labels.
- [ ] **Convention-agnostic stats (GC-3):** concepts-by-kind shows the real kinds (institutions ≫ 1, occupations present) — not the old `:other`/mis-measured read.
- [ ] **Captured for HITL sign-off:** the capture + artifact written; the orchestrator brings the connectivity + graph-health to the user to sign off.
- [ ] JVM hygiene (bounded run — future + deref timeout + System/exit; the build is LONG so use a generous deref but it MUST self-terminate); 0 this-repo orphans. No brick regression.

## The TDD-able part (acceptance verdict logic — test on fixtures FIRST)

The build is a run, but the ACCEPTANCE VERDICT is testable logic. Add an explicit `acceptance-verdict` to the driver (or a sibling) that takes the captured graph and returns a PASS/FAIL with reasons over the criteria above (honest-terminal, non-zero, fragmented? false, chain present). TDD it on FIXTURES first: a synthetic CONNECTED graph (chain present, single convention) → PASS; a FRAGMENTED graph (same-label-different-type, no chain) → FAIL. This guards "how could this pass while still being wrong?" (Discipline 2) — a build that fragments or 0-drafts must read FAIL, never green.

## Read-first list

1. `eb12_graph_b_central_evolver.clj` — `run!` (~386, the `:only`/`:store`/`:budget` knobs), `graph-stats` (incl. GC-3 `:graph-health`), `connectivity-proof` (the chain), `make-ctx`/`stop-ctx` (sqlite), `-main` (the bounded CLI wrapper), the 5 source paths (57–72).
2. GC-3 `graph-health` / `uri-kind` (the fragmentation diagnostic + convention-agnostic kinds).
3. GC-6 vocabulary + GC-8 budget (now automatic in `run-central-evolver!` — confirm they're active, no extra wiring).

## Live-QA the orchestrator (me) will run after you return

`/inspect-orc`: re-run the `acceptance-verdict` on the captured artifact MYSELF; independently re-analyze the artifact (concepts-by-kind, graph-health, the chain) to confirm connected + no fragmentation + real kinds; confirm honest terminal + non-zero (no false-green); attempt/verify the full-coverage stage; confirm 0 orphan JVMs (this is the LONGEST build — verify it self-terminated); bring the connectivity + graph-health to the user for HITL sign-off. Nothing committed until the connectivity proof holds.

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
