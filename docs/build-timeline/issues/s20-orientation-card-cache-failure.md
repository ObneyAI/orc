# Pre-existing — `s20_orientation_card_test` cache-refresh failure (orc-service gate)

**Type:** bug (pre-existing) · **Found during:** MC-0 inspection (multi-container sprint)

## Symptom
`clj -M:poly test brick:orc-service` is NOT green: 3 assertions fail in
`s20_orientation_card_test/cache-is-stable-on-second-request-and-refreshes-on-reindex`
(`s20_orientation_card_test.clj` lines 398, 400, 402). 8 tests / 60 assertions /
**3 failures, 0 errors**.

## Why it's filed separately (NOT an MC-0 regression)
Verified during MC-0 `/inspect-orc`:
- The same 3 failures **reproduce at clean HEAD `dfdc4901`** (run in a detached
  worktree with NONE of the MC-0 changes) — they predate the multi-container work.
- `s20_orientation_card_test` and `orientation_card.clj` reference **no MC-0
  symbol** (`grep` for `llm-condition`/`apply-extraction-transform`/`with-metadata`/
  `max-windows`/`dual-key`/`survey-subbehavior`/`extract-subbehavior` → none) —
  structurally independent of the fixes.

So MC-0 introduced no regression; this is a separate latent failure in the
orientation-card cache-stability/reindex-refresh path.

## Impact
A literally-green `brick:orc-service` poly gate is currently unattainable because
of this. The `ontology` brick IS green. Any slice asserting "orc-service gate
green" should treat these 3 s20 assertions as a known-failing baseline until this
is fixed.

## Next
Triage + root-cause the cache-stability/reindex-refresh assertions (the test
expects the orientation-card cache to be stable on a 2nd request and to refresh on
reindex). Likely a reindex-event/cache-invalidation timing or projection issue —
diagnose to root cause (Discipline #1), do not paper over.
