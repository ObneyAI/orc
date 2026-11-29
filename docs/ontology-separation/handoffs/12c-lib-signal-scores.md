# Handoff: lib slice 12c (each search result reports its signals' own scores)

You are a fresh implementation agent in the **ontology library** repository. This brief is self-contained.

## Goal
`o/search` results gain `:signal-scores {signal score}`. For each signal that ranked a result, that signal's own score:
- the lexical term score (overlap or BM25);
- the graph activation;
- the embedding cosine similarity, negative values included;
- the late-interaction MaxSim.

A signal that did not rank a result is absent from its map. The fused `:score`, the ordering, partial results and reranking are unchanged. A reranked record keeps `:signal-scores`.

**Why:** an application must be able to hold a signal to its own threshold. ORC keeps only families whose embedding similarity is ≥ 0.0, and today the only score on a result is the fused rank score.

The orchestrator added to SignalSelection, in `specs/ontology.allium`:

> Every result also reports, for each signal that ranked it, that signal's own score (a term score, an activation, a cosine similarity or a MaxSim), so an application can hold a signal to its own threshold.

## What exists
- **`search` in `src/ai/obney/ontology/core/operations.clj`.**
  - Each signal yields `items` `{:uri :score ...}` in rank order.
  - `fuse` merges them; it keeps an item's first occurrence merged with later ones, and assigns the fused `:score` and `:ranks`.
  - `candidates` then `assoc` the fused `:score` onto the concept record, so the signals' own scores are lost.
- **The search result schema** is in `core/schemas.clj`, and the `search` docstring is in `interface.clj`.
- **The orchestrator's tests:** `test/ai/obney/ontology/signal_scores_test.clj`, **red now**, mapped in the ledger.

## Design
- Keep, per signal, the map from URI to that signal's item `:score`, and attach `:signal-scores` to each candidate record.
- Add the key to the result schema, as an optional map from signal keyword to number, and document it in the `search` docstring.
- Change nothing else.

## Environment and rules
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-12c`, branch `slice/12c-signal-scores`. Do not commit.
- **Runs:** `clojure -M:test ai.obney.ontology.signal-scores-test ai.obney.ontology.signals-test ai.obney.ontology.signals-more-test ai.obney.ontology.search-test ai.obney.ontology.reranker-test ai.obney.ontology.late-interaction-test ai.obney.ontology.api-schemas-test`, plus `./scripts/lint.sh` and `python3 scripts/check_obligations.py`.
- **Do NOT touch** `specs/`, the ledger, `scripts/`, `companions/`, the orchestrator's test, or any existing test.
- **JVMs:** one at a time, and leave none running.
- **TDD:** red then green, one test at a time, reported honestly.

## Report back
Files changed, outputs pasted, and red-to-green honestly.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
