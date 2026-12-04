# EV-6 handoff — Shared parent budget and native CQ re-tick

## Status and witnessed REDs

All blockers have landed and been independently inspected: EV-4Q, EV-5A, and EV-6P. EV-6P established that ordinary,
nested, and parallel ORC delegates inherit one root LLM-call allowance and stable root execution identity. Do not
reimplement that generic counter in Ontology.

Two protected public contracts are genuinely RED against the landed tree:

```text
ev6-shared-budget-contract-test
1 test, 4 assertions, 2 failures, 0 errors

ev6-parent-budget-reservation-contract-test
1 test, 15 assertions, 13 failures, 0 errors
```

The first fails because enforced `:cq-interventions` is still rejected and no Evolution record is created. The second
has two passing controls: `run-evolution!` succeeds and a real delegated child tick is durably linked beneath the
canonical root. Every assertion for the missing Ontology reservation command, event, schema, projection, idempotency,
and remaining-capacity enforcement fails. This rules out workflow construction and child-trace discovery as the cause.

Protected SHA-256 values:

- `ev6_shared_budget_contract_test.clj`:
  `548712b581a2a477f2a24ade41a32e01b6f2698dadd6516ca6a1ac8eca540186`
- `ev6_parent_budget_reservation_contract_test.clj`:
  `71bfcf9789237b330b32dc7caa5a692e882b96b335a1dd0bbd532125b0382781`
- EV-6P ordinary-delegate contract:
  `744ae5811d465eb9783885a03834ded149794d662c7b754a9ed0434504f1720e`
- EV-6P nested/parallel contract:
  `b63c7485105ba2d94896e0571f2d562caa466fcd8b6c541f80d0602c308d463f`
- Ontology spec:
  `ea9baa5ab0516d404e8e3c1b71a0ddd64543c68984320efeb6c89133b9a49561`
- ORC spec:
  `6cc07e5c1a90becdc11d6506d95fab24c1d81581fb7f44e36bfc2a03e24567dd`

Generated tests are contract. Do not edit, weaken, skip, or replace them.

## Suggested skills

Use `/tdd` for implementation. The orchestrator will independently use `/inspect-orc` and `/weed` after the patch is
frozen. Do not run `/tend` or edit the Allium model inside this handoff; a real ambiguity must stop and return to the
orchestrator.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `docs/build-timeline/issues/ontology-evolution-contract/EV-6-shared-budget-and-native-cq-retick.md`
5. `specs/ontology.allium`: `BudgetDimension`, `BudgetEnforcement`, `BudgetLimit`, `EvolutionBudget`,
   `BudgetReservation`, the five EV-6 rules, and the three EV-6 invariants
6. `specs/orc-service.allium`: `DelegateToWorkflow` and `SharedLlmCallBudget`
7. Both protected EV-6 tests named above, in full
8. `docs/build-timeline/handoff-plan/EV-6P-ordinary-delegate-shared-budget-HANDOFF.md`
9. EV-6P landed seams and tests:
   - `components/orc-service/src/ai/obney/orc/orc_service/core/runtime.clj`
   - `components/orc-service/src/ai/obney/orc/orc_service/core/todo_processors.clj`
   - the ordinary and nested/parallel shared-budget contracts
10. EV-4/EV-5A public Evolution seams:
    - `components/ontology/src/ai/obney/orc/ontology/interface.clj`
    - `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`
    - `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`
    - `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`
11. `components/orc-service/test/ai/obney/orc/orc_service/running_retick_test.clj`
12. `components/ontology/test/ai/obney/orc/ontology/ev4_canonical_evolution_run_test.clj`, especially
    `det-e2e-133-composed-delegate-reticks-under-one-canonical-execution`
13. Existing EV-5A generated/inspection tests and the public terminal mutation/cause-correlation code. Reuse the real
    first-terminal CAS; do not invent a second lifecycle writer.

## Verbatim specification excerpt

```allium
enum BudgetDimension { model_calls | tokens | elapsed_milliseconds | cq_interventions }
enum BudgetEnforcement { enforced | observational }

value BudgetLimit {
    dimension: BudgetDimension
    amount: Integer
    enforcement: BudgetEnforcement
}

value EvolutionBudget {
    limits: List<BudgetLimit>
}

entity BudgetReservation {
    run: EvolverRun
    dimension: BudgetDimension
    amount: Integer
    execution_trace: EvaluationTrace
    reserved_at: Timestamp
}

rule RejectUnsupportedEvolutionBudget {
    when: RunEvolutionRequested(consumer, ontology, goal, sources, budget, retrieval_profile, mandatory_stages)
    requires: budget.limits.any(limit => limit.enforcement = enforced and not supported_budget_dimension(limit.dimension))

    ensures: EvolutionRequestRejected(reason: unsupported_budget_dimension)
}

rule ReserveSharedEvolutionBudget {
    when: EvolutionBudgetReservationRequested(run, dimension, amount, execution_trace)
    requires: run.lifecycle = running
    requires: amount > 0
    requires: amount <= remaining_budget(run, dimension)
    requires: execution_trace_belongs_to_run(execution_trace, run.execution_trace)

    ensures: BudgetReservation.created(
        run: run,
        dimension: dimension,
        amount: amount,
        execution_trace: execution_trace,
        reserved_at: now
    )
}

rule TerminateOnEvolutionBudgetExhaustion {
    when: EvolutionBudgetExhausted(run)
    requires: run.lifecycle = running

    ensures: run.lifecycle = terminal
    ensures: run.outcome = partial
    ensures: run.termination_reason = evolution_budget_exhausted
    ensures: run.completed_at = now
}

rule ContinueEvolutionWithinDomainBound {
    when: ExitGateEvaluated(run)
    requires: run.lifecycle = running
    requires: question_pass_rate(run) < config.question_pass_threshold or question_unknown_rate(run) > config.question_unknown_threshold
    requires: run.iterations_used < config.max_loop_iterations
    requires: remaining_budget(run, cq_interventions) > 0

    ensures: run.iterations_used = run.iterations_used + 1
    ensures: EvolutionWorkflowRetickRequested(run: run, execution_trace: run.execution_trace)
}

rule FailOnExecutionSafetyCap {
    when: ExecutionSafetyCapReached(run)
    requires: run.lifecycle = running

    ensures: run.lifecycle = terminal
    ensures: run.outcome = failed
    ensures: run.termination_reason = execution_safety_cap_reached
    ensures: run.completed_at = now
}

invariant ParentBudgetBoundsAllReservations {
    for run in EvolverRuns:
        run.budget_reservations.all(reservation =>
            total_reserved(run, reservation.dimension) <= budget_limit(run.budget, reservation.dimension))
}

invariant BudgetedEvolutionWorkUsesParentReservations {
    for run in EvolverRuns:
        budgeted_child_executions(run).all(execution_trace =>
            run.budget_reservations.any(reservation =>
                reservation.execution_trace = execution_trace and
                reservation_covers_budgeted_work(reservation, execution_trace)))
}

invariant SafetyCapExceedsDomainIterationBound {
    config.execution_safety_tick_cap > config.max_loop_iterations
}
```

## Exact implementation boundary

### Admission

Extend the existing enforced Evolution budget support from only `:model-calls` to exactly
`#{:model-calls :cq-interventions}`. Continue accepting declared observational dimensions without claiming enforcement.
Continue rejecting any other enforced dimension before the run or ORC execution exists. Preserve the accepted budget
value exactly in the Evolver projection.

Map the accepted parent configuration into ORC's already-landed generic execution limits: the enforced model-call
amount becomes root `:llm-call-budget`; the execution safety cap becomes root `:max-ticks`. The safety cap must be
strictly greater than the domain CQ iteration bound. Do not expose or allow callers to set internal EV-6P root identity
options.

### Durable Ontology reservation ledger

Add the real public boundaries demanded by the protected test:

```clojure
(reserve-evolution-budget!
  ctx {:command/id command-id
       :run-id run-id
       :dimension dimension
       :amount amount
       :execution-trace-id child-trace-id})

(get-budget-reservations ctx run-id)
```

Implement an authorized closed Grain command, schema-valid `:ontology/evolution-budget-reserved` event, producer-owned
read model/query, and public wrapper. Projection rows carry exactly `:run-id`, `:dimension`, `:amount`,
`:execution-trace-id`, and a string `:reserved-at` timestamp.

Validate the run is running, amount is positive, the dimension has an enforced parent limit, remaining capacity is
sufficient, and the supplied trace belongs to the run's linked ORC trace family. Follow durable `orc/get-tick`
`:parent-tick-id` ancestry to the linked root; do not trust a caller-supplied parent/root or match by sheet name. A
missing, unrelated, or other-tenant trace fails closed.

The remaining-capacity read and append must share a Grain CAS boundary. The same caller `:command/id` is idempotent and
cannot double-charge; simultaneous different command identities cannot exceed the dimension limit. Preserve caller
identity through the public boundary so the command schema validates it; do not replace it with a random UUID.

### Thin versioned stage wrapper

Build/reuse one Evolution-owned, versioned wrapper shape:

```text
parent delegate
  -> wrapper sequence
       -> deterministic :code reserve-parent-budget
       -> :delegate reusable domain stage
```

The reservation node is inside the child wrapper so `(:tick-id ctx)` is the real attributable child execution trace.
It calls the public Ontology reservation boundary before any budgeted child effect. Failed reservation routes through
deterministic condition/fallback structure and does not delegate the domain work. Nested domain delegates consume the
wrapper reservation; they do not mint a second Evolution reservation. Keep generic ORC LLM-call enforcement in ORC.

### Exhaustion, domain re-tick, and safety cap

Budget exhaustion must be cause-shaped and durable. A rejected next reservation records/derives the exhaustion cause;
the workflow takes its explicit exhausted branch; the domain terminal account lands only after the linked ORC execution
has reached the eligible durable terminal state. Reuse EV-5A's first-terminal CAS and projection. The caller may not
supply `:outcome`, `:termination-reason`, or a fabricated trace. Result:
`terminal / partial / evolution-budget-exhausted`.

For a failed CQ objective with remaining CQ budget and domain iterations, reserve one `:cq-interventions` unit, increment
the durable domain iteration exactly once, and use the existing whole-root `:on-fail :running` behavior. The same
Evolution run, linked root tick/execution ID, and published workflow version remain in force. Do not construct a new
workflow, root execution, host-language loop, or RLM loop.

Keep the ORC `:max-ticks` guard strictly larger than the domain iteration maximum. If that guard is durably reached
while the run is still running, reconcile it through the first-terminal CAS as
`terminal / failed / execution-safety-cap-reached`. Never label a caller wait timeout, execution timeout, CQ exhaustion,
or budget exhaustion as the safety cap.

## One-test-at-a-time TDD cycles

Run every cycle with explicit `clojure.test` counters and a bounded JVM. The repository's raw test invocation can exit
zero despite assertion failures.

1. **Admission RED → GREEN.** Personally rerun only
   `canonical-budget-admission-is-closed-and-cq-enforceable`. Witness the existing 2 failures. Make exactly enforced
   `:cq-interventions` acceptable while retaining unsupported-enforced rejection and exact observational projection.
2. **First reservation RED → GREEN.** Rerun only
   `delegated-child-reserves-once-from-the-parent-ledger`. Witness all 13 missing-seam failures. Implement the minimum
   public command/event/schema/projection/CAS and real child ancestry validation to make all 15 assertions green.
3. **Reservation rejection attacks, one RED cycle each.** Add separate public tests for: non-running/terminal run;
   non-positive amount; amount beyond remaining capacity including simultaneous callers; and trace outside the linked
   family/tenant. Each rejection must append no reservation. Stop if the public anomaly or recovery contract is
   ambiguous.
4. **Reserve-before-work wrapper RED → GREEN.** Add one public build/publish/run tracer whose stage effect is observable.
   First prove budgeted work occurs without a reservation; then introduce the thin wrapper and prove reservation is
   projected before the stage effect. Retry the same child/reservation command and prove no duplicate. Attack a failed
   reservation and prove the domain delegate never starts.
5. **Exhaustion terminal RED → GREEN.** Spend the final allowed unit, attempt one more budgeted child, and prove the
   cause/evidence precedes one immutable terminal account:
   `:lifecycle :terminal`, `:outcome :partial`, `:termination-reason :evolution-budget-exhausted`, same linked trace, no
   extra child work. Retry/late evidence must not rewrite it.
6. **Native CQ re-tick RED → GREEN.** Use a published canonical tree with real `:on-fail :running`. A failing CQ within
   the domain bound reserves one intervention per iteration, increments the durable iteration exactly once, and
   re-ticks the same root execution. Read the root/child ticks and Evolver projection; prove no new run, sheet, root, or
   version.
7. **Safety-cap distinction RED → GREEN.** Configure the ORC safety cap strictly above the domain iteration bound.
   Drive the safety cap and prove one `failed/execution-safety-cap-reached` terminal account. Attack nearby budget
   exhaustion, durable execution timeout, and caller wait timeout so none are relabeled.
8. **Refactor and gates.** Only after all focused cycles are green, remove duplication without changing public behavior.
   Run the protected EV-6 contracts, EV-5A terminal/correlation tests, EV-4 root re-tick/delegate tests, EV-6P shared
   budget tests, relevant requested-execution/runtime tests, headless ontology and ORC bricks as needed, `poly check`,
   Allium check/analyse, diff/staging/hashes/JVM hygiene.

Do not prewrite all cycle tests before implementation. Finish RED → minimum GREEN → refactor for each vertical slice.
If a later cycle reveals a missing specification decision, stop at the contractual gate and report the exact
counterexample.

## Required live/public evidence

- Public `run-evolution!` with accepted mixed enforced/observational budget and exact projected readback.
- Public reservation command through schema/command/event/CAS/read model/query, attributed to a real delegated child
  tick under the linked root.
- Event order proving reservation before work and zero work on rejected reservation.
- Concurrent over-reservation attempt proving projected total never exceeds the accepted limit.
- Native same-root re-tick with durable `iterations-used` and CQ reservations.
- Exhaustion and safety-cap terminal accounts through the EV-5A terminal projection, with exact cause distinction and
  immutable first terminal.
- Root/child ORC tick options showing EV-6P root identity and generic LLM-call allowance remain intact.

The orchestrator will independently rerun `/inspect-orc`, attack ancestry, tenant isolation, concurrency, crash/retry,
terminal-cause correlation, and same-execution claims, then run `/weed` and audit all 27 obligations.

## Do NOT touch

- `specs/*.allium`, either protected generated EV-6 test, or the accepted EV-6P generated tests.
- ORC delegate propagation, generic LLM counter semantics/durability, RLM semantics, new behavior-tree node kinds, or a
  new repeat/decorator/loop primitive.
- Behavior-memory, R-inject, harvesting, minting/self-learning ontology ownership, or any ontology other than the
  addressed goal-scoped Evolution run.
- EV-7 failure attribution, EV-8 blocked lifecycle, EV-9 intervention evidence payloads, EV-11 success/fragmentation
  gate, or EV-14 whole-arc live proof beyond the minimum seams this slice owns.
- Existing tests to make the suite pass. Do not stage, commit, push, or deploy.

## Report back

- Exact RED/GREEN sequence, commands, counters, time bounds, and root cause for every failure or harness issue.
- Files changed and protected hashes.
- Command/event/projection and ORC root/child evidence, including concurrency and retry results.
- `27 obligations, M covered, K uncovered`, with every uncovered obligation named and explained.
- Every mock, injected fake, stub, TODO, skeleton, skip, environment gap, and external-provider limitation.
- Classify each divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- State explicitly that this is the goal-scoped Evolution ontology path and did not touch harvesting/minting.
- Coverage line:
  `EV-6 — shared parent budget and native CQ re-tick: <implemented/partial/blocked>; 27 obligations, M covered, K uncovered; public boundary + Grain projection + linked ORC Execution read back <yes/no>.`

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding: preserve events-first ORC/Grain behavior; use public component interfaces; use
authorized closed commands and schema-valid events; avoid bare appends; prove projections as well as return values;
keep generated tests immutable; report the warning-bearing Allium baseline truthfully; and make no external-provider,
commit, stage, or deployment claim.
