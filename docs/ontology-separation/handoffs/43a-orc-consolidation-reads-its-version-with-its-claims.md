# Handoff: ORC slice 43a (a consolidation carries the claim-set version it reasoned over)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Goal
A claim decision records deltas against a target's claim set. The command carries the **claim-set version** the writer read, and a stale version is refused and recorded (`record-claim-deltas` in `components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj`, and its compare-and-set). A refused consolidation runs once more over the fresh claim set.

**The bug.**
- `consolidate-claims-once!` (`components/ontology-service/src/ai/obney/orc/ontology/core/todo_processors.clj`, around line 958) reads the target's claims, then spends a model call reflecting over them, then calls `record-claim-deltas!` (around line 877).
- `record-claim-deltas!` re-reads the claim-set version **at dispatch time**.
- A claim decision that lands during the reflection is therefore folded into the version the write carries. The stale deltas are accepted instead of refused, and the consolidation never reflects once more.

The spec, verbatim (`specs/ontology.allium`):
```
@invariant StaleDecisionsAreRefused
    -- A decision based on a claim set that has changed since it was read is
    -- refused and recorded as refused, whatever writer changed it, so a
    -- slow consolidation can never overwrite newer evidence.

@invariant RefusedConsolidationRunsOnceMore
    -- A consolidation refused because a concurrent decision changed its
    -- target's claim set first runs once more, reflecting over the fresh
    -- claim set. Refused again, it is recorded refused and left to the next
    -- consolidation of its target.
```

**The change.** Every writer that reads a claim set and then records deltas over it carries the version it read **with** that claim set, not one read later.
1. **Read the version before the claims.** If a decision lands between the two reads, the version is the older one and the write is refused, which errs toward a second reflection, never toward accepting stale deltas.
2. **`consolidate-claims-once!`** reads the version together with its claims, at the start of the attempt, and passes it to `record-claim-deltas!`.
3. **`record-claim-deltas!`** takes the version as a parameter and no longer reads it. Update its docstring: it states what the function does now, in plain present tense.
4. **`maybe-backfill-legacy-body!`** (the other caller) reads the version with the body and claims it converts, and passes it.
5. **`record-claim-deltas-with-retry!`** (around line 130) already reads claims and version together. Swap them so the version is read first.
6. **Behaviour is otherwise unchanged:** no new retries, the same refusal record, and the existing once-more loop in `consolidate-claims!`.

## What exists (written by the orchestrator, do not edit)
`components/ontology-service/test/ai/obney/orc/ontology/learning_cutover_before_decisions_test.clj`, new test `a-claim-decision-during-the-reflection-makes-the-consolidation-reflect-once-more`. Its reflection stub commits a concurrent claim decision while the model "thinks", then proposes a guard. Red today:
- the stale write is accepted (no refusal)
- there is no second reflection

The other tests in the namespace (cutover, race just before the write, refused twice) must stay green.

## Read first
- `todo_processors.clj` (ontology-service): `record-claim-deltas!`, `maybe-backfill-legacy-body!`, `consolidate-claims-once!`, `consolidate-claims!`, `record-claim-deltas-with-retry!`
- `read_models.clj`: `get-claim-set-version`, `learning-claims`
- `commands.clj`: the `record-claim-deltas` handler's version check

## Runs
- **Focused tests:** `learning-cutover-before-decisions-test`, plus `cc5-claim-consolidation-test` and any other namespace that calls `record-claim-deltas!`'s callers (grep the test tree for `consolidate!` and `consolidate-claims`). Use a script under `clojure -M:dev:test` that requires them and calls `run-tests`.
- **Lint:** `./scripts/lint.sh` (exit 0).
- **Not your job:** no poly or wide sweep; the orchestrator runs the gate.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
`specs/**`, `docs/ontology-separation/**`, the library checkout, the orchestrator's test, other repositories.

## Report back
1. Files changed, with each changed read.
2. Test and lint outputs, and red to green.
3. Every other caller you found that records deltas after reading a claim set, and what you did about it.
4. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test.

**Behaviour preservation.** Apart from the change above, behaviour stays identical.
