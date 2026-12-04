# EV-6A handoff — Close duplicate admission, identity, and cause correlation

## Why this continuation exists

The first EV-6 implementation pass completed the admission, durable reservation ledger, versioned reserve-before-work
wrapper, budget exhaustion, native same-root CQ re-tick, and safety-cap vertical slices, then correctly stopped on an
undefined duplicate-limit policy. The user ratified one authoritative limit per dimension: any repeated dimension,
regardless of enforcement mode, rejects the request before an Evolution run or ORC root exists.

`/tend` added three stable obligations, moving EV-6 from 27 to 30 obligations and the ontology plan from 532 to 535.
`/propagate` produced one new protected public RED:

```text
ev6-duplicate-budget-dimension-contract-test
1 test, 6 assertions, 4 failures, 0 errors
```

The duplicate request currently succeeds, creates an Evolution run, and starts the canonical ORC root. The unique
budget control succeeds and projects unique dimensions. Protected test SHA-256:
`b176155121fa5daa9de61de0aab6fc78268b3c4cda294b91ae66f0e512215342`.

Tended ontology spec SHA-256:
`144b51807ed200f48f1f8be59115b5e11181f54fb17b6206f9344cd08be5943d`.

All earlier protected hashes remain those recorded in
`EV-6-shared-budget-and-native-cq-retick-HANDOFF.md`. Do not edit any protected generated contract.

## Suggested skill

Use `/tdd`. The orchestrator will independently run `/inspect-orc` and `/weed` after the continuation is frozen.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `docs/build-timeline/issues/ontology-evolution-contract/EV-6-shared-budget-and-native-cq-retick.md`
5. `docs/build-timeline/handoff-plan/EV-6-shared-budget-and-native-cq-retick-HANDOFF.md`
6. `specs/ontology.allium`: the duplicate-budget rule/invariant and all EV-6 rules/invariants
7. `components/ontology/test/ai/obney/orc/ontology/ev6_duplicate_budget_dimension_contract_test.clj`
8. Every existing EV-6 protected and implementation-authored test, especially reservation validation, wrapper,
   exhaustion, native CQ re-tick, and safety-cap tests
9. Current EV-6 hunks in Ontology schemas, commands, read models, queries, and public interface
10. EV-5A terminal/cause-correlation tests and commands
11. EV-6P ordinary/nested root-budget tests and implementation
12. ORC `running_retick_test.clj`, tick terminal events/projections, and the public tick ancestry/readback interfaces

## Ratified specification delta

```allium
rule RejectDuplicateEvolutionBudgetDimension {
    when: RunEvolutionRequested(consumer, ontology, goal, sources, budget, retrieval_profile, mandatory_stages)
    requires: budget.limits.any(limit =>
        budget.limits.count(candidate => candidate.dimension = limit.dimension) > 1)

    ensures: EvolutionRequestRejected(reason: duplicate_budget_dimension)
}

invariant AcceptedEvolutionBudgetDimensionsAreUnique {
    for run in EvolverRuns:
        run.budget.limits.all(limit =>
            run.budget.limits.count(candidate => candidate.dimension = limit.dimension) = 1)
}
```

The duplicate rule emits:

- `rule-success.RejectDuplicateEvolutionBudgetDimension`
- `rule-failure.RejectDuplicateEvolutionBudgetDimension.1`
- `invariant.AcceptedEvolutionBudgetDimensionsAreUnique`

## Known findings to close

1. **Duplicate admission:** reject repeated dimensions before calling `:ontology/start-evolution-run`. Return the
   public incorrect anomaly whose message identifies duplicate/unique budget dimensions. Do not silently select first,
   sum, minimize, or merge.
2. **Tenant-global command identity race:** current reservation precheck reads the tenant-global command tag, but its
   authoritative CAS is run-scoped. Simultaneous reuse of one reservation command UUID against two different runs can
   let both events land. The same caller command identity must own one immutable reservation fact across the tenant.
3. **Exhaustion/failure correlation:** a root may fail for an unrelated reason and later receive an over-reservation
   attempt against an old valid child. Current terminal reconciliation can relabel that earlier failure as budget
   exhaustion. Budget-exhausted finalization must require durable evidence that the explicit exhaustion branch caused
   the linked root failure: the server-derived exhaustion cause precedes the branch/root terminal evidence, both refer
   to the same run/root, and an already-terminal unrelated root cannot be retroactively reclassified.
4. **Explicit deterministic branch:** reservation rejection currently throws from the wrapper code leaf. Replace this
   with an explicit deterministic result/status plus condition/fallback branch. The exhausted branch must fail the
   wrapper/root only after durable exhaustion evidence exists; ordinary invalid/non-exhaustion rejection must fail
   closed without manufacturing an exhaustion cause. Budgeted domain work remains unreachable on either rejection.
5. **Four unproven failure obligations:** public behavior must separately cover non-running continuation, failed CQ at
   the domain bound, failed CQ with no remaining CQ budget, and safety-cap evidence arriving after the run is already
   terminal. Do not infer these from the happy-path re-tick test.

## One-test-at-a-time TDD continuation

Use explicit `clojure.test` counters, nonzero failure exit, and a hard JVM bound. Finish each RED → minimum GREEN before
authoring the next test.

1. **Duplicate admission RED → GREEN.** Reproduce the protected 1/6/4 failure unchanged. Reject any repeated dimension
   before run/root creation. Rerun the original mixed-budget admission contract so unique enforced/observational limits
   still work.
2. **Cross-run command identity race RED → GREEN.** Create two real running linked runs in one tenant with remaining
   capacity, then simultaneously reserve using the same command UUID against different child traces. Exactly one
   immutable reservation may land tenant-wide; the loser returns conflict. Same-fact retry remains empty/idempotent.
   Put command identity and run-capacity/terminal checks into an atomic Grain strategy—do not add a process-local lock.
3. **Retroactive exhaustion relabel RED → GREEN.** Durably fail the real linked ORC root for a non-budget reason, then
   attempt over-reservation using its prior valid child. Assert no exhaustion cause, no budget terminal account, and no
   relabel of the unrelated ORC failure. Then rerun the genuine exhaustion path and prove cause → explicit branch/root
   failure → one `partial/evolution-budget-exhausted` terminal in order.
4. **Explicit wrapper branch RED → GREEN.** Extend the public wrapper test to inspect the published node tree and runtime
   events. The reserve code node writes deterministic reservation status; condition/fallback routes accepted work versus
   exhaustion. No thrown exception is the control protocol. Invalid ancestry/nonpositive/unsupported rejection creates
   neither work nor exhaustion; true over-cap creates one cause and takes the exhausted branch.
5. **Continuation failure rules, one RED each.** Add separate public registered/published-tree tracers for:
   - run already non-running/terminal → no iteration increment, reservation, or re-tick;
   - failed CQ at `max_loop_iterations` → no further re-tick or reservation;
   - failed CQ with zero remaining `:cq-interventions` → exhaustion path, no re-tick;
   - safety-cap observation after a prior terminal account → first terminal remains byte-for-byte immutable.
6. **Focused closure.** Rerun all EV-6 tests, EV-5A cause/terminal tests, EV-4 same-root re-tick tests, EV-6P budget
   propagation, requested-execution/runtime tests. Prove protected hashes exact and report `30 obligations, 30 covered,
   0 uncovered` only if every stable ID has direct exercised evidence.
7. **Broad gates.** Run exact headless ontology brick and proportionate ORC brick, `poly check`, `allium check specs`,
   `allium analyse specs`, `/weed` check mode, diff/staging/hashes/JVM hygiene. Compare the warning-bearing baseline in
   `specs/COVERAGE.md`; do not call it clean.

## Public/durable proof required

- Duplicate request: incorrect anomaly, zero Evolver record, zero canonical root start.
- Tenant-global identity race: one accepted fact across two runs under one command UUID.
- Reservation totals and CQ iterations remain dimension-specific.
- Wrapper event order: reservation or exhaustion cause before any downstream work/terminal fact.
- Unrelated ORC failure cannot become budget exhaustion retroactively.
- Real exhaustion and safety cap remain distinct and first-terminal immutable.
- Same-root re-tick retains one run/root/version and EV-6P root budget identity.
- Public query crosses registered authorized Grain query and reads the projection, not an internal read model directly.

## Do NOT touch

- `specs/*.allium`, protected generated tests, EV-6P generic ORC propagation/counter semantics, or EV-5A contracts.
- New ORC node kinds, a host loop, repeat/decorator primitive, RLM semantics, or process-local correctness locks.
- Behavior-memory, R-inject, harvesting, behavior minting, self-learning ontology ownership, or any ontology other than
  the addressed goal-scoped Evolution run.
- EV-7/8/9/11/14 behavior beyond regression compatibility.
- Unrelated dirty-tree files. Do not stage, commit, push, or deploy.

## Report back

- Exact RED/GREEN counters and root causes, including harness missteps.
- Changed files, protected hashes, event/projection/tick evidence, concurrency results, and terminal ordering.
- `30 obligations, M covered, K uncovered`, naming every uncovered ID.
- All mocks/injected capabilities/stubs/TODOs/skips/environment gaps and any unverified external-provider/live claim.
- Divergence classification: **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Explicit statement that harvesting/R-inject/behavior minting were untouched.
- Coverage line:
  `EV-6 — shared parent budget and native CQ re-tick: <implemented/partial/blocked>; 30 obligations, M covered, K uncovered; public boundary + Grain projection + linked ORC Execution read back <yes/no>.`

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; preserve events-first composition, authorized closed commands, schema-valid events,
tenant-scoped v3 event-store operations, public projections, and exact generated contracts. No stage/commit/deploy.
