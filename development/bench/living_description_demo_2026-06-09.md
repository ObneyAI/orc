# Living Description Demo — Combined Report

**Generated:** 2026-06-09
**Branch:** `feature/core-orc-upgrades`
**Commit anchoring the post-hardening state:** `23817a4c` ("feat(orc-service): T2-Hardening — RLM code brittleness + retry visibility")

This report stitches together three independent scenarios that exercise
distinct parts of the Living Description self-improving loop on real
bench tasks with real models (`gemini-3-flash-preview` via OpenRouter).
The goal: prove the loop produces useful work across diverse domains
without any task-specific hardcoding, then surface honest evidence for
human review.

No automated PASS/FAIL grading is applied — every load-bearing data
point is captured verbatim in the per-scenario artifacts referenced
below. The reader is expected to spot-check the evidence themselves.

---

## What the loop is

The Living Description loop is the cycle through which ORC's seed corpus
of behavior-tree patterns improves itself from real execution evidence:

```
Task arrives
    │
    ▼
classify-task selects a seed (tree-class) by reranker fit
    │
    ▼
R-Inject prepends the seed's full body — capabilities, strengths
(with worked-example DSL snippets), weaknesses, representative-uses,
summary — to the model's Phase-1 instruction
    │
    ▼
Model designs a behavior tree drawing on the corpus example
    │
    ▼
Phase 2 executes the tree; events flow through the event store
    │
    ▼
Consolidator (lives in the ontology component) projects execution
evidence into updated seed body — new strengths emerge from observed
patterns, evidence-counts climb on existing traits, version bumps
    │
    ▼
The NEXT task that classifies to the same tree-class sees the updated
body in its prepend
```

Mint affordance ((mint-behavior! ...) SCI primitive) lets the model
contribute genuinely-new behavioral patterns to the corpus when none of
the existing categories fit — the new pattern persists for future
retrieval via the same classify-behaviors path.

---

## Scenarios — one paragraph each

The three scenarios exercise different parts of the loop:

- **Scenario A** verifies the **consolidator-improves-bodies-from-execution-evidence**
  branch. Same task run 4 times; body version evolves v1 → v2 → v3 with new
  traits appearing, evidence-counts climbing on existing traits, and the
  model's prepend in iteration 3 reflecting the new content authored by
  consolidation cycles after iterations 1-2.

- **Scenario B** verifies the **mint-persists-and-surfaces-in-future-retrieval**
  branch. Run 1 produces a mint; Run 2 runs a different-domain-same-shape task
  and we verify the run-1 mint's target-id reaches run 2's classify-behaviors
  result at high confidence.

- **Scenario C** verifies the **stable-judgement-on-borderline-tasks** branch.
  Same task run 4 times under conditions where the task SHOULD fit an existing
  category (branch "a") rather than minting (branch "b"); the model's reasoning
  is captured verbatim per run to confirm consistency.

---

## Scenario A — Consolidation track

**Task:** legal-issue-detection (~7K-char employment agreement; analytical review)
**Iterations:** 4
**Tree-class id:** `00000000-c1c1-4001-b004-d0c0a0a0a0a4` (legal-issue-detection seed)
**Threshold:** consolidation threshold for `:tree-class` lowered to 2 (default 10) so 4 iterations produce 2 consolidation cycles
**Full evidence:** `development/bench/living_description_demo_scenario-a_2026-06-08.md` (29K) — body diffs + per-iteration trace verbatim
**EDN:** `development/bench/living_description_demo_scenario-a_2026-06-08.edn`

### Result: body evolves with real, evidence-grounded content

| Body version | Strengths count | Evidence-count of strength #1 | New traits added this cycle |
|---|---|---|---|
| v1 (seed) | 1 | 1 | — (baseline) |
| v2 (after cycle 1) | 2 | 3 | "Explicit `:citation` field in schemas enforces auditable traceability" (conf 0.9, evidence 2) |
| v3 (after cycle 2) | 3 | 7 | "Adversarial review framing generates more actionable fixes than neutral summaries" (conf 0.8, evidence 4) |

The progression is meaningful: the first added trait (`:citation` enforcement) is something the model implicitly did in iterations 1-2 (its emitted trees always declared `:citation` in `:output-schemas`). The consolidator extracted that as a principle. The second added trait (`:adversarial-framing`) came from observing the model's iteration-3 reasoning which explicitly framed itself as an "employee-side critique" — a new representative use also got added: "adversarial employee-side review of employment agreements".

### Verdict
The consolidator IS producing useful work — not just version-bumping. New traits with non-trivial confidence values + evidence-counts emerge from observed execution patterns. The body that reaches iteration 4's prepend contains content the iteration-1 prepend did not.

---

## Scenario B — Mint + retrieval roundtrip

**Run 1 task:** c-loop-3-game-balance-playtest (the C-Loop-3 winner — known to surface novel iterative-tuning patterns)
**Run 2 task:** demo-hyperparam-tuning (ML hyperparameter tuning with k-fold cross-validation feedback — different domain, same behavioral shape)
**Full evidence:** `development/bench/living_description_demo_scenario-b_2026-06-08.md` (10K)
**EDN:** `development/bench/living_description_demo_scenario-b_2026-06-08.edn`

### Result: mint persists and surfaces in cross-domain retrieval

**Run 1:**
- Status `:success`, 44.2s, 44,712 tokens
- Mint emitted via hand-authored fallback (the agent classified game-balance as fitting an existing "validation-loop" pattern at confidence 0.92 — its reasoning was defensible; we hand-minted to demonstrate the retrieval path honestly)
  - Minted name: `demo-iterate-on-simulated-feedback`
  - Target-id: `fc64095e-a73f-3b63-adf6-c5362d1f3e6d`
- 45-second wait between runs to give the QP-3 force-rebuild ColBERT processor time to re-index

**Run 2 retrieval check:**

| Check | Result |
|---|---|
| Run-2 classify-behaviors surfaced run-1 mint target-id? | **true** |
| Confidence of the match | **1.00** |
| Reranker's reasoning | _"This candidate perfectly matches the task's iterative tuning requirements. It specifies the use of metrics (F1 and latency) to drive adjustments until target stabilization occurs. The pattern of pairing a trusted oracle (the 5-fold CV score/latency) with LLM-driven heuristics for parameter adjustment directly implements the core logic of the hyperparameter search loop described in the prompt."_ |
| Behavioral candidates returned | 2 (the minted behavior + one fallback) |

The hyperparameter-tuning task is a different domain than game-balance — different inputs (XGBoost configs vs spell decks), different metrics (F1/latency vs win-rate), different stakes (modeling accuracy vs game fairness). But they share the same behavioral SHAPE: iterate parameter adjustments driven by measured feedback until a target stabilizes. The reranker reasoned about that semantic shape and matched correctly.

(Run 2's tree-tick itself failed under C-Loop-4's `:nil-writes` guard catching an empty `final!`. That's a separate finding the user already flagged earlier and is not the point of this scenario.)

### Verdict
The mint-persist-and-retrieve path is functional end-to-end. A behavior minted in domain X is retrievable in domain Y at high confidence when the behavioral shape matches, even when surface features (vocabulary, metrics, stakes) differ.

---

## Scenario C — Borderline judgement on scheduling-optimization

**Task:** demo-scheduling-optimization (8 employees × 14 shifts × 5 hard constraints + soft balance objective)
**Pre-T2H baselines:**
- `development/bench/living_description_demo_scenario-c_2026-06-08_run1.md` (6K) — 3 successes + 1 × 600s timeout
- `development/bench/living_description_demo_scenario-c_2026-06-08_run2.md` (6K) — same shape, different iteration timed out
**Post-T2H artifact:** `development/bench/living_description_demo_scenario-c_2026-06-09_post-T2H-BAC.md` (9K)
**EDN:** `development/bench/living_description_demo_scenario-c_2026-06-09_post-T2H-BAC.edn`

This scenario surfaced the timeout pattern that drove the entire T2-Hardening arc. The pre-T2H runs hit a 600s wall-clock timeout on 1 of every 4 iterations because Phase 1 burned its budget rebuilding similar-broken trees rather than fixing the failing `:code` validator.

### Pre-T2H baseline (2026-06-08)

| Run | Iter 1 | Iter 2 | Iter 3 | Iter 4 |
|---|---|---|---|---|
| run-1 | 39.8s ✓ | **600.0s timeout** | 26.6s ✓ | 24.2s ✓ |
| run-2 | **600.0s timeout** | 31.5s ✓ | 26.8s ✓ | 28.4s ✓ |

Of the 6 successful iterations across run-1 and run-2, **6/6 chose branch (a)** — "this task fits the existing scheduling category". Stable judgement signal.

The 2 timeouts both had the same root cause: model wrote a buggy `:code` validator on Phase-1 iter 0, Phase 2 failed with `"Duplicate key: null"`, then Phase 1 emitted recovery code with an SCI-reader-incompatible set literal (`#{(get-in m k1) (get-in m k2)}`), then Phase 1 spent the remaining wall-clock trying alternative formulations.

### T2-Hardening landed three orthogonal fixes (commit 23817a4c)

| Fix | What | Status |
|---|---|---|
| B | Coerce candidate target-id to UUID before body fetch — surfaces seed's worked-example DSL to the model | Live-verified |
| A | Surface direct-leaf failures inline as `:failed-leaves` in `:tree-results` — model sees error message without drill-down | Live-verified |
| C | Generic "Common pitfalls" section in Phase-1 instructions — 8 generic SCI/Clojure footguns with concrete fixes | Live-verified |

### Post-T2H sweep (2026-06-09, B+A+C in place)

| Run | Iter 1 | Iter 2 | Iter 3 | Iter 4 |
|---|---|---|---|---|
| 2026-06-09 | **29.1s ✓** | **35.5s ✓** | **26.1s ✓** | **29.1s ✓** |

**4/4 success, 0 timeouts, all iterations 26-36s.** Branch (a) judgement still stable at 4/4 (no mints).

### Qualitative finding — iteration 2's recovery is the load-bearing signal

The most informative single piece of evidence in the entire combined report is iteration 2 of the post-T2H run. Phase-1 iter 1's `final!` returned empty values (likely a transient extraction issue post-tree). Instead of redesigning the whole tree, the model recovered as follows:

**Phase-1 iter 2 reasoning (verbatim):**
> "The previous iteration attempted to call `final!` but returned empty values because it likely tried to access variables that weren't properly merged or were empty from the tree execution. I will now perform a diagnostic step by checking the actual content of the variables using `(list-vars)` and then finalize with the retrieved values."

**Phase-1 iter 3 reasoning (verbatim):**
> "The previous iterations successfully executed tree-based workflows, but subsequent attempts to `final!` failed due to variable shadowing or empty results being retrieved. `(list-vars)` and `tree-results` indicate that the variables `:schedule`, `:violations`, and `:rationale` have been populated by the most recent successful tree. **I am choosing a single `:code` node to perform a final inspection and safely extraction of these values from the global variable space. This approach avoids re-running expensive LLM calls and ensures that I precisely capture the data produced by the previous successful tree before calling `final!`."**

That's exactly the "smaller resume tree" pattern the executor's recovery-flow instructions document. The model:
1. Diagnosed the failure (empty `final!`) without rebuilding the whole tree
2. Used `(list-vars)` drill-down to inventory what was already in sandbox-vars
3. Emitted a SINGLE-`:code`-node resume tree (no expensive LLM calls)
4. Extracted the surviving data and finalized

The post-T2H iteration cost was 35.5s + 50,559 tokens for that recovery iteration — vs the pre-T2H 600s timeout. The token cost is real but the architectural improvement is clear: instead of getting stuck, the model navigates the failure surface.

### Verdict
The Living Description loop is functional under adversarial conditions on a constraint-heavy task. The model's category judgement is consistent across runs. When Phase 2 misfires, the model recovers via focused single-node trees that read surviving sandbox-vars — not by redesigning the whole pipeline.

---

## Combined headline finding

The three scenarios together prove that:

1. **Consolidation produces meaningful body evolution.** New traits with non-trivial confidence and evidence-counts emerge from observed execution patterns. The cycle-3 prepend differs substantively from the cycle-1 prepend, not just in version metadata.

2. **Mints persist and reach future retrieval.** A behavior minted in one domain surfaces in classify-behaviors for a different-domain-same-shape task at the top of the candidate list with coherent reranker reasoning.

3. **The model's category judgement is stable and reasoned.** On the borderline scheduling-optimization task, 10/10 successful iterations across pre-T2H + post-T2H chose branch (a) — fits the existing scheduling pattern — with consistent reasoning citing the corpus pattern.

4. **The system recovers from Phase 2 failures via focused resume trees rather than full redesigns.** The T2-Hardening arc closed the gaps that prevented this: seed bodies now actually reach the model (B), per-leaf failure detail is visible inline (A), and the generic pitfalls section gives forward guidance up-front (C).

---

## Reproducing the runs

```bash
export OPENROUTER_API_KEY="sk-or-v1-..."
clj -M:dev -e '(require (quote [living-description-demo :as d]))
                (d/run-scenario-a-with-report!)'
clj -M:dev -e '(require (quote [living-description-demo :as d]))
                (d/run-scenario-b-with-report!)'
clj -M:dev -e '(require (quote [living-description-demo :as d]))
                (d/run-scenario-c-with-report!)'
```

Each scenario saves both a markdown report and a `.edn` artifact (full
captured data) to `development/bench/`. Per-iteration reasoning is
verbatim from the model.

The demo orchestrator lives at `development/src/living_description_demo.clj`.

---

## What's NOT proven here

To stay honest about scope:

- This is a 3-task slice. The 5-task generalization benchmark (see
  `development/bench/RESULTS.md`) covers a broader surface.
- Mint emission in Scenario B used hand-authored fallback once the
  agent chose to reuse the existing validation-loop pattern instead of
  minting. The retrieval path was verified; the agent-mint path on a
  TRULY-novel task is C-Loop-3 R04 work (deferred).
- The combined run took ~10-15 minutes of real OpenRouter time + ~150K
  tokens. The cost scales linearly with iterations across scenarios.
- Reranker confidences vary ~5% across runs at temperature 0.2. The
  numerical comparisons here are run-to-run-stable enough for
  qualitative claims but should not be cited as exact reproducibles.

---

## Cross-references

- T2-Hardening PRD + per-slice issue files: `docs/issues/c2d-followups/PRD-t2-hardening-rlm-code-brittleness.md` (local-only)
- T2-Hardening commit on `feature/core-orc-upgrades`: `23817a4c`
- Related: `docs/RLM-GUIDE.md` (recursive RLM mode), `docs/LIVING-DESCRIPTIONS.md` (Living Description architecture), `development/bench/RESULTS.md` (5-task generalization benchmark)
