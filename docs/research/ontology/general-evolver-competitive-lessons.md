# Lessons for the general ontology manager and evolver

Canonical [repository copy](general-evolver-competitive-lessons.md):
`/Users/darylroberts/Desktop/Code/orc/docs/research/ontology/general-evolver-competitive-lessons.md`.
Desktop reading copy:
`/Users/darylroberts/Desktop/ORC-ONTOLOGY-COMPETITIVE-LESSONS.md`.
Use the repository copy for updates; refresh the Desktop copy after decisions.

## 1. Read this synthesis with the evidence and checkpoint plan

The intended product is a standalone ontology management and evolution repository
built with ORC. ORC supplies durable workflow execution; the application owns domain
identity, claims, evidence policy, ontology changes, releases, and consumer queries.
This concerns the general builder, not harvest or ORC's self-improving workflow layer.

Read this synthesis alongside the [implementation handoff](/Users/darylroberts/Desktop/ORC-ONTOLOGY-EVOLUTION-HANDOFF.md),
[detailed source audit](general-evolver-source-audit.md), and
[alignment and checkpoint plan](../../build-timeline/handoff-plan/general-evolver-alignment-and-checkpoints.md).
Read the [decision and judgment follow-on](general-evolver-decision-assessments.md)
for current `orc-skills` evidence and where cheaper broad assessment fits.
The audit preserves inspected paths, source pins, historical findings, corrections,
and evidence limitations. The checkpoint plan carries settled decisions and open
questions; neither document awards implementation acceptance.

The local comparison used the dirty `feature/ontology-architecture` worktree at
`c00bda7e4aa509602b47419a7d9b4f579568a89f`, not HEAD alone. Existing uncommitted
implementation and design artifacts are part of the evidence. The
[behavioral specification](../../../specs/ontology.allium) and current accepted
ledgers remain authoritative. No current-system live providers, broad tests, or
competitive runtime benchmarks were run for the deeper research review.

Inspected competitor commits:

| Project | Source pin |
|---|---|
| Helix Foundry | `48a161a57a09d2691e0a8b0dca93189bb74aee0f` |
| AWS Context Ontology Accelerator | `052b5a2840ba9ceb47c43e4a933f79d0a9b29308` |
| Hindsight | `44d5340148fd47efb34e184d61f87ab5e2d8d1e2` |
| Graphiti | `a9ef13f7e2cce23e92abd2f76947f42e270da25a` |
| AutoSchemaKG | `d0a1666ae6621806faf814504c73678de4e809f2` |
| ATOM/iText2KG | `840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d` |
| OntoGPT | `9224d33f84cce7097c3519e1d9f0e2be46cec056` |
| LightRAG | `453dce83d6d0354a06e46c8d4029a0895c4e054b` |

Moving main branches and separately cited documentation can differ. Source review
establishes mechanisms and static risks, not independently measured quality.

## 2. Corrected starting point: adaptation is already the design

Earlier comparison framed several existing capabilities too narrowly. The builder
is not merely extracting fixed-schema entities and appending them:

- Model receives the goal, source profile, shared discovered vocabulary, semantic
  aliases, and graph context. It matches types by meaning, admits genuinely new
  types, and proposes representation and candidate axioms. In the older composed
  evolver, each source is modeled against refreshed graph state. Model's reasoning
  leaf is not itself the entire exploration/retrieval pipeline.
- Maintain explicitly includes new classes/properties and entity **and**
  attribute/feature reconciliation. IPEDS first, followed by O*NET, is within the
  accepted adaptive promise; no new generic schema-discovery architecture is needed.
- CONNECT moved shared O*NET skills/features from buried attribute lists to
  traversable canonical nodes and weighted relationships. The model authors their
  representation from source meaning rather than reusable code naming O*NET fields.
- Existing same-URI enrichment combines incoming drafts with the landed concept,
  preserves earlier attributes, surfaces conflicts, and updates the existing entity.
  This demonstrates an enrichment mechanism; differently named mentions still need
  correct resolution into that identity.
- CQ failure directs focused work toward the responsible subbehavior, with honest
  unanswerable outcomes. BFS/spreading activation, embeddings, and ColBERT already
  exist; their declared integration and effectiveness need proof rather than a new
  generic retrieval subsystem.

Sources: [evolutionary-builder PRD](../../build-timeline/prd/2026-06-17-general-purpose-evolutionary-ontology-builder.md),
[Model](../../../components/ontology/src/ai/obney/orc/ontology/core/model_subbehavior.clj),
[CONNECT decision](../../build-timeline/issues/onet-connectivity/CONNECT-3-junction-grain-element-nodes.md),
[occurrence union and update](../../../components/ontology/src/ai/obney/orc/ontology/core/rlm_discovery.clj).

The historical [EB11 live proof](../../build-timeline/live-verify/EB11-maintain.md)
extended an existing graph from eight concepts/four relationships to eleven/seven,
reused existing occupation URIs, introduced certifications, and re-gated questions.
Its stated limits matter: zero attribute-granularity links and zero formal TBox
axioms in that run. It does not prove the differently named welder-transcript case.

Graph growth, canonical integration, and historical reformation are different
claims. The current handoff records a rejected EV8R convergence prototype whose
accepted identities were draft-derived rather than using resolved contribution
targets. The mature compiler's enrichment behavior cannot automatically establish
that the new canonical path preserves it. The
[direction audit](../../build-timeline/issues/ontology-direction-audit.md) records
GM1 as landed but GM2–GM4 mention-log reformation, order independence, and CQ-driven
rederivation as accepted design still unbuilt. Landed-keying immutability is an
intentional safety boundary until a supported migration lifecycle exists.

## 3. What the comparison actually establishes

The defensible contribution is the combination of adaptive modeling,
evidence-grounded identity, durable provenance, CQ-directed repair, accountable
review, and ontology representation. Basic semantic matching and incremental graph
growth are not unique. No reviewed project establishes that this combination is
redundant; no current evidence establishes superior accuracy, cost, or reliability.

| Project | Concrete strength to learn from | Boundary of the inspected mechanism |
|---|---|---|
| Helix Foundry | Observed key overlap, executable mappings, exact input-version checks, staged generation activation | Operational business graph; structural/execution validity does not establish semantic truth or CQ-directed historical reformation |
| AWS COA | Reference grounding, OWL induction, reasoners/SHACL, relational mappings and virtual queries | Acceptance does not require successful validation; the CQ validator is a stub; grounding and mapping paths have different policies |
| Hindsight | Source-dependent observations, replacement/deletion repair, revision checks before consolidation commit | Principally fact/observation memory; not a general ontology constraint or class-migration engine |
| Graphiti | Semantic entity resolution and temporally qualified assertion handling | Application-supplied types and fact evolution are distinct from governed class-definition evolution; source removal has narrower repair |
| AutoSchemaKG | Genuine bottom-up conceptualization of entities, events, and relationships | Concept links alone do not establish formal subclass semantics, versioned constraints, or safe prior-classification migration |
| ATOM/iText2KG | Atomic-fact-first extraction and incremental temporal merging | Embedding merges and reported benchmark gains do not establish independent identity truth or complete source-dependency repair |
| OntoGPT | Supplied schemas, reference-term grounding, validation and repair reporting | Useful controlled grounding adapter; not a general open-ended ontology evolver |
| LightRAG | Source withdrawal journals, surviving-support subtraction, reconstruction and recovery ordering | Retrieval graph maintenance rather than general class/axiom governance; guarantees differ by repair policy |

The [source audit](general-evolver-source-audit.md) retains the evidence for these
boundaries and avoids treating research papers, managed services, and inspected
open-source implementations as interchangeable proof.

## 4. Highest-value new capability: correction and surviving support

Hindsight's current document replacement invalidates dependent observations and
queues surviving evidence for reconsolidation; the inspected SQL consolidation rechecks source
revision/liveness before committing. LightRAG repairs shared graph content from
surviving support and retains recovery anchors until downstream changes are durable.
These are substantial implemented lifecycle mechanisms, not proofs of flawless
semantic repair. [Hindsight replacement](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/fact_storage.py#L147-L325),
[LightRAG reconstruction](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/operate.py#L1102-L1205).

Local file/content SHA-256 tracking already exists in the
[Source registry](../../../components/ontology/src/ai/obney/orc/ontology/core/source_registry.clj).
The improvement is lifecycle completeness: pin the exact evidence read, parser and
transform revision, accepted claim support, and dependencies of derived views.
The URI-only fallback for a pathless remote source is not an immutable content
version. Source passes and Producer attribution are useful foundations but do not
already implement universal withdrawal and reconstruction.

Correction should locate affected claims, relationships, axioms, indexes, and CQ
evidence. Independently supported knowledge should survive; unsupported derivations
should leave the current accepted view while their history remains explainable.
Support counts are not automatically independent corroboration, authority, or
extraction confidence.

Source deletion, evidence withdrawal, factual correction, and legitimate expiration
have different meanings. A partial supplement cannot silently become a replacement
snapshot whose missing rows imply withdrawal. **Import replacement and automatic
identity policy have not been ratified**; this note does not choose them. Focus
future discovery on an explicit correction/withdrawal contract and its effects.

Deeper tracing qualifies those lessons: Hindsight's inspected streaming replacement
commits batches rather than demonstrating a complete-document swap. LightRAG can
finish ordinary deletion without semantic reconstruction, and its structural
fallback can preserve old text while removing citations. Operational success and
safe current answers need separate evidence. These are source-path inferences,
not newly reproduced failures. See the [detailed lifecycle qualifications](general-evolver-source-audit.md#65-replacement-completeness-differs-from-batch-atomicity)
and the [pending lifecycle grill](../../build-timeline/grill-sessions/general-evolver-lifecycle-and-readiness.md).

## 5. Temporal truth, grounding, and publication

### Temporal truth

Graphiti combines semantic contradiction decisions with deterministic temporal
comparisons; ATOM distinguishes observation time from extracted validity intervals.
[Graphiti](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/graphiti_core/utils/maintenance/edge_operations.py#L715),
[ATOM](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/itext2kg/atom/atom.py).

An old January employment statement arriving in April must not automatically undo
a supported February job change. A correction that the January claim was false is
different from genuine expiration. Event replay reconstructs stored history; it
does not alone define valid-at-time or known-at-time truth. Define these semantics,
conflicts, unknown validity, and correction precedence alongside support repair.
Newness alone should not defeat stronger earlier evidence.

### Optional external grounding

Internal semantic vocabulary matching is already present. AWS and OntoGPT add a
different capability: check induced terms against supplied external ontologies,
record term existence/obsolescence, vocabulary version, chosen alignment, and
unresolved or repaired results. Novel local terms must remain possible.
[AWS grounding](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/inducer/strategies/table_to_ontology.py#L327-L450),
[OntoGPT](https://github.com/monarch-initiative/ontogpt/blob/9224d33f84cce7097c3519e1d9f0e2be46cec056/src/ontogpt/engines/knowledge_engine.py#L504-L610).

Individual identity, class equivalence, hierarchy, approximate concept alignment,
and domain association require different relations. A program and similarly named
occupation can be related without being equated. Existing local axiom categories
already express distinctions; strengthen decisions and evidence rather than
declaring the distinction absent. [W3C mapping semantics](https://www.w3.org/TR/skos-reference/#mapping).

### Consumer releases

Helix binds publication to reviewed proposal content, input versions, and base
generation, rechecks freshness, and switches the active generation after staging.
This supplies coherent visibility; it is not a distributed atomic transaction over
all staging writes. [Publication guards](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/assistant.ts#L1478-L1791).

A later application release contract can pin graph frontier, Model revisions, Source
versions, validation profile, and CQ evidence. Review should show changes,
regressed questions, conflicts, and affected consumers. Approval must apply to the
candidate inspected; graph/query/index activation must agree. Returning consumers
to a prior release differs from erasing evidence or reversing domain history.
Current run/workflow versioning is a foundation, not equivalent release behavior.
This is a follow-on management decision, not a new prerequisite for initial proof.

## 6. Strengthen existing seams before adding platform breadth

Formal validation should remain a declared capability with versioned external
adapters and retained reports. AWS has real HermiT/SHACL infrastructure, but its
inspected acceptance calls `ingest_ontology` with `validate=False`; its CQ validator
returns `CQ_NOT_EVALUATED`. This is a current finding at the pinned commit, not
merely a historical bypass to dismiss. [Acceptance](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/proposals.py#L1197-L1281),
[CQ stub](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/validation/validators/tier3.py#L197-L231).

Local EV-12/13 already own supported SHACL/RDF contracts. Preserve P-2's human
decision; do not build an entire embedded OWL reasoner or treat unsupported features
as passing. Structural validity, consistency, source entailment, and useful question
answers are separate evidence. Repairing a target question must protect earlier
supported questions and avoid unsupported claims.

Atomic text extraction is a useful experiment through existing specialists. Measure
omissions, invented claims, lost context, negation, and temporal qualifications.
Survey and older text specialists exist; a complete prose route through the current
container-based Extract composition still needs proof. Neither a blanket claim of
no text support nor assumed transcript readiness is justified.

AutoSchemaKG's conceptualization can inform measured strengthening of existing
vocabulary proposals. Evidence that does not fit the current Model-spec should
remain attributable and eligible for reconsideration. This overlaps accepted
proposal/review intent; it is not evidence of a missing discovery architecture.

For stable structured sources, retain deterministic full-source transforms and
consider reusable declarative mappings when repeated source use justifies them.
AWS's R2RML/virtual query machinery is a useful reference. Federation remains a later
consumer-driven capability. Keep ontology-specific truth, release, and migration
policy in the standalone application; use ORC's existing delegation, execution,
tracing, capability, and evaluation seams.

## 7. Settled sequence and readiness claims

1. **Continue the existing owned completion arc and an early evidence track in
   parallel.** Preserve the handoff's creation-guard correction, EV-5B/EV-11/EV-9PI
   dependencies, retrieval work, P-2/EV-12, EV-13, and full EV-14/EV-15 gates. Small
   checkpoints supplement these gates and receive no automatic capstone credit.
2. **Prove intended adaptation and enrichment first.** Begin with real
   education/careers evidence: IPEDS establishes programs; O*NET introduces new
   occupational structure and shared features; supported crosswalk evidence connects
   programs to occupations. A differently worded transcript must enrich the right
   existing occupation while preserving context and unrelated supported knowledge.
3. **Challenge transfer early.** Exercise difficult structured formats first and
   prose in the same campaign, then held-out unfamiliar domains/representations
   without domain-specific code or prompt tuning. Report coverage and omissions
   alongside incorrect claims, merges, and links. Small sources must be real and
   sufficient to expose the behavior, not hand-selected easy demonstrations.
4. **Use correctness-first incremental readiness.** Each checkpoint yields persisted
   before/after evidence, protected questions, negative controls, failure findings,
   and the exact claim passing permits. Distinguish deterministic contract proof,
   live semantic evidence, and full integration acceptance. No exploratory spending,
   token, or time caps are wanted; record actual use. Existing production budget
   behavior and the separately accepted EV-15 budget contract remain distinct.
5. **Make source correction and temporal truth the next new production capability
   after initial evidence.** Follow with optional external grounding and coherent
   consumer release lifecycle as justified. Preserve landed identity guards until a
   supported migration design replaces them.
6. **Prove historical reformation separately.** GM2–GM4 and source-order behavior
   need their own evidence; successful graph growth does not establish them.
   Append-only mentions provide replayable inputs, but do not by themselves prove
   order independence of context-sensitive or nonmonotonic derived decisions.

The owner subsequently accepted small independently checked, source-anchored
references frozen before evaluation. Their request to reconsider cheaper broad
judging is compatible with that choice. The
[retained Jev campaign](general-evolver-decision-assessments.md#2-what-the-skills-collection-actually-proves)
supports broad checking feasibility, not ontology-specific accuracy. The builder
already has semantic Model/CQ judgments; newer finite-decision transport can make
additional stage assessments cheaper. The owner accepted broad observation from
the early checkpoints and task-specific proof before promoting a new check to an
inline effect. They emphasized wide, parallel checking according to the skills.

Do not make a general provider choice from price alone. Current primary evidence
shows different context, calibration, modality and task strengths for Jev, Clef,
Laya and OpenAI Decisions. The newer skills pin is ahead of this ontology branch;
adoption requires a compatible adapter/runtime proof. J0–J4 in the follow-on note
spell out receipts, checked cases, real-pass reporting, transfer and a possible
bounded inline trial. This evidence track complements the existing arc and source
correction priority; it does not require finishing every provider integration.

The follow-on note now distinguishes native multi-question requests, ORC parallel
specialists and concurrent graph effects. It specifies shared immutable evidence,
disjoint writes, complete subject/question coverage, separate physical-call
accounting, contradiction retention and sequencing after dependent observations.
These are composition requirements, not measured speedup or permission for new
graph effects. Keep meaningful whole-goal assessment alongside many local checks.

These decisions are carried into the
[checkpoint plan](../../build-timeline/handoff-plan/general-evolver-alignment-and-checkpoints.md).
Its unresolved trade-offs return to `/grill-with-docs`, one evidence-backed question
at a time, without reopening settled decisions or using ask-user tools. The evidence
track should answer whether existing mechanisms deliver maintained, useful knowledge
before another broad architecture arc moves the finish line.
