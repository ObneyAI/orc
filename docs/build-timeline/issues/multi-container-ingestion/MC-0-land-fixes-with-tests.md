# MC-0 — Land the 5 proven fixes WITH regression tests

**Type:** AFK · **Prototype:** NO · **Parent:** `docs/build-timeline/issues/multi-container-ingestion/README.md`

## What to build
The 5 robustness fixes verified live this session are on the working tree but
UNCOMMITTED and UNTESTED. The fixes are proven; the gap that let them ship is the
ABSENCE OF TESTS. This slice adds a regression test for EACH (red without the fix,
green with it) and commits the foundation the refactor builds on:

1. `:llm-condition` executor: `dscloj/predict` must be called with `:with-metadata? true` so `(get-in response [:outputs :result])` resolves — without it EVERY `:llm-condition` silently evaluated `false`, killing EB9 resilience.
2. SQL selector in `apply-extraction-transform!`: validate the selector against the real table list; any blank/`"null"`/quoted/hallucinated selector falls back to the largest table (no more `[SQLITE_ERROR] no such table: null` or `near "": syntax error`).
3. `apply-extraction-transform!` bounded by `:max-windows` (a pathological table samples within the node timeout instead of timing out).
4. Row dual-key in `apply-extraction-transform!`: each row carries BOTH keyword and string keys, so an authored transform works regardless of which the LLM picks (no empty-URI/false-green drafts).
5. Survey `:max-iterations` raised so a directory-of-workbooks source doesn't hit "max iterations reached without final!".

## Acceptance criteria
- [ ] One regression test per fix, each RED on the pre-fix code and GREEN on the fixed code, asserting the real symptom (e.g. `execute-llm-condition` returns `true` for a clear "yes"; a `"null"`/quoted SQL selector streams a real table; an empty-keyword/string-key transform yields non-empty URIs).
- [ ] `clj -M:poly test brick:orc-service` and `clj -M:poly test brick:ontology` both green (no regression).
- [ ] The 5 fixes committed (one cohesive commit) with the tests; branch `feature/ontology-architecture`.
- [ ] Live spot-check: a real `:llm-condition` returns a parsed boolean (not silently false) against the real model.

## Prototype (NO)
Mechanical — the fixes are decided; this is tests + commit.

## Blocked by
None — start immediately.

## Handoff focus
The 5 fixes are already applied on the working tree (`executor.clj`, `rlm_discovery.clj`, `extract_subbehavior.clj`, `survey_subbehavior.clj`). Write the tests that PROVE each, verify red-without/green-with by reverting then re-applying, then commit. Do not change fix behavior.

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
