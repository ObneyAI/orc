# 31d: does searching families by their full description find the fitting family more often?

## The question
The merge judge sees the nearest existing domain families for a would-be mint. Today that search matches the situation against each family's **birth description** only, embedded with MiniLM. The proposal (DECISIONS.md, "Found after slice 30c") is to match against the family's **full description** on the ColBERT companion. The full description is the birth description plus the learned summary: the capability from birth, and every task that has landed on the family as a representative use. CV-1's convergence capture records those uses, so the learned text is what ORC really writes.

## Method
- **Retrieval only.** No LLM. The meaning signal is ranked alone; the graph signal is not modelled.
- **The four arms:**

  | Arm | Model | Text |
  |---|---|---|
  | A, today | MiniLM, `sentence-transformers/all-MiniLM-L6-v2`, cosine | birth description |
  | B | ColBERT companion, 464 query rows, 256-token passages, exact MaxSim | birth description |
  | C, proposed | ColBERT, as B | birth description and learned summary |
  | D | MiniLM | birth description and learned summary |

- **Building the texts.** Both are built with ORC's own functions:
  - the birth description with `domain-family-birth-description`
  - the learned summary with `assemble-summary` over the birth claims plus the landed tasks' signatures as representative uses
- **The metrics:**
  - the rank of the right family
  - top-1, top-3 and top-5 (the merge judge sees `merge-candidate-count`, 5)
  - mean reciprocal rank (MRR)
  - the worst rank

## Corpus 1: the RS-6 convergence corpus (8 domains, 3 paraphrases each)
- **Data.** Real classification records from the 2026-09-16 convergence sweep: the domain label, the verdict's domain reasoning and the birth shape.
- **Design.** Every ordering of the three paraphrases as birth, landed and query: 48 queries against 8 families.
- **The query text** is the signature plus its reasoning, as in production.

| Arm | Top-1 | Worst rank |
|---|---|---|
| A, today | 45 / 48 | 3 |
| B | 48 / 48 | 1 |
| C, proposed | 48 / 48 | 1 |
| D | 44 / 48 | 3 |

ColBERT fixes all three misses (game balance twice, legal once). The learned text adds nothing measurable here, because the paraphrases differ only in their instance and the birth task is already in the birth description.

## Corpus 2: the RS-7 traffic corpus (40 domains, 6 variants each, 238 accepted)
- **Data.** Variants are generated from hand-authored briefs. Each brief names a subject matter, material, output kind, instance space and the neighbouring domain the variant must not drift into. Several domains are close: legal issue detection, contract comparison, clause drafting, risk analysis and document analysis.
- **Design.** For each of 6 rotations, each family is born from one variant, two more land on it, and the other three are queries: 708 queries against 40 families.
- **The query text** is the task alone. The brief must not leak into the query.
- **The birth reasoning** is the brief's subject matter, material and output kind, as a stand-in for the verdict's reasoning. The thinner case runs without it.

With reasoning at birth:

| Arm | Top-1 | Top-3 | Top-5 | MRR | Worst |
|---|---|---|---|---|---|
| A, today | 650 (91.8%) | 694 | 700 (98.9%) | 0.948 | 19 |
| B | 687 (97.0%) | 704 | 707 | 0.983 | 6 |
| C, proposed | 693 (97.9%) | 705 | 706 (99.7%) | 0.987 | 6 |
| D | 650 | 694 | 700 | 0.948 | 19 |

C ranks the right family better than A on 57 queries and worse on 10. Against B it is better on 18 and worse on 14.

Without reasoning at birth (a thinner birth description):

| Arm | Top-1 | Top-3 | Top-5 | MRR | Worst |
|---|---|---|---|---|---|
| A, today | 639 (90.3%) | 686 | 695 (98.2%) | 0.937 | 31 |
| B | 673 (95.1%) | 702 | 703 | 0.971 | 9 |
| C, proposed | 689 (97.3%) | 708 (100%) | 708 (100%) | 0.985 | 3 |
| D | 636 | 686 | 695 | 0.934 | 31 |

C is better than A on 65 queries and worse on 13. Against B it is better on 31 and worse on 15.

## Reading
1. **ColBERT carries most of the gain.**
   - Top-1 rises from about 91% to about 96%.
   - The worst case falls from rank 19 or 31 to rank 6 or 9, so the right family almost always reaches the merge judge.
   - The cause is that a single MiniLM vector of a long description blurs it and is cut at 256 tokens, while ColBERT matches passage by passage.
2. **The learned text adds a further gain, largest when the birth description is thin.**
   - Without reasoning, every query's family is in the top 3.
   - With reasoning, the gain is small (6 more top-1s) and one query falls from the top 5 to rank 6.
3. **MiniLM cannot use the learned text:** D equals A.
4. **The merge judge's view improves.**
   - Today the right family is missing from the top 5 on 8 to 13 of 708 queries.
   - With the proposal it is missing on 0 to 2.

## Limits
- Corpus 2's variants are model-generated from briefs, and its birth reasoning is a stand-in.
- The graph signal, which is fused with meaning in production, is not modelled, and neither are production query reasonings.
- Real families accumulate more than two landings. Real claims also include worked patterns and outcomes, not only uses.

## Decision
Keep the switch (C). It is the user's stated intent: descriptions should find fitting families in different situations.
- **What changes in ORC:**
  - The family index becomes a late-interaction index over `[:description [:attributes :living-description :summary]]` of `learning:DomainFamily`, on the description model.
  - The nearest-family meaning signal becomes `:late-interaction`, with the 0.0 floor kept.
- **Disclosed in BEHAVIOR-PRESERVATION.md.**

## Reproduce
Run the two scripts beside this file from the ORC worktree with `OUT=<file> clojure -M:dev:test -i <script>`:
- `31d-family-search-measure-convergence.clj`
- `31d-family-search-measure-traffic.clj`

They read the corpora from `/Users/darylroberts/Desktop/Code/orc-convergence-arc/development/bench/`.
