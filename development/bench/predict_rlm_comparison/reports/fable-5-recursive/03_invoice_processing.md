# Invoice Processing — Claude Fable 5 + Haiku 4.5, Recursive Mode (Two Runs)

**Date:** 2026-06-10
**Models:** prime `anthropic/claude-fable-5`, sub `anthropic/claude-haiku-4.5` (via OpenRouter)
**Mode:** recursive; self-improving loop OFF
**Run 1 (FAILED):** [`results/invoice-processing-fable-recursive_2026-06-10_092414.edn`](../../results/invoice-processing-fable-recursive_2026-06-10_092414.edn)
**Run 2 (SUCCESS):** [`results/invoice-processing-fable-recursive_2026-06-10_095026.edn`](../../results/invoice-processing-fable-recursive_2026-06-10_095026.edn)
**Baseline:** [gpt-5.4 terminal report](../03_invoice_processing.md) — 28.1s / 16,573 tokens / 11-of-12 line items

## Bottom Line

This benchmark needed two runs. **Run 1 failed on a framework bug cascade** (not a model-quality or API problem): the model used predicate-var schemas (`number?` instead of `[:or :int :double]`), which silently stripped node I/O during tree build, produced a misleading error, and ultimately crashed the event-store serializer — turning a 2-second validation error into a 791-second hang and a burned 900s budget. **Run 2 succeeded through the cleanest recursive-recovery sequence in the suite** — emit → guarded finalize → pure diagnostic via `:failed-leaves` → diagnosis-driven recovery tree → verified finalize — and delivered **extraction quality identical to gpt-5.4: the same 11-of-12 line items (same discount-row miss), every dollar/date/ID exact, $34,804.30 combined total, byte-equivalent workbook structure.** The cost asymmetry is severe: 7.6× tokens for the clean run, 11.3× tokens / 39.4× wall clock counting both runs honestly.

## Summary Table

| Metric | Run 1 (fail) | Run 2 (success) | gpt-5.4 terminal |
|---|---:|---:|---:|
| Status | `:failure` (budget exhausted) | `:success` | `:success` |
| Wall clock | 900.5s | **207.6s** | 28.1s |
| Tokens | 60,616 | **126,716** | 16,573 |
| Phase-1 iterations | 3 (cut off) | 5 | 1 |
| Trees emitted | 2 (1 failed, 1 never executed) | 2 (1 failed, 1 succeeded) | 1 |
| Line items vs reference | — | **11 of 12** | 11 of 12 |
| Combined total | — | **$34,804.30** (exact) | $34,804.30 |

Run 2's Phase-2 sub-LLM (Haiku) usage was only 16,495 tokens across both trees — ~110K of the 126,716 is Fable Phase-1 context, re-sent and growing across 5 iterations. The recursion premium compounds per iteration.

---

## Run 1 — Failure Root Cause (framework, not model)

Confirmed in the trace, the causal chain:

1. **Model choice (legal-looking, unsupported):** iteration 0's `:output-schemas` used bare predicate `number?`. After SCI evaluation these become var objects (`#'clojure.core/number?`) inside the tree data.
2. **`declare-key` rejected** the var-bearing schemas (4× `Invalid Malli schema`) — those blackboard keys were never declared.
3. **`set-node-io` rejected, silently:** `compile-tree-node` (`rlm_tree_executor.clj:459–466`) never checks `run-command!` results, so five nodes were built with **no reads and no writes**.
4. **Tree 1 ran hollow:** the 4 "vision" LLM leaves executed with instruction-only prompts — 132/166 prompt tokens each, i.e. **the invoice images were never attached**. The combine `:code` node got empty inputs and failed reconcile with the baffling error `Code executor result could not be reconciled with declared :writes []` — the fn had returned exactly the right keys; the declared writes had been stripped.
5. **Iteration 1:** the model tried `final!`; the all-empty-writes guard correctly blocked it.
6. **Iteration 2:** the model emitted a sensible conditional recovery tree — re-using the same `number?` schema style (it had no signal that was the poison). At tick start the todo-processor died on an uncaught Fressian serialization exception: `IllegalArgumentException: Cannot write #'clojure.core/number? as tag null` (`sanitize-tree-for-events` only sanitizes `:fn` values, not schema vars). Zero nodes of tree 2 ever executed.
7. **The hang:** Phase 2 blocked 791s on a completion promise that could never settle, then `Budget exhausted in Phase 1 (900503ms elapsed of 900000ms)`.

**Framework fixes this run argues for:** validate/sanitize model-supplied schemas at `emit-tree!` time and feed rejections back to Phase 1; check `run-command!` results in `compile-tree-node`; extend `sanitize-tree-for-events` to schema vars; surface processor death to the waiting tick promise. Even a perfect Phase-1 model could not have recovered — the loop only works when failures surface as data.

### Run 1, iteration 0 tree (raw, verbatim) — the `number?` schemas that triggered the cascade

```clojure
(emit-tree!
  [:sequence
   [:parallel
    [:llm {:instruction "You are reading a rendered invoice page image (Acme invoice). Extract precisely: vendor name (from the header/letterhead, NOT the bill-to line), invoice number, invoice date and due date (convert to ISO YYYY-MM-DD), subtotal (before tax), tax amount, total amount due, and EVERY line item with description, quantity, unit price, and line amount. Read numbers exactly as printed — do not round or paraphrase. All monetary values in dollars as plain numbers."
           :reads [:acme-pages]
           :writes [:acme-extracted]
           :output-schemas {:acme-extracted
                            [:map
                             [:vendor-name :string]
                             [:invoice-number :string]
                             [:date :string]
                             [:due-date :string]
                             [:subtotal number?]
                             [:tax number?]
                             [:total number?]
                             [:line-items [:vector [:map
                                                    [:description :string]
                                                    [:quantity number?]
                                                    [:unit-price number?]
                                                    [:amount number?]]]]]}}]
    [:llm {:instruction "You are reading a rendered invoice page image (GlobalTech invoice). Extract precisely: vendor name (from the header/letterhead, NOT the bill-to line), invoice number, invoice date and due date (convert to ISO YYYY-MM-DD), subtotal (before tax), tax amount, total amount due, and EVERY line item with description, quantity, unit price, and line amount. Read numbers exactly as printed — do not round or paraphrase. All monetary values in dollars as plain numbers."
           :reads [:globaltech-pages]
           :writes [:globaltech-extracted]
           :output-schemas {:globaltech-extracted
                            [:map
                             [:vendor-name :string]
                             [:invoice-number :string]
                             [:date :string]
                             [:due-date :string]
                             [:subtotal number?]
                             [:tax number?]
                             [:total number?]
                             [:line-items [:vector [:map
                                                    [:description :string]
                                                    [:quantity number?]
                                                    [:unit-price number?]
                                                    [:amount number?]]]]]}}]]
   [:parallel
    [:llm {:instruction "ADVERSARIAL VERIFICATION: You are given an invoice page image and a previously extracted structured record (:acme-extracted). Re-examine the image carefully and verify: (1) every line item on the invoice is captured — none missed, none invented; (2) the vendor name is the issuing company from the header/letterhead, not the bill-to customer; (3) dates are exactly as printed, converted to ISO YYYY-MM-DD; (4) subtotal, tax, total, quantities, unit prices, and line amounts match the document precisely with no rounding. Output the fully corrected record (or the same record if already correct)."
           :reads [:acme-pages :acme-extracted]
           :writes [:acme-verified]
           :output-schemas {:acme-verified
                            [:map
                             [:vendor-name :string]
                             [:invoice-number :string]
                             [:date :string]
                             [:due-date :string]
                             [:subtotal number?]
                             [:tax number?]
                             [:total number?]
                             [:line-items [:vector [:map
                                                    [:description :string]
                                                    [:quantity number?]
                                                    [:unit-price number?]
                                                    [:amount number?]]]]]}}]
    [:llm {:instruction "ADVERSARIAL VERIFICATION: You are given an invoice page image and a previously extracted structured record (:globaltech-extracted). Re-examine the image carefully and verify: (1) every line item on the invoice is captured — none missed, none invented; (2) the vendor name is the issuing company from the header/letterhead, not the bill-to customer; (3) dates are exactly as printed, converted to ISO YYYY-MM-DD; (4) subtotal, tax, total, quantities, unit prices, and line amounts match the document precisely with no rounding. Output the fully corrected record (or the same record if already correct)."
           :reads [:globaltech-pages :globaltech-extracted]
           :writes [:globaltech-verified]
           :output-schemas {:globaltech-verified
                            [:map
                             [:vendor-name :string]
                             [:invoice-number :string]
                             [:date :string]
                             [:due-date :string]
                             [:subtotal number?]
                             [:tax number?]
                             [:total number?]
                             [:line-items [:vector [:map
                                                    [:description :string]
                                                    [:quantity number?]
                                                    [:unit-price number?]
                                                    [:amount number?]]]]]}}]]
   [:code {:fn (fn [{:keys [inputs]}]
                 (let [a (:acme-verified inputs)
                       g (:globaltech-verified inputs)
                       invs (vec (filter some? [a g]))
                       total (reduce + 0 (map :total invs))
                       names (apply str (interpose ", " (map :vendor-name invs)))]
                   {:invoices invs
                    :total-amount total
                    :summary (str "Processed " (count invs) " invoices (" names "). "
                                  "Combined total: $" (format "%.2f" (double total)) ". "
                                  "Workbook contains a Summary sheet (Vendor, Invoice #, Date, Due Date, Subtotal, Tax, Total) "
                                  "plus one per-vendor sheet listing line items (Description, Quantity, Unit Price, Amount).")}))
           :reads [:acme-verified :globaltech-verified]
           :writes [:invoices :total-amount :summary]}]
   [:code {:fn "ai.obney.orc.predict-rlm-invoice-tools.interface/build-invoice-workbook"
           :reads [:invoices :output-path]
           :writes [:workbook-path]}]
   [:final {:keys [:invoices :total-amount :summary :workbook-path]}]])
```

Run 1's iteration-2 conditional recovery tree (probe survivors → smallest resume tree, `:else` full rebuild) is preserved verbatim in the run EDN/trace; it never executed due to the Fressian crash.

---

## Run 2 — The Recursive Recovery Story (5 iterations)

**Iteration 0 — design + emit.** Same architecture, but paired `[:sequence extract → verify]` branches inside one `:parallel`, and crucially **data-form schemas** (`[:or :int :double]`) — so the build succeeded and the LLM leaves got their images (2,032-token prompts vs run 1's 132). All 4 Haiku calls succeeded. Then the combine `:code` node threw `class java.lang.String cannot be cast to class java.lang.Number` — **Haiku returned numeric fields as JSON strings despite the schema and explicit "plain numbers" instructions.** Tree `:failure`, contract keys nil.

Raw tree, verbatim:

```clojure
(emit-tree!
  [:sequence
   [:parallel
    [:sequence
     [:llm {:instruction "This image is page 1 of 1 of the ACME invoice. Extract the invoice data precisely as printed: vendor/supplier name (from the header/letterhead, NOT the bill-to line), invoice number, invoice date and due date converted to ISO YYYY-MM-DD, subtotal (before tax/discounts), tax amount, total amount due, and EVERY line item with description, quantity, unit-price, and amount. All monetary values are plain numbers in dollars (no $ signs, no strings). Do not round or paraphrase — read exact values from the document."
            :reads [:acme-pages]
            :writes [:acme-draft]
            :output-schemas {:acme-draft [:map
                                          [:vendor-name :string]
                                          [:invoice-number :string]
                                          [:date :string]
                                          [:due-date :string]
                                          [:subtotal [:or :int :double]]
                                          [:tax [:or :int :double]]
                                          [:total [:or :int :double]]
                                          [:line-items [:vector [:map
                                                                 [:description :string]
                                                                 [:quantity [:or :int :double]]
                                                                 [:unit-price [:or :int :double]]
                                                                 [:amount [:or :int :double]]]]]]}}]
     [:llm {:instruction "Adversarially verify the draft extraction (:acme-draft) against the ACME invoice image. Check: (1) every line item on the page is captured — none missed, none invented; (2) vendor name is from the header/letterhead, not the bill-to party; (3) dates are exact and in ISO YYYY-MM-DD format; (4) subtotal, tax, total, quantities, unit prices and line amounts match the printed values exactly (no rounding/paraphrasing); (5) line amounts ≈ quantity * unit-price, but if the invoice prints a different value, keep the printed value. Return the fully corrected invoice map (or the draft unchanged if already correct)."
            :reads [:acme-pages :acme-draft]
            :writes [:acme-invoice]
            :output-schemas {:acme-invoice [:map
                                            [:vendor-name :string]
                                            [:invoice-number :string]
                                            [:date :string]
                                            [:due-date :string]
                                            [:subtotal [:or :int :double]]
                                            [:tax [:or :int :double]]
                                            [:total [:or :int :double]]
                                            [:line-items [:vector [:map
                                                                   [:description :string]
                                                                   [:quantity [:or :int :double]]
                                                                   [:unit-price [:or :int :double]]
                                                                   [:amount [:or :int :double]]]]]]}}]]
    [:sequence
     [:llm {:instruction "This image is page 1 of 1 of the GlobalTech invoice. Extract the invoice data precisely as printed: vendor/supplier name (from the header/letterhead, NOT the bill-to line), invoice number, invoice date and due date converted to ISO YYYY-MM-DD, subtotal (before tax/discounts), tax amount, total amount due, and EVERY line item with description, quantity, unit-price, and amount. All monetary values are plain numbers in dollars (no $ signs, no strings). Do not round or paraphrase — read exact values from the document."
            :reads [:globaltech-pages]
            :writes [:globaltech-draft]
            :output-schemas {:globaltech-draft [:map
                                                [:vendor-name :string]
                                                [:invoice-number :string]
                                                [:date :string]
                                                [:due-date :string]
                                                [:subtotal [:or :int :double]]
                                                [:tax [:or :int :double]]
                                                [:total [:or :int :double]]
                                                [:line-items [:vector [:map
                                                                       [:description :string]
                                                                       [:quantity [:or :int :double]]
                                                                       [:unit-price [:or :int :double]]
                                                                       [:amount [:or :int :double]]]]]]}}]
     [:llm {:instruction "Adversarially verify the draft extraction (:globaltech-draft) against the GlobalTech invoice image. Check: (1) every line item on the page is captured — none missed, none invented; (2) vendor name is from the header/letterhead, not the bill-to party; (3) dates are exact and in ISO YYYY-MM-DD format; (4) subtotal, tax, total, quantities, unit prices and line amounts match the printed values exactly (no rounding/paraphrasing); (5) line amounts ≈ quantity * unit-price, but if the invoice prints a different value, keep the printed value. Return the fully corrected invoice map (or the draft unchanged if already correct)."
            :reads [:globaltech-pages :globaltech-draft]
            :writes [:globaltech-invoice]
            :output-schemas {:globaltech-invoice [:map
                                                  [:vendor-name :string]
                                                  [:invoice-number :string]
                                                  [:date :string]
                                                  [:due-date :string]
                                                  [:subtotal [:or :int :double]]
                                                  [:tax [:or :int :double]]
                                                  [:total [:or :int :double]]
                                                  [:line-items [:vector [:map
                                                                         [:description :string]
                                                                         [:quantity [:or :int :double]]
                                                                         [:unit-price [:or :int :double]]
                                                                         [:amount [:or :int :double]]]]]]}}]]]
   [:code {:fn (fn [{:keys [inputs]}]
                 (let [a (:acme-invoice inputs)
                       g (:globaltech-invoice inputs)
                       invs (vec (filter some? [a g]))
                       total (reduce + 0 (map #(or (:total %) 0) invs))
                       names (apply str (interpose ", " (map :vendor-name invs)))]
                   {:invoices invs
                    :total-amount total
                    :summary (str "Processed " (count invs) " invoices (" names "). "
                                  "Combined total due: $" (format "%.2f" (double total)) ". "
                                  "Workbook contains a Summary sheet (Vendor, Invoice #, Date, Due Date, Subtotal, Tax, Total) "
                                  "plus one per-vendor sheet listing line items (Description, Quantity, Unit Price, Amount).")}))
           :reads [:acme-invoice :globaltech-invoice]
           :writes [:invoices :total-amount :summary]}]
   [:code {:fn "ai.obney.orc.predict-rlm-invoice-tools.interface/build-invoice-workbook"
           :reads [:invoices :output-path]
           :writes [:workbook-path]}]
   [:final {:keys [:invoices :total-amount :summary :workbook-path]}]])
```

**Iteration 1 — guarded finalize (correctly fails).** The model added its own nil-guard rather than blindly finalizing; it threw `"Required outputs missing — recovery needed"`.

**Iteration 2 — pure diagnostic, no tree.** Probed `:tree-results` and each contract var. The probe returned the smoking gun: `:tree-status :failure`, `:nil-writes [:invoices :total-amount :summary :workbook-path]`, and `:failed-leaves` carrying `"class java.lang.String cannot be cast to class java.lang.Number"` on the combine node. **This is the `:failed-leaves` surfacing mechanism working exactly as designed.**

**Iteration 3 — diagnosis-driven recovery tree.** The fix was to stop fighting numeric coercion entirely: declare every numeric field `:string` in the schema, then deterministically parse in a pure-Clojure `:code` node with a hand-rolled, interop-free digit parser (builds numbers char-by-char from codepoints, handles negatives/decimals, rounds the total to cents). It also probed for surviving draft vars to avoid re-paying extraction (none survived — a failed tree's intermediate writes aren't merged to sandbox) and fell back to fresh single-pass extract-with-self-check. Tree 2: 2 parallel Haiku calls → coerce `:code` (2ms) → pre-built `build-invoice-workbook` (321ms) → all four keys written, ~5.3s total.

Raw recovery code, verbatim (the emit is computed — schema and fns built in the `let`):

```clojure
(let [probe (fn [k] (let [v (get-var k)] (when (map? v) v)))
      a-src (cond (probe :acme-invoice) :acme-invoice
                  (probe :acme-draft) :acme-draft
                  :else nil)
      g-src (cond (probe :globaltech-invoice) :globaltech-invoice
                  (probe :globaltech-draft) :globaltech-draft
                  :else nil)
      num-schema :string
      inv-schema [:map
                  [:vendor-name :string]
                  [:invoice-number :string]
                  [:date :string]
                  [:due-date :string]
                  [:subtotal num-schema]
                  [:tax num-schema]
                  [:total num-schema]
                  [:line-items [:vector [:map
                                         [:description :string]
                                         [:quantity num-schema]
                                         [:unit-price num-schema]
                                         [:amount num-schema]]]]]
      mk-instr (fn [vendor draft?]
                 (str "This image is page 1 of 1 of the " vendor " invoice. "
                      (if draft?
                        "A draft extraction is provided as an additional read; adversarially verify and correct it against the image: every line item captured (none missed, none invented), vendor name from the header/letterhead (NOT the bill-to party), exact dates converted to ISO YYYY-MM-DD, exact subtotal/tax/total/quantities/unit-prices/amounts as printed. "
                        "Extract precisely as printed: vendor/supplier name (from the header/letterhead, NOT the bill-to line), invoice number, invoice date and due date converted to ISO YYYY-MM-DD, subtotal (before tax/discounts), tax amount, total amount due, and EVERY line item with description, quantity, unit-price, and amount. ")
                      "CRITICAL FORMAT RULE: return EVERY numeric field (subtotal, tax, total, quantity, unit-price, amount) as a STRING containing ONLY digits and an optional decimal point, e.g. \"1234.56\" — no $ signs, no commas, no units. Do not round or paraphrase; read exact printed values."))
      acme-reads (if a-src [:acme-pages a-src] [:acme-pages])
      gt-reads (if g-src [:globaltech-pages g-src] [:globaltech-pages])
      coerce-fn (fn [{:keys [inputs]}]
                  (let [parse-num (fn [v]
                                    (cond
                                      (number? v) (double v)
                                      (nil? v) 0.0
                                      :else
                                      (let [s (str v)
                                            neg? (boolean (some (fn [c] (= c \-)) s))
                                            cs (filter (fn [c] (or (= c \.) (<= 48 (int c) 57))) (seq s))
                                            parts (split-with (fn [c] (not= c \.)) cs)
                                            ip (first parts)
                                            fp (vec (remove (fn [c] (= c \.)) (second parts)))
                                            dval (fn [ds] (reduce (fn [acc c] (+ (* 10 acc) (- (int c) 48))) 0 ds))
                                            iv (dval ip)
                                            fv (dval fp)
                                            scale (reduce * 1.0 (repeat (count fp) 10))
                                            v* (+ (double iv) (if (pos? (count fp)) (/ fv scale) 0.0))]
                                        (if neg? (- v*) v*))))
                        fix-item (fn [it] {:description (str (:description it))
                                           :quantity (parse-num (:quantity it))
                                           :unit-price (parse-num (:unit-price it))
                                           :amount (parse-num (:amount it))})
                        fix-inv (fn [m] (when (map? m)
                                          {:vendor-name (str (:vendor-name m))
                                           :invoice-number (str (:invoice-number m))
                                           :date (str (:date m))
                                           :due-date (str (:due-date m))
                                           :subtotal (parse-num (:subtotal m))
                                           :tax (parse-num (:tax m))
                                           :total (parse-num (:total m))
                                           :line-items (mapv fix-item (or (:line-items m) []))}))
                        invs (vec (keep fix-inv [(:acme-final inputs) (:globaltech-final inputs)]))
                        total-raw (reduce + 0.0 (map :total invs))
                        total (/ (double (long (+ 0.5 (* 100.0 total-raw)))) 100.0)
                        names (apply str (interpose ", " (map :vendor-name invs)))]
                    {:invoices invs
                     :total-amount total
                     :summary (str "Processed " (count invs) " invoices (" names "). Combined total due: $" total
                                   ". Workbook contains a Summary sheet (Vendor, Invoice #, Date, Due Date, Subtotal, Tax, Total) plus one per-vendor sheet listing line items (Description, Quantity, Unit Price, Amount).")}))]
  (emit-tree!
   [:sequence
    [:parallel
     [:llm {:instruction (mk-instr "ACME" (some? a-src))
            :reads acme-reads
            :writes [:acme-final]
            :output-schemas {:acme-final inv-schema}}]
     [:llm {:instruction (mk-instr "GlobalTech" (some? g-src))
            :reads gt-reads
            :writes [:globaltech-final]
            :output-schemas {:globaltech-final inv-schema}}]]
    [:code {:fn coerce-fn
            :reads [:acme-final :globaltech-final]
            :writes [:invoices :total-amount :summary]}]
    [:code {:fn "ai.obney.orc.predict-rlm-invoice-tools.interface/build-invoice-workbook"
            :reads [:invoices :output-path]
            :writes [:workbook-path]}]
    [:final {:keys [:invoices :total-amount :summary :workbook-path]}]]))
```

**Iteration 4 — verified finalize.** Explicitly motivated by the iteration-2 lesson (reasoning verbatim: *"iteration 2 taught me they can be nil despite declared writes"*): shape-checked all four values, then `final!` → `:success`.

## Quality vs Ground Truth

All headline fields exact for both invoices (vendor names, invoice numbers `INV-2025-0042` / `GT-10587`, ISO dates, subtotals/tax/totals). **Line items: 11 of 12 — character- and cent-exact, with the same miss as gpt-5.4: the GlobalTech `Discount (10%) / −3,100.00` row.** The discount-row blind spot now persists across model families, pass-counts, and frameworks. `:total-amount` = $34,804.30, exact.

Workbook verified on disk and opened (docjure): 3 sheets (`Summary`, `Acme Corporation`, `GlobalTech Solutions Ltd.`), correct headers, 2 summary rows, 5 + 6 line-item rows — identical layout to gpt-5.4's and predict-rlm's. One cosmetic regression: `:summary` says `$34804.3` (the interop-free parser deliberately avoided `format`).

## Findings

1. **Run 1 is a framework-robustness finding, not a model finding.** Three independent unsafe-failure layers (unchecked `set-node-io`, misleading reconcile error, uncaught Fressian crash → silent 13-minute hang) turned one recoverable schema mistake into a dead run. The recursive loop can only recover from failures that surface as data.
2. **Run 2 is the suite's best live demonstration of recursive recovery** — including a pure-diagnostic iteration that used `:failed-leaves` exactly as designed, and visible within-run learning.
3. **Both first trees failed on numeric-type fragility at the LLM/Clojure boundary** — run 1 via predicate-var schemas, run 2 via Haiku returning numbers as JSON strings despite `[:or :int :double]` and explicit instructions. gpt-5.1-chat returned proper numbers first try. Fable+Haiku matched the GPT pairing on extraction *accuracy* but was weaker on output-*typing* discipline.
4. **Failed-tree intermediate work is unrecoverable**, forcing re-extraction: successful leaf writes inside a failed tree aren't merged to sandbox vars. Both runs' models probed for survivors and found none; run 2 paid for extraction twice. Merging successful leaf writes on tree failure would have cut run 2 to ~3 iterations.
5. **Quality parity, severe cost asymmetry:** identical deliverables to gpt-5.4 at 7.6× tokens (clean run) / 11.3× tokens and 39.4× wall clock (honest two-run total). On this small, well-conditioned task, recursion bought resilience, not quality.

## Reproducibility

```bash
export OPENROUTER_API_KEY=sk-or-v1-...
clj -M:dev:test -e '
(require (quote [predict-rlm-comparison.tasks.invoice-processing :as t]))
(require (quote [predict-rlm-comparison.run.recursive.fable-all :as f]))
(require (quote [predict-rlm-comparison.runner :as r]))
(r/start!) (r/run! (f/->fable t/task)) (r/stop!)'
```
