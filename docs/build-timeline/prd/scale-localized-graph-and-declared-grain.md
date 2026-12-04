# PRD — Localized-graph accretion: declared grain, the landing gate, and delta-scoped verification

> Local working-notes. Source: the scale-regroup grill
> ([`../grill-sessions/scale-regroup-grill.md`](../grill-sessions/scale-regroup-grill.md))
> and its evidence dossier
> ([`../issues/scale-regroup/`](../issues/scale-regroup/)). Respects
> ADR-0001 (re-derived view), ADR-0003 (declared observation grain),
> ADR-0004 (surgical truncation). Uses the CONTEXT.md glossary verbatim.

## Problem Statement

I am building one persistent ontology by adding sources one at a time. Two
things are breaking as the graph grows:

1. **A statistical source silently exploded the graph.** An earnings
   spreadsheet that should have contributed ~3,400 observations instead
   minted ~110,000 — one node per spreadsheet row — and then the dedup pass
   generated 1.14M *wrong* merges on top, collapsing genuinely-different
   measured populations because the only thing that distinguished them (the
   cohort year) was buried where the dedup comparison never looked. Nobody
   ever chose how finely to model that source; the node count fell out of
   whichever URI shape the extraction happened to mint, and nothing stopped
   ~110,000 un-verified drafts from landing.

2. **Adding one source costs as much as rebuilding the whole graph.** Every
   incremental source re-reads, re-blocks, and re-judges the entire existing
   graph — so the cost of "add one new fact" grows without bound, and the
   accretion runs die of memory exhaustion or grind for hours on work that
   should track the size of the *change*, not the size of the graph.

I want to add a source and pay only for what that source changed, with the
system refusing — loudly — to land knowledge it could not verify.

## Solution

Six coordinated changes, dependency-ordered, each shippable and verifiable
on its own:

- **W1 — Sampling that cannot be starved.** Classify a container's shape
  from *exact* streamed column statistics over the whole container (bounded),
  not the first 64 rows off the top. Persist the shape verdict as an event
  so it is never a mystery in forensics again.

- **W2 — Declared observation grain.** The model that decides how to model a
  source declares the observation's identifying dimensions (its grain-tuple)
  as a first-class contract. Canonical identity is minted from that
  declaration; the deterministic layer validates that what landed matches the
  declared grain, and re-asks the model when it does not — it never rewrites
  the model's decision.

- **W3 — The identity KEEP-guard.** Two concepts that share an identity
  keying scheme but carry different key values are distinct *by definition* —
  the dedup cascade keeps them apart with zero further work, closing the
  blind spot that merged 1.14M distinct populations.

- **W4 — The landing gate.** A source may not land more drafts than the
  identity machinery verified. The probe runs to completion (probes are now
  milliseconds); a stall — never a clock — is the only thing that stops it;
  and any unverified draft fails the source loudly rather than landing
  silently. A recorded override exists for deliberate bulk loads.

- **W5 — The delta keystone.** The dedup blocking neighborhoods become a
  persisted read model, so a new concept's dedup cost is its bucket, not the
  graph. Judge-on-write handles the delta; a scheduled sweep catches
  transitive merges. The whole-graph size probes and count digests that feed
  the loop become maintained watermarks instead of full scans.

- **W6 — Hygiene.** Every fire-and-forget processor future fails its node
  honestly on any Throwable (not just Exception), and long-running delegate
  work is bounded by progress, not by a wall clock.

## User Stories

### Sampling and shape classification (W1)

1. As a graph builder, I want a container's shape classified from exact
   statistics over the whole (bounded) container, so that a sorted
   spreadsheet is not misread as an entity table because its first rows
   happen to hold distinct key values.
2. As a graph builder, I want the same source to receive the same shape
   verdict on every run, so that downstream grain and enforcement decisions
   are stable and reproducible.
3. As a graph builder, I want the shape verdict (and the statistics behind
   it) persisted as an event, so that when something goes wrong I can read
   what the classifier decided from the store instead of guessing.
4. As a graph builder, I want the statistics pass bounded (a large container
   is sampled up to a ceiling, above which the ceiling's worth of rows is the
   evidence), so that classification of an enormous container stays cheap.
5. As a graph builder, I want a container above the statistics ceiling to
   record that its verdict rests on a bounded sample, so that the honesty of
   the verdict is legible.

### Declared observation grain (W2)

6. As the modeling step, I want to declare an observation's entity-type and
   its grain-tuple (the qualifier dimensions that identify one observation),
   so that how finely a statistical source is modeled is a deliberate
   decision, not an accident of URI shape.
7. As a graph builder, I want an observation's canonical URI minted from its
   declared grain-tuple values, so that identity is exact and two rows at the
   same grain resolve to the same node.
8. As a graph builder, I want dimensions left out of the grain-tuple carried
   as qualifier attributes on the observation, so that finer detail is
   retained without multiplying nodes.
9. As a graph builder, I want the deterministic layer to validate that the
   number of landed observations matches the number of distinct declared
   grain-tuples, so that a grain violation is caught before it poisons the
   graph.
10. As a graph builder, I want a grain violation to re-ask the model (with
    the observed cardinality as evidence), not to rewrite the model-spec, so
    that enforcement never repeats the correction-overreach that regressed
    clean sources.
11. As a graph builder, I want the expected observation volume to be legible
    from the declared grain before landing (the product of the declared
    dimensions bounds it), so that the landing gate has a principled
    expectation to check against.
12. As a graph builder, I want a declared grain change on re-land to behave
    as an idempotent re-land (new grain → new canonical URIs → reconcile),
    so that re-modeling a source is safe.
13. As a graph builder, I want an observation's label to render its grain
    values, so that a human or a judge can tell two observations apart at a
    glance.

### The identity KEEP-guard (W3)

14. As the dedup cascade, I want two concepts of the same entity-type with
    the same keying scheme but different key values to be kept apart with
    zero further work, so that distinct measured populations are never merged.
15. As the dedup cascade, I want the identity KEEP-guard to fire *only* when
    the two concepts' keying schemes match, so that legitimate cross-source
    merges (different schemes for the same real thing) still reach the
    resolving tiers.
16. As a graph builder, I want the identity KEEP-guard evaluated among the
    first, cheapest guards (beside disjointness), so that it costs no LLM
    calls and short-circuits the common case.
17. As a graph maintainer, I want the guard verified against the actual
    poisoned pairs from the incident, so that I have proof it refuses the
    exact merges that happened.

### The landing gate (W4)

18. As a graph builder, I want every non-exact draft probed against the graph
    before landing, so that identity is checked rather than assumed.
19. As a graph builder, I want the probe pass to run to completion by default
    rather than stopping at a fixed count, so that a large but legitimate
    source is fully verified now that probes are cheap.
20. As a graph builder, I want the probe pass stopped only by a genuine stall
    (no progress within a window), never by a wall clock while progress
    continues, so that I stop burning time on retry-before-it-would-finish.
21. As a graph builder, I want any draft that reached landing neither
    exact-resolved nor probed to fail the source loudly with the counts, so
    that an unverifiable source never lands silently.
22. As a graph builder, I want a failed source to leave the manifest
    un-advanced (so the next run retries it) and the store un-poisoned, so
    that a bad source is a clean stop, not a mess to clean up.
23. As a graph builder, I want an explicit, recorded override that permits an
    unverified bulk landing, so that a deliberate load is possible and
    auditable.
24. As a graph builder, I want the probe-completion decision derived from the
    same honest coverage report the pass already produces, so that the gate
    and the report cannot disagree.

### The delta keystone (W5)

25. As a graph builder, I want the dedup blocking neighborhoods maintained as
    a persisted read model folded from concept events, so that a new
    concept's dedup candidates are found by bucket lookup, not by re-blocking
    the whole graph.
26. As a graph builder, I want a new or changed concept judged against only
    its blocking neighborhood on write, so that reconcile cost tracks the
    change rate, not the graph size.
27. As a graph builder, I want a scheduled sweep that catches merges made
    visible only by a later bridging concept (A≈B once C arrives), so that
    delta judging does not miss transitive equivalences.
28. As a graph builder, I want per-concept content fingerprints so the sweep
    skips pairs whose content has not changed, so that repeated sweeps cost
    only what actually changed.
29. As a graph builder, I want the graph-size deltas and the count digests
    the loop consumes served from maintained watermarks, so that the loop
    stops paying a full graph scan just to learn a number.
30. As a graph builder, I want the handful of whole-map reads on the
    accretion path converted to point lookups or per-source key-set folds, so
    that "does this URI already exist" costs a lookup, not a materialization
    of the graph.
31. As a graph builder, I want the reconcile pass over a growing graph to
    produce an equivalence-event count that tracks the new source's size, so
    that a five-source build does not accumulate super-linear dedup events.

### Hygiene (W6)

32. As a graph builder, I want every fire-and-forget processor future to
    convert any Throwable (including memory errors) into an honest node
    failure, so that a worker death surfaces as a failed node instead of a
    silent hang.
33. As a graph builder, I want long-running delegate work bounded by lack of
    progress rather than a fixed deadline, so that slow-but-advancing work
    finishes instead of timing out into a retry that costs more than waiting.

### The proof (post-wave, tracked here for closure)

34. As the project owner, I want the earnings source to re-land at its
    declared grain on the restored clean graph, so that the five-source
    accretion completes and the approach is proven end-to-end.

## Implementation Decisions

### W1 — Exact bounded-stream column statistics + persisted verdict

- The container shape classifier consumes **exact per-column distinct counts
  and numeric fractions** computed by one streaming pass over the container,
  bounded by a ceiling (the full container when below the ceiling; the
  ceiling's worth of rows above it). This replaces the fixed 64-row,
  offset-0 sample as the classifier's evidence base. The classifier's
  decision rules (thresholds separating entity / long-form / wide-stats /
  bridge / reference) are unchanged — only the statistics feeding them
  become exact.
- The container-shape verdict, the statistics behind it, and a
  `bounded-sample?` flag are **emitted as an event** at classification time
  (a new ontology event type), projected into a read model keyed by source +
  container.
- Reuse the existing streaming-row machinery of the source-access tools; the
  bounded-stats pass is the aggregating variant of the sampler that already
  exists.

### W2 — Declared observation grain (ADR-0003)

- The model-spec contract gains a first-class **declared-grain** field: for
  an observation entity-type, the model declares `{entity-type, grain-tuple}`
  where the grain-tuple is an ordered set of qualifier-dimension field names.
  This sits beside the existing `:entity-types` / `:uri-keying-fields` /
  `:grain-strategy` fields and follows the same tolerant-parse discipline.
- **Canonical observation URIs** are minted from the declared grain-tuple
  values via the existing canonical-URI mechanism — the observation's keying
  scheme *is* its grain-tuple. Dimensions not in the grain-tuple are written
  as qualifier attributes.
- The **grain-conformance gate** reuses the resilience `:gate` +
  robust-re-ask machinery (the same shape as the existing per-container
  sanity gate): the extraction/apply step counts distinct declared
  grain-tuples over the streamed rows and the distinct minted observation
  URIs; a landed-observation count that materially exceeds the distinct
  grain-tuple count fails the gate, which re-asks the robust author with the
  observed cardinality as feedback. The deterministic layer **never mutates
  the model-spec** — it measures and re-asks.
- Observation **labels render their grain values** (a formatting concern in
  the transform/label step), for legibility — not for identity.
- The reference grain for the earnings source is the 4-dimension tuple
  (institution / instructional-program / degree-level / cohort); industry and
  geography are qualifier attributes, revisited only if the CQ gate proves
  they cannot be answered that way.

### W3 — The identity KEEP-guard

- A new KEEP-guard tier is added to the dedup cascade's cheapest-first
  guards, evaluated in the shared pure prefilter/verdict path (where the T1
  disjointness guard already lives, so it costs zero LLM calls and applies
  identically in the pre-filter and the cascade command).
- **Guard rule:** if two candidates share an entity-type AND the same
  identity keying scheme (the vocabulary's uri-keying-fields for that type,
  or the grain-tuple for an observation) AND their key *values* differ →
  verdict `:distinct`, kind `keep`, reason `identity-values`. No further
  tiers.
- **Boundary:** the guard fires only when the keying schemes match. Candidates
  with different schemes fall through untouched, preserving the cross-source
  merging the cascade exists to do.
- The guard reads the keying scheme from the shared discovered vocabulary /
  the declared grain — the same source of truth W2 establishes — so the two
  slices share one notion of "what identifies this type."

### W4 — The landing gate (probe-to-completion, progress watchdog, loud fail)

- The check-before-mint probe **runs to completion over all non-exact drafts
  by default**; the fixed draft cap is removed as the normal bound (probes
  are milliseconds after the embedding-matrix hoist + late-interaction
  opt-out).
- The only stopping condition is a **progress watchdog**: the pass tracks
  probes-completed and aborts only when no progress is made within a window.
  Wall-clock ceilings are removed from this path. (The same
  progress-over-ceilings principle is applied to delegate derefs in W6.)
- **Inverted abort semantics:** a stall no longer degrades to landing
  unprobed. After the pass, `unverified = total-non-exact − probed`; any
  unverified draft (beyond zero) **fails the source** with the counts, via
  the existing per-source honest report. The manifest does not advance; the
  store is not written.
- An explicit `:allow-unverified-landing` option permits a bulk landing; when
  used, the source report records that it was used.
- The gate lives in the reconcile subbehavior, between the probe pass and the
  landing loop, reading the probe's existing `:probe-coverage` report so the
  gate and the report share one source of truth.

### W5 — The delta keystone (persisted blocking index → judge-on-write → watermark batch)

- **Persisted blocking index (the keystone):** a `defreadmodel` folds concept
  created/updated events into MinHash/LSH **bucket membership**, replacing the
  per-call in-memory re-blocking of the whole concept set. A new concept's
  candidate neighborhood is a bucket lookup. The index is derived data,
  rebuildable from the concept events (an index artifact of the same class as
  the late-interaction index — never a source of truth).
- **Judge-on-write:** a `defprocessor` probes a newly-created/updated
  concept's bucket neighborhood and dispatches the dedup cascade for just
  those candidate pairs, so reconcile cost tracks the change rate.
- **Scheduled sweep:** a `defperiodic`/`defprocessor` sweep re-checks buckets
  for transitive merges (A≈B visible only after bridging C lands), gated by
  per-concept **content fingerprints** so unchanged pairs are skipped.
- **Watermark / point-lookup batch** (rides the same maintained-view pattern):
  the evolver's before/after graph-size counts and the CQ-gate count digests
  are served from maintained counts instead of full scans; the whole-map
  reads on the accretion path (existing-by-uri at landing, pre-existing
  triples, pre-existing URIs, attribute buckets, graph-context inputs) become
  point lookups or per-source key-set folds. The relationship side of the
  CQ evidence read is brought to parity with the already-streamed concept
  side.
- Ordering within W5: the persisted index lands first (it is the keystone the
  judge-on-write and sweep depend on); the watermark/point-lookup conversions
  are independent and can land in any order behind it.

### W6 — Hygiene

- Every fire-and-forget processor future (the repl-researcher session runner
  and its siblings) wraps its body to convert **any Throwable** — including
  `OutOfMemoryError` and other Errors the current `catch Exception` misses —
  into an honest `fail-node-execution`, so a worker death is a failed node,
  not a silent unresolved tick.
- The delegate deref path is bounded by a **progress watchdog** rather than a
  fixed deadline, mirroring W4: work that is still advancing is never killed;
  only a genuine stall aborts (and aborts honestly).

## Testing Decisions

Good tests here assert **external behavior through public seams** and survive
refactors. Every wave reuses a test pattern already in the ontology brick.

- **W1:** `classify-container-shape` is a pure function — assert verdicts
  directly on constructed statistics, including the sorted-sheet case that
  fooled the sampler (a synthetic container whose first N rows hold distinct
  keys but whose full distribution repeats). Assert the persisted verdict via
  append-events → project (the read-model pattern). Prior art: the
  `container-shape` tests.
- **W2:** test the declared-grain contract through the model-spec
  parse/normalize path (a declared grain-tuple survives the tolerant parse);
  test canonical observation URI minting as a pure function (same grain
  values → identical URI; different grain values → different URI); test the
  grain-conformance gate through the per-container delegate function against
  an in-memory Grain store — a row-grain transform on an observation source
  trips the gate and re-asks; a correctly-declared-grain transform passes.
  Prior art: the wide-stats-guard tests (gate red/green through the delegate),
  the malformed-draft-accounting tests (in-memory store + projection).
- **W3:** the guard is a pure verdict function — assert `:distinct`/`keep` for
  same-scheme-different-values, and assert fall-through (guard does not fire)
  for different-scheme pairs. **Also load the real poisoned cohort-year pairs
  from the pre-surgery backup store and assert the guard refuses each** — the
  incident becomes a regression fixture. Prior art: the `dedup-cascade` tests.
- **W4:** through `check-before-mint-probe` / `reconcile!` on an in-memory
  store: a source with unverifiable drafts fails loudly and does not advance
  the manifest / write the store; a fully-verifiable source lands; the
  override permits a bulk landing and records it; the progress watchdog aborts
  a stalled pass but not a slow-but-advancing one (inject a slow probe). Prior
  art: the embedding-matrix-hoist probe tests.
- **W5:** the blocking index is a read model — append concept events, project,
  assert bucket membership and that a new concept's neighborhood is found
  without a whole-graph pass (a with-redefs counter proving the old
  whole-graph re-block is not invoked, mirroring the matrix-hoist
  stream-count assertion). Judge-on-write: appending a near-duplicate concept
  triggers exactly the neighborhood cascade, not a full re-block. Watermark
  reads: the maintained count equals the projected count on every fixture
  (state-invariance, the streaming-slice discipline).
- **W6:** inject a Throwable into a processor future and assert a
  `fail-node-execution` event results (not a hung tick); inject a stalled vs
  a slow-but-advancing delegate and assert the watchdog fires only on the
  stall. Fault injection through the node executor.

Every wave runs the full `clj -M:poly test brick:ontology` (and
`brick:orc-service` for W6) gate — the poly gate, not `:dev:test` alone —
and each dispatched slice is adversarially re-verified before it is trusted.

## Out of Scope

- **Store surgery** — approved and runs *before* this wave (ADR-0004); it is
  a one-time restore, not part of the wave's implementation.
- **Retrieval-cost localization** — the lexical inverted index, incremental
  late-interaction indexing (the whole-corpus re-encode), and the incremental
  adjacency/BFS cache. Real, but each needs its own machinery; parked behind
  the accretion-cost wave.
- **The delta-aware CQ gate** — re-evaluating only the competency questions
  whose evidence neighborhoods changed. Genuinely hard; its own design.
- **Ingestion streaming** — the large per-node completion events
  (accumulate-then-emit) are ugly but not blocking; deferred.
- **The self-improving / evolutionary component split and the docs overhaul**
  — sequenced *after* the proof, not part of this wave.
- **The mention-log re-derived view (ADR-0001)** — the full order-independence
  re-architecture remains accepted-but-unbuilt; this wave makes source
  ordering safer (declared grain + spine-then-enrich) without building it.
- **Upstream LLM-client fixes** — the unbounded-deref / stream-read hazards in
  the LLM client are real but not on this critical path.

## Further Notes

- **Why the order matters.** W1 → W2 → W3 → W4 → W5 → W6 is a dependency
  chain, not a preference: stable shape verdicts (W1) are what make declared
  grain (W2) reliable; the declared keying scheme (W2) is what the identity
  KEEP-guard (W3) and the landing gate (W4) read to decide identity; the
  delta keystone (W5) makes the reconcile pass those gates run in affordable
  at scale. W6 is small and can land alongside any slice.
- **The two defenses are independent by design.** W2's grain-conformance gate
  catches an explosion at *extraction* (per container, before drafts exist);
  W4's landing gate catches it at *reconcile* (before drafts land). A failure
  that slips one is caught by the other — the incident slipped *both*
  (starved sampler → wrong shape → no grain declaration; probe-as-signal → no
  landing gate), which is why both are in this wave.
- **The incident is the acceptance fixture.** The pre-surgery backup store is
  kept precisely so W3 and W4 can be tested against the real poison, not just
  synthetic cases — proof that the exact merges and the exact over-landing are
  refused.
- **Grounding discipline.** Every claim in the source dossier carries a
  file:line, doc section, or store query; the implementing slices inherit
  that standard — shape-valid (Malli / DSL-parse) is the floor, real-task
  verification on the restored graph is the ceiling.
