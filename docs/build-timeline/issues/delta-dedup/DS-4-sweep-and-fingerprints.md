# DS-4 — Scheduled sweep + pair-verdict fingerprints (transitive merges, cheaply)

## Context
Delta judging (the keystone + DS-3) adjudicates each concept against its
neighborhood AT ADD/CHANGE TIME. It structurally misses TRANSITIVE merges: a
merge that rewrites a canonical concept's label changes its band-keys → new
bucket membership → its NEW bucket-mates were never judged against the new
content (A≡B only visible after bridging C). DS-4 is the safety net: a
scheduled sweep re-judges buckets whose membership or member-content changed
since the last sweep — gated by fingerprints so an unchanged pair is never
re-judged. The sweep costs O(what changed), not O(graph).

## The exact change
- A `defperiodic :ontology dedup-sweep` (low-frequency cron — the knob; DS-3
  carries the steady state) that emits ONE `:ontology/dedup-sweep-requested`
  per ontology, paired with a `defprocessor` that does the work (the
  defperiodic docstring's prescribed split).
- **Per-concept content fingerprint** = hash over exactly the fields that can
  flip a cascade verdict: label, description, type, broader (label drives the
  text tiers; description the desc-agreement tiers; type the type-blocking
  tier; broader the disjointness guard). Stored on the blocking-index
  `:by-uri` entry (it already folds those fields — zero extra events).
- **Pair-verdict fingerprint read model**: a new
  `defreadmodel :ontology pair-verdict-fingerprints` keyed by the unordered
  URI pair → `{:fp-a :fp-b :verdict}`, folded from a lightweight
  `:ontology/pair-adjudicated` event emitted at adjudication time (the
  cascade loop already has `:a-uri`/`:b-uri`/`:verdict` in hand). RATIFIED:
  a DEDICATED read model — the existing evidence ledger is per-CONCEPT
  aggregates and cannot answer "were THESE TWO unchanged since their last
  verdict"; do not overload it.
- The sweep: for each bucket with changed membership/fingerprints since the
  last sweep, enumerate its pairs, SKIP any pair whose recorded
  `[fp-a fp-b]` matches current, prefilter + cascade the rest.

## Acceptance (the load-bearing tests)
1. The transitive fixture: A and B non-adjacent until C merges and rewrites a
   canonical label → the sweep surfaces A≡B that add-time judging alone
   missed.
2. The no-change fixture: a sweep over an unchanged graph dispatches ZERO
   cascade commands (proven by a counter) — fingerprint memoization works.
3. A changed concept re-fingerprints and ONLY its affected pairs re-judge.
4. Verdict parity: everything the sweep emits equals what a whole-graph
   re-block would have found for those pairs.

## Dependencies
DS-3 (or land the `:ontology/pair-adjudicated` event here first — the batch
path can emit it too, so DS-4 is buildable before DS-3 if sequencing flips).

## Disciplines (verbatim — apply all)
- Never assume. Chase every bug to its ROOT CAUSE. No band-aids, no
  "probably," no jumping to conclusions. Reproduce → minimize → fix the
  actual cause. Rule out the harness itself.
- TDD for real logic: red → green → refactor, one test at a time. Vertical
  tracer-bullet slices. Test behavior through public interfaces.
- Injected-capability seam pattern: keep logic pure; inject effects as
  capabilities that default to the real impl and are faked in tests.
- Durable tests AND live QA: a passing unit test is necessary, not
  sufficient — drive the real thing before declaring done.
- Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY
  verify it (run /inspect-orc). Never trust a subagent's "done / all green."
- Report faithfully — including your own mis-steps and anything unverified.
