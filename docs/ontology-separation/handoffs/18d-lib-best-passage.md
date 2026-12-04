# Handoff: lib slice 18d (the late-interaction signal names each result's best passage)

You are a fresh implementation agent in the **ontology library** repository: a general Clojure library for building, keeping and searching knowledge graphs on Grain. This brief is self-contained.

## Goal
A late-interaction index scores a concept by its best passage. Today a search result says only the score. A host that shows or reasons over what matched needs **which passage scored best and its text**. Examples are a highlight, or a reranker that should read the matching part of a long text.

This slice adds two things:
- The model may give each passage its text.
- Each result the late-interaction signal ranks names its best passage.

The ColBERT companion gives every passage its verbatim text.

The spec, excerpted verbatim from `specs/ontology.allium` (already tended):

```
    @invariant LateInteractionIndexes
        -- An index may hold, for each covered concept, the token-level rows a
        -- host-supplied late-interaction model gives its text, split into
        -- passages the model chooses. The late-interaction signal ranks such an
        -- index by exact MaxSim: for each query row, the best dot product over a
        -- passage's rows, with positions the model marks skipped counting zero,
        -- summed over the query rows; a concept scores its best passage. Ties
        -- break by URI. Each result the signal ranks names its best passage, the
        -- first of equal ones, by position and, when the model gives its
        -- passages their text, by that text. Such an index is derived data like
        -- any other: kept fresh by checkpointed catch-up, reusing rows by text,
        -- isolated by store, tenant, definition and model, and stored without
        -- loss of precision. The same MaxSim is offered alone, over a query's
        -- rows and a text's passages, so an application scores texts in memory
        -- exactly as the index does.
```

In `ColbertCompanion`, this sentence was added: "Each passage carries its text, verbatim from the document."

## What exists (written by the orchestrator, do not edit)
- **`test/ai/obney/ontology/late_interaction_passage_test.clj`.** 6 core tests. They are red now: 11 failures and 0 errors.
- **`companions/colbert/test/ai/obney/ontology/colbert_test.clj`.** Two companion tests are red now:
  - `passages-reproduce-the-earlier-implementation` now also requires each passage's `:text` to equal the earlier implementation's passage text.
  - The new `a-search-names-the-passage-the-earlier-implementation-found-best` requires a search's `:best-passage` to equal, for every query, text and query-row setting, the passage the earlier implementation found best: its position and text, in `best_passage_split256` of `test/resources/colbert/jvm_reference_parity.json`.
- **`specs/` and `specs/test-coverage.json`.** Tended and mapped.

## The code to change
- **`src/ai/obney/ontology/late_interaction.clj`.** In the `encode-documents` docstring of the `LateInteractionModel` protocol, add that a passage may also carry `:text`, a string: the passage's own text.
- **`src/ai/obney/ontology/core/max_sim.clj`.**
  - `pack-passage` packs `{:rows :skip}` into `{:n :dim :data :skip}`. Make it keep `:text` when present. A `:text` that is present and is not a string is a fault, like the existing shape faults.
  - `entry-score` returns the best passage's score, keeping the first of equal maxima. It uses `(> s best)`. Add a function that returns the score **and** the best passage's position, with the same tie rule. Keep `entry-score`, because `late-interaction/score` uses it; it can be defined through the new one.
- **`src/ai/obney/ontology/core/index_layer.clj`.**
  - `ranked-by-max-sim` builds `{:uri :score}` items. Make each item also carry `:best-passage {:index i}`, plus `:text t` when that passage has a text.
- **`src/ai/obney/ontology/core/operations.clj`.** `search` keeps only `(select-keys % [:uri :score])` of each signal's items (around line 596). It builds the result records from the fused candidates and attaches `:signal-scores`. Carry the late-interaction items' `:best-passage` onto the result records, the way `:signal-scores` is attached:
  - A result the late-interaction signal ranked has `:best-passage`. Other results have none.
  - A reranked record keeps it, exactly as it keeps `:signal-scores`.
- **`src/ai/obney/ontology/index_store.clj`.**
  - `storage-format` is part of every index directory's key. Index entries now hold passage texts, and rows are reused by text. An index written before this change would therefore keep returning passages without text. Bump `storage-format` from `"fressian-1"` to `"fressian-2"`, so such an index is never read and a fresh one is built.
  - Update the docstring to say why.
- **`src/ai/obney/ontology/interface.clj`.** In the `search` docstring's late-interaction paragraph, document `:best-passage {:index i :text t}`:
  - it appears on results the late-interaction signal ranked
  - `:text` is present when the model gives passages their text
  - the first of equal passages is chosen
  - a reranked record keeps it

  Mention, where the protocol is described, that a passage may carry `:text`.
- **`companions/colbert/src/ai/obney/ontology/colbert.clj`.**
  - `encode-passage` builds `{:rows :skip}`. Add `:text`, the passage text:
    - **When splitting:** the chunk `split-document` returns, which is already a verbatim substring.
    - **When whole:** the text as given.
  - Mention it in the README's description of passages.

Make no other change.

## TDD
- Make the core tests green one at a time, in file order, then the two companion tests.
- Run the test you are working on, watch it red, make it green, and report each transition honestly.
- If the design states behaviour the tests leave open, add tests in a new file `test/ai/obney/ontology/late_interaction_passage_more_test.clj`, red first. One example: a vector index's results never carry `:best-passage`.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-18d`, branch `slice/18d-best-passage`. Work only there and **do not commit**.
- **Runs:**
  - `clojure -M:test ai.obney.ontology.late-interaction-passage-test ai.obney.ontology.late-interaction-test ai.obney.ontology.late-interaction-score-test ai.obney.ontology.reranker-test`
  - `cd companions/colbert && clojure -M:test` (it takes about 40 s and downloads nothing; the checkpoint is cached)
  - `./scripts/lint.sh` (0 findings) and `python3 scripts/check_obligations.py` (pass)
  - Do not run the whole core suite; the orchestrator runs it.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `scripts/`, `deps.edn` files, the existing test files and fixtures, `companions/embed-djl`, and any other repository.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The whole core suite and both companion suites.
- Mutation tests:
  - the last of equal passages chosen
  - the passage text dropped in storage
  - `:best-passage` on results the signal did not rank
  - `:best-passage` dropped by rerank
  - `storage-format` not bumped
  - the companion's whole-text passage carrying the cut text

## Report back
1. Files changed.
2. Test, lint and obligation output, pasted.
3. Red-to-green per test, honestly, including your own mis-steps.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Never edit `.allium` files.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A test that passes before implementation is a finding, not a success.

**Generality.** The library is general. No vocabulary or assumption of any particular host application enters it.
