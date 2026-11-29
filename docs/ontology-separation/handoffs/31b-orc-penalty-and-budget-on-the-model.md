# Handoff: ORC slice 31b (the domain penalty and the query budget on a host-supplied model)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. ORC uses the ontology library at `/Users/darylroberts/Desktop/Code/ontology-orc-support` as a local dependency, including its ColBERT companion `ai.obney.ontology.colbert`. This brief is self-contained.

## Goal
Slice 31a moved description recall onto the library's late-interaction index. Two ORC paths still reach ORC's old `colbert-service` component through `integrations/capability :colbert`:
1. **The domain penalty's ColBERT backend.** It scores the task against the candidates' guard texts with `colbert/rerank`, normalizes with `normalize-colbert-score`, and takes the ceiling from `results-maxsim-ceiling`.
2. **The consolidator's query budget.** `bounded-inference-query` measures with `colbert/query-truncation`.

This slice moves both onto things the **host puts in the context**:
- **`:domain-penalty-model`:** a `LateInteractionModel`. orc-dev builds a whole-text model at 464 query rows from the ColBERT companion.
- **`:description-query-truncation`:** a function of a text returning the companion's truncation report.

ORC's components keep no ColBERT dependency. **Results stay exactly the same**, and every degrade path behaves as it did when ColBERT was absent.

The spec, verbatim (`specs/ontology.allium`, `LearningOntology`):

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

The library's protocol (`ai.obney.ontology.late-interaction`):
- `(li/encode-query model text)` returns `{:rows [...]}`. The companion adds `:truncation`.
- `(li/encode-documents model texts)` returns one vector of passages per text.
- `(li/score query-encoding passages)` is the index's exact MaxSim over a text's best passage.

## What exists (written by the orchestrator, do not edit)
- **`learning_domain_penalty_model_test.clj`** (new), red:
  - the penalty scores the guards through the context's model
  - without a model, the default config degrades to embeddings
  - the query budget comes from the host's truncation report
- **`cc27_per_index_ceiling_test.clj`.** `the-real-resolver-carries-the-per-encoding-ceiling-fn` is rewritten to the new contract. The resolver takes the context. It returns `#'logic/normalize-colbert-score` and `#'logic/results-maxsim-ceiling`, and a `:rerank` whose results carry the encoding's query rows as their ceiling. It returns nil without the model. Red now.
- **`domain_penalty_colbert_seam_test.clj`.** The unavailable error now names `:missing-context-key :domain-penalty-model` instead of `:missing-component`. Red now.
- **`cc22b_bounded_inference_query_test.clj`.** Re-pointed to the companion's tokenizer:
  - the seam is called with `{:query-fits? (logic/query-fits-fn {:description-query-truncation …})}`
  - the call-site test hydrates with a context carrying `:description-query-truncation`
  - It does not compile now, because `query-fits-fn` is private and takes no context.
- **`learning_description_search_test.clj`** (31a's parity proof). Its context now carries `:domain-penalty-model` built from `ontology/domain-penalty-model-settings`. The frozen fixture holds the **real** penalty's scores from the old ColBERT backend, so after this slice the parity test proves the penalty is identical.
- **`specs/`.** Already covers this slice; nothing to tend.

## Read first
1. `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:
   - the domain-penalty ColBERT seam: `resolve-colbert-fns`, `*colbert-resolver*`, `colbert-unavailable-ex`, `scorer-explicit?`, `colbert-backend-or-degrade` (around 5690–5780)
   - `colbert-scorer` and `batch-colbert-scorer` (their 2-arities call `(*colbert-resolver*)`)
   - `query-fits-fn` and `bounded-inference-query` (around 7575–7640)
2. `components/ontology-service/src/ai/obney/orc/ontology/core/todo_processors.clj`: the two `bounded-inference-query` calls (around 907 and 960).
3. In `components/colbert-service/src/ai/obney/orc/colbert/core/logic.clj`, the functions whose behaviour you reproduce in ORC:
   - `rerank` (around 1236): encode the query once; encode each document **whole**, cut at the document length; score by exact MaxSim; sort by score descending; take `k` (default all); a 1-based `:rank`; `{:content doc :score s :rank i}`; the truncation report as the collection's metadata under `:query-truncation`.
   - `normalize-colbert-score` (around 919): the `:linear` clamp, the `:sigmoid` curve, and the loud fallback when `:max-score` is nil.
   - `results-maxsim-ceiling` (around 893): the `:maximum-query-tokens` of the collection's `:query-truncation` metadata, with a loud fallback.
   - `query-truncation`: the report keys are `:query-token-count :maximum-query-tokens :query-truncated? :discarded-token-count`.
4. The companion's README at `/Users/darylroberts/Desktop/Code/ontology-orc-support/companions/colbert/README.md`.
   - Its `query-truncation` report keys are `:query-token-count :maximum-query-tokens :truncated? :discarded-token-count`. Note `:truncated?`.
5. `bases/orc-dev/src/ai/obney/orc/orc_dev/core.clj`: the description encoder and the context, as wired in 31a.

## The change
1. **Constants in `logic.clj`, re-exported from `interface.clj`:**
   - `domain-penalty-model-settings`: `{:maximum-query-tokens 464 :split? false}`. These are the old penalty rerank's settings: the configured default query rows, and documents kept whole. Document them.
2. **ORC's penalty rerank:** a public `(logic/penalty-model-rerank ctx {:keys [query documents k]})` over `(:domain-penalty-model ctx)`. It reproduces colbert-service's `rerank` result through the protocol:
   - Encode the query once and the documents in one `encode-documents` call. Each score is `(li/score q passages)`.
   - Sort by score descending (stable), take `k` or all, and give each row a 1-based `:rank`: `{:content doc :score s :rank i}`.
   - Attach the metadata `{:query-truncation {:maximum-query-tokens (count (:rows q))}}`, plus the rest of the report when the encoding carries `:truncation`.
3. **ORC's own `normalize-colbert-score` and `results-maxsim-ceiling`,** public in `logic.clj`, with colbert-service's arithmetic and signatures.
   - **Fallbacks:** the loud fallback for a nil ceiling uses `(:maximum-query-tokens domain-penalty-model-settings)` and logs, in ORC's own log namespace, as the old one did.
   - **Leftover:** the per-candidate `colbert-scorer` path is test-only; keep it working.
4. **The resolver takes the context.**
   - `*colbert-resolver*` becomes a function of the context. The default `resolve-colbert-fns` returns `{:rerank #'penalty-model-rerank :normalize #'normalize-colbert-score :ceiling #'results-maxsim-ceiling}` when `(:domain-penalty-model ctx)` is non-nil, and nil otherwise. They are vars, so `with-redefs` keeps working, as before.
   - Every `(*colbert-resolver*)` call becomes `(*colbert-resolver* ctx)`.
   - The degrade semantics are unchanged:
     - **Absent with an explicit `:scorer :colbert`:** `colbert-unavailable-ex`.
     - **Absent with the default config:** the embedding backend, with the same warning log.
   - `colbert-unavailable-ex` keeps `:error :colbert-unavailable`, `:requested-scorer :colbert` and `:alternative {:scorer :embedding}`. It replaces `:missing-component` with `:missing-context-key :domain-penalty-model`. Its message says the context has no `:domain-penalty-model`, names `:scorer :embedding` as the alternative, and still contains the word ColBERT.
5. **The query budget:**
   - **`query-fits-fn`:** make it public, taking the context. It returns `(fn [q] (not (:truncated? (report q))))` when the context holds `:description-query-truncation`, and nil otherwise.
   - **`bounded-inference-query`:** it takes the predicate from its options as `:query-fits?`, instead of resolving a capability. With none, it behaves as it did with ColBERT absent: the same unbounded render and the same loud report.
   - **Callers:** the two todo-processor calls pass `{:query-fits? (logic/query-fits-fn context)}` along with their existing options.
6. **orc-dev:**
   - **Query rows.** Read `-Dcolbert.query.max-tokens`, as colbert-service's `configured-maximum-query-tokens` did. When it is set, it replaces the 464 in both the description model's and the penalty model's settings. This preserves the operator override.
   - **One encoder.** From the one description encoder, build the description model (31a), and add to the context:
     - **The penalty model:** `:domain-penalty-model (colbert/model encoder <penalty settings>)`.
     - **The truncation report:** `:description-query-truncation (fn [text] (colbert/query-truncation <the description model> text))`.
7. **Re-point the tests** that reach colbert-service's scoring functions, changing no assertion:
   - **`cc27_per_index_ceiling_test.clj`:** `colbert/normalize-colbert-score` becomes `logic/normalize-colbert-score`, and `colbert/results-maxsim-ceiling` becomes `logic/results-maxsim-ceiling`.
   - **`el5_domain_penalty_test.clj`:** each `with-redefs [colbert/rerank …]` becomes `with-redefs [logic/penalty-model-rerank …]` with the same function. Where such a test's scorer is built with a nil or empty context, give it `{:domain-penalty-model ::stubbed}` so the resolver resolves. The rerank is stubbed, so the model is never encoded.
   - Any other test that breaks because the resolver now takes the context, or because a colbert-service scoring function moved: re-point it the same way, and **list it**.
   - If an assertion fails after re-pointing, **stop and report it**.

## TDD
Work one test at a time, reporting each red-to-green transition:
1. `the-query-budget-comes-from-the-hosts-truncation-report`
2. the cc22b namespace
3. `the-real-resolver-carries-the-per-encoding-ceiling-fn`
4. `the-penalty-scores-the-guards-through-the-contexts-model`
5. `without-a-penalty-model-the-default-config-degrades-to-embeddings`
6. the seam test namespace
7. the re-pointed cc27 and el5 tests
8. last, `the-library-index-reproduces-the-old-colbert-description-search`, whose frozen penalty scores must match

If the parity test fails, find the root cause of each differing value. Do not touch the fixture, the world or the comparison.

## Environment and runs
- **Focused tests only:** `clojure -M:dev:test -e "(require 'NS) (clojure.test/run-tests 'NS)"` for each namespace above, plus `domain-penalty-batch-relative-test`, `cc16-positive-signal-test` and `cc20-gate-form-test` (they must stay green), and `./scripts/lint.sh` (0) and `clojure -M:poly check`.
- Do not run the whole suite; the orchestrator runs the full gate.
- The checkpoint is cached. No downloads.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, the orchestrator's test files named above (except the re-pointing it lists), the parity support and fixture, `separation_goldens/`, and `fixtures/separation_oracle/`.
- The LLM reranker, `search-descriptions` and the recall path.
- colbert-service itself, and the reindex processors (a later slice deletes them).
- The library repository.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The full ORC gate: wide, port, oracle and goldens, load, lint, poly, and the spec.
- The 31a parity test with the real penalty.
- Mutation tests:
  - a split penalty model
  - the ceiling taken from settings instead of the encoding
  - the sort order dropped
  - the resolver ignoring the context
  - the degrade path broken
  - the `:truncated?` key misread
  - the property override ignored

## Report back
1. Files changed, with the re-pointed tests listed separately.
2. Focused test, lint and `poly check` output, pasted.
3. Red-to-green per test, honestly, including your own mis-steps.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes in `docs/ontology-separation/issues/BEHAVIOR-PRESERVATION.md`.
