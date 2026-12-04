# Handoff: library slices 11c and 18e (subgraph ranked by activation; rerankers annotate and exclude)

You are a fresh implementation agent in the **ontology library** (`ObneyAI/ontology`), a standalone Clojure library on Grain. The worktree is `/Users/darylroberts/Desktop/Code/ontology-sep-11c18e`, branch `slice/11c-18e-activation-subgraph-and-annotating-rerankers`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
Two additions the user decided.

**18e: rerankers annotate and exclude.** A host reranker (`ai.obney.ontology.reranker/Reranker`, set in the context under `:ontology/rerankers`, named by a search's `:rerank`) returns `{:status :ok :ranked [{:uri u :score s} ...]}` today, or `{:status :failed :message string}`.
- **Annotations:** each ranked entry may carry `:annotations`, any map. The library checks only that it is a map, and puts it on that result as `:rerank-annotations`, unchanged. Unranked candidates, and ranked entries without annotations, carry no `:rerank-annotations`.
- **Exclusion:** the answer may carry `:excluded`, a collection of URIs. Those candidates leave the results. An excluded URI that was not a candidate is ignored, as a ranked one is today.
- **Malformed answers fail the rerank,** with the existing failed-rerank behaviour: the search fails naming the reranker, or with `:on-signal-failure :partial` the fused order stands and the result says the rerank failed. A malformed answer is any of:
  - annotations that are not a map
  - `:excluded` that is not a collection of strings
  - a URI both ranked and excluded
- **Partial searches** carry annotations and exclusions too.

**11c: a subgraph may rank by activation.** `subgraph` gains optional `:rank :activation`, with the optional `:decay` and `:weights` of `expand` (same meaning, same defaults).
- **What it does:** the concepts within `:max-depth` are scored by spreading activation from the seeds, exactly as `expand` scores them, with no minimum activation and no result cap. They are ordered by activation, highest first, then by `[ontology-id uri]`, and cut at `:max-concepts`.
- **Result:** each concept carries `:score` (its activation) and `:depth` (the depth of its strongest route). `:truncated?` and the relationships among the kept concepts work as today.
- **Without `:rank`,** nothing changes: depth-first, with no `:score`.
- **Rejected as `incorrect`:** `:rank` other than `:activation`; `:decay` or `:weights` without `:rank :activation`; an invalid decay or weight, validated as `expand` validates them.

**The spec** (`specs/ontology.allium`, already tended; the ledger maps the new tests), verbatim:

```
    @invariant RerankerProtocol
        -- ... returns its order with a score for each, or reports
        -- that it failed. Each ranked candidate may carry annotations, a map
        -- the library returns on that result unchanged, so a reranker that
        -- judges, such as a decision model, keeps its verdicts. A reranker may
        -- also name candidates to exclude, and those leave the results.
        -- Candidates it neither ranks nor excludes keep their fused order after
        -- the ones it ranked; nothing is dropped unless the reranker excludes
        -- it. A failed rerank, including an answer of the wrong shape, fails
        -- the search unless partial results are chosen, ...

    @invariant TypedTraversal
        -- ... A subgraph may instead rank by spreading activation, as
        -- expansion scores it: the count then keeps the most strongly activated
        -- concepts, and each carries its activation.
```

## What exists (written by the orchestrator, do not edit)
`test/ai/obney/ontology/annotating_rerankers_and_activation_subgraph_test.clj`: 6 tests, all red today. Read it in full; it is the contract. The activation test's network is built so depth-first and activation ranking keep different concepts.

## Read first
- `src/ai/obney/ontology/core/operations.clj`: `search`'s reranking (`apply-rerank` and its answer validation), and `subgraph`, `spread` and `expand`.
- `src/ai/obney/ontology/core.clj`: `subgraph` validation; reuse `expand`'s option validation.
- `src/ai/obney/ontology/reranker.clj` and `src/ai/obney/ontology/interface.clj`: update the protocol and the `search` and `subgraph` docstrings.
- The schemas in `src/ai/obney/ontology/core/schemas.clj` for the subgraph request and result and the search result.
- `test/ai/obney/ontology/reranker_test.clj`, `reranker_more_test.clj`, `paths_and_subgraph_test.clj` and `traversal_test.clj`, which must stay green.
- `docs/usage.md`'s search-signals section and the traversal sentence: add both features in a sentence or two each.

## TDD
One test at a time, in the file's order; report each red to green. Never change the test; if an expectation looks wrong after tracing it, stop and report it.

## Environment and runs
- **Focused tests:** `clojure -M:test ai.obney.ontology.annotating-rerankers-and-activation-subgraph-test ai.obney.ontology.reranker-test ai.obney.ontology.reranker-more-test ai.obney.ontology.paths-and-subgraph-test ai.obney.ontology.traversal-test ai.obney.ontology.api-schemas-test`.
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `python3 scripts/check_obligations.py` (pass)
  - `allium check specs/ontology.allium`
- **Full suite:** run it once at the end.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`.
- **JVMs:** one at a time, and leave none running (check each Java process's cwd; only one whose cwd is this worktree is yours).

## Do NOT touch
`specs/ontology.allium`, `specs/test-coverage.json`, the orchestrator's test file, other repositories.

## Report back
1. Files changed.
2. Outputs: focused tests, lint, obligation check, `allium check`, the full suite.
3. Red to green per test, honestly.
4. Any spec divergence, classified.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.

**Generality (library slices).** Tests use a non-ORC fixture. No ORC vocabulary enters the library (P2).
