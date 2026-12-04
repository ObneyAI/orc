# Handoff — REF-1: a source refusal is a recorded fact, not a return value

Implementation brief for a fresh agent. Shared checkout, `feature/ontology-architecture`
@ `287b4acf` **plus uncommitted work** (IK-1, IK-3a, IK-4, REG-1, REG-2 — all landed,
brick gate green at 143 namespaces). Self-contained; do not dereference `specs/`.
Commit nothing, stage nothing.

## Why this exists (measured three times in one session)

Four refusal reasons now share one seam in `delegate-model-extract!`: the **grain
floor**, a **keying disagreement**, a **landed-keying re-key**, and an **empty
extraction**. All four put their reason on the **returned result** and emit **no
event**. So a store where a source died records only that nothing landed — never why.

Three separate diagnoses this session had to be reconstructed from **sheet-layer**
`:sheet/node-execution-completed` events, because the ontology layer's own reason
was written nowhere. The iso harness printed `status` and discarded `:error`
outright.

The reconcile cascade already pays this discipline — equivalence events carry
their deciding tier and evidence so forensics **read rather than replay**. The
refusal is the one decision in this arc that does not.

## The change

1. **One event, four reasons.** Add an append-only `:ontology/source-refused`
   command + event, projecting per ontology, with a public accessor
   (`get-source-refusals`). The reason is one of: grain floor, keying
   disagreement, landed-keying immutable, empty extraction. **Do not create four
   event types** — a forensic should read one refusal log, not reassemble four.
2. **Evidence that explains itself.** The recorded refusal carries the deciding
   facts: the entity-type at issue, the expected and proposed keying where
   relevant, the declared entity-types, and a human-readable detail. A reader must
   not need the pipeline in their head to interpret it. Also carry the **re-ask
   count**, so "how many chances did the Model get" becomes measurable.
3. **Wire ALL FOUR refusal sites.** They already exist in
   `central_evolver.clj`'s `delegate-model-extract!` — you are adding recording to
   each, not changing when any of them fires.

**Reuse, do not reinvent:** IK-1's `record-model-spec` (command → event →
projection → public accessor, closed body schema gated by the command processor's
pre-handler Malli check) is your template. This is a new client of that shape.

## THIS IS A RETROFIT — behaviour must not change

IK-3a, IK-4, REG-2 and the grain floor are landed, tested and green. You are
adding a **recording side-effect**, not altering a decision:

- The same conditions must refuse, with the same statuses and the same re-ask
  counts as today.
- Every existing test in `ik3a_keying_gate_test`, `ik4_landed_keying_immutability_test`,
  `reg2_empty_extraction_test`, `reg2_empty_extraction_wiring_test` and
  `sl_a2_grain_floor_test` must stay green **unmodified**. If one goes red, that
  is a regression you caused — root-cause it, never adjust the test.
- Recording must not become a new failure mode: if the refusal cannot be
  recorded, the source still fails for its original reason. **A refusal that
  cannot be written must not mask the refusal itself.** Say in your report how you
  handled that.

## TDD cycle list

Propagated tests:
`docs/build-timeline/issues/identity-keying-gate/propagated-tests/ref1_source_refusal_events_test.clj`.
Copy into `components/ontology/test/ai/obney/orc/ontology/` as your first act.

**Verified RED before dispatch:** fails to load with
`No such var: ontology/get-source-refusals` — unimplemented, not a syntax error.
Confirm it yourself.

One at a time, red → green → refactor:

1. `a-keying-disagreement-is-recorded-as-a-refusal` — the projection round-trip.
2. `an-empty-extraction-is-recorded-as-a-refusal` — a second reason records.
3. `a-landed-rekey-is-recorded-as-a-refusal` — the third.
4. `the-refusal-carries-the-deciding-evidence` — entity-type, both keyings,
   re-ask count, timestamp.
5. `a-failed-source-always-has-a-recorded-refusal` — **the invariant**, over
   multiple reasons.
6. `a-successful-source-records-no-refusal` — a refusal log that fills up on
   success is noise, not evidence.

Then hand-authored cycles, and one is **required**: the **grain-floor** reason is
not covered by the propagated set (its fixtures need a reference signal —
`sl_a2_grain_floor_test` shows the setup). Add it, or report explicitly why you
could not. Also worth covering: two sources where one refuses (are refusals
correctly attributed per source?), and a refusal whose evidence has no keying (the
empty-extraction case) — the evidence shape must tolerate that without a nil write.

**Tests are contract. Never weaken one.** Green-before-implementing is a finding.

## Spec excerpt (verbatim — the obligation you are discharging)

```
enum RefusalReason {
    grain_floor | keying_disagreement | landed_keying_immutable | empty_extraction
}

entity SourceRefusal {
    pass: SourcePass
    reason: RefusalReason
    evidence: RefusalEvidence
    reask_count: Integer
    refused_at: Timestamp
}

value RefusalEvidence {
    entity_type: String?
    expected_keying: IdentityKeyingScheme?
    proposed_keying: IdentityKeyingScheme?
    declared_entity_types: List<String>
    detail: String
}

rule RecordSourceRefusal {
    when: SourceRefused(pass, reason, evidence, reask_count)

    ensures: SourceRefusal.created(
        pass: pass, reason: reason, evidence: evidence,
        reask_count: reask_count, refused_at: now
    )
}

-- THE POINT OF THE SLICE: a source that failed must be explainable from events
-- alone. A failed pass with no recorded refusal is an unreadable failure.
invariant EveryFailedSourceHasARecordedRefusal {
    for pass in SourcePasses:
        pass.outcome = failed implies pass.refusals.count > 0
}
```

**Obligations covered:** `rule-success.RecordSourceRefusal`,
`rule-entity-creation.RecordSourceRefusal.1`, `entity-fields.SourceRefusal`,
`entity-fields.RefusalEvidence`, `value-equality.RefusalEvidence`,
`enum-comparable.RefusalReason`, `invariant.EveryFailedSourceHasARecordedRefusal`.

## Do NOT touch

- `specs/*.allium` — **report divergences, never edit.**
- `CONTEXT.md`.
- Any existing test file (see the retrofit section — they are your regression net).
- **The conditions under which any of the four refusals fire.** You are adding
  recording only. Changing when a refusal happens is out of scope.
- The reconcile/axiom/embed stages.

## Live QA the orchestrator will run

- A real pseo build, reading the refusal **from the store** — the reason, the
  evidence and the re-ask count — with no reference to the console output. That
  is the whole point of the slice.
- `clj -M:poly test brick:ontology` from the repo root, suite asserted to have
  ACTUALLY run (namespace count > 0 + completion marker; expect ~144).

## Disciplines (binding — verbatim)

- **Never assume. Chase every bug to its ROOT CAUSE.** Reproduce → minimize → fix
  the actual cause. Rule out the *harness itself* — distinguish "the work is
  wrong" from "my measurement is wrong."
- **TDD: red → green → refactor, one test at a time.** Vertical tracer bullets.
  Test **behavior through public interfaces**.
- **Real Grain:** commands → schema-validated events → projections. **No bare
  appends.** Assert events LANDED by reading the projection back — never a return
  value, never a byte-regex over stored blobs.
- **Evidence must be root-traceable from the store alone.** That is literally this
  slice's subject: if the refusal cannot be reconstructed from events, it is not
  finished.
- **Injected-capability seams** — the `:delegate-fn` seam already exists.
- **No hardcoded phrase lists, per-source rules, domain names or tuned constants.**
- **Gate via `clj -M:poly test brick:ontology` from the repo root.** Never
  `:dev:test` alone — false-green. Zero output is a harness fault, not a pass.
- **Report faithfully**, including your own mis-steps.
- **Commit nothing. Stage nothing.**

## Report back

- What you **independently** verified — suites run, output actually read.
- Coverage line: `N obligations, M covered, K uncovered`, reason per uncovered.
- **How you handled a recording failure** — does the source still fail for its
  original reason?
- Whether you covered the grain-floor reason, or why not.
- Confirmation all five existing refusal-related test namespaces are still green,
  **unmodified**.
- Any mock/stub/TODO left behind as a tracked gap.
- Proposed divergence classifications where the spec excerpt and code disagree.
- Your own mis-steps and anything unverified.
