# Current evidence — the wave that moved the blocker

Grounds the README's "what the first wave settled" and "the remaining disease".
All measurements below are from the RELIABLE inspector
(`development/src/graph_inspect.clj`) reading the REAL read-model projection
(`rm/get-concepts`), not a byte-regex over the Fressian event blobs — a byte
regex earlier manufactured a phantom "first-char-strip" corruption bug by
matching lowercase substrings inside labels, so raw greps are not trusted here.

## The landed wave (per-item, against the original grill agenda)

Slice codenames are the task-tracker labels; the SUBSTANCE is what matters:

- **Container sampling** — exact per-column stats + a persisted shape verdict
  replaced the first-64-rows/offset-0 sample. (`container_select.clj` exact
  stats; W1.)
- **Grain floor + treatment** — a cross-container reference signal (foreign-key
  overlap + cardinality + role: entity / subordinate / vocabulary), a
  subordination grain-floor that flags a proven-subordinate container minting at
  row grain, and a treatment proposal (2 FKs → edge, FK+measures → observation,
  etc.). Enforcement is gate + re-ask — the deterministic layer never mutates the
  model-spec. (`container_select.clj` reference-signal; `extract_subbehavior.clj`
  grain-floor; SL-A1/A2/A3, SL-B7.)
- **Declared observation grain + canonical URIs + conformance gate** — W2.
- **Resolve-identity-then-commit** — per bounded window, resumable, watermarked,
  crash-consistent + chunk-invariant. (`reconcile_subbehavior.clj`
  `resolve-then-commit!`; `identity_resolution.clj`; ADR-0005; SL-B1/B2/B4.)
- **Well-formedness guard** — structural type/URI predicate, quarantine +
  systemic-fraction loud-fail. (SL-B3; see residue below.)
- **Progress watchdog made honest** — the windowed reconcile emits per-window
  stream heartbeats so the stall watchdog no longer false-cancels a progressing
  reconcile; abort only when progress STOPS, never on a clock. (SL-B5.)
- **CQ-loop futility** — a focal close that adds no new distinct concept and
  improves no CQ verdict marks the CQ unanswerable, so the loop terminates via
  `:all-remaining-unanswerable` instead of re-extracting to the iteration cap.
  (SL-B6.)
- **Type-name canonicalization (naming fragmentation)** — a deterministic
  `:code` node between Model and Extract snaps a singular/plural type-name
  variant to the already-landed scheme (discriminator = same-keying AND
  near-inflection-name; no pluralization library), so re-extraction passes mint
  ONE URI scheme. (`vocabulary_binding.clj` `canonicalize-model-spec`;
  `central_evolver.clj` `canonicalize-model-spec-node` pipeline step; Bug-B.)
  - Verified: `brick:ontology` gate green (0 failures/errors); unit test proves
    a plural-typed draft mints the singular landed scheme; the discriminator
    rejects both a stem-prefix coincidence and a same-keying-but-unrelated-name
    coincidence.

## Live isolation builds (greenfield, one source, reliable inspector)

| Source | Result | Concepts | Fragmented? | Notes |
|---|---|---|---|---|
| crosswalk | reconcile success | (small) | false | clean terminate |
| wages | reconcile success | 746 | **false** | 744 `occupation` + measures; was 2977 across a 744-way `occupationstatistic`/`occupationstatistics` split before Bug-B |
| pseo | **did not finish (39-min harness deadline)** | 18,691 | false | 18,687 `academicoutcomecohort` (one scheme), 3 `educationalinstitution`, **0 relationships**, 1 malformed `cohort::::::` |

### wages — Bug-B confirmed, with an honest caveat
Post-fix the wages graph is clean: `:fragmented? false`, 746 concepts (down from
2977), no near-duplicate type-prefixes, and the CQ loop terminated
`:all-remaining-unanswerable` instead of churning to the iteration cap. CAVEAT:
this run modeled wages WITHOUT reifying a separate observation type at all (744
`occupation` + measures, zero `occupationstatistic` concepts) — LLM run-to-run
variance — so it did not emit the plural variant and therefore did not positively
exercise the cross-pass SNAP. The snap behavior is guarded by the unit test; a
positive live exercise awaits a run that reifies the observation across passes.

### pseo — the observation-scale wall + the connectivity gap
The build ran the full 39-minute harness deadline and was terminated mid-flight
(not a clean status). What the mid-flight store shows:
- **Grain floor holds:** 18,687 `academicoutcomecohort` at a deliberate
  observation grain, ONE scheme — down from the ~110k row-grain over-extraction
  the wave targeted. No naming fragmentation.
- **Does not finish:** measured phase split (reconstructed from the store's
  node-lifecycle + equivalence events; total wall 37m44s, 18:22:58 → 19:00:42):
  | phase | wall | note |
  |---|---|---|
  | **reconcile (dedup/identity)** | **25.5 min (67%)** | timed out at window **24 of 65**; never completed |
  | **container profiling / shape-classify** | **10.5 min (28%)** | UNINSTRUMENTED blind spot — Excel POI load of ~90k rows + per-column profiling |
  | survey + model + extract + rest | ~1.5 min | noise |

  This RETRACTS the earlier inventory-inference that the embed/index stage
  (4.1/4.4) was the wall — those emit no events and are not measurably
  significant. The real wall is the **reconcile dedup cascade**: **249,970
  `equivalence-recorded` events** on 18,708 landed concepts (~13 per concept;
  ~130k in the final window alone), with window-commit intervals growing **10s →
  88s → 220s (textbook O(n²))**. The CQ loop ran **1 pass, 0 re-extractions** —
  it never looped; it got stuck in reconcile. Whether those 249,970 equivalences
  are WRONG (distinct wide-stats observations merged — a KEEP-guard violation,
  the store-poisoning failure mode) or RIGHT-but-costly is under forensic
  investigation (README open question 1). Secondary finding: embed / index /
  reconcile-internals have NO events — an instrumentation gap the grill must
  close before those phases can be measured at all.
- **Disconnected:** 18,687 observations, 3 institutions, 0 relationships. In
  isolation there is no prior graph for the observation's entity-dimensions
  (institution / program / cohort) to resolve to. Whether the accretion order
  (pseo after ipeds) closes this, and whether same-sheet dimensions should be
  reified as entities regardless, is README open question 2. How much of the
  0-relationships is this gap vs the run timing out before relationship
  reconcile is UNCONFIRMED — the grill should decide how to disambiguate.

## Re-measure after the reconcile-dedup correctness wave (I + K1 + K2 + K3 + W3)

The correctness wave landed (root-traceable observability; budget-0-never-merges;
cross-`:kind` block + `:type`/`:kind` population; idempotent equivalence recording;
the pre-existing W3 keying-guard already covers grain-tuple siblings, pinned by a
K4 regression test). A fresh pseo isolation re-build (all fixes, slice-I
instrumentation) measured against the buggy store:

| Metric | Buggy | Fixed | |
|---|---|---|---|
| `:ontology/equivalence-recorded` events | **249,970** | **0** | explosion gone |
| `:grain/tx` (total appends) | 269,269 | 18,674 | ~14× less store churn |
| `:ontology/concept-created` | 18,708 | 18,062 (~1:1 w/ 18,025 distinct) | no duplicate inflation |
| `:fragmented?` | dirty | **false** | clean |
| wrong entity→observation merges | 138 (re-recorded ×1811) | **0** | category error prevented |
| reconcile progress in 39 min | 24/65 windows | 43/~65 windows | further, still timed out |

**Correctness: PROVEN.** The store-poisoning failure mode is gone — 0 wrong
equivalences, no fragmentation, correct types, ~1:1 landing, all read from the
store's own slice-I-traceable events.

**Throughput: a SEPARATE follow-up (now cleanly isolated).** pseo still times out
at 39 min — but the reconcile phase is now **pure windowed identity-resolution +
landing of 18k DISTINCT observations with ZERO equivalence work** (~27 min for 43
windows; ~12 min pre-reconcile survey/profiling/model/extract). The per-window
commit intervals are superlinear with a HUMP — win1 +10s → win20 +117s (peak) →
win40 +15s (drop) — NOT the buggy run's monotonic 10s→220s (which was the
equivalence explosion). A throughput follow-up (TP-1) is open on the critical path
(the 5-source accretion needs pseo to finish).

### TP-1 root cause (forensic on the fixed store — measured, not assumed)
- **The hump IS a container boundary.** Windows 1–22 land the 17,758 dense
  `educationaloutcome` (Earnings) observations (ramp to 117s @ win21); windows
  23–43 land the 303 sparse `instructionalprogram` (collapse to ~10s). Peak + drop
  coincide EXACTLY with the dense container ending (type mix flips at win22→23).
- **Dominant cost (~103s of the 117s peak): WASTED blocking on homogeneous
  wide-stats.** The Earnings observations share institution/program label tokens →
  a FEW GIANT LSH buckets → `draft-neighbors-in-index` (`identity_resolution.clj:
  101-115`) + per-candidate `prefilter` (`:153-160`) scores ~17M pairs at the peak
  (win21: ~1,076 drafts × ~16k bucket); EVERY verdict `:distinct` (0 merges) — work
  paid and thrown away. The bucket grows each window → the superlinear ramp.
- **Secondary FLOOR (~10–25s/window, monotonic): per-window O(graph) reads.**
  `existing-by-uri` (`rlm_discovery.clj:2458-2461`) does `get-concepts
  {:ontology-id}` (materializes ALL concepts, then filters to the ~touched); the
  `blocking-index` projection (`reconcile_subbehavior.clj:966`) is re-materialized
  every window. (SL-B4/#85 fixed the intra-window O(window²) scan but left these.)
- **The elegant fix (correctness-safe keystone):** those ~17M scored pairs are ALL
  `:distinct` because the W3 keying-guard already decides them deterministically
  FROM THE URI (same scheme + different grain-tuple → KEEP, no scoring). The
  blocking re-derives what the keying-guard proves for free. PRE-BLOCK on the grain
  — recognize same-scheme/different-URI pairs as deterministically distinct and
  NEVER enqueue them as candidate pairs. Flattens the hump at its source,
  correctness-safe (no legitimate merge dropped, unlike a blind occupancy cap),
  inherently delta-scoped. Then the floor: (2) point-lookups on the already-computed
  `touched-uris` (`rlm_discovery.clj:2457`) instead of full `get-concepts`; (3)
  thread the blocking index across windows, folding only the committed deltas.

Minor residue: 1 stray `educational-outcome` concept (singular/hyphen variant of
the 17,741 `educationaloutcome`) — a 1-of-18k naming edge the near-dupe scan
didn't flag; not material to this measurement.

## Not yet re-validated this wave
- **ipeds** end-to-end (last measured: grain floor works — `educationalprogram`
  43k → edges — but reconcile speed + naming churn were the last-mile blockers;
  Bug-B addresses the naming churn).
- **onet** end-to-end.
- **The full 5-source accretion** into one graph (the actual proof). Today it
  would hit the same throughput wall pseo alone did — hence README open
  question 4 (sequencing: delta-scoped line before the full proof).

## Harness notes (rule out the measurement)
- Inspector: `clj -M:dev:test -m graph-inspect <db-file> <cache-dir>` — auto-
  detects tenant + the most-concepts ontology-id; prints distinct concept count,
  correct type-prefix breakdown, near-duplicate-prefix scan, and graph-health
  fragmentation.
- Isolation runner used here: a temporary dev harness that builds one source
  into a FIXED persistent store (kept, not deleted) under a 39-minute future
  deadline, then inspects. The 39-minute deadline is a MEASUREMENT bound, not a
  managed timeout in the product — pseo's non-completion is a real throughput
  finding, not a clock artifact.
- The pseo run's first attempt failed at survey with "not a file" on
  `pseo_la.xlsx`; established as a transient filesystem moment, NOT a code
  defect — the file is a valid regular `.xlsx` and the tool's `assert-xlsx!`
  guard passes deterministically; the re-run proceeded past survey.
