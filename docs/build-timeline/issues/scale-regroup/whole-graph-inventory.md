# The whole-graph action inventory

> **Status (current wave).** The first fix wave landed point-fixes and the
> resolve-then-commit landing gate, but did NOT complete the delta-scoped line.
> **MEASURED (supersedes inference below).** The live wall on a single
> statistical source reifying ~18k observation nodes (pseo) is the RECONCILE
> DEDUP cascade — 25.5 min / 67% of the run, timing out at window 24/65, with
> 249,970 equivalence-recorded events growing O(n²) (`current-evidence.md`). NOT
> the embed/index heads (4.1/4.4 emit no events, not significant) and NOT the CQ
> loop (1 pass, 0 re-extractions). Head **3.4** IS neighborhood-scoped by the W5
> keystone (`discovery_tree.clj` ~1911-1946), but neighborhood-scoping does NOT
> bound cost when the data is homogeneous — every wide-stats observation buckets
> together, so each new concept's neighborhood is most of the graph. Whether the
> 249,970 equivalences are a correctness bug (KEEP-guard not firing on wide-stats)
> or legitimate-but-costly is under forensic investigation. A SECOND finding:
> embed / index / reconcile-internals / the 10.5-min container-profiling phase
> have NO events — an instrumentation gap. This inventory remains the structural
> target list; individual file:line citations predate the fix wave and may have
> drifted — treat them as pointers to the FUNCTION, re-confirm before acting.

Every code path in `components/ontology` / `components/orc-service` /
`components/colbert` whose cost grows with the TOTAL graph
(concepts/relationships/embeddings/index) or TOTAL event store, rather than
with the size of the change being processed. This is the target list for the
localized-graph redesign.

**Cost classes:** `O(G)` one whole-graph pass · `O(G)/item` whole-graph pass
per draft/CQ/query · `O(G×I)` compounded.

**The headline structural fact:** the accretion (maintain) hot path —
`reconcile_subbehavior/reconcile!` — performs **~7 whole-graph actions per
incremental source**, and the CQ-objective loop pays `O(CQs×G)` per
iteration. The streaming foundation (`concept_stream.clj`) fixed HEAP (fold
instead of materialize, field-project heavy attributes away) but NOT the
O(G) CPU class: its scope is the `[:ontology id]` tag, and in accretion one
ontology IS the whole graph. Genuine localization needs sub-ontology scopes
(per-source uri-sets, blocking-index neighborhoods, id-order cursors, point
lookups, stored watermarks) that the primitives do not yet key on.

## Localization seams already in the code (reuse, don't reinvent)

- `concept_stream.clj` — tag-scoped windowed folds with `:project-fn` field
  projection (`reduce-concepts` :138, `reduce-relationships` :217,
  `reduce-concept-embeddings` :233, `any-concept-embedding?` :258
  limit-1 early exit).
- The **id-order cursor** pattern: `es/read :after <uuidv7>` skips earlier
  events without decoding (used by the fixed tick-trace read).
- The **exact-URI fast path** + per-source `source-uri-sets` in reconcile.
- The **explicit-lifetime hoist**: `load-embedding-matrix`
  (`retrieval.clj:744`) built at most once per probe pass via a `delay`.
- The **fingerprint cache**: the orientation card keyed by
  `[ontology-id last-reindex-timestamp]`.
- The **delta-embed** discipline: embed work skips already-embedded URIs.
- The dedup LSH bucketing — currently EPHEMERAL (rebuilt in memory from the
  full concept set on every call, `dedup_cascade.clj:328-409`; nothing
  persisted) — is the natural shape for a persisted blocking-index read
  model (see `../delta-dedup/README.md`).

## Stage 1 — Landing (per source, maintain hot path)

| # | Action | Where | Iterates | Cost | Mitigations | Localization seam |
|---|---|---|---|---|---|---|
| 1.1 | occurrence-merge `existing-by-uri` | `rlm_discovery.clj:2292` | whole ontology concepts (transducer-filtered to touched URIs) | O(G)/landing | one read per batch, bounded heap | the touched-uris set IS the delta — point lookups or a projected fold |
| 1.2 | relationship-dedup `pre-existing-triples` | `rlm_discovery.clj:2313` | **whole-store** relationships | O(all rels)/landing | transducer filter | tag-scoped `relationships-reducible` + triple projection |
| 1.3 | per-draft command dispatch | `discovery_tree.clj:2039` loop | per draft: full-payload telemetry walk + double Malli validation | O(drafts × payload) | none on the per-command constant | batch landing command; trim the trace payload |

## Stage 2 — Pre-Model context (per source)

| # | Action | Where | Iterates | Cost | Mitigations | Seam |
|---|---|---|---|---|---|---|
| 2.1 | graph-context snapshot | `graph_context_snapshot.clj:249` (reads :129/:138) | all in-scope concepts + all relationships (whole-store, filtered) | O(G)/source | OUTPUT bounded (12 types / 15 predicates / 10 samples); input scan full | streamed folds w/ field projection; digest could be watermark-maintained |

## Stage 3 — Reconcile (the accretion hot path)

| # | Action | Where | Iterates | Cost | Mitigations | Seam |
|---|---|---|---|---|---|---|
| 3.1 | referential-integrity reconcile | `rlm_discovery.clj:1844` (reads :1868/:1870) | all concepts + all relationships | O(G)/source | — | endpoint existence via point lookups on the delta's endpoints |
| 3.2 | `pre-existing-uris` read | `reconcile_subbehavior.clj:589` (dup at :268) | full URI set | O(G)/source | it IS the exact-URI fast-path set | URI-only projected fold; incremental URI-set read model |
| 3.3 | check-before-mint probe | `reconcile_subbehavior.clj:163` | matrix load once + capped per-draft in-memory scoring | O(G) once + O(cap × G-rows) | matrix hoist (delay, once/pass); ColBERT opt-in (`default-probe-signals` :140); exact-URI skip; 2000-cap + 10-min budget, surfaced | blocking-index neighborhood instead of full-matrix scan (delta-dedup layer 1) |
| 3.4 | **entity-reconcile dedup cascade** | `discovery_tree.clj:1967-2089` (LSH :2021, per-pair commands :2040, evidence :2064) | whole current graph: re-sign + re-bucket EVERY concept, per-survivor commands | O(G) + O(survivors)/source — **the equivalence-event engine**; super-linear across a multi-source build | LSH blocking (sub-quadratic); per-bucket 1000 / total 2M pair caps, surfaced; pure prefilter; project-once axioms+evidence; accumulated evidence | **persist the LSH index as a read model; judge-on-write for the delta only; scheduled sweep for transitive merges; fingerprint-memoized evidence** (`../delta-dedup/README.md`) |
| 3.5 | attribute-reconcile bucket build | `reconcile_subbehavior.clj:629` / `attribute-links` :434 | all existing concepts' attributes re-bucketed | O(G·attrs)/source | comparison count memoized to schema-width² | incremental/cached existing-side buckets; per-source delta on the new side |

## Stage 4 — Embed + Index (per source × per CQ-iteration)

| # | Action | Where | Iterates | Cost | Mitigations | Seam |
|---|---|---|---|---|---|---|
| 4.1 | `scoped-concepts` load | `embed_index_subbehavior.clj:193/216` | **whole STORE** concepts (all ontologies), then filtered | O(store)/call | none — streaming conversion documented-deferred (:197-215, heuristic-invariance concern) | resolve the invariance concern; tag-scoped projected fold |
| 4.2 | already-embedded URIs (+ read-back) | `embed_index_subbehavior.clj:473/:481` | every embedding event, twice | O(events) CPU, bounded heap | vector-discarding stream | embedded-URI-set read model / watermark |
| 4.3 | embed WORK | `:256/:284` | new concepts only | O(delta) | **already delta-scoped** (skip already-embedded; batch encode) | the pattern to generalize |
| 4.4 | **late-interaction index CREATE** | `embed_index_subbehavior.clj:370` → `colbert/core/operations.clj:107-177` | encodes EVERY in-scope document, writes a fresh artifact | O(corpus)/embed+index call — **rebuilt from scratch every time** | corpus-size guard; honest skip reasons | incremental/append indexing; reuse unchanged docs' encodings |
| 4.5 | late-interaction SEARCH | `operations.clj:216-256` | exact MaxSim vs every passage | O(corpus)/query | opt-in for probes; artifact cached in-memory | candidate pruning / ANN pre-filter where the signal stays enabled |

## Stage 5 — Retrieval (per query — the CQ gate pays these per CQ)

| # | Action | Where | Iterates | Cost | Mitigations | Seam |
|---|---|---|---|---|---|---|
| 5.1 | `build-concept-graph` | `retrieval.clj:46` (`graph.clj:70`) | full projection → nodes+edges before BFS | O(G)/query | section scoping; BFS itself frontier-bounded | incremental graph cache; adjacency read model |
| 5.2 | **lexical signal** | `retrieval.clj:1091` (scoring :1065) | EVERY concept's labels scored per query | O(G)/query — in the DEFAULT hybrid signal set (:1327), so the CQ gate pays it per CQ | output limit only | inverted label index |
| 5.3 | embedding signal | `retrieval.clj:855/:784` | every embedding (stream) or matrix rows | O(embeddings)/query unless caller threads `:embedding-matrix` | bounded top-K fold; hoist available | blocking-index neighborhood |

## Stage 6 — Deterministic build stages (greenfield-heavy, code shared with maintain)

| # | Action | Where | Notes |
|---|---|---|---|
| 6.1 | intra-source dedup stage | `deterministic_skeleton.clj:379` | same mechanism as 3.4; streamed field-projected load |
| 6.2 | normalize stage | `deterministic_skeleton.clj:274` (+:313) | streamed integrity folds + a FULL tag-scoped event count for one observability number → stored watermark candidate |
| 6.3 | integrity report / graph build | `:261/:638` | whole-store read filtered |

## Stage 7 — CQ gate + evolver loop (compounding: per CQ × per iteration)

| # | Action | Where | Iterates | Cost | Mitigations | Seam |
|---|---|---|---|---|---|---|
| 7.1 | CQ evidence render | `cq_runner.clj:536` (render :389; digests :481/:512) | ALL concepts + ALL relationships scanned per CQ for count digests; + one hybrid-search per CQ | O(G)/CQ | render OUTPUT capped (line caps, digests); concept side streams w/ projection (`interface.clj:352`) — **relationship side still whole-store (`interface.clj:356`)** | watermark-maintained digests; fix the relationship asymmetry |
| 7.2 | graph-size probe | `central_evolver.clj:1380` (called :1433/:1460) | full concept + relationship counts, before AND after each iteration | 2×O(G)/iteration | — | stored counts/watermark |
| 7.3 | gate re-run | `central_evolver.clj:1166` | all CQs × Stage 7.1 per iteration | O(iterations × CQs × G) | ≤3 iterations | delta-aware gate: re-evaluate only CQs whose evidence neighborhoods changed |

## Stage 8 — Cross-source spines (post-all-sources)

| # | Action | Where | Cost | Notes |
|---|---|---|---|---|
| 8.1 | hierarchy spine | `central_evolver.clj:672` (read :674) | O(G) | per-parent fan-out capped |
| 8.2 | linking-key spine | `central_evolver.clj:726` (read :736) | O(G) | bounded per-code fan-out, honest truncation |

## Stage 9-11 — mitigated patterns worth generalizing

| # | Action | Where | Mitigation (the pattern) |
|---|---|---|---|
| 9 | orientation card | `orientation_card.clj:582/:645` | fingerprint cache keyed `[ontology-id reindex-timestamp]` — O(G)×~6 passes ONLY on cache miss (could fold to one pass) |
| 10 | consolidator behavior-link scan | `consolidator.clj:687` | none — full projection for a per-behavior check; point-lookup candidate (self-improvement path, not accretion) |
| 11 | tick-trace completions read | `orc-service/todo_processors.clj:2620` (:2665) | **fixed**: UUIDv7 `:after` cursor → O(events since tick start); the survey-hang root cause |

## The per-source accretion bill (what one incremental source costs today)

1.1 + 1.2 landing reads · 2.1 context snapshot · 3.1 integrity · 3.2 URI set
· 3.3 matrix load · **3.4 whole-graph re-block + cascade** · 3.5 attribute
buckets · 4.1 whole-store embed read · 4.2 embedding-event streams ×2 ·
**4.4 whole-corpus re-encode** — then per CQ-loop iteration: 7.1 × CQs +
7.2 ×2 + each CQ's 5.1/5.2/5.3. Every entry re-pays as the graph grows;
none is bounded by the size of the source being added.
