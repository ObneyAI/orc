# Handoff: slice 30c (ORC: domain-family nearest through the library's search, the birth embedding through a derived index)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
`nearest-families`, the candidates the domain-family merge judge sees, reads the **learning ontology** through the ontology library's **public API**, with the same ranking rules as today.
- **Graph signal:** spread from the ranking's tree classes over hierarchy links.
- **Embedding signal:** over a derived **vector index of the families' birth descriptions**.
- **Fusion:** reciprocal rank, as before.
- **The mint no longer embeds into the managed graph.**
- **ORC's runtime context defines the index and its embedder**, through the library's `embed-djl` companion.

The spec, excerpted verbatim (ORC's `specs/ontology.allium`, then the library's DerivedIndexes):

```
    @invariant DomainFamilyDescribesItselfFromBirth
        -- A family is born with a rich, self-contained self-description through
        -- the claim path: its purpose (subject matter, material, output kind —
        -- drawn from the verdict's reasoning and the task), the shape it was born
        -- under and that shape's role, the signature that minted it, and the
        -- slots that fill as evidence lands (worked pattern, successes,
        -- failures, related families); its concept is embedded at birth so the
        -- hybrid search over the tree-class ontology (graph proximity and
        -- embedding similarity, rank-fused) finds it by meaning. Retrieval and
        -- the merge judge compare substance, never labels alone (grill C2).

    @invariant DerivedIndexes
        -- An index is derived data, never a fact about a concept. A host
        -- defines each index: which fields of which classes it covers, and the
        -- embedder that turns their text into vectors. Building, catching up
        -- or rebuilding an index never writes a graph event and never changes a
        -- revision or a guard. A change of embedding model builds a new index
        -- from the concepts' text, with no event written to any concept.
        -- Indexes are isolated by store, tenant, definition and model.
```

## What exists (read these)
- **`nearest-families`** (`components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`, around `(defn nearest-families`).
  - It seeds `tree-class:<id>` for each `:tree-class` candidate in the ranking and calls `hybrid-search*`, the `:ontology :hybrid-search` capability. The options are `:seed-uris`, `:query-text` (the signature plus the reasoning, trimmed), `:scope :tree-class`, `:min-similarity 0.0` and `:limit (* 4 merge-candidate-count)`, with default signals and weights.
  - It keeps results that are families, re-reads each label and description, takes `merge-candidate-count` (default 5, from the ctx), and puts the `:proposed` family first.
  - Read `hybrid-search`, `bfs-spreading-activation`, `fuse-and-enrich` and the embedding path it uses, for the exact semantics:
    - the graph signal is a BFS over broader, narrower and related, decay 0.6, max-depth 2, min-activation 0.01, the top `2 × limit`;
    - the embedding signal is cosine over concepts' stored `:embedding`, keeping scores ≥ 0.0, the top `2 × limit`;
    - fusion is RRF. Confirm its k and weights from the code.
- **Slice 30a's family reads** (`learning-family-concept`, `learning-families` and friends) already tell a family apart in the learning ontology, by the class `learning:DomainFamily` with its label and its birth description as `:description`.
- **The managed graph conflates a tree class with the observed tree of the same id.** In the learning ontology, the observed tree `learning-target:tree-fingerprint:<id>` carries the `learning:instanceOf` link to its parent tree class, while `learning-target:tree-class:<id>` carries the families (incoming `skos:broader`). So from a candidate id the managed BFS reached the parent and the parent's families. Reaching them here needs both forms of the id as seeds.
- **`mint-domain-child`** (`commands.clj`):
  - It embeds the birth description with `logic/embedding-embed-text`;
  - writes `:embedding` and `:embedding-model` onto the managed child concept;
  - appends an `:ontology/concept-embedded` audit event, which nothing reads.
- **The library** (`ai.obney.ontology.interface` and `ai.obney.ontology.embedder`, at `:local/root` `../../../ontology-orc-support`):
  - `expand` (seeds, `:properties`, `:direction`, `:decay`, `:max-depth`, `:min-activation`, `:max-results`, `:weights`; the default weights are `skos:broader` 0.9 and `skos:narrower` 0.85, and a followed relationship weighs by the property of its view, so the incoming view of a predicate with a registered inverse weighs as that inverse);
  - `search` with `:signals #{:embedding}` and `:index`, whose single-signal `:score` is the cosine;
  - `fuse`;
  - `catch-up-index!` and `index-status`;
  - the index context keys `:ontology/store-id`, `:ontology/index-store` (`index-store/directory-index-store`) and `:ontology/indexes`.
  - The companion `companions/embed-djl` (`ai.obney.ontology.embed-djl/embedder`, MiniLM by default, `AutoCloseable`) embeds exactly as ORC's `embedding-embed-text` does: the same model, the same 8000-character cap, doubles.
- **ORC's runtime context** is the Integrant `::context` in `bases/orc-dev/src/ai/obney/orc/orc_dev/core.clj`. Processors, commands and queries receive it merged.
- **The orchestrator's tests:** `components/ontology-service/test/ai/obney/orc/ontology/learning_nearest_families_test.clj`, **red now**. Its context defines the family index under `logic/family-index-id`, with a fixed-vocabulary fake embedder.

## Design you must follow
1. **`logic/family-index-id`**, the index id ORC uses for families. Its definition is `{:kind :vector :fields [:description] :classes ["learning:DomainFamily"] :embedder e}`.
2. **The schema registers `learning:hasInstance` as the inverse of `learning:instanceOf`,** in `core/learning_ontology.clj`. That way, as with `skos:broader` and `skos:narrower`, a step up an `instanceOf` link weighs 0.9 and a step down weighs 0.85. Pass these weights to `expand`. Update the schema test only where it pins the old schema, and report it.
3. **`nearest-families`:**
   - **Seeds:** for each `:tree-class` candidate id, those of `learning-target:tree-class:<id>` and `learning-target:tree-fingerprint:<id>` that exist. With no seeds, there is no graph signal.
   - **Graph:** `expand` over the learning ontology with properties `skos:broader` and `learning:instanceOf`, direction `:both`, decay 0.6, max-depth 2, min-activation 0.01, and `:max-results` `2 × limit`. Mirror what the managed BFS list held, seeds and non-family nodes included or not, and report your reading.
   - **Embedding,** when the context defines `logic/family-index-id`: `search` with `:signals #{:embedding}`, `:index` the family index, the same query text and `:limit` `2 × limit`, keeping results with `:score` ≥ 0.0.
   - **Fusion:** `fuse` the two lists with the managed weights and k.
   - **Then:** keep families, read the label and description from the learning ontology, apply the bound, and put the proposed family first, all exactly as now.
   - **Without the family index** in the context, the graph signal ranks alone.
   - **Failure:** an anomaly from the library throws, as `hybrid-search*`'s did; the caller reads it as `:unknown`.
4. **`mint-domain-child`** stops embedding: no `embedding-embed-text` call, no `:embedding` or `:embedding-model` on the managed concept, and no `:ontology/concept-embedded` event. Its managed concept and edge stay until slice 33. The family's birth description reaches the index through catch-up, because it is the family target's `:description`.
5. **ORC's runtime context** (`bases/orc-dev`):
   - add `:ontology/store-id`, a stable UUID from configuration, with a documented default;
   - add `:ontology/index-store`, a directory store under a configured root, with a documented default such as `.orc-ontology-indexes`, overridable by a system property as ColBERT's index root is;
   - add `:ontology/indexes {logic/family-index-id ...}`, with an `embed-djl` embedder made once by an Integrant component and closed on halt.
   - `ontology-service`'s `deps.edn` gains the companion at `:local/root "../../../ontology-orc-support/companions/embed-djl"`.
   - Test harnesses stay without the index. In them `nearest-families` is graph-only.
6. **Leave `hybrid-search` itself, its other callers and the goldens alone.** The orchestrator will update the golden harness's nearest replay, which today wraps `hybrid-search*`, to the new mechanism. Do not edit the harness or the golden. Report the exact lists your graph and embedding steps produce for the golden's inputs, so the orchestrator can compare them with the golden's recorded ranks; run a scratch copy outside the repo if you need to.

## Tests
- Make the orchestrator's tests green without editing them.
- Run the domain-family flows:
  - the rs3, rs5 and cv-* domain-merge tests (grep for `nearest-families` and `domain-merge-fn`), `classification-guard-merge-test`, `learning-classification-batch-test`
  - `checkpointed_researcher_test` (2 known baseline failures) and `researcher_effect_claim_test` (5 known baseline failures)
  - the learning namespaces
- **A test whose outcome depended on the managed birth embedding,** now graph-only in a harness without the index, is a finding. Report it with its file, line and root cause; do not edit it.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-30c`, branch `slice/30c-nearest-families`. Work only there and **do not commit**.
- **Runner:** `clojure -M:dev:test -i <runner.clj>`.
- **Lint:** `sh scripts/lint.sh` must exit 0.
- **Load check:** load every namespace once, because the new dependency must load: `clojure -M:dev -e` requiring each changed namespace is enough.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `docs/adr/`, any `.allium` file, the golden harness and goldens, frozen fixtures, the oracle, the lib, `scripts/`, the orchestrator's test, and every existing test's assertions.

## Live QA the orchestrator will run
- The integrated arc gate.
- The golden comparison.
- A real-embedder run.
- Mutation tests:
  - only one seed form
  - no similarity floor
  - the inverse weight equal to the forward weight
  - the proposed family not first
  - the mint still embedding

## Report back
1. Files changed.
2. The schema change and any schema-test edit.
3. The graph list's contents and how they mirror the managed BFS.
4. The fusion k and weights.
5. The golden inputs' lists.
6. Runner, lint and load output, pasted.
7. Findings.
8. Red-to-green, honestly.

## Disciplines
These are the Core disciplines from the global CLAUDE.md, copied verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Subagents never edit `.allium` files. The orchestrator is the only spec writer.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A generated test that passes before implementation is a finding, not a success.

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: every reader must return exactly what it returns today, on every fixture and every live path. Only the source changes. Any other observed change is a defect.
