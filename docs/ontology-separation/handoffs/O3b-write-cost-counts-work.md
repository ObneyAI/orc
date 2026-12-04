# Handoff: ORC slice O3b (the write-cost test counts work, not wall time)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o3b`, branch `slice/o3b-write-cost-counts-work`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
`a-claim-decision-costs-the-same-for-a-targets-next-forty-claims-as-for-its-first-forty`, in `components/ontology-service/test/ai/obney/orc/ontology/learning_write_from_delta_test.clj`, proves that a claim decision's cost does not grow with the claims its target holds. It does so by comparing median wall-clock times against a ratio of 1.3. Under machine load it failed once (1.307) on unchanged code.

The spec's invariant (`specs/ontology.allium`, `LearningWritesFollowFromDecisions`) says: "a decision never reads the stored claims back before it writes, and its cost does not grow with the number of claims its target holds." That is a statement about work, so the test can count work.

## The change
Rewrite that one test to count, per decision, for claims 1 to 40 and claims 41 to 80 on one tree class:
- the event-store calls a decision makes: reads and appends. Wrap the event store as the ontology library's `test/ai/obney/ontology/one_check_per_read_test.clj` does, at `/Users/darylroberts/Desktop/Code/ontology-orc-support`;
- the events those reads return;
- the ontology library's public calls (`with-redefs` on the `ai.obney.ontology.interface` vars, as `learning_live_path_test.clj` does).

Assert that each per-decision count is the same for every decision after a warm-up, or at least bounded by one constant independent of the claim count. Assert also that every counter saw something, so a dead counter cannot pass. Wall time may be printed, never asserted.

The test must fail if a decision starts reading the target's claims back. Show it with a temporary mutant, for example `learning-writes` reading `read-models/learning-claims` for the target before it writes, applied with `with-redefs` or a scratch edit you revert. Report the mutant's counts.

This rewrites an existing test, which briefs usually forbid. It is the purpose of this slice. Keep the test's name, and change nothing else in the file.

## Runs (focused only)
- `learning-write-from-delta-test` five times in a row, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards: all pass.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, source code, other tests, the library checkout, other worktrees.

## Report back
1. The diff.
2. The counts for claims 1–40 and 41–80.
3. The mutant and its counts.
4. Five consecutive green runs.
5. Lint output.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
