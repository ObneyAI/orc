# Handoff: ORC slices 31f and 25b (the classifier defers on a failed retrieval signal; learning targets are URI-stable)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Goal
Two changes the user decided.

**31f: the classifier defers when its only retrieval signal fails.** ORC's description search recalls through the ontology library's late-interaction search over the description index:
- `search-descriptions` in `components/ontology-service/src/ai/obney/orc/ontology/core/queries.clj`, around line 304, via `logic/checked-graph-result`, which throws an `ex-info` carrying the search's anomaly.
- Today a failure of that signal (for example, the model fails to encode the query) makes `classify-task` and `classify-behaviors` throw, and the researcher is not classified.
- A context with no description index already takes the cold path and must stay that way.

The new behaviour:
1. **`classify-task`** catches only a **retrieval-signal failure** of description search and returns an uncertain result: `:outcome :uncertain`, `:assigned-tree-id nil`, `:was-fresh-mint? false`, empty candidates. It adds a new key, `:retrieval-failure {:signal :late-interaction :message <the cause>}`.
   - Recognise the failure by the library anomaly the search returned (its category and the message naming the signal), not by catching everything.
   - Any other exception still throws.
2. **`classify-behaviors`** does the same: `:outcome :uncertain`, `:behaviors []` and `:retrieval-failure`.
3. **The researcher wedge** (`maybe-auto-classify-and-set-context` in `components/orc-service/src/ai/obney/orc/orc_service/core/todo_processors.clj`, around line 5300) records the deferral with `:fallback-source :retrieval-failure` when either result carries `:retrieval-failure`. Its `:reasoning` names the failed signal and the cause.
   - Add `:retrieval-failure` to the `:fallback-source` enum in both places it appears in `components/ontology-service/src/ai/obney/orc/ontology/interface/schemas.clj` (around 693 and 1081). It is an additive change, so recorded events stay valid.
   - Nothing is assigned or minted, and the researcher runs on unclassified, as it does after any uncertain classification.
4. **The spec** (`specs/ontology.allium`, `DeferralIsVisible`, already tended), verbatim:
   ```
   -- When description search itself fails,
   -- because its retrieval signal fails, the classification defers on the
   -- fitness axes with the retrieval-failure fallback source: nothing is
   -- assigned or minted, and the deferral names the failed signal and its
   -- cause. A context with no description index is not a failure; the
   -- classification takes its cold path.
   ```

**25b: ORC's learning-target classes are URI-stable.**
- The ontology library now has a class flag `:uri-stable? true`: instances can't be renamed by any writer, but can be merged and deleted (the library's `UriStableClasses`).
- ORC finds a target by computing its URI (`learning-target-uri`), so a rename would silently lose it.
- Declare `:uri-stable? true` on every description-target class (the classes `learning-target-class` returns for the five granularities) in the learning ontology's schema: `core/learning_ontology.clj`, `schema-operations`.
- ORC's own `merge-targets` and `delete-target` decisions must keep working; their tests exist (`learning_target_lifecycle_test.clj`).
- **Existing stores:** the arc is unreleased, so no persisted learning ontology needs an upgrade. But check whether any code path creates a learning ontology from an older schema (the cutover, `learning-replay!`) and report what you find.

## What exists (written by the orchestrator, do not edit)
- `components/ontology-service/test/ai/obney/orc/ontology/classifier_retrieval_failure_test.clj`: the structural and behavioral deferrals, and "any other failure still throws". It uses a late-interaction model that indexes documents but fails every query.
- `components/orc-service/test/ai/obney/orc/orc_service/classification_retrieval_failure_deferral_test.clj`: the wedge records one deferral with `:fallback-source :retrieval-failure`, the signal and the cause, mints nothing, and returns the node.
- `components/ontology-service/test/ai/obney/orc/ontology/learning_targets_uri_stable_test.clj`: every target class is URI-stable, and a library rename of a target is refused naming the rule.

## Read first
- `components/ontology-service/src/ai/obney/orc/ontology/core/queries.clj`: `search-descriptions`, `classify-task`, `classify-behaviors`.
- `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`: `checked-graph-result`, `search-descriptions`, `rerank-fallback?*`.
- The library's failure anomaly for a failed signal: `../ontology-orc-support/src/ai/obney/ontology/interface.clj`, `search` docstring ("a failed signal fails the search ... naming the signal and the cause").
- `components/orc-service/src/ai/obney/orc/orc_service/core/todo_processors.clj`, around 5280–5340: the wedge's deferral.
- `components/ontology-service/src/ai/obney/orc/ontology/core/learning_ontology.clj`: `schema-operations`, `target-class`.

## Runs
- **Focused tests:** the three new namespaces, plus `learning-target-lifecycle-test`, `learning-description-search-test`, `el1b-convergence-capture-test`, `classifier-test`, `learning-cutover-test`, `learning-cutover-before-classification-test` (orc-service) and `r-inject-classifier-context-test` (orc-service). Use a script under `clojure -M:dev:test` that requires them and calls `run-tests`.
- **Lint:** `./scripts/lint.sh` (exit 0).
- **Not your job:** no poly or wide sweep; the orchestrator runs the gate.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
`specs/**`, `docs/ontology-separation/**`, the library checkout, the orchestrator's three test files, other repositories.

## Report back
1. Files changed.
2. How the retrieval failure is recognised (which anomaly fields), and why nothing broader is caught.
3. Test and lint outputs, and red to green per test.
4. What you found about older learning schemas.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.

**Behaviour preservation.** Apart from the decided changes above, behaviour stays identical.
