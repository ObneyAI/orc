# Slice K1 — Zero real-LLM budget never merges

**Type:** AFK · **Blocked by:** I · **Stories:** 6, 7

## What to build
Restore the dedup cascade's OWN documented contract (its docstring already says
"when `:llm-budget` is exhausted the cascade surfaces remaining T9 pairs as
`:verdict :requires-review` — NEVER silently merges"). Today, with no real
`llm-fn` and budget 0, the default `mock-llm-verdict` becomes the deciding tier
and MERGES on labels+descriptions — the root of the pseo incident. Fix: when the
cascade reaches the LLM tier with no real judge (only the mock default) or an
exhausted budget, return `:verdict :requires-review` (a KEEP), never `:merge`.
`mock-llm-verdict` stays available for tests via EXPLICIT injection only.

## Acceptance criteria
- [ ] `run-cascade` on a pair that would reach the LLM tier, with no real
      `llm-fn` and `:llm-budget 0`, returns `:verdict :requires-review` (NOT
      `:merge`). The mock never decides a merge in a real run.
- [ ] A pair with a REAL injected `llm-fn` (+ budget) still uses it (verdict from
      the judge) — the seam is preserved.
- [ ] Every earlier structural KEEP/skip tier is unchanged (no regressions in
      s12_dedup_cascade_test).
- [ ] The `requires-review` verdict is surfaced (visible to the operator), not
      dropped.
- [ ] `clj -M:poly test brick:ontology` green.

## TDD cycles (red → green)
1. RED: pair reaching T9, no real llm-fn, budget 0 → `:requires-review` (today:
   `:merge` via mock). GREEN.
2. RED: same pair with an injected real llm-fn returning `:merge` → `:merge`
   (seam preserved). GREEN.
3. RED: a pair killed by an earlier KEEP tier still returns that tier's verdict
   (regression guard). GREEN.

## Handoff cadence (dependency rule)
Craft this handoff AFTER slice I lands + is `/inspect-orc`'d — the live-QA re-run
reads slice I's new traceable events to CONFIRM the deciding tier is now
`requires-review`, not a mock merge, on the pseo build.

## Live QA (orchestrator)
On the pseo isolation re-run (once K1 lands), the new equivalence-event
`:deciding-tier` must show requires-review/KEEP for the entity↔observation pairs
— zero mock merges. Verify via the store events (slice I), not a replay.

## Do NOT touch
K2's cross-kind guard, K3's idempotency, K4's grain-tuple guards — separate
slices. Do not delete `mock-llm-verdict` (tests inject it); only stop it being
the DEFAULT deciding tier for a merge.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase every bug to ROOT CAUSE.** No band-aids, no "probably." Reproduce → minimize → fix the actual cause. Rule out the harness itself (a stale fixture, a stuck flag, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slice. Test behavior through PUBLIC interfaces so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure; inject effects (llm-fn, clock) as capabilities that default to the real impl and are faked in tests.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real pseo build + the reliable inspector (`development/src/graph_inspect.clj`). Turn what you verified into a durable test.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify — run `/inspect-orc`.** Re-run the proof yourself, re-read the code, try to break the claims, demand proof. Never trust a subagent's "done / all green."
- **Evidence must be root-traceable from the store alone** (deciding tier + `:kind` + evidence on events; markers carry counts). Never a byte-regex over Fressian blobs (the phantom-bug lesson) — read the real projection / decoded event bodies.
- **No hardcoded phrase lists / per-source rules / tuned-per-corpus constants.**
- **Gate via `clj -M:poly test`** (never `:dev:test` alone — false-green risk).
- **No model-spec mutation by the deterministic layer — gate + re-ask.**
- **Report faithfully** — including your own missteps and anything you couldn't verify.
- **Commit only when asked; keep docs/issues/handoffs LOCAL** (never staged).
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking the slice done.
