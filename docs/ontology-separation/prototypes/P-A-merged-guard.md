# Prototype P-A: one Grain compare-and-set for a merged lib and host guard

Gates slices 05 and 06. It answers three questions:
1. Can one Grain compare-and-set express a merged lib-footprint guard plus a host guard, at acceptable read cost?
2. Does it behave the same on the in-memory and SQLite stores?
3. How are revisions derived per append?

**Answer: yes to all three, with identical behaviour on both stores.** The throwaway script ran against Grain at the lib's pin, `dbf5b522`.

## How Grain evaluates a compare-and-set (read from source)

- **The check is serialised with the write in both stores.**
  - In memory, `append` runs the guard read and the guard function inside one `dosync`.
  - In SQLite, `append-direct` runs them inside `BEGIN IMMEDIATE`, with a busy retry.
- **The query semantics match.**
  - `:types` is a set.
  - `:tags` is an AND filter: in SQLite, `HAVING COUNT(DISTINCT tag) = n`.
  - `:after` is the strict event-id position.
  - `:limit` and `:reverse?` are also supported.
- **Guard functions see tags in both stores.** SQLite rebuilds `:event/tags` from the stored body, so a merged guard's per-child re-filter works on both.
- **Tag values must be `[keyword uuid]`, and every event type needs a registered schema.** The lib already maps its keys to name-based UUIDs.
- **Every append writes a `:grain/tx` marker event listing the append's `:event-ids`.** Final event IDs are assigned only at append (`backend/prepare-append`), so an ID derived from an event ID during preparation differs from the stored one.

## The merge rule that was exercised

```clojure
(merge-guards g1 g2 ...)
;; :types        union, or nil when any child has nil types
;; :tags         intersection
;; :after        the minimum of the children's; absent when any child has
;;               none (an empty-history or :as-of guard covers all history)
;; :predicate-fn realises the events once, then requires every child's own
;;               predicate over the child's re-filtered view: its types, tags,
;;               :after, then its :limit and :reverse?
;; The merged query never carries :limit or :reverse?.
```

## Results

| Check | In-memory | SQLite |
|---|---|---|
| Unrelated lib and host writes since the head, then a merged append | committed | committed |
| An overlapping lib write rejects the merged append | rejected | rejected |
| An overlapping host write rejects the merged append | rejected | rejected |
| Nested merge (a merged guard merged again), no overlap | committed | committed |
| Nested merge, overlap on one child | rejected | rejected |
| 4 racing writers on the same footprint | exactly 1 winner | exactly 1 winner |
| Revision from `:grain/tx` markers after a 3-event append and a 1-event append | +2 | +2 |
| Worst case: no shared tags, 5,000 later events of the union types | 5.5 ms | 74 ms |

## Consequences for slices 05 and 06

1. **The merged guard must never carry `:limit`.** The lib's current guard uses `:limit 1` with an emptiness predicate; under a merge, limits apply only per child.
2. **Every guard records its read position as `:after`.** Today's creation guard, by request tag, has none. `prepare` must give every guard the read head it validated against.
   - **Correction found in slice 05:** Grain's compare-and-set schema needs a real event id for `:after` and forbids `:as-of` with `:after`. So a guard prepared against an empty history omits `:after` rather than carrying nil, and covers all history, as does any merge containing it.
   - A child's `:as-of` bound applies to its own view; the merge never carries one.
3. **Read cost scales with the events since the read head,** not with store size. SQLite streams each type from `(tenant_id, type, id)` starting after the head. Even the worst case above is acceptable, because normal heads are recent.
4. **Revisions per append are derivable from `:grain/tx` markers.** A naive derivation reads every marker in the tenant, so slice 06 should keep a per-ontology count, or stamp a batch identity during preparation and count distinct batches. Either way the count comes from the log, never from the writer.
5. **Identifiers that must survive replay are chosen during preparation and recorded in the event body.** This is the slice 04 rule, now confirmed against Grain's source.
