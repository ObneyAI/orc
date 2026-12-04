# PRD — TP-1: delta-scope the per-window reconcile landing (pseo throughput)

> Local working doc (never staged/committed). Grounded in
> `docs/build-timeline/issues/scale-regroup/current-evidence.md` ("TP-1 root
> cause") + `whole-graph-inventory.md`. Design settled in the TP-1 grill.

## Problem Statement

The reconcile-dedup correctness wave is done and proven (0 wrong equivalences, no
fragmentation), but building the pseo source STILL does not finish — it times out
at 39 minutes, reaching only ~43 of ~65 reconcile windows. The reconcile is now
pure windowed identity-resolution + landing of ~18k DISTINCT observations with
ZERO equivalence work; the wall is the *cost of proving those distinct
observations distinct*.

Measured (forensic on the fixed store):
- **Dominant cost (~103s of the 117s per-window peak): wasted blocking on
  homogeneous data.** The Earnings observations share institution/program label
  tokens, so they collapse into a few GIANT LSH buckets; each new draft's
  neighborhood is "most of the container," and the resolver scores ~17M candidate
  pairs at the peak — EVERY ONE `:distinct` (0 merges). The work is entirely
  wasted, because the identity keying-guard already proves a same-scheme /
  different-URI pair distinct deterministically from the URI alone, before any
  merge tier is reached. The per-window ramp is superlinear because the bucket
  grows every window; the drop at ~window 23 is a container boundary (dense
  Earnings observations end, sparse programs begin), not a fix.
- **Secondary floor (~10–25s/window, monotonic): per-window whole-graph reads.**
  The occurrence-merge existing-by-uri read materializes ALL concepts of the
  ontology then filters to the ~touched handful, and the blocking index is
  re-materialized every window — both re-paid as the graph grows, even when a
  window lands one concept.

## Solution

Stop re-deriving, per candidate pair, what the keying-guard proves for free.

- **Keystone — the grain pre-block.** At candidate generation, a pair whose two
  URIs share the same canonical keying scheme (same non-nil type-prefix) is
  skipped — never enqueued as a candidate to score — because the keying-guard
  would terminally KEEP it anyway. A giant homogeneous same-scheme bucket
  therefore produces zero candidate pairs. This is the keying-guard relocated from
  scoring-time to blocking-time: identical outcome, the ~17M wasted scorings gone.
  It reuses the keying-guard's exact predicate (single source of truth) and is
  guarded by a property test tying the two together so they can never diverge. It
  is correctness-safe by construction: any pair with different type-prefixes, or
  where either prefix is absent (legacy / cross-source URIs), is ALWAYS kept as a
  candidate, so no cross-scheme pair that could legitimately merge is dropped.
- **Floor (gated on re-measure).** If, after the keystone flattens the hump, pseo
  still does not finish or the per-window floor dominates: replace the
  whole-ontology existing-by-uri materialization with point-lookups on the
  already-computed touched-URI set (the delta), and thread the blocking index
  across windows folding only the just-committed window's deltas instead of a full
  reprojection.

The fix changes COST, never OUTCOME: the distinct concept set, the landed graph,
and any legitimate merges must be byte-identical before and after.

## User Stories

1. As the builder operator, I want a single ~18k-observation statistical source to finish reconcile inside the budget, so that the accretion proof is not blocked.
2. As the builder operator, I want per-window reconcile cost to be flat (no superlinear hump), so that build time scales with the source, not with the square of a homogeneous container.
3. As the builder operator, I want the resolver to not score millions of candidate pairs it already knows are distinct, so that homogeneous wide-stats data does not blow up reconcile.
4. As the builder operator, I want two observations under the same canonical scheme but different grain-tuples to remain distinct (as today), so that correctness is unchanged.
5. As the builder operator, I want the same real entity referenced across sources (identical canonical URI) to still union, so that cross-source identity is preserved.
6. As the builder operator, I want the same real entity modeled under a DIFFERENT scheme across sources to still be compared and mergeable, so that cross-source reconciliation is never suppressed by the pre-block.
7. As a correctness reviewer, I want a property test proving the pre-block skips a pair exactly when the keying-guard would KEEP it, so that the two cannot silently drift and the safety argument stays true.
8. As the builder operator, I want the distinct concept set and legitimate merges to be byte-identical before and after the fix, so that I know the change is cost-only.
9. As the builder operator, I want the greenfield whole-graph dedup to benefit from the same pre-block, so that a fresh build of homogeneous data does not pay the same waste.
10. As the builder operator, I want the per-window occurrence-merge read to cost O(touched), not O(graph), so that a window landing one concept does not re-scan the whole ontology.
11. As the builder operator, I want the blocking index maintained incrementally across windows, so that it is not re-materialized every iteration.
12. As the builder operator, I want the floor fixes built only if the re-measure shows they are needed, so that we do not add complexity the keystone made unnecessary.
13. As the builder operator, I want the pseo re-measure to show flat per-window intervals and a finished reconcile, so that I can confirm the wall is gone.
14. As the builder operator, I want the full five-source spine-then-enrich accretion to then run to completion, so that the end-to-end proof lands.
15. As a maintainer, I want the pre-block predicate to reuse the existing `uri-type-prefix`, never a reimplementation, so that there is one source of truth for "same canonical scheme."
16. As a maintainer, I want the container-profiling (~12 min pre-reconcile) and embed/index phases left as-is this wave, so that we fix the measured wall first and re-measure before touching anything else.

## Implementation Decisions

- **The pre-block lives at candidate generation, not as a new cascade tier.** In
  the reconcile path's neighbor enumeration, same-scheme occupants are removed
  from the candidate stream BEFORE they are resolved to light concepts or scored;
  the same predicate is applied at the greenfield bucket-pair enumeration. The
  keying-guard cascade tier stays (it is the semantic source of truth and still
  fires for any same-scheme pair that reaches it, e.g. via the batch-resolved
  path); the pre-block is a cost optimization that mirrors it.
- **One predicate, reused.** The pre-block calls the existing canonical
  type-prefix accessor — the identical input the keying-guard uses. It skips only
  when both prefixes are present and equal. A nil prefix on either side (legacy /
  non-canonical URI) means "not same-scheme" → keep as a candidate (this is the
  exact boundary that preserves cross-source / different-scheme merging).
- **Exact-URI pairs are unaffected** — identical-URI drafts are collapsed by the
  occurrence-merge / exact-URI fast path before blocking; the pre-block requires
  DIFFERENT URIs, so it never suppresses a union.
- **The property test is part of the keystone slice**, not a follow-up: for a
  generated space of URI pairs, `pre-block-skips? ⟺ keying-guard-returns-
  identity-values`.
- **Floor fixes are a separate, re-measure-gated slice.** existing-by-uri becomes
  point-lookups on the touched-URI set already computed one step upstream; the
  blocking index is threaded across the window loop and delta-folded. Each must be
  proven outcome-identical to the whole-graph read it replaces.
- **No model-spec mutation, no tuned constants, no hardcoded phrases.** The
  pre-block is purely structural (URI scheme equality).

## Testing Decisions

- **What a good test is here:** external behavior of candidate generation and the
  cascade — given URIs/concepts, which pairs become candidates and what verdict
  they get — never the internal transducer shape. And the load-bearing invariant:
  cost changed, outcome unchanged.
- **Keystone unit tests** (extend `s12_dedup_cascade_test` + the identity-
  resolution tests): a homogeneous same-scheme bucket yields zero candidate pairs;
  a cross-scheme (or nil-prefix) pair is still a candidate; the property/
  equivalence test (`pre-block skips ⟺ keying-guard KEEPs`) over a generated pair
  space.
- **Reconcile-path test** (`resolve_then_commit_test`): a fixture of many
  same-scheme distinct observations lands all distinct, records zero equivalences,
  and the resolver scores no same-scheme pairs (assert via a counted prefilter
  seam or the decoded outcome) — the distinct set equals a pre-change baseline.
- **Floor tests** (if built): the point-lookup existing-by-uri returns the same
  touched-concept set as the whole-graph read; the threaded blocking index yields
  the same candidate neighborhoods as a full reprojection (byte-parity).
- **Live verification (orchestrator):** the pseo isolation re-measure via
  `development/src/graph_inspect.clj` + the slice-I per-window events — intervals
  flat, reconcile finishes, `:fragmented? false`, distinct concept set byte-
  identical to baseline; then the full 5-source accretion.
- **Prior art:** `s12_dedup_cascade_test` (cascade verdicts + the W3 keying-guard
  cases), `resolve_then_commit_test` (reconcile landing), `k4_grain_tuple_
  regression_test` (grain-tuple KEEP shapes), the slice-I observability events.

## Out of Scope

- **Bucket-partition-by-scheme at index-build time** — only if the Slice-1
  re-measure shows a residual bucket-ITERATION floor (the cheap O(bucket) URI walk)
  after the scoring is gone. Not built preemptively.
- **The ~12-min pre-reconcile container-profiling phase** — measured (slice-I
  markers) but its optimization is deferred.
- **Embed / index** — never the wall (they run after reconcile, which never
  finished; retracted earlier as a red herring).
- **Changing the LSH signing / the identity doctrine** — the pre-block leverages
  the existing keying-guard; it does not change what "same identity" means.

## Further Notes

- The keystone is conceptually "the keying-guard, evaluated at blocking time."
  Framing it that way makes the safety obvious: same-scheme/different-URI pairs
  never reach a merge tier today, so not enqueuing them yields the identical
  graph.
- Keystone-first is deliberate: it removes the dominant ~103s/window, which may by
  itself bring reconcile inside the budget; the floor fixes are only worth their
  complexity if the re-measure still shows them.
- Each slice's `/handoff` is crafted after the prior lands + is `/inspect-orc`'d,
  from the real produced signatures; `/prototype` the pre-block predicate reuse if
  the `uri-type-prefix` boundary (nil handling) isn't obvious from the guard.
