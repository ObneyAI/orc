# Handoff: lib slice 13a (a write costs what it changes, not the size of the graph)

You are a fresh implementation agent in the **ontology library** repository: a general Clojure library for building, keeping and searching knowledge graphs on Grain. This brief is self-contained.

## Goal
Make a single write (create, update or relate one concept) cost about the same on a graph ten times larger, **without changing any observable behaviour**. Event tags, results, events, guards, projections and reads must stay identical. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant BoundedReads
        -- The work a read or a write does is proportional to what it reads,
        -- returns or changes, not to the size of the graph. A point read, a
        -- concept's relationships, a one-hop traversal, a write of one concept
        -- or relationship, and an index catch-up after one change each cost
        -- about the same on a graph ten times larger. A read that returns n
        -- items does work proportional to n. The first read of a projection in
        -- a new process may replay its events once.
```

## The measured root cause (the orchestrator's profile; re-verify it)
- **Probe:** a learning-shaped graph of targets with four claims each, in memory, with no read cache.
  - Creating one concept costs 3 ms at 4k concepts, 13 ms at 20k and 37 ms at 40k.
  - Point reads and one-hop traversals stay flat.
- **Profile at 40k:** a wrapper timing every function in the core namespaces shows that 397 of the 417 ms for 10 writes is in `ai.obney.ontology.core.streams/event-tags`, and 311 ms of that is in `changed-keys`.
  - For every **non-delta** event, `event-tags` compares the whole `:concepts` and `:edges` maps before and after the event, through `changed-keys`. That builds a set of every key in both maps.
  - The caller is `commands.clj` (`(streams/event-tags s candidate (state/event-data event))` in the single-command path). Delta events (imports and lifecycle events) already take their keys from the event's `:changes`.
- **The profiling script** is `/private/tmp/claude-501/-Users-darylroberts-Desktop-Code-orc/83e2b300-64ff-4ff3-9908-1d8838a21f3a/scratchpad/e18/e18_profile.clj`. Run it from the worktree root with:
  ```
  clojure -J-Xmx4g -Sdeps '{:deps {obneyai/grain-event-store-sqlite-v3 {:git/url "https://github.com/ObneyAI/grain.git" :git/sha "dbf5b5229aad09785e40f71e96adf65c90f971d5" :deps/root "projects/grain-event-store-sqlite-v3"}}}' -M -i <script>
  ```
  Use it before and after. Creating a relationship scaled worse than creating a concept (12× against 6.6× from 2k to 20k), so there may be a second whole-graph cost on that path. Find it with the profile; do not guess.

## Design you must follow
1. **Event tags come from what the event changed, not from comparing whole maps.**
   - Find the concept and edge keys an event touched without scanning every key. For example, record the keys the state's mutation helpers (`put-concept`, `put-edge`, `remove-edge` and the like) write while one event is applied, then compare only those keys before and after. Or derive the candidate keys per event type.
   - Whichever you choose, the resulting tags must be **exactly** what the whole-map comparison gives for every event type, including cascades (parent edges from `:broader`, policy-shaped views, cross-ontology edges).
   - Audit every place that writes `:concepts` or `:edges` in the state reducer, so no write escapes the record.
2. **The reducer's output must not change.** If you carry touched keys through applying an event, keep them out of the state that projections produce and persist. Use metadata or a separate value, or strip them before returning. `projection/projection-generation` stays 3 unless the output really changes, in which case raise it and say why.
3. **Any second whole-graph cost on the write path:** find it, fix its root cause, and keep behaviour.
4. **Change nothing observable.** No API change, no event shape change and no new configuration.

## Tests
`test/ai/obney/ontology/bounded_reads_test.clj` is the orchestrator's; do not edit it.
- `a-write-costs-about-the-same-on-a-graph-ten-times-larger` is **red**. Its three subtests ran at 6.6×, 12× and 10.6× against an allowed 2×. Make it green.
- `point-reads-and-one-hop-traversals-...` passes and must stay green.
- `every-event-is-tagged-with-exactly-what-it-changed` **passes today and must keep passing**. It is the equivalence guard. It replays a sequence covering every kind of write and compares each stored event's tags with a whole-state comparison written in the test.

Add tests of your own in `bounded_reads_more_test.clj` where your design has edges the guard does not reach, red first where they can be.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-13`, branch `slice/13-bounded-reads`. Work only there and **do not commit**.
- **Focused runs:**
  ```
  clojure -M:test ai.obney.ontology.bounded-reads-test ai.obney.ontology.property-test ai.obney.ontology.structural-footprint-test ai.obney.ontology.footprint-test ai.obney.ontology.revision-scope-test ai.obney.ontology.projection-generation-test ai.obney.ontology.lifecycle-test ai.obney.ontology.relationship-test
  ```
  plus your own namespace.
  - The project runner takes namespace names only. To run a single var, use a script with `clojure -Sdeps '{:aliases {:t {:extra-paths ["test" "bench"] :extra-deps {org.clojure/test.check {:mvn/version "1.1.3"} obneyai/grain-event-store-sqlite-v3 {...as above...}}}}}' -M:t -i <script>`. `-M:test -i` does not work, because the alias's main opts intercept it.
  - Also run `./scripts/lint.sh` (0 findings) and `python3 scripts/check_obligations.py` (pass).
  - The orchestrator runs the whole suite.
- **Timing tests** compare two graphs in one process. Run them when no other heavy JVM of yours is running.
- **JVMs:** one at a time, and leave none running. Other JVMs are not yours.

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `scripts/`, `deps.edn`, `bounded_reads_test.clj`, and any other existing test.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The whole suite.
- The E18 probe at 4k, 20k and 40k on both backends.
- Mutation tests:
  - a touched key not recorded
  - a cascade edge left out
  - touched keys leaking into the reducer output

## Report back
1. Files changed.
2. The root cause, confirmed with before and after profiles, and any second cost found.
3. Focused-run, lint and obligation output, pasted.
4. Red-to-green per test, honestly, including your own mis-steps.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
