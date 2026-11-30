# Handoff: ORC slice 33b (decisions read a cut-over ontology; a refused consolidation runs once more)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `slice/33b-decisions-read-cut-over`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
Slice 33a added the **cutover**. `commands/cut-over!` (public as `ontology/cut-over!`) replays, once, the learning history that an earlier ORC recorded before a tenant's learning ontology existed. It records a marker, returns `{:batches n}`, and costs one bounded read once a tenant is cut over. `commands/learning-ontology!` runs it before every learning **write**. Readers, however, see none of the history until it has run.

Two processes **reason** over what they read and then write a decision. Each must cut the tenant over **before it reads**:
1. **The consolidator.** `todo-processors/consolidate!`, through `consolidate-claims!`, reads a target's claims and shows them to a reflection model. A consolidation that reads before the cutover reflects over an empty claim set. Its write then cuts over, so it lands on a full ontology, but its reasoning is wrong: it can add duplicates of claims the history already holds.
2. **Classification.** orc-service's `todo-processors/maybe-auto-classify-and-set-context` calls the ontology's `:classify-task` and `:classify-behaviors` capabilities. They read descriptions to land a task on a tree class or mint a family. An `:uncertain` outcome writes nothing at all, so no write ever triggers the cutover.

A third change follows from the claim-set version. The LLM consolidator's write, `record-claim-deltas!` in ontology-service `todo_processors.clj`, re-reads the claim-set version just before it dispatches. A concurrent claim decision between that read and the append makes the write lose the race, through the handler's `:ontology/refused` (`:stale-claim-set`) or the store's CAS conflict. `logic/claim-delta-write-lost-the-race?` recognises both. Today the consolidation is then simply lost.

The other claim writers (`record-claim-deltas-with-retry!`) retry by **rebuilding their deltas from fresh claims**. The consolidator's deltas came from a reflection over the old claim set, so resending them would let stale reasoning land. That is exactly what `StaleDecisionsAreRefused` forbids. Its faithful retry is to **reflect again** over the fresh claim set, and one more attempt bounds the extra model call.

**The spec** (`specs/ontology.allium`, already tended), verbatim:

```
        -- ... A
        -- consolidation and a classification cut the tenant over before they
        -- read what they reason over, so neither reasons over a half-migrated
        -- ontology, even when its outcome writes nothing.

    @invariant RefusedConsolidationRunsOnceMore
        -- A consolidation refused because a concurrent decision changed its
        -- target's claim set first runs once more, reflecting over the fresh
        -- claim set. Refused again, it is recorded refused and left to the next
        -- consolidation of its target.
```

## What exists (written by the orchestrator, do not edit)
1. **`components/ontology-service/test/ai/obney/orc/ontology/learning_cutover_before_decisions_test.clj`.** It drives `processors/consolidate!` with the registered processors running and `llm/predict` stubbed. The stub records what the reflection is shown and proposes one guard.
   - **`a-consolidation-reflects-over-the-claim-set-the-history-built`:** red.
     - **Setup:** a tree class's claim recorded under the earlier `:ontology/claim-deltas-recorded` name, with no learning ontology, and one judged occurrence.
     - **Expected:** the reflection is shown that claim. Its final claims assertion is already green, through 33a's cutover on write.
   - **`a-consolidation-that-loses-a-race-runs-once-more-over-the-fresh-claim-set`:** red.
     - **Setup:** `cp/process-command` is wrapped so that a concurrent claim lands just before the consolidation's write.
     - **Expected:**
       - the reflection runs twice, and the second time it is shown the concurrent claim
       - one refusal is recorded
       - the second consolidation's claim is recorded
   - **`a-consolidation-that-loses-twice-is-recorded-refused`:** red. With two races, the reflection runs twice (not more), two refusals are recorded, and the proposed claim is not recorded.
2. **`components/orc-service/test/ai/obney/orc/orc_service/learning_cutover_before_classification_test.clj`:**
   - **`the-classifier-reads-the-history-a-tenant-recorded`:** red.
     - **Setup:** with `ontology/classify-task` redefined to capture what it can read, and an `:uncertain` outcome (no write).
     - **Expected:**
       - the classifier reads the history's claim
       - `ontology/cut-over!` afterwards returns `{:batches 0}`

## Read first
1. **`components/ontology-service/src/ai/obney/orc/ontology/core/todo_processors.clj`:**
   - `record-claim-deltas-with-retry!` (around 108), the RR-20 retry pattern
   - `record-claim-deltas!` (around 877)
   - `consolidate-claims!` (around 950–1050)
   - `consolidate!` (around 1133), with its budget gate
   - `consolidate-on-request`
2. **`components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj`:** `cut-over!` and `learning-ontology!`.
3. **`components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:** `claim-delta-write-lost-the-race?` and `claim-delta-retry-attempts`.
4. **`components/ontology-service/src/ai/obney/orc/ontology/interface.clj`:** the `integrations/register-capabilities! :ontology` map (around 1146) and `cut-over!`.
5. **`components/orc-service/src/ai/obney/orc/orc_service/core/todo_processors.clj`:** `maybe-auto-classify-and-set-context` (around 5237), which reaches the ontology only through `integrations/capability`.

## The change
1. **The consolidator cuts over before it reads.** At the start of `consolidate!`'s work for a target, after its budget gate and before anything reads the target's claims or description, run `commands/cut-over!`.
   - On an anomaly, end the consolidation as a durable failure for the request, through the existing consolidation-failure record, with a reason naming the cutover. Never consolidate over an un-cut-over read.
   - Both paths are covered: the claim path and the legacy whole-body path.
2. **A refused consolidation runs once more.**
   - In `consolidate-claims!`, when the write of its deltas loses the race (`logic/claim-delta-write-lost-the-race?`), run the claim consolidation once more from the start: fresh claims, fresh evidence, a new reflection, a new write.
   - At most one more attempt. A second lost race is left as the handler recorded it: refused, and nothing more.
   - The budget gate is not re-run for the second attempt; it is one consolidation.
   - Keep `record-claim-deltas!`'s re-read of the version just before dispatch, as today.
3. **Classification cuts over before it reads.**
   - Register `:cut-over!` in ontology-service's `:ontology` integration capabilities.
   - In orc-service's `maybe-auto-classify-and-set-context`, call that capability with the context before `classify-task` and `classify-behaviors` run, when auto-classify is on.
   - On an anomaly, the node is not classified, as for any other classifier failure that path already handles. Mirror how it treats a classifier exception, and say so in your report.
4. **Docstrings.** Each changed function's docstring states the new step. The lint bans code comments, so explanations go in docstrings.

## TDD
Work one test at a time, running each red before its change, and report each red-to-green transition:
1. `a-consolidation-reflects-over-the-claim-set-the-history-built`
2. `a-consolidation-that-loses-a-race-runs-once-more-over-the-fresh-claim-set`
3. `a-consolidation-that-loses-twice-is-recorded-refused`
4. `the-classifier-reads-the-history-a-tenant-recorded`

## Environment and runs
- **Focused tests only:**
  ```
  clojure -M:dev:test -e "(require 'NS) (clojure.test/run-tests 'NS)"
  ```
  For the two test namespaces above, every namespace you change, and these neighbours:
  - ontology-service: `pr2-exclusions-and-outcome-totality-test`, `cc2-retirement-fact-test`, `learning-cutover-test`, `learning-live-path-test`
  - orc-service: `el3-wedge-skip-uncertain-test`, `r-inject-classifier-context-test`, `cc23-classification-observability-test`

  The consolidation tests run real processors, so a JVM takes a few minutes.
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `clojure -M:poly check`
  - a load check of every test namespace in ontology-service and orc-service
- Temporary files go only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`. Use Python or the Edit tool for multi-line edits; BSD sed does not support `\?`.
- **Do not run** the whole suite or the goldens.
- **JVMs:** one at a time, leave none running, and start no background work you leave behind. There is no `timeout` command.

## Do NOT touch
- `specs/`, `docs/`, the orchestrator's test files, `separation_goldens/` and `fixtures/`.
- The library repository.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- **The full gate**, with the goldens identical.
- **Mutation tests:**
  - no cutover in `consolidate!`
  - no cutover in classification
  - no second attempt
  - an unbounded second attempt
  - resending the stale deltas instead of reflecting again

## Report back
1. Files changed.
2. Focused test, lint, load and `poly check` output, pasted.
3. Red-to-green per test, honestly.
4. How a cutover anomaly is handled on each path.
5. Any test whose intent you could not meet, or any spec divergence, classified.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Never edit `.allium` files.
- Report divergences classified.
- Never weaken a test.
- A test green before implementation is a finding.

**Behaviour preservation.** One behaviour changes, by decision: a refused consolidation reflects once more. Everything else stays identical: a consolidation that wins its race behaves exactly as today, and so does classification on a cut-over tenant.
