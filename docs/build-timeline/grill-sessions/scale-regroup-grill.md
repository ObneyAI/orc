# Grill — the scale regroup: localized-graph actions, declared grain, and the landing gate

**Input:** the scale-regroup dossier
([`../issues/scale-regroup/README.md`](../issues/scale-regroup/README.md) —
incident mechanics, whole-graph-action inventory, design-intent ledger).
**Trigger:** five incidents sharing one disease — actions whose cost grows
with the TOTAL graph/store rather than the CHANGE being processed — the
fifth of which poisoned the accretion store (38,254 → 112k+ concepts,
1.14M wrong merges). Seven questions were put; all seven resolved.

## Q1 — Grain for statistical sources → DECLARED GRAIN-TUPLE

**The reframing that unlocked it:** the clean landing (3,420 outcomes) and
the poisoned landing (109,965) were BOTH observation-grain; they differed
only in which qualifier dimensions made the tuple — and nobody had ever
chosen the tuple. It was an emergent property of the author's URI shape.

**Resolved:** the observation grain becomes a first-class declared field of
the model-spec — the Model (the doctrinal decision locus) declares the
observation entity-type + grain-tuple, chosen to serve the derived
competency questions. Canonical URIs mint FROM the declaration; the
deterministic layer validates landed cardinality against distinct declared
tuples (gate + re-ask, never spec mutation); dimensions left out are
qualifier attributes. Earnings reference grain: the 4-segment tuple
(institution/cip/degree/cohort), industry+geography as qualifier
attributes, revisited only if the CQ gate proves they can't be answered
that way. → ADR-0003.

## Q2 — Starvation-proof sampling → EXACT BOUNDED-STREAM COLUMN STATS

The shape classifier's evidence was the FIRST 64 rows at offset 0 — on
sorted data, structurally blind to key repetition (the verdict flipped run
to run, which is why the wide-stats guard never armed). Options weighed:
multi-window sampling (reduces variance, doesn't eliminate it), verdict
cross-checks (second mechanism to maintain), exact bounded-stream stats.

**Resolved:** one streaming pass per container (bounded, e.g. 50k rows or
the full container) computing EXACT per-column distinct counts and numeric
fractions — removes the failure class, not its probability. Plus: the shape
verdict is PERSISTED as an event (during the incident forensics the
assigned shape could not be determined from the store).

## Q3 — Landing as a gate → PROBE TO COMPLETION, PROGRESS WATCHDOG, LOUD FAIL

Context that changed the calculus: probes dropped from ~1.5 s to
milliseconds (the matrix hoist + late-interaction opt-out), so capacity
grew ~100×; and declared-grain canonical URIs make re-lands hit the free
exact-URI path — the probe load concentrates on genuinely new concepts.

**Resolved (with a user-driven refinement):** no new timeout knobs. The
probe pass runs TO COMPLETION over all non-exact drafts by default. The
only watchdog is PROGRESS-BASED — abort on stall, never on a clock while
progress continues (the week's ceiling-burn-then-retry pathology, made
policy). Inverted semantics on abort: budget/stall exhaustion no longer
degrades to landing-unprobed — any unverified draft FAILS the source loudly
with counts; the manifest does not advance. Explicit, recorded
`:allow-unverified-landing` override for deliberate bulk loads. The gate
lives between the probe pass and the landing loop. The
progress-over-ceilings principle is to be generalized to the delegate
derefs (wave hygiene).

## Q4 — The delta-scoped line → ONE PATTERN, ONE WAVE

**Resolved:** the wave ships the entries that share ONE proven pattern
(fold events into a maintained view; read the view): the persisted LSH
blocking index as a read model (the keystone — kills the per-source
whole-graph re-block), then judge-on-write, then the batch of
watermark/point-lookup conversions (the six full-map reads, the CQ-gate
count digests, the evolver's graph-size probe). Explicitly parked (novel
machinery each): the lexical inverted index, incremental late-interaction
indexing, the incremental adjacency cache, the delta-aware CQ gate. The
boundary rationale: ship what makes ACCRETION cost track change size; park
what makes RETRIEVAL cheaper.

## Q5 — Dedup identity-key correctness → THE IDENTITY KEEP-GUARD

The cascade merged observations differing only in cohort year: the
discriminating value lived in a URI segment invisible to the
label-comparison tier — violating the cascade's own doctrine ("differ in
any number → KEEP") through a blind spot.

**Resolved:** a new KEEP-guard at the front of the cascade (beside
disjointness): same entity-type + SAME identity keying scheme + DIFFERENT
values → KEEP unconditionally, no LLM spend. The boundary that preserves
cross-source merging: the guard fires ONLY when keying schemes match;
different schemes fall through to the existing tiers untouched. Secondary:
observation labels RENDER their grain values — for human/judge legibility,
never for identity.

## Q6 — Store surgery → APPROVED, RUNS FIRST

**Resolved:** surgery before any fix work — the clean baseline speeds every
iteration, the fix wave's acceptance evidence needs it, and the pre-surgery
byte-for-byte copy doubles as a real-poison test fixture for the gate and
guard slices. The append-only-purity trade-off is recorded → ADR-0004.

## Q7 — Sequencing → THE WAVE, THEN THE PROOF, THEN THE SPLIT

**Resolved order:**
1. Store surgery (now).
2. The fix wave, dependency-ordered, each slice via the
   handoff → TDD → inspect cadence:
   **W1** exact-stats sampling + persisted verdict ·
   **W2** declared grain + canonical observation URIs + conformance gate ·
   **W3** the identity KEEP-guard ·
   **W4** the landing gate (probe-to-completion, progress watchdog,
   loud fail + override) ·
   **W5** the delta keystone (persisted blocking index → judge-on-write →
   the watermark/point-lookup batch) — INSIDE the wave, because the proof
   run itself benefits from delta-scoped reconcile ·
   **W6** hygiene: Throwable guard generalized to every fire-and-forget
   processor future; progress-over-ceilings on delegate derefs.
3. The proof: pseo re-lands at the declared grain on the clean store →
   the accretion-complete readout → the head-to-head comparison's
   incremental build resumes.
4. After the proof: the self-improving/evolutionary component split, then
   the docs overhaul (absorbing the new glossary terms, ADR-0003/0004, and
   the dossier).
5. Parked: lexical index, incremental late-interaction indexing,
   delta-aware CQ gate, ingestion-streaming, upstream LLM-client fixes.

## Artifacts of this session

- `CONTEXT.md` — new terms: Observation, Grain-tuple, Declared grain,
  Qualifier attribute, Unverified draft, Landing gate, Progress watchdog,
  Identity keying scheme, Blocking index.
- `docs/adr/0003-declared-observation-grain.md`
- `docs/adr/0004-surgical-truncation-of-poisoned-window.md`
- Next step: `/to-prd` over this session → the fix-wave PRD.
