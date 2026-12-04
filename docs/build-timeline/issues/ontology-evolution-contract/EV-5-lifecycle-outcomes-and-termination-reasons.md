# EV-5 — Lifecycle and termination arc

**Type:** AFK
**Blocked by:** EV-4, landed and independently inspected.

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium), specifically the Evolution lifecycle,
outcome, stage, and Termination-reason enums plus their terminal rule chains.

## Ratified decomposition

The original issue mixed terminal mechanics that are implementable after EV-4 with exit classifications whose
facts do not exist until later slices. The lifecycle grill split it at those producer seams:

- [EV-5A — linked terminal foundation](EV-5A-linked-terminal-foundation.md) implements the Terminal account,
  running cancellation, durable timeout, crash reconciliation, race behavior, and the complete stage enum.
- [EV-5B — projection-derived exit gate](EV-5B-projection-derived-exit-gate.md) waits for real CQ and Source-pass
  producers, then classifies exhausted questions, unreconciled Sources, and missing mandatory stages.
- EV-8 owns Review-case waiting and the `review_required` Termination reason. A terminal ORC blocked attempt is
  reconciled to an immutable terminal Evolution account; it is not presented as resumable or cancellable work.
- EV-11 retains confirmed-fragmentation precedence and successful whole-gate completion.

No public API accepts caller-selected lifecycle, Run outcome, Termination reason, or Failed stage. Missing-stage
failure moved to EV-5B rather than introducing an early gate whose precedence differs from the complete exit gate.

The obligation lists, acceptance criteria, propagation gates, handoffs, and inspection ownership now live in those
two tracer-bullet issues. This umbrella is not dispatched.
