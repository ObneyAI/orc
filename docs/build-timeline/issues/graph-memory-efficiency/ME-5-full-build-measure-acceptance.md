# ME-5 — Full-build acceptance: measured event-log/db shrink + clean completion

**Type:** AFK · **Blocked by:** ME-1, ME-2, ME-3 (craft this handoff AFTER all three land + are inspected).

## What to build

A durable acceptance + a bounded LIVE O*NET build proving the slimming worked AND nothing regressed:

1. **Durable pure verdict fn** (`memory-efficiency-verdict` or extend `connectivity-acceptance`): given a
   store event-type histogram + counts, PASS iff — `concept-embedded` == `concept-created` (1×, ME-1);
   `concept-pair-co-occurrence` == 0 AND `dedup-distinct-recorded` == 0 (ME-2); `concept-evidence-aggregated`
   ≤ distinct dedup-participating concepts (ME-3, not ~2×pairs); AND the CONSUMED sets are intact
   (`equivalence-recorded` > 0, `concept-created`/`relationship-created` unchanged shape). TDD with synthetic histograms.

2. **Live bounded O*NET build** (default caps, sqlite, detached, -Xmx8g; ColBERT skips via the corpus guard):
   run to completion, read the store forensically — the event-type histogram + total events + db bytes —
   and feed the verdict. Compare vs the recorded BASELINE (`2208e05f`: 3.4M events / 5.3 GB; expect ME-1..3 →
   ~1.6M / ~2.5 GB). Verify the graph QUALITY is unchanged: reuse `connectivity-verdict` (canonical occupation
   edges, 0 orphans, BFS) + `get-concept-evidence` spot-checks match the pre-slimming semantics.

3. **Full uncapped build to a clean `BUILD COMPLETE`** — with the slimmer store + ColBERT guard, confirm it
   fits 36 GB and completes (note: needs memory headroom — surface if concurrent JVMs still contend; that is
   an environment fact to report, not a code failure).

## Acceptance criteria

- [ ] Pure verdict fn + red→green unit tests (synthetic histograms) — gate green.
- [ ] Live bounded build: measured event log ~halved + db bytes down materially vs baseline; verdict PASS.
- [ ] Graph quality unchanged: `connectivity-verdict` PASS (canonical edges, 0 orphans, BFS);
      `get-concept-evidence` semantics preserved.
- [ ] The full uncapped build reaches `BUILD COMPLETE` (or an honest environment note if memory contention
      from external JVMs prevents it — with the measured footprint proving it WOULD fit given headroom).
- [ ] Ontology brick gate green; connectivity + evidence tests stay green.

## Disciplines (verbatim — a subagent MUST NOT skip)

- **Never assume. Chase to ROOT CAUSE.** Rule out the harness: verify oid from `event_tags` (a decoy exists);
  read the REAL store, not a log banner.
- **TDD** the verdict fn (tests first). **Durable tests AND live QA** — the verdict fn is guarded; the bounded
  build is the QA; the full build is the end-to-end proof.
- **Behavior-preserving is the bar** — the graph + `concept-evidence` + equivalences unchanged; only the byte
  count drops. Adversarially confirm quality, not just size.
- **Report faithfully** — the measured before/after, and honestly if the full build was cut (say why: memory
  contention vs code).
- Commit-LOCAL only, never push. `clj -M:poly test brick:ontology` gate. JVM hygiene (`pgrep -f`, ONE bounded
  build at a time, detached, 0 orphans). Key = env var. This issue file is local-only.
