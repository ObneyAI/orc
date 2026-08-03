# ADR 0004 — Surgical truncation of a poisoned event window over append-only purity

**Status:** WITHDRAWN — the premise (a single clean time cutoff) was false; the
clean baseline is produced by a fresh post-fix rebuild instead. See the
Postmortem below.
**Context doc:** [`../build-timeline/grill-sessions/scale-regroup-grill.md`](../build-timeline/grill-sessions/scale-regroup-grill.md); evidence: [`../build-timeline/issues/scale-regroup/incident-mechanics.md`](../build-timeline/issues/scale-regroup/incident-mechanics.md)

## Postmortem — why this was withdrawn during execution

The decision assumed the poison occupied a single trailing time window
(everything at/after `2026-07-22T18:20`). Executing the truncation surfaced
the real history: the deliverable ontology-id had been accreted into over ~9
days across many runs, and the row-grain poison landed in **at least two
batches** — a ~43k-event landing at 17:24–17:58 AND the 18:20+ batch — while
the clean 4-segment outcomes were being written in the SAME 17:24–17:58
window (both end at 17:58:56). Clean and poison are **interleaved in time**,
so no time cutoff separates them: deleting the 18:20+ window left the oid
projecting to 82,037 concepts (target 38,254), and deleting the earlier
window would take clean data with it. The "graph BEFORE 38254" that earlier
runs printed was a stale projection-cache reading, not the true event-log
projection.

**Resolution:** abandon surgical restoration of the polluted log. The
poison is preserved as the focused regression fixture (see Decision below,
which DID complete). The clean 38,254 baseline is produced by a fresh
rebuild of all five sources through the FIXED extraction/reconcile code
(the fix wave's proof run) — which is both the reliable clean baseline and
the wave's end-to-end validation, at no extra cost since that rebuild is the
project's actual deliverable. The 56 GB polluted store is discarded.

## Context

Two pipeline runs landed a mis-grained statistical source into the accretion
store: 8.36M events / 13.2 GB of row-grain concepts, wrong same-as merges,
and their evidence cascade — 52% of all concept-created events in the store.
Event sourcing's ideal correction is compensating (retraction) events, but
compensating 8.36M events is impractical, leaves the store at 56 GB, and the
graph's own correction model (ADR-0001's monotone re-derivation) is accepted
but not yet built.

## Decision

Restore the store by **deleting every event at/after the poison window's
start** (a clean cutoff exists: the last good event precedes the first
poisoned run), resetting the tenant watermark to the last clean event,
wiping the derived projection cache (rebuilt from the truncated log), and
VACUUM/ANALYZE.

The poison is preserved as a **focused regression fixture**, not a
byte-for-byte copy: a coherent real slice (one institution's ~2,700 row-grain
outcome concepts and the ~38,600 wrong cohort-year equivalences among them)
exported to a small standalone store before deletion. This was forced by disk
headroom — a full 56 GB copy plus the VACUUM's transient rewrite exceeded the
volume's free space — and it serves the tests better: the landing-gate and
identity-guard slices assert against the exact merges and over-landing that
occurred, from a ~90 MB fixture rather than a 56 GB haystack. The fixture
lives at a reboot-durable path outside the volatile temp store.

## Alternatives considered

- **Compensating events** — the append-only-pure path; rejected as
  impractical at this volume and useless for store size, with no built
  re-derivation machinery to interpret retractions yet.
- **Rebuild from scratch** — hours of LLM cost to reconstruct four
  cleanly-landed sources that are already correct in the log.
- **Accept the pollution** — rejected: poisons every downstream proof and
  comparison.

## Consequences

This is a one-time, evidence-bounded exception, not a precedent: the window
contained ONLY the two failed runs' output (verified — nothing else wrote in
it). The durable prevention is the landing gate; the durable correction
model remains ADR-0001's re-derived view.
