# Handoff: ORC slice O3 (a learning decision writes from its delta, with derived identifiers)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o3`, branch `slice/o3-write-from-delta`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## The spec obligation (verbatim, `specs/ontology.allium`)
```
    @invariant LearningWritesFollowFromDecisions
        -- A learning decision's writes to the learning ontology follow from
        -- ORC's decision events alone. Every concept and relationship identifier
        -- a decision names is derived from those events, the same way on the
        -- live path and in a cutover replay, and a relationship that was
        -- retracted is never named again. So a decision never reads the stored
        -- claims back before it writes, and its cost does not grow with the
        -- number of claims its target holds.
```

## Today
Every learning decision (a claim batch, a wholesale body, a family or behaviour mint) goes through `learning-writes` (`components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj`, around line 362), then `logic/learning-operations` (`logic.clj`, around line 8892).

`learning-operations` diffs ORC's fold value (`decision-values`, from the target's events) against the target's stored representation:
- `read-representation` reads the target and every claim from the library;
- `read-target-state` reads its class and links.

The library generates the concept and relationship ids at creation (`claim-operations`, `representation-operations`), and later operations learn them from that read-back. Measured: a claim decision takes 7.4 ms for a target's first 80 claims and 11.3 ms for the next 80 (`docs/ontology-separation/prototypes/write-cost/claim_decision_breakdown.clj`). The read-back and `prepare` dominate. Main took 0.3 ms.

## The change
**1. ORC chooses every identifier it creates in the learning ontology,** with the library's caller-chosen ids (`create-concept!` `:concept-id`, `create-relationship!` `:relationship-id`).
- Derive each deterministically from data in ORC's decision events: the target's granularity and id, the claim id (already derived, slice 43e), the predicate, and the deciding command where needed.
- The same events give the same ids on the live path and in `learning-replay!` / `cut-over!` (`commands.clj`).
- A relationship that is retracted (a claim's kind changes, a link changes) is never named again: its successor's id differs, for example by including the deciding command or a change count your fold keeps. The library rejects a retired id.
- Read the fold (`decision-values`, `logic.clj` around line 8837) and choose the minimal derivation that makes every retract computable from ORC's events.
- No released store holds a learning ontology, so nothing migrates.

**2. A decision builds its operations from ORC's fold before and after it, plus the derived ids.** It makes no claim read-back: `read-representation` is not called on the write path.
- The guard is unchanged (the merged claim-set guard).
- `read-target-state` (class and links) may stay if removing it needs more than the derivation above. Say which you did and why.

**3. The written learning ontology is the same as today's** in everything but the identifiers: the same concepts, attributes, descriptions, relationships and derived Living Description, for every write path:
- claim add, support, contradict, edit, kind change and retirement;
- wholesale bodies;
- family and behaviour mints with their birth claims;
- links;
- target merge and delete;
- cutover.

## Tests (you write them, red first, one cycle at a time)
1. Derived ids: the same decision log gives identical library ids on the live path and through `learning-replay!`. A claim whose kind changes and changes back is written without a retired-id error.
2. No read-back: a claim decision calls no `get-relationships` or `get-concepts` for its target's claims (count with `with-redefs` on the `ai.obney.ontology.interface` vars, as `learning_live_path_test.clj` does).
3. Equivalence: for a log that drives every write path above, the learning ontology equals what today's code writes, compared by URI, class, attributes, description, predicate and endpoints (ignoring ids). Capture today's result from the base commit in the test's own fixture, or compute it with the old function kept only in the test, whichever is cleaner.
4. Cost: a claim decision's time does not grow from a target's first 40 claims to its next 40 (median, generous ratio). Keep it robust on a loaded machine.

These existing suites must stay green, unchanged:
- `learning-live-path-test`
- `learning-replay-parity-test` (E13)
- `learning-cutover-test`
- `learning-cutover-before-decisions-test`
- `learning-target-lifecycle-test`
- `learning-representation-test`
- `learning-read-path-test`
- `consolidator-claim-path-test`
- `classification-guard-merge-test`
- `learning-classification-batch-test` (orc-service)
- `separation-goldens-test`

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Run `docs/ontology-separation/prototypes/write-cost/claim_decision_breakdown.clj` before and after, and report both tables. Other agents load the machine; say so if the numbers look noisy.
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back
1. The diff.
2. The derivation you chose, and why it covers every retract.
3. Each cycle red, then green, with outputs.
4. The before and after tables.
5. Lint output.
6. Divergences from the obligation, classified.
7. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified (spec bug / code bug / aspirational / intentional gap); never weaken a test; a test green before implementation is a finding.
