# ME-3 — Evidence: emit once per concept, not once per pair-comparison

**Type:** AFK · **Blocked by:** ME-2 (both edit `run-dedup-cascade`'s emit path + `dedup-stage`; the
orchestrator crafts THIS handoff from ME-2's REAL landed code, not before).

## What to build

`run-dedup-cascade` emits `:ontology/concept-evidence-aggregated` for BOTH sides of EVERY candidate
pair (927,414 events). The `concept-evidence*` read-model is **LAST-WINS**: it stores the latest
cumulative aggregate per concept (the event body IS the full aggregate the command computed from
`existing + this verdict`). So a concept in ~15 comparisons produces ~15 events, of which **only the
last matters** — ~868k are superseded dead weight (write-amplification).

Move evidence emission from PER-PAIR to ONCE-PER-CONCEPT at the end of the dedup stage:
- `run-dedup-cascade` stops emitting the evidence events; it RETURNS each side's evidence contribution
  (the `aggregate-from-cascade` inputs/output) on `:command-result/data` instead.
- `dedup-stage` (deterministic_skeleton) accumulates a per-concept running aggregate by FOLDING
  `evidence/aggregate-from-cascade` across every comparison a concept participates in (the fn already
  takes `:existing` + `:verdict` → new aggregate, so it IS an associative fold over that concept's
  comparisons), then emits ONE `concept-evidence-aggregated` event per concept at the end.
- Result: 927k → ~59k events; the `:ontology/concept-evidence` projection (read by `get-concept-evidence`)
  is BYTE-IDENTICAL to today (same final cumulative aggregate per concept).

## /prototype FIRST (the correctness surface — do this before refactoring)

Prove fold-equivalence on a fixture: for a concept in K comparisons, the per-pair path (emit K events,
project → final) yields the SAME `concept-evidence` map entry as the once-at-end path (fold K
contributions → emit 1 → project). Vary verdict types (merge/distinct/skip/requires-review), source-refs,
equivalence-history. If they diverge, the aggregation is NOT a clean fold over `:existing` and the design
must change — surface it, do not force it. Land the prototype as the durable test.

## Acceptance criteria

- [ ] /prototype-proven fold-equivalence test: once-per-concept `concept-evidence` == per-pair
      `concept-evidence` for the SAME comparison set (byte-identical map), across verdict types.
- [ ] `run-dedup-cascade` emits ZERO evidence events; the evidence contribution rides `:command-result/data`.
- [ ] `dedup-stage` emits exactly ONE `concept-evidence-aggregated` per concept that participated in ≥1
      comparison; ordering/tie-breaks deterministic (#10).
- [ ] `get-concept-evidence` (public API) returns the SAME result before/after on a real dedup run.
- [ ] Live QA (my /inspect-orc): bounded O*NET build shows `concept-evidence-aggregated` ≈ distinct
      dedup-participating concepts (not ~2×pairs); `get-concept-evidence` spot-checks match a baseline.
- [ ] Ontology brick gate green; `s13-evidence-tier-1-test` stays green (or is updated with justification if
      it asserted the per-pair emission shape — it must still assert the PROJECTION result, not the event count).

## Handoff / prototype / tdd cadence

/prototype (fold-equivalence) → /tdd (red: 927k-shaped per-pair emission; green: once-per-concept, projection
identical) → I /inspect-orc: re-run the fold-equivalence myself on a different fixture, bounded live build,
`get-concept-evidence` diff vs baseline, event-count forensic. THE ORCHESTRATOR PAUSES HERE to review the
fold-equivalence test before the refactor lands (highest correctness surface).

## Disciplines (verbatim — a subagent MUST NOT skip)

- **Never assume. Chase to ROOT CAUSE.** No band-aids. **Prove fold-equivalence BEFORE refactoring** — if the
  final aggregate isn't a clean fold over `:existing`, the once-per-concept move is unsound; surface it.
- **TDD: red → green → refactor, one test at a time.** Test the `concept-evidence` PROJECTION RESULT through
  the public read/`get-concept-evidence` — never the event count/shape (that is what's changing).
- **Injected-capability seam pattern** where effects appear (clock/`now` — the aggregate carries `:computed-at`;
  inject it so the byte-identity assertion is stable).
- **Durable tests AND live QA** — the fold-equivalence test is durable; the bounded build + `get-concept-evidence`
  diff is the QA.
- **Behavior-preserving is the bar** — `concept-evidence` (and everything downstream of it) BYTE-IDENTICAL.
- **Report faithfully** — incl. any verdict type where the fold diverged.
- Commit-LOCAL only, never push. Poly gate + `:dev:test`. JVM hygiene. Key = env var. This issue file is local-only.
