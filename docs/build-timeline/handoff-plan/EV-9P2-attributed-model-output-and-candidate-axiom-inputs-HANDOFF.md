# EV-9P2 handoff — Attributed Model output and Candidate axiom inputs

## Status and dependency gate

EV-9P1 is implemented and independently accepted. Its real public implementation is the prerequisite shared-evidence
seam for this slice; do not recreate canonical evidence or guess around it. The scoped EV-9P2 propagation passed fresh
adversarial inspection, cycle zero landed all three permanent public surfaces in the five authorized Ontology files,
and all scoped EV-9P2 behavior tracers—including reducer, query/event envelopes, builder mode/same-sheet behavior,
ordered navigation, and direct-root-or-builder-parent sibling lineage—are landed in the current source. The current
root-owned protected contract owns exactly 27 obligations and must remain unchanged at SHA-256
`6c74f4f8b9147d414227b4309bcab7108abd95ef62c19170f79752b5758dd0ce`.

### Historical cycle-zero compile RED

The exact accepted cycle-zero command and RED below are historical evidence bound to the prior protected contract
SHA-256 `47cda09b7c09efbd5b103399bc2ecc18aa7649c340250576d24f576f69a19e20` and the prior pre-cycle-zero editable-source
hashes listed after it. They must be preserved as provenance, but must not be rerun as the current dispatch gate:

```bash
clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test)"
```

```text
WARNING: sequence already refers to: #'clojure.core/sequence in namespace: ai.obney.orc.orc-service.core.dsl, being replaced by: #'ai.obney.orc.orc-service.core.dsl/sequence
WARNING: sequence already refers to: #'clojure.core/sequence in namespace: ai.obney.orc.orc-service.interface, being replaced by: #'ai.obney.orc.orc-service.interface/sequence
Syntax error compiling at (ai/obney/orc/ontology/ev9p2_attributed_model_output_contract_test.clj:248:24).
No such var: ontology/get-attributed-model-outputs
```

That prior RED reproduced directly with exit 1 at historical line `248:24`: the authorized query Var did not yet
exist. It was never bypassed with reflection, `ns-resolve`, a sentinel, private read-model call, temporary stub, or
fallback. Cycle zero then added the permanent authorized query, reconciliation command/wrapper, and ordinary workflow
builder plus their registered Grain/ORC seams. Those surfaces now exist and are the implementation under test; do not
redo or replace cycle zero.

Prior pre-cycle-zero editable-source coordinates:

- Ontology `interface.clj` — `0eebe48095b3596a48350885f8aeb6577a5d964a4f951cf656c9fde5d2e804ca`
- Ontology `core/commands.clj` — `7b4f3e08c5c006a329d2ee787d19c00b148c8f33dc6fde74ede5f396be52a1fc`
- Ontology `core/read_models.clj` — `f317b99adbaab112f2977a8d6c5eb7741b058eb73ddfbbf13f19d55a78ab5e70`
- Ontology `core/queries.clj` — `b1dc6ee485bf90562422aeb59fbe7e4f9cb9c96a1b4c5c832c32b86a43afa6e6`
- Ontology `interface/schemas.clj` — `6c6dd9283f72fc8d2c4201bf931a56868bd9bfccf24d01699d7f0e01c1950b10`

### Current focused GREEN and verification gate

The current refrozen protected contract compiles and executes GREEN. It was independently reproduced twice as one
test / 459 assertions: **459 pass, 0 fail, 0 errors**, exit 0; this handoff refreeze reproduced the same exact GREEN
once more. There is no remaining focused RED and no further scoped production change authorized by this handoff. The
implementation agent must preserve this gate while completing the broad, spec-integrated inspection and live-QA
evidence below.

Independent bounded reproduction command:

```bash
clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test) (let [r (clojure.test/run-tests 'ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test)] (prn :SUMMARY r) (shutdown-agents) (System/exit (if (and (zero? (:fail r)) (zero? (:error r))) 0 1)))"
```

```text
Ran 1 tests containing 459 assertions.
0 failures, 0 errors.
:SUMMARY {:test 1, :pass 459, :fail 0, :error 0, :type :summary}
```

The immediately prior protected SHA-256
`1ae75d2c4143678401f09c76ea06192746724acb034dc9f3970a6f96ce37a20a` and its one test / 460 assertions result of
**388 pass, 72 fail, 0 errors** are prior-only evidence. That run exposed the now-landed builder-relative sibling
lineage defect. Its contract and source coordinates must not be used as the current gate.

The next-earlier protected SHA-256
`45046ce84ab8d6f5074c819f21947474a1693a9bf65b6bfe2cb336a0c33f2a5f` and its one test / 448 assertions result of
**355 pass, 93 fail, 0 errors** are prior-only evidence. That run exposed the now-landed event-envelope tracer. Its
contract differs from the current protected file and must not be used as the dispatch gate.

The immediately prior protected SHA-256
`85578faf028073188fcd667a1448010c82a10d95adf29c5324661c5753c665b3` and its stable one test / 64 assertions result
of **28 pass, 34 fail, 2 downstream cascade errors** are prior-only evidence. They exposed the now-landed reducible
child-trace and mandatory closed-query-envelope defects. The two `ClassCastException` values in that prior run were
query-anomaly cascades, not accepted domain/test errors. Do not use that SHA or those counters as the current dispatch
gate.

Frozen behavioral inputs:

- `specs/ontology.allium` — `499dc16c1fd2759e18ce99c9aeefda4387d73c6a28891b624c1d745b52f1f3f4`
- EV-9P2 issue — `3085b918fe7a6a51fbf44a7ba06a0c194db29dcbdb213ccae1d38ad543e23642`
- protected generated contract — `6c74f4f8b9147d414227b4309bcab7108abd95ef62c19170f79752b5758dd0ce`
- EV-9P PRD — `042c3b3104c911cef9fc0899a1ee7f0dfff5079b30572627cb5d7bbbd2320c9f`
- EV-9P grill dossier — `fc058fef84a8409c8cc46fefff13dda086cee45f9e70ab6eeae9a9fc01173b8e`
- deterministic E2E checklist — `f973e0db833b906fca4ef63f343f8bcc52773d3d0cc43fa18ab863c4db364e03`
- `specs/COVERAGE.md` — `5c794b46d0d95f4c93d1457ffcb5028c3111789473e956cb879db7190438dee9`
- root `CONTEXT.md` — `ca7b4f5dfdc6e8cd6fcd939f3533b54b64354f45bb6ce752e2a5e22b6d3b3501`
- Ontology `CONTEXT.md` — `f4bde850a454e3d1977a202db854a645bd67cdb87d0dd092341d8a16a4347982`
- ADR 0003 — `03a4d20bab183bbcdc82193cd475ac14c9890debd7fdb3f5087caa5913a35005`
- ADR 0010 — `79a27cee35db034f9eecaeaacdc030ec070ec8e1b6340beaf9d2305030ab2db3`
- ADR 0012 — `8cbd50019ed5cb72ce0302dd51228d17573736d2e4bda8cb6978392a5579f2d3`
- `docs/ORC-PRINCIPLES.md` — `6ff6843fe06ae8ef1295ffe002fe2f1cf52a0405397037ddaf5de2d48c9d8d45`

Before resuming production, recompute every current behavioral-input and current editable/read-only source hash in this
brief. The verification gate is the exact current protected SHA, the five current editable-source hashes, and the
459-pass/0-fail/0-error focused GREEN—not any prior RED. Stop and report any unexpected drift. The protected test is
refrozen and accepted; never edit it. The repository is
intentionally dirty with other users' and agents' work. Preserve all unrelated changes and do not stage, commit,
clean, revert, remove, or deploy anything.

## Suggested skills

Use `test` for the pending proportionate gates and `weed` in check mode for spec/code divergence, then hand the slice
back for a fresh independent `inspect-orc`. Use `tdd` and the local Grain command/schema/read-model/query skills only if
a newly authorized, independently reproduced behavior RED requires production work. Do not invoke `tend` or edit
Allium: no unresolved product question or accepted spec change exists in this slice.

## Read first

Read these completely and in order before editing production:

1. `AGENTS.md`, including the repository-owned spec-integrated inspection extension.
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
3. `docs/ORC-PRINCIPLES.md`, especially `:delegate` composition, events-first writes, projection readback,
   adversarial verification, and bounded operational hygiene.
4. `.agents/skills/grain-command-handler/SKILL.md`, `.agents/skills/grain-schema/SKILL.md`,
   `.agents/skills/grain-read-model/SKILL.md`, and `.agents/skills/grain-query-handler/SKILL.md`.
5. Root `CONTEXT.md`, then `components/ontology/CONTEXT.md`. Use **Evolution run**, **Source pass**, **Execution
   trace**, **Attributed Model output**, and **Candidate axiom input** consistently. Honor the root glossary's Avoid
   terms; do not invent a synonym in code, tests, projections, or reports.
6. `components/ontology/docs/adr/0003-an-evolution-run-is-one-composed-orc-workflow.md`,
   `0010-domain-history-and-execution-traces-are-linked-not-conflated.md`, and
   `0012-cq-interventions-are-evidence-bound-and-target-scored.md`.
7. `docs/build-timeline/grill-sessions/ev9p-durable-producer-input-attribution.md`.
8. `docs/build-timeline/prd/ev9p-durable-producer-input-attribution.md`, especially Stories 9–17, the raw
   Model/Candidate half of Story 42, Testing Decisions, and Handoff Cadence.
9. `docs/build-timeline/issues/ontology-evolution-contract/EV-9P2-attributed-model-output-and-candidate-axiom-inputs.md`.
10. `docs/build-timeline/handoff-plan/EV-9P1-attributed-relationship-draft-intake-HANDOFF.md` only as historical
    context, then read the real accepted EV-9P1 source listed below. Real landed signatures override old prose.
11. `specs/ontology.allium`: `EvolverRun` and `SourcePass` relationships, `AttributedModelOutput`,
    `CandidateAxiomInput`, `BeginAttributedExtraction`, `RecordAcceptedAttributedModelOutput`,
    `ReplayAcceptedAttributedModelOutput`, `OneAcceptedAttributedModelOutputOwnsEachPass`, and
    `CandidateAxiomInputsStayInTheirAcceptedModelOutput`.
12. `components/ontology/test/ai/obney/orc/ontology/ev9p2_attributed_model_output_contract_test.clj` in full. Never
    edit it. Its independent canonical-v1 and digest oracles, real execution lineage, injected readback gate, and real
    LocalFileStore evidence are intentional.
13. `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`, especially unchecked DET-E2E-166. Keep it unchecked until the complete
    public integration contract is independently run and accepted.
14. `specs/COVERAGE.md`. The current baseline is warning-bearing, not clean: ontology 94 diagnostics = 89 information
    + 5 warnings; all specs 168 = 135 information + 33 warnings; zero errors and zero process findings.
15. The production files and exact accepted hashes under “Current real seams” below.

## Exact 27 obligations

This slice owns exactly these IDs—27 total, 27 unique:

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

EV-9P3—not this slice—owns `rule-failure.BeginAttributedExtraction.5` and
`rule-failure.RecordAcceptedAttributedModelOutput.13`, including durable permanent-failure/recovery creation. EV-9P2
must refuse malformed or over-bound accepted intake atomically, but must not invent EV-9P3 failure events,
projections, recovery semantics, or completion/unanswerability fences.

## Current real seams and edit authorization

These hashes freeze the accepted current production source after all scoped EV-9P2 behavior tracers landed; the three
public surfaces and sibling-lineage command are focused-GREEN. Recompute them before inspection or any authorized
follow-up. Pre-existing or concurrent drift is a stop condition, not something to reset. A file's
presence in this hash inventory does not itself authorize editing it: the two groups below are explicit and
exhaustive.

### Editable EV-9P2 production files

EV-9P2 TDD may edit only these five existing Ontology files. The workflow builder and its deterministic helper
functions belong in the public Ontology interface for this slice; do not create a new production namespace or widen
the file set without stopping for an updated orchestrator-owned handoff.

- `components/ontology/src/ai/obney/orc/ontology/interface.clj` —
  `8e070849a37e7ae61b23f989aa23669e7cd06046d81efbd0e4e48441e6c67373`
- `components/ontology/src/ai/obney/orc/ontology/core/commands.clj` —
  `a66d694afcc783e56fe2460da29bcfaddb5e3bdbc85496b8545542a9eebac248`
- `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj` —
  `dd9776a1ed448dbd9bfc6c9eab9c976b454295156a8874fb69de138d45ff6d51`
- `components/ontology/src/ai/obney/orc/ontology/core/queries.clj` —
  `039ae7ab8af3b8c3b35dba003831110579cfe66904052787b8c8d5e8002865e7`
- `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj` —
  `a0c212cc08c52800568b92071d9a18802102fac2895eb83d52fbfcd17293f2dd`

### Frozen read-only upstream seams

These accepted EV-9P1/ORC sources are dependencies to read and reuse through their public interfaces. They are not
editable in EV-9P2. If the protected contract exposes a genuine defect that appears to require changing one, stop and
return the evidence to the orchestrator; do not expand scope locally.

- `components/ontology/src/ai/obney/orc/ontology/core/extraction_attribution.clj` —
  `f55b33afee157279e69ad7b68cb2dd1d3314ac55e711b163bd776bb277d64294`
- `components/orc-service/src/ai/obney/orc/orc_service/core/value_storage.clj` —
  `9f0fe9d609539a03c000b4dd1ebd4b0eda6a117cf4a4073f4bec83c833ed45af`
- `components/orc-service/src/ai/obney/orc/orc_service/interface.clj` —
  `4884886235a6018e2f9c1a2efc5e763ca4a167b2da37e3c2a37c9dff2134dbdc`
- `components/orc-service/src/ai/obney/orc/orc_service/core/value_log.clj` —
  `cc15c04f5f54ebe921856c0f951d82ff489c13278ad4f1dfed1db80f5eee2915`

EV-9P1's permanent canonical bridge is real and must be reused:

```clojure
(orc/canonical-content-bytes value) ; canonical-v1 Nippy byte[]
(orc/canonical-content-hash value)  ; "sha256:<lowercase-hex>"
```

The accepted EV-9P1 implementation frames copied payload as
`base64:nippy-canonical-v1:<standard-Base64 canonical bytes>`. Do not copy the private canonicalizer into Ontology,
expose `canonical-value`, use raw persisted file bytes as semantic bytes, or build expected values with the
production encoder. `orc/value-log-execution-key`, `orc/value-log-resolve-writes`, and full runtime `ctx` are the
accepted public value-log seams. A direct-leaf completion's `:write-keys` owns the output; correlate its assigned
`:sheet/execution-value-written` event by tick + public execution key + authored key rather than expecting assigned
event IDs in completion `:write-sources`.

The real upstream domain seams are `get-evolver-run`, ordered `get-source-passes`, and
`get-model-spec-revision`. The Source pass owns the run/Ontology/Source coordinate. The accepted revision projection
must prove its exact Ontology and Source and expose the persisted revision body. Never accept caller-authored run,
Ontology, Source, revision body, candidates, ordinals, hashes, digest, or timestamps.

## Three permanent public surfaces

Cycle zero landed these exact public interfaces in `ai.obney.orc.ontology.interface`. They are permanent, direct,
backed by registered behavior rather than compile shims, and focused-GREEN. Do not recreate, rename, route around, or
change them absent newly reproduced evidence and an updated handoff; the remaining work is verification gates only.

### Authorized read

```clojure
(get-attributed-model-outputs ctx run-id)
```

The landed signature is `[ctx run-id]`. It dispatches closed authorized query
`:ontology/get-attributed-model-outputs` with `{:run-id run-id}` through the existing `process-ontology-query` seam.
A tenantless context is forbidden. A foreign tenant returns forbidden/not-found/empty without disclosing rows. Success
returns a vector in public Source-pass order, not event append/reconciliation order. Each output row has exactly:

```clojure
#{:model-output-id :run :pass :authored-model-trace :acceptance-trace
  :model-spec-revision :output-digest :accepted-at :candidate-axiom-inputs}
```

Each nested Candidate row is in authored ordinal order and has exactly:

```clojure
#{:candidate-axiom-input-id :run :pass :model-output :authored-ordinal
  :canonical-payload :payload-hash :recorded-at}
```

An owned run/pass with no accepted output returns `[]`, never invented empty evidence. Query through a tenant-scoped
read model; do not scan the current Ontology graph, accepted Axioms, or private reducers.

### Server-owned write

```clojure
(reconcile-accepted-model-output!
 ctx
 {:pass-id pass-id
  :authored-execution-trace-id authored-id
  :acceptance-execution-trace-id acceptance-id})
```

The landed signature is `[ctx params]`. It dispatches closed authorized command
`:ontology/reconcile-accepted-model-output`. Besides normal Grain `:command/id`, `:command/timestamp`, and
`:command/name`, the closed schema accepts exactly the three fields above. Caller-supplied Candidate payload,
revision, run, source, hash, digest, ordinal, or timestamps must be rejected by the closed schema before mutation.

On first success, return assigned event evidence plus `:model-output` containing the complete public row and
`:candidate-axiom-inputs` containing the exact nested vector. On same-command redelivery and fresh-command exact
stable-coordinate replay, append no event and return the stored copied projection in the same keys. Preserve the
existing public wrapper convention of reading assigned v3 events back; callers do not assign event IDs/timestamps.

### Ordinary behavior-tree builder

```clojure
(attributed-model-extraction-workflow
 {:name ...
  :blackboard-schema {...}
  :model-author {...}
  :model-acceptance {...}
  :extract {...}
  :readback-timeout-ms ...})
```

The landed signature is one options map. It returns an ordinary ORC workflow definition; it does not build, publish, register, or
execute it. Consumer descriptors retain `:target-sheet-id`, declared `:reads`, declared `:writes`, and any explicit
stage `:mode`. Merge the consumer schema with server-owned internal keys at least `:source-pass-id :uuid`,
`:authored-execution-trace-id :uuid`, `:acceptance-execution-trace-id :uuid`, and
`:accepted-model-output-readable? :boolean`. Internal keys and exact traces are not caller inputs.

The fixed durable tree order is:

1. delegate Model author;
2. derive that delegate's real direct-child trace from the builder tick's first ordered direct child start;
3. delegate deterministic Model acceptance;
4. derive its distinct real direct-child trace from the next ordered direct child start;
5. call the public reconciliation boundary with the addressed pass and those two server-derived traces;
6. await authorized public projection readback for the server-derived owning run;
7. require an exact row matching run, pass, authored trace, and acceptance trace;
8. only then delegate Extract.

The builder may add deterministic code nodes needed to inject each descriptor's explicit `:mode` before its delegate,
derive child occurrence identity, reconcile, and read back; those nodes are structure around the delegated work, not
a replacement for it. Model author and acceptance can deliberately target the same published sheet. Therefore derive
the two traces by ordered direct-child occurrence within this exact builder tick, never by sheet ID, last global tick,
value similarity, or the old combined Model→Extract parent. Require two UUIDs, distinct from each other, the builder
tick, and the run root. In the builder path, the two traces are siblings under that real builder tick, and the builder
tick is itself a direct child of the run root. The direct reconcile fixture path remains valid when both traces are
siblings directly under the run root. The caller supplies only normal run inputs such as `:source-pass-id`,
`:ontology-id`, and `:source`.

The exact Extract target's durable direct-child `:sheet/tree-tick-started` event is the ordering oracle: zero before
matching projection readback and exactly one afterward. A later Extract failure leaves the already accepted output and
Candidates unchanged.

## Command, events, projections, and ownership

Register one closed command schema, one closed query schema, schema-valid events, and tenant-scoped read models. Use
`event-store-v3/->event`; never append bare events and never omit `:tenant-id` from a direct v3 read/append.

The landed event types are exactly `:ontology/attributed-model-output-recorded` and
`:ontology/candidate-axiom-input-recorded`. Their public facts and tags must be stable and exact:

- output body: `:model-output-id`, internal `:ontology-id`, `:run-id`, `:pass-id`,
  `:authored-execution-trace-id`, `:acceptance-execution-trace-id`, `:model-spec-revision-id`, `:output-digest`, and
  `:accepted-at`;
- Candidate body: `:candidate-axiom-input-id`, internal `:ontology-id`, `:run-id`, `:pass-id`, `:model-output-id`,
  `:authored-ordinal`, `:canonical-payload`, `:payload-hash`, and `:recorded-at`;
- tags sufficient for tenant-scoped Ontology, Evolution run, Source pass, authored tick, acceptance tick, Model output,
  Candidate input, and reconciliation command reads.

Because both event-body schemas are closed, each must also declare appendable Grain keys `:event/type` with exact
equality to its own event keyword and `:event/tags` as `[:set [:tuple :keyword :uuid]]`. Do not make either schema
open. Do not add `:event/id` or `:event/timestamp`: callers do not supply them, and the v3 event store assigns both
atomically during append.

The public projection strips internal scope fields and exposes exactly the two shapes above. Extend the existing
EvolverRun and SourcePass projections so each exposes ordered vectors `:attributed-model-outputs` and
`:candidate-axiom-inputs`. Increment read-model versions whenever an existing projection's event set or shape changes.
The raw query nests full Candidate rows under their owning output; EvolverRun/SourcePass navigation exposes ordered IDs
only. Projection rebuild must produce semantically identical rows and associations.

For first reconciliation, derive and validate all facts server-side:

- Source pass exists and its owning Evolution run is still `:running`/reconcilable.
- Authored and acceptance traces are terminal successful, distinct siblings with the same real parent, and are not the
  run root, their common parent, or each other. The common parent is either the run root (the supported direct-command
  fixture path) or one real builder tick whose own parent is that run root (the supported builder path). Reject an
  arbitrary deeper grandchild, different parents, a common parent outside this run, or any cross-run/cross-pass
  pairing.
- Authored trace belongs to this pass. Resolve the exact successful completions that own `:model-spec` and
  `:candidate-axioms`; hydrate through the full runtime context and accepted value-log seam.
- The Candidate outer envelope is exactly schema-valid `{:axioms [...]}`. A valid empty vector is honest accepted
  absence. Preserve every map occurrence including duplicate values, unsupported kinds, and candidates later
  ungrounded/rejected; do not semantically filter at intake.
- Acceptance trace belongs to this pass and carries the exact authored trace. Resolve its exact accepted
  `:model-spec-revision-id`, accepted Model spec, `:carry-forward-reconciled? true`, and validated acceptance status
  from durable writes rather than trusting caller parameters.
- The revision already exists; it belongs to the run's Ontology and the pass's exact Source, and its persisted body is
  the accepted body. Reconciliation cannot manufacture, rewrite, or substitute a missing/foreign/current revision.
- Per-Candidate canonical byte size is at most 262144 and aggregate Candidate canonical byte size is at most 4194304.
  Refuse the entire accepted intake if either bound is exceeded; do not truncate or partially append. EV-9P3 later
  adds durable failure evidence.

Derive stable IDs on the server. One accepted output identity is bound to the run/pass/exact acceptance trace; each
Candidate identity is bound to that output and zero-based authored ordinal. A pass owns at most one output. Equal
Candidate maps have equal payload/hash but distinct occurrence IDs and ordinals.

Append the output event followed by all Candidate events in authored order as one command event vector under CAS. The
CAS must preserve the one-output-per-pass invariant under competing callers. First success adds one output + N
Candidate facts atomically. Reconciliation order across passes must not control public order; query in the run's
existing Source-pass order and then each output's authored ordinal order.

## Canonical payload and output digest

For each Candidate map, reuse the EV-9P1 bridge:

```clojure
(let [bytes (orc/canonical-content-bytes candidate)]
  {:canonical-payload
   (str "base64:nippy-canonical-v1:"
        (.encodeToString (java.util.Base64/getEncoder) bytes))
   :payload-hash (orc/canonical-content-hash candidate)})
```

The output digest is exactly `orc/canonical-content-hash` of this versioned composite:

```clojure
{:version "accepted-model-output-v1"
 :model-spec-revision-id revision-id
 :model-spec-revision-body persisted-revision-body
 :candidate-axioms (vec ordered-authored-candidate-maps)}
```

It therefore has the `sha256:<lowercase-hex>` form over canonical-v1 bytes. It includes exact revision identity,
persisted revision body, Candidate map values, authored order, and duplicate occurrences. It excludes Model reasoning,
acceptance/recorded timestamps, event metadata, and storage descriptors. `:accepted-at` is the acceptance Execution's
durable completion time; each Candidate `:recorded-at` is a server-authored parseable ISO-8601 Instant string.

## Replay and rejection rules

Resolve the stable run/pass/acceptance coordinate before hydrating the authored Candidate value. Exact replay returns
the stored output and nested Candidates with no append even if the external Candidate object is temporarily
unavailable. Distinguish these paths:

- identical command UUID + identical facts: command redelivery, no append;
- same stable pass/authored/acceptance coordinate + fresh command UUID: exact domain replay, copied projection return,
  no hydration and no append;
- command UUID reused with changed facts: conflict before mutation;
- another acceptance trace for a pass that already owns output: conflict, even if values/revision match;
- terminal-failed, nonterminal, unknown, arbitrary-grandchild, cross-parent, cross-run, or cross-pass authored or
  acceptance lineage: reject without mutation;
- missing revision, foreign Ontology revision, or same-Ontology foreign-Source revision: reject without mutation;
- rejected acceptance child: no revision, output, or Candidate fact;
- malformed envelope or either byte-bound violation: accepted intake refused atomically, with no partial output or
  Candidate association. Do not implement EV-9P3's permanent failure fact here.

Every pure rejection must preserve all EV-9P2 event, raw-query, run, pass, output, and Candidate projections
byte-for-byte. Do not demand unrelated future failure projections remain empty in the malformed/over-bound cases;
that would steal EV-9P3 behavior.

## Injected durable readback fence

The reconcile/readback code node uses the injected capability
`:ontology/attributed-model-output-readback-fn`. Its real default is the permanent authorized
`get-attributed-model-outputs` query. The capability signature is exactly `[ctx run-id]`: pass the real runtime context
and the run ID derived server-side from `source-pass-id`. It may return only projected rows. It is an effects seam for
deterministic coordination, never an alternative source of facts, a callback that manufactures success, or a way for
the caller to provide run/trace identity.

Await readback within `:readback-timeout-ms`, using a bounded production projection-wait loop consistent with existing
Ontology waits. Release `:accepted-model-output-readable? true` only for one exact row whose run, pass, authored trace,
and acceptance trace match the server-derived coordinates. Exact matching readback permits Extract exactly once.
Empty readback or a nonempty row with only the wrong acceptance coordinate must make the builder fail/stop with zero
Extract child starts, while leaving the already real output + Candidate projection intact. The protected latch holds
this capability after real reconciliation and proves that all five intake facts can be publicly readable while Extract
still has zero starts; do not move the gate after Extract or replace it with an after-the-fact query assertion.

## Focused implementation complete — inspection and live QA remain

Cycle zero and every scoped behavior tracer are landed: the EventStore-v3 reducible child-trace read, mandatory closed
query envelope, exact closed event envelopes, builder mode/same-sheet structure, ordered run/pass navigation, and the
direct-root-or-builder-parent sibling-lineage rule. Protected SHA `6c74f4f...` is GREEN at 459/459 assertions. There is
no focused implementation restart order and no remaining focused RED. Do not change production or the protected test
without new independently reproduced evidence and a newly authorized handoff. The implementation agent still owes
the broad gates, spec-integrated `/inspect-orc`, `/weed` classification, live QA, ledger handling, and report-back below.

Historical line `248:24` applies only to protected SHA `47cda09b...`; 28/34/2 applies only to SHA `85578faf...`;
355/93/0 applies only to SHA `45046ce...`; and same-sheet/lineage fallout plus 388/72/0 applies only to SHA
`1ae75d2c...`. None of those prior coordinates or counters characterizes the current focused-GREEN source.

## TDD cycle record — all scoped behavior cycles landed

All behavior cycles 1–27 below are landed and covered by the current focused protected GREEN. They are retained as the
implementation/acceptance record, not a remaining production work queue. Verification items 28–29 remain pending.
Preserve the one-tracer-at-a-time RED → minimum GREEN → refactor provenance, protected test, and current source hashes.

1. **Foundation and sibling lineage landed.** The public surfaces, child-trace reducer, query/event envelopes, builder
   mode/same-sheet structure, ordered navigation, and direct-root-or-builder-parent sibling rule are all focused-GREEN.
2. **One inline accepted output landed.** Derive one running pass, two distinct terminal sibling traces, and the existing accepted
   revision; append one output plus four Candidate events atomically and read the complete exact row through the public
   query.
3. **Server-owned closed input.** Reject caller-authored `:candidate-axioms` and every non-schema field before mutation;
   prove the caller only supplies pass + authored trace + acceptance trace.
4. **Exact output/Candidate shapes and navigation.** The ordered run/pass navigation reducers are landed; after
   reconciliation passes, prove their exact public key sets, output/Candidate ID associations, nested full query rows,
   and projection versions through the current protected behavior.
5. **Canonical-v1 Candidate evidence.** Reuse `orc/canonical-content-bytes/hash`; make the independent Base64, decoded
   JDK SHA-256, and exact payload/hash oracle pass for all four authored occurrences.
6. **Authored ordering and duplicate identity.** Preserve ordinals `[0 1 2 3]`; equal first/second values retain equal
   content evidence but four distinct stable Candidate IDs. Unsupported/ungrounded/rejected-later values remain.
7. **Exact accepted-output digest.** Hash the versioned revision-ID + persisted-body + ordered-Candidate composite;
   prove reasoning and time do not participate and acceptance completion owns `:accepted-at`.
8. **Exact replay before hydration.** Fresh-command exact-coordinate replay returns stored output/Candidates, adds zero
   facts, and does not touch the withheld real LocalFileStore Candidate object.
9. **Command redelivery and changed identity facts.** Same command/same facts is a no-op; same command/changed
   acceptance conflicts without mutation.
10. **Competing accepted output.** A different valid acceptance trace for the same pass conflicts under CAS; a new
    Source pass is the only normal way to accept another output.
11. **First-reconciliation terminal lifecycle.** A legitimately terminal/cancelled owning run rejects otherwise valid
    first reconciliation with zero intake facts and byte-identical EV-9P2 projections.
12. **Authored lineage.** Preserve valid direct-root and builder-parent sibling paths; separately reject a foreign-run,
    foreign-pass, different-parent, arbitrary-grandchild, real held nonterminal, and unknown authored trace before any
    accepted output can mask the defect.
13. **Acceptance lineage.** Preserve valid direct-root and builder-parent sibling paths; separately reject a
    foreign-run, foreign-pass, different-parent, arbitrary-grandchild, real held nonterminal, and unknown acceptance
    trace while preserving clean pass state.
14. **Revision ownership.** Separately reject a missing revision, a real revision from another Ontology, and a real
    revision for another Source in the same Ontology; never manufacture or rewrite revisions.
15. **Rejected proposal.** A failing deterministic acceptance creates no revision, output, Candidate, or query row.
16. **Honest empty Candidate list.** A valid accepted output with `{:axioms []}` records one output and an exactly empty
    nested Candidate vector; absence is not failure.
17. **Transient first-intake LocalFileStore outage.** Recoverably withhold the exact real Candidate object; return
    unavailable with zero output/Candidate/failure facts and byte-identical observations; restore and retry to one
    output/four Candidates. Retain the physical evidence directory.
18. **Malformed outer envelope.** A real terminal Model child may write a permissively schema-declared malformed outer
    value; reconciliation refuses the whole accepted intake with zero partial output/Candidate facts. Do not add the
    EV-9P3 durable failure event.
19. **Per-occurrence bound.** Independently prove the generated canonical Candidate is greater than 262144 bytes and
    atomically refuse it with zero output/Candidate facts.
20. **Whole-intake bound.** Independently prove every generated Candidate is individually at most 262144 bytes while
    the canonical sum exceeds 4194304; atomically refuse all 17 with zero partial facts.
21. **Two-Source ordering and isolation.** Reconcile two passes in reverse event order; query in original Source-pass
    order, preserve each nested authored order, flatten run/pass associations consistently, and prove Candidate IDs do
    not cross outputs.
22. **Builder trace derivation with same published target.** Explicit modes, same-sheet child ordering, and trace
    derivation are landed. Prove the same sheet ID receives `:author` then `:acceptance`, derive its two ordered sibling
    trace IDs under the real builder tick rather than sheet identity, reconcile
    before exactly one Extract start.
23. **Exact injected readback fence.** Hold the injected query after one real output + four Candidates are publicly
    readable; assert zero Extract starts while held; release the exact matching row and assert exactly one Extract
    start without mutation.
24. **Empty readback fence.** Return `[]` from the injected projection capability; the builder fails/stops, Extract has
    zero starts, and real intake facts remain unchanged.
25. **Mismatched readback fence.** Return a full row with only the acceptance trace changed; it cannot release Extract
    or mutate the real projection.
26. **Downstream Extract failure durability.** Release real Extract, let its actual delegated child fail, and prove the
    already accepted output/Candidates remain byte-identical.
27. **Tenant isolation and public parity.** Tenantless query is forbidden; foreign tenant/run reveals no data; inline
    and real LocalFileStore semantic outputs/Candidates are equal while physical descriptor/hash/bytes remain real.
28. **Projection rebuild and focused regressions.** Rebuild the affected projections from assigned events and compare
    semantic readback; run the full EV-9P2 contract plus accepted EV-9P1 and relevant EV-3 Model-revision tests.
29. **Proportionate gates.** Run Ontology and ORC bricks, Allium check/analyse, `/weed` check mode, exact obligation
    audit, `git diff --check`, frozen hashes, staging/status, and JVM hygiene. Root-cause every failure; do not narrow
    the protected test.

## Broad verification and live QA still pending

The implementation agent must run and report the following broad/live gates before handback. The orchestrator will
then independently rerun and adversarially inspect the evidence:

- recompute every frozen behavioral/source hash; prove no subagent edited `specs/*.allium` or the protected test after
  its historical RED progression; inspect only authorized production changes;
- rerun the exact accepted compile command, then the unchanged protected namespace with explicit test/assertion
  counters and nonzero exit;
- drive one real published author → acceptance → reconcile/readback → Extract tree through Grain and ORC, reading
  returned values, assigned v3 events, raw public rows, run/pass navigation, revision body, tick lineage, completions,
  public execution-key-correlated values, and durable Extract child start;
- inspect one atomic append containing exactly one output plus four Candidate events in authored order, with exact
  tenant/Ontology/run/pass/trace/output tags and server-assigned IDs/timestamps;
- independently decode every canonical payload, compare JDK SHA-256 with durable hash, and reproduce the exact
  versioned output digest without production expected-value helpers;
- hold the injected readback capability after real projection visibility, prove five intake facts and zero Extract
  starts, then test exact/empty/mismatched releases and exactly-one/zero/zero Extract starts;
- use the same published sheet for author and acceptance and prove ordered distinct child traces/modes;
- distinguish command redelivery, fresh-command exact replay before hydration, competing acceptance, and changed
  command identity; inspect exact event/projection cardinalities;
- attack terminal lifecycle, foreign/unknown/nonterminal author and acceptance traces, missing/foreign-Ontology/
  foreign-Source revisions, rejected acceptance, malformed envelope, both byte bounds, tenantless and cross-tenant
  reads; require mutation-free EV-9P2 observations;
- inspect honest empty Candidate truth, two-Source reverse-reconciliation ordering, downstream Extract failure
  preservation, projection rebuild, and inline/real-file semantic parity;
- locate the retained `EV9P2-PROTECTED-LOCAL-FILE-STORE-*` and `EV9P2-TRANSIENT-FIRST-INTAKE-*` directories, inspect
  real files/descriptors/physical bytes and JDK hashes, and confirm replay did not hydrate the withheld object;
- run accepted EV-9P1 and relevant revision/Model regressions, Ontology and ORC brick gates, Allium check/analyse,
  `/weed` check mode, patch/staging/status/hash hygiene, and exact JVM inspection;
- run fresh `/inspect-orc` with the repository extension, classify every divergence, and preserve
  `27 obligations, M covered, K uncovered` with a reason for each uncovered obligation.

There is no browser, network, model, or hardware dependency in EV-9P2. Its live ceiling is a real published ORC
behavior tree with real direct-root-or-builder-parent sibling lineage, real Grain v3 command/event/CAS/projection behavior, authorized readback,
and actual LocalFileStore objects. Deterministic code nodes substitute only for LLM knowledge work; they do not mock
the domain/event/value-log path.

The orchestrator's exact gate commands begin with:

```bash
clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test) (let [r (clojure.test/run-tests 'ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test)] (println :SUMMARY r) (shutdown-agents) (System/exit (if (zero? (+ (:fail r) (:error r))) 0 1)))"
clojure -M:poly test brick:ontology
clojure -M:poly test brick:orc-service
allium check specs
allium analyse specs
git diff --check
```

`allium check specs` is expected to exit 1 at the current warning-bearing baseline; compare exact severities/counts,
not only exit code. `allium analyse specs` currently exits 0 with zero process findings. A new or changed diagnostic is
a finding until classified.

## Generated fake disclosure

The protected contract deliberately uses deterministic code-node Model authors/acceptors instead of an LLM,
test-only CountDownLatch coordination, the injected public-query readback capability, the real async Grain test
context, and a real LocalFileStore. Those are fixture/effects seams. The readback fake returns only rows obtained from
the real authorized query and cannot invent domain facts. Production sleeps/locks/scheduler hooks added only for the
test, mocked event appends, fake file stores, private projections, reflection, and in-memory-only storage claims are
forbidden. Report every additional fake, injected capability, mock, stub, TODO, skeleton, skip, retained scratch path,
or unverified external claim.

## Do NOT touch

- `specs/*.allium`; the root orchestrator is the only spec writer.
- `components/ontology/test/ai/obney/orc/ontology/ev9p2_attributed_model_output_contract_test.clj` or any other
  generated/existing test. Never weaken, skip, delete, narrow, over-mock, replace, or edit it after RED.
- EV-9P grill dossier, PRD, issue, `CONTEXT.md`, ADRs, `specs/COVERAGE.md`, deterministic checklist, EV-9P1 handoff,
  or other build-loop documentation. The orchestrator owns final ledger/checklist status after independent acceptance.
- EV-9P1 behavior except reuse of its accepted public canonical/value-log seams. Do not rewrite its events,
  projections, query, replay, or Relationship semantics. In particular,
  `components/ontology/src/ai/obney/orc/ontology/core/extraction_attribution.clj`,
  `components/orc-service/src/ai/obney/orc/orc_service/core/value_storage.clj`,
  `components/orc-service/src/ai/obney/orc/orc_service/interface.clj`, and
  `components/orc-service/src/ai/obney/orc/orc_service/core/value_log.clj` are frozen read-only dependencies in this
  slice.
- EV-9P3 failure/recovery and permanent bounds evidence, EV-9P4 ledger, P-9P2 settled-frontier prototype, EV-9P5
  frontier/EV-9A consumption, or their tests/handoffs.
- `rule-failure.BeginAttributedExtraction.5` and `rule-failure.RecordAcceptedAttributedModelOutput.13`; they belong to
  EV-9P3.
- Current accepted Axioms, Axiom grounding/emission, Relationship landing/grouping, Concept contribution semantics,
  Producer ledger/catalog, CQ evaluation, completion, automatic unanswerability, or human Review flows.
- The legacy central-evolver objective loop or the current combined Model→Extract flow. Deepen the landed public
  builder only; do not silently replace existing consumers in this slice.
- A new Grain primitive, global/process-local lock, bare event append, unscoped v3 read, caller-authored evidence,
  private read-model exposure, canonicalizer copy, hash-only/truncated evidence, or test-only production seam.
- Unrelated dirty-tree work. Do not stage, commit, push, deploy, clean, remove, revert, or delete anything, including
  retained LocalFileStore evidence.

## Report back

- List every changed file and why it was necessary; identify concurrent drift before touching it.
- Give the exact historical accepted compile RED with its prior protected/source hashes; the prior-only 28/34/2 RED
  under SHA `85578faf...`; the prior-only 355/93/0 RED under SHA `45046ce...`; the prior-only 388/72/0 RED under SHA
  `1ae75d2c...`; the current 459/0/0 GREEN under SHA `6c74f4f...` with current source hashes; and every resumed
  one-test-at-a-time RED/GREEN/refactor command and counter, including harness missteps and root causes.
- Name the exact public query/wrapper, reconcile command/wrapper, builder, code-node helpers, event types/tags,
  read-model names/versions, projection fields, stable IDs, CAS predicate, and replay return shape.
- Provide returned-value, assigned-event, raw-query, run/pass association, revision, ORC root/builder/child trace,
  completion/write/value-log, durable Extract-start, and projection-rebuild evidence.
- Prove the exact trust boundary: the builder receives normal child-workflow inputs including `:ontology-id` and
  `:source`, while the reconcile command receives only `:pass-id` plus the two builder-derived terminal trace IDs (and
  the direct public reconcile legitimately names those traces). Reconciliation derives and verifies run, Ontology,
  Source, revision/body, Candidates, ordinals, payloads, hashes, digest, and timestamps from durable evidence; no
  caller-supplied domain evidence is trusted.
- Report independent canonical bytes/Base64/JDK hashes, exact digest composite and exclusions, byte bounds, and all
  first-success/replay/empty/duplicate Candidate cardinalities.
- Distinguish same-command redelivery, fresh-command exact replay without hydration, changed command facts, competing
  acceptance, and new Source pass; give exact append and projection counts for each.
- Report every rejection category/message and byte-identical EV-9P2 pre/post evidence for lifecycle, lineage,
  terminality, revision ownership, schema, bounds, and tenant probes.
- Report same-sheet child modes/ordered trace IDs, exact/empty/mismatched injected readback results, intake visibility
  while held, and Extract start counts before/after release.
- State that all pre-grounding Candidate occurrences—including value-equal, ungrounded, unsupported, and later-rejected
  values—were retained; accepted Axioms were never used as input history; an empty Candidate list stayed honest.
- Report every fake, injected capability, mock, stub, TODO, skeleton, skip, retained physical evidence path, orphan
  process, and unverified live/external claim.
- Report focused/broad counters, Allium diagnostic counts against the characterized baseline, `/weed` classifications,
  `git diff --check`, frozen hashes, staged diff, status, and JVM hygiene.
- Classify every divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Preserve the exact line `27 obligations, M covered, K uncovered`; name and justify every uncovered ID. Do not infer
  complete coverage from compilation or a narrower green.
- Explicitly confirm no subagent edited `specs/*.allium`, no protected/generated test changed after RED, DET-E2E-166
  remained unchecked until full independent acceptance, and EV-9P3 plus all downstream behavior remained untouched.
- Coverage line:
  `EV-9P2 — Attributed Model output and Candidate axiom inputs: <implemented/partial/blocked>; 27 obligations, M covered, K uncovered; atomic public accepted-output intake + ordered Candidate projection + exact replay + durable readback fence + LocalFileStore proof <yes/no>.`

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use fresh `/inspect-orc` with the spec-integrated extension after implementation. Independently rerun
`allium check`, `allium analyse`, and `/weed` check mode; audit exactly the 27 obligations; keep DET-E2E-166 unchecked
until full acceptance; preserve events-first writes, closed authorized commands/queries, schema-valid events,
tenant-scoped v3 operations, projections and returned values, ordinary `:delegate` composition, and the accepted
EV-9P1 canonical/value-log seams. No stage/commit/deploy/cleanup.
