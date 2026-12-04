# predict-rlm Comparison Suite — Claude Fable 5 + Haiku 4.5, Recursive Mode

**Date:** 2026-06-10
**Models throughout:** prime `anthropic/claude-fable-5` (Phase-1 tree design), sub `anthropic/claude-haiku-4.5` (Phase-2 `:llm` nodes), via OpenRouter
**Mode:** recursive (`:rlm {:recursive? true :debug? true}`) — the model emits a tree, gets the result back, and decides whether to emit again or finalize. **Self-improving loop OFF** (no `:auto-classify?`; no pattern injection, no classification, no minting).
**Baselines:** the committed gpt-5.4-terminal headline runs ([../00_index.md](../00_index.md)) and predict-rlm's published outputs. The gpt-5.4 baseline used gpt-5.1-chat as sub; this sweep used Haiku 4.5 everywhere — sub-model quality differences matter and are called out per report.
**Runner:** `run/recursive/fable_all.clj` (`->fable` wraps each task with the model pair + `:recursive? true`; slugs get `-fable-recursive`)

---

## Headline Results

| # | Benchmark | Status | Wall clock | Tokens | Quality vs baselines | Report |
|---|---|---|---:|---:|---|---|
| 01 | image_analysis | ✅ success | 69.9s | 31,587 | **23/23 letters exact vs predict-rlm published** (gpt-5.4: 21/23); same ground-truth ceiling | [01](01_image_analysis.md) |
| 02 | document_redaction | ✅ success | 94.0s | 57,876 | 93 redactions, **83/84 strict-PII recall** (gpt-5.4: 84/84; predict-rlm: 75/84); 2 clear FPs (gpt-5.4: 0) | [02](02_document_redaction.md) |
| 03 | invoice_processing | ❌ run 1 → ✅ run 2 | 900.5s + 207.6s | 60,616 + 126,716 | Run 2: **identical to gpt-5.4** — same 11/12 line items, exact $34,804.30, byte-equivalent workbook | [03](03_invoice_processing.md) |
| 04 | document_analysis | ⚠️ `:success` **but 2 of 3 outputs nil** | 325.1s | 207,806 | `:report` nil, `:key-dates` nil; only `:key-entities` delivered (21 entries, 7/8 spot-checks exact). **A fail by deliverables** | [04](04_document_analysis.md) |
| 05 | contract_comparison | ✅ success | 297.6s | 172,635 | **Deepest grounding of any run** — 0 hallucinations, verbatim clause quotes, 7 key-differences (superset of gpt-5.4's 4, one sub-instance missed), 25 section-diffs | [05](05_contract_comparison.md) |

**Scorecard: 3 clean passes, 1 pass-after-retry (first run killed by a framework bug cascade, not the model), 1 silent failure (status `:success`, empty deliverables).**

Cost posture vs gpt-5.4 terminal: every benchmark was slower (1.5×–7.4× wall clock) and most were token-heavier (0.34×–7.6×; document_analysis was actually 3× *cheaper* in tokens). The dominant cost is Fable Phase-1 turns — recursive mode re-sends growing context each iteration, and Fable's design calls are large and slow — plus Haiku's long-output latency on the serial contract-comparison chain.

---

## What the Model Designed — the five raw trees

Each per-benchmark report carries the **full verbatim `emit-tree!` forms** (including inline `:fn` source and `:output-schemas`) — lay them directly beside the gpt-5.4 and gemini trees for comparison. Shapes at a glance:

| Benchmark | Fable 5 tree shape | vs gpt-5.4's shape |
|---|---|---|
| image_analysis | 2× independent OCR → image-grounded reconcile → inline `:code` letter counter (char-code case-fold, zero-suppression) | **Same 4-stage shape**, different counter implementation |
| document_redaction | indexed pages → `:map-each` PII pass 1 → deterministic apply → **adversarial pass 2 over redacted pages** → merge/dedupe/█-filter → re-apply on originals | Same two-pass adversarial architecture, **plus** dedupe + contamination-filter hardening gpt-5.4 didn't write |
| invoice_processing | `:parallel` paired extract→verify chains → inline combine `:code` → pre-built workbook fn; recovery tree: string-typed schemas + hand-rolled interop-free numeric parser | Same parallel+verify skeleton; the recovery tree is unique to this run (born from `:failed-leaves` diagnosis) |
| document_analysis | `:code` batches 136 pages → 12 marker-tagged groups → `:map-each` (concurrency 4) → aggregate → **three split synthesis calls** | gpt-5.4 used per-page map-each (136 calls) + single synthesis (which died on context); Fable's batching is 11× fewer calls and the split synthesis dodged the context ceiling — then died differently (nil-parse) |
| contract_comparison | concat-with-markers → `:parallel` surveys → compare (schemas) → adversarial verify → **`:llm` report writer** | Same skeleton; diverges on final synthesis (`:llm` vs gpt-5.4's `:code`) — the one place the gpt-5.4 run's meta-insight didn't transfer |

The cross-model convergence is striking: on 4 of 5 tasks Fable independently designed essentially the same architecture gpt-5.4 did, frequently with *more* defensive engineering. Tree-design quality is not the differentiator between these model pairs — execution-layer robustness (sub-model output typing, response parsing) is.

## How the Recursive Loop Actually Behaved

This sweep is the first full-suite exercise of recursive mode since the fixes from [`../recursive-mode-plan.md`](../recursive-mode-plan.md) landed. Observed behaviors:

- **Happy path (img, redaction, contract):** emit → tree succeeds → iteration 2 inspects sandbox vars, explicitly reasons against re-emitting ("re-emitting would waste the successful work"), finalizes. The recursive tax on a clean run is one extra prime round trip (~7–34K tokens, 13–57s).
- **Recovery path (invoice run 2):** the suite's best live demonstration — emit → tree fails → guarded `final!` correctly throws → **pure-diagnostic iteration reads `:failed-leaves`** (the exact error, on the exact node) → diagnosis-driven recovery tree with a changed strategy → verified finalize. The model visibly learned within the run ("iteration 2 taught me they can be nil despite declared writes").
- **The empty-`final!` guard fired in anger** (invoice run 1, iteration 1) and did its job — blocking a hollow success.
- **Where the loop is blind (doc analysis, invoice run 1):** the loop only recovers from failures that surface *as data*. A retry-exhausted nil-write that still records node `:success` (doc analysis) and a todo-processor crash that hangs the tick promise (invoice run 1) both gave Phase 1 nothing to act on.

## Framework Findings (the actionable output of this sweep)

1. **Silent nil-write success** (doc analysis): an `:llm` node that exhausts dscloj-level retries on "nil outputs" records `:status :success` with a nil write (by design — executor.clj:989), which also bypasses the node-level `:retry {:max-attempts 3}`. The nil **was** detected — `:nil-writes [:report :key-dates]` sat in the `:tree-results` summary — but that channel is pull-only, while the iteration history the model is shown said `:vars-created [:report :key-dates :key-entities]` (presence-based, nil-blind). The model finalized nils it had no pushed signal about. Fixes: nil-write ⇒ node `:failure`/`:partial`; push `:nil-writes` into the iteration history entry; capture the raw sub-LLM response on nil-parse (currently absent from the trace entirely).
2. **Schema-var poison cascade** (invoice run 1): model-authored predicate schemas (`number?`) pass through `emit-tree!`, get rejected by `declare-key`, **`compile-tree-node` ignores `run-command!` failures** (nodes silently built with no reads/writes — vision calls ran without images), the reconcile error misleads, and Fressian serialization of the var kills the todo-processor → 791s silent hang. Fixes: validate schemas at emit time with feedback to Phase 1; check command results in compile; extend `sanitize-tree-for-events` to schema vars; surface processor death to the tick promise.
3. **Failed-tree intermediate work is unrecoverable:** successful leaf writes inside a failed tree aren't merged to sandbox vars, so recovery re-pays extraction. Both invoice runs probed for survivors that could never exist.
4. **`apply-redactions` order sensitivity:** a shorter overlapping target ("Margaret") applied before the full name left a partial-name leak that only hash-ordering luck fixed. Apply longest-first.
5. **Haiku 4.5 sub-model quirks:** returns numeric fields as JSON strings despite schemas and explicit instructions (invoice); nil-parses on long markdown outputs (doc analysis); byte-identical "independent" transcription passes (image — determinism that nullifies multi-pass diversity). None of these hit gpt-5.1-chat in the baseline runs.

## What This Says About Fable 5 as an RLM Prime

- **Design: excellent.** Convergent with gpt-5.4 on architecture, consistently more defensive (dedupe/contamination filters, guarded finalizes, conditional recovery branches, diagnostic probes), and the document_analysis batching + split-synthesis design was better-justified than the baseline's. Every iteration reasoning shows explicit alternative rejection.
- **Recursive judgment: excellent.** No thrash, no redundant re-emission, correct finalize/recover decisions in every case where the framework gave it a true signal.
- **Quality: parity-to-better on grounding** (image exact-match, contract zero-hallucination verbatim quoting), **slight regression on recall/precision details** plausibly attributable to the Haiku sub (redaction 83/84 + 2 FPs).
- **Cost: the real regression.** Fable Phase-1 turns are large and slow, and recursion multiplies them. For tasks the size of these, terminal mode with this prime would cut most of the wall-clock gap; recursion's value showed up precisely when things broke.

## Reproducibility

```bash
export OPENROUTER_API_KEY=sk-or-v1-...
# Full sweep (all 5, fastest-first, ~30 min, ~$3-7):
clj -M:dev:test -m predict-rlm-comparison.run.recursive.fable-all
```

Result EDNs + mulog traces land in `results/` with `-fable-recursive` slugs. Single-benchmark invocations are in each per-benchmark report.
