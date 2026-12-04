# Handoff: consolidation port S5 (tree tracking and tree summaries)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-port-s5`, branch `port/s5-tree-summaries`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The consolidation redesign is being ported from branch `feat/gepa-as-trees` onto this branch. Read the source with `git show <sha>` and `git diff <sha>^1 <sha>` in this repository. Already on this branch:
- S0, the scripted provider;
- S1, run origins;
- S2, the learning gate;
- S3, the request mode and content-named reflection workflows;
- S4, recorded values: `gather-learning-evidence`, `choose-learning-runs`, `narrow-learning-run`, `fit-learning-runs`, `learning-run-schema`, the origin-free windows, and the representability guard.

This slice ports **`8bc859e75` (LD-3)**, plus the workflow-window parts of **`29cb741b2`** that S4 left out:
- `learnable-run-statuses`;
- `origin-free` in the workflow window;
- the deftest `the-workflow-window-still-holds-the-plain-run-only` in `origin_windows_test.clj`.

The spec text is tended (`specs/ontology.allium`):
- `TreeSummariesAreSwitchedOnPerWorkflow`;
- config `tree_summary_threshold`;
- `WhatCountsTowardConsolidation`;
- in contract `LearningOntology`, `OneLearningOntologyPerTenant`: workflows that have a tree summary are learning targets, and "a tenant whose learning ontology predates a target class gains it by a schema change committed with the first write that needs it".

## The change (port LD-3; read its diff for the details)
1. **Tree tracking.** A per-workflow switch, off until switched on, recorded per tenant: the command `set-tree-tracking`, its event, a read model, `get-tree-tracking?` and `get-tracked-workflows`.
2. **A new consolidation target type, `:workflow`** (the tree summary), keyed by sheet id. Its threshold is 1 (`default-consolidation-thresholds`).
   - A change of a judged node's summary counts toward its tracked workflow (`tracked-targets`, `on-node-summary-updated`). LD-3 adds that event's type to the existing processor `on-execution-completed-check-threshold`. Keep the processor's name, and read the type through `names/name-types`.
   - The counting goes through S2's relevant learning events: the learning setting, origins and the crossing identity all apply.
3. **The workflow window and reflection:**
   - `finished-workflow-runs`, `workflow-run-fact-of`, `gather-workflow-window-facts`, `bounded-workflow-window` (on the pure `walk-evidence-window`), `delegate-run-family` and `workflow-summaries`. Node summaries and tracked delegates' tree summaries are read from the learning ontology (`read-models/learning-current-description`).
   - `workflow-run-fact`, `narrow-workflow-run`, the root-judge-aware `learning-run-score`, and the `:workflow` rows in the density, event-type and target tables.
   - `workflow-reflection-workflow`, with `:node-summaries` and `:delegated-summaries`. On this branch it takes an output mode and is named by content, like the two existing reflection workflows (S3).
4. **The learning ontology gains a class for workflows.** Declare `learning:Workflow` as a sub-class of the description-target class: read `components/ontology-service/src/ai/obney/orc/ontology/core/learning_ontology.clj`, its `learning-target-classes` and `schema-operations`. Then:
   - `record-workflow-description` writes through `learning-decision`, as `record-tree-description` and `record-node-instance-description` do, so ORC's decision event, the graph change and the derived description commit in one append.
   - Teach the target helpers `:workflow`: the target URI and class, `decision-target`, the description events and the learning target tags.
   - Make learning-history replay and cutover route a workflow description to the new class.
   - **Existing tenants:** `ensure-learning-ontology!` creates the ontology only when it is absent, so an existing tenant's ontology lacks the class. The library's `prepare` accepts `[:declare-class {:class … :super-classes […]}]` among a batch's operations. Declare the class in the same batch as the first workflow write, and only when the ontology lacks it (read its classes), because a schema operation takes the whole-ontology guard.
   - Prove it: a tenant whose learning ontology predates the class gains it with its first tree summary, in one append, and a second tree summary declares nothing.
5. **Description search is unchanged.** The description index definition (`description-index-definition` in ontology-service `core/logic.clj`) covers `learning/target-class`. A workflow summary under that class would enter the index and occupy the classifier's fetch window: classify-task fetches with a granularity filter applied after the fetch.
   - Keep the index covering exactly the classes it covers today, so no tree summary is a description-search document.
   - Prove it: the classification goldens and the description search parity test are unchanged, and a recorded tree summary is not among any description search's results.
   - This preserves main's behaviour. Whether tree summaries should be searchable is a later decision; do not decide it here.
6. **Every target-type enum accepts `:workflow`:** the `consolidation-target-type` schemas in ontology-service `interface/schemas.clj`, wherever they appear.
7. **Re-measure the schema-overhead constant** (`workflow-summary-schema-chars` or its equivalent) against this branch's rendering. Report the old and new values.

## Names (never `:ontology/*`, which the library owns)
- Event: `:living-description/tree-tracking-set`.
- Commands: `:living-description/set-tree-tracking`, `:living-description/record-workflow-description`.
- Read model: `:living-description/tree-tracking`.
- Description events use their current names (`:living-description/tree-description-updated`, `:living-description/node-instance-description-updated`). `components/orc-service/src/ai/obney/orc/orc_service/core/names.clj` lists every rename.

## Tests (red first)
- Port `ld3_tree_summaries_logic_test.clj` and `ld3_tree_summaries_test.clj`.
- Restore `the-workflow-window-still-holds-the-plain-run-only` in `origin_windows_test.clj`; S4 removed it because `:workflow` did not exist yet.
- New:
  - the schema extension of an existing tenant's ontology (step 4);
  - a workflow description replayed by cutover lands under the new class;
  - no tree summary in description search (step 5).
- Existing suites stay green, unchanged:
  - `ld2-learning-evidence-test`, `ld2-learning-evidence-logic-test`, `ld2-unrepresentable-run-test`, `origin-windows-test` (with the restored deftest);
  - `learning-gates-test`, `consolidator-test`, `consolidator-claim-path-test`, `consolidator-request-mode-test`, `reflection-workflow-identity-test`;
  - `learning-ontology-schema-test`, `learning-cutover-test`, `learning-replay-parity-test`, `learning-write-from-delta-test`, `separation-goldens-test`, `learning-description-search-test`, `classifier-test`.

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests other than restoring the one deftest in `origin_windows_test.clj` (report a conflict instead).

## Report back
1. The diff, and each hunk you adapted, with the reason.
2. The schema extension: how the class is declared for an existing tenant, and its test.
3. How description search stays unchanged, and its proof.
4. The re-measured constant.
5. Red, then green, with outputs.
6. Lint output.
7. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
