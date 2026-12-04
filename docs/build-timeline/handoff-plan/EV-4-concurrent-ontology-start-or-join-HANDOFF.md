# EV-4 continuation handoff — concurrent ontology start-or-join

## Status and dependency gate

P-3, UP-1, and EV-4R are complete and independently inspected. The real ORC public seam now accepts a caller-owned
`tick-id`, atomically starts or joins that durable execution, rejects incompatible identity reuse, and reconstructs
the terminal public result from event-backed projections. Do not recreate that mechanism in ontology code.

EV-4 remains RED at the ontology aggregate boundary. On the current shared tree, the unchanged public regression
`simultaneous-identical-starts-converge-on-one-run-pass-and-execution` produced:

```text
FAIL: one requested Source has one producer-owned Source pass
expected: 1
actual: 2
```

The shell exited zero only because the focused `clojure.test/test-vars` harness does not convert assertion counters
to a process exit. The assertion itself ran and failed. Root cause is code-mapped: `:ontology/start-evolution-run`
performs a projection read and then returns the run plus Source-pass events without `:command-result/cas`. Two
handlers can both observe absence and append. `evolver-runs*` masks the duplicate run fact by keying on `run-id`;
the producer-owned Source-pass projection truthfully exposes both randomly identified pass facts.

## Read first

Read these completely before editing:

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `components/ontology/CONTEXT.md`
5. `docs/build-timeline/issues/ontology-evolution-contract/EV-4-canonical-run-evolution-start-and-trace-link.md`
6. `docs/build-timeline/issues/ontology-evolution-contract/README.md`, especially P-3 and EV-4R
7. `docs/build-timeline/issues/ontology-evolution-contract/EV-4R-durable-requested-execution-start-or-join.md`
8. `components/ontology/test/ai/obney/orc/ontology/ev4_retry_safe_mutation_test.clj`
9. `components/ontology/test/ai/obney/orc/ontology/ev4_canonical_evolution_run_test.clj`
10. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`, the `start-evolution-run` command
11. `components/ontology/src/ai/obney/orc/ontology/interface.clj`, especially `run-evolution!`
12. Existing Grain-CAS examples in ontology commands (`request-consolidation` and harvested subtree minting)
13. ORC's inspected requested-execution implementation and tests; consume its public API, do not alter it

## Verbatim specification excerpt

Do not edit the specification. The orchestrator is its only writer.

```allium
@guarantee RetrySafeMutation
    -- Repeating or simultaneously submitting a lifecycle mutation with the
    -- same command identity returns the same generated domain identity and
    -- appends no duplicate mutation. For Run Evolution, the first accepted
    -- request owns one run, one Source pass per requested Source and one
    -- deterministic ORC execution identity; every caller joins that durable
    -- execution and reads the same eventual result. This remains true across
    -- replicas and restart, without relying on a process-local lock or promise.

@guarantee CanonicalEvolutionOperation
    -- Run Evolution is the canonical public operation: one authorized,
    -- tenant-scoped request starts one prebuilt versioned ORC workflow and
    -- one durable Evolution run. Simultaneous identical request identities
    -- atomically start or join that same run and execution. Legacy direct builders remain explicitly
    -- separate and deprecated until equivalence is proved or they are
    -- removed as a breaking change; callers are never silently redirected.
```

```allium
rule StartCanonicalEvolutionRun {
    when: RunEvolutionRequested(consumer, ontology, goal, sources, budget, retrieval_profile, mandatory_stages)
    requires: sources.count > 0
    requires: retrieval_profile.signals.any(declaration => declaration.signal = graph_bfs)
    requires: budget.limits.all(limit => limit.amount > 0)
    requires: budget.limits.all(limit => limit.enforcement = observational or supported_budget_dimension(limit.dimension))

    ensures: EvolutionWorkflowExecutionRequested(run: created, sources: sources)
}
```

## Exact change

Repair only the ontology-side start boundary:

- Give the run-start event a deterministic, tenant-scoped identity tag derived from the accepted command/run ID.
- Return Grain `:command-result/cas` that atomically proves no run-start fact with that identity exists when the
  run plus all producer-owned Source-pass facts append. The whole append wins or loses together.
- When the public start loses that CAS race, treat the conflict as a join signal: read the accepted projected run,
  use its persisted request fields, and continue through the already-inspected ORC deterministic execution seam.
- Account for projection visibility without a process-local correctness lock. Use existing public Grain/ORC
  mechanisms; do not busy-wait indefinitely, duplicate events, or translate every conflict into a retry.
- Preserve first-accepted ownership for same-command retries. The accepted durable request—not a competing retry
  payload—owns the run and execution inputs, and a later payload difference cannot replace it. ORC's lower-level
  requested-execution seam still rejects incompatible reuse when a caller has not normalized through that accepted
  ontology record; do not conflate the two idempotency boundaries.
- Preserve exactly one randomly or deterministically identified Source pass per accepted Source. Do not hide
  duplicates in the read model.

No Grain upstream change and no behavior-tree node change is authorized. A multi-promise registry or local mutex
may not be used as correctness; EV-4R already owns execution waiting and reconstruction.

## TDD cycle list

Work vertically, one public test at a time:

1. Re-run only `simultaneous-identical-starts-converge-on-one-run-pass-and-execution` and witness the existing RED
   (`2` passes for one Source). Do not edit the test.
2. Add the minimum Grain CAS to `start-evolution-run`; run the same test. If the losing public caller now surfaces
   a conflict or misses the not-yet-visible projection, keep the cycle RED and repair the public join path.
3. GREEN requires both callers to return maps with `:success`, equal `:trace-id`, one linked run, one Source pass,
   and one root trace. Read all three projections back.
4. Re-run the existing public crash-retry regressions proving that a changed retry payload cannot replace the first
   accepted goal/source/budget/retrieval data. Do not add a contradictory ontology-level rejection test.
5. Re-run the crash-before-dispatch, crash-after-dispatch, invented-trace, unrelated-trace, canonical EV-4, EV-4R
   requested-execution, SQLite start-or-join, root re-tick, and published-delegate tests.
6. Refactor only while green, then run the ontology brick and proportionate ORC brick gates.

## Inspection continuation — immutable trace-link fact

Independent inspection of the first repair found that `link-evolution-execution` retained the same projection-read-
then-append race that start formerly had. A minimized real-command probe appended two link facts, and the durable
regression `ev4_concurrent_fact_idempotency_test.clj` is RED: 1 test, 4 assertions, 1 failure (expected one link fact,
observed two). Repair this as a separate vertical cycle with Grain CAS on the stable run/trace identity. One caller
may win and the other may receive a conflict at the command layer; the public `run-evolution!` boundary already
normalizes only an already-landed identical link. Do not weaken the new test or hide duplicate events in projection.

## Inspection continuation — completed-stage fact

After the link cycle is GREEN, the same inspection-generated namespace contains a second isolated RED. Two
`record-evolution-stage` commands are forced past the same stale projected `completed-stages` guard. The current
result is 2 tests, 8 assertions, 1 failure: link uniqueness remains green, but one completed stage appended two
durable facts. Add a deterministic run/stage identity tag and Grain CAS guarding absence of that fact. Do not merge
this cycle with link work, and do not replace the projection's set semantics with event duplication.

Generated/existing tests are contract. Never weaken, delete, skip, narrow, over-mock, or rewrite them to pass.

## Do NOT touch

- `specs/*.allium`, `specs/COVERAGE.md`, or generated obligation ledgers.
- `components/ontology/test/ai/obney/orc/ontology/ev4_retry_safe_mutation_test.clj` except to report a genuine test
  translation bug to the orchestrator; do not change it yourself.
- `components/ontology/test/ai/obney/orc/ontology/ev4_canonical_evolution_run_test.clj`.
- ORC engine semantics, EV-4R production/tests, Grain internals, or a new loop/repeat/decorator primitive.
- `CONTEXT.md`, ADRs, issue/README/checklist files, EV-5+, legacy builder behavior, providers, benchmarks, or
  unrelated dirty-tree work.
- Git staging, commits, pushes, deploys, cleanup, or deletion.

## Required report-back

- Exact RED and GREEN commands and assertion totals; distinguish shell exit from Clojure assertion outcome.
- Run ID, trace ID, exact Source-pass count, root trace count, link count, stage count, and both callers' public
  results from the real Grain/ORC public boundary.
- `21 obligations, M covered, K uncovered`, with every uncovered obligation named/reasoned.
- Every divergence classified as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Every mock, stub, TODO, skeleton, skip, injected fixture, infrastructure limit, and personal misstep.
- Focused suites, `clojure -J-Djava.awt.headless=true -M:poly test brick:ontology`, proportionate ORC tests,
  `clojure -M:poly check`, `git diff --check`, protected-file hashes, and orphan-process evidence.
- Do not claim `/weed`, Allium convergence, `/inspect-orc`, live-provider behavior, or completion; the orchestrator
  owns the independent falsification pass.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding:

- Use real Grain commands, schema-valid events, and projection readback; no bare event-store appends.
- Use ORC's events-first execution model and `:delegate` composition seam; deterministic structure surrounds LLM
  work, and lone LLM/code nodes remain valid for atomic responsibility.
- Keep every direct event-store operation tenant-scoped and every adapter-exposed command/query deny-by-default
  with an explicit authorization predicate.
- Confirm zero orphan this-repo JVMs after live runs; never use a blanket JVM kill.
- Commit, stage, deploy, or publish only when explicitly asked.
