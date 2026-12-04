# S-3 — Fragmentation measurement (count code/reference schemes)

**Type:** AFK · **Blocked by:** none (do first — the acceptance gate)

## What to build
`graph-health` (`development/src/eb12_graph_b_central_evolver.clj` `graph-health`
`:fragmented?`) flagged only the `:inst`/`:institution` schemes and did NOT count
the `unitid/` scheme (scope `:reference`, a code-node) as a fragment of the same
identity — so the measurement couldn't even SEE the full 3-way split. Extend the
fragmentation detector so a single identity minted under an ENTITY scheme AND a
CODE/REFERENCE scheme (e.g. `institution/<unitid>` + `unitid/<unitid>`) is counted
as fragmented. This gives S-1/S-2 a real acceptance gate.

## Acceptance criteria
- [ ] The detector counts an identity present under `institution/<v>` + `unitid/<v>`
      (+ `inst:<v>`) as ONE fragmented identity across schemes (was: uncounted).
- [ ] On the preserved store (`/tmp/eb12-ipeds-frag-events.db`, tenant
      `c20e4b66…`, oid `06418dfc…`) the reported fragmented-identity-count reflects
      ALL three schemes for the institutions (not just inst:/institution).
- [ ] A genuinely-distinct identity (different values) is NOT counted as fragmented.
- [ ] `clj -M:poly test` green (the inspector/eb12 helpers if they have tests).

## TDD cycles (red → green)
1. RED: an identity under an entity scheme + a code/reference scheme → counted
   fragmented (today: uncounted). GREEN.
2. RED: distinct identities → not counted. GREEN.
3. Live: run the reliable inspector on the preserved ipeds-frag store; the
   fragmented count now surfaces the institution 3-way split.

## /prototype (if needed)
Confirm the identity-tail extraction across `institution/`, `unitid/`, `inst:`
schemes resolves to the SAME identity value (the unitid) before wiring the count.

## Handoff cadence
First slice — craftable now. Later slices read S-3's real fragmentation-count so
their acceptance can assert `fragmented? false`.

## Do NOT touch
The URI minting (S-1/S-2), reconcile, or classification. Measurement only.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase every bug to ROOT CAUSE.** No band-aids, no "probably." Reproduce → minimize → fix the actual cause. Rule out the harness (a stale fixture / a tool that stores results oddly can fake a symptom).
- **TDD: red → green → refactor, one test at a time.** Behavior through PUBLIC interfaces.
- **Durable tests AND live QA** (the reliable inspector `development/src/graph_inspect.clj`; never a byte-regex over Fressian).
- **Dispatch → INDEPENDENTLY + ADVERSARIALLY verify via `/inspect-orc`.** Never trust "done/all green."
- **No hardcoded phrases / per-source rules / tuned constants / domain names.** Purely structural.
- **Gate via `clj -M:poly test`** (never `:dev:test` alone). **No model-spec mutation.**
- **Report faithfully** incl. your own missteps. **Commit only when asked; keep local.** Do NOT delete by wildcard in /tmp.
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking done.
