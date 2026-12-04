# DS-3 — Judge-on-write: continuous, event-driven neighborhood adjudication

## Context
The keystone delta-scoped the IN-BAND reconcile pass (the per-source
`reconcile-graph!` call). DS-3 adds the CONTINUOUS tier: a Grain
todo-processor that, whenever a concept is created or updated, adjudicates
just that concept's blocking-index neighborhood — so dedup keeps up with the
graph as it changes, event-driven, at O(change) cost, without waiting for the
next batch pass. Steady-state, the in-band pass becomes largely a no-op
(pairs already adjudicated); it stays as the deterministic entry point.

## The exact change
- A `defprocessor :ontology judge-on-write` subscribed to
  `#{:ontology/concept-created :ontology/concept-updated
  :evolutionary/concepts-extracted}`. For each new/changed URI: read the
  persisted blocking index's `candidate-neighborhood`, HYDRATE the light
  concepts from the PROJECTION (the same point-lookup + coercion the keystone
  uses — the index's `:by-uri` misses edge-sourced `skos:broader`, so it is
  NEVER the cascade input), run the pure `prefilter-verdict`, and dispatch
  `:ontology/run-dedup-cascade` for survivors.
- **The idempotency gate (blocking, inside this slice):** the batch path folds
  ordered survivor contributions into ONE accumulated evidence event per
  concept; the processor emits incrementally. BEFORE shipping, verify the
  accumulated-evidence fold is commutative/idempotent under both orders (a
  re-adjudicated pair must not double-count or diverge the evidence read
  model). If it is not, fix the fold first or park DS-3 — the keystone's
  in-band delta pass already carries O(change), so DS-3 is an optimization,
  never worth an evidence-correctness regression.
- Coexists with `reconcile-graph!` permanently (ratified): batch = the
  deterministic reconcile entry point; processor = the steady state. Every
  downstream effect is idempotent by construction (equivalence pairs are sets;
  re-mint is a projection no-op), so double-judging costs a redundant
  deterministic verdict, never a wrong one.
- Respect event ORDER around V18: an implied endpoint minted by integrity
  emits its own concept-created → gets its own neighborhood probe.

## Acceptance (the load-bearing tests)
1. Replaying a source's concept-created stream through the processor emits
   the SAME equivalences as the batch delta pass over the same store
   (verdict parity).
2. A `with-redefs` counter proves per-event work is O(bucket) — the
   whole-graph re-block is never invoked.
3. The idempotency gate: batch-then-processor and processor-then-batch over
   the same events converge to the SAME evidence read-model state.
4. The identity KEEP-guard and all cascade tiers untouched (pair GENERATION
   only — pinned by verdict parity).

## Dependencies
Keystone (landed). Nothing else. DS-4 depends on this slice's
pair-adjudication event (define `:ontology/pair-adjudicated` here or in DS-4
— whichever slice lands first carries it).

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
