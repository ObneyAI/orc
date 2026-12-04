# MC-6 cross-container edge emission is O(A×B) per shared key — unbounded (OOM at scale)

**Type:** bug (scale) · **Found during:** MC-7 acceptance build (multi-container sprint)

## Symptom
The MC-7 full BRYC-5 acceptance build #1 (default heap 9 GB) died with
`OutOfMemoryError: Java heap space` (stack in the in-memory event store
`read-single`/filter). Build #2 with 20 GB heap + reduced per-container volume
(max-windows 5, max-containers 6) completed.

## Root cause
`cross-container-relationship-drafts` (MC-6, extract_subbehavior.clj) emits one
edge per **(A×B) pair** for every shared `:via` value across two containers. For a
high-cardinality key with MANY rows per value (e.g. a completions-style table with
dozens of rows per institution id), the pair count per value is `countA(v) ×
countB(v)`, and the total over all values is a combinatorial blow-up — millions of
edges held in memory + persisted as events. MC-6's tests only exercised a SMALL
case (20×100 = 2000 edges), so the explosion was invisible until full scale.

## Fix direction (diagnose, don't paper over — Discipline #5)
- Bound the edge product per relation (e.g. cap pairs-per-value, or require the key
  to be a 1:1 / low-cardinality join — emit an entity-merge hint rather than N×M
  edges when one side is many-per-value).
- OR emit at the canonical-entity level (dedupe A and B to one entity per key value
  before pairing) so the product is bounded by distinct values, not rows.
- Add a LIVE scale regression (a synthetic many-rows-per-key source) so the bound
  is guarded.
- Separately: the dev driver uses an IN-MEMORY event store; a production-scale
  build should use a persistent (LMDB) event store + adequate heap.

## Context
This did NOT block the architecture proof — build #2 (capped) reached an honest
`:failed-cq` terminal with 1,378 cross-source links + 0 dangling. But MC-6 must be
bounded before a comprehensive (uncapped) graph-B build for the A2-vs-B comparison.
