# EV-9P3 handoff — Bounded Producer-input failure and immutable recovery

## Status and dispatch gate

EV-9P1, EV-9P2 and EV-9P3 are implemented and independently accepted. EV-9P3 owns exactly 28 obligations; the
root-owned generated contract is frozen at SHA-256
`3970aae2dff4f726f29f8c4e139b558c852ec15163f54d17a135c5c49e3295ef` and passed twice at
`1 test / 436 assertions / 0 failures / 0 errors`. Its five-file implementation provides the public query, closed
schemas, immutable events, projections, bounded classification, exact replay, recovery behavior and the real
Model→Extract builder fence. `/weed` reports `28 obligations, 28 covered, 0 uncovered` with no EV-9P3 divergence.

The final TDD tracer began with a same-root terminal-failed acceptance pointing at permanently malformed authored
evidence from a different Source pass. Its reproducible pre-fix result was:

```bash
clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9p3-producer-input-failure-recovery-contract-test) (let [r (clojure.test/run-tests 'ai.obney.orc.ontology.ev9p3-producer-input-failure-recovery-contract-test)] (println \"EV9P3-COUNTERS\" (select-keys r [:test :pass :fail :error])))"
```

```text
Ran 1 tests containing 436 assertions.
4 failures, 0 errors.
EV9P3-COUNTERS {:test 1, :pass 432, :fail 4, :error 0}
```

Those four failures were a genuine behavior defect, not a compile failure or harness artifact: the command accepted
the cross-pass author and mutated failure projections. The minimum production repair now validates the authored
Execution's own durable Source-pass provenance before classifying its envelope. The same frozen contract subsequently
passed 436/436 twice, including terminal-failed positive, valid-bounded, mismatched-seed, missing-seed,
foreign-parent and same-root cross-pass controls.

The repository is intentionally dirty with other users' and agents' work. Preserve every unrelated change. Do not
stage, commit, clean, revert, remove or deploy anything.

## Suggested skills

Use `tdd`, `grain-schema`, `grain-command-handler`, `grain-read-model`, `grain-query-handler`, and `orc-workflow` while
implementing. After the slice reports back, a fresh main-thread agent must run `inspect-orc`; that inspection includes
the repository-owned Allium and `/weed` gates. Do not invoke `tend` or edit Allium: the observable behavior and public
bridge are ratified and the protected contract is already propagated.

## Read first

Read these completely and in order before changing production:

1. `AGENTS.md`, including the spec-integrated inspection extension.
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
3. `docs/ORC-PRINCIPLES.md`, especially events-first writes, public projection readback, `:delegate` composition and
   adversarial verification.
4. `/Users/darylroberts/.agents/skills/tdd/SKILL.md` and its `tests.md`, `mocking.md`, `deep-modules.md`,
   `interface-design.md`, and `refactoring.md` references.
5. `.agents/skills/grain-schema/SKILL.md`, `.agents/skills/grain-command-handler/SKILL.md`,
   `.agents/skills/grain-read-model/SKILL.md`, `.agents/skills/grain-query-handler/SKILL.md`, and
   `.agents/skills/orc-workflow/SKILL.md`. The workflow skill's `docs/dsl-tutorial.md` reference is absent in this
   checkout; use the real `docs/DSL-REFERENCE.md` plus `docs/ORC-SERVICE-GUIDE.md`.
6. `components/ontology/CONTEXT.md` and root `CONTEXT.md`; keep their ubiquitous language verbatim.
7. `specs/ontology.allium`, focusing on `BeginAttributedExtraction`, `ReconcileContainerExtractionAttempt`,
   `RecordAcceptedAttributedModelOutput`, `RecordModelProducerInputIntakeFailure`,
   `ReplayModelProducerInputIntakeFailure`, both Producer-input entities, and the two EV-9P3 invariants.
8. `docs/build-timeline/grill-sessions/ev9p-durable-producer-input-attribution.md`.
9. `docs/build-timeline/prd/ev9p-durable-producer-input-attribution.md`.
10. `docs/build-timeline/issues/ontology-evolution-contract/EV-9P3-bounded-intake-failure-and-immutable-recovery.md`.
11. `components/ontology/test/ai/obney/orc/ontology/ev9p3_producer_input_failure_recovery_contract_test.clj` in full.
12. The accepted EV-9P1 and EV-9P2 issues, handoffs and protected contracts listed under “Frozen inputs.” Historical
    handoff prose is context only; current source signatures below are authoritative.
13. Every production file in the editable allowlist, then the frozen upstream sources below.

## Accepted behavioral inputs and closeout hashes

These hashes identify the accepted implementation checkpoint and its closeout evidence. EV-9P4 must recompute the
behavioral inputs it consumes and stop on unexpected drift before authoring its own protected contract:

- `specs/ontology.allium` — `499dc16c1fd2759e18ce99c9aeefda4387d73c6a28891b624c1d745b52f1f3f4`
- protected EV-9P3 contract — `3970aae2dff4f726f29f8c4e139b558c852ec15163f54d17a135c5c49e3295ef`
- accepted EV-9P3 issue closeout — `5d1e2a977d070dbd1e48601462cc46707fbe28554c7cc70cf85699477778af52`
- EV-9P grill dossier — `80c01654335ad2c7f22aa4b0a9ec9c40e11bd91e663abb5bcbc77d026651b3c5`
- EV-9P PRD — `57afe61b14990704875f0fbd6b9c80dd68620b42c6e21df60a40247868d9903e`
- accepted `specs/COVERAGE.md` closeout — `857b97c7ad4db8d4ce67257cb176e304ba78624914337c71ca0db8f7806ba776`
- deterministic E2E checklist with DET-E2E-167 still open —
  `eb9cea8d3caef89be7390a7280f6d826aca519908f06de4349a459f78ab9cba8`
- `AGENTS.md` — `8cd00bf3560dd29d494091ea6bc21d176b34338ae095b18eee85518b532cdc66`
- root `CONTEXT.md` — `4bfa982c579006d3e7d1c3bed75416df5eecb3cddfb9a9fc80ced463eccd0b9d`
- Ontology `CONTEXT.md` — `f4bde850a454e3d1977a202db854a645bd67cdb87d0dd092341d8a16a4347982`
- `docs/ORC-PRINCIPLES.md` — `6ff6843fe06ae8ef1295ffe002fe2f1cf52a0405397037ddaf5de2d48c9d8d45`

Accepted prerequisite artifacts:

- EV-9P1 issue — `bc5c9b2bd8500f3868f9e8a875e02bc2447ac010f31ae8ab1f0ff0700ef0e33f`
- EV-9P1 handoff — `e2967adc2ec1d46360ca90c98a488a1b8a5a7dcc7e0eb3d3260519a40c343d77`
- EV-9P1 protected contract — `21f096ea2d188eabcbc28c5aca4e22dcfb062b14f371d9889eef9545df2efc5f`
- EV-9P2 issue — `47dec45167d29d8d225525cccb974838e95856348334aa6792c77fca1a348074`
- EV-9P2 handoff — `a84e3ea5904638b13952b61be0549562dfef56c570553f8b44efad16c949106d`
- reconciled EV-9P2 protected contract — `15ebdd09bed81c9cc3afd4a12587b78e84d5a8a01602d12534890270d8c60445`

## Current real seams and edit boundary

### Editable allowlist

EV-9P3 changed only these five existing Ontology production files. These are the accepted final hashes:

- `components/ontology/src/ai/obney/orc/ontology/interface.clj` —
  `73a437ec239d5595345166f786aa77ae91653db31e12359ab05ed13a4edeaa75`
- `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj` —
  `ffc7a891ef38138d333e8bbd641dd29d65d9f26cbb794e81e8c13246f0f83c57`
- `components/ontology/src/ai/obney/orc/ontology/core/commands.clj` —
  `1e35a7b4e08546c8291b8aab62ad484ad72d9c0665abc010f05bab4dfefc8d09`
- `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj` —
  `25ef199f5f98e2f52ba86c05f9a0684bdb5e9ffb681017aac7f618d0451381b4`
- `components/ontology/src/ai/obney/orc/ontology/core/queries.clj` —
  `634051f6eed3d9796af821caa7af3bb61bc28893c7dbf74ec767a872db19c57d`

No new production file is needed. If a genuine protected behavior requires changing any other path, stop and return
the evidence instead of silently broadening scope.

### Frozen read-only upstream

- EV-9P1 canonical/extraction helper `core/extraction_attribution.clj` —
  `f55b33afee157279e69ad7b68cb2dd1d3314ac55e711b163bd776bb277d64294`
- ORC public canonical/value-log interface —
  `4884886235a6018e2f9c1a2efc5e763ca4a167b2da37e3c2a37c9dff2134dbdc`
- ORC value-storage implementation —
  `9f0fe9d609539a03c000b4dd1ebd4b0eda6a117cf4a4073f4bec83c833ed45af`
- `core/central_evolver.clj` —
  `a4e3083caf7f6fa7228bab35ccddbdca15f8de6326dc0f112cda6bdaef0bbef3`
- both protected prerequisite contracts and every behavioral/spec/document input listed above.

The accepted public writes keep their current signatures and closed schemas:

```clojure
(reconcile-container-extraction-attempt!
 ctx {:command/id ...
      :pass-id ...
      :container-key ...
      :execution-trace-id ...})

(reconcile-accepted-model-output!
 ctx {:command/id ...
      :pass-id ...
      :authored-execution-trace-id ...
      :acceptance-execution-trace-id ...})
```

Do not add record-failure or record-recovery commands. Callers still provide only stable scope and Execution
identities; the server owns hydration, classification, bounds, identities, evidence digest, timestamps and causal
recovery.

Reuse the accepted EV-9P1 evidence bridge exactly:

```clojure
(orc/value-log-resolve-writes ctx tenant-id trace-id completion)
(orc/canonical-content-bytes value)
(orc/canonical-content-hash value)
```

The full runtime context—not a bare event store—is required for inline and file-backed values. Do not change storage
semantics, truncate evidence, retain only hashes, or derive trust from caller payloads.

## Exact change

### 1. Permanent authorized read surface

Add this sole public read:

```clojure
(get-producer-input-intake-failures ctx run-id)
```

It dispatches the closed, deny-by-default query
`:ontology/get-producer-input-intake-failures {:run-id run-id}`. This is a raw fact read: an unknown or owned run with
no failure facts returns `[]`; a missing tenant returns forbidden.

Rows are ordered by durable Source-pass request order, then causal intake order within each pass—not event append time,
projection arrival, timestamps or UUID sort. Each full immutable failure nests its ordered recovery rows:

```clojure
{:intake-failure-id uuid
 :run uuid
 :pass uuid
 :intake-kind :model-output|:extraction-output
 :execution-trace uuid
 :reason :immutable-evidence-missing|:immutable-evidence-corrupt|
         :invalid-output-envelope|:occurrence-too-large|:intake-too-large
 :evidence-digest "sha256:<64-lowercase-hex>"
 :failed-at "<ISO-8601 Instant>"
 :recoveries [{:recovery-id uuid
               :failure uuid
               :run uuid
               :pass uuid
               :recovery-execution uuid
               :recovered-at "<ISO-8601 Instant>"}]}
```

There is no `:status`. Empty `:recoveries` is the exact unresolved state. EvolverRun and SourcePass public projections
gain ordered `:producer-input-intake-failures` and `:producer-input-intake-recoveries` identity vectors. Do not expose
a second recovery query or make clients join projection internals.

### 2. Schemas and immutable events

Register closed Malli schemas for the query and these two events:

- `:ontology/producer-input-intake-failure-recorded`
- `:ontology/producer-input-intake-recovery-recorded`

Failure body fields are `:intake-failure-id`, `:ontology-id`, `:run-id`, `:pass-id`, `:intake-kind`,
`:execution-trace-id`, `:reason`, `:evidence-digest`, and `:failed-at`. Recovery body fields are `:recovery-id`,
`:failure-id`, `:ontology-id`, `:run-id`, `:pass-id`, `:recovery-execution-trace-id`, and `:recovered-at`. Keep the
normal event envelope closed and validate the two exact enum sets shown in the public row above.

Stable UUID coordinates are server derived:

```text
producer-input-intake-failure:<run>/<pass>/<intake-kind>/<failed-execution-trace>
producer-input-intake-recovery:<failure-id>/<recovery-execution-trace>
```

Failure tags include Ontology, run, pass, failed Execution and failure identity. Model failures additionally tag the
authored Execution. Extraction failures additionally tag the stable Container attempt and stable Producer-input
Container. Recovery tags include Ontology, run, pass, the distinct recovery Execution, failure identity, recovery
identity and, on extraction recovery, its new attempt/Container provenance.

### 3. Evidence limits and digest

Read the optional injected capability:

```clojure
:ontology/producer-input-evidence-limits
{:max-occurrence-bytes 262144
 :max-intake-bytes 4194304}
```

Those are the defaults when absent. Both values must be positive integers and intake must be at least occurrence.
Invalid configuration returns `::anom/incorrect` with zero mutation. Validate configuration only after resolving an
exact accepted/failure replay, so changed runtime policy cannot prevent historical replay. For first intake, measure
each canonical occurrence byte array before constructing any attributed-input event; intake bytes are their sum.

The digest is `orc/canonical-content-hash` over this versioned server-derived structure, with the exact Model and
extraction provenance variants demonstrated by the protected independent oracle:

```clojure
{:version "producer-input-intake-failure-evidence-v1"
 :provenance {... exact run/pass/kind and causal traces ...}
 :terminal-completion {... stable completion content ...}
 :value-source {... exact inline content hash or immutable file descriptor ...}
 :output-key :candidate-axioms|:relationship-drafts
 :reason <deterministic enum>
 :observed-sizes <sizes when actually measurable, else nil>
 :effective-limits {:max-occurrence-bytes ... :max-intake-bytes ...}}
```

The protected oracle fixes the exact descriptor keys; copy neither the oracle nor its private helpers into
production. Event IDs, event timestamps, exception text, projection order and caller payload never enter the digest.
Corrupt evidence uses the immutable descriptor plus deterministic reason instead of fabricated bytes. The reason
`:immutable-evidence-missing` remains in the closed enum/read shape but is reserved: current FileStore implementations
provide only bytes or absence, not authoritative durable deletion/tombstone evidence. A PostgreSQL-backed Grain event
store does not change that distinction: when ORC's optional `:file-store` value storage is configured, the event keeps
the descriptor while the value bytes remain external, and absence at that external read is still only unavailable.

Classify effects exactly:

- transient storage/value hydration unavailability → `::anom/unavailable`, zero failure/intake/recovery events;
- every current absent external object → `::anom/unavailable`, zero events; never infer permanence from retries;
- `:immutable-evidence-missing` → reserved and unreachable until an authoritative storage deletion/tombstone seam is
  separately specified, propagated and landed;
- proven corrupt immutable evidence → `:immutable-evidence-corrupt`;
- schema-invalid outer `{:axioms [...]}` / Relationship output envelope → `:invalid-output-envelope`;
- any canonical occurrence over its bound → `:occurrence-too-large`;
- canonical occurrence sum over intake bound → `:intake-too-large`.

Structural invalidity inside a valid Relationship occurrence remains EV-9P1 durable ineligible evidence. It is not
an intake failure. The reserved `:immutable-evidence-missing` enum member is an intentional forward-compatible
capability, not an uncovered EV-9P3 behavior among the exact 28 obligations. Do not create a current test or
implementation branch that reaches it, and do not classify it as missing coverage during the obligation audit.

### 4. Existing command branches, replay and atomic recovery

Extend the two existing reconciliation commands; preserve lifecycle, lineage, terminal-state, pass, Source, Container
and authorization checks before trusting permanent failure evidence. Model failure intake has two deliberately
different validation paths:

- First prove that the acceptance Execution is terminal, belongs to the owning run/root and has exact seed provenance
  for the owning Source pass and authored Execution. Separately prove from durable authored-execution provenance that
  the authored Execution itself belongs to that same Source pass; same-root ancestry is insufficient. Only then
  hydrate and classify the authored evidence. If that evidence is provably permanently malformed, corrupt or
  over-bound, record the failure even when the correctly linked acceptance terminated with root failure; this
  forensic path does not require or trust an accepted Model revision.
- If the authored evidence is valid and bounded, no failure fact is justified. The accepted-output path still requires
  a terminal-success acceptance, its supported sibling relationship and trusted revision. A terminal-failed
  acceptance alone conflicts with zero mutation.

Acceptance failure by itself is never a Producer-input intake failure. A malformed author plus a nonterminal,
wrong-root/foreign-parent, mismatched-seed or missing-seed acceptance also conflicts with zero mutation. Do not weaken
these provenance controls while moving permanent evidence classification ahead of the success/revision gate. A
same-root author owned by a different Source pass is also a provenance conflict with zero mutation, even when the
acceptance seeds claim the command's pass.

For Model intake:

1. Resolve exact accepted output replay first.
2. Resolve exact same-coordinate failure replay before configuration and hydration; return its copied projection with
   zero events.
3. A changed replay conflicts with zero mutation.
4. Invalid run/trace lineage, nonterminal acceptance, missing/mismatched acceptance seed provenance, authored
   Source-pass mismatch, or an already accepted output conflicts without manufacturing a failure.
5. After terminal/lineage/seed provenance succeeds, classify the authored evidence before requiring acceptance
   success or a trusted revision. Transient hydration appends nothing.
6. Proven permanent invalidity/overflow appends exactly one failure and zero Attributed Model output/Candidate events,
   including when that correctly linked acceptance is terminal-failed.
7. Valid bounded authored evidence still requires terminal-success acceptance plus the supported sibling and trusted
   revision; terminal failure conflicts with zero failure/input/recovery mutation.
8. A distinct verified valid author+acceptance Execution may append the accepted EV-9P2 output/Candidates and one
   recovery for every unresolved Model failure on that pass in the same atomic command append.
9. CAS permits at most one recovery for a failure. Racing valid Executions converge on one winner; the loser conflicts
   and cannot append a second accepted output or recovery.

For extraction intake:

1. Preserve the stable attempt coordinate and existing attempt/outcome semantics.
2. On a successful child with permanently unreadable/invalid/over-bound Relationship output, append the attempt and
   exactly one extraction-output failure atomically, with zero attributed Relationship occurrences.
3. Exact attempt/failure replay does not hydrate again or append.
4. A later distinct, verified successful child for the same pass/Container may append its own attempt, all valid
   EV-9P1 Relationship occurrence facts and the one causal recovery atomically.
5. Existing execution-failure/stage-failure behavior remains distinct from Producer-input intake failure.

Use Grain v3 tenant-scoped event construction and command-owned appends only. CAS must read the relevant failure,
recovery and existing-intake event kinds and converge under concurrent delivery. Verify returned command data and
public projection readback; never prove success through a bare event append or private reducer.

### 5. Read models and Model→Extract fence

Add one failure/recovery read model whose reducer retains immutable failure rows and attaches recovery rows without
rewriting the failure. Extend the existing EvolverRun and SourcePass projections with the ordered identity vectors.
Increment read-model versions when their state shape/event set changes.

Deepen `attributed-model-reconcile-readback-node`; do not add a coordinator. It releases
`:accepted-model-output-readable? true` only when the exact accepted output row is publicly readable and the pass has
no unrecovered Model-output intake failure. Under failure it returns false and the existing condition prevents any
configured Extract child start. A later distinct valid builder Execution must append recovery plus accepted output,
observe both through public readback, and start the real configured Extract child exactly once. Preserve the ordinary
workflow definition, declared builder-owned blackboard and `:delegate` isolation.

EV-9P3 exposes settlement facts only. It must not call Question evaluation, EV-9C automatic closure,
`evaluate-evolution-exit!`, or any completion finalizer.

## Exact 28 obligations

The protected contract and issue must continue to contain exactly this distinct set:

1. `config-default.max_producer_input_intake_bytes`
2. `config-default.max_producer_input_occurrence_bytes`
3. `entity-fields.ProducerInputIntakeFailure`
4. `entity-fields.ProducerInputIntakeRecovery`
5. `entity-relationship.EvolverRun.producer_input_intake_failures`
6. `entity-relationship.EvolverRun.producer_input_intake_recoveries`
7. `entity-relationship.SourcePass.producer_input_intake_failures`
8. `entity-relationship.SourcePass.producer_input_intake_recoveries`
9. `entity-relationship.ProducerInputIntakeFailure.recoveries`
10. `enum-comparable.ProducerInputIntakeFailureReason`
11. `enum-comparable.ProducerInputIntakeKind`
12. `invariant.ProducerInputEvidenceBoundsArePositive`
13. `invariant.ProducerInputIntakeRecoveryUsesNewValidExecution`
14. `rule-failure.BeginAttributedExtraction.5`
15. `rule-failure.RecordAcceptedAttributedModelOutput.13`
16. `rule-entity-creation.RecordModelProducerInputIntakeFailure.1`
17. `rule-success.RecordModelProducerInputIntakeFailure`
18. `rule-failure.RecordModelProducerInputIntakeFailure.1`
19. `rule-failure.RecordModelProducerInputIntakeFailure.2`
20. `rule-failure.RecordModelProducerInputIntakeFailure.3`
21. `rule-failure.RecordModelProducerInputIntakeFailure.4`
22. `rule-failure.RecordModelProducerInputIntakeFailure.5`
23. `rule-failure.RecordModelProducerInputIntakeFailure.6`
24. `rule-failure.RecordModelProducerInputIntakeFailure.7`
25. `rule-failure.RecordModelProducerInputIntakeFailure.8`
26. `rule-success.ReplayModelProducerInputIntakeFailure`
27. `rule-failure.ReplayModelProducerInputIntakeFailure.1`
28. `rule-failure.ReplayModelProducerInputIntakeFailure.2`

Do not pull `invariant.ProducerInputIntakeIsAtomicAndFailureIsNotAbsence` back into this slice; EV-9PI owns that
cross-slice invariant. Do not pull `CompleteEvolverRun.7/.8` back; EV-11 owns them through the real EV-5B public exit
API. Do not pull `CloseUnanswerableQuestion.11/.12` back; EV-9C owns them through its real close operation.

## Accepted tracer-by-tracer TDD record

The generated file remains frozen and contains one public integration `deftest` with focused scenario helpers. It was
not edited, narrowed, skipped or weakened after its RED proof. The sequence below is retained as the accepted
regression inventory; all 436 assertions are now GREEN.

0. **Same-root cross-pass authored provenance.** Initial RED was exactly `1 test / 432 pass / 4 fail / 0 error`: a
   malformed author belonged to Source pass B while a same-root terminal-failed acceptance for Source pass A seeded
   that author's identity. The minimum command-branch repair validates the authored Execution's own durable
   Source-pass provenance separately from the acceptance's claimed pass seed before hydration/classification. A
   mismatch now conflicts with byte-identical zero mutation; the landed terminal-failed positive and the
   valid-bounded, mismatched-seed, missing-seed and foreign-parent controls remain protected. Final result: 436/436.
1. **Permanent query regression.** Preserve the permanent wrapper, closed query schema/handler and projection returning
   `[]`/forbidden. Do not replace the public boundary with fake data.
2. **Malformed Model failure.** Make `permanent-failure-and-recovery-case!` land one exact
   `:invalid-output-envelope` failure and no accepted output/Candidates. Verify row shape, enum, timestamp, identity,
   tags, run/pass navigation and independent tenant isolation.
3. **Exact and changed failure replay.** Replay the same coordinate under invalid current limits before hydration with
   zero events; changed authored evidence conflicts before mutation. The builder readback remains false.
4. **Distinct Model recovery and race.** Two valid Executions race. Exactly one atomically lands accepted output,
   Candidates and one immutable recovery; one conflicts. Failure content remains byte-identical apart from nested
   recovery readback.
5. **Terminal owning run guard.** A cancelled/terminal run with otherwise valid terminal evidence returns the accepted
   conflict and leaves every event/public projection byte-identical.
6. **Foreign Model author guard.** A terminal author owned by another run cannot become a trusted failure; zero
   mutation through all public observations.
7. **Foreign acceptance guard.** A terminal acceptance under another root cannot become a trusted failure; zero
   mutation.
8. **Running acceptance guard.** A correctly parented but nonterminal acceptance cannot become trusted failure; after
   fixture release it may finish, but the rejected command remains mutation-free.
9. **Accepted-output precedence.** Once a pass owns accepted output/Candidates, a distinct malformed delivery conflicts
   and cannot append a failure or alter the accepted projection.
10. **Default occurrence bound.** Canonical measurement over 262144 bytes records one
    `:occurrence-too-large` failure and zero partial output/Candidates.
11. **Default intake bound.** Canonical occurrence sum over 4194304 bytes records one `:intake-too-large` failure and
    zero partial output/Candidates.
12. **Injected positive bound and digest.** A `{1,1}` limit produces the expected failure and the effective limits are
    covered by the independent digest oracle.
13. **Invalid limit configurations.** Each zero, inverted, fractional or non-integer configuration returns incorrect
    and preserves all public evidence byte-for-byte.
14. **Transient LocalFileStore outage.** Physically withhold the accepted EV-9P2 value object. First reconciliation is
    unavailable with no failure/recovery/input; restoring the same object makes retry succeed.
15. **Corrupt LocalFileStore object.** Corrupt actual bytes behind the immutable descriptor. First intake records
    exactly one `:immutable-evidence-corrupt` failure and no output/Candidates; the digest uses descriptor plus reason.
16. **Extraction failure and new-Execution recovery.** Through the existing public Relationship reconciliation,
    corrupt the real file object between child completion and command, land one attempt+failure/no occurrences, then
    use a new valid child to atomically land its attempt, three attributed occurrences and one recovery.
17. **Canonical public ordering/navigation.** Deliver B1, A2, A1 in reverse order, then recover A. Query must return
    A1, A2, B1 with nested recoveries and run/pass identity vectors in the same Source/causal order.
18. **Real published builder fence.** Run the public malformed builder and prove zero starts for its configured Extract
    target. Run a distinct valid builder; recovery event and accepted-output event must precede the one real Extract
    child start.
19. **Raw-query boundary.** Empty owning read is `[]`; no tenant is forbidden; rows never synthesize mutable status.
20. **Refactor only after full GREEN.** Consolidate pure identity/config/digest/classification helpers behind the two
    existing command surfaces. Rerun the protected namespace after every refactor step.

At each cycle record: prior protected SHA, pre-edit production hashes, exact RED assertion/category, minimum change,
exact rerun counters, post-cycle source hashes, and whether any mock/stub/TODO/skip was introduced. The accepted test
uses injected storage and latch capabilities only at real system boundaries; do not mock Grain, Ontology commands,
ORC execution, projections or internal collaborators.

All acceptance gates are complete. The frozen EV-9P3 contract passed twice at 436/436; EV-9P1 passed 305/305; the
root-owned EV-9P2 reconciliation passed 465/465 and the combined P1+P2 regression passed 770/770. Fresh independent
`inspect-orc` included the repository-owned Allium and `/weed` extension, proportional brick/broad gates, file-store
and builder live drives, diff/staging/hash/JVM hygiene, and accepted all 28 obligations. `DET-E2E-167` remains
unchecked for the downstream EV-9C, EV-11 and EV-9PI portions.

## Accepted independent verification and live QA

Fresh main-thread `/inspect-orc` independently completed these gates:

- recompute every frozen input and verify no `specs/*.allium`, protected test, upstream source, issue, PRD, dossier,
  coverage or checklist drift;
- verified the historical same-root cross-pass RED and then ran the unchanged protected namespace twice at
  `1 test / 436 assertions / 0 failures / 0 errors`;
- re-read all five production diffs and validate schema/event envelopes, deny-by-default authorization, v3 tenant
  scope, CAS predicates, ordering, stable identities, digest inputs/exclusions and projection versions;
- attack malformed envelope versus malformed inner occurrence, lifecycle, cross-run author, same-root cross-pass
  author, terminal-failed owning acceptance, terminal-failed valid evidence, foreign-root/parent acceptance,
  missing/mismatched acceptance seeds,
  running acceptance, pre-existing accepted output, exact/changed replay, invalid current limits, absent external
  object as transient unavailability, corrupt object, occurrence/intake bounds, recovery concurrency, reversed
  delivery order and tenant B; explicitly try to falsify any retry-count or elapsed-time permanence inference;
- live-drive real Grain commands and public queries through both in-memory and LocalFileStore contexts; physically
  inspect file descriptors/bytes and verify returned values plus event-log-derived projections;
- publish and execute the ordinary public Model→Extract workflow and use durable child-start events as the ordering
  oracle; no browser, network, model or hardware path exists in this deterministic slice;
- run accepted EV-9P1 and EV-9P2 protected regressions plus relevant Model revision, extraction-attribution and builder
  tests;
- ran `clojure -M:poly test brick:orc-service` successfully; the Ontology brick progressed cleanly until the known
  EV-9A structural-superset assertion at `1 test / 2 assertions / 1 failure` because accepted contributions remain
  empty, a downstream EV-9P5 blocker rather than EV-9P3 drift;
- independently run `allium check specs/ontology.allium`, `allium analyse specs/ontology.allium`, `allium check specs`,
  and `allium analyse specs`; compare exact severities/counts to `specs/COVERAGE.md` and never call the warning-bearing
  baseline clean;
- run `/weed` in check mode across the EV-9P3 spec/code seams and classify every divergence as spec bug, code bug,
  aspirational design or intentional gap;
- audited all 28 named obligations and reported `28 obligations, 28 covered, 0 uncovered`; no mock, stub, TODO,
  skeleton, skip or weakened generated assertion supplies the proof;
- run `git diff --check`, inspect staged diff/status and production/test/spec hashes, and prove no orphan repo JVMs.

`DET-E2E-167` remains unchecked after EV-9P3 acceptance. Its checklist sentence intentionally spans Producer-input
failure/recovery plus later evaluation, automatic-closure and successful-completion fences. EV-9P3 owns the durable
failure/recovery intake and Model→Extract portion only; it must not check or rewrite DET-167. The integration owner may
check DET-167 only after the EV-9P3 public evidence plus EV-9C close guards, EV-11 completion guards and EV-9PI
cross-slice invariant have all executed through their real public boundaries and passed fresh inspection.

## Do NOT touch

- Do not edit the protected EV-9P3 test, either accepted prerequisite test, `specs/*.allium`, `specs/COVERAGE.md`, the
  deterministic checklist, `CONTEXT.md`, ADRs, PRD, grill dossier, issues or any other handoff.
- Do not edit ORC value storage/canonicalization, EV-9P1 extraction attribution, EV-9P2 evidence semantics,
  `core/central_evolver.clj`, Grain, file-store adapters, test helpers or fixture namespaces.
- Do not add public failure/recovery commands, a recovery query, coordinator, mutable status, private read-model escape
  hatch, caller-authored evidence, canonicalizer copy, hash-only/truncated evidence, new storage behavior or test-only
  production seam.
- Do not infer Relationship ownership from endpoints, convert malformed inner Relationship occurrences into intake
  failure, infer recovery from later success, infer permanent absence from retry count or elapsed time, or
  delete/overwrite a failure.
- Do not implement Producer ledger/frontier grouping, Question evaluation, automatic unanswerability, CQ behavior,
  EV-9C closure, EV-11 completion, EV-9PI integration, `evaluate-evolution-exit!`, EV-9A catalogs, Relationship landing
  or Axiom grounding.
- Do not stage, commit, deploy, clean, delete or revert.

## Handoff dependency rule

If a slice's handoff needs an earlier subagent's real produced API, do not pre-write it. Craft it only after the blocker
lands and is independently inspected, using the real signatures. This handoff satisfies that rule: EV-9P1 and EV-9P2
were already inspected before implementation, and EV-9P3 has now landed and passed fresh `/inspect-orc`. EV-9P4 is
ready for scoped `/propagate`; its handoff must be written only after that RED is accepted and must use EV-9P3's real
produced query/event/projection signatures recorded here.

## Final closeout

The accepted public surface, schema/event bodies, identities, digest inputs/exclusions, limits, projection ordering,
replay/no-mutation behavior, LocalFileStore physical evidence, concurrent recovery and builder ordering are preserved
above for EV-9P4's read-first pass. The accepted focused and regression counters are 436/436 for EV-9P3, 305/305 for
EV-9P1, 465/465 for reconciled EV-9P2 and 770/770 for P1+P2. The ORC-service brick is green. The Ontology brick's known
EV-9A structural-superset failure is preserved rather than hidden. Allium remains warning-bearing at ontology
`94 = 89 information + 5 warnings` and all-spec `168 = 135 information + 33 warnings`, with zero errors and zero
process findings. `/weed` found all 28 obligations covered and no EV-9P3 divergence.

No mock, stub, TODO, skeleton, skip, narrowed assertion, spec edit, stage, commit or deployment is part of acceptance.
The generated contract uses injected LocalFileStore/latch capabilities at real boundaries; Grain, Ontology commands,
ORC execution, projections and internal collaborators remain real. `DET-E2E-167` stays open until EV-9C, EV-11 and
EV-9PI complete their portions.

`EV-9P3 — Bounded Producer-input failure and immutable recovery: implemented and independently inspected; 28 obligations, 28 covered, 0 uncovered; atomic public failure/recovery intake + authorized ordered readback + exact replay + LocalFileStore + real builder fence yes.`

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; independently verify returned values and projections, apply the repository's
spec-integrated inspection extension, preserve the protected contract and Allium inputs, and perform no
stage/commit/deploy/cleanup.
