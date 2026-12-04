# Image Analysis — Claude Fable 5 + Haiku 4.5, Recursive Mode

**Date:** 2026-06-10
**Models:** prime `anthropic/claude-fable-5`, sub `anthropic/claude-haiku-4.5` (via OpenRouter)
**Mode:** recursive (`:rlm {:recursive? true :debug? true}`); self-improving loop OFF (no `:auto-classify?`)
**Run:** [`results/image-analysis-fable-recursive_2026-06-10_092128.edn`](../../results/image-analysis-fable-recursive_2026-06-10_092128.edn)
**Baselines:** [gpt-5.4 terminal report](../01_image_analysis.md) · predict-rlm published `sample/output/output.md`
**Ground truth:** `contract_v2.txt` page 1 — 1,754 letters counted programmatically

## Bottom Line

Fable 5 designed the same four-stage tree gpt-5.4 did (2 independent OCR passes → image-grounded reconcile → deterministic `:code` letter counter) and produced **a perfect per-letter match with predict-rlm's published counts — 23/23 listed letters, identical 1,343 total** (gpt-5.4 matched 21/23). The trade-off is cost: 31,587 tokens / 69.9s vs gpt-5.4 terminal's 9,560 / 26.9s. Nearly all the extra cost is the prime side — two Fable Phase-1 turns (~24.4K tokens) vs gpt-5.4's one, plus recursive mode's mandatory inspect-and-finalize second turn (~13.3s).

## Summary Table

| Dimension | predict-rlm published | gpt-5.4 terminal | **Fable 5 recursive** |
|---|---:|---:|---:|
| Workflow | REPL iterative `predict()` | 1-shot emit-tree! | recursive emit-tree! → inspect → final! |
| Main-LM calls | 4 | 1 | 2 |
| Sub-LM calls | 5 | 3 | 3 (Haiku 4.5) |
| Total tokens | 26,547 | 9,560 | **31,587** |
| Wall clock | ~60s | 26.9s | **69.9s** |
| Per-letter match vs p-rlm | — | 21/23 | **23/23 (exact, incl. 1,343 total)** |
| Letters extracted | 1,343 | 1,345 | 1,343 |
| Abs. error vs ground truth (1,754) | 411 | 409 | 411 |

Token split: sub-model (3 Haiku calls) = 7,180 tokens; prime (2 Fable Phase-1 turns) = ~24,407. Phase 2 itself was cheap and fast (23.4s); the expense is Phase-1 design latency (iteration 1 alone ~33s).

## What the Model Designed (raw tree, verbatim)

Iteration 1 emitted this tree — the verbatim `emit-tree!` form including the actual inline `:fn` (the EDN's `:generated-tree-raw` sanitizes inline fns to `"<inline-fn>"`; this is the model's source from the iteration record):

```clojure
(emit-tree!
  [:sequence
   [:llm {:instruction "Look at this image very carefully. Transcribe ALL visible text exactly as it appears, including: logo text, header address/phone/fax numbers, header email, header website URL, any 'Page N' footers, paragraph body text, form labels, dates, signatures, and any other visible text. Output ONLY the transcribed text, nothing else. Be exhaustive — do not skip small print."
          :reads [:image]
          :writes [:transcript1]}]
   [:llm {:instruction "Independently transcribe every piece of visible text in this image, character by character. Include logo text, headers (address, phone, fax, email, website URL), footers like 'Page N', all body text, labels, and fine print. Do NOT summarize — output the literal text only, nothing else."
          :reads [:image]
          :writes [:transcript2]}]
   [:llm {:instruction "You are given an image and two independent transcriptions of it (:transcript1 and :transcript2). Re-read the image yourself and reconcile the two transcripts: include any text that either transcript captured if it is genuinely visible in the image, fix discrepancies by checking the image directly, and remove anything not actually present. Output ONLY the final corrected complete transcription of all visible text, nothing else."
          :reads [:image :transcript1 :transcript2]
          :writes [:final_transcript]}]
   [:code {:fn (fn [{:keys [inputs]}]
                 (let [text (or (:final_transcript inputs) "")
                       letters (keep (fn [c]
                                       (let [i (int c)]
                                         (cond
                                           (and (>= i 65) (<= i 90)) (char (+ i 32))
                                           (and (>= i 97) (<= i 122)) c
                                           :else nil)))
                                     (seq text))
                       freqs (frequencies letters)
                       lines (for [c "abcdefghijklmnopqrstuvwxyz"
                                   :let [n (get freqs c 0)]
                                   :when (pos? n)]
                               (str (char (- (int c) 32)) ": " n))]
                   {:answer (apply str (interpose "\n" lines))}))
           :reads [:final_transcript]
           :writes [:answer]}]
   [:final {:keys [:answer]}]])
```

Same shape as gpt-5.4's tree, but a distinct model-authored counter implementation: manual char-code case-folding via `keep`/`cond` (vs gpt-5.4's `re-seq` + `upper-case`), and zero-count suppression (`:when (pos? n)` — J/K/Q omitted from the answer, matching predict-rlm's published table).

**Iteration reasoning (verbatim):**

> The input is a single large base64 image plus a query asking for case-insensitive letter frequency counts of all visible text. The design: two independent vision LLM transcription passes (satisfying the structural verification requirement), a reconciliation LLM node that cross-checks both against the image, and a deterministic :code node that does the actual letter counting (counting via LLM is hallucination-prone; the query explicitly demands programmatic counting). I rejected a single-pass extraction since dense headers/footers reliably lose characters, and I rejected counting via LLM per the query's instruction.

## Recursive-Loop Behavior

Two iterations, clean:

1. **Iteration 1** (~33s) — designed and emitted the tree above. Phase 2 ran with zero errors: transcript1 (7.6s / 2,112 tok), transcript2 (9.1s / 2,093 tok), reconcile (6.7s / 2,975 tok), `:code` counter (5ms / 0 tok).
2. **Iteration 2** (~13.3s) — read `:answer` from sandbox vars and called `final!`, reasoning verbatim: *"All that remains is to read the produced :answer via get-var and finalize; re-emitting a tree would waste the successful work."* The iteration-2 code wrapped `final!` in a guard with an embedded single-pass fallback tree that never fired — defensive dead code, the only speculative tokens in the run.

```clojure
(let [ans (get-var :answer)]
  (if (and (string? ans) (pos? (count ans)))
    (final! {:answer ans})
    (emit-tree!   ;; fallback single-pass tree — never executed
      [:sequence
       [:llm {:instruction "Transcribe ALL visible text in this image exactly: logo text, header address/phone/fax, email, website URL, 'Page N' footers, body text, labels, fine print. Output ONLY the literal text."
              :reads [:image] :writes [:final_transcript]}]
       [:code {:fn (fn [{:keys [inputs]}] …same counter as above…)
               :reads [:final_transcript] :writes [:answer]}]
       [:final {:keys [:answer]}]])))
```

## Letter-by-Letter Comparison

| Letter | Fable 5 recursive | predict-rlm | gpt-5.4 | Fable Δ vs p-rlm |
|---|---:|---:|---:|---:|
| A | 110 | 110 | 110 | 0 |
| B | 14 | 14 | 14 | 0 |
| C | 77 | 77 | 77 | 0 |
| D | 55 | 55 | 55 | 0 |
| E | 144 | 144 | 144 | 0 |
| F | 33 | 33 | 33 | 0 |
| G | 12 | 12 | 12 | 0 |
| H | 45 | 45 | 45 | 0 |
| I | 120 | 120 | 120 | 0 |
| L | 50 | 50 | 50 | 0 |
| M | 23 | 23 | 24 | 0 |
| N | 106 | 106 | 106 | 0 |
| O | 96 | 96 | 96 | 0 |
| P | 52 | 52 | 52 | 0 |
| R | 101 | 101 | 101 | 0 |
| S | 73 | 73 | 73 | 0 |
| T | 155 | 155 | 156 | 0 |
| U | 33 | 33 | 33 | 0 |
| V | 6 | 6 | 6 | 0 |
| W | 16 | 16 | 16 | 0 |
| X | 1 | 1 | 1 | 0 |
| Y | 20 | 20 | 20 | 0 |
| Z | 1 | 1 | 1 | 0 |
| **TOTAL** | **1,343** | **1,343** | 1,345 | **0** |

The counts were independently recomputed from the stored `:final_transcript` with `(frequencies (re-seq #"[A-Za-z]" …))` — the model's hand-rolled counter is exactly correct.

## Findings

1. **Exact published-output parity across a different model family.** 23/23 letters and the identical 1,343 total vs predict-rlm — better than gpt-5.4's 21/23. The shared 411-letter shortfall vs ground truth appears in all three systems and is the vision-legibility ceiling of the source screenshot, not methodology.
2. **An honest anomaly: the two "independent" Haiku passes returned byte-identical 1,735-char transcripts, and the reconcile pass returned the same text verbatim** (all three completions exactly 399 tokens). Haiku's extraction is effectively deterministic on this image — the multi-pass structure executed correctly but contributed zero diversity. Passes 2–3 (~15.7s / ~5,068 tokens) bought confirmation of stability, nothing more. This determinism also explains the exact predict-rlm match.
3. **Recursive judgment quality was high:** iteration 2 correctly declined to re-emit, and explicitly reasoned about not wasting completed work. The cost of recursion on a clean run is one extra prime turn (~13.3s).
4. **Cost regression is real and prime-side:** 3.3× tokens and 2.6× wall clock vs gpt-5.4 terminal, dominated by Fable 5's larger/slower Phase-1 turns, not by Phase-2 execution (which was cheap on Haiku).

## Reproducibility

```bash
export OPENROUTER_API_KEY=sk-or-v1-...
clj -M:dev:test -e '
(require (quote [predict-rlm-comparison.tasks.image-analysis :as t]))
(require (quote [predict-rlm-comparison.run.recursive.fable-all :as f]))
(require (quote [predict-rlm-comparison.runner :as r]))
(r/start!) (r/run! (f/->fable t/task)) (r/stop!)'
```
