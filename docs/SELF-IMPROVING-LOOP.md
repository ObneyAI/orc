# Self-Improving Workflows in ORC

> **For developers who already have a behavior tree** — ideally one with a
> `:repl-researcher` node — and want it to get better the more it runs,
> without writing any learning code yourself.

> **⚠ Alpha — read this before adopting in production.**
> The self-improving loop ships as alpha-stage capability. It works
> well for in-distribution workflows that align with the shipped seed
> corpus, and it's worth using today for those. For out-of-distribution
> work the runtime now **detects** novelty and **defers** durable
> creation to the evidence-grounded emergence loop, rather than minting a
> task class on the spot — see
> [How novelty is handled](#2-how-novelty-is-handled--detect-and-defer--the-emergence-loop)
> and [Honest status today](#honest-status-today--solid-vs-rough)
> in this doc.

---

## Start here: the same tree, now learning

<p align="center"><img src="media/ld-compose.gif" alt="A catering brief, the descriptions retrieved for it, and the tree the model composes from them" width="760"></p>
<p align="center"><sub>Execution evidence → descriptions → retrieval → a newly composed tree for a task nobody had built for. <i>Real run; alpha. See the <a href="LIVING-DESCRIPTIONS.md#watch-it-work-two-trees-nobody-had-built-before">worked examples</a>.</i></sub></p>

You already have a behavior tree. Maybe it reviews contracts, triages
tickets, or extracts structured data. Right now it runs the same way
every single time — the model sees the same instruction, designs (or
follows) the same shape, and yesterday's thousand executions taught it
nothing.

**The self-improving loop changes that: turn on two flags, and the tree
learns from every execution — picking proven patterns when it designs
sub-trees, recording what worked, and getting better at recurring tasks
without you writing any learning code.**

Here's the journey this guide walks you through, starting from the tree
you already have:

1. **[The smallest opt-in](#the-smallest-opt-in)** — two flags on a
   `:repl-researcher` node you already have.
2. **[What fires when you flip them](#what-each-flag-does--and-the-exact-opt-in-boundary)** —
   the exact opt-in boundary, so there are no surprises.
3. **[Honest alpha-state framing](#honest-status-today--solid-vs-rough)** —
   what's solid, what's rough, kept near the top on purpose.
4. **[How it composes](#how-it-composes-delegated-child-sheets-join-the-loop)** —
   a delegated child sheet that uses `:repl-researcher` joins the loop too.
5. **[How it relates to GEPA](#two-orthogonal-improvement-actuators)** —
   a different actuator aimed at a different part of your tree.
6. **[Operations and debugging](#operations-and-debugging)** — how to
   watch, verify, and troubleshoot the loop in a running system.

The mechanism is event-sourced and runs in the background. You flip the
flags; you read the outputs. The rest of this section explains what those
outputs are.

---

## What ORC's self-improving loop gives you

When you build a behavior-tree workflow in ORC, you can opt into a loop
that:

1. **Picks proven patterns automatically.** When a task arrives, ORC
   classifies it against a corpus of known patterns and prepends the
   best-fitting examples to the model's prompt — including the actual
   tree-DSL snippets that have worked, not just summaries.

2. **Improves those patterns from real execution.** After tasks run,
   the system reads the execution events, extracts what worked and what
   didn't, and updates the pattern descriptions with new strengths,
   weaknesses, and recommended-patterns. The next task that hits the
   same pattern sees a richer prompt with the new content.

3. **Detects genuinely-new work and lets the corpus grow from evidence.**
   When no existing pattern fits, the runtime classifies the task as
   *novel* (or *uncertain*) and DEFERS — it does not fabricate a durable
   behavior on the spot. The tree the model actually emits becomes a
   retrievable, domain-aware candidate that accrues judge evidence on a
   stable identity; recurring, well-scored candidates are the raw material
   for promotion into named behaviors. See
   [How novelty is handled](#2-how-novelty-is-handled--detect-and-defer--the-emergence-loop).

4. **Recovers from mid-tree failures gracefully.** When a leaf in an
   emitted tree throws, the model sees the specific failure detail and
   typically emits a focused single-node tree to extract surviving data
   — rather than rebuilding the whole tree from scratch.

You get all four by setting a couple of flags on your workflow. The
loop runs in the background; you read the outputs.

---

## Two orthogonal improvement actuators

ORC has **two** independent ways to make a workflow better over time.
They aim at different parts of your tree, use different mechanisms, and
neither requires the other:

| | **`:auto-classify?`** (this guide) | **GEPA** ([GEPA-GUIDE.md](GEPA-GUIDE.md)) |
|---|---|---|
| **What it tunes** | The *tree the model designs* at runtime | The *instruction string* inside a node |
| **Where it applies** | `:repl-researcher` nodes (RLM tree design) | Static `orc/llm` nodes with a fixed shape |
| **Mechanism** | Prepends matched corpus patterns before the researcher designs a tree; the corpus body evolves from observed runs | Pareto selection + reflective mutation over a held-out trainset, offline |
| **When it improves** | Continuously, from production traffic | In a dedicated optimization run you trigger |

If your workflow is an RLM researcher that designs its own structure,
`:auto-classify?` is your actuator — and the rest of this guide is for
you. If your workflow is a fixed pipeline of `:llm` nodes whose *prompts*
you want tightened, reach for GEPA instead. Many real workflows use both:
GEPA-tuned `:llm` leaves inside a tree that an `:auto-classify?` researcher
designed. They plug into separate parts of the system and compose cleanly.

---

## The smallest opt-in

Add `:auto-classify? true` and `:recursive? true` to your repl-researcher
node:

```clojure
(require '[ai.obney.orc.orc-service.interface :as orc])

(def my-workflow
  (orc/workflow "compliance-review"
    (orc/blackboard
      {:document [:string {:description "The contract or policy to review"}]
       :findings [:vector {:description "Issues with severity + citation"}
                  [:map [:severity :keyword]
                        [:citation :string]]]
       :recommendations [:string {:description "Actionable next steps"}]})
    (orc/repl-researcher "researcher"
      :model "google/gemini-3-flash-preview"
      :instruction "Review the provided document and produce structured findings."
      :reads [:document]
      :writes [:findings :recommendations]
      :rlm {:auto-classify? true
            :recursive? true})))

(let [sheet-id (orc/build-workflow! ctx my-workflow)]
  (orc/execute ctx sheet-id {:document "..."}))
```

That's it. The node already existed in your tree; you added a four-key
`:rlm` map. Everything below happens because of those two keys.

---

## What each flag does — and the exact opt-in boundary

- **`:auto-classify? true`** — before the model starts designing, ORC
  classifies your task against the seed corpus and prepends the top-fitting
  pattern's full body (capabilities + worked-example DSL snippets +
  observed strengths and weaknesses) to the model's instruction.

- **`:recursive? true`** — the model can iterate: design a tree, run it,
  inspect the results via drill-down primitives, refine, and call
  `(final! ...)` when ready. If a leaf in its emitted tree fails, the
  model can emit a smaller tree to recover rather than abandoning the
  partial progress.

**The exact opt-in boundary — what fires the moment you flip the flags,
and what does *not*:**

- `:auto-classify? true` on a `:repl-researcher` is what turns on the
  **read side** of the loop: classification (`classify-task` +
  `classify-behaviors`), the LLM reranker, and the corpus prepend before
  Phase 1. Without it, the researcher runs exactly as before — no
  classification, no prepend.
- `:recursive? true` is what turns on **iteration and mid-tree
  failure recovery** (Phase 1 ↔ Phase 2 looping). Without it the
  researcher emits one tree and returns the Phase-2 result directly.
- The **write side** is gated *separately* by the tenant's learning
  setting: the learning-judges switch of the evaluation component
  (`get-learning-judges-enabled?`, set with the
  `:evaluation/set-learning-judges-enabled` command; default `false`). It
  decides whether the five default learning judges run for `:repl-researcher`
  nodes, and whether anything counts toward a description. While it is off
  nothing counts, a threshold request already queued ends in a `:learning-off`
  skip, and an on-demand request is still honoured. Reading
  (`:auto-classify?`) and writing (Living Descriptions) are independent: you
  can prepend from the corpus without evolving it, or evolve it without a
  researcher reading from it. The full loop needs both turned on.
- What counts, while the setting is on: a `:repl-researcher`'s completions
  count toward its node type, its node in its workflow, the tree it emitted
  and its task family. Any other node counts only through its **learning
  judges**: each scored result that carries feedback counts toward that node
  in its workflow, so a node without such judges never consolidates (a
  monitoring-only judge, or a result without feedback, never counts). Each
  counted event is recorded as a
  `:living-description/relevant-learning-event-recorded` event, so the count
  of any target is auditable from the store. Work done for an assessment or an
  optimization, every child run of it, and a consolidation's own reflection
  never count.
- A workflow can also have a **tree summary**: the Living Description of the
  whole workflow, rolled up from its node summaries rather than from raw data.
  It exists only while **tree tracking** is switched on for the workflow
  (`:living-description/set-tree-tracking`, per workflow and per tenant,
  default off; read with `get-tree-tracking?`) and the learning setting is on;
  judging some nodes of a workflow without tracking gives those nodes
  summaries and nothing more. Each change of one of the workflow's node
  summaries counts toward the tree summary
  (`(get-description ctx :workflow sheet-id)`; its consolidation threshold
  defaults to one), never each run. Its reflection reads the node summaries, a
  line of facts for every node of every run in the window (judged or not), a
  few chosen complete runs with every node's recorded inputs and outputs, and
  the feedback of a judge attached to the root. A run's score is the root
  judge's when there is one, else the mean of its learning judges' scores. A
  delegated workflow that is itself tracked contributes its tree summary
  instead of its runs; an untracked one has its nodes in the parent's runs. An
  on-demand request for a workflow consolidates it whatever the setting,
  tracking or judges, from the facts and chosen runs alone when no node
  summary exists yet.
- A reflection's prompt is bounded by the evidence token budget. When the run
  facts and the chosen complete runs together exceed it, the facts take at
  most the **evidence fact share** of what the budget leaves after the fixed
  instructions and summaries (half unless the tenant sets another share from 0
  to 1) and the chosen runs are guaranteed the rest; space either side leaves
  unused goes to the other. A chosen run the model call cannot represent is
  left out whole and recorded, and no recorded value is ever cut short.
- Structural classification (`classify-task`) is **detect-and-defer**:
  it never creates a durable behavior at runtime. A *novel* task accrues
  evidence on a tree-class identity (or bundles onto a near one); an
  *uncertain* task (reranker fallback) is skipped entirely — no class is
  assigned (see
  [How novelty is handled](#2-how-novelty-is-handled--detect-and-defer--the-emergence-loop)).
  The behavioral `mint-behavior!` primitive remains **model-initiated**,
  not flag-initiated — enabling the flags makes it *possible*, and the
  references the prepend surfaces *inform* (not gate) when the model uses
  it. References inform new and adjacent behaviors regardless of whether a
  match cleared threshold.
- For a checkpointed campaign, classification runs **once per campaign**,
  not once per quantum: it happens before the first iteration, and a
  resumed quantum reuses the carried classification rather than
  re-deriving it, so one campaign contributes exactly one occurrence to
  every counter that reads it.

---

## How it composes: delegated child sheets join the loop

The loop is not limited to a top-level researcher. Because
`:auto-classify?` fires per `:repl-researcher` node — wherever that node
lives — a workflow that **delegates** to a child sheet containing a
`:repl-researcher` gets the same behavior inside the child.

`orc/delegate` runs another sheet with an isolated blackboard, mapping a
slice of the parent's keys in and the child's outputs back out:

```clojure
(require '[ai.obney.orc.orc-service.interface :as orc])

;; A reusable child sheet: a self-improving researcher for one sub-task.
(def risk-subworkflow
  (orc/workflow "risk-assessment"
    (orc/blackboard
      {:clause     [:string {:description "A single contract clause"}]
       :risk-notes [:vector {:description "Risks with severity + rationale"}
                    [:map [:severity :keyword]
                          [:rationale :string]]]})
    (orc/repl-researcher "risk-researcher"
      :model "google/gemini-3-flash-preview"
      :instruction "Assess the legal risk of the provided clause."
      :reads [:clause]
      :writes [:risk-notes]
      :rlm {:auto-classify? true     ; ← the child researcher joins the loop
            :recursive? true})))

(def parent-workflow
  (orc/workflow "contract-review"
    (orc/blackboard
      {:clause     [:string]
       :risk-notes [:vector [:map [:severity :keyword]
                                   [:rationale :string]]]
       :summary    [:string]})
    (orc/sequence "review"
      ;; The delegate node runs risk-subworkflow as a sub-behavior.
      (orc/delegate "assess-risk"
        :target-sheet-id risk-sheet-id   ; built from risk-subworkflow
        :reads  [:clause]
        :writes [:risk-notes]
        :inherit-ontology? true)         ; default; shares corpus context downward
      (orc/llm "write-summary"
        :reads [:risk-notes]
        :writes [:summary]))))
```

When the parent hits the `assess-risk` delegate node, the child sheet
executes; its `risk-researcher` node fires its own classification +
corpus prepend exactly as a top-level researcher would, and its
execution events feed the same Living Description loop. The result:

- **Sub-behaviors improve independently.** A delegated researcher
  classifies to whatever pattern fits *its* sub-task — which may differ
  from the parent's — and evolves that pattern from its own traffic.
- **Reuse multiplies the learning.** If three different parent workflows
  all delegate to the same `risk-assessment` child sheet, every run from
  all three feeds the same pattern body. The child gets better faster
  than any single caller would drive it.
- **`:inherit-ontology? true`** (the `delegate` default) shares the
  parent's corpus context with the child so classification is consistent
  across the boundary.

So "turn on two flags" scales from a single node to a tree of delegated
sub-behaviors: put the flags on whichever `:repl-researcher` nodes you
want to learn, at whatever depth they live. For the composition mechanics
of `:repl-researcher` as a node inside a larger tree, see
[`RLM-GUIDE.md`](RLM-GUIDE.md).

---

## Honest status today — solid vs rough

The self-improving loop is **alpha-stage**. The components that compose
the loop work as documented. The earlier OOD symptom had two parts. The
"mint fires on 1 of 21 deliberately-OOD tasks" reluctance was addressed
by the emergence loop's detect-and-defer outcome (ADRs 0014, 0015, 0016):
an off-domain task is no longer force-minted into a fabricated behavior.
The second part — a shape-broad corpus absorbing domain-diverse tasks as
confident structural matches — was NOT closed by that loop: a later
classify-only sweep over the same 21 tasks still matched 20 of them at
fitness 0.85–1.00, and the judge-grounded domain guard could not fire
because the seed guards are written in terms of tree shape, not domain.
The runtime now handles that part at classification time: the reranker
gives a discrete domain-coverage verdict beside fitness, and a partial or
uncovered leaf match mints a domain child of the matched shape (stable
identity from parent plus label; siblings for new labels; landing for
known ones) that accrues its own evidence under the parent's shape. The
framing below is what's solid vs. rough on the current loop.

| **Solid** (use without hesitation) | **Rough** (know before you commit) |
|---|---|
| In-distribution classification — tasks resembling shipped seed patterns (legal-issue-detection, contract-comparison, risk-analysis, chunked-extraction) match at confidence 1.00; prepend carries the full worked-example DSL | Hierarchical seed gaps — the abstract behavioral seeds describe shape; domain-specialized children accrue from evidence rather than shipping pre-authored |
| Recursive RLM with drill-down — `(tree-detail)`, `(tree-failures)`, `(node-output node-id)` all work; model recovers mid-tree failures via focused single-node resume trees without rebuilding the whole pipeline | Harvest (durable promotion) is live — a class's recurrence is counted at verdict, never at intent, and coherence over winning shapes is measured and reported per verdict occurrence; a calibrated blocking threshold on that measure remains a later, data-driven decision |
| Detect-and-defer + domain children — `classify-task` retrieves on the instruction-aware `:tree-class` axis, an OOD task is classified *novel*/*uncertain* (not force-minted), and a confident shape match whose declared domain does not cover the task is assigned to a domain child minted under that shape from the reranker's discrete coverage verdict | The judge-grounded `:avoid-when` guard and its contrastive penalty exist but rarely fire on off-domain tasks, because seed guards describe shape rather than domain; domain specialisation therefore rests on the coverage verdict, whose calibration is lenient (partial is common, covered is rare) |
| Consolidator-driven body evolution — repeated traffic on a pattern increments the body version with new strengths grounded in observed execution; history is append-only | |

### How the emergence loop closes the OOD gap

The OOD limits surfaced by the earlier evidence sweep are addressed by
the emergence loop, which makes behavior emergence a **closed,
evidence-grounded loop** (ADR 0015):

- **Detect-and-defer, not force-mint.** `classify-task` returns a
  three-state `:outcome` (`:matched` / `:novel` / `:uncertain`). A
  reranker fallback is *uncertain* and skips assignment; a confident
  no-match is *novel* and either bundles onto a near tree-class or
  records a provisional one — never a fabricated durable behavior.
- **Grounded domain rank.** The reranker READS each candidate's
  judge-grounded `:avoid-when` and a deterministic contrastive penalty
  ENFORCES it after the rerank (ADR 0016). In practice the shipped seed
  guards name tree shapes, not domains, so the penalty stays near zero on
  off-domain tasks; it is a guard, not the specialisation mechanism. See
  [How novelty is handled](#2-how-novelty-is-handled--detect-and-defer--the-emergence-loop).
- **Domain coverage verdict and domain children.** Beside fitness the
  reranker judges whether the candidate's declared domain covers the
  task (covered / partial / uncovered / unknown, with a domain label). A
  partial or uncovered leaf match mints a domain child of that shape at
  classification time — its identity derived from the parent and the
  label, so recurrence lands on the same child and a new label mints a
  sibling — and the task's outcome becomes the child's evidence. An
  unknown verdict defers the domain axis and records why; nothing is
  read off the fitness number.

### What this means for your workflow

- If your workflow runs tasks that align with the shipped seed corpus,
  expect the loop to feel useful from day one.
- If your workflow runs tasks far outside the shipped corpus, expect
  to author your own corpus seeds via `:living-description/record-tree-description`
  (and possibly `:classification/mint-behavioral-subtree` if your work needs
  new behavioral categories). The mint affordance is real and works;
  it just rarely fires from the agent side today without curator
  involvement.
- The loop is improving over time. New seeds, judge-grounded
  classification refinements, and consolidator improvements are
  expected to land additively without breaking the consumer API.

If you hit a specific OOD failure mode that matters to your workflow,
file it with a concrete reproduction case — your evidence is the
highest-leverage input to the corpus and classifier roadmap.

---

## What the model sees with `:auto-classify?` on

When the task arrives, the model's instruction is prepended with a block
like this (real example from a contract review task):

```
## Suggested patterns from corpus

These are concrete EXAMPLES retrieved from the seed corpus based on
classification of your task. Each example includes:
  - WHY the candidate fits (reranker reasoning)
  - The pattern's prose summary (seed `:summary`)
  - Capabilities it provides
  - Proven STRENGTHS — traits observed to work, each with a worked-example
    DSL snippet you can adapt
  - Observed WEAKNESSES — failure modes others hit, with the recommended fix
  - Representative uses where this pattern has shipped

Mimic what works, modify what's risky for your task, OR design from
scratch. They are not mandates — your job is to design the RIGHT tree
for THIS task, using the corpus as evidence not gospel.

### Structural patterns (top 1 from corpus retrieval)
#### Top match — Legal-issue-detection (confidence: 1.00)
Why this fits: This candidate perfectly matches the task's requirement
for legal review. It specifies an :output-schema with a :citation field,
which directly supports the quality requirement that all issues must be
traceable to specific clause text...

Pattern guidance (seed `:summary`):
Legal-issue-detection trees flag legal concerns in a document with
per-issue severity, area-of-law, source citation, and recommendation.
The proven shape mirrors risk-analysis but with citation as a first-class
output: per-section :map-each with :output-schemas requiring :citation
field, then :code (NOT :llm) for the severity-summary rollup.

Capabilities:
  - per-section issue extraction with structured outputs
  - severity classification across the whole document
  - citation linkage from finding back to source text

Strengths (proven traits — these patterns have been observed to work):
  - **Trait:** per-section :map-each with structured :output-schemas
    reliably surfaces issues with consistent severity + citation shape
    (confidence 1.00, evidence-count 7)
    - Good when: document has natural sections AND each section can be
      independently scanned for issues
    - Worked example DSL (corpus reference — adapt to your task):
      ```clojure
      [:sequence
        [:chunk-document {:from :document :delimiter "\n\n" :into :sections}]
        [:map-each {:from :sections :as :section :into :results
                     :max-concurrency 3}
          [:llm {:reads [:section]
                 :writes [:section-issues]
                 :output-schemas
                 {:section-issues
                  [:vector [:map [:concern :string]
                                 [:severity [:enum :high :medium :low]]
                                 [:citation :string]
                                 [:recommendation :string]]]}}]]
        [:aggregate {:from :results :writes [:issues]}]
        [:code {:reads [:issues]
                :writes [:severity-summary]
                :fn (fn [{:keys [issues]}]
                      {:severity-summary
                       (frequencies (map :severity issues))})}]
        [:final {:keys [:issues :severity-summary]}]]
      ```
```

The model reads this BEFORE designing. It can adopt the worked example
verbatim, adapt it for the task's quirks, or design from scratch — your
output schema, your task instruction, and the prepended context together
shape what gets emitted.

You don't have to author any of this content. The corpus ships with
hand-authored seeds covering common task families (document analysis,
risk identification, contract comparison, validation loops, etc.), and
the system extends the corpus from observation over time.

---

## What happens after the task runs

Two things, both in the background:

### 1. The corpus body updates

If your task hits the same pattern that other tasks have hit, the
system periodically reads the recent execution events and updates the
pattern's body. Updates come from observed evidence — not new
hand-authoring.

A pattern body that started simple:

```clojure
{:version 1
 :capabilities ["per-section issue extraction with structured outputs"]
 :strengths
 [{:trait "per-section :map-each with structured :output-schemas"
   :confidence 1.0
   :evidence-count 1
   :recommended-pattern "[:sequence [...]]"}]
 :weaknesses
 [{:trait "issues without citation fields become recommendations the user can't verify"
   :confidence 1.0
   :recommended-alternative "explicitly require :citation in the schema"}]
 :representative-uses
 ["compliance review of a draft regulation"
  "legal due diligence of a contract"]}
```

Becomes (after the corpus has observed real runs):

```clojure
{:version 3
 :consolidated-from-event-count 4
 :capabilities ["per-section issue extraction with structured outputs"
                 "severity classification across the whole document"
                 "adversarial framing for actionable critiques"]
 :strengths
 [{:trait "per-section :map-each with structured :output-schemas"
   :confidence 1.0
   :evidence-count 7   ; ← climbed from 1 to 7 as runs reinforced the pattern
   :recommended-pattern "[:sequence [...]]"}
  {:trait "Explicit :citation field in schemas enforces auditable traceability back to source text"
   :confidence 0.95   ; ← NEW trait, surfaced from observed runs
   :evidence-count 6
   :recommended-pattern "[:llm {:output-schemas {:findings [:vector [:map [:concern :string] [:citation :string]]]}}]"}
  {:trait "Adversarial review framing generates more actionable fixes than neutral summaries"
   :confidence 0.8    ; ← NEW trait, observed from task framing
   :evidence-count 4
   :recommended-pattern "..."}]
 :weaknesses [...]
 :representative-uses
 ["compliance review of a draft regulation"
  "legal due diligence of a contract"
  "adversarial employee-side review of employment agreements"   ; ← NEW use
  "audit of a corporate document for liability exposure"        ; ← NEW use
  "identifying ambiguities and missing mandatory clauses"]}     ; ← NEW use
```

The next task that classifies to this pattern sees the updated body in
its prepend. Workflows downstream of this corpus naturally benefit from
upstream task experience.

You can read the current body at any time:

```clojure
(require '[ai.obney.orc.ontology.interface :as ontology])

(ontology/get-description ctx :tree-class some-pattern-id)
;; => {:summary "..." :strengths [...] :weaknesses [...] :version 3 ...}
```

> For the consolidation architecture, description granularities
> (tree-class, node-instance, node-type), and the four anti-recency
> safeguards that prevent single-bad-burst overcorrection, see
> [`LIVING-DESCRIPTIONS.md`](LIVING-DESCRIPTIONS.md).

### 2. How novelty is handled — detect-and-defer + the emergence loop

<p align="center"><img src="media/harvest.gif" alt="Benches cross a conveyor, each run lands in the event store, the recurring evidence is gathered and gated, and pilot-then-drive is promoted into a reusable behavior" width="760"></p>
<p align="center"><sub>Harvest promotes a recurring, well-scored pattern into a named behavior other workflows can delegate to. <i>Illustrative animation (workbench analogy); harvest's current gates: ≥10 verdict occurrences, the last 5 each ≥0.75, and every judge dimension's trailing mean ≥0.75 — shape coherence is measured and reported, not yet gating.</i></sub></p>

When a task doesn't fit any existing pattern, the runtime does **not**
fabricate a durable behavior on the spot. A behavior is *earned by a tree
that worked*, not *asserted by a description*. Structural classification
is **detect-and-defer** (ADRs
0014
and 0015):

- **`classify-task` returns a three-state `:outcome`** —
  `:matched` (a confident corpus match), `:novel` (a confident no-match),
  or `:uncertain` (the LLM reranker fell back to raw ColBERT, so the fit
  is unknown). It retrieves across BOTH the canonical `:tree-fingerprint`
  shape axis and the instruction-aware `:tree-class` identity axis, so a
  prior task's recorded class is reachable for a second similar task.
- **`:uncertain` defers completely.** A reranker fallback is *explicit
  uncertainty*, never a score-0 no-match — the auto-classify wedge SKIPS
  the class-assign dispatch entirely (no fresh class, nothing fabricated;
  the R-Inject caution still surfaces to the model).
- **`:novel` converges instead of scattering.** Before recording a fresh
  identity, the classifier probes the recurred `:tree-class` candidates
  (an RRF fusion of reranker fitness + ColBERT semantic score) and, when
  the best near-miss lands in a bundle band, BUNDLES the task onto that
  existing class so variants converge on one stable identity rather than
  scattering a new id per occurrence. Only genuinely-distinct work below
  the band records a provisional class of its own.

So when no behavior fits, the **tree the model emits IS the candidate**.
It accrues judge evidence on its `:tree-class` identity, and the class's
**recurrence is counted at outcome, never at intent**: each campaign's
terminal verdict (`:success`, `:failure`, `:timeout` or `:blocked` — the
first terminal completion in durable order, whatever its status; a
cancelled campaign completes nothing and records no verdict) records one
verdict occurrence, and that verdict occurrence — not the classification
that preceded it — is what the consolidation counters, the recent-
occurrence window and the harvest gate all read. The recurring,
well-scored verdict occurrences are the raw material for **harvest** —
the evidence-grounded promotion of a recurring candidate into a named,
durable behavior. Harvest is live: it is the designed terminus of this
loop and is the path that *creates* durable behaviors, gated on
verdict-occurrence volume rather than raw classification count.

Convergence toward harvest is measured over **winning shapes** — the
shape that carried a successful campaign to success, one per successful
campaign — and is **report-only** today: the ratio of distinct
successful terminal shapes to successful campaigns is durably recorded
per verdict occurrence so the observed distribution can be read back
before any threshold is made load-bearing, but it does not yet block
promotion. The reference a class offers is a **worked pattern** recorded
per shape and by outcome, not merely by recency — a successful bookend
reinforces its exact shape's strength claim, a corroborating campaign
verdict counts additively toward that shape's `:verdict-corroborations`,
and any other outcome records the shape as a weakness that never
displaces a proven one. R-Inject renders the winning pattern whole, never
truncated, with its declared key bindings — see
[`RLM-GUIDE.md`](RLM-GUIDE.md#pattern-injection-via-r-inject-auto-classify).

The references the prepend surfaces **inform** the design — they do not
gate it. The behavioral `(mint-behavior! ...)` primitive remains
available for the model to contribute an adjacent or specialized behavior
informed by those references (see
[`RLM-GUIDE.md`](RLM-GUIDE.md#behavioral-mints--contributing-new-patterns-to-the-corpus)),
but the corpus grows primarily by capturing emitted trees and accruing
evidence, not by a runtime mint firing on not-finding.

---

## Recovering from mid-tree failures

The recursive loop has a useful property: when a leaf in an emitted
tree fails, the model can recover without rebuilding the whole tree.

Suppose the model designed a tree like:

```clojure
[:sequence
  [:llm {:writes [:proposed_schedule]}]
  [:code {:fn validator-fn
          :reads [:proposed_schedule]
          :writes [:schedule :violations :rationale]}]
  [:final {:keys [:schedule :violations :rationale]}]]
```

And the `:code` validator throws at runtime. The next iteration's
`:tree-results` summary shows:

```clojure
{:status :failure
 :nodes-succeeded 1
 :nodes-failed 1
 :failed-leaves [{:node-id #uuid "abc-..."
                  :error "Duplicate key: null"}]
 :nil-writes [:schedule :violations :rationale]
 :tree-raw [:sequence [:llm {...}] [:code {...}] [:final {...}]]
 :outputs-keys [:proposed_schedule]   ; ← survived from the :llm leaf
 :usage {:total-tokens 300}}
```

The model can read this and emit a focused recovery tree that reads the
surviving `:proposed_schedule` and re-runs JUST the validator with
different code:

```clojure
[:code {:fn (fn [{:keys [inputs]}]
              (let [sch (:proposed_schedule inputs)
                    ...   ; corrected validator logic
                    ]
                {:schedule ...
                 :violations ...
                 :rationale ...}))
        :reads [:proposed_schedule]
        :writes [:schedule :violations :rationale]}]
```

That single-node tree runs against the existing sandbox-vars, fills the
missing writes, and the model finalizes. Token cost is small because the
expensive `:llm` proposer didn't re-run.

The pattern works because:
- Successful leaves' writes ARE in sandbox-vars even when the overall
  tree returns `:failure`
- The next iteration's prompt includes `(get-var ...)` access to those
  surviving values
- The `:failed-leaves` field tells the model exactly which leaf to
  replace
- Drill-down primitives like `(node-output node-id)` and
  `(tree-failures)` are bound in the sandbox for explicit inspection
  when the summary isn't enough

For deeper detail on the recursive loop, see [`RLM-GUIDE.md`](RLM-GUIDE.md).

---

## Inspecting what the system is doing

### Where the classifier left its record

Every R-Inject prepend records a durable **injection record** (event
`:intervention/injection-recorded`, read model `:sheet/injection-records`)
for its sheet, tick and node:

```clojure
(require '[ai.obney.orc.orc-service.core.read-models :as rm])
(rm/get-injection-record ctx sheet-id tick-id node-id)
;; => {:arm :treatment
;;     :task-class #uuid "..."          ; the assigned class (a domain child's id when one was assigned)
;;     :candidates [{:axis :structural :candidate-id "..." :version 4 :score 0.85} ...]
;;     :rendered-chars 2121 :prompt-content-hash "..." :model "..." ...}
```

Read this to confirm which pattern was rendered (each candidate at the
body version the render read), and the classified event on the same tick
(`:classification/task-classified`: outcome, `:assigned-via`, the domain verdict,
label and any domain-axis deferral) for why. The full rendered block is
recorded as `:rendered-block` only when `:injection-capture-rendered-block?
true` is set on the context.

### Where the execution outputs are

Every workflow run writes a result EDN under
`development/bench/generalization-results/` (or wherever you've pointed
the runner). Contents include:

```clojure
{:task "<task-slug>"
 :status :success
 :iteration-reasonings ["..." "..."]   ; model's :reasoning per Phase-1 iteration
 :generated-tree-raw [:sequence [...]]  ; the tree the model actually emitted
 :outputs {...}                         ; the final values
 :usage {:total-tokens 28000 ...}
 :r-inject-trace {...}}                 ; the run's injection records, read from the event store
```

For debugging deeper, the event store has every node-execution-completed
event tagged with `[:sheet sheet-id]` and `[:tick tick-id]`. Use
`(es/read event-store {:tenant-id tenant-id :tags #{[:tick tick-id]}})` to pull the full
chronological event log.

### How to spot-check the corpus body for a pattern

```clojure
(ontology/get-description ctx :tree-class pattern-target-id)
```

Returns the current body. To see the full history of every version:

```clojure
(ontology/get-description-history ctx :tree-class pattern-target-id)
;; => [{:body {...v1...} :recorded-at "..."}
;;     {:body {...v2...} :recorded-at "..."}
;;     {:body {...v3...} :recorded-at "..."}]
```

Each version-bump corresponds to a consolidation cycle — the system
read recent execution evidence, ran a reflection step, and emitted a
new description. The history is append-only; nothing is overwritten.

---

## Operations and debugging

### The self-improving pipeline — 7 stages

The diagram below shows the end-to-end loop for `:repl-researcher` nodes
with `:auto-classify? true`. This supersedes the pre-RLM version in
[`archived/FEEDBACK-LOOP.md`](archived/FEEDBACK-LOOP.md), which described a manual `:context`-parameter
injection flow rather than the current corpus-driven prepend loop.

```
┌─────────────────────────────────────────────────────────────────────────┐
│         SELF-IMPROVING LOOP PIPELINE (RLM / auto-classify aware)        │
└─────────────────────────────────────────────────────────────────────────┘

     ┌──────────────────────────────────────────────────────────────────┐
     │ OPT-IN GATE: :rlm {:auto-classify? true} on :repl-researcher    │
     │  ↳ activates Stage 2 (classification) and Stage 3 (corpus       │
     │    prepend). Without this flag task goes directly to Stage 4.   │
     └──────┬───────────────────────────────────────────────────────────┘
            │ on each task arrival
            ▼
    ┌───────────────────────────┐
    │ 1. TASK ARRIVAL           │◄──────────────────────────────────────────┐
    │  :repl-researcher fires;  │                                           │
    │  emit-tree! dispatched    │                                           │
    └──────┬────────────────────┘                                           │
           │ task signature (blackboard schema + instruction)               │
           ▼                                                                │
    ┌───────────────────────────┐                                           │
    │ 2. CLASSIFICATION         │                                           │
    │  classify-task            │                                           │
    │  classify-behaviors       │                                           │
    │  LLM reranker             │                                           │
    └──────┬────────────────────┘                                           │
           │ top-N matched patterns + fitness-scores + reasoning            │
           ▼                                                                │
    ┌───────────────────────────┐                                           │
    │ 3. R-INJECT PREPEND       │                                           │
    │  top-fitting corpus body  │                                           │
    │  prepended to instruction │                                           │
    └──────┬────────────────────┘                                           │
           │ enriched instruction (capabilities + DSL snippets +            │
           │   proven strengths + observed weaknesses)                      │
           ▼                                                                │
    ┌───────────────────────────┐                                           │
    │ 4. TREE DESIGN (Phase 1)  │                                           │
    │  model emits tree DSL     │                                           │
    │  informed by corpus match │                                           │
    └──────┬────────────────────┘                                           │
           │ emitted tree DSL                                               │
           ▼                                                                │
    ┌───────────────────────────┐                                           │
    │ 5. EXECUTION (Phase 2)    │                                           │
    │  emit-tree! runs the DSL  │                                           │
    │  in sandbox; model can    │                                           │
    │  iterate / recover        │                                           │
    └──────┬────────────────────┘                                           │
           │ :rlm/tree-execution-completed + node events                    │
           ▼                                                                │
    ┌───────────────────────────┐                                           │
    │ 6. EVALUATION             │                                           │
    │  5 auto-attached judges   │                                           │
    │  (heuristic-structural +  │                                           │
    │   grounding + reasoning + │                                           │
    │   completeness +          │                                           │
    │   instruction-following)  │                                           │
    └──────┬────────────────────┘                                           │
           │ :judge/score-emitted events                                    │
           ▼                                                                │
    ┌──────────────────────────────────────────────────────────────────┐    │
    │ 7. LIVING DESCRIPTION CONSOLIDATION                              │    │
    │  rolling aggregator (threshold: ~10 events) fires consolidator   │    │
    │  LLM → :living-description/*-description-updated; the index      │────┘
    │  catches up on read                                              │
    │  Pattern body version increments; next matching task sees a      │
    │  richer prepend with updated strengths, weaknesses, and DSL      │
    └──────────────────────────────────────────────────────────────────┘
```

**What `:auto-classify? true` activates** (stages 2–3):

1. **Classification**: `classify-task` (structural tree-class match,
   retrieving across both the `:tree-fingerprint` and `:tree-class` axes)
   and `classify-behaviors` (behavioral-subtree match) run against the
   seeded corpus. `classify-task` returns a three-state `:outcome`
   (`:matched` / `:novel` / `:uncertain`) — detect-and-defer, no runtime
   creation of a durable behavior (see
   [How novelty is handled](#2-how-novelty-is-handled--detect-and-defer--the-emergence-loop)).
2. **Grounded domain rank**: top-N candidates are reranked by an LLM that
   READS each candidate's judge-grounded `:avoid-when`, then a
   deterministic contrastive domain penalty ENFORCES the same guard after
   the rerank (ADR 0016) — each candidate ends with a fitness-score and a
   reasoning string.
3. **Corpus prepend**: the top-fitting pattern's full body is prepended to
   the model's instruction before Phase 1 starts.
4. **Post-execution body evolution** (stage 7): after the tree runs,
   execution events and judge scores feed the Living Description loop.
   Counted events accumulate toward the pattern's targets while the learning
   setting is on; when a target hits the consolidation threshold a
   consolidator cycle updates the pattern body so the next matching task
   sees enriched examples.

**What `:recursive? true` activates** (stage 5):

The model can iterate: design a tree, run it, inspect results via
drill-down primitives (`tree-detail`, `tree-failures`, `node-output`),
refine, and call `(final! ...)` when satisfied. Mid-tree failures are
recoverable via focused single-node resume trees rather than a full
rebuild.

### Batch evaluation workflows

These workflows are useful for retrospective analysis — auditing judge
scores, investigating low-scoring traces, and verifying that the corpus
body is evolving as expected after a run.

**In the normal loop, judge firing and body evolution are automatic** (Stage
6 + Stage 7 above). You don't need to trigger them manually. The workflows
below are for investigation and debugging.

**Batch evaluation — analyze historical traces:**

```clojure
(require '[ai.obney.orc.evaluation.interface :as eval])
(require '[ai.obney.orc.orc-service.interface :as orc])

;; Get last 50 traces for a specific node
(def traces (eval/get-llm-traces ctx {:sheet-id sheet-id
                                       :node-id "analyze-lead"
                                       :since #inst "2024-01-01"
                                       :limit 50}))

;; Run batch evaluation
(def batch-result (orc/execute ctx (eval/batch-evaluation-suite)
                    {:traces traces}))

;; Analyze results
(let [results (get-in batch-result [:outputs :results])
      scores (map :aggregate-score results)]
  {:count (count scores)
   :avg (/ (reduce + scores) (count scores))
   :min (apply min scores)
   :max (apply max scores)
   :below-threshold (count (filter #(< % 0.7) scores))})

;; Find low-scoring traces for investigation
(->> results
     (filter #(< (:aggregate-score %) 0.7))
     (map #(select-keys % [:trace-id :aggregate-score :feedback-summary]))
     (take 5))
```

**Consumer pattern — watch low-score evaluations for alerting:**

The automated judge firing (Stage 6) is shipped and runs without this.
If you want additional downstream handling — custom alerting, routing
low-score events to your own ontology workflows — you can add a todo
processor:

```clojure
(require '[ai.obney.grain.command-processor-v2.interface :as cp]
         '[ai.obney.grain.todo-processor-v2.interface :refer [defprocessor]]
         '[ai.obney.grain.time.interface :as time])

;; Consumer-owned todo processor for custom low-score routing.
;; Not required — body evolution via Living Descriptions is automatic.
(defprocessor :your-domain on-low-score-rlm-eval
  {:topics #{:judge/score-emitted}}
  "Route low-scoring RLM evaluations to custom handling."
  [{:keys [event] :as ctx}]
    (when (< (:score event) 0.7)
      ;; Your custom handling here — e.g., alert, record to a separate
      ;; ontology, or trigger a manual curator review workflow.
      (cp/process-command
       (assoc ctx :command {:command/id (random-uuid)
                            :command/timestamp (time/now)
                            :command/name :your-domain/flag-for-review
                            :trace-id (:trace-id event)
                            :score (:score event)})))))
```

### Troubleshooting

#### Corpus prepend not appearing

**Symptoms:** Researcher's prompt does not include a
"## Suggested patterns from corpus" block; the R-Inject trace file is
missing or empty.

**Check:**

1. Is `:auto-classify? true` set on the `:repl-researcher`'s `:rlm` config?
2. Has `seed-baseline-corpus!` been called? Without seeds, the classifier
   has nothing to retrieve against.
3. Does the host's context define the description index
   (`description-index-id` in `:ontology/indexes`)? Without it,
   `search-descriptions` returns `[]` and the prepend is skipped — the
   researcher still runs, just without a corpus prepend. The index catches
   up to the learning ontology on each search, so seeding needs no separate
   index build.
4. Read the injection record for the tick
   (`rm/get-injection-record ctx sheet-id tick-id node-id`) and the
   `:classification/task-classified` event on the same tick. Together they record
   which pattern was rendered, the classification outcome and provenance,
   the domain verdict, and the reranker's reasoning verbatim.

```clojure
(require '[ai.obney.orc.ontology.interface :as ontology])

;; Verify the corpus has been seeded and a known pattern is readable
(ontology/get-description ctx :tree-class some-known-pattern-id)
;; Should return a non-nil body; nil means corpus is empty or unseeded.
```

#### Pattern body not evolving after runs

**Symptoms:** `ontology/get-description` returns the same `:version`
after multiple runs of the workflow; the body does not update with new
strengths or weaknesses.

**Check:**

1. Are judges firing? Check the event store for `:judge/score-emitted`
   events tagged with the sheet's tick. If no judge events exist,
   the learning-judges switch may be off, or the judges may not
   be auto-attached.
2. Is the learning setting on? Nothing counts toward a description while
   `get-learning-judges-enabled?` is false, and a threshold request handled
   then ends in a `:learning-off` consolidation skip.
3. Has the consolidation threshold been hit? The default is ~10 counted
   events (`:living-description/relevant-learning-event-recorded`) per
   pattern target before a consolidation cycle fires. Early runs may not
   trigger a cycle — check the event count.
4. Read the description history to see the last consolidation timestamp.

```clojure
;; Check version and history
(ontology/get-description-history ctx :tree-class pattern-target-id)
;; If history shows only 1 entry, consolidation hasn't fired yet.
;; The system needs ~10 relevant events before a cycle triggers.

;; Check judge events for a specific tick
(es/read event-store {:tenant-id tenant-id
                      :tags #{[:tick tick-id]}
                      :types #{:judge/score-emitted}})
;; Should show score-emitted events if judges are wired correctly.
```

#### Event store empty after commands

**Symptoms:** Commands return success but read models show no data.

**Check:**

1. Are events being appended? Check event store state.
2. Is the event type registered in schemas?
3. Are tags using UUIDs only (not strings)?

```clojure
;; Check total event count in the store
(count (:events @(:state event-store)))
```

---

## When NOT to use the self-improving loop

The loop assumes:
- Your workflows run frequently enough that observed evidence is
  meaningful (handful of runs to start producing usable corpus updates;
  dozens for confident principle extraction).
- Tasks within the same family share enough structure that pattern
  retrieval is useful. Wildly heterogeneous one-off tasks won't benefit.
- You're comfortable with the model designing its own behavior tree.
  If you need full structural control, build a non-recursive workflow
  with explicit `:llm` / `:map-each` / `:code` nodes and skip
  `:auto-classify?` / `:recursive?` entirely.

For workflows where the structure is genuinely fixed (e.g., a contract
ingestion pipeline that runs the same 4-step extraction every time),
the simpler non-RLM behavior tree is the right tool. ORC supports both
shapes side-by-side in the same codebase.

---

## Configuration reference

| Flag | What it does | When to enable |
|---|---|---|
| `:rlm {:auto-classify? true}` on a `repl-researcher` | Prepends top-fitting corpus pattern's body to the model's instruction | Whenever you want the model to draw on observed-good patterns |
| `:rlm {:recursive? true}` on a `repl-researcher` | Model can iterate: design → run → inspect → refine → final! | Default for any non-trivial task; pairs with `:auto-classify?` |
| `:rlm {:recursive? false}` (or `:rlm true`) | Single-shot tree emission; model returns Phase-2 result directly | Legacy / explicit non-iterative use |
| `:rlm {:max-iterations N}` | Caps Phase-1 iteration count (default 5) | When you want a strict budget on recovery attempts |
| `:rlm {:timeout-ms N}` | Wall-clock budget for the whole repl-researcher (default 900K ms = 15 min) | Right-size for task complexity |
| `:rlm {:sub-model "..."}` | Cheaper model for inner `:llm` nodes in emitted trees | Plan with strong model, execute with cheap one |
| Top-level `:model` | The model designing the tree (Phase 1) | Generally a capable model (gemini-3-flash-preview, gpt-5, claude-sonnet) |

---

## Related guides

- [`RLM-GUIDE.md`](RLM-GUIDE.md) — recursive RLM mode in depth: tree DSL,
  sandbox primitives, drill-down, sub-LLM cost control, vision inputs,
  output schemas
- [`LIVING-DESCRIPTIONS.md`](LIVING-DESCRIPTIONS.md) — consolidation
  architecture, description granularities (tree-class, node-instance,
  node-type), the four anti-recency safeguards, and the judge integration
  that feeds the consolidator
- [`GETTING-STARTED.md`](GETTING-STARTED.md) — Phase 4 (GEPA prompt
  optimization) and Phase 6 (self-improving loop setup with seed corpus
  and the description index)
- [`GEPA-GUIDE.md`](GEPA-GUIDE.md) — the *other* improvement actuator:
  optimizing static `:llm` instruction strings via Pareto selection and
  reflective mutation (orthogonal to `:auto-classify?`; see
  [Two orthogonal improvement actuators](#two-orthogonal-improvement-actuators))
- [`archived/FEEDBACK-LOOP.md`](archived/FEEDBACK-LOOP.md) — the pre-RLM
  continuous-improvement framing; archived as of DOC-18 (content migrated here)
- [`ORC-SERVICE-GUIDE.md`](ORC-SERVICE-GUIDE.md) — the foundation:
  building behavior trees, blackboard schemas, node types
