# Ontology evolver surface — distilled specification hypothesis

Status: distilled from current code, ratified through the ontology direction
grill, and incorporated into `specs/ontology.allium` through `/tend`.

Companion dossier: [ontology direction audit](ontology-direction-audit.md).

External evidence reviewed: the private Claude artifact
`3fba5225-df56-448b-bb71-8de3fa7c37f3`, recovered from its complete local mirror
at `pipeline-map/README.md` and checked against current code rather than accepted
at its older `c7189a18` snapshot.

## Scope

Included:

- consumer requests to build or evolve an ontology from heterogeneous sources;
- the goal/CQ-driven central evolver and its observable outcomes;
- greenfield versus maintain behavior;
- per-source survey, model, extraction, reconciliation, axiom, and index outcomes;
- persisted evidence required to explain a run;
- the bounded CQ objective loop and focused interventions;
- coexistence with the older public evolutionary builder.

Excluded as implementation detail:

- concrete sheet IDs, node IDs, blackboard key names, registration hashes, and
  Clojure map shapes;
- provider/model names and SIO parsing mechanics;
- exact thread/future/semaphore mechanics;
- test-only injected functions;
- timeout arithmetic and polling intervals unless later ratified as consumer
  guarantees;
- the precise implementation of hierarchy and linking-key recovery, while
  retaining their observable graph-connectivity results.

Spec owner: the ontology context. Only the orchestrator tends the Allium file.

## Existing surfaces are two different products

### Legacy evolutionary builder

The documented consumer API remains
`ai.obney.orc.ontology.interface.evolutionary/build-from-sources` and `evolve`,
also duplicated by top-level `build-ontology-from-sources` and
`evolve-ontology`. It implements the older register → format-specific extract →
resolve → merge → TTL snapshot architecture. The evolutionary interface routes
through Grain commands; the duplicate top-level functions call the pure builder
directly. The public `register-source` helper also performs a legacy direct store
read without the current tenant-scoped v3 shape.

### Central evolver

`core.central-evolver/run-central-evolver!` is the current architecture's
keystone and the entrypoint used by current development/live harnesses. It is a
goal/CQ-driven coordinator, returns a richer outcome model, and persists many
facts through nested commands. It is not exposed from the component's public
interface. Current repository documentation simultaneously calls the legacy
interface the consumer entrypoint and the central function the pipeline
entrypoint.

These surfaces are not aliases and do not currently promise equivalent
behavior. A compatibility decision is required before either can be specified
as canonical.

## Candidate ubiquitous language

The first two terms were ratified during the grill and are now recorded in
`components/ontology/CONTEXT.md`. The remaining terms are still proposals.

**Evolution request** *(proposed)*: A consumer's request to pursue a goal over one or more
knowledge sources within a granted ontology scope.

**Evolution run** *(ratified)*: One bounded attempt to pursue an ontology goal
over one or more sources within one ontology scope. Greenfield and maintain are
starting states of the same run.

**Source pass** *(ratified)*: One source's treatment within an Evolution run.

**Focused intervention**: One recorded attempt to close a specific failing CQ by
routing to a bounded behavior. Prefer over “focal close” if the action becomes a
durable domain fact.

**Run report**: The observable result of an Evolution run, including outcome,
source reports, health, termination, and intervention history. Whether it must
be durable is a grill decision.

**Legacy build**: The predecessor format-routed evolutionary-builder behavior.
Use only if compatibility requires it to remain named; otherwise deprecate the
term rather than add it to the glossary.

## Current behavior, distilled

### Request and mode

An Evolution request currently requires an ontology identifier, at least one
source, and a nonblank goal. Possession of an arbitrary identifier is sufficient;
the central function does not require a previously persisted Ontology fact.

The run reads current graph state and chooses `greenfield` for an empty graph or
`maintain` for an existing graph. Both modes execute the same pipeline. Maintain
means the same source work reconciles against accumulated state rather than a
separate update algorithm.

### Initial pass

1. Survey every source and create source profiles.
2. Derive competency questions and persist the ontology requirements revision.
3. Synthesize one vocabulary from all profiles.
4. Process sources sequentially so each later source can see the graph landed by
   earlier sources.
5. For each source, read graph context, select containers with CQ awareness,
   author a Model-spec, extract drafts, reconcile, evolve axioms, and update
   retrieval indexes.
6. Perform deterministic cross-source hierarchy/key recovery and build checks.
7. Evaluate CQs and enter a bounded objective loop when the exit criterion does
   not pass.

All sources run Model→Extract before the coordinator selects the first failed
source and returns `failed-at-model-extract`. Earlier and later sources may
already have landed data. Reconcile failure does not stop subsequent sources;
instead it forces the final status to `partial-reconcile` while preserving the
CQ loop's status separately.

### Model acceptance and landing

The accepted Model-spec revision is *attempted* before reconcile lands concepts.
The write result is surfaced, but a failed revision write does not prevent
landing. Therefore the current implementation does not yet guarantee that every
landed concept can be traced to a durable governing revision.

Four modeled refusals are durable facts: grain-floor violation, unresolved
keying disagreement, attempted re-key of a landed type, and empty extraction.
Other delegate/system failures are returned failures but not Source refusal
facts.

### Completion and failure

Current returned outcomes include:

- `complete`;
- `failed-cq` with `cq-gate-passed`, `all-remaining-unanswerable`, or
  `budget-exhausted` loop termination as applicable;
- `partial-reconcile`;
- `failed-at-survey`;
- `failed-at-derive-cqs`;
- `failed-at-synthesize-vocabulary`;
- `failed-at-model-extract`.

Axiom or embed failure is reported per source but does not independently force a
failed or partial run. The spec's smaller `EvolverOutcome` enum does not capture
all currently returned outcomes.

### CQ objective loop

Completion requires the configured CQ pass-rate and unknown-rate thresholds.
Fragmentation is measured elsewhere but is not an exit condition.

For each iteration, the loop selects the first still-targetable failing CQ,
routes it using the CQ text and aggregate graph health, invokes one focused
behavior, re-evaluates the gate, and stops on success, exhausted targetable
questions, or the configured iteration count.

The top-level `:budget` argument is accepted but does not control this loop. The
actual loop limit comes from `evolver-config.max-iterations`, defaulting to three.

The current focused-intervention binding has three important behaviors:

- it always acts on the first source/profile, while reusing the last successful
  source's Model-spec, candidate axioms, and embed fields;
- a system/behavior failure that makes no measured progress marks the targeted
  CQ unanswerable, conflating execution failure with absent source evidence;
- progress is true if *any* CQ leaves the failing set, not necessarily the CQ
  targeted by the intervention.

Those are current behaviors, but they do not pass the “would we rebuild this?”
test. They are proposed code bugs, not requirements.

## Durable facts versus returned diagnostics

Durable today:

- ontology requirements/CQ revisions;
- accepted Model-spec revisions per ontology/source;
- modeled Source refusals and their evidence;
- container classifications;
- concepts, relationships, axioms, equivalences, evidence, embeddings, and index
  records;
- CQ evaluations and graph projections.

Returned but not found as ontology-domain events/projections:

- the Evolution run itself and its selected mode;
- final run status and termination reason;
- Source passes and complete source reports;
- survey profiles and the synthesized shared vocabulary as run facts;
- selection, hierarchy, and value-recovery reports;
- CQ intervention route, reasoning, baseline, outcome, and history.

`specs/ontology.allium` models `EvolverRun`, `SourceProfile`,
`DiscoveredVocabulary`, and `SourcePass` as entities. That is materially stronger
than the current persistence contract.

## Candidate behavioral obligations

The tended Allium should eventually express obligations equivalent to these,
after the grill resolves their open choices:

1. A consumer can request one Evolution run over a granted ontology scope,
   nonempty source set, and nonblank goal.
2. Greenfield and maintain share one pipeline; maintain reads and evolves the
   existing graph.
3. One shared vocabulary is synthesized before per-source modeling.
4. Sources are processed against graph state accumulated earlier in the run.
5. A governing Model-spec revision must be durable before any concept lands
   under it, or the source must fail without landing.
6. Every modeled refusal is durable and independently explainable.
7. Every stage failure prevents dependent stages from claiming success.
8. A Run report distinguishes source failure, partial landing, CQ failure, and
   successful completion without overwriting one outcome with another.
9. Each Focused intervention names its target CQ and source scope, reads the
   evidence necessary to choose a route, and records what changed.
10. Execution failure never proves a CQ unanswerable.
11. Progress is attributed to the targeted CQ, not any unrelated verdict change.
12. The run stops at a real, observable budget and surfaces which bound fired.

## Claude artifact — current-state classification

| Artifact finding | Present verdict |
|---|---|
| W1 identity instability | **Partially addressed.** Within-run keying gate and landed-keying immutability exist; carry-forward/abstain and the concept revision pointer do not. Vocabulary/model variance remains possible. |
| W2 keying fields unenforced | **Addressed for the modeled gate.** IK-3a now compares and re-asks/refuses. |
| W3 CQ loop amplifies | **Still open, narrowed.** Futility guards improved, but route context is still thin, full re-model/extract remains possible, and source/spec binding is incorrect. |
| W4 orchestration around the tree | **Specified, unimplemented.** The tended contract requires one linked ORC execution and native re-tick; current top-level orchestration remains plain Clojure. |
| W5 three sources without current proof | **Open.** No accepted current-SIO five-source accretion proof exists. |
| W6 complete can be fragmented | **Specified, unimplemented.** Confirmed fragmentation now blocks `complete`; the current exit gate still omits it. |
| W7 no merge path at zero model budget | **Still deliberate.** Prevention at the keying gate is stronger, but ambiguity has no correction/retraction path. |
| W8 no leaf retry/preserved fan-out failures | **Specified, unimplemented.** Bounded attributed attempts are required; fan-out remains hand-rolled. |
| W9 believed budget differs from actual | **Specified, unimplemented.** One parent reservation ledger is required; top-level `:budget` remains unused. |
| W10 dead Landing gate | **Resolved in intent.** Resolve-identity-then-commit retires it; quarantine/review behavior remains to implement. |
| W11 declared grain leaves no durable link | **Partially addressed.** Revisions persist grain, but IK-2's concept→revision pointer is absent and a failed revision write does not stop landing. |
| W12 keying comparison used only for spelling | **Addressed by IK-3a.** |
| W13 no retraction/supersession | **Open by design.** This is why landed keying is immutable. |
| W14 no aggregation-safety model | **Still open/not in the active identity arc.** |

The artifact's proposed “one real tree with one described blackboard” is now
ratified at the behavioral boundary: one Evolution run is one composed ORC
workflow with a parent blackboard. This directly addresses W4, route starvation,
invisible retry policy, and disconnected budget accounting. It still carries
migration risk and does not authorize replacing extraction fan-out with
`:map-each` while the documented `:map-each` + `:delegate` write-loss behavior is
unresolved.

## Spec impact

Ratified during the grill:

- the runtime semantic profile is graph-native hybrid retrieval and
  assertion-driven evaluation: BFS/spreading activation over persisted edges is
  a first-class fused retrieval signal, while unmaterialized OWL entailment is
  not runtime behavior;
- richer OWL/SHACL semantics remain available through an explicitly named
  reasoning/export profile, and context-dependent modeling heuristics do not
  become universal correctness gates;
- Landing gate and Unverified draft are retired: resolve-identity-then-commit is
  the only route to visibility, so rejected work cannot remain as a mutable,
  later-landable ontology object;
- transparency and remediation live in separate facts: immutable Draft
  quarantine, intentional Source refusal, and traced Execution failure;
- an optional Review case owns re-review, and a correction creates a new linked
  Model-spec revision, extraction attempt, or Source pass rather than mutating
  the rejected draft or waiving identity/well-formedness invariants;
- confirmed identity fragmentation is a deterministic correctness failure and
  blocks `complete`, independently of CQ results;
- suspected identity fragmentation is a separately reported heuristic health
  signal that may open a Review case but does not automatically block
  completion;
- extraction fan-out is specified through observable Container extraction
  attempts, not a fixed topology: every selected container has an attributed
  child execution, outcome/failure, produced-draft counts, and bounded
  concurrency inside the parent Evolution run;
- `:map-each`, generated composition, delegates, or another ORC-native construct
  may implement that contract, but an opaque host loop of unrelated executions
  may not;
- every newly landed concept carries an immutable direct Minting-revision
  pointer; later contributions retain their own provenance/revision lineage and
  do not overwrite it, while unrecoverable legacy provenance is explicitly
  unknown rather than guessed;
- `run-evolution!` is the canonical public evolutionary operation and executes
  a prebuilt, versioned Evolution workflow as one ORC tick; workflow building
  and delegate wiring stay off the request path;
- legacy direct-builder APIs remain explicitly deprecated, separately named
  behavior until equivalence is proven or an announced breaking release removes
  them; they are never silently redirected based on name compatibility;
- the Grain-projected Evolution record persists domain lifecycle and decisions,
  while the linked ORC Execution trace persists node/tick mechanics; stable
  run/pass/attempt and root-trace identities join the layers without duplicating
  large blackboards or draft payloads;
- Run lifecycle (`pending|running|blocked|terminal`), terminal Run outcome
  (`complete|partial|failed|cancelled`), typed Termination reason, and Failed
  stage are orthogonal facts rather than an expanding `failed-at-*` status enum;
- mandatory and optional capabilities are accepted before execution; partial is
  never success, while an optional signal may degrade without changing outcome
  only when the degradation is explicit;
- every CQ intervention is bound before execution to its target question,
  Source pass, container/evidence gap, behavior, governing Model-spec revision,
  and baseline verdict; progress is scored against that target rather than any
  incidental CQ improvement;
- each run owns its Question evaluations; evaluation freezes the complete
  replay-stable Producer-candidate set for the exact Evidence gap only after
  validating coherent run/Source-pass/Container/Model-spec-revision scope, and
  an intervention claims one available Producer plus its exact parent reservation
  before focal work, and neither that reservation nor its focal trace can be
  reused by a second Producer;
- intervention completion derives the exact resulting same-question evaluation
  and attributable accepted-Concept count from the focal trace rather than
  trusting caller-authored outcomes;
- Execution failure never establishes unanswerability; an Unanswerable question
  requires that exact resulting evaluation to remain latest and every Producer
  frozen for it to be completed. Available, claimed, and failed Producers remain
  unexhausted. A dedicated authorized CQ review decision is the independent
  direct closure path, including for an empty Producer set. Older Producer
  history cannot poison a newer Evidence gap; review closure waits for claimed
  Producers to settle and then atomically records the decision, closes, and
  fences later work. Neither
  path waives or hides an attributed system failure;
- one durable Evolution budget governs the parent run and every delegate,
  including the CQ-intervention limit and explicit stage reservations; no child
  creates fresh unaccounted budget and no field presented as enforced may be
  ignored;
- domain-budget exhaustion is distinct from the larger ORC `:max-ticks` and
  hard-timeout safety backstops, whose exhaustion is an execution-limit failure;
- SHACL support is a versioned fail-closed capability matrix: ORC accepts and
  interprets only named constructs, portable shapes externally round-trip, and
  `:code-symbol` remains an explicitly non-portable ORC extension;
- SHACL Advanced Features are unsupported by default and become supported only
  as individually specified and tested matrix entries;
- every relationship exports its ordinary triple; metadata-rich relationships
  additionally export a stable-IRI RDF Relationship statement carrying
  evidence, confidence, validity, supersession, and provenance, while bare
  relationships create no reification noise;
- RDF-star is a future optional profile only after compatibility and lossless
  round-trip proof; the current blank-node statement form remains a legacy
  import compatibility concern, not the durable identity contract;
- the default Evolution profile requires the core Survey-through-CQ pipeline,
  relationship/referential checks, axiom/TBox processing, validation,
  confirmed-fragmentation checking, durable reporting, and an ontology-scoped
  BFS-traversable graph;
- additional retrieval signals are declared mandatory or optional in the
  accepted Retrieval profile; mandatory failure prevents `complete`, optional
  failure is explicit degradation, and a run never claims an unavailable
  signal;
- delivery is gated in dependency order: tend and analyse the ratified spec;
  implement public-boundary tracer bullets including IK-2/IK-3b/IK-5 and the
  composed run contract; complete IK-6 whole-spec proof; run the current
  five-source capstone; only then choose unrelated broad arcs from evidence;
- one Evolution run is one ORC workflow execution;
- its parent blackboard carries the run's cross-step context;
- the parent composes independently versioned subbehaviors through `:delegate`;
- this does not require a flat tree or forbid right-sized standalone `:llm`
  leaves;
- decomposition follows behavioral responsibility rather than node count: an
  atomic parent-local operation remains a direct node, while an independently
  meaningful methodology, contract, reuse boundary, version, or evolution
  lifecycle may be a delegated subbehavior even when implemented by one node;
- `:repl-researcher` is reserved for work whose execution-tree shape is not
  knowable at authoring time, rather than used as a synonym for difficult LLM
  work;
- the bounded CQ objective loop is first-class ORC control flow: each
  intervention, gate re-evaluation, and termination reason remains visible in
  the durable execution record;
- that known-shape objective loop is not hidden inside `:code`, treated as a
  fixed-collection `:map-each`, or delegated to a model-controlled recursive
  `:repl-researcher` loop;
- the loop uses ORC's existing whole-tree re-tick contract: a condition returns
  `:running` through `:on-fail :running`, the same durable tick restarts at the
  root with its blackboard state preserved, and `:max-ticks` supplies an
  independent engine safety bound;
- domain completion does not rely on exhausting `:max-ticks`: routed terminal
  branches explicitly record gate success, exhausted domain budget, or no
  targetable intervention, while leaf/delegate failure remains failure;
- ontology writes inside the run remain command → event → projection;
- existing subbehaviors are re-housed, not rewritten;
- extraction fan-out is not forced into `:map-each`; any chosen ORC-native
  implementation must prove its required attribution and failure/result
  semantics.

Recorded in the component ADRs and behavioral spec. The remaining questions are
implementation choices, not unresolved product behavior:

1. the exact durable Draft-quarantine, Execution-failure, and Review-case
   contracts, which are ratified target behavior but not fully implemented;
2. the event/schema/projection implementation of the ratified Evolution-record
   and Execution-trace links;
3. the implementation shape and legacy migration for the ratified hard
   precondition that an accepted Minting revision exists before new landing;
4. the event/schema/projection implementation of the ratified frozen
   Producer-candidate set and CQ review-decision surfaces;
5. the exact enforceable and observational dimensions in the initial Evolution
   budget schema and its reservation ledger;
6. how confirmed and suspected fragmentation are derived and persisted under
   the ratified split;
7. migration from the existing `OntologyBuild` projection without conflating it
   with the newly specified Evolution run.

### Re-tick falsification result

A throwaway deterministic prototype exercised the public workflow/build/execute
surface and the real asynchronous Grain event-store path. Its root used only
`fallback`, `sequence`, static conditions, code leaves, and `:on-fail :running`.
It proved four cases:

- gate success after two interventions: one setup, history `[1 2]`, explicit
  `gate-passed`, and four ordered root iterations ending in success;
- no target after one intervention: explicit `no-targetable-intervention` and
  three ordered root iterations ending in success;
- domain budget after three interventions: explicit `budget-exhausted` and five
  ordered root iterations ending in success, before the larger engine cap;
- an intervention exception on the second attempt: one completed intervention,
  no domain terminal reason, and a root failure rather than a false exhaustion.

The focused `running-retick-test` was also independently rerun: 4 tests, 9
assertions, zero failures/errors. The throwaway file was removed after this
result was captured. The remaining work is documentation and ontology workflow
composition, not a new ORC control primitive.

The P-1 extension then tested the missing composition combination against the
current runtime: one prebuilt child workflow was invoked through `:delegate`,
its writes accumulated on the parent blackboard across three whole-root
iterations, the parent retained one durable tick/execution identity, and two
child executions remained linked through the trace family. A second case made
the delegated intervention throw on its second call; the root failed after two
iterations with no fabricated domain Termination reason. The throwaway
prototype passed 2 tests with 12 assertions, and the existing re-tick plus
delegate suites passed 10 tests with 33 assertions. The prototype was removed;
DET-E2E-151 retains the combined contract for EV-4's durable tracer.

The `/tend` pass is complete. Next, use the emitted obligation IDs to produce
vertical public-boundary slices; generated tests remain immutable contract
evidence and must be RED before implementation.
