# Handoff: consolidation port S0 (the scripted provider)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-port-s0`, branch `port/s0-scripted-provider`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The consolidation redesign is being ported from branch `feat/gepa-as-trees` (commit `22cf12469`, readable in this repository with `git show <sha>:<path>`) onto this branch. Seven of its tests drive a **scripted provider**, a model provider that answers from a script and keeps the requests it received. This branch's `components/llm` lacks it. This slice ports it, so those tests can be ported as they are.

## The change
Port these two source merges, in order:
- `c4d2eb9fb`: provider setup and a scripted provider on the workflow interface.
- `e5d56c6ef`: a scripted provider may compute each reply from the request.

Read them with `git show c4d2eb9fb` and `git show e5d56c6ef`, including each merge's diff against its first parent (`git diff c4d2eb9fb^1 c4d2eb9fb`). Bring over:
- `components/llm/src/ai/obney/orc/llm/core/scripted.clj` (new);
- the hunks in `components/llm/src/ai/obney/orc/llm/core.clj` and `interface.clj`;
- the re-exports in `components/orc-service/src/ai/obney/orc/orc_service/interface.clj`: `register-provider!`, `list-providers`, `quick-setup!`, `preflight-provider!`, `scripted-provider-requests`. That file differs on this branch, so merge the hunks by hand. They are additive.
- the tests: llm `scripted_provider_test.clj` and the `core_test.clj` change; orc-service `provider_setup_test.clj`, `scripted_provider_test.clj`, `scripted_provider_strict_test.clj`, `scripted_researcher_test.clj`; evaluation `scripted_judge_test.clj`.

**Do NOT port:**
- `scripts/lint_llm_boundary.bb` or its registration in `scripts/lint.sh`;
- any spec or doc change in those merges. The spec text is already tended: `specs/llm.allium` `ScriptedProviderAnswersFromItsScript`.

Where a hunk's context differs on this branch, apply the change's intent and keep this branch's other code. In particular, keep event and command names as this branch spells them (`:living-description/*`, `:classification/*`, `:harvest/*`, `:evaluation/*`); `components/orc-service/src/ai/obney/orc/orc_service/core/names.clj` lists the renames. If a ported test names a legacy `:ontology/*` event, read it by the current name.

## Tests
The ported tests are the tests. Run them first against the unported code; they should fail or not load. Then green.

## Runs (focused only)
- The ported test namespaces, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards. Also run the existing `ai.obney.orc.llm.core-test`.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests other than the `core_test.clj` hunk from the merge.

## Report back
1. The diff, and every hunk you adapted rather than applied as is, with the reason.
2. Red, then green, with outputs.
3. Lint output.
4. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test.
