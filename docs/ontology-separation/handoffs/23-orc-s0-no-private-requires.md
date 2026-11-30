# Handoff: ORC slice 23 (S0: ORC reaches the library only through its public interface; ORC stores no concept embedding and keeps no concept search of its own)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `slice/23-s0`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
The ontology library is separated from ORC. ORC may use only its public namespaces (`ai.obney.ontology.interface`, `.grain`, `.index-store`, `.late-interaction`, `.reranker` and the companions), never anything under `ai.obney.ontology.core`. Decision D11 also makes embeddings derived index data that a host supplies through an Embedder and a vector index: the library is about to drop `:embedding` and `:embedding-model` from concepts (library slice 15b, which lands after this one).

An orchestrator survey found that inside ORC's production code, every remaining private call and every write or read of a vector stored on a concept is **dead**:
- `graph/...` in `interface.clj` and `core/logic.clj`
- `entity-resolver/cosine-similarity` in `core/logic.clj`
- the unused require in `core/queries.clj`

No learning path (classification, harvest, nearest families, description search, R-Inject, consolidation) reads a stored `:embedding` or calls a private namespace. The only live user outside ORC is the sibling repository sormo:
- `hybrid-search` with `:signals #{:embedding}`
- the `:ontology/embed-concepts-batch` command

sormo pins its own ORC version and moves to the library's search and vector index when it upgrades (slice 38). So this slice deletes it all and adds a durable static check.

**The spec** (`specs/ontology.allium`, already tended, surface `SemanticMemory`), verbatim:

```
    @guarantee ConceptSearchIsTheLibrarys
        -- ORC stores no embedding on a concept and keeps no concept search of
        -- its own: searching an ontology's concepts by structure or by meaning
        -- is the ontology library's search, over the vector and late-interaction
        -- indexes a host defines. ORC reaches the library only through its
        -- public interface, never its internal namespaces.
```

**Out of this slice; do not change them.** These are ORC's own copies of library algorithms on live paths, and they move in a later slice with a measured parity check:
- classify-task's `rrf-fuse` and its `rrf-k` (logic around 4450)
- the domain penalty's DJL embedding fallback: `embedding-embed-text`, `embedding-embed-texts-batch` if the scorer uses it, `default-model-id`, `embedding-cosine-similarity`, `dot-product`/`magnitude`, `batch-embedding-scorer`, `make-batch-scorer`, `make-scorer`/`embedding-scorer`, `colbert-backend-or-degrade`
- the D6-kept field-selection helpers `detect-embedding-fields` and `detect-embedding-fields-heuristic`, and the two code-function registrations at the end of `interface.clj` (`extract-field-metadata` and `filter-embeddable-fields`)

## What exists (written by the orchestrator, do not edit)
1. **`scripts/tests/lint_no_private_ontology_requires_test.bb`.** It is red: the lint does not exist yet. It loads `scripts/lint_no_private_ontology_requires.bb`, namespace `lint-no-private-ontology-requires`, and requires:
   - **`(lint-source path source)`** returns one violation per private reach:
     - a require of `ai.obney.ontology.core` or any `ai.obney.ontology.core.*`, including prefix-list form
     - a `require` call
     - a qualified symbol in such a namespace
     - a keyword in such a namespace
   - **Strings are ignored**, as are ORC's own `ai.obney.orc.ontology.core.*` namespaces and the library's public namespaces.
   - **No exemption** for test, development or base code.
   - **`(-main)`** with no arguments scans the default roots (`components`, `bases`, `projects`, `development`) and returns 0 on the real workspace.
   - Follow the shape of `scripts/lint_no_declare.bb`: rewrite-clj, a `default-roots`, `lint-source`, and a `-main` that prints `OK: …` or one line per violation and returns an exit code.
2. **`components/ontology-service/test/ai/obney/orc/ontology/no_stored_embeddings_test.clj`.** It is red. It requires:
   - none of `:ontology/embed-concept`, `:ontology/embed-concepts-batch` or `:ontology/configure-embedding-model` is a command
   - none of these resolves in `ai.obney.orc.ontology.interface`:
     - search: `hybrid-search` (and `-batch`, `-failures`, `-patterns`), `semantic-search-concepts`
     - embeddings: `get-concept-embedding`, `get-all-concept-embeddings`, `embedding-statistics`, `get-embedding-config`, `embedding-events`
     - library re-exports: `bfs-spreading-activation`, `link-expansion`, `compute-rrf-scores`, `merge-batches`, `quick-search`, `expand-concept-neighborhood`, `concepts->graph`, `apply-temporal-scoring`
   - the `:ontology :hybrid-search` capability is nil
   - `:ontology/hybrid-search`, `:ontology/semantic-search` and `:ontology/get-concept-embedding` are not queries (already true)
3. **`no_colbert_service_test.clj`:** I removed its hybrid-search test.
4. **Specs:** tended. Do not edit.

## The change
Re-grep `components`, `bases`, `projects`, `development` and `scripts` before each deletion. Delete every caller-free wrapper with its target.

### 1. The lint
- Write `scripts/lint_no_private_ontology_requires.bb` to pass its test.
- Run it from `scripts/lint.sh`, next to the other `bb scripts/lint_*.bb` lines.
- Add it to the script list that `scripts/tests/pre_commit_test.py` copies into its fixture repository. A lint that `lint.sh` runs but the fixture does not copy breaks all 30 hook tests (found in slice 24).

### 2. Delete from `components/ontology-service/src/ai/obney/orc/ontology/`, with their schemas, docstring references and interface wrappers
- **The private requires:**
  - `ai.obney.ontology.core.graph` in `interface.clj`, `core/queries.clj` (unused) and `core/logic.clj`
  - `ai.obney.ontology.core.entity-resolver` in `core/logic.clj`
- **The library re-exports and their interface wrappers:**
  - `interface-bfs-spreading-activation`, `interface-link-expansion`, `interface-compute-rrf-scores`, `interface-merge-batches`, `interface-quick-search`
  - `build-static-concept-graph`, `get-all-static-relationships` (if it has no other caller)
  - `retrieval-expand-concept-neighborhood`, `interface-expand-concept-neighborhood`, `expand-from-problem-type`
  - `concepts->graph` and `apply-temporal-scoring` in `interface.clj`
  - `build-concept-graph`
- **ORC's hybrid search:**
  - `hybrid-search`, `hybrid-search-batch`, `retrieval-hybrid-search-failures`/`-patterns` and their `interface-…` wrappers
  - the private `fuse-and-enrich`, `hit-key`, `graph-hits` and `retrieval-concepts`, where nothing else uses them
  - the `:hybrid-search` capability entry
  - the query schemas `:ontology/hybrid-search` and `:ontology/semantic-search`
- **Concept embeddings:**
  - `embed-stored-concept!`; the commands `:ontology/embed-concept`, `:ontology/embed-concepts-batch` and `:ontology/configure-embedding-model` with their schemas; the `:ontology/embedding-model-configured` event and its emitter
  - `embed-concepts-batch!`, `concept->embedding-text-multi-field`, `find-most-similar`, `search-concepts-by-embedding`
  - `read-models-get-all-concept-embeddings`, `get-concept-embedding`, `queries-get-all-concept-embeddings`, `retrieval-semantic-search-concepts`, `interface-semantic-search-concepts`
  - the `:ontology/get-concept-embedding` query schema
- **Read models with no event source:**
  - the `:ontology/embedding-config` read model, `embedding-config*`/`embedding-config`, `get-embedding-config` and its read-model schema
  - the `:ontology/ontology-embedding-state` read model, `ontology-embedding-state*`, `ontology-embedding-events` and the helpers only it uses
  - `embedding-statistics`
  - `read-models-embedding-events`/`interface-embedding-events`/`embedding-events`
- **Event schemas nothing emits:** `:ontology/concept-embedded`, `:ontology/tree-profile-embedded`, `:ontology/evaluation-embedded`, `:evolutionary/concepts-embedded` and `:evolutionary/concepts-embedding-updated`.
  - Grain validates events only on append, so recorded history stays readable.
  - **Keep** any name that the D10 alias table or a test names as a legacy learning name. Check `core/names.clj` and `scripts/lint_legacy_ontology_names.bb`.
- **Dead embedding helpers outside the domain penalty:**
  - `embedding-concept->embedding-text`, `interface-get-embedding-model`, `close-all-embedding-models!`, `analyze-concept-schema`, `normalize-vector`
  - the field-analyser workflow: `analyze-fields-for-embedding`, `build-field-analyzer!`, `embed-with-fields`, `analyze-and-embed`, `detect-embeddable-fields`, `interface-detect-embeddable-fields-heuristic`, and their interface wrappers
  - Keep anything the domain penalty, the D6-kept helpers or a code-function registration still uses, and say which.

### 3. Tests
For each test, re-grep and apply the first rule that fits. List each file with its rule.
- **Delete a test whose subject is a deleted mechanism**, with the mechanism:
  - `retrieval_batch_test.clj` and `embedding_contribution_integration_test.clj`
  - in `ontology_id_scoping_test.clj`: `concept-embedding-identity-and-filtering`, and the hybrid-search and embedding parts of `public-queries-and-hybrid-search-preserve-graph-identity` (keep its query parts)
  - `integration_verification_test.clj` `concept-embeddings-preserve-ontology-id`: a library behaviour that 15b removes
  - `core_test.clj` `build-concept-graph-integration-test`
  - in `persisted_evidence_schema_test.clj`: the embed-command and get-concept-embedding schema assertions, and the assertion on the private library key `:ai.obney.ontology.core.api-schemas/contribution-request` (the S0 lint bans it)
  - `evolutionary_resolution_regression_test.clj`: both tests test the library's private `entity-resolver` and `graph-evolver`, which belong in the library's own suite
- **Keep a test that rules a mechanism out** (no `:ontology/concept-embedded` event, no `:embedding` on a family), and the domain-penalty embedding-scorer tests.

### 4. Development files
- `development/bench/el1b_convergence_capture_proto.clj` requires `ai.obney.ontology.core.graph` for `compute-rrf-scores`. Repoint it to the public `ai.obney.ontology.interface/fuse`, or delete the probe if it exists only for that. Say which.
- Re-grep `development/` for anything else you delete.

## TDD
Work one test at a time and report each red-to-green transition:
1. `lint_no_private_ontology_requires_test.bb`, all but its workspace test: write the lint.
2. `no-command-writes-an-embedding-onto-a-concept`
3. `orc-keeps-no-concept-search-of-its-own`
4. The lint test's `the-workspace-reaches-no-private-library-namespace`: the deletions in sections 2 to 4.

## Environment and runs
- **Focused tests only:**
  ```
  clojure -M:dev:test -e "(require 'NS) (clojure.test/run-tests 'NS)"
  ```
  For `no-stored-embeddings-test`, `no-colbert-service-test`, every test namespace you change, and these neighbours:
  - `ontology-id-scoping-test`
  - `persisted-evidence-schema-test`
  - `el5-domain-penalty-test`
  - `domain-penalty-colbert-seam-test`
  - `learning-domain-penalty-model-test`
  - `learning-nearest-families-test`
  - `rs3-domain-child-birth-test`
- **Scripts:**
  - `bb scripts/tests/lint_no_private_ontology_requires_test.bb`
  - `python3 -m unittest scripts.tests.pre_commit_test` (all 30)
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `clojure -M:poly check`
  - a load check of every test namespace in ontology-service and orc-service, and of each changed development file
- Temporary files go only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`.
- Use Python or the Edit tool for edits; BSD sed lacks `\?`. The lint bans code comments and `declare`.
- **Do not run** the whole suite or the goldens.
- **JVMs:** one at a time, and leave no JVM or background task running.

## Do NOT touch
- `specs/`, `docs/`, the orchestrator's test files, `separation_goldens/` and `fixtures/`.
- The library repository, sormo and orc-sessions.
- The out-of-slice live code listed above.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- **The full gate**, with the replay-parity oracle and the goldens identical. The goldens exercise the domain penalty's embedding scorer, which must be untouched.
- **orc-dev live:** a description search and a domain penalty.
- **Mutation:** a private require reintroduced in src, test, or a development file.

## Report back
1. Files changed or deleted (source, tests with their rule, development files with their rule, scripts).
2. Outputs, pasted: focused tests, lint test, pre-commit suite, lint, load and `poly check`.
3. Red-to-green per test, honestly.
4. Anything you kept that looks dead, with the reason.
5. Spec divergences, classified.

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

**Behaviour preservation.** Every live ORC behaviour stays identical. Only dead code and sormo-only paths go; sormo migrates in slice 38.
