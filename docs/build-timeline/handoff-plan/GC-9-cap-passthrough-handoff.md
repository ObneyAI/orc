# Handoff — GC-9: max-containers / max-windows passthrough (bounded acceptance)

**Type:** AFK (code + unit test only — the orchestrator runs the live reduced-cap build) · **Blocks:** GC-5 · **Blocked by:** GC-8 (✅)
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push.

## Why

GC-5's full build OOMs: at default caps (`default-max-containers` 25 / `default-max-extract-windows` 50) the extract makes ~148k drafts/source and the in-heap working set (drafts + reconcile snapshot) blows the heap. `run!` has NO knob to reduce volume. GC-9 threads `:max-containers` + `:max-windows` from `run!` to the extract so a bounded reduced-cap connectivity proof can run (like MC-7's caps), proving ONE connected graph end-to-end in minutes.

## The threading (these are the real touch points — verify each)

The cap must reach the extract, crossing `:delegate` the SAME way GC-6 threaded `:vocabulary`:
1. `extract_subbehavior.clj` — `orchestrate-extract-containers` ALREADY reads `max-containers` from its inputs (`cap (or max-containers default-max-containers)`). Confirm it also reads `max-windows` from inputs and PASSES it to each per-container child-tick's inputs (the APPLY node reads `max-windows` at ~373 but currently gets the default — orchestrate must forward `"max-windows"` into the child `dsl/execute` inputs at ~1059).
2. `central_evolver.clj` `delegate-model-extract!` (~398) — already destructures `max-containers` (for the budget). ADD `max-windows`; add BOTH `"max-containers"`/`"max-windows"` to the `:inputs` it passes; add `:max-containers`/`:max-windows` to its `:bb-schema`.
3. `central_evolver.clj` `model-extract-pipeline-def` — add `:max-containers`/`:max-windows` to the blackboard schema AND to the `delegate-extract` node's `:reads` (so they cross to the extract sheet). delegate-model's reads unchanged.
4. `central_evolver.clj` `run-evolver-pipeline!` STEP 4 — thread `:max-containers`/`:max-windows` from the evolver opts into every per-source `model-extract-fn` call (incl. the focal-close re-invokes in `cq-objective-loop!`).
5. `central_evolver.clj` `run-central-evolver!` — accept `:max-containers`/`:max-windows` opts (default nil → the extract falls back to its defaults, behavior-preserving).
6. `eb12_graph_b_central_evolver.clj` `run!` — add `:max-containers`/`:max-windows` opts, pass through to `run-central-evolver!`.

## Acceptance (code + unit test ONLY — the orchestrator runs the build)

- [ ] **RED→GREEN — cap reaches the extract:** a unit test capturing the inputs the extract receives (or a stubbed `model-extract-fn`/`delegate-subbehavior!` capturing `:inputs`) proves a `run!`/`run-central-evolver!`-level `:max-containers 6 :max-windows 5` arrives at the extract's inputs (NOT the defaults). Reverting any hop makes it RED.
- [ ] **Behavior-preserving:** absent `:max-containers`/`:max-windows`, the extract uses its defaults (25/50) exactly as today — assert nil → default.
- [ ] **Scales the budget too:** with a smaller `:max-containers`, `model-extract-timeout-ms` already scales down — confirm the budget still derives from the passed cap (GC-8 unaffected).
- [ ] Ontology brick + EB10 pipeline tests green; domain-agnostic; NO long build (the orchestrator runs the reduced-cap connectivity build). Do NOT commit.

## Do NOT
- Do NOT run a long/full build (the orchestrator owns that — it has had to kill stuck builds repeatedly). Your live surface is the FAST unit test only.
- Do NOT change reconcile / GC-1..GC-8 logic, the default cap VALUES, or merge semantics. Do NOT commit/push.

## Core Disciplines (binding — verbatim)
1. NEVER assume; never "variance/transient/flaky" — root-cause.
2. Verify QUALITY not completion — "how could this pass while still being wrong?"
3. Deeply debug to root cause with instrumentation.
4. Synthetic is the FLOOR; real Grain/LLM/files; no false green.
5. Never bypass a bug with a silent fallback.
6. TDD: tests FIRST, behavior through public interfaces.
7. Grain/ORC: commands→schema-validated events; assert via projections; no bare appends.
8. Re-orchestrate, NOT rewrite.
9. Adversarial qualitative verdict — surface honest negatives.
10. Deterministic-skeleton ≠ LLM-free — verify both contracts AND reasoning.
11. Real key = env var only; never truncate model output; JVM hygiene (0 this-repo orphans).
12. Domain/format-agnostic.
13. Every `:llm` node writes `:reasoning` FIRST.
