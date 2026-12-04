# Handoff: ORC slice 24 (remove `colbert-service`; ORC's ColBERT uses run on the library's companion)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `slice/24-remove-colbert-service` (do not commit; the orchestrator commits after inspection). This brief is self-contained.

## Goal
Decision D1 made ColBERT an optional companion of the ontology library: `ai.obney.ontology.colbert`, in `../ontology-orc-support/companions/colbert`, on the root `:dev` alias as `ai.obney/ontology-colbert`. Slices 31a to 31e moved every production ColBERT use onto it:
- the description search and the family search read the library's late-interaction indexes on the companion's model
- the domain penalty scores texts through the context's `:domain-penalty-model`
- the query-length check uses the context's `:description-query-truncation`

orc-dev builds these context keys. ORC's own `colbert-service` brick is now unused except for:
- unused requires
- one dead signal of `hybrid-search`
- the dev scripts

Delete it, with everything that exists only for it.

**Hybrid search.** `hybrid-search`'s ColBERT signal is dead code: no production caller passes a ColBERT index. The arc's decision log already decided it goes. Hybrid search becomes the graph and embedding signals alone, which is what it did whenever `colbert-service` was absent.

**One defect found while mapping this slice (fix it here, because you rework the same code).** orc-dev's event store is in memory, yet orc-dev gives the library a fixed `:ontology/store-id` and keeps index snapshots on disk in `.orc-ontology-indexes/`. A store id names one event store, so every start of orc-dev is a new store with the old id.

Today this causes no visible fault, for one reason only: every fresh store declares the learning ontology, and that schema change forces a whole rebuild of each index. Reproduced: two starts, and the second run's search did not return the first run's description. The fix:
- every orc-dev start gets a new store id
- its derived indexes live in a directory of its own, removed when it stops
- a configured index root is used and kept

## What exists (written by the orchestrator, do not edit)
1. **`components/ontology-service/test/ai/obney/orc/ontology/no_colbert_service_test.clj`:**
   - **`no-colbert-service-is-installed`:** red. No `ai/obney/orc/colbert/interface.clj` on the classpath, `(integrations/load-provider! :colbert)` is nil, and `(integrations/capability :colbert :search-for-rrf)` is nil.
   - **`hybrid-search-fuses-the-graph-and-embedding-signals-alone`:** red. Requirements:
     - the default `:signals-enabled` is `#{:graph :embedding}`
     - `:batches-used` is `[:graph :embedding]`
     - there is no `:colbert-results` key and no `:colbert-rank` on any result
     - a request naming the `:colbert` signal, a `:colbert-index-id` or a `:colbert` weight gets the same results as one that does not
     - the batch variant behaves the same

     The equality assertions are green today. They guard preservation and must stay green.
2. **`development/test/orc_dev_ontology_context_test.clj`.** Run it with `load-file`, as shown under "Environment and runs".
   - **`every-orc-dev-start-is-a-new-store-with-its-own-indexes`:** red.
     - `(::dev/ontology-indexes system)` is a map with `:root`, the index directory.
     - The context carries the host context (see `host-context-present`).
     - After `dev/stop` the root no longer exists, and a second start has a different `:ontology/store-id`.
   - **`a-configured-index-root-outlives-the-process`:** red. With `-Dontology.index.root` set, `:root` is that directory, and it is kept, with its indexes, after stop.
   - **`the-bench-runner-gives-the-library-orc-devs-host-context`:** red.
     - `runner/create-context` carries the same host context.
     - Two contexts have different store ids.
     - An index snapshot written to the context's index store lands inside `(:runner/cache-dir ctx)`.
     - After `stop-context` that cache directory no longer exists.
3. **`scripts/tests/lint_package_disjointness_test.bb`:** red on two assertions.
   - `lint/add-on-packages` is `#{}`: `orc-colbert` was the last add-on package.
   - The real workspace derives six add-on components, without `colbert-service`.

   The fixture tests use a neutral `orc-addon` package through `with-redefs` and are green. They keep the package-overlap mechanism tested, and the mechanism **stays** (see the lint change below).
4. **`scripts/tests/lint_service_components_test.bb`:** red. The service allowlist has no `colbert-service`.
5. **Specs (done, do not edit):** `specs/colbert.allium` is deleted (the library's `ColbertCompanion` specifies the companion), and `specs/COVERAGE.md` and `specs/ontology.allium` are tended.

## Read first
1. `components/colbert-service/src/ai/obney/orc/colbert/interface.clj`: its `integration-capabilities` map is everything other bricks could reach. Only `:search-for-rrf` and `:search-for-rrf-batch` are still called, from ontology-service.
2. `components/integrations/src/ai/obney/orc/integrations/interface.clj`: the `providers` map.
3. `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:
   - `resolve-colbert-search-fn`, `colbert-search-concepts`, `resolve-colbert-search-batch-fn` and `colbert-search-concepts-batch` (around 2727–2795)
   - `fuse-and-enrich` (around 2799)
   - `graph-hits`, `qualify-index-hits`, `retrieval-concepts`, `hybrid-search`, `retrieval-hybrid-search-failures`/`-patterns` with their `interface-…` wrappers, and `hybrid-search-batch` (around 9589–9880)
4. `components/ontology-service/src/ai/obney/orc/ontology/interface.clj`: `hybrid-search`, `hybrid-search-batch`, `-failures` and `-patterns` (around 930–1017).
5. `bases/orc-dev/src/ai/obney/orc/orc_dev/core.clj`: the requires (lines 25–41), `default-ontology-store-id`, `ontology-store-id`, `ontology-index-root`, the `system` map, `::description-encoder`, `with-query-row-override` and `::context` (around 50–200).
6. `development/bench/runner.clj`: `create-context` and `stop-context` (around 112–180).
7. The companion's API, in `../ontology-orc-support/companions/colbert/src/ai/obney/ontology/colbert.clj`: `encoder` (AutoCloseable; no IO until first use), `model`, `query-truncation` and `score-texts`. Also ontology-service's `logic/penalty-model-rerank`, which reproduces exactly what `colbert-service`'s `rerank` returned (`[{:content :score :rank}]`, documents kept whole, 464 query rows) on the context's `:domain-penalty-model`.

## The change
### 1. Delete the brick and its packaging
- Delete `components/colbert-service/` and `projects/orc-colbert/`.
- `components/integrations/.../interface.clj`: remove `:colbert` from `providers`. Keep `load-provider!`'s `integration-capabilities` support: it is a general mechanism with its own fixture test (`fake_provider`).
- Root `deps.edn`: remove `orc/colbert-service` from `:dev` and `"components/colbert-service/test"` from `:test`. Keep `ai.obney/ontology-colbert`.
- `projects/orc/deps.edn`, `projects/orc-service/deps.edn` (`:test`) and `components/ontology-service/deps.edn` (`:test`): remove `colbert-service`. No ORC project adds the companion: it is a host dependency.
- `projects/orc-ontology/deps.edn`: correct the comment that says to add `orc-colbert` for a third retrieval signal. ColBERT is the ontology library's companion; a host adds it and declares its indexes.
- `workspace.edn`: remove the `"orc"` `:exclude ["colbert-service"]` entry, the `"orc-colbert"` entry and the LMDB comment block that explains them. The dossier under `docs/build-timeline/issues/lmdb-native-harness-crash/` stays as history. Fix any deps.edn comment that points at those workspace entries.
- `.github/workflows/tests.yml`: remove the "Run colbert brick tests" step and its comment. Rename the `isolated-tests` job from "ColBERT and development tests" to "Development tests", keeping the job id.

### 2. The lints (`scripts/`)
- **`lint_service_components.bb`:** remove `colbert-service` from `service-interfaces`.
- **`lint_package_disjointness.bb`:**
  - `add-on-packages` becomes `#{}`. Its docstring and the namespace docstring say no package is an add-on today: `orc-colbert`, the last one, was retired when ColBERT became a companion of the ontology library.
  - Keep the overlap mechanism.
  - The `REQUIRED:` message no longer cites colbert. Name the general mechanism instead: "declare an `integration-capabilities` map the integrations brick registers".

### 3. Hybrid search loses its dead ColBERT signal (ontology-service)
- In `hybrid-search`, `hybrid-search-batch`, `retrieval-hybrid-search-failures`/`-patterns` and the `interface-…` wrappers:
  - remove `:colbert-index-id`, the `:colbert` signal and weight, and the ColBERT results
  - default `:signals` to `#{:graph :embedding}` and `:weights` to `{:graph 1.0 :embedding 1.0}`
  - a request naming `:colbert` is ignored, as it was when the service was absent
- `fuse-and-enrich`: remove the ColBERT input, `:colbert-rank`, `:colbert-results` and `:colbert` in `:batches-used`. Everything else in the output is unchanged.
- Delete `resolve-colbert-search-fn`, `colbert-search-concepts`, `resolve-colbert-search-batch-fn`, `colbert-search-concepts-batch` and `qualify-index-hits`. `retrieval-concepts` is then needed only for the graph signal; keep its other behaviour.
- Fix the docstrings: the logic functions and the interface's `hybrid-search-batch`. Keep the docstrings elsewhere that name "the retired colbert-service" as the source of a preserved setting: they are accurate history.

### 4. orc-dev: one host-context function; a store id per start
- Remove the two `ai.obney.orc.colbert.*` requires.
- Add `(defn description-encoder [] …)`: the companion encoder at `description-encoder-options`. `::description-encoder` uses it.
- Add `(defn ontology-host-context [{:keys [encoder store-id index-store]}] …)`. It returns exactly the keys `::context` adds today: `:ontology/store-id`, `:ontology/index-store`, `:ontology/indexes` (family and description indexes on the description model), `:domain-penalty-model` and `:description-query-truncation`, with `with-query-row-override` applied as today. `::context` merges it.
- Add an Integrant key `::ontology-indexes`, which `::context` references. Init returns `{:store-id :index-store :root}`:
  - **`:store-id`:** the configured `:ontology-store-id` (a UUID string), else a fresh random UUID.
  - **`:root`:** the configured root (the `ontology.index.root` system property, else `:ontology-index-root` in the configuration), else a fresh temporary directory created for this start.
  - **`:index-store`:** `(index-store/directory-index-store root)`.

  Halt deletes `:root` recursively **only** when init created it. A configured root is never deleted.
- Remove `default-ontology-store-id` and `default-ontology-index-root`. Docstrings say that a store id names one event store, and that orc-dev's store is in memory, so each start is a new store. Configure a store id and an index root only for a durable store.

### 5. The bench runner uses orc-dev's host context
- Remove the `ai.obney.orc.colbert.*` requires.
- `create-context`:
  - make an encoder with `dev/description-encoder`
  - build an index store at `<cache-dir>/ontology-indexes` and a fresh random store id
  - merge `(dev/ontology-host-context …)` into `base-ctx` **before** the processors start, so the library's index processor and every search see the indexes
  - keep the encoder in the context, under a namespaced key, so stop can close it
- `stop-context`: close the encoder and delete the cache directory recursively. It now holds nested index directories, and the current loop deletes only top-level files.

### 6. Development files
For each file, re-grep and apply the first rule that fits. List each file with its rule.
- **Delete** a file that exists only to measure `colbert-service`'s own internals (its encoder, index store, `create-index!`, `penalize-candidates`):
  - `development/bench/cc16_shadow_rate.clj`
  - `development/bench/cc17_costs.clj`
  - `development/bench/cc17_query_lengths.clj`
  - `development/bench/cc17_search_latency.clj`
- **Repoint `colbert/rerank`** to `ai.obney.orc.ontology.core.logic/penalty-model-rerank` with the same arguments, on a context that carries `:domain-penalty-model` (the runner's):
  - `development/src/traffic_corpus_gen.clj`
  - `development/src/rs_p3_family_merge_probe.clj`
  - `development/bench/el5_colbert_separability_probe.clj`

  If a tool builds its own context, give it the runner's.
- **Remove `colbert/stop-bridge!` and the requires.** The runner's stop now closes the encoder. Files:
  - `el3_induced_fallback_probe`
  - `e3_children_verify`
  - `convergence_capture_verify`
  - `e1_behavioral_axis_proto`
  - `el2_grounded_rank_proto`
  - `el1a_convergence_proto`
  - `e2_rinject_render_proto`
  - `e4_corrected_experiment`
  - `el1b_convergence_capture_proto`
  - `runner`

  In `e3_children_verify`, the harness sanity line that counted `colbert/list-indexes` prints instead the number of descriptions the description index holds: `(:indexed (ai.obney.ontology.interface/index-status ctx learning-ontology-id description-index-id))`, with the learning ontology's id and `ontology/description-index-id`.

### 7. Tests (ontology-service and orc-service)
- **Remove the unused `ai.obney.orc.colbert.*` requires** from:
  - ontology-service: `el2_grounded_rank_test`, `family_leaf_on_domain_axis_test`, `rerank_failure_surfacing_test`, `reranker_test`, `rr1_reranker_timeout_resilience_test`, `rr3_structural_richness_cap_test`
  - orc-service: `cc23_classification_observability_test`, `deterministic_ontology_e2e_test`, `real_llm_adaptive_loop_e2e_test`, `rr_cfg_auto_classify_rerank_model_test`

  Correct the docstrings that name `colbert/search` as the stubbed seam (`family_leaf_on_domain_axis_test`, `cc23_classification_observability_test`) to name the real one.
- **Delete `retrieval_colbert_seam_test.clj`:** its subject is the deleted seam.
- **`retrieval_batch_test.clj`:** keep its intent, that a batched hybrid search equals the single searches query for query, on the signals that remain. Remove only what tests the ColBERT batch.
- **`ontology_id_scoping_test.clj`** (`public-queries-and-hybrid-search-preserve-graph-identity`): keep its intent, that hybrid search keeps each concept's ontology identity, on the graph and embedding signals. Remove the index-hit redefs and the `:colbert-rank` assertion.
- Re-grep `components`, `bases`, `projects`, `development` and `scripts` for every `ai.obney.orc.colbert`, `colbert-service` and `orc-colbert` reference. Every remaining hit must be history (a docstring or comment naming the retired service as the source of a setting) or data (fixtures and EDN results). List them.
- If a test's intent cannot be kept, **stop and report it**.

## TDD
Work one test at a time and report each red-to-green transition:
1. `no-colbert-service-is-installed`: sections 1 and 7's requires, so every namespace still loads.
2. `hybrid-search-fuses-the-graph-and-embedding-signals-alone`: section 3, with `retrieval-batch-test` and `ontology-id-scoping-test` re-pointed.
3. `every-orc-dev-start-is-a-new-store-with-its-own-indexes`, then `a-configured-index-root-outlives-the-process`: section 4.
4. `the-bench-runner-gives-the-library-orc-devs-host-context`: section 5.
5. The two bb lint tests: section 2.
6. The development files: section 6.

## Environment and runs
- **Focused tests only:**
  ```
  clojure -M:dev:test -e "(require 'NS) (clojure.test/run-tests 'NS)"
  ```
  For:
  - `ai.obney.orc.ontology.no-colbert-service-test`
  - every test namespace you change
  - `retrieval-batch-test` and `ontology-id-scoping-test`

  The development test:
  ```
  clojure -M:dev:test -e "(load-file \"development/test/orc_dev_ontology_context_test.clj\") (clojure.test/run-tests 'orc-dev-ontology-context-test)"
  ```
  The lints: `bb scripts/tests/lint_package_disjointness_test.bb` and `bb scripts/tests/lint_service_components_test.bb`.
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `clojure -M:poly check`
  - a load check of every test namespace in ontology-service and orc-service
  - a load of every development file you changed (`load-file` each, then call nothing)
- **Do not run:** the whole suite, the goldens, or anything that loads the ColBERT checkpoint.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `docs/`, the orchestrator's test files listed above, `separation_goldens/`, `fixtures/` and EDN result files.
- The library repository, sormo and orc-sessions. orc-sessions still names `colbert-service`; its migration is a later slice.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- **The full gate**, plus `clojure -M:poly test` on the aggregate `orc` project's classpath and `clojure -Stree` on `projects/orc`.
- **orc-dev live, twice:**
  - record a description, recall it, and score a domain penalty on the real companion
  - check that the second start has a new store id
  - check that the first start's index directory is gone
- **The bench runner live:** `runner/start!` seeds the corpus, and a description search finds the seeds.
- **Mutation tests:**
  - the `:colbert` provider kept
  - the ColBERT signal kept
  - the fixed store id restored
  - an owned root kept at halt, or a configured root deleted
  - the runner without the host context
  - the cache directory deleted only one level deep

## Report back
1. Files changed or deleted (source, tests with their rule, development files with their rule, build and CI files).
2. Focused test, lint, load and `poly check` output, pasted.
3. Red-to-green per test, honestly.
4. The re-grep's remaining hits, each classified as history or data.
5. Any test whose intent you could not keep, with evidence.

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

**Behaviour preservation.** Every ORC behaviour stays identical except the two decided changes:
1. Hybrid search no longer has a ColBERT signal.
2. orc-dev's derived indexes belong to one start.

Description search, the family search and the domain penalty are unchanged.
