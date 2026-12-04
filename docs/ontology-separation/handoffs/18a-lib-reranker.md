# Handoff: lib slice 18a (the Reranker protocol)

You are a fresh implementation agent in the **ontology library** repository: a general Clojure library for building, keeping and searching knowledge graphs on Grain. This brief is self-contained.

## Goal
Hosts can rerank a search's fused candidates with a reranker they supply. Every call reports a status, and a failure is loud unless partial results are chosen. ORC will plug its LLM reranker and its domain penalty into this, and a ColBERT reranker will follow in a companion. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant RerankerProtocol
        -- A host may rerank a search's fused candidates with a reranker it
        -- supplies. The reranker sees the query and the top candidates, up to a
        -- stated depth, and returns its order with a score for each, or reports
        -- that it failed. Candidates it leaves out keep their fused order after
        -- the ones it ranked; nothing is dropped. A failed rerank fails the
        -- search unless partial results are chosen, in which case the fused
        -- order stands and the result says the rerank failed.

    @invariant SignalSelection
        -- A search uses any subset of its signals, graph, lexical, embedding and
        -- late-interaction, and fuses two or more by weighted reciprocal rank
        -- fusion; one signal alone ranks by that signal. With no subset named, a
        -- search uses every signal its request and configuration can serve, as
        -- before. A named signal that cannot be served, because its input is
        -- missing or its provider is not configured, is rejected naming it.
        -- Fusion is also offered alone, over any ranked lists, and so are BM25
        -- scoring and vector similarity, so applications combine signals the
        -- same way the library does.

    @invariant SignalFailureIsLoud
        -- A signal that fails while a search runs fails the search, naming the
        -- signal and the cause. A caller that chooses partial results receives
        -- the ranking of the signals that succeeded together with a status for
        -- every signal, so the gap is visible.
```

## What exists
- **`o/search`** `[ctx ontology-id request]` takes a closed request map (`:query-text`, `:signals`, `:on-signal-failure`, `:limit`, `:weights` and others) and returns ranked concept records.
  - With `:on-signal-failure :partial` it returns `{:results [...] :signals {signal {:status :ok|:failed :message}}}`.
  - A signal failure otherwise returns a fault anomaly naming the signal.
  - Read the docstring of `search` in `src/ai/obney/ontology/interface.clj`, and the implementation in `core/operations.clj` (signal selection, fusion, the partial-result shape) and `core/schemas.clj` (the search request schema).
- **The Embedder protocol** (`src/ai/obney/ontology/embedder.clj`) and the context-defined indexes (`:ontology/indexes`) are the pattern to follow for a host-supplied capability defined in the context.
- **The orchestrator's tests:** `test/ai/obney/ontology/reranker_test.clj`, **red now**, because `ai.obney.ontology.reranker` does not exist. They are mapped in the coverage ledger.

## Design you must follow
1. **New namespace `ai.obney.ontology.reranker`** with the protocol `Reranker`:
   - `(reranker-id [this])`: a string naming the reranker.
   - `(rerank [this query candidates])`: `candidates` is a vector of the search's records, in fused order. It returns `{:status :ok :ranked [{:uri u :score s} ...]}`, or `{:status :failed :message "..."}`. It may throw.
2. **The host defines rerankers in the context** as `:ontology/rerankers {id reranker}`, mirroring `:ontology/indexes`.
3. **New search request keys:**
   - `:rerank`: the id of a context reranker.
   - `:rerank-depth`: a positive integer, default 20. It is valid only with `:rerank`.
   - An undefined reranker, a nonpositive depth, or a depth without `:rerank` returns incorrect, naming the problem.
4. **After fusion,** the top `:rerank-depth` candidates go to the reranker with the request's `:query-text`.
   - The ranked URIs lead, in the reranker's order. Each such record gains `:rerank-score` and keeps its fused `:score`.
   - Candidates the reranker did not rank, including those beyond the depth, follow in fused order. Nothing is dropped, and a ranked URI that was not a candidate is ignored.
   - `:limit` applies after reranking.
5. **Failure.** A reported failure, a thrown exception, or an answer that is not `{:status :ok :ranked [...]}` with URI-and-number entries is a failed rerank.
   - Without `:partial`, the search returns a fault anomaly whose message names the rerank and the reranker id and gives the cause.
   - With `:partial`, it returns the fused order, plus `:rerank {:status :failed :message string}`.
   - A partial search with a successful rerank carries `:rerank {:status :ok}`. A partial search without `:rerank` has no `:rerank` key.
6. **Document it** in the `search` docstring: the request keys, the context key, ordering, statuses and failure. Add the API schema entries as for the other keys.
7. **No reranker runs unless the request names one.** Nothing else in search changes.

## TDD
- Make the orchestrator's tests pass **one at a time**, in file order, and report each red-to-green transition honestly. A whole implementation in one pass is not test-by-test; say so if it happens.
- Put extra tests in `reranker_more_test.clj`, red first. For example: `:limit` after reranking, a ranked URI that was not a candidate is ignored, and a rerank combined with fused signals.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-18a`, branch `slice/18a-reranker`. Work only there and **do not commit**.
- **Runs:**
  ```
  clojure -M:test ai.obney.ontology.reranker-test ai.obney.ontology.signals-test ai.obney.ontology.signals-more-test ai.obney.ontology.search-test ai.obney.ontology.api-schemas-test
  ```
  plus your own namespace.
  - Also run `./scripts/lint.sh` (0 findings) and `python3 scripts/check_obligations.py` (pass).
  - The orchestrator runs the whole suite.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `scripts/`, `deps.edn`, `companions/`, the orchestrator's test, and every other existing test.
- Report any divergence with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The whole suite.
- Mutation tests:
  - unranked candidates dropped
  - the depth ignored
  - a failure swallowed into the fused order without `:partial`
  - a malformed answer accepted
  - `:rerank-score` missing

## Report back
1. Files changed.
2. Focused-run, lint and obligation output, pasted.
3. Red-to-green per test, honestly, including your own mis-steps.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
