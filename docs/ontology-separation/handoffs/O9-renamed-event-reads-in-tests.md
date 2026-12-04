# Handoff: ORC slice O9 (tests read the event names this branch emits)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o9`, branch `slice/o9-renamed-event-reads`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The separation renamed ORC's learning events and commands from `:ontology/*` to `:living-description/*`, `:classification/*` and `:harvest/*`, and moved the judge switch to `:evaluation/*`. The table is in `components/orc-service/src/ai/obney/orc/orc_service/core/names.clj`, legacy name → current name.
- **Commands** sent by a legacy name still dispatch, through aliases.
- **Events are emitted under the current name.** A test that reads events by a legacy type, through `es/read` with `:types`, a helper like `complex_e2e_support/events`, or a filter on `(= :ontology/… (:event/type e))`, finds nothing on this branch. It then either waits until it times out, or passes vacuously.

`det-e2e-102` waited for `:ontology/behavioral-subtree-minted` this way and never saw the mint. 53 test files still name renamed `:ontology/*` names; 7 of them are live or real-LLM tests, which the regular gate does not run.

## The change
For every test and development script that **reads or matches an event by a renamed type**, read it by the name this branch emits. Prefer `names/name-types` (current plus legacy) where a test must also see legacy history, and the current name otherwise.

**Leave alone:**
- commands sent by legacy names (the aliases are part of what the tests prove);
- tests whose point is legacy names: replay of legacy-named history (E17, `d10_mechanism_names_test`, `learning_replay_parity_test`, cutover tests and their fixtures, `learning_live_path_test`'s legacy command sends). Read each test's docstring and assertions before changing anything.
- any assertion that a legacy name is still accepted.

**For each file you change,** the test must keep proving what it proved on main. Never weaken an assertion. A vacuous pass you uncover (an assertion over an empty sequence) is a finding: make it fail on emptiness, and report it.

## How
1. List every file under `components/*/test`, `bases/*/test`, `components/*/test-support` and `development/src` that names a legacy event from `names.clj`. Classify each use as a command send, an event read or match, or a deliberate legacy test. Put the table in your report.
2. Change the event reads and matches.
3. Run every changed non-live test namespace. For live tests (`real_llm_*`, `*_live_*`), confirm the namespace loads, and run a live one only if the brief's owner asks; do not run live tests here.

## Runs
- The changed namespaces, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, production code, the library checkout, other worktrees.

## Report back
1. The classification table.
2. The diff.
3. Each vacuous pass you found.
4. Run results.
5. Lint output.
6. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; never weaken a test.
