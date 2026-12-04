# ORC Prior Art and Research Lessons

> A consolidated research note on systems related to ORC, the academic literature
> behind its components, and the architectural and experimental lessons that follow —
> now cross-validated against ORC's own empirical evidence base.
>
> Researched: 2026-08-06. Revised: 2026-08-06 (v2 — corrected against the published
> orc-main tip `039a6d0a`, the feature/ontology-architecture dossiers, the
> orc-sessions behavior-emergence audit, and every report under `development/bench/`.
> The original draft cited none of ORC's internal findings; this revision integrates
> them and re-grades every recommendation as **done**, **in flight**, or **missing**.)

## Executive summary

ORC is an event-sourced behavior-tree workflow engine for compound AI systems. It
combines fixed workflow control, LLM and code leaves, typed blackboard contracts,
runtime-generated subtrees, evaluation, prompt evolution, ontology-backed memory,
and hybrid retrieval.

There are systems resembling every major part of ORC, but no system identified in
this review combines all of them around the same architecture. ORC's defensible
distinction is therefore not the invention of its individual mechanisms. It is their
integration around an event-sourced behavior-tree runtime, together with distinct
actuators for runtime structural adaptation, offline prompt optimization, and reuse
of experience.

Two candidate positionings, in tension:

> **Ambitious framing:** ORC is an event-sourced adaptive behavior-tree runtime for
> compound AI systems, combining explicit workflow control with bounded runtime tree
> synthesis and experience-derived pattern reuse.
>
> **Doc-faithful framing:** ORC is an event-sourced behavior-tree **execution engine**
> (a library consumers embed) with an **opt-in, alpha-stage self-improving layer**.

The second framing matches ORC's own published language. Every published
self-description says "engine" or "library," never "runtime"; ORC-PRINCIPLES.md's
thesis is explicitly *structure over model freedom* ("the leverage of ORC is not
'call an LLM' — it is composing the right nodes so your methodology is structural,
guaranteed by the tree"); and adaptivity is a default-off layer
(`get-living-description-enabled?` defaults `false`) requiring the ontology +
colbert + evaluation components. "Adaptive runtime" inverts that emphasis. Use the
ambitious framing only as a deliberate repositioning decision, not as a description.

The teaching materials supply the cleanest one-liners, worth adopting verbatim:

> "LLMs do the knowledge work *at the nodes*; the tree is the deterministic spine
> guaranteeing the steps run and owning the contracts between them."
> — orc-video-notes/01-orc-capabilities.md
>
> "There is no training or fine-tuning dataset anywhere in ORC. No model weights are
> ever updated." — orc-video-notes/05 (a load-bearing correction: viewers and
> readers otherwise infer fine-tuning from "self-improving")

The literature broadly supports ORC's architectural direction. The original draft's
central lesson stands, but needs an amendment:

> Treat ORC as a learnable control system whose policy is the behavior tree, whose
> observations are event streams, whose reward is multidimensional evaluation, and
> whose memory contains provenance-bearing hypotheses rather than accepted truths.
>
> **Amendment:** ORC's problem is not an absence of empiricism — the project runs
> live benchmarks, adversarial audits, ranked weak-point dossiers, and
> prototype-falsified design decisions at a rigor unusual for its size. The problem
> is that this empiricism lives in **dossiers and throwaway harnesses**, not in the
> **event model and runtime**. The recommendations below are therefore mostly about
> systematizing discipline that already exists, not introducing it.

The highest-priority improvements, re-ranked against the actual evidence:

1. Calibrate and benchmark the judges that feed every learning mechanism.
   *(Genuinely missing — and the evidence shows both failure directions: judges
   correctly blocked hollow work, a mismatched rubric blocked legitimate work, and
   an uncalibrated CQ-gate judge amplified a build failure. See §4.)*
2. Fix the measured identity problems before adding new identity axes: the static
   classification signature (orc-sessions P3) and LLM identity-scheme instability
   (ontology W1/W2 — machinery exists, gates nothing). *(Elevated: these are
   measured root causes, not hypothetical risks.)*
3. Repair the learning loop's content channel: anti-recency semantic matching
   (145/145 consolidations rejected by exact-string trait matching), full-body
   indexing, harvest synthesis. *(New — the audit's "smallest fix, largest unlock.")*
4. Record adaptive interventions so improvement can be measured causally.
5. Represent learned claims atomically with supporting and contradicting episodes.
6. Add static validation and effect constraints for generated trees. *(Partially
   done post-incident; the silent-success bug class is the evidence — see §7.)*
7. Exploit the event store for deterministic process and conformance analysis.
8. Benchmark retrieval signals and introduce calibrated abstention. *(Partially
   done — EL-5 separability probe; BM25 baseline and abstention still missing.)*
9. Add a durable topology optimizer alongside GEPA, runtime RLM generation, **and
   the shipped harvest mechanism** (which the original draft missed — see §8).

## What ORC currently is

ORC's repository describes a layered system. Updated to the published origin/main
tip `039a6d0a` (2026-08-05):

| Layer | Capability |
|---|---|
| Core | Behavior-tree DSL and execution, typed blackboard, event-sourced state, workflow versioning |
| Value storage | Canonical execution values externalized through configurable file stores (`file-store` / `file-store-local` / `file-store-s3`, shipped 2026-08-05; Nippy encoding; SHA-256 + byte-length verification on every read; inline event-store mode remains the default) |
| Evaluation | Grounding, reasoning, completeness, instruction-following, and custom judges; unified per-event evaluator runtime with parallel, non-blocking judge execution |
| Observability | Correlated tracing (`:trace-instance-id`, `:root-trace-id`, caller-supplied `:correlation-id` propagated through sync/stream/delegate/RLM), Langfuse forwarding |
| GEPA | Pareto-frontier reflective prompt evolution (1:1 parity with the Python reference implementation; fully shipped, native Clojure) |
| Ontology | General concept graph, embeddings, descriptions, and pattern knowledge; the evolutionary builder is being reworked from first principles on `feature/ontology-architecture` (see §12) |
| ColBERT | Token-level late-interaction retrieval — **pure JVM** (DJL OnnxRuntime + exact MaxSim); the Python bridge was deleted in `132bb493` |
| Self-improving loop | Classification, pattern injection, evidence consolidation, behavior minting, **and harvest** (EL-4, `e922dbe9`: automatic evidence-gated promotion of recurring tree-classes into durable behaviors) |
| MCP sheet builder | Workflow generation from tool schemas |
| RLM | Sandboxed code generation and recursive runtime subtree construction |
| Specs | 10 Allium v3 specifications covering 130 product namespaces (`specs/`); COVERAGE.md's zero-errors claim independently re-verified 2026-08-06 with `allium 3.5.2` — 0 check errors, 0 analyse errors, 0 findings across all 10 (28 warnings, documented as intentional). The vendored elicit/distill/propagate/tend/weed skill loop (`.agents/skills/`, hash-locked) makes spec↔code divergence a first-class maintained artifact |

The published component set is **16 components**: agent-browser, colbert,
evaluation, file-store, file-store-local, file-store-s3, gepa, grain-test-utils,
langfuse, mcp-sheet-builder, ontology, orc-service, and the four predict-rlm-*
tool components.

The authoritative repository descriptions (in `orc-main/docs/` — all referenced
docs exist; two carry known-stale claims):

- README, ARCHITECTURE.md, COMPONENT-MAP.md, ORC-PRINCIPLES.md, RLM-GUIDE.md,
  SELF-IMPROVING-LOOP.md, ONTOLOGY.md, LIVING-DESCRIPTIONS.md,
  JUDGE-ARCHITECTURE.md, GEPA-GUIDE.md, COLBERT-INTEGRATION.md, STREAMING.md,
  VALUE-STORAGE.md (new on origin/main)
- **Stale-doc warnings:** SELF-IMPROVING-LOOP.md (Jun 29) still says harvest is
  "not yet shipped on this branch" — it shipped Jul 1 (`e922dbe9`, verified on
  origin/main). COMPONENT-MAP.md's "Known issues" still lists BFS scoping as
  fixed-only-in-branch and `:tree-class` as "not yet auto-assigned" — EL-1a
  (`363a9fa5`) and cv1 (`e4da872c`) landed both. Any research note leaning on
  these docs inherits the staleness (the original draft of this report did).

---

## ORC's own evidence base

The original draft recommended experiments in the abstract. ORC has already run
many of them. This section is the missing empirical layer: every study, its
question, method, headline numbers, and honest caveats — including the negative
results and methodological failures, which is itself this report's recommended
discipline. Paths are absolute or repo-relative; several sources are **local-only
dossiers never committed** (flagged in Appendix B).

### E1. RLM generalization benchmark (2026-05-19)

`development/bench/RESULTS.md`. 5 task types, goal-only instructions, live,
`google/gemini-3-flash-preview`, N=1 per task. Result: 4 distinct tree patterns
plus one correct "no tree at all" decision (7K-char doc → direct answer);
**zero hallucinations across ~37 spot-checked facts**. Decomposition scaled with
input: 7K → no tree; 105K → pipeline; 280K → chunk-12K + map-each(5). Observability
sampling: 86.4% of risk-analysis tokens went to per-chunk analysis vs 13.6%
synthesis, with a 4.1× per-chunk token spread. Caveats stated in the doc: N=1,
non-deterministic trees between runs, token totals vary ±10–15%.

### E2. R-Inject cost/benefit (2026-06-02)

`development/bench/r_inject_reports/00_index.md`. Pattern-injection (corpus
prepend) on vs the 2026-05-19 baseline, 5 tasks, live, all successful, classifier
matched the correct structural seed at confidence 1.00 on every task.

| Task | Δ tokens | Δ wall clock |
|---|---|---|
| legal-issue-detection (7K) | **+657%** | **+563%** |
| contract-comparison (105K) | +71% | +329% |
| contract-comparison-validated | +54% | +161% |
| risk-analysis (280K) | +43% | +252% |
| document-analysis (280K) | **+20%** | +186% |

Two patterns: relative token overhead scales **down** with document size, while
wall-clock overhead is larger than token overhead on every task (the prepend
changes the *shape* of work, not just prompt length). Hidden cost: classifier
reranker calls add ~15–20K tokens invisible to `:usage` (on a `:node-trace`
confirmation run the true total was ~53K vs the 35K `:usage` showed). What the
cost bought (qualitative): typed `:output-schemas` on every extraction leaf,
adversarial validation as a *structural* node, enum-typed classification, and
iteration-1 reasoning that names corpus seeds explicitly.

**Honest limitations stated in the doc itself:** this is *not* a clean A/B — the
baseline ran two weeks earlier on a different codebase state; quality was
spot-checked, not judge-evaluated. A same-codebase toggled A/B with judge scoring
remains open (and is exactly what §16 recommends). One R-Inject-era run also
returned `:status :success` with two of four declared outputs nil (a `:code`
aggregator shape bug) — "R-Inject can shape what the model designs; it can't catch
every fn-body bug downstream."

### E3. predict-rlm comparison, terminal mode (2026-05-19→21)

`development/bench/predict_rlm_comparison/reports/`. Five benchmarks ported
verbatim from Trampoline-AI's `predict-rlm` (gpt-5.4 main + gpt-5.1-chat sub,
matching its published setup), compared against its committed sample outputs.
Explicitly framed as "same RLM idea, different toolchain — not a competition."

- **document_redaction (the headline):** ORC 92 redactions / 28.9s / 52,120 tokens /
  **84-of-84 strict-PII = 100% recall** vs predict-rlm's published 89 / 87s /
  65,847 tokens / **75-of-84 = 89%**. But the same report's Finding 7 notes that
  against a rough ~95–110-item manual ground truth **both systems sit at 85–90%**
  — the 100%-vs-89% claim is real only relative to the 84-item strict GT (see
  Appendix A).
- **contract_comparison:** ORC 50s / 94,258 tokens vs published ~330s / 173,057;
  both converge on the same headline change (Domestic Content removal); predict-rlm
  covers more sections, ORC surfaced 2 extra findings — "different optimization
  target, not a quality gap."
- **image_analysis:** near-identical letter counts; both undershoot programmatic
  ground truth by ~23% — "that gap is the model's vision limit, not a workflow
  limit" (multi-pass buys nothing past the OCR ceiling).
- **invoice_processing:** 11/12 line items; adversarial verification **missed the
  GlobalTech discount row** — a verification ceiling that later persisted across
  model families.
- Cross-benchmark meta-insight: `:code` synthesis over already-structured data
  succeeded where `:llm` synthesis failed on context pressure.
- Fidelity caveats stated: two benchmarks run text-mode vs predict-rlm's vision
  (because `:field-type :image` doesn't propagate through `:map-each`); the ported
  instructions added an adversarial-completeness clause; N=1 everywhere.

### E4. Recursive-mode failure and repair (negative result, then fixed)

`.../reports/recursive-mode-plan.md` and `.../reports/fable-5-recursive/`.
First recursive attempt degraded **2 of 2** benchmarks tested: A–Z letter counts
all zeros; 0 redactions in 15 minutes at `:status :success` with **zero trees
emitted**. Root causes were framework, not model: `validate-final!` checked key
presence not meaningfulness; the recursive prompt framed `emit-tree!` as optional.

The 2026-06-10 Fable 5 + Haiku 4.5 recursive sweep (post-fix, self-improving loop
OFF by design) scored **3 clean passes, 1 pass-after-retry, 1 silent failure**, and
surfaced the **silent-success bug class**: retry-exhausted nil `:llm` writes
recorded as node `:success` (bypassing `:retry` and `:failed-leaves`); `:nil-writes`
detected but on a pull-only channel while the pushed iteration history was
nil-blind — the model reasoned verbatim "No nil-writes or failures were indicated"
and finalized empty deliverables; `compile-tree-node` ignoring command failures so
vision leaves ran without images; a Fressian schema-var crash producing a 791s
silent hang. All were repaired same-day; the postscript rerun recovered a failed
leaf honestly (leaf `:failure` → tree `:partial` → focused resume tree) and beat
both baselines on date extraction (34 key-dates vs predict-rlm's 12). Cross-model
conclusion: "tree-design quality is not the differentiator between these model
pairs — execution-layer robustness is." Cost is the honest regression: 1.5–7.4×
wall clock vs terminal gpt-5.4 on every benchmark. And the `:code`-synthesis lesson
from the gpt-5.4 run **did not transfer** to Fable with the loop off — cited in the
report itself as the argument for pattern injection.

### E5. OOD stress sweeps (2026-06-09)

`development/bench/ood-stress-results/` + `HANDOFF.md`. 21 deliberately-OOD
instructions, classify-only. Sweep 1: direct-match ≥0.9 fired on **14/21 (66.7%)**
with structurally-plausible-but-semantically-wrong reasoning (haiku-writing →
ResearchThenSynthesize @0.90); fresh-mint fired **1/21 — and that one was a
reranker failure, not a quality judgment**; sanity checks classified at 1.00.
4 of 7 acceptance criteria failed. Sweep 2 (specialized seeds) was a
**methodological null**: seeds were indexed under `:behavioral-subtree` granularity
while the orchestrator queried only the structural axis — the seed UUIDs appeared
in **0 of 21** result files; "the hypothesis was NOT tested by this run." What it
did measure: reranker non-determinism (±0.20 confidence swings; direct-match rate
66.7%/57.1%/61.9% across three sweeps of the same corpus). The corrected two-axis
experiment (`e4_corrected_experiment.clj`) exists; its committed markdown outcome
does not. These numbers ground the "detect-and-defer" redesign (ADRs 0014–0017)
and remain the honest basis for OOD claims.

### E6. Self-improving-loop live verifies (2026-06-02→09)

- **Living-description scenarios A/B/C** (`living_description_demo_*`): the
  consolidator demonstrably enriches bodies from execution evidence (v1→v3,
  evidence counts climbing, new judge-grounded strengths). Scenario B's
  cross-domain mint retrieval worked at confidence 1.00 — but the mint was
  **hand-authored** ("the agent did NOT mint; its reasoning was defensible; we
  hand-minted to demonstrate the retrieval path honestly"), so the agent-mint
  round trip is still unproven. Scenario C: pre-hardening 2/8 iterations hit
  600s timeouts (SCI-incompatible model code); post T2H-BAC hardening 4/4 clean
  at 26–36s, including a diagnose-and-resume recovery instead of a redesign.
- **C-Loop-1 loop closure** (`c_loop_1_live_verify/report_2026-06-02_193925.md`):
  body evolution occurred, but the closure assertions — "prepend contains the
  consolidated summary" — returned **false at all three probe points**. The
  report prints "⚠ Loop closure incomplete." A later demo report claims the
  cycle-3 prepend "differs substantively"; differing is proven, *containing the
  learned summary* is not (Appendix A).
- **Gap-3 judge wiring** (`gap3_loop_live_verify/`): judge signal reaches the
  consolidator — including a cautionary exhibit: two grounding scores of 0.0
  caused by a harness bug (the judge was fed an empty input context) were
  **consolidated into the living description as a real weakness**. Uncalibrated
  judge input became durable "learning." This is the strongest in-house argument
  for P0 below.

### E7. Behavior-emergence arc (orc-sessions, 2026-06→08)

The emit → capture → accrue → harvest loop (ADR 0015) was built and audited
end-to-end (`orc-sessions/doc/behavior-emergence-pipeline-map.md`, a 14-step
evidence-graded map):

- **Convergence** (CV arc): pre-fix, 3 real coding turns produced 3 scattered
  tree-classes (the capture path had never been implemented); post-fix, N=14
  converged to one dominant class at occurrence 11, and the grounded N=6 run
  converged 6/6 with zero bootstrap split.
- **Harvest correctly blocked, twice, by its judge gate** (occ ✓, coherence ✓,
  judge-average 0.548 and 0.589 < 0.8). The second block exposed a **rubric
  mismatch**: 12/12 verified coding turns scored 0.589 composite because the
  *conversational* rubric applied — heuristic-structural scored 0.362 by rewarding
  the data-pipeline tree shape that is precisely the coding anti-pattern → ADR
  0019 coding-outcome judge (with verification-cap-at-3 as a Goodhart defense).
  Nuance recorded in the grill: grounding/reasoning judges were half
  real-defect-signal, half starvation noise — the fix re-homed their virtues on
  effect evidence rather than discarding them.
- **First harvest observed firing** (probe on a copy of the live store): gate,
  parent selection, stable id, CAS fire-once all correct — but what it minted was
  a uuid name plus the raw static signature as summary. **"Fires ≠ compounds."**
- **The measured causal chain:** (1) the classification signature is 100% static
  — node instruction + read/write key *names*; user task text never enters, so
  the observed 155/156 "convergence" measured the constant, not the tasks (P3);
  (2) the provisional summary equals that signature; (3) **anti-recency
  strangulation** — the validator matches protected entries by exact trait
  string, so LLM rephrasings read as "protected entry missing" → **145/145
  consolidations rejected, 0 of 14 tree-class consolidations ever landed** (42
  early node-level descriptions landed pre-protection); the rejected bodies are
  excellent and are preserved in rejection events — an immediate backfill corpus;
  (4) the ColBERT index embeds only `:summary`, starving retrieval; (5) harvest
  transplants the degenerate body. Repair order already planned: semantic
  anti-recency matching ("smallest fix with the largest unlock") → identity
  redesign → full-body indexing → harvest synthesis+naming → describe≠promote.
- **EL-5 retrieval-signal benchmark** (ADR 0016 — a prototype-falsified design
  decision): dense all-MiniLM cosine was **not separable** on the load-bearing
  refactor force-fit case (margin −0.112) while ColBERT MaxSim **was** (+5.459 vs
  −3.290 on the zero-FP guard — an ~8.7-point usable gap). The contrastive domain
  penalty then fixed refactor force-fit 9/10 → 0/10; EL-3's three-state outcome
  killed fallback-mint pollution 8/8 → 0/8. A **standing regression contract**
  now exists: refactor 0/10 · deepening 5/5 · web-search zero-FP · OOD 0/3 ·
  fallback-mint 0/8 · no scatter.
- A score-attribution corruption (bare sheet-id join overwriting; a 26-occurrence
  class showing nil judge-average while its sibling absorbed all scores) was
  found via replay and fixed (SJ-1: join on `(sheet-id, tick-id)`).

### E8. Evolutionary ontology builder forensics (feature/ontology-architecture, 2026-07→08)

The local pipeline-map dossier (`docs/build-timeline/issues/pipeline-map/README.md`
— never staged) contains a claims ledger (C1–C12), two measured probes, and a
ranked weak-point list (W1–W9):

- **B1 modeling-stability probe** (survey→model ×3, identical inputs): entity-type
  counts **5 / 3 / 1** across runs; institution keying `[UNITID]/[UNITID]/[unitid]`
  while the constraining vocabulary said `[institution_id]/[UNITID]/[unitid]`;
  the run-1 spec diverged from its own vocabulary with no retry — code-verified
  root cause: the binding enforces type *names* only; `same-keying?`
  (`vocabulary_binding.clj:375`) **exists but gates nothing** (W1/W2).
- **B2 budget forensic** (39-min ipeds build, fully attributed): the CQ gate
  judged **18/18 CQs `:unknown`** despite 21k concepts embedded and indexed → a
  starved router chose re-extract → the second pass minted a **different URI
  scheme** (`educationalprogram:` 16,701 vs `educational-program:` 2,848 —
  intra-run non-determinism) → reconcile recorded **zero equivalences** while the
  graph ballooned 21.4k → 35.1k → a third reconcile consumed **53% of the entire
  run** before being killed. Every completed node reported `:success` (W3: "the
  loop designed as the objective function doubled the problem").
- **Store-poisoning incident**: the same source landed 3,420 observations on one
  run and 109,965 on another (a 32× grain explosion); the dedup cascade then
  generated ~1.14M mostly-wrong equivalences; poison volume removed: **8,361,888
  events / 13.2 GB**. The correctness fix wave took the pseo build from 249,970
  equivalence-recorded events to **0**, with `:fragmented? false`.
- Adversarial ledger corrections worth internalizing: a storage-fix attribution
  was **refuted** (honest per-event reduction 22.3%, not the 53% headline, which
  conflated a shallower run); a "complete" store still carried 282 dual-scheme
  identities ("complete ≠ unfragmented", W6); `:budget {:max-iterations 40}` is
  accepted **and unused** — the real loop bound is 3 (W9); production reconcile
  runs with `:llm-budget 0`, so same-entity-different-label can never merge (W7).
- The **BRYC comparison** (`docs/build-timeline/live-verify/BRYC-COMPARISON-RUN-DESIGN.md`)
  is a designed controlled experiment of exactly the kind §16 calls for: old
  builder (A1) vs the hand-crafted production graph (A2) vs the new pipeline (B),
  same 5 raw sources, identical explorer on A1/B, tiered bars with
  hand-enrichment-advantaged dimensions explicitly tagged "A2 head-start," HITL
  gates at the diff and judging stages. Status: S1 done (including the code-level
  finding that A1's cross-source resolution is structurally ~0 — four verified
  causes), S2 blocked on the accretion capstone, which has never cleanly completed.

### E9. Event-sourced root-causing in practice

The concurrency watermark-inversion bug (Aug 2026): concurrent runs hung with
missing blackboard keys; a no-LLM repro harness reproduced it 12/20 with 133–216
event-id/commit-order inversion pairs; fix prototyped red→green (20/20 pass) and
landed upstream at the protocol layer (grain `1616daca` assigns monotone ids inside
the store transaction). This is §2's thesis demonstrated: the event store made a
distributed-timing bug *forensically* tractable.
(`/Users/darylroberts/Desktop/Orc-Concurrency-Findings.md`)

---

## Prior-art landscape

### Closest systems

| System | Resemblance to ORC | Important difference |
|---|---|---|
| Dendron | Behavior trees combining LLMs, ordinary code, and classical AI | Closest conceptual ancestor, but not ORC's complete event-sourced, evaluative, adaptive, and ontology-backed stack |
| LangGraph | Stateful graphs, shared schemas, branching, loops, parallel work, persistence, and durable execution | General graph/state-machine semantics rather than reactive behavior-tree semantics; no equivalent integrated experiential ontology |
| GPTSwarm | Recursively composable agent graphs; optimization of node prompts and graph connectivity | Experimental graph optimizer rather than an event-sourced operational BT runtime |
| DSPy and GEPA | Evaluation-driven reflective prompt evolution and Pareto candidate selection | Optimize textual components rather than providing ORC's execution and memory architecture |
| Recursive Language Models | A model writes code in a REPL, decomposes inputs, invokes submodels, and inspects intermediate results | Primarily an inference strategy; ORC embeds it as a bounded node that emits behavior subtrees |
| Trampoline-AI predict-rlm | Python/DSPy RLM implementation (`predict()` + `asyncio.gather()` sub-computations) with published benchmark outputs | The RLM sibling ORC has actually benchmarked against, verbatim tasks (see E3/E4); its sub-computations are async calls, ORC's are emitted behavior trees — "same RLM strategies, expressed in ORC's behavior-tree decomposition space" |
| ACE | Accumulates strategies and failures into evolving playbooks without updating model weights | Context/playbook-centric rather than ontology- and behavior-tree-centric |
| Voyager and ExpeL | Reusable skills and insights learned from experience and retrieved for later work | Research agents in narrower settings, with less emphasis on durable workflow operations |
| AutoGen GraphFlow | Sequential, parallel, conditional, and looping multi-agent workflows | Message/team-oriented rather than typed-blackboard BT execution; no inherent self-improving loop |
| Temporal and Dagster-like engines | Durable workflow operations, retries, observability, and recovery | Do not provide ORC's behavior-tree policy, LLM evaluation, RLM, or experience loop |
| haize labs Verdict | Compositional LLM-judge framework (declarative judge pipelines) | Judge-construction library, not an execution engine; it directly informed ORC's judge redesign (criteria × stance × scale decoupling, discrete bands — ADRs 0010/0011) |
| Grain | ORC's own substrate: "a constrained expression space for building event-sourced systems… enforces a single architectural paradigm and eliminates architectural drift as an error category" | Not prior art so much as the load-bearing foundation; ORC's event-sourcing lessons (§2) are really Grain lessons |

### Dendron: closest conceptual ancestor

Dendron explicitly argues that behavior trees unify language models with classical
AI and traditional programming. That is also ORC's foundational premise. It
demonstrates chat, robotic inspection, and safety-constrained agents.

This means ORC should not claim novelty for using behavior trees to orchestrate LLM
agents. ORC's distinction lies in what it adds: event sourcing, typed blackboard
contracts, workflow versions, recursive generated subtrees, judges, prompt evolution,
and ontology-backed reuse.

Sources:

- [Behavior Trees Enable Structured Programming of Language Model Agents](https://arxiv.org/abs/2404.07439)
- [Dendron repository](https://github.com/RichardKelley/dendron)

### LangGraph: closest general-purpose substitute

LangGraph supplies stateful graph execution, conditional edges, dynamic workers,
parallelism, persistence, streaming, human intervention, and durable checkpoints.
It is likely the closest practical general-purpose alternative to ORC.

The conceptual difference is important:

- A graph engine asks which node should execute next.
- A behavior tree asks which behavior succeeds, fails, remains applicable, or should
  be reconsidered on this tick.

ORC consequently offers a more opinionated hierarchical policy-selection model,
while LangGraph supplies more general state-machine and dataflow semantics.

Sources:

- [LangGraph Graph API](https://langchain-ai.github.io/langgraph/concepts/low_level/)
- [LangGraph persistence](https://langchain-ai.github.io/langgraph/concepts/persistence/)
- [LangGraph workflow patterns](https://langchain-ai.github.io/langgraph/tutorials/workflows/)

*(Citation fix from v1: the three link labels previously pointed at unrelated
how-to pages — state-reducers, time-travel, and agents/tools.)*

### Runtime adaptation: Recursive Language Models

RLM treats long input as an external environment that a model explores
programmatically. The model writes code, selects relevant portions, recursively calls
language models, and inspects results. The original work reports handling inputs up to
two orders of magnitude beyond the base context window.

ORC extends this into a mixed fixed/adaptive architecture:

- RLM is a leaf inside an otherwise explicit workflow.
- It emits a constrained behavior-tree DSL.
- Generated work executes through the same event-producing runtime as handwritten
  workflows.
- Results return to the researcher, which can design a focused follow-up tree.
- Deterministic preprocessing, validation, and packaging can surround the adaptive
  region.

This fixed outer tree with a bounded adaptive inner subtree is one of ORC's strongest
architectural differentiators — and it is now empirically exercised, not just
designed: the generalization suite (E1), the predict-rlm comparison (E3), and the
recursive-mode sweep (E4) all run through this seam. RLM-GUIDE.md's litmus test is
the operational form of the boundary: *"Would two different inputs to this step want
two structurally different sub-trees?"* If not, hardcode the step.

Sources:

- [Recursive Language Models](https://arxiv.org/abs/2512.24601)
- [RLM author explanation and code](https://alexzhang13.github.io/blog/2025/rlm/)

### Prompt and topology optimization

GPTSwarm represents language agents as computational graphs and optimizes both node
prompts and graph connectivity. This makes it the closest prior art to improving both
node behavior and orchestration.

GEPA uses natural-language reflection over trajectories and textual feedback, then
maintains a Pareto frontier of complementary candidates. It reports outperforming GRPO
by 6% on average and up to 20% in the evaluated tasks, with up to 35 times fewer
rollouts, and outperforming MIPROv2 by more than 10% in reported comparisons.
*(Verified against the paper's abstract.)*

Automated Design of Agentic Systems goes further by allowing a meta-agent to invent
complete agent programs and retain an archive of prior discoveries.

**Correction to v1:** the original draft claimed "no ORC subsystem yet
systematically proposes, evaluates, and publishes improved durable behavior-tree
topology." That is wrong as stated. ORC's actuator inventory is:

- GEPA improves static instruction text (offline).
- RLM generates ephemeral runtime topology.
- Living Descriptions influence later runtime designs.
- **Harvest (EL-4, shipped)** automatically promotes recurring + well-scored +
  coherent runtime tree-classes into durable named behaviors (gate: occurrences
  ≥10, judge-average ≥0.8, distinct-shapes ratio ≤0.5; provenance `:harvested`;
  fire-once via CAS). Its design principle — "a behavior is *earned by a tree that
  worked*, not *asserted by a description*"; deliberate human harvest was
  explicitly rejected in the design grill — is promotion-from-evidence.
- What remains genuinely missing is the **mutation-search** style optimizer (§8):
  proposing constrained *edits* to existing published workflows and evaluating
  them on held-out tasks. Harvest promotes whole subtrees that emerged; nothing
  yet perturbs and improves a workflow that already exists. The audit also shows
  harvest currently "fires but doesn't compound" (E7) — the promotion channel
  works; the *content* flowing through it is degenerate until the identity and
  consolidation fixes land.

Sources:

- [Language Agents as Optimizable Graphs](https://arxiv.org/abs/2402.16823)
- [GEPA](https://arxiv.org/abs/2507.19457)
- [Automated Design of Agentic Systems](https://arxiv.org/abs/2408.08435)

### Experiential learning and non-parametric adaptation

Several systems learn without changing model weights:

- Reflexion stores verbal feedback in episodic memory.
- Voyager stores successful executable skills and retrieves them for new tasks.
- ExpeL extracts natural-language insights from successful and failed experiences.
- ACE evolves structured playbooks using generation, reflection, and curation.

ORC's three-layer failure/success/problem ontology and injection of retrieved patterns
into a behavior-tree generator is unusual, but the underlying proposition — retaining
reusable experience without fine-tuning — is established. ORC's position in this
family should be stated the way its own teaching materials do: **no training or
fine-tuning dataset exists anywhere in ORC; no model weights are ever updated**;
judge feedback feeds two independent, non-communicating consumers of the same
`:judge/score-emitted` stream (GEPA and the living-description loop).

Sources:

- [Reflexion](https://arxiv.org/abs/2303.11366)
- [Voyager](https://openreview.net/pdf?id=P8E4Br72j3)
- [ExpeL](https://arxiv.org/abs/2308.10144)
- [Agentic Context Engineering](https://arxiv.org/abs/2510.04618)

## Lessons by ORC subsystem

Grading key used below: ✅ **done/demonstrated** (with evidence), 🔶 **partial or
in flight** (built somewhere, not systematized or not merged), ⬜ **missing**
(recommendation stands).

## 1. Core behavior-tree engine

The behavior-tree literature supports ORC's choice. Research repeatedly finds that
BTs improve modularity, reactivity, reuse, and maintainability as control complexity
grows. The benefit is architectural: an equivalent FSM can implement the same policy,
but is often harder to modify and analyze.

Sources:

- [A Survey of Behavior Trees in Robotics and AI](https://arxiv.org/abs/2005.05842)
- [Comparison between Behavior Trees and Finite State Machines](https://arxiv.org/abs/2405.16137)
- [Programming effort for BTs and FSMs](https://arxiv.org/abs/2209.07392)

### Recommended additions

- ⬜ Explicit running, interruption, cancellation, and preemption semantics.
  (Cancellation exists but is best-effort — in-flight LLM HTTP calls run to
  completion, so a cancelled tick can still burn tokens.)
- ⬜ Preconditions, postconditions, invariants, and declared effects.
- 🔶 Static validation of reads, writes, and schema compatibility. (Emit-time
  schema validation with Phase-1 feedback was added after the invoice run-1
  cascade, E4; a general static pass is missing.)
- ⬜ Per-node estimated success probability, latency, token use, and monetary cost.
- ⬜ Checks for unreachable children, impossible fallback paths, recursive
  nontermination, and unsafe parallel writes. (One concrete known hazard is
  documented as Principle 14: wrapping a parallel `map-each` leaf silently
  switches to a racy composite-read path that bleeds stale keys across
  iterations.)
- 🔶 A distinction between failure and current inapplicability.

Probabilistic LLM work warrants richer outcomes than only success and failure:

```clojure
:success
:failure
:partial
:inapplicable
:retryable
:timeout
:budget-exhausted
:cancelled
```

🔶 Parts of this vocabulary already exist and earned their keep empirically:
`:blocked` typed propagation (engine, `996c225c`), tree-level `:partial` with
`:failed-leaves` (the E4 postscript recovery ran through exactly this), and the
classifier's three-state `:outcome {:matched :novel :uncertain}` (EL-3, which
killed the fallback-mint pollution 8/8 → 0/8). The lesson from the silent-success
bug class (E4) is the sharpest motivation: **every place a nil or an exhausted
retry maps to `:success` is a place the learning system trains on garbage.**

### Planning above behavior trees

Robotics research combines high-level Hierarchical Task Network planning with low-level
BT execution: the planner chooses a decomposition while the BT provides reactive
execution and recovery.

Source:

- [Hybrid HTN and Behavior Tree planning](https://ojs.aaai.org/index.php/AIIDE/article/view/13044)

This suggests the following ORC division of responsibility:

- Fixed BT: known operational policy.
- RLM: local adaptive planner for an unknown-shaped step.
- Harvest: promotion of emerged, evidence-backed subtrees into durable behaviors.
- Topology optimizer: offline proposal of durable workflow *edits* (missing).
- BT runtime: validated execution, interruption, and recovery.

RLM should not become the only planning mechanism — and ORC's own principles
already say so ("the heaviest node in the palette — reserve it"; forcing it is the
named "over-powered-node smell"). The ontology rework learned this the hard way:
the 2026-06-16 PRD's "prompt-bloat treadmill" diagnosis found that one open-ended
RLM loop driven by ~400 lines of accreted guidance still kept dropping steps —
"more prose does not structurally guarantee a step happens" — which is why the
builder became a composed tree of eight durable subbehaviors with exactly one
`:repl-researcher` in it.

## 2. Event sourcing and Grain

Event sourcing is one of ORC's most underexploited advantages. Process-mining research
uses event logs to discover actual process variants, compare observed and intended
behavior, identify deviations, measure process fitness, and locate bottlenecks.

Sources:

- [Conformance Checking Techniques of Process Mining: A Survey](https://journals.sagepub.com/doi/10.3233/APC210213)
- [Multi-perspective conformance checking of uncertain traces (SMT-based)](https://www.sciencedirect.com/science/article/pii/S0952197623010795)

### Add deterministic process analysis

Alongside Living Description reflection, ORC should:

1. Reconstruct each tick as a complete execution trajectory.
2. Compare the trace with the declared tree.
3. Detect skipped, repeated, unexpected, and reordered actions.
4. Discover frequent execution variants by workflow and task class.
5. Calculate:

   - path frequency;
   - fallback activation rate;
   - retry effectiveness;
   - partial-result survival;
   - latency and cost by path;
   - success probability conditional on node outcomes;
   - conformance fitness;
   - structural precision.

This supplies objective features to the learning system rather than asking an LLM to
infer everything from raw traces.

🔶 **Status:** the *practice* exists as hand-built forensics, and it works: the B2
budget forensic attributed 100% of a 39-minute build phase-by-phase from the store;
the watermark-inversion bug (E9) was root-caused entirely from event-id/commit-order
evidence; the poisoning incident's mechanics were reconstructed from 8.36M events.
Correlated tracing (`:trace-instance-id` / `:root-trace-id` / `:correlation-id`,
shipped `35dfbf56`) now gives these queries a spine. What is missing is the
*standing machinery* — these were one-off dossier efforts, not `defquery`s any
consumer can run.

### Record causal interventions

Execution correlations do not prove that a pattern, prompt mutation, or generated tree
caused an improvement. Every adaptive intervention should record:

```clojure
{:intervention/type :pattern-injection
 :candidate-id ...
 :baseline-policy-id ...
 :selection-propensity ...
 :task-class ...
 :model ...
 :judge-version ...
 :retriever-version ...
 :tree-definition-hash ...
 :prompt-content-hash ...}
```

This enables randomized holdouts, matched comparisons, canaries, and eventually
off-policy evaluation.

⬜ **Status:** still the right recommendation, and the R-Inject suite is the
motivating exhibit — its own index report concedes the baseline ran on a
different codebase two weeks earlier, so the +20%…+657% cost numbers are solid but
the *quality attribution* is not. A first-class intervention event would have made
that a real A/B for free.

## 3. Blackboard and contracts

ORC's typed blackboard and declared reads/writes are stronger than ordinary shared
agent state. They should evolve toward an effect and provenance system.

Add:

- required versus optional reads;
- immutable versus mutable keys;
- single-writer or explicit merge-policy constraints;
- preconditions and postconditions;
- sensitivity and provenance labels;
- runtime validation of outputs against postconditions;
- static detection of parallel write conflicts;
- lineage from derived values to source values, prompts, tools, and model calls.

Before executing an RLM-generated tree, ORC should prove that:

- every read has a possible producer;
- all outputs conform to the parent contract;
- no forbidden effect is present;
- recursion and fan-out stay within budget;
- parallel branches have valid merge semantics.

Research on neuro-symbolic BT verification demonstrates that formal verification can
coexist with learned or opaque leaves. ORC need not verify the LLM internally; it can
verify the envelope around it.

🔶 **Status:** post-merge, the tick blackboard holds metadata only, with values
resolved through the value log (and now optionally external file stores with
SHA-256 verification) — the lineage substrate is materializing. The E4 cascade
(nodes silently built with no reads/writes; vision leaves running without their
images) is the concrete cost of the missing "every read has a possible producer"
check. The shipped-project comparison in the ontology dossier (§3b) is also
instructive: bryc-workshop, yellow_ventures and obney-ops-workshop all converge on
one tree / one tick / one persistent *described* blackboard with `:reads`/`:writes`
as the only seam — the pattern the blackboard-description discipline ("describe
fields once, on the blackboard; node instructions only say what to do") exists to
serve.

Source:

- [Neuro-Symbolic Behavior Trees and Their Verification](https://proceedings.mlr.press/v288/serbinowska25a.html)

## 4. Evaluation and LLM judges

ORC's explicit criteria, discrete bands, reason-before-score ordering, structured form
filling, and independent dimensions are consistent with G-Eval. G-Eval found improved
human alignment from chain-of-thought and form filling, while still reporting only
moderate correlation and identifying bias toward LLM-generated text.

Source:

- [G-Eval](https://arxiv.org/abs/2303.16634)

The broader literature identifies position bias, verbosity bias, self-preference,
correlated generator/judge errors, and prompt-specific calibration problems.

Sources:

- [Judging LLM-as-a-Judge with MT-Bench and Chatbot Arena](https://openreview.net/pdf?id=uccHPGDlao)
- [Mitigating the Bias of Large Language Model Evaluation](https://arxiv.org/abs/2409.16788)

**Credit where due (v1 understated this):** ORC's judge layer is not naïve. The
redesign (ADRs 0010/0011, informed by haize labs' Verdict) deliberately decoupled
criteria × stance × scale after identifying that bundling them in one prompt with a
soft 0.0–1.0 anchor "is the documented source of judge mode-collapse and
miscalibration"; scores are discrete 1–5 bands mapped via `level->unit-score`,
never a self-reported float; reason-before-score is enforced by field order; the
runtime is non-blocking (a design that replaced one causing a verified poller
stall) and judges provably never gate the tick. The coding-judge arc (ADR 0019)
added outcome-level judging grounded on *effect evidence* (real diffs, command
exit codes) with a verification-cap-at-3 Goodhart defense.

**And the in-house evidence cuts both ways — three exhibits (E6/E7):**

1. Judges correctly gated hollow work: a recursive implement turn that made zero
   tool calls yet returned `:success` scored grounding 0.08 — "the judges were
   correct; the work was hollow."
2. A mismatched rubric blocked legitimate work: 12/12 verified coding turns were
   held under the harvest gate at 0.589 because the *conversational* rubric
   applied (heuristic-structural 0.362 rewards the coding anti-pattern).
3. An uncalibrated judge polluted memory: two grounding 0.0 scores caused by an
   empty input context were consolidated into a living description as a real
   weakness. Separately, the ontology CQ-gate judge returned 18/18 `:unknown` on a
   fully-indexed 21k-concept graph and thereby *drove* the most expensive failure
   in the B2 forensic.

These are precisely the failure modes a judge benchmark exists to catch — which is
why the benchmark below stays P0.

### Build a judge benchmark

⬜ Every judge version should be evaluated against a human-labeled set containing:

- obvious positives and negatives;
- adjacent-band examples;
- concise and verbose equivalents;
- reordered responses;
- hedged hallucinations;
- fluent but invalid reasoning;
- adversarial distractors;
- outputs from the same and different model families;
- **starved-context cases** (input context empty or truncated — exhibit 3 above
  shows ORC judges currently conflate "no evidence provided" with "ungrounded");
- **cross-rubric cases** (work that is excellent under the right rubric and poor
  under the default one — exhibit 2).

Track:

- exact and adjacent-band agreement;
- weighted Cohen's kappa;
- false-accept and false-reject rates;
- repeated-evaluation stability;
- calibration by task class;
- bias sensitivity.

PaperBench provides a useful precedent: it built a separate benchmark for its LLM judge
rather than assuming the judge was trustworthy.

Source:

- [PaperBench](https://openai.com/index/paperbench/)

### Store uncertainty

⬜ A 1–5 band hides judge uncertainty. Important decisions should permit repeated
samples and store a distribution:

```clojure
{:mean 0.71
 :variance 0.036
 :samples 3
 :agreement 0.67
 :calibration-version "..."}
```

GEPA and Living Descriptions should weight evidence by judge reliability and
uncertainty. The gap3 exhibit shows why: a judge blend of [1.0 0.0 0.0] with the
zeros caused by harness starvation currently reads identically to a genuine 0.33.

### Pairwise evaluation is not automatically superior

ORC's decision to defer pairwise judging is defensible. Recent evidence reports that
pairwise judgments can be more vulnerable to distractor features than absolute
scoring — approximately 35% preference reversal when distractor features were
embedded, versus 9% for absolute scores.

Source:

- [Pairwise or Pointwise?](https://arxiv.org/abs/2504.14716)

Pairwise evaluation should be adopted only where ORC-specific calibration shows that it
improves reliability.

### Evidence hierarchy

Evaluation should prefer:

1. Deterministic verifier.
2. Environment outcome.
3. Constraint or schema check.
4. Reference-based metric.
5. Calibrated LLM judge.
6. Uncalibrated LLM reflection.

LLM judges should handle genuinely semantic dimensions, not properties ORC can
compute. 🔶 The coding-judge grill reached exactly this conclusion independently:
its rubric grounds correctness on deterministic effect evidence (file diffs,
verify-command exit codes) and reserves LLM judgment for change-correctness and
honesty — while the evidence-correction in that grill (grounding/reasoning judges
were half real signal, half starvation noise) is a caution against discarding
semantic judges wholesale.

## 5. Composite scoring

A weighted mean can conceal catastrophic failure: high fluency must not compensate for
fabrication or unsafe behavior.

Support:

- weighted mean;
- weighted geometric mean;
- minimum dimension;
- veto thresholds;
- lexicographic objectives;
- Pareto dominance;
- task-specific utility.

Example:

```clojure
{:hard-gates {:grounding 0.75
              :safety 1.0}
 :optimize   [:completeness :reasoning]
 :tie-break  [:cost :latency]}
```

This better matches GEPA's Pareto framing than immediately collapsing all dimensions
into one scalar.

🔶 **Status:** the harvest gate is currently the highest-stakes composite consumer,
and it is a **dimension-agnostic mean** of `(vals judge-avgs)` — flagged at EL-4
inspect time with exactly this concern ("a class weak on one dimension but strong
elsewhere could still pass — consider min-across-judges later"). The
verification-cap-at-3 in the coding judge is the first shipped hard-gate-shaped
mechanism (an unverified turn caps at 0.5 and self-excludes from harvest).

## 6. GEPA

GEPA's main lesson is that rich trajectory feedback can be substantially more useful
than sparse scalar reward.

ORC should supply GEPA with:

- exact failing leaves;
- deterministic verifier output;
- retrieved evidence;
- tool errors;
- budget consumption;
- judge reasoning and uncertainty;
- contrasts with successful runs in the same task class;
- process-conformance deviations.

### Guard against overfitting

Use separate datasets for:

- reflection and training;
- candidate selection;
- final untouched testing.

Also require:

- repeated stochastic trials per candidate;
- confidence intervals;
- baseline re-evaluation;
- cross-model transfer tests;
- cost and latency objectives;
- production canaries and rollback.

The judge, retrieval corpus, and task set should be frozen during an optimization
experiment. Otherwise the objective moves while it is being optimized.

🔶 **Status notes:** GEPA winner persistence is event-sourced and human-gated (ADR
0012, `:instruction-override`); an `apply-overrides-to-context` path is implemented
and proven but had zero production callers at the HP-11 sweep — the actuator exists
end-to-end, adoption hasn't happened. GEPA and the self-improving loop are
deliberately **separate actuators on separate node types** (GEPA tunes static
`:llm` instruction text; injection/classification touches only `:repl-researcher`
nodes — living descriptions are *not* auto-injected into plain `:llm` nodes), a
distinction worth preserving in any experimental design so the two aren't
confounded. The known sheet-name **content-hash-thrash** failure mode (rebuilding a
same-named sheet with different defs wipes judge attachments) is a practical trap
for any GEPA experiment harness.

## 7. RLM and `repl-researcher`

RLM is valuable for genuinely unknown-shaped work, but should be gated more strictly.

### Add an adaptive router

⬜ Predict whether a fixed strategy is sufficient using:

- input length;
- task class;
- historical fixed-tree performance;
- retrieval confidence;
- expected decomposition gain;
- cost and deadline;
- uncertainty after a cheap first pass.

Recommended escalation:

```text
fixed leaf
   -> low confidence or oversized input
fixed map/reduce template
   -> unresolved or structurally novel
RLM
   -> repeated failure
human review or durable topology search
```

The E1 benchmark shows the model itself sometimes performs this routing (the 7K
task got "no tree at all"), and the E2 cost table quantifies what mis-routing
costs: on a 7K document the injection machinery is +657% tokens for work a single
call handles. The RLM-GUIDE litmus test is the router's design seed.

### Validate generated trees

Require:

- structural schema checks;
- dataflow validation;
- budget analysis;
- tool allowlists;
- fan-out limits;
- termination constraints;
- side-effect checks;
- checks against known unsafe patterns.

🔶 **Status:** several of these were driven in by measured failures rather than
foresight, which is the strongest kind of validation of the recommendation:
emit-time schema validation with feedback to Phase 1 (after predicate-var schemas
cascaded into image-less vision calls and a Fressian crash, E4); the all-empty
`final!` guard (after the 15-minute zero-redaction "success"); `:failed-leaves`
surfacing and the surviving-vars merge; command-result checking in tree compile.
Budget analysis remains partial — and the ontology dossier's W9 ("believed budgets
≠ actual budgets": a `:budget {:max-iterations 40}` accepted and silently unused
while the real bound was 3) shows budget *plumbing* needs verification, not just
budget *limits*.

### Preserve alternatives

⬜ Retain competing decompositions, rejected hypotheses, and failed subtrees rather
than only the selected final design. This creates the raw material for a future
durable tree candidate archive. (The recursive iteration history already carries
much of this in-session; nothing durable retains it. Note `:preserve-failures?` —
used pervasively in shipped consumer projects, zero occurrences in the ontology
component — as a related in-tree affordance that exists and is under-adopted.)

## 8. Durable topology optimization

**Corrected framing:** ORC has one shipped structural-improvement path — harvest
(promotion-from-evidence of whole emerged subtrees, see the prior-art section) —
and lacks the complementary one: an optimizer that *edits existing published
workflows*. The recommendation below stands for that second path.

ORC should add an offline topology optimizer that:

1. Selects a published workflow and task distribution.
2. Proposes constrained mutations, such as:

   - adding or removing a validator;
   - introducing bounded parallelism;
   - adding recovery or fallback;
   - replacing a leaf with a delegate;
   - inserting retrieval;
   - changing map/reduce decomposition;
   - promoting a recurring RLM subtree.

3. Rejects invalid candidates statically.
4. Evaluates candidates on held-out tasks.
5. Maintains a Pareto frontier for quality, cost, latency, and reliability.
6. Publishes only after canary validation.
7. Preserves the prior sheet version for immediate rollback.

ORC's event sourcing and versioning make it particularly well suited to implementing
this safely. Two cautions from the in-house evidence: (a) the harvest audit shows a
promotion channel is only as good as the identity and content feeding it — build
the mutation optimizer *after* the identity fixes, or it will optimize against the
same degenerate signal; (b) the BRYC comparison design (E8) is the template for how
to evaluate candidates honestly — tiered bars, advantage-tagging, HITL gates.

## 9. Ontology and Living Descriptions

ORC's structured, incremental descriptions align well with ACE, especially because ACE
identifies two failure modes of repeated rewriting:

- brevity bias, which removes useful detail;
- context collapse, in which iterative rewriting erodes prior knowledge.

**ORC's own audit found the mirror-image failure mode, which ACE does not
anticipate:** an anti-collapse safeguard so strict it strangles learning. The
anti-recency validator protects prior entries by **exact trait string**, so an LLM
rephrasing of the *same insight* reads as "protected entry missing" and the whole
consolidation is rejected — 145/145 rejections on the live store, 0 of 14
tree-class consolidations ever landed, while the rejected bodies were judged
excellent on inspection ("the LLM synthesis works; the valve kills it"). The
design space is therefore two-sided: protect against collapse *and* against
protection-induced starvation. The planned fix (semantic rather than string
matching of protected entries) is the audit's "smallest fix with the largest
unlock," and the 145 preserved rejection events are an immediate backfill corpus.

### Separate memory types

Make these first-class:

- Episodic memory: the exact execution, context, output, failure, and evidence.
- Semantic memory: generalized claims such as "bounded concurrency reduces rate-limit
  failure."
- Procedural memory: executable or generatable behavior patterns.

Every semantic or procedural claim should link to supporting and contradicting episodes.

🔶 The occurrence-pair joins (HP-2: `[source-sheet-id source-tick-id]`) and bookend
fields are the episodic substrate materializing; before that fix, every tree-class
shared one misattributed judge blend — a concrete demonstration that episode
linkage is load-bearing, not bookkeeping.

### Store hypotheses, not facts

A Living Description entry should resemble:

```clojure
{:claim ...
 :scope ...
 :supporting-episode-ids [...]
 :contradicting-episode-ids [...]
 :effective-sample-size 27
 :task-distribution ...
 :judge-reliability ...
 :confidence-interval ...
 :status :candidate | :validated | :deprecated}
```

An LLM-authored confidence number must not be treated as statistical confidence.
(Current bodies carry LLM-authored `:confidence` and incrementing evidence-counts —
useful, but the gap3 exhibit shows a harness artifact can enter as high-confidence
"evidence." The retrieval-facing discipline already learned elsewhere applies here
too: descriptions must be self-contained — no file paths, no internal slice names,
no SHAs — because the consuming model cannot dereference them.)

### Prevent context collapse

Instead of regenerating a complete description on every consolidation:

- extract atomic proposed changes;
- merge them deterministically;
- retain old claims and provenance;
- resolve contradictions explicitly — **by semantic match, not string match**;
- summarize only for retrieval and presentation;
- keep the canonical store lossless — **and index the full body, not only the
  summary** (the audit found ColBERT indexing `:summary` only, which starves
  retrieval of everything consolidation learns).

### Measure memory benefit

⬜ Randomly withhold pattern injection on a portion of executions and compare:

- success and quality;
- token and monetary cost;
- latency;
- structural complexity;
- error categories.

Also compare correct retrieval, random retrieval, and no retrieval. This distinguishes
the value of the retrieved pattern from the generic effect of adding more context.

🔶 The cost half of this table already exists (E2); the quality half does not — the
R-Inject suite's own conclusion ("a judge-based evaluation is the natural next
step") is this recommendation stated from inside.

## 10. Workflow fingerprinting

The current structural fingerprint erases instruction and function contents. This is
useful for topology grouping, but insufficient as the sole workflow identity.

Use multiple identities:

- `structure-hash`: normalized topology;
- `semantic-hash`: normalized instructions, schemas, tools, and effects;
- `definition-hash`: exact complete definition;
- `runtime-policy-id`: definition plus model, tool, and retriever configuration;
- `task-class`;
- `behavioral-embedding`.

🔶 **Status correction to v1:** the `:tree-class` semantic axis exists and is
auto-retrieved at classify time (EL-1a), with classify-time signature capture
(cv1) and worked-DSL enrichment (cv2). The structural-collapse limitation is
real and documented. But the *measured* identity failures are more specific than
"add more hashes":

1. The classification **signature is static** — built from node instruction and
   read/write key *names*; the user's task text never enters. The audit's P3
   finding: one class absorbed ≥16 semantically distinct tasks with a
   byte-identical signature every time; observed convergence "measures the
   CONSTANT, not the tasks." Any semantic-hash proposal must fix *what goes into
   the signature* before adding hash axes.
2. On the ontology side, identity instability is generative, not just
   representational: the same source minted 5/3/1 entity types and three keying
   schemes across identical runs (W1), with the enforcement machinery
   (`same-keying?`) present and unwired (W2).

This section is high priority because current aggregation can attribute a successful
semantic variant to unrelated workflows sharing the same structure — and because
the emergence loop's compounding depends on identity being semantic (the
harvester-realignment grill, prepared and not yet run, has this as its first
question).

## 11. Ontology retrieval, embeddings, ColBERT, and RRF

ORC's hybrid retrieval architecture is plausible:

- ColBERT preserves token-level interactions while permitting document-side
  precomputation.
- Reciprocal Rank Fusion is a simple, historically robust fusion method.
- Hybrid graph/vector retrieval has outperformed either alone in some domain studies.

Sources:

- [ColBERT](https://people.eecs.berkeley.edu/~matei/papers/2020/sigir_colbert.pdf)
- [Reciprocal Rank Fusion](https://cormack.uwaterloo.ca/cormacksigir09-rrf.pdf)
- [HybridRAG](https://arxiv.org/abs/2408.04948)

None of these results proves that fixed `k=60`, current weights, or even all three
signals are optimal for ORC's small specialized corpus.

✅/🔶 **ORC has already run a per-signal benchmark on its own corpus, and it changed
a shipped decision** (v1 missed this): the EL-5 separability probe (ADR 0016)
measured both scoring backends on the load-bearing discrimination cases and
**refuted dense single-vector cosine** (refactor force-fit margin −0.112 —
pooling blurred "extract a helper" into "identity rename") while ColBERT MaxSim
separated cleanly (+5.459, with the zero-FP guard at −3.290 — an ~8.7-point
usable margin window). The resulting contrastive domain penalty took refactor
force-fit from 9/10 to 0/10 without breaking the zero-FP case. There is also a
standing retrieval regression contract (E7). What remains missing from the
recommendation below: a graded relevance-judgment set, a BM25/lexical baseline,
fusion-weight evaluation, and abstention.

### Build retrieval evaluation

Create reviewed queries with:

- relevant patterns;
- explicitly harmful patterns;
- partial matches;
- out-of-distribution inputs;
- lexical matches with the wrong behavior;
- structural matches from the wrong domain.

Measure each signal and their fusion using:

- Recall@k;
- precision@k;
- MRR;
- nDCG;
- harmful-retrieval rate;
- abstention accuracy;
- downstream execution gain;
- latency and cost.

Include sparse lexical retrieval such as BM25 as a baseline. Exact domain terminology
may outperform semantic retrieval for some queries. (A lexical inverted index is on
the ontology rework's deferred list — the intent exists.)

### Make fusion conditional

Different queries favor different signals:

- exact node or tool names: lexical;
- semantic task similarity: dense or ColBERT;
- related failure mechanisms: graph expansion;
- known workflow family: structural matching.

Tune fusion by task class or choose weights through held-out evaluation. The retriever
must also be able to abstain: an irrelevant injected pattern can be worse than none.
The OOD evidence (E5) makes the abstention case concrete: 14/21 deliberately-OOD
tasks received a confident (≥0.9) wrong-domain injection, and reranker
non-determinism (±0.20 swings, rerank-fallback landing on a different task per
sweep) means any fusion tuning must be evaluated over repeated runs, not single
sweeps. Reranker resilience work (ADR 0020) has already hardened the *mechanics*
(off-thread, sized timeouts, `:timeout-fallback`, structural candidate-richness
cap — chosen after naive top-K truncation was prototype-falsified by ranking the
known-wrong answer #1); abstention on *semantic* grounds is the open half.

## 12. Evolutionary ontology builder

LLM-discovered concepts and relationships create a feedback-loop risk: generated
knowledge enters retrieval, retrieval affects executions, and those executions can then
reinforce the generated knowledge.

**This section is where v1 was furthest behind the actual work.** The builder is
being reworked from first principles on `feature/ontology-architecture` (three
PRDs, five ADRs, ~20 slices, and a measured forensics dossier — E8). The rework's
own diagnosis of the *old* builder is more specific than the generic risk list:
cross-source resolution was structurally ~0 (four code-verified causes, including
semantic resolution running before embeddings existed); a monolithic recursive-RLM
discovery loop hit the "prompt-bloat treadmill"; and three prior builders
independently converged on the same flat skeleton ("we keep re-discovering the old
shape").

The current architecture already implements several of v1's recommendations:

- ✅ deterministic duplicate candidates before LLM reconciliation (the dedup
  cascade + check-before-mint; the "deterministic skeleton" owns contracts while
  LLMs do discovery — with the principle-6 caveat that this is *not* LLM-free);
- ✅ schema and domain/range-adjacent constraints via **declared observation grain**
  (ADR-0003: the model declares `{entity-type, grain-tuple}`; the deterministic
  layer validates landed cardinality and re-asks — never mutates the spec);
- ✅ resolve-identity-then-commit landing in bounded windows (ADR-0005), with
  crash-consistency and chunk-invariance as named provable invariants;
- ✅ contradiction-avoiding merging demonstrated by outcome: the correctness wave
  took a poisoned build from 249,970 equivalence events (1.14M at the incident
  peak, mostly wrong) to 0, with fragmentation eliminated;
- 🔶 extraction benchmarks exist (the G2 gate: 3/3 fixtures pass) but their
  expected graphs are auto-derived and 0/3 HITL-reviewed — the gate's own doc says
  its ground truth is currently "shaped by what the prior bench produced, not by
  intended semantics";
- ⬜ source spans/IDs on every triple, extraction-vs-empirical confidence
  separation, quarantine + evidence thresholds for auto-created concepts, and
  ontology version pinning per execution remain correct open recommendations.

And the branch's measured failures sharpen the risk list beyond what the
literature offers (all E8): identity-scheme instability across LLM passes is the
root cause (W1) with its enforcement machinery unwired (W2); a CQ-satisfaction
loop *amplified* a failure instead of converging (W3) because the gate returned
zero signal and the re-pass had no scheme-continuity contract; and "complete"
statuses concealed fragmentation (W6). Add to the recommendation list:

- gate identity-bearing fields (keying, URI scheme) as hard constraints, not
  conventions — the machinery exists;
- define what an all-unknown quality gate should do (halting, not routing);
- give any re-extraction pass a scheme-continuity and cost contract;
- put `:fragmented?` (identity health) into every completion gate.

Automatically created knowledge should become eligible for injection only after
crossing an evidence threshold — a principle the behavioral side already ratified
("detect-and-defer": the runtime detects novelty and defers durable creation to
the evidence-grounded emergence loop).

## 13. MCP Sheet Builder and tool use

Tool-learning research divides the task into planning, tool selection, tool calling, and
response generation. StableToolBench exists because unavailable and changing APIs make
tool evaluation unstable.

Sources:

- [Tool Learning with Large Language Models: A Survey](https://arxiv.org/abs/2405.17935)
- [StableToolBench](https://arxiv.org/abs/2403.07714)

Implications for ORC:

- Retrieve a small tool candidate set instead of exposing every schema.
- Contrast similar tools explicitly.
- Validate generated arguments before invocation.
- Model authentication, mutability, idempotency, cost, and risk.
- Generate compensation behavior for mutating operations.
- Pin tool and schema versions to generated sheets.
- Test generated workflows in simulated or read-only environments first.
- Treat tool descriptions and results as untrusted, injection-capable inputs.
- Separate semantic appropriateness from authorization.

The builder should produce both a workflow and a capability/threat manifest.

🔶 The ontology rework's format-aware source tools are a working small-scale
instance of the read-only-first discipline: the RLM explores real CSV/SQL/Excel
sources through bounded tools (`SQLITE_OPEN_READONLY`, hard 100-row caps, CREATE
rejected — all live-verified in V04), and the V06 ingestion verify proved a model
can build a fully-connected sub-graph (every edge endpoint resolving) from a
6,098-row file while reading fewer than 200 lines. The coding-effector arc (ADR
0018) threads `:tool-context` through the engine so recursive RLM leaves reach
mutate tools deliberately rather than ambiently.

## 14. Observability and provenance

Agent-observability literature emphasizes complete structured trajectories for
security, accountability, monitoring, and trust.

Sources:

- [AgentTrace](https://arxiv.org/abs/2602.10133)
- [From Agent Traces to Trust](https://arxiv.org/abs/2606.04990)

ORC's canonical lineage should connect:

```text
task
-> sheet version
-> node execution
-> input value versions
-> prompt and model configuration
-> tool calls
-> retrieved patterns and evidence
-> emitted values
-> judge decisions
-> consolidation updates
-> future interventions
```

Langfuse should be a projection of canonical event history rather than a competing
source of truth.

Add queries such as:

- Why was this branch selected?
- Which value made this condition true?
- Which pattern was injected?
- Which episodes support that pattern?
- Which judge caused this description update?
- Which prompt or tree version introduced the regression?

🔶 Correlated tracing (shipped `35dfbf56`) supplies the join keys
(`:trace-instance-id`, `:parent-trace-instance-id`, `:root-trace-id`,
caller-supplied `:correlation-id` through sync/stream/delegate/RLM). The E2
hidden-classifier-tokens finding is a small live example of why "the trace, not
the summary field, is the ground truth" — `:usage` under-reported by ~18K tokens
until `:node-trace` summation existed. The house discipline is already stated in a
saved lesson: instrumentation must record deciding tier + evidence *on events* so
forensics read rather than replay.

## 15. File and value storage

Every canonical external value reference should bind:

- cryptographic content hash;
- media type and schema version;
- producer node execution;
- source value lineage;
- storage backend;
- access classification;
- retention policy;
- encryption and key version;
- canonical versus preview representation.

Judges and replay must consume canonical values rather than truncated event previews.
Replay should fail clearly when an artifact is missing or changed.

🔶 **Status (v1 predated the ship by hours):** externalized value storage landed
on origin/main 2026-08-05 (`1233dd3d`) — configurable `file-store` /
`file-store-local` / `file-store-s3` components, Nippy encoding, and **SHA-256 +
byte-length verification on every read** (the fail-clearly-on-changed-artifact
recommendation, implemented). Inline event-store mode remains the default;
externalization is opt-in with, per the commit, "no size threshold, type
inspection, or fallback policy" yet. Access classification, retention, encryption
metadata, and canonical-vs-preview labeling remain open. Related shipped
discipline: the metadata-only blackboard (values resolved via the value log), and
the storage-amplification work whose honest measured effect was a 22.3% per-event
reduction (not the 53% headline — Appendix A pattern: verify attribution).

## 16. Evaluation strategy for ORC itself

AgentBoard argues that final success rate hides meaningful intermediate progress and
introduces a stepwise progress-rate metric. Agent-evaluation surveys likewise emphasize
behavior, reliability, safety, long-horizon interaction, and deployment realism.

Sources:

- [AgentBoard](https://arxiv.org/abs/2401.13178)
- [Evaluation and Benchmarking of LLM Agents: A Survey](https://arxiv.org/abs/2507.21504)

**Correction to v1: much of this table has been run at least once.** Status per
comparison:

| Comparison | Status | Where |
|---|---|---|
| fixed workflow versus RLM | 🔶 indirect | E1 (model chose no-tree/tree per task); no controlled same-task pair |
| RLM with and without retrieval | 🔶 cost half done | E2 (not same-codebase A/B; no judge scoring) |
| two-signal versus three-signal retrieval | 🔶 backend-level done | EL-5 probe (dense vs ColBERT); fusion weights unevaluated |
| no memory versus injected memory | 🔶 | same as E2 |
| baseline versus GEPA prompt | ⬜ | GEPA machinery shipped; no published ORC-task result |
| handwritten versus generated tree | 🔶 | predict-rlm comparison approximates it cross-framework (E3) |
| static versus optimized topology | ⬜ | blocked on §8 |
| same-model versus cross-model judge | ⬜ | — |
| familiar versus out-of-distribution task | ✅ | E5 (three sweeps, honest nulls included) |
| clean versus malicious tool output | ⬜ | — |
| cross-model tree design | ✅ | E4 (gpt-5.4 vs Fable 5: same architectures, different execution robustness) |

What the existing studies systematically lack — and where the recommendation
stands undiminished:

- **N>1 replication** (nearly every study is N=1 per condition; the OOD sweeps'
  ±0.20 reranker swings show why this matters);
- **controlled same-codebase A/Bs** (the R-Inject baseline drift);
- **LLM-judge or human scoring of output quality** (all quality claims rest on
  manual spot-checks of 8–37 facts);
- **distributions and confidence intervals** rather than isolated runs.

Measure:

- final success;
- partial progress;
- deterministic correctness;
- per-dimension quality;
- repeated-run reliability;
- cost and latency;
- LLM call count;
- recovery success;
- fallback frequency;
- harmful side effects;
- calibration error;
- memory benefit and harm;
- performance under model substitution.

Report distributions and confidence intervals, not isolated runs.

## Prioritized roadmap

Re-prioritized against the evidence. The original P0 stands; two empirically-forced
tiers are promoted.

### P0: Protect the learning signal

1. Create an ORC judge-calibration benchmark (including starved-context and
   cross-rubric cases — the two failure modes already observed live).
2. Attach uncertainty and judge-version metadata to scores.
3. Prefer deterministic verifiers over LLM judges (the coding judge's
   effect-grounding is the shipped template).
4. Add hard gates to composite scoring (the harvest gate's dimension-agnostic mean
   is the first consumer to fix).
5. Separate structure, semantic, exact-definition, and runtime-policy identities —
   **starting with the two measured defects: put task semantics into the
   classification signature, and wire the existing keying/scheme gates in the
   ontology builder.**

Until this is done, downstream learners can amplify measurement noise — this is no
longer hypothetical: a harness artifact has already been consolidated into a
living description, and an all-unknown CQ gate has already driven a build to burn
53% of its budget.

### P1: Make the learning loop's content flow (new tier — from the emergence audit)

6. Anti-recency semantic matching (145/145 rejections; "smallest fix, largest
   unlock"), then backfill from the preserved rejection events.
7. Index full description bodies, not summaries only.
8. Harvest synthesis + naming at mint time (close the "fires ≠ compounds" gap).
9. Decouple describe from promote; add the retrospective pass.

### P2: Make learning experimentally defensible

10. Add pattern-injection holdouts and randomized canaries.
11. Record interventions and selection propensities.
12. Represent Living Description claims atomically with episode provenance.
13. Retain contradicting evidence and effective sample size.
14. Pin ontology, retriever, judge, model, and workflow versions per run.
15. Re-run the R-Inject suite as a true same-codebase A/B with judge scoring, N>1.

### P3: Exploit event sourcing

16. Promote the hand-built forensics (B2-style budget attribution, trace
    reconstruction, conformance checks) into standing read models and queries.
17. Calculate path-, node-, and intervention-level statistics.
18. Add output-to-source and learned-pattern provenance queries (the correlated
    tracing keys now exist).
19. Detect execution variants and recurring recovery subtrees automatically.

### P4: Make adaptive execution safer

20. Add a fixed-tree/RLM router.
21. Extend static validation of generated trees (schema validation shipped;
    dataflow/effect/budget checks open); audit every nil→`:success` mapping.
22. Add formal cancellation, retry, timeout, and budget semantics — and verify
    budget *plumbing* end-to-end (W9).
23. Shadow-test novel mutating workflows before execution.

### P5: Close the structural-improvement loop

24. Build the durable topology (mutation) optimizer — after P0/P1, so it
    optimizes real signal.
25. Maintain a candidate-tree archive and Pareto frontier.
26. Canary, version, and automatically roll back published adaptations (harvest's
    provisional + decay design is the precedent).

### P6: Validate retrieval and memory

27. Build relevance judgments for the pattern corpus.
28. Benchmark graph, dense, ColBERT, lexical (BM25), and fused retrieval
    independently — extending the EL-5 probe from 2 backends to the full matrix,
    over repeated runs.
29. Introduce calibrated retrieval abstention.
30. Measure end-to-end benefit against no retrieval and random retrieval.

## Claims ORC can and cannot make

### Defensible claims (now with evidence attached)

- ORC applies behavior-tree control to compound AI workflows.
- It integrates handwritten and runtime-generated behavior trees through one
  runtime, and this seam is exercised by live benchmarks (E1, E3, E4).
- It provides an event-sourced basis for workflow versioning, replay, audit, and
  learning evidence — demonstrated by real forensics (B2 budget attribution, the
  watermark root-cause, the poisoning reconstruction).
- It separates static prompt optimization, runtime tree generation, experiential
  pattern retrieval, and evidence-gated behavior promotion (harvest) as distinct
  actuators.
- It attempts a closed loop from execution through evaluation and memory into
  future tree design — with every edge of that loop individually live-proven, and
  the loop's *content* channel honestly documented as the current gap.
- Its RLM adapts tree design to task type (4 patterns + 1 no-tree, zero
  hallucinations across ~37 spot-checks, N=1 each) and matched or beat a published
  Python RLM implementation on 3 of 5 ported benchmarks (with modality caveats).
- No model weights are trained or fine-tuned anywhere in the system.
- Tree-design quality transferred across model families (gpt-5.4 → Fable 5)
  essentially unchanged; execution-layer robustness, not design, differentiated.

### Claims to avoid without further evidence

- That ORC invented behavior-tree orchestration for LLM agents (Dendron precedes
  it on the core premise).
- That the current self-improving loop reliably improves out-of-distribution
  tasks — the measured OOD behavior is 14/21 confident force-fits and a 1/21 mint
  that was a reranker failure; the emergence loop is the designed answer, and its
  content channel is still being repaired.
- That harvest currently compounds capability (it fires correctly; what it mints
  is degenerate until the identity/consolidation fixes land).
- That Living Description confidence is statistically calibrated.
- That three-signal retrieval is better than simpler retrieval on ORC's corpus
  (per-backend evidence exists for ColBERT vs dense on specific cases; fusion and
  lexical baselines are unmeasured).
- That judge composites constitute ground-truth quality.
- That structural fingerprints identify semantically equivalent workflows — or
  that the classification signature currently reflects task semantics at all.
- That observed performance improvements were caused by injected patterns (the
  R-Inject baseline drift makes causal attribution impossible today).
- That runtime-generated topology is superior to fixed templates without
  controlled comparison.
- That pattern-injection is cheap on small tasks (+657% tokens on a 7K document
  is the measured floor case).
- Any headline number listed in Appendix A, until its contradiction is resolved.

## Final assessment

The literature does not suggest replacing ORC's architecture. It suggests tightening
and validating it — and ORC's own evidence base, which the first draft of this
report overlooked, largely agrees with the literature while being more specific
about where the bodies are buried.

ORC's strongest foundations are:

- behavior trees for modular and reactive control;
- typed blackboard dataflow;
- event-sourced execution evidence — already proven as a forensic instrument;
- bounded adaptive RLM nodes inside explicit workflows, live-benchmarked against
  an external RLM implementation;
- GEPA for textual optimization;
- evolving non-parametric memory with an evidence-gated promotion path;
- hybrid semantic and relational retrieval, with its first backend decision made
  by measurement rather than fashion;
- an unusually honest verification culture (negative results published, nulls
  labeled as nulls, attribution claims refuted in-house).

Its weakest scientific assumptions, ranked by measured impact:

- identity that does not track semantics — the static classification signature and
  the un-gated identity schemes are the single largest measured cause of failed
  compounding on both loops;
- treating judge scores as reliable without a judge benchmark (with three live
  exhibits of the cost);
- a learning-content channel whose safety valve rejects 100% of what the
  synthesizer produces;
- grouping semantically different workflows under one structural fingerprint;
- using fixed retrieval fusion without corpus-specific evaluation;
- inferring improvement from observational traces (no intervention records, no
  same-codebase A/Bs, N=1 nearly everywhere);
- lacking a durable topology *edit* optimizer (promotion exists; mutation search
  does not);
- silent-success mappings wherever nil meets `:success`.

Addressing these gaps would make ORC more than another orchestration framework. It
could become a reproducible platform for adaptive compound-AI control in which every
change to prompts, topology, retrieval, and memory is attributable, measurable,
versioned, and reversible — a platform whose distinguishing habit, on the evidence
of its own dossiers, it has already begun to practice: verify adversarially, and
publish the negative results.

---

## Appendix A — Evidence-hygiene issues (contradictions to resolve)

Cross-report numeric contradictions found during this revision. None are fatal;
all should be resolved (or explicitly annotated) before any number is quoted
externally.

1. **document_analysis gpt-5.4 baseline appears two ways.** RESULTS.md and
   `predict_rlm_comparison/reports/04` say 212,066 tokens / 126.3s with a 4-stage
   tree; `recursive-mode-plan.md` and the fable-5 reports cite "614K tokens /
   3.7min / 19 dates + 13 entities" for the same baseline, and `00_index`
   describes an 8-node tree whose final synthesis failed. Report 04 cites the
   gemini-era task file and EDN and matches the gemini generalization run
   byte-for-byte — it appears two different runs (one likely gemini, one gpt-5.4)
   are filed under one benchmark name. The README also points benchmark 04 at a
   third EDN.
2. **image_analysis denominators.** "22 of 24 letters match" (four documents) vs a
   table listing 23 letters vs the fable report restating the same run as "21/23."
3. **document_redaction recall ceiling.** The 100% (84/84) vs 89% (75/84) headline
   uses the 84-item strict GT; the same report's Finding 7 places both systems at
   85–90% against a ~95–110-item manual GT. Both statements can be true; quoting
   the first without the second is misleading. (predict-rlm's own README and
   committed sample also disagree with each other; the report picks the committed
   sample and says so.)
4. **risk-analysis token totals.** 170,336 (RESULTS.md headline) vs 162,614 (the
   observability breakdown, which samples a different EDN).
5. **Loop-closure claims.** The living-description combined demo says "the cycle-3
   prepend differs substantively from the cycle-1 prepend"; the C-Loop-1 verify
   reports the prepend-contains-consolidated-summary assertions **false at all
   three probe points** ("⚠ Loop closure incomplete"). Differing is proven;
   containing the learned content is not.
6. **Storage-amplification attribution** (resolved in-house, kept as a pattern
   reminder): the 53% store-shrink headline conflated a genuine 22.3% per-event
   reduction with a 39.7% smaller event count from a shallower run.
7. **OOD acceptance criteria vs narrative.** HANDOFF.md's forward-looking text and
   the sweep-1 FINDINGS agree, but sweep 3 (173213) has no FINDINGS file, and the
   corrected two-axis experiment (`e4_corrected_experiment.clj`) has no committed
   markdown outcome — the OOD story currently ends on an unrecorded result.
8. **Stale published docs** (three, all verified): SELF-IMPROVING-LOOP.md "harvest
   not yet shipped" (shipped `e922dbe9`); COMPONENT-MAP.md "BFS scoping fixed only
   in feature branch" and "`:tree-class` not yet auto-assigned" (EL-1a/cv1
   landed). orc-sessions' flywheel-status.md, orc.CONTEXT.md, and
   generalist-alignment.md carry the same stale harvest claim.

## Appendix B — Internal evidence sources

Committed / published:

- `orc-main` @ origin/main `039a6d0a` — 16 components; `docs/` (all referenced
  docs + VALUE-STORAGE.md); `specs/`; `docs/adr/0002` (the only ADR published on
  main — published docs citing ADRs 0011–0018 reference documents that live only
  in working trees).
- `development/bench/` (orc repo): `RESULTS.md` + `tasks/` (E1);
  `r_inject_reports/00–05` (E2); `predict_rlm_comparison/reports/` incl.
  `recursive-mode-plan.md` and `fable-5-recursive/` (E3/E4);
  `ood-stress-results/` + `HANDOFF.md` (E5); `living_description_demo_*`,
  `c_loop_1_live_verify/`, `gap3_loop_live_verify/` (E6); `extraction/` (G2 gate);
  `v04_sql_source_tools_live_verify.md`, `v06_rlm_ingestion_live_verify.md`.

Working-tree / local-only (⚠ never committed — cite by content, and preserve):

- `orc/docs/build-timeline/issues/pipeline-map/README.md` — the 16-step pipeline
  map, claims ledger C1–C12, B1/B2 probe results, W1–W9 ranking, open agenda
  Q1–Q6. **Local-only.**
- `orc/docs/build-timeline/issues/scale-regroup/` — poisoning incident mechanics
  and the buggy-vs-fixed evidence tables.
- `orc/docs/build-timeline/live-verify/BRYC-COMPARISON-RUN-DESIGN.md` — the
  A1/A2/B controlled-comparison design.
- `orc/docs/build-timeline/prd/` + `grill-sessions/` + `docs/adr/0003–0005` — the
  ontology rework decision record.
- `orc-sessions/doc/behavior-emergence-pipeline-map.md` — the 14-step
  evidence-graded emergence-loop audit (anti-recency strangulation, harvest
  fires≠compounds, P1–P3 probes). **Untracked.**
- `orc-sessions/doc/adr/0007–0020` + `doc/build-timeline/grill-sessions/`
  (path-b Q1–Q7 = the harvest design) + issues/handoffs for the
  EL/CV/CE/WS/CJ/RR/SJ arcs.
- `orc-el4-harvest/components/ontology/.../harvest.clj` — the shipped gate
  (`{:min-occurrences 10 :min-judge-average 0.8 :max-shapes-ratio 0.5}`).
- `/Users/darylroberts/Desktop/Orc-Concurrency-Findings.md` — the watermark
  inversion findings (fix upstream: grain `1616daca`).

Teaching materials (context and positioning, partially stale by design):

- `orc-video-notes/00–05` + `animations/src/*.tsx` headers (compiled 2026-07-30;
  everything after 2026-08-02 — value storage, correlated tracing — is absent).
- `orc-template/` (frozen 2026-06-04; its pinned upstream snapshot is a useful
  historical record of *superseded* claims — Python ColBERT bridge, three-layer
  ontology framing — and should not be quoted as current).
