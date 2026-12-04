# The store-poisoning incident — grounded mechanics and numbers

The accretion store (five-source Louisiana education/career build) was
poisoned on the evening of 2026-07-22: two pipeline runs landed the earnings
source at row grain, growing the graph 38,254 → 112k+ concepts, after which
the dedup cascade generated ~1.14M equivalence events — most of them WRONG
merges. Every number below is verified against the live store
(`/tmp/eb12-graph-b-…-events.db`) or a run log; the query/log source is
named inline.

## 1. The sampler is structurally blind — first 64 rows, offset 0

The container shape classifier's `:sample` comes from
`container_select.clj:114-142` (`classify-source-containers` → `sample-fn`
with `default-sample-limit` **64**, `container_select.clj:22-29`), through
the Excel reader's `do-sample-rows` (`source_tools_excel.clj:451-497`):
`:offset` defaults 0 and `stream-rows` stops the instant the budget is hit —
a pure first-N read off the top of the worksheet, never windowed, never
random.

`column-stats` (`container_shape.clj:42-55`) computes distinct-ratio over
that sample; `unique-key-threshold` 0.9 (`container_shape.clj:22-25`). On a
sheet SORTED by its outcome key, the first 64 rows carry 64 distinct key
values → distinct-ratio 64/64 = 1.0 → verdict `:entity` with that column as
the key (`container_shape.clj:78-85`) → **one concept per row, by design**.
The sampler cannot see that the "key" repeats across the other ~85k rows.
This is also why the verdict FLIPS run-to-run (different container orders /
windows), which is why the wide-stats URI-explosion guard — armed only on a
`:wide-stats` verdict — never fired on the poisoning runs.

## 2. Real dimensionality vs what was minted

Distinct concepts minted in the poison window (`time >= 2026-07-22T18:20`),
counted by URI prefix over `:ontology/concept-created` blobs:

| URI prefix | distinct minted |
|---|---|
| `postsecondaryoutcome/` (row grain) | **109,965** |
| `fieldofstudy/` (CIP) | 282 |
| `institution/` | 133 |
| `degreelevel/` | 21 |
| `industry/` | 21 |
| `geography/` | 5 |

The sheet's true dimensionality is tiny (133 × 282 × 21 × 21 × 5); the
row-grain verdict minted one `postsecondaryoutcome/{inst}/{cip}/{degree}/
{industry}/{geo}/{cohort}` concept per populated tuple, each carrying ~48
attributes (identifiers, ~30 earnings/count measures, ~15 label strings)
plus an `attribute-conflicts` map. The CLEAN build of the SAME source
produced **3,420** outcomes at the 4-segment grain
`postsecondaryoutcome/{inst}/{cip}/{degree}/{cohort}`
(`/tmp/incremental-run8.log` concepts-by-kind) — a **~32× explosion** from
the grain choice alone.

## 3. The probe is a signal, not a gate — ~111k drafts landed unverified

Check-before-mint (`reconcile_subbehavior.clj`): the probe "INFORMS the
mint/merge decision" and never blocks (`:117-121`). Caps: `default-max-probe`
**2000** (`:123-138`), `default-probe-budget-ms` **10 min** (`:149-161`).
The exact-URI fast path (`:279-294`) is free — but every row-grain URI is
unique, so it never fires. `run-hybrid?` (`:343-351`) degrades everything
past the cap/budget to a set-membership check. Net: of ~113k drafts, at most
2000 received any identity probe; the rest landed with none.

## 4. The dedup cascade then made it worse — 1.14M merges, mostly wrong

Post-landing adjudication (`discovery_tree.clj:1908-2069`, the
entity-reconcile pass) generated in the poison window:

| type | in window | total in store |
|---|---|---|
| `:ontology/concept-created` | 113,488 | 217,050 |
| `:ontology/equivalence-recorded` | **1,142,369** | 2,087,298 |
| `:ontology/relationship-created` | 571,725 | 933,896 |
| `:ontology/concept-evidence-aggregated` | 559,037 | 1,328,700 |

Sampled characterization (30k-row window): **97.2%** of equivalences link
`postsecondaryoutcome/` on BOTH sides; **81.5%** are `same-as` via
`exact-normalization` with evidence "labels equal after NFC + lowercase +
ws collapse; descs agree". Sampled pairs differ ONLY in the trailing cohort
segment (e.g. `…/47.06/03/00/00/2011` ≡ `…/2016`) — genuinely distinct
measured populations merged because the cohort year lives in a URI segment
the label-comparison tier never sees. This violates the cascade's own
locked doctrine ("differ in any number, negation, or entity → KEEP") through
an implementation blind spot: the discriminating fact is not in the compared
text. **A correctness bug independent of scale.**

## 5. Per-draft landing cost (why the landing itself ground and OOM'd)

Each of the 113k drafts is landed via its own Grain command
(`discovery_tree.clj` reconcile-graph! loop). Per command
(`command_processor_v2/core.clj:42-54`): the full command map is attached
to a telemetry trace event (built even with no publisher wired — a bounded
async ring buffer drops them un-serialized) and walked TWICE by Malli
validation (per-command schema + generic command schema). `create-concept`
forwards `:attributes` verbatim into the event body — so each command drags
the ~48-key attribute map + conflicts map through two full-structure walks
plus trace-event construction. At 113k drafts this dominated a stall window
(caught live: 397 s CPU inside the landing loop's kvreduce before the run
died of OutOfMemoryError at a 13 GB heap).

## 6. Two enabling regressions from the same week's fixes

- The malformed-draft accounting change (land valid drafts, count malformed
  loudly — replacing an abort-the-whole-source throw) removed what had been
  an ACCIDENTAL backstop against over-minted landings.
- The wide-stats URI-explosion guard is armed only on a `:wide-stats` shape
  verdict — which the starved sampler assigned inconsistently and did NOT
  assign on the poisoning runs (verdict was `:entity`).

Both changes were individually sound; together with §1 and §3 they opened
the landing gate. The lesson for the redesign: the landing bound must be a
FIRST-CLASS gate tied to verification capacity, not an emergent side effect
of validation strictness.

## Surgery — the staged restore (awaiting approval)

Every poison event postdates a clean cutoff. Staged script (session
scratchpad `store-surgery.sh`):
- Cutoff: `2026-07-22T18:20` (last clean event
  `019f8c1c-0b81-70db-b0e5-ca93225b65ce` @ 18:14:36).
- Steps: safety copy → `DELETE FROM events WHERE time >= cutoff` (tags
  cascade via FK) → reset tenant watermark to the last clean event id →
  wipe the LMDB projection cache (rebuilds from the truncated log) →
  `VACUUM; ANALYZE`.
- Restore target: **38,254 concepts / 125,959 relationships**; the db file
  shrinks from 56 GB back toward ~20 GB.
- Poison volume removed: 8,361,888 events / 13.2 GB.
