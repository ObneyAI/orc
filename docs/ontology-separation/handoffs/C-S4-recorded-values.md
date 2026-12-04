# Handoff: consolidation port S4 (a reflection reads recorded values for a few chosen runs)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-port-s4`, branch `port/s4-recorded-values`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The consolidation redesign is being ported from branch `feat/gepa-as-trees` onto this branch. Read the source with `git show <sha>` and `git diff <sha>^1 <sha>` in this repository. Already on this branch:
- S0, the scripted provider (`orc/register-provider!` `{:provider :scripted …}`, `llm/scripted-provider-requests`);
- S1, run origins (`orc/optimization-origin`, `orc/assessment-origin`);
- S2, the learning gate (`logic/learning-source-tick-ids`, `logic/relevant-learning-targets`, relevant learning events);
- S3, the request mode, `:invalid-setting`, and reflection workflows named by content.

This slice ports two source merges and adds one guard.

1. **`c69689018` (LD-2).** Besides its facts (`:recent-events`), a reflection receives `:learning-runs`: a few chosen runs, with every node's inputs and outputs read verbatim from the value log (`orc/value-log-resolve-reads` and `-writes`), never cut short. It brings:
   - pure logic: `default-learning-run-counts`, `default-on-demand-learning-run-counts`, `choose-learning-runs`, `narrow-learning-run`, `fit-learning-runs`, `learning-run-schema` and `learning-node-schema`, `on-demand-request?`, `context-limit-exceeded?` and `context-limit-failure-message`;
   - the instruction growth in `evidence-density-constants`, and `project-observation` replacing `:raw-response` with `:raw-response-chars`;
   - the processor function `gather-learning-evidence`, which replaces `gather-recent-events` in both consolidation paths;
   - `node-record`;
   - one exclusion record for narrowed or excluded chosen runs, with its new optional fields;
   - the command and event pair `set-learning-run-selection` / `learning-run-selection-set`, and its read model;
   - `:learning-runs` in both reflection workflows. On this branch they take an output mode and are named by content (S3); keep both.
2. **The ontology-service parts of `29cb741b2` (origin windows).** Runs done for an assessment or an optimization never enter a Living Description's evidence: `under-origin-tick?`, `origin-lookup`, `origin-free`, `origin-free-rolling-metrics` and `rolling-metrics-of`, applied to the window gathers and the aggregate metrics. Port `origin_windows_test.clj`, the `pr1_bounded_evidence_window_test.clj` hunks of `29cb741b2` and `22cf12469`, and LD-2's hunk of the same test. The workflow-window parts belong to the next slice; port what applies to the code on this branch, and list the rest.
3. **Added on this branch: chosen runs the model call cannot represent.** The model call checks its inputs with SIO's lossless input identity (`sio.input-identity/prepare-inputs`, called from `components/llm/src/ai/obney/orc/llm/core.clj`). That check rejects, for example, a map keyed by a uuid, a number or a vector, or two spellings of one key. LD-2's guard is `(m/validate logic/learning-run-schema record)`, which allows such keys. So a chosen run with such a recorded value passes the guard, then fails the whole reflection with "Input identity cannot be represented losslessly".
   - Apply the model call's own rule to each chosen run, so that run is left out whole and recorded, with its reason.
   - Expose the check through the llm component's interface rather than having ontology-service depend on SIO directly. Lint enforces brick boundaries; follow whatever it accepts.
   - Spec: `specs/ontology.allium`, `BoundedReflectionEvidence`: "A chosen run whose recorded values cannot be sent to the model as they are is left out whole and recorded, by the same rule the model call applies."

The spec text is tended: `BoundedReflectionEvidence`, `ReflectionEvidenceUsesRecordedValues`, `WhatCountsTowardConsolidation` (assessment and optimization work never counts) and `FailureIsVisible`.

## Names (never `:ontology/*`, which the library owns)
- Event: `:living-description/learning-run-selection-set`.
- Command: `:living-description/set-learning-run-selection`.
- Read model: `:living-description/learning-run-selection`.
- The existing exclusion event is `:living-description/reflection-evidence-excluded`; the command is its current name in `components/orc-service/src/ai/obney/orc/orc_service/core/names.clj`.
- Every legacy name in the source hunks is rewritten through `names.clj`. A message text that names a command, for example the evidence budget command in `context-limit-failure-message`, uses the current name.

## Tests (red first)
- Port `ld2_learning_evidence_logic_test.clj`, `ld2_learning_evidence_test.clj` and `origin_windows_test.clj`.
- Apply the source's hunks to `pr1_bounded_evidence_window_test.clj`, keeping every assertion this branch added.
- New: a chosen run whose recorded output is a map keyed by a uuid is left out whole and recorded with its reason, and the reflection still runs with the other runs. It is red before the guard: the reflection fails on input identity.
- Existing suites stay green, unchanged:
  - `consolidator-test`, `consolidator-claim-path-test`, `consolidator-request-mode-test`, `reflection-workflow-identity-test`;
  - `learning-gates-test`, `cc28-failure-visibility-test`, `sio4b-caller-interrupted-test`;
  - the prompt-size measurement test, if one exists on this branch (grep `measured-prompt-sizes`).

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests other than `pr1_bounded_evidence_window_test.clj` (report a conflict instead).

## Report back
1. The diff, and each hunk you adapted, with the reason.
2. The parts of `29cb741b2` left for the next slice.
3. The representability guard: where the check lives, and its test.
4. Red, then green, with outputs.
5. Lint output.
6. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
