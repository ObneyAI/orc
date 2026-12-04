# Ontology direction audit — dossier and grill input

Status: evidence audit complete; direction ratified; behavioral spec tended;
implementation remains gated by obligation-mapped issues and handoffs.

This dossier reconstructs the ontology initiative from the research, grills,
PRDs, issues, handoffs, live captures, specifications, code, tests, and git
history. Its purpose is to establish a trustworthy restart point for the next
grill and for the spec-first build loop that follows it.

## Executive verdict

The architecture direction remains sound: an event-sourced, retrieval-first
ontology substrate; deterministic structure around model work; explicit source
and container grain; competency questions as persisted objectives and health
signals; typed evidence and identity decisions; and an evolutionary builder as
an adapter over the substrate.

The implementation is much further along than the old issue checkboxes imply.
The rebuild, discovery, evolutionary-builder mechanisms, multi-container work,
graph-correctness work, memory/scale work, and much of identity correctness are
present. The current frontier is not another broad redesign. It is:

1. finish the already-ratified identity-keying arc;
2. close a real multi-source accretion proof;
3. let that measured result choose the next improvement arc.

The main risk is false completion. Every historical capstone either remained
unrun, was partial, or failed its acceptance objective. Unit and integration
coverage is extensive, but it is not a substitute for the absent five-source
live proof.

Several research statements also need correction before they become gates.
OWL semantics support the general representation direction, but roles-vs-class,
single-parent modeling, universal-without-existential, ubiquitous disjointness,
and automatic closure are not universal correctness rules. They must be scoped
to an explicit semantic profile or treated as warnings/HITL questions.

## Source hierarchy used for this audit

When artifacts disagreed, this audit used the following evidence order:

1. current public code, schemas, projections, tests, and fresh command output;
2. current Allium specs and `specs/COVERAGE.md`;
3. ratified grills and ADRs;
4. PRDs and issue dependency ledgers;
5. live-verification captures, including honest failures;
6. handoffs and historical implementation notes;
7. draft research syntheses and old architecture snapshots.

The corpus included all six ontology grills, both in-repo research syntheses,
all thirteen relevant PRDs, every ontology issue index and slice, all handoff
briefs and live-verification records, the pipeline-map dossier/crosswalk, the
Allium spec/coverage ledger, glossary, ADRs, git history, Claude transfer memory,
and the recent full-inventory report.

Important durability gap: the 1,719-line full-inventory report currently lives
at `/Users/darylroberts/Desktop/PRIOR-ART-AND-RESEARCH-LESSONS.md`, outside the
repository. The copy audited here had SHA-256
`2651b78865cbc4f3ddd93a056b5987709751eede6dab3b2a1de2ace869b503b9`.
Its in-repo crosswalk and many current planning documents are untracked. Until a
durable disposition is ratified, they are useful evidence but not reliable
repository history.

## The architecture story

### Foundation

The first architecture grill established the ontology substrate as the product,
not merely an output of one builder. It chose greenfield and brownfield support,
an event-sourced graph, configurable retrieval signals, and a single component
with decomposition deferred until a real boundary appears. The evolutionary
builder is a write adapter over that substrate.

### Deterministic discovery and ontology requirements

The second research/grill round chose a deterministic skeleton around recursive
model discovery, persisted competency questions, lightweight axioms and lints
without an embedded reasoner, tiered evidence/deduplication, and a benchmark for
extraction behavior.

### Representation depth

The class deep-dive chose ontology-wide identity scoping, an EDN SHACL-shaped
source with TTL export and round-trip requirements, an eight-part representation
bundle, ORSD-shaped requirements/CQs, sandboxed ontology tools, and an
orientation card.

### Multi-source correctness and scale

The later arcs progressively exposed the real difficulty: extracting plausible
nodes was easier than maintaining identity, declared grain, connectivity,
truthfulness, and throughput across sources. Multi-container, graph-correctness,
graph-memory, scale regrouping, entity-scope/novelty, reconcile correctness,
URI-spine, and delta-dedup work produced most of today's mechanisms.

### Identity stability

The latest grill ratified three immediate rules: enforce keying compatibility
within a run, keep landed keying immutable, and offer prior model knowledge to a
later run while allowing explicit abstention. This is the active implementation
arc.

## Slice and proof inventory

| Arc | Evidence-backed status | What remains or failed |
|---|---|---|
| S01–S20 rebuild | Landed | Issue checkboxes are stale; commits/tests are stronger evidence. |
| V01–V20 verification | Mixed | V08/V10–V13 comparison track never closed. V17 was partial: 427 concepts, 119 dangling, no PSEO output. |
| DT1–DT10 discovery | DT1–DT9 landed | DT10 acceptance has no distinct proof and was later re-housed in EB. |
| EB1–EB12 evolutionary builder | EB1–EB11 mechanisms landed | EB12 live capstone failed CQ acceptance: 701 concepts, 992 relationships, zero dangling, but no complete chain, no earnings, 0.2 CQ pass rate, budget exhausted. |
| MC0–MC7 multi-container | MC0–MC6 landed | MC7 exposed fragmentation and became the GC arc rather than closing acceptance. |
| GC1–GC17 graph correctness | GC1–GC13 landed; status docs stale | GC14/15 remain follow-ons, GC16 was reverted, GC17 is unclear; no accepted comprehensive Graph B. |
| GM graph-grounded modeling | GM1 landed | GM2–GM4 mention log, order independence, and CQ rederivation are designed but absent; GM5 unclear. |
| ER evolutionary resolution | ER1/ER2 landed | ER3 backfill regressed O*NET and was reverted. |
| MT and STREAM | MT1–MT12 and STREAM0–7 landed | Major quality/scale wave, but not a full-source acceptance proof. |
| CONNECT | CONNECT1–4 and 3a–3e landed | Mechanism connected sampled O*NET cases; residual cases remain. |
| ME/RB memory efficiency | ME1/2/3/5 landed; ME4 continued as RB2 | Full-scale proof remains absent. |
| Entity scope/novelty | A1–A3 and B1–B3 code/tests landed in `300e9917` | SL-C fresh five-source proof never ran. |
| Reconcile correctness | RDC I/K1–K4 landed | Wrong equivalences fell from 249,970 to zero, but the PSEO run still timed out: correctness improved, throughput remained unproved. |
| TP1 landing | S1/S2/S2b mechanisms present | TP1-V never ran; full accretion still recorded `completed-sources []`. |
| Delta dedup | Blocking-index keystone and delta reconcile landed | DS3 judge-on-write, DS4 sweep/fingerprints, and DS5 remaining point-lookups are only sliced. |
| System split/evolutionary docs | Researched and sliced | Intentionally blocked until the accretion proof establishes a trustworthy boundary. |
| Identity keying | IK-1, IK-3a, IK-4 landed in `c1a67ca7`; PF2/3, REG1, SD1 and spec/glossary follow-ups landed | IK-2, IK-3b, IK-5, and IK-6 are absent. |

The repeated pattern is the central finding: mechanisms landed, but DT10, EB12,
the V comparison, MC7, TP1-V, and SL-C did not produce an accepted end-to-end
capstone. This is why a new architecture arc must not outrun the live proof.

## Verified mechanism — code-mapped companion

The current implementation already provides these load-bearing mechanisms:

- Grain commands, events, read models, queries, and processors over the
  tenant-scoped v3 event store;
- ontology-scoped concepts, relationships, axioms, requirements, CQs, evidence,
  source/container observations, revisions, and graph-health projections;
- deterministic Survey/Model/Extract/Axiom/Validate/CQ orchestration through
  `:delegate` seams;
- current ORC LLM/SIO structured-output boundaries rather than the retired
  DSCloj provider boundary;
- container normalization and source-specialist conformance;
- canonical URI and shared-vocabulary mechanisms;
- resolve-identity-then-commit, type well-formedness, role-aware selection,
  declared-grain floors, reference signals, and landed-keying immutability;
- revision persistence and within-run keying compatibility enforcement;
- honest source refusal and empty-extraction failure paths;
- hybrid retrieval, local embedding/ColBERT support, graph context, bounded
  memory, streaming/progress observation, and delta-scoped reconciliation;
- CQ evaluation and graph-health readback.

The old survey-write-conformance dossier and `BASELINE-BEFORE-SIO.md` are
transition evidence, not current-state failures. The repl researcher now passes
outputs through the executor validation boundary, and the coverage ledger
records deterministic sample-row attachment tests. No fresh post-SIO live survey
capture was found, so the current live result remains unknown rather than failed
or proven.

### Public-boundary divergence

The current central Survey → Model → Extract → Reconcile → Axiom → Embed → CQ
pipeline is materially implemented in `core/central_evolver.clj`, but it is not
the canonical public library boundary:

- the manual ontology lifecycle and one evolutionary interface are correctly
  routed through Grain commands;
- duplicate top-level `build-ontology-from-sources` and `evolve-ontology`
  functions still call the old pure evolutionary builder directly and return
  emitted events without persisting through the command boundary;
- the legacy public `register-source` helper directly reads the event store,
  without the tenant-scoped v3 read shape required by current repository rules;
- the central evolver is called directly from tests/development harnesses rather
  than exposed through one canonical command-routed public interface;
- existing real-LLM deterministic E2E tests exercise the old evolutionary
  interface, not the central pipeline.

This is not merely documentation drift. It leaves two observable builder
architectures and allows a “live E2E” to prove the wrong one. A focused
`/distill` of the public evolutionary surfaces must precede the grill decision:
choose the canonical entrypoint, the compatibility/deprecation contract for the
old path, tenant/auth requirements, and the event/projection evidence every
successful run must expose. IK-6 and the five-source capstone must use that
ratified public boundary.

## Current identity arc

The identity issue ledger correctly defines the dependency order, but its wave
status is stale. The current state is:

| Slice | State | Required next evidence |
|---|---|---|
| IK-1 Model-spec revision persistence | Landed | Inspect current public event/projection API before writing dependent handoffs. |
| IK-2 Concept → minting-revision pointer | Unbuilt | Spec obligation review, propagated RED test, then vertical event/projection/query path. |
| IK-3a Keying gate | Landed | Inspect current gate/re-ask signatures. |
| IK-3b Keying proposal | Unbuilt | Propagated RED test for a justified, recorded, surfaced proposal; no implicit re-key. |
| IK-4 Landed-keying immutability | Landed | Preserve through later slices. |
| IK-5 Carry-forward + abstain | Unbuilt | Offer the prior revision through the real model boundary and prove explicit abstention is honored. |
| IK-6 Whole-spec integration/live proof | Unrun | SOLO obligation audit, spec gates, live event-store readback, and multi-run keying proof. |

The corrected issue ledger identifies 27 nearby Allium obligations, 25 claimed
by this arc and two TreatmentProposal obligations correctly excluded. IK-6 still
contains the older count of 24 and must be corrected before use.

## Research claim audit

### Retain as grounded direction

- Competency questions and ontology requirements are established methodology;
  ORC's persisted/judged realization is a local architecture decision.
- OWL domain/range are inference semantics, not validation constraints.
- Names do not carry formal OWL semantics; naming lints can flag risk but cannot
  prove a missing relationship.
- `owl:sameAs` for individuals and `owl:equivalentClass` for classes are distinct
  identity claims.
- SHACL Core provides a portable vocabulary for shapes, severity, messages,
  deactivation, and constraints.
- Language/datatype preservation, quantity/value/unit modeling, typed evidence,
  and explicit alignment are sound representation choices.
- Process-conformance, hierarchical planning plus reactive execution, and
  symbolic verification around opaque leaves are valid prior art for ORC's
  trace comparison, Survey/delegate split, and deterministic envelope. They
  establish feasibility, not the correctness of ORC's exact mechanism.
- ColBERT late interaction and offline document precomputation are established;
  hybrid graph/vector improvements remain workload-specific.

### Narrow or demote to warning/HITL

- Roles-versus-classes based on temporal membership is a modeling heuristic, not
  a deterministic correctness classifier.
- Disjointness matters when a domain requires inferred incompatibility; it is
  not mandatory for every retrieval-first class.
- Closure axioms are required only when the source licenses exhaustiveness or a
  human ratifies it. Absence of phrases such as “etc.” is not proof of closure.
- A universal restriction without an existential can be intentional; warn when
  existence is expected rather than rejecting it universally.
- Single asserted parent is a normalization preference, not an OWL requirement.
  In a no-reasoner profile it can erase valid structure.
- Property chains exist, but query/materialization performance must be measured.
- BFS≈DESCRIBE, projections≈CONSTRUCT, and existence≈ASK are explanatory
  analogies, not SPARQL feature equivalence.

### Correct or explicitly qualify

- OWL 2 permits `AnnotationPropertyDomain` and `AnnotationPropertyRange`; the
  research claim that annotation properties cannot have domain/range is false.
- Event-sourced relationship metadata avoids reification inside ORC, but RDF
  export still needs an explicit RDF-star, reification, named-graph, or other
  edge-metadata contract.
- SHACL rules, functions, conditions, and triple rules are Advanced Features,
  not universally portable SHACL Core. ORC needs a supported-construct matrix.
- RRF's historical `k=60` is a precedent, not a universal optimum.
- Hindsight/Graphify and course-artifact claims need pinned versions, URLs,
  commits, and source locations before exact implementation details are treated
  as verified.

### Research provenance requirement

The grill ratified tracked `docs/research/ontology/` as the date-free
reproducibility anchor. Per material claim it records title, authoritative URL,
version/publication identity, repository commit SHA where relevant, page/line or
section, artifact checksum, validation verdict, the exact narrower claim
supported, and classification as normative standard, empirical result,
tutorial heuristic, upstream implementation fact, or ORC inference. The full
inventory and validation ledger must be promoted there; large/licensed/private
raw artifacts may remain external only behind an approved immutable location,
checksum, and access expectation.

## Ratified semantic profile

The prior research sometimes assumes OWL-DL classification, while the ratified
architecture stores axioms as data and deliberately embeds no reasoner. The
grill ratified an assertion-driven runtime with a separate reasoning/export
profile.

Recommended profile:

- ORC runtime is a graph-native hybrid-retrieval system with explicit
  validation, evidence, CQs, and no assumed inferred triples;
- bounded BFS/spreading activation over persisted relationships is a
  first-class retrieval signal, fused with configured embedding, ColBERT, and
  lexical signals rather than subordinated to them;
- OWL/SHACL export preserves richer semantics for capable external consumers;
- any rule that depends on inferred class membership is advisory unless ORC
  materializes and tests the derivation;
- strict OWL modeling gates apply only to a named reasoning/export profile;
- closure, disjointness, and role classification require source evidence or HITL
  where the consequence is irreversible.

Recorded in component ADR 0004. “Ontology correctness” must not ambiguously mix
implemented graph retrieval, validation, external OWL entailment, and export
fidelity.

## Allium assessment

The pre-tend baseline under Allium 3.5.2 was 139 diagnostics across all specs
and 287 ontology obligations. After the ratified decisions were tended:

- all specs: 167 diagnostics (139 info, 28 warnings), zero errors and zero
  process findings;
- `ontology.allium`: 458 obligations, 95 info, 3 warnings, zero errors and zero
  process findings;
- `allium plan` was byte-identical across two runs with the same spec and tool,
  but identifier stability across renames or tool versions is not guaranteed.

The three former ontology open questions are now resolved and removed from the
spec:

1. **Resolved:** resolve-identity-then-commit fully replaces the Landing gate
   and Unverified draft mechanism. Immutable Draft quarantines plus Review cases
   preserve transparency and remediation without a second graph-visibility
   state;
2. **Resolved:** confirmed identity fragmentation blocks `complete`; suspected
   fragmentation is separately reported health/review evidence and does not
   automatically block completion;
3. **Resolved:** attributed, bounded Container extraction attempts inside the
   parent ORC execution are the domain obligation; the exact safe ORC topology
   is an implementation choice.

Allium did not surface those declarations in the pre-tend check/analyse output.
Therefore “zero errors/findings” still does not prove “no open questions”; the
build loop retains an explicit open-question audit.

### Spec impact

The orchestrator tended `specs/ontology.allium` after the grill. It now names
the following behavioral obligations without fixing an internal node topology:

- name the runtime/export semantic profile;
- retire Landing gate and Unverified draft. Resolve-identity-then-commit is the
  only route to graph visibility;
- specify immutable Draft-quarantine evidence and the Review-case lifecycle.
  Review creates a new linked attempt and cannot waive identity or
  well-formedness invariants. Keep intentional Source refusal distinct from
  traced Execution failure;
- represent confirmed and suspected identity fragmentation separately;
  confirmed findings block `complete`, while suspected candidates remain
  transparent health/Review-case evidence;
- represent extraction fan-out through attributed, bounded Container extraction
  attempts within the parent Evolution run without mandating `:map-each` or
  another fixed topology;
- represent `run-evolution!` as the canonical public operation over a prebuilt,
  versioned Evolution workflow, including command routing,
  tenancy/authorization, and loud missing-build behavior;
- keep the legacy direct builder explicitly deprecated and behaviorally
  separate until equivalence is proven or an announced breaking release removes
  it; never silently redirect materially different behavior;
- persist a Grain-projected Evolution record for domain lifecycle and decisions,
  linked through stable identities to the ORC Execution trace for node/tick
  mechanics; use bounded evidence and durable value references instead of
  duplicating full blackboards and draft payloads;
- normalize Run lifecycle, terminal Run outcome, typed Termination reason, and
  Failed stage as separate facts; mandatory/optional capabilities are declared
  before execution, partial is non-success, and optional degradation remains
  explicit;
- bind every CQ intervention to its target question, Source pass,
  container/evidence gap, selected behavior, governing Model-spec revision, and
  baseline; score target-specific progress and never infer unanswerability from
  Execution failure;
- replace disconnected budget inputs with one durable Evolution budget shared by
  the parent and delegates; distinguish domain exhaustion from the larger ORC
  re-tick/timeout safety limits and reject or label unenforceable dimensions;
- publish a versioned fail-closed SHACL capability matrix, externally round-trip
  portable shapes, mark `:code-symbol` as an ORC extension, and add Advanced
  Features only through individually specified/tested entries;
- keep the ordinary RDF relationship triple and add stable-IRI RDF Statement
  resources only for metadata-rich edges; preserve relationship identity and
  metadata on round trip, retain legacy blank-node import compatibility, and
  defer RDF-star to an optional proven profile;
- require the default core ontology stages and an ontology-scoped BFS-traversable
  graph; declare additional retrieval signals mandatory or optional in the
  accepted Retrieval profile, surface optional degradation, and never claim an
  unavailable signal;
- represent IK-2's ratified immutable concept-to-Minting-revision link directly;
  later contributions carry independent revision/evidence provenance, and
  unrecoverable legacy concepts remain explicitly unknown rather than guessed;
- retain IK-3b and IK-5 as aspirational obligations until their RED tests and
  implementations land;
- scope closure, disjointness, role/class, single-parent, and
  universal/existential diagnostics according to the semantic profile;
- define the supported SHACL Core/Advanced Features and RDF edge-metadata export
  contract;
- add the final whole-spec integration obligations required by IK-6 and the
  later multi-source capstone.

The `/tend` pass was followed by `allium check`, `allium analyse`, an explicit
open-question scan, and `allium plan`; `specs/COVERAGE.md` records the changed
obligation and diagnostic counts.

### Focused weed classifications

This audit ran Weed in check mode only; it did not update spec or code.

| Divergence | Spec | Code | Proposed classification |
|---|---|---|---|
| Canonical EvolverRun surface | `RunEvolutionRequested` now owns one durable run and linked ORC execution; legacy builders are explicitly separate and deprecated. | Command-routed and direct-builder public paths coexist; the central evolver is internal. | **Code divergence.** Implement only through the new canonical boundary; do not silently redirect legacy calls. |
| Concept minting revision | `MintResolvedConceptWithRevision` and `EvolutionMintingRevisionIsImmutableAndDirect` enforce the link. | No concept schema/event/projection field implements it. | **Aspirational design.** IK-2. |
| Keying proposal | `KeyingProposal` and `RecordKeyingProposal` require a justified, recorded, surfaced proposal. | No production or test implementation exists. | **Aspirational design.** IK-3b. |
| Carry-forward and abstain | `CarryForwardPriorModelSpec` and `AbstainRatherThanMintOnUncertainty` require a prior to be offered and uncertainty to retain the prior type. | The landed spec is used for immutability, not offered as Model input with a recorded decision. | **Aspirational design.** IK-5. |
| Landing gate lifecycle | The old gate is retired; immutable Draft quarantine and Review case remediation are specified. | Resolve-identity-then-commit collapsed the old gate, but code lacks the full quarantine/review lifecycle. | **Code divergence.** |
| Fragmentation exit criterion | Confirmed fragmentation now blocks `complete`; suspected findings remain health evidence. | Fragmentation is measured but the CQ exit objective uses pass/unknown rates. | **Code divergence.** |
| Extraction fan-out | Every selected container requires a bounded attributed Container extraction attempt; topology is free. | Bounded fan-out is hand-rolled inside one node, so child retry/failure is invisible to the tree executor. | **Code/trace divergence.** |
| New-pipeline live contract | The spec describes the central decision layer. | Existing real-LLM E2Es use the old public builder; central live integration is a development/manual harness outside the ontology brick suite. | **Code/test gap** against the intended architecture; close only through the ratified public boundary. |

No divergence above should be silently resolved by copying current code into the
spec. Ratified intent now lives in the tended specification; implementation must
be sliced against its obligation IDs.

## Proposed build-loop corrections

The spec-integrated loop closes a real traceability gap: PRD prose, issue
checkboxes, and handoff tests currently have no mechanical shared ledger. Keep
the obligation-ID approach, with these corrections:

1. **Single spec writer is ORC policy.** It is prudent and required for this
   loop, but it is not a documented Allium guarantee. State it as repository
   policy.
2. **Per-slice propagation is required.** Full-spec propagation conflicts with
   one-test-at-a-time TDD. Parked or TODO obligations are uncovered, not green.
3. **Finding policy is severity-aware.** Deadlock and invariant risk block
   structural work. Missing producer, unreachable state, dead transition, or
   conflict require classification and disposition but are not automatically
   blockers in every case.
4. **Check and analyse differ.** Warning-only `check` exited nonzero while
   warning-only `analyse` exited zero. Parse and compare diagnostics with the
   coverage ledger; do not use exit code alone.
5. **Open questions need an explicit gate.** Current Allium output missed three
   declarations present in the spec.
6. **Discipline 13 is repository policy, not a vendored-skill claim.** The
   installed `inspect-orc` skill still advertises twelve disciplines; canonical
   `AGENTS.md` now overlays independent check/analyse, weed classification and
   obligation audit whenever the skill runs.
7. **Friction 12 is stale.** Current `/to-prd` and `/to-issues` allow
   decision-rich prototype excerpts; they do not impose an absolute no-snippet
   rule.
8. **Ignored ledgers are not durable proof.** `.allium-loop/` is git-ignored.
   Final obligation coverage must be recorded in the issue/report/live proof.
9. **The autonomous `/allium <goal>` driver remains outside this gated build
   loop.** It bypasses the existing PRD, issue-breakdown, and TDD approval
   checkpoints.

Before every dispatched slice: propagate only its obligations, verify the new
test is genuinely RED, seed the handoff's one-test-at-a-time cycle list, quote
the ratified spec excerpt, prohibit edits to `specs/*.allium`, and record the
expected live proof. After the slice: independently run `/inspect-orc`, classify
weed divergences, audit obligation coverage, read projections/event-store state,
and only then accept it.

## Behavior-tree control falsification

The current deployed BRYC application at
`area_51/dspy_notebooks/bryc-workshop`, on `personalization-redesign` at
`3d967884`, pins ORC `31cc5ed5`. Its main recommendation build is one durable
delegated sequence. Its dynamic preference reinjection remains host Clojure
that starts multiple independent ORC executions; this demonstrates that fixed
pipelines do not need iteration and that host orchestration loses a single
parent iteration ledger when feedback is genuinely dynamic. Other inspected
consumers show the same division: fixed DAG/batch work composes normally,
unknown-shape investigation uses recursive RLM, and deterministic retries often
escape to host loops.

That consumer evidence did **not** prove a missing engine primitive. Both the
deployed ORC pin and this checkout already contain a less-advertised native
mechanism: a condition with `:on-fail :running` propagates `:running` to the root,
which re-ticks the same durable execution with carried blackboard state. The
public execute boundary accepts `:max-ticks`; each intermediate iteration emits
paired `tree-tick-completed`/`tree-tick-started` events with an incremented
iteration on the same tick identity.

A throwaway ontology-shaped prototype against the real async Grain/event-store
path verified exactly-once setup, prior-iteration history, gate success,
no-target termination, domain-budget termination before the engine cap, and
hard intervention failure. Root completion histories were respectively
`running,running,running,success`; `running,running,success`;
`running,running,running,running,success`; and
`running,running,failure`. The existing focused suite independently passed 4
tests/9 assertions. Therefore no `repeat-until` or decorator addition is in
scope. The ontology composition should use state-routed native re-ticking and
must record domain termination before the independent safety cap.

## Recommended stage order

The grill ratified this order as a delivery gate. Every implementation step is
a public-boundary tracer bullet with generated RED tests first; the ordering
does not authorize horizontal schema/handler waves.

### Stage 0 — ratify direction and repair the verification harness

- Run focused `/distill` over both public evolutionary interfaces and the
  internal central evolver. Classify intended behavior versus legacy bypass.
- Grill the semantic profile and the three spec questions.
- Grill and ratify the single canonical public evolver boundary and disposition
  of the old direct-builder API.
- Tend the spec/glossary after decisions, not before.
- Apply the repository-owned Discipline 13 overlay from canonical `AGENTS.md`
  without modifying the vendored inspection skill.
- Correct the check/analyse and friction-12 wording.
- Promote the recent inventory and validation ledger into the ratified tracked
  `docs/research/ontology/` corpus; inventory untracked planning records and
  either promote or explicitly classify them as local working material.

Exit: spec passes against the recorded baseline, no unresolved question blocks
the active obligations, the public boundary is specified, and the inspection
protocol can actually perform the promised falsification.

### Stage 1 — finish the identity arc

1. Inspect the landed IK-1/IK-3a/IK-4 APIs and behavior independently.
2. Re-propagate IK-2 and IK-3b from the tended spec; prove one RED test at a time.
3. Implement and inspect IK-2 and IK-3b as separate vertical slices.
4. Generate IK-5's handoff only from the real inspected revision/gate APIs.
5. Implement and inspect carry-forward plus explicit abstention.
6. Run IK-6 SOLO through the ratified command-routed public evolver:
   whole-spec obligation reconciliation, weed/check/analyse,
   event-store/projection readback, and a real multi-run identity proof.

### Stage 2 — close the missing capstone

Run the cheapest current five-source accretion proof, using TP1-V/SL-C intent but
current SIO and current public APIs. It must report source completion, graph
growth by source, identity/fragmentation, dangling endpoints, refused/empty
sources, CQ evidence, runtime/budget, and store readback. A timeout or failed CQ
is a measured failure, not a reason to redefine success.

### Stage 3 — choose from evidence

Only after the capstone:

- extend delta dedup if measured point lookups or judge cost dominate;
- improve extraction/CQ truthfulness if sources complete but required evidence
  remains absent;
- address orchestration/retry behavior if the graph fails to grow after a
  diagnosed recoverable gap;
- pursue GM mention-log/retraction/order independence if provenance prevents
  correction;
- revisit component split and evolutionary docs only after the runtime boundary
  is demonstrated under load.

No unrelated broad ontology arc, GM expansion, system split, or documentation
redesign begins before the tended spec, remaining identity slices, whole-spec
IK-6 proof, and current five-source accretion capstone have an honest result.

## Ratified grill answers

1. Runtime reasoning is assertion-driven; ontology-scoped BFS remains a
   mandatory graph-native retrieval signal, and external reasoning/export is a
   separate named profile.
2. Resolve-identity-then-commit retires Landing gate and Unverified draft.
3. Confirmed fragmentation blocks `complete`; suspected fragmentation is
   visible health/review evidence.
4. Attributed bounded Container extraction attempts are the obligation; exact
   ORC topology remains an implementation choice.
5. Every evolution-minted concept directly retains its immutable Minting
   revision; unknown legacy provenance is never guessed.
6. Carry-forward is always offered when a prior exists; uncertainty abstains and
   retains the prior rather than minting.
7. SHACL is a versioned fail-closed matrix. Advanced Features are unsupported by
   default and admitted individually.
8. Every relationship exports its ordinary triple; metadata-rich relationships
   also use a stable-IRI RDF statement.
9. The durable research home is tracked, date-free `docs/research/ontology/`
   with a claim ledger and provenance manifest.
10. `run-evolution!` is canonical and command-routed; legacy builders remain
    explicitly separate and deprecated until proof or breaking removal.
11. IK-6 and a current five-source proof gate unrelated broad ontology arcs.

## Fresh verification performed for this dossier

- `clojure -M:poly test brick:ontology` completed successfully in 3m23s with no
  test failures or errors. The run emitted repeated DJL/model-repository errors
  while suites continued to pass, so this is durable-test evidence, not proof of
  live embedding/model behavior.
- `allium check specs`, `allium analyse specs`, and the ontology-specific check,
  analyse, and plan were rerun and compared with the coverage ledger.
- Current code/test searches confirmed that IK-2, IK-3b, IK-5, and IK-6 are not
  implemented under alternate names.
- The current identity landing commit and representative historical failure
  captures were re-read rather than accepted from status prose.
- The deployed BRYC personalization branch and its pinned ORC revision were
  inspected read-only; its fixed delegated pipeline and host-orchestrated
  preference reinjection were distinguished rather than generalized.
- ORC's native `:running` re-tick path was source-audited, its focused suite was
  rerun, and an ontology-shaped throwaway event-store prototype falsified the
  proposed need for a new loop primitive.

No live provider run, fresh five-source accretion, or post-SIO survey proof was
performed during this direction audit. Those claims remain open by design.
