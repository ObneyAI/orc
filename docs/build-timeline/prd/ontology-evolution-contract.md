# PRD — one durable ontology Evolution workflow

**Status:** local, ratified, ready for obligation-mapped slicing.

**Source of truth:** `specs/ontology.allium` and `specs/orc-service.allium`, especially the canonical Evolution
surface, durable requested-execution start-or-join, `EvolverRun`, Container extraction attempts, Model-spec revisions,
review facts, CQ interventions, retrieval/SHACL profiles, and completion
invariants—especially `CompetencyQuestionProgressIsTargetSpecific`,
`CompetencyQuestionEvidenceIsRunOwned`,
`CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest`,
`CompetencyQuestionSystemFailureNeverMeansUnanswerable`, and
`CompetencyQuestionReviewIdentityIsReplayStable`. Decision rationale lives in the component ADRs; terminology lives in
`CONTEXT.md`. Evidence and corrected research claims live in
the ontology direction dossier and `docs/research/ontology/`.

## Problem Statement

An operator can run substantial ontology-building behavior today, but cannot
reliably prove that it ran the current architecture. The goal/CQ-driven central
evolver remains an internal Clojure coordinator that starts multiple thin ORC
executions, while older direct and command-routed builders remain public. Real
LLM tests exercise the legacy path. Budgets, retries, per-container failures,
terminal causes, and cross-iteration context therefore do not form one durable
account.

Identity protection is also incomplete. Model-spec revisions, within-run keying
checks and landed-keying immutability exist, but a concept does not identify its
Minting revision, justified Keying proposals are not recorded, and later passes
do not receive the current Model-spec as a prior with explicit abstention.
Confirmed fragmentation can coexist with a nominally complete run.

The result is extensive mechanism coverage without an accepted capstone. Every
historic full-run milestone was absent, partial, or failed, and the current SIO
architecture has no successful persisted five-source proof through one canonical
public boundary.

## Solution

Expose one authorized, tenant-scoped `run-evolution!` operation that executes a
prebuilt, versioned ORC Evolution workflow. One Evolution run owns one linked ORC
Execution trace, one parent blackboard, one shared budget, and durable stage,
Source-pass, Container-attempt, intervention, refusal, failure, review, and
terminal facts. Existing subbehaviors are composed through `:delegate`; direct
LLM/code leaves remain valid where the responsibility is atomic. The bounded CQ
loop uses ORC's existing whole-tree `:running` re-tick and a separate safety cap.

Finish the identity contract through the same public path: direct immutable
Minting-revision pointers, durable justified Keying proposals, and prior
Carry-forward with keep/update/retire/abstain. Resolve-identity-then-commit remains
the sole visibility path. Confirmed fragmentation blocks completion; suspected
fragmentation stays visible review evidence.

The runtime remains assertion-driven and graph-native. Ontology-scoped BFS is a
first-class retrieval signal. Other signals are declared mandatory or optional,
SHACL support is versioned and fail-closed, and metadata-rich RDF relationships
retain their ordinary triple plus a stable-IRI statement.

## User Stories

1. As an operator, I want one canonical Evolution operation so that a live proof
   cannot accidentally exercise an obsolete builder.
2. As an operator, I want one Evolution run linked to one ORC Execution trace so
   that domain outcomes and node/tick evidence can be joined without replay.
3. As an operator, I want lifecycle, outcome, Termination reason and Failed stage
   recorded separately so that partial, failed and cancelled runs are honest.
4. As an operator, I want every mandatory stage declared before execution so
   that `complete` has a stable meaning.
5. As an operator, I want optional degradation surfaced so that an unavailable
   retrieval signal is never silently claimed.
6. As an operator, I want one enforceable parent Evolution budget so that
   delegates and CQ interventions cannot mint fresh unaccounted budgets.
7. As an operator, I want domain exhaustion distinguished from ORC's safety cap
   and timeout so that termination explains the actual cause.
8. As an operator, I want every selected container to have a bounded attributed
   extraction attempt so that one failure cannot disappear inside a batch.
9. As an operator, I want a failed delegated behavior recorded as an Execution
   failure rather than mislabeled as a Source refusal.
10. As a reviewer, I want immutable Draft quarantine and Review case evidence so
    that rejected work is transparent without becoming a latent concept.
11. As a reviewer, I want corrections to create a distinct causally linked Evolution run with fresh authority and
    budget so that a terminal attempt and its forensic history are never rewritten.
12. As an operator, I want every evolution-minted concept to identify its
    Minting revision so that its keying and Declared grain are directly readable.
13. As an operator, I want a justified Keying proposal recorded and surfaced so
    that model freedom is explicit rather than silent identity drift.
14. As an operator, I want a later pass offered the current Model-spec prior so
    that evolution learns without freezing the model.
15. As an operator, I want uncertainty to abstain and retain the prior so that it
    cannot create a speculative new type.
16. As an operator, I want confirmed fragmentation to block `complete` so that
    CQ success cannot launder a broken identity graph.
17. As an operator, I want suspected fragmentation visible without automatic
    failure so that heuristics do not become universal correctness gates.
18. As an operator, I want every CQ intervention bound to its target and baseline
    so that unrelated graph growth cannot masquerade as progress.
19. As an operator, I want system failure excluded from unanswerability so that
    infrastructure faults do not rewrite domain truth.
20. As a reviewer, I want an explicit CQ-specific unanswerability decision so
    that human judgment is durable without reusing draft Review cases or waiving
    system failures.
21. As a consumer, I want ontology-scoped BFS fused with declared available
    signals so that graph relationships remain part of retrieval.
22. As an integrator, I want unsupported SHACL constructs rejected explicitly so
    that ignored constraints cannot create false validation confidence.
23. As an RDF consumer, I want rich relationship metadata to round-trip under a
    stable statement identity while the ordinary triple remains queryable.
24. As a maintainer, I want the known-shape CQ loop expressed through ORC's
    existing re-tick semantics so that no unnecessary engine primitive is added.
25. As a maintainer, I want behavior-tree decomposition to follow durable
    responsibility seams so that lone LLM nodes remain legal and reusable
    submethodologies remain delegates.
26. As an operator, I want a current five-source SIO proof with event and
    projection readback so that completion is measured rather than inferred from
    narrow green tests.

## Implementation Decisions

- `run-evolution!` is the canonical public operation. It is authorized,
  tenant-scoped and command-routed; request handling executes an already-built
  Evolution workflow rather than constructing it.
- The request identity deterministically owns both the Evolution run and its ORC
  execution identity. Simultaneous identical requests atomically start or join
  the same durable execution; process-local locks and promises are latency
  optimizations, never correctness boundaries.
- A successful canonical start records the exact requested Sources and creates
  one pending Source pass per Source before per-source behavior begins. Rules
  that record proposals, attempts, refusals, review, or interventions consume
  that projected pass; they never invent one on demand.
- Legacy builders remain separately named and deprecated until equivalence is
  proved or a breaking release removes them. No compatibility shim silently
  redirects one architecture to another.
- One Evolution run is one ORC execution. Durable subbehaviors use `:delegate`;
  direct LLM/code leaves remain valid. Container fan-out is constrained by its
  attributed results, not by requiring `:map-each`.
- The CQ objective loop uses the existing `:on-fail :running` whole-tree re-tick.
  Domain branches record goal success, exhaustion or no target before the larger
  `:max-ticks`/timeout backstop.
- Every Competency question and immutable Question evaluation is run-owned.
  Evaluation freezes the complete replay-stable Producer-candidate set for its
  exact Evidence gap; a later ontology-wide “latest CQ” cannot substitute for
  that evidence.
- One CQ intervention claims one available Producer and one exact positive
  `cq_interventions` Budget reservation before its focal child starts; the
  reservation and focal trace are single-use across Producers. Review closure
  waits for claimed Producers to settle, then fences later CQ work. Its
  baseline/routing facts and completion verdict/Concept count are server-derived
  from the exact evaluation, terminal trace, and attributable contributions.
- Automatic unanswerability requires every frozen admitted Producer in the
  exact latest resulting evaluation to be completed. Producer identities and
  membership and input digest remain evaluation-scoped. Each Producer and
  Intervention also freezes an explicit semantic-recipe version and digest.
  Durable completion carries to a later available occurrence on the same
  run-owned Question only when exact reconstructed canonical recipe bytes are
  equal under the same version; the digest is only an index/integrity check.
  Reconstruction uses immutable frozen facts, resolves every ledger-backed
  reference exactly once with its expected kind and eligibility, and fails
  closed otherwise. Claimed or failed work is never overwritten, and changed
  semantic input remains available. The
  alternative is a dedicated authorized CQ
  review decision; neither path may override an attributed system failure.
- Grain stores the Evolution record; ORC stores the Execution trace. Stable run,
  pass, attempt and execution identities link the layers without duplicating
  large blackboards or payloads.
- A Terminal account is immutable and cause-shaped. Cancellation first reaches
  the linked ORC execution and becomes a domain cancellation only after durable
  cancellation readback. An unlinked run is not cancellable, a caller wait
  timeout is not a durable execution timeout, and an already-terminal execution
  beats a racing cancellation request.
- Exit-gate evaluation accepts only the run identity after the linked ORC trace
  is durably terminal. Run outcome, Termination reason, and Failed stage are
  derived from projected facts; neither consumers nor LLM nodes author them.
- Evolution stages follow the spec's narrative order through `export`; the
  first missing mandatory stage is selected by that order, never set iteration.
- Resolve-identity-then-commit retires Landing gate and Unverified draft.
  Quarantine, refusal, execution failure and review are distinct durable facts.
- Concepts minted by Evolution carry a direct immutable Model-spec revision
  pointer. Legacy unknown provenance is never guessed.
- Carry-forward is context, not a filter or acceptance bypass. The current
  source evidence and deterministic gates still govern every decision.
- Runtime evaluation uses persisted assertions only. Modeling heuristics become
  gates only when a named requirement supplies the missing premise.
- SHACL and retrieval capabilities are accepted as explicit profiles before the
  run. Unsupported enforced budget dimensions or shape constructs fail closed.
- Metadata-rich RDF edges use stable-IRI `rdf:Statement` resources alongside the
  ordinary triple; RDF-star remains out of the default contract.

## Testing Decisions

A good test drives behavior through the highest public interface, then reads the
Grain projection and linked ORC execution back. Tests assert externally visible
state, events, outcomes, trace attribution and bounded calls—not private helper
shape. Model, clock, external validator, embedding and storage effects use
injected capability seams defaulting to real implementations. Generated Allium
tests are contract and are never weakened to make implementation pass.

- Each slice uses `/propagate` for only its named obligations and confirms the
  first generated test is genuinely RED before implementation.
- Identity slices extend current command/event/projection, keying-gate and
  resolve-then-commit public tests.
- Workflow slices exercise the public build/execute boundary, native re-tick,
  child trace attribution and terminal projection readback.
- SHACL and RDF slices prove external round trip rather than only internal EDN
  shape.
- IK-6 performs whole-spec obligation reconciliation and a multi-run identity
  proof through the canonical operation.
- Final live QA runs current SIO, real configured retrieval signals, persisted
  BFS graph traversal, CQ evidence, budgets, identity/fragmentation checks and
  RDF export over the five-source accretion corpus.

## Out of Scope

- A new repeat/decorator/loop node in ORC.
- Replacing known-shape control with recursive `:repl-researcher`.
- Mandating `:map-each` or forbidding direct LLM/code leaves.
- Embedded OWL-DL reasoning or treating unmaterialized entailment as runtime
  truth.
- Automatic re-key/retraction of landed concepts.
- New delta-dedup, GM, system-split or broad docs-redesign arcs before the final
  proof supplies evidence.
- Prompt tuning, provider selection, and retrieval-weight optimization except
  where a declared profile's acceptance requires measurement.

## Further Notes

The ontology Allium plan currently emits 843 obligations. The active slices cite
only their specific stable IDs; the standing final slice owns whole-spec
reconciliation. `allium check` and `analyse` have zero errors and zero process
findings but retain the classified structural baseline in `specs/COVERAGE.md`.
The promoted research corpus records qualified and falsified claims so modeling
heuristics cannot silently re-enter as correctness gates.
