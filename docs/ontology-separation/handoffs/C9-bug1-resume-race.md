# Handoff: C9 bug 1 (the checkpointed researcher's resume race)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-bug1-resume-race`, branch `fix/bug1-resume-race`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## The bug (found by a parity harness on main, present on this branch)
A checkpointed REPL researcher sometimes fails its run with the bare error `"CAS failed"`, although it owns its frontier. Measured: 8 of 20 four-researcher replays on main, and 2 of 4 runs of a live scenario on another branch. The diagnostics recorded every refused append and every provider-call reservation decision. In a failing run:
1. A checkpointed researcher's Phase 2 child tree completes.
2. Two executions of the same researcher node start within 74 µs. Each appends a `:sheet/node-execution-started` event **before** it claims the frontier.
3. One claims the frontier. The other's `:rlm/researcher-frontier-claimed` append is refused (in `start-work!`, orc-service `core/todo_processors.clj`), **but its node start stays in the history.**
4. The winner reserves its next provider call. `reservation-decision` (orc-service `core/logic.clj`) validates the reservation's `node-start-id` against the node's **latest** start, which is now the loser's. It decides `:rejected`.
5. `reserve-durable-provider-call-or-cancel!` (orc-service `core/todo_processors.clj`) returns the bare conflict. The run fails with `"CAS failed"`, and the researcher fails although it owns the frontier.

A milder form: the loser's combined append (iteration record, resume state and node start) is refused. The run succeeds, but the researcher continues from saved state, and its next prompt lists one iteration's reasoning fewer.

**Not yet identified:** which two deliveries start the two executions.

Grep for these functions; line numbers drift.

## What to do
1. **Find which two deliveries start the two executions.**
   - Production delivers events through Grain's tenant poller. It runs each tenant-and-processor pair as its own task, and delivers one processor's events sequentially. Read `start-tenant-poller` in Grain's `todo_processor_v2/core.clj`, at the pin in this repository's `deps.edn`; the source is under `~/.gitlibs/libs/obneyai/grain-control-plane/<sha>/components/todo-processor-v2/`.
   - ORC's test helpers use another transport, `tp/start` pubsub, which runs one thread per event. Production never uses that combination.
   - So establish whether the two executions come from two processors reacting to the resume, from one processor's duplicate delivery, or only from the test transport. Show it on the production path, for example with orc-dev's processors or a tenant poller in a test.
2. **Fix the root cause so a losing duplicate leaves no trace that can hurt the winner.** Duplicate delivery is legitimate (at-least-once), so the protocol must tolerate it. Candidate designs; choose with evidence and say why:
   - the node start appended in the same append as the frontier claim, so a refused claim leaves no start;
   - the reservation validated against the start that owns the frontier, not the latest start;
   - the duplicate never started, if step 1 shows the second delivery is a defect of ORC's own wiring.

   A design that only hides the error (for example, retrying the reservation, or turning the conflict into success) is not a fix.
3. Keep the researcher's other guarantees. Read the spec first: `specs/orc-service.allium`, contract `CheckpointedResearcherExecution`, and every invariant about frontiers, resume, epochs and provider-call reservations. If the fix needs the spec changed, report the exact text; do not edit `.allium` files.

## Tests (red first, deterministic)
- A test that reproduces the race deterministically. Control the order of two executions of one researcher node, so that the loser's node start lands after the winner's claim. Today the winner's next reservation is rejected (red). With the fix, the winner reserves and the run completes.
- The milder form: the loser's refused append does not cost the winner an iteration's reasoning in its next prompt.
- Existing suites stay green, unchanged: `checkpointed-researcher-test`, `checkpointed-researcher-latency-test`, `durable-call-budget-test`, `researcher-effect-claim-test`, `o8-researcher-awaits-enrichment-test`, and the provider-call reservation tests (grep `reservation-decision` and `reserve-provider-call` under `components/orc-service/test`).

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time. Never stop another process's JVM.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, `components/ontology-service/**`, the library checkout, Grain, other worktrees, existing tests (report a conflict instead).

## Report back
1. Which two deliveries start the two executions, with the evidence, and whether it happens on the production path.
2. The design you chose, and why.
3. The diff.
4. Red, then green, with outputs.
5. Lint output.
6. Spec text that needs changing, if any.
7. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
