# EV-9P2 — Attributed Model output and Candidate axiom inputs

**Parent:** [EV-9P PRD](../../prd/ev9p-durable-producer-input-attribution.md)  
**Type:** AFK — implemented and independently inspected  
**Status:** accepted; EV-9P3 is unblocked  
**Blocked by:** EV-9P1

## What to build

Add the server-owned accepted-Model-output reconciliation path. From one Source pass plus exact authored and
acceptance Execution identities, derive the accepted carry-forward-reconciled/type-canonicalized Model-spec revision,
record the pass's single Attributed Model output, and retain every ordered pre-grounding Candidate axiom occurrence.
Extraction cannot begin until that accepted output is durably readable. Exact replay is a no-op; changed or competing
accepted output conflicts.

## Acceptance criteria

- [x] Public reconciliation joins the authored Model trace, deterministic acceptance trace, Source pass, Ontology and
      accepted Model-spec revision without caller-authored payload/provenance.
- [x] Candidate occurrences preserve exact authored order and payload/hash, including later unsupported, ungrounded or
      rejected candidates; an empty candidate list is honest absence.
- [x] A rejected Model proposal creates no Attributed Model output, revision, or Candidate input.
- [x] One Source pass accepts at most one output; exact replay appends nothing, changed replay and competing output
      conflict, and new modeling requires a new pass/corrective run.
- [x] Extract rejects before durable Model-output readback and proceeds afterward; later extraction failure cannot
      erase accepted Model evidence.
- [x] An authorized run-scoped public query returns the accepted Attributed Model output and every ordered Candidate
      axiom occurrence; cross-run and cross-tenant reads are denied.

## Public bridge

The dedicated server-owned write is:

```clojure
(reconcile-accepted-model-output!
 ctx
 {:pass-id pass-id
  :authored-execution-trace-id authored-id
  :acceptance-execution-trace-id acceptance-id})
```

It dispatches `:ontology/reconcile-accepted-model-output`. Apart from ordinary command identity/timestamp metadata,
the caller supplies only the Source-pass identity and the two exact Execution identities. The server derives run,
Ontology, Source, the accepted Model-spec revision, every Candidate axiom occurrence and all ordering, payload, hash,
digest and time fields.

The single authorized run-scoped read is:

```clojure
(get-attributed-model-outputs ctx run-id)
```

It dispatches `:ontology/get-attributed-model-outputs` and returns Source-pass-ordered Attributed Model output rows,
each containing its ordered full `:candidate-axiom-inputs` rows. The workflow must provide a terminal Model authoring
child and a distinct terminal deterministic acceptance child, reconcile and read this evidence durably, and only then
delegate Extract. The current combined Model→Extract parent trace cannot serve as either identity because it becomes
terminal only after Extract.

Candidate payloads reuse `base64:nippy-canonical-v1:` and the public canonical bytes/hash bridge. The output digest
hashes a versioned composite of the exact revision ID, persisted accepted revision body and ordered Candidate maps,
excluding reasoning and timestamps. Exact replay is resolved before hydration from the stable run/pass/acceptance
coordinate and returns copied projections without append; another acceptance trace for the same pass conflicts.

The supported behavior-tree builder is:

```clojure
(attributed-model-extraction-workflow
 {:name ...
  :blackboard-schema {...}
  :model-author {...}
  :model-acceptance {...}
  :extract {...}
  :readback-timeout-ms ...})
```

It returns an ordinary ORC workflow definition; it does not register or execute it. The builder merges its internal
blackboard keys—`source-pass-id`, the two server-derived child trace IDs and
`accepted-model-output-readable?`—with the consumer schema. Its fixed sequence is Model author → derive the real
direct-child trace → deterministic acceptance → derive its distinct real direct-child trace → reconcile → await
`get-attributed-model-outputs` → condition → Extract. The two executions must be distinct even when their published
sheet definition is the same. The exact Extract sheet's durable child-start event proves ordering: none may exist
before readback and exactly one may start afterward.

The reconcile/readback node uses the injected capability
`:ontology/attributed-model-output-readback-fn`, defaulting to the real authorized
`get-attributed-model-outputs` query. This is an effects seam, not an alternate source of domain facts: it accepts the
real context and server-derived run ID and may only return projected rows. Protected tests gate this capability after
reconciliation to prove intake facts may already exist while Extract still has zero child starts; only an exact
matching row releases the condition. Empty or mismatched readback must prevent Extract.

## User stories covered

Stories 9–17 and the raw Model/Candidate readback half of Story 42. EV-9P4 owns Story 42's canonical-ledger readback.

## Spec obligations covered

Exactly **27** IDs:

- `entity-fields.AttributedModelOutput`
- `entity-fields.CandidateAxiomInput`
- `entity-relationship.AttributedModelOutput.candidate_axiom_inputs`
- `entity-relationship.EvolverRun.attributed_model_outputs`
- `entity-relationship.EvolverRun.candidate_axiom_inputs`
- `entity-relationship.SourcePass.attributed_model_outputs`
- `entity-relationship.SourcePass.candidate_axiom_inputs`
- `invariant.OneAcceptedAttributedModelOutputOwnsEachPass`
- `invariant.CandidateAxiomInputsStayInTheirAcceptedModelOutput`
- `rule-failure.BeginAttributedExtraction.3`
- `rule-failure.BeginAttributedExtraction.4`
- `rule-success.RecordAcceptedAttributedModelOutput`
- `rule-failure.RecordAcceptedAttributedModelOutput.1`
- `rule-failure.RecordAcceptedAttributedModelOutput.2`
- `rule-failure.RecordAcceptedAttributedModelOutput.3`
- `rule-failure.RecordAcceptedAttributedModelOutput.4`
- `rule-failure.RecordAcceptedAttributedModelOutput.5`
- `rule-failure.RecordAcceptedAttributedModelOutput.6`
- `rule-failure.RecordAcceptedAttributedModelOutput.7`
- `rule-failure.RecordAcceptedAttributedModelOutput.8`
- `rule-failure.RecordAcceptedAttributedModelOutput.9`
- `rule-failure.RecordAcceptedAttributedModelOutput.10`
- `rule-failure.RecordAcceptedAttributedModelOutput.11`
- `rule-failure.RecordAcceptedAttributedModelOutput.12`
- `rule-success.ReplayAcceptedAttributedModelOutput`
- `rule-failure.ReplayAcceptedAttributedModelOutput.1`
- `rule-failure.ReplayAcceptedAttributedModelOutput.2`

## Handoff dependency

After EV-9P1 inspection, run scoped `/propagate`, witness RED, then write the handoff from the landed shared evidence
and readback signatures. EV-9P3 waits for EV-9P2 inspection.

## Do NOT touch

- Do not edit the spec/generated tests, infer candidates from accepted Axioms, rewrite Model-spec acceptance, start
  EV-9A evaluation, or alter downstream Axiom semantics.

## Report back

Report exact counters and evidence plus `27 obligations, M covered, K uncovered`, all divergences and missteps.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify projections and returned values; no commit/stage/deploy/cleanup.
