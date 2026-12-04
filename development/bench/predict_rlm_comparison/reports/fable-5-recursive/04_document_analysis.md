# Document Analysis — Claude Fable 5 + Haiku 4.5, Recursive Mode

**Date:** 2026-06-10
**Models:** prime `anthropic/claude-fable-5`, sub `anthropic/claude-haiku-4.5` (via OpenRouter)
**Mode:** recursive; self-improving loop OFF
**Run:** [`results/document-analysis-predict-rlm-fable-recursive_2026-06-10_094412.edn`](../../results/document-analysis-predict-rlm-fable-recursive_2026-06-10_094412.edn)
**Baselines:** [gpt-5.4 terminal report](../04_document_analysis.md) · predict-rlm published `sample/output/output.md`
**Source:** YYJ-2025 Parking Management RFP, 136 pages

## Bottom Line — this run is NOT a pass

**The run reports `:status :success`, but 2 of the 3 deliverables are nil.** `:report` and `:key-dates` came back empty; only `:key-entities` (21 entries, high quality) was delivered. By the recursive-mode plan's own fail condition ("any benchmark returns empty outputs"), this is a fail — and the more important finding is that **it failed silently through three stacked framework gaps**:

1. The markdown-report and key-dates `:llm` nodes both hit "nil outputs", were retried, exhausted retries still producing nil — and the node-trace recorded each as `:status :success` with a nil write. The report node's retry alone burned 156.9s (48% of total wall clock) and 7,070 completion tokens that were discarded as unparseable.
2. The framework **did detect the nils**: the `:tree-results` summary entry carried `:nil-writes [:report :key-dates]` plus per-key value previews (C-Loop-4, `compute-tree-result-summary`). But that signal is **pull-only** — it lives in `(get-var :tree-results)` and is never injected into the iteration history the model is actually shown. What the history showed (verified verbatim in the EDN) was `:error nil` and `:vars-created [:report :key-dates :key-entities]` — the R-5 history patch fills `:vars-created` from `:outputs-keys`, which is **key-presence-based and nil-blind** (`select-keys` keeps nil-valued keys). So the push channel actively asserted all three vars were available.
3. The static prompt does say to "ALSO trigger recovery when `:status :success` but `:nil-writes` is non-empty on the most-recent `:tree-results` entry" — but acting on it requires an explicit probe. Seeing a clean history, the model reasoned *"No nil-writes or failures were indicated"* (verbatim) and finalized without probing. It finalized the nils and the run closed `:success` (the all-empty `final!` guard passed because `:key-entities` was non-empty — the guard is all-or-nothing by design).

gpt-5.4 terminal lost only the final report (its dates + entities survived: 19 + 13). This run lost the report **and** the dates — strictly worse on deliverables, despite an arguably better-justified tree design. The failure is at the Haiku response→write-key parsing layer on long outputs (the 1,079-token entities list parsed; the 7,070-token markdown and the dates list nil'd), compounded by the observability gaps above.

## Summary Table

| Dimension | predict-rlm published | gpt-5.4 terminal | **Fable 5 recursive** |
|---|---:|---:|---:|
| Wall clock | ~4 min | 3.7 min | **5.4 min (325.1s)** |
| Total tokens | 194,072 | 614K | **207,806** |
| Key dates delivered | 12 | 19 | **0 (nil)** |
| Entities delivered | 4 tabled (+prose) | 13 | **21** |
| Report/summary | full | failed (context ceiling) | **nil** |
| Sub-call architecture | per-page | per-page map-each (136 calls) | **12 batched calls (~12 pages each)** |
| Phase-1 iterations | — | 1 | 2 |

## What the Model Designed (raw tree, verbatim)

The design itself was the best-justified of the suite: batch 136 pages into 12 groups with explicit `=== PAGE N ===` markers (11× fewer sub-calls than per-page, traceability preserved), `:map-each` at concurrency 4, aggregate, then **three split synthesis calls** — directly addressing the context-pressure failure mode that killed gpt-5.4's single synthesis node. Each synthesis prompt was only ~19.9K tokens, comfortably under any ceiling. The split-synthesis hypothesis was directionally right; the run died on a different failure mode (response parsing), not context.

```clojure
(emit-tree!
  [:sequence
   [:code {:fn (fn [{:keys [inputs]}]
                 (let [pages (get inputs :document-page-texts)
                       texts (mapv (fn [p]
                                     (if (string? p)
                                       p
                                       (or (:value p) (:preview p) (str p))))
                                   pages)
                       numbered (map-indexed
                                  (fn [i t] (str "=== PAGE " (inc i) " ===\n" t))
                                  texts)
                       batches (mapv (fn [grp] (apply str (interpose "\n\n" grp)))
                                     (partition-all 12 numbered))]
                   {:batches batches}))
           :reads [:document-page-texts]
           :writes [:batches]}]
   [:map-each {:from :batches :as :batch :into :batch-extracts :max-concurrency 4}
    [:llm {:instruction "You are analyzing a batch of pages from an RFP document (Victoria International Airport, Parking Management Services). Extract from THIS batch only: (1) every date/deadline mentioned with its exact name/purpose, time, and timezone if given; (2) every person, organization, or named role, with their role and any contact info (email, phone, address); (3) all financial information (fees, budgets, revenues, payment terms, bonding/insurance amounts, dollar figures); (4) key facts useful for an executive briefing (scope, requirements, evaluation criteria, contract terms). Quote dates and figures exactly as written. Cite page numbers (the === PAGE N === markers). Do NOT invent anything not present."
           :reads [:batch]
           :writes [:facts]}]]
   [:aggregate {:from :batch-extracts :writes [:all-facts]}]
   [:llm {:instruction "Using the extracted facts from all batches of the Victoria International Airport Parking Management Services RFP, write a comprehensive briefing report in markdown. Required sections: # Briefing Report title, ## Executive Summary, ## Key Dates and Timeline (use a table), ## Key Entities and Stakeholders, ## Financial Information, plus any other sections that aid clarity (e.g. Scope of Services, Submission Requirements, Evaluation Criteria, Contract Terms). Only include information actually present in the extracted facts; do not invent dates, names, or figures. Output the markdown report only."
          :reads [:all-facts]
          :writes [:report]}]
   [:llm {:instruction "From the extracted facts, produce a deduplicated list of key dates as structured data. Each entry: :name (descriptive, e.g. \"RFP Issue Date\", \"Submission Deadline\"), :date in strict ISO YYYY-MM-DD format, optional :time in 24-hour HH:MM, optional :timezone (e.g. \"PST\"). Only include dates actually present in the facts. Convert written dates (e.g. \"Monday, March 31th, 2025\") to ISO. Omit :time/:timezone keys when not specified."
          :reads [:all-facts]
          :writes [:key-dates]
          :output-schemas {:key-dates [:vector [:map
                                                [:name :string]
                                                [:date :string]
                                                [:time {:optional true} :string]
                                                [:timezone {:optional true} :string]]]}}]
   [:llm {:instruction "From the extracted facts, produce a deduplicated list of key entities (people, organizations, named roles) as structured data. Each entry: :name, optional :role (their function/title), optional :contact (email/phone/address if available). Only include entities actually present in the facts. Merge duplicate mentions of the same entity into one entry with the most complete info."
          :reads [:all-facts]
          :writes [:key-entities]
          :output-schemas {:key-entities [:vector [:map
                                                   [:name :string]
                                                   [:role {:optional true} :string]
                                                   [:contact {:optional true} :string]]]}}]
   [:final {:keys [:report :key-dates :key-entities]}]])
```

(Nice detail: the dates instruction pre-empts the document's own typo, "March 31th, 2025".)

**Iteration reasonings (verbatim):**

> **Iteration 0:** The input is 136 pages of pre-extracted RFP text — too large for one LLM call, so I'll emit a single tree: a :code node batches pages (with explicit page-number markers to preserve positional context) into ~12-page groups, :map-each runs a sub-LLM per batch extracting dates/entities/financials/summary facts in parallel, then aggregation feeds three synthesis LLM calls — one for the markdown report, and two with structured :output-schemas for :key-dates and :key-entities so they arrive as parsed Clojure data. I rejected per-page map-each (136 calls is wasteful for a coherent document) and a chunk-document approach (page boundaries with markers give better traceability).

> **Iteration 1:** The previous iteration's tree completed successfully and wrote :report, :key-dates, and :key-entities into the sandbox variables. No nil-writes or failures were indicated, so the correct next step is simply to finalize using get-var to read the prior tree's outputs. Re-emitting any tree would waste the already-completed sub-LLM work.

Iteration 1 code: `(final! {:report (get-var :report) :key-dates (get-var :key-dates) :key-entities (get-var :key-entities)})` — finalizing two nils it had no signal about.

## The Extraction Layer Worked; Synthesis Parsing Is Where It Died

All 12 batch extractions succeeded (2.4K–8.7K chars of facts each). The intermediate `:all-facts` contained **23 distinct explicit dates** — broader raw coverage than predict-rlm's published 12 — **including both halves of the proposal-validity discrepancy** (batch 1: "sixty (60) days following the closing date (Page 16)"; batch 2: "ninety (90) days from closing date (PAGE 29)" — both verified against the source text). None of it reached a deliverable, and unlike gpt-5.4's tree, this design had no adversarial-review stage that would have flagged the contradiction even if synthesis had parsed.

## Quality of the Surviving Output (`:key-entities`, 21 entries)

Strong: includes genuinely obscure correct finds (T. Albert from a map title block; the WestJet/Air Canada 78% seat-capacity figure; per-role staffing-hour requirements; 4 First Nations + W̱SÁNEĆ; the Canadian Transportation Agency). **Hallucination spot-check: 7/8 exact pass, 1 misattribution** — a real, verbatim phone number (`250-356-4439 or 1-800-465-2422`) attached to VAA's entry but sourced from the Gross-Revenue/ETF payment section, not VAA's general contact block. No fabricated names, dates, or figures. Gaps vs prior runs: WorkSafeBC, the Crown/Transport Canada, and the equipment vendors (SKIDATA, FLOWBIRD, Hesion, Precise Parklink) are missing.

## Findings

1. **Silent-failure stack-up is the most important framework finding of the whole sweep.** The retry that fired was dscloj-level (`execute-llm-leaf`, default `:max-retries 1` → 2 attempts, retries on `outputs-have-nil?`); on exhaustion it returns `:status :success` by explicit design (executor.clj:989 — "Success (or retries exhausted with nil outputs)"). Because the leaf reports success, the **node-level `:retry {:max-attempts 3}` attached to the tree never fires**, the `:failed-leaves` recovery path never triggers (nothing threw), and the nil-write signal that WAS computed (`:nil-writes` in `:tree-results`) stays on a pull-only channel while the push channel (`:vars-created` in iteration history) asserts the keys exist. A nil-write should be as loud as a thrown leaf.
2. **The model did the right thing given the wrong signal.** Iteration-2 behavior was exactly the intended recursive pattern — inspect, don't re-emit, finalize. Had `:nil-writes` been surfaced in the iteration history (not just in `(get-var :tree-results)`), this same model would almost certainly have emitted a synthesis-recovery tree — that is precisely what it did in invoice run 2 when a thrown guard forced it to probe `:tree-results`.
3. **The parse failure mechanism is confirmed; the exact malformation is not recoverable.** dscloj's `parse-output` extracts each field between `[[ ## field-name ## ]]` markers; no marker → nil. The report node's two attempts took 82.1s + 74.8s and returned real content (usage records 19,892 prompt / 7,070 completion tokens) that contained no extractable `report` field. Suggestive detail: the model's own node instruction ends *"Output the markdown report only."* — directly contradicting the marker format dscloj's prompt scaffolding requests, an instruction Haiku may have followed literally. The key-dates attempts were short (~5.7s each). This cannot be confirmed post-hoc because **the raw sub-LLM response is not captured anywhere in the 15MB trace** (verified: no response/completion-text/finish-reason fields exist) — a trace gap worth closing.
4. **Token posture was excellent, wall clock poor:** 207,806 tokens (~3× cheaper than gpt-5.4 terminal's 614K, near predict-rlm's 194K) but 325.1s — with 157s spent on a single doomed retry.

**Recommended follow-ups:** (a) treat retry-exhausted nil-writes as node `:failure`/`:partial` so the node-level `:retry` and `:failed-leaves` paths trigger; (b) push `:nil-writes` into the iteration history entry (it is already computed in the `:tree-results` summary — the gap is that the history's `:vars-created` is presence-based and nil-blind, so the model's default channel says the data exists); (c) capture raw sub-LLM responses on nil-parse in the trace (currently unrecoverable).

---

## POSTSCRIPT (2026-06-10, post-repair rerun) — all three follow-ups shipped; rerun PASSES

All three recommended follow-ups (plus surviving-vars merge and a tree-outcome push channel into iteration history) were implemented the same day. Rerun: [`results/document-analysis-predict-rlm-fable-recursive_2026-06-10_140057.edn`](../../results/document-analysis-predict-rlm-fable-recursive_2026-06-10_140057.edn) — **`:success` with ALL THREE deliverables populated**: full markdown `:report`, **34 `:key-dates`** (vs predict-rlm's published 12 and gpt-5.4's 19), 18 `:key-entities`. 453.2s / 315,604 tokens / 3 Phase-1 iterations.

**What the repaired loop did (from the run's trace):**

1. Tree 1 (14-batch map-each → 3 synthesis nodes): three batch leaves returned responses that failed marker parsing. **Two recovered via the now-active node-level `:retry`** (attempt 2 parsed). Batch 9 (pages ~91-100, the financial sections) exhausted all 3 attempts → honest leaf `:failure` → tree **`:partial`** (previously: silent `:success` with nils).
2. Iteration 2 read the pushed outcome, identified the failed batch, **recovered the failed leaf's verbatim raw text via `(node-output "cd6fdafc-…")`**, concatenated it with the 13 surviving `:batch-notes` (the surviving-vars merge), stored `:full-notes`, and emitted a synthesis-only resume tree. Its verbatim reasoning: *"The raw text of the failed leaf is fully recoverable via (node-output ...), and all 13 other batch notes survive in :batch-notes... I rejected re-emitting the full extraction tree (wasteful) and rejected finalizing as-is (financial pages are core to the required Financial Information section)."*
3. Tree 2 succeeded; iteration 3 verified the previews (34 dates, 18 entities, well-formed report) and finalized.

**Root cause of the parse failures, now confirmed with the captured raw response:** the failed leaf's raw output is a complete, high-quality 7,511-char structured-notes document that ends with `[[ ## completed ## ]]` but **never opens with the `[[ ## notes ## ]]` field marker** — Haiku 4.5 half-follows the dscloj marker scaffolding when instructed to produce a document directly, omitting the opening field marker while keeping the closing one. This also explains the original run's `:report` and `:key-dates` nils. Evidence-driven follow-up to consider: a dscloj lenient fallback for single-output modules (no opening marker found + exactly one declared output → treat the whole response, minus the completion marker, as that field's value) — that would have made all three of this run's parse failures non-events.

```bash
export OPENROUTER_API_KEY=sk-or-v1-...
clj -M:dev:test -e '
(require (quote [predict-rlm-comparison.tasks.document-analysis :as t]))
(require (quote [predict-rlm-comparison.run.recursive.fable-all :as f]))
(require (quote [predict-rlm-comparison.runner :as r]))
(r/start!) (r/run! (f/->fable t/task)) (r/stop!)'
```
