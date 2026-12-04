# Handoff: consolidation port S6 (the evidence fact share)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-port-s6`, branch `port/s6-evidence-fact-share`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The consolidation redesign is being ported from branch `feat/gepa-as-trees` onto this branch. Read the source with `git show <sha>` and `git diff <sha>^1 <sha>` in this repository. S0 to S5 are on this branch:
- S4: recorded values for chosen runs, `gather-learning-evidence`, `fit-learning-runs`, the origin-free windows, and the representability guard (`logic/unrepresentable-learning-run`);
- S5: tree summaries, `bounded-workflow-window`, `workflow-summaries`, the `:workflow` target.

This slice ports **`c844500d4` (the evidence fact share)**. When the facts and the chosen runs together exceed the evidence budget, the facts take at most a share of what the budget leaves after the reflection's fixed instructions and summaries. The share is half, unless the tenant sets another from 0 to 1. The chosen runs are guaranteed the rest, and space either side leaves unused goes to the other. The chosen runs are chosen from the window the whole budget would hold, and a chosen run's facts are always sent with it.

It brings:
- the command `set-evidence-fact-share`, its event and read model, and `default-evidence-fact-share` (0.5);
- the pure `split-evidence-window`, with its seams `:select-window` and `:build-runs`;
- `runs-guarantee-tokens` and `learning-run-under-class`;
- `gather-learning-evidence` restructured around the split, with `build-learning-run`;
- a read cache on `bounded-workflow-window`, so re-selecting reads no run twice.

The spec text is tended (`specs/ontology.allium`):
- `BoundedReflectionEvidence`, including the fact share;
- config `default_evidence_fact_share`;
- entity `ConsolidationPolicy`, `evidence_fact_share`, tenant-wide.

## Keep what this branch added
The restructure must keep:
- the representability guard from S4: a chosen run the model call cannot represent is left out whole and recorded;
- the origin-free windows from S4 and S5;
- the `:workflow` target from S5;
- the request mode and content-named workflows from S3.

Read each in this branch's code before you restructure.

## Names (never `:ontology/*`, which the library owns)
- Event: `:living-description/evidence-fact-share-set`.
- Command: `:living-description/set-evidence-fact-share`.
- Read model: `:living-description/evidence-fact-share`.
- `components/orc-service/src/ai/obney/orc/orc_service/core/names.clj` lists the renames of every legacy name in the source hunks.

## Tests (red first)
- Port `fs1_evidence_fact_share_test.clj` (pure) and `fs2_evidence_fact_share_gather_test.clj` (scripted provider).
- New: with facts and chosen runs over budget, a chosen run the model call cannot represent is still left out whole and recorded, and the share applies to what remains.
- Existing suites stay green, unchanged:
  - `ld2-learning-evidence-test`, `ld2-learning-evidence-logic-test`, `ld2-unrepresentable-run-test`;
  - `ld3-tree-summaries-test`, `ld3-tree-summaries-logic-test`, `origin-windows-test`, `pr1-bounded-evidence-window-test`;
  - `consolidator-test`, `consolidator-claim-path-test`, `consolidator-request-mode-test`, `learning-gates-test`, `cc28-failure-visibility-test`.

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back
1. The diff, and each hunk you adapted, with the reason.
2. How each of this branch's additions survives the restructure.
3. Red, then green, with outputs.
4. Lint output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
