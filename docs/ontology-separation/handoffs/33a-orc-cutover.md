# Handoff: ORC slice 33a (the per-tenant cutover: history is replayed before the first learning decision)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `slice/33a-cutover`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
ORC now keeps its learning knowledge in one **learning ontology** per tenant, in the ontology library. Every reader reads it, and every learning decision writes it in the same append as ORC's decision event.

A tenant whose store was written by an earlier ORC holds its learning history as ORC events only, under earlier names such as `:ontology/claim-deltas-recorded` and `:ontology/domain-child-minted`, and has no learning ontology. Until that history is replayed, two things go wrong:
- **Readers see nothing.**
- **A decision lands on a half-migrated ontology.** Today the first decision creates the learning ontology and writes its one target, folded from that target's whole history, while every other target stays absent. A mint of a family the history already minted then mints it again, because the mint's de-duplication fence is now the learning ontology (slice 31e).

A replay exists. `commands/learning-replay!` (`ontology/learning-replay!`) takes an ordered event log and writes the state it implies into the learning ontology. It is idempotent, it resumes, and it appends no ORC decision events. The E13 parity harness proves its result equals the frozen fold.

This slice makes the replay happen **once per tenant, before any learning decision of the tenant is written**, and gives hosts a way to run it ahead of time.

**The spec** (`specs/ontology.allium`, already tended), verbatim:

```
    @invariant HistoryIsReplayedBeforeTheFirstDecision
        -- A tenant whose learning history was recorded before its learning
        -- ontology existed has that history replayed into it once, before any
        -- learning decision of its own is written, so no decision lands on a
        -- half-migrated ontology and no family the history minted is minted
        -- again. A host may cut a tenant over ahead of time; until then, a
        -- reader sees none of the history. Cutting over again writes nothing,
        -- an interrupted cutover resumes, and a target already written by a
        -- decision after the ontology was created is never rolled back. Only
        -- the learning ontology is written: the managed graphs of earlier
        -- versions are left as they are, and nothing reads them.
```

## What exists (written by the orchestrator, do not edit)
`components/ontology-service/test/ai/obney/orc/ontology/learning_cutover_test.clj`. It writes the frozen oracle scenarios' events into a tenant's store as an earlier ORC left them:
- through Grain's protocol append, because they carry earlier names
- the store assigns each event its own id, in order

It compares every target, under the E13 parity rules, with the oracle fold of the stored history (`separation-oracle-fold/fold-descriptions`). It resolves `ai.obney.orc.ontology.interface/cut-over!` when called, so it loads before the seam exists.

Red today:
- **`cutting-a-tenant-over-replays-its-history-and-again-appends-nothing`.** For four scenarios:
  - `cut-over!` returns `{:batches n}` with `n > 0`, and every target reads as the frozen fold says.
  - A second `cut-over!` returns exactly `{:batches 0}` and appends nothing.
- **`a-tenants-first-learning-decision-cuts-it-over-first`.** A claim decision on one target of the history:
  - every other target then reads as the frozen fold says
  - the decided target holds its history plus the new claim
  - `cut-over!` then returns `{:batches 0}`

  Today the other targets read as absent.
- **`a-target-written-after-the-ontology-was-created-is-not-rolled-back`.** A store written by an earlier build of this branch:
  - the learning ontology was created, and one target written with its history, through `learning-replay!`
  - then a claim event for that target was appended, and that target was written again
  - after `cut-over!`, that target reads as the fold of the whole store, including the later claim, and every other target as the fold says
- **`a-family-the-history-minted-is-not-minted-again`.** A mint of a family that a history's `:ontology/domain-child-minted` minted appends no mint event. Today it mints a second time.
- **`an-interrupted-cutover-resumes`.** `grain/prepare` throws on its third call during a cutover. The next `cut-over!` completes, every target reads as the fold says, and a third call returns `{:batches 0}`.
- **`a-cutover-writes-only-the-learning-ontology`.** A managed graph ontology ("Tree class ontology") keeps its revision and its concepts.
- **`a-tenant-with-no-history-needs-no-cutover`.** `cut-over!` on an empty tenant returns `{:batches 0}`, twice.

## Read first
1. **`components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj`:**
   - `learning-ontology!` (around 130)
   - `learning-writes` (around 200), which calls it before every decision's writes
   - `learning-replay!` (around 1120), which also calls it
   - `merge-targets` and `delete-target`, which do not call it yet
2. **`components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:**
   - `description-events`, `claim-events`, `lifecycle-events` and `learning-mint-events`
   - `touched-targets`
   - `description-steps` and `replay-resume-points`
3. **`components/ontology-service/src/ai/obney/orc/ontology/core/read_models.clj`:** `learning-ontology-state`.
4. **`components/ontology-service/src/ai/obney/orc/ontology/interface.clj`:** `learning-ontology!` and `learning-replay!` (around 1168–1275).
5. **The library's `state/read-changes-after`** (`../ontology-orc-support/src/ai/obney/ontology/core/state.clj`, around 525). The library tags every event of an ontology `[:ontology <ontology-id>]`, so the learning ontology's first such event is its creation.

## The change
### 1. Split creation from the cutover
- **`ensure-learning-ontology!`** is today's `learning-ontology!` body: it creates the ontology and its schema once. `learning-replay!` uses it, so a replay never triggers a cutover (no recursion).
- **`learning-ontology!`** is `ensure-learning-ontology!` followed by the cutover below. It keeps its return value, `{:ontology-id …}`, or the anomaly. Every learning write path calls it before reading or writing:
  - `learning-writes`, as today
  - `merge-targets` and `delete-target`, before they read their targets

### 2. The cutover, `cut-over!` (commands, then `ontology/cut-over!` in the interface)
Returns `{:batches n}`, n being the replay batches this call appended, or the anomaly that stopped it. Steps, in order:
1. **Done when cut over.** When the tenant has a cutover marker, return `{:batches 0}`.
2. **No history, nothing to do.** The tenant's **history** is its learning decision events recorded **before the learning ontology's creation**:
   - the types of `description-events`, `claim-events` and `learning-mint-events`, earlier names included
   - "before" means an event id earlier than that of the first event tagged `[:ontology <learning-ontology-id>]`, in Grain's event-id order (`clj-uuid` ordering, as Grain uses)

   If there is none, return `{:batches 0}` and write nothing: no marker, so a fresh tenant gains no event. Decide this cheaply, with `:limit 1` reads: the marker, the creation event, and the tenant's first learning event. The steps below run only when a history exists.
3. **Read the history**, in order: one read of the tenant's learning event types.
4. **Leave targets written live.** Drop every event about a target (by `logic/touched-targets`) that has any learning event recorded after the creation, lifecycle events included. Such a target was written by a decision folded from its whole history, so it is current, and replaying its older events would roll it back.
5. **Replay** the remaining events with `learning-replay!`. An anomaly or exception leaves no marker, so the next call resumes. The replay is idempotent.
6. **Append the marker** after a successful replay, under a CAS that no marker exists yet. A conflict means another process finished first, and counts as done.
   - The marker is `:living-description/learning-history-replayed` `{:through-event-id :batches :replayed-at}`, tagged `[:learning-history <learning-ontology-id>]`.
   - Declare its schema, and keep its name out of every type set listed above.
7. **Return** `{:batches n}`.

### 3. The interface
- `ontology/cut-over!` takes a context and returns `{:batches n}`. Its docstring says:
  - a host runs it for each tenant before serving the tenant's traffic, because readers see none of the history until then
  - the first learning decision runs it otherwise
  - running it again writes nothing
- `ontology/learning-replay!` keeps its contract.

## TDD
Work one test at a time and report each red-to-green transition:
1. `a-tenant-with-no-history-needs-no-cutover`
2. `cutting-a-tenant-over-replays-its-history-and-again-appends-nothing`
3. `a-tenants-first-learning-decision-cuts-it-over-first`
4. `a-family-the-history-minted-is-not-minted-again`
5. `a-target-written-after-the-ontology-was-created-is-not-rolled-back`
6. `an-interrupted-cutover-resumes`
7. `a-cutover-writes-only-the-learning-ontology`

## Environment and runs
- **Focused tests only:**
  ```
  clojure -M:dev:test -e "(require 'NS) (clojure.test/run-tests 'NS)"
  ```
  For:
  - `ai.obney.orc.ontology.learning-cutover-test`
  - every test namespace you change
  - the neighbours: `learning-replay-parity-test`, `learning-live-path-test`, `learning-read-path-test`, `learning-target-lifecycle-test`, `learning-no-managed-graph-test`, `learning-target-links-test`, `cc1-claim-store-test` and `rs3-domain-child-birth-test` (namespaces under `ai.obney.orc.ontology.`), plus `ai.obney.orc.orc-service.learning-classification-batch-test`
- **Checks:**
  - `./scripts/lint.sh` (exit 0; the lint bans code comments, so explanations go in docstrings)
  - `clojure -M:poly check`
  - a load check of every test namespace in ontology-service and orc-service
- Write temporary files only under the worktree, in a directory you delete afterwards, never in the orchestrator's scratchpad. Use Python or the Edit tool for multi-line edits.
- **Do not run** the whole suite or the goldens.
- **JVMs:** one at a time, and leave none running. There is no `timeout` command.

## Do NOT touch
- `specs/`, `docs/`, the orchestrator's test file, `separation_goldens/` and `fixtures/` (the frozen oracle scenarios).
- The library repository.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- **The full gate**, with the replay-parity oracle and the goldens identical.
- **A durable store:** a SQLite tenant written with a pre-separation history, then a cutover, then a restart and a second cutover.
- **Mutation tests:**
  - the marker never written
  - written with no CAS
  - written before the replay
  - the post-creation skip dropped
  - "before the creation" inverted
  - `merge-targets` without the cutover
  - `learning-replay!` cutting over (recursion)

## Report back
1. Files changed.
2. Focused test, lint, load and `poly check` output, pasted.
3. Red-to-green per test, honestly.
4. Any test whose intent you could not meet, with evidence, and any spec divergence, classified.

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

**Behaviour preservation.** A fresh tenant's behaviour is unchanged, and no event is added for it. The replay-parity oracle and the goldens must not change.
