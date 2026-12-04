# Handoff: consolidation port S2 (the learning gate)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-port-s2`, branch `port/s2-learning-gate`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The consolidation redesign is being ported from branch `feat/gepa-as-trees` onto this branch. Read the source with `git show <sha>` and `git diff <sha>^1 <sha>` in this repository. This slice ports the ontology half of **`b48a3b051` (LD-1)**. Its engine half (run origins) is already on this branch: `orc/optimization-origin ctx tick-id` and `orc/assessment-origin ctx tick-id`, each read from the run's start event.

The intent, as the user stated it:
- A REPL researcher consolidates only while the learning setting is on.
- An ordinary node consolidates only when it has learning judges whose results carry feedback, and the setting is on.
- Work done for an assessment or an optimization never counts.

The spec text is tended in `specs/ontology.allium`:
- `WhatCountsTowardConsolidation`;
- `EveryConsolidationRequestYieldsAnOutcome`: the `learning_off` skip, decided before the history is replayed;
- rule `RequestThresholdConsolidation`: `policy.enabled` is the learning setting, read through ORC's evaluation capability, off when evaluation is not loaded.

## The change (port LD-1's ontology half; read its diff for the details)
1. **Relevant learning events.** A new durable event records one counted source event for one target, fenced by a compare-and-set on the source event's `[:learning-source id]` tag. Counters fold these events, instead of folding every completion and occurrence. LD-1 adds `relevant-learning-targets`, `learning-source-tick-ids` and `count-toward-targets!`:
   - A REPL researcher's completion counts toward its node type and its node instance.
   - A tree completion counts toward its fingerprint.
   - An occurrence counts toward its tree class.
   - A `:judge/score-emitted` that carries feedback counts toward its node instance.
   - Nothing counts when the learning setting is off, or when the run is under an assessment or optimization origin.
2. **The learning setting** is evaluation's switch (`:evaluation/learning-judges-enabled`; `queries/learning-judges-enabled?` in evaluation-service).
   - ontology-service does not depend on evaluation-service. Register an `:evaluation` capability in evaluation-service's interface (`integrations/register-capabilities!`, as ontology-service's interface does for `:ontology`), exposing `learning-judges-enabled?`.
   - ontology-service reads it through `(integrations/capability :evaluation :learning-judges-enabled?)`, and reads the setting as off when the capability is absent.
   - Evaluation must still load without ontology. Its tests `loads_without_ontology_test` and the without-ontology worker prove it, and must stay green.
3. **The `:learning-off` skip.** A threshold request handled while the setting is off ends in a durable skip with reason `:learning-off`. An on-demand request always consolidates. The skip is decided **before** `commands/cut-over!` in `consolidate!` (ontology-service `core/todo_processors.clj`), so it never replays history. The schema enums for the consolidation skip gain `:learning-off`.
4. **Occurrence totals for harvest.** Tree-class occurrences keep counting whatever the setting, in their own read model. `maybe-harvest!` and the evidence gate in `queries/get-consolidation-total*` read that total instead of the consolidation counter. On this branch, `maybe-harvest!` runs inside `on-tree-class-check-harvest`, after corroboration.
5. **The processor** `on-execution-completed-check-threshold` keeps its name (its checkpoint identity). Its topics gain `:judge/score-emitted`. Read its topics through `names/name-types` where the event has a legacy name, as the processor does now. Grain's poller reads a processor's topics after its checkpoint, so judge scores recorded before deployment never count. That is intended.

## Names (this branch's rule; never `:ontology/*`, which the library owns)
- Event: `:living-description/relevant-learning-event-recorded`.
- Command: `:living-description/record-relevant-learning-event`.
- Read models: `:living-description/relevant-learning-counters`, `:harvest/tree-class-occurrence-totals`.
- Every name the source code uses that this branch renamed is rewritten. `components/orc-service/src/ai/obney/orc/orc_service/core/names.clj` lists them, for example `:ontology/tree-class-occurrence-recorded` → `:harvest/tree-class-occurrence-recorded` and `:ontology/consolidation-requested` → `:living-description/consolidation-requested`.
- New names need no legacy alias. Extend `d10_mechanism_names_test.clj`'s coverage only if it enumerates names. Do not weaken it.

## Required on this branch: a crossing collision the source does not handle
A threshold request is fenced by a crossing identity: a stable uuid from target and `(quot total threshold)` (ontology-service `core/commands.clj`, the consolidation request command). The new counters start at zero for every existing target.

Example: an existing target whose old counter reached crossing 50 (500 completions at threshold 10) would produce crossings 1 to 50 again. Their identities already exist, so the compare-and-set refuses each one, and the target never consolidates until 510 new relevant events.

Give the new counter's crossings their own identity (for example, include the counter's name in the stable uuid's text), so the first threshold of relevant events requests a consolidation. Prove it with a test: a store holding an old-counter history with a recorded crossing N, then one threshold of relevant events, requests exactly one consolidation.

## Tests (red first)
- Port `learning_gates_test.clj`. Its switch fixture uses the legacy command; send `:evaluation/set-learning-judges-enabled` instead, and keep the legacy command's alias untested here. It uses the scripted provider, which is on this branch (`orc/register-provider!` `{:provider :scripted …}`).
- Apply the source's hunks to these existing tests, adapting names and keeping every assertion this branch added:
  - `consolidation_trigger_test.clj`
  - `consolidator_test.clj`
  - `el4_harvest_test.clj` (it reads the occurrence total)
  - `rr19_outcome_recurrence_test.clj`

  Never weaken an assertion.
- New: the crossing test above.
- New: a store with existing `:sheet/node-execution-completed` history for non-researcher nodes requests no consolidation for them after the change.
- New: with the setting off, a threshold request ends in `:learning-off` without replaying history (a tenant whose history is not cut over stays not cut over).
- Existing suites stay green, unchanged: evaluation `loads-without-ontology-test` (and the without-ontology worker test), `learning-live-path-test`, `o8-ordering-guarantees-test`, `harvest`/`el4` suites, the cutover tests (grep `history-not-cut-over`).

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests other than the four named above (report a conflict instead).

## Report back
1. The diff, and each hunk you adapted, with the reason.
2. The crossing fix and its test.
3. Red, then green, with outputs.
4. Lint output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
