# Handoff: consolidation port S3 (the consolidator's request mode, a refused setting, reflection workflows named by content)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-port-s3`, branch `port/s3-request-mode`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The consolidation redesign is being ported from branch `feat/gepa-as-trees` onto this branch. Read the source with `git show <sha>` and `git diff <sha>^1 <sha>` in this repository. This slice ports two source merges:
- **`ed6a38b19` (request mode).**
  - The consolidator half: a context key `:ontology-consolidator-output-mode` beside `:ontology-consolidator-model`; `consolidator-output-mode-error` and `consolidator-output-mode`; `reflection-options` putting `:output-mode` into the model node's options; the workflow builders taking an output mode.
  - In `consolidate!`: a mode outside `orc/request-modes` is recorded as a consolidation failure `{:reason :invalid-setting :attempts 0 :error <message naming the setting>}` before any attempt. The schema `consolidation-failure-reason` gains `:invalid-setting`.
  - This needs `orc/request-modes` and `orc/request-mode-error`, from the source's orc-service `logic.clj` and `interface.clj`. This branch has neither.
  - The judge half: evaluation's `workflow-name`, `behaviour` and `build-behaviour!` take `:output-mode`; judge config validation (`config-error` in orc-service logic) accepts `:output-mode`; the judge config schema gains `[:output-mode {:optional true} :keyword]`.
  - **Do NOT port** the gepa-service half (`build-judge-workflow!`, gepa `judge_request_mode_test.clj`). It belongs to a GEPA runtime this branch does not have.
- **`269726209` (reflection workflows named by content).** `named-by-content` names each reflection workflow `<base>-<first 12 hex of sha256 of its definition>`, so two definitions never share one sheet. In the source it sits on top of a workflow builder (`reflection-workflow*`) that a later slice brings. Apply it to this branch's two builders, `reflection-workflow` and `claim-reflection-workflow` in `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`. Check whether a `sha256` helper exists on this branch; if not, port the source's.

The spec text is tended:
- `specs/ontology.allium`: `FailureIsVisible` (an invalid setting), `ConsolidatorModelAndRequestModeAreConfigured`, and `EveryConsolidationRequestYieldsAnOutcome`. A setting refused before any call is decided before the history is replayed.
- `specs/evaluation.allium`: the `TraceJudge` request-mode paragraph.

## Placement on this branch
`consolidate!` (ontology-service `core/todo_processors.clj`) runs `commands/cut-over!` before either consolidation path, and a failed cutover ends in the skip `:history-not-cut-over`. **The invalid-setting check goes before the cutover.** It makes no reflection call and reads no history.

Keep this branch's names: `:living-description/*` for description events and commands (for example `:living-description/consolidation-failed`), `:evaluation/*` for the judge switch. `components/orc-service/src/ai/obney/orc/orc_service/core/names.clj` lists the renames. A ported test that names a legacy `:ontology/*` event reads it by the current name.

## Tests (red first)
Port these, adapting names only:
- `consolidator_request_mode_test.clj` (ontology-service);
- `reflection_workflow_identity_test.clj` (ontology-service);
- the `sio4b_caller_interrupted_test.clj` hunk;
- evaluation `judge_request_mode_test.clj`.

They use the scripted provider, which is on this branch now (`orc/register-provider!` with `{:provider :scripted …}`, `llm/scripted-provider-requests`).

Add one test: with an invalid mode, a consolidation whose history has not been cut over records `:invalid-setting` with zero attempts, and does not replay the history.

Existing suites stay green, unchanged: `consolidator-test`, `consolidation-trigger-test`, the consolidation cutover tests (grep `history-not-cut-over` under `components/ontology-service/test`), `judge-runtime` and judge config tests (grep `config-error`).

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, gepa-service, the library checkout, other worktrees, existing tests apart from the ported `sio4b` hunk (report a conflict instead).

## Report back
1. The diff, and each hunk you adapted, with the reason.
2. Red, then green, with outputs.
3. Lint output.
4. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
