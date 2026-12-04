# Handoff — GC-8: Fix the model→extract budget (serial-containers vs flat 180s)

**Issue:** [`../issues/multi-container-graph-correctness/GC-8-model-extract-authoring-timeout.md`](../issues/multi-container-graph-correctness/GC-8-model-extract-authoring-timeout.md)
**Type:** AFK · **Prototype:** no (root cause is known + code-verified) · **Blocked by:** GC-7 · **Blocks:** GC-5
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

---

## Root cause (investigated + code-verified — NOT a parse loop)

The full build fails `:failed-at-model-extract` at ~180s with "Execution timed out", landing 0 drafts — UPSTREAM of reconcile. The cause is a **budget vs serial-work mismatch**, NOT a C1 parse-retry loop (refuted: model-spec parses first try; the executor does NOT retry a parse miss — `executor.clj:1091+` returns `:status :failure`, not a retry):

- `delegate-subbehavior!` defaults `:timeout-ms 180000` (`central_evolver.clj:293-294`), applied as the `dsl/execute` deref-timeout.
- `delegate-model-extract!` (`central_evolver.clj:~343`) calls `delegate-subbehavior!` **without overriding `:timeout-ms`** → the whole Model→Extract pipeline inherits a flat **180s**.
- The Extract orchestrator runs up to `default-max-containers` = **25** containers **SERIALLY** via `mapv` (`extract_subbehavior.clj:1056`), each ~6–22s (plus the resilience cascade's extra LLM calls on `:failure` containers). Total ~290–375s → the 180s ceiling cuts it at container ~10–11.
- Proven: MODEL alone = 9.9s `:success` (parsed first try); EXTRACT alone with a 270s budget (cap=3) = 35.3s `:success`, **21,249 drafts**. Drafts land fine when the budget is sufficient — it is purely the flat 180s being too small for the serial work.

## The fix (locked — size the budget to the work; behavior-preserving)

Give the Model→Extract delegate a `:timeout-ms` that covers the realistic serial container work instead of a flat 180s. In `delegate-model-extract!`, pass an explicit `:timeout-ms` sized to `(container-cap × a realistic per-container budget) + the Model-node time + margin` — e.g. `(* (or max-containers default-max-containers) per-container-budget-ms)` with `per-container-budget-ms` ~30000 (covers the observed ~22s + the resilience cascade + margin), plus a model/overhead allowance. For `default-max-containers` 25 that is ~13 min; a 1-container source still finishes in ~12s (the larger ceiling simply never fires) — **behavior-preserving for small sources**.

- Keep it a NAMED, overridable knob (like `default-max-containers` / `default-max-extract-windows`) — e.g. `default-per-container-budget-ms` — so the budget is legible and tunable, not a magic literal.
- `delegate-model-extract!` must know the cap to size the budget: it receives `max-containers` (thread it from the caller / `inputs`, same place the Extract orchestrator reads it) — if absent, use `default-max-containers`.
- Do NOT just bump a magic number — derive the budget from the cap × per-container budget so it stays correct if the cap changes.

## Out of scope (flag, do NOT do)

- **Parallelizing** the per-container `mapv` (a real perf win — 25 containers concurrently — but adds concurrency risk per ORC-PRINCIPLES §14 with child ticks sharing the event store). An OPTIONAL follow-up optimization, NOT GC-8. GC-8 is the correctness fix (the build completes); perf is separate.
- Lowering `default-max-containers` (would reduce coverage — the wrong lever; the work is legitimate).
- The residual per-batch reconcile/snapshot growth (GC-7 carry-forward) — separate.

## Acceptance criteria

- [ ] **RED→GREEN (unit):** `delegate-model-extract!` passes a `:timeout-ms` to `delegate-subbehavior!` that SCALES with the container cap (≫ 180s for the default cap), not the flat default. Assert via a captured/stubbed `delegate-subbehavior!` (or the computed value) — reverting to the flat default makes the assertion RED.
- [ ] **Behavior-preserving:** a small (1–2 container) source still completes (the larger budget doesn't change small-source behavior); the budget knob is named + overridable.
- [ ] **LIVE (the proof GC-7 could not produce):** a real `model → extract` over a real MULTI-container source (IPEDS, `default-max-containers` cap) COMPLETES (no `:failed-at-model-extract` timeout) and LANDS drafts — read the per-source draft count back (Discipline 7), NOT a 0-draft false-green. Bounded run (future + deref timeout + System/exit). This is the GC-5 unblock.
- [ ] No brick regression (the timeout default lives in central_evolver — confirm the EB10/EB11 pipeline tests + ontology brick gate stay green). Domain-agnostic. JVM hygiene: bounded runs, 0 this-repo orphans (the orchestrator has killed 3+ stuck builds — VERIFY your runs self-terminate).

## Read-first list (real signatures)

1. `central_evolver.clj` — `delegate-subbehavior!` (`~290`, the `:timeout-ms 180000` default + deref), `delegate-model-extract!` (`~343`, where the override goes; how it gets `max-containers`), the inner pipeline `delegate-extract` node 180s (`~156`, note but the OUTER delegate is the binding one).
2. `extract_subbehavior.clj` — `orchestrate-extract-containers` (`~1040`, the serial `mapv` at 1056, the per-container 280s child-tick at 1063), `default-max-containers` (`~99`), `default-max-extract-windows` (`~110`).
3. `executor.clj:1091+` — the parse-miss `:failure` (proof there's no retry loop; no change here).

## Live-QA the orchestrator (me) will run after you return

Independent `/inspect-orc`: re-run the unit test; confirm the computed `:timeout-ms` scales with the cap (revert → RED); run a real multi-container `model → extract` MYSELF and read the drafts back from the projection (no 0-draft false-green); confirm small-source behavior unchanged; ontology brick + EB10/EB11 pipeline tests green; 0 this-repo orphan JVMs (verify your runs are bounded). Nothing committed until it holds.

## Dependency rule

GC-5 (acceptance) runs the comprehensive build this unblocks. I'll craft GC-5's handoff once GC-8 lands and a real multi-container model→extract completes with drafts landed.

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
