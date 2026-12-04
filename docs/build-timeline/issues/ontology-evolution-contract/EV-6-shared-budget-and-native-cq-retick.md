# EV-6 — Shared budget and native CQ re-tick

**Type:** AFK  
**Blocked by:** EV-4Q, EV-5A, EV-6P  
**Status:** implemented and independently inspected.

## Parent

[PRD — one durable ontology Evolution workflow](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium) is the behavioral source of truth, especially `EvolutionBudget`, `BudgetReservation`, `RejectUnsupportedEvolutionBudget`, `RejectDuplicateEvolutionBudgetDimension`, `ReserveSharedEvolutionBudget`, `TerminateOnEvolutionBudgetExhaustion`, `ContinueEvolutionWithinDomainBound`, `FailOnExecutionSafetyCap`, `ParentBudgetBoundsAllReservations`, `AcceptedEvolutionBudgetDimensionsAreUnique`, `BudgetedEvolutionWorkUsesParentReservations`, and `SafetyCapExceedsDomainIterationBound`.

## What to build end-to-end

Through the canonical `run-evolution!` boundary, make the parent Evolution run own one enforceable budget whose supported dimensions are reserved and charged by every delegated behavior and CQ intervention. Reject unsupported enforced dimensions before execution; observational dimensions remain observable without pretending they are enforced. Exhaustion terminates the run as `partial` with `evolution_budget_exhausted` rather than allowing a child to mint a fresh budget.

Drive a failed CQ objective through ORC's existing whole-tree `:on-fail :running` re-tick on the same linked Execution. Domain iteration exhaustion, parent-budget exhaustion, execution timeout, and the larger ORC safety tick cap must remain separate terminal causes. Do not add a new loop primitive.

## Acceptance criteria

- [x] `run-evolution!` rejects an unsupported enforced budget dimension and duplicate limits for the same dimension before starting an Execution, while accepting supported enforced dimensions and observational dimensions.
- [x] Every delegated stage and CQ intervention reserves positive spend against the parent run and cannot reserve more than the remaining amount in that dimension.
- [x] Projection readback proves aggregate reservations never exceed the parent limit and every reservation is attributed to the linked child Execution trace.
- [x] Parent-budget exhaustion durably records `lifecycle = terminal`, `outcome = partial`, and `termination_reason = evolution_budget_exhausted`.
- [x] A failing CQ within the domain bound requests a native whole-tree re-tick of the same Execution and increments the domain iteration count without constructing a new workflow or Evolution run.
- [x] The ORC safety tick cap is strictly larger than the domain iteration bound and records `execution_safety_cap_reached`; it is not mislabeled as CQ exhaustion or budget exhaustion.
- [x] Tests cross the public command boundary and read back both the Grain Evolution projection and the linked ORC Execution/tick evidence.
- [x] The caller-owned reservation command UUID is the exact durable `reservation-id` in the event body, command result, public projection, and focal workflow blackboard; exact replay is a no-op, changed identity facts conflict, and a second identity cannot reserve the same run/dimension/focal trace. Conflict results carry exact `:ontology/reservation-conflict` values `:identity-facts-mismatch`, `:focal-spend-already-reserved`, or `:capacity-exhausted`; only the last authorizes durable exhaustion evidence, without message matching.

## Reservation conflict binding

`reserve-evolution-budget!` preserves the standard `::anom/category` while adding one closed domain field for the
three reservation conflicts that the public wrapper must distinguish:

- `{:ontology/reservation-conflict :identity-facts-mismatch}` — the reservation ID already owns different immutable
  run/dimension/amount/trace facts.
- `{:ontology/reservation-conflict :focal-spend-already-reserved}` — a different reservation ID already owns the
  same run, dimension, and focal Execution trace.
- `{:ontology/reservation-conflict :capacity-exhausted}` — the requested amount genuinely exceeds remaining enforced
  capacity after identity/focal ownership checks.

The wrapper may invoke durable budget-exhaustion reconciliation only for `:capacity-exhausted`. It must not infer a
cause from `::anom/conflict`, event absence, anomaly text, or projection timing. Exact replay remains a successful
no-op and returns the durable reservation identity rather than a conflict.

## Spec obligations covered

Exactly **36** stable obligations from `allium plan specs/ontology.allium`:

- `enum-comparable.BudgetDimension`
- `enum-comparable.BudgetEnforcement`
- `value-equality.BudgetLimit`
- `entity-fields.BudgetLimit`
- `value-equality.EvolutionBudget`
- `entity-fields.EvolutionBudget`
- `entity-fields.BudgetReservation`
- `rule-success.RejectUnsupportedEvolutionBudget`
- `rule-failure.RejectUnsupportedEvolutionBudget.1`
- `rule-success.RejectDuplicateEvolutionBudgetDimension`
- `rule-failure.RejectDuplicateEvolutionBudgetDimension.1`
- `rule-success.ReserveSharedEvolutionBudget`
- `rule-failure.ReserveSharedEvolutionBudget.1`
- `rule-failure.ReserveSharedEvolutionBudget.2`
- `rule-failure.ReserveSharedEvolutionBudget.3`
- `rule-failure.ReserveSharedEvolutionBudget.4`
- `rule-failure.ReserveSharedEvolutionBudget.5`
- `rule-failure.ReserveSharedEvolutionBudget.6`
- `rule-entity-creation.ReserveSharedEvolutionBudget.1`
- `rule-success.ReplaySharedEvolutionBudgetReservation`
- `rule-failure.ReplaySharedEvolutionBudgetReservation.1`
- `rule-failure.ReplaySharedEvolutionBudgetReservation.2`
- `rule-success.TerminateOnEvolutionBudgetExhaustion`
- `rule-failure.TerminateOnEvolutionBudgetExhaustion.1`
- `rule-success.ContinueEvolutionWithinDomainBound`
- `rule-failure.ContinueEvolutionWithinDomainBound.1`
- `rule-failure.ContinueEvolutionWithinDomainBound.2`
- `rule-failure.ContinueEvolutionWithinDomainBound.3`
- `rule-failure.ContinueEvolutionWithinDomainBound.4`
- `rule-success.FailOnExecutionSafetyCap`
- `rule-failure.FailOnExecutionSafetyCap.1`
- `invariant.ParentBudgetBoundsAllReservations`
- `invariant.AcceptedEvolutionBudgetDimensionsAreUnique`
- `invariant.BudgetedEvolutionWorkUsesParentReservations`
- `invariant.BudgetReservationIdentityAndFocalSpendAreReplayStable`
- `invariant.SafetyCapExceedsDomainIterationBound`

## Prototype decision and cadence

No per-slice prototype. The architecture-level P-1 prototype is the required proof for the shared-budget/native-re-tick shape and must finish before EV-4 begins, so this slice consumes that settled decision rather than reopening it. EV-6 implementation also waits for EV-4Q's published advanced-node fidelity, EV-5A's real lifecycle and terminal-state API, and EV-6P's ordinary-delegate root-budget propagation. If a prerequisite falsifies the ratified shape, stop and return to the grill/PRD instead of improvising here.

## Handoff dependency and dispatch gate

The dependency gate is satisfied. EV-6P landed and passed independent `/inspect-orc`; re-propagation preserved the admission RED and added a real-parent/real-child reservation RED. The first implementation pass stopped at duplicate-limit ambiguity. The user ratified rejection, `/tend` added three stable obligations, and `/propagate` witnessed the new public RED. Continue with [`EV-6A-duplicate-budget-and-correlation-HANDOFF.md`](../../handoff-plan/EV-6A-duplicate-budget-and-correlation-HANDOFF.md).

## TDD and `/inspect-orc` stage gate

Implement one vertical behavior at a time: RED through `run-evolution!` and projection readback, minimum GREEN implementation, then refactor while green. After any dispatched implementation, the orchestrator must run `/inspect-orc`: rerun the focused and relevant broader tests, reread the command/event/projection and ORC re-tick paths, attempt over-reservation and terminal-cause confusion, and verify real Execution readback. Do not commit before that independent inspection, and commit only when explicitly asked.

## Do NOT touch

- Do not edit `specs/*.allium`; ambiguity or mismatch returns to the grill/tend loop.
- Do not add a repeat/decorator/loop engine primitive.
- Do not replace known-shape control with `:repl-researcher`.
- Do not silently coerce unsupported enforced dimensions into observational ones.
- Do not alter identity, quarantine/review, retrieval/SHACL, RDF export, or legacy-builder behavior in this slice.

## Report back

- Report the exact tests and live/public probes run, including proof that the expected suites actually ran.
- Include the line `36 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Report every generated mock, stub, TODO, skeleton, skip, or infrastructure gap.
- Classify every divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Include event/projection evidence for the shared budget and same-Execution native re-tick.
- Include this coverage-ledger line for the orchestrator to apply when verified: `EV-6 — shared parent budget and native CQ re-tick: <implemented/partial/blocked>; 36 obligations, M covered, K uncovered; exact durable reservation identity/replay + public boundary + Grain projection + linked ORC Execution read back <yes/no>.`
- Report mis-steps and anything not independently verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc` for the required independent inspection; verify returned values and durable projections; do not weaken generated tests; do not commit, stage, or deploy unless asked.
