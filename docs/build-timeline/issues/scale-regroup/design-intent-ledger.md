# The evolutionary builder — design intent, decisions ledger, tensions

Reconstructed from the canonical docs (`docs/ORC-PRINCIPLES.md`,
`docs/EVOLUTIONARY-PIPELINE.md`) and the binding decision record in
`docs/build-timeline/` (PRDs, ADRs, grill sessions, per-slice handoffs).
Every claim carries a citation. This exists so the redesign checks each
proposed fix against what was already decided and WHY.

## 1. The intent — what the builder is supposed to be

### 1.1 The substrate is the product
"A general-purpose evolutionary ontology/taxonomy builder: take *any* source
(CSV, SQL, Excel, text, RDF) … discover / learn / maintain / access
knowledge over time. The substrate IS the product; the self-improving loop
and BRYC are applications of it"
(`prd/2026-06-17-general-purpose-evolutionary-ontology-builder.md`
§Problem Statement). Nothing hardcoded per domain; every domain value
discovered at runtime (`prd/cross-source-identity-spine.md` §Framing).

### 1.2 Accretion, maintain-native
One source at a time into one persistent graph; greenfield and maintain are
the SAME pipeline from two starting states; an existing entity
reconciles-not-duplicates; the class layer evolves; the CQ loop re-gates the
UPDATED graph (`EVOLUTIONARY-PIPELINE.md` §Greenfield or maintain, §The
accretion mode). A source counts as done only when reconcile succeeded; the
store survives every exit path.

### 1.3 Identity — prevent-at-source, three layers
1. Canonical URIs minted deterministically from (entity-type +
   uri-keying-field values) — never trust the author's free `:uri`
   (`handoff-plan/GC-1-canonical-uri-minting-handoff.md`).
2. One shared discovered vocabulary synthesized from all profiles before
   any per-source modeling — canonical types + keys drawn from REAL columns
   (`handoff-plan/GC-6-shared-discovered-vocabulary-handoff.md`).
3. A deterministic linking-key spine keyed on identity VALUES, not the
   model's carrier shape (`prd/cross-source-identity-spine.md` §The design).
The resolve-after-the-fact label-cosine approach is explicitly REJECTED
(`GC-6` handoff §Do NOT touch).

### 1.4 Verification — check-before-mint, cascade, CQ gate as objective
- The reconcile probe INFORMS the mint decision, evidence-grounded
  (`handoff-plan/2026-06-22-eb5-reconcile-subbehavior-handoff.md`
  §DEEPENING 1). LLM budget defaults to 0; ambiguity surfaces as
  requires-review, never a silent merge (`EVOLUTIONARY-PIPELINE.md`
  §Reconcile).
- The dedup cascade is tiered cheapest-first with hard KEEP-guards FIRST:
  "differ in any number, negation, or entity → KEEP"
  (`issues/ontology-rebuild/S12-dedup-cascade.md`).
- The CQ gate is the LOOP'S OBJECTIVE, not a terminal report; `:unknown` is
  first-class; empty question set = failure; honest termination over false
  green (`ORC-PRINCIPLES.md` §5; `EVOLUTIONARY-PIPELINE.md` §The
  CQ-objective loop).

### 1.5 Grain — the locked doctrine
- Default is FLAT modeling; a pairing between two entities is an EDGE,
  never a node (`EVOLUTIONARY-PIPELINE.md` §Model).
- **The discriminator: reify measures as a node iff they are qualified by
  MORE THAN ONE subject dimension; otherwise they are data-property
  attributes of the single entity**
  (`grill-sessions/wide-stats-observation-modeling.md` §The resolving
  insight; standards-grounded: Kimball, W3C RDF Data Cube, n-ary
  relations). Occupation skill ratings → flat attributes. Earnings
  qualified by program × cohort × geography × industry → a reified
  Observation node per grain-tuple, with entity-dimensions RESOLVED TO
  EXISTING ENTITIES and measures as literals.
- Comprehensiveness lives in the AGGREGATING TRANSFORM (one node carrying a
  ranked top-N attribute array), not in raw row count; occurrence-merge
  unions the same key's attributes into ONE node
  (`prd/meaningful-multi-table-extraction.md` §User Stories 5-7).
- **The decision locus: the Model LLM decides entity vs attribute vs
  observation, front-loaded with a graph-context preview + the grain
  principle. The deterministic layer never mutates the model-spec — it
  provides context and MEASURES/validates**
  (`grill-sessions/wide-stats-observation-modeling.md` §Q2). The recorded
  cautionary tale: a post-model deterministic grain-repair guardrail
  regressed clean sources and was removed — enforcement overreach is a
  known failure mode.

### 1.6 The model discovers, the skeleton orchestrates
LLMs decide the entity model, author transforms, judge questions; the
deterministic spine owns contracts, budgets, and the exit gate, and "never
lets a failure dress itself up as a success" (`EVOLUTIONARY-PIPELINE.md`
§opening; `ORC-PRINCIPLES.md` §1, 2, 6). Extraction is
comprehensive-by-transform: the model authors a sample-validated transform;
the skeleton streams the FULL source through it.

## 2. Decisions ledger (abbreviated — the binding record lives in the cited docs)

| Decision | Why | Where |
|---|---|---|
| Canonical URI minting (deterministic post-step) | free-form URIs fragmented identical programs | `handoff-plan/GC-1-…` |
| Shared discovered vocabulary before per-source modeling | per-source type naming fragmented the graph (37 proven pairs) | `handoff-plan/GC-6-…` |
| Linking-key spine keyed on VALUES | LLM structural non-determinism is the adversary | `prd/cross-source-identity-spine.md` |
| Probe informs (never blocks); LLM budget 0; requires-review over silent merge | identity errors are unrecoverable | `handoff-plan/…eb5…`; `EVOLUTIONARY-PIPELINE.md` §Reconcile |
| Cascade: KEEP-guards first; equivalence kinds; sub-quadratic blocking | correctness + cost discipline | `issues/ontology-rebuild/S12-dedup-cascade.md` |
| Idempotent landing (re-land = reconcile, not duplicate) | maintenance must be re-run-safe | maintain-series; `ms4_relationship_idempotency_test.clj` |
| Reify-iff-multi-dimension; deterministic layer measures, never mutates | the removed grain-repair guardrail regressed clean sources | `grill-sessions/wide-stats-observation-modeling.md` |
| Shape-classify then LLM relevance-rank (never identity); model-authored aggregating transform; occurrence-merge; flat top-N | blind first-N selection extracted junction noise; per-row transforms fragmented | `prd/meaningful-multi-table-extraction.md` |
| Graph-context preview into the Model (bounded digest, reuses the orientation-card renderer) | the Model must decide against the graph so far, not blind | `issues/graph-grounded-modeling/GM-1-…`; `issues/ontology-rebuild/S20-…` |
| Stream + field-project heavy attributes on whole-graph passes; then uncap keep-everything by default (caps opt-in AND surfaced) | whole-map materialization OOM'd; drop-nothing is the product stance | streaming-slice handoffs (`handoff-plan/STREAM-…`) |
| Probe caps: 2000 drafts + 10-min wall clock, honestly surfaced | unbounded probing never finishes at scale | `handoff-plan/GC-7-…` |
| Mention-log re-derived view (order-independent correction) — ACCEPTED, not yet built | monotone re-derivation over an append-only fact log is the only convergent correction model | `docs/adr/0001-mention-log-rederived-view.md` |
| Both-builders-from-raw comparison; the new builder's acceptance run is the incremental accretion itself | apples-to-apples; maintain-at-scale is the acceptance vehicle | `live-verify/BRYC-COMPARISON-RUN-DESIGN.md` |

## 3. Scale philosophy already on record

- "Stream everywhere, drop nothing": whole-graph passes stream and
  field-project; uncapping lands on bounded infrastructure; any cap that
  fires is VISIBLE (`handoff-plan/STREAM-SLICE7-…` §Honesty). Proven at the
  validated bounded scale; the full-scale artifact is explicitly flagged a
  separate follow-up.
- The delta reframe: "Whole-graph re-judging is not what dedup requires —
  it is a leftover of the batch-rebuild heritage… Dedup is a MATERIALIZED
  VIEW over the graph; views are maintained incrementally." Three designed
  layers, all ingredients present: persist the LSH blocking index as a read
  model (new-fact cost = O(bucket)); judge-on-write + scheduled sweep (cost
  tracks CHANGE RATE; the sweep catches transitive merges); fingerprint-
  memoized evidence (skip unchanged pairs) (`issues/delta-dedup/README.md`).
- Bounded orientation, never dumps: the orientation card is the graph's
  document-preview equivalent (cached, reindex-refreshed); every source
  tool samples; every budget is honest
  (`issues/ontology-rebuild/S20-…`; `EVOLUTIONARY-PIPELINE.md` §Survey).
- The tick-delivery event scan was the same O(store) disease on the hot
  path, fixed with an id-order cursor
  (`issues/survey-hang-root-cause.md`).

## 4. Tensions the redesign must resolve (not paper over)

- **T1 Keep-everything vs bounded verification.** Drop-nothing (uncapped
  lists, full coverage) pulls against every bounded budget (probe cap 2000,
  wall clocks, pair caps). The store poisoning is T1's failure mode
  realized: extraction was comprehensive, verification was bounded, and
  landing had no gate between them. The delta-scoped line is the documented
  structural resolution — verification cost must track change rate so
  comprehensiveness doesn't outrun it.
- **T2 Comprehensiveness vs grain discipline.** Resolved on record by
  moving comprehensiveness into aggregation (top-N arrays on one node) —
  but uncapping re-opened unbounded per-key lists, and the
  element-node-vs-flat-attribute boundary remains live.
- **T3 Model freedom vs deterministic enforcement.** The recorded
  resolution: the Model owns relevance and grain (wrong ≠ fragmenting);
  the deterministic layer owns identity (wrong = fragmenting). Enforcement
  is gate + re-ask, never spec mutation.
- **T4 Maintain-native intent vs batch-rebuild machinery.** The inventory
  (`whole-graph-inventory.md`) is this tension made concrete: the pipeline
  is declared maintain-native but its verification and indexing machinery
  re-pays the whole graph per change.
- **T5 Order-independence is partial.** The context-preview layer fixes
  entity-defining-sources-first orderings; true order-independence is the
  accepted-but-unbuilt mention-log re-architecture. Source ordering
  (spine-then-enrich) is the documented workaround.
- **T6 Done-ness vs bounded budgets.** The manifest advances only on
  reconcile success, but bounded budgets can prevent a large source from
  EVER succeeding — surfacing the problem honestly without solving it.
- **T7 The one sanctioned heavy node meets the scale ceiling.** Survey is
  the only repl-researcher by design; it is also where the largest store
  met the first stall. Not a contradiction — a stress point to keep
  instrumented.
