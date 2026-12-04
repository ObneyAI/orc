# Ontology Evolution contract — slice index and delivery cadence

LOCAL — never staged or published to an external tracker unless explicitly requested.

Sources of truth: [`specs/ontology.allium`](../../../../specs/ontology.allium) and
[`specs/orc-service.allium`](../../../../specs/orc-service.allium). Product narrative:
[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md). Ratified rationale and vocabulary live
in the ontology ADRs and `CONTEXT.md`; issues cite the spec instead of restating its invariants.

The ontology Allium plan emits **907 obligations** and the tended ORC plan emits **165 obligations**. EV-1 through
EV-13, with EV-5 split into EV-5A/EV-5B and EV-7 implemented through EV-7A/EV-7B/EV-7C, claim **575 distinct stable
ontology IDs**, with no duplicate ownership; tests may exercise adjacent behavior, but each obligation has one
implementation-slice owner. The EV-7 parent is a superseded, non-owning scope record for implementation accounting;
its children own 33, 47, and 33 obligations respectively. EV-9P1 through EV-9P5 plus EV-9PI own 80 additional,
disjoint ontology IDs, so the current change arc owns 655 and leaves 252 outside it. UP-1 owns twelve upstream ORC
obligations and EV-4R additionally claims eight ORC obligations. EV-14 reconciles the complete current 907-obligation
ontology ledger plus cross-spec prerequisites consumed by the arc.

## Dependency-ordered slices

| # | Slice | Type | Blocked by | Prototype gate |
|---|---|---|---|---|
| EV-1 | [Minting-revision pointer](EV-1-minting-revision-pointer.md) | AFK | none | none; the direct immutable pointer is ratified |
| P-1 | Composed-workflow and native re-tick prototype | HITL decision gate — complete | none | confirmed; tended result is consumed by EV-4 |
| EV-4P | [Published delegate snapshot fidelity](EV-4P-published-delegate-snapshot-fidelity.md) | AFK prerequisite repair — inspected | P-1 | repaired the published-parent delegate seam falsified by EV-4 RED |
| P-3 | Concurrent start-or-join prototype | HITL decision gate — complete | EV-4P | proved durable CAS and result reconstruction are required; no new Grain primitive |
| UP-1 | [Current ORC main reconciliation](UP-1-current-orc-main-reconciliation.md) | AFK prerequisite integration — inspected | P-3 | imported and independently verified the audited deadline, failure-evidence, trace, MCP, and SIO baseline |
| EV-4R | [Durable requested-execution start-or-join](EV-4R-durable-requested-execution-start-or-join.md) | AFK prerequisite repair — inspected | UP-1 | provides the verified ORC producer seam for concurrent canonical starts |
| EV-4 | [Canonical Run Evolution start and trace link](EV-4-canonical-run-evolution-start-and-trace-link.md) | AFK — inspected | EV-4P, EV-4R | creates one CAS-guarded run/pass/link/stage fact chain over the inspected start-or-join seam |
| SIO-1 | [Current structured-output contract evaluation](SIO-1-current-structured-output-contract-evaluation.md) | HITL prototype and dependency decision — inspected | UP-1 | selected the exact SIO pin and repaired missing-required-scalar rejection at the public boundary |
| EV-4Q | [Complete published-node configuration fidelity](EV-4Q-complete-published-node-configuration-fidelity.md) | AFK prerequisite repair — inspected | EV-4P, SIO-1 | immutable/portable node configuration and exact-v1 recursive execution accepted; opens EV-6 |
| EV-6P | [Ordinary delegates inherit the root LLM-call budget](EV-6P-ordinary-delegate-shared-budget.md) | AFK prerequisite repair — inspected | EV-4Q | nested, parallel, retry/join, and unlimited-default propagation accepted; opens EV-6 |
| EV-2 | [Durable Keying proposal](EV-2-durable-keying-proposal.md) | AFK — inspected | EV-4 | durable explicit proposal fact accepted; Model producer remains a later composition concern |
| EV-3 | [Carry-forward and abstention](EV-3-carry-forward-and-abstention.md) | AFK — inspected | EV-1, EV-2, P-4 | one Model turn, pre-Extract reconciliation, Source-pass ownership, and Minting-revision keying accepted; two historical-corruption policies parked |
| EV-5A | [Linked terminal foundation](EV-5A-linked-terminal-foundation.md) | AFK — inspected | EV-4 | linked cancellation, durable timeout, crash recovery, and immutable first-terminal races accepted |
| EV-6 | [Shared budget and native CQ re-tick](EV-6-shared-budget-and-native-cq-retick.md) | AFK — implemented and independently inspected | EV-4Q, EV-5A, EV-6P | 36 obligations accepted; exact durable reservation ID/replay and focal-spend conflict precedence unblock EV-9 |
| EV-7 | [Attributed extraction attempts and failures](EV-7-attributed-extraction-attempts-and-failures.md) | Superseded non-owning parent | EV-4, EV-5A | implementation accounting is owned by EV-7A/B/C |
| EV-7A | [Durable Container selection and attributed attempt](EV-7A-durable-container-selection-and-attempt.md) | AFK — inspected | EV-4, EV-5A | 33 obligations accepted; selected work, attributed attempts, and terminal-wave reconciliation |
| EV-7B | [Extraction failure, retry, and refusal](EV-7B-extraction-failure-retry-and-refusal.md) | AFK — inspected | EV-7A | 47 current obligations accepted; exact failures, retries, recovery, refusals, and input reconstruction |
| EV-7C | [Extraction-stage accounting and failure policy](EV-7C-extraction-stage-accounting.md) | AFK — inspected | EV-7B | 33 obligations accepted; stable failures, mandatory root correlation, optional degradation, and run-wide completion |
| EV-8 | [Draft quarantine and Review cases](EV-8-draft-quarantine-and-review-cases.md) | AFK — implemented and independently inspected | EV-7C | 136 obligations accepted; immutable quarantine, terminal Review hold, corrective-run history, and replay-safe provenance |
| EV-8R | [SourcePass successful reconciliation](EV-8R-source-pass-successful-reconciliation.md) | AFK — behavioral obligations complete; hardening tracked | EV-8 — satisfied | 7 obligations, 7 covered, 0 uncovered; unblocks EV-5B classifier regeneration |
| P-9P1 | [Atomic file-backed Producer-input intake](P-9P1-atomic-file-backed-producer-input-intake.md) | HITL prototype — complete and inspected | EV-3, EV-7C, EV-8 | Grain CAS is sufficient; full-context exact-completion hydration confirmed |
| EV-9P1 | [Attributed Relationship-draft intake](EV-9P1-attributed-relationship-draft-intake.md) | AFK — implemented and independently inspected | P-9P1 | 12 obligations accepted; exact ordered attempt-owned occurrences and replay-safe raw readback |
| EV-9P2 | [Attributed Model output and Candidate axiom inputs](EV-9P2-attributed-model-output-and-candidate-axiom-inputs.md) | AFK — implemented and independently inspected | EV-9P1 | 27 obligations accepted; ordered Candidate evidence and durable readback fence before Extract |
| EV-9P3 | [Bounded intake failure and immutable recovery](EV-9P3-bounded-intake-failure-and-immutable-recovery.md) | AFK — implemented and independently inspected | EV-9P1, EV-9P2 | 28 obligations accepted; atomic failure/recovery projection, real LocalFileStore evidence and failure-backed extraction/acceptance fences; EV-9C, EV-11 and EV-9PI consume its settlement projection |
| EV-9P4 | [Canonical Producer input ledger](EV-9P4-canonical-producer-input-ledger.md) | AFK — implemented and independently inspected | EV-9P3 | 4 obligations accepted; composed query preserves Concept-creation semantics, confines the injected hash to entry fields, and recomputes the exact-body digest |
| P-9P2 | [Settled Producer-input frontier race](P-9P2-settled-frontier-race.md) | HITL prototype — complete and independently inspected historical mechanism | EV-9P4 | replay-first coordinate sandwich + append CAS accepted; did not prove refinement B |
| P-9P3 | [Trace-bounded frontier cutoff and terminal-fingerprint CAS](P-9P3-trace-bounded-frontier-cutoff-cas.md) | HITL prototype — complete and independently inspected | EV-9P4, P-9P2 | accepted cutoff ownership, recovery boundary, in-memory/SQLite ordering parity and exact terminal-fingerprint CAS; verified untracked source was deleted |
| EV-9P5 | [Frozen Producer-input frontier and EV-9A consumption](EV-9P5-frozen-producer-input-frontier.md) | AFK — implemented and independently inspected | EV-9P4, P-9P2, P-9P3 | 8 obligations accepted; DET-E2E-169 closed |
| EV-9PI | [Whole Producer-input attribution integration proof](EV-9PI-whole-producer-input-integration.md) | SOLO — blocked | EV-9P1–EV-9P5, EV-9C, EV-11 | owns 1 cross-slice invariant; re-verifies all 84 EV-9P-introduced IDs and the whole 907-plan |
| EV-9 | [Evidence-bound CQ interventions](EV-9-evidence-bound-cq-interventions.md) | AFK umbrella — complete | EV-3, EV-6, EV-7C | 106-obligation union accepted at `106 / 106 / 0` across EV-9A through EV-9I |
| EV-9A | [Run-owned Question evaluation and frozen Producer catalog](EV-9A-run-owned-question-and-producer-catalog.md) | AFK — complete and independently inspected; DET-E2E-170 open | EV-9P5 | 38 obligations, 38 covered, 0 uncovered; DET-E2E-195 accepts semantic fields plus completion-before-catalog creation |
| EV-9B | [Reservation-bound Question intervention](EV-9B-reservation-bound-question-intervention.md) | AFK — complete and independently inspected | EV-9A | 27 obligations, 27 covered, 0 uncovered; DET-E2E-194's five-test semantic carry-forward matrix and safe EV-9B surface accepted independently |
| EV-9C | [Producer exhaustion and automatic Question closure](EV-9C-producer-exhaustion-and-automatic-close.md) | AFK — complete and independently inspected | EV-9B — satisfied | 17 obligations, 17 covered, 0 uncovered; exact durable focal-failure attribution, automatic Close success and every failure guard, plus the complete frozen membership/exhaustion invariant accepted through public Grain lifecycle proof |
| EV-9D | [Authorized Question Review closure and fencing](EV-9D-authorized-question-review-closure.md) | AFK — complete and independently inspected | EV-9C — satisfied | 19 obligations, 19 covered, 0 uncovered; authorized empty-Producer first write, exact ReviewDecision entity, all rejection/replay/identity behavior and atomic post-close Start/Evaluate/automatic-Close fences accepted |
| EV-9I | [Whole Question-intervention integration proof](EV-9I-whole-question-intervention-integration.md) | SOLO — complete | EV-9A, EV-9B, EV-9C, EV-9D — satisfied | 5 owned obligations accepted; 101 landed obligations explicitly re-verified through 81 safe namespaces |
| EV-10 | [Retrieval profiles and graph-native BFS](EV-10-retrieval-profiles-and-graph-native-bfs.md) | AFK | EV-4 | none |
| EV-5B | [Projection-derived exit gate](EV-5B-projection-derived-exit-gate.md) | AFK — terminal dispatch and unreconciled-Source classification independently inspected | EV-5A, EV-6, EV-7C — satisfied | 29 obligations, 5 covered, 24 uncovered; DET-E2E-227 fences terminal redelivery before command dispatch or an empty Grain transaction |
| EV-11 | [Fragmentation persistence and completion gate](EV-11-fragmentation-persistence-and-completion-gate.md) | AFK — blocked | EV-5B, EV-9 | 19 obligations; all eight completion guards through the projection-derived public exit gate |
| P-2 | SHACL capability and round-trip prototype | HITL decision gate | EV-4 | required before EV-12 handoff |
| EV-12 | [Fail-closed SHACL capability profile](EV-12-fail-closed-shacl-capability-profile.md) | AFK | EV-4, P-2 | consumes P-2 matrix |
| EV-13 | [Stable RDF relationship statements](EV-13-stable-rdf-relationship-statements.md) | AFK | EV-4 | none |
| EV-14 | [IK-6 whole-spec integration and SOLO proof](EV-14-ik6-whole-spec-integration-and-solo-proof.md) | SOLO | EV-1–EV-13 | no dispatch handoff |
| EV-15 | [Current five-source SIO live proof](EV-15-current-five-source-sio-live-proof.md) | HITL / SOLO | EV-14, SIO-1 | no dispatch handoff |

```text
P-1 -> EV-4P -> P-3 -> UP-1 -> EV-4R -> EV-4
UP-1 -> SIO-1 -> EV-4Q -> EV-6P
EV-1 + EV-2 -> EV-3
EV-4 -> EV-5A; EV-4 + EV-5A -> EV-7A -> EV-7B -> EV-7C -> EV-8
EV-4Q + EV-5A + EV-6P -> EV-6
EV-3 + EV-7C + EV-8 -> P-9P1 -> EV-9P1 -> EV-9P2 -> EV-9P3 -> EV-9P4 -> P-9P2 -> P-9P3 -> EV-9P5
EV-9P5 -> EV-9A -> EV-9B -> EV-9C -> EV-9D -> EV-9I
EV-9P1 + EV-9P2 + EV-9P3 + EV-9P4 + EV-9P5 + EV-9C + EV-11 -> EV-9PI
EV-5A + EV-6 + EV-7C -> EV-5B
EV-8 -> EV-8R -> EV-5B
EV-5B + EV-9 -> EV-11
EV-4 -> EV-10, EV-13, P-2; P-2 -> EV-12
EV-1–EV-13, including EV-5A/EV-5B and EV-7A/EV-7B/EV-7C -> EV-14 -> EV-15
```

Parallel work is allowed only where this graph permits it, and a dependent edge opens only after the blocker has
been independently inspected—not when its subagent reports green.

## Stage-by-stage integration loop

The dossier and grill are complete. The stale surface was distilled, ratified decisions were tended into the spec,
and `check`/`analyse` have zero errors and zero process findings against the recorded diagnostic baseline. From here,
every AFK slice uses this exact gate sequence:

1. **Prototype only when the table says so.** A prototype answers one named unresolved question and is throwaway.
   Its ratified and falsified decisions are captured by the orchestrator with `/tend`; `check` and `analyse` must pass
   before the dependent issue advances. The prototype is then deleted or absorbed.
2. **Propagate by obligation seam.** The orchestrator runs `/propagate` against only the issue's stable IDs. No bulk
   all-spec generation is allowed inside a slice.
3. **Watch RED.** Every generated test is run before dispatch. Already-green means implemented, vacuous, or a broken
   harness and must be investigated. Generated tests are contract and are never weakened to make implementation pass.
4. **Write the handoff from reality.** Only now does the orchestrator create the fresh-context implementation brief:
   read-first list, verbatim spec excerpt, exact change, RED-seeded one-test-at-a-time TDD cycles, do-NOT-touch list,
   orchestrator live QA, binding disciplines, and report-back schema.
5. **Dispatch one TDD slice.** The subagent works red → green → refactor, one vertical test at a time, through public
   command/query interfaces and reads the Grain projection back. It never edits `specs/*.allium`.
6. **Falsify with `/inspect-orc`.** The orchestrator independently re-runs focused and brick tests, reads code and
   projections, tries adversarial cases, performs live QA in proportion to the behavior, re-runs `allium check` and
   `allium analyse`, runs `/weed` in check mode with every divergence classified, and audits obligation coverage.
7. **Open the next dependency only after inspection.** A slice is not complete merely because its tests passed.

The autonomous `/allium <goal>` driver remains outside this loop because it bypasses the approval gates above.

## Handoff cadence

Handoffs are deliberately just-in-time. A blocked slice's brief is never written against an imagined API.

| Inspection milestone | Handoffs that may then be authored |
|---|---|
| Current code and issue arc approved | EV-1 propagation/handoff; P-1 may run |
| P-1 captured by `/tend` | EV-4, from the proved composition/re-tick seam |
| EV-4P inspected | P-3 may run; EV-4 remains blocked on the resulting execution prerequisite |
| P-3 tended | UP-1 handoff may be authored from the audited upstream range and rehearsal evidence |
| UP-1 inspected | EV-4R must be re-propagated and its handoff rewritten from the integrated execution/result API; SIO-1 may run |
| EV-4R inspected | EV-4 continuation propagation/handoff may be authored from the real start-or-join API |
| SIO-1 tended | EV-4Q propagation/handoff may be authored against the selected SIO pin |
| EV-4 inspected | EV-2, EV-5A, EV-10, EV-13; P-2 may run |
| EV-1 and EV-2 inspected | EV-3, from their real revision/proposal projections |
| EV-4Q and EV-5A inspected | EV-6P; EV-7A opens when EV-4 and EV-5A are inspected |
| EV-6P inspected | EV-6 handoff may be authored from the landed ordinary-delegate budget propagation seam |
| EV-7A inspected | EV-7B handoff may be authored from the landed selection, attempt, query, and reconciliation API |
| EV-7B inspected | EV-7C handoff may be authored from the landed failure, refusal, retry, and attempt-ledger API |
| EV-6 and EV-7C inspected | EV-5B and EV-9 may be propagated from their real producer signatures; EV-8 opens after EV-7C and proves terminal review-required reconciliation plus linked corrective work, not fictional blocked-run cancellation |
| EV-5B cycle-zero boundary inspected | Propagate unlinked and linked in-flight not-ready behavior through the real tenant-scoped unknown-command shape; write the behavioral handoff only after an independently accepted assertion RED |
| P-9P1 captured and inspected | EV-9P1 may be propagated; only after its RED is accepted may its handoff be authored |
| EV-9P1 inspected | EV-9P2 propagation/handoff may use the real Relationship-input surface |
| EV-9P2 inspected | EV-9P3 propagation/handoff may use both real intake surfaces |
| EV-9P3 inspected + EV-9P4 bridge ratified | EV-9P4 propagation may target the real attributed-input/contribution/failure projections; handoff follows accepted RED |
| EV-9P4 inspected | P-9P2 runs next; EV-9P5 remains downstream of the prototype cadence |
| P-9P2 captured and inspected | P-9P3 may run against the real ledger and accepted generic coordinate-sandwich/CAS mechanism |
| P-9P3 captured and inspected | EV-9P5 may be propagated from the proved trace-bounded cutoff/fingerprint seam; its handoff waits for an independently accepted genuine RED |
| EV-9P5 inspected | Regenerate EV-9A tests/handoff from the real frontier API; EV-9A does not wait for EV-9PI |
| EV-9C + EV-11 inspected | EV-9PI may run once EV-9P1–EV-9P5 are also independently accepted |
| EV-9 and EV-5B inspected | EV-11 |
| P-2 tended and EV-4 inspected | EV-12 |
| EV-1 through EV-13 inspected, including EV-7A/EV-7B/EV-7C | EV-14 SOLO checklist—not a subagent handoff |
| EV-14 accepted | EV-15 HITL/SOLO live checklist—not a subagent handoff |

Every dispatch handoff must report: `N obligations, M covered, K uncovered` with a reason for each uncovered
obligation; generated mock/stub/TODO gaps; proposed divergence classifications (`spec bug`, `code bug`,
`aspirational design`, or `intentional gap`); commands and projections actually observed; missteps; and anything not
verified.

## Prototype cadence

### P-1 — composed workflow and native re-tick

Question: can the existing ORC runtime express one durable parent Evolution execution with right-sized direct leaves,
versioned delegates, explicit blackboard mappings, and whole-tree `:on-fail :running` re-ticks—while preserving one
execution identity, bounded domain iteration, projection visibility, and distinct domain versus safety termination?

This is not a request for a new loop primitive. The prototype must first try the existing behavior-tree mechanism.
It must also preserve graph BFS as a first-class retrieval input rather than treating graph retrieval as the whole
retrieval system. A proof that only works through an opaque host-language loop falsifies the ratified composition.

Capture destination: `specs/ontology.allium` via orchestrator `/tend`, plus an ADR amendment only if the result changes
the hard-to-reverse composition decision. Then run `check` and `analyse` before EV-4 propagation.

Result: **confirmed for native re-tick and draft-parent composition, then qualified by EV-4.** A throwaway public
build/execute prototype composed a prebuilt child through `:delegate`, preserved parent state
across three native root re-ticks under one parent tick/execution identity,
retained two linked child traces, terminated by the explicit domain branch, and
kept a delegated hard failure as failure. The prototype passed 2 tests/12
assertions; the existing re-tick/delegate suites passed 10 tests/33 assertions.
The parent itself was a draft, so this did not prove published-parent fidelity. EV-4's RED exposed that published
versions dropped delegate configuration; EV-4P repaired and independently verified that seam. DET-E2E-151 still
owns the durable canonical Evolution proof. EV-4Q separately guards the broader published-node configuration matrix
before CQ/research behavior relies on advanced node kinds.

### P-2 — SHACL capability and portable round trip

Question: which constructs does the actual library stack preserve through EDN → TTL → EDN as portable, which require
an explicit ORC extension, and which must fail closed as unsupported?

The output is an empirically witnessed capability matrix, not a general SHACL promise. Capture destination:
`specs/ontology.allium` via orchestrator `/tend`; the issue cites that matrix by obligation rather than copying a
prototype snippet. Then run `check` and `analyse` before EV-12 propagation.

### P-3 — simultaneous requested-execution start-or-join

Question: can simultaneous identical canonical requests be made retry-safe with existing durable Grain and ORC
mechanisms, or is a process-local lock, a new Grain primitive, or a new behavior-tree node required?

Result: **existing Grain CAS is sufficient; process-local arbitration is not.** A witnessed public concurrency test
produced two Source passes for one Source and stranded one caller. Source minimization showed that the ontology start
handler performs read-then-append without CAS, ORC initial tick creation also lacks CAS, and the completion registry
stores only one promise per tick. Grain v3 already provides atomic tenant-scoped CAS for memory, SQLite, and
PostgreSQL, so no upstream Grain change is required. The selected contract atomically starts or joins at both the
ontology aggregate and ORC execution boundaries, reconstructs or awaits terminal results from durable projections,
rejects incompatible identity reuse, and treats local promises only as an optimization.

### P-9P1 — atomic file-backed Producer-input intake

Question: can existing tenant-scoped Grain CAS and full-context value-log hydration atomically turn one terminal ORC
output into bounded attributed occurrences—or one permanent failure—under inline/file-backed storage, replay,
corruption, overflow, and competing delivery, without a new Grain primitive?

Capture the answer in the EV-9P dossier; invoke orchestrator `/tend` only if the mechanism falsifies ratified
behavior. EV-9P1 propagation and its just-in-time handoff wait for independent inspection.

Result: **confirmed and independently inspected.** Existing tenant-scoped Grain vector append/CAS atomically lands
one success vector or one permanent failure; synchronized SQLite delivery converges through conflict then exact
replay. File-backed output requires `orc/value-log-resolve-writes` with the full runtime context and exact
output-owning terminal completion. No new primitive or Allium change is required. The normalized transcript SHA-256
is `aebaa385d2d8cef026c76ac453cd9bd2e8aac969b03d07894275a71bf0f86484`; local source/evidence remain retained until
the EV-9P1 propagation/handoff transition.

### P-9P2 — settled Producer-input frontier race

Question: which existing CAS/read-snapshot boundary makes evaluation race safely with final intake, failure,
recovery, and exact replay—yielding one complete immutable frontier or rejection, never a partial snapshot?

Capture the answer in the EV-9P dossier; invoke orchestrator `/tend` only if necessary. This historical generic
mechanism result and EV-9P4 open P-9P3; they do not by themselves open EV-9P5 propagation.

Independently accepted mechanism result: existing Grain CAS is sufficient when the existing evaluation operation
resolves exact replay first, sandwiches settlement projections and a composed ledger between equal tenant/run event
coordinates, and appends the immutable frontier/evaluation/catalog vector under CAS for that same coordinate. A lone
coordinate read after the ledger is unsafe. The prototype used the current public P4 ledger. The repaired race latched the public semantic-hash
capability inside the real ledger query and reconciled Relationship intake through the public P1 path: the query
returned a coherent but stale three-Candidate ledger, the current ledger had six groups, and differing coordinates
rejected before policy with zero frontier. It did not witness a torn ledger; the sandwich also prevents a possible
cross-projection tear. The separate post-read/pre-append race lost append CAS. Failure/recovery and simultaneous
exact-coordinate replay also converged. Three cold runs reproduced transcript SHA-256
`ee75cee44edf011aeba9ae658d3dc8f36c1fe8b66921c624dd5bcc29af25f675`. The historical source/evidence hashes were
verified before the exact wipe-me directory was deleted after `/inspect-orc` acceptance. P-9P3 is next; EV-9P5
remains blocked. The original post-query
latch was discarded as in-query evidence and remains recorded as a harness misstep.

The user then selected production refinement **B — trace-bounded frontier**. P5 resolves the evaluation trace's unique
successful `:sheet/tree-tick-completed` UUIDv7 event ID, filters A/B/CAS and all settlement/occurrence ownership through
that cutoff, and uses an internal provenance-aware bounded ledger helper. Late reconciliation of a pre-cutoff trace
still causes drift; genuinely post-cutoff work is excluded. The public P4 ledger remains current/unbounded, and the
historical prototype is not claimed to have proved the later cutoff filter.
P5 also snapshots the ordered exact tenant-scoped terminal-row fingerprint for that trace—event IDs plus required
status/root status—and append CAS requires it to remain the same successful singleton. This closes the independent
ORC race where a duplicate/changed completion appears after policy while Ontology coordinate B remains unchanged.

### P-9P3 — trace-bounded frontier cutoff and terminal-fingerprint CAS

Question: does refinement B actually preserve one causal frontier under late delivery, cutoff-relative recovery,
public-current versus internal-bounded reads, and an independent ORC terminal race on every available Grain v3
adapter?

Status: **complete 5/5 and independently accepted.** The historical throwaway logic prototype deterministically showed post-cutoff intake during
read is excluded without bounded coordinate drift, pre-cutoff terminal work reconciled during read changes B and
rejects before policy, unresolved pre-cutoff work blocks, post-cutoff recovery does not settle a pre-cutoff failure,
and pre-cutoff recovery does. Public P4 must still show all current evidence. A duplicate/changed evaluation terminal
after policy must lose exact fingerprint CAS while B stays unchanged. Replay and concurrent first writers must
converge. Identical UUIDv7 cutoff schedules were run on in-memory and SQLite; LMDB/PostgreSQL-capable v3 adapters were
classified unavailable from the resolved runtime rather than inferred green.

Fresh `/inspect-orc` reproduced and adversarially accepted the normalized transcript, adapter matrix, hashes, missteps
and mock/stub/TODO/skip inventory. P-9P3 owns `0 obligations` and changed no production/protected/spec/handoff files.
Its verified untracked wipe-me source was deleted and is not recoverable from Git. EV-9P5 is ready for scoped
propagation; its handoff remains JIT-only after an independently accepted genuine RED.

The accepted capture had byte-identical normalized transcript SHA-256
`d0a7cf39956e3793fdd4d3049645950e63aa006babd8c9d077f58edd4b894bee` across three isolated JVMs. Raw occurrence
provenance joins to the owning attempt/acceptance terminal before cutoff filtering and the production P4 composer.
Inside the same `evaluate-once!` attempt, real pre-cutoff reconciliation during the composed-ledger read drifts B and
rejects before policy; genuinely post-cutoff intake leaves A=B, runs policy once, and changes current but not bounded
P4. CAS derives B/T only from its atomic snapshot; independent B-only and T-only post-policy adversaries each conflict
with the other dimension stable and write zero results. The atomic union/reducer enumerates all 18 ratified coordinate
families; table-driven prototype mirrors cover every label with synthetic pre-cutoff owner IDs without claiming
production-command coverage. Actual schema-valid Source-refused and Container-selection rows prove authoritative
evolution-run tags, exact pre-cutoff inclusion, cross-run and cross-tenant exclusion, and correct after-cutoff structural
exclusion with B/T stable. All ten schedules pass on real Grain v3 in-memory and SQLite stores, with normalized state after every successful mutation,
while LMDB is classified as a cache rather than an event
store and PostgreSQL v3 is absent from the resolved classpath. The historical hashes are retained in the P-9P3 issue;
That pre-implementation checkpoint left DET-E2E-169 unchecked and coverage at
`84 obligations, 71 covered, 13 uncovered`.

The ratified EV-9P5 bridge keeps the existing evaluation reconciliation operation and adds no frontier query. Exact
replay returns the stored embedded frontier/catalog first. A first write sandwiches every settlement projection and
the bounded internal ledger between equal cutoff-filtered ordered tenant/run event-ID coordinates, invokes the pinned closed-shape v1 policy,
then appends evaluation → frontier → catalog → Producers → exclusions once under CAS requiring both coordinate and
terminal-fingerprint equality, with no internal retry. Question
detail exposes the frontier only below an evaluation and its catalog; `get-evolver-run` owns run-level frontier
navigation. The EV-9P dossier and P5 issue hold the exact event set, settlement predicates, policy expansion and
rejected alternatives for propagation.

EV-9P5 is now implemented and accepted by fresh `/inspect-orc`: the updated aggregate passed twice at
`27 tests / 1,005 assertions`, both added settlement guards passed twice at `2/79`, P1–P4 passed at `4/1,389`, and
`/weed` reports `8 obligations, 8 covered, 0 uncovered`. DET-E2E-169 is closed and coverage is now
`84 obligations, 79 covered, 5 uncovered`. This was the checkpoint that unblocked EV-9A regeneration from P5's real
frontier API. EV-9A then reached `38 obligations, 38 covered, 0 uncovered`; every regenerated public tracer was
independently inspected, and DET-E2E-170 remains open rather than being inferred complete from narrower coverage.
EV-9B Start success was independently accepted at the pre-replay `29 obligations, 7 covered, 22 uncovered` checkpoint. Its combined public
proof passed twice at `6 tests / 134 assertions`, the exact adjacent EV-6/EV-9A set passed twice at `17 / 293`, and
the cache guard passed at `1 / 27`. The subsequently tended explicit replay contract added three obligations; after
the accepted Complete `.5` tracer, EV-9B first reached `30 obligations, 24 covered, 6 uncovered` and EV-9 reached
`117 / 62 / 55`. Exact
replay and changed-tuple conflict are independently accepted through the faithful Start/Create/Replay router. All
EV-9B-owned Start failures, evidence-derived Complete success, already-completed rejection, exact focal-trace enforcement, terminal-success enforcement, and unique resulting-Evaluation enforcement are accepted.
Complete failure `.2` remained uncovered without a generated tracer because its incomplete-Intervention/non-claimed-
Producer precondition was not reachable through the then-accepted public APIs. EV-9C RecordFailure has now landed
and been independently inspected as the exact `claimed → failed` dependency. Failure `.2` can therefore be propagated
from the real signatures. The helper-redundancy
audit found that former `.6`–`.8` merely repeated the non-null helper's same-run, same-Question, strict-descendant,
post-terminal definition, so no lawful public counterexample exists and no unreachable tracer was generated. Those
clauses are removed; former system-failure `.9` is current `.6` and independently covered. The target-specific
invariant is also independently accepted. The final Complete `.2` tracer now uses the accepted EV-9C RecordFailure
boundary to leave the Intervention incomplete while its owning Producer becomes failed; Complete rejects
`producer-not-claimed` before effects, and omission-only sensitivity advances to `focal-not-successful`. EV-9B is
complete at `27 / 27 / 0`. EV-9C's first RecordFailure guard is independently accepted: a lawful first failure changes
the exact Producer to failed, a distinct second command rejects `producer-not-claimed` without effects, and omitting
only the first transition makes the second succeed. The next RecordFailure guard is independently accepted through
two distinct real runs and focal failures: run B's failure is rejected against run A on `failure-run-mismatch`, while
changing only that identity to run A's lawful failure succeeds. The exact focal-lineage guard is also independently
accepted in one run: a real same-run sibling failure outside the Intervention subtree rejects `failure-outside-focal`
without effects, while changing only the submitted identity to the lawful focal failure succeeds. EV-9 is now
`109 / 69 / 40`. The remaining 40 are EV-9C's 14 automatic-close, optional-field and exhaustion-invariant obligations; EV-9D's 21 authorized Review closure and
fencing obligations; and EV-9I's five cross-slice surface/invariant obligations. The reverse integration dependency
never blocked EV-9C: EV-9B Complete supplied the terminal facts EV-9C needed, and the landed EV-9C transition supplied
EV-9B's final lawful guard fixture.

## Spec impact

P-3 strengthened `surface-guarantee.SemanticMemory.RetrySafeMutation` and
`surface-guarantee.SemanticMemory.CanonicalEvolutionOperation` in `specs/ontology.allium`. It added requested
execution identity, durable result recovery, compatible start-or-join, uniqueness, and loud conflict behavior to
`specs/orc-service.allium`. At that P-3 checkpoint both specs checked and analysed with zero errors and zero process
findings against 138 information diagnostics and 28 warnings. The ORC plan now emits 165
obligations. The Source-input correction first brought the ontology plan to 461, the tended P-4 Carry-forward
protocol brought it to 475, the tended EV-5 terminal/exit-gate protocol brought it to 530, and the ratified EV-6
reservation protocol brought it to 532, and duplicate-dimension admission rejection now brings it to 535. The current
EV-7 extraction-accounting protocol replaces four coarse attempt/failure obligations with 83 precise obligations,
bringing the plan to 614. Cause-consumption revalidation adds 12 EV-7B obligations, bringing the EV-7B checkpoint to
626. EV-7C's ratified root-request entity, request uniqueness/creation guards, and run-wide degradation completion
guard add four obligations, and the explicit durable-request prerequisite on mandatory terminalization adds one
more, bringing the EV-7C checkpoint to 631. EV-8's tended immutable-quarantine, Review-hold, terminal
review-required, corrective-run, single-outstanding-hold, concrete reviewer identity/authorization, representable malformed occurrences, coordinate-stable replay-safe draft identity, exact governing Model-spec-revision provenance, run-wide unique Source admission, exact corrective-terminal correlation, hold-reconciliation, and exact accepted-draft attribution model brings the EV-8 checkpoint to 739. EV-9's run-owned Question evaluations, run-pinned versioned Producer catalog, canonical structural-superset candidates and exclusions, exact scoped recipes, latest-result frozen Producer exhaustion, single-use reservation/trace attribution, server-derived completion, deterministic refusal, claimed-work closure fencing, exact evaluation replay, and direct exact-replay-safe CQ review closure first brought the plan to 837. The exact EV-6 reservation-identity and replay prerequisite then brought the pre-EV-9P checkpoint to 843.
EV-9P added 84 obligations to the standing 843-ID pre-EV-9P ledger, producing the historical 927-ID checkpoint.
EV-9A's later tended removal of four redundant evaluation preconditions and one non-public replay-failure partition
first brought the ontology plan to 922. The explicit EV-9B Intervention replay contract then added three obligations,
bringing that historical checkpoint to 925; subsequent faithful Start/Create/Replay router tending removed two
non-public discriminator failures, producing the 923-obligation checkpoint. Removing the three Complete guards that
were tautologically entailed by `resulting_question_evaluation` produced the 920-obligation checkpoint. Removing the
undefined v1 Producer-refusal field and rule then produced the historical 915-obligation checkpoint. The
current diagnostic baseline is 168 across all specs (135 information, 33 warnings) and 94 for ontology (89
information, 5 warnings); both have zero errors and zero process findings and remain warning-bearing, not clean.
DET-E2E-193 independently confirms that this tended field removal reached the closed raw event schema, emitted event,
version-7 Question reducer, and complete four-recipe public Producer projection while leaving Source-pass refusal
unchanged. It reconciles EV-9A's existing Producer entity-fields obligation and does not change `109 / 69 / 40` or
EV-9C's `18 / 4 / 14` accounting.
The automatic-close reachability prototype then proved the completion-only moving frontier unreachable when every
evaluation-scoped occurrence starts available. The ratified repair preserves evaluation-scoped identities,
membership, and input digest while adding explicit semantic-recipe version/digest fields to Producer and Intervention.
Carry-forward requires equal versions and byte-identical reconstructed canonical bodies; the digest is only an
index/integrity check, reconstruction uses frozen facts, and unresolved ledger references fail closed. Claimed or
failed work is never overwritten, changed semantic input remains available, and
the latest resulting evaluation remains closure authority. This deepens existing
Complete-success and frozen/exhaustion obligations, so the 915-ID plan does not change. The expanded Complete-success
obligation reopens one EV-9B credit pending propagation. The same delta expands
`rule-success.EvaluateCompetencyQuestion` for completion-before-future-catalog creation, reopening one EV-9A credit;
the already-uncovered EV-9C frozen/exhaustion invariant is not counted twice. The new fields expand existing entity
obligations rather than adding IDs. At that checkpoint EV-9A was `38 / 36 / 2`, EV-9B was `27 / 25 / 2`, EV-9C
remained `18 / 4 / 14`, and EV-9 was `109 / 65 / 44`.
The final DET-E2E-194 lifecycle-CAS safeguard then proved through authorized public histories that later exact-semantic
Producer occurrences retain claimed and failed states when baseline completion arrives. The focused test passes at
`1 / 106`; removing only the production `available` guard produces exactly three status failures before byte-exact
restoration, and the complete five-test matrix passes at `5 / 338`. It closes the expanded Intervention entity-fields
and Complete-success obligations. At that checkpoint, accounting was EV-9A `38 / 36 / 2`, EV-9B `27 / 27 / 0`, EV-9C
`18 / 4 / 14`, and EV-9 `109 / 67 / 42`. DET-E2E-195 remains the separate completion-before-future-evaluation case.
DET-E2E-195 subsequently passed fresh `/inspect-orc` twice at `1 / 69`, with the full shared DET-E2E-194 matcher
matrix green at `5 / 338`. A temporary `1 / 53` injected-seam probe proved run/Question-scoped completion fencing:
unrelated completion is ignored, related completion after the stale decision loses CAS without partial Evaluation
facts, and a fresh retry snapshots completed. A rejected first probe run exposed a harness issue—preparing the
unrelated scenario second advanced a shared behavior version—rather than a production defect. Removing exact body
and byte comparison made the collision control fail exactly `1 / 55`; byte-for-byte restoration returned it green.
EV-9A is now `38 / 38 / 0`, EV-9B is `27 / 27 / 0`, EV-9C remains `18 / 4 / 14`, and EV-9 is `109 / 69 / 40`.
The earlier plan and diagnostic counts above remain historical checkpoints.

DET-E2E-196 subsequently passed fresh `/inspect-orc` twice at `1 / 78` after strengthening its stale whole-run
oracle to require exact non-Question run preservation and authoritative nested/live/replayed Question agreement at
`answerable-by-landed-graph=false`. The public-command CAS probe passed at `2 / 80`, and a twelve-case selector attack
exposed then verified the repair for missing frozen-catalog result-digest integrity. A reducer mutation caused exactly
the two expected agreement failures before byte-exact restoration; the explicitly enumerated safe EV-9 surface passes
at `9 / 567`. This accepts only `entity-optional.CompetencyQuestion.answerable_by_landed_graph` and
`rule-success.CloseUnanswerableQuestion`. Accounting at that checkpoint was EV-9A `38 / 38 / 0`, EV-9B `27 / 27 / 0`,
EV-9C `18 / 6 / 12`, and EV-9 `109 / 71 / 38`; all eleven Close failure guards and the whole exhaustion invariant
remained open. The subsequent accepted tautology tending removed only the non-observable `question.run = run` Close
precondition and reordered current semantic guard IDs: `.1`–`.8` remain EV-9C, answerability fencing is `.9` under
EV-9D, and the two intake guards are `.10/.11` under EV-9C. No DET-E2E-197 was created. The current plan is 914 unique
obligations; EV-9C was `17 / 6 / 11`, EV-9 was `108 / 71 / 37`, ten Close failure guards remained, and EV-9D remained
21. DET-E2E-197 then independently accepted current Close failure `.1` through public run-scoped Question and
Question-scoped Intervention lookup, with one-field controls proving each ownership conjunct. Current accounting is
EV-9C `17 / 7 / 10`, EV-9 `108 / 72 / 36`; nine Close failure guards plus the exhaustion invariant remained.
DET-E2E-198 then independently accepted current Close failure `.2`: the same public Close command rejects without the
target's durable completion account and succeeds only after its real Complete transition. Current accounting is
EV-9C `17 / 8 / 9`, EV-9 `108 / 73 / 35`; eight Close failure guards plus the exhaustion invariant remain.
DET-E2E-199 then independently accepted current Close failure `.3` using real target-versus-sibling accepted Concept
growth. Current accounting became EV-9C `17 / 9 / 8`, EV-9 `108 / 74 / 34`; seven Close failure guards plus the
exhaustion invariant remained. DET-E2E-200 then independently accepted current Close failure `.4` through published
`unknown → pass` rejection and otherwise-identical `unknown → unknown` lawful closure. Current accounting is EV-9C
`17 / 10 / 7`, EV-9 `108 / 75 / 33`; failures `.5`–`.8`, `.10`, `.11` plus the exhaustion invariant remain.
DET-E2E-201 then independently accepted current Close failure `.5`: one real later successful run-child Evaluation
causes the completed Intervention's causal result to become penultimate while all four exact semantic recipes carry
forward completed. The stale public Close rejects without effects and the no-later control closes. Current accounting
is EV-9C `17 / 11 / 6`, EV-9 `108 / 76 / 32`; failures `.6`–`.8`, `.10`, `.11` plus the exhaustion invariant remain.
DET-E2E-202 then independently accepted current Close failure `.6`: one older claimed Producer blocks an otherwise
lawful Close until its real Intervention completion carries exact-semantic-recipe completion through the Question.
DET-E2E-203 then independently accepted current Close failure `.7`: the exact latest frozen four-recipe catalog keeps
one projected Producer available and rejects without effects, while the paired five-catalog, `20`-Producer completed
control closes. Fresh inspection hardened exact identities, semantic recipes, raw membership and digest reconstruction,
made the guard-removal mutation fail exactly `4` assertions, and passed DET-E2E-196–203 at `8 / 717`. Current accounting
is EV-9C `17 / 13 / 4`, EV-9 `108 / 78 / 30`; failures `.8`, `.10`, `.11` plus the exhaustion invariant remain.
DET-E2E-204 then independently accepted current Close failure `.8`: one real public EV-7 failure below a completed
non-target Intervention focal rejects automatic Close, while the same failure behavior as a direct run-root sibling of
every Question focal permits Close. The tracer passed twice at `1 / 101`, the Close surface passed at `10 / 820`, and
the `.8` guard-removal mutation failed exactly `6` assertions before byte-exact restoration. Current accounting is
EV-9C `17 / 14 / 3`, EV-9 `108 / 79 / 29`; failures `.10`, `.11` plus the exhaustion invariant remain.
DET-E2E-205 and DET-E2E-206 then independently accepted the unresolved and unrecovered Producer-input cutoff guards
through exact public terminal/account schedules, bringing EV-9C to `17 / 16 / 1` and EV-9 to `108 / 81 / 27`.
DET-E2E-207 finally accepted the whole frozen membership/exhaustion invariant after inspection rejected and repaired
its first self-fulfilling oracle. The hardened direct public Grain tracer passed twice at `1 / 180`, the full
DET-E2E-196–207 Close surface passed at `12 / 1,256`, and carry-forward, exact-catalog and Close-CAS mutations failed
before byte-exact restoration. EV-9C is complete at `17 / 17 / 0`; EV-9 is now `108 / 82 / 26`.

DET-E2E-208 then independently accepted the first authorized human Review write for an empty-Producer Question. The
unchanged generated tracer passes twice at `1 / 36`; a durable `4 / 54` inspection suite proves closed caller input,
trusted-context authorization, exact event identity/tags, synchronized one-winner CAS races and unrelated-run
non-interference. Inspection exposed and repaired a tenant-global ReviewDecision CAS fingerprint that falsely
conflicted with an unrelated run. Narrowing only to the Question then allowed the same identity to land concurrently
on two different Questions. The final coordinate retains the complete target-run fingerprint and separately tracks
only tenant-wide facts sharing the exact decision identity. A reducer mutation caused exactly three live/nested/replay failures before
restoration. Exactly six obligations are accepted: EV-9D was `21 / 6 / 15`, and EV-9 was `108 / 88 / 20`; replay,
rejection, identity-invariant and post-close-fence obligations remained open at that checkpoint. The subsequent
accepted tautology investigation removed only Review's redundant `question.run = run` specification precondition:
run-scoped public lookup rejects a foreign-run Question before the guard, while production retains ownership checks as
defense in depth. No separate tracer was created for the tautology and DET-E2E-208 keeps exactly six credits. At that
checkpoint EV-9D was `20 / 6 / 14` and EV-9 was `107 / 88 / 19`.

DET-E2E-209 then independently accepted only the exact trusted-authorization failure through missing, non-true and
wrong-scope capability decisions plus one exact true control. DET-E2E-210 subsequently accepted only the nonblank-
reason failure. Its inspection exposed a real U+00A0 gap: Clojure's `str/blank?` excludes non-breaking spaces, so an
NBSP-only reason had authorized and landed. The strengthened public tracer and Review-specific schema/handler
predicate now reject absent, malformed and Unicode-space-only reasons before public authorization while preserving
the accepted ` x ` reason byte-for-byte. Schema-only and combined schema/handler mutations failed; handler-only
removal remained green because the public schema is authoritative, so no private routing claim is made. DET-E2E-211
then independently accepted only the Question-wide no-system-failure guard: a real EV-7 failure strictly below a
completed Intervention focal rejects Review without effects, while the same failure as a direct run-root sibling
permits Review with one completed and three still-available latest-catalog Producers. The tracer passed twice at
`1 / 104`; bypassing only the failure classifier caused `6` exact failures, a real failure appended inside the
pre-append seam made the stale Review lose CAS with zero Review facts, and foreign-tenant calls remained isolated.
The empty/no-focal ambiguity remains separately uncredited. DET-E2E-212 then accepted only the Question-wide
claimed-Producer guard. Inspection strengthened the public tracer against hidden duplicate occurrences and effect
calls, passed it at `1 / 74`, passed the bounded Review surface at `9 / 314`, and made a guard-only mutation fail at
`23 / 74` before byte-exact restoration. Public completion removes the claim and Review succeeds with the latest
catalog still `{completed 1, available 3}`, so no automatic-Close exhaustion behavior is credited. Current accounting
is EV-9D `20 / 10 / 10` and EV-9 `107 / 92 / 15`. DET-E2E-213 then independently accepted only the
already-unanswerable guard. One distinct Review rejects before effects after Review A closes the target, while the
same still-unused identity succeeds on an equivalent open control and a fresh-state stale Review loses CAS after a
first Review lands. The unchanged tracer passed twice at `2 / 56`, the Review-only surface passed at `11 / 370`, and
an isolated answerability-guard bypass caused `15` failures. Current accounting is EV-9D `20 / 11 / 9` and EV-9
`107 / 93 / 14`; identity, replay and post-close fencing remain open. DET-E2E-214 then independently accepted only
the tenant-wide decision-identity exclusion guard. Its public two-run tracer passed twice at `1 / 50`; a guard bypass
landed two raw facts for one identity and failed `16` assertions, while a guard-order mutation remained green and
therefore did not pin Replay routing. DET-E2E-215 subsequently accepted only exact ReviewDecision entity creation.
Inspection strengthened the generated tracer with a single-call clock oracle, UUIDv7 event-versus-decision identity
separation, unique append IDs, and paired per-projection neighboring-state preservation. The repaired tracer passes
twice at `1 / 35`, the complete Review-only surface passes at `13 / 455`, and decision-event and reducer-body
mutations fail before fresh-JVM restoration. A no-credit shared-store probe confirms foreign-tenant isolation before
authorization. DET-E2E-216 then independently accepted only exact immutable-tuple Replay. Inspection repaired its
green-hidden broad-read defect so the router now performs a tenant-scoped Review-event-only identity read before any
mutable eligibility snapshot; the frozen tracer passes twice at `1 / 21`, its no-credit immutable-first safeguard
passes with it at `2 / 31`, and the complete Review surface passes at `15 / 486`. Missing/different reviewers and
duplicate identity facts fail closed before hostile authorization, decision-clock or append-hook capabilities, while
an exact retry returns stored evidence with public `:events []`. A predicate mutation caused the intended three
Replay-result failures before restoration. The stale DET-E2E-214 authorization count was repaired to `[1 0 1]`
without changing its identity-exclusion obligation. At that checkpoint accounting was EV-9D `20 / 14 / 6` and EV-9
`107 / 96 / 11`; changed-tuple Replay rejection, the Review identity invariant, and post-close fencing remained open.
The subsequent no-DET-E2E-217 investigation proved Replay's explicit existence precondition was not independently
falsifiable: absence fails the exact replay predicate and selects first-write behavior. Tending removed only that
redundant clause and renumbered the retained changed-tuple failure from `.2` to `.1`. The current plan is `912 / 912`;
EV-9D was `19 / 14 / 5`, and EV-9 was `106 / 96 / 10`; no unreachable test was generated. The later actual
DET-E2E-217 independently accepted only the retained changed-tuple failure: its public two-run tracer passed twice at
`1 / 30`, the Review surface passed at `16 / 516`, and one-at-a-time coordinate, reviewer and reason predicate
mutations each failed before runtime restoration. Exact Replay remains the effect-free control, every mismatch reads
only tenant-scoped immutable Review facts before conflict, and the full state remains unchanged. `/weed` finds
alignment; Allium remains `912 / 912`, warning-bearing checks `94` and `168`, zero errors and zero findings. Current
accounting is EV-9D `19 / 15 / 4` and EV-9 `106 / 97 / 9`; the identity invariant and three post-close fences remain.
DET-E2E-218 then independently accepted only the tenant-scoped Review identity invariant. The focused public Grain
tracer passed repeatedly at `1 / 40`, and the complete explicit Review surface passed at `17 / 556`. A real
same-identity race across two open Questions lands exactly one winner; a fresh ID closes the loser, exact replay is
effect-free, and all raw/live/list/run-nested/rebuilt views agree. The direct pairwise oracle rejects a synthetic
duplicate-ID control, while a second tenant sharing the same physical store lawfully reuses the stable ID without
cross-tenant visibility. A run-scoped CAS mutation landed both forbidden facts and caused `11` focused failures
before byte-exact restoration. `/weed` finds alignment; Allium remains plan `912 / 912`, warning-bearing checks `94`
and `168`, and zero process findings. Current accounting is EV-9D `19 / 16 / 3` and EV-9 `106 / 98 / 8`; only the
three post-close fences remain.
DET-E2E-219 then independently accepted only the post-close Start fence. Its frozen public Review race passes
repeatedly at `1 / 86`, and the bounded Start/automatic-Close/Review-race surface passes at `7 / 268`. Direct and
stale Starts both reject after the target Question closes, with the stale selection losing the exact tenant-scoped
v3 CAS and preserving every asserted raw and projected view; an open unrelated-run control succeeds. Removing the
Review closure arm restores five failures, while a tenant-global predicate breaks the unrelated-run control with
three failures. A real public automatic-Close journey also rejects its stale Start, but lawful catalog exhaustion
means the existing Producer-use CAS independently enforces that outcome, so the automatic closure arm is retained as
defense-in-depth rather than extra evidence or credit. `/weed` finds the ordinary answerability guard and immutable
event CAS aligned. Allium remains plan `912 / 912`, warning-bearing checks `94` and `168`, zero errors and zero
findings. Current accounting is EV-9D `19 / 17 / 2` and EV-9 `106 / 99 / 7`; only Evaluate and automatic-Close
post-close fences remain.
DET-E2E-220 then independently accepted only the post-close Evaluate fence. The frozen public Review race passes
twice at `1 / 40`; the stale selected Evaluation loses exact tenant-scoped CAS with zero result or transaction and
complete asserted projection preservation, while direct post-close rejection precedes policy and append effects.
Removing the Review arm reproduces exactly seven failures. A durable no-credit public automatic-Close race also
lands Close between selection and append and rejects the stale Evaluation; removing only that arm fails the
inspection tracer. An unrelated-run Review closure leaves the selected target valid, while tenant-global broadening
fails that control. The bounded surface passes at `6 / 287`. Inspection root-caused its initial false Close failure
to a mismatched injected behavior version and corrected the harness to use the real default catalog capability.
`/weed` finds alignment; Allium remains plan `912 / 912`, warning-bearing checks `94` and `168`, zero errors and zero
findings. Current accounting is EV-9D `19 / 18 / 1` and EV-9 `106 / 100 / 6`; only the automatic-Close fence remains.
DET-E2E-221 then independently accepted only the post-close automatic-Close fence. The exact ordered four-recipe
public lifecycle reaches the outer Close seam once; Review closes the Question; direct and stale automatic Closes
both conflict without another ontology fact or ontology-owning/empty transaction and preserve every asserted raw,
live, list, nested, rebuilt, Evaluation, catalog, Producer, reservation, intake and tick view. An open control closes.
Inspection repaired the original test's ontology-only transaction oracle, and removing Review from the automatic
Close snapshot/CAS reproduced exactly six failures before byte-exact restoration. The hardened tracer passes at
`1 / 76`, the bounded related surface at `9 / 419`, and `/weed` finds alignment. Allium remains plan `912 / 912`,
warning-bearing checks `94` and `168`, zero errors and zero findings. EV-9D is complete at `19 / 19 / 0`; EV-9 is
`106 / 101 / 5`, and EV-9I is unblocked for its five owned whole-contract obligations.

DET-E2E-222 then accepted the final EV-9I whole-contract slice. Its hardened public Grain/ORC tracer passes twice at
`1 / 155`, and the explicit safe manifest inventories all 101 prior IDs exactly once while 81 unique namespaces
reproduce `92 tests / 4505 assertions`. The tracer verifies public Question evidence, real four-Producer catalog and
reservation lifecycle, both closure paths, exact Review replay/conflict, Producer failure, attributed system-failure
fencing, equal-run/foreign-run/tenant ownership, projection rebuild and actual local-file value hydration. Optional
ranking is only a non-authoritative order over frozen candidates; the landed durable model output is the verbatim
Evidence gap, not a separate ranking artifact. Six reversible oracle mutations produce seven intended failures.
`/weed` finds alignment; Allium remains `912 / 912` with warning-bearing `94` and `168` diagnostics and zero process
findings. EV-9I is `5 / 5 / 0`; EV-9 is `106 / 106 / 0`.

EV-5B cycle zero then accepted only the permanent `evaluate-evolution-exit! ctx run-id` boundary. Fresh inspection
reproduced the wrapper-removal compile RED, restored and passed the frozen tracer twice at `1 / 1`, and verified the
exact tenant guard, command keyword, run-only payload, helper-authored transport identity/time, and real in-memory
Grain `not-found / "Unknown Command"` result with `0 -> 0` events. No exit schema, handler, event, reducer, read
model, query, fallback, sentinel, TODO, stub, skeleton, or placeholder exists. DET-E2E-223 stays unchecked and EV-5B
remains **34 obligations, 0 covered, 34 uncovered**; the next phase is behavioral propagation for unlinked and linked
in-flight not-ready results, with a JIT handoff only after a genuine independently accepted assertion RED.

DET-E2E-224 then accepted the two not-ready success rules. The frozen public tracer passes repeatedly at `1 / 12`
over a real pre-dispatch crash window and a canonical published ORC workflow held at a running code node. Both
internal results omit `:command-result/events`; an instrumented real Grain processor records zero append calls, and
the public adapter alone exposes `:events []`. Raw ontology facts, empty/domain transactions, the Evolution record,
and the linked tick remain unchanged. Unknown and foreign-tenant identities are not-found, tenantless access is
forbidden, and non-running, missing/corrupt-tick, completed, and cancelled states fail closed. Independent mutations
of the unlinked and in-flight branches each produce exactly one intended DET224 failure before fresh-JVM restoration.
The closed command admits only transport identity/time, exact command name, and run identity. `/weed` finds the two
rules aligned; the other 32 EV-5B obligations remain aspirational design for later vertical slices. Allium remains
plan `912 / 912`, with warning-bearing ontology `94` (`89` information, `5` warnings) and all-spec `168` (`135`
information, `33` warnings), zero errors and zero findings. EV-5B is **34 / 2 / 32**; DET-E2E-224 claims only
`rule-success.RejectUnlinkedEvolutionExitEvaluation` and
`rule-success.RejectInFlightEvolutionExitEvaluation`.

The next `/tend` pass resolved the only remaining EV-5B shape question. ORC durably exposes terminal trace status but
no typed exit-gate-result artifact; the latter existed only as an undefined spec predicate and made evaluation
readiness circular. The ratified spec now dispatches evaluation whenever the linked trace is durably terminal and
derives classification from domain projections. Removing the unreachable cause-specific not-ready rule removes
exactly five stable IDs: the ontology plan is **907 / 907**, EV-5B is **29 / 2 / 27**, and the warning-bearing
diagnostic baselines remain ontology `94` (`89` information, `5` warnings) and all-spec `168` (`135` information,
`33` warnings), with zero errors and zero process findings. No DET-E2E-225, durable exit-result artifact, or ADR was
created; terminal propagation proceeds from the real public trace and producer projections.

DET-E2E-225 then accepted the terminal dispatch and only that dispatch. Completed and cancelled linked traces emit
one closed-schema appendable fact through the public Run-only boundary; Grain alone adds durable ID/timestamp, and
tenant/run/tick CAS makes duplicate, concurrent, and retry calls conflict after one fact lands. The Evolution
projection remains unchanged and no classification fields are authored. Fresh `/inspect-orc` ran DET225 twice at
`1 / 10`, DET224 at `1 / 12`, and the schema/cancelled/concurrency probes twice at `3 / 34`; restoring the prior
terminal conflict reproduced the exact `8 pass / 2 fail` RED before byte-exact restoration. A first test oracle had
incorrectly required returned appendable and persisted events to be byte-identical, leading to a temporary adapter
readback workaround. Pinned Grain-source diagnosis corrected the harness and removed that workaround. `/weed` finds
the dispatch aligned, while all 26 classification obligations remain aspirational design. Allium stays `907 / 907`
with the recorded warning-bearing baselines and zero errors/findings. EV-5B is now **29 / 3 / 26**.

The next classifier propagation initially mistranslated that identical fixture as MissingMandatoryStage and required
dispatch plus Terminal in one command transaction. `/inspect-orc` rejected it twice: the SourcePass was still
`pending`, and the atomic contract contradicted DET225's synchronous dispatch-only contract. A wipeable logic
prototype compared atomic and reactive state machines through restart and duplicate delivery, selecting the existing
Grain convention: commands emit durable facts and processors react. The prototype and invalid handoff were deleted.
Corrected DET-E2E-226 preserves the one-event command result, then starts the single topic-selected processor through
real persisted catch-up. Fresh inspection passes DET226 twice at `1 / 38`, adjacent coverage at `5 / 56`, and the
Review/natural race at `1 / 11`; registration removal reproduces the exact one-failure RED, while restart/stale,
wrong-trace, and foreign-run probes preserve one correctly scoped Terminal. Only
`rule-success.FailRunOnUnlandedSource` is accepted. EV-5B is now **29 / 4 / 25**.

The next tracer froze the classifier's first `requires` failure. Redelivering the exact durable dispatch after the
first Terminal initially called the finalizer again; its empty event result caused Grain to append an empty
transaction. DET-E2E-227 now passes twice at `1 / 22` because the real processor reads the Run projection and gates
command dispatch on exact `running` lifecycle. The bounded DET224–227/dispatch surface passes at `6 / 94`, and
removing only that guard reproduces the accepted `18 pass / 4 fail` RED before byte-exact restoration. Only
`rule-failure.FailRunOnUnlandedSource.1` is accepted. EV-5B is now **29 / 5 / 24**.

A proposed next DET-E2E-228 was already green but failed adversarial inspection. It asked the pending-Source fixture
to exclude MissingMandatoryStage; however, exit evaluation has no MissingMandatoryStage classifier to exclude.
Removing only the Source predicate yielded `complete / goal-satisfied`, and the proposed “not
mandatory-stage-failed” oracle still passed. The duplicate DET226 tracer and checklist entry were deleted. Its
failure clause waits for the success classifier; EV-5B remains **29 / 5 / 24**.

After EV-8R supplied the real reconciled SourcePass seam, DET-E2E-235 accepted the missing-mandatory-stage success
classifier. One public reconciled SourcePass, no Review or confirmed Fragmentation, completed `:export`, and missing
`:survey` produce one immutable `failed / mandatory-stage-failed / survey` Terminal through the ordinary exit
dispatch and registered processor. Fresh inspection passes the bounded surface twice at `11 / 303`; disabling only
the missing-stage predicate restores the exact two-failure RED and byte-exact restoration. EV-5B is now **29 / 6 /
23**. DET-E2E-236 then isolates canonical ordering with multiple missing mandatory stages. Independent inspection
accepts its reverse-input/set-order proof and exact two-failure canonical-vector mutation, advancing EV-5B to **29 /
7 / 22**. DET-E2E-237 next targets only `rule-failure.FailRunOnMissingMandatoryStage.1` by replaying exit evaluation
after the missing-stage Terminal and requiring no new fact, empty transaction, or projection mutation.
Independent inspection accepts DET237 at `1 / 25` twice and the bounded surface at `10 / 285`. A precheck-only
mutation is masked by the dispatch CAS; disabling both interchangeable defenses while preserving Terminal CAS leaves
DET235 green and produces exactly five DET237 failures through a second dispatch and changed history. The initial
provisional rejection was corrected under the DET230 defense-in-depth precedent. EV-5B advances to **29 / 8 / 21**.
DET-E2E-238 next isolates `rule-failure.FailRunOnMissingMandatoryStage.2` with every configured mandatory stage
durably complete.

Independent inspection accepts DET238 at `1 / 29` twice and the restored DET234 plus DET235–238 surface at `11 /
301`. The public journey proves an empty mandatory-minus-completed set and an otherwise unobstructed reconciled run;
raw facts, singleton transactions, and projection agree on `complete / goal-satisfied`. A narrow false-positive
mutation yields three DET238-only failures while prior accepted behavior remains green, then restores byte-exactly.
EV-5B advances to **29 / 9 / 20**. DET-E2E-239 next isolates
`rule-failure.FailRunOnMissingMandatoryStage.3` by proving confirmed Fragmentation wins over a simultaneous missing
mandatory stage.

DET-E2E-239 is now propagated and RED twice at `1 / 24`, with `16 pass / 8 fail` each time. The intended authorized
finding command is currently unregistered, so no durable finding or projection entry exists and the established
missing-stage classifier wins. Source audit confirms the absent command, event schema, and Run reducer are the
product gap; EV-5B remains **29 / 9 / 20** pending implementation and independent inspection.

DET-E2E-239 and DET-E2E-240 are independently accepted. The sequential public tracer proves confirmed
Fragmentation wins over one missing mandatory stage; the deterministic v3 append gates prove both stale-read
interleavings serialize on one run-tagged finding/Terminal frontier. DET240 passes twice at `2 / 28`, DET239 passes
at `1 / 24`, and restored DET235–240 passes at `7 / 162`. Removing only the finalizer's Fragmentation CAS input
produces exactly `25 pass / 3 fail`, then commands restore byte-exactly. EV-5B advances to **29 / 10 / 19**.
`/weed` also identifies one spec bug for orchestrator `/tend`: `RecordFragmentationFinding` must require a running
Run, matching the accepted fail-closed implementation boundary.

No other slice currently has an unresolved shape or state-machine question. If implementation exposes one, stop and
classify it; do not quietly grow a prototype or widen a slice.

## Standing ownership and inspection rules

- The orchestrator is the only `.allium` writer. Subagents report divergences; they never tend the spec.
- `CONTEXT.md` owns names, ADRs own surprising hard-to-reverse rationale, and the spec owns required behavior.
- `/weed` is check-only during delegated slices. Any update mode is orchestrator-only.
- The diagnostic baseline is not called “clean”: compare errors, warnings, info, and process findings with
  `specs/COVERAGE.md`.
- EV-14 performs the standing whole-spec integration audit. EV-15 is the current real SIO/embedding/store proof; old
  DSCloj or legacy-builder captures cannot satisfy it.
- No commit, stage, deploy, or cleanup occurs unless explicitly requested.
