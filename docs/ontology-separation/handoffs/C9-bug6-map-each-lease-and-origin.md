# Handoff: C9 bug 6 (a windowed map-each item's start carries its lease; assessment origin is inherited like optimization origin)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-bug6-map-each`, branch `fix/bug6-map-each-lease-origin`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why (found by a spec check, confirmed by reading)
1. **A lease-less start.**
   - The spec: `specs/orc-service.allium`, contract `CheckpointedResearcherExecution`, `OwnedWorkIsNotAbandoned`: "Every start of a leaf, delegate or researcher carries a durable ownership lease naming the worker that owns it, from the moment the start is recorded, including while the work is queued."
   - The code: in orc-service `core/todo_processors.clj`, the windowed map-each completion handler's `:start-next` branch appends the next item's `:sheet/node-execution-started` with a plain body. It does not call `commands/stamp`. It binds `child (get nodes-by-id child-id)` and never uses it; every other start site passes that node to `stamp`.
   - So the start has no lease. Recovery (`logic/abandoned?`) treats a lease-less start as expired, and a scan from another worker can start a second invocation of healthy work. That is the class of defect behind the checkpointed researcher's resume race, fixed on this branch.
2. **Assessment origin depends on each call site.** `rm/start-options` (orc-service `core/read_models.clj`) inherits a parent run's `:optimization-origin` for every child started with a `parent-tick-id`. A child's `:assessment-origin` is carried only where a call site passes it (the tree processor's tree starts and the delegate start). The spec (`RunOrigin`, `OriginIsRecordedAndInherited`) says every child run carries its parent's origin. Today every child start passes it, so this is a hazard, not a failure.
3. **Three docstrings say what the code does not:**
   - `renew-node-execution-lease` (orc-service `core/commands.clj`) says "leaf or delegate start"; researchers are leased too.
   - `consolidate!` (ontology-service `core/todo_processors.clj`) says an invalid request mode is "refused before anything else runs"; the hourly budget check runs first.
   - `classify-reflection-failure` (ontology-service `core/logic.clj`) says "one of the five contract classes"; there are six (`interface/schemas.clj`, `consolidation-failure-reason`).

## The change
1. Stamp the `:start-next` start: `:body (commands/stamp context child {...})`, as the other start sites do, so it carries the lease and is tracked as queued.
2. `rm/start-options` inherits `:assessment-origin` from the parent's start exactly as it inherits `:optimization-origin`: only when the command gives none, and read from the parent's recorded start. The explicit call sites keep passing it; they then agree with the central rule.
3. Correct the three docstrings in plain present tense.

## Tests (red first)
- A windowed map-each run whose next item starts after a completion: that start carries `:lease-owner` and `:lease-expires-at`. A recovery scan (`sheet/resume-in-progress!`) before the lease expires does not resume it, and after the lease expires it does. Use the injected clock `:orc/clock-fn`, as `checkpointed_researcher_test.clj` and `durable_call_budget_test.clj` do. Red today.
- A child run started with a `parent-tick-id` and no explicit assessment origin carries its parent's assessment origin. Red today.
- Existing suites stay green, unchanged:
  - `map-each-recovery-test` and every map-each test (grep `map-each` under `components/orc-service/test`);
  - `execution-lease-recovery-test`, `checkpointed-researcher-test`, `researcher-resume-race-test`;
  - `optimization-origin-test`, `run-origin-without-inputs-test`, evaluation `assessment-origin-test` and `optimization-origin-test`;
  - `bounded-campaign-operations-test`.

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time. A long test run (poly) is running from another worktree: never stop another process's JVM.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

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
