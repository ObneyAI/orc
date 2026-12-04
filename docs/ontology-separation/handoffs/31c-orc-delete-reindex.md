# Handoff: ORC slice 31c (delete the ColBERT reindex machinery; the library's index processor keeps the learning indexes caught up)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. This brief is self-contained.

## Goal
Description recall now runs on the ontology library's late-interaction index over the learning ontology (slices 31a and 31b). ORC's old **reindex machinery**, which rebuilt a ColBERT "ontology-descriptions" index by threshold, timer or mint, is now dead. Delete it.

In its place, register the library's **index processor**, filtered to the learning ontology, so ORC's learning indexes are caught up as learning changes arrive. A search still catches them up first, so freshness never depends on the processor. This is decided change E15, already listed in `docs/ontology-separation/issues/BEHAVIOR-PRESERVATION.md`.

Do **not** touch the managed-graph projections, `dispatch-observed-composes-into-edges!` or the `:classification/mint-domain-child` managed-graph write. They belong to a later slice.

The spec, verbatim (`specs/ontology.allium`, `LearningOntology`, already tended):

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
        -- tenant searches only its own descriptions. ORC keeps its learning
        -- indexes caught up as learning changes arrive, through the library's
        -- index processor, and rebuilds no index of its own.
```

## What exists (written by the orchestrator, do not edit)
`components/ontology-service/test/ai/obney/orc/ontology/learning_index_processor_test.clj` is red now:
- **`the-index-processor-catches-the-learning-indexes-up-as-changes-arrive`.** It requires a registered `:ontology/on-learning-change-catch-up-indexes` with `:topics` equal to the library's `graph-event-types`. Delivering the graph events of a recorded description indexes it, read with `:freshness :available`.
- **`the-index-processor-ignores-changes-to-other-ontologies`.** It requires `{}` for another ontology's events.
- **`no-reindex-processor-of-orcs-own-remains`.**

## The change
1. **Register the processor** in `components/ontology-service/src/ai/obney/orc/ontology/core/todo_processors.clj`:
   - Use `tp/defprocessor :ontology on-learning-change-catch-up-indexes {:topics ontology-lib/graph-event-types}`.
   - The handler returns `{}` unless the event's `:ontology-id` is `learning/learning-ontology-id`.
   - Otherwise it returns `((ontology-lib/index-processor {:indexes <the ids of logic/description-index-id and logic/family-index-id that the context defines>}) context)`. With none defined, it returns `{}`.
   - The library's handler is documented in `ai.obney.ontology.interface/index-processor` (in `/Users/darylroberts/Desktop/Code/ontology-orc-support/src/ai/obney/ontology/interface.clj`, around line 1010). orc-dev's control-plane tenant poller picks up registered processors with no other change, because its context already holds the index keys.
2. **Delete the reindex machinery.** Line numbers are approximate; search by name.
   - **`todo_processors.clj`:**
     - the processors `on-description-updated-maybe-reindex` and `on-behavioral-subtree-minted-force-rebuild`
     - the helpers `collect-current-descriptions`, `dispatch-create-index!`, `run-rebuild-pass!`, `maybe-rebuild!` and `force-rebuild!`
   - **`interface.clj`:** `get-reindex-config`, `get-reindex-state`, `bootstrap-reindex!`, `preload-ontology-cache!` and `get-colbert-index-for-ontology`.
     - Also fix the `search-descriptions` docstring's cold-path text, which still describes "no ontology-descriptions index has been built", so it describes the context's description index.
   - **`read_models.clj`:** the read models `:ontology/reindex-config`, `:ontology/reindex-state` and `:ontology/ontology-colbert-indexes`, with their accessors.
   - **`logic.clj`:**
     - `colbert-fn`, `latest-ontology-descriptions-index`, `ontology-descriptions-index-name`, `minutes-since`, `should-rebuild?`, `reindex-latches*` and `reindex-latch`
     - `default-reindex-config`, `reindex-config*` / `reindex-config`, `initial-reindex-state` and `reindex-state*` / `reindex-state`
     - `ontology-colbert-events` and `ontology-colbert-indexes*`, `mint-reindex-forced-tag`
     - any other definition that only these used
   - **Keep, because recall uses them:** `normalize-search-result`, `build-document-collection`, `average-confidence`, `effective-granularity` and `granularity-name`.
   - **`queries.clj`:** `preload-ontology-cache!`'s body.
   - **`commands.clj`:** the commands `set-reindex-config` and `mark-mint-reindex-forced`, and their command schemas in `interface/schemas.clj`.
     - **Keep every event schema** (`:ontology/reindex-config-set`, `:ontology/mint-reindex-forced`, `:evolutionary/colbert-indexed` and `:evolutionary/colbert-index-updated`), because stores hold such events.
   - **Anything left unused:** remove any require, registration or capability entry left unused by these deletions.
3. **Tests.**
   - **Delete the tests of the removed machinery:**
     - the reindex parts of `reindex_processor_test.clj`: config, state, bootstrap, the threshold, timer and cold-start triggers, and the mint force-rebuild
     - `deterministic_ontology_e2e_test.clj` det-e2e-089 and det-e2e-090
     - `cc6_cv1_claim_capture_test.clj` `a-claim-write-drives-the-reindex-trigger`
     - in `rr24_mint_iteration_provenance_test.clj`, the test that counts mint rebuilds
     - the reindex steps of `real_llm_adaptive_loop_e2e_test.clj` (gated; keep the rest of it)
   - **Keep the three `search-descriptions` tests** in `reindex_processor_test.clj`, unchanged. Move them into a new `search_descriptions_shape_test.clj` and delete the old file.
   - **Re-point tests that used a deleted helper for a still-live behaviour,** keeping the assertion's intent:
     - `rs5_domain_child_chain_test.clj` around 232–253 uses `#'processors/collect-current-descriptions` and `#'logic/build-document-collection` to show what would be indexed. Show the same thing through what the description index holds or what `recall-descriptions` returns, and say exactly how you re-expressed it.
   - **Remove test helpers that only fed the deleted path:** `:colbert/index-created` "ontology-descriptions" injections, in `reranker_test`, `rerank_failure_surfacing_test`, `family_leaf_on_domain_axis_test` and similar. Change no assertion.
   - **List every test file** you delete, trim, move or re-point, with one line each.
4. **Development files** that reference the deleted vars: `development/bench/runner.clj`, `el5_domain_penalty_proto.clj`, `convergence_capture_verify.clj`, `el1a_convergence_proto.clj`, `el1b_convergence_capture_proto.clj`, `e1_behavioral_axis_proto.clj`, `e2_rinject_render_proto.clj`, `e4_corrected_experiment.clj`, `development/src/rs7_traffic_sweep.clj`, `c2d_ood_specialized_seeds_experiment.clj` and `qp_3_live_verify.clj`.
   - **Delete** a file that exists only to exercise the removed machinery, such as `qp_3_live_verify.clj` for the mint force-rebuild.
   - **Otherwise remove the dead references.** A forced rebuild becomes nothing, because a search catches up; a lookup of the old index is no longer needed.
   - Do not run them.
   - List each file with what you did.
5. **Docs.** Do not edit them; slice 37 owns docs. List every doc or skill file that mentions the deleted machinery in your report, so I can add it to slice 37:
   - `docs/GETTING-STARTED.md`, `docs/SELF-IMPROVING-LOOP.md` and `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`
   - `orc-skills/orc-researcher-pattern-reuse/references/corpus-and-controls.md`
   - `specs/COVERAGE.md`
6. **Before each deletion, re-grep** `components`, `bases`, `projects` and `development` for the name. This includes the other repositories' consumers:
   - `/Users/darylroberts/Desktop/Code/sormo`: none expected.
   - `/Users/darylroberts/Desktop/Code/orc-sessions`: it calls `bootstrap-reindex!` and colbert `list-indexes`. It pins an older ORC and already fails against this branch, and its migration is a later slice. Report it; do not change it.

## TDD
1. Make `learning-index-processor-test` green one test at a time: register the processor, then the other-ontology filter, then the deletions that make `no-reindex-processor-of-orcs-own-remains` green.
2. Then make the deletions compile and the trimmed or re-pointed tests green.

Report each red-to-green transition honestly.

## Environment and runs
- **Focused tests only** (`clojure -M:dev:test -e "(require 'NS) (clojure.test/run-tests 'NS)"`):
  - `learning-index-processor-test`, `learning-description-search-test` and `search-descriptions-shape-test`
  - each test namespace you changed
  - `separation-goldens-test`, which must stay green and is the orchestrator's; do not edit `separation_goldens/` or its fixtures
- **Checks:** `./scripts/lint.sh` (0), `clojure -M:poly check`, and the load check `clojure -M:dev:test -i <a file that requires every test namespace>`, or ask me.
- Do not run the whole suite; the orchestrator runs the full gate.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, the orchestrator's test files, the parity support and fixture, `separation_goldens/`, and `fixtures/separation_oracle/`.
- The managed-graph projections and `mint-domain-child`, colbert-service, the recall and penalty paths, and docs.
- Other repositories.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The full gate: wide, port, oracle and goldens, load, lint, poly and the spec.
- A live orc-dev start, in which a recorded description is indexed by the processor.
- Mutation tests:
  - the ontology filter dropped
  - the index list ignored
  - the effect skipped

## Report back
1. Files changed: source, tests (each with one line) and development.
2. Focused test, lint, load and `poly check` output, pasted.
3. Red-to-green per test, honestly.
4. The doc and skill references you found.
5. Anything you could not delete and why.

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
