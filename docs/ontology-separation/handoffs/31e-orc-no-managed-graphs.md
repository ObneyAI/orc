# Handoff: ORC slice 31e (learning writes go to the learning ontology alone; the managed-graph projections are deleted)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. This brief is self-contained.

## Goal
Decision D12 put ORC's learning knowledge in one learning ontology per tenant. Every production reader now reads it, including walk-down, structural composers, harvest, R-Inject, nearest families and description recall. Two old **managed library ontologies** are still written but no longer read: "Tree class ontology" (`tree-class:` URIs) and "Behavioral subtree ontology" (`behavioral-subtree:` URIs). Stop writing them:
1. **Delete the projections.** These are the processors `on-tree-description-updated-project-concept` and `on-behavioral-subtree-description-updated-project-concept`, and the inline `dispatch-observed-composes-into-edges!` call in `consolidate-body!`.
2. **Stop the mint writing the managed graph.** `:classification/mint-domain-child` writes it through `grain/prepare-vocabulary` with `logic/managed-graph-definition`. That write is also the mint's **de-duplication fence**: the decision is emitted only when the managed prepare produced events. It is also part of the mint's compare-and-set guard.

   Replace both with the learning ontology's own:
   - **The fence:** the mint emits nothing when its learning writes would change nothing, because the family already exists in the learning ontology.
   - **The guard:** the learning prepare's guard, which the classification commit already merges.

Existing managed-graph data stays where it is, read-only and unread. The cutover slice documents it.

The spec, verbatim (`specs/ontology.allium`, already tended), `MintDomainFamily`:

```
    -- The family's target in the learning ontology, its kind, its parent link
    -- and its rich birth description are born together, before anything
    -- references it; minting the same identity again creates nothing. Its
    -- meaning is indexed from its description, never stored on it. A shape
    -- that already has families mints a new one the same way (the verdict
    -- decided it is a new domain).
```

and `LearningWritesStayInTheirOntology`:

```
        -- The learning ontology holds every learning target and relationship,
        -- so a learning write changes only the learning ontology and never
        -- conflicts with a concurrent write to another ontology of the tenant.
```

## What exists (written by the orchestrator, do not edit)
`components/ontology-service/test/ai/obney/orc/ontology/learning_no_managed_graph_test.clj`:
- **`a-mint-creates-its-family-in-the-learning-ontology-alone`:** red. It requires no `tree-class:` or `behavioral-subtree:` concept anywhere, and the family in the learning ontology with its kind, label, description and parent link.
- **`minting-the-same-family-again-creates-nothing`:** green now, and it must stay green. A second identical mint appends nothing but Grain's own `:grain/tx`.
- **`a-family-described-before-its-mint-is-still-minted`:** green now, and it must stay green. The fence must not block a target that exists but is not yet a family.
- **`no-managed-graph-projection-remains`:** red.

## Read first
1. `components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj`:
   - `mint-domain-child` (around 230–266)
   - `learning-writes` and `learning-decision` above it, which prepare a decision's learning-ontology writes and handle `:defer-learning-writes` inside a classification commit
2. `components/orc-service/src/ai/obney/orc/orc_service/core/commands.clj`, around 3515–3575: `:sheet/commit-researcher-classification` dispatches `mint-domain-child` as an effect with `:defer-learning-writes` and merges its guard into the commit.
3. `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:
   - the managed-graph code (around 10222–10317: `commit!`, `ensure-record!`, `retry-key`, `managed-graph-definition`, `ontology-id!`, `ensure-concept!`, `ensure-edge!`, the two `on-…-project-concept` functions, `dispatch-observed-composes-into-edges!`)
   - `learning-operations` and `mint-facts` (around 10480–10560)
4. `components/ontology-service/src/ai/obney/orc/ontology/core/todo_processors.clj`: the two projection processors (around 1311–1326), and `consolidate-body!`'s inline `dispatch-observed-composes-into-edges!` (around 1249).

## The change
1. **The mint:**
   - Build the `:classification/domain-child-minted` decision event exactly as now: the same body and tags.
   - Compute its learning-ontology writes with the existing `learning-writes`.
   - **Fence.** If they are empty, because the family already exists with its kind, label, description and link, return `{:command-result/events []}` as the old empty plan did. Otherwise emit the decision.
   - **Guard.** Outside a commit, attach the learning writes and their guard through `learning-decision` as now. Inside a classification commit (`:defer-learning-writes`), emit only the decision and leave the writes to the commit, exactly as today. Decide the fence the same way in both cases.
   - Remove the managed-graph prepare and the `managed-graph-definition` use.
   - Update the docstring.
2. **The classification commit** (orc-service): remove any merge of a managed-graph guard that no longer exists. The commit's learning guard stays.
3. **Delete:**
   - the two projection processors
   - the inline `dispatch-observed-composes-into-edges!` call and the function
   - the managed-graph helpers left unused: `commit!`, `ensure-record!`, `retry-key`, `managed-graph-definition`, `ontology-id!`, `ensure-concept!`, `ensure-edge!` and the two projection functions
   - the dead `harvest-behavioral-subtree-uri` and `task-classifier-get-concept-by-uri`, with the capability entry that only the latter used

   Re-grep `components`, `bases`, `projects` and `development` before each deletion.

   **Keep** the generic whole-tenant read API: `get-concept-by-uri`, `get-concepts`, `get-broader-concepts`, `get-narrower-concepts` and `get-concept-map`. A later slice handles dead groups.
4. **Tests.** Re-grep for every caller of a deleted var and for every test that reads a managed graph. For each, apply the first rule that fits, and list each file with one line:
   - **A test whose subject is the projection or the managed-graph write itself:** delete it with the behaviour. Example: `tree_class_hierarchy_test` asserting the managed `skos:broader` edge.
   - **A test that used a projector or `ensure-concept!` only to seed state for another behaviour:** seed through the real command path. Recording the description writes the learning ontology in the same command.
   - **A test that asserts a managed-graph fact as evidence of a learning behaviour** (a family's label, a behavior's parent, a composes-into link): assert the same fact in the learning ontology, keeping the intent:
     - `learning-target-uri` concepts and their `:entity-type`, `:label`, `:broader`
     - `learning:composesInto` relationships
     - the read paths in `read_models.clj`

     Known cases:
     - `rs3_domain_child_birth_test` (`get-concept-by-uri "tree-class:<child>"`)
     - orc-service `rs3_domain_child_durable_test`
     - `deterministic_ontology_e2e_test` det-e2e-081 and det-e2e-087 (`behavioral-subtree:` `:broader`)
     - `seeds_test`
     - `r05a`, `r05b`, `r05c`, `r05d` and `r07` (`get-concept-map` counts and projector calls)
     - `test_helpers.clj`
   - **The commit test.** In orc-service, `learning_classification_batch_test` asserts that a concurrent `ensure-concept! :tree-class` conflicts with the commit. Keep the intent, that a concurrent write to what the commit decides conflicts, with a concurrent learning-ontology write to the minted family's target. For example, record a description for the child tree class between the commit's read and its append, as the test arranges its concurrent write.

   If a test's intent cannot be kept on the learning ontology, **stop and report it**.
5. **Development files:**
   - `development/src/rs_p2_parent_edge_probe.clj` and `development/bench/runner.clj` (`drive-projectors!`): remove the projector use, or delete a file that exists only for it.
   - `development/src/rs7_traffic_sweep.clj` and `rs6_usefulness_bench.clj` read `tree-class:` concepts: point them at the learning ontology's family target and label.
   - List each file.
6. **Do not touch `separation_goldens/`.** The orchestrator updates the golden harness, which references the projector vars.

## TDD
Work one test at a time, reporting each red-to-green transition:
1. `a-mint-creates-its-family-in-the-learning-ontology-alone`, with the two guards (`minting-the-same-family-again-creates-nothing` and `a-family-described-before-its-mint-is-still-minted`) green throughout.
2. `no-managed-graph-projection-remains`.
3. The re-pointed tests.

## Environment and runs
- **Focused tests only:** `clojure -M:dev:test -e "(require 'NS) (clojure.test/run-tests 'NS)"`, for:
  - `learning-no-managed-graph-test`
  - every test namespace you change
  - `learning-classification-batch-test`, `rs3-domain-child-birth-test`, `rs3-domain-child-durable-test`, `learning-target-links-test` and `learning-family-reads-test`
- **Checks:** `./scripts/lint.sh` (0), `clojure -M:poly check`, and a load check of every test namespace in ontology-service and orc-service. The golden test namespace excepted: I fix its harness.
- Do not run the whole suite or the goldens.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, the orchestrator's test file, `separation_goldens/` and `fixtures/`.
- The generic read API, the library repository, docs and other repositories.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The full gate, with the golden harness re-pointed.
- A live orc-dev mint twice.
- Mutation tests:
  - the fence dropped
  - the fence inverted
  - the guard not merged
  - a projection kept

## Report back
1. Files changed: source, tests (each with its rule) and development.
2. Focused test, lint, load and `poly check` output, pasted.
3. Red-to-green per test, honestly.
4. Any test whose intent you could not keep, with evidence.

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

**Behaviour preservation.** The managed graphs stop being written; every learning behaviour stays identical.
