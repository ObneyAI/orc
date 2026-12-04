# Entity scope & novelty — the builder must model and reconcile at the grain of real structure, not raw rows

## The story

The evolutionary ontology builder is a **general** tool: it takes a goal, a set
of sources, and discovers an entity model, extracts concepts, and reconciles
them into one accreting graph. The sources it is currently tested on
(institutional data, a crosswalk, an occupation catalog, wage tables,
earnings statistics) are a **test corpus**, not the thing being built. Every
finding and fix here must be general — no source names in code, no per-sheet
rules.

A live accretion run over the occupation-catalog source exposed a gap that is
**the same disease seen twice**. The earlier statistical-earnings source hit
it as row-grain over-minting (patched narrowly with declared-grain
observation modeling). This source hit it from a different angle: its
detail/junction containers — rows that are really *qualifiers of*,
*attributes of*, or *relationships between* a smaller set of goal entities —
were each minted as first-class entities. The run produced **44,949 concepts
where only ~3,969 were the meaningful entity type**; the other ~41k were
per-row detail concepts plus a tail of malformed-type artifacts. Reconcile
then could not absorb the resulting ~38k-concept delta within budget and
returned `:partial-reconcile`, and — because landing precedes reconcile —
those ~45k concepts physically persisted in the store while the manifest
correctly refused to mark the source complete.

Three read-only research tracks grounded the mechanism end to end. They
converge on one principle:

> **Cost — of modeling and of reconciliation — must scale with the real
> structure and genuine novelty of a source, never with its raw row count.**

This is the accretion corollary of the "one disease" framing in the
[scale-regroup dossier](../scale-regroup/README.md): an action whose cost
grows with the total graph / total rows rather than with the change actually
being processed. The scale-regroup wave fixed the whole-graph *read/re-block*
half (persisted blocking index, delta-scoped reconcile, declared grain,
landing gate). This dossier addresses the two halves it did not: **the
builder over-produces entities at the source** (nothing connects entity
minting to real structure or to the goal's entity scope), and **reconcile
still works every candidate pair in the delta neighborhood** (nothing makes
its cost track genuine novelty), plus a robustness gap (**nothing checks a
minted concept's type/URI is well-formed**) and an ordering hazard
(**landing before reconcile strands drafts on any reconcile failure**).

Related prior issue sets this builds on (do not duplicate — extend):
[`meaningful-multi-table-extraction/`](../meaningful-multi-table-extraction/),
[`onet-connectivity/`](../onet-connectivity/),
[`extraction-reliability/`](../extraction-reliability/),
[`delta-dedup/`](../delta-dedup/) (the scoped-but-unbuilt novelty-scaling
slices), and the deferred per-row ingestion streaming ("Slice 6") in the
scale PRD.

## The three defects (each with its own doc)

1. **[entity-subordination.md](entity-subordination.md)** — the builder has
   no signal, deterministic or model-facing, that distinguishes a standalone
   entity container from a container whose rows are *subordinate to* an entity
   defined elsewhere. The goal-aware ranker measures **relevance**, which is
   exactly the wrong axis (a subordinate detail container is *highly*
   relevant). The one structural fact that would separate them — whether a
   container's key appears as a foreign key inside another container — is
   **never computed**, and the Model node that could choose "edge, not node"
   or "coarse observation" is handed neither cardinality nor subordination.

2. **[reconcile-novelty.md](reconcile-novelty.md)** — delta-scoped reconcile
   generates and works up to the candidate-pair cap over the whole delta
   neighborhood, even though almost none of those pairs are genuine
   near-duplicates. There is no verdict memoization, no judge-on-write, no
   land-as-you-go batching. A large delta of *mostly-known* concepts pays the
   same tax as one of genuinely-novel concepts. Also documents the
   **land-before-reconcile ordering hazard** that strands physically-landed
   drafts when reconcile fails.

3. **[type-wellformedness.md](type-wellformedness.md)** — a concept's type is
   a free model-authored string that becomes its URI prefix, and **nothing
   validates it** (only membership-in-vocabulary and presence-of-`:uri`/`:label`
   are checked). Single-character and column-fragment types land and, via the
   identity guard, entrench as permanent fragmentation. A universal
   well-formedness guard belongs at the identity/landing chokepoint, which
   already has a quarantine channel.

## Incident evidence (grounding)

From the live run and direct store verification:

- Concepts physically created by the source's extraction: **44,949**
  (`:ontology/concept-created` events). Meaningful entity type: **3,969**
  (matches the ~3,850 expected for this catalog). Remainder ~41k: per-row
  detail concepts (18,554 + 8,358 + 7,244 + 4,201 across four detail
  containers) plus ~200 malformed-type artifacts (single-letter types;
  prefix-fragment types).
- Relationships created: **369,254**; embeddings: 38,906; equivalences:
  3,381.
- Reconcile result: `:partial-reconcile` / run reported `:budget-exhausted`
  (the competency-question loop's iteration cap, not a reconcile clock).
  Reconcile itself reported `:timeout` at the delegate ceiling.
- Log line proving the delta size and the cap hit:
  `W5 delta-candidate-pairs: total candidate-pair cap 2000000 reached over
  38346 delta concepts — bounded like lsh-candidate-pairs (recall trade-off
  surfaced)`.
- **Landing precedes reconcile**, so those ~45k concepts persisted in the
  store; the manifest correctly stayed at the two prior sources (the source
  was never marked complete). The store is therefore **condemned** for a
  clean proof — decision: discard and rebuild fresh once the fixes land.

## Settled decisions (grill outcomes)

The grill session resolved the agenda. Decisions, in the order taken:

1. **Subordination is a hybrid signal with a deterministic backstop.** A
   deterministic, domain-agnostic **reference signal** (measured cross-container
   key-value overlap — a foreign key) + cardinality is threaded to the Model as
   evidence; the Model chooses the treatment; a **subordination backstop** that
   binds on GRAIN refuses to let a proven-subordinate container mint at raw-row
   grain (the Model may still make nodes, but only by declaring a coarser
   observation grain or routing to an edge/vocabulary). Grounded: on the test
   corpus every over-minted detail container's key is a **100%** value-subset of
   an entity/vocabulary key set.

2. **Treatment is a deterministic proposal the Model refines.** FK structure
   proposes: two FKs → edge; FK + measure columns → observation; standalone
   referenced hierarchy → vocabulary; single FK + own detail → the Model's
   call. The Model refines (predicate name, grain-tuple, embed-fields) and may
   override with justification; the backstop's grain floor still holds.

3. **Role-aware selection, subordinates ride along, no new type-scope
   subsystem.** The selection count budget applies to entity/vocabulary
   containers; subordinate containers ride along with a selected parent (a
   cross-source parent resolves against the accreted graph). No separate
   entity-type-scope mechanism.

4. **Reconcile novelty-scaling: the landing architecture moves to now; the
   reconcile optimizations stay evidence-gated.** Land-as-you-go is built now;
   judge-on-write / verdict-fingerprint memoization / watermark-point-lookups
   remain staged until a measured delta warrants them.

5. **Landing becomes resolve-identity-then-commit in bounded windows
   (ADR-0005).** Identity resolves in memory against the persisted blocking
   index before anything commits; unifies the probe, the landing gate, and the
   reconcile cascade. Bounded windows cap the failure blast radius. Two
   load-bearing invariants: crash-consistency (retry after a mid-run failure →
   byte-identical final state) and chunk-invariance (chunked run → byte-identical
   to un-chunked). See [ADR-0005](../../../adr/0005-resolve-identity-then-commit-landing.md).

6. **Type/URI well-formedness guard, folded into identity resolution.**
   Structural predicate (min length ≥ 2; not equal to / not a trivial affix of
   a real source column-header; resolves to the model-spec vocabulary). A
   violator resolves no valid identity → quarantined and surfaced; a systemic
   malformed fraction fails the source loudly. No banned-word lists.

7. **Sequencing + store.** Modeling fix → landing rework → discard & rebuild
   the proof (the rebuild IS the proof; measure the real delta) → optimizations
   only if the measurement warrants. The condemned store's manifest is archived
   now; the fresh rebuild runs on the fixed code, nothing salvaged.

The PRD ([../../prd/entity-scope-and-novelty.md](../../prd/entity-scope-and-novelty.md))
carries these into slices.

## The grill agenda (settled above; retained for provenance)

1. **The entity-vs-subordinate decision.** Where does the deterministic
   structural signal live (cross-container key-overlap / foreign-key
   detection), what cardinality does the Model need threaded to it, and how
   does the builder gain an entity-*type* scope (today only rows are scoped)?
   How does a subordinate container get modeled — as edges, as coarse
   observations, or as a deduped controlled vocabulary — as an
   evidence-backed decision with a deterministic backstop, never a
   prompt-only nudge or a hardcoded rule?

2. **The novelty-scaling reconcile line.** Turn the scoped-but-unbuilt slices
   (judge-on-write, verdict fingerprint memoization, watermark/point-lookups,
   streamed land-as-you-go) into a decided build order; settle which ride this
   wave and which stay parked. What is the general invariant — "reconcile
   cost tracks genuine novelty, not delta row count" — and how is it tested
   (a parity/counter oracle, like the streaming slices)?

3. **Type/URI well-formedness.** Ratify the universal guard at the
   identity/landing chokepoint (min length, not-a-column-affix,
   resolves-to-vocabulary), routing violators to the existing quarantine;
   make the per-container vocabulary enforcement universal so the
   binding-bypass path can't leak.

4. **Land-before-reconcile.** Fix the ordering hazard so a reconcile failure
   never strands physically-landed drafts — reconcile-before-commit, or
   land-as-you-go with per-window commits, or gate the manifest+visibility on
   reconcile success. Decide which, generally.

5. **Sequencing and the store.** This wave vs. the parked initiatives
   (self-improving split, docs overhaul, comparison work). Confirm
   discard-and-rebuild for the condemned store, and the order in which the
   fixes land before the proof re-runs.

## Disciplines (verbatim — apply to every slice this produces)

- Never assume. Chase every bug to its ROOT CAUSE. No band-aids, no
  "probably." Reproduce → minimize → fix the actual cause. Rule out the
  harness itself.
- TDD for real logic: red → green → refactor, one test at a time. Test
  behavior through public interfaces so tests survive refactors.
- Injected-capability seam pattern: keep logic pure; inject effects as
  capabilities that default to the real impl and are faked in tests.
- Durable tests AND live QA: a passing unit test is necessary, not
  sufficient — the live accretion run is the real QA.
- Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY
  verify it. Never trust a subagent's "done / all green."
- No hardcoded phrase lists, no per-source rules. Trust the model where
  judgment is needed; use deterministic structure (stats, key-overlap,
  Malli) where a backstop is needed. Retrieval-facing text stays
  self-contained.
- Report faithfully — including mis-steps and anything unverified.
