# Handoff: ORC slice O8 (two learning orderings become guarantees)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o8`, branch `slice/o8-ordering-guarantees`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## The decision (decision 3)
Two orderings in ORC's learning are races today. Make each a guarantee. Both races exist on main too.

**1. A researcher's next iteration sees what its own tree just taught.**
- After a researcher's Phase 2 tree completes, `:sheet/rlm-tree-execution-completed` is appended.
- The processor `on-emit-enrich-tree-class` (`components/ontology-service/src/ai/obney/orc/ontology/core/todo_processors.clj`, calling `enrich-tree-class-with-emitted-dsl!`) records the tree as a claim on its tree class.
- The researcher, meanwhile, continues in its own process and reads the class's description (`get-description`) for its next prompt. Nothing orders the two.
- Measured: on main the next prompt lacked the new strength in 1 of 8 runs; on this branch, before the write-path fix, in 6 of 8.
- **Guarantee:** before the researcher's next iteration reads descriptions, it waits for the enrichment decision about the tree it just completed, with a bound (configurable, a few seconds by default). Past the bound it continues and logs the miss (mulog); it never hangs. When enrichment has nothing to record for that tree, the wait ends at once. Choose how the researcher learns the decision has landed:
  - an event it can wait on, tagged with the tree execution;
  - or a recorded "enrichment considered" fact;
  - or running the enrichment in the researcher's own path before it resumes.

  Prefer the simplest design that keeps the enrichment processor's other duties. Find the researcher's resume path in orc-service (where it continues after the Phase 2 bookend) and the enrichment's code before you choose. Say why.

**2. Harvest copies a class only after the same occurrence's corroboration has landed.**
- `on-campaign-success-corroborate-worked-pattern` and `on-tree-class-check-harvest` both listen to `:harvest/tree-class-occurrence-recorded`, with nothing ordering them.
- Harvest copies the class description into the harvested behaviour, so a harvest that runs first copies the description from before corroboration. Measured: a strength's confidence of 0.40 instead of 0.50.
- **Guarantee:** for one occurrence, corroboration runs before harvest's copy. The simplest form is one handler that corroborates, then harvests, for the occurrence.
- A processor's name is its checkpoint identity. Do not rename a processor, since a renamed one replays its side effects from the start of history. Removing one processor and extending the other is safe; say what you did and why it cannot replay old occurrences.

## Tests (red first, deterministic)
- **Race 1:** control the order in a test, so the enrichment decision lands after the researcher would have read. Today the next prompt lacks the strength (red). With the guarantee, the prompt has it. Also: a bound that elapses lets the researcher continue and logs the miss.
- **Race 2:** control the order so harvest runs first. Today the harvested behaviour copies the pre-corroboration description (red). With the guarantee, it copies the corroborated one.
- Existing suites stay green, unchanged: `el4-harvest-test`, `rr20-*` (orc-service), `cc6-cv2-claim-enrichment-test`, `cv2-emitted-tree-enrichment-test`, `checkpointed-researcher-test`, `researcher-effect-claim-test`, `consolidation-trigger-test`, `learning-live-path-test`.

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back
1. The design you chose for each guarantee, and why.
2. The diff.
3. Red, then green, with outputs.
4. Lint output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
