# BRYC Head-to-Head Comparison — Run Design (grill output)

Output of the verification-phase grill. Locks the design for an unbiased,
adversarial proof that the rebuilt ontology system is qualitatively BETTER than
the system that came before — by recreating the BRYC Louisiana career/program
graph from the same official sources with both systems and comparing the graph
AND the exploration output, per vertical, side-by-side.

Companion: `VERIFICATION-PHASE-PREP.md` (gaps), `intent-alignment-verdict.md`
(four pillars), the plan at `~/.claude/plans/optimized-kindling-flame.md`, and
daryls-area51 `docs/BRYC-GRAPH-ANALYSIS.md`.

---

## Goal (one line)

Prove the new system builds a richer, better-connected graph AND explores it
with qualitatively better results than the old system — judged on the ACTUAL
information returned, per vertical, by both the user and the model, not just
"both completed."

## Baselines & the comparand (grill Q1 — "both baselines")

- **Graph A1** — old ORC `main` evolutionary builder at its STRONGEST honest
  config (embeddings ON, crosswalk CIP↔SOC extracted as edges, IPEDS FK
  extraction) on the 5 official sources. Same-builder lineage.
- **Graph A2** — the REAL production BRYC graph (Python-DSPy-built TTL +
  crosswalk augmentation; `daryls-area51/.bryc-graph-cache-with-embeddings.json`,
  ~14,018 nodes). "What we actually had."
- **Graph B** — the NEW system on the SAME 5 official sources.
- **Bar (Q5):** B must be ≥ A on EVERY dimension AND strictly > on the
  rebuild-target dimensions (cross-source connections, property/representation
  depth, grounding/evidence, retrieval recall), with NO regression on the old
  system's strong cases. New must beat A1 decisively and at least MATCH A2's
  exploration quality. Any regression is flagged + explained/fixed.

## Source set (5 official; user-confirmed)

IPEDS `output.db` (SQLite) · `cip_soc_crosswalk.csv` · O*NET v30.1
`db_30_1_excel` (Excel) · LA-OEWS `louisiana_occupation_wages.csv` · PSEO
`pseo_la.xlsx` (Census 2025Q4). The user's hand-made
`louisiana_programs_with_embeddings.csv` is EXCLUDED — each builder assembles
its own program set + its OWN embeddings (the direct P2 auto-embed test).
Scholarships + TOPS deferred.

---

## ARCHITECTURE DECISION (ADR-grade): format-aware, RLM-controlled source ingestion

**Status:** accepted (grill Q2 + Q3). **Context:** the new system today only
parses `:ttl` + `:inline-*` and runs RLM discovery over source *text*; it has NO
path to ingest large structured sources (IPEDS 72 MB SQLite, O*NET 50 tables,
PSEO 119 MB sheet) — you can't pour those into an LLM context. The old builder's
`csv_ontology`/`sql_ontology` sheets parse CSV/SQLite structurally (no Excel).

**Decision:** the new system gains **format-aware ingestion through the new
process** (NOT by bolting the old sheets onto the old pipeline). The discovery
RLM is granted **per-format SOURCE-ACCESS TOOLS** so it CONTROLS its exploration
of each source by shape — mirroring how S19 gave the RLM tools to explore the
graph without loading it:
- CSV: peek-columns / sample-rows / profile-column
- SQL/SQLite: list-tables / table-schema / foreign-keys / sample-rows / query
- Excel: list-sheets / sheet-columns / sample-rows (or sheet→CSV access)
- text: read (existing)
The RLM samples/queries the source (never dumps it), designs the extraction, and
feeds the ONE new skeleton (normalize → dedup cascade S12 → evidence S13 →
validate S10/11 → auto-embed P2 → index → CQ S15). The old sheets' extraction
KNOWLEDGE (schema→classes, FKs→edges, rows→individuals) is ported into the
tools' internals.

**Alternatives rejected:** (a) reuse old sheets as-is into the new skeleton's
parse stage — loses "discovery controls exploration" + general-format intent;
(b) deterministic per-format adapters + RLM enrichment — less RLM control;
(c) pre-normalize everything to TTL/inline ETL — bespoke glue + confound.

**Consequence:** this is real net-new feature work (the gating P1), and it
directly delivers Pillar 1 (any source → general ontology). Hard to reverse (it
defines the general builder's ingestion architecture), so recorded here.

---

## Sequencing (grill Q4 — milestones)

- **M1 — Mode A early read + brownfield proof.** Ingest the existing
  `louisiana_programs_full.ttl` into the new substrate (S09 TTL ingest), close
  **P2 auto-embed** (gates this — exploration needs embeddings), run the
  exploration probes. Zero new ingestion work; early signal on substrate +
  retrieval + exploration quality; proves "bring your own graph, we improve +
  extend it."
- **M2 — build the gating features (TDD slices + live verifies):**
  1. P2 auto-embed/ColBERT field detection wired into the skeleton (also M1).
  2. P1 format-aware RLM source ingestion (CSV/SQL/Excel source-access tools +
     RLM control) per the ADR above.
  3. Axiom-draft ingest (stop dropping discovered axioms).
- **M3 — Mode B official head-to-head.** Build graph A1 (old builder, `main`
  worktree) + use graph A2 (production); build graph B (new). Diff graphs + run
  exploration per vertical on all; document side-by-side; adversarial review.

## Exploration comparison (grill Q6 — re-run old explorers live)

- **Old side:** stand up `daryls-area51`'s 5 bespoke explorers (career /
  financial / outcome / academic / preference; old ORC SHA) over graph A2 and
  **re-run them live** on the probe set — fresh, same conditions, nothing stale.
- **New side:** run the new system's GENERAL RLM exploration (S19 graph tools +
  recursive-RLM) over graph B, framed in the SAME 5 verticals on the SAME
  profiles. (High bar: general new exploration vs hand-tuned bespoke explorers.)
- **Probe set:** the 3 recorded student profiles (Trinity / Aminata / Reagan) +
  adversarial probes — career differentiation across profiles, SOC→CIP→program
  multi-hop incl. crosswalk-only paths, financial/wage grounding, HBCU
  sensitivity, apprenticeship-vs-degree, hard-filter correctness.

## Fairness controls

- A1 and B embed with the SAME model + ColBERT config (retrieval differences
  reflect graph quality, not embedding choice). A2's pre-computed embeddings
  can't be controlled — noted; A2 is a reference bar.
- Same exploration probes + same 5 vertical framings on both sides.
- Outputs captured VERBATIM and diffed adversarially (hunt for where NEW is
  worse), not "both completed."

## Review artifact (grill Q5 — qualitative, per-vertical)

A documented side-by-side report, organized PER VERTICAL (career / financial /
outcome / academic / preference) per probe/profile, showing the FULL info each
system returned (recommendations, connections followed, reasoning, evidence) —
so the user + model can read the actual output and judge quality directly. Plus
an LLM-judge scoring pass on the rubric dimensions and a graph-structure stats
table (nodes, edges by type, cross-source links, properties per concept,
coverage). The qualitative read is primary; the scores support it.

## Dimensions scored (rubric)

coverage · cross-source connection richness · property/representation depth ·
recommendation relevance · reasoning/grounding (evidence + tradeoffs) ·
retrieval recall/precision. Per dimension: B vs A1 vs A2, with a regression flag.

## Immediate next step

Begin M1: close P2 auto-embed (TDD slice + live verify), then run Mode A on the
existing TTL and produce the first per-vertical side-by-side read.

---

## Pre-EB12-grill delta note (supersedes the Mode-A/A2 stance above)

Owner decision, recorded before the EB12 grill. Sharpens the comparand design:

1. **The head-to-head is RAW → both builders → compare. No TTL build-ingest.**
   The acceptance test is the SAME 5 raw official sources fed through (a) the OLD
   evolutionary builder on `main` → **graph A1** and (b) the NEW subbehavior
   builder on this branch → **graph B**, then comparing graphs + exploration +
   downstream. Both-built-from-raw is the only apples-to-apples result.

2. **Mode A (ingest `louisiana_programs_full.ttl` into the new substrate) is
   DROPPED as a build path** — the new system must NOT inherit that graph. That
   TTL was built by the Python-DSPy `CSVOntologyBuilder` partly from the
   hand-assembled/hand-embedded `louisiana_programs_with_embeddings.csv` (already
   excluded as a build input). Ingesting it would re-import the hand-work = a
   cheat. New builds from raw, never from the crafted graph.

3. **The TTL / A2 graph stays as a REFERENCE-ONLY "manually-crafted bar," gated
   on completeness.** It may be compared AGAINST (how does the new system perform
   vs. something more manually crafted) — but ONLY if it actually contains ALL 5
   sources' data. If incomplete, it is a partial reference: valid on the
   dimensions it covers, explicitly N/A elsewhere.

4. **Gating action — completeness audit of the reference graph (grill's first
   evidence item).** Verify `louisiana_programs_full.ttl` (45 MB) /
   `.bryc-graph-cache-with-embeddings.json` (81 MB) actually carry IPEDS insts,
   CIP↔SOC crosswalk edges, O*NET occupation attrs, LA-OEWS wages, and PSEO
   Y1/Y5/Y10 earnings. Suspicion to verify-not-assume: PSEO earnings + full O*NET
   may be thin/absent → would make A2 a partial bar only.

### Completeness-audit RESULTS (read-only scan, done before the grill)

Two reference artifacts, DIFFERENT completeness — they are not interchangeable:

- **Raw Python-DSPy TTL (`louisiana_programs_full.ttl`):** 4 of 5 sources, structured.
  IPEDS ✅ (folded into 1599 `edu:EducationalProgram` mega-nodes: unitid,
  institutionName, completions, tuition, pell, SAT/ACT). CIP↔SOC crosswalk ✅
  (`soc:soc`, `cip:cip`, `edu:hasCIPCodeEntity`, 1444 edges). O*NET ✅ (434
  `onet:Occupation` w/ `labor:topSkills/topKnowledge/topTasks/riasecCode/jobZone`
  + descriptions). PSEO earnings ✅ but Y1/Y4/Y5 only (`edu:earningsY1Median/P25/P75`,
  `edu:earningsY5Median`) — **no Y10**. **LA-OEWS wages ❌ ABSENT as structured
  data** — `grep oews/medianWage = 0`; the 273 "salary" hits are all free-text
  inside `edu:enrichedDescription`/`edu:inferenceReasoning`. → As a bar, the raw
  TTL is **PARTIAL** (no occupation wages).
- **A2 production cache (`.bryc-graph-cache-with-embeddings.json`):** all 5 sources.
  Adds STRUCTURED `la-oews:medianWage / wage10th / wage90th / totalOpenings /
  growthPct / educationRequired` (the Clojure augmentation layer — the TTL has 0 of
  these). → As a bar, the cache **HAS all the data** ("ALL the data" gate: PASS).

**"We may have cheated" — CONFIRMED, strongly.** Both reference artifacts bake in
work a from-raw builder does NOT get for free: pre-computed embeddings
(`edu:titleEmbedding/primaryEmbedding/institutionEmbedding`, ~1600 each),
`edu:roiScore` + `edu:commuteFeasible` + `edu:distanceFromBatonRougeMiles`
(hand-derived), `edu:earningsY1Estimated/Y5Estimated` (model-IMPUTED earnings, not
raw PSEO), and LLM-written `edu:enrichedDescription`/`edu:inferenceReasoning`
narrative. → Neither is ever a build input for the new system (confirms point 2).

**Bar decision (for the grill to ratify):** use the **A2 cache** as the
"manually-crafted" reference bar (it passes the completeness gate); treat the raw
TTL as a partial/secondary reference, valid except on occupation wages. The
PRIMARY result remains raw→A1 vs raw→B. When scoring B against A2, account for
A2's baked enrichment (embeddings/ROI/imputed earnings) so we don't credit A2 for
hand-work — or hold those dimensions as "A2 had a head start," not "B is worse".

### EB12 delta-grill decisions (live)

- **DG1 — A1 Excel ingestion (DECIDED: pre-convert for A1 only).** main's old
  builder has csv/json/sql sheets but **NO Excel sheet** (`components/ontology/
  sheets/{csv,json,sql}_ontology.clj`; no `excel_ontology`). So for A1's
  strongest-honest config: PSEO `.xlsx`→CSV (one A1-only ETL step) + use O*NET's
  bundled `.csv` copies in `db_30_1_excel/`. B ingests native `.xlsx` via the V05
  tools, zero conversion. The asymmetry — **B ingested 5/5 sources natively, A1
  needed 1 manual conversion** — is RECORDED as a Pillar-1 (any-source) result,
  not hidden. A1 still gets all 5 sources (no handicap).
- **DG2 — B build mode (DECIDED: incremental).** Build B greenfield on source 1,
  then maintain-evolutionary folding sources 2–5 into the growing graph one at a
  time, re-gating CQs at each add. This doubles as the **EB-deferred "maintain at
  scale, multi-source" verification** (EB README deferred list) and yields a
  per-source reconciliation read. End artifact = graph B (all 5). A1 builds via
  the old builder's own multi-source process; the END artifacts are what we diff.
  Source order (spine-then-enrich): IPEDS → CIP-SOC crosswalk → O*NET → LA-OEWS →
  PSEO (each new source connects to what's already there).
- **DG3 — exploration design (DECIDED: same engine on A1+B; bespoke on A2).**
  HEAD-TO-HEAD: run the NEW general RLM exploration IDENTICALLY on A1 and B (same
  probes) so any difference is the BUILDER, not the explorer. REFERENCE BAR: run
  A2's 5 bespoke explorers live (old SHA) on A2 as the manually-crafted bar.
  Optional add-on: also run new RLM on A2 to separate engine-from-graph. Compare:
  graph-structure stats (A1|A2|B) + per-vertical exploration output (A1|A2|B).
- **DG4 — Mode A retired (DERIVED from DG2).** The old "Mode A = ingest the
  Python-DSPy TTL into the new substrate" brownfield path is DROPPED (TTL is a
  cheat per the audit). The **early read is now the greenfield-on-source-1
  (IPEDS) checkpoint** of the incremental B build — we inspect graph v1 before
  folding in sources 2–5. No separate TTL-ingest milestone.
- **DG5 — probe set (DECIDED: 3 recorded + 6 adversarial).** Profiles WITH
  recorded production baselines: Trinity (Law/Psych/SW, opportunity, 307 recs),
  Aminata (Arts/Bus/Law, none, 103), Reagan (Healthcare, opportunity, 113). Plus
  6 adversarial probes: career-differentiation across profiles, SOC→CIP→program
  multi-hop incl. crosswalk-only paths, financial/wage grounding, HBCU
  sensitivity, apprenticeship-vs-degree, hard-filter correctness.
  **The 6 adversarial probes are instantiated on REAL HELD-OUT profiles** from
  `area_51/dspy_notebooks/bryc-workshop/python/temp_students/` (43 real students,
  no recorded baseline — distinct from the recorded 3 in `sample_students/`), each
  carrying gpa/act/career-fields/goals/color-profile/preferences/scholarship.
  Selected to exercise each probe (e.g. low-GPA + trades + military + "stay in LA"
  → hard-filter + apprenticeship-vs-degree; HBCU-interest → HBCU sensitivity).
  This also tests OOD generalization beyond the 3 the old system was tuned on.
  V05 Excel real-file tests WITNESSED live (22 tests/124 assertions, 0 fail, no
  SKIP — real PSEO 119MB sheet + O*NET dir actually ran).
- **DG6 — A2 scoring (DECIDED: tiered bars + tag A2's head-start).** B must BEAT
  A1 decisively on EVERY dimension (true from-raw, same-lineage head-to-head).
  Against A2: TAG the enrichment-advantaged dimensions (retrieval recall,
  baked-narrative grounding, ROI/imputed-earnings property depth) as "A2
  head-start (hand-baked)" → B need only MATCH there; B must match-or-beat A2 on
  the un-advantaged dimensions (raw coverage, cross-source connections, integrity).
  B beating A2 despite the head-start = strong positive; B trailing A2 only on a
  tagged dimension = expected (A2 pre-baked it), NOT a regression. Fairness: A1
  and B embed with the SAME model + ColBERT config; A2's pre-baked embeddings are
  uncontrolled → reference-not-controlled.
- **DG7 — execution cadence (DECIDED: checkpointed slices + HITL gates).** Five
  stages, each independently `/inspect-orc`'d:
  - **S1** — A1 build harness on a `main` worktree → graph A1 (load into the
    shared substrate so new RLM exploration can read it). Inspect.
  - **S2** — graph B incremental build (greenfield IPEDS → maintain ×4 per DG2);
    also discharges the deferred at-scale maintain proof. Inspect.
  - **S3** — structural diff A1|A2|B (nodes, edges-by-type, cross-source links,
    properties/concept, coverage). **HITL GATE** before the expensive next stage.
  - **S4** — exploration: new RLM on A1+B + A2 bespoke explorers (DG3); DG5 probe
    set; capture VERBATIM.
  - **S5** — per-vertical side-by-side review + LLM-judge rubric scores +
    regression flags + Pillar-1 note (DG1). **HITL GATE → user signoff** (EB12
    acceptance).
  Commit-local, no push, until the user approves the milestone.

### S1 finding — A1's cross-source resolution is structurally ~0 (code-verified)

The S1 harness smoke + cross-source proof (crosswalk CSV + LA-OEWS CSV) returned
`:resolution-stats {:exact-matches 0 :semantic-matches 0}`, 0 `owl:sameAs`, 0
individuals carrying both `cipTitle` and `medianWage`. **`/inspect-orc` verified
this in the real `orc-main` builder source — it is the builder's genuine ceiling,
NOT a harness artifact:**
1. **Semantic resolution is phase-dead** — `build-from-sources` runs Phase-4
   resolve (`evolutionary_builder.clj:709`) BEFORE Phase-8 embed (L760), so
   `find-semantic-matches-in-block` filters to ∅ (no `:embedding` yet) regardless
   of `:enable-embeddings? true`.
2. **Exact-match can't fire on same-name concepts** — `entity_resolver.clj:73`
   needs `(neg? (compare uri1 uri2))`; un-namespaced identical URIs give
   `compare=0` → no pair (they collapse by URI identity instead, uncounted).
3. **Resolution is schema-level only** — the resolver sees `all-concepts` (entity
   types), never the abox individuals that carry the real join key (`socCode`).
4. **No accidental URI-collision bridge** — abox URIs = `base-uri + slug(label) +
   "_" + idx` (`csv_ontology.clj:554`); the positional `idx` makes cross-source
   URIs unique even for the same entity. So even same-coded sources don't merge.

**Consequence (DECIDED: option A — accept A1's honest ceiling).** A1 = the
UNAUGMENTED general old builder is the truthful from-raw baseline; we do NOT
replicate the BRYC-specific crosswalk augmentation onto it. This refutes a
grill-bar *assumption* (Q1's "A1 … crosswalk CIP↔SOC extracted as edges" — the
general builder cannot). A2's ~868 cross-source edges came from BRYC-specific
Clojure augmentation, NOT the general builder — so **A2 carries the cross-source
bar** (DG6 tier). B beating A1 on cross-source is expected/decisive; the
meaningful contest is **B vs A2** there. **This RAISES the bar for inspecting B**:
when B builds, verify with the same code-level rigor that B's EB5 reconcile
ACTUALLY links cross-source at the abox level — no free pass.
- Harness setup bugs found+fixed (don't affect the finding): old `interface`
  evolutionary ns won't compile (dead query fns ref unaliased `event-store`) → use
  the CORE `evolutionary-builder` ns; `:openrouter` litellm provider not
  registered by `dev/start!` → harness calls `setup-openrouter!`. The
  `OPENROUTER_API_KEY` shell env var is correct (verified `sk-or-v1-b33…cb5`) and
  works live.
