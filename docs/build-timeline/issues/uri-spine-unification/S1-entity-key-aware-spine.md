# S-1 — Entity-key-aware linking-key spine (path B: unitid/ 5849 → 0)

**Type:** AFK · **Blocked by:** none (S-3 for the acceptance gate)

## What to build
The GC-11b linking-key spine mints a SEPARATE junction node
`<normalized-linking-key>/<value>` (`mint-code-node-uri`,
`extract_subbehavior.clj:1996`; `linking-key-relationship-drafts` `:2009`; landed
by `land-linking-key-spine!` `central_evolver.clj:1067`, call `:1090`). When the
linking-key IS a single-field entity-type keying field (e.g. `unitid` is
institution's keying field), the spine mints `unitid/<v>` — a DIFFERENT scheme from
the entity concept `institution/<v>` → fragmentation. Make the spine
ENTITY-KEY-AWARE: thread the model-specs' entity-types → `:uri-keying-fields`
(already in scope at `central_evolver.clj:1072`) into
`linking-key-relationship-drafts`; when a linking-key normalizes to a SINGLE-FIELD
entity keying field, REUSE the entity's canonical URI `<entity-type>/<value>`
instead of minting `<key>/<value>` (attach carriers to the entity node; drop the
degenerate self-edge when the carrier IS that entity).

## /prototype first
Pin the entity-type ↔ linking-key correspondence: from the model-specs, build the
map {normalized-single-field-keying-field → entity-type} and show that `unitid` →
`institution` (so the spine reuses `institution/<v>`), while a genuine
classification code (e.g. a CIP/SOC linking-key that is NOT any entity's key) maps
to nothing → still a plain code node. Report the map + the two-sided truth table.

## Acceptance criteria
- [ ] A linking-key that IS a single-field entity keying field → NO separate
      `<key>/<value>` node; carriers attach to `<entity-type>/<value>`.
- [ ] A linking-key that is NOT any entity's key → plain code node UNCHANGED
      (invariant 1 — CIP/SOC junctions preserved).
- [ ] A COMPOSITE (multi-field) entity key does NOT collapse via a single
      linking-key (invariant 4).
- [ ] On the ipeds re-run, `unitid/` scheme count → 0 (folded into `institution/`);
      S-3's fragmentation count drops accordingly.
- [ ] `clj -M:poly test brick:ontology` green (linking-key spine / GC-11 tests).

## TDD cycles (red → green)
1. RED: spine over carriers whose linking-key IS an entity's single-field key →
   reuses `<entity-type>/<value>`, no `<key>/<value>` node (today: mints it). GREEN.
2. RED: linking-key that is NOT an entity key → plain code node unchanged. GREEN.
3. RED: composite entity key → not collapsed by a single linking-key. GREEN.
4. Regression: existing GC-11 / linking-key-spine / central-evolver tests green.

## Handoff cadence
Craftable now (no dep). S-2b's handoff is written AFTER S-1 lands + is inspected,
so S-2b merges no-type drafts into the S-1-produced `institution/<v>` scheme.

## Do NOT touch
GC-1 canonical minting, GC-6 vocabulary, the reconcile/dedup, or the classification.
Change ONLY the linking-key spine's URI choice when the key is an entity key.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase to ROOT CAUSE.** Reproduce → minimize → fix. Rule out the harness.
- **TDD: red → green, one at a time.** Behavior through PUBLIC interfaces.
- **Injected-capability seam** where effects arise; default real, fake in tests.
- **Durable tests AND live QA** (real ipeds build + `development/src/graph_inspect.clj`; never a byte-regex).
- **Dispatch → INDEPENDENTLY + ADVERSARIALLY verify via `/inspect-orc`.** Never trust "done/all green."
- **No hardcoded phrases / per-source rules / tuned constants / domain names** — purely structural (entity-type ↔ keying-field ↔ linking-key).
- **Gate via `clj -M:poly test`** (never `:dev:test` alone). **No model-spec mutation.**
- **Report faithfully** incl. missteps. **Commit only when asked; keep local.** Do NOT delete by wildcard in /tmp.
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking done.
