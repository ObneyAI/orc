# MC-0 · /handoff — Land the 5 proven fixes WITH regression tests

Fresh-context implementation brief. Issue: `docs/build-timeline/issues/multi-container-ingestion/MC-0-land-fixes-with-tests.md` (read it — the disciplines there are binding).

## Context you need
Five robustness fixes were verified LIVE this session and are **already applied on
the working tree** (branch `feature/ontology-architecture`), but **uncommitted and
untested**. The fixes are correct; the gap that let the bugs ship is the **absence
of tests**. Your job: write a regression test per fix that is **RED without the fix
and GREEN with it**, prove it, and leave the tree ready for the orchestrator to
inspect + commit. **Do NOT change any fix's behavior. Do NOT commit.**

## The 5 fixes (read each — these are your test targets)
1. **`components/orc-service/.../core/executor.clj`** — `execute-llm-condition` (~line 1191): `dscloj-options` now includes `:with-metadata? true`. WITHOUT it, `dscloj/predict` returns the bare `{:result true}` map, but the executor reads `(get-in response [:outputs :result])` → nil → `(boolean nil)` → **false always**. (This silently killed every `:llm-condition` and all EB9 resilience.)
2. **`components/ontology/.../core/rlm_discovery.clj`** — `apply-extraction-transform!` selector block (~1061): for `:sql`, the selector is now validated against `list-tables`; any blank/`"null"`/quoted/hallucinated selector falls back to the largest table. WITHOUT it: `[SQLITE_ERROR] no such table: null` / `near "": syntax error`.
3. **`components/ontology/.../core/extract_subbehavior.clj`** — the APPLY `:code` node (~line 311) now passes `:max-windows 50` to `apply-extraction-transform!`. WITHOUT it the stream is unbounded → timeout on a huge table.
4. **`components/ontology/.../core/rlm_discovery.clj`** — `apply-extraction-transform!` `dual-key` fn (~1097): each row carries BOTH keyword and string keys before `(xform row)`. WITHOUT it a transform using the "wrong" key type silently produces empty-URI/empty-label drafts (false-green).
5. **`components/ontology/.../core/survey_subbehavior.clj`** — the survey `:repl-researcher` `:max-iterations` is now 20 (was 8). WITHOUT it a directory-of-workbooks source hits "max iterations reached without final!".

## TDD cycle list (one test at a time; tests FIRST)
For each fix, prefer a DETERMINISTIC unit test (no live LLM) that simulates the
real contract, then verify red→green:
1. **llm-condition (#1):** test `execute-llm-condition` with `with-redefs` on `dscloj/predict` to simulate dscloj's REAL dual-shape behavior — return `{:outputs {:result true} :usage … :model …}` when called with `:with-metadata? true`, else the bare `{:result true}`. Assert the node returns `:result true`. (Buggy code → reads `[:outputs :result]` on the bare map → nil → false → RED; fixed → green.) Plus a LIVE spot-check: one real `:llm-condition` returns a parsed boolean against the real model.
2. **selector (#2):** unit-test the selector resolution — feed `"null"`, `"\"C2022_A\""` (quoted), and a hallucinated name against a stub tools-map whose `list-tables` returns known tables + `count-rows`; assert it resolves to a REAL table (largest) every time, never the bad string.
3. **max-windows (#3):** assert the APPLY node passes a bounded `:max-windows` to `apply-extraction-transform!` (e.g. via `with-redefs` capturing the call args), so an unbounded stream can't recur.
4. **dual-key (#4):** unit-test `apply-extraction-transform!` (or the dual-key path) with a transform that reads STRING keys over a keyword-keyed row (and vice-versa); assert non-empty URIs/values in the drafts.
5. **survey max-iterations (#5):** assert the survey subbehavior def's `:repl-researcher` node carries `:max-iterations` ≥ the directory headroom (a structural assertion on the built sheet/def).

## Prove red→green (the load-bearing step)
For EACH test, confirm it FAILS on the pre-fix code and PASSES on the fixed code:
revert ONLY that one fix (e.g. `git stash`/manual edit), run the test → expect RED;
re-apply → expect GREEN. Capture the red+green output. (This is what proves the
test actually guards the regression — not just that it passes today.)

## Do NOT
- Do NOT alter any fix's behavior (you're adding tests, not re-deciding fixes).
- Do NOT touch unrelated code or the multi-container refactor (MC-1+).
- Do NOT commit or push — the orchestrator inspects + commits.
- Do NOT use mocks where a real run is feasible for the live spot-check (#1).

## Live-QA the orchestrator will re-run (so make it real)
Re-run each test; independently revert each fix to confirm RED; run
`clj -M:poly test brick:orc-service` + `clj -M:poly test brick:ontology` for no
regression; confirm the live `:llm-condition` spot-check; 0 orphan ORC JVMs after.

## Dependency rule
MC-0 has no blockers. It produces the tested foundation MC-1+ build on. MC-1's
handoff is crafted AFTER MC-0 lands + is inspected.

## Core Disciplines (binding — verbatim, no exceptions)
1. NEVER assume; never explain an LLM-node result as "variance/transient/flaky" — root-cause first.
2. Verify QUALITY not just completion — "how could this pass while still being wrong?"
3. Deeply debug to root cause with explicit instrumentation.
4. Synthetic / "it ran" is the FLOOR; live REAL Grain + REAL LLM mandatory; no false green.
5. Never bypass a bug with a silent fallback; fix the root cause.
6. TDD: tracer bullets, tests FIRST, behavior through public interfaces.
7. Grain/ORC: commands→schema-validated events; assert events LANDED via projections; no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, not rewrite — reuse V06 tools / DT4 grounding / V20 apply / EB5/EB6 / with-resilience.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH contracts AND LLM-reasoning quality.
11. Real key = shell env var ONLY; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — format-specifics live in the per-medium specialist.
13. Every `:llm` node writes `:reasoning` FIRST (node-scoped in concurrent contexts).

## Report back (your final message = data for the orchestrator)
- Each test's path + the red (pre-fix) and green (post-fix) run output.
- Both poly gates' results.
- The live `:llm-condition` spot-check result.
- 0 orphan ORC JVMs; nothing committed.
- Anything you couldn't verify, stated plainly.
