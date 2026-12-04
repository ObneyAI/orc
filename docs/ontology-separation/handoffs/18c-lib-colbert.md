# Handoff: lib slice 18c (the `colbert` companion)

You are a fresh implementation agent in the **ontology library** repository: a general Clojure library for building, keeping and searching knowledge graphs on Grain. This brief is self-contained.

## Goal
Build an **optional companion** that gives hosts a real ColBERT model for the core's late-interaction index, and a reranker built on it. The ColBERT encoder already exists, in a host application this library is being separated from. You port its encoder (model files, tokenization, inference, passage splitting, skipped punctuation, query truncation) into the companion, onto the core's protocols. The core already stores, catches up and searches late-interaction indexes. You add one small public function to the core: MaxSim offered alone.

The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant OptionalCompanions
        -- Model-backed capabilities, such as a text embedder or a
        -- late-interaction index, ship as optional companions with their own
        -- dependencies. A host that uses only the core library carries none of
        -- their dependencies. A companion implements the core's protocols and
        -- changes nothing about how the core searches, stores or keeps indexes
        -- fresh; what it adds describes its own model. When a companion's model
        -- fails, the failure surfaces as an error, never as a missing, empty or
        -- substitute result.

    @invariant LateInteractionIndexes
        -- An index may hold, for each covered concept, the token-level rows a
        -- host-supplied late-interaction model gives its text, split into
        -- passages the model chooses. The late-interaction signal ranks such an
        -- index by exact MaxSim: for each query row, the best dot product over a
        -- passage's rows, with positions the model marks skipped counting zero,
        -- summed over the query rows; a concept scores its best passage. Ties
        -- break by URI. Such an index is derived data like any other: kept fresh
        -- by checkpointed catch-up, reusing rows by text, isolated by store,
        -- tenant, definition and model, and stored without loss of precision.
        -- The same MaxSim is offered alone, over a query's rows and a text's
        -- passages, so an application scores texts in memory exactly as the
        -- index does.

    @invariant ColbertCompanion
        -- An optional companion provides a ColBERT late-interaction model and a
        -- reranker built on it. The model reproduces the reference ColBERT
        -- implementation on its checkpoint: a query is its tokens between the
        -- query markers, padded with mask rows to a fixed number of rows, and a
        -- document is its tokens between the document markers. Punctuation
        -- positions of a document are skipped. A text longer than the passage
        -- size is split into overlapping passages that start and end on word
        -- boundaries; a host may instead keep each text whole, cut at the
        -- model's document length. A query longer than its rows is cut, and the
        -- model reports how many tokens it discarded. The model's identity
        -- names its checkpoint and its passage settings, so a change to either
        -- builds a new index. The model's files come from a directory the host
        -- names, or are downloaded once into a cache and each verified by size;
        -- a missing, truncated or mismatched file is an error naming it. The
        -- reranker scores each candidate's text against the query by the
        -- core's MaxSim and ranks by that score; a candidate with no text is
        -- left out of its ranking.

    @invariant RerankerProtocol
        -- A host may rerank a search's fused candidates with a reranker it
        -- supplies. The reranker sees the query and the top candidates, up to a
        -- stated depth, and returns its order with a score for each, or reports
        -- that it failed. Candidates it leaves out keep their fused order after
        -- the ones it ranked; nothing is dropped. A failed rerank fails the
        -- search unless partial results are chosen, in which case the fused
        -- order stands and the result says the rerank failed.
```

The core's protocols, verbatim:

```clojure
(ns ai.obney.ontology.late-interaction
  "The host's late-interaction model, such as ColBERT. A late-interaction index turns concept
   text into token-level rows through this protocol; the library has no implementation of its
   own.")

(defprotocol LateInteractionModel
  (model-id [this]
    "A string naming the model. Two models with the same id must produce comparable rows,
     because the id is part of an index's key.")
  (encode-documents [this texts]
    "One value per text, in the order of texts: a vector of passages, the passages the model
     chooses to split that text into. A passage is {:rows [float-array ...] :skip boolean-array}
     with :skip aligned with :rows: a true position is skipped and counts zero in a score. All
     the rows of a model have one dimension. May throw; a catch-up that encodes through it then
     fails as a whole.")
  (encode-query [this text]
    "{:rows [float-array ...]}, the query's token rows. May throw; a search that encodes
     through it then fails that signal."))
```

```clojure
(ns ai.obney.ontology.reranker
  "The host's reranker. A search that names one hands it the top fused candidates and takes its
   order back; the library has no implementation of its own.")

(defprotocol Reranker
  (reranker-id [this]
    "A string naming the reranker, used in the messages of a failed rerank.")
  (rerank [this query candidates]
    "Rank candidates for query. candidates is a vector of the search's records, in fused order.
     Returns {:status :ok :ranked [{:uri u :score s} ...]} in the reranker's order, or
     {:status :failed :message string}. May throw; a throw is a failed rerank. A candidate it
     leaves out keeps its fused order after the ones it ranked."))
```

A search's candidates are the concepts themselves (`:uri`, `:label`, `:description`, `:attributes` and the rest), each with its fused `:score`.

## What exists (written by the orchestrator, do not edit)
- **`companions/colbert/deps.edn`.** The companion's root. It depends on:
  - the core, with `:local/root "../.."`
  - `org.clojure/data.json` 2.5.1
  - DJL 0.31.1: `ai.djl/api`, `ai.djl.huggingface/tokenizers`, `ai.djl.onnxruntime/onnxruntime-engine`

  Its `:test` alias runs `cognitect.test-runner` over `test/`.
- **`companions/colbert/test/ai/obney/ontology/colbert_test.clj`.** The spec-derived companion tests. They are **red now**, because the namespace does not exist.
- **`test/ai/obney/ontology/late_interaction_score_test.clj`.** The spec-derived core tests for `late-interaction/score`. They are red now: `No such var: li/score`.
- **`companions/colbert/test/resources/colbert/`.** The frozen fixtures and their `PROVENANCE.md`:
  - `python_scores.json`: the reference Python ColBERT rerank
  - `token_ids.json`: the reference token ids
  - `jvm_reference_parity.json`: captured from the encoder you are porting, over long, punctuation-heavy and accented texts, at 32 and 464 query rows, split at 256 tokens and kept whole

  The tests hold your port to these fixtures. Read the provenance note.
- **`specs/ontology.allium` and `specs/test-coverage.json`.** Already tended and mapped to these tests.
- **Lint, the obligation checker and `verify-tests.sh`** already cover `companions/*`. Lint treats `companions/*/src/` as production code.
- **The checkpoint is cached** at `~/.cache/ai.obney.ontology/colbert/answerai-colbert-small-v1/`, the companion's default cache, with all seven files at their pinned sizes. A correct implementation therefore downloads nothing in the tests. If your tests try to download, that is a bug in your size check or cache path; do not work around it.

Make every test green without editing them. Do not weaken a test.

## Prior art to port
The encoder you are porting is in the other repository, at `/Users/darylroberts/Desktop/Code/orc-ontology-separation/components/colbert-service/src/ai/obney/orc/colbert/core/logic.clj`. Read it whole first.

**Port these parts, keeping their semantics exactly:**
- **Model files (lines 19–138):**
  - `checkpoint`, `artifact-sizes` (the pinned byte sizes, verbatim) and `required-files`
  - `http-fetch!`, which writes a `.part` sibling, then moves it atomically into place
  - size verification, the cache-complete check, cache population, and the existence check of a named directory
- **The encoder (lines 140–300):**
  - `load-tokenizer` (no special tokens, no truncation, no padding) and `encode-ids`
  - `load-consts` with **every** cross-check, and the skiplist built from `skiplist_words`
  - `load-onnx-model`
  - `graph-input-names`, which must run after the DJL model load (its docstring explains why), and the input-name check
- **Queries (lines 303–458):** `query-specials` (3), the limit validation, and `build-query-ids` (mask padding, attention on the real tokens only, and the truncation report).
- **Documents (lines 450–458):** `build-doc-ids` (`[CLS] [D]` tokens `[SEP]`, cut at `doc_maxlen − 3` tokens, attention all 1).
- **Inference (lines 464–511):** `run-inference`. It supplies the arrays both by name and in the graph's declared input order, gives `token_type_ids` as zeros, uses one `Predictor` per call, and copies out rows. It runs **one sequence per inference call**, as the old code does. Do not batch: the parity fixtures were captured unbatched, and batching is a separate, measured change.
- **Splitting (lines 515–579):** `chunk-overlap`, the chunk-size validation and `split-document`, verbatim in behaviour. Passages start and end at word starts, and a WordPiece continuation token begins with `##`.

**Do NOT port:**
- `max-sim` and `dot`. The core's MaxSim is used instead, through the new `late-interaction/score`.
- The process-global memoized encoders (`defonce encoders`, `get-encoder`, `close-all-encoders!`). An encoder is a value the host holds.
- The system properties `colbert.model.path`, `colbert.query.max-tokens` and `colbert.index.root`. Options are passed explicitly.
- The 464-row default. It is that host's measured policy; this companion defaults to the checkpoint's own `query_maxlen`.
- Logging (mulog). Truncation is reported in return values.
- The index artifact format, `create-index!`, `search-index`, `rerank`, normalization, the Grain commands, events and read models, and the `integrations` registry. The core stores and searches indexes; normalization is host policy.

## Design you must follow

### Core: `ai.obney.ontology.late-interaction/score`
Add it to `src/ai/obney/ontology/late_interaction.clj`:
- **Call:** `(score query passages)`.
  - `query` is an encoding as `encode-query` returns it. Only `:rows` is read, so other keys are ignored.
  - `passages` is one text's vector of `{:rows :skip}`, as `encode-documents` gives it.
- **Returns:** the best passage's MaxSim, as a double. No passages scores 0.0.
- **Implementation:** pack with `ai.obney.ontology.core.max-sim` (`pack-rows`, `pack-passage`) and score with its `entry-score`. These are the functions the index uses, so the arithmetic is the same.
- **Faults:** rows of another dimension are the existing `max-sim` fault.
- **Interface docs:** add one sentence to the late-interaction paragraph of the `search` docstring in `src/ai/obney/ontology/interface.clj`, saying `late-interaction/score` offers the same MaxSim alone.
- Make no other core change.

### Companion: namespace `ai.obney.ontology.colbert`
The file is `companions/colbert/src/ai/obney/ontology/colbert.clj`. Split it into further namespaces under `ai.obney.ontology.colbert.*` if that reads better. Use only the core's public namespaces: `late-interaction`, `reranker` and `interface`.

**Constants**
- `default-checkpoint`: `"answerdotai/answerai-colbert-small-v1"`.
- `(default-cache-dir)`: a `java.io.File` at `~/.cache/ai.obney.ontology/colbert/answerai-colbert-small-v1`.

**`(encoder)` and `(encoder opts)`**

It returns an encoder of a checkpoint, which implements `java.lang.AutoCloseable`. The options:
- `:checkpoint`: default `default-checkpoint`.
- `:model-dir`: a string or a File holding the checkpoint's files. When it is given, nothing is downloaded.
- `:cache-dir`: default `(default-cache-dir)`.
- `:fetch`: the injected download capability, `(fn [url ^java.io.File dest])`. It defaults to the real HTTP download.

Construction does no IO.
- A checkpoint other than the default without `:model-dir` is rejected at construction. It is an `ex-info` with `:cognitect.anomalies/category :cognitect.anomalies/incorrect`, and the message names `:model-dir`, because only the default checkpoint's sizes are pinned.

**Loading** happens on first use, once, held by the encoder in a `delay`.
1. **Resolve the directory.**
   - **With `:model-dir`:** every required file must exist, otherwise it is a fault. The ex-data holds `:missing` (the missing file names) and `:model-dir`, and the message names the missing files. Sizes are not checked and `:fetch` is never called.
   - **Otherwise, the cache:** each required file whose size is not its pinned size (missing counts) is fetched with `(fetch (str "https://huggingface.co/" checkpoint "/resolve/main/" file) dest-file)`, after creating the cache directory. Then its size is verified. A mismatch is a fault whose ex-data holds `:file`, `:expected-bytes`, `:actual-bytes` and `:path`, with a message naming the file. A complete cache fetches nothing.
2. **Check the checkpoint name.** `onnx_config.json`'s `model_name` must equal the checkpoint, otherwise it is a fault whose message names both.
3. **Load the rest:** the tokenizer, the constants with all their cross-checks, the ONNX model, and the input-name check.

**Failure handling:**
- Any `Exception` while loading or encoding is rethrown as an `ex-info` with `{:cognitect.anomalies/category :cognitect.anomalies/fault :checkpoint c}`, a message that starts `ColBERT checkpoint <c> failed: `, and the original as its cause.
- A fault this companion already raised is never wrapped again. One message names the checkpoint once.
- A `java.lang.Error` propagates unchanged.
- There is no retry and no substitute.

**`.close`**
- It closes the tokenizer and the model if they were loaded, and returns nil.
- Closing an encoder that never loaded loads nothing.
- After close, any encoding through a model of that encoder is a fault naming the checkpoint.

**`(model encoder)` and `(model encoder opts)`**

It returns a model view over the encoder, which implements `LateInteractionModel`. Several models can share one encoder. The options:
- `:maximum-query-tokens`: the query's rows. The default is the checkpoint's `query_maxlen`.
- `:passage-tokens`: the largest passage in word-piece tokens. The default is 256.
- `:split?`: default true.

Validation:
- **At construction:** a value of the wrong shape (not a positive integer, or not a boolean) is rejected as `:incorrect` naming the setting.
- **Before an encoding:** the checkpoint's limits are checked once the encoder has loaded. `:maximum-query-tokens` must be greater than 3 and at most `max_position_embeddings`, and `:passage-tokens` at most `doc_maxlen − 3`. A failure is `:incorrect`, and the message names the setting (`maximum-query-tokens` or `passage-tokens`).

The protocol methods:
- **`model-id`:** `(str checkpoint " passages:" passage-tokens)` when splitting, and `(str checkpoint " whole")` otherwise. The query rows are not part of it.
- **`encode-documents`:** for each text, its passages in order.
  - When splitting, it uses `split-document` at `:passage-tokens`. A text that fits stays whole.
  - Otherwise, the whole text is one passage.
  - Each passage is encoded by `build-doc-ids` and one inference. `:skip` is true exactly at the positions whose token id is in the skiplist; the CLS, `[D]` and SEP positions are never skipped.
- **`encode-query`:** `{:rows [...] :truncation report}`, built by `build-query-ids` at the model's rows and one inference.
  - The report holds `:query-token-count` (the tokens plus 3), `:maximum-query-tokens`, `:truncated?` and `:discarded-token-count`.

**Functions over a model**
- `(maximum-query-tokens model)`: the model's query rows. Each row is unit-normed inside the graph, so this is the MaxSim ceiling.
- `(query-truncation model text)`: the same report as `encode-query` gives, from the tokenizer alone, with no inference.
- `(score-texts model query texts)`: `{:scores [double ...] :truncation report}`, aligned with `texts`. The query is encoded once, the texts are encoded in one `encode-documents` call, and each score is `(late-interaction/score query-encoding passages)`.

**`(reranker model {:id :text})`**

It returns a value that implements `Reranker`.
- `:id` is a non-blank string and `:text` is a function of a candidate returning a string or nil. A wrong shape is `:incorrect` at construction.
- `reranker-id` returns `:id`.
- **`rerank`:**
  1. Candidates whose `(:text c)` is nil or blank are left out.
  2. The others are scored as `score-texts` scores them.
  3. It returns `{:status :ok :ranked [{:uri :score} ...]}`, by score descending. Ties keep the candidates' order, so use a stable sort.

  No candidates with text gives `{:status :ok :ranked []}`. A model fault is thrown; the core reports it as a failed rerank.

**Concurrency and performance**
- One `Predictor` per inference call. The tokenizer and model are shared.
- `(set! *warn-on-reflection* true)` in each companion source file, and no reflection warnings when it loads.

**`companions/colbert/README.md`**, in the style of `companions/embed-djl/README.md`, covering:
- what the companion is
- the dependency coordinate (`:local/root`, or git with `:deps/root "companions/colbert"`)
- a usage example: one encoder; a model in `:ontology/indexes` as `{:kind :late-interaction :fields [...] :model m}`; a reranker in `:ontology/rerankers`; `score-texts`
- the options and defaults
- the files, the cache and `:model-dir`
- the failure behaviour
- closing

## TDD
Make the existing tests pass one at a time, reporting each red-to-green transition:
1. the core `late_interaction_score_test`
2. in `colbert_test`, in this order:
   - the classpath test
   - `only-the-default-checkpoint-is-downloaded`
   - the named-directory and truncated-download tests
   - `model-files-are-downloaded-once-into-the-cache-and-verified`
   - the documents-in-order test
   - `queries-and-their-truncation-reproduce-the-earlier-implementation`
   - `passages-reproduce-the-earlier-implementation`
   - `scores-reproduce-the-earlier-implementation`
   - `scores-reproduce-the-reference-colbert-rerank`
   - splitting
   - model id
   - settings
   - another checkpoint
   - load failure
   - close
   - concurrency
   - the reranker tests
   - the search tests (signal, tenants, rerank)

If the design states behaviour the tests do not pin, add tests for it in a new file, `companions/colbert/test/ai/obney/ontology/colbert_more_test.clj`, red first. Examples: an `Error` propagates unchanged; a model never loads its encoder at construction; a model-dir checkpoint's files are never size-checked; ties keep candidate order.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-18c`, branch `slice/18c-colbert`. Work only there and **do not commit**.
- **Runs:**
  - `cd companions/colbert && clojure -M:test` (the companion suite)
  - from the worktree root:
    - `clojure -M:test ai.obney.ontology.late-interaction-score-test ai.obney.ontology.late-interaction-test` (only those core suites)
    - `./scripts/lint.sh` (0 findings)
    - `python3 scripts/check_obligations.py` (pass)
  - Do not run the whole core suite; the orchestrator runs it.
- **JVMs:** one at a time, and leave none running. Other JVMs are not yours.
- **No network.** The checkpoint is cached, and no test may download.

## Do NOT touch
- `specs/`, `specs/test-coverage.json` and `scripts/`.
- The core's `src/`, except `late_interaction.clj` and the one docstring sentence in `interface.clj`.
- The core's `test/`. The score test is already written.
- `deps.edn` at the root, `companions/colbert/deps.edn`, the existing test files and fixtures, `companions/embed-djl`, and the other repository.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The whole core suite and both companion suites.
- A real download of the checkpoint into a fresh cache directory, through the default fetch.
- A classpath check.
- The maximum score difference against both fixtures.
- Mutation tests:
  - the skiplist ignored
  - the overlap changed
  - word-start snapping removed
  - attention on mask rows
  - a size check skipped
  - the checkpoint-name check removed
  - the passage settings dropped from the model id
  - blank-text candidates scored
  - a fault wrapped twice
  - a batched inference

## Report back
1. Files changed.
2. Companion test, core test, lint and obligation output, pasted.
3. Red-to-green per test, honestly, including your own mis-steps.
4. The largest score difference you observed against each fixture.
5. Anything surprising about DJL or OnnxRuntime: load time, warnings, native loading, thread safety.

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

**Generality.** No vocabulary or assumption of the host application this was moved from enters the companion or the core (P2). That application's name must not appear in the companion's code, tests or README.
