# Handoff: C9 bug 5 (a model step cannot render a durable value that holds a timestamp)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-bug5-render`, branch `fix/bug5-render-durable-values`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## The bug (found in a live run of this branch)
A live consolidation of an emitted tree (`:tree-fingerprint`) failed 4 times with `"Don't know how to write JSON of class java.time.OffsetDateTime"`.

The evidence, verified:
- The facts it sends are `:sheet/rlm-tree-execution-completed` events, through `clean-event-for-llm` (ontology-service `core/logic.clj`). That function stringifies only the event's top-level timestamp. The event's trace holds nested `:timestamp` values that are `java.time.OffsetDateTime`: 203 such events in the run.
- `:sheet/execution-value-written` events hold them too (14 in the run). So recorded workflow values contain timestamps, and the verbatim chosen runs a reflection reads from the value log can carry them.
- ORC accepts these values: the durable-value check (`durable-value?` / `unsupported-durable-type`, orc-service `core/logic.clj`) admits them.
- The model call checks its inputs with SIO's lossless input identity (`prepare-request-inputs` in `components/llm/src/ai/obney/orc/llm/core.clj`), which also admits them.
- The model call then renders each collection input with `clojure.data.json/write-str` (`input-value-text` in the same file). That throws on `OffsetDateTime`.

So a model step whose input holds a timestamp fails after passing every check. This is general to any workflow, not only consolidation. It is on main too, where bug 3 failed every such consolidation first and hid it.

The llm component also exposes `unrepresentable-input`, the representability check that consolidation uses to leave out chosen runs the model call cannot take. It runs only the identity check, so it disagrees with what the model call can actually render.

## What to do
1. **Make rendering total over durable values.**
   - List the scalar classes the durable-value check admits. Read `unsupported-durable-type`.
   - Make the llm component render every one of them inside a collection input, deterministically. A `java.time` value is written as its ISO-8601 text, the text `str` gives; check each class.
   - Do the same wherever else the llm component writes JSON from model inputs or blackboard values. Grep `json/write-str` in `components/llm/src`. Leave the scripted provider's internals alone unless they render inputs too.
2. **The representability check agrees with the model call.** After step 1, a value the identity check admits renders. Prove it: for each admitted scalar class, a value holding it passes `unrepresentable-input` and renders.
3. **Choose where to fix, and say why.** Fix it in the llm component, which the model call goes through, not in each caller. `clean-event-for-llm`'s top-level stringification can stay; do not add per-caller timestamp scrubbing as the fix.

The spec: `specs/llm.allium`, contract `StructuredPrediction`, `DeclaredStructuredValues`, and the provider and input invariants near it. Report spec text that needs changing; do not edit `.allium` files.

## Tests (red first)
- A model step whose input is a map holding an `OffsetDateTime`, nested in a vector, reaches the scripted provider (`orc/register-provider!` `{:provider :scripted …}`, `llm/scripted-provider-requests`). The rendered request shows the ISO text. Red today with the JSON error.
- The same for each other scalar class the durable-value check admits that `clojure.data.json` cannot write.
- A `:tree-fingerprint` consolidation whose completion event's trace holds `:timestamp` `OffsetDateTime` values reaches the model. Build the event as the run recorded it; see `consolidation_inputs_representable_test.clj` in ontology-service for how facts are built.
- Existing suites stay green, unchanged: `ai.obney.orc.llm.core-test`, `unrepresentable-input-test`, `scripted-provider-test`, `consolidation-inputs-representable-test`, `ld2-unrepresentable-run-test`, `fs3-fact-share-unrepresentable-run-test`, `consolidator-test`, and the structured-value tests in `components/llm/test` (grep `DeclaredStructuredValues` or `input`).

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time. Never stop another process's JVM.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back
1. The admitted scalar classes, and which ones failed to render.
2. The fix and where it lives, and every other JSON write you changed or checked.
3. Red, then green, with outputs.
4. Lint output.
5. Spec text that needs changing, if any.
6. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
