# PRD — durable Producer-input attribution

**Status:** local and ratified; EV-9P1 through EV-9P5 and historical P-9P2/P-9P3 are independently accepted;
EV-9A is unblocked for scoped regeneration from P5's real frontier API.

**Source of truth:** `specs/ontology.allium`, especially `EvolutionExecutionEvidence`,
`AttributedRelationshipDraft`, `AttributedModelOutput`, `CandidateAxiomInput`, `ProducerInputIntakeFailure`,
`ProducerInputIntakeRecovery`, `ProducerInputLedgerEntry`, `ProducerInputFrontier`, `RecordAcceptedAttributedModelOutput`,
`EvaluateCompetencyQuestion`, and the Producer-input invariants. Rationale lives in component ADR 0012; terminology
lives in `CONTEXT.md`; verified mechanisms and rejected alternatives live in the EV-9P grill dossier.

## Problem Statement

The run-owned Competency-question catalog can prove exact Source passes, selected Containers, Model-spec revisions and
accepted Concept contributions, but it cannot truthfully enumerate the graph-wide inputs for reconciliation or Axiom
work. Relationship drafts exist only in ORC output values. Landed Relationships are Ontology-wide and contain no run,
Source-pass, Container, attempt or trace ownership. Candidate axioms are authored beside a Model-spec but disappear
before durable domain readback; accepted Axioms are a downstream aggregate that omits rejected, unsupported and
ungrounded candidates.

Consequently, EV-9A currently supplies empty Relationship and Candidate-axiom inventories to the Producer policy. A
catalog may exclude executable work as if no durable input existed, turning missing attribution into false evidence
of absence and eventually false evidence of unanswerability. Inferring ownership from graph endpoints or accepted
Axioms would be worse: it could capture unrelated pre-existing or other-run facts.

## Solution

Add a durable, typed, run-owned Producer-input attribution boundary before catalog evaluation. A successful attributed
Container attempt records every authored Relationship-draft occurrence with exact attempt provenance and structural
eligibility. One accepted Attributed Model output per Source pass joins the authored Model trace, deterministic
acceptance trace and accepted Model-spec revision, and owns every pre-grounding Candidate axiom occurrence.

Both intake paths read immutable ORC evidence themselves, copy bounded canonical payloads and hashes atomically, and
surface permanent failures without treating them as empty input. Valid later Execution evidence creates a separate
recovery fact while preserving the failure. A canonical Producer input ledger combines these facts with accepted
Concept contributions, groups value-equal eligible inputs without losing provenance, and freezes one settled
Producer-input frontier for each Question evaluation. Evaluation, successful completion and automatic
unanswerability fail closed while causally preceding intake is unresolved or unrecovered.

## User Stories

1. As an operator, I want each Relationship draft tied to its exact Evolution run so that I can distinguish this run's
   evidence from the current Ontology graph.
2. As an operator, I want each Relationship draft tied to its Source pass, selected Container, extraction attempt and
   Execution trace so that its causal origin is directly readable.
3. As an operator, I want authored ordinal and canonical payload retained so that equal-looking occurrences remain
   distinct historical evidence.
4. As an operator, I want malformed Relationship occurrences retained with deterministic reasons so that invalid data
   never disappears silently.
5. As an operator, I want malformed Relationship occurrences excluded from focal reconcile input so that invalid
   transport cannot reach graph mutation.
6. As an operator, I want valid Concepts from the same extraction preserved when a Relationship occurrence is invalid
   so that edge defects do not erase unrelated node evidence.
7. As an operator, I want all successful attempts retained so that retries do not rewrite extraction history.
8. As an operator, I want value-equal Relationship payloads executed once with every provenance reference retained so
   that deduplication does not destroy evidence.
9. As an operator, I want one accepted Attributed Model output per Source pass so that Candidate-axiom ownership is
   unambiguous.
10. As an operator, I want the authored Model trace distinguished from the deterministic acceptance trace so that raw
    proposal evidence and accepted revision evidence are not conflated.
11. As an operator, I want the accepted Model-spec revision joined directly to the Attributed Model output so that a
    later current revision cannot replace causal provenance.
12. As an operator, I want every pre-grounding Candidate axiom occurrence retained so that later disposition remains
    auditable.
13. As an operator, I want unsupported, ungrounded and rejected Candidate axioms retained as inputs so that downstream
    rejection is not mistaken for absence.
14. As an operator, I want an honestly empty Candidate-axiom list represented so that `no_durable_axiom_inputs` is
    evidence-backed.
15. As an operator, I want rejected Model proposals to create no accepted input facts so that failed proposals cannot
    seed Producer work.
16. As an operator, I want Extract to wait for durable accepted Model-output readback so that Candidate-axiom history
    cannot arrive after extraction work.
17. As an operator, I want later extraction failure to preserve the accepted Model output so that downstream failure
    does not rewrite earlier evidence.
18. As an operator, I want callers to supply only stable scope and Execution identities so that payloads, ordinals,
    hashes and revisions remain server-derived.
19. As an operator, I want canonical payloads copied into domain evidence so that projection rebuild does not depend on
    an external value store remaining available.
20. As an operator, I want per-occurrence and per-intake byte bounds so that one Model or extraction output cannot
    create unbounded durable events.
21. As an operator, I want oversized intake rejected atomically so that no truncated or partial evidence looks valid.
22. As an operator, I want transient storage unavailability to append nothing so that an ordinary retry is safe.
23. As an operator, I want authoritatively proven missing or corrupt immutable evidence recorded durably so that it
    cannot masquerade as empty input; a bytes-or-absent external read alone remains transient rather than being
    promoted to permanent domain truth.
24. As an operator, I want invalid outer output envelopes recorded as intake failures so that malformed transport is
    distinguishable from a semantic invalidity inside a valid occurrence.
25. As an operator, I want exact failure replay to return the existing fact without appending so that processor
    redelivery is safe.
26. As an operator, I want changed evidence under the same identity to conflict so that immutable history cannot be
    silently repaired.
27. As an operator, I want recovery to require a valid new Execution so that new evidence, not mutation, reopens work.
28. As an operator, I want recovery recorded separately from failure so that the original forensic evidence remains
    readable.
29. As an operator, I want one canonical Producer input ledger per run so that catalog policy does not reconstruct
    ownership independently.
30. As an operator, I want accepted Concepts, eligible Relationship drafts and Candidate axiom inputs represented as
    typed ledger entries so that recipes consume the right evidence kind.
31. As an operator, I want every ineligible occurrence and reason in the ledger so that omission cannot be confused
    with nonexistence.
32. As an operator, I want canonical pass/Container/attempt/ordinal ordering so that replay and replica delivery order
    cannot change identity or digest.
33. As an operator, I want semantic groups ordered by earliest provenance coordinate so that grouped inputs remain
    deterministic.
34. As an operator, I want Question evaluation to freeze one settled Producer-input frontier so that its catalog has
    an immutable completeness boundary.
35. As an operator, I want terminal-but-unreconciled preceding work to block evaluation so that a partial frontier
    cannot freeze.
36. As an operator, I want a racing evaluation either to observe the complete settled frontier or append no catalog
    facts so that timing cannot create false exclusions.
37. As an operator, I want evaluation replay to return its stored frontier without rehydrating output so that history
    remains stable after storage or policy changes.
38. As an operator, I want later work to affect only a later Question evaluation so that prior catalog snapshots remain
    immutable.
39. As an operator, I want an unrecovered intake failure to reject Question evaluation with no frontier or catalog
    facts, and valid new-Execution recovery to reopen evaluation, so that infrastructure failure cannot freeze false
    domain evidence.
40. As an operator, I want unrecovered intake failure to block successful completion so that a run cannot claim success
    with unreadable evidence.
41. As an operator, I want unresolved or unrecovered intake to block automatic unanswerability so that infrastructure
    failure never becomes domain truth.
42. As an integrator, I want authorized run-scoped raw and ledger projections so that every catalog input can be read
    back through public interfaces.
43. As a maintainer, I want the EV-9A catalog to consume the inspected EV-9P public ledger directly so that grouping,
    ordering and attribution have one owner.
44. As a maintainer, I want a whole-spec integration proof over occurrence intake, file-backed hydration, rebuild,
    frontier freezing and catalog consumption so that narrow unit greens cannot hide a broken end-to-end seam.

## Implementation Decisions

- EV-9P is a distinct prerequisite blocked by accepted EV-3, EV-7C and EV-8 behavior. EV-9A is blocked only by
  EV-9P5 and must be re-propagated from the independently inspected frontier API; it does not wait for EV-9PI.
- Container-attempt reconciliation is the server-owned Relationship intake boundary. It consumes the exact terminal
  child evidence and records the attempt, Relationship occurrences or permanent intake failure atomically.
- Accepted Model-output reconciliation is a dedicated server-owned boundary. It consumes Source-pass plus authored and
  acceptance Execution identities and derives the accepted revision and Candidate occurrences.
- Those two existing reconciliation commands also own permanent-failure and recovery outcomes for their respective
  intake paths. EV-9P adds no public record-failure or record-recovery command: callers cannot author forensic facts.
  Transient unavailability appends nothing; valid bounded evidence atomically appends intake and any applicable
  recovery; proven permanent failure appends one failure and no partial intake facts. Recovery requires a distinct
  verified valid Execution.
- The concrete authorized forensic read is `get-producer-input-intake-failures ctx run-id`. It returns Source-pass and
  causally ordered full failure rows, each containing its ordered full recovery rows. Failure status is never mutated;
  an empty recovery vector means unresolved. EvolverRun and SourcePass projections retain the ordered identities.
- Evidence limits are an injected runtime capability named `:ontology/producer-input-evidence-limits`, containing
  positive integer `:max-occurrence-bytes` and `:max-intake-bytes` with intake greater than or equal to occurrence.
  When absent, the Allium defaults are `262144` and `4194304`. Invalid configuration produces an incorrect anomaly
  with zero mutation. First intake measures canonical encoded evidence; exact replay does not reread current limits or
  external value storage.
- The immutable events are `:ontology/producer-input-intake-failure-recorded` and
  `:ontology/producer-input-intake-recovery-recorded`. Stable failure identity is run/pass/intake-kind/failed
  Execution; stable recovery identity is failure/distinct recovery Execution. A versioned canonical evidence digest
  covers server-derived provenance, the exact terminal value-source descriptor and output key, deterministic reason,
  available sizes and effective bounds. It excludes exception text, timestamps, event IDs, projection order and
  caller payload. Missing/corrupt evidence hashes descriptor plus reason. CAS permits one recovery per failure.
- Current LocalFileStore/S3 value reads expose bytes or absence but no authoritative permanence signal. Every absent
  external-object read is therefore transient and appends nothing. `:immutable-evidence-missing` remains a reserved
  failure reason until a storage authority supplies durable deletion or tombstone evidence; corruption remains
  provable now from descriptor size/hash disagreement.
- No new failure coordinator is introduced. The existing Model→Extract builder requires exact accepted-output
  readback and no unrecovered Model-input failure before starting Extract. Existing reconciliation resolves exact
  failure replay before hydration and accepts recovery only from a distinct verified valid Execution. EV-9P3 exposes
  the projection later consumed by Question evaluation, EV-9C closure and EV-11 completion without
  invoking those downstream operations. EV-11 owns `CompleteEvolverRun.7/.8` and exercises all completion guards
  through EV-5B's real `evaluate-evolution-exit! ctx run-id` boundary.
- The concrete public write is
  `reconcile-accepted-model-output! ctx {:pass-id ... :authored-execution-trace-id ... :acceptance-execution-trace-id ...}`.
  The concrete authorized read is `get-attributed-model-outputs ctx run-id`; it returns ordered Attributed Model output
  rows containing their ordered full Candidate axiom input rows.
- The Model→Extract workflow is split at the causal seam: terminal Model authoring, deterministic acceptance and exact
  revision recording, public accepted-output reconciliation/readback, then Extract. The old combined parent trace is
  not accepted as either authored or acceptance evidence because it settles only after Extract.
- The public `attributed-model-extraction-workflow` builder returns this ordinary ORC behavior-tree definition. Its
  internal blackboard owns `source-pass-id`, the two derived child trace IDs and the readback gate; consumer Model,
  acceptance and Extract descriptors contribute their declared reads/writes. Durable Extract child-start evidence—not
  Container-selection success—is the execution-order oracle.
- One Source pass owns at most one accepted Attributed Model output. Exact replay is a no-op; changed or competing
  accepted output conflicts. New modeling requires a new Source pass or corrective run.
- Relationship occurrence ownership is execution-based, never inferred from endpoints. Pre-existing-to-pre-existing
  Relationships are valid authored occurrences when the exact attempt authored them.
- Candidate axiom inputs are pre-grounding candidates, not accepted Axioms. Downstream semantic disposition never
  changes the input occurrence.
- Domain evidence copies bounded canonical payload and hash and retains the ORC reference/trace. Hash-only evidence and
  silent truncation are forbidden.
- Permanent failure and recovery are separate immutable facts. Recovery requires a different valid Execution and does
  not delete or rewrite failure history.
- The public `(get-producer-input-ledger ctx run-id)` query composes existing durable evidence: accepted-contribution
  and attributed-input projections plus the exact tenant-scoped durable `:ontology/concept-created` fact resolved by
  contributed Concept ID. It never uses the current mutable Concept projection for creation semantics and adds no
  ledger event, stored projection/entity or navigation relationship. Its result is exactly `run-id`, version
  `producer-input-ledger-v1`, ordered `eligible-groups`, ordered `ineligible-occurrences`, and `digest`.
- Eligible ledger entries group by kind plus canonical payload value, never by hash alone, while preserving every
  ordered occurrence reference. Invalid Relationship occurrences remain separate reasoned ineligible entries.
- Optional context capability `:ontology/producer-input-ledger-semantic-hash-fn` is unary: it receives the exact
  already-derived canonical payload String for one returned entry and must return one nonblank hash String. When
  absent it defaults to `orc/canonical-content-hash`. It directly supplies only that entry's `semantic-payload-hash`,
  never payload derivation, grouping, ordering, upstream stored hashes, or durable facts. Because the hash field is in
  the exact canonical returned body, the independent whole-ledger digest is recomputed from and reflects that value.
- Digest version `producer-input-ledger-v1` covers the exact canonical body `{run-id, version, eligible-groups,
  ineligible-occurrences}`, including every returned entry's `semantic-payload-hash`; only the digest field itself,
  timestamps, event IDs, projection/delivery order, and caller representations are excluded.
- A configured non-function or nil/non-string/blank capability result is `::anom/incorrect`; a capability invocation
  that throws is `::anom/unavailable`. Both fail the whole read without a partial ledger or mutation.
- Accepted Concept ledger payloads use exactly the immutable `concept-created` semantic values `uri`, `label`,
  `description`, `scope`, `broader`, `indicators`, `kind`, and `type`; IDs/provenance, minting revision, timestamps,
  and mutable `narrower`/`related` state are excluded. A later Concept update cannot change that creation-time payload,
  semantic hash, group membership, order, or ledger digest.
- The Producer-input frontier is frozen atomically with Question evaluation and its catalog. Its digest covers eligible
  groups, all references, ineligible occurrences and reasons; timestamps do not participate.
- The user selected **B — trace-bounded frontier**. The evaluation trace must have exactly one terminal successful
  `:sheet/tree-tick-completed` event; its Grain UUIDv7 event ID is the internal causal cutoff. The public P4
  `get-producer-input-ledger` remains current and unbounded. P5 uses a private cutoff-aware read-model seam over
  provenance-aware event rows and reuses P4's canonical grouping/hash logic; it adds no public query or option.
- The first-write branch snapshots terminal fingerprint T with that cutoff: the ordered exact tenant-scoped
  `:sheet/tree-tick-completed` rows for the evaluation trace, including event IDs and required status/root status. T
  must initially be the exact successful singleton. Append CAS requires current T equality in addition to coordinate
  B, no existing evaluation/frontier and a running run, because the Ontology coordinate does not contain ORC events.
- The existing `reconcile-competency-question-evaluation!` operation remains the only write boundary. Exact replay
  returns the stored evaluation plus full embedded frontier and catalog before any current-state or policy read. The
  first-write path appends evaluation, `:ontology/producer-input-frontier-recorded`, catalog, ordered Producers and
  ordered exclusions in that order. Frontier identity derives from run/Question/evaluation trace; its
  `producer-input-frontier-v1` digest covers exactly version, run, Question, trace, bounded eligible groups and bounded
  ineligible occurrences; cutoff/event IDs remain excluded. The catalog event binds required `:input-frontier-id`; its input digest also binds pinned policy,
  Evidence gap, frozen Source-pass/Container order and accepted EV-9P2 revision identities, while its result digest
  covers the exact ordered result rows.
- The policy boundary is closed. Its input contains only policy identity/version, run, Question identity/text/Evidence
  gap, published behavior identity/version, ordered pass/selection/revision rows and the frontier
  identity/digest/groups/ineligible rows. Its output contains only ordered candidate
  `{producer-kind, scope, behavior-id, behavior-version, input-references}` rows and exclusion
  `{producer-kind, scope, reason}` rows.
- v1 policy expansion is ordered remodel-and-extract → extract-under-revision → reconcile-attributed-inputs →
  apply-axioms. Settlement first requires every pass to have a fixed nonempty selection and the immutable governing
  revision from its accepted P2 output. Every settled pass therefore contributes one mandatory remodel candidate over
  the pass and its complete selected-Container set plus one mandatory Extract candidate per selected Container under
  that revision. Empty selection is an EV-7 refusal/settlement blocker and missing revision is a P2/BeginExtract
  blocker; neither is a reachable successful-catalog exclusion. Reconcile consumes only eligible
  accepted-Concept/attributed-Relationship references in frontier/group order. Apply consumes only Candidate-axiom
  references. The only successful-catalog absence reasons are `no-attributed-inputs` and
  `no-durable-axiom-inputs`; ineligible Relationships never become candidates or failures,
  and input kinds never cross-feed.
- Catalog semantic failures `.14` complete structural superset, `.15` exact v1 expansion, `.16` coordinate
  uniqueness and `.17` canonical order intentionally share one public result: `::anom/incorrect` with exact stable
  message `Producer catalog must be the complete canonical durable v1 snapshot`. There are no predicate-specific
  public codes or messages. Each protected case invokes policy exactly once with closed shape, kind, scope and all
  earlier guards valid, makes only its target predicate false, checks it against an independent expected
  coordinate/order/superset oracle, and proves the entire append vector remains absent. `.14` omits one required
  reachable coordinate while all remaining rows are valid; `.15` replaces the per-selected-Container Extract rows
  with one otherwise-valid coordinate covering every selected Container and carrying complete pass, Container and
  revision references; `.16` duplicates one exact valid coordinate; `.17` preserves the complete unique rows and
  only reverses or swaps their order.
- The independently inspected P-9P2 mechanism uses exact evaluation replay before any mutable read, then compares the
  immutable tenant/run-tagged Producer-input event coordinate before and after settlement projections and a composed
  ledger. The prototype used the current public ledger; production choice B applies the same mechanism to the
  cutoff-filtered coordinate and internal bounded ledger described below.
  Policy runs only when those coordinates agree. Frontier, evaluation and catalog facts append in one vector under
  CAS requiring the same coordinate still to agree and no frontier for that exact evaluation. Coordinate change is a
  typed conflict with zero mutation; one public call makes no internal retry. The complete coordinate includes every
  run event that can alter settlement or ledger membership, not merely the three eligible input fact types.
- Public boundaries are authorized and tenant scoped. Commands are closed over stable identities; queries expose
  run-scoped raw facts and the current ledger, while evaluation/Question/run readback embeds the frozen frontier.
  Missing tenant or authorization is forbidden; an unknown or
  wrong-tenant ledger run is not found.
- The exact coordinate is the ordered event-ID vector for tenant/run-tagged Source-pass creation, Container selection,
  extraction attempt, stage completed/failed/degraded, Source refusal/systemic-malformation, Execution failure,
  Concept draft, quarantine, accepted contribution, attributed Relationship/Model/Candidate intake, intake
  failure/recovery and run-terminal events, filtered by owning causal coordinate at or before the cutoff.
  Trace-owned membership uses attempt completion for Concept/Relationship rows, Model acceptance completion for
  Candidate rows, failed Execution for failure rows and recovery Execution for recovery rows; structural facts use
  their own event ID. `concept-created` is excluded because its contribution lands atomically.
  The complete flow is replay → unique successful cutoff → filtered coordinate A → all bounded settlement projections
  plus bounded internal ledger → filtered coordinate B →
  require equality → policy → one vector append. CAS requires the coordinate still equals B, terminal fingerprint
  still equals initial T byte-for-byte, no stable
  frontier/evaluation, and a running run. Late reconciliation of pre-cutoff work causes drift/CAS conflict; genuinely
  post-cutoff work is excluded. Drift conflicts without mutation or internal retry.
- A protected race changes or duplicates the evaluation terminal row after policy but before append CAS while leaving
  B unchanged. It must conflict solely through the terminal-fingerprint predicate, append no evaluation/frontier or
  catalog facts, and perform no internal retry.
- Settlement is explicit rather than inferred from CAS and enumerates every pre-cutoff started/selected/Model/draft
  path: Extract completed; every pre-cutoff pass has fixed nonempty selection; every pre-cutoff Model
  author/acceptance pair is terminal and has exactly one accepted output or failure, with every
  failure recovered before successful settlement; every pre-cutoff selected child is terminal and has one attempt; every selected
  key succeeded; each successful attempt's exact draft count has one terminal accepted/quarantined admission per
  draft; P1/P2 intake is atomic; and no pre-cutoff P3 failure is unrecovered. Terminal-but-unreconciled pre-cutoff work
  blocks the current evaluation, while genuinely post-cutoff work is irrelevant and can affect only a later one.
- Frontier readback is embedded, not a new query: Question detail nests it beneath each evaluation and the catalog's
  input-frontier, while `get-evolver-run` owns run-level `:producer-input-frontiers` navigation. The public frontier
  map omits technical Ontology/version fields. Rejected designs include a top-level Question frontier collection,
  caller-authored facts, a post-ledger-only or partial coordinate, policy before coordinate B, replay rereads,
  automatic retries, process/global locks, and new Grain/ORC primitives.
- The cutoff is internal implementation evidence, not public frontier state or digest input. EV-9C should later reuse
  this trace-bounded evidence concept for evaluation-relative closure. EV-11 evaluates current-run completion and must
  continue using current, unbounded settlement rather than this evaluation cutoff.
- Existing accepted Concept contributions remain the ownership source of truth; their contributed Concept IDs locate
  the tenant-scoped durable creation facts that supply immutable semantic values. EV-9P does not duplicate either fact.
- No new human Review lifecycle is introduced for malformed Relationship occurrences or intake failures.

## Testing Decisions

A good test drives real terminal ORC output through the highest public Ontology command, then reads returned values,
tagged events, authorized projections and linked ORC traces. It does not call private canonicalizers, append events
directly, infer ownership from graph state, or weaken generated tests. Full-context file-backed value hydration is
tested because inline storage can hide missing-context bugs.

- Relationship tracers use real selected-Container child executions with valid, value-equal and structurally invalid
  occurrences; public readback proves occurrence identity, order, eligibility, grouping and replay. An independent
  oracle derives the exact `base64:nippy-canonical-v1:` copied payload, SHA-256 of its decoded canonical bytes, and
  ISO-8601 recorded timestamp; it never accepts arbitrary strings or calls the production encoder under test.
- Model tracers use separate authored and acceptance child traces plus a real accepted revision; readback proves
  one-output-per-pass, exact Candidate occurrences, empty-candidate truth and Extract gating.
- Intake-failure tracers distinguish transient absence, immutable corruption, invalid envelopes, per-occurrence bounds,
  whole-intake bounds, exact replay, changed stable identity facts and new-execution recovery. Exact accepted
  Container-attempt replay uses copied domain facts without rehydrating; later mutation behind its immutable external
  descriptor is storage corruption, not a changed replay request.
- A public evaluation tracer first records an unrecovered intake failure and requires evaluation to reject with zero
  Producer-input frontier, evaluation, catalog, candidate or exclusion facts; it then records valid recovery from a
  different Execution and requires the same public evaluation path to freeze the complete settled frontier.
- Race tracers synchronize at public workflow leaves or processors, never production sleeps or private scheduler hooks.
  They prove competing Model outputs, intake-vs-evaluation and replay convergence.
- Ledger/frontier tests derive an independent expected ordering and digest from public raw facts, then require EV-9A
  catalog candidates/exclusions to consume the exact frozen frontier.
- The accepted-Concept adversary records a contribution, reads its ledger, updates mutable Concept fields through the
  public command, and reads again. Both reads must retain byte-equal creation-time payload/hash/grouping/order/digest,
  proving the implementation used the exact tenant-scoped `:ontology/concept-created` fact rather than current state.
- The collision adversary injects a unary constant-hash capability for value-distinct entries. Their returned
  `semantic-payload-hash` values collide while grouping/order/references/eligibility/reasons and all durable upstream
  hashes/facts remain unchanged. The oracle independently recomputes the changed whole-ledger digest from the exact
  collision-bearing returned body. Invalid shape/result and thrown-capability paths prove typed anomalies and no partial output.
- Rebuild tests reconstruct projections from events and compare semantic readback before/after replay. Local file-value
  storage proves copied evidence remains available without relying on external value hydration during evaluation.
- Every deterministic integration contract is recorded unchecked in the checklist before implementation and checked
  only after the complete public path runs.
- Each implementation slice begins with scoped `/propagate`; the orchestrator watches a genuine RED before writing a
  just-in-time handoff and dispatching one-test-at-a-time TDD.

## Prototype Cadence

1. **P-9P1 — atomic file-backed intake.** Use a throwaway real ORC/Grain fixture to determine whether the existing
   tenant-scoped command/CAS and full-context value-log seams can atomically record one attempt plus many bounded
   occurrence facts—or one permanent failure—without a new Grain primitive. Capture confirmed/falsified mechanics in
   the EV-9P issue and tend only if observable behavior must change; delete the prototype afterward.
   **Result:** independently confirmed. Existing Grain vector append/CAS is sufficient; use
   `orc/value-log-resolve-writes` with the full runtime context and exact output-owning terminal completion. No Allium
   tend or new primitive is required. The normalized local evidence transcript is
   `aebaa385d2d8cef026c76ac453cd9bd2e8aac969b03d07894275a71bf0f86484`; source/evidence remain local until the
   EV-9P1 propagation/handoff transition is complete.
2. **P-9P2 — settled-frontier race.** After raw intake APIs land and pass independent inspection, use a throwaway
   synchronized workflow to determine whether current event/CAS ordering can make evaluation-vs-intake first-winner
   atomic without a new workflow node or global lock. Capture the proven coordination seam before propagating the
   frontier/catalog slice; tend only if the ratified behavior is not expressible.
   **Independently inspected result:** existing Grain CAS is sufficient. The prototype proved replay-first plus a
   before/after run-event coordinate sandwich around settlement projections and the real current public
   `get-producer-input-ledger`, followed by one vector append under CAS for the same unchanged coordinate. A lone
   post-read coordinate is unsafe because intake can land between the ledger's constituent projection reads. Real
   in-query Relationship race latches the ratified public semantic-hash capability inside the real ledger query and
   reconciles through the public P1 path. It returned a coherent but stale three-Candidate ledger while the current
   ledger had six groups; differing before/after coordinates rejected the candidate before policy with zero
   frontier. No torn ledger was witnessed, though the same sandwich also rejects a possible cross-projection tear.
   The separately labelled post-read/pre-append race loses append CAS. Permanent failure rejects,
   distinct-Execution recovery reopens freezing, and simultaneous exact evaluation calls converge through one
   winner, one conflict and zero-reread replay. One invocation makes one bounded attempt and returns conflict for
   ordinary redelivery rather than spinning internally. Three cold runs reproduced normalized transcript SHA-256
   `ee75cee44edf011aeba9ae658d3dc8f36c1fe8b66921c624dd5bcc29af25f675`. The source/evidence hashes were verified before
   the exact wipe-me directory was deleted after acceptance. This result opens P-9P3, not EV-9P5 propagation, because
   it did not prove the later cutoff filter or terminal fingerprint. The earlier
   harness hook ran only after the query returned; it was replaced rather than cited as in-query evidence.
   **Ratified production refinement:** the user subsequently selected B, trace-bounded frontier. P5 retains the proved
   sandwich/CAS mechanism but filters both coordinates by the evaluation completion event cutoff and substitutes an
   internal provenance-aware cutoff-bounded ledger helper. The public P4 ledger remains current and unbounded. The
   historical prototype did not prove that causal filter and is not cited as if it did.
3. **P-9P3 — trace-bounded cutoff and terminal-fingerprint CAS (historical prototype brief).** The slice used a throwaway deterministic logic prototype over
   every available real Grain v3 adapter to prove the ratified B refinement before P5 propagation. Its schedules must
   distinguish post-cutoff work (excluded without coordinate drift) from late reconciliation of a pre-cutoff terminal
   Execution (coordinate drift before policy), block pre-cutoff unresolved work, and show that post-cutoff recovery
   cannot settle a pre-cutoff failure while pre-cutoff recovery can. The public P4 ledger remains current and shows
   all evidence. After policy, duplicate/changed evaluation terminal evidence must lose exact fingerprint CAS even
   when the Ontology coordinate is unchanged. Exact replay and simultaneous first writers must converge. Exercise
   UUIDv7 cutoff ordering against in-memory and SQLite plus every genuinely available LMDB/PostgreSQL-capable v3
   adapter; classify absent or externally blocked adapters explicitly rather than inferring parity. Capture transcript,
   adapter matrix, hashes, missteps and limitations, obtain fresh `/inspect-orc`, and only after acceptance delete the
   exact `p9p3_trace_bounded_frontier_PROTOTYPE_WIPE_ME` directory. This gate owns `0 obligations` and changes no
   production, protected test, Allium spec or handoff.

   **Independently accepted result (5/5):** the now-deleted wipe-me prototype produced byte-identical normalized transcript
   SHA-256 `d0a7cf39956e3793fdd4d3049645950e63aa006babd8c9d077f58edd4b894bee` in three isolated JVMs. The repair joins
   raw occurrences through attempt/Model-output lineage to the owning extraction/acceptance terminal before filtering
   and invoking the production P4 composer inside `evaluate-once!`. Real pre-cutoff reconciliation during that ledger
   read drifts B and rejects before policy; genuinely post-cutoff intake during the same step leaves A=B, invokes policy
   once and changes current public P4 but not bounded P4. Settlement/ledger/policy counts and results are captured. The
   CAS predicate reduces B/T only from `cas-events`; trace-owned B-only and terminal-only post-policy adversaries
   independently conflict with zero results. The atomic selector/reducer enumerates all 18 ratified coordinate families
   and their structural, execution-terminal, attempt/draft, acceptance, failure and recovery ownership. Prototype
   mirrors exercise selector/reducer sensitivity for every family label using synthetic pre-cutoff owner IDs without
   being claimed as production-command coverage. Actual schema-valid Source-refused and Container-selection rows prove
   evolution-run-tag authority, exact pre-cutoff inclusion, cross-run and cross-tenant exclusion, and correct exclusion
   of a real post-cutoff structural row with B/T stable. All ten schedules passed on real Grain v3 in-memory and SQLite stores,
   with normalized state after each successful mutation,
   including B-stable/T-changed CAS loss and exact
   replay. The public witness used real P1–P4 APIs. LMDB is not a v3 event store here and PostgreSQL v3 is absent from
   the resolved classpath, so neither is reported green. Fresh `/inspect-orc` independently reproduced and accepted
   the result, including `0 obligations, 0 covered, 0 uncovered`. The verified untracked source was then deleted and
   is not recoverable from Git. The P-9P3 issue retains the transcript and historical source hashes, limitations and
   twelve harness missteps. EV-9P5 is ready for scoped propagation; its handoff remains unwritten until that RED is
   independently accepted. DET-E2E-169 stays unchecked and coverage remains `84 obligations, 71 covered, 13 uncovered`.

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


No prototype may become production, define membership heuristics, or substitute for durable tests.

## Handoff Cadence

- Handoffs are written only after scoped `/propagate` produces a genuine RED and all blockers' real APIs have passed
  fresh `/inspect-orc`.
- The Relationship-intake handoff follows P-9P1 and cites the real EV-7C/EV-8 attempt and contribution interfaces.
- The Model-input handoff is written after Relationship intake is inspected, so shared canonical evidence and public
  readback signatures are real rather than guessed.
- The failure/recovery handoff follows both intake paths and is derived from their landed event/projection shapes.
- EV-9P4's ledger handoff follows the inspected raw APIs. P-9P2 ran only after that ledger slice was independently
  accepted, and both its generic result and P-9P3's trace-bounded cutoff/fingerprint refinement are independently
  inspected. EV-9P5 may now enter scoped propagation; the frontier handoff waits for the independently inspected
  propagated RED and is not pre-written from prototype code.
- EV-9A's replacement handoff is authored only after EV-9P ledger/frontier acceptance, from the landed query and digest
  signatures. No blocked downstream handoff is pre-written.
- The standing integration slice is a SOLO/live-proof checklist rather than an AFK subagent handoff. EV-9A may
  proceed after EV-9P5; the integration slice waits for EV-9C and EV-11 so it can re-verify both automatic-close
  guards and both public completion guards.

## Out of Scope

- Starting or completing CQ interventions, Producer refusal/failure lifecycle, or CQ review closure.
- Inferring Relationship ownership from the Ontology graph or accepted Concept endpoints.
- Treating accepted Axioms as pre-grounding Candidate axiom inputs.
- Landing or resolving Relationships, grounding/emitting Axioms, or changing their downstream semantics.
- A new ORC loop, wait, join or global-lock primitive unless a prototype first falsifies existing mechanisms and the
  orchestrator tends the resulting behavioral decision.
- Prompt/provider tuning, semantic Evidence-gap filtering, new Producer recipe families or budget-based membership.
- A new human Review flow for malformed Relationship occurrences or intake failures.
- Rewriting the legacy central-evolver objective loop.

## Accepted EV-9P5 checkpoint

EV-9P5 is implemented and independently accepted. The final aggregate passed twice at `27 tests / 1,005 assertions`,
the added settlement guards passed twice at `2/79`, EV-9P1–P4 passed at `4/1,389`, and `/weed` reports
`8 obligations, 8 covered, 0 uncovered`. DET-E2E-169 is closed and the current implementation ledger is
`84 obligations, 79 covered, 5 uncovered`; the remaining five are owned by EV-9C, EV-11 and EV-9PI. EV-9A may now be
regenerated from P5's inspected frontier API, but its stale pre-P5 contract and handoff must not be patched or reused.

## Further Notes

The current ontology plan contains 927 unique obligations. The exact current-plan difference from the standing
843-ID EV-14 ledger is 84 EV-9P-introduced obligations. EV-9P1 through EV-9P5 own 79 of those IDs; EV-9C owns the two
automatic-close guards, EV-11 owns the two public completion guards and EV-9PI owns the compound
intake/frontier/completion invariant while re-verifying all 84 after both downstream owners land. Current coverage is
`84 obligations, 79 covered, 5 uncovered`. EV-9P1 through EV-9P5 own the 79 covered obligations; EV-9C owns two
remaining close guards, EV-11 owns two remaining completion guards, and EV-9PI owns the remaining compound invariant.
Allium check/analyse have
zero errors and zero process findings against the characterized warning-bearing baseline in `specs/COVERAGE.md`.
The old EV-14 prose says 844 while its actual ledger contains 843 unique IDs; issue decomposition must use parsed IDs,
not that stale headline.
