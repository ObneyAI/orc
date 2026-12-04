# Handoff: C0 (are main's four bugs still there on the consolidation redesign's head?)

You are a fresh agent running a **live check**, not implementing a fix. Other agents work in other worktrees at the same time; touch nothing outside your own. Do not commit anywhere; do not use `git stash`. This brief is self-contained.

## The question
The behaviour-parity runs of the ontology separation saw four bugs on ORC's main (`bc8cbe90c`, still `origin/main`). The consolidation redesign on branch `feat/gepa-as-trees` (head `15c9ecdad`) rewrote the consolidation evidence code near bugs 2 and 3. Nobody has run a tree-class or emitted-tree consolidation live on it. Run the same real scenario on that head and report, from evidence, whether each bug still happens.
1. **Checkpointed-researcher resume race:** two resume deliveries for one researcher node. The loser's `:sheet/node-execution-started` stays in the history, and the winner's next provider-call reservation is rejected ("CAS failed"), failing the node.
2. **Tree-class consolidation never runs:** its reflection workflow's `:recent-events` input fails ORC's durable-value check (`unsupported-durable-type`, raised around `:sheet/execution-value-written`).
3. **Emitted-tree consolidation never runs:** "Input identity cannot be represented losslessly", raised by the SIO library's input identity, called from `components/llm/src/ai/obney/orc/llm/core.clj`.
4. **A model-made key reaches a claim** as a keyword containing spaces.

## Setup
1. Create a **detached** worktree: `git -C /Users/darylroberts/Desktop/Code/orc-ontology-separation worktree add --detach /Users/darylroberts/Desktop/Code/orc-gepa-c0 15c9ecdad`. Never check out the branch itself: another lane uses it at `~/Desktop/Code/orc-verify/gepa`.
2. Copy the harness into a working folder you create, `/Users/darylroberts/Desktop/Code/orc-gepa-c0-run/`: the files of `/Users/darylroberts/Desktop/Code/orc-ontology-separation/docs/ontology-separation/prototypes/parity/` (read its `README.md` first). Set the scripts' `P=` to that folder.
3. Copy main's tier 2a recording to that folder, from `/Users/darylroberts/Desktop/Code/orc-parity-evidence/t2a/recording.edn`. Never edit the original.
4. `OPENROUTER_API_KEY` must be in the environment for live calls. If it is not, stop and report.

## Run
- Run tier 2a's scenario once in **extend** mode against the detached worktree: `REC=<your copy> <P>/until_clean.sh /Users/darylroberts/Desktop/Code/orc-gepa-c0 extend <P>/runs/gepa 1 <P>/scenario-t2a.edn`. Do not set `SYNC=1`: its synchronizations patch functions that may not exist on this head.
- If the driver fails because an API differs on this head, make the smallest change to your copy of the driver, and report it.
- **The redesign's learning gate:** consolidation counts only while the tenant's learning setting is on. Tier 2a switches learning judges on at the start and off before step 15. Check that the scenario's settings still turn learning on under this head's names, and report what you changed if anything.
- **To capture each bug's exact cause**, you may add temporary logging in the detached worktree: the exact value path for bug 2, the exact key for bug 3. Report what you added. Remove the worktree's changes when done.

## Evidence to report, per bug
- Whether it happened, with the event, log line or error text and the step.
- **Bug 2:** whether a tree-class consolidation was requested, whether its reflection started, and whether it completed. Name the consolidation result and failure events you looked for.
- **Bug 3:** the same for emitted-tree consolidation.
- **Bug 1:** count refused appends of `:sheet/node-execution-started` and rejected provider-call reservations (`refusals.clj`, `resv.clj`, `resv2.clj` help).
- **Bug 4:** any claim attribute or key that is a keyword containing a space.
- For bugs 2 and 3, if they still happen: the offending value path or key, as exactly as your logging shows it.

## Constraints
- One orc-dev run at a time from your worktree. Leave no JVM running when done.
- Never kill a process you did not start.
- When finished, remove the detached worktree (`git worktree remove`) only if you have reverted every change in it. Keep `orc-gepa-c0-run/` with the run outputs.

## Report back
The four findings with evidence, the run's location, any driver or setting change, and anything you could not determine.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
