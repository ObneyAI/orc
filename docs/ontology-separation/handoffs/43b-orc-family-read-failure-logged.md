# Handoff: ORC slice 43b (a failed domain-family read is logged)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Goal
Before the reranker runs, `apply-rerank` in `components/ontology-service/src/ai/obney/orc/ontology/core/queries.clj` reads the tenant's domain-family labels:

```clojure
existing-domain-labels (try
                         (->> (logic/existing-domain-families ctx)
                              (mapv :domain-label)
                              distinct
                              vec)
                         (catch Exception _ []))
```

When the read fails, the exception is dropped and the rerank runs with no labels. A failed read then looks exactly like a tenant with no families, and nothing records it.

**The change:** keep the behaviour (the rerank still runs, with `[]`), and log the failure the way the failed rerank just below is logged:
- event `:ai.obney.orc.ontology.interface/domain-families-read-failed`
- pairs `:query` (the query) and `:error` (the exception's message)

Change nothing else. Whether a failed family read should count as a failed rerank is an open question for the user, not part of this slice.

## What exists (written by the orchestrator, do not edit)
`components/ontology-service/test/ai/obney/orc/ontology/domain_family_read_failure_test.clj`: one test. The family read throws; the rerank runs with no labels and its results return; the failure is logged under that event with the error and the query. Read it in full; it is the contract.

## TDD
1. Run the test and see it red: the rerank half passes and the log half fails.
2. Make it green with the change above.

## Runs
- **Focused:** the new namespace plus `rs1-domain-verdict-test` and `rerank-failure-surfacing-test`, through `clojure -M:dev:test` with a small runner script you delete afterwards.
- **Lint:** `./scripts/lint.sh` (exit 0).
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
`specs/**`, `docs/ontology-separation/**`, the library checkout, the orchestrator's test files, other repositories.

## Report back
1. The diff.
2. Red, then green, with outputs.
3. Lint output.
4. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
