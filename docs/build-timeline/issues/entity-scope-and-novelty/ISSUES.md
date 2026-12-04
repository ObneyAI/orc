# Issues — Entity scope & novelty (tracer-bullet slices)

> Local. Not committed. Each slice is a vertical tracer bullet: red→green→
> refactor, behavior through public interfaces, live QA, then /inspect-orc
> before it is trusted. Handoffs are crafted per-slice from the REAL produced
> API of the blocker (never pre-written against a guessed signature). The
> disciplines block at the bottom is embedded VERBATIM into every per-slice
> handoff.

## Dependency graph

```
A1 (reference signal) ──┬──> A2 (backstop + treatment proposal)
                        └──> A3 (role-aware selection + ride-along)
A1,A2,A3 ──> B1 (resolve-identity-then-commit core)  [/prototype first]
B1 ──┬──> B2 (bounded windows + resume)
     └──> B3 (well-formedness guard)
A+B (landed & inspected) ──> C (discard & rebuild proof; MEASURE delta)
C's measured delta ──> [staged optimizations, only if warranted]
```

## SL-A1 — Reference signal (deterministic, domain-agnostic)
**What:** compute, at the seam where every container's stats + the goal + the
CQs are in scope (`central_evolver.clj` `delegate-select-containers!`), a
cross-container **reference signal** per container: does its key column (or any
column) have a high-fraction value-overlap with another container's entity key?
Also surface **cardinality** (row-count, key distinct-ratio) and a **role**
(entity / subordinate / vocabulary). First carry forward the per-container
`:row-count` / `:stats` / `:header` that `selected-entry`
(`container_select.clj:296-301`) currently drops.
**Acceptance:** on a fixture of two containers with a known FK, the signal
reports subordinate + the correct parent; on two unrelated containers, no
subordination. Overlap is a general statistical fraction (same family as the
classifier's distinct-ratio), NOT a tuned per-source constant. A counter proves
no whole-graph scan is introduced (the analysis is over the source's containers
+ point lookups against the accreted graph for cross-source parents).
**Dep:** none. **/prototype:** not needed (overlap empirically grounded at 100%
on the corpus). **Handoff:** write now.

## SL-A2 — Subordination backstop (grain floor) + treatment proposal
**What:** thread A1's signal + cardinality into the Model node's inputs
(`model_subbehavior.clj`); derive the deterministic **treatment proposal** from
FK structure (2 FKs→edge; FK+measure cols→observation; standalone-referenced→
vocabulary; 1 FK+detail→Model's call); enforce the **backstop** — a
proven-subordinate container may not mint at raw-row grain (the Model may make
nodes only via a coarser observation grain-tuple or an edge/vocabulary).
**Acceptance:** the grain-floor invariant — a subordinate-container fixture
emits zero raw-row-grain concepts, regardless of what treatment the Model
picks; the Model can still override the *treatment* with justification but not
the grain floor. No hardcoded thresholds on volume.
**Dep:** A1's real signal shape. **/prototype:** no. **Handoff:** craft AFTER
A1 lands + is inspected.

## SL-A3 — Role-aware selection + ride-along
**What:** make selection role-aware (`container_select.clj` / the select seam):
the count budget applies to entity/vocabulary containers; subordinate
containers ride along with a selected parent — a cross-source parent resolves
against the accreted graph, not just the current source.
**Acceptance:** an entity container never crowded out of the budget by
subordinate containers; a subordinate container whose parent is in a PRIOR
source still rides along (resolved against the graph); a subordinate container
with no selected/known parent is handled explicitly (surfaced, not silently
dropped).
**Dep:** A1. **/prototype:** no. **Handoff:** craft after A1 (+ coordinate with
A2 if they share the signal plumbing).

## SL-B1 — Resolve-identity-then-commit core (ADR-0005)
**What:** rework the dedup cascade so a draft's identity resolves IN MEMORY
against the persisted blocking index (and the other drafts in scope) BEFORE any
landing event is emitted — replacing land-then-reconcile. The cascade must
compare an in-memory draft against a landed concept (point lookup), not two
projection-resident concepts.
**Acceptance:** nothing un-reconciled is ever visible; a draft that merges into
an existing concept emits no duplicate; identity resolution reuses the existing
prefilter tiers + T-identity guard unchanged in verdict semantics.
**Dep:** A1–A3 landed (so B1 exercises correct draft volumes). **/prototype:
YES** — a throwaway that proves in-memory-draft-vs-landed-concept reconcile
against the blocking index works and is byte-faithful to today's verdicts,
BEFORE the full rework. **Handoff:** craft after A3 + the prototype.

## SL-B2 — Bounded windows + resume
**What:** process a source's drafts in bounded windows (chunked, respecting
container boundaries; window size honors the candidate-pair cap as its floor);
each window resolves-identity-then-commits atomically and updates the blocking
index before the next window; a failure resumes from the last committed window.
**Acceptance:** **crash-consistency** (fail after window K → retry resumes at
K+1 → byte-identical final state) and **chunk-invariance** (chunked ==
un-chunked final state) as the load-bearing tests. Both proven on a fixture,
then live.
**Dep:** B1. **/prototype:** no (B1's prototype covers the risk). **Handoff:**
craft after B1.

## SL-B3 — Well-formedness guard
**What:** inside identity resolution, a structural predicate on the normalized
type/URI-prefix — min length ≥ 2; not equal to / not a trivial affix of a real
source column-header; resolves to the model-spec vocabulary. Violator resolves
no valid identity → quarantined + surfaced in provenance; a systemic malformed
FRACTION fails the source loudly.
**Acceptance:** single-letter / column-fragment types never persist and are
counted+sampled; a high malformed fraction fails the source; predicate contains
no banned-word list (grep-checkable). Make the vocabulary-resolution check
UNIVERSAL (the single-container binding-bypass path can't leak).
**Dep:** B1. **/prototype:** no. **Handoff:** craft after B1.

## SL-C — Discard & rebuild the proof
**What:** archive the condemned store's manifest; rebuild fresh over the five
sources on the fixed code; **MEASURE the real onet delta** and the landed graph
at declared grain; emit the ACCRETION-COMPLETE readout + full graph-stats.
**Acceptance:** onet lands at a correct, bounded grain (occupations as the
bridge; detail containers as edges/observations/vocabulary or dropped by
relevance), no wrong merges, no hang, manifest advances through all five; the
measured delta decides whether any staged optimization is warranted.
**Dep:** A+B landed & inspected. **/prototype:** no. **Handoff:** craft after B.

## Disciplines (embedded VERBATIM into every per-slice handoff)
- Never assume. Chase every bug to its ROOT CAUSE. No band-aids, no "probably,"
  no jumping to conclusions. Reproduce → minimize → fix the actual cause. Rule
  out the harness itself.
- TDD for real logic: red → green → refactor, one test at a time. Vertical
  tracer-bullet slices, never horizontal. Test behavior through public
  interfaces so tests survive refactors.
- Injected-capability seam pattern: keep logic pure; inject effects as
  capabilities that default to the real impl and are faked in tests.
- Durable tests AND live QA: a passing unit test is necessary, not sufficient —
  drive the real accretion path before declaring done.
- Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY
  verify it (run /inspect-orc). Never trust a subagent's "done / all green."
- No hardcoded phrase lists, no per-source rules, no tuned per-corpus
  constants. Deterministic mechanisms use measured structure (stats, key
  overlap, Malli); judgment stays with the model. Grep-check for source names.
- Report faithfully — including mis-steps and anything unverified. Commit only
  when asked.
