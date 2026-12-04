# URI-spine unification — issue set

Local working set (never staged/committed). Fixes the ipeds institution
fragmentation the 5-source accretion surfaced. Full forensic + regression-vs-gap
archaeology recorded in task URI-1 (#105).

## The story (GAP, not a regression)
The same institution fragments into THREE URI schemes because `unitid` plays three
roles at once: (1) the institution entity's own keying field, (2) a declared
cross-source `:linking-key`, and (3) referenced by drafts from a third IPEDS table
that omit `:entity-type`. Live on the preserved store (`/tmp/eb12-ipeds-frag-
events.db`, tenant `c20e4b66…`, oid `06418dfc…`):
- `institution/<unitid>` 6089 — GC-1 canonical entity URI (correct).
- `unitid/<value>` 5849 — GC-11b linking-key spine minting a SEPARATE junction
  node (it was designed for shared classification CODES like CIP/SOC across
  DIFFERENT entity types — never for a linking-key that IS an entity's own key).
- `inst:<unitid>` 1008 — model-authored `OM*`-table concept drafts that omitted
  `:entity-type`, so GC-1's `:no-entity-type` honest-degrade kept the free-form
  URI (as designed) — no value-based net catches it.

Each prior slice (GC-1, GC-6, GC-11, CONNECT-3d) did exactly its job; none covered
this triple-role collision. The fix EXTENDS the existing canonical-URI intent
(CONNECT-3d already built this pattern for O*NET edges) to these two paths.

## Slices (build order)
| # | Slice | Type | Blocked by |
|---|---|---|---|
| [S-3](S3-fragmentation-measurement.md) | Fragmentation measurement (count code/reference schemes) | AFK | none — do first |
| [S-1](S1-entity-key-aware-spine.md) | Entity-key-aware linking-key spine (path B: 5849→0) | AFK | none (S-3 for the gate) |
| [S-2a](S2a-close-no-entity-type-escape.md) | Close the no-entity-type escape (path C root, preventive) | AFK | none |
| [S-2b](S2b-value-based-reconciliation-net.md) | Value-based reconciliation net (path C: 1008→0) | AFK | S-1 |
| [V](V-ipeds-collapse-proof.md) | Proof: ipeds re-run — one scheme per institution | HITL | S-1, S-2a, S-2b (S-3) |

## Correctness invariants (ALL slices)
1. A linking-key that is NOT any entity-type's keying field STILL mints a plain
   code node (the CIP/SOC junction — the spine's actual purpose — is preserved).
2. A genuine cross-source, different-scheme entity is STILL reconciled (don't
   weaken GC-1/GC-6).
3. NO fabrication: a no-type draft whose value matches NO existing entity keeps
   degrading honestly and is surfaced (`:degraded`), never force-merged.
4. Only a SINGLE-FIELD linking-key==entity-key overlap collapses; a composite
   (multi-field) entity key is not a single linking-key and must not collapse.

## Cadence
- `/handoff` per slice AFTER the prior lands + is `/inspect-orc`'d, from the real
  signatures. `/prototype` where a shape needs pinning (S-1's entity-type↔
  linking-key correspondence; S-2b's key-value-match predicate). `/tdd` →
  `/inspect-orc` each, gate green, then V re-runs ipeds-solo and verifies via the
  reliable inspector that the same institution collapses to ONE scheme
  (`:fragmented? false`).
