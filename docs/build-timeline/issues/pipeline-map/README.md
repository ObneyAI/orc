# The Evolutionary Ontology Pipeline — full map + adversarial teardown

> LOCAL working document (never staged). The visually reviewable version is the
> private Artifact page; this is its source-of-truth mirror. Every annotation
> carries a citation (file:line at HEAD `c7189a18`, store+query, or log path).
> Claims verified against raw evidence only — UNVERIFIABLE is marked honestly.

## 1. The pipeline, drawn as the ORC sheet it (mostly) is (verified at c7189a18)

House behavior-tree style (README / EVOLUTIONARY-PIPELINE.md / teaching material):
node cards carry the NODE TYPE + the ▸ reads / ◂ writes blackboard contract; ▾ marks
a delegated subbehavior; honest `:status` outcomes on the right; W-tags = teardown
findings. The one deliberate deviation IS the finding: the top-level "sequence" and
the loop body are plain Clojure, not tree nodes — W4.

```mermaid
flowchart TB
  caller["<b>run-central-evolver!</b><br/><i>central_evolver.clj:2410</i><hr/>▸ reads&nbsp;&nbsp;ontology-id, sources, goal, judge-fn<br/><b>W9</b> :budget accepted-but-UNUSED (loop runs 3, not 40)"]:::input
  caller --> gvm(["<b>greenfield or maintain?</b><br/>CONDITION · code :2494<hr/>▸ reads&nbsp;&nbsp;current graph projection"]):::cond
  gvm --> root

  subgraph PIPE["the evolver 'sequence' — ⚠ W4: sequenced by PLAIN CLOJURE, not a real tree; each step is a THROWAWAY one-node sheet; no persistent blackboard between steps"]
    direction TB
    root["<b>evolver pipeline</b><br/>SEQUENCE (in code) · :2104"]:::seq
    root --> s1[["<b>1 · Survey</b> &#9662;<br/>delegate · once per source<br/>REPL-RESEARCHER · TERMINAL · 20 iters · 600s<hr/>▸ reads&nbsp;&nbsp;goal, source-descriptor<br/>◂ writes&nbsp;&nbsp;profile"]]:::rlm
    root --> s2[["<b>2 · Derive CQs</b> &#9662;<br/>delegate · LLM + persist + gate<hr/>▸ reads&nbsp;&nbsp;goal, ALL profiles<br/>◂ writes&nbsp;&nbsp;competency-questions"]]:::llm
    root --> s3[["<b>3 · Synthesize vocabulary</b> &#9662;<br/>delegate · LLM ×1 — the GC-6 keystone<hr/>▸ reads&nbsp;&nbsp;goal, ALL profiles<br/>◂ writes&nbsp;&nbsp;vocabulary"]]:::llm
    root --> s4["<b>4 · per-source fan</b><br/>each source in order, graph grows between"]:::fan
    root --> s5["<b>5 · global joins</b><br/>CODE · no LLM<br/><i>skos hierarchy · linking-key spine (URI-S1) ·<br/>value recovery (URI-S2b)</i>"]:::code
    root --> s6["<b>6 · build!</b><br/>CODE · 7-stage skeleton<hr/>exit: pass ≥ 0.8 · unknown ≤ 0.3<br/><b>W6</b> :fragmented? NOT in the gate"]:::code
    root --> s7["<b>7 · CQ gate</b><br/>LLM judge per CQ · in-process<hr/>▸ reads&nbsp;&nbsp;persisted CQs, graph<br/>◂ writes&nbsp;&nbsp;cq-verdict, graph-health<br/><b>W3a</b> measured: 18/18 :unknown at 21k concepts"]:::llm
    root --> s8["<b>8 · CQ-objective LOOP</b><br/>bounded · ≤ 3 iterations"]:::fb
  end

  subgraph SRC["per-source subbehavior (step 4)"]
    direction TB
    p1["<b>graph-context snapshot</b><br/>CODE · :249<hr/>◂ writes&nbsp;&nbsp;graph-context<br/><b>T3</b> bounded 12 types · 3 URIs — starves keying reuse"]:::code
    p1 --> p2["<b>select containers</b><br/>CODE profile/classify/ref-signal + 1 LLM rank<hr/>▸ reads&nbsp;&nbsp;goal, CQs, candidates<br/>◂ writes&nbsp;&nbsp;selected-containers"]:::code
    p2 --> p3[["<b>Model</b> &#9662;<br/>delegate · LLM ×1 (±resilience)<hr/>▸ reads&nbsp;&nbsp;goal, profile, vocabulary, graph-context,<br/>subordination-evidence — <b>NEVER the CQs</b><br/>◂ writes&nbsp;&nbsp;model-spec, candidate-axioms<br/><b>W1</b> 5/3/1 types across identical runs<br/><b>W2</b> keying drift UNGATED (same-keying? unused)"]]:::llm
    p3 --> p4[["<b>Extract</b> &#9662;<br/>delegate · CODE orchestrator :2320<br/><i>hand-rolled parallel-map ×5 — NOT :map-each<br/>(documented framework-bug workaround)</i><hr/>per container: sample CODE → author LLM → apply CODE<br/>+ GC-1 canonicalize + S2a stamp<br/>◂ writes&nbsp;&nbsp;concept-drafts, relationship-drafts"]]:::sub
    p4 --> p5[["<b>Reconcile</b> &#9662;<br/>delegate · CODE only · resolve-then-commit! :900<br/>2000-draft windows · cascade llm-budget 0<hr/><b>W7</b> merge tiers: exact-norm + JW ≥ 0.95 ONLY —<br/>no path when schemes drift"]]:::code
    p5 --> p6["<b>Axiom · Embed+Index</b><br/>CODE · GC-12 incremental · ColBERT"]:::code
  end
  s4 -.-> SRC

  subgraph LOOP["CQ-objective loop body (step 8)"]
    direction TB
    l1["<b>route</b><br/>LLM · :1702 · 120s<hr/>▸ reads&nbsp;&nbsp;failing-cq, graph-health — <b>W3b STARVED</b><br/>(no extraction/selection/fragmentation reports, no history)<br/>◂ writes&nbsp;&nbsp;route ∈ extract·model·reconcile·axiom·terminate"]:::llm
    l1 --> l2["<b>focal-close</b><br/>CODE · :1753<hr/><b>W3c</b> :extract/:model = FULL re-model-extract —<br/>no scheme continuity, no cost guard<br/>(measured: 0 merges, +63% concepts, 53% of budget)<br/>+ CQ-1 futility gate on the reconcile side"]:::code
    l2 --> l3(["<b>re-gate + progress?</b><br/>CONDITION<hr/>no progress → CQ marked unanswerable"]):::cond
  end
  s8 -.-> LOOP

  s8 --> done["<b>:complete</b><br/><i>the gate passed</i><br/><b>W6</b> can coexist with 282 dual-scheme identities"]:::out
  s8 --> fcq["<b>:failed-cq</b><br/><i>budget-exhausted or all-remaining-unanswerable</i>"]:::out
  s8 --> partial["<b>:partial-reconcile</b><br/><i>≥1 source's drafts never landed</i>"]:::out
  s1 -.->|"a survey fails"| f1["<b>:failed-at-survey</b>"]:::out
  s2 -.->|"derivation fails"| f2["<b>:failed-at-derive-cqs</b>"]:::out
  s3 -.->|"synthesis fails"| f3["<b>:failed-at-synthesize-vocabulary</b>"]:::out
  s4 -.->|"any Model→Extract fails"| f4["<b>:failed-at-model-extract</b>"]:::out

  classDef input fill:#14532d,stroke:#4ade80,color:#fff,stroke-width:2px;
  classDef seq fill:#1e3a8a,stroke:#60a5fa,color:#fff,stroke-width:2px;
  classDef fb fill:#7c2d12,stroke:#fb923c,color:#fff,stroke-width:2px;
  classDef cond fill:#713f12,stroke:#facc15,color:#fff;
  classDef llm fill:#4c1d95,stroke:#c4b5fd,color:#fff;
  classDef code fill:#0f766e,stroke:#5eead4,color:#fff;
  classDef fan fill:#9d174d,stroke:#f9a8d4,color:#fff,stroke-width:2px;
  classDef rlm fill:#9d174d,stroke:#f9a8d4,color:#fff,stroke-width:2px;
  classDef sub fill:#1f2937,stroke:#94a3b8,color:#e5e7eb,stroke-dasharray:4 3;
  classDef out fill:#334155,stroke:#94a3b8,color:#fff,stroke-width:2px;
```

<details><summary>Extra caps/budgets not drawn (kept from the code trace)</summary>

- register-pipeline-sheets! :267 (once, idempotent); canonicalize-spec :code node :143 between Model and Extract (vocab snap, no mutation)
- container profiling: 2000 rows or 12×100 windows (CQ-2), + 1 LLM rank :1553
- Model re-asks: ≤3, triggers = empty-vocab / grain-floor ONLY
- Extract: cap 25 containers · 50 windows · 280s/child-tick; per-container unit = sample→author→apply with resilience
- global joins: :1002 / :1044 / :1124; build! deterministic_skeleton.clj:983
- CQ gate cq_runner.clj:690; route timeout 120s; loop ≤3 iterations, futility-epsilon 0.01
</details>

## 2. S1 — behavior-tree usage audit (each step vs ORC-PRINCIPLES)

| Step | Node choice | Verdict vs principles | Finding |
|---|---|---|---|
| Survey | `:repl-researcher` terminal, `allow-emit-tree? false`, 20 iters | ✔ right node (open exploration of an unknown source); recursive deliberately off | The ONE sanctioned heavy node (ledger T7 tension). OK. |
| Derive-CQs | `:llm` + `:code` persist + `:code` gate | ✔ single-turn reasoning = `:llm` (P6) | Gate runs WITHOUT a judge at this seam (fn can't cross `:delegate`) → non-L1 CQs get `:no-judge-non-layer1` — a known seam limitation. |
| Synthesize-vocab | `:llm` ×1 | ✔ | Output normalized at seam (C1-parse tolerance). |
| Select rank | `:llm` ×1 | ✔ | Honest degrade to structural order on failure. |
| **Model** | `:llm` ×1 (±resilience subtree) | ✔ node type; ⚠ **one mega-decision** | ONE call decides entity-types + keying + kind + grain + embed-fields + linking-keys + axioms for a whole source. No per-decision verification; the only re-ask triggers are empty-vocab & grain-floor. Keying/grain drift is UNGATED (→ B1 probe). |
| **Extract orchestration** | `:code` hand-rolling `bounded-parallel-map` (5×), child ticks | ⚠ **fights the BT** (P14) | `:map-each` would be the idiomatic node — but `issues/mapeach-delegate-leaf-loses-writes.md` documents the framework bug (`:map-each` + `:delegate` leaf silently collects `[{} {}]`) that forced the workaround (T7). The workaround works but bypasses BT-level observability/policies for the fan-out. |
| Per-container author | `:llm` author + `:code` apply + resilience | ✔ textbook | Deterministic gate `{:extraction-sane true}` — good. |
| Reconcile | `:code` only; cascade `:llm-budget 0` | ✔ deliberate (doctrine) | BUT: with budget 0 the ONLY merge tiers are exact-normalization and JW≥0.95-with-agreeing-descriptions (T6). Cross-source same-entity-different-label can NEVER merge unless URIs/values match. The design bets EVERYTHING on prevent-at-source identity. |
| Axiom / Embed | `:code` | ✔ | — |
| CQ gate | in-process LLM judge (not a sheet) | ⚠ necessary (fn value can't cross `:delegate`) | Means the gate is invisible to BT-level tracing/budgets. |
| **Route** | `:llm` reads `[:failing-cq :graph-health]` | ⚠ **starved** (T2) | Cannot see extraction report, selection report, degrade counts, scheme-fragmentation (S-3), per-source outcomes, or its own past route outcomes when choosing where to spend an iteration. |
| Focal-close | plain code re-invoking seams | ⚠ (T4) | `:extract`/`:model` re-runs the ENTIRE model-extract for the source (~26 min timeout class) per iteration; CQ-1 gates the reconcile side only. |

## 3. S2 — information-flow audit (what each LLM node actually SEES)

| LLM step | :reads | Exists elsewhere but NOT passed | Risk |
|---|---|---|---|
| Survey | goal, source-descriptor | (first step — nothing exists yet) | — |
| Derive-CQs | goal, ALL profiles | — | — |
| Synthesize-vocab | goal, ALL profiles | container shapes/roles (computed LATER per source) | Vocab is synthesized BEFORE any container classification exists — it can't use structural evidence of which columns are keys. |
| Select-rank | goal, CQs, candidates | graph-context (passed to select for parent-resolution but NOT into the rank prompt per :1378 reads) | Minor. |
| **Model** | goal, profile, vocabulary, graph-context, subordination-evidence | **Prior sources' full keying decisions** (only 12-type/3-URI snapshot survives, T3); the CQs (never passed!); prior RUN's spec for the same source (nothing persists specs across runs); S-3 fragmentation state | **The keying-consistency signal is starved exactly where keying is decided.** The Model also never sees the competency questions it must ultimately satisfy. |
| Per-container author | model-spec, sample-rows, container | reference-signal / role of THIS container (subordination evidence stops at the Model) | Author can re-freelance grain per container; the vocab binding + sane-gate catch type drift but not grain drift. |
| CQ judge | CQ + retrieved evidence | — | Evidence bounded (CQ-1 fix). |
| **Route** | failing-cq, graph-health | extraction-report, selection-report, per-source reports, degrade counts, S-3 scheme report, iteration history beyond the loop's own bookkeeping | **Chooses :extract/:model/:reconcile blind to what extraction/selection actually did.** |

## 3b. S3 — how the SHIPPED ORC projects differ (verified comparison)

Examined: bryc-workshop (30 workflows), yellow_ventures (22), obney-ops-workshop
(transcript-correction line). Verdict: **they orchestrate INSIDE the tree; the
ontology pipeline orchestrates AROUND it.** Spot-checked claims marked ✔.

| Dimension | Shipped projects | Ontology pipeline |
|---|---|---|
| Top-level orchestration | ONE ORC tree per pipeline (bryc orchestrator.clj:352-477 = one sequence of 13 delegates + 6 code adapters, ONE tick, ONE blackboard) | Plain Clojure sequencing (central_evolver.clj:2105-2459); `delegate-subbehavior!` builds a THROWAWAY one-node tree per step (:592-644) |
| Cross-step memory | The persistent blackboard IS the memory — ~20-25 keys, every one with a prose :description naming its producing phase (bryc :270-320; obney-ops :812-920 with a hard "described-once, no JSON examples" contract) | NO persistent blackboard across steps; every cross-step fact hand-re-plumbed as an :inputs map into the next disposable tree (the `canonicalize-model-spec-types` node :235-242 exists ONLY to re-snap names to what a previous step landed — paying by hand for the shared memory shipped trees get free) |
| Decision-node context | Rich + raw artifact: obney-ops verifier re-reads the RAW transcript + prior evidence/rejections (:997); yv judge reads council survivors + full profile under :rlm 12 iters | ROUTE reads [:failing-cq :graph-health] only, ≤3 tries — "a router that sees only a CQ string and three rates cannot converge in 3 tries" |
| Fan-out | `:map-each` + `:parallel` + `:preserve-failures? true` EVERYWHERE (obney-ops on every map-each; yv calls it THE pattern) | Hand-rolled `bounded-parallel-map` (Semaphore+futures), invisible to tick/blackboard machinery; **`:preserve-failures?` appears 0× in the ontology component** ✔ |
| LLM-leaf armor | `:retry {:max-attempts 2 :backoff-ms …}` on EVERY llm leaf (obney-ops :972,:1020,:1063…) | **`:retry` in ontology core only in field_analyzer_workflow** ✔ — the evolutionary path's leaves are unretried (resilience = the with-resilience subtree pattern instead) |
| Recursion | Used precisely where the model must ground over data too big for a prompt (yv judge/chat-agent `:rlm true` 8-12 iters) | Deliberately OFF everywhere except terminal Survey; the Model prompt explicitly says "ignore emit-tree!/final! guidance" — yet Model/reconcile have exactly the too-big-to-prompt shape |
| Redundancy | yv: council of N independent runs reconciled by an RLM judge | Single-shot Model per source; no cross-run reconciliation of specs |
| Ambiguity path | bryc deterministic resolver skips-and-logs ambiguous cases OUT of a pipeline with 24 other LLM decisions | Reconcile `:llm-budget 0` → `:requires-review` accumulates with NO escalation path, and the unresolved set IS the capstone output |

Testable implication (the agent's concrete experiment, kept verbatim as a candidate):
collapse STEP 2→6 into a single dsl/workflow with one declared ~15-key blackboard
and 8-10 delegate nodes (the bryc orchestrator shape) so profile/vocabulary/
graph-context/model-spec/CQ-history are LIVE on one blackboard for ROUTE to read;
widen ROUTE's :reads; add :retry/:preserve-failures? parity.

## 4. Evidence-verified claims ledger (Phase A — store re-inspections + log mining)

| Claim | Verdict | Key evidence | Adversarial finding |
|---|---|---|---|
| C1 pseo completed (~18 min, :complete/:cq-gate-passed) | **CONFIRMED** | iso-pseo-cq1cq2.log L880-882 + store re-inspection reproduces exactly (18,338 concepts, 53,712 rels, 0 dangling) | BUT the store's S-3 report shows **282 fragmented identities** (every CIP dual-schemed `cipcode` ↔ `educationalprogramcip`) — the log only printed graph-health (count 1). "Completed" ≠ "unfragmented". |
| C2 Aug-3 clean ipeds (:failed-cq, 8933, 0 rels, frag-free) | **CONFIRMED (log) / UNVERIFIABLE (store)** | ipeds-after-v.log L3434-3521 verbatim; store now holds only the Aug-4 tenant | The frag-free live proof is permanently log-only (T5). |
| C3 merged ipeds store numbers | **CONFIRMED — store reproduces log exactly** (30,940 / 38,274 / unitid 2,238 / educationalprogram 16,700) | fresh inspection, WAL replayed | `status: nil termination: nil` — the run had NO clean terminal; +2,848 singleton `educational-program:NN.NNNN` colon-URIs (graph-health 2848 / S-3 2459). |
| C4 frag baseline (6089+5849+1008; S-3 6070) | **CONFIRMED exactly** | fresh re-inspection | MORE disease than claimed: +5,000 singleton `program-completion:*` row-grain URIs beside 10,000 `programcompletion`, + near-dupe `institution↔institutionenrollmentbyage`. |
| C5 store shrink = Cameron's fix | **ATTRIBUTION REFUTED** | per-event: 11,159.7 → 8,667.5 B/event = **22.3%** honest per-event reduction | The 53% headline conflates the fix with a 39.7% smaller event count (shallower run). |
| C8/C9 crosswalk/wages/onet current-stack evidence | **CONFIRMED: none exists** | empty iso dirs; the crosswalk/wages successes are Jul-31-stack (pre CQ-1/CQ-2/Cameron/URI-spine); onet has NO isolation evidence on ANY stack | 3 of 5 sources are terra incognita on the current stack. |
| C10 chain never read back connected | **CONFIRMED** | EB12 artifact `:no-complete-chain true` (only occurrence); GC-11c pending; no newer contradicting evidence (all post-June stores single-source) | — |
| C11 accretion never completed | **CONFIRMED** | manifest `:completed-sources []`; both accretion logs end SILENTLY mid-flight (no terminal marker, no exception) | Why each run stopped is unrecorded — the harness kill left no trace. |
| C12 flakes are load artifacts | **CONFIRMED** (this session's isolation runs) | envelope-sequence + judge slow-burst pass 3/3 isolated | — |

## 5. Probe results

### 5a. B1 — modeling-stability probe (survey→derive→vocab→select→model ×3 on ipeds, same goal/model/prompts)

Raw specs preserved verbatim: scratchpad/b1-spec-run-{1,2,3}.edn (70-75KB each).

**C6 verdict: CONFIRMED by measurement — every identity-bearing axis varies run-to-run.**

| Axis | Run 1 | Run 2 | Run 3 |
|---|---|---|---|
| entity-type count (model-spec) | **5** | **3** | **1** |
| institution type name | Institution | Academic Institution | Institution |
| institution keying (spec) | [UNITID] | [UNITID] | [unitid] |
| program keying (spec) | **[UNITID program_id]** (composite) | **[program_id]** (single) | *(absent — type not modeled)* |
| observation type + grain | Program Outcome [UNITID program_id academic_year] | Academic Metric Observation [UNITID academic_year credential_level] | *(absent)* |
| linking-keys (spec) | [cip_code soc_code institution_id UNITID] | [UNITID cip_code soc_code **unitid**] (both cases!) | [unitid cip_code soc_code] |
| **vocabulary** institution keying | **[institution_id]** | [UNITID] | [unitid] |
| **vocabulary** program keying | [program_id] | [program_id] | **[program_id cip_code unitid]** (3-field) |

Three deeper findings (all code-verified):
1. **The Model diverges from its OWN vocabulary within a run**: run 1 spec keys institution
   [UNITID] while its constraining vocabulary says [institution_id] — no retry fired.
   Verified root: the binding enforces TYPE NAMES only (`canonical-types` / admit-proposal /
   empty-vocab hard stop); **`same-keying?` exists (vocabulary_binding.clj:375) but is used
   only for cross-pass name-snapping — there is NO gate/re-ask on keying-field disagreement.**
   Keying fields mint the URIs → identity stability rests on an unenforced field.
2. **The Model can silently UNDER-model**: run 3 modeled 1 entity type while its vocabulary
   declared ≥3 (program, field dropped) — nothing gates coverage against the vocabulary.
3. The GC-6 vocabulary itself is unstable run-to-run (keying: institution_id vs UNITID vs
   unitid; program single vs 3-field composite) — the keystone stabilizes naming
   *within* a run, not identity *across* runs.

Probe caveats (honest): surveys completed in 4-8s producing 3-4.3KB profiles (production
surveys run longer/richer); profile-level variance was ALSO observed (linking-keys
institution_id vs unitid) so variance originates at BOTH survey and model. Extraction was
bounded (1 container × 2 windows) — irrelevant to spec capture. mx :success ×3,
vocabulary-retries 0 ×3.

### 5b. B2 — where the 39 minutes actually went (store forensic, tenant 28bba3fc)

**C7 verdict: PARTIALLY RIGHT, MECHANISM WRONG.** Extraction burned ~11%; **~75%
went to windowed reconcile**, and the single largest sink (53%) was a SECOND
reconcile the CQ loop caused. Timeline (2,338s total; scripts + full output
preserved in the session scratchpad):

| Phase | Duration | % |
|---|---|---|
| setup+survey+derive+vocab+profiling | 36.5s | 1.6% |
| model+extract+land pass 1 (26 parallel container ticks) | 107.3s | 4.6% |
| **reconcile #1** (60 windows) | **491.6s** | **21.0%** |
| axiom + embed + ColBERT index (18,932 embedded) | 56.0s | 2.4% |
| reconcile #2 (3 windows) | 15.9s | 0.7% |
| CQ loop: gate (18 evals) + 3 routes + 2 focal reconciles | 196.1s | 8.4% |
| model+extract pass 2 (CQ-routed re-run) | 147.2s | 6.3% |
| **reconcile #3 — KILLED at window 55/68** | **1,238.1s** | **53.0%** |

**The causal chain of the failure, now fully measured:**
1. Gate judges **ALL 18 CQs `:unknown`** — even with 21k concepts + embed + index,
   the gate could answer NOTHING (the objective function itself returned no signal).
2. The starved ROUTE (sees only failing-cq + graph-health) picks re-extract.
3. Focal-close re-runs the ENTIRE model-extract (T4).
4. The pass-2 model/authors mint a **different URI scheme** than pass 1
   (`educationalprogram:` 16,701 vs `educational-program:` 2,848 — C6
   non-determinism INTRA-run, same build, same session).
5. **Reconcile #3 records ZERO equivalences** while re-landing 13,623 concepts —
   the re-pass merged nothing; the graph ballooned 21.4k → 35.1k instead of
   enriching.
6. Per-window reconcile cost ~tripled as the graph grew (pass-1 ~3-10s/window →
   pass-3 17-25s, first four 47-56s); window 55/68 at 11:15:03.8, deref kill 11:15:05.
7. Never reached: windows 56-68, the terminal relationship commit for pass 2, the
   re-embed, the re-gate. All 38,274 relationships are from pass 1.

Also: a 67.8s silent gap (gate evidence assembly emits nothing to the store); one
0-window no-op focal reconcile; every node execution that completed was :success —
the run was killed from outside, nothing failed loudly.

## 6. WEAKEST-POINTS RANKING (validated failure modes, ranked by blocks-capstone × evidence × upstream-ness)

| # | Weak point | Evidence class | Why it ranks here |
|---|---|---|---|
| **W1** | **Identity-scheme instability across LLM passes** — the same source mints different entity-type counts (5/3/1), different keying (composite vs single, UNITID vs unitid vs institution_id), different observation grains, per run AND per pass within one run | B1 probe ×3 (measured) + B2 intra-run scheme split (measured) + C4/C3 stores | THE upstream cause: every downstream wall (fragmentation, zero-merge re-passes, reconcile ballooning, spine misses) is this striking a different layer. |
| **W2** | **Keying fields are UNENFORCED** — the vocabulary binding gates type NAMES only; a spec whose keying disagrees with its own vocabulary passes silently (`same-keying?` exists but gates nothing) | code-verified (vocabulary_binding.clj:375; zero gate/re-ask sites) + B1 run-1 divergence | The cheapest structural hole in W1: the machinery to compare keying EXISTS and is unused as a gate. Contradicts ADR-0003's gate+re-ask intent at the exact decision locus. |
| **W3** | **The CQ loop amplifies instead of converging** — gate 18/18 `:unknown` → blind route → full re-extract → new scheme → 0 merges → graph ×1.6 → 53% of budget in a doomed reconcile | B2 forensic (measured end-to-end) | The loop designed as the objective function DOUBLED the problem. Three sub-causes: (a) gate returns no signal at all (why are 18/18 unknown with 21k concepts indexed?), (b) route is starved (T2), (c) focal-close re-extraction has no scheme-continuity guarantee (W1) and no cost guard (T4). |
| **W4** | **Orchestration-around-the-tree** — no persistent blackboard; every cross-step fact hand-plumbed; route/model context windows starved (12-type snapshot; CQs never reach the Model) | S3 comparison (3 shipped projects) + code-verified reads | The architectural pattern that produces W3(b) + T3 + the model-never-sees-CQs hole. Shipped ORC projects demonstrate the alternative works. |
| **W5** | **3 of 5 sources have zero current-stack evidence** (crosswalk/wages = Jul-31 stack; onet = none ever) + the accretion has never recorded ONE completed source | MAP-A verdicts C8/C9/C11 | The capstone is being debugged against 40% of its input surface. |
| **W6** | **"Complete" ≠ clean** — pseo's :complete store still carries 282 dual-scheme identities (cipcode ↔ educationalprogramcip); the gate passed anyway | MAP-A C1 adversarial finding | The exit criterion doesn't measure identity health — :fragmented? isn't in the gate. |
| **W7** | Reconcile has no merge path for same-entity-different-label (budget 0 → only exact-norm/JW≥0.95 merge; requires-review accumulates with no escalation) | code-verified (T6) + B2 (0 equivalences on a re-pass that SHOULD have merged ~everything) | By design (prevent-at-source) — but W1 breaks prevent-at-source, leaving NO working identity layer when schemes drift. |
| **W8** | No leaf armor: 0 `:preserve-failures?`, `:retry` only in field_analyzer; hand-rolled fan-out invisible to the tick machinery (map-each bug workaround) | code-verified ✔ (S3) | Robustness debt; not the capstone blocker but every flake costs a full source pass. |
| **W9** | Believed budgets ≠ actual budgets (`:budget` accepted-unused; loop = 3 iterations while runners pass 40) | code-verified (T1) | Operators reason about the wrong knobs; the 39-min deref is a HARNESS bound, not a pipeline decision. |

## 6b. NEW weak points from the datastore comparison (see DATASTORE-COMPARISON.md)

All verified by me at the byte level, not taken from the agent's report.

| # | Weak point | Evidence |
|---|---|---|
| **W10** | **The W4 landing gate is DEAD CODE.** `check-before-mint-probe`'s only non-test references are its own `defn` (reconcile_subbehavior.clj:188), its own throw (:288) and a comment (:590) — every caller is in `/test/`. `:failed-unverified-landing` appears in **two comments only**; nothing produces it. CONTEXT.md still defines "Landing gate" / "Unverified draft" as live concepts. | verified §0.1 of the comparison |
| **W11** | **The declared grain leaves NO record.** `:grain/observation?`/`:grain/fields` are transient routing markers; `create-concept` persists neither. The grain is unrecoverable from the event store — only the URI shape implies it. Undercuts ADR-0003's "first-class declared contract" framing and blocks Q9. | verified: extract stamps 2 refs, commands.clj:323-362 persists 0 |
| **W12** | **W2 restated worse:** `same-keying?` IS called (vocabulary_binding.clj:442,451) — but as a discriminator inside a name-snapping heuristic. ORC has a keying-comparison predicate and uses it to decide **spelling, not identity**; its fallback compares keying ARITY when either side is URI-only. | verified :375-387,:442,:451 |
| **W13** | **No retraction exists anywhere** — no retract command, no tombstone, no concept supersession. Exact-URI collision collapses via `union-drafts-with-existing` with no undo. | verified: `grep retract` yields only blocking-index internals |
| **W14** | **Zero aggregation-safety concept** — no additivity, no frames, no validated units. Orthogonal to all of W1-W9: correct grain + a summed non-additive measure = the exact failure ADR-0003 was written against, with a perfectly correct grain. | verified: `grep -rni additiv` returns only "additive event/field" |

Also established: **two entity-resolution systems coexist in ORC** — the retired
`entity_resolver.clj` (global 0.85 threshold, cross-source-only, but WITH union-find
transitive closure at :295) and the live dedup_cascade + identity_resolution (no
closure). datastore's audit of "ORC's entity resolution" targeted the retired one.

## 7. Evidence gaps (honest)

- E1 the frag-free ipeds proof is log-only (store overwritten by harness design, T5)
- E2/W5 crosswalk, wages, onet: no current-stack evidence
- E3 accretion manifest empty; accretion logs end silently (kill reason unrecorded)
- The 288MB mulog stream remains unmined (B2 store forensic superseded the need)
- B1 probe surveys were shallow (4-8s) vs production — variance magnitudes may differ,
  though direction is unambiguous and intra-run scheme drift (B2) is production evidence

## 8. ZOOM-OUT: the brainstorm agenda (open questions, grill-style)

**Q1 — The identity-stability question (W1/W2, confronts T8).** Component-ADR-0001
deliberately ratified "cross-run structural reproducibility is NOT required; the
semantic CQ-gate is the acceptance." The B1+B2 evidence says scheme instability is
what breaks accretion (across runs AND passes). Do we now ratify the reverse for
IDENTITY-BEARING fields — a source's keying/grain, once landed, is BINDING for every
later pass/run (gate + re-ask on `same-keying?`, spec persistence + reuse per source,
never spec mutation)? Note the machinery exists: `same-keying?`, the vocabulary,
graph-context, ADR-0003's gate+re-ask pattern — none of it is wired as a gate.

**Q2 — ANSWERED (see RESEARCH-CROSSWALK.md §0-§2). The question becomes: ratify
the fix shape.** The forensic found: it was 6 CQs ×3 gate runs (ledger corrected);
**5/6 were genuinely unanswerable BY THAT SOURCE** (goal-anchored CQs derived
against the 5-source goal in a single-source build, never re-checked against what
landed), 1/6 plausibly starved by the 300-line enumeration cap; the judge itself
performed well (parse-failure refuted; pseo contrast passed with grounded
evidence). The loop treats `:unknown` ≡ `:fail` as targetable → each impossible
CQ buys a full futile re-extraction. SEPARATELY, the gate's retrieval is crippled
by construction: ColBERT structurally OFF at gate time, lexical ~0 on sentence
queries → BFS unseeded → embedding-only, retrieved hits stripped of attributes,
descriptions dropped from the projection. Fix shape to ratify (crosswalk F1-F4):
CQ answerability triage + an `:unanswerable-yet` verdict that is NOT targetable;
wire ColBERT + attributes + descriptions into the gate; persist
{:retrieved-count :evidence-chars :enumeration-capped? :verdict-degraded?} on
cq-evaluated events; revive the deterministic layer for structural CQ shapes;
circuit-trip on judge degradation instead of recording a verdict.

**Q3 — Should the pipeline BE a behavior tree? (W4, the S3 lesson).** The concrete
candidate from the comparison: collapse steps 2→6 into one dsl/workflow with one
~15-key richly-described blackboard (the bryc orchestrator shape) so
profile/vocabulary/spec/CQ-history are live for every decision node; widen ROUTE's
reads; give the Model the CQs. This is a re-orchestration (P7), not a rewrite —
the subbehaviors already exist as sheets.

**Q4 — What is the re-pass contract? (W3c/T4).** Focal-close re-extraction currently
has no obligation to land into the existing scheme and no cost guard. Options:
(a) re-pass reuses the LANDED model-spec verbatim (no re-model), (b) re-pass is
delta-scoped to the failing CQ's entities, (c) re-pass is forbidden — route only
between reconcile/axiom/terminate. The B2 evidence says an unconstrained re-pass is
net-negative (0 merges, +63% concepts, 53% of budget).

**Q5 — Sequencing.** Given W5, does ANY further ipeds work make sense before a
cheap crosswalk+wages current-stack re-validation (they're small, they were green on
Jul-31) and one bounded onet isolation run — so fixes are debugged against all 5
shapes instead of 2?

**Q6 — The exit criterion (W6).** Should `:fragmented?` (S-3, all-schemes) join the
gate (pass-rate ≥0.8 AND unknown ≤0.3 AND fragmentation = 0), so "complete" cannot
coexist with a split identity? Plus (crosswalk 5e): adopt the harvest-style
coherence ratio — distinct-schemes-per-source ÷ runs — as a standing
identity-instability metric.

**Q7 — Judge-calibration + circuit-trips (from the research crosswalk).** Adopt
the sessions judge lessons for the CQ judge: distinguish judge-DEGRADED
(starved/parse-fallback → circuit-trip, never a verdict) from epistemic
`:unknown`; repeated-call variance guard; quarantine feedback asserting missing
evidence; a calibration benchmark with starved-context + cross-rubric cases
(the CQ judge as first client). (Crosswalk §5c/5d, F1/F3.)

**Q8 — Standing forensics + intervention events (events, incl. Cameron's newest).**
Promote B2-style budget attribution + the S-3 report into defquerys riding
correlated tracing (root-trace-id/correlation-id); emit a first-class
intervention event per focal-close (route, target CQ, baseline, delta, futility
outcome) so loop iterations are causally measurable. (Crosswalk N4/N5, F3/F6.)

**Q9 — Vocabulary/spec persistence via CARRY-FORWARD (the anti-recency mirror).**
The sessions loop proved compare-after string-gating strangles (145/145) and the
fix is carry-forward ballots. For us: persist the landed spec per source; later
passes/runs receive it in-prompt as keep/update/retire; uncertainty ABSTAINS
(never mints a new type); stable derived ids; two-level identity with the fine
key from the PRODUCED artifact; any semantic reconciliation uses contrastive
ColBERT, not cosine. (Crosswalk §5a/5b/5g, F5/F10.)

**Q10 — Description synthesis for storage & discovery.** Adopt the
principle-entry contract for concept/vocabulary descriptions (trait + guards +
recommendation + confidence + evidence-count); ban status-shaped entries; names
carry domain/intent; index FULL bodies (and stop dropping :description from the
gate projection); describe ≠ promote; build a deliberate SPLIT affordance.
(Crosswalk §5f, F9.)

## 6. Weakest-points ranking — (assembled after 4+5)

## 7. Evidence gaps (already established)

- E1 the clean-ipeds store was overwritten by the harness (T5) — log-only proof
- E2 crosswalk / wages / onet: ZERO current-stack store evidence
- E3 accretion manifest `:completed-sources []` — no source ever completed accretion
- E4 the frag baseline = the same event stream as the incremental store (n=1)
- E8 the eb12 runner + committed capture artifacts predate the Aug fix-waves
