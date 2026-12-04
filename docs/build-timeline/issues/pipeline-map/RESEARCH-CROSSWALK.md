# Research crosswalk — PRIOR-ART-AND-RESEARCH-LESSONS.md → the ontology builder

> LOCAL working document (never staged). Companion to README.md (the pipeline map).
> Input: `/Users/darylroberts/Desktop/PRIOR-ART-AND-RESEARCH-LESSONS.md` (v2,
> 2026-08-06 — the cross-terminal research report). Every claim here carries BOTH
> the report's section AND an independent source verification; nothing passes on
> the report's word alone.

## 0. The headline: Q2 is SOLVED (new forensic, this pass)

The report's §4 suggested our 18/18-`:unknown` CQ gate might be a starved-context
judge failure. We traced the full gate data-flow (code) and ran the store forensic
(both preserved stores). The answer is **richer than the hypothesis**:

**Correction to our own ledger first:** the merged-ipeds build had **6 CQs
evaluated 3×** (initial gate + 2 loop re-gates) = 18 `:ontology/cq-evaluated`
events — not 18 distinct CQs. (Forensic: scratchpad `cq-forensic-out.txt`;
`get-cq-evaluations` on tenant 28bba3fc, oid 2c5be84f.)

**Classification of the 6 `:unknown`s (all reasonings preserved verbatim):**

| CQ | Asks about | Verdict class |
|---|---|---|
| 0 Louisiana programs-by-institution | ipeds HAS state attrs; judge saw only AZ/CA in the capped 300-line enumeration | **STARVED-CONTEXT (plausible)** — the one case matching the report's hypothesis |
| 1 CIP→SOC outcomes | crosswalk's content | **GENUINE — unanswerable by this source** |
| 2 wages/earnings | pseo/wages content | GENUINE |
| 3 institutions→occupation (SOC) | crosswalk/onet | GENUINE |
| 4 tuition vs earnings | earnings half missing | GENUINE |
| 5 employment growth | wages/onet | GENUINE |

- **Judge parse-failure REFUTED**: every reasoning is rich, coherent,
  verdict-consistent, and correctly names what the graph has vs lacks.
  The judge performed well.
- **The pseo contrast confirms the gate WORKS when CQs match the source**: its
  gate passed with `:pass` verdicts carrying 25/6/5/6 evidence-uris and reasoning
  citing actual earnings values; its one `:unknown` (NAICS industry breakdown) is
  genuinely absent (industry was folded to qualifier attributes by design).

**The mechanism (now fully evidence-backed):**
1. CQ derivation grounds on the GOAL + survey-profile promise and is **never
   re-checked against what extraction actually landed**
   (validate_cq_subbehavior.clj derive contract; discovery_tree.clj:906-921 —
   "grounded against the PROFILE, never the extraction").
2. A single-source (iso) build against the 5-source goal therefore derives CQs
   that are structurally impossible for that source.
3. `failing-cq-verdicts` treats `:unknown` identically to `:fail` as a targetable
   gap (discovery_tree.clj:2280-2292) — so the loop pays a FULL focal-close
   re-extraction per impossible CQ before marking it unanswerable
   (central_evolver.clj:2035-2046). **A structurally-unanswerable CQ is the
   maximally expensive verdict the system can produce.** That, not judge failure,
   is what burned 53% of the 39-minute build.
4. The marginal case (CQ 0) exposes the secondary, additive problem: the gate's
   retrieval is crippled by construction (below), so even answerable-in-principle
   CQs can starve.

## 1. The CQ-gate retrieval is crippled by construction (code-verified, new)

From the full data-flow trace (all file:line at HEAD ce272d7d):

| Defect | Evidence | Effect |
|---|---|---|
| **ColBERT structurally OFF at gate time** | cq_runner.clj:552-558 passes NO `:colbert-index-id`; retrieval.clj:1439 gates the signal on it | The 21k-concept ColBERT index built by the SAME run is never consulted by the gate. `:signals-enabled` will *claim* colbert while `:batches-used` won't contain it — a silent asymmetry. |
| Lexical scores whole CQ sentences against labels | retrieval.clj:1065-1124 | ~0 for every sentence-shaped CQ |
| Graph BFS seeded from lexical hits | retrieval.clj:1375-1380 | → unseeded → empty. Retrieval degenerates to EMBEDDING-ONLY |
| Query embedding nil-fails silently | embedding.clj:153,175-177 (prints, returns nil) | zero hits, no trace |
| Retrieved hits STRIPPED of attributes | fuse-and-enrich retrieval.clj:1213-1226 drops `:attributes`; cq_runner.clj:457-459 then EXCLUDES retrieved URIs from the 50-concept attribute budget; the prompt's omission notice (:472-475) claims the retrieved block is "fully-attributed" — **false** | The 25 query-relevant concepts carry ZERO attribute-borne facts — deterministic starvation for attribute-borne CQs |
| Layer-1 deterministic path is dead code | classify-cq-layer :146-153 = 3 regexes ("is there a X concept?"); the derive prompt prescribes relationship-shaped questions (discovery_tree.clj:930-933) | ~100% of real CQs route to the LLM judge |
| No relationship retrieval exists | hybrid-search is concept-only; edges reach the judge only via the unranked 500-line enumeration cap | Derived CQs explicitly test cross-source RELATIONSHIPS — the fact-kind retrieval cannot reach |
| Open-world rubric + 300-of-21k enumeration | cq_runner.clj:75-131 rubric ("absence ⇒ not extracted yet"); enum caps :271-284 | Strong prior toward `:unknown` for any subject outside the head 300 |

## 2. The store cannot discriminate `:unknown` origins (root-traceable-evidence gap)

`:ontology/cq-evaluated` records verdict/reasoning/evidence-uris/gaps/layer —
but DISCARDS: the evidence text (never hashed/sized), retrieval hit counts +
per-signal ranks, `:batches-used`, the computed-then-dropped `:grounding-note`
(cq_runner.clj:638 vs emit-cq-event! :677-688), enumeration `capped?` facts, the
judge's raw verdict string + degradation flag (the eb12 judge-fn's parse fallback
to `:unknown` at eb12…:145-158 is a **println-only** degradation, invisible to
any forensic), and the judge model id. `:run-reason` (`:no-judge-non-layer1`) is
likewise dropped by gate-code (validate_cq_subbehavior.clj:399-417).

**Decisive minimal fix (from the trace):** persist
`{:retrieved-count :evidence-chars :enumeration-capped? :verdict-degraded?}` on
`:ontology/cq-evaluated`. With those four fields the a/b/c ambiguity resolves
mechanically. This is our own saved discipline
([[feedback_evidence_root_traceable_from_store]]) applied to the gate.

## 3. Report→our-effort mapping (validation + new mechanisms)

### 3a. §12's added recommendations = our Q-agenda, independently derived ✔
| Report (§12) | Ours |
|---|---|
| gate identity-bearing fields as hard constraints — machinery exists | Q1/W2 |
| define what an all-unknown gate should do (halting, not routing) | Q2 (now answered — see §0; the fix shape changes, see §4) |
| scheme-continuity + cost contract for re-passes | Q4 |
| `:fragmented?` in every completion gate | Q6 |
| P0.5 "wire the existing keying/scheme gates in the ontology builder" | Q1 as a P0 item in the report's own roadmap |

### 3b. New mechanisms adopted into our agenda (N-list, verification status)
- **N1 starved-context hypothesis** — TESTED (this pass): refined, not confirmed
  as the primary cause; 5/6 genuine + 1/6 plausible starvation; the additive
  retrieval-crippling is real and code-verified (§1).
- **N2 evidence hierarchy** (deterministic verifier > … > LLM judge) —
  code-verified opportunity: Layer-1 is dead code; many derived CQs ARE
  structural graph queries answerable deterministically (relationship existence,
  attribute presence) before any judge. ADR-0019's effect-grounding is the
  in-house template. *(sessions-ADR detail pending explorer A1)*
- **N3 judge-calibration benchmark** with starved-context + cross-rubric cases —
  stands; our CQ judge performed well here but has never been benchmarked; the
  gap3 exhibit (report §4 exhibit 3) shows the cost class. *(A1 verifying)*
- **N4 intervention records** — SHARPENED by the forensic: focal-close should
  emit a first-class intervention event (route, target CQ, baseline URIs, delta,
  futility outcome). The 3×-gate discovery came from event archaeology; an
  intervention event would make it a query.
- **N5 standing forensic machinery** — our B2 attribution + S-3 fragmentation
  report as defquery/read-models on Cameron's correlated-tracing keys.
- **N6 vocabulary persistence + semantic reconciliation** (the anti-recency
  mirror) — B1 measured the GC-6 vocabulary itself unstable across runs; the
  sessions lesson (exact-string protection strangles; semantic matching + spec
  persistence) is the shape of Q1's persistence half. *(A1 verifying mechanics)*
- **N7 one identity disease across both loops** — task-semantics-into-signature
  (sessions) and keying-into-gate (ours) are siblings; grill as one principle.
- **N8 N>1 + same-codebase A/B bars** for our V-proofs (frag-free ipeds proof is
  N=1 log-only).
- **N9 descriptions-for-retrieval** — full-body indexing, self-contained
  synthesis; NOTE our gate projection drops `:description` from in-scope
  concepts (interface.clj:289-295 cq-concept-projection) — the judge never sees
  descriptions in the enumeration at all.
- **N10 :preserve-failures?/retry adoption** — confirmed 0× in ontology (W8).

### 3c. Issues-vs-expectations corrections
- "Fires ≠ compounds" (report): channels can work while content is degenerate —
  our spine/reconcile mechanisms land correctly while schemes drift. Same class.
- **NEW (this forensic): "the gate isn't broken — the QUESTION is"**: the iso
  harness runs ONE source against the FIVE-source goal; 5/6 CQs were
  goal-anchored to content the source cannot contain. Expectation mismatch, not
  mechanism failure. The full accretion (all 5 sources) is the setting where
  these CQs become answerable — single-source `:failed-cq` verdicts must be
  read accordingly.
- Report Appendix-A items overlapping us (storage attribution 22.3%,
  complete≠unfragmented) were already resolved in our ledger — our adversarial
  method matches the report's recommended discipline.

## 4. The functional-fix list (concrete, evidence-backed, for the grill)

Ranked by (unblocks-the-capstone × evidence strength):

1. **F1 — CQ answerability triage (replaces the naive Q2 fix).** At derive time
   or gate time, tag each CQ with the source/content it requires (the derive
   step already writes per-CQ `:rationale` — currently never persisted:
   persist it). At gate time, a CQ whose required content class has not landed →
   `:unanswerable-yet` (a NEW verdict distinct from `:unknown`), NOT a targetable
   gap. Kills the guaranteed-futile 53%-budget re-extraction class outright.
   Seams: validate_cq derive persist (record `:rationale`), cq_runner verdict
   enum, discovery_tree.clj:2280 failing-cq-verdicts.
2. **F2 — wire ColBERT into the gate** (pass the index-id; it already exists) +
   stop stripping attributes from retrieved hits (fuse-and-enrich) + fix the
   false omission notice + index/render descriptions. Directly fixes the CQ-0
   starvation class. Seams: cq_runner.clj:552, retrieval.clj:1213-1226,
   interface.clj:289-295.
3. **F3 — record the gate's evidence facts on the event**
   ({:retrieved-count :evidence-chars :enumeration-capped? :verdict-degraded?}
   + :grounding-note + :run-reason). Makes every future 18/18-style mystery a
   query instead of a dossier. (Root-traceable-evidence discipline.)
4. **F4 — deterministic CQ layer revival**: relationship-existence and
   attribute-presence CQ shapes answered by structural queries before any judge
   (evidence hierarchy). Layer-1's 3 regexes → a real structural-question
   compiler.
5. **F5 — keying/scheme hard gate** (Q1/W2; report P0.5): wire `same-keying?`
   as gate+re-ask at the Model seam; persist the landed spec per source; later
   passes/runs reuse-or-justify (the vocabulary-persistence half, N6).
6. **F6 — re-pass contract** (Q4): focal-close reuses the LANDED model-spec
   verbatim (no re-model) + intervention event (N4) + cost guard.
7. **F7 — `:fragmented?` in the exit gate** (Q6) + N8 acceptance bars (N>1) +
   **the coherence-ratio metric** (5e): distinct-schemes-per-source ÷ runs as a
   standing identity-instability gauge (would have caught 5/3/1 automatically).
8. **F8 — leaf armor parity** (W8/N10): :retry + :preserve-failures? adoption
   pass over the ontology component.
9. **F9 — concept-description synthesis contract** (5f, the user's
   storage/discovery emphasis): adopt the principle-entry shape (observable
   trait + good-when/avoid-when guards + recommendation + confidence +
   evidence-count + timestamps) for concept/vocabulary descriptions; ban
   status-shaped entries in prompt AND schema; names carry DOMAIN/INTENT;
   **index full bodies** (and stop dropping :description from the gate
   projection); describe ≠ promote; build a deliberate SPLIT affordance
   (nothing today can un-merge an over-merged type — every force is convergent).
10. **F10 — contrastive late-interaction for ALL semantic matching we add**
   (5g/ADR-0016): dense cosine is refuted for short technical text; use
   ColBERT MaxSim, scored contrastively (inclusion-vs-exclusion, margin + cap).
   Applies to Q9 vocabulary reconciliation and any future semantic keying gate.

Sharpenings from the sessions verification folded into earlier fixes:
- F1 gains: distinguish judge-DEGRADED (parse fallback / starved inputs →
  circuit-trip, never a verdict — the gate-banded-output pattern) from genuine
  epistemic `:unknown`; a repeated-call variance guard on identical artifacts
  (the [1.0 0.0 0.0] tell); quarantine judge feedback that asserts missing
  evidence before it can reach any learning/consolidation path.
- F5 gains its mechanism: **carry-forward, not compare-after** — pass the prior
  LANDED spec into the Model prompt as an explicit keep/update/retire ballot
  (stability PRODUCED, not POLICED); per-entry rejection never whole-body;
  uncertainty ABSTAINS (never falls through to a new type name — the 8/8→0/8
  precedent); stable derived ids from (name, parent); two-level identity with
  the fine key derived from the PRODUCED artifact.
- F6 gains: ADR-0010's scoring≠gating separation — the gate verdict should not
  BE the control-flow call that triggers re-extraction.

## 5. Sessions-side verification (explorer A1) — COMPLETE, all claims verified at source

### 5a. Anti-recency mechanics (N6) — VERIFIED + the fix shape
`find-by-trait` (consolidator.clj:492-498) is literal Java string equality on an
LLM-authored sentence; one unmatched protected string voids the ENTIRE new body
(all-or-nothing, :513-572); 145/145 rejections verified; rejected bodies ARE
persisted on `:ontology/record-anti-recency-rejection` events (the backfill
corpus is real, :836-865). **The planned fix is not "compare semantically" —
it is CARRY-FORWARD: pass the prior protected traits INTO the generation prompt
as an explicit keep/update/retire ballot, so stability is PRODUCED rather than
POLICED; reject per-entry, never whole-body; always persist the rejected
artifact.** → This is the exact shape for our Q1 spec persistence: pass the
prior LANDED model-spec into the Model prompt as a keep/update/retire ballot,
don't regenerate-then-diff.

### 5b. P3 identity redesign (N7) — VERIFIED + the portable design
155/156 convergence measured the CONSTANT (byte-identical static signature; ≥16
distinct tasks absorbed). Redesign options on record, leaning **retrospective
artifact identity** ("the emitted tree IS the candidate"). Portable to us as
**two-level identity**: deterministic coarse key (source/schema shape) + fine
key derived from the ARTIFACT PRODUCED (the extracted instances/keying), not
the LLM's up-front naming. Also: audit what actually enters ANY identity key
before trusting a convergence/stability number.

### 5c. Judge-redesign specifics (N3) — VERIFIED, directly applicable to the CQ judge
- ADR 0011 shipped code: `gate-banded-output` (evaluation scale.clj:126-155)
  **throws on nil/empty output or missing usable level** — "a garbage level is
  an error, never a silent 0." Refinement for OUR gate: distinguish
  judge-DEGRADED (parse fallback, starved inputs → throw/circuit-trip) from a
  genuine epistemic `:unknown` (open-world absence → legitimate verdict). Our
  eb12 judge-fn's println-only `:unknown` degradation is exactly the anti-pattern.
- Discrete 1-5 bands with per-level text + deterministic `level->unit-score`
  mapping + reason-before-score by field order + typed-blackboard output (never
  JSON-in-prompt — the documented silent-empty failure).
- ADR 0010: scoring ≠ gating; judge as async event-subscriber that CANNOT drive
  a control loop — ours drove re-extraction because verdict and control-flow
  were the same call.
- ADR 0019: effect-grounding (judge reads the ARTIFACT via query, never the
  producer's narration); **verification-cap-at-band-3** (no verification
  evidence → capped at 0.5, applied in code AFTER the LLM — Goodhart-resistant);
  honesty floor (success claim over empty effect → 0.0). The cap pattern =
  "absence of proof COSTS score instead of scoring as unknown" — the defense
  shape our unenforced keying gates need.

### 5d. gap3 starvation (N1 origin) — VERIFIED with ADJUSTMENT
The empty context was in the JUDGE'S PROMPT (terminal RLM completion events
carry no :inputs; `build-trace-data` rendered `{}`; the reach-back fix landed 5
days AFTER the run). Detection was later + manual; meanwhile the artifact was
consolidated as a real weakness AND canonized into RLM-GUIDE.md:1022 as the
example of the loop working. **The tell: the same starved input scored
[1.0 0.0 0.0] — full-unit-interval variance on identical input IS the cheapest
starvation detector.** Three transfers: (a) a judge complaining about its own
inputs must trip a circuit, not produce a score; (b) repeated-call variance
guard on identical artifacts; (c) quarantine judge output whose feedback text
asserts missing evidence — once written into a description it becomes protected
evidence and then documentation.

### 5e. Harvest gate (composite caveat) — VERIFIED byte-identical to main
Gate = volume × quality × coherence ({:min-occurrences 10 :min-judge-average
0.8 :max-shapes-ratio 0.5}); judge-average IS a dimension-agnostic unweighted
mean over (vals judge-avgs) — sample counts discarded, divisor changes with
rubric. nil-quality ⇒ fail; no-parent ⇒ skip-never-orphan; fire-once keyed on
stable id not name. **The coherence ratio (distinct-shapes/occurrences ≤ 0.5)
is a READY-MADE identity-instability metric for us: distinct schemes per source
÷ runs would have caught 5/3/1 automatically.** Design drift confirmed: "reuse
the consolidator's synthesis LLM for :name/:summary" was implemented as NO LLM
at all → uuid names + raw-signature summaries ("fires ≠ compounds").

### 5f. Synthesis quality for descriptions (N9 — the user's storage/discovery emphasis)
The full contract is in code (consolidator reflection-instruction :42-120):
- 8 mandatory keys (capabilities/strengths/weaknesses/representative-uses/
  avoid-when/summary/version/consolidated-from-event-count; empty vectors OK,
  omission not).
- **Principle-entry shape** per strength/weakness: :trait (concrete OBSERVABLE
  pattern) + :good-when/:avoid-when guards + :recommended-pattern/-alternative
  + :confidence + :evidence-count + first-observed/last-reinforced. **The guard
  fields are the substrate of downstream enforcement** (EL-5's contrastive
  penalty consumes them) — not documentation.
- **"NEVER produce status-shaped entries"** (ban 'investigate/observed/unclear')
  — a prompt-level ban on exactly what our CQ judge produced 6×3 times.
- :summary self-contained — no file paths, no slice names (matches our saved
  descriptions-must-be-self-contained discipline).
- Typed blackboard fields per output (never JSON-in-prompt); trigger threshold
  (N=10) decoupled from context window (W=500).
- **ColBERT indexes :summary ONLY** (verified) → everything learned is invisible
  to retrieval; "index the full body" is their small/high-leverage fix — and
  OUR gate mirror: cq-concept-projection drops :description entirely.
- Naming must carry DOMAIN/INTENT, not structure ("email analysis" and "invoice
  analysis" collapse otherwise).
- **Describe ≠ promote**: every recurring pattern gets a described retrievable
  entry regardless of score; only well-scored ones promote.
- **No splitting mechanism exists — every force is convergent** (bundle-merge,
  shapes-ratio, anti-recency, dedup). A converging pipeline needs a deliberate
  splitting affordance. (Ours too: nothing can SPLIT an over-merged entity type.)

### 5g. Detect-and-defer + retrieval backend (ADRs 0014-0017, 0016)
- **Uncertainty creates nothing** (EL-3: fallback-mint 8/8 → 0/8 by returning
  :uncertain and SKIPPING dispatch). For us: a low-confidence identity
  resolution must ABSTAIN/defer, never fall through to "new entity type" — this
  alone converts 5/3/1 drift into a defer.
- De-conflate the scalar: match-confidence / novelty / uncertainty as separate
  signals, never one fitness number.
- References INFORM, never gate: always surface top-N + invite
  adopt/adapt/specialize/mint (the Model should see prior landed types as a
  ballot, not a constraint that silently fails).
- Capture early, gate late (gates govern SURFACING, not accrual — else
  bootstrap deadlock). Stable derived ids from (name, parent) — the
  anti-scatter primitive for a persistent vocabulary.
- ADR 0016: **dense single-vector cosine REFUTED for short technical text**
  (refactor margin −0.112, non-separable); **ColBERT MaxSim separable**
  (+5.459 vs −3.290, ~8.7-point window); always score CONTRASTIVELY
  (inclusion-vs-exclusion with margin + cap, grade don't zero). Any semantic
  matching we add (Q9 vocabulary reconciliation, S2b-style recovery) should be
  late-interaction + contrastive, not cosine.

## 6. SECOND PASS — BT structure, subbehavior decomposition, tools-per-step, efficiency (§1/§2/§3/§7/§13/§15)

The first pass prioritized judges/events/identity/descriptions. This pass covers
the report's engine/contract/tool/storage sections against OUR pipeline
specifically. Six further fixes (F11-F16) + two validations.

### 6a. §15 + Cameron's fixes — F11: externalize OUR heavy blackboard values (unclaimed win)
Verified: value_storage.clj defaults `:event-store`; externalization is opt-in
via `[:orc/value-storage :type]` with "deliberately no size thresholds or
value-shape policies" — and **no consumer anywhere configures a file store yet**.
Meanwhile OUR pipeline is the ecosystem's heaviest value producer:
`:concept-drafts`/`:relationship-drafts` ride the blackboard as single values
(the 110k-draft poisoning class; ME-4's 2.3GB trace bloat was largely our
builds). **F11: configure `{:orc/value-storage {:type :file-store}}` (local
backend) in the eb12/incremental runners' ctx** — every draft collection,
profile, and extraction-report becomes a SHA-256-verified descriptor instead of
inline event bytes. We are the motivating consumer Cameron's "no threshold yet"
note is waiting for; our store-size measurements (3.9GB→1.85GB per-event 22.3%)
become the before/after harness.

### 6b. §13 + §7 + §15 — F12: give the GATE bounded read-only graph TOOLS (kills the enumeration-cap class structurally)
The report's three threads converge here: "certain tools belong to certain
steps" (§13, our granted-source/V04 bounded-tools discipline is its praised
instance), "judges and replay must consume CANONICAL values rather than
truncated event previews" (§15 — a direct indictment of our 300-line
enumeration caps), and the RLM drill-down pattern (§7). Verified substrate:
`build-ontology-tool-bindings` (sandbox_tools.clj:699 — the S19 RLM ontology
tools) already exists. **F12: evaluate CQs through a bounded tool-using judge**
(a small terminal repl-researcher or tool-equipped :llm) with read-only graph
query tools (concept-by-attribute, edges-by-predicate, count-by-type) instead
of cramming a 1.4% enumeration into the prompt. The Louisiana CQ becomes one
query instead of a starved guess. Complements F2 (retrieval fixes) — F2 makes
the render honest; F12 makes rendering optional. Cost-bounded like Survey
(iteration cap, read-only allowlist — the tools-per-step manifest idea).

### 6c. §1 + §3 — F13: subbehavior POSTCONDITION contracts (declared effects at the seams)
The report's preconditions/effects recommendation, instantiated at our delegate
seams where deterministic checks are cheap: Model → spec keying-fields ⊆
profile columns (catches keying hallucination at the seam — B1 run-1's
[UNITID]-vs-[institution_id] divergence would have tripped it); Extract →
drafts conform to the canonical scheme + non-empty when containers-processed>0;
Reconcile → landed count + fragmentation delta; Embed → embedded==created.
Grain-floor + extraction-sane are existing instances of the pattern — this
generalizes it to every seam. (The neuro-symbolic-BT literature point: verify
the ENVELOPE around the LLM, not the LLM.)

### 6d. §1 — F14: outcome-vocabulary + nil→:success audit
"Every place a nil or an exhausted retry maps to :success is a place the
learning system trains on garbage" (the silent-success class, E4). Audit ours:
per-container failure rendering (::error markers → honest :failure ✓), the
delegate read-back paths, salvage writes, and the CQ verdicts (F1's
`:unanswerable-yet` is this vocabulary extension). Adopt the richer outcome set
(:inapplicable / :budget-exhausted / :partial) where our statuses currently
collapse distinctions.

### 6e. §2 — F15: conformance checking (declared pipeline vs executed trace)
Process-mining's core move — compare the trace with the declared tree; detect
skipped/repeated/unexpected steps — has a standing exhibit in OUR evidence:
the incremental manifest recorded `:completed-sources []` while 353,637 events
landed (MAP-A/E3), and the merged build ran reconcile 3× where the declared
pipeline runs it once per source. **F15: a standing conformance defquery**
(extends N5/Q8): given a root-trace, diff executed phases vs the declared
16-step map; flag skips, repeats, and never-reached terminals. Cameron's
correlated tracing supplies the join spine.

### 6f. §3 + §7 — F16: pre-execution dataflow validation ("every read has a producer")
The E4 cascade (nodes silently built with no reads/writes; vision leaves
without images) and our SURVEY-MAP class are the same defect. Emit-time schema
validation shipped for RLM trees; **F16 extends it to the REGISTERED pipeline
sheets**: at build-workflow! time, prove every :reads key has a producer
(blackboard seed or upstream :writes) and outputs conform to the parent
contract. Cheap, static, catches the hand-plumbing errors that
orchestration-around-the-tree (W4) makes likely — and becomes load-bearing if
Q3 (one big tree) is adopted.

### 6g. Validations (no action, recorded for the grill)
- **§1's HTN division of responsibility VALIDATES our decomposition**: fixed BT
  = known policy; RLM only for unknown-shaped steps. Our exactly-one
  repl-researcher (Survey) is the report's own recommended shape — the
  2026-06-16 "prompt-bloat treadmill" PRD is cited as the in-house proof. The
  decomposition itself is NOT a weak point; the orchestration-around-the-tree
  (W4/Q3) and the seam contracts (F13/F16) are.
- **§7's adaptive-router escalation** (fixed leaf → template → RLM → human) is
  the shape for container-treatment escalation if selection confidence is ever
  low — noted, not urgent (selection already degrades honestly).
- **§7 preserve-alternatives**: our `degraded-model-spec-raw` (retained verbatim
  on retry) is the in-pipeline instance; Q9's spec ballots make it durable.

## 7. Provenance
- Report: /Users/darylroberts/Desktop/PRIOR-ART-AND-RESEARCH-LESSONS.md (v2)
- CQ-gate trace: full data-flow with file:line (this dossier §1-§2; explorer
  transcript preserved in the session tasks dir)
- Store forensic: scratchpad cq_forensic.clj + cq-forensic-out.txt (both stores,
  read-only, real projections; 0 orphan JVMs)
- Our prior evidence: README.md (the map), B1/B2 probes, MAP-A verdicts
