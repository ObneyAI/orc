# PRD — Reconcile dedup correctness + root-traceable observability

> Local working doc (never staged/committed). Grounded in
> `docs/build-timeline/issues/scale-regroup/` (README = settled grill outcome;
> current-evidence = measured phase-split + forensic; design-intent-ledger =
> locked doctrine). Ordered by story, date-free.

## Problem Statement

Building a single statistical source (pseo — Post-Secondary Employment Outcomes)
into the graph does not finish: the run spent 37m44s and timed out inside
reconcile at window 24 of 65. On the surface it looks like a scale wall —
reconcile recorded **249,970 equivalences** on 18,708 concepts with O(n²)
window-commit growth. It is not a scale wall. The forensic showed:

- The 249,970 are really **138 distinct equivalence edges re-recorded ~1811×**
  (the same edge re-emitted on every resumable-window re-entry).
- **100% of them are wrong**: an institution *entity* is being declared
  `owl:equivalentClass` to each of its distinct outcome *observations* (which
  differ by CIP / degree / cohort / earnings). Transitive closure collapses them
  into 3 mega-classes (66 / 42 / 33) — the store-poisoning failure mode.
- The deciding tier was **`mock-llm-verdict`**: reconcile ran with `:llm-budget 0`
  and no real judge, and instead of surfacing the pair for review (as the
  cascade's own documented contract requires) it let a mock stub *merge* on
  labels+descriptions alone. The KEEP-guards could not save it — the number
  guard reads only labels, type-blocking needs a `:type` that was nil on both
  concepts, and the identity keying-guard fires only for same-type-prefix URIs so
  a cross-scheme entity↔observation pair slips past.

Worse for debuggability: the equivalence events recorded **zero evidence**, so
the only way to learn *why* each merge happened was to replay the concepts
through the cascade. The store could not answer "why did this merge / why is
reconcile slow" on its own.

## Solution

Fix the dedup cascade so it stops producing wrong merges, and make the reconcile
phase root-traceable from the store. All four correctness fixes RESTORE existing
locked doctrine — none introduce new architecture, and none touch embed/index (a
retracted red herring). An instrumentation slice lands first so every subsequent
fix is measurable to its root.

Keystone-first, because the first two alone would have prevented 100% of this
incident:

- **I — Root-traceable reconcile observability (first).** Every equivalence
  event carries the deciding **tier**, the **`:kind`**, and the **evidence** that
  justified the decision. The `reconcile-window-committed` event carries
  per-window **concept + equivalence counts**. Phase start/done markers wrap
  embed, index, and container-profiling. All readable through the real projection
  / decoded event bodies — never a byte-regex.
- **K1 — Zero real-LLM budget never merges.** When the cascade reaches the LLM
  tier with no real judge / exhausted budget, an unconfirmed pair is KEPT and
  surfaced as `:requires-review` — never merged. This is the cascade's already
  documented contract; the code did not honor it.
- **K2 — Cross-`:kind` block.** An entity and an observation may never be
  `equivalentClass`-merged, regardless of shared keys — a category error caught
  before any LLM tier.
- **K3 — Idempotent equivalence recording.** Recording an equivalence for a
  sorted pair that already has one is a no-op, so a resumable-window re-entry does
  not re-emit. Kills the 1811× inflation and the apparent O(n²).
- **K4 — Grain-tuple-aware KEEP-guards.** Concepts carry a populated `:type`, and
  the identity / number guards read the identity-discriminating URI-segment
  grain-tuple (and attributes), not only labels — so two observations differing
  only in cohort / degree / measure KEEP even within one keying scheme.

Acceptance is a real run, not a unit pass: the pseo isolation build finishes,
`:fragmented? false`, equivalences drop to ≈0 wrong, edges land — verified by the
reliable inspector plus the new traceable events. Then the full five-source
spine-then-enrich accretion proof (the standing SL-C goal).

## User Stories

1. As the builder operator, I want reconcile to finish on a single ~18k-observation source, so that the accretion proof is not blocked by a timeout.
2. As the builder operator, I want an institution entity to never be declared equivalent to its outcome observations, so that the graph keeps entities and observations distinct.
3. As the builder operator, I want two observations that differ only in cohort year to stay separate concepts, so that year-over-year outcomes are not silently merged.
4. As the builder operator, I want two observations that differ only in degree level or CIP to stay separate, so that program/degree granularity survives dedup.
5. As the builder operator, I want an Earnings-container observation and a Flows-container observation to never merge, so that distinct measures are not conflated.
6. As the builder operator, I want the cascade to refuse to merge when there is no real judge and no budget, so that ambiguous pairs are reviewed, not guessed.
7. As the builder operator, I want unconfirmed pairs surfaced as requires-review, so that I can see what the cascade could not decide instead of it inventing an answer.
8. As the builder operator, I want an equivalence to be recorded at most once per pair, so that a window re-entry does not re-emit the same edge thousands of times.
9. As the builder operator, I want reconcile cost to track the number of genuine near-duplicate pairs, not the graph size, so that a homogeneous source does not blow up.
10. As a debugger, I want every equivalence event to record which tier decided it and the evidence it used, so that I can explain any merge by reading the store.
11. As a debugger, I want every equivalence event to record its `:kind` (same-as / equivalent-class / …), so that I can tell a collapse from a benign near-match.
12. As a debugger, I want each reconcile window to record how many concepts and equivalences it produced, so that I can see the landing and dedup curve over time.
13. As a debugger, I want embed, index, and container-profiling phases to emit start/done markers, so that a slow run can be decomposed without adding instrumentation after the fact.
14. As a debugger, I want all of this readable through the real projection or decoded event bodies, so that I never resort to a byte-regex that can manufacture a phantom bug.
15. As the builder operator, I want concepts to carry a populated `:type`, so that type-blocking and downstream consumers can rely on it instead of inferring type from the URI.
16. As the builder operator, I want the number/identity guards to read the URI grain-tuple, so that discriminators encoded as URI segments are honored, not only label digits.
17. As the builder operator, I want the existing correct behaviors (genuine duplicate URIs still coincide; legitimate near-matches still recorded and kept) to be unchanged, so that the fix does not over-correct into under-merging.
18. As the builder operator, I want pseo to re-run and finish, `:fragmented? false`, so that I can confirm the wall is gone.
19. As the builder operator, I want pseo's earnings observations to link to institution/program entities once accreted after ipeds, so that the graph is connected, not 18k islands.
20. As the builder operator, I want the full five-source accretion to run in spine-then-enrich order and pass the connectivity + fragmentation checks, so that the end-to-end proof lands.
21. As a maintainer, I want the container-profiling phase measured (start/done) even though its optimization is deferred, so that a healthy run tells us its real share before we invest.
22. As a maintainer, I want the fixes sliced as tracer bullets with the disciplines embedded, so that each can be built, adversarially inspected, and re-measured independently.

## Implementation Decisions

- **The decision seam is `run-cascade`** (the dedup cascade's pure per-pair
  decision function returning `{:tier :verdict :kind :reason}`). K1, K2, and K4
  are changes to its tier chain; it already emits structured tiers/verdicts and
  documents the K1 contract in its own docstring. No new decision surface.
- **K1** — at the LLM tier, when there is no real `llm-fn` (only the mock default)
  or the `:llm-budget` is 0/exhausted, return `:verdict :requires-review` (a KEEP,
  not a merge). The mock verdict must never be the deciding tier for a *merge* in
  a real run. `mock-llm-verdict` stays available for tests via explicit injection.
- **K2** — a cross-`:kind` guard placed with the other structural KEEP-guards
  (before any LLM tier): if the two concepts' kinds are entity vs observation (or
  otherwise incompatible), verdict `:distinct` with a KEEP reason. Uses each
  concept's `:kind`/type, not a hardcoded pair list.
- **K3** — the `record-equivalence` command (and the reconcile near-match path
  that emits `:ontology/equivalence-recorded`) becomes idempotent per sorted
  (source,target,kind) key: if that equivalence already exists in the projection,
  emit nothing. Both emission sites are covered. This preserves the current
  observable set (the same distinct equivalences) while removing re-emission.
- **K4** — populate `:type` on concepts at creation from the model-spec entity
  type (the canonical URI scheme), so type-blocking has real input; and extend the
  identity/number guards to compare the URI-segment grain-tuple (and, where cheap,
  the identity-discriminating attributes) in addition to labels. The identity
  keying-guard must also cover cross-scheme entity↔observation pairs (subsumed by
  K2 for the entity/observation case; K4 handles same-scheme grain siblings).
- **I** — extend the `:ontology/equivalence-recorded` event body with
  `:deciding-tier`, `:kind`, and `:evidence` (the compared fields + why guards
  fired/didn't); extend `reconcile-window-committed` with `:concept-count` and
  `:equivalence-count`; add start/done observability events around embed, index,
  and container-profiling. All additive — existing consumers unaffected; new keys
  optional in the schema.
- **No new architecture.** No embed/index rewrite, no new delta-scoped subsystem.
  The neighborhood-scoped dedup (W5) stays; K1–K4 remove the wrong work that made
  its cost look quadratic. Throughput is RE-MEASURED after, not redesigned now.
- **Enforcement stays doctrine-aligned**: the deterministic layer measures /
  guards / surfaces requires-review; it never mutates a model-spec.

## Testing Decisions

- **What a good test is here:** external behavior of `run-cascade` (input: a
  candidate pair + config; output: `{:tier :verdict :kind :reason}`) and of the
  reconcile/record-equivalence path (input: drafts + prior graph; output: the
  landed concepts + the equivalence events), never internal tier plumbing.
- **K1/K2/K4 — `run-cascade`, extending `s12_dedup_cascade_test.clj`:**
  - K1: a pair reaching the LLM tier with no real `llm-fn` and budget 0 →
    `:verdict :requires-review` (NOT `:merge`). A pair with a real injected
    `llm-fn` still uses it.
  - K2: an entity concept vs an observation concept sharing a key → `:distinct`
    KEEP (never `:merge :equivalent-class`), before any LLM tier.
  - K4: two observations differing only in a cohort / degree / measure URI segment
    → `:distinct` KEEP even under the same keying scheme; two genuinely identical
    grain-tuples → still mergeable; a real distinct-number label case unchanged
    (regression guard for the existing number/negation/entity KEEP tiers).
- **K3 — idempotent recording, extending `resolve_then_commit_test.clj` /
  `reconcile_subbehavior_test.clj`:** recording the same sorted pair twice (and a
  simulated window re-entry) projects exactly one `:ontology/equivalence-recorded`
  for it; the distinct-equivalence set is unchanged vs today; assert by reading
  the projection, not a return value.
- **I — event bodies:** after a reconcile over a fixture, decode the events and
  assert every `equivalence-recorded` carries `:deciding-tier`/`:kind`/`:evidence`,
  each `reconcile-window-committed` carries the two counts, and the embed/index/
  profiling markers appear — using the `connectivity_acceptance` histogram /
  decoded-event pattern (never a byte-regex).
- **Live acceptance (orchestrator, not a unit test):** re-run the pseo isolation
  build; the reliable inspector (`development/src/graph_inspect.clj`) reports
  `:fragmented? false`, the run FINISHES, wrong equivalences ≈ 0, and the new
  traceable events explain any remaining ones. Then the five-source spine-then-
  enrich accretion + connectivity proof.
- **Prior art:** `s12_dedup_cascade_test.clj` (cascade verdicts),
  `resolve_then_commit_test.clj` + `w5_s2_delta_reconcile_test.clj` (reconcile
  landing + equivalences via projection), `connectivity_acceptance.clj` (event
  histogram assertions).

## Out of Scope

- **Embed / index throughput** (the retracted 4.1/4.4 diagnosis) — no rewrite;
  re-measured after the correctness fixes.
- **Container-profiling (Excel POI) optimization** — measured this wave (markers)
  but its optimization is deferred until a healthy run shows its real share.
- **The broader delta-scoped W5-extended line** (judge-on-write processor,
  scheduled sweep, watermark/point-lookup conversions) — parked; revisit only if
  re-measurement shows a genuine cost after correctness lands.
- **Connectivity as a build task** — resolved as throughput-gated + a verification
  item; no new linking mechanism. It is exercised/verified by the accretion proof.
- **A real reconcile LLM judge** — K1 makes budget-0 conservative (review, not
  merge); wiring a production judge for reconcile is a separate decision.

## Further Notes

- The cascade docstring already promised the K1 behavior ("budget exhausted →
  requires-review, NEVER silently merges"); this wave makes the code match the
  contract.
- The four fixes are independent enough to slice as tracer bullets but ordered
  keystone-first so each is re-measured on the pseo build via the new traceable
  events; K1+K2 are expected to remove essentially all of the incident, K3 the
  re-emission, K4 the residual same-scheme grain merges.
- Every slice embeds the Core disciplines verbatim and runs `/inspect-orc` after
  dispatch; `/prototype` is used where a decision (e.g. the equivalence-event
  evidence shape) is cheaper to pin in a snippet than in prose.
