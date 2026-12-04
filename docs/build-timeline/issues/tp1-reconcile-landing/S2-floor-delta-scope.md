# TP-1 S2 — Floor: point-lookup existing-by-uri + threaded blocking-index

**Type:** AFK · **Blocked by:** S1 **+ the re-measure gate** · **Stories:** 10, 11, 12

## GATE — build ONLY if the S1 re-measure demands it
After S1 lands + is `/inspect-orc`'d, the orchestrator re-measures pseo. Build this
slice ONLY if pseo still does not finish OR the per-window FLOOR (~10–25s, the
monotonic per-window O(graph) reads) dominates the remaining time. If S1 alone
made pseo finish inside budget, this slice is UNNECESSARY — record that and skip
to proof V. Do not pre-build what the keystone made moot.

## What to build (two per-window O(graph) reads → delta-scoped)
1. **occurrence-merge existing-by-uri** (`rlm_discovery.clj:2458-2461`) currently
   does `get-concepts {:ontology-id}` — materializes ALL ontology concepts, then
   filters to the ~touched handful. Replace with POINT-LOOKUPS on the
   already-computed touched-URI set (`rlm_discovery.clj:2457` — it IS the delta).
   O(touched), not O(graph).
2. **blocking-index reprojection** (`reconcile_subbehavior.clj:966`) currently
   re-materializes the whole index every window. THREAD the index across the window
   loop and fold only the just-committed window's deltas into it (the index is a
   persisted read model; use its existing fold to add the window's concepts).

## Acceptance criteria
- [ ] existing-by-uri returns the SAME touched-concept set as the whole-graph read
      (byte-parity vs a baseline), at O(touched) cost.
- [ ] The threaded blocking index yields the SAME candidate neighborhoods per
      window as a full reprojection (byte-parity).
- [ ] The distinct concept set + landed graph unchanged vs baseline (cost-only).
- [ ] crash-consistency + chunk-invariance of resolve-then-commit! unaffected
      (the threaded index re-seeds correctly on resume).
- [ ] `clj -M:poly test brick:ontology` green.

## TDD cycles (red → green)
1. RED: existing-by-uri via point-lookups returns the identical touched set as the
   full read on a fixture; assert it does NOT materialize all concepts (a counted
   read seam). GREEN.
2. RED: the threaded index after N windows == a full reprojection of the same N
   windows (byte-parity). GREEN.
3. RED: resume (window-hook/committed-windows seam) re-seeds the threaded index →
   same neighborhoods, no lost/duplicated candidates. GREEN.
4. Regression: crash-consistency + chunk-invariance + S1 + s12 + Slice-I green.

## /prototype (if needed)
If the touched-URI read shape or the index fold-in seam isn't obvious from S1's
produced code, prototype the point-lookup + delta-fold in a snippet first.

## Handoff cadence (dependency rule)
Craft this handoff AFTER S1 lands + is inspected AND the re-measure justifies it,
from S1's REAL produced signatures + the measured residual floor.

## Live QA (orchestrator)
Re-run the pseo isolation build: per-window intervals FLAT and low, reconcile
FINISHES within budget; distinct set byte-identical.

## Do NOT touch
S1's pre-block, the keying-guard, K1/K2/K3/Slice-I, the identity doctrine. This is
cost-only: same concepts, same merges, same neighborhoods.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase every bug to ROOT CAUSE.** No band-aids, no "probably." Reproduce → minimize → fix the actual cause. Rule out the harness itself (a stale fixture, a stuck flag, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slice. Test behavior through PUBLIC interfaces so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure; inject effects as capabilities that default to the real impl and are faked in tests.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real pseo build + the reliable inspector (`development/src/graph_inspect.clj`). Turn what you verified into a durable test.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify — run `/inspect-orc`.** Re-run the proof yourself, re-read the code, try to break the claims (especially cost-not-outcome + byte-parity), demand proof. Never trust a subagent's "done / all green."
- **Evidence must be root-traceable from the store alone** (slice-I events; per-window counts). Never a byte-regex over Fressian blobs — read the real projection / decoded event bodies.
- **No hardcoded phrase lists / per-source rules / tuned-per-corpus constants.**
- **Gate via `clj -M:poly test`** (never `:dev:test` alone — false-green risk).
- **No model-spec mutation by the deterministic layer — gate + re-ask.**
- **Report faithfully** — including your own missteps and anything you couldn't verify.
- **Commit only when asked; keep docs/issues/handoffs LOCAL** (never staged).
- Do NOT delete anything by wildcard in /tmp — remove only exact scratch files you created, by explicit path.
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking the slice done.
