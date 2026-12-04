# ME-1 — Idempotent `auto-embed!` (kill the 2× embed)

**Type:** AFK · **Blocked by:** None — can start immediately.

## What to build

`deterministic_skeleton/auto-embed!` re-embeds the whole graph that `embed+index!`
(`delegate-embed!`, the per-source path) already embedded — because `auto-embed!` has NO
already-embedded skip, while `embed+index!`'s `embed-concepts!` uses the GC-12
`select-concepts-to-embed` (reads the `:ontology/concept-embedded` projection, skips
already-embedded). Result: `concept-embedded` = 2 × concepts (119k for 59,608).

Make `auto-embed!` GC-12-idempotent: read the already-embedded URI set (via
`concept-stream/reduce-concept-embeddings ctx ontology-id`, the same primitive
`embed+index!` uses) and skip those concepts — so whichever embed pass runs second embeds
only NEW concepts (0 in the single-source flow). Behavior across the whole build is
unchanged (every semantic concept still embedded exactly once); only the redundant
re-embed disappears.

Note: `auto-embed!` already computes ONE batch + lands via the precompute command (the
prior single-pass fix). This adds the *already-embedded* filter on top of the existing
blank-text filter — mirror `select-concepts-to-embed` (spine-code-node exclusion + the
already-embedded set), don't fork it (make it public + reuse, or replicate minimally).

## Acceptance criteria

- [ ] Unit (DJL-free, injected batch capability): with N concepts already embedded (directly-landed
      `concept-embedded` events), `auto-embed!` embeds ZERO of them (`:embedded-count` counts only NEW),
      and the batch capability is called only for the NEW set.
- [ ] Behavior-preserving: on a FRESH graph (nothing embedded) `auto-embed!` still embeds all — the
      final embedded set is identical to today.
- [ ] Live QA (my /inspect-orc): a bounded O*NET build lands `concept-embedded` == `concept-created`
      (1×, not 2×) — read from the store, oid verified from tags.
- [ ] Ontology brick gate green; existing `skeleton_auto_embed_perf_test` + `embed_index_subbehavior_test` stay green.

## Handoff / prototype / tdd cadence

No prototype needed (the pattern exists in `embed+index!`). Straight /tdd: red (already-embedded
concept gets re-embedded today) → green (skip). Then I /inspect-orc (re-read + bounded live build +
event count).

## Disciplines (verbatim — a subagent MUST NOT skip)

- **Never assume. Chase to ROOT CAUSE.** No band-aids. Rule out the harness (verify `concept-embedded`
  count from the real store, oid from `event_tags`).
- **TDD: red → green → refactor, one test at a time.** Test behavior through PUBLIC interfaces (the
  landed `concept-embedded` projection / `:embedded-count`), not internals.
- **Injected-capability seam pattern** — the batch-embed capability is injected (DJL-free tests).
- **Durable tests AND live QA** — the bounded build's 1× embed count is the QA; the unit test guards it.
- **Behavior-preserving is the bar** — the FINAL embedded set is byte-identical; only the redundant pass goes.
- **Report faithfully.** Commit-LOCAL only, never push. `clj -M:poly test brick:ontology` gate + `:dev:test`.
  JVM hygiene (`pgrep -f`, one bounded build, detached, 0 orphans). Key = env var. This issue file is local-only.
