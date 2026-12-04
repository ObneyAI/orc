# Handoff: ORC slice 31a (description search recalls through the library's late-interaction index)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. ORC uses the ontology library as a local dependency at `/Users/darylroberts/Desktop/Code/ontology-orc-support`. This brief is self-contained.

## Goal
ORC's description search, `search-descriptions`, recalls Living Descriptions from a ColBERT index that a reindex processor rebuilds from a read model. This slice moves recall to the **library's late-interaction index over the learning ontology**, on the library's **ColBERT companion**. The results must be **exactly** the same.

Everything after recall stays as it is:
- the granularity filter and exclusion
- tree-class representatives
- the LLM reranker
- axis siblings
- the domain penalty

The reindex processors stay until a later slice; you do not touch them.

The spec, excerpted verbatim from `specs/ontology.allium` (already tended, in the `LearningOntology` contract):

```
    @invariant DescriptionsAreSearchedInTheLearningOntology
        -- A description search reads the learning ontology's Living
        -- Descriptions through the ontology library's late-interaction index.
        -- Moving the corpus there preserves today's results exactly: the same
        -- descriptions ranked by the same scores, each result showing the
        -- passage of its description that matched best, with the same
        -- granularity, identity, confidence and last update, and the same
        -- reranking and penalties after recall. Two things change by decision:
        -- a description recorded before a search is found by it, and each
        -- tenant searches only its own descriptions.
```

## What exists (written by the orchestrator, do not edit)
- **`components/ontology-service/test/ai/obney/orc/ontology/description_search_parity.clj`.** The world builder and search matrix:
  - a deterministic tenant written through ORC's real commands, with a fixed clock and fixed ids: a claim-backed tree class, long multi-passage wholesale summaries, an observed tree, two behaviors (a seed with `:scope :behavioral-subtree` and a minted one), two node types (`:llm`, `:orc/code`) and a node instance
  - five queries, one longer than 464 tokens
  - six option sets: all; shapes; behaviors; node types; reranked; reranked with exclusion
  - a deterministic reranker stub
  - the real domain penalty
- **`components/ontology-service/test/ai/obney/orc/ontology/fixtures/description_search_parity/expected.edn`.** The old ColBERT path's results for that matrix. I captured them on the current code: the old index was built through ORC's real reindex command (`force-rebuild!`, 9 documents, 14 passages, 464 query rows, 256-token passages), and the old `search-descriptions` was run. Two captures were byte-identical. **Frozen.**
- **`components/ontology-service/test/ai/obney/orc/ontology/learning_description_search_test.clj`.** The spec-derived tests. They are red now: the namespaces and vars they name do not exist.
  - `the-library-index-reproduces-the-old-colbert-description-search`: the matrix must equal the frozen results.
  - `a-description-recorded-before-a-search-is-found-by-it` (decided change).
  - `each-tenant-searches-only-its-own-descriptions` (decided change).
  - `without-a-description-index-a-search-finds-nothing` (the cold fallback, preserved; it may already pass).
  - `a-learning-target-uri-names-its-granularity-and-identifier`.
- **The library already provides:**
  - late-interaction indexes whose `:fields` may be paths (`[:attributes :living-description :summary]`)
  - each late-interaction result's `:signal-scores {:late-interaction <MaxSim>}` and `:best-passage {:index i :text t}`
  - the ColBERT companion `ai.obney.ontology.colbert` (`encoder`, `model`, `score-texts`, `query-truncation`, `reranker`), at `/Users/darylroberts/Desktop/Code/ontology-orc-support/companions/colbert` (read its README)

## Read first
1. `components/ontology-service/src/ai/obney/orc/ontology/core/queries.clj`, `search-descriptions` (around lines 272–375), and `apply-rerank` above it.
2. `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:
   - `latest-ontology-descriptions-index`, `granularity-name`, `normalize-search-result` (around 512–548)
   - `ontology-descriptions-index-name`, `average-confidence`, `effective-granularity`, `build-document-collection` (around 3092–3147)
   - `learning-target-uri` and `learning-target-uri->target-id` (around 617–635)
   - `family-index-id` and `family-index-definition` (around 4883–4896), the pattern to follow
3. `components/ontology-service/src/ai/obney/orc/ontology/core/todo_processors.clj`: `collect-current-descriptions` and `dispatch-create-index!` (around 307–353). They show what the old index held:
   - one document per target in the `:living-description/descriptions` read model with a `:current` body
   - content = the body's `:summary`
   - document id `(str granularity ":" (pr-str target-id))`, granularity routed by `effective-granularity`
   - metadata from `build-document-collection`
4. In the colbert-service component, how the old index round-tripped document metadata through JSON:
   - `components/colbert-service/src/ai/obney/orc/colbert/core/logic.clj`: `write-index!` writes the metadatas with `clojure.data.json/write-str`, and `read-index` / `keywordize-metadata` read them back with keyword keys
   - `rank-passages` around 1188 builds each result: the best passage's text as `:content`, the raw MaxSim as `:score`, a 1-based `:rank`, `:document_id`, and the metadata
5. `bases/orc-dev/src/ai/obney/orc/orc_dev/core.clj` around 160–170, where the family index is wired into the context.

## The change
1. **Definitions in `logic.clj`, re-exported from `interface.clj`** next to the family index:
   - `description-index-id`: `"orc-descriptions"`.
   - `description-model-settings`: `{:maximum-query-tokens 464 :passage-tokens 256}`. These are the old index's settings: 464 is the measured default of colbert-service's `default-maximum-query-tokens`, and 256 is the old reindex's `:max-document-length`. Document them as such.
   - `(description-index-definition model)`: `{:kind :late-interaction :fields [[:attributes :living-description :summary]] :classes [learning/target-class] :model model}`.
2. **`(logic/learning-target-ref uri)` returns `[granularity target-id]`, the exact inverse of `learning-target-uri` for every identifier the schemas allow:**
   - `:node-type`: a keyword. The URI holds `(str kw)`, which keeps a namespace.
   - `:node-instance`: a `[uuid uuid]` tuple. The URI holds its printed form; read it back as EDN.
   - any other granularity: a UUID when it parses as one, else the string, as `learning-target-uri->target-id` does.
3. **Recall: `(queries/recall-descriptions ctx {:keys [query k]})`,** a public function in `queries.clj`.
   - It returns **nil** when the context defines no `description-index-id` in `:ontology/indexes`.
   - Otherwise it runs `ontology-lib/search` over the learning ontology with `{:query-text query :signals #{:late-interaction} :late-interaction-index description-index-id :limit k}`. A failed search fails loudly, as the old ColBERT search did (no catch).
   - It maps each hit, in order, to the **old row**, exactly as `(mapv logic/normalize-search-result (colbert/search …))` gave it:
     - **`:content`:** the hit's `[:best-passage :text]`.
     - **`:score`:** the hit's `[:signal-scores :late-interaction]`. This is the raw MaxSim, not the fused `:score`.
     - **`:rank`:** the position, starting at 1.
     - **`:document-id` and `:document-metadata`:** rebuilt from the description record `{:granularity g :target-id id :body body :recorded-at r}`.
       - `[g id]` comes from `learning-target-ref` of the hit's URI.
       - `body` is the hit's `[:attributes :living-description]`.
       - `r` is `(:recorded-at (last (read-models/get-description-history ctx g id)))`. The history is ORC's own decision-event history, the same source the old index read.
       - Build them with ORC's existing `logic/build-document-collection` over that one record, so the document id and the metadata are the old ones.
       - Pass the metadata through the same JSON round trip the old index applied: `clojure.data.json` write, then read, then keys keywordized. Then apply `normalize-search-result`'s granularity keywordization. This makes `:target-id` the same string, a keyword the same name, and so on.
   - The row has exactly the keys `:content :score :rank :document-id :document-metadata`.
4. **`search-descriptions`:**
   - Replace the ColBERT index lookup and `colbert-fn 'search` call with `(recall-descriptions ctx {:query query :k fetch-k})`.
   - When it returns nil, keep the cold path exactly: the same log and `[]`.
   - Change nothing else in the function.
5. **orc-dev wiring** (`bases/orc-dev`):
   - Create one ColBERT companion encoder:
     - With `-Dcolbert.model.path` set, use `{:model-dir <that path>}`.
     - Otherwise use `{:cache-dir <~/.cache/orc/colbert/answerai-colbert-small-v1>}`, ORC's existing cache, so no new download is needed.
   - Build a model with `description-model-settings`, and add `description-index-id` to `:ontology/indexes` beside the family index.
   - Close the encoder when the system stops.
6. **Dependencies.**
   - Add the companion (`ai.obney/ontology-colbert {:local/root …/ontology-orc-support/companions/colbert}`, with paths relative to each `deps.edn`) to:
     - the root `deps.edn` `:dev` alias
     - the ontology-service `:test` alias
     - every project that includes the orc-dev base
   - The ontology-service component's own `:deps` must **not** gain it. ORC code outside orc-dev reaches the model only through the index definition and the library's protocols.
   - `clojure -M:poly check` must pass.
7. **Re-point the tests that feed `search-descriptions` through `colbert/search` or `colbert/list-indexes`.** Instead, `with-redefs` `queries/recall-descriptions` to return the same rows, as `(mapv logic/normalize-search-result <the raw rows they returned>)`, and record the same `{:query :k}` where they record calls.
   - Change no assertion. If an assertion fails after re-pointing, **stop and report it**.
   - The files are:
     - `el2_grounded_rank_test`, `el5_domain_penalty_test`, `family_leaf_on_domain_axis_test`
     - `reindex_processor_test`: only its `search-descriptions` tests
     - `rerank_failure_surfacing_test`, `reranker_test`, `rr1_reranker_timeout_resilience_test`, `rr3_structural_richness_cap_test`
     - in orc-service: `cc23_classification_observability_test`, `rr_cfg_auto_classify_rerank_model_test`
   - Leave `retrieval_colbert_seam_test` alone; it tests the dead `hybrid-search` ColBERT signal.
   - List every file you edit.

## TDD
Work one test at a time, in this order, reporting each red-to-green transition honestly:
1. `a-learning-target-uri-names-its-granularity-and-identifier`
2. `without-a-description-index-a-search-finds-nothing` (it may already pass: report that)
3. `the-library-index-reproduces-the-old-colbert-description-search`
4. `a-description-recorded-before-a-search-is-found-by-it`
5. `each-tenant-searches-only-its-own-descriptions`
6. the re-pointed tests

If the parity test fails, find the root cause of every differing row. Do not adjust the fixture, the world or the comparison.

## Environment and runs
- From the worktree root, run focused tests only:
  - `clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.learning-description-search-test) (clojure.test/run-tests 'ai.obney.orc.ontology.learning-description-search-test)"`, and the same for the re-pointed namespaces
  - `./scripts/lint.sh` (0 findings)
  - `clojure -M:poly check`
- Do **not** run the whole suite, poly test or the wide gates. The orchestrator runs them once.
- The ColBERT checkpoint is cached (the companion's default cache and ORC's). No test may download.
- **JVMs:** one at a time, and leave none running. Other JVMs on the machine are not yours.

## Do NOT touch
- `specs/` (never edit `.allium` files).
- The parity support namespace, its fixture and the new test file.
- `separation_goldens/` (the harness and fixtures are the orchestrator's; I re-point the golden harness myself).
- `fixtures/separation_oracle/`.
- The reindex and projection processors, colbert-service, the domain penalty and the LLM reranker.
- The library repository.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The parity test and the goldens, after I re-point the golden harness.
- The full ORC gate: wide, port, oracle and goldens, load, lint, poly, and the spec.
- Mutation tests:
  - `:content` from the whole summary
  - `:score` from the fused score
  - metadata without the JSON round trip
  - `:last-update` from the claim attribute
  - granularity not routed by scope
  - a 0-based `:rank`
  - recall ignoring `k`
  - the cold path taken with an index defined
  - the URI inverse for keywords dropped

## Report back
1. Files changed, with the re-pointed test files listed separately.
2. Focused test, lint and `poly check` output, pasted.
3. Red-to-green per test, honestly, including your own mis-steps.
4. Anything in the old path you found that the brief did not describe.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Never edit `.allium` files.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a test to make it pass.
- A test that passes before implementation is a finding, not a success.

**Behaviour preservation.** Behaviour stays identical except for the decided changes in `docs/ontology-separation/issues/BEHAVIOR-PRESERVATION.md`. Any other observed change is a defect.
