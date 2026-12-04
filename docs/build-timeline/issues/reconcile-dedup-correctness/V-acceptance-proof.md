# Slice V — Acceptance: pseo re-run + 5-source accretion proof

**Type:** HITL · **Blocked by:** I, K1, K2, K3, K4 · **Stories:** 1, 17, 18, 19, 20

## What to build
The real-run proof that the correctness fixes removed the wall and the graph is
right — reviewed by the user (HITL), not a unit pass:
1. **pseo isolation re-run** — must FINISH (no timeout), `:fragmented? false`,
   wrong equivalences ≈ 0, edges land; the new traceable events (slice I) explain
   any residual equivalence to its root.
2. **Full 5-source spine-then-enrich accretion** — ipeds / onet / crosswalk
   (entity-defining) first, then wages / pseo (enrich) into ONE graph; the
   inspector verifies `:fragmented? false` + a connectivity proof (earnings →
   institution/program edges resolve; no orphan islands).
3. **Re-measure** — the reconcile phase-split is healthy (O(n²) gone); if
   container-profiling is still a large share, file the deferred profiling
   optimization as a follow-up (NOT this wave).

## Acceptance criteria
- [ ] pseo isolation build completes (status success, no ISO/harness timeout).
- [ ] Inspector: `:fragmented? false`, `:fragmented-identity-count 0`.
- [ ] Wrong entity↔observation equivalences ≈ 0; total equivalences ≈ the
      distinct count (no 1811× inflation).
- [ ] pseo earnings observations carry edges to institution/program (after
      accretion after ipeds) — connectivity proof passes, not 18k islands.
- [ ] Full 5-source accretion completes; inspector fragmentation-false + the
      connectivity proof pass; 0 orphan JVMs after the run.
- [ ] The phase-split (slice I events) shows reconcile no longer dominates;
      any remaining large phase is filed as a deferred follow-up with evidence.
- [ ] Everything verified via `development/src/graph_inspect.clj` + decoded events
      — NO byte-regex.

## Handoff cadence (dependency rule)
Craft this handoff LAST, AFTER I + K1 + K2 + K3 + K4 have all landed and been
`/inspect-orc`'d, from their REAL produced APIs/events. Re-measure pseo after
K1+K2 (interim) before the full accretion.

## Live QA (this slice IS the live QA)
The orchestrator runs the real pseo build + the full accretion and reads the
inspector + the traceable events. HITL: the user reviews the proof outcome before
it's accepted (this is the standing SL-C proof).

## Do NOT touch
No new code beyond wiring the proof run + any tiny inspector/connectivity-proof
helpers. If the proof FAILS, root-cause to a specific slice and reopen it — do NOT
patch around a failure here.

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
