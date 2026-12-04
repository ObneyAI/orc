# TP-1 V — Proof: pseo re-measure (flat, finishes, byte-identical) + full accretion

**Type:** HITL · **Blocked by:** S1 (+ S2 if it was built) · **Stories:** 13, 14

## What to build
The live proof — reviewed by the user (HITL) — that the throughput wall is gone
AND the graph is unchanged:
1. **pseo isolation re-measure** — via `development/src/iso_source_verify.clj` +
   `development/src/graph_inspect.clj` + the slice-I per-window events:
   - per-window commit intervals **FLAT** (no 117s hump; low + roughly constant),
   - reconcile **FINISHES** (status success, no ISO/harness timeout),
   - `:fragmented? false`,
   - the **distinct concept set is byte-identical** to a pre-change baseline
     (cost-not-outcome — the fix must not change WHICH concepts land or merge),
   - 0 wrong equivalences (unchanged from the correctness wave).
2. **Full 5-source spine-then-enrich accretion** — ipeds / onet / crosswalk
   (entity-defining) first, then wages / pseo (enrich) into ONE graph; the
   inspector verifies `:fragmented? false` + a connectivity proof (earnings →
   institution/program edges resolve). This is the standing SL-C proof.
3. **Re-measure the remaining phases** — if the ~12-min pre-reconcile
   container-profiling is now the dominant share, file it as the next deferred
   follow-up with the slice-I marker evidence (NOT this wave).

## Acceptance criteria
- [ ] pseo isolation build completes (no timeout); intervals flat; `:fragmented?
      false`; distinct set byte-identical to baseline.
- [ ] Full 5-source accretion completes; inspector fragmentation-false + the
      connectivity proof pass; 0 orphan JVMs after.
- [ ] The phase-split (slice-I events) shows reconcile no longer the wall; any new
      dominant phase filed as a deferred follow-up with evidence.
- [ ] Everything verified via `graph_inspect.clj` + decoded events — NO byte-regex.

## Handoff cadence (dependency rule)
Craft LAST, from S1's (and S2's, if built) REAL produced APIs/events. The pseo
baseline for the byte-identical comparison is the fixed store from the correctness
wave (`/tmp/eb12-iso-pseo`, the current fixed build) — capture its distinct concept
set before re-building.

## Live QA (this slice IS the live QA)
The orchestrator runs the real pseo build + the full accretion, reads the inspector
+ the traceable events. HITL: the user reviews the proof before it is accepted.

## Do NOT touch
No new production code beyond wiring the proof run + any tiny inspector/
connectivity-proof helpers. If the proof FAILS, root-cause to a specific slice and
reopen it — do NOT patch around a failure here.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase every bug to ROOT CAUSE.** No band-aids, no "probably." Reproduce → minimize → fix the actual cause. Rule out the harness itself (a stale fixture, a stuck flag, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Test behavior through PUBLIC interfaces so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure; inject effects; default real, fake in tests.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real pseo build + full accretion + the reliable inspector (`development/src/graph_inspect.clj`).
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify — run `/inspect-orc`.** Re-run the proof yourself, re-read, try to break, demand proof. Never trust a "done / all green."
- **Evidence must be root-traceable from the store alone** (slice-I events; per-window counts). Never a byte-regex over Fressian blobs — read the real projection / decoded event bodies.
- **No hardcoded phrase lists / per-source rules / tuned-per-corpus constants.**
- **Gate via `clj -M:poly test`** (never `:dev:test` alone — false-green risk).
- **No model-spec mutation by the deterministic layer — gate + re-ask.**
- **Report faithfully** — including your own missteps and anything you couldn't verify. Confirm 0 orphan this-repo JVMs after every live run.
- **Commit only when asked; keep docs/issues/handoffs LOCAL** (never staged).
- Do NOT delete anything by wildcard in /tmp — remove only exact scratch files you created, by explicit path.
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking the slice done.
