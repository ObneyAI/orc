# PRD — Entity scope & novelty: model and reconcile at the grain of real structure

> Local planning doc. Not staged for commit, not published to any external
> tracker. Grounded in the dossier
> [`../issues/entity-scope-and-novelty/`](../issues/entity-scope-and-novelty/),
> [ADR-0005](../../adr/0005-resolve-identity-then-commit-landing.md), and the
> CONTEXT.md glossary terms added during the grill.

## Problem

The general evolutionary ontology builder over-produces concepts when a source
contains high-cardinality **subordinate** containers (rows that are attributes
of / relationships between / a controlled vocabulary for a smaller set of goal
entities), and its landing architecture strands drafts when reconcile cannot
absorb the resulting delta. A live accretion run over the occupation-catalog
test source minted 44,949 concepts where only ~3,969 were the meaningful
entity type; reconcile timed out on the ~38k delta; and because landing
precedes reconcile, ~45k concepts physically persisted while the source was
never marked complete. The fix must be **general** — no source names, no
per-sheet rules; the test corpus is incidental.

## Goal & non-goals

**Goal:** the builder models a source at the grain of its real structure
(entities vs. subordinate detail), and lands/reconciles at the grain of genuine
novelty, such that (a) a subordinate container never mints at raw-row grain,
(b) a partial failure never leaves the graph wrong or dirty even transiently,
and (c) the five-source accretion proof completes with a correct, connected
graph at declared grain.

**Non-goals (this wave):** the reconcile per-window *optimizations*
(judge-on-write, verdict-fingerprint memoization, watermark/point-lookups) —
evidence-gated, built only if the rebuild's measured delta warrants; the
self-improving-system split; the docs overhaul; the comparison work.

## The settled design (grill outcomes)

1. **Reference signal + subordination backstop (grain floor).** A deterministic
   cross-container key-value-overlap measure identifies a container whose key
   (or a column) is a foreign key into another container's entity key. Threaded
   to the Model as evidence alongside cardinality. The Model chooses treatment;
   a deterministic backstop refuses to let a proven-subordinate container mint
   at raw-row grain. See CONTEXT: *Subordinate container*, *Reference signal*,
   *Subordination backstop*.

2. **Treatment proposal.** FK structure proposes edge / observation /
   vocabulary / subordinate; the Model refines and may override with
   justification; the grain floor holds regardless. See CONTEXT: *Treatment
   proposal*.

3. **Role-aware selection + ride-along.** The selection count budget applies to
   entity/vocabulary containers; subordinate containers ride along with a
   selected parent (cross-source parent resolves against the accreted graph).
   See CONTEXT: *Role-aware selection*, *Ride-along*.

4. **Resolve-identity-then-commit landing, in bounded windows** (ADR-0005).
   Identity resolves in memory against the persisted blocking index before
   anything commits; unifies the probe, the landing gate, and the reconcile
   cascade; bounded windows cap the failure blast radius. See CONTEXT:
   *Land-as-you-go*, *Resolve-identity-then-commit*.

5. **Well-formedness guard** folded into identity resolution. Structural
   predicate; violators quarantined and surfaced; systemic malformed fraction
   fails the source loudly. See CONTEXT: *Well-formedness guard*.

## Load-bearing invariants (proven by test, not asserted)

- **Grain floor:** a container whose reference signal proves subordinate emits
  zero raw-row-grain concepts — verified on a fixture with a known FK.
- **Crash-consistency:** a run that fails after window *K*, retried, resumes at
  *K+1* and reaches byte-identical final state — no duplicates, orphans, or
  lost merges.
- **Chunk-invariance:** a chunked run produces byte-identical final graph state
  to an un-chunked run over the same drafts (dedup complete across window
  boundaries).
- **Well-formedness:** a malformed type/URI never persists; it is quarantined
  and counted; a systemic fraction fails the source loudly.
- **Generality:** every mechanism is driven by measured structure or the goal —
  no source names, no per-sheet constants, no banned-word lists (grep-checkable
  in review).

## Slices (tracer bullets — see the issues set for full briefs)

Vertical slices, each red→green→refactor with live QA, ordered by dependency:

- **SL-A1 — Reference signal.** Deterministic cross-container FK/overlap +
  cardinality + role, computed where all containers + goal are in scope; carry
  the currently-dropped per-container stats forward. *No upstream dep.*
- **SL-A2 — Subordination backstop + treatment proposal.** Thread the signal to
  the Model; deterministic grain-floor refusal + FK-structure treatment
  proposal. *Dep: A1's real signal shape.*
- **SL-A3 — Role-aware selection + ride-along.** Budget on entity/vocab
  containers; subordinate ride-along incl. cross-source parent. *Dep: A1.*
- **SL-B1 — Resolve-identity-then-commit core.** Rework the cascade to resolve
  an in-memory draft against the persisted blocking index before commit.
  **/prototype first** (highest uncertainty). *Dep: A1–A3 landed so B1 exercises
  correct draft volumes.*
- **SL-B2 — Bounded windows + resume.** Windowing + crash-consistency +
  chunk-invariance. *Dep: B1.*
- **SL-B3 — Well-formedness guard.** Predicate + quarantine + systemic-fail,
  inside identity resolution. *Dep: B1.*
- **SL-C — Discard & rebuild proof.** Archive condemned manifest; rebuild fresh
  over five sources on fixed code; **measure real delta**; ACCRETION readout +
  graph-stats. *Dep: A+B landed & inspected.*
- **Staged (not built now):** reconcile optimizations — gated on SL-C's measured
  delta.

## Cadence & disciplines

- **/handoff cadence:** write the A1 brief in full now (no upstream dep). Each
  downstream slice's handoff is crafted **after** its blocker lands and is
  inspected, from the real produced API — never pre-written against a guessed
  signature.
- **/prototype ahead:** SL-B1 gets a throwaway prototype (in-memory-draft vs
  landed-concept reconcile against the blocking index) before the full rework;
  SL-A1's overlap computation is already empirically grounded (100% on the
  corpus) so it needs no prototype.
- **/inspect-orc after every dispatched slice:** re-run the proof, re-read the
  code, try to break the invariants, root-cause any crack, report faithfully —
  before the slice is trusted or the next handoff is crafted.
- **Disciplines embedded verbatim** in every issue's brief (see the issues set).
- **Commit/deploy only when asked.** Everything local.
