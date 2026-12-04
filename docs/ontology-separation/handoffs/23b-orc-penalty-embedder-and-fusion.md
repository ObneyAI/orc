# Handoff: ORC slice 23b (the domain penalty embeds through the library; the bundle fuses through the library)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

ORC depends on the ontology library (`ai.obney/ontology`) by `:local/root` at `../ontology-orc-support`, a checkout of the library branch. That checkout also holds the library's companions: `companions/embed-djl` (a sentence-transformer text embedder for the library's `Embedder` protocol) and `companions/colbert`.

## Goal
ORC still keeps three pieces of search machinery that the library owns. This slice removes them.
1. **The domain penalty loads its own embedding model.** Its embedding backend (selected, or degraded to when no late-interaction model is present) embeds texts with DJL code in `ontology-service`'s `logic.clj`, and compares them with ORC's own cosine. Instead it must embed through the library's `Embedder` protocol: the host's embedder from the context, else the `embed-djl` companion. It must compare with the library's `cosine-similarity`.
2. **The bundle decision fuses with ORC's own reciprocal rank fusion** (`rrf-fuse`). Instead it must fuse with the library's `fuse`.
3. **ORC's public interface still offers `embed-text`, `embed-texts-batch` and `cosine-similarity`.** No code calls them (checked in ORC, sormo, orc-sessions and agent-console). Delete them.

**Behaviour is preserved.** The orchestrator measured each part:
- **Vectors.** The companion, called with one text at a time, gives vectors bit-identical to ORC's DJL code, including on a 4,740-character text. Batched calls differ by up to 1.5e-7 because of padding, so **embed one text per call**. This also keeps today's per-text failure behaviour.
- **Blank and failed texts.** ORC's `embedding-embed-text` returns nil for a blank text without embedding it, and nil (logged) when embedding throws. The companion fails loudly. ORC's wrapper keeps both nils.
- **Cosine.** The library's cosine is bit-identical on every golden. It differs by 2 or 3 units in the last place on other vectors, and clamps to [-1, 1]. ORC's gives 0.0 for a zero vector where the library gives nil, so ORC keeps "vectors that cannot be compared give 0.0".
- **Fusion.** ORC ranks each signal itself (fit descending, match score descending, with stable sorts over the same candidate map), so passing the library the same ordered lists gives the same ranks. With two lists the fused scores are bit-identical. On a fused tie ORC's order is the order of an array map built from the fit ranking, so **the better fit wins** for up to 8 candidates. Beyond 8 the order was a hash map's. The library breaks ties by URI, so ORC orders the library's result by fused score, then by fit rank (the `:ranks` the library returns).

**The spec** (`specs/ontology.allium`, already tended), verbatim:

```
    @invariant BundleLandsOnTheFusedWinner
        -- A non-match bundles onto the shape class ranked first when each
        -- candidate's reranker fit and its description match are rank-fused,
        -- by the ontology library's fusion, and only when that class's fit is
        -- in the bundle band. A tie on the fused rank goes to the better fit,
        -- whatever the candidates' identities or the order retrieval returned
        -- them in.

    @guarantee ConceptSearchIsTheLibrarys
        -- ORC stores no embedding on a concept and keeps no concept search of
        -- its own: searching an ontology's concepts by structure or by meaning
        -- is the ontology library's search, over the vector and late-interaction
        -- indexes a host defines. ORC reaches the library only through its
        -- public interface, never its internal namespaces.
```

## What exists (written by the orchestrator, do not edit)
**`components/ontology-service/test/ai/obney/orc/ontology/domain_penalty_host_embedder_test.clj`** (red):
- **`orc-loads-no-embedding-model-of-its-own`:**
  - these `logic` vars are gone: `embedding-get-embedding-model`, `load-embedding-model-internal`, `embedding-models`, `interface-embed-text`, `interface-embed-texts-batch`, `embedding-embed-texts-batch`, `embedding-cosine-similarity`, `dot-product`, `magnitude`, `default-model-id`, `rrf-fuse`
  - the interface's `embed-text`, `embed-texts-batch` and `cosine-similarity` are gone
  - `logic` imports no `ai.djl.` class
- **`the-penalty-embeds-with-the-hosts-embedder`:**
  - **Setup:** a context with `:domain-penalty-embedder` (an `Embedder` giving bag-of-words vectors), with `logic/embedding-embed-text` replaced by a function that throws.
  - **Assertions:** `penalize-candidates` gives exactly what the default path gives for the same vectors; the host's embedder is called one text per call, never twice for the same text, the task among them.
  - **Backends:** both the `:embedding` backend and the default backend degraded for lack of a late-interaction model.
- **`a-text-the-embedder-fails-on-has-no-vector`:**
  - a host embedder that throws for one guard text leaves out only that text's comparison, exactly as the default path does when it gives that text nil
  - one that throws for everything gives what no vectors give
- **`a-blank-text-is-never-embedded`:** a blank task never reaches the host's embedder, and gives what a blank task gives on the default path. It passes before the change, because the host's embedder is not called at all yet; after the change it guards.
- **`the-default-embedder-is-the-librarys-companion`:**
  - `logic/penalty-embedder [ctx config]` returns an `Embedder` with model id `sentence-transformers/all-MiniLM-L6-v2`
  - it returns the identical embedder each time
  - it honours the config's `:embedding-model`
  - it returns the context's `:domain-penalty-embedder` whenever there is one

**`components/ontology-service/test/ai/obney/orc/ontology/bundle_fused_winner_test.clj`** (green before and after; preservation guards):
- `a-fused-tie-goes-to-the-better-fit`: two candidates whose fit and match ranks cross, under both identifier orders and both input orders.
- `the-bundle-lands-on-the-fused-winner-not-the-best-fit-alone`.

## Read first
1. **`components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:**
   - **The embedding block** (around 1255–1370): `default-model-id`, `embedding-models`, `load-embedding-model-internal`, `embedding-get-embedding-model`, `embedding-embed-text`, `interface-embed-text`, `embedding-embed-texts-batch`, `interface-embed-texts-batch`. Also the DJL imports in the `ns` form (lines 20–21).
   - **The penalty** (around 5100–5830):
     - `*colbert-resolver*`, `scorer-explicit?` and `colbert-backend-or-degrade`
     - `dot-product`, `magnitude` and `embedding-cosine-similarity`
     - `embedding-scorer`, `make-scorer`, `batch-embedding-scorer`, `make-batch-scorer` and `penalize-candidates`
   - **The bundle** (around 3950–4010): `rrf-k`, `rrf-fuse` and `bundle-decision`.
   - The `ns` form already requires the library as `ontology-lib` and mulog as `u`.
2. **`components/ontology-service/src/ai/obney/orc/ontology/interface.clj`** (around 685–717): `embed-text`, `embed-texts-batch` and `cosine-similarity`.
3. **The library:**
   - `../ontology-orc-support/src/ai/obney/ontology/interface.clj`: `fuse` (around 1068) and `cosine-similarity` (around 1099).
   - `../ontology-orc-support/src/ai/obney/ontology/embedder.clj`: the `Embedder` protocol, `model-id` and `embed-texts`.
   - `../ontology-orc-support/companions/embed-djl/src/ai/obney/ontology/embed_djl.clj`: `embedder`, `default-model-id`, and the lazy loading.
4. **`components/ontology-service/deps.edn`:** the three `ai.djl` coordinates.
5. **The existing penalty tests,** which replace `logic/embedding-embed-text` and must keep working unchanged:
   - `el5_domain_penalty_test.clj`
   - `domain_penalty_colbert_seam_test.clj`
   - `learning_domain_penalty_model_test.clj`
   - `separation_goldens/capture.clj`, the goldens' capture harness. Do not edit it.
6. `development/bench/el5_separability_probe.clj`, which calls the cosine and embed functions.

## The change
1. **The embedder.**
   - **`penalty-embedder [ctx config]`** (public, in `logic`): the context's `:domain-penalty-embedder` when present; otherwise the `embed-djl` companion embedder for `(or (:embedding-model config) <companion default-model-id>)`.
   - **Shared companion embedders:** one per model id per process, held in a `defonce` atom and created on first request. Return the one stored in the atom, so a creation lost to a `swap!` retry is never handed out. Constructing a companion embedder loads nothing; its model loads on first embed and is never closed, as today.
   - **`embed-one [embedder text]`** (private), ORC's per-text policy:
     - a nil or blank text gives nil without calling the embedder
     - otherwise it calls `(embedder/embed-texts embedder [text])` and returns the first vector as a vector of doubles
     - any exception gives nil, logged with `u/log` (a `:ai.obney.orc.ontology.core.domain-penalty/embedding-failed` event naming the model id and the error message) in place of today's `println`
   - **`embedding-embed-text`** stays as the default path. It is the seam the existing tests and the goldens replace. `([text])` and `([text {:keys [model-id]}])` embed with `(embed-one (penalty-embedder {} {:embedding-model model-id}) text)`.
2. **The penalty's backends.**
   - `make-batch-scorer` and `make-scorer`, including the degraded path in `colbert-backend-or-degrade`, build the embedding backend from the context.
   - **With a `:domain-penalty-embedder`:** the embed function embeds with `embed-one` over the host's embedder. It accepts both `[s]` and `[s opts]` and ignores opts, because the host's embedder is its own model.
   - **Otherwise:** it is `embedding-embed-text`, exactly as today, including `:embedding-model`.
   - `batch-embedding-scorer` and `embedding-scorer` keep their 1- and 2-arity signatures.
3. **The cosine.**
   - Replace every `embedding-cosine-similarity` call with a private `penalty-cosine`: `(or (ontology-lib/cosine-similarity a b) 0.0)`.
   - Delete `embedding-cosine-similarity`, `dot-product` and `magnitude`.
4. **Deletions.**
   - **In `logic`:** `default-model-id`, `embedding-models`, `load-embedding-model-internal`, `embedding-get-embedding-model`, `embedding-embed-texts-batch`, `interface-embed-text`, `interface-embed-texts-batch`, and the two DJL imports.
   - **In the interface:** `embed-text`, `embed-texts-batch` and `cosine-similarity`.
   - Grep the whole workspace (`components`, `bases`, `development`, `projects`) for every deleted name first; report any user outside the files named here.
5. **Dependencies.** In `components/ontology-service/deps.edn`, replace the three `ai.djl` coordinates with `ai.obney/ontology-embed-djl {:local/root "../../../ontology-orc-support/companions/embed-djl"}`. Dev and the projects get `ontology-service`'s dependencies through its `:local/root`, so nothing else should need it. Verify by loading and report.
6. **The bundle.** `bundle-decision` builds each signal's ranking as today:
   - the fit and match maps, each sorted by score descending with a stable sort
   - each passed to `ontology-lib/fuse` as `{:fitness [...] :match [...]}`, items `{:uri (str id)}`, default weights and k (60, the same constant)
   - the result ordered by fused score descending, then by `(get-in item [:ranks :fitness])` ascending, and mapped back to the class id

   The gate on absolute fit is unchanged. An anomaly from `fuse` can only be a bug, so throw it with `ex-info`; never treat it as no candidates. Delete `rrf-fuse` and `rrf-k`, and update `bundle-decision`'s docstring.
7. **The bench.** `development/bench/el5_separability_probe.clj` uses `ontology-lib/cosine-similarity` (`ai.obney.ontology.interface`) and `logic/embedding-embed-text`.

## TDD
Work one test at a time; report each red→green:
1. `the-default-embedder-is-the-librarys-companion`, with the dependency.
2. `the-penalty-embeds-with-the-hosts-embedder`.
3. `a-text-the-embedder-fails-on-has-no-vector`. `a-blank-text-is-never-embedded` must stay green.
4. `orc-loads-no-embedding-model-of-its-own`, with the cosine through the library and the deletions.
5. The bundle through `fuse`. The two `bundle_fused_winner_test` tests stay green, and `rrf-fuse`'s deletion completes test 4.

## Environment and runs
- **Focused tests** (`clojure -M:dev:test` with a script that requires these namespaces and calls `clojure.test/run-tests`, then `(shutdown-agents)` and `System/exit`), all under `ai.obney.orc.ontology.`:
  - `domain-penalty-host-embedder-test`
  - `bundle-fused-winner-test`
  - `el5-domain-penalty-test`
  - `domain-penalty-colbert-seam-test`
  - `learning-domain-penalty-model-test`
  - `el1b-convergence-capture-test`
  - `family-leaf-on-domain-axis-test`
  - `separation-goldens-test`
  - `separation-oracle-test`
  - `no-stored-embeddings-test`

  Also run `ai.obney.orc.orc-service.separation-goldens-test`.
- **Lint:** `./scripts/lint.sh` (exit 0) and `bb scripts/lint_no_private_ontology_requires.bb`.
- **Not your job:** do not run the poly suite or a wide sweep; the orchestrator runs the integrated gate.
- **Scripts and temporary files** go in a directory under the worktree that you delete afterwards, never under `/private/tmp/claude-501/...`.
- **JVMs:** one at a time, and leave none running.
- No test may load a real embedding model; every existing test fakes the embedder.

## Do NOT touch
- `specs/*.allium`: report a spec problem, classified, instead.
- The orchestrator's two test files and `separation_goldens/` (the capture and the golden data).
- The library checkout `../ontology-orc-support` and other repositories.
- The ColBERT path of the penalty (`batch-colbert-scorer`, `*colbert-resolver*`), except as the degraded path's constructor needs the context.

## Live QA the orchestrator will run
- The integrated gate: wide, port, goldens, the learning runner, main's changed namespaces, load, lint, poly check and pre-commit.
- A real-model run of the penalty's embedding backend on the companion against vectors recorded before the change.
- **Mutation tests:**
  - batching the guards in one call
  - the blank check dropped
  - the failure catch dropped
  - the tie order dropped
  - the fit rank reversed
  - the host embedder ignored

## Report back
1. Files changed or deleted, and every user of a deleted name you found.
2. Outputs, pasted: focused tests and lint.
3. Red→green per test, honestly.
4. Any spec divergence, classified.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Never edit `.allium` files.
- Report divergences classified.
- Never weaken a test.
- A test green before implementation is a finding.
