# Handoff: lib slice 17 (the `embed-djl` companion)

You are a fresh implementation agent in the **ontology library** repository: a general Clojure library for building, keeping and searching knowledge graphs on Grain. This brief is self-contained.

## Goal
Build an **optional companion** that gives hosts a real text embedder for the core's Embedder protocol: sentence-transformer models through DJL with PyTorch, MiniLM by default. Its rules:
- It has its own dependencies root, so a host that uses only the core never resolves DJL or PyTorch.
- It embeds in batches.
- It fails loudly.

The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant DerivedIndexes
        -- An index is derived data, never a fact about a concept. A host
        -- defines each index: which fields of which classes it covers, and the
        -- embedder that turns their text into vectors. Building, catching up
        -- or rebuilding an index never writes a graph event and never changes a
        -- revision or a guard. A change of embedding model builds a new index
        -- from the concepts' text, with no event written to any concept.
        -- Indexes are isolated by store, tenant, definition and model.

    @invariant CheckpointedCatchUp
        -- Each index records the last graph change it absorbed, stored with
        -- the index itself so the two change together. Catching up applies the
        -- changes since that point, including deletions and renames, and is
        -- idempotent: a change is never applied twice and the recorded point
        -- never moves backwards, even when several processes catch up the same
        -- index. A new generation becomes visible all at once. A search catches
        -- its indexes up before reading by default, so a concept written before
        -- the search is found; a search that asks for what is available reads
        -- the index as it stands. Index work needs a stable store identity.

    @invariant OptionalCompanions
        -- Model-backed capabilities, such as a text embedder or a
        -- late-interaction index, ship as optional companions with their own
        -- dependencies. A host that uses only the core library carries none of
        -- their dependencies. A companion implements the core's protocols and
        -- adds no behaviour the core does not specify. When a companion's model
        -- fails, the failure surfaces as an error, never as a missing, empty or
        -- substitute result.
```

The core's protocol, verbatim (`src/ai/obney/ontology/embedder.clj`):

```clojure
(ns ai.obney.ontology.embedder
  "The host's text embedder. An index turns concept text into vectors through this protocol; the
   library has no implementation of its own.")

(defprotocol Embedder
  (model-id [this]
    "A string naming the embedding model. Two embedders with the same model id must produce
     comparable vectors, because the id is part of an index's key.")
  (embed-texts [this texts]
    "One vector of numbers per text, in the order of texts. May throw; a catch-up or search that
     embeds through it then fails as a whole."))
```

## What exists (written by the orchestrator, do not edit)
- **`companions/embed-djl/deps.edn`:** the companion's root. It depends on the core with `:local/root "../.."` and on DJL 0.31.1 (`api`, huggingface `tokenizers`, `pytorch-engine`). Its `:test` alias runs `cognitect.test-runner` over `test/`.
- **`companions/embed-djl/test/ai/obney/ontology/embed_djl_test.clj`:** the spec-derived tests. They are **red now**, because the namespace does not exist. Make them green without editing them.
- **Lint, the obligation checker and `verify-tests.sh`** already cover `companions/*`. Lint treats `companions/*/src/` as production code, with the same rules as `src/`.
- **The model and natives are cached locally** (`~/.djl.ai`: all-MiniLM-L6-v2 and PyTorch 2.5.1 for this machine), so the tests need no download.

## Prior art to port (read it; do not copy its failure handling)
ORC's embedder, in the ORC repository at `/Users/darylroberts/Desktop/Code/orc/components/ontology/src/ai/obney/orc/ontology/core/embedding.clj`:
- the model load (`load-embedding-model-internal`): `Criteria` with types `String` → `float[]`, model URL `djl://ai.djl.huggingface.pytorch/<model-id>`, engine `"PyTorch"`, `TextEmbeddingTranslatorFactory`
- `embed-texts-batch`: one `Predictor`, `.batchPredict` over chunks of 64
- `truncate-for-embed`: an 8000-character cap before prediction. This is lossless, because MiniLM reads only its first 256 tokens, and it prevents the padded-sequence overflow on one very long text.

**Do NOT port:**
- the per-text fallback after a batch failure
- `nil` vectors on error
- `println` logging
- the global `defonce` model cache

Those are the silent-failure paths the spec forbids, or global state the core does not have.

## Design you must follow
**Namespace** `ai.obney.ontology.embed-djl`, in `companions/embed-djl/src/ai/obney/ontology/embed_djl.clj`:
- `default-model-id`: `"sentence-transformers/all-MiniLM-L6-v2"`.
- `(embedder)` and `(embedder opts)` take the options:
  - `:model-id`, default `default-model-id`
  - `:batch-size`, default 64
  - `:max-chars`, default 8000
  - `:predict-batch`, the injected capability: `(fn [texts] -> one float array or number sequence per text)`
- **The return value** implements `ai.obney.ontology.embedder/Embedder` and `java.lang.AutoCloseable`.
  - `model-id` returns the configured id.
  - `embed-texts`:
    1. caps each text at `:max-chars`
    2. calls the prediction once per chunk of `:batch-size`, in order
    3. returns one vector of doubles per text, in input order
  - Texts are passed as given; the core never sends blank texts.
- **The default `:predict-batch`** uses a model loaded **lazily on first use**, held by this embedder instance (a `delay`, which makes the load single and thread-safe). Each call opens its own `Predictor` with `with-open`, because predictors are not thread-safe, and calls `.batchPredict` with a `java.util.ArrayList`. When `:predict-batch` is supplied, no model is loaded.
- **`.close`** closes the model only if it was loaded. Closing an embedder that never loaded one does nothing and returns nil.

**Failure:**
- Any `Exception` from loading or prediction is rethrown as `ex-info` with `{:cognitect.anomalies/category :cognitect.anomalies/fault :model-id ...}`, a message naming the model id, and the original as cause.
- A prediction returning a different number of vectors than texts is the same fault.
- There is no retry, no per-text fallback and no substitute vector. A `java.lang.Error` propagates unchanged.

**Also:**
- A short `companions/embed-djl/README.md`: what the companion is, the dependency coordinate with `:local/root` or a git `:deps/root`, a usage example wiring it into `:ontology/indexes`, the options, the failure behaviour, and that closing releases the model.
- No other file changes.

## TDD
- Make the existing tests pass one at a time, in this order:
  1. chunking
  2. capping
  3. failure naming the model
  4. wrong count
  5. model id and close
  6. the real-model tests
  7. the search integration test
  8. the classpath test
- Report each red-to-green transition.
- If you find behaviour the tests do not pin but the design states (for example, an `Error` propagates unchanged, or no model loads when `:predict-batch` is supplied), add tests for it in a new file, `companions/embed-djl/test/ai/obney/ontology/embed_djl_more_test.clj`, red first.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-17`, branch `slice/17-embed-djl`. Work only there and **do not commit**.
- **Runs:**
  - `cd companions/embed-djl && clojure -M:test`
  - from the worktree root: `./scripts/lint.sh` (must report 0 findings) and `python3 scripts/check_obligations.py` (must pass)
  - Do not run the core suite; the orchestrator runs it.
- **JVMs:** one at a time, and leave none running. Other JVMs are not yours.

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `scripts/`, the core's `src/` and `test/`, `deps.edn` at the root, `companions/embed-djl/deps.edn`, the existing companion test file, and the ORC repository.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The core suite.
- The companion suite.
- A classpath check.
- Mutation tests:
  - a per-text fallback restored
  - nil on failure
  - no cap
  - wrong order
  - a model loaded despite an injected predictor

## Report back
1. Files changed.
2. Companion test, lint and obligation output, pasted.
3. Red-to-green per test, honestly, including your own mis-steps.
4. Anything surprising about DJL: load time, warnings, native loading.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
