# Scale regroup — the grill-prep dossier

**Why this exists.** Across the five-source accretion proof, one disease kept
recurring: an action whose cost grows with the TOTAL graph or event store
rather than with the CHANGE being processed. A first wave of fixes has since
landed and been verified (see `current-evidence.md`), which MOVED the blocker
rather than removing the disease — the remaining O(G) heads now bite at
observation-scale. This directory is the grounded evidence base for the design
(grill) session that plans the next wave. Nothing here proposes solutions;
every claim carries a citation (file:line, doc section, or store query).

## What the first wave already settled (do NOT re-litigate)

The original grill agenda (items 1–6 below, preserved in git history of this
file) has largely been ANSWERED by the landed wave — read `current-evidence.md`
for the per-item verification:

- **Sampling that cannot be starved** — exact per-column container stats +
  persisted shape verdict (was: first-64-rows, offset 0).
- **Grain for statistical sources (kind + volume)** — declared observation
  grain + canonical URIs + a conformance gate; a subordination grain-floor
  (reference-signal → gate + re-ask, never model-spec mutation) that collapses
  row-grain over-extraction at the source (pseo 110k → ~18k; ipeds 43k
  `educationalprogram` → edges).
- **Landing as a gate** — resolve-identity-then-commit per bounded window
  (ADR-0005): a draft's identity is resolved against the persisted blocking
  index BEFORE it lands; windowed, resumable, crash-consistent.
- **Dedup identity-key correctness** — the KEEP-guard: concepts differing in
  any identity-discriminating number are kept distinct.
- **Naming fragmentation** — a deterministic type-canonicalization step snaps a
  singular/plural type-name variant to the already-landed scheme (same-keying +
  near-inflection-name), so re-extraction passes don't fork a second URI scheme.
- **Store surgery (was item 6)** — MOOT: the poisoned accretion store was
  discarded; the proof rebuilds greenfield. `incident-mechanics.md` remains as
  the causal-chain record; its restore section no longer applies.

## The remaining disease — what THIS grill must settle

The wave point-fixed several O(G) heads but did NOT complete the delta-scoped
line, and it surfaced a connectivity gap for single-source statistical files.
Both are live-proven (see `current-evidence.md`):

1. **Throughput at observation-scale — RESOLVED (grill): the wall is a
   CORRECTNESS bug in the dedup cascade, not a scale limit.** Measured phase
   split of pseo's 37m44s run (`current-evidence.md`): reconcile 25.5 min / 67%
   (timed out at window 24/65), uninstrumented container-profiling 10.5 min /
   28%, everything else ~1.5 min. The earlier "embed/index (4.1/4.4)" diagnosis
   is RETRACTED (no events, not significant). The forensic on the 249,970
   `equivalence-recorded` events (verdict = **A, WRONG**):
   - It is really **138 distinct edges re-recorded ~1811×** (non-idempotent
     recording re-emitting per resumable-window re-entry) — NOT 250k decisions.
   - **100% are institution-ENTITY → outcome-OBSERVATION `owl:equivalentClass`
     merges** — a category error; transitive closure collapses them into 3
     mega-classes (66/42/33). The store-poisoning failure mode, confirmed.
   - The deciding tier was **`mock-llm-verdict`** (reconcile ran `:llm-budget 0`
     with no real judge) merging on labels+descriptions alone. KEEP-guards
     bypassed: T2 number-guard reads only labels (discriminators are words +
     URI segments); T5 type-blocking needs `:type` on both but BOTH were nil;
     the T-identity keying-guard fires only for same-type-prefix URIs, so a
     cross-scheme entity↔observation pair slips past it.

   **The fix (four, sequenced keystone-first — restores existing doctrine, no
   new architecture, no delta-scoped embed/index rewrite):**
   1. **Budget-0 never merges** — at zero real-LLM budget the cascade must not
      merge on the LLM tier; an unconfirmed pair is KEPT + surfaced as
      requires-review (the locked doctrine, design-intent §1.4). Would have
      prevented 100% of this incident.
   2. **Cross-`:kind` block** — an entity and an observation may never be
      `equivalentClass`-merged (category error), independent of shared keys.
   3. **Idempotent equivalence recording** — dedup the sorted pair so a window
      re-entry does not re-emit; kills the 1811× inflation and the O(n²).
   4. **Grain-tuple-aware guards** — populate `:type`, and let the identity /
      number guards read the URI-segment grain-tuple + attributes, not only
      labels — so cohort/degree/measure differences KEEP even within one scheme.

   Throughput is RE-MEASURED after these land, not redesigned now — the O(n²)
   is expected to evaporate once the wrong merges stop.

   **Instrumentation (in this wave; the profiling OPTIMIZATION is deferred until
   re-measure).** The re-measurement must be ROOT-TRACEABLE FROM THE STORE ALONE
   — this forensic could only name the deciding tier by REPLAYING concepts
   because the equivalence events recorded zero evidence. Hard requirements:
   - Every `equivalence-recorded` event carries the **deciding tier**, the
     **`:kind`**, and the **evidence** that justified it (the fields/labels
     compared + why the KEEP-guards did/didn't fire) — so a wrong merge is
     debuggable to its root without a replay.
   - Phase markers with COUNTS: embed start/done, index start/done, container-
     profiling start/done, and per-window **concept + equivalence counts** added
     to the `reconcile-window-committed` body (today it carries only
     `:window-index`/`:window-count`).
   - All of it readable via the real projection / event bodies (never a byte
     regex over Fressian — the phantom-bug lesson). Thorough enough that the next
     "why is reconcile slow / why did this merge" question is answered by reading
     the store, not by re-deriving it.
   The 10.5-min container-profiling phase is measured (start/done markers) but
   its optimization is DEFERRED until a healthy (post-correctness) run shows its
   real share.

2. **Connectivity for single-source statistical files. — RESOLVED (grill):
   throughput-gated + a verification item, NOT a separate fix.** The mechanism
   supports accretion-order linking: the direct observation→entity join is
   byte-identical canonical-URI equality over ONE global URI scheme
   (`extract_subbehavior.clj:1499-1512`); reconcile, referential-integrity, and
   BOTH linking spines read the WHOLE accreted graph at land time
   (`central_evolver.clj:1010, 1072, 2169-2195`); referential-integrity never
   drops an edge (missing target → `:implied?/:enrichment-pending?` stub or
   near-variant ambiguity, `rlm_discovery.clj:1863-1928`); and the graph-context
   snapshot + shared vocabulary steer a later source's Model to ATTACH to
   existing entities rather than re-mint. Crucially the spines run as STEP
   4.5/4.6 AFTER all sources land+reconcile — so pseo's isolation 0-relationships
   is overwhelmingly a TIMEOUT artifact (the run never finished reconcile, so the
   spines never ran), not a modeling defect. The only residual real risk is
   SILENT cross-source fragmentation if a later source keys the same entity
   differently (different type-name or keying value → a separate implied stub
   instead of a union) — mitigated by graph-context + GC-6 shared vocabulary +
   the Bug-B type-name canonicalization, and to be VERIFIED with the inspector
   (fragmentation + a connectivity proof) after a real spine-then-enrich
   accretion (T5), never a new mechanism to build.

3. **Well-formedness residue.** One malformed `cohort::::::` URI (empty key
   segments) slipped the well-formedness guard in the pseo run. Minor, but the
   guard's predicate missed an all-empty composite key — settle whether that is
   in-scope for this wave or a standalone fix.

4. **Sequencing.** This throughput+connectivity wave vs the parked initiatives
   (the self-improving/evolutionary component split, the evolutionary docs
   overhaul, the BRYC head-to-head comparison's incremental build), and whether
   the full 5-source accretion proof runs BEFORE or AFTER the delta-scoped line
   lands (today it would hit the same wall pseo alone did).

## The documents

| Doc | What it grounds |
|---|---|
| [current-evidence.md](current-evidence.md) | The landed wave's verified outcomes + the live wages/pseo inspector evidence that moved the blocker |
| [whole-graph-inventory.md](whole-graph-inventory.md) | Every O(graph)/O(store) action: cost class, trigger, mitigations, localization seams — the throughput target list (heads 3.4/4.1/4.4 are the observation-scale wall) |
| [design-intent-ledger.md](design-intent-ledger.md) | What the builder is SUPPOSED to be: the intent, every material prior decision with its why, and the tensions between them |
| [incident-mechanics.md](incident-mechanics.md) | Historical: the store-poisoning causal chain (store since discarded; restore section moot) |
