# S-2a — Close the no-entity-type escape (path C root, preventive)

**Type:** AFK · **Blocked by:** none

## What to build
Path C (`inst:<unitid>` 1008) is model-authored concept drafts from the `OM*`
(outcome-measures) IPEDS table where the transform wrote a free-form `:uri
"inst:<UNITID>"` and OMITTED `:entity-type`. In `canonicalize-drafts` a draft with
no `:entity-type` takes the `:no-entity-type` branch (`extract_subbehavior.clj:
1562-1563`), which keeps the free-form URI and still lands (unlike
`:unknown-entity-type`, excluded at `:1599`) — with no `:type`/`:kind` stamp. This
slice PREVENTS the escape at the root: a draft carrying a recoverable entity keying
value should get its `:entity-type` stamped BEFORE GC-1, so `canonicalize-drafts`
mints `institution/<unitid>` directly.
- **Deterministic pre-GC-1 stamp:** when a no-entity-type draft's URI/attributes
  carry a value that matches a KNOWN entity-type's single-field keying value (from
  the model-spec's entity-types), stamp that `:entity-type` on the draft. Purely
  structural (key-value match), no LLM, no domain names.
- **Author guidance (secondary):** strengthen the transform-author prompt
  (`rlm_discovery.clj` author node) so a draft referencing an entity carries the
  declared `:entity-type` — but the DETERMINISTIC stamp is the load-bearing fix
  (do not rely on the prompt alone).

## Acceptance criteria
- [ ] A no-entity-type draft whose keying value matches a known entity-type's
      single-field key → stamped with that `:entity-type` → GC-1 mints
      `<entity-type>/<value>` (not `inst:<value>`).
- [ ] A no-entity-type draft matching NO known entity → keeps degrading honestly
      (`:no-entity-type`, surfaced) — NO fabrication (invariant 3).
- [ ] The stamp is deterministic + structural (no domain names / phrase lists).
- [ ] `clj -M:poly test brick:ontology` green (canonicalize-drafts / GC-1 tests).

## /prototype (if needed)
Pin the "recoverable entity keying value" predicate against the real OM* drafts in
the preserved store — does the `inst:<UNITID>` draft's UNITID attribute match the
`institution` entity-type's keying field? Show it fires for OM* + not for a
genuinely-typeless draft.

## TDD cycles (red → green)
1. RED: no-entity-type draft with a matching entity keying value → stamped +
   canonical URI minted (today: `:no-entity-type` degrade keeps `inst:<v>`). GREEN.
2. RED: no-entity-type draft with NO matching entity → still degrades honestly,
   surfaced, not fabricated. GREEN.
3. Regression: canonicalize-drafts / GC-1 / :no-entity-type / :unknown-entity-type
   handling unchanged for the other cases.

## Handoff cadence
Craftable now. Works with S-2b (S-2a prevents at extract; S-2b is the reconcile-
time recovery net for anything that still slips).

## Do NOT touch
The linking-key spine (S-1), reconcile verdicts, GC-6. Change the pre-GC-1 stamp +
the author prompt only.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase to ROOT CAUSE.** Reproduce → minimize → fix. Rule out the harness.
- **TDD: red → green, one at a time.** Behavior through PUBLIC interfaces.
- **Durable tests AND live QA** (real ipeds build + `development/src/graph_inspect.clj`; never a byte-regex).
- **Dispatch → INDEPENDENTLY + ADVERSARIALLY verify via `/inspect-orc`.** Never trust "done/all green."
- **No hardcoded phrases / per-source rules / tuned constants / domain names** — purely structural (key-value match).
- **Gate via `clj -M:poly test`** (never `:dev:test` alone). **No model-spec mutation** (STAMP derives from the declared entity-type; do not rewrite the spec).
- **Report faithfully** incl. missteps. **Commit only when asked; keep local.** Do NOT delete by wildcard in /tmp.
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking done.
