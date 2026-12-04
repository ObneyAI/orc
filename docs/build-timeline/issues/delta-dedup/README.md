# Delta-scoped dedup — the accretion-native cascade

Origin: the "cost of one new fact" question during the accretion series.
**Status: KEYSTONE LANDED, EXTENSION SLICED.** The seed's layer 1 and the
in-band half of layer 2 shipped in the scale fix wave: the persisted
`:ontology/blocking-index` read model (reproducing the in-memory LSH bucketing
byte-for-byte — the state-invariance gate), plus the delta-scoped
`reconcile-graph!` pair generation (O(change), whole-graph fallback preserved,
bounded by the SAME per-bucket/total caps as the whole-graph path). What
remains is sliced below, sequenced AFTER the five-source accretion proof.

## The reframe (unchanged)
Whole-graph re-judging is not what dedup requires — it is a leftover of the
batch-rebuild heritage, where "judge everything" and "judge what's new" were
the same set. Accretion broke that equivalence. Dedup is a MATERIALIZED VIEW
over the graph; views are maintained incrementally, not re-materialized per
write.

## The remaining slices (dependency order)

| Slice | What | Depends on |
|---|---|---|
| [DS-3](DS-3-judge-on-write.md) | Judge-on-write processor: a new/changed concept's bucket neighborhood is adjudicated continuously, event-driven | keystone (landed); the evidence-idempotency gate inside the slice |
| [DS-4](DS-4-sweep-and-fingerprints.md) | Scheduled sweep + pair-verdict fingerprints: catches transitive merges (A≡B visible only after bridging C), skipping unchanged pairs | DS-3's pair-adjudication event |
| [DS-5](DS-5-watermarks-and-point-lookups.md) | The watermark/point-lookup batch: the remaining O(graph) reads on the hot path become maintained counts / point lookups (8 conversions, parallelizable) | none (independent of DS-3/4) |

A related-but-separate issue lives beside this line:
[`../progress-watchdog/README.md`](../progress-watchdog/README.md) — replace
delegate wall-clock ceilings with stall detection (the "no clocks killing
honest work" principle), deferred from the fix wave's hygiene slice.

## Correctness note carried from the keystone
The delta path judges each concept against its neighborhood AT ADD TIME. A
TRANSITIVE merge — A≡B only visible after a later C lands and rewrites a
canonical label (new band-keys → new bucket-mates never judged against the
new content) — is exactly DS-4's job. Until DS-4 lands, accretion over
mostly-disjoint sources is unaffected; dense same-domain re-landing is where
the gap could show.

## Why it's re-plumbing, not research
Every ingredient exists: the bucketing primitives are shared public fns (the
read model calls the SAME `concept-band-keys` / `candidate-pairs-from-buckets`
the cascade uses — divergence structurally impossible); the cascade command,
prefilter, and accumulated-evidence fold are untouched consumers; Grain's
defprocessor/defperiodic are the standard seams.

## Measured motivation (from the pre-fix store)
Cascades re-judged the full ~40k-concept graph per consolidation cycle
(~4-10 cycles per source run), dominating run time and heap once tick-read
cost was fixed. The keystone made the in-band pass delta-scaled; these slices
make the CONTINUOUS maintenance loop delta-scaled too.
