# Document Redaction — Claude Fable 5 + Haiku 4.5, Recursive Mode

**Date:** 2026-06-10
**Models:** prime `anthropic/claude-fable-5`, sub `anthropic/claude-haiku-4.5` (via OpenRouter)
**Mode:** recursive; self-improving loop OFF
**Run:** [`results/document-redaction-fable-recursive_2026-06-10_092238.edn`](../../results/document-redaction-fable-recursive_2026-06-10_092238.edn)
**Baselines:** [gpt-5.4 terminal report](../02_document_redaction.md) · predict-rlm published `sample/output/output.md`

## Bottom Line

Fable 5 independently designed the same two-pass adversarial architecture gpt-5.4 did — identify → deterministic apply → **adversarial review of the already-redacted pages** → merged re-apply on originals — with extra defensive engineering gpt-5.4 didn't add (explicit page-index maps, `[page text]` dedupe, █-contamination filter). Result: **93 redactions, 83/84 strict-PII recall (98.8%)** — a one-item regression vs gpt-5.4's 84/84, still well above predict-rlm's 75/84 (89%). The lone miss is the most contestable ground-truth item (`1st and 15th` pay-frequency phrase under the "ALL dates" reading). Precision is mildly worse: 2 clear false positives vs gpt-5.4's zero.

## Summary Table

| Dimension | predict-rlm published | gpt-5.4 terminal | **Fable 5 recursive** |
|---|---:|---:|---:|
| Total redactions | 89 | 92 | **93** |
| Strict-PII recall | 75/84 (89%) | 84/84 (100%) | **83/84 (98.8%)** |
| Clear false positives | — | 0 | **2** |
| Total tokens | 65,847 | 52,120 | **57,876** |
| Wall clock | 87s | 28.9s | **94.0s** |
| LM calls (main + sub) | 4 + 30 = 34 | 1 + 12 = 13 | **2 + 12 = 14** |
| Phase-1 iterations | — | 1 | 2 |

Per-page final counts: 15 / 15 / 19 / 16 / 20 / 8 (sum 93). Phase-2 LLM leaves ran 2.2–5.4s each at `:max-concurrency 3`; most of the 94s wall clock is the two Fable Phase-1 round trips.

## What the Model Designed (raw tree, verbatim)

Iteration 1's `emit-tree!`, verbatim including inline fns:

```clojure
(emit-tree!
  [:sequence
   ;; 1. Build indexed pages so each iteration carries its 0-indexed page number
   [:code {:fn (fn [{:keys [inputs]}]
                 (let [pages (:page-texts inputs)]
                   {:indexed-pages (vec (map-indexed (fn [i t] {:page i :text t}) pages))}))
           :reads [:page-texts]
           :writes [:indexed-pages]}]

   ;; 2. First-pass PII identification per page
   [:map-each {:from :indexed-pages :as :page-item :into :pass1-results :max-concurrency 3}
    [:llm {:instruction "You are given a map with :page (0-indexed page number) and :text (the full page text), plus redaction :criteria. Identify ALL text matching the criteria: person names (NOT company/org names), phone/fax numbers, email addresses, street/mailing addresses, government IDs (passport, driver's license, SIN, etc.), financial info (account numbers, routing numbers, card numbers), signature lines (the name as signed), and ALL dates in any format. Return :targets as a vector of maps, each with :page (copy the :page value from the input EXACTLY), :text (an EXACT verbatim substring of the page text — copy character-for-character including punctuation and spacing; do not paraphrase or normalize), :category (one of person_name, phone_number, address, email, government_id, financial_info, date, custom), and :reason (brief justification). Be exhaustive — every occurrence counts, including repeated names and repeated dates."
           :reads [:page-item :criteria]
           :writes [:targets]
           :output-schemas {:targets [:vector [:map [:page :int] [:text :string] [:category :string] [:reason :string]]]}}]]

   ;; 3. Flatten pass-1 targets
   [:code {:fn (fn [{:keys [inputs]}]
                 (let [results (:pass1-results inputs)]
                   {:targets-v1 (vec (mapcat :targets results))}))
           :reads [:pass1-results]
           :writes [:targets-v1]}]

   ;; 4. First apply (deterministic substring redaction)
   [:code {:fn "ai.obney.orc.predict-rlm-redaction-tools.interface/apply-redactions"
           :reads [:page-texts :targets-v1]
           :writes [:redacted-text-per-page :total-redactions :page-summaries :targets-applied :targets-missing]}]

   ;; 5. Build indexed redacted pages for adversarial second pass
   [:code {:fn (fn [{:keys [inputs]}]
                 (let [pages (:redacted-text-per-page inputs)]
                   {:indexed-redacted (vec (map-indexed (fn [i t] {:page i :text t}) pages))}))
           :reads [:redacted-text-per-page]
           :writes [:indexed-redacted]}]

   ;; 6. Adversarial second pass: find PII still visible after first redaction
   [:map-each {:from :indexed-redacted :as :page-item :into :pass2-results :max-concurrency 3}
    [:llm {:instruction "This page has ALREADY been partially redacted (█ blocks mark applied redactions). You are an adversarial reviewer: find any PII that is STILL VISIBLE and was MISSED. Apply the :criteria strictly: person names (not company names), phone/fax numbers, emails, addresses (including partial address lines, postal codes, city/province lines belonging to a personal address), government IDs, financial/account numbers, signature names, and ALL dates in any format (including date ranges, month-year forms, dates of birth). Return :targets as a vector of maps with :page (copy the input :page EXACTLY), :text (EXACT verbatim substring of the visible text, character-for-character — do NOT include any █ characters), :category, and :reason. If nothing was missed, return an empty vector."
           :reads [:page-item :criteria]
           :writes [:targets]
           :output-schemas {:targets [:vector [:map [:page :int] [:text :string] [:category :string] [:reason :string]]]}}]]

   ;; 7. Merge pass-1 + pass-2 targets, dedupe, drop any containing block chars
   [:code {:fn (fn [{:keys [inputs]}]
                 (let [v1 (:targets-v1 inputs)
                       v2 (vec (mapcat :targets (:pass2-results inputs)))
                       all (into (vec v1) v2)
                       clean (filterv (fn [t] (and (string? (:text t))
                                                   (pos? (count (:text t)))
                                                   (not (re-find #"█" (:text t)))))
                                      all)
                       deduped (vals (reduce (fn [m t] (assoc m [(:page t) (:text t)] t)) {} clean))]
                   {:all-targets (vec deduped)}))
           :reads [:targets-v1 :pass2-results]
           :writes [:all-targets]}]

   ;; 8. Final apply on the ORIGINAL page texts with the merged target set
   [:code {:fn "ai.obney.orc.predict-rlm-redaction-tools.interface/apply-redactions"
           :reads [:page-texts :all-targets]
           :writes [:redacted-text-per-page :total-redactions :page-summaries :targets-applied :targets-missing]}]

   [:final {:keys [:redacted-text-per-page :total-redactions :page-summaries :targets-applied :targets-missing]}]])
```

**Iteration reasoning (verbatim):**

> The page texts are already extracted (6 small pages, ~1KB each), so I'll work from :page-texts rather than the images. Design: (1) a :code node builds an indexed per-page collection so each iteration knows its 0-indexed :page; (2) :map-each + :llm identifies PII targets per page with a structured output schema; (3) :code flattens per-page target vectors; (4) the pre-built apply-redactions fn applies them; (5) an adversarial second pass maps over the redacted pages (remaining PII is still verbatim from the original) to catch misses; (6) :code merges + dedupes targets and apply-redactions runs once more on the originals to produce the final outputs. I rejected a single-LLM whole-document pass (less reliable :page attribution, no verification stage) and LLM string-splicing (the deterministic fn is exact). The second apply intentionally overwrites the first apply's blackboard writes with final values.

## Recursive-Loop Behavior

All 23 Phase-2 node-trace entries succeeded. Pipeline: pass 1 found 94 raw targets → apply #1 (86 applied, page counts [12 12 19 15 20 8]) → pass 2 found 7 more across 6 pages (3 pages correctly returned empty vectors) → merge/dedupe to 94 unique → apply #2 (93 applied, 1 benign "missing").

**Iteration 2** verified all five contract keys via `get-var`, explicitly considered and rejected a cleanup tree for the one `:targets-missing` entry (correctly — it was provably already covered, see below), and called `final!`:

```clojure
(let [redacted (get-var :redacted-text-per-page)
      total    (get-var :total-redactions)
      summaries (get-var :page-summaries)
      applied  (get-var :targets-applied)
      missing  (get-var :targets-missing)]
  (if (and redacted total summaries applied)
    (final! {:redacted-text-per-page redacted
             :total-redactions total
             :page-summaries summaries
             :targets-applied applied
             :targets-missing (or missing [])})
    (throw (ex-info "Expected outputs missing from sandbox"
                    {:have {:redacted (some? redacted)
                            :total (some? total)
                            :summaries (some? summaries)
                            :applied (some? applied)
                            :missing (some? missing)}}))))
```

## Quality vs Ground Truth (report 02 methodology, 84-item strict-PII inventory)

| Page | GT items | Caught | Missed |
|---|---:|---:|---|
| 0 | 13 | 13 | — (employer address caught **only by pass 2**) |
| 1 | 13 | 12 | `1st and 15th` (pay-frequency phrase, the most debatable GT item) |
| 2 | 19 | 19 | — (incl. all three reference date ranges predict-rlm missed) |
| 3 | 12 | 12 | — |
| 4 | 20 | 20 | — (incl. the recurrences predict-rlm missed) |
| 5 | 7 | 7 | — (incl. Business Number `712849301RC0001`) |
| **Total** | **84** | **83** | **1** |

**Over-redaction audit:** 2 clear false positives — `PNFS-2025-EMP` (a benefits-plan ID force-fit into the date category by pass 2) and `Pacific Northwest Financial Services, Inc.` on page 5 (the model's own `:reason` admits "not PII", and the criteria exclude org names; the same company name is left visible on pages 0 and 2). Plus ~6 debatable extras (salary on page 0 but not page 1 — inconsistent; city+postal; bank-branch location; the 4 asset-tag items gpt-5.4 also flagged).

## What the Adversarial Pass 2 Actually Added

- **1 real recall rescue:** the page-0 employer address (`1847 Harbour View Drive, Suite 400`) — pass 1 missed it. Without pass 2: 82/84 (97.6%); with: 83/84.
- **1 real leak detection:** `E. Thornbury-Watson` left visible on page 1 after apply #1, because the bare `"Margaret"` target redacted the prefix of `"Margaret E. Thornbury-Watson"` first (substring-apply order sensitivity). Pass 2 caught it; in apply #2 the full-name target happened to run first, so the final text is clean — the detection was design, the fix was luck-of-hash-ordering.
- **5 debatable/wrong additions** — pass 2's precision was 2/7. It rescued recall and contributed most of the over-redaction.

## Findings

1. **Architecture convergence across model families** — Fable 5 arrived at gpt-5.4's two-pass adversarial design independently, plus dedupe/█-filter hardening gpt-5.4 didn't write. The iteration-0 reasoning shows explicit alternative rejection and a deliberate text-over-images modality call.
2. **Small real recall regression, consistent with the cheaper sub-model:** 83/84 vs 84/84, with 2 clear FPs vs 0. The per-page identification ran on Haiku 4.5; gpt-5.4's run used gpt-5.1-chat.
3. **Recursive overhead is the wall-clock story:** Phase-2 execution is fast; 94.0s vs 28.9s terminal is almost entirely two prime round trips. Tokens stayed competitive (57,876 — between gpt-5.4's 52,120 and predict-rlm's 65,847).
4. **Tooling hardening surfaced:** `apply-redactions` should apply targets longest-first — the Margaret-prefix interaction is a deterministic failure mode the adversarial pass only probabilistically masks.

## Reproducibility

```bash
export OPENROUTER_API_KEY=sk-or-v1-...
clj -M:dev:test -e '
(require (quote [predict-rlm-comparison.tasks.document-redaction :as t]))
(require (quote [predict-rlm-comparison.run.recursive.fable-all :as f]))
(require (quote [predict-rlm-comparison.runner :as r]))
(r/start!) (r/run! (f/->fable t/task)) (r/stop!)'
```
