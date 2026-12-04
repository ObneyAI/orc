# DS-5 — The watermark/point-lookup batch: no more O(graph) reads for numbers

## Context
Beyond dedup, the accretion hot path and the CQ loop still pay whole-graph
(or whole-store) reads for things that are either a SINGLE NUMBER or a
POINT LOOKUP. Each conversion below follows one proven pattern — fold events
into a maintained view; read the view — with a parity-oracle test
(maintained value == recomputed value on a fixture). The conversions are
INDEPENDENT and parallelizable; each is a micro-slice.

## The conversions (each with its parity oracle)

| # | Target | Today | Convert to |
|---|---|---|---|
| D1 | the evolver's graph-size probe (before/after EVERY CQ-loop iteration — 2×O(G)/iteration) | full concept + relationship counts | a maintained `graph-size-counts` read model `{ontology-id {:concepts n :relationships n}}` |
| D2 | the CQ evidence render's concept-type digest (O(G) per CQ) | `frequencies` over ALL concepts | a maintained `concept-type-prefix-counts` read model |
| D3 | the CQ evidence render's predicate digest (O(rels) per CQ) | `frequencies` over ALL relationships | a maintained `predicate-counts` read model |
| D4 | reconcile's `pre-existing-uris` (O(G) per source) | `set (map :uri (get-concepts …))` | a maintained URI-set read model (this IS the exact-URI fast-path set) |
| D5 | landing's `existing-by-uri` occurrence-merge read (O(G) per batch) | whole-ontology scan filtered to touched URIs | per-URI point lookups over the touched-URI delta |
| D6 | landing's `pre-existing-triples` relationship dedup (O(all rels) per batch) | whole-STORE relationships scan | a maintained `relationship-triples` membership read model |
| D7 | reconcile's relationships count read | whole-store filtered scan for a count | reuse D1's count; keep the scan only where actual triples are needed |
| D8 | attribute-reconcile's existing-side bucket build (O(G·attrs) per source) | re-bucket ALL existing concepts' attributes | delta-side only + a cached/maintained existing-side bucket |

Also: V18 endpoint-existence checks become point lookups on the delta's
endpoints (the same seam as D5).

## Acceptance (every slice)
- Parity oracle: the maintained view equals the recomputed full-scan value on
  every fixture (state-invariance, the streaming-slice discipline).
- A counter proves the full scan is GONE from the converted call site.
- Behavior byte-identical (same numbers, same landings, same verdicts).

## Dependencies
None on DS-3/DS-4. Land in any order, in parallel. D1-D3 remove the CQ-loop's
per-iteration O(G) tax and are the highest-leverage for the evolver loop; D4-D6
remove the per-source landing scans.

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
