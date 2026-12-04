# EV-6B handoff — Reservation identity and replay

## Status and dependency gate

EV-6's shared parent budget is implemented and its public reservation boundary already exists. This continuation is
limited to the six newly tended obligations that make reservation identity durable and make focal spend replay-stable.
The accepted propagated contract is RED, independently inspected, and ready for implementation handoff against the
current production code:

```text
ev6-budget-reservation-validation-test
14 tests, 103 assertions, 76 passed, 27 failed, 0 errors
```

The six obligations are `0 covered, 6 uncovered`:

- `rule-failure.ReserveSharedEvolutionBudget.5`
- `rule-failure.ReserveSharedEvolutionBudget.6`
- `rule-success.ReplaySharedEvolutionBudgetReservation`
- `rule-failure.ReplaySharedEvolutionBudgetReservation.1`
- `rule-failure.ReplaySharedEvolutionBudgetReservation.2`
- `invariant.BudgetReservationIdentityAndFocalSpendAreReplayStable`

Frozen inputs:

- `specs/ontology.allium` SHA-256:
  `92626c0265d8d71c5d9d11d20190add124649b99df6029474740474159f77a03`
- EV-6 issue SHA-256:
  `d71da3297183302737bb8dd3926b007fec4ce16969b9527e7290b5cdc24418f3`
- protected generated contract SHA-256:
  `9b1e1afca40c29a50853193bcb3f585153f9153e97b02d5502c143b66d5e1cb7`
- deterministic E2E checklist SHA-256:
  `97199971b8839c87722b2c38f0cb91b48b53dcc4ae2b5f2ac0069f890d46f52b`

The protected contract is generated contract. Do not edit, weaken, skip, narrow, or replace it. Use `/tdd` for the
implementation. The orchestrator will run `/inspect-orc` and `/weed` independently after the implementation freezes.

Before touching production, recompute all four frozen hashes above and rerun the protected namespace. Stop and return
to the orchestrator if any hash differs or if the RED is not exactly `14 tests, 103 assertions, 76 passed, 27 failed,
0 errors`; do not implement against a moving contract or explain away a harness mismatch.

EV-9 remains blocked on this prerequisite. Do not draft or implement EV-9 against an anticipated shape. Its handoff
must be written only after this slice's real API lands and passes independent inspection, using the actual signatures
and projection fields.

## Read first

Read these in order before changing code:

1. `AGENTS.md`, including the repository-owned spec-integrated inspection extension.
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
3. `docs/ORC-PRINCIPLES.md`, especially events-first behavior, public projections, and deterministic structure around
   delegated work.
4. `components/ontology/docs/adr/0013-one-evolution-budget-governs-the-run-and-its-delegates.md`, the ratified
   one-parent-budget decision and its delegate/accounting consequences.
5. `docs/build-timeline/issues/ontology-evolution-contract/EV-6-shared-budget-and-native-cq-retick.md`, especially
   the unchecked reservation-identity acceptance criterion, the exact six obligations, and the dependency rule.
6. `specs/ontology.allium`: `BudgetReservation`, `ReserveSharedEvolutionBudget`,
   `ReplaySharedEvolutionBudgetReservation`, and `BudgetReservationIdentityAndFocalSpendAreReplayStable` around the
   current reservation rules and invariants. The spec is frozen for this slice.
7. `components/ontology/test/ai/obney/orc/ontology/ev6_budget_reservation_validation_test.clj` in full. The new protected
   tracer begins at `reservation-identity-replay-and-focal-spend-are-stable` (currently line 684) and covers the exact
   six obligations through the public Ontology and ORC interfaces.
8. `components/ontology/src/ai/obney/orc/ontology/interface.clj`:
   - `get-budget-reservations [ctx run-id]` (currently lines 169–180), the authorized public query path;
   - `reserve-parent-evolution-budget-node [{:keys [inputs tick-id node] :as ctx}]` (currently lines 198–243);
   - `reserve-parent-evolution-budget-workflow-node [ctx]` (currently lines 245–250);
   - `evolution-budgeted-stage-workflow [{:keys [name target-sheet-id dimension amount blackboard-schema reads writes
     timeout-ms]}]` (currently lines 252–304);
   - `reserve-evolution-budget! [ctx params]` (currently lines 423 onward), the one existing public mutation API.
9. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`:
   - `reservation-events [ctx run-id]` and `reservation-command-event [ctx command-id]` (currently lines 2411–2426);
   - authorized `defcommand :ontology reserve-evolution-budget` (currently lines 3733–3831), including its existing
     capacity/lifecycle CAS.
10. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`:
   - `:ontology/evolution-budget-reserved` event schema (currently lines 1574 onward);
   - closed `:ontology/reserve-evolution-budget` command schema (currently lines 2641–2650).
11. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`:
    - `evolution-budget-reservations*` and versioned `:ontology/evolution-budget-reservations` projection (currently
      lines 3654–3665);
    - `get-budget-reservations [ctx run-id]` (currently lines 3796 onward).
12. Existing EV-6 reservation, cross-run identity, exhaustion, continuation, native re-tick, and wrapper tests. Preserve
    all previously green behavior while closing only the protected identity/replay tracer.

## Existing public and durable seams — reuse exactly

Do not invent a second reservation API. Keep the existing public call:

```clojure
(reserve-evolution-budget!
  ctx {:command/id reservation-id
       :run-id run-id
       :dimension dimension
       :amount amount
       :execution-trace-id execution-trace-id})
```

Keep `get-budget-reservations [ctx run-id]` as the public readback path. It must continue to cross the registered,
authorized `:ontology/get-budget-reservations` Grain query rather than exposing the read model directly.

Keep the existing authorized Grain command name `:ontology/reserve-evolution-budget`, event type
`:ontology/evolution-budget-reserved`, projection `:ontology/evolution-budget-reservations`, and stable tags:

- `[:ontology ontology-id]`
- `[:evolution-run run-id]`
- `[:tick execution-trace-id]`
- `[:evolution-budget-reservation reservation-id]`

Here `reservation-id` is exactly the caller-owned `:command/id`; it is not the Grain-assigned `:event/id`. Continue
constructing appendable events through `event-store-v3/->event`. All direct reads and all commands remain tenant-scoped.
Use the public Grain/ORC boundaries only; do not perform a bare event append.

Every public reservation conflict uses the exact key `:ontology/reservation-conflict` and exactly one of these three
values:

- `:identity-facts-mismatch` — an existing reservation ID owns different immutable facts;
- `:focal-spend-already-reserved` — a different reservation ID owns the same run/dimension/focal trace;
- `:capacity-exhausted` — a distinct, otherwise-unowned focal request exceeds remaining enforced capacity.

Do not add synonyms, string causes, or a fourth catch-all value. `::anom/category` remains `::anom/conflict`; the
namespaced cause key is the machine-readable discriminator.

## Exact change

Make the current single API preserve one immutable reservation fact identified by the caller's command UUID:

1. Add `:reservation-id command-id` to the `:ontology/evolution-budget-reserved` event body and its registered closed
   event schema. Do not alter or reuse the Grain event ID.
2. Add the same `:reservation-id` to the accepted command result. Project it through
   `evolution-budget-reservations*`, and keep public `get-budget-reservations` returning it.
3. Exact replay of the same `reservation-id`, `run-id`, `dimension`, `amount`, and `execution-trace-id` appends no event
   and returns the already-landed `reservation-id`. The replay response must remain successful and expose `:events []`.
   Immediately after the initial call, and again immediately after replay, public/durable readback must show exactly
   one reservation event and exactly one projected reservation for that identity.
4. Reuse of one `reservation-id` with any changed immutable fact returns a conflict and appends nothing.
   Its exact structured result includes
   `{:ontology/reservation-conflict :identity-facts-mismatch}`.
5. A different `reservation-id` for the same `(run-id, dimension, execution-trace-id)` focal spend returns a conflict
   and appends nothing. Make this uniqueness decision inside the authoritative CAS so concurrent distinct identities
   cannot both land. Its exact structured result includes
   `{:ontology/reservation-conflict :focal-spend-already-reserved}` whether capacity remains or is already full. The
   command/public seam must derive this from durable reservation facts; message matching is forbidden.
6. The same run/trace may reserve a different declared dimension under a different identity; focal uniqueness is per
   `(run-id, dimension, execution-trace-id)`, not trace-global.
7. Concurrent exact and changed-fact deliveries under one identity converge on one durable event. Every exact delivery
   matching the winner is replay-successful; every changed delivery conflicts, including after convergence.
8. Preserve the wrapper's existing deterministic server-derived command UUID. On successful reservation, return it as
   `:budget-reservation-id` from `reserve-parent-evolution-budget-node` and
   `reserve-parent-evolution-budget-workflow-node`; declare `:budget-reservation-id :uuid` on the wrapper blackboard,
   include it in the reservation code node's `:writes`, and allow it to appear in the public run outputs. A caller must
   still be unable to inject the wrapper reservation identity.
9. Preserve all existing admission, tenant isolation, ancestry, positive-amount, supported-dimension, capacity,
   terminal-state, exhaustion-correlation, and dimension-specific accounting behavior.
10. Root-fix the current generic-conflict ambiguity in `reserve-evolution-budget!`. After a command/CAS conflict, use
    durable reservation state to return the exact `:ontology/reservation-conflict` classification. The wrapper must
    consume that exact key and may call `:ontology/record-evolution-budget-exhaustion` only when its value is exactly
    `:capacity-exhausted`. It must never infer exhaustion from `::anom/conflict`, absence of a command-tag event, or
    anomaly message text.
11. In the precedence case, reservation A first fills the `:cq-interventions` limit. Different-ID reservation B then
    targets A's same run/dimension/focal trace. B must be classified as the focal-identity conflict before capacity:
    append no B reservation, append no `:ontology/evolution-budget-exhausted` event, append no
    `:ontology/evolution-run-terminal` event, and leave the public run projection `:running` with no exhaustion or
    termination reason.
12. Prove actual capacity separately: after A fills the limit, a third reservation identity must target a distinct,
    unowned child trace. Only this request returns
    `{:ontology/reservation-conflict :capacity-exhausted}` and authorizes one exhaustion event attributed to that
    dimension, attempted amount, and distinct trace.

The minimum production seams are the existing event schema, command/result, read-model reducer/version, public query,
public command wrapper, reservation code-node return, and workflow blackboard/write declaration. Change no unrelated
surface.

## TDD cycle list — one public tracer at a time

Start by rerunning the protected namespace unchanged with explicit `clojure.test` counters and a nonzero exit on
failure. Witness and record the accepted baseline: `14 tests, 103 assertions, 76 passed, 27 failed, 0 errors`. If those
counters differ, stop and root-cause whether code, fixture, classpath, or the measurement harness changed before
editing production.

Complete each RED → minimum GREEN → refactor cycle before beginning the next. Rerun the protected tracer after every
cycle; do not edit it to isolate a behavior.

1. **Durable identity.** Make the existing first reservation return `reservation-id`, place it in the event body, and
   project it through `get-budget-reservations`. Keep schemas closed and valid.
2. **Exact replay.** Make the same immutable request return the landed `reservation-id` with no new event. Prove event
   and projection cardinality is immediately exactly one after the initial call and remains exactly one immediately
   after the replay; assert the replay result contains exact `:events []`.
3. **Changed same-ID conflict.** Reuse the identity with a changed amount and prove
   `:ontology/reservation-conflict :identity-facts-mismatch` with no mutation. Check all immutable fields, not only
   amount.
4. **Focal uniqueness with available capacity.** Make a second identity for the same run/dimension/trace conflict
   through the CAS and assert `:ontology/reservation-conflict :focal-spend-already-reserved`. Then prove a distinct
   declared dimension on that same trace succeeds and projects its own identity. No exhaustion evidence may result.
5. **Focal ownership precedes full capacity.** Use the protected deterministic A-first promise fixture unchanged:
   the held published child keeps the run live, reservation A synchronously fills the CQ-intervention limit, and only
   then reservation B uses a different ID and changed amount against the same run/dimension/focal trace. Return a
   `:focal-spend-already-reserved` conflict before capacity classification. Prove no B reservation, exhaustion event,
   or terminal event lands and the projected run stays running.
6. **Actual capacity on an unowned focal trace.** With A still filling the limit, request one unit under a third identity
   from the fixture's distinct second child trace. Assert exact `:ontology/reservation-conflict :capacity-exhausted`,
   no reservation for that identity, and exactly one correctly attributed exhaustion event/projection. Root-fix the
   wrapper to consume the exact namespaced key and record exhaustion only for this value—never for generic conflict,
   a missing command-tag event, or message prose.
7. **Wrapper identity propagation.** Add only `:budget-reservation-id` to the existing wrapper code-node output,
   blackboard schema, and write set. Prove the server-derived UUID equals the durable projection and public run output.
8. **Concurrency convergence.** Race exact and changed deliveries under one identity. Prove one event, one projected
   fact, exact-winner replay success, changed-loser conflict, and stable identity after the race. Preserve the existing
   CAS race proof for distinct identities on one focal spend. Do not invent a scheduler hook or an unschedulable race
   seam; the deterministic promise belongs only to the A-first precedence fixture.
9. **Focused regression.** Run the entire protected EV-6 reservation-validation namespace, then the existing EV-6
   cross-run command identity, exhaustion, continuation, native re-tick, safety-cap, and wrapper contracts. Do not
   weaken a failure to obtain green.
10. **Proportionate gates.** Run the Ontology brick, then the relevant ORC brick because the proof crosses real wrapper
   execution and blackboard readback. Run `allium check specs`, `allium analyse specs`, `/weed` in check mode,
   `git diff --check`, protected-input hashes, and this handoff hash. Compare Allium diagnostics with
   `specs/COVERAGE.md`; do not describe the warning-bearing baseline as clean.

## Live QA the orchestrator will run

After the implementation report freezes, the orchestrator—not the implementer—will independently:

- first recheck all four frozen hashes and the exact accepted RED; stop inspection as a changed-input/harness failure if
  either differs;
- run the unchanged protected namespace after implementation and verify exactly
  `14 tests, 103 assertions, 103 passed, 0 failed, 0 errors`;
- drive `run-evolution!` through a real published wrapper, then read the root ORC blackboard through
  `orc/get-tick-blackboard` and reservations through public `get-budget-reservations`, proving the same UUID appears in
  the event, projection, blackboard, and run output;
- retry the exact public command, assert exact `:events []`, and prove immediate event/projection cardinality is
  exactly one both before and after replay;
- attempt changed facts under the same ID and assert exact `:identity-facts-mismatch`; use a second ID for an owned
  focal spend with available capacity and assert exact `:focal-spend-already-reserved`; prove both conflicts leave
  event/projection counts unchanged and create no exhaustion evidence;
- use the protected deterministic A-first promise fixture to fill the CQ-intervention limit with reservation A, then
  submit different-ID reservation B for the same run/dimension/focal trace; verify exact
  `:focal-spend-already-reserved` wins before capacity, no B/exhaustion/terminal event lands, and the projected run
  remains running without an exhaustion account or termination reason;
- while A still fills capacity, submit a third identity from a distinct unowned child trace and verify exact
  `:capacity-exhausted`, no reservation event, and one correctly attributed exhaustion event/public projection;
- reserve a different declared dimension for the same child trace and prove it succeeds without corrupting either
  dimension's totals;
- repeat the relevant concurrency probes enough to falsify a read-before-CAS race and verify stable one-winner
  convergence through durable event and projection readback;
- rerun the relevant EV-6/EV-5A/EV-6P regressions, Ontology and ORC brick gates, Allium checks/analysis, `/weed` check
  mode, patch hygiene, hashes, staging/status, and repository-JVM hygiene;
- perform `/inspect-orc`: reread the command, schema, event, tags, CAS, projection, public query, wrapper tree, and
  blackboard output; try to break the claimed replay and uniqueness guarantees; classify every divergence.

No browser or hardware path exists in this library slice. Its live proof is the real authorized Grain command, v3
event store, asynchronous projection, published ORC wrapper, execution trace, and blackboard/public-query readback—not
an internal reducer-only test.

## Do NOT touch

- `specs/*.allium`.
- `components/ontology/test/ai/obney/orc/ontology/ev6_budget_reservation_validation_test.clj` or any other generated
  contract. Never weaken, skip, delete, narrow, over-mock, or replace the protected RED.
- The frozen EV-6 issue, `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`, PRD, coverage ledger, ADRs, `CONTEXT.md`, or other
  planning/build-timeline documentation.
- EV-9 producer-catalog/evaluation/intervention behavior or its tests/handoff. EV-9 waits for this real API and the
  orchestrator's independent inspection.
- EV-6P's generic ORC root-budget counter, new ORC node kinds, loop/repeat primitives, RLM semantics, or a second
  reservation command/query/projection.
- Exhaustion or terminal-cause semantics except where a regression reveals this identity change broke them.
- Process-local locks, caller-selected wrapper identity, bare event appends, direct read-model exposure, or
  non-tenant-scoped event-store calls.
- Unrelated dirty-tree files. Do not stage, commit, push, deploy, clean, remove, or revert anything.

## Report back

- List every changed file and explain why each was necessary.
- Give the exact initial RED and each cycle's RED/GREEN counters, commands, and root cause. Include harness missteps or
  changed counters rather than smoothing them over.
- Provide event, command-result, public-projection, wrapper-blackboard, and public-run-output evidence showing the exact
  reservation UUID at every boundary.
- Provide exact-replay cardinality, same-ID changed-fact conflict, different-ID focal conflict, different-dimension
  success, all three exact `:ontology/reservation-conflict` values, A-first focal-before-capacity evidence, distinct
  unowned-trace capacity evidence, and repeated concurrency results.
- Prove the wrapper consumes the exact `:ontology/reservation-conflict` key, records exhaustion only for
  `:capacity-exhausted`, and never infers cause from a generic conflict, absent command-tag event, or message match.
- Report all focused and broad commands, actual test/assertion counters, Allium diagnostic counts versus the coverage
  baseline, `/weed` findings, diff-check, protected hashes, staging/status, and JVM hygiene.
- Preserve the line `6 obligations, M covered, K uncovered`, naming every uncovered ID and giving its reason. Do not
  infer coverage from a narrower assertion.
- Report every generated mock, injected capability, stub, TODO, skeleton, skip, and unverified live/external claim.
- Classify every divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Explicitly confirm that no subagent edited `specs/*.allium`, no generated test was weakened after RED, and EV-9 was
  untouched.
- Coverage line:
  `EV-6B — reservation identity and replay: <implemented/partial/blocked>; 6 obligations, M covered, K uncovered; exact durable identity + replay + focal CAS + public projection + linked ORC blackboard read back <yes/no>.`

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the
  setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a
  symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal
  (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc` with the spec-integrated extension; preserve events-first composition, authorized
closed commands, schema-valid events, tenant-scoped v3 event-store operations, public projections, exact generated
contracts, and `:delegate` as the existing composition seam. No stage/commit/deploy/cleanup.
