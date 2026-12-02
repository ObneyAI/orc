# Handoff: C9 bugs 2, 3 and 4 (consolidation inputs that fail before the model answers)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-bugs-234`, branch `fix/bugs-234-consolidation-inputs`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## The bugs (observed live on main, and on the consolidation redesign's head, which this branch now carries)
**Bug 2: tree-class consolidation fails the durable-value check.**
- The reflection workflow starts and fails 4 times: "Failed Schema Validation" on `:sheet/execution-value-written`, at `:recent-events`.
- Exact cause, from a probe: `[:recent-events i :researcher-iterations]` is a `clojure.lang.PersistentVector$ChunkedSeq`, a lazy seq. The durable-value check (`durable-value?` / `unsupported-durable-type` in orc-service `core/logic.clj`) accepts vectors, sets and lists only.
- The tree-class facts are built in ontology-service `core/todo_processors.clj`: grep `gather-tree-class-window-facts`, `gather-recent-tree-class-events` and `:researcher-iterations`.

**Bug 3: emitted-tree (`:tree-fingerprint`) consolidation fails on input identity.**
- "Input identity cannot be represented losslessly" on the reflect node, 4 attempts.
- Exact cause: `[:recent-events 0 :total-usage :by-node]` is a map keyed by vectors (`[{:type :leaf :node-id #uuid …}]`). SIO's lossless input identity, which the model call applies to its inputs, accepts only keyword or string keys.
- Tree-fingerprint facts are raw `:sheet/rlm-tree-execution-completed` events; grep `gather-window-facts`, `project-observation` and `clean-event-for-llm` in ontology-service.

**Bug 4: a model-made key reaches a claim as a keyword with spaces.** Seen on main once. Not observed since, because bugs 2 and 3 fail every consolidation that would feed it first.

## What to do
1. **Bug 2.** Find where `:researcher-iterations` becomes a lazy seq, and build it as a vector there. Grep every other field of the tree-class facts, and of every other fact type, for the same mistake, for example `map`, `filter`, `take` or `rest` results kept in a fact.
   - Decide, with evidence, whether the durable-value boundary should also accept any sequential collection and store it as a vector. That would be a general change to orc-service's value writing. Do not make it; report whether any other producer hits the same rejection (grep the callers that write execution values).
2. **Bug 3.** A fact sent to the model must satisfy the rule the model call applies. Shape tree-fingerprint facts at the consolidation boundary, as `project-observation` shapes node values: keep the usage information, in a representable form, for example `:by-node` as a vector of `{:node … :usage …}` entries. Do not change the recorded event's shape.
   - Then prove every fact type the consolidator sends is representable. The llm component exposes the model call's own check as `orc/unrepresentable-input` (it was added for chosen runs). Use it in a test over a fact of each target type built from realistic recorded events, or as a guard if a test cannot cover every producer.
3. **Bug 4.** Reproduce it with the scripted provider (`orc/register-provider!` `{:provider :scripted :reply-fn …}`): a consolidator answer whose delta carries a key with spaces. Find where the answer is parsed into a claim and where a keyword is made from model text.
   - If reproduced, fix it at that boundary, so a model-made key never becomes a keyword with spaces: refuse it as an unparseable answer, or keep it as text, whichever the reply contract and the claim schema say.
   - If it cannot be reproduced, report exactly what you tried and the code path you read.
4. Keep everything the consolidation redesign guarantees. The spec (`specs/ontology.allium`, contract `ClaimConsolidation`: `BoundedReflectionEvidence`, `ReflectionEvidenceUsesRecordedValues`, `FailureIsVisible`) is the authority. Do not edit `.allium` files; report any text that needs changing.

## Tests (red first, deterministic)
- **Bug 2:** a tree-class consolidation over a recorded researcher history whose iterations are a lazy seq today. It fails the durable-value check now (red); after the fix the reflection runs, with the scripted provider answering.
- **Bug 3:** a tree-fingerprint consolidation whose completion event's `:total-usage :by-node` is keyed by node vectors. It fails input identity now (red); after the fix the reflection runs, and the usage information reaches the model in its new shape.
- **Every fact type is representable** (step 2).
- **Bug 4:** its reproduction, red, then green; or the report of why it could not be reproduced.
- Existing suites stay green, unchanged: `consolidator-test`, `consolidator-claim-path-test`, `consolidator-request-mode-test`, `ld2-learning-evidence-test`, `ld2-learning-evidence-logic-test`, `ld2-unrepresentable-run-test`, `ld3-tree-summaries-test`, `ld3-tree-summaries-logic-test`, `origin-windows-test`, `pr1-bounded-evidence-window-test`, `learning-gates-test`, `cc21b-*` and `rr23-*` (grep), `cc28-failure-visibility-test`.

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back
1. For each bug: the root cause as you found it in the code, the fix, and red then green.
2. Any other fact field that had the same defect.
3. The durable-value boundary question (step 1).
4. The diff.
5. Lint output.
6. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
