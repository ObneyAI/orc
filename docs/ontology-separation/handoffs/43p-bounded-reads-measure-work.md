# Handoff: library slice 43p (the bounded-read tests measure work, not wall time)

You are a fresh implementation agent in the **ontology library**. Worktree: `/Users/darylroberts/Desktop/Code/ontology-sep-43p`, branch `slice/43p-bounded-reads-measure-work`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
`test/ai/obney/ontology/bounded_reads_test.clj` proves the `BoundedReads` invariant by comparing median wall-clock times (fractions of a millisecond) on a graph and on one ten times larger. Measured:
- it fails in about 1 run in 3 on an unchanged tree on a loaded machine, each time on a different assertion;
- it has blocked the full verification of four slices.

A test of "costs about the same on a graph ten times larger" can be deterministic: count the work.

## The change
Rewrite the timing assertions of `bounded_reads_test.clj` (and `bounded_reads_more_test.clj` if it times anything) to count work on the small and the large graph, and assert the counts are equal or bounded by the same constant:
- the store calls a read or write makes (a counting event-store wrapper; see `test/ai/obney/ontology/one_check_per_read_test.clj`);
- the events read back from the store;
- the events the projection reducers apply (count them by wrapping the reducer or Grain's `rmp/p`);
- for writes: the events appended and the store calls.

Keep the same four reads and the write and catch-up cases the test covers today. Timing may stay as printed information, never asserted. The test must fail if a read starts doing work proportional to the graph: show that with a temporary mutant, for example a point read that projects the whole ontology from scratch each time, and report it.

This rewrites an existing test, which briefs usually forbid. It is the purpose of this slice; nothing else in the test suite changes.

## Runs (focused only)
- `clojure -M:test` with `ONTOLOGY_TEST_POSTGRES=127.0.0.1:55432:ontology:postgres:<password>` for `bounded-reads-test`, `bounded-reads-more-test`, `one-check-per-read-test` and `point-reads-one-model-test`, five times in a row: all pass.
- `./scripts/lint.sh` (check its exit code itself) and `python3 scripts/check_obligations.py`. Tests keep their names, so the ledger stays valid.
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `specs/test-coverage.json`, any `.allium` file, source code, other tests, Grain, other repositories or worktrees, the Postgres container.

## Report back
1. The diff.
2. The counts on the small and the large graph, per case.
3. The mutant that makes the new test fail.
4. Five consecutive green runs.
5. Lint and obligation-check output.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
