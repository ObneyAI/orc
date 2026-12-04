# S-2b — Value-based reconciliation net (path C: inst: 1008 → 0)

**Type:** AFK · **Blocked by:** S-1

## What to build
The deterministic safety net (CONNECT-3d generalized): when a `:no-entity-type`-
degraded draft (or its landed concept) carries a keying VALUE that matches an
existing canonical entity URI, MERGE it into that entity URI — reusing the
`dedup_cascade` alignment primitives (`jaro-winkler-similarity` /
`nearest-variant`, `rlm_discovery.clj:1821`). This recovers anything S-2a's
preventive stamp still misses, so `inst:<unitid>` concepts fold into
`institution/<unitid>`. Gated on S-1 so it merges into the S-1-produced
`institution/<v>` scheme (not a soon-removed `unitid/` node).

## COST NOT OUTCOME + no fabrication
Merge ONLY on a keying-VALUE match to an EXISTING canonical entity (deterministic).
A degraded draft matching NO existing entity keeps degrading honestly and is
surfaced — NEVER force-merged (invariant 3). This is value-based identity, not a
fuzzy label merge — do not weaken the KEEP-guards.

## Acceptance criteria
- [ ] A `:no-entity-type`-degraded concept whose keying value == an existing
      `<entity-type>/<value>` → merged into that entity URI (not left as `inst:`).
- [ ] A degraded concept matching NO existing entity → kept + surfaced, not merged.
- [ ] The DISTINCT concept set is otherwise unchanged (no legitimate concept lost).
- [ ] On the ipeds re-run, `inst:` scheme count → 0; the institution collapses to
      ONE `institution/<unitid>` scheme; S-3 fragmentation → the residual is 0.
- [ ] `clj -M:poly test brick:ontology` green (reconcile / dedup / GC-1 tests).

## /prototype first
Pin the key-value-match predicate: from the degraded draft, recover the keying
value; look it up against the existing canonical entity URIs; show it merges the
real OM* `inst:<UNITID>` into `institution/<UNITID>` AND does NOT merge a truly-
novel degraded draft. Two-sided evidence.

## TDD cycles (red → green)
1. RED: degraded draft with keying value matching an existing entity → merged into
   the canonical entity URI. GREEN.
2. RED: degraded draft matching no existing entity → kept, surfaced, not merged.
3. RED: the merge preserves the entity's `:type`/`:kind` (does not overwrite with
   the degraded draft's nil metadata — coalesce toward the better).
4. Regression: reconcile crash-consistency / chunk-invariance / S1(TP1) / K1-K4 /
   the KEEP-guards unchanged.

## Handoff cadence
Craft AFTER S-1 lands + is `/inspect-orc`'d, from S-1's real produced signatures
(the entity-URI scheme it now folds linking-keys into).

## Do NOT touch
S-1's spine logic, the identity KEEP-guards' correctness, GC-6. Add ONLY the
value-based recovery merge for no-type-degraded drafts.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase to ROOT CAUSE.** Reproduce → minimize → fix. Rule out the harness.
- **TDD: red → green, one at a time.** Behavior through PUBLIC interfaces.
- **Injected-capability seam** where effects arise; default real, fake in tests.
- **Durable tests AND live QA** (real ipeds build + `development/src/graph_inspect.clj`; never a byte-regex).
- **Dispatch → INDEPENDENTLY + ADVERSARIALLY verify via `/inspect-orc`.** Never trust "done/all green."
- **No hardcoded phrases / per-source rules / tuned constants / domain names** — purely structural (key-value match); reuse the existing dedup primitives, no new fuzzy matcher.
- **Gate via `clj -M:poly test`** (never `:dev:test` alone). **No model-spec mutation.**
- **Report faithfully** incl. missteps. **Commit only when asked; keep local.** Do NOT delete by wildcard in /tmp.
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking done.
