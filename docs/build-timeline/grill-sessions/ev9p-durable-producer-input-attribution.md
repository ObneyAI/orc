# EV-9P Durable Producer-input attribution — grill dossier

## Scope

EV-9P supplies the durable, run-owned inputs required by EV-9A's graph-wide `reconcile-attributed-inputs` and
`apply-axioms` Producer recipes. It covers authored Relationship-draft occurrences, accepted Model-output ownership,
pre-grounding Candidate axiom occurrences, permanent intake failures, the canonical Producer input ledger and the
settled Producer-input frontier. It does not implement CQ interventions, Producer selection, Relationship landing,
Axiom grounding, or human review.

EV-9P is a prerequisite slice blocked by EV-3, EV-7C and EV-8. EV-9A is blocked only by EV-9P5 and may proceed as
soon as that frontier slice passes fresh independent inspection; it does not wait for EV-9PI.

## Verified mechanism (code-mapped)

- EV-7C already gives each successful selected-Container extraction attempt exact run, Source-pass, Container,
  child-Execution and terminal ownership. Its reconciliation hydrates `:concept-drafts` from the real value log, but
  the same child may author `:relationship-drafts` without any corresponding domain fact or run-owned projection.
- EV-8 accepted Concept contributions are already exact run-owned evidence. Each contribution joins a Concept draft,
  landed Concept and accepted Model-spec revision, and is readable through the public Evolution boundary.
- Relationship creation and readback are Ontology/endpoint scoped. They do not retain run, pass, attempt, Container or
  trace ownership. Matching endpoints to a contributed Concept would falsely attribute pre-existing or other-run
  Relationships that happen to touch the same URI.
- Model execution authors `:model-spec` and sibling `:candidate-axioms`. The accepted Model-spec revision persists, but
  Candidate axioms do not. The accepted Ontology Axiom projection is a downstream aggregate and loses rejected,
  unsupported and ungrounded candidates, authored ordering and Source-pass ownership.
- EV-9A's current implementation consequently passes empty accepted-contribution, relationship and Candidate-axiom
  inventories to the catalog policy. A durable public-interface inspection proves this is a real structural-superset
  defect rather than a test harness artifact.

## Ratified decisions

1. **Separate prerequisite.** EV-9P owns durable Producer-input attribution. EV-9A consumes its public ledger and does
   not recreate ownership, ordering or grouping.
2. **Relationship occurrence ownership.** Every authored Relationship-draft occurrence from a successful attributed
   extraction attempt is recorded with run, pass, Container, attempt, trace, authored ordinal, canonical payload and
   payload hash. Ownership never comes from graph endpoint matching.
3. **Relationship eligibility.** Structurally well-formed occurrences are eligible for reconcile input. Every malformed
   occurrence remains durable with a deterministic invalidity reason. It neither erases valid Concepts nor converts a
   mechanically successful extraction into an Execution failure.
4. **All successful attempts remain evidence.** Multiple successful attempts retain every authored occurrence. The
   ledger groups eligible entries by kind plus canonical payload value for one semantic execution while retaining all
   canonically ordered provenance references. Hash equality alone never groups distinct values. Ledger and frontier
   digests cover both payload and all references.
5. **Accepted Model output.** One Source pass owns at most one accepted Attributed Model output. It records the authored
   Model trace, deterministic acceptance trace, accepted carry-forward-reconciled/type-canonicalized Model-spec
   revision, exact output digest and time. A changed replay or competing accepted output conflicts; new modeling uses a
   new Source pass or corrective run.
6. **Candidate axiom input.** Every candidate map in a schema-valid accepted Model output becomes a durable
   pre-grounding Candidate axiom occurrence. Unknown/missing kind and later ungrounded, unsupported or rejected
   dispositions are semantic outcomes, not invalid transport. An empty candidate list is valid and truthfully supports
   the `no_durable_axiom_inputs` exclusion.
7. **Rejected Model proposals are not accepted inputs.** A proposal rejected by the Model-spec/carry-forward gate
   creates no Attributed Model output, revision or Candidate axiom inputs. Evaluation waits for accepted output or a
   durable failure/refusal; it cannot infer an empty Axiom input set.
8. **Server-owned intake.** The extraction reconciliation and dedicated accepted-Model-output reconciliation receive
   only stable scope and terminal Execution identities, hydrate immutable outputs themselves, and derive payloads,
   ordinals, revisions, provenance and hashes. Callers and Models never author these facts.
9. **Copied, bounded evidence.** Canonical payload plus hash is copied into the domain event and the ORC trace/reference
   is retained. Configurable per-occurrence and per-intake byte limits are measured after canonical encoding. Oversize
   input rejects the entire intake; there is no truncation or hash-only record.
   Relationship payloads use the versioned String
   `base64:nippy-canonical-v1:<standard-Base64 canonical bytes>`. Canonical-v1 is the established ORC semantic
   canonical form used by `canonical-content-hash`; `payload_hash` is SHA-256 over those decoded canonical bytes, not
   the raw persisted value blob or insertion-order-dependent printing. `recorded_at` is an ISO-8601 Instant String.
10. **Failure is not absence.** Transient storage unavailability appends nothing and is retryable. Proven corrupt
    immutable evidence, invalid outer output shape, or exceeded bounds creates one durable Producer-input
    intake failure with no partial occurrence facts. It blocks evaluation, successful completion and automatic
    unanswerability. Recovery requires valid new execution evidence and creates a separate causal recovery fact; it
    never mutates or deletes the failure. An absent external object is transient under the current bytes-or-absent
    FileStore contract; `immutable_evidence_missing` is reserved until a storage authority supplies durable deletion
    or tombstone evidence.
11. **Exact Model timing.** Model intake occurs after deterministic carry-forward and type canonicalization accept the
    Model output and before Extract starts. The authored trace identifies raw Candidate axioms; the acceptance trace
    identifies the deterministic accepted revision. The executable workflow therefore separates a terminal Model
    authoring child from a terminal deterministic acceptance child, reconciles and reads the accepted output through
    the public Ontology boundary, and only then delegates Extract. The existing combined Model→Extract parent trace is
    not either evidence identity because it becomes terminal only after Extract. Later extraction failure does not
    erase the accepted output.
12. **Endpoint independence.** An Attributed Relationship draft may join new-to-new, new-to-pre-existing or
    pre-existing-to-pre-existing Concepts. The focal reconcile behavior decides landed, redundant, conflicting or
    rejected disposition.
13. **One ledger, one settled frontier.** The run-owned Producer input ledger combines accepted Concept contributions,
    eligible/ineligible Attributed Relationship drafts and Candidate axiom inputs in canonical order. Question
    evaluation freezes its eligible semantic groups, all ineligible occurrence records and digest as one immutable
    Producer-input frontier.
14. **Causal settlement.** Evaluation cannot freeze a frontier while causally preceding accepted Model or successful
    extraction work remains terminal but unreconciled. Later work changes only a later evaluation. Replay returns the
    stored frontier/catalog without rehydrating output or invoking policy.
15. **Closure fence.** Automatic unanswerability rejects while relevant intake is unresolved or has a durable intake
    failure. An unresolved or failed intake is never translated into `no_attributed_inputs` or
    `no_durable_axiom_inputs`.
16. **Failure/recovery command ownership.** The existing Relationship and Model intake reconciliation commands own
    permanent-failure and recovery branches; there are no separate public commands that let callers record either
    fact. Each command derives the outcome from durable Execution evidence. Transient unavailability appends nothing,
    valid bounded evidence may atomically append intake plus an applicable recovery, and proven permanent failure
    appends one failure with no partial intake. Exact failure replay resolves before hydration; recovery requires a
    distinct verified valid Execution and remains a separate immutable fact.
17. **Failure/recovery readback.** `get-producer-input-intake-failures ctx run-id` is the single authorized run-scoped
    raw read. It returns full failure rows in Source-pass request order and causal intake order, with each failure
    containing its ordered full recovery rows. There is no mutable status field: an empty recovery vector is the exact
    unresolved state. EvolverRun and SourcePass retain ordered failure/recovery identities for navigation, avoiding
    two independently ordered public reads.
18. **Injected evidence limits.** The optional runtime capability
    `:ontology/producer-input-evidence-limits` supplies positive integer `:max-occurrence-bytes` and
    `:max-intake-bytes`, with intake greater than or equal to occurrence. Absent configuration uses the Allium defaults
    `262144` and `4194304`; invalid configuration returns an incorrect anomaly with zero mutation. Limits apply to
    canonical encoded evidence before first intake. Exact replay returns copied history before consulting current
    limits or external value storage.
19. **Immutable failure/recovery events.** Intake commands append only
    `:ontology/producer-input-intake-failure-recorded` and
    `:ontology/producer-input-intake-recovery-recorded`. Failure identity is the run/pass/intake-kind/failed-Execution
    coordinate; recovery identity is the failure/distinct-recovery-Execution coordinate. The versioned evidence digest
    covers server-derived provenance, the exact terminal value-source descriptor and output key, deterministic reason,
    available measured sizes and effective bounds. It excludes exception text, timestamps, event IDs, projection order
    and caller payloads. Missing/corrupt evidence uses descriptor plus reason. CAS accepts at most one recovery per
    failure, so competing valid recovery Executions converge on the first.
20. **Existing workflow and downstream settlement fences.** EV-9P3 adds no coordinator. The existing Model→Extract builder starts
    Extract only after exact accepted-output readback and absence of an unrecovered Model-input failure. Existing
    reconciliation resolves same-coordinate failure replay before hydration; only distinct verified valid Execution
    evidence can atomically recover and accept intake. EV-9P3 exposes the projection later consumed by Question
    evaluation, EV-9C closure and EV-11 completion; it invokes none of those downstream operations. EV-11 owns
    `CompleteEvolverRun.7/.8` and exercises them with EV-5B's real `evaluate-evolution-exit! ctx run-id` API.

## Ratified EV-9P2 public bridge

- `reconcile-accepted-model-output!` accepts only `pass-id`, `authored-execution-trace-id` and
  `acceptance-execution-trace-id` plus ordinary command metadata. The server derives run, Ontology, Source, the exact
  accepted Model-spec revision, Candidate occurrences, ordinals, payloads, hashes, digest and times.
- `get-attributed-model-outputs` accepts `ctx` and `run-id` and returns ordered Attributed Model output rows. Each row
  contains its ordered full Candidate axiom input rows. This uses the glossary terms directly and avoids two public
  reads whose ordering could skew.
- The accepted output digest is the semantic hash of a versioned composite containing the exact revision ID, the
  persisted accepted revision body and the ordered Candidate maps. Reasoning and timestamps are excluded.
- Exact replay is found by the stable run/pass/acceptance-trace coordinate before output hydration and returns the
  copied projection without appending. A different acceptance trace for the same pass conflicts even when values are
  equal.
- `attributed-model-extraction-workflow` is the supported public ORC builder for the causal stage. It returns an
  ordinary workflow definition with its own declared blackboard and the sequence Model-author delegate → authored
  trace capture → deterministic acceptance delegate → acceptance trace capture → accepted-output reconciliation →
  bounded authorized projection readback → condition → Extract delegate. The builder derives both child Execution
  identities from durable direct-child events; callers do not place them on the input blackboard. Before readback the
  tree cannot start an Extract child; after readback it may start exactly the configured real Extract delegate.

## Ratified EV-9P4 public bridge

- `(get-producer-input-ledger ctx run-id)` is the single authorized run-scoped ledger read. It composes accepted
  Concept-contribution and attributed-input projections with the exact tenant-scoped durable
  `:ontology/concept-created` fact resolved by contributed Concept ID. It never substitutes the current mutable
  Concept projection for creation semantics and adds no ledger event, stored projection/entity or navigation.
- Success returns exactly `run-id`, `version` = `producer-input-ledger-v1`, ordered `eligible-groups`, ordered
  `ineligible-occurrences`, and `digest`. Missing tenant or authorization is forbidden; unknown and wrong-tenant runs
  are not found.
- Kind order is accepted Concept, attributed Relationship, Candidate axiom. Total order is Source-pass coordinate,
  kind, kind-specific immutable provenance coordinate, then stable occurrence UUID. A semantic group occupies its
  earliest member's coordinate and retains every member reference in occurrence order.
- Eligible entries group by kind plus canonical payload value, not hash. Distinct values remain distinct even under a
  hash collision. Every invalid Relationship occurrence remains an isolated ineligible row with its reason.
- Optional context capability `:ontology/producer-input-ledger-semantic-hash-fn` has exact signature
  `(fn [canonical-payload-string] nonblank-hash-string)`. The argument is the exact already-derived public canonical
  payload String for one returned entry. Absence defaults to `orc/canonical-content-hash`; it is invoked only for the
  per-entry `semantic-payload-hash` after payload/group/order derivation.
- A configured non-function or nil/non-string/blank return is `::anom/incorrect`; a thrown invocation is
  `::anom/unavailable`. Neither returns a partial ledger. An injected constant collision changes returned entry hashes;
  the independent whole-ledger digest is recomputed from that exact collision-bearing body. Grouping, ordering,
  references, eligibility/reasons, upstream stored hashes, and facts remain unchanged.
- Accepted Concept canonical payload is exactly the immutable `concept-created` semantic values `uri`, `label`,
  `description`, `scope`, `broader`, `indicators`, `kind`, and `type`; it excludes IDs/provenance, minting revision,
  timestamps, and mutable `narrower`/`related` state. After contribution acceptance, later public Concept updates leave
  that entry's creation-time payload, hash, grouping, order and whole-ledger digest unchanged.
- The digest covers the exact canonical body `{run-id, version, eligible-groups, ineligible-occurrences}`, including
  every returned entry's `semantic-payload-hash`, and excludes only itself, timestamps, event IDs,
  projection/delivery order, and caller representations.

## Ratified EV-9P5 public bridge

The user selected **B — trace-bounded frontier**. The existing public P4 ledger remains a current, unbounded read.
Only P5's internal evaluation path constructs a causally bounded view.

- Keep the existing authorized operation:
  `(reconcile-competency-question-evaluation! ctx {:command/id UUID :run-id UUID :question-id UUID
  :execution-trace-id UUID})`. The stable evaluation UUID is derived from
  `competency-question-evaluation/<run>/<question>/<trace>`. Exact replay is resolved before every mutable read and
  returns the complete stored `{:run-id :question-id :evaluation-id :producer-input-frontier <map>
  :producer-catalog <map>}`. Missing or mismatched server-bound run, Question, trace, settlement or catalog facts
  conflict; callers author none of the frozen data.
- On the first-write branch, resolve exactly one terminal successful `:sheet/tree-tick-completed` event for the exact
  evaluation trace before reading settlement. Its Grain-generated UUIDv7 `:event/id` is the causal cutoff. Zero,
  duplicate or non-successful terminal completions conflict. Neither event timestamp nor trace UUID ordering defines
  the boundary.
- At the same point snapshot terminal fingerprint T: the ordered exact tenant-scoped
  `:sheet/tree-tick-completed` event rows for that trace, including each event ID and the required status/root-status
  fields. T must initially be the exact successful-cutoff singleton. This is separate from the Ontology A/B
  coordinate because ORC terminal rows are not members of that coordinate.
- `(get-producer-input-ledger ctx run-id)` remains the unchanged public current/unbounded P4 read. P5 introduces no
  public query or option. Its internal read-model seam is equivalent to
  `(get-producer-input-ledger ctx run-id {:causal-through-event-id cutoff})`. Because public projections deliberately
  strip event IDs, the bounded path reads provenance-aware event rows, then reuses the same canonical payload,
  semantic-hash, grouping and ordering logic as P4 rather than forking ledger semantics.
- A successful first reconciliation appends `:ontology/producer-input-frontier-recorded`. Its stable UUID is derived
  from `producer-input-frontier/<run>/<question>/<trace>`. Its tags are Ontology, Evolution run, Competency question,
  evaluation, Producer-input frontier, evaluation command and tick. Its closed body is exactly `:frontier-id`,
  `:run-id`, `:ontology-id`, `:question-id`, `:evaluation-trace-id`, `:eligible-groups`,
  `:ineligible-occurrences`, `:frontier-digest-version`, `:frontier-digest`, and `:frozen-at`.
  `:frontier-digest-version` is `producer-input-frontier-v1`; the digest covers exactly
  `{:version v :run-id run :question-id q :evaluation-trace-id trace :eligible-groups ledger-groups
  :ineligible-occurrences ledger-ineligible}`. The source ledger digest, timestamps, event IDs,
  projection/delivery order, the causal cutoff and all event IDs are excluded. The public frontier map uses the Allium
  run/trace names and omits technical Ontology identity and digest-version fields.
- Append order is evaluation, frontier, catalog, ordered Producers, ordered exclusions. The existing catalog event
  gains required `:input-frontier-id`; its projection embeds the full input frontier. Question detail exposes the
  frontier only beneath each evaluation and beneath that evaluation's catalog `input-frontier`. `get-evolver-run`
  owns declared run-level `:producer-input-frontiers` navigation. There is no new query and no top-level Question
  `:producer-input-frontiers` collection.
- Catalog input digest binds the run, Question, pinned policy identity/version, Evidence gap, frontier identity and
  digest, frozen Source-pass order, selected Containers, and the accepted EV-9P2 Model-spec revision identity for
  every pass. Catalog result digest covers the exact ordered Producer and exclusion rows.
- The policy input is the exact closed shape
  `{:policy-id :policy-version :run-id :question {:question-id :question :evidence-gap}
  :behavior {:behavior-id :behavior-version}
  :source-passes [{:pass-id :selected-containers :model-spec-revision-id}]
  :producer-input-frontier {:frontier-id :frontier-digest :eligible-groups :ineligible-occurrences}}`.
  Its output is exactly
  `{:candidates [{:producer-kind :scope :behavior-id :behavior-version :input-references}]
  :exclusions [{:producer-kind :scope :reason}]}`. Both the outer maps and every nested row are closed.
- v1 expands in order: `remodel-and-extract`, `extract-under-revision`, `reconcile-attributed-inputs`,
  `apply-axioms`. Settlement requires each pass's fixed nonempty selected-Container set and its accepted EV-9P2
  output's immutable governing revision before policy. Each settled pass therefore contributes one mandatory
  remodel-and-extract coordinate using the pass plus all selected Containers and one mandatory
  extract-under-revision coordinate per selected Container. An empty selection is an EV-7 refusal/settlement blocker;
  an absent governing revision is a P2/BeginExtract blocker. Neither is a reachable successful-catalog exclusion.
  Reconcile yields one graph-wide candidate only when eligible accepted-Concept or
  attributed-Relationship references exist, in frontier/group order, and otherwise yields `no-attributed-inputs`.
  Apply-axioms similarly consumes only Candidate-axiom references or yields `no-durable-axiom-inputs`. Ineligible
  Relationships remain frontier evidence and are neither candidates nor failures. Evidence kinds never cross-feed.
- The five owned rule failures retain exact meanings: `.14` complete structural superset, `.15` exact v1 expansion,
  `.16` unique coordinates, `.17` canonical catalog order, and `.18` no pre-existing stable evaluation on the
  first-write branch. `.14` through `.17` intentionally return the same `::anom/incorrect` with stable exact message
  `Producer catalog must be the complete canonical durable v1 snapshot`; no distinct public code or message reveals
  which semantic predicate failed. Each is isolated behaviorally with one policy invocation, valid closed shape,
  kinds, scopes and earlier guards, exactly one false predicate, an independent expected-coordinate/order/superset
  oracle, and zero append-vector mutation. `.14` removes one required reachable coordinate with every remaining row
  valid. `.15` collapses the per-selected-Container Extract coordinates into one otherwise-valid coordinate covering
  all selected Containers with complete pass/Container/revision references. `.16` duplicates one exact valid
  coordinate. `.17` retains the complete unique rows and changes only their order by reversal or swap. Exact replay
  is the separate evidence branch and must be checked first.
- Settlement enumerates every pre-cutoff started Source-pass/stage, selection, Model, attempt, draft, failure and
  recovery path. The bounded set requires completed Extract; a fixed non-empty selected-Container set for every
  pre-cutoff Source pass; every pre-cutoff Model author/acceptance pair terminal with exactly one accepted output or
  failure and every failure recovered before successful settlement; every pre-cutoff selected child terminal and reconciled to one attempt; every
  selected key succeeded; each successful attempt's exact draft count reconciled with one terminal
  accepted-contribution or quarantine admission per draft; atomic EV-9P1/EV-9P2 intake; and no unrecovered EV-9P3
  failure. Terminal-but-unreconciled pre-cutoff work blocks evaluation. Genuinely post-cutoff work is irrelevant and
  affects only a later evaluation.
- Coordinate A and B are ordered event-ID vectors over the exact tenant/run-tagged types, filtered to rows whose
  owning causal coordinate is at or before the cutoff:
  `:ontology/evolution-source-pass-created`, `:ontology/container-selection-recorded`,
  `:ontology/container-extraction-attempt-recorded`, `:ontology/evolution-stage-completed`,
  `:ontology/evolution-stage-failed`, `:ontology/optional-stage-degraded`, `:ontology/source-refused`,
  `:ontology/source-pass-systemic-malformation-failed`, `:ontology/execution-failure-recorded`,
  `:ontology/concept-draft-recorded`, `:ontology/draft-quarantined`,
  `:ontology/accepted-draft-contribution-recorded`, `:ontology/attributed-relationship-draft-recorded`,
  `:ontology/attributed-model-output-recorded`, `:ontology/candidate-axiom-input-recorded`,
  `:ontology/producer-input-intake-failure-recorded`,
  `:ontology/producer-input-intake-recovery-recorded`, and `:ontology/evolution-run-terminal`.
  `:ontology/concept-created` is excluded because it lands atomically with its accepted contribution.
- Trace-owned rows use the terminal completion of their owning causal trace: accepted Concept and attributed
  Relationship membership uses the attempt trace; Candidate-axiom membership uses the Model acceptance trace; intake
  failure uses its failed Execution; recovery uses its recovery Execution. Structural facts without a trace use their
  own event ID. Reconciliation delivered after B for a pre-cutoff trace is still cutoff-eligible and forces
  coordinate drift/CAS conflict, while genuinely post-cutoff work is excluded.
  The operation performs replay → unique successful cutoff → filtered A → bounded settlement projections and bounded
  internal ledger → filtered B → require A=B → policy → one append. CAS covers the cutoff-filtered coordinate union plus frontier/evaluation types and requires the coordinate still equals B,
  terminal fingerprint still equals T byte-for-byte, no existing stable evaluation/frontier, and the run still
  running. A duplicate or changed terminal row after policy conflicts even when B is unchanged. Drift is a typed conflict with zero mutation and
  no internal retry. Simultaneous callers converge through one winner, one conflict, then replay.
- Rejected alternatives remain rejected: no process/global lock or new Grain/ORC primitive; no coordinate read only
  after the composed ledger; no incomplete coordinate subset; no policy call before the second coordinate; no
  automatic spin/sleep/retry loop; no replay reread or policy reinvocation; no separate frontier command/query or
  mutable frontier projection assembled after catalog creation; no caller-authored frontier/catalog fields; and no
  `concept-created` coordinate that splits an atomic accepted contribution; and no successful P5 catalog that turns
  empty selection or missing governing revision into an exclusion instead of rejecting before policy.
- Also rejected: freezing the current unbounded P4 ledger, adding a public cutoff option/query, exposing or digesting
  the cutoff, ordering by timestamps or trace UUIDs, filtering late facts by their reconciliation event ID instead of
  their owning causal trace, or ignoring post-B delivery for a pre-cutoff trace.
- Also rejected: assuming the Ontology coordinate detects changes to ORC terminal rows, placing
  `:sheet/tree-tick-completed` into the Ontology coordinate, or checking the terminal singleton only before policy
  without revalidating its exact fingerprint in append CAS.
- EV-9C should later reuse this Causal-cutoff concept for evaluation-relative automatic closure. EV-11 is different:
  successful run completion evaluates current-run settlement and must remain current/unbounded rather than borrowing
  an earlier evaluation cutoff.

## EV-9P5 pre-implementation weed classification

- **Spec bug — corrected before propagation.** The first ratification incorrectly retained empty selection and missing
  governing revision as successful-catalog exclusions. The accepted settlement policy makes both pre-policy blockers,
  so `/tend` removed those enum members and branches while preserving the P5 IDs and plan size.
- **Aspirational design — frontier write/read bridge.** The spec and ratified docs require the new immutable frontier
  event, projection embedding, full replay result, unique successful terminal cutoff, provenance-aware bounded ledger,
  exact terminal-fingerprint CAS, cutoff-filtered settlement/coordinate sandwich and frontier-bound catalog digests. Current production has none of
  those frontier event/schema/projection/bounded-read fields and returns only run, Question and evaluation IDs on replay.
- **Aspirational design — policy membership.** Current production invokes the policy with empty
  accepted-contribution, Relationship and Candidate inventories and expands only the older pass/revision catalog.
  Its public exclusion schema still permits empty-selection and missing-revision reasons, while the evaluation command
  does not enforce those two required settlement predicates before policy. It therefore cannot implement the settled,
  frozen, kind-correct v1 membership yet.
- **Intentional gap — Allium abstraction versus Grain mechanics.** Allium specifies the observable settled immutable
  frontier, catalog and replay behavior. The companion ratified bridge, rather than new Allium obligation IDs, fixes
  the exact event keyword, tag/body schema, event-coordinate set, append order and CAS mechanics needed to translate
  that behavior into Grain.

After that correction, the remaining gaps are expected genuine RED targets for scoped propagation, not unresolved
spec bugs and not accepted implementation. No production or protected test was changed during ratification.

## Canonical order

- Ledger kinds sort accepted Concept, attributed Relationship, then Candidate axiom.
- The total order is Source-pass request coordinate, kind, kind-specific immutable provenance coordinate, then stable
  occurrence UUID. Relationship coordinates retain selected-Container/attempt/authored ordinal; Candidate coordinates
  retain accepted Model-output/authored ordinal; accepted Concept coordinates retain their immutable contribution
  provenance.
- Semantic groups use the earliest coordinate of any member. Equal kind-and-payload groups preserve every member
  reference in occurrence order; hash equality alone never establishes grouping.
- Ledger digest version `producer-input-ledger-v1` covers the exact canonical body `{run-id, version,
  eligible-groups, ineligible-occurrences}`. The digest itself, timestamps, event IDs, projection/delivery order and
  caller-supplied representations never participate.

## Failure and race scenarios

- Exact Container-attempt replay returns the same copied facts, appends nothing and never rehydrates output. Its stable
  run/pass/Container/Execution coordinate is the complete immutable replay identity; changed identity facts conflict.
  Mutation of external bytes behind an already accepted immutable descriptor is storage corruption, not a changed
  replay request. Before first intake, corruption records the bounded permanent failure; after accepted domain copies
  exist, replay intentionally treats those copies as authoritative.
- Competing accepted Model outputs for one Source pass converge on the first accepted output; the loser cannot append
  candidate facts.
- A transient file/value-store read fault leaves no domain fact. A subsequently successful retry produces the same
  identities as an uninterrupted intake.
- Proven corrupt immutable output creates one intake failure. Re-delivery is idempotent; repaired bytes under the same
  immutable reference are corruption, not recovery. A valid later Execution records a distinct recovery fact, after
  which work may proceed while the original failure remains readable. An absent external object remains transient
  until an authoritative storage tombstone/deletion fact exists; current LocalFileStore/S3 reads do not supply one.
- Oversize at any occurrence makes the whole corresponding intake fail, with zero partial occurrence facts.
- Evaluation racing intake either freezes the fully settled frontier after intake wins or rejects before catalog facts
  land. It never freezes a partial or empty substitute.
- Two value-equal Relationship or Candidate-axiom occurrences execute once semantically but both remain in provenance;
  delivery order cannot change their group identity or digest.

## P-9P1 captured mechanism result

The local throwaway prototype at
`development/prototypes/p9p1_atomic_intake_PROTOTYPE_WIPE_ME/` was run and independently inspected through real
in-memory and SQLite event stores plus actual local file-backed ORC value storage. Its normalized transcript reproduced
three times; the independently checked semantic transcript SHA-256 is
`aebaa385d2d8cef026c76ac453cd9bd2e8aac969b03d07894275a71bf0f86484`.

- Existing tenant-scoped Grain vector append plus CAS is sufficient: one attempt and all occurrences, or one permanent
  failure, land atomically. Synchronized SQLite delivery produced one winner, one conflict, and exact replay on retry.
- EV-9P1 must call `orc/value-log-resolve-writes` with the full runtime context, tenant, exact child trace and exact
  output-owning terminal node completion. A bare event-store context failed against file storage as required.
- Transient hydration failure appended nothing and later retry succeeded. Pre-intake corruption and both evidence-bound
  overflows each appended one failure and no partial evidence.
- No new Grain or ORC primitive is required. The formal Allium replay rule already resolves the byte-mutation nuance,
  so this capture clarifies companion prose without tending observable behavior.
- This is mechanism evidence only: `0 obligations`; HTTP adapter authorization, nonlocal object stores, production
  canonical encoding, new-Execution recovery, eligibility and semantic grouping remain for generated contracts.

The prototype source and retained scratch evidence remain local pending the EV-9P1 propagation/handoff transition;
no cleanup, stage, commit or deploy has been performed.

## P-9P2 independently inspected mechanism result

The now-deleted throwaway prototype historically located at
`development/prototypes/p9p2_settled_frontier_PROTOTYPE_WIPE_ME/` exercised the real accepted P2/P3/P4 public
commands, terminal ORC evidence, Grain event store and projections. Three cold one-command runs produced the same
normalized transcript SHA-256:
`ee75cee44edf011aeba9ae658d3dc8f36c1fe8b66921c624dd5bcc29af25f675`.

- Existing Grain v3 vector append/CAS is sufficient; no new Grain primitive, behavior-tree node or lock is needed.
- Exact evaluation replay must resolve its stored frontier before settlement, ledger, external-value or policy reads.
- Because `get-producer-input-ledger` composes several projections, a single coordinate read after it is unsafe. An
  input may land between those reads and appear in the later coordinate while remaining absent from part of the
  composed ledger.
- The proved seam reads the immutable tenant/run-tagged settlement-and-ledger event coordinate before and after all
  settlement projections and the composed ledger. A mismatch rejects before policy. Only a matching snapshot enters
  policy and one vector append whose Grain CAS requires the coordinate still to match and no existing frontier for
  that exact evaluation.
- The genuine in-query schedule latched the ratified public
  `:ontology/producer-input-ledger-semantic-hash-fn` inside `get-producer-input-ledger`, then reconciled a real
  terminal Relationship intake through the public P1 path while the query was blocked. The query returned a coherent
  but stale three-Candidate ledger; the current ledger had six groups, adding one accepted Concept and two attributed
  Relationships. Before/after coordinates and ledger digests differed, so evaluation rejected before policy with
  zero frontier. This did not witness a torn mixed-prefix ledger; the sandwich rejects both the witnessed stale read
  and any possible cross-projection tear. A separately labelled intake after the second coordinate read lost append
  CAS with zero frontier.
- Evaluation-first and a partly accepted two-pass run rejected. Intake-first froze the exact ledger. Permanent
  failure-first rejected; distinct valid-Execution recovery preserved the failure, added one recovery and reopened
  freezing. Simultaneous same-coordinate evaluation produced one winner and one conflict; redelivery returned the
  stored result with zero additional ledger or policy calls.
- One invocation performs one bounded attempt and returns typed conflict for ordinary redelivery; there is no
  internal sleep, spin or retry loop.
- CAS is the safety net, not the settlement definition. EV-9P5 must additionally reject every causally preceding
  unreconciled Model, selected Container/attempt, Relationship, accepted Concept or producer-stage path and every
  failure with no recovery. The prototype's portable predicate covered only Model settlement so it could expose both
  CAS race windows.
- This prototype proved the coordinate-sandwich/CAS mechanism against the current unbounded public P4 ledger. It did
  not choose or prove the later trace cutoff. The user subsequently selected B: production retains the sandwich but
  filters A/B/CAS through the evaluation trace's unique successful terminal event ID and uses an internal
  provenance-aware bounded ledger helper; the public P4 read stays unchanged.

The historical source hashes, verified immediately before deletion, are README
`995bb5dd05a9c79385d95323cb2ea2606535228eecb81d17699e2aae4c730781`, evidence
`6fb320a42bed80ec9a8f82ba34802e7a4565a635a24c415d6c74f145197c320d`, logic
`107f189d403de5de08aa7a2a277cc3fa505feff5f3309a390f3b08b2526cc74b`, and driver
`711a1eca1e7a2cf697b81817f74a63ea877f564e4506b29acff27ebd9dae3fc4`. The evidence report records the harness
missteps—including replacement of the original post-query latch that had been inaccurately labelled “during
read”—and exact fixture controls. The prototype owns `0 obligations`; it uses accepted authoring helpers and a
real in-memory Grain store, while deliberately stopping the same two automatic reconciliation processors that P4's
protected manual-reconciliation contract stops to make each latch schedule observable. No file-store, PostgreSQL,
provider, HTTP adapter or production frontier implementation was exercised.

Fresh `/inspect-orc` independently reproduced and adversarially accepted this result. The exact wipe-me directory was
then deleted under the issue's explicit criterion; the deletion is not recoverable from Git because the prototype was
untracked, while this dossier, the PRD and the issue retain the result, limitations, missteps, transcript hash and
historical source hashes. This historical result opens P-9P3; it does not open EV-9P5 propagation because the B
cutoff/fingerprint mechanism remains unproved. The P5 handoff remains unwritten.

## P-9P3 trace-bounded mechanism gate

The user ratified B, but the P-9P2 prototype used the current unbounded ledger and did not exercise cutoff-relative
ownership or exact terminal-fingerprint CAS. P-9P3 is therefore a distinct throwaway logic prototype, not a
reinterpretation of historical evidence.

**Independently accepted 5/5:** the historical prototype proved the proposed mechanism on real Grain v3 in-memory and
SQLite stores with normalized transcript SHA-256
`d0a7cf39956e3793fdd4d3049645950e63aa006babd8c9d077f58edd4b894bee` across three isolated JVMs. The repaired
measurement joins raw Concepts/Relationships through attempt lineage and Candidates through Model-output lineage to
the owning execution terminal before using the production P4 composer inside the same `evaluate-once!` attempt. A real
pre-cutoff extraction reconciled during that ledger read drifts B and rejects before policy; a genuinely post-cutoff
extraction reconciled during it leaves A=B, invokes policy once and changes only current P4. CAS derives B and T only
from its atomic event snapshot; separate trace-owned B-only and terminal-only post-policy adversaries conflict with
zero results. The union/reducer enumerates all 18 ratified coordinate families; prototype mirrors exercise every label
with synthetic pre-cutoff owner IDs but are not production-command coverage. Separate actual schema-valid
Source-refused and Container-selection rows prove authoritative evolution-run tags, exact pre-cutoff inclusion,
cross-run and cross-tenant exclusion, and correct after-cutoff structural exclusion with B/T stable. Every successful
schedule mutation records its normalized resulting state. Its public
witness uses real P1 reconciliation, P2 Model intake, P3 failure readback and P4 current-ledger reads. The mechanism
schedules cover both cutoff sides, late delivery, unresolved work, B-stable/T-changed CAS loss and replay/concurrency.
LMDB is a cache rather than a v3 event store in this checkout; PostgreSQL v3 is absent from the resolved classpath.
Fresh `/inspect-orc` independently reproduced and adversarially accepted the result. The verified untracked wipe-me
source was then deleted and is not recoverable from Git. README, evidence, transcript, logic and driver hashes are
retained in the P-9P3 issue alongside the adapter limitations and twelve harness missteps. EV-9P5 is ready for scoped
propagation; its handoff remains unwritten until the resulting genuine RED is independently accepted.

The accepted gate proved these schedule distinctions through real Grain v3 interfaces: post-cutoff work landing
during the read was visible to public P4 but excluded without changing bounded A/B; reconciliation delivered during
the read for a pre-cutoff terminal Execution changed bounded B and rejected before policy; unresolved pre-cutoff work
blocked; a pre-cutoff failure with only post-cutoff recovery remained unresolved while pre-cutoff recovery settled;
and a duplicate/changed evaluation terminal row after policy lost fingerprint CAS despite unchanged Ontology B. It
also proved exact replay and concurrent win/conflict convergence, and compared UUIDv7 cutoff behavior on in-memory
and SQLite. LMDB/PostgreSQL paths were reported unavailable, never inferred green.

The one-command normalized transcript, adapter matrix, hashes, all harness missteps and every mock/stub/TODO/skip were
captured and independently inspected before deletion. The prototype owns `0 obligations`; it changed no production,
protected test, Allium spec or handoff. DET-E2E-169 remains unchecked and global coverage remains
`84 obligations, 71 covered, 13 uncovered`.

## Reconstructed harness history and explicit inventory

Provenance: this exact twelve-item set was reconstructed from retained agent context that included the deleted
`EVIDENCE.md` harness-missteps section verbatim. The untracked prototype itself remains deleted and is not recoverable
from Git; no detail below is inferred or invented.

1. The first invocation put `-Sdeps` after `-M:dev:test`; that CLI treated it as a filename and loaded no prototype.
2. The first code load found one unmatched CAS map delimiter, so no schedule ran.
3. The first schedule assumed `->event` already carried an ID. Grain v3 assigns UUIDv7/timestamp atomically during
   append, so the comparator received nil. The harness was corrected to read back the committed row and could not use
   a caller-supplied cutoff ID.
4. The first three otherwise-green process runs had byte-different raw stdout because of third-party Hikari logging
   and nondeterministic two-key `frequencies` print order. The evidence boundary became the final EDN line and outcomes
   became a sorted map; schedule behavior and assertions were unchanged.
5. The first Allium verification added unsupported `--format json` arguments. The CLI treated both tokens as paths,
   returned its ordinary baseline plus two file errors, and could not be cited. Verification was rerun with the
   documented `allium check specs` command and parsed from its native JSON stream.
6. Independent inspection rejected the first capture because its bounded “ledger” was only a coordinate/event-ID
   view and did not prove cutoff-relative eligible/ineligible membership through P4 canonical grouping and hashing.
   The repair used provenance-first raw-occurrence filtering followed by the production P4 composer; the obsolete
   transcript and claims were discarded.
7. The next repair still chose the last event containing an occurrence reference. Inspection rejected that shortcut:
   intake/reconciliation append IDs are not causal owners. The harness instead joined raw occurrence lineage to the
   owning attempt/acceptance execution and then its unique terminal completion event.
8. The first late-reconciliation witness used fixture keys absent from the protected fixture map, so execution failed
   before producing drafts. It was corrected to use the fixture's real `:first-alpha-2` and `:second-alpha` cases and
   distinct selected Containers; the failed run was not cited.
9. Inspection found that the causal public witness and CAS attempt were separate executions. The runner then injected
   the real public coordinate, bounded-settlement and P4-composed bounded-ledger capabilities into `evaluate-once!`,
   so both public races occurred during that attempt's ledger read and its counters/results were recorded.
10. Inspection found that the public CAS coordinate callback re-read projections/store state inside the predicate
    instead of reducing its atomic snapshot. The predicate was changed to accept a pure snapshot reducer; a B-only
    post-policy adversary proved coordinate mismatch with T unchanged, and non-conflict append anomalies stopped being
    classified as winners.
11. Inspection found that the atomic selector/reducer named only ledger-producing event families. It was expanded to
    every ratified coordinate type and ownership rule. Exact production setup was infeasible for several families in
    the throwaway boundary, so the adversarial table used schema-valid prototype mirror facts labelled by family and
    reported that limitation instead of claiming every production command ran.
12. A requested structural post-policy regression initially implied B drift, contradicting ratified
    structural-own-event cutoff semantics because an event appended after cutoff is ineligible. The corrected
    production-row oracle included exact pre-cutoff IDs, rejected cross-run tag/body spoofing, and proved a real
    after-cutoff append left B/T stable. Trace-owned pre-cutoff work reconciled after policy
    remained the actual B-only conflict.

Explicit inventory retained from the accepted evidence:

- Mocks, stubs, TODOs and skipped runnable adapters: **none**.
- Prototype-only event schemas and append functions were the intentional deterministic measurement boundary.
  Occurrence facts named owner, eligibility, kind, canonical payload, reference and provenance coordinate; filtering
  happened before the real P4 group/entry/hash helpers. They were not production P5 commands or durable coverage.
- The 18-row `:p9p3/ratified-coordinate-fact` mirror used synthetic pre-cutoff owner IDs while CAS selection also
  included the exact production event keywords. It proved selector/reducer sensitivity per family, not every
  production schema/command or post-policy eligibility. Real P1/P2/P4 fixtures covered attempt, Concept, Relationship,
  Model-output and Candidate lineage; actual Source-refused and Container-selection rows covered structural-own-ID
  cutoff and run/tenant isolation.
- The P3 witness read the real empty failure projection. Cutoff-relative failure/recovery timing used prototype facts
  because the P5 provenance-aware helper did not yet exist; production correctness remained assigned to EV-9P5 RED.
- The full public P1–P4 race used the real asynchronous in-memory ORC harness. SQLite parity was proved separately at
  the Grain mechanism boundary; the prototype never claimed the full ORC fixture ran on SQLite.
- LMDB was unavailable as a v3 event-store adapter because this checkout exposed it only as KV/read-model cache.
  PostgreSQL v3 was absent from the resolved project classpath and had no configured scratch connection. Neither was
  reported green or counted as a skipped runnable adapter.
- The prototype owned **0 obligations, 0 covered, 0 uncovered**. The eight EV-9P5 obligations remained uncovered;
  DET-E2E-169 remained unchecked. It changed no production file, protected test, Allium spec, P5 handoff, dependency
  manifest, staged file, commit or deployment. The exact wipe-me directory was deleted only after 5/5 acceptance.


## Spec impact

The Ontology specification gains three observable input facts (Attributed Relationship draft, Attributed Model output,
Candidate axiom input), one durable Producer-input intake failure, and one immutable Producer-input frontier. Existing
Container-attempt reconciliation gains atomic Relationship-draft attribution. Accepted Model output gains a dedicated
server-owned reconciliation and exact replay path. Question evaluation gains settled-frontier and intake-failure
guards, the Producer catalog binds its exact frontier, and EV-9C's real automatic-close operation consumes the
authoritative intake-failure projection.

The delivery story should introduce EV-9P before EV-9A. `/to-issues` must track all 84 Allium IDs introduced by the
delta, assign 79 to EV-9P1 through EV-9P5, the two automatic-close guards to EV-9C, the two completion guards to
EV-11 and the compound intake/frontier/completion invariant to EV-9PI, mark EV-9P blocked by
EV-3/EV-7C/EV-8, and mark EV-9A blocked only by EV-9P5. Its standing whole-spec integration slice must reconcile both
raw occurrence readback and catalog-frontier consumption through public projections and wait for EV-9C's real close
operation plus EV-11's real public completion operation.

Historical post-tend, pre-EV-9P5 verification:

- `allium plan specs/ontology.allium`: 927 obligations / 927 unique. The exact current-plan difference from the
  standing 843-ID EV-14 ledger is 84 EV-9P-introduced obligations; `/to-issues` must preserve that exact set rather than infer it
  from headline plan-size arithmetic.
- Ontology `check` and `analyse`: 94 diagnostics = 89 information + 5 warnings, zero errors/findings.
- All-spec `check` and `analyse`: 168 diagnostics = 135 information + 33 warnings, zero errors/findings.
- The nine-diagnostic delta is informational `field.unused` output for the newly exposed run/pass/attempt ledger
  relationships. It is expected aspirational readback state, not a clean-check claim or implementation coverage.
- Pre-EV-9P5 implementation coverage was `84 obligations, 71 covered, 13 uncovered`. EV-9P1 through EV-9P5 own 79
  of the introduced IDs; EV-9C owns `rule-failure.CloseUnanswerableQuestion.11/.12`, EV-11 owns
  `rule-failure.CompleteEvolverRun.7/.8`, and EV-9PI owns
  `invariant.ProducerInputIntakeIsAtomicAndFailureIsNotAbsence` while re-verifying all 84 after both downstream owners
  land.
- EV-9P4's exact four ledger obligations, P-9P2's historical real-ledger race result and P-9P3's trace-bounded cutoff
  and terminal-fingerprint mechanism were independently accepted. At that checkpoint EV-9P5 was ready for scoped
  propagation and its handoff still waited for an independently inspected genuine RED.

## Historical first public RED after tend

Publish one canonical run with a real accepted Model output containing two Candidate axiom occurrences and one selected
Container child containing two value-equal valid Relationship-draft occurrences plus one structurally invalid
occurrence. Drive only the public server-owned intake operations. Public readback must prove one Attributed Model
output, two ordered Candidate axiom inputs, three ordered Relationship occurrences, one eligible Relationship semantic
group with two provenance references, one ineligible occurrence with its reason, exact accepted Concept contributions,
and one stable ledger digest. Then update a contributed Concept's mutable semantic fields through the public boundary;
the ledger's accepted-Concept creation payload, hash, grouping, order and digest must remain byte-identical. Replay
must append nothing. A simultaneous Question evaluation must either read that complete settled frontier or reject
with zero catalog facts.

That was the original post-tend RED target, not the current implementation state. EV-9P1 and EV-9P2 now provide the
accepted Relationship and Model/Candidate input facts, EV-9P3 provides accepted failure/recovery evidence and fences,
and EV-9P4 provides the independently accepted canonical ledger query. At that historical checkpoint the
settled-frontier/evaluation race had an independently accepted coordination result and EV-9P5 was next,
and EV-9C, EV-11 and EV-9PI retain their separately owned close, completion and whole-path obligations.

## EV-9P5 accepted delivery

Fresh `/inspect-orc` accepted EV-9P5 at commands SHA-256
`25573ade5b5593cf773bf316db4b80f95267627707419c61f65abbee6404527f`. The re-ratified protected contract passed
inside `27 tests / 1,005 assertions` twice; the independent zero-role and post-cutoff-attempt guards passed `2/79`
twice; P1–P4 passed `4/1,389`. `/weed` reports `8 obligations, 8 covered, 0 uncovered`; coverage is now
`84 obligations, 79 covered, 5 uncovered`, and DET-E2E-169 is closed. EV-9A is unblocked for regeneration from this
real frontier API. Its old fixture is stale and must not be patched or used to pre-write the handoff.

## Open questions

The generic unbounded coordination question has an independently accepted P-9P2 answer: replay-first, a before/after
event-coordinate sandwich around the composed current ledger, then one vector append under CAS for that unchanged
coordinate. The distinct trace-bounded P-9P3 refinement is independently accepted 5/5. The subsequent settlement-policy
review found one specification bug before propagation: empty selection and missing
governing revision had been modeled as successful-catalog exclusions even though both must block before policy.
`/tend` removed those dead exclusions while preserving the exact P5 obligations and coordination contract. The user
also resolved frontier extent by selecting B, the trace-bounded cutoff described above. No behavioral choice remains
unresolved; P-9P3 has independently accepted evidence for cutoff-relative ownership, adapter ordering parity and
terminal-fingerprint CAS. EV-9P5 subsequently passed propagation, implementation and independent inspection; EV-9A is
the next scoped regeneration, with its handoff deferred until its new genuine RED is independently inspected.
