# Defect 2 — reconcile cost scales with delta row-count, not genuine novelty; and landing precedes reconcile

## The accretion reconcile path (cited)

`reconcile-drafts!` (`reconcile_subbehavior.clj:583`) is a four-step `:code`
leaf, in this order:

1. **PROBE** (`:641`) — `check-before-mint-probe` over every draft, unbounded
   by default (the landing gate's probe-to-completion).
2. **GATE** (`:660-667`) — if any non-exact draft reached landing unprobed,
   fail loudly and skip 2–4.
3. **LAND** (`:688`) — `compile-discovery-source!` emits every
   create-concept / create-relationship event **in one shot for the whole
   source's draft set**.
4. **ENTITY-RECONCILE** (`:710`) — `dt/reconcile-graph!` with
   `:delta-uris landing-delta`.

**The `landing-delta` (`:703-705`) is read back from the projection AFTER LAND
has already emitted its events** — it is `(current URIs) − (pre-existing
URIs)`. The observed "over 38346 delta concepts" is that count. This proves
**LAND completed and the concepts physically persisted before the expensive
reconcile step ran.** "Landed nothing" is a *manifest*-level statement (the
source was never marked complete because reconcile returned non-`:success`),
not a physical one. See the ordering hazard below.

## The cost model — how reconcile grows with delta size

### Candidate-pair generation — `delta-candidate-pairs` (`discovery_tree.clj:1909-2001`)

Called from `reconcile-graph!` (`:2147-2149`) whenever `:delta-uris` is
supplied (the accretion path); the greenfield path instead re-blocks the whole
graph via `dedup/lsh-candidate-pairs` (`:2149`). The generation loop
(`:1959-1970`):

- For **each** of the N delta concepts, read its blocking-index neighborhood
  (`rm/candidate-neighborhood`, a point lookup — O(bucket), *not* a whole-graph
  re-block; this is the scale-regroup keystone working correctly).
- Take up to `max-per` = `default-max-pairs-per-bucket` = **1000** mates per
  delta concept (`dedup_cascade.clj:321-329`).
- Accumulate unordered pairs until reaching `max-total` =
  `default-max-candidate-pairs` = **2,000,000** (`dedup_cascade.clj:331-337`),
  then short-circuit (`:1961`).

So candidate-pair count grows as **min(N × 1000, 2,000,000)**. At N = 38,346
the unbounded product is ~38M → the 2M ceiling is hit and the recall-trade-off
warning fires (`:1971-1974`). Step 2 then **hydrates every URI in every
surviving pair** via `rm/get-concept-by-uri` point lookups (`:1981-1990`) — up
to millions of lookups.

**The whole delta is reconciled in ONE cascade.** No batching of the delta, no
chunking of pair generation, no commit between sub-batches — the full (capped)
pair set is generated, prefiltered, and dispatched in a single pass
(`:2157-2183`).

### Per-pair cascade cost — `dedup_cascade.clj`

Every candidate pair pays:

- **Prefilter** (`prefilter-verdict`, `:839-913`) — a *pure* function
  (disjointness / number / negation / entropy / type / identity-keying /
  LSH-jaccard tiers). Cheap per pair, but paid **up to 2,000,000 times** at
  the cap. This is the floor cost even when almost everything filters to
  `:distinct`.
- **Survivors** (prefilter returns `nil`, `:2157-2161`) each dispatch a full
  `:ontology/run-dedup-cascade` Grain command (`:2167-2178`) — an event-store
  round trip reaching exact-normalization / string-similarity / LLM tiers (the
  LLM budget defaults to 0, so the LLM tier surfaces `:requires-review`
  without a call).

**What consumed the ~113 min:** the combination of up to millions of
hydration point lookups, up to 2M pure-prefilter evaluations, and the
per-survivor command dispatches — each re-touching projections. The
scale-regroup keystone removed the whole-graph *re-sign / re-block* half (now
O(change) via the persisted index), but **the pair count and per-pair cost
still scale with the capped delta neighborhood, not with genuine novelty.**
By the cap's own docstring (`dedup_cascade.clj:315-320`), a huge same-signature
bucket is a low-information label collision nearly every pair of which
resolves `:distinct` — so the 2M worked pairs are almost all non-novel.

## The budgets involved (so the failure is read correctly)

- **`:budget-exhausted`** is the **competency-question loop** termination
  reason (`central_evolver.clj:1677-1685`): iteration ≥ max-iterations. It is
  *not* a reconcile-internal clock — `reconcile-graph!` has no wall clock of
  its own.
- **`:partial-reconcile`** is the run-level status
  (`central_evolver.clj:1968,2051-2053`): true when some per-source reconcile
  did not succeed. The run deliberately **captures** each source's reconcile
  result and does not abort on a non-success reconcile
  (`central_evolver.clj:1927-1937`).
- Reconcile's own probe caps are no longer the applied default (probe runs to
  completion), and its LLM budget is 0. So **nothing inside reconcile bounded
  the run** — it ran until the enclosing tick/delegate ceiling reported
  `:timeout`. The phase that consumed it was step-4 entity-reconcile
  (candidate-pair generation + hydration + cascade over the 2M-capped delta),
  all *after* the drafts had already landed in step 3.

## The land-before-reconcile ordering hazard (general)

Because LAND (step 3) precedes ENTITY-RECONCILE (step 4), a reconcile that
does not finish leaves the source's drafts **physically in the store,
un-reconciled**, while the manifest correctly refuses to advance. This is the
same store-dirtying hazard the scale-regroup documented, reached through a
different door. It is **general**: any source whose reconcile fails (timeout,
error, budget) strands its landed drafts. A corrected re-run does not
necessarily clean them — drafts minted under a now-fixed model keep their old
URIs and persist as orphans. This ordering is itself a design defect to fix,
not just an accounting artifact.

## Scoped-but-unbuilt novelty-scaling designs

**Built (the scale-regroup keystone):** the persisted `:ontology/blocking-index`
read model + delta-scoped `reconcile-graph!` neighborhood discovery
(O(change), whole-graph fallback preserved, bounded by the 1000 / 2M caps).

**Scoped, not built** — from [`../delta-dedup/`](../delta-dedup/):

- **Judge-on-write** ([`DS-3`](../delta-dedup/DS-3-judge-on-write.md)) — a
  processor on concept create/update that adjudicates *only that concept's*
  neighborhood, event-driven, O(bucket) per event. For a large delta it
  amortizes adjudication across the ingestion stream as each concept lands, so
  the terminal in-band cascade becomes largely a no-op (pairs already judged)
  instead of one 2M-pair blast. Blocked on an evidence-fold idempotency gate.

- **Sweep + verdict fingerprints**
  ([`DS-4`](../delta-dedup/DS-4-sweep-and-fingerprints.md)) — a periodic sweep
  that re-judges only buckets whose membership/content fingerprint changed,
  **skipping any pair whose recorded `[fp-a fp-b]` still matches**. The
  memoization seam: a re-landed unchanged near-duplicate is never re-cascaded.
  Adds a `pair-verdict-fingerprints` read model.

- **Watermarks / point-lookups**
  ([`DS-5`](../delta-dedup/DS-5-watermarks-and-point-lookups.md)) — turn
  whole-graph reads into maintained counts / point lookups (the exact-URI
  fast-path set as a maintained URI-set read model; landing occurrence-merge
  as touched-delta point lookups; the CQ-loop's per-iteration graph-size /
  type / predicate digests as watermark-maintained counts). Removes the O(G)
  reads that compound around the cascade.

- **Streamed land-as-you-go (per-row ingestion streaming, deferred "Slice
  6").** The committed streaming foundation fixed **heap** (tag-scoped
  windowed folds with field projection) but explicitly **not** the O(G) CPU
  class — its scope is one ontology's tag, which in accretion *is* the whole
  graph. The deferred slice would window a source's ingestion so drafts land
  and reconcile in bounded, committed chunks. **This is the one that gives
  true land-as-you-go** — a large delta lands incrementally, a budget
  exhaustion strands at most one window, and (paired with reconcile-before-
  commit) the ordering hazard disappears. Not built.

## The general principle and the seams that restore it

**Principle:** reconcile cost should scale with **genuine novelty** — how many
concepts are actually near-duplicates needing adjudication — not with raw
delta row count. Where the current design violates it:

- Pair count is keyed to delta × bucket-fanout, and all capped pairs are
  worked, even when nearly all resolve `:distinct`.
- No memoization of prior verdicts — a re-landed unchanged pair is
  re-prefiltered (and possibly re-commanded) every pass.
- Landing and reconcile are both all-at-once per source; a large legitimate
  delta cannot land incrementally, so a cascade that can't finish in budget
  strands the whole source.
- The candidate-pair cap is a *recall* trade-off, not a *novelty* filter —
  hitting 2M drops genuine neighbors while still doing 2M units of work.

**Seams (all already inventoried/scoped):** verdict-fingerprint memoization
(skip unchanged pairs); judge-on-write (adjudicate at add time, amortized);
per-URI point lookups + maintained watermarks (remove compounding O(G) reads);
batched land-as-you-go + reconcile-before-commit (incremental landing, no
strand-on-failure). Cross-reference the "one disease" framing and the
whole-graph inventory in [`../scale-regroup/`](../scale-regroup/) — the
keystone was step one of this line; these are the remaining steps.

### Key anchors

- Candidate-pair generation + caps: `discovery_tree.clj:1909-2001`; caps
  `dedup_cascade.clj:321-337`.
- Keystone swap (delta vs whole-graph): `discovery_tree.clj:2147-2149`.
- Per-pair prefilter (pure) + survivor commands: `dedup_cascade.clj:839-913`;
  `discovery_tree.clj:2157-2183`.
- Four-step landing, land-before-reconcile, `landing-delta` read post-LAND:
  `reconcile_subbehavior.clj:583,688,703-715`.
- `:budget-exhausted` (CQ loop) vs `:partial-reconcile` (run status):
  `central_evolver.clj:1677-1685,1927-1937,1968,2051-2053`.
