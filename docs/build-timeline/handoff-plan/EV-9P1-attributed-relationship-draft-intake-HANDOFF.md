# EV-9P1 handoff — Attributed Relationship-draft intake

## Status and dependency gate

P-9P1 is independently accepted. The first scoped generated contract established a genuine compile-time RED at the
permanent public boundary, but its later direct-leaf provenance assertion incorrectly expected assigned event IDs in
completion `:write-sources`. Independent root-cause inspection proved that direct-leaf completions are constructed
before the atomic append assigns IDs to their `:sheet/execution-value-written` events. `/propagate` corrected only that
translation: completion `:write-keys` establishes output ownership, and tick + the public value-log execution key +
authored key locate the assigned canonical value event. No obligation or behavioral expectation was removed. The
corrected protected contract SHA-256 is
`21f096ea2d188eabcbc28c5aca4e22dcfb062b14f371d9889eef9545df2efc5f`.

The exact accepted command and RED are:

```bash
clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9p1-attributed-relationship-draft-intake-contract-test)"
```

```text
Syntax error compiling at (ai/obney/orc/ontology/ev9p1_attributed_relationship_draft_intake_contract_test.clj:422:3).
No such var: ontology/get-attributed-relationship-drafts
```

This is the intended first RED: the direct public Var is missing. Reflection, `ns-resolve`, a private read-model call,
a sentinel fallback, a temporary stub, or commenting out the call would falsify the contract. The first implementation
cycle must add the permanent authorized query and public wrapper, rerun the unchanged protected namespace, and then
treat its first executed assertion failure as the next genuine RED.

Against replay-first production (`commands.clj` SHA-256 beginning `7b4f3e08`), the exact unchanged full command at the
bottom of this brief now executes one test with 305 assertions: 305 pass, 0 fail, 0 error, exit 0, reproduced twice.
The final propagation repair removed two harness-only false measurements without changing expected behavior: eager
`let` binding meant late live attempt-count reads observed child B instead of their redelivery/replay/changed-command
stage, so those assertions now use the already-captured public stage projections while retaining expected count one;
and the fresh replay's empty `:grain/tx` marker could catch up inside a later rejection event-log snapshot, so a bounded
pre-rejection convergence gate now requires that marker plus the complete first-attempt raw/run/pass/attempt frontier.
The same first-attempt gate also requires the processor-owned run projection to expose exactly
`:completed-stages #{:extraction}` before `run-after-a` and `pass-after-a` are captured, preserving truthful full-map
replay equality under ontology-brick suite order.
The completion/value-event correlation assertions and exact EvolverRun/SourcePass/each-ContainerExtractionAttempt
navigation assertions pass for first intake, replay, and second intake. Do not edit the corrected protected contract.

Verification after this final harness convergence repair: the focused contract is 305/305 GREEN twice, and its
ontology-brick-order execution is also 305/305 GREEN. The overall `brick:ontology` command remains nonzero only because
the later, separate `ev9a-structural-superset-inspection-test` fails 1 of 2 assertions when its observed accepted-draft
contributions are `[]`; EV-9P1 has no failure in that run. Do not misreport that broader gate as wholly green or treat
the EV-9A failure as EV-9P1 evidence.

The slice owns exactly 12 obligations; the protected contract is GREEN, with final coverage status reserved for the
orchestrator's independent spec-integrated obligation audit:

- `entity-fields.AttributedRelationshipDraft`
- `entity-optional.AttributedRelationshipDraft.invalidity_reason`
- `entity-relationship.ContainerExtractionAttempt.attributed_relationship_drafts`
- `entity-relationship.EvolverRun.attributed_relationship_drafts`
- `entity-relationship.SourcePass.attributed_relationship_drafts`
- `enum-comparable.AttributedRelationshipInvalidity`
- `invariant.AttributedRelationshipDraftsStayInTheirAttemptScope`
- `invariant.AttributedRelationshipOccurrencesAreReplayStable`
- `rule-failure.ReconcileContainerExtractionAttempt.8`
- `rule-success.ReplayContainerExtractionAttempt`
- `rule-failure.ReplayContainerExtractionAttempt.1`
- `rule-failure.ReplayContainerExtractionAttempt.2`

Frozen behavioral inputs:

- `specs/ontology.allium` — `499dc16c1fd2759e18ce99c9aeefda4387d73c6a28891b624c1d745b52f1f3f4`
- EV-9P1 issue — `7a727961fdf5ce911bc35d684416d8fcb8f40ef8f2ed55a07276ed2b9b10cb37`
- EV-9P PRD — `aa926fa76a02631367b46a603e826b25ceb8215d574393da7726a94d7736ba05`
- EV-9P grill dossier — `d6f5908be315627885338a2875a9b1e7e8b31ea1ac47cd756b87bbaf3b9714c6`
- P-9P1 evidence — `74a4650fe43b3427c787280f853547d29e76de46ce33e7fa19c5a69c99681747`
- protected generated contract — `21f096ea2d188eabcbc28c5aca4e22dcfb062b14f371d9889eef9545df2efc5f`
- deterministic E2E checklist — `e559c250488010e8dc5d85947e6d300c45a46b3cbafde5f7595a66a63d620a4f`
- `CONTEXT.md` — `ca7b4f5dfdc6e8cd6fcd939f3533b54b64354f45bb6ce752e2a5e22b6d3b3501`
- ADR 0012 — `8cbd50019ed5cb72ce0302dd51228d17573736d2e4bda8cb6978392a5579f2d3`
- `specs/COVERAGE.md` — `12967919bd9a2af456ce70e77646363cacf4c2a5b7b5e2ec3d0ea4934680fe9f`

Before editing production, recompute every behavioral-input hash above. The original compile RED is retained as the
cycle-zero record; after that surface exists, rerun the full protected command and require a genuine executed RED.
Stop and report unexpected behavioral-input drift. Production-source hashes under “Current real seams” are the
pre-implementation read-first coordinates; expected EV-9P1 TDD drift must not be reset, while unrelated concurrent
drift remains a stop condition.

EV-9P2 remains blocked. Do not draft its handoff or implement its Model/Candidate-axiom behavior. It may start only
after EV-9P1 lands, the orchestrator runs a fresh spec-integrated `/inspect-orc`, and the next handoff is written from
the actual inspected APIs and event/projection fields.

## Read first

Read these completely and in order before changing code:

1. `AGENTS.md`, including the repository-owned spec-integrated inspection extension.
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
3. `docs/ORC-PRINCIPLES.md`, especially events-first writes, `:delegate` lineage, projection readback, adversarial
   verification, and bounded operational hygiene.
4. `.agents/skills/grain-command-handler/SKILL.md`, `.agents/skills/grain-schema/SKILL.md`,
   `.agents/skills/grain-read-model/SKILL.md`, `.agents/skills/grain-query-handler/SKILL.md`, and
   `.agents/skills/grain-todo-processor/SKILL.md`.
5. `CONTEXT.md`: **Attributed Relationship draft**, **Producer input ledger**, **Producer-input intake failure**, and
   **Producer-input intake recovery**. Use those names verbatim; this slice implements only the first term.
6. `components/ontology/docs/adr/0012-cq-interventions-are-evidence-bound-and-target-scored.md`, especially the
   execution-owned, server-hydrated input decision and rejected endpoint inference.
7. `docs/build-timeline/grill-sessions/ev9p-durable-producer-input-attribution.md`, including P-9P1’s accepted
   mechanism result and its explicit unverified boundaries.
8. `docs/build-timeline/prd/ev9p-durable-producer-input-attribution.md`, Stories 1–7 and the occurrence/provenance half
   of Story 8, plus Testing Decisions and Handoff Cadence.
9. `docs/build-timeline/issues/ontology-evolution-contract/EV-9P1-attributed-relationship-draft-intake.md`.
10. `development/prototypes/p9p1_atomic_intake_PROTOTYPE_WIPE_ME/README.md` and `EVIDENCE.md`. Treat the prototype as
    mechanism evidence only, never as production or test code.
11. `specs/ontology.allium`: `AttributedRelationshipInvalidity`, the run/pass/attempt relationships,
    `AttributedRelationshipDraft`, `ReconcileContainerExtractionAttempt`, `ReplayContainerExtractionAttempt`, and the
    two owned invariants. The relevant verbatim excerpt is frozen below.
12. `components/ontology/test/ai/obney/orc/ontology/ev9p1_attributed_relationship_draft_intake_contract_test.clj` in
    full. Never edit it. Its independent canonical oracle and real LocalFileStore proof are intentional.
13. `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`, especially unchecked DET-E2E-165. Do not mark it complete from a
    narrower green.
14. The current EV-7C/EV-8 production seams listed below and their existing green tests. Preserve Concept intake,
    Review, recovery, retry, wave completion, and terminal policy.
15. `specs/COVERAGE.md`; compare diagnostics with its warning-bearing baseline rather than claiming a clean check.

## Verbatim relevant Allium excerpt

The following is copied verbatim from the frozen spec. Adjacent failure/recovery branches owned by EV-9P3 are not
reproduced here and are not implementation scope for EV-9P1.

```allium
enum AttributedRelationshipInvalidity {
    missing_source | missing_target | missing_predicate |
    invalid_source | invalid_target | invalid_predicate
}

entity ContainerExtractionAttempt {
    -- Stable domain identity derived from the run, pass, exact Container key,
    -- and child execution trace. Public evidence uses this identity to join an
    -- Execution failure to its attempt without embedding or duplicating it.
    attempt_id: String
    run: EvolverRun
    pass: SourcePass
    container_key: String
    execution_trace: EvaluationTrace
    outcome: AttemptOutcome
    drafts_produced: Integer
    failure_reason: String?
    started_at: Timestamp
    completed_at: Timestamp

    attributed_relationship_drafts: AttributedRelationshipDraft with attempt = this
}

-- One immutable Relationship-draft occurrence authored by one exact successful
-- Container attempt. Invalid occurrences remain evidence but are not eligible
-- Producer inputs; graph endpoint coincidence never establishes ownership.
entity AttributedRelationshipDraft {
    relationship_draft_id: String
    run: EvolverRun
    pass: SourcePass
    attempt: ContainerExtractionAttempt
    container_key: String
    execution_trace: EvaluationTrace
    authored_ordinal: Integer
    canonical_payload: String
    payload_hash: String
    well_formed: Boolean
    invalidity_reason: AttributedRelationshipInvalidity?
    recorded_at: Timestamp
}
```

The frozen run and pass relationships are:

```allium
    attributed_relationship_drafts: AttributedRelationshipDraft with run = this
```

```allium
    attributed_relationship_drafts: AttributedRelationshipDraft with pass = this
```

The owned reconciliation and replay behavior is:

```allium
rule ReconcileContainerExtractionAttempt {
    when: ContainerExtractionChildTerminated(pass, container_key, execution_trace)
    let run = pass.run
    requires: run.lifecycle = running
    requires: pass.selection_recorded = true
    requires: container_key in pass.selected_containers
    requires: execution_trace_is_terminal(execution_trace)
    requires: execution_trace_is_container_child_of(execution_trace, run.execution_trace, pass, container_key)
    requires: not producer_input_intake_is_transiently_unavailable(execution_trace, extraction_output)
    requires: pass.extraction_attempts.count(attempt => attempt.container_key = container_key) < run.max_container_extraction_attempts
    requires: not exists ContainerExtractionAttempt{run: run, pass: pass, container_key: container_key, execution_trace: execution_trace}

    ensures:
        let attempt = ContainerExtractionAttempt.created(
            attempt_id: stable_container_attempt_id(run, pass, container_key, execution_trace),
            run: run,
            pass: pass,
            container_key: container_key,
            execution_trace: execution_trace,
            outcome: container_attempt_outcome(execution_trace),
            drafts_produced: schema_valid_authored_drafts(execution_trace).count,
            failure_reason:
                if container_attempt_outcome(execution_trace) = failed:
                    execution_failure_reason(execution_trace)
                else: null,
            started_at: execution_started_at(execution_trace),
            completed_at: execution_completed_at(execution_trace)
        )
        if attempt.outcome = succeeded and
            producer_input_outer_envelope_is_valid(execution_trace, extraction_output) and
            producer_input_intake_is_within_bounds(
                execution_trace,
                config.max_producer_input_occurrence_bytes,
                config.max_producer_input_intake_bytes):
            for occurrence in authored_relationship_draft_occurrences(execution_trace):
                AttributedRelationshipDraft.created(
                    relationship_draft_id: stable_attributed_relationship_draft_id(
                        attempt, occurrence.authored_ordinal),
                    run: run,
                    pass: pass,
                    attempt: attempt,
                    container_key: container_key,
                    execution_trace: execution_trace,
                    authored_ordinal: occurrence.authored_ordinal,
                    canonical_payload: canonical_relationship_draft_payload(occurrence),
                    payload_hash: canonical_relationship_draft_payload_hash(occurrence),
                    well_formed: relationship_draft_occurrence_is_well_formed(occurrence),
                    invalidity_reason:
                        if relationship_draft_occurrence_is_well_formed(occurrence): null
                        else: deterministic_relationship_draft_invalidity(occurrence),
                    recorded_at: now
                )
```

The contiguous excerpt above ends before the adjacent permanent-failure and recovery branches, which belong to
EV-9P3. The replay rules and invariants continue verbatim:

```allium
-- The stable attempt identity is the complete immutable replay coordinate.
-- Replay returns the already-recorded attempt and any atomic Relationship or
-- intake-failure facts without rehydrating the terminal child output.
rule ReplayContainerExtractionAttempt {
    when: ContainerExtractionChildTerminated(pass, container_key, execution_trace)
    let existing = ContainerExtractionAttempt{
        attempt_id: stable_container_attempt_id(
            pass.run, pass, container_key, execution_trace)}
    requires: exists existing
    requires: exact_container_extraction_attempt_replay(
        existing, pass, container_key, execution_trace)

    ensures: ContainerExtractionAttemptReplayAccepted(attempt: existing)
}

invariant AttributedRelationshipDraftsStayInTheirAttemptScope {
    for draft in AttributedRelationshipDrafts:
        draft.attempt.run = draft.run and
        draft.attempt.pass = draft.pass and
        draft.attempt.container_key = draft.container_key and
        draft.attempt.execution_trace = draft.execution_trace and
        draft.attempt.outcome = succeeded and
        draft.authored_ordinal >= 0 and
        draft.payload_hash = canonical_payload_hash(draft.canonical_payload) and
        (draft.well_formed implies draft.invalidity_reason = null) and
        (not draft.well_formed implies draft.invalidity_reason != null)
}

invariant AttributedRelationshipOccurrencesAreReplayStable {
    for draft in AttributedRelationshipDrafts:
        AttributedRelationshipDrafts.count(candidate =>
            candidate.attempt = draft.attempt and
            candidate.authored_ordinal = draft.authored_ordinal) = 1
}
```

## Current real seams — reuse and extend

These hashes freeze the source read used to write this brief. Recheck them before implementation; if another slice
has changed one, stop and ask the orchestrator to regenerate this just-in-time handoff from the landed signatures.

- `components/ontology/src/ai/obney/orc/ontology/interface.clj` —
  `3522182567db7677fb9d2327c804c8288d2b569b4310434589627fda730326b8`
- `components/ontology/src/ai/obney/orc/ontology/core/commands.clj` —
  `a94959d122a41890dba409ff74f4a6186d3164d9de618e5172c15e6317b81c75`
- `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj` —
  `ad49e9981e64fb6fdf01af5364af737c737cda8f61bc8b8ae96a404f967c428c`
- `components/ontology/src/ai/obney/orc/ontology/core/queries.clj` —
  `359bd9849bcaed18b6efe26cb282eee9a6904a3e6027a2a03586505d76c33df4`
- `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj` —
  `e01936b539272a8d9eb3c9537864427bd7d5ec7c492e21457af0e75ca8660ea3`
- `components/ontology/src/ai/obney/orc/ontology/core/extraction_attribution.clj` —
  `f55b33afee157279e69ad7b68cb2dd1d3314ac55e711b163bd776bb277d64294`
- `components/orc-service/src/ai/obney/orc/orc_service/core/value_storage.clj` —
  `26849e61178632e36bb8e275f1ce3b45b358f30750b283bf55043337c7d496fc`
- `components/orc-service/src/ai/obney/orc/orc_service/interface.clj` —
  `4dce26367607ab1ed4318d3dce089bfeff2602c8ad05367a6e3f4e8645ae9cdf`
- `components/orc-service/src/ai/obney/orc/orc_service/core/value_log.clj` —
  `cc15c04f5f54ebe921856c0f951d82ff489c13278ad4f1dfed1db80f5eee2915`

The corrected protected contract reuses the existing narrow public correlation capability
`(orc/value-log-execution-key event)`, which already exports value-log `execution-key` through
`ai.obney.orc.orc-service.interface`. This is the authorized way for Ontology and its public contract to correlate a
direct-leaf completion with the assigned value event. No ORC production or public-interface change is required for
this correction. Do not expose broader value-log internals or infer ownership from event adjacency.

The existing mutation boundary is unchanged:

```clojure
(ontology/reconcile-container-extraction-attempt!
 ctx {:command/id command-id
      :pass-id pass-id
      :container-key container-key
      :execution-trace-id trace-id})
```

It dispatches the closed authorized `:ontology/reconcile-container-extraction-attempt` command. Its stable attempt ID
is derived from `(pass-id, container-key, execution-trace-id)`. It already validates the running tenant-owned run,
recorded selection, accepted Container key, terminal exact child lineage, child pass/Container inputs, schema-valid
Concept drafts, attempt ceiling, command identity, tuple uniqueness, and one vector/CAS append. Its public wrapper
already retries one Grain CAS conflict. Extend this writer; do not add a second occurrence-authoring command.

The existing automatic writer remains the registered
`:ontology/reconcile-terminal-container-child` processor on `:sheet/tree-tick-completed`. It supplies only the stable
pass, Container and trace identities to the same command. Preserve this processor boundary and its deterministic
command identity. The processor must not accept caller-authored occurrence data. No processor payload-shape change is
expected: it gains occurrence intake transitively through the existing command. Change processor code only if a
protected public tracer demonstrates a real dispatch defect, and report that root cause.

The real upstream read seams remain `ontology/get-source-passes`, `ontology/get-concept-drafts`, and
`ontology/get-accepted-draft-contributions`. EV-7C's attempt projection and EV-8's Concept-draft/contribution facts
must remain authoritative. EV-9P1 adds sibling Relationship occurrence evidence; it does not duplicate, reinterpret,
or land any of those facts.

The new public raw read is exactly:

```clojure
(ontology/get-attributed-relationship-drafts ctx run-id)
```

Add a permanent wrapper with signature `[ctx run-id]` in `ontology/interface.clj`. It dispatches the closed authorized
query `:ontology/get-attributed-relationship-drafts` with `{:run-id run-id}` through `process-ontology-query` and
returns the complete ordered tenant-local raw occurrence vector. Do not expose a private reducer or scan the current
Ontology graph.

## Exact change

Implement only EV-9P1 through the existing event-first seams:

1. Register the closed query schema `:ontology/get-attributed-relationship-drafts` with required `:run-id :uuid`, add
   a tenant-scoped `defquery`, and add the exact public wrapper above. Tenantless query is forbidden; a foreign tenant
   reveals no occurrences.
2. Register one schema-valid occurrence event, recommended as
   `:ontology/attributed-relationship-draft-recorded`, carrying exactly these public entity fields:
   `:relationship-draft-id`, `:run`, `:pass`, `:attempt`, `:container-key`, `:execution-trace`,
   `:authored-ordinal`, `:canonical-payload`, `:payload-hash`, `:well-formed`, `:invalidity-reason`, and `:recorded-at`.
   Keep names aligned with the protected public projection. The event may additionally need `:ontology-id` only as a
   durable internal scope field; strip it from the public record so the public key set stays exact.
3. Add a registered read model for the occurrence events, ordered by append/event order and keyed by run. Its public
   helper returns `[]` for an owned run with no occurrences and never crosses tenants. Extend the existing Source-pass
   projection so each owning pass and matching attempt expose their occurrence associations, and extend
   `get-evolver-run` with its run-owned occurrence association. Increment read-model versions whenever an existing
   projection’s event set or shape changes. At first intake, replay, and second intake, every public association must
   expose the exact ordered occurrence IDs, exact content resolved through the public raw projection, and exact
   cardinality; each attempt contains only its own occurrence span. Projection rebuild must reproduce the same ordered
   facts.
4. On one successful attempt, locate the exact successful `:sheet/node-execution-completed` fact whose
   `:write-keys` contains `:relationship-drafts`. A direct leaf completion is constructed before the atomic append
   assigns IDs to its value events, so do not require completion `:write-sources`. Locate the corresponding canonical
   `:sheet/execution-value-written` through the same tick, exact `:relationship-drafts` key, and equality of the public
   `(orc/value-log-execution-key event)` correlation key for completion and write. Require exactly one matching
   completion and one matching value event. Hydrate the completion with exactly:

   ```clojure
   (orc/value-log-resolve-writes ctx (:tenant-id ctx)
                                 execution-trace-id output-owning-completion)
   ```

   `ctx` is the full runtime context, not `(:event-store ctx)` and not a reconstructed map. Do not read only the final
   blackboard slot: a later writer could overwrite the key. The public execution-key seam must remain an ORC interface
   capability; Ontology must not reach into value-log internals. Require one exact output-owning terminal completion
   and assigned value event for this intake. Preserve the existing Concept-draft path and its accepted EV-7C/EV-8
   semantics.
5. For every authored vector occurrence, derive zero-based ordinal, stable occurrence UUID from `(attempt-id,
   authored-ordinal)`, copied canonical payload/hash, validity, invalidity reason, and `recorded-at` on the server.
   Callers and processors provide none of those facts.
6. Implement `base64:nippy-canonical-v1:<standard-Base64 canonical bytes>`. Canonical-v1 recursively tags
   scalar/map/set/vector/list/sequential/map-entry/record shapes, canonicalizes children, sorts unordered map entries
   and sets by encoded canonical bytes, then Nippy-freezes the canonical value. `payload-hash` is
   `sha256:<lowercase-hex>` over those decoded canonical bytes and must equal `orc/canonical-content-hash` of the
   authored Relationship map. Keep one canonical implementation. In value storage add the permanent public function
   `(canonical-content-bytes value)`, returning the canonical-v1 Nippy byte array already used by
   `canonical-content-hash`; make `canonical-content-hash` hash those bytes. Export it across the Polylith boundary as
   `(def canonical-content-bytes value-storage/canonical-content-bytes)` in
   `ai.obney.orc.orc-service.interface`, and consume only `orc/canonical-content-bytes` from Ontology. Both the core
   value-storage file and public interface are frozen and authorized above. Do not expose `canonical-value`, reach
   across the component into a core namespace, or copy the private algorithm into Ontology. The protected expected
   values remain an independent oracle and must never call production encoding code.
7. Structural eligibility is deterministic and endpoint-independent. A well-formed occurrence is a map whose
   `:source-uri`, `:target-uri`, and `:predicate` are present nonblank Strings. Otherwise assign exactly one first
   deterministic reason in field order: `:missing-source`, `:missing-target`, `:missing-predicate`, `:invalid-source`,
   `:invalid-target`, or `:invalid-predicate`. Missing means the key is absent. Within the existing schema-valid outer
   vector, a present blank String is invalid; a value that violates the ORC output schema is an invalid outer envelope
   owned by EV-9P3, not an occurrence to coerce. Retain the exact invalid authored payload with `:well-formed false`;
   valid occurrences use `:well-formed true` and nil reason. Extra fields do not establish ownership. Do not inspect
   endpoint existence or current graph state.
8. Append the attempt event followed by every occurrence event in authored order as one command event vector under
   the existing attempt CAS. Every event carries stable tags for Ontology, run, pass, exact attempt, and trace; each
   occurrence also carries its occurrence tag. There is no partial successful append. Invalid Relationship
   occurrences do not invalidate schema-valid Concept drafts, do not turn mechanical extraction success into failure,
   and do not land Relationships.
9. Same-command exact redelivery remains delivery idempotency: return no events and no mutation. A fresh command UUID
   with the same stable `(pass, Container, trace)` coordinate enters `ReplayContainerExtractionAttempt`, returns the
   stored attempt plus its ordered `:attributed-relationship-drafts`, appends nothing, and does not hydrate ORC output.
   This is distinct from command-processor deduplication. Changed facts under one command identity conflict before
   mutation. A fresh coordinate/trace is a new attempt and preserves every new occurrence even when payloads are
   value-equal to prior attempts.
10. Keep rejections pure and typed: outside-selection Container → conflict “Container key is not in the accepted
    selection”; unknown or real running trace → conflict “Execution trace is missing or nonterminal”; terminal child
    under another Evolution root → conflict “Execution trace is not a child of this Evolution run”. Each must append
    no event and leave run, pass, attempt, occurrence, and full event projections byte-identical.
11. Preserve command/query authorization, run/pass/trace tenant isolation, existing CAS attempt ceiling, retry and wave
    processors, Concept landing/review behavior, and all previously green EV-7C/EV-8 tests.
12. Do not implement permanent failure/recovery, bounds policy, semantic Relationship grouping, Producer ledger,
    frontier, EV-9A consumption, or Relationship landing. Those are later slices. If the existing successful fixture
    is within accepted current evidence limits, EV-9P1 records occurrences; failure/bound behaviors stay protected by
    their later generated contracts rather than guessed here.

## TDD cycle list — one vertical tracer at a time

Use explicit `clojure.test` counters and a nonzero exit after the namespace compiles. Bound each JVM and verify no
orphan remains. Complete each RED → minimum GREEN → refactor before starting the next; never edit the protected test.

1. **Permanent public read boundary.** Reproduce the exact accepted compile RED. Add the closed query schema,
   tenant-scoped query, registered empty occurrence projection, and exact public wrapper—not a stub. Rerun unchanged;
   record the first genuine executed assertion RED and its exact counters.
2. **One valid occurrence, one atomic append.** Extend the existing reconcile command to select the exact completion
   by `:write-keys`, correlate its assigned value event by tick + public execution key + authored key, and hydrate that
   completion through full runtime context. Derive one occurrence and append it beside its attempt in one vector/CAS.
   Read the occurrence through the public query and prove exact ordered association IDs, content, and cardinality on
   the EvolverRun, SourcePass, and each ContainerExtractionAttempt projection.
3. **Exact canonical-v1 evidence.** Reuse one ORC canonical-bytes implementation, add standard-Base64 framing and
   lowercase SHA-256, and make the independent protected oracle pass for one occurrence. Do not call production code
   from the oracle or weaken exact bytes to a regex-only assertion.
4. **Authored order and value-equal identity.** Record all three fixture occurrences in `[0 1 2]` order. The first two
   have equal payload/hash but distinct stable occurrence IDs. The third remains distinct. Event order, public
   projection order, and rebuild order agree.
5. **Eligibility and invalid reason.** Make the missing-predicate occurrence durable with `false` and
   `:missing-predicate` while both valid pre-existing-to-pre-existing occurrences remain eligible. Then cover each of
   the other five deterministic invalidity reasons through focused public-interface additions without graph lookup.
6. **Same-command redelivery.** Redeliver the identical command UUID and prove empty events, one attempt, unchanged
   occurrences, and unchanged fact count. Then change stable facts under that UUID and prove conflict before mutation.
7. **Fresh-command exact replay.** Deliver a new command UUID at the same stable coordinate. Return the stored attempt
   and all occurrences with empty events and unchanged cardinality. In the file-backed case, withhold the exact output
   object recoverably during replay and prove no hydration occurs.
8. **Fresh-coordinate second attempt.** Execute a second real terminal child for the same pass/Container. Preserve six
   ordered occurrences with two attempt identities and no value grouping at intake.
9. **Pure rejection tracers.** In separate cycles prove outside-selection Container, proven-unknown trace, held real
   running trace, foreign-root terminal child, tenantless query, and foreign tenant all reject/reveal nothing while
   immediate event and all public projections remain byte-identical.
10. **Real LocalFileStore parity.** Run the same public path with configured local file value storage. Prove the exact
    descriptor, physical nonempty file, JDK hash/size parity, full-context hydration, copied domain evidence, and
    inline/file semantic equality. Retain the uniquely named local evidence directory for orchestrator inspection; do
    not clean it.
11. **Focused regressions.** Run the whole protected EV-9P1 namespace, then existing EV-7C attempt/retry/wave and EV-8
    draft/review/file-store tests. Root-cause every failure; do not narrow the generated contract.
12. **Proportionate gates.** Run Ontology and ORC bricks because this crosses Grain commands/projections and ORC value
    storage. Run `allium check specs`, `allium analyse specs`, `/weed` check mode, `git diff --check`, all frozen hashes,
    staging/status, and process hygiene. Compare diagnostics with `specs/COVERAGE.md`; the baseline is warning-bearing,
    not clean.

## Live QA the orchestrator will run

After the implementation freezes, the orchestrator—not the implementer—will independently:

- recheck every frozen behavioral hash, confirm no subagent changed `specs/*.allium` or the corrected generated
  contract after its re-frozen RED, and
  compare the implementation diff only with the production seams authorized here;
- rerun the exact accepted compile command first, then the unchanged protected namespace with explicit test/assertion
  counters and nonzero failure exit;
- drive the real published terminal Container child through
  `reconcile-container-extraction-attempt!`, read returned events and public
  `get-attributed-relationship-drafts`, and read the run, Source-pass, attempt, ORC tick, completion `:write-keys`,
  public execution-key-correlated assigned value event, and hydrated value evidence back;
- inspect one public append containing exactly one attempt plus three occurrences, assigned v3 event IDs, exact
  run/pass/attempt/trace tags, authored order, eligibility/reason, canonical payload/hash, and parseable ISO-8601 time;
- independently decode every canonical payload, hash the decoded bytes with JDK SHA-256, compare to the durable hash,
  and compare authored values with the protected independent canonical-v1 oracle;
- run the same proof using a real LocalFileStore, inspect the exact retained physical object and descriptor size/hash,
  then recoverably withhold only that object during fresh-command replay and prove copied facts return without
  rehydration;
- distinguish same-command redelivery from fresh-command exact-coordinate replay and a real second attempt; verify
  one/no-op, one/no-op-with-stored-facts, and two-attempt/six-occurrence cardinalities respectively;
- at first intake, exact replay, and second intake, resolve the public EvolverRun, SourcePass, and each
  ContainerExtractionAttempt association through the public raw projection; compare exact ordered IDs, complete
  occurrence content, cardinality, and per-attempt ownership spans;
- attack invalid Container, unknown trace, real held running trace, foreign-root trace, changed command identity facts,
  tenantless query and foreign tenant; freeze immediate pre/post events plus run/pass/attempt/occurrence projections and
  require byte identity on every rejection;
- rebuild projections from the real event log and compare semantic readback, then rerun EV-7C/EV-8 regression seams;
- run the Ontology and ORC brick gates, Allium check/analyse, `/weed` check mode, patch hygiene, hashes, staging/status,
  and exact-JVM hygiene;
- run fresh `/inspect-orc` with the repository extension: classify every divergence, audit all 12 obligations, and
  preserve `12 obligations, M covered, K uncovered` with a reason for each uncovered obligation.

There is no browser, network, model, or hardware dependency in EV-9P1. Its live ceiling is real published ORC
execution, real Grain v3 event assignment/CAS, asynchronous projection readback, and actual local file-backed value
storage plus physical-file inspection.

The orchestrator’s exact gate commands begin with:

```bash
clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.ontology.ev9p1-attributed-relationship-draft-intake-contract-test) (let [r (clojure.test/run-tests 'ai.obney.orc.ontology.ev9p1-attributed-relationship-draft-intake-contract-test)] (println :SUMMARY r) (shutdown-agents) (System/exit (if (zero? (+ (:fail r) (:error r))) 0 1)))"
clojure -M:poly test brick:ontology
clojure -M:poly test brick:orc-service
allium check specs
allium analyse specs
git diff --check
```

The first command is the durable inline plus retained-real-LocalFileStore proof. Inspection additionally locates the
unique `EV9P1-PROTECTED-LOCAL-FILE-STORE-*` directory printed/retained by the fixture, reads the exact output object,
and independently checks physical size and JDK SHA-256 against its durable descriptor. Do not delete that evidence.

## Generated fake disclosure

The protected contract deliberately uses deterministic code-node authors instead of an LLM, test-only latches for
public execution coordination, the public async Grain test context, and an injected real LocalFileStore capability.
Those are generated fixture seams, not production behavior. The latches must remain test-only; production sleeps,
locks, scheduler hooks, reflection, in-memory-only storage claims, fake file stores, mocked event appends, and private
projection calls are forbidden. Report every additional fake, injected capability, mock, stub, TODO, skeleton, skip,
or unverified external claim. A generated fixture does not reduce the obligation to drive the real public
command/event/projection/value-log path.

## Do NOT touch

- `specs/*.allium`; the root orchestrator is the only spec writer.
- `components/ontology/test/ai/obney/orc/ontology/ev9p1_attributed_relationship_draft_intake_contract_test.clj` or
  any generated/existing test. Never weaken, skip, delete, narrow, over-mock, replace, or edit it after RED.
- EV-9P PRD, grill dossier, issue, `CONTEXT.md`, ADRs, `specs/COVERAGE.md`, deterministic checklist, prototype source or
  evidence, and other build-loop documentation.
- EV-9P2 Attributed Model output/Candidate axiom input, EV-9P3 failure/recovery and bounds, EV-9P4 ledger, P-9P2
  frontier race, EV-9P5 frontier/EV-9A consumption, or their tests/handoffs.
- Relationship landing, reconcile semantics, endpoint resolution, current-graph scanning, accepted Concept landing,
  Model-spec acceptance, Candidate axioms, accepted Axioms, Producer catalogs, CQ evaluation, completion or
  unanswerability.
- A new Grain primitive, a second occurrence-writer command, a process-local lock, caller-authored payload/hash/ordinal
  or eligibility, bare event append, unscoped v3 read, private read-model exposure, or test-only production seam.
- Unrelated dirty-tree work. Do not stage, commit, push, deploy, clean, remove, revert, or delete anything—including
  retained prototype or LocalFileStore evidence.

## Report back

- List every changed file and why it was necessary; identify any concurrent drift before touching it.
- Give the exact accepted compile RED and every one-test-at-a-time RED/GREEN/refactor counter and command. Include
  harness missteps and root causes rather than smoothing them over.
- Name the public wrapper/query, existing reconcile command, automatic processor, event schema/type/tags, read-model
  names/versions, projection fields, canonical-bytes capability, CAS predicate changes, and replay return shape.
- Provide returned-value, assigned-event, run/pass/attempt/occurrence projection, ORC trace/write-key/public
  execution-key/value-log,
  projection-rebuild, inline-storage, and physical LocalFileStore evidence.
- Distinguish same-command idempotency, fresh-command exact-coordinate replay, changed command facts, and a fresh
  coordinate. Give exact event/projection cardinalities for each.
- Report all rejection anomaly categories/messages and byte-identical pre/post evidence for running, unknown, foreign,
  invalid-Container, tenantless, and cross-tenant probes.
- State that endpoint coincidence was never used, invalid Relationships never erased valid Concepts, no Relationship
  was landed, and no grouping happened at intake.
- Report every generated mock, fake, injected capability, stub, TODO, skeleton, skip, retained scratch path, orphan
  process, and unverified live/external claim.
- Report focused/broad command counters, Allium diagnostic counts against the characterized coverage baseline, `/weed`
  classifications, `git diff --check`, frozen hashes, staged diff, status, and process hygiene.
- Classify every divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Preserve the exact line `12 obligations, M covered, K uncovered`; name and justify every uncovered ID. Do not infer
  complete coverage from compilation or a narrower unit test.
- Explicitly confirm no subagent edited `specs/*.allium`, no generated test changed after RED, and EV-9P2 plus all
  downstream behavior remained untouched.
- Coverage line:
  `EV-9P1 — Attributed Relationship-draft intake: <implemented/partial/blocked>; 12 obligations, M covered, K uncovered; atomic public attempt + ordered raw projection + exact replay + LocalFileStore readback <yes/no>.`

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

Project binding: use `/inspect-orc` with the spec-integrated extension; independently rerun `allium check`,
`allium analyse`, and `/weed` check mode; audit the exact 12 obligations; preserve events-first writes, closed
authorized commands/queries, schema-valid events, tenant-scoped v3 reads, projections and returned values, and the
existing processor/composition seams. No stage/commit/deploy/cleanup.
