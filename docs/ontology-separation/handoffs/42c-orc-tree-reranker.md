# Handoff: ORC slice 42c (`tree-reranker`: any ORC tree as a library reranker)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Goal
The ontology library's search can call a host reranker (`ai.obney.ontology.reranker/Reranker`, registered in the context under `:ontology/rerankers`, named by a search's `:rerank`). Its answer:
- `{:status :ok :ranked [{:uri u :score s :annotations m} ...] :excluded [uri ...]}`, with `:annotations` and `:excluded` optional
- or `{:status :failed :message s}`

The library returns each ranked entry's annotations on its result as `:rerank-annotations`, and drops excluded candidates. Read the library's `search` docstring and `reranker.clj` in `../ontology-orc-support/src/ai/obney/ontology/`.

The user decided ORC gets a helper that turns **any ORC tree** (a decision model, an LLM judge, a cross-encoder behaviour tree) into such a reranker. **It works from explicit pointers into the tree's declared blackboard contract, never by inferring a shape from outputs:**

```clojure
(ontology/tree-reranker ctx
  {:id         "fit-judge"        ; the reranker's id
   :tree       judge-sheet        ; a sheet definition, as sheet/workflow builds it
   :query      :query             ; the blackboard key the search's query text goes to
   :candidates :candidates        ; the key the candidates go to
   :ranked     :judgments         ; the key the tree writes its per-candidate judgments to
   :score      :fitness           ; the judgment field that is the score
   :exclude    :unfit?})          ; optional: the boolean judgment field that drops a candidate
```

**At construction** it reads the tree's declared blackboard schema. It throws an `ex-info` naming the mismatch when:
- `:query` is not declared as a string
- `:candidates` is not declared as a vector of maps with `:uri`
- `:ranked` is not declared as a vector of maps with a `:uri` string
- the `:score` field is not numeric
- the `:exclude` field is not boolean
- any pointer names a key the tree does not declare

It builds the tree once, here.

**On each rerank:**
1. Run the tree with the query and the candidates. Give each candidate only the fields its declared candidate map names, taken from the search record.
2. Read the judgments.
3. Rank them by score, highest first, keeping the tree's order on ties.
4. Exclude those whose exclusion field is true.
5. Put every other declared judgment field (not `:uri`, the score or the exclusion field) into `:annotations`.
6. A tree run that does not succeed, or a judgment that breaks the declared contract, answers `{:status :failed :message ...}` naming why. The library then fails the search, or with a partial search keeps the fused order.

## What exists (written by the orchestrator, do not edit)
`components/ontology-service/test/ai/obney/orc/ontology/tree_reranker_test.clj`: 3 tests.
- A deterministic code-node judge reranks a lexical search: fitness orders, unfit excluded, the reason returned as annotations, the score as `:rerank-score`.
- Construction refuses five contract mismatches, naming each.
- A failing tree fails the rerank, and a partial search keeps the fused order.

Read it in full; it is the contract.

## Where it lives
Put the helper in ontology-service's public interface (`ai.obney.orc.ontology.interface/tree-reranker`), with its logic in the component.
- ontology-service is an add-on component and must not link the engine (`orc-service`) in its `:deps`. It reaches the engine at run time the way it already does for the sheets it runs: find that pattern (grep for how ontology-service runs the consolidator's or the discovery sheets through orc-service, integrations capabilities or a lazy require) and use the same one.
- Read sheet blackboard schemas the way the engine does. Find the function that holds a built or defined workflow's blackboard schema; do not re-parse DSL forms by hand if the engine exposes them.

## Runs
- **Focused tests:** the new namespace, plus `e4-code-node-graph-search-test` and `learning-description-search-test`, through a script under `clojure -M:dev:test`.
- **Lint:** `./scripts/lint.sh` (exit 0), `bb scripts/lint_no_private_ontology_requires.bb` and `bb scripts/lint_package_disjointness.bb`.
- **Skill:** add a short section to `orc-skills/orc-ontology-graph/references/code-node-search.md`, or a new `references/tree-rerankers.md` linked from `SKILL.md`, showing `tree-reranker` with the test's judge as the example.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
`specs/**`, `docs/ontology-separation/**`, the library checkout, the orchestrator's test file, other repositories.

## Report back
1. Files changed, and the run-time path from ontology-service to the engine you used.
2. How the declared contract is read.
3. Test and lint outputs, and red to green per test.
4. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test.
