# Handoff: lib slice 16 (a processor that keeps indexes caught up)

You are a fresh implementation agent in the **ontology library** repository: a general Clojure library for building, keeping and searching knowledge graphs on Grain. This brief is self-contained.

## Goal
Give hosts an optional **Grain todo-processor handler** that keeps derived indexes caught up as graph changes arrive. It runs the same checkpointed catch-up a search uses, so the index absorbs each change once even when Grain delivers a change twice or several processes run the processor. The spec, excerpted verbatim from `specs/ontology.allium`, with the processor sentences the orchestrator just added at the end of CheckpointedCatchUp:

```
    @invariant DerivedIndexes
        -- An index is derived data, never a fact about a concept. A host
        -- defines each index: which fields of which classes it covers, and the
        -- embedder that turns their text into vectors. Building, catching up
        -- or rebuilding an index never writes a graph event and never changes a
        -- revision or a guard. A change of embedding model builds a new index
        -- from the concepts' text, with no event written to any concept.
        -- Indexes are isolated by store, tenant, definition and model.

    @invariant CheckpointedCatchUp
        -- Each index records the last graph change it absorbed, stored with
        -- the index itself so the two change together. Catching up applies the
        -- changes since that point, including deletions and renames, and is
        -- idempotent: a change is never applied twice and the recorded point
        -- never moves backwards, even when several processes catch up the same
        -- index. A new generation becomes visible all at once. A search catches
        -- its indexes up before reading by default, so a concept written before
        -- the search is found; a search that asks for what is available reads
        -- the index as it stands. Index work needs a stable store identity.
        -- A host may also keep an index caught up continuously with a processor
        -- that reacts to graph changes. It runs the same catch-up, so a change
        -- it receives twice, or one that another process absorbs first, is
        -- applied once. A failed catch-up leaves the index where it was, and a
        -- later catch-up absorbs what it missed.
```

## What exists
- **`o/catch-up-index!`** `[ctx ontology-id index-id]` returns `{:checkpoint :applied}` or an anomaly. It is locked per index key, in-process and across processes (a file lock), and idempotent.
- **`o/index-status`** `[ctx ontology-id index-id]` returns `{:checkpoint :indexed :model}`.
- **The context keys** are `:ontology/store-id`, `:ontology/index-store` and `:ontology/indexes`. Read their docstrings in `src/ai/obney/ontology/interface.clj`; the implementation is in `core/index_layer.clj`.
- **Grain's todo processors** (pinned Grain, `ai.obney.grain.todo-processor-v2.interface`):
  - A handler is `(fn [context] -> result)`. `context` holds `:event`, `:event-store` and `:tenant-id`, merged over the host's `:context` map given to `start-tenant-poller`.
  - **Results:**
    - `{}` is a no-op.
    - `{:result/effect f :result/checkpoint :after}` runs `f`, then checkpoints. If `f` throws, Grain logs `effect-failed` and checkpoints anyway.
    - Returning `nil` is treated as a fault.
  - **Registration:** `(tp/register-processor! name handler {:topics #{...}})`. `start-tenant-poller` dispatches every registered processor; it is the production path.
- **The orchestrator's tests** are in `test/ai/obney/ontology/index_processor_test.clj`, **red now** because `o/index-processor` does not exist. They are mapped in the coverage ledger.

## Design you must follow
1. **A new public function `ai.obney.ontology.interface/index-processor`**, with arities `[]` and `[{:keys [indexes]}]`. It returns a Grain todo-processor handler.
   - `:indexes` names the index ids to catch up. The default is every index defined in the context's `:ontology/indexes` at delivery time.
   - Give it a `:malli/schema` like every other public interface function. `api_schemas_test` checks every public function; see how the others are declared in `core/api_schemas.clj` or `interface/schemas`, and follow the pattern.
2. **The handler:**
   - For an event with no `:ontology-id`, it returns `{}`.
   - For a graph event, it returns `{:result/effect f :result/checkpoint :after}`, where `f` runs `catch-up-index!` with the delivered context for each named index of the event's ontology.
   - If any catch-up returns an anomaly, `f` throws `ex-info` carrying that anomaly's data, so Grain logs the failure.
   - It writes no events of its own: index lifecycle is never graph data.
   - The library code must not require Grain's todo-processor namespaces. The host registers the handler.
3. **The docstring shows hosts how to wire it:** register with `{:topics o/graph-event-types}`, and pass the index keys in the poller's `:context`. Say that a search still catches up by default, so the processor is an optimisation for `:freshness :available` readers and for spreading embedding cost.
4. **No other behaviour changes.** Keep the new code small: a core function next to the index layer, plus the interface function.

## TDD
- Make the six existing tests pass **one at a time**, in file order, and report each red-to-green transition honestly. A whole implementation in one pass, then one run, is not test-by-test; say so if it happens.
- Put any extra test you need in `test/ai/obney/ontology/index_processor_more_test.clj`, red first. For example: the effect throws when the store identity is missing, and the docstring wiring works as written.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-16`, branch `slice/16-processor-adapter`. Work only there and **do not commit**.
- **Runs:**
  - `clojure -M:test ai.obney.ontology.index-processor-test` plus your extra namespace
  - `clojure -M:test ai.obney.ontology.api-schemas-test`
  - `./scripts/lint.sh` (0 findings)
  - `python3 scripts/check_obligations.py` (pass)
  - Do not run the whole suite; the orchestrator runs it.
- **JVMs:** one at a time, and leave none running. Other JVMs are not yours.

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `scripts/`, `deps.edn`, the orchestrator's test file, and any other existing test.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The whole suite.
- Mutation tests:
  - the effect swallowing a failed catch-up
  - `:indexes` ignored
  - nil returned for a non-ontology event
  - the catch-up skipped
  - every index caught up for every ontology regardless of the event

## Report back
1. Files changed.
2. Focused-run, lint and obligation output, pasted.
3. Red-to-green per test, honestly, including your own mis-steps.
4. Anything surprising about Grain's processor runtime.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
