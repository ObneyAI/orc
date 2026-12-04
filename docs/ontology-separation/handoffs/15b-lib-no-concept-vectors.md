# Handoff: library slice 15b (a concept carries no vector; search and import resolution read a host's vector index)

You are a fresh implementation agent in the **ontology library** (`ObneyAI/ontology`), a standalone Clojure library on Grain. The worktree is `/Users/darylroberts/Desktop/Code/ontology-sep-15b`, branch `slice/15b-no-concept-embeddings`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
Decision D11: embeddings are **derived index data**. Slice 15a built the index layer. A host defines vector indexes in its context, under `:ontology/indexes` with `{:kind :vector :fields [...] :embedder <Embedder>}`, plus `:ontology/store-id` and `:ontology/index-store`. Search's embedding signal already reads such an index; see `index_layer_test.clj`. But concepts still carry `:embedding` and `:embedding-model`, and two old paths still use them:
- search's `:embed-query` with `:embedding-model`, compared with the vectors stored on concepts
- import resolution's semantic matching, which compares vectors the caller supplies on incoming and stored concepts

This slice removes vectors from concepts entirely. Search's embedding signal then reads only a vector index, and import resolution matches by meaning through a vector index. ORC, the main consumer, no longer writes or reads concept vectors (its slice 23).

**Generality.** Tests use non-ORC fixtures (woodworking, plants). No ORC vocabulary enters the library.

**The spec** (`specs/ontology.allium`, already tended; the coverage ledger `specs/test-coverage.json` is updated for it), verbatim:

```
    @invariant DerivedIndexes
        ... Indexes are isolated by store, tenant, definition and model. A
        -- concept carries no vector: a request that names one is rejected by
        -- name, and history recorded when concepts carried vectors reads
        -- without them.

    (SearchValidityAndDeterminism)
        -- A vector index's embedder is called only with supplied query text.

    @invariant DeterministicResolutionAndMerge
        -- Explicit resolution policy combines exact identity, normalized labels
        -- and type-compatible matching. Both normalized-label and semantic matching
        -- require the same entity type. Semantic matching embeds each incoming
        -- concept's text with a vector index the host defines and compares it
        -- with that index, caught up to the import; with several vector indexes
        -- the policy names one, and a similarity threshold with no vector index
        -- is rejected, while label matching works as before. Existing manual
        -- identities remain canonical.
        -- A supplied similarity threshold must be finite and between zero and one.
```

`embedding` and `embedding_model` are gone from `ConceptDefinition`, `ConceptChanges` and the `Concept` entity, and from the `CreateConcept` and `UpdateConcept` rules. `embed_query` and `embedding_model` are gone from the search request.

## What exists (written by the orchestrator, do not edit)
`test/ai/obney/ontology/no_concept_vectors_test.clj`. All of its tests are red today except where noted:
- **`a-request-that-names-a-vector-is-rejected-by-name`:**
  - `create-concept!`, `update-concept!` changes, a `grain/prepare` `:create-concept` operation and an `import-contribution!` concept are each `incorrect` when they name `:embedding` or `:embedding-model`, and the error names the key
  - nothing is written
- **`a-search-reads-vectors-only-from-a-vector-index`:**
  - a search with `:embed-query` and `:embedding-model` is rejected naming `:embed-query`
  - with `:embedding-model` alone it is rejected naming it (already true)
  - with neither and no vector index, the embedding signal is rejected naming `embedding` (already true)
- **`history-recorded-with-vectors-on-concepts-reads-without-them`:** events an earlier library recorded with vectors (`:embedding` and `:embedding-model` on a `:ontology/concept-created` and inside a `:ontology/concept-updated`'s `:changes`) are appended raw to a fresh tenant. The concept then reads, through `get-concept-by-uri`, `get-concepts` and `export-snapshot`, with its history applied and no vector.
- **`stripping-vectors-raised-the-projection-generation`:** `projection/projection-generation` is at least 4. It is 3 today.
- **`import-resolution-compares-meaning-through-a-vector-index`:**
  - the setup is one vector index over labels, with a text embedder in which Tree and Forest have cosine 0.8
  - importing Forest with `{:match-labels? true :similarity-threshold 0.79}` resolves it to the existing Tree, as a `"semantic"` match
  - at 0.81 it does not resolve
  - the index must be caught up to the import, because Tree was written just before it
- **`import-resolution-names-its-index-when-there-are-several`:** with two vector indexes, a threshold with no `:index` in the policy is rejected naming `index`, and `:index :meaning` resolves.
- **`without-a-vector-index-resolution-matches-labels-alone`:** with no vector index, a policy with a similarity threshold is rejected naming `index`. `{:match-labels? true}` alone still resolves an equal label.

## Read first
1. **`src/ai/obney/ontology/interface.clj`:**
   - `create-concept!` and `update-concept!`: their docstrings list `:embedding` and `:embedding-model`
   - `search`: its `:embed-query` and `:embedding-model` options, around 856–900
   - `import-contribution!` (around 443): its resolution policy
   - `catch-up-index!`
2. **`src/ai/obney/ontology/core/schemas.clj`:** the concept fields set (line 16), the concept schemas (around 210 and 240), and the search request (around 468–480).
3. **`src/ai/obney/ontology/core/commands.clj`:**
   - the select-keys around 338 and 349
   - `prepare-contribution` (around 614)
   - the resolution path around 619–645
   - the footprint classification of imports that resolve "by label or embedding" (around 178)
4. **`src/ai/obney/ontology/core/state.clj`** (around 294): the fields a concept projection keeps.
5. **`src/ai/obney/ontology/core/operations.clj`** (around 490–600): the embedding signal, the index path and the stored-vector path.
6. **`src/ai/obney/ontology/core/indexes.clj`:** `embedding-key`, the `:embeddings` buckets in `concept-entry`, and `resolution-candidates`.
7. **`src/ai/obney/ontology/core/entity_resolver.clj`:** `resolve-incremental` and `resolve-within-batch`, the semantic comparison.
8. **`src/ai/obney/ontology/core/index_layer.clj`:** how a vector index is resolved from the context, how it is caught up, and how a definition's fields give a concept's text.
9. **`src/ai/obney/ontology/core/projection.clj`:** `projection-generation`.
10. **`test/ai/obney/ontology/index_layer_test.clj`:** a fake embedder, and a vector index in a test context.

## The change
1. **No vector on a concept.**
   - Remove `:embedding` and `:embedding-model` from every concept request schema and allow-list: create, update changes, prepare operations and import concepts. Unknown-key rejection then names them.
   - Remove them from the projection's kept fields, so state never holds them.
2. **Legacy history is stripped on apply.**
   - Applying a `concept-created`, a `concept-updated` (inside `:changes`) or an imported concept that carries them keeps everything else and drops the two fields.
   - Raise `projection-generation` to 4, because reducer output changed.
3. **Search.**
   - Remove `:embed-query` and `:embedding-model` from the request schema and from the embedding signal. The signal is served only by a vector index, by the existing rules: `:index`, or the context's only vector index.
   - The unservable-signal message names what is missing: query text or a vector index.
   - Remove the stored-vector comparison path.
4. **Indexes.** Remove `embedding-key`, the `:embeddings` buckets and the embedding part of `resolution-candidates`. Label candidates stay.
5. **Import resolution by meaning.**
   - **When it runs.** When the resolution policy has `:similarity-threshold`, semantic matching needs a vector index: the policy's new optional `:index` (an index id), else the context's only vector index.
   - **Refusals.**
     - Several vector indexes and none named: `incorrect`, naming `:index`.
     - None at all with a threshold: `incorrect`, naming `:index`.
     - With `{:match-labels? true}` and no threshold, resolution matches labels only, as before.
   - **What it compares.**
     - Catch the index up to the current head before comparing.
     - Embed each incoming concept's covered text (the index definition's fields applied to the incoming concept) with the index's embedder.
     - Compare it by cosine with the index's entries for concepts of the same ontology and entity type.
   - **The rest is unchanged:** threshold semantics, match records (`"semantic"`, `:similarity-score` in [0,1]), canonical selection, collapse refusal and conflict report. Feed the resolver vectors held only in memory during the import; never store them.
   - **Both paths.** This applies to `import-contribution!` and to a prepared `:import-contribution` operation.
   - **Footprint.** An import that resolves by meaning keeps the whole-ontology guard that resolution by label takes.
6. **Docstrings and docs.**
   - Update the interface docstrings for `create-concept!`, `update-concept!`, `search` and `import-contribution!`, including the policy's `:index`.
   - Update the README where it describes vectors on concepts or `:embed-query`.
7. **Existing tests.** For each test, apply the first rule that fits, keep each test's intent, and list each file with its rule:
   - **Delete** a test whose subject is a removed mechanism: vectors on concepts, the `:embed-query` path, or the `:embeddings` buckets.
   - **Re-point** a test that used `:embed-query` or concept vectors only to drive the embedding signal onto a vector index with a fake embedder, as `index_layer_test.clj` does.
   - **Re-point** semantic resolution tests that supplied vectors (for example `resolution_test.clj`) onto a vector index with a text embedder that gives each text the vector the test supplied before, as `no_concept_vectors_test.clj` does. Keep every threshold and boundary case, the large and tiny components included.
   - **Drop the vector fields** from property, mutation and schema tests that only carried them along.
   - Keep `specs/test-coverage.json` passing: replace every reference to a test you delete or rename, so each obligation keeps a test that covers it (`python3 scripts/check_obligations.py`).
   - `scripts/mutation_audit.clj`: if any of its mutations target removed code, retarget or remove them, and list them.
   - Never weaken a test. If an intent cannot be kept, stop and report it.

## TDD
Work one test at a time, running each red before its change, and report each red-to-green transition:
1. `a-request-that-names-a-vector-is-rejected-by-name`
2. `history-recorded-with-vectors-on-concepts-reads-without-them` and `stripping-vectors-raised-the-projection-generation`
3. `a-search-reads-vectors-only-from-a-vector-index`
4. `without-a-vector-index-resolution-matches-labels-alone`
5. `import-resolution-compares-meaning-through-a-vector-index`
6. `import-resolution-names-its-index-when-there-are-several`
7. The re-pointed existing tests.

## Environment and runs
- **Focused tests:** `clojure -M:test NS ...` takes namespace names. Run:
  - `ai.obney.ontology.no-concept-vectors-test`
  - every namespace you change
  - the neighbours: `index-layer-test`, `index-layer-more-test`, `resolution-test`, `search-test`, `signals-test`, `signals-more-test`, `import-options-test`, `boundary-test` and `grain-test` (namespaces under `ai.obney.ontology.`)
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `python3 scripts/check_obligations.py` (`"status": "pass"`)
  - `allium check specs/ontology.allium`
- You may run the whole suite once at the end (`clojure -M:test`); the orchestrator runs it and `scripts/verify-tests.sh` again.
- Temporary files go only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/ontology.allium`: report a spec problem, classified, instead.
- The orchestrator's test file.
- The ORC repository and other repositories.
- `specs/test-coverage.json` is yours only for test references (section 7), not for obligations or the spec hash.

## Live QA the orchestrator will run
- **The whole library suite**, plus `scripts/verify-tests.sh`.
- **ORC's gate** against this library, built from this worktree.
- **Mutation tests:**
  - a vector kept on apply
  - the generation not raised
  - `:embed-query` accepted
  - resolution not catching the index up
  - the entity-type check dropped in semantic matching
  - the `:index` requirement dropped

## Report back
1. Files changed or deleted, each test file with its rule.
2. Outputs, pasted: focused tests, lint, obligation check, `allium check`, and the full suite if you ran it.
3. Red-to-green per test, honestly.
4. Any test whose intent you could not keep, with evidence, and any spec divergence, classified.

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

**Generality (library slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the library (P2).
