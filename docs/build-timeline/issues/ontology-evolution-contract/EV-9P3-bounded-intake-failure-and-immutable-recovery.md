# EV-9P3 — Bounded Producer-input failure and immutable recovery

**Parent:** [EV-9P PRD](../../prd/ev9p-durable-producer-input-attribution.md)  
**Type:** AFK  
**Status:** implemented and independently inspected  
**Blocked by:** EV-9P1 and EV-9P2

## What to build

Make Relationship and Model Producer-input intake fail atomically under transient hydration failure, permanent
corruption, per-occurrence overflow, whole-intake overflow, or invalid terminal provenance. Durable permanent failure
is never treated as evidence absence. Recovery uses a new valid Execution and appends a separate immutable recovery
fact; it never rewrites or erases the failure. This slice lands the authoritative failure/recovery projection that
EV-9C later consumes when it performs automatic Question closure; this slice does not invoke that close operation.

## Acceptance criteria

- [x] Positive configured occurrence/intake byte bounds are enforced before any attributed input fact lands.
- [x] Transient storage failure appends no intake or failure fact and can be retried safely.
- [x] Permanent corruption/overflow appends exactly one scoped failure and no partial evidence.
- [x] A schema-invalid outer Relationship/Model output envelope atomically appends the correctly scoped intake
      failure, while structural invalidity inside a valid Relationship occurrence remains attributed ineligible
      evidence and never becomes an intake failure.
- [x] Exact failure replay is a no-op; changed replay conflicts before mutation.
- [x] A new valid Execution can durably recover an earlier failure while preserving both facts and exact provenance.
- [x] Unresolved and recovered intake remain exactly distinguishable. The projection exposes the authoritative state
      that later Question evaluation, EV-9C automatic closure and EV-11 completion must consume without treating
      failure as evidence absence.

## Public write boundary

EV-9P3 extends the two existing server-owned intake commands:

- `reconcile-container-extraction-attempt!` owns Relationship-output intake failure and recovery.
- `reconcile-accepted-model-output!` owns Model-output intake failure and recovery.

There are no separate public commands for recording a Producer-input intake failure or recovery. A caller continues
to supply only the stable scope and Execution identities already accepted by the relevant reconciliation command;
the server derives the failure reason, evidence digest, bounds, provenance and recovery relationship from durable
evidence.

Each reconciliation is one atomic branch: transient unavailability appends nothing; valid bounded evidence appends
the accepted intake facts and any applicable recovery; proven permanent corruption, malformed outer envelope or
overflow appends exactly one failure and no partial intake facts. Invalid lifecycle, lineage or authorization rejects
without manufacturing trusted failure evidence. Exact failure replay returns the stored failure before hydration;
recovery requires a distinct, verified valid Execution and appends a separate immutable recovery fact.

## Public read boundary

`get-producer-input-intake-failures ctx run-id` is the single authorized, tenant-scoped raw read. It returns full
Producer-input intake failure rows in Source-pass request order and then causal intake order. Each row contains its
ordered full recovery rows:

```clojure
{:intake-failure-id ...
 :run ...
 :pass ...
 :intake-kind :model-output|:extraction-output
 :execution-trace ...
 :reason ...
 :evidence-digest ...
 :failed-at ...
 :recoveries [{:recovery-id ...
               :failure ...
               :run ...
               :pass ...
               :recovery-execution ...
               :recovered-at ...}]}
```

There is no mutable failure status. A failure is unresolved exactly when its `:recoveries` vector is empty. EvolverRun
and SourcePass projections retain ordered failure and recovery identities for relationship navigation; callers do not
join two independently ordered public queries.

## Configured evidence limits

The reconciliation commands read the optional injected runtime capability:

```clojure
:ontology/producer-input-evidence-limits
{:max-occurrence-bytes 262144
 :max-intake-bytes 4194304}
```

Those values are the Allium defaults when the capability is absent. Both configured values must be positive integers,
and `:max-intake-bytes` must be greater than or equal to `:max-occurrence-bytes`; invalid configuration returns a
typed incorrect anomaly with zero mutation. The limits apply to canonical encoded evidence before first intake.
Exact replay resolves copied facts before reading current configuration or hydrating external storage, so policy
changes cannot rewrite accepted history.

## Events, identities and evidence digest

EV-9P3 appends exactly two immutable event kinds through the existing reconciliation commands:

- `:ontology/producer-input-intake-failure-recorded`
- `:ontology/producer-input-intake-recovery-recorded`

The stable fact coordinates are:

```text
producer-input-intake-failure:<run>/<pass>/<intake-kind>/<failed-execution-trace>
producer-input-intake-recovery:<failure-id>/<recovery-execution-trace>
```

The failure evidence digest hashes a versioned, canonical server-derived account containing the intake kind, Source
pass, relevant Execution traces, exact terminal completion/value-source descriptor, output key, deterministic reason,
measured sizes when available and effective evidence limits. It excludes exception text, timestamps, event IDs,
projection order and caller-supplied payloads. Corrupt external evidence is represented by its immutable descriptor
plus deterministic reason rather than fabricated bytes. `:immutable-evidence-missing` remains a valid reserved reason,
but current bytes-or-absent value stores supply no authoritative permanence signal: every absent-object read is
transient unavailability and appends nothing. That reason becomes recordable only when a future storage authority
supplies durable deletion or tombstone evidence. Failure tags retain Ontology, run, pass, failed
Execution and failure identity; Model failure additionally retains authored-trace provenance, while extraction failure
retains attempt and Container provenance. Recovery tags retain the failure and distinct recovery Execution identities.
CAS permits one recovery per failure; racing valid recovery Executions converge on the first accepted recovery.

## Existing workflow and downstream settlement fences

EV-9P3 deepens existing public paths rather than introducing a coordinator:

- `attributed-model-extraction-workflow` may start Extract only after the exact accepted Attributed Model output is
  durably readable and no unrecovered Model-output intake failure exists for the Source pass.
- Reconciliation resolves an existing same-coordinate failure before hydration. Only a distinct, verified valid
  Execution may atomically append recovery and accepted intake facts.
- EV-9P3 lands the authoritative failure/recovery and unresolved-intake projection consumed by later Question
  evaluation, EV-9C automatic closure and EV-11 completion. It invokes none of those downstream operations in this
  slice. EV-11 owns `CompleteEvolverRun.7/.8` and verifies all eight completion guards through EV-5B's real
  `evaluate-evolution-exit! ctx run-id` boundary.

## User stories covered

Stories 18–28 and the shared failure/recovery projection required by Stories 39–41. EV-9C owns the automatic-close
guard behavior and EV-11 owns the completion-guard behavior.

## Spec obligations covered

Exactly **28** IDs:

- `config-default.max_producer_input_intake_bytes`
- `config-default.max_producer_input_occurrence_bytes`
- `entity-fields.ProducerInputIntakeFailure`
- `entity-fields.ProducerInputIntakeRecovery`
- `entity-relationship.EvolverRun.producer_input_intake_failures`
- `entity-relationship.EvolverRun.producer_input_intake_recoveries`
- `entity-relationship.SourcePass.producer_input_intake_failures`
- `entity-relationship.SourcePass.producer_input_intake_recoveries`
- `entity-relationship.ProducerInputIntakeFailure.recoveries`
- `enum-comparable.ProducerInputIntakeFailureReason`
- `enum-comparable.ProducerInputIntakeKind`
- `invariant.ProducerInputEvidenceBoundsArePositive`
- `invariant.ProducerInputIntakeRecoveryUsesNewValidExecution`
- `rule-failure.BeginAttributedExtraction.5`
- `rule-failure.RecordAcceptedAttributedModelOutput.13`
- `rule-entity-creation.RecordModelProducerInputIntakeFailure.1`
- `rule-success.RecordModelProducerInputIntakeFailure`
- `rule-failure.RecordModelProducerInputIntakeFailure.1`
- `rule-failure.RecordModelProducerInputIntakeFailure.2`
- `rule-failure.RecordModelProducerInputIntakeFailure.3`
- `rule-failure.RecordModelProducerInputIntakeFailure.4`
- `rule-failure.RecordModelProducerInputIntakeFailure.5`
- `rule-failure.RecordModelProducerInputIntakeFailure.6`
- `rule-failure.RecordModelProducerInputIntakeFailure.7`
- `rule-failure.RecordModelProducerInputIntakeFailure.8`
- `rule-success.ReplayModelProducerInputIntakeFailure`
- `rule-failure.ReplayModelProducerInputIntakeFailure.1`
- `rule-failure.ReplayModelProducerInputIntakeFailure.2`

## Handoff dependency

The dependency gate is satisfied. Scoped `/propagate` produced the protected contract, TDD repaired the public
Relationship and Model intake paths, and fresh `/inspect-orc` accepted all 28 obligations. EV-9P4 may now propagate
against the real failure/recovery projection and only then receive its just-in-time handoff.

## Accepted verification

- The frozen EV-9P3 contract at
  `3970aae2dff4f726f29f8c4e139b558c852ec15163f54d17a135c5c49e3295ef` passed twice at
  `1 test / 436 assertions / 0 failures / 0 errors`; no generated assertion was weakened after its RED proof.
- EV-9P1 passed `305/305`; the reconciled EV-9P2 contract at
  `15ebdd09bed81c9cc3afd4a12587b78e84d5a8a01602d12534890270d8c60445` passed `465/465`; their combined regression
  passed `770/770`.
- The protected scenarios exercise public commands, immutable events, authorized ordered query/projection readback,
  exact and conflicting replay, occurrence/intake bounds, transient absence, physically corrupt LocalFileStore
  bytes, recovery races, and the ordinary published Model→Extract builder fence. Storage and latches are injected at
  real capability boundaries; Grain, Ontology commands, ORC execution, projections, and internal collaborators are
  not mocked.
- The full ORC-service brick passed. The Ontology brick progressed cleanly until the already documented EV-9A
  structural-superset assertion: accepted contributions remain `[]` (`1 test / 2 assertions / 1 failure`). That is
  the downstream EV-9P5/EV-9A blocker, not an EV-9P3 failure, and is not reported as a green Ontology brick.
- Allium remains at the warning-bearing baseline: ontology `94` diagnostics (`89` information, `5` warnings), all
  specs `168` (`135` information, `33` warnings), zero errors and zero process findings. `/weed` classified all 28
  EV-9P3 obligations covered with no slice divergence. Reserved `:immutable-evidence-missing` is an intentional
  currently unreachable reason until storage supplies authoritative deletion evidence.
- `DET-E2E-167` remains open: this slice completes its failure/recovery and Model→Extract subset, while EV-9C owns
  automatic-close guards, EV-11 owns successful-completion guards, and EV-9PI owns the cross-slice invariant.

`EV-9P3 — Bounded Producer-input failure and immutable recovery: implemented and independently inspected; 28 obligations, 28 covered, 0 uncovered; atomic public failure/recovery intake + authorized ordered readback + exact replay + LocalFileStore + real builder fence yes.`

## Do NOT touch

- Do not edit `specs/*.allium`, generated tests, value-log storage semantics, EV-9A catalog membership, or run
  completion semantics. EV-11 owns completion through the later EV-5B public exit boundary.
- Do not collapse failures into exclusions, infer recovery from later success, or overwrite immutable evidence.

## Report back

Report exact counters, public APIs/events/projections/traces, inline and file-store evidence, every failure/recovery
race, mocks/stubs/TODOs/skips, missteps, divergence classifications, and `28 obligations, M covered, K uncovered`.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify returned values plus projections; no commit/stage/deploy/cleanup.
