# Handoff: C9 bug 1b (every researcher successor start carries its lease)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-bug1b-lease`, branch `fix/bug1b-lease-unconditional`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The spec requires every researcher start to carry a lease from the moment it is recorded, queued or running (`specs/orc-service.allium`, `OwnedWorkIsNotAbandoned`). A checkpointed researcher's successor start, appended by the command `:sheet/checkpoint-researcher-iteration`, did not. That gap caused the resume race: a recovery scan took healthy queued work for abandoned and started a duplicate.

The fix on this branch is opt-in. The command leases the successor start only when it receives `:lease-start? true`. The one production sender, `persist-v2-checkpoint!` in orc-service `core/todo_processors.clj`, passes it. A sender without the flag still records a lease-less start, which the spec forbids. The flag was opt-in only because existing tests send the command directly and expect the lease-less start to be recovered at once.

## The change
1. **The command always leases the successor start**, for both its v1 and v2 shapes: see `successor-start-body` in orc-service `core/commands.clj`. Remove the `:lease-start?` option from the command, its schema (`interface/schemas.clj`) and the production sender.
2. **The existing tests that relied on a lease-less successor start being recovered at once** simulate the lease expiring instead. Recovery reads time through `logic/now-instant`, which uses the context's `:orc/clock-fn` when present. Advance that clock past the lease (`logic/lease-duration`, or whatever the lease length is called; grep) before the recovery the test expects.
   - This changes test setup only. Every assertion stays as it is.
   - A test whose point is that recovery resumes work must still prove it, at the moment the lease has expired.
   - Expected tests (grep `checkpoint-researcher-iteration` under `components/orc-service/test`): `checkpointed-researcher-test` (for example `det-e2e-235`, `automatic-recovery-advances-past-a-post-checkpoint-frontier`, `concurrent-and-repeated-recovery-converge-on-one-start`), `bounded-campaign-operations-test`, `rr26-two-workers-one-frontier-test` and `researcher-effect-claim-test`. Change only the tests that fail because the start is now leased, and list each one with the reason.
3. If a test cannot be expressed with the clock, stop and report it. Never weaken an assertion or remove a test.

## Tests
- New, red first: a successor start recorded by `:sheet/checkpoint-researcher-iteration` with no options carries a lease, and a recovery scan before the lease expires does not resume it.
- `researcher-resume-race-test` stays green, unchanged.
- Every changed test passes, and so do these suites: `checkpointed-researcher-test`, `checkpointed-researcher-latency-test`, `durable-call-budget-test`, `execution-lease-recovery-test`, `reservation-owner-test`, `blocked-researcher-recovery-test`, `researcher-effect-claim-test`, `rr26-two-workers-one-frontier-test`, `bounded-campaign-operations-test`, `researcher-resume-state-test`.

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time. Never stop another process's JVM.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, `components/ontology-service/**`, the library checkout, Grain, other worktrees, and tests other than those that fail because the successor start is now leased.

## Report back
1. The diff.
2. Each changed test, what failed, and how its setup now simulates the expired lease. Confirm no assertion changed.
3. Red, then green, with outputs.
4. Lint output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
