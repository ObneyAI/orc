# 5. Resolve-identity-then-commit landing, in bounded windows

Status: Accepted

## Context

The accretion pipeline lands a source's concept drafts in one shot
(`compile-discovery-source!`), then runs the entity-reconcile dedup cascade
over the whole source's landing-delta *after* the events are already durable.
Two structural problems follow:

1. **A reconcile failure strands physically-landed drafts.** Landing precedes
   reconcile, so any reconcile failure (timeout, budget, error) leaves the
   source's concepts in the store un-reconciled while the manifest correctly
   refuses to mark the source complete — a dirty, un-deduplicated state, and a
   naive retry re-runs the whole survey→model→extract→land pipeline. This is
   the store-dirtying hazard observed when a source's reconcile could not
   absorb its delta within budget.

2. **Reconcile cost and blast radius are unbounded in the source's size.** The
   whole delta reconciles in one cascade; a large delta generates candidate
   pairs up to the cap and works them all, and a failure loses the entire
   source's progress rather than one bounded unit.

Separately, identity is currently decided across *three* disjoint steps: a
check-before-mint **probe** (a signal only), a **landing gate** (which asserts
a source may not land more drafts than the identity machinery verified), and
the **post-landing reconcile cascade** (which actually resolves merges). The
probe and gate both reach toward "resolve identity before committing," but the
architecture commits first and resolves after.

Alternatives considered:

- **Land-then-reconcile, made resumable + idempotent.** Keep the current
  ordering; make a retry resume at reconcile instead of re-landing, and make
  landing idempotent. Smaller change, and it removes the double-land and
  permanent-stranding hazards. But it leaves un-reconciled concepts visible
  between a failure and its retry, and it preserves the awkward probe / gate /
  cascade split rather than resolving it. It is a correctness *mitigation*, not
  the target architecture.

- **Land-as-you-go, land-then-reconcile per window.** Bound the unit of work
  and the failure blast radius by windowing, but still land each window before
  reconciling it. Bounds the damage, but a window's drafts are still briefly
  visible un-reconciled, and the probe/gate/cascade split remains.

## Decision

Landing resolves identity **before** anything persists, in **bounded
windows**.

- A source's drafts are processed in bounded windows (chunked, respecting
  container boundaries; window size honors the existing candidate-pair cap as
  its hard floor), not one all-at-once landing.
- Within a window, each draft's identity is **resolved in memory** — blocked
  against the persisted blocking index (which reflects the whole accreted graph
  plus every prior committed window) and against the other drafts in the
  window — and either merges into an existing concept or mints new. Only the
  resolved result is committed, atomically, and the blocking index is updated
  at commit so the next window sees it.
- This **unifies** the check-before-mint probe, the landing gate, and the
  reconcile cascade into one step: *resolve identity, then commit.* Nothing
  un-reconciled is ever visible, even transiently.

Two invariants are load-bearing and must be proven by test:

1. **Crash-consistency:** a run that fails after window *K* and is retried
   resumes at *K+1* and reaches final state byte-identical to a run that never
   failed — no duplicates, no orphans, no lost merges.
2. **Chunk-invariance:** a run split into windows produces final graph state
   byte-identical to an un-chunked run over the same drafts — dedup is complete
   across window boundaries.

This is the correct end-state, deliberately chosen over the smaller
mitigations above; it is the larger rework because the dedup cascade must
compare an in-memory draft against landed concepts rather than reading both
from the projection.

## Consequences

- **Positive:** a partial failure never leaves the graph in a wrong or dirty
  state, even transiently; failure blast radius is one bounded window; the
  source resumes from the last committed window instead of re-running from
  scratch; reconcile becomes robust to a legitimately large source; and the
  probe/gate/cascade split collapses into one coherent identity-resolution
  step. The persisted blocking index (already built) is the primitive this
  relies on, so it composes with the delta-scoped reconcile work rather than
  replacing it.

- **Negative / cost:** the dedup cascade's input model changes — it must resolve
  a mixed pair (an in-memory draft vs a landed concept) rather than two
  projection-resident concepts; this is the largest single piece of the
  entity-scope-and-novelty wave. Per-window reconcile optimizations
  (judge-on-write, verdict-fingerprint memoization, watermark/point-lookups)
  remain evidence-gated follow-ons — this ADR bounds and orders the work; it
  does not by itself make each window's reconcile cheap.

- **Relation to prior ADRs:** extends the declared-observation-grain and
  landing-gate work (the gate's intent — "never land more than identity
  verified" — is now the architecture, not a post-hoc check). Supersedes the
  land-then-reconcile ordering that ADR-0004's postmortem and the scale-regroup
  dossier documented as the store-dirtying hazard.
