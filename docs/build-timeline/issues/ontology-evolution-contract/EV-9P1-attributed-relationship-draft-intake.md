# EV-9P1 — Attributed Relationship-draft intake

**Parent:** [EV-9P PRD](../../prd/ev9p-durable-producer-input-attribution.md)  
**Type:** AFK  
**Status:** implemented and independently inspected  
**Blocked by:** P-9P1

## What to build

Through the existing public terminal Container-attempt reconciliation, record every authored Relationship-draft
occurrence with exact run, Source-pass, selected Container, attempt, Execution trace, authored ordinal, bounded
canonical payload/hash, structural eligibility and deterministic invalidity reason. Preserve every successful attempt
and group nothing at this intake boundary. Exact replay returns the same attempt/facts without rehydration or append;
changed identity facts conflict. Provide authorized run-scoped raw readback.

## Acceptance criteria

- [x] A real terminal selected-Container child records valid, value-equal, and structurally invalid Relationship-draft
      occurrences in authored order with exact attempt provenance.
- [x] Invalid Relationship occurrences remain readable and ineligible without erasing valid Concept processing or
      converting mechanical extraction success into Execution failure.
- [x] Pre-existing-to-pre-existing endpoints remain valid authored occurrences; graph endpoint matching is never used
      to infer ownership.
- [x] Multiple successful attempts preserve every occurrence; exact replay appends nothing and changed replay fails
      before mutation.
- [x] Returned values, events, public projection, and ORC trace/value evidence agree under inline and file-backed
      storage.

## Public bridge

The run-scoped raw read follows the existing `get-concept-drafts` and `get-accepted-draft-contributions` convention:

```clojure
(get-attributed-relationship-drafts ctx run-id)
```

It dispatches the closed authorized query `:ontology/get-attributed-relationship-drafts` with `{:run-id run-id}` and
returns the complete ordered raw occurrence projection for that tenant-owned run. This freezes an implementation
boundary only; callers still cannot author occurrence payload, ordinal, eligibility, provenance, or failure outcome.

## Copied evidence encoding

`canonical-payload` is a versioned String, not implementation-dependent `pr-str` and not the raw file-store blob:

```text
base64:nippy-canonical-v1:<standard-Base64 canonical bytes>
```

Canonical-v1 recursively tags scalar/map/set/vector/list/sequential/map-entry/record shapes, canonicalizes children,
sorts unordered map entries and sets by their encoded canonical bytes, then Nippy-freezes that canonical value. This
is the semantic normalization already defined by public `orc/canonical-content-hash`; insertion order cannot change
it. `payload-hash` is `sha256:<lowercase-hex>` over the decoded canonical bytes and therefore equals
`orc/canonical-content-hash` of the authored Relationship map. Tests derive both expected values independently rather
than calling the production encoder. `recorded-at` is a present ISO-8601 Instant String. This exact v1 framing makes
encoding changes explicit instead of silently changing durable copied evidence.

## User stories covered

Stories 1–7 and the occurrence/provenance half of Story 8. EV-9P4 owns Story 8's execute-once grouping behavior.

## Spec obligations covered

Exactly **12** IDs:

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

## Handoff dependency

P-9P1, the scoped protected contract, the just-in-time handoff and the EV-9P1 implementation are accepted. Fresh
`/inspect-orc` proved the public command/event/projection/query path, exact replay without rehydration, ordered reverse
navigation, and real LocalFileStore parity. EV-9P2 may now be propagated from these landed public signatures; its
implementation handoff remains just-in-time after that protected RED is independently accepted.

## Do NOT touch

- Do not edit `specs/*.allium`, generated tests, Concept landing, Relationship landing, or EV-9A catalog behavior.
- Do not infer ownership from endpoints, call private canonicalizers from tests, append events directly, or use
  reflection/fallbacks.

## Report back

Report exact RED/GREEN counters, APIs/events/projections/traces, file-storage evidence, mocks/stubs/TODOs/skips,
missteps, divergence classifications, and `12 obligations, M covered, K uncovered`.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify returned values plus projections; no commit/stage/deploy/cleanup.
