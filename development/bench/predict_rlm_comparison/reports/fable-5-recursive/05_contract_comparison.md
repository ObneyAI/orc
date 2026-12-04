# Contract Comparison — Claude Fable 5 + Haiku 4.5, Recursive Mode

**Date:** 2026-06-10
**Models:** prime `anthropic/claude-fable-5`, sub `anthropic/claude-haiku-4.5` (via OpenRouter)
**Mode:** recursive; self-improving loop OFF. **Input mode: TEXT (PDFBox)** — same as the gpt-5.4 terminal run; only predict-rlm's published run used vision.
**Run:** [`results/contract-comparison-predict-rlm-fable-recursive_2026-06-10_093914.edn`](../../results/contract-comparison-predict-rlm-fable-recursive_2026-06-10_093914.edn)
**Baselines:** [gpt-5.4 terminal report](../05_contract_comparison.md) · predict-rlm published `sample/output/output.md`

## Bottom Line

The deepest-grounded output of the three systems: **zero hallucinated sections or clauses across 7 spot-checks, with multiple verbatim clause quotes confirmed character-for-character** against the source texts. Fable found the Domestic Content headline (split into two findings with table/grid-level detail), the Prescribed Forms change with exact section cites, the Existing Building "sole and absolute discretion" expansion quoted verbatim, the Emergency Data Sharing clause, plus 2 net-new findings gpt-5.4 didn't surface. It produced **25 section-diffs (exhaustive, predict-rlm-grade coverage) vs gpt-5.4's 8 (material-only)** — at a real cost: 297.6s / 172,635 tokens vs gpt-5.4 terminal's 50s / 94,258 in the same text mode. One genuine miss: the second instance of the OPA-discretion expansion (Project Eligibility clause (c)).

Striking framing: Fable+Haiku in text mode landed almost exactly on predict-rlm's published *vision-mode* numbers (297.6s vs ~330s; 172,635 vs 173,057 tokens) while delivering both predict-rlm-style exhaustive coverage and gpt-5.4-style explicit key-differences.

## Summary Table

| Dimension | predict-rlm published | gpt-5.4 terminal | **Fable 5 recursive** |
|---|---:|---:|---:|
| Input mode | vision, per-page (80 sub-calls) | text (PDFBox) | **text (PDFBox)** |
| Wall clock | ~5.5 min | 50s | **297.6s** |
| Total tokens | 173,057 | 94,258 | **172,635** |
| Sub-LM calls | 80 | ~5 | **5 (Haiku)** |
| Section coverage | 15 sections + 5 appendices | 8 diffs (material-only) | **25 diffs (3 major / 6 minor / 16 identical)** |
| Key differences | headline | 4 | **7** |
| Hallucinations (spot-checked) | — | 0 | **0 (7 checks, verbatim quotes verified)** |
| Final synthesis | — | `:code` (deterministic) | **`:llm`** (worked, but +20K tokens / +64.5s) |

Token attribution (from trace): Haiku sub-LM = 138,505 (80.2%) — outlines 17.5K + 15.7K (parallel), comparison 40.7K, adversarial verification 44.4K, report writer 20.2K; Fable prime (2 Phase-1 calls) ≈ 34,130 (19.8%).

## What the Model Designed (raw tree, verbatim)

```clojure
(emit-tree!
  [:sequence
   [:code {:fn (fn [{:keys [inputs]}]
                 (let [a (:contract-a-pages inputs)
                       b (:contract-b-pages inputs)
                       join (fn [pages]
                              (apply str
                                (map-indexed
                                  (fn [i p] (str "\n\n===== PAGE " (inc i) " =====\n" p))
                                  pages)))]
                   {:doc-a-text (join a)
                    :doc-b-text (join b)}))
           :reads [:contract-a-pages :contract-b-pages]
           :writes [:doc-a-text :doc-b-text]}]
   [:parallel
    [:llm {:instruction "This is the full text of Contract A (FEED-IN TARIFF MICROFIT CONTRACT Version 2.0). Survey its COMPLETE structure from first page to last. Produce :outline-a as a vector of maps, one per distinct section/part/appendix (e.g. 'Part 1 – Contract Details', 'Section 1 ...', 'Appendix A', etc.), each with :section-name (string, exact heading), :pages (string, page range where it appears), and :gist (string, 2-4 sentence summary of key terms, obligations, dates, pricing, liability in that section). Do not skip later sections or appendices."
           :reads [:doc-a-text]
           :writes [:outline-a]
           :output-schemas {:outline-a [:vector [:map [:section-name :string] [:pages :string] [:gist :string]]]}}]
    [:llm {:instruction "This is the full text of Contract B (FEED-IN TARIFF MICROFIT CONTRACT Version 3.1.1). Survey its COMPLETE structure from first page to last. Produce :outline-b as a vector of maps, one per distinct section/part/appendix (e.g. 'Part 1 – Contract Details', 'Section 1 ...', 'Appendix A', etc.), each with :section-name (string, exact heading), :pages (string, page range where it appears), and :gist (string, 2-4 sentence summary of key terms, obligations, dates, pricing, liability in that section). Do not skip later sections or appendices."
           :reads [:doc-b-text]
           :writes [:outline-b]
           :output-schemas {:outline-b [:vector [:map [:section-name :string] [:pages :string] [:gist :string]]]}}]]
   [:llm {:instruction "You are comparing two versions of the same contract: Contract A is microFIT Contract Version 2.0, Contract B is Version 3.1.1. You have both full texts and both structural outlines. Align corresponding sections across the two documents (by heading/topic, not page number). For EVERY aligned section pair, and for every section that exists in only one document (mark the other side's text as 'NOT PRESENT in this version'), produce an entry in :section-diffs: :section-name (string), :document-a-text (string: the key text or a faithful summary of that section in A), :document-b-text (same for B), :difference-summary (string: precisely what changed; if functionally equivalent say so), :significance (exactly one of 'major', 'minor', 'identical'; 'major' ONLY for changes to terms, dates, obligations, pricing, definitions affecting rights, or liability; 'minor' for wording/formatting/renumbering; 'identical' for functional equivalence). Also produce :key-differences: a vector of maps with :area (e.g. 'pricing', 'liability', 'term/duration', 'termination', 'definitions'), :description (specific change, traceable to the texts), :impact (practical impact on the parties). Only report differences actually present in the texts."
          :reads [:doc-a-text :doc-b-text :outline-a :outline-b]
          :writes [:section-diffs-draft :key-differences-draft]
          :output-schemas {:section-diffs-draft [:vector [:map [:section-name :string] [:document-a-text :string] [:document-b-text :string] [:difference-summary :string] [:significance :string]]]
                           :key-differences-draft [:vector [:map [:area :string] [:description :string] [:impact :string]]]}}]
   [:llm {:instruction "ADVERSARIAL VERIFICATION. You have both full contract texts (A = microFIT v2.0, B = v3.1.1) and a draft comparison (:section-diffs-draft, :key-differences-draft). Re-examine critically: (1) Does the draft cover the FULL structure of BOTH documents, including late sections, exhibits, and appendices — or only the early sections? Add any missed section entries. (2) Are there sections present in one version but absent in the other (additions/removals) that the draft missed? Add them, marking the absent side as 'NOT PRESENT in this version'. (3) Is each :significance accurate? Downgrade over-called 'major' entries that are mere wording/renumbering to 'minor', and upgrade any under-called entries that actually change terms, dates, obligations, pricing, or liability to 'major'. (4) Remove any claimed difference not traceable to the actual texts. Output the corrected, COMPLETE :section-diffs and :key-differences (same schemas as the drafts; :significance exactly one of 'major','minor','identical')."
          :reads [:doc-a-text :doc-b-text :section-diffs-draft :key-differences-draft]
          :writes [:section-diffs :key-differences]
          :output-schemas {:section-diffs [:vector [:map [:section-name :string] [:document-a-text :string] [:document-b-text :string] [:difference-summary :string] [:significance :string]]]
                           :key-differences [:vector [:map [:area :string] [:description :string] [:impact :string]]]}}]
   [:llm {:instruction "Write the final deliverables from the verified comparison data of microFIT Contract Version 2.0 (Document A) vs Version 3.1.1 (Document B). Produce :report — a complete markdown report with exactly these top-level sections: '# Contract Comparison Report' then '## Document Survey' (describe both documents' structure, version, page counts: A has 23 pages, B has 22 pages), '## Section Comparison' (a markdown table or per-section subsections covering every entry in :section-diffs with its significance), '## Key Differences' (each :key-differences entry with area, description, impact), and '## Executive Summary' (the most consequential changes between versions). Also produce :summary — a concise executive summary paragraph (string, 4-8 sentences) of the most important differences, focusing on changed terms, obligations, pricing, and structural additions/removals."
          :reads [:section-diffs :key-differences :outline-a :outline-b]
          :writes [:report :summary]}]
   [:final {:keys [:report :section-diffs :key-differences :summary]}]])
```

**Iteration reasoning (verbatim):**

> The two contracts are modest text vectors (~40KB each), so I'll concatenate pages into full document texts with a :code node (with page markers for traceability), then run two parallel :llm extractions to get each document's structured section outline. A single comparison :llm reading both full texts plus the outlines produces structured :section-diffs and :key-differences (with output-schemas so downstream gets parsed data), followed by an adversarial verification :llm that re-reads both full texts to catch missed sections/misclassified significance, and a final report/summary :llm. I rejected per-page map-each chunking because sections span pages and the docs fit comfortably in single calls.

Same skeleton as gpt-5.4 (concat → parallel surveys → compare → adversarial verify) with **one deliberate divergence: the final synthesis is an `:llm`, not `:code`.** Report 05 flagged code-synthesis as the gpt-5.4 run's key reliability/cost insight; Fable — designing from the same instruction — spent a 6th LLM call (20,163 tokens / 64.5s) writing the markdown instead. It worked and reads richer, but it's strictly more expensive. The lesson didn't transfer because nothing carries it: this is precisely the evidence the self-improving loop's pattern injection is meant to provide (OFF for this sweep by design).

## Recursive-Loop Behavior

Textbook: iteration 0 emitted one tree, it succeeded, `:vars-created [:report :key-differences :summary :section-diffs]`; iteration 1 inspected the summary, saw all four keys and no `:failed-leaves`, explicitly considered and rejected a re-verification tree (*"the tree already included an adversarial verification node"*), and called `final!`. The recursive tax on the happy path: ~6.7K prime tokens and a few seconds.

## Output Evaluation

`:outputs` = 29,016-char `:report` (correct page counts 23/22), `:summary`, **25 `:section-diffs`** (3 major / 6 minor / 16 identical), **7 `:key-differences`**:

| # | Key difference | vs gpt-5.4 |
|---|---|---|
| 1 | Domestic Content warranty removal (§4.4.4, quoted verbatim) | found (richer detail) |
| 2 | Appendix C domestic-content compliance framework elimination (all 3 grids, §1.1–1.7) | found (gpt-5.4 folded into one finding) |
| 3 | Existing Building definition + OPA "sole and absolute discretion" expansion | **partial** — found this instance; missed the Project Eligibility clause (c) instance (contract_v3.txt:582) |
| 4 | Prescribed Form requirements (§5.1.2, 7.2, 8.1, 9 + "without notice to the Supplier" definition) | found (more cites) |
| 5 | Emergency services data disclosure (§6.5, quoted verbatim) | found |
| 6 | Domestic content removed from §6.5 disclosure list | **net-new** |
| 7 | Appendix A definitions expansion (Prescribed Form, Website; Domestic Content Level removed) | **net-new** |

**Spot-checks (7):** 5 verified verbatim character-for-character against `contract_v2.txt`/`contract_v3.txt`; 2 cosmetic narration imprecisions inside "identical"/"minor" rows (a Retail Settlement Code reference and the OPA contact email described as version-specific when both versions contain them — the significance classifications absorbed both, so no false difference was asserted). Zero hallucinated sections or clauses.

## Performance — honest decomposition of the regression vs gpt-5.4 terminal

Both ORC runs were text mode, so the 6× wall / 1.8× tokens decomposes as:

1. **Sub-model latency, the dominant factor (~190s):** the serial chain comparison (72.0s) → verification (77.9s) → synthesis (64.5s) on Haiku generating very long structured outputs (32,774 completion tokens total) vs gpt-5.1-chat's terser ~50s for the whole tree.
2. **`:llm` synthesis instead of `:code`:** +20,163 tokens / +64.5s.
3. **Exhaustiveness:** 25 section-diffs with per-side text summaries vs 8 — Fable's run sits at predict-rlm's coverage point, not gpt-5.4's material-changes-only point.
4. **Recursive + prime overhead:** ~34,130 tokens across 2 Phase-1 calls vs gpt-5.4's single design call.

## Findings

1. **Citation density and grounding are the standout quality win** — exact clause quotes, per-usage section cites, zero hallucinations. The adversarial-verification node's "remove anything not traceable" instruction demonstrably did work.
2. **Coverage is a superset of gpt-5.4's findings with one real miss** (the second OPA-discretion instance). Fable found the pattern but only one of its two instances.
3. **The code-synthesis meta-insight didn't transfer across models** — an argument for pattern injection, not against the model.
4. **A repeatable verification-prompt improvement surfaced:** "any 'adds/specifies' language must be absent from the other version" would close the wrong-attribution class of cosmetic errors.

## Reproducibility

```bash
export OPENROUTER_API_KEY=sk-or-v1-...
clj -M:dev:test -e '
(require (quote [predict-rlm-comparison.tasks.contract-comparison :as t]))
(require (quote [predict-rlm-comparison.run.recursive.fable-all :as f]))
(require (quote [predict-rlm-comparison.runner :as r]))
(r/start!) (r/run! (f/->fable t/task)) (r/stop!)'
```
