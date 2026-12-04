# V — Proof: ipeds re-run, one scheme per institution

**Type:** HITL · **Blocked by:** S-1, S-2a, S-2b (S-3)

## What to build
The live proof — reviewed by the user — that the same institution collapses to ONE
canonical URI:
1. **ipeds solo re-run** (incremental runner OR a solo iso build) with S-1/S-2a/S-2b
   + S-3 in place. Via the reliable inspector (`development/src/graph_inspect.clj`):
   - the `unitid/` scheme is GONE (S-1: folded into `institution/`),
   - the `inst:` scheme is GONE (S-2a/S-2b: folded into `institution/`),
   - `:fragmented? false` (S-3 now counts all schemes, and none remain),
   - the institution concept count is stable (~6k, not 6k+5.8k+1k),
   - CIP/SOC (or any genuine classification-code) junctions are still present
     (invariant 1 not broken).
2. Confirm ipeds still lands its legitimate entities/observations (institutions,
   programs, cipcode, the statistical observations) — the fix is cost/identity-only,
   not a loss of data.

## Acceptance criteria
- [ ] Inspector on the ipeds re-run: one scheme per institution; `unitid/` and
      `inst:` schemes absent; `:fragmented? false` (or only genuinely-distinct).
- [ ] Non-entity-key linking-key junctions (CIP/SOC-style) still present.
- [ ] ipeds's legitimate concepts intact; 0 orphan JVMs after the run.
- [ ] Everything verified via the real projection — NO byte-regex.

## Handoff cadence
Craft LAST, from the real produced APIs of S-1/S-2a/S-2b. The baseline for the
before/after is the preserved `/tmp/eb12-ipeds-frag-events.db` (3-scheme split).

## Live QA (this slice IS the live QA)
The orchestrator runs the real ipeds build + the inspector; HITL: the user reviews
the collapse before it's accepted. Then ipeds re-enters the 5-source accretion.

## Do NOT touch
No new production code beyond wiring the proof run. If the collapse FAILS, root-
cause to a specific slice and reopen it — do NOT patch around it here.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase to ROOT CAUSE.** Reproduce → minimize → fix. Rule out the harness.
- **TDD: red → green** where a durable test applies; behavior through PUBLIC interfaces.
- **Durable tests AND live QA** (real ipeds build + `development/src/graph_inspect.clj`; never a byte-regex). Confirm 0 orphan this-repo JVMs after the run.
- **Dispatch → INDEPENDENTLY + ADVERSARIALLY verify via `/inspect-orc`.** Never trust "done/all green."
- **No hardcoded phrases / per-source rules / tuned constants / domain names.**
- **Gate via `clj -M:poly test`** (never `:dev:test` alone). **No model-spec mutation.**
- **Report faithfully** incl. missteps. **Commit only when asked; keep local.** Do NOT delete by wildcard in /tmp.
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking done.
