# General ontology evolver: source audit and corrected comparison

Read the [competitive lessons](general-evolver-competitive-lessons.md) for the
assessment and the [alignment, improvements, and checkpoints handoff](../../build-timeline/handoff-plan/general-evolver-alignment-and-checkpoints.md)
for the follow-on work. The [original implementation handoff](/Users/darylroberts/Desktop/ORC-ONTOLOGY-EVOLUTION-HANDOFF.md)
remains authoritative for accepted obligations, continuation order, and execution
restrictions. This audit supplies evidence; it does not replace that handoff.
The [decision and judgment follow-on](general-evolver-decision-assessments.md)
adds the owner's newer `orc-skills` question and current provider research.
The [remaining lifecycle grill](../../build-timeline/grill-sessions/general-evolver-lifecycle-and-readiness.md)
separates settled contracts from the next product decisions and records the pending
question. Its recommendations are not ratified behavior.

Canonical repository file: [general-evolver-source-audit.md](general-evolver-source-audit.md).
Desktop reading copy: [ORC-ONTOLOGY-SOURCE-AUDIT.md](/Users/darylroberts/Desktop/ORC-ONTOLOGY-SOURCE-AUDIT.md).
The repository file is the editable canonical record; the Desktop copy points back
to it and to the related reading copies.

## 1. Question, investigation boundary, and confidence labels

The question is whether the general ontology management and evolution application
being built with ORC remains a worthwhile direction, and which competing mechanisms
should inform its completion. This concerns the general ontology builder, not
harvest or ORC's optional self-improving workflow layer. The intended eventual
product is a separate repository built with ORC; ontology-specific truth, release,
and migration policies belong to that application.

An initial comparison understated local adaptive modeling, semantics, and
enrichment. The corrective investigation reconstructed the grills, decisions,
PRDs, architecture, issues, live reports, and current code before revisiting the
competitors. Fresh agents examined local design history, Helix/AWS, and memory and
graph projects; the orchestrator independently checked material source claims.
Public source caches were inspected at the immutable revisions below. The breadth
of inspection is not identical: Helix, AWS, Hindsight, and Graphiti received deeper
lifecycle tracing; OntoGPT and LightRAG were targeted lesson investigations.

| Label | Meaning and limit |
|---|---|
| **Implemented mechanism** | An inspected executable source path implements the stated mechanism. No new runtime correctness claim follows. |
| **Historical live evidence** | An existing local report records real execution with specified inputs and results. It is narrower than current whole-workflow acceptance. |
| **Accepted intent** | A local specification, decision, or ratified design commits to the capability. Its implementation and proof are separately identified. |
| **Static inference** | A consequence or risk inferred from inspected control flow, data shape, or contrasting paths; not newly reproduced. |
| **Unverified integration** | Components exist or behavior is intended, but this review did not establish the complete connected production path. |
| **Author-reported result** | A project paper, README, or benchmark reports a result. It was not independently reproduced here. |
| **Recommendation** | A proposed improvement or proof priority. It is not newly ratified behavioral policy. |

Absence claims apply to the paths and artifacts inspected. They are not proofs
that no related capability exists anywhere in a repository, consumer deployment,
managed product, or subsequent revision. Source anchors are aids to navigation;
local line numbers can move in the dirty worktree.

### Exact local worktree

| Item | Inspected identity |
|---|---|
| Repository | `/Users/darylroberts/Desktop/Code/orc` |
| Branch | `feature/ontology-architecture` |
| HEAD | `c00bda7e4aa509602b47419a7d9b4f579568a89f` |
| Working copy | Dirty; 74 tracked files were modified at the corrective review checkpoint. The uncommitted content was inspected. |
| Implementation continuation | Desktop handoff: EV-5B `29 obligations, 10 covered, 19 uncovered`, continuation tick 39, DET239/240 accepted. |

HEAD alone cannot reconstruct the reviewed implementation. The handoff's 393
untracked **status entries** is not comparable to a recursively enumerated
individual-file count. Different counting modes must not be described as a sudden
worktree mutation. The research and documentation work does not clean, reset,
stage, commit, or rewrite the accepted implementation.

### Immutable competitor revisions

| Project | Inspected revision | Local cache, for reproducibility only |
|---|---|---|
| [Helix Foundry](https://github.com/HelixDB/helix-foundry/tree/48a161a57a09d2691e0a8b0dca93189bb74aee0f) | `48a161a57a09d2691e0a8b0dca93189bb74aee0f` | `/private/tmp/competitor-builder-audit-helix` |
| [AWS Context Ontology Accelerator](https://github.com/aws/context-ontology-accelerator/tree/052b5a2840ba9ceb47c43e4a933f79d0a9b29308) | `052b5a2840ba9ceb47c43e4a933f79d0a9b29308` | `/private/tmp/competitor-builder-audit-aws` |
| [Hindsight](https://github.com/vectorize-io/hindsight/tree/44d5340148fd47efb34e184d61f87ab5e2d8d1e2) | `44d5340148fd47efb34e184d61f87ab5e2d8d1e2` | `/private/tmp/orc-competitor-audit-hindsight` |
| [Graphiti](https://github.com/getzep/graphiti/tree/a9ef13f7e2cce23e92abd2f76947f42e270da25a) | `a9ef13f7e2cce23e92abd2f76947f42e270da25a` | `/private/tmp/orc-competitor-audit-graphiti` |
| [ATOM/iText2KG](https://github.com/AuvaLab/itext2kg/tree/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d) | `840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d` | `/private/tmp/orc-competitor-audit-itext2kg` |
| [AutoSchemaKG](https://github.com/HKUST-KnowComp/AutoSchemaKG/tree/d0a1666ae6621806faf814504c73678de4e809f2) | `d0a1666ae6621806faf814504c73678de4e809f2` | `/private/tmp/orc-competitor-audit-autoschemakg` |
| [OntoGPT](https://github.com/monarch-initiative/ontogpt/tree/9224d33f84cce7097c3519e1d9f0e2be46cec056) | `9224d33f84cce7097c3519e1d9f0e2be46cec056` | `/private/tmp/orc-competitor-audit-ontogpt` |
| [LightRAG](https://github.com/HKUDS/LightRAG/tree/453dce83d6d0354a06e46c8d4029a0895c4e054b) | `453dce83d6d0354a06e46c8d4029a0895c4e054b` | `/private/tmp/orc-competitor-audit-lightrag` |

The Hindsight and Graphiti pins supersede the initial note's `8caa109` and
`6ba19a1` snapshots. Helix and AWS were re-inspected at the same revisions as the
earlier comparison. A moving main-branch page is not evidence that the pinned
source behaves identically. Temporary caches can disappear; the pinned links are
the durable source references.

## 2. Reconstructing the local evolution story

### 2.1 General substrate and builder adapter

**Accepted intent.** The original architecture treats the ontology substrate as
the general product foundation and the builder as a write adapter. Domain facts
are event-canonical; usable graph/index views are derived. Sources can include
CSV, SQL, Excel, JSON, text, and RDF. A fresh ontology and an existing ontology use
the same graph substrate. Embeddings, ColBERT, lexical signals, and graph-native
BFS/spreading activation are part of the existing retrieval direction.
The original narrative already includes later experiential or podcast knowledge
enriching a structured graph; that is not a competitor-inspired new requirement.

Read the [architecture](../../ARCHITECTURE-ONTOLOGY.md),
[architecture grill](../../build-timeline/grill-sessions/2026-06-10-orc-ontology-architecture.md),
and [substrate/builder rebuild PRD](../../build-timeline/prd/2026-06-12-ontology-substrate-and-builder-rebuild.md).
Their earlier API and orchestration details must be read alongside later accepted
contracts rather than treated as the current interface verbatim.

### 2.2 From a flat stage list to delegated evolutionary behavior

**Accepted intent.** The
[general-purpose evolutionary-builder PRD](../../build-timeline/prd/2026-06-17-general-purpose-evolutionary-ontology-builder.md)
deepens the earlier flat-stage redesign into reusable delegated subbehaviors:
Survey/Profile, Model, Extract, Reconcile/Resolve, Axiom/TBox, Embed/Index,
Validate/CQ, and Maintain. Competency Questions are the loop objective. Missing
knowledge is routed to the behavior capable of addressing it; honest exhaustion
is distinct from success.

Maintain explicitly evolves classes, properties, entities, attributes/features,
and relationships against an existing graph. It can introduce new classes and
properties and connect them with previously discovered structure. Candidate
axioms, shared vocabulary, semantic reconciliation, and graph-grounded modeling
are already part of the accepted approach.

**Implemented mechanism.** The older composed
[central evolver](../../../components/ontology/src/ai/obney/orc/ontology/core/central_evolver.clj#L3000)
profiles sources, derives requirements, builds shared vocabulary, and processes
sources against fresh graph snapshots. It records Model revisions before
reconciliation and subsequent axiom/embed/CQ work. Same-graph incremental
construction is real code, although this host-level orchestrator is not by itself
the completed new canonical whole-tree composition. Stale comments that say
Maintain is deferred do not override the executable path below them.

### 2.3 What Model actually contributes

**Implemented mechanism.**
[Model](../../../components/ontology/src/ai/obney/orc/ontology/core/model_subbehavior.clj#L245)
receives the goal, source profile, discovered vocabulary, and graph context. Its
instructions match vocabulary by semantic meaning and aliases, allow new types,
consider identity keying and grain, and propose justified candidate axioms.
Canonical vocabulary/keying enforcement after that choice does not mean the
ontology schema is fixed. Model is a single-turn reasoning behavior; it does not
itself run an unrestricted graph-exploration tool loop.

This matters when locating a limitation. A deterministic, conservative identity
resolver is one seam inside a wider semantic workflow. It is inaccurate to infer
that the entire builder uses only exact-string equality because one landing seam
uses deterministic candidates and abstains on ambiguity.

### 2.4 Shared O*NET features changed the graph representation

**Historical finding and implemented response.**
[CONNECT-3](../../build-timeline/issues/onet-connectivity/CONNECT-3-junction-grain-element-nodes.md)
records 1,016 occupation nodes with zero element nodes and zero edges when skills
were buried in attribute lists. Later connectivity work introduced canonical
shared elements and weighted relationships, making occupation → shared skill →
different occupation traversal possible.

[CONNECT-3b](../../build-timeline/issues/onet-connectivity/CONNECT-3b-model-authors-association.md)
puts the representation choice in Model rather than hardcoded O*NET field names.
[Container aggregation](../../../components/ontology/src/ai/obney/orc/ontology/core/container_aggregate.clj#L619)
guides the model toward a shared canonical, embeddable element when values recur
across different keys and are independently referenceable; relationship-level
ratings remain properties of the association. Entity-specific labels/literals
remain attributes. [CONNECT-4](../../build-timeline/issues/onet-connectivity/CONNECT-4-connectivity-acceptance.md)
records narrower connectivity proof; it does not certify all Competency Questions
or the later five-source capstone.

An earlier meaningful-multi-table plan that deferred shared Skill nodes was
superseded by this work. Repeating that earlier deferral as a current gap would
misread the chronology.

### 2.5 Existing entity enrichment and conservative reconciliation

**Implemented mechanism.**
[Discovery compilation](../../../components/ontology/src/ai/obney/orc/ontology/core/rlm_discovery.clj#L2388)
uses an existing same-URI concept as the base for incoming contributions, unions
attributes, preserves earlier label/description choices, and surfaces conflicting
attribute values. Existing concepts are updated; new concepts are created.
This is genuine enrichment logic. Semantic resolution of differently named
mentions into that identity is a separate behavior that must also be connected
and demonstrated.

The current
[Reconcile production leaf](../../../components/ontology/src/ai/obney/orc/ontology/core/reconcile_subbehavior.clj#L1191)
calls windowed, resumable `resolve-then-commit!`. It resolves before committing,
reuses the compile/update path, records equivalences and watermarks, and lands
relationships after the concept windows. The older hybrid `check-before-mint`
probe remains in the file, but comments at approximately line 591 explicitly say
it is retained rather than the current production orchestration path. Do not
claim every current resolution decision consults all retrieval signals merely
because the older primitive exists.

[Identity resolution](../../../components/ontology/src/ai/obney/orc/ontology/core/identity_resolution.clj#L88)
uses persisted blocking/LSH and a deterministic cheap cascade. Ambiguity requires
review while preserving distinct drafts; it does not silently erase them. The
same-canonical-scheme/different-URI guard is an intentional defense against
wrong-grain merging. Its zero-LLM cascade does not erase the semantic work in
source modeling, vocabulary discovery, and other stages.

### 2.6 Reformation is a distinct accepted capability

**Accepted intent; unfinished implementation.** The
[wide-statistics grill](../../build-timeline/grill-sessions/wide-stats-observation-modeling.md),
[graph-grounded modeling/reformation PRD](../../build-timeline/prd/graph-grounded-modeling-and-reformation.md),
and [mention-log ADR](../../adr/0001-mention-log-rederived-view.md) address a deeper
problem: PSEO-like statistical observations modeled first can become inappropriate
entities, while the same observations modeled after IPEDS can become program
features. The goal is to reconsider earlier roles and identities as evidence grows.

The accepted direction retains immutable Mentions and derives roles/identities
from them, rederiving the affected neighborhood after new sources or CQ-directed
work. The documented sequence is GM2 parity, GM3 incremental source-order proof,
then GM4 CQ-triggered rederivation. The
[direction audit](../../build-timeline/issues/ontology-direction-audit.md#L111)
records GM1 graph context as landed and GM2–GM4 as designed but absent. This
corrective review did not establish a later production completion of those slices.

The earlier GC-16 deterministic post-Model numeric rewrite regressed O*NET and was
removed. The accepted replacement lets Model decide grain with graph context and
uses a deterministic validation/reask boundary rather than silently rewriting its
semantic choice. Successful additive graph evolution must not be reported as
proof that historical modeling decisions can already be safely reformed.

**Research qualification.** The ADR's CALM explanation is stronger than the theorem
supports. CALM relates a whole program's monotonicity to coordination-free
consistency. An append-only evidence log alone does not make every derived view
monotonic or order-independent. Demoting an earlier classification can still be a
nonmonotonic output change; coordinated, versioned recomputation can nevertheless
produce a consistent result. The theorem does not rule out every compensating-event
implementation or establish that the accepted approach is the only possible one.
See the [authors' CALM paper](https://arxiv.org/abs/1901.01930) and
[authors' short explanation](https://db.cs.berkeley.edu/jmh/calm-cidr-short.pdf).

The immutable mention log remains a useful replay and evidence foundation. The
right acceptance evidence is frozen-mention permutation testing followed by live
semantic-invariant testing, including incremental-neighborhood boundaries. The
ADR itself acknowledges boundary sensitivity. “Within LLM variance” needs an
explicit oracle; it is not a formal convergence guarantee.

### 2.7 Current canonical evolution contracts and intentional safeguards

**Implemented contracts; unverified complete composition.** The public
[run-evolution! operation](../../../components/ontology/src/ai/obney/orc/ontology/interface.clj#L1147)
requires authorization, tenant/command identity, and an already-published canonical
workflow. The current evolution arc supplies Run/Source-pass identity, attributed
attempts and Producer inputs, recovery, review, frozen CQ frontiers, intervention,
and projection-derived completion. A successful ORC Execution is deliberately
insufficient to assert a successful ontology Outcome.

Searching the inspected repository found canonical workflow constants and tests,
but did not establish a fully assembled production registration of
`ontology-evolution/canonical@v1`. Consumer-provided registration outside this tree
cannot be ruled out. The remaining whole-composition/live-proof work is real;
it does not negate the substantial older composed mechanisms.

Landed keying immutability is an intentional safety boundary. An unlanded type can
still be modeled differently; a landed identity scheme cannot be silently changed
without a safe migration/supersession lifecycle. Keep/update/retire/uncertain
carry-forward semantics preserve prior knowledge on uncertainty. Do not loosen
this guard to appear more adaptive. Read the
[identity/keying ADR](../../../components/ontology/docs/adr/0002-identity-keying-is-gated-and-landed-keying-is-immutable.md).

The current default semantic profile requires graph-native BFS and honest signal
availability, mandatory modeling/extraction/reconciliation/relationship/axiom/
validation/CQ/fragmentation/export stages, and trace linkage. Zero justified
axioms is allowed; inventing axioms to make an output look formal is not required.
Declared optional degradation and mandatory-signal failure are distinct.
Read the [default evolution profile ADR](../../../components/ontology/docs/adr/0016-the-default-evolution-profile-requires-a-usable-graph-and-honest-signals.md).

## 3. Local evidence, current findings, and stale findings

### 3.1 Historical live proof and its limits

**Historical live evidence.**
[EB11 Maintain](../../build-timeline/live-verify/EB11-maintain.md#L285) extended an
eight-concept/four-relationship ontology to eleven concepts/seven relationships,
introduced certification entities, recorded three existing same-URI hits, and
regated a certification CQ. Its report explicitly records zero attribute-level
links and zero TBox axioms. It does not establish semantic resolution of a
differently worded welder transcript, comprehensive source-order independence,
or the current canonical whole-tree path.

Older larger-source reports record useful partial graphs but also incomplete
question satisfaction, missing earnings, or exhausted exploratory runs. Their
graph counts are evidence about those runs, not a current failure classification
or a successful capstone. No verified welder-specific sequence was found in the
inspected artifacts.

### 3.2 Current convergence finding is already acknowledged

**Known inspected finding, not a newly discovered missing design.** The Desktop
handoff records a rejected EV8R prototype in which accepted Concept identity was
draft-derived and contribution recording did not use `resolve-draft` merge targets.
The [current command path](../../../components/ontology/src/ai/obney/orc/ontology/core/commands.clj#L7990)
was inspected alongside the mature compile/update path. Distinct counting exists,
but that prototype's immediate multi-draft convergence claim was falsified.

This difference should motivate a public-path enrichment checkpoint through the
actual canonical composition. It should not be represented as “the builder lacks
enrichment” or closed by inventing synthetic merges in the measurement harness.

### 3.3 Prose support exists; the current composition bridge needs proof

**Implemented support and unverified integration.**
[Survey](../../../components/ontology/src/ai/obney/orc/ontology/core/survey_subbehavior.clj#L365)
supports text, and the older
[unified ontology sheet](../../../components/ontology/src/ai/obney/orc/ontology/sheets/unified_ontology.clj#L148)
has text extraction. The current structured
[container contract](../../../components/orc-service/src/ai/obney/orc/orc_service/core/source_tools.clj#L299)
does not supply a text container. The inspected
[Extract container enumeration](../../../components/ontology/src/ai/obney/orc/ontology/core/extract_subbehavior.clj#L186)
returns no containers without that contract; its ordinary
[orchestration path](../../../components/ontology/src/ai/obney/orc/ontology/core/extract_subbehavior.clj#L2334)
uses that enumeration. A complete text-specific branch through this current path
was not established.

This is a focused integration question for the early table → transcript checkpoint.
It is not a blanket absence of text functionality. The checkpoint must identify
the real route and fail honestly if it produces no eligible work.

### 3.4 Modeling guidance contains a tension worth exercising

**Static question, not a reproduced runtime bug.**
[Model guidance](../../../components/ontology/src/ai/obney/orc/ontology/core/model_subbehavior.clj#L397)
describes some measure/element labels as layout artifacts that belong in attributes,
while later
[aggregation guidance](../../../components/ontology/src/ai/obney/orc/ontology/core/container_aggregate.clj#L619)
supports semantically reusable elements as shared nodes and associations. Those
can be compatible if the boundary is semantic referenceability and source grain,
but an explicit precedence/explanation joining the overlapping instructions was
not found. Use contrastive evidence cases, not a hardcoded domain rule or assumed
LLM failure, to determine whether the connected behavior is clear.

### 3.5 Existing source hashes must be credited

**Implemented mechanism.**
[Source registry](../../../components/ontology/src/ai/obney/orc/ontology/core/source_registry.clj#L20)
already computes SHA-256 for inline content and existing local files. Its fallback
for a pathless external URI hashes the URI coordinate rather than fetched bytes.
“Add source hashes” is therefore an inaccurate generic recommendation. The new
question is a durable source-version/dependency contract across actual read bytes,
remote versions, parser/transform revisions, and accepted support.

### 3.6 Superseded or narrower findings must stay superseded or narrow

| Earlier artifact/finding | Correct reading for current work |
|---|---|
| Older architecture/stage plans | Useful intent and rationale; later delegated evolution contracts own current composition. |
| Meaningful multi-table flat skill attributes | Later CONNECT work introduces shared feature nodes and traversable weighted relationships. |
| GC-16 numeric post-Model repair | Removed after regression; graph-grounded Model and validation/reask own the accepted correction. |
| Pipeline-map `STATE-OF-THE-SYSTEM.md` | Inspected snapshot was an older HEAD (`287b4acf`); several W1/W6/W11 concerns received later EV responses. It is not a fresh current bug list. |
| Direction audit's older IK “unbuilt” rows | Later EV1/2/3 deliver important identity/keying/carry-forward contracts. GM2–GM4 remain a separate unestablished capability. |
| Replacement-readiness “no public discovery seam” claim | Later `SURFACE-AREA-AND-PROOF.md` corrects that claim. Do not resurrect it. |
| Old 249,970 wrong-equivalence scale incident | Later evidence records zero of those wrong equivalences and zero category merges after fixes. Integration/throughput proof remains narrower. |
| Single clean/poison store cutoff | Withdrawn ADR0004 records interleaved clean and poisoned contributions and a stale cache count. Historical store-surgery approval is not current cleanup authority. |
| Retained hybrid mint probe | It exists, but current Reconcile calls the later resolve-before-commit path. |
| EV2 accepted proposal storage | Does not alone prove automatic Model production of every justified proposal. The older central evolver has producer wiring; canonical proof must exercise its actual producer. |
| EV14/15 and loop totals of 737/844/907/912 | Historical prose snapshots; the Desktop handoff records plan 914 before the pending tend. Regenerate rather than hardcoding any total. |

Read the [scale incident mechanics](../../build-timeline/issues/scale-regroup/incident-mechanics.md),
[scale evidence](../../build-timeline/issues/scale-regroup/current-evidence.md),
[pipeline map](../../build-timeline/issues/pipeline-map/STATE-OF-THE-SYSTEM.md), and
[public surface correction](../../build-timeline/live-verify/SURFACE-AREA-AND-PROOF.md)
with this chronology. The scale evidence still records an incomplete approximately
39-minute harness run and earlier throughput remeasurement gaps. A corrected
wrong-merge count does not establish complete scalability or quality.
The [withdrawn truncation ADR](../../adr/0004-surgical-truncation-of-poisoned-window.md)
explains why a single timestamp boundary could not safely isolate the bad data.

### 3.7 Continuation counts are evidence inventory, not progress percentages

The handoff records 914 ontology obligations, 656 explicitly owned IDs, 581
accepted credits, 75 remaining named-scope slots, and 258 IDs outside that arc's
explicit ownership. The arithmetic is not a verified remaining-code count,
engineering estimate, or percentage complete. Current EV5B is the exact accepted
`29 / 10 / 19` checkpoint. EV9 A/B/C/D/I has an accepted union `106 / 106 / 0`;
do not add that union again to its children.

The first implementation continuation remains the root-owned running-Run creation
precondition correction for `RecordFragmentationFinding`, preserving immutable
terminal replay. Then EV5B → EV11 → EV9PI remains the dependent arc; EV10 and
EV13 have independent prerequisites, P2 human decision precedes EV12, and EV14
and EV15 remain SOLO/HITL. Allium's accepted diagnostic baseline is warning-bearing:
12 specs, 135 information, 33 warnings, zero errors; ontology alone 89 information,
five warnings; analyse records zero process findings. These are handoff results,
not freshly executed checks from this source audit.

EV15 still requires IPEDS → O*NET → crosswalk → wages → PSEO in one persistent
ontology through authorized current `run-evolution!`, current SIO, real retrieval,
graph-scoped CQ evidence, fragmentation, supported validation/export, and durable
readback. Smaller checkpoints supply early evidence, not capstone acceptance.

## 4. Helix Foundry: adaptive operational graph and controlled publication

### 4.1 Source-to-ontology mechanism

**Implemented mechanism.** Helix profiles eligible keys and tests actual value
overlap with SQL. It distinguishes cross-system one-to-one identity from ordinary
relationships, requires corroboration for serial integer keys, and limits
union-find identity clusters to at most one dataset per system to prevent
accidental account/user fusion. Declared foreign keys inform candidate selection
but do not automatically substitute for observed matches.
[Discovery and identity safeguards](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/discovery.ts#L285-L508).

Guided onboarding derives structure deterministically; its LLM may describe or
label that proposed structure but is instructed not to alter it. A confirmation
is bound to the source snapshot signature. Confirmed structure compiles into
materialized entity pipelines, types, and relations. Separately, the general
assistant can propose executable SQL, ontology types/relations, dashboards, and
actions, then validate and repair them. It would be inaccurate to call the whole
product fixed-schema or nonadaptive.
[Guided description/confirmation path](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/assistant.ts#L1010-L1077),
[confirmed and general build paths](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/assistant.ts#L1176-L1248),
[compiled ontology bundle](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/discovery.ts#L1221).

### 4.2 Validation and publication

**Implemented mechanism.** Proposal validation executes mappings and checks
nonnull/unique identities and relationship references. Publication requires a
ready validated proposal, binds the reviewed hash, records source active versions
and base generation, stages generated assets, and rechecks hash, input freshness,
generation, and authorization before switching the active generation in the final
metadata transaction. Manual overlays are retained.
[Validation](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/assistant.ts#L100-L346),
[publication](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/assistant.ts#L1478-L1791).

**Boundary.** This gives atomic consumer visibility of the staged generation; it
is not a distributed transaction making every staged file/graph write atomic.
Failed staging can leave inactive assets. Guided onboarding can publish after
earlier structure confirmation and validation; general proposals have their own
review path. “Every AI result requires a final human approval” would overstate the
uniformity of the policy. Executable mappings and valid references do not prove
source entailment or formal ontology consistency.
[Staging and activation ordering](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/assistant.ts#L1435-L1791).

### 4.3 Changes, drift, and rollback

**Implemented mechanism.** Database change streams durably record cursors and
dirty state, while data refresh materializes new snapshots. Changed column
name/type profiles become a pending version; compatible refreshes advance the
active version. Findings retain before/after profiling evidence. This is genuine
operational maintenance, though not a universal claim-level evidence retraction
or autonomous semantic reformation lifecycle.
[CDC/checkpoint logic](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/source-sync.ts#L249-L506),
[snapshot and schema drift](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/datasets.ts#L20-L119).

Rollback creates a proposal from previous definitions and validates/publishes it
against current inputs. It is not restoration of historical source bytes.
[Rollback route](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/apps/api/src/routes/workspace.ts#L510-L552).

**Lesson for ORC-built application.** Improve existing reference/overlap signals
where evidence warrants; the distinct new management lesson is a reviewed,
input-pinned candidate release with coherent activation. Do not duplicate the
builder's existing semantic discovery just to mimic Helix onboarding.

## 5. AWS Context Ontology Accelerator: grounding, formal artifacts, mappings

### 5.1 Structured induction and grounding

**Implemented mechanism.** Structured metadata drives class/property induction,
OWL keys/restrictions, foreign-key relationships, hierarchy, and R2RML mappings.
Source enrichment can add business descriptions and inferred cross-source
foreign-key metadata. The normal structured strategy uses a selected reference
ontology pool; STANDARD includes exact/embedding decisions, while ENHANCED sends
even exact-name candidates through contextual LLM verification.
[Structured strategy](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/inducer/strategies/table_to_ontology.py#L294-L640),
[grounding decision pipeline](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/inducer/services/grounding.py#L398-L602).

The current caller explicitly selects the pool. Accepted local ontologies are
suggested by the UI but are not forcibly appended by the server; an empty pool
means no grounding candidates. This is more specific than “always grounds against
the existing ontology.”
[Pool construction and dispatch](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/induce_catalog.py#L856-L949).

RIGOR is genuinely iterative generation/judging over FK-ordered tables and a
growing Turtle core, with retrieval context and parse/repair fallbacks. It accepts
but discards the normal `grounding_mode` and selected ontology-ID arguments.
Namespace RAG failures can fall back to fresh generation; uniform fail-closed
grounding cannot be attributed to all strategies.
[RIGOR strategy](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/inducer/strategies/rigor_ontology.py#L156-L314).

### 5.2 Alignment relation semantics vary between paths

**Static inference.** The shared grounding service can return an alignment kind.
The structured table writer primarily branches on acceptance/confidence, emits
forward `subClassOf` plus exact/close links for accepted matches, and does not honor
all relation-kind distinctions in that block. The current unstructured grounding
writer explicitly separates narrow and associative matching from forward subclass
claims. A related concept and an equivalent class must not be assumed identical.
[Structured writer](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/inducer/strategies/table_to_ontology.py#L390-L443),
[unstructured relation-kind handling](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/inducer/unstructured/services/class_grounding.py#L250-L339).

A separate batch alignment route constructs configuration but leaves its actual
alignment-pipeline calls commented out, then marks the job completed. This does
not invalidate working grounding in the normal induction strategies; it means
that this endpoint's completion status is not evidence of executed alignment.
[Batch alignment route](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/inducer/routers/batch.py#L74-L103).

Unstructured extraction can derive classes from the corpus and optionally ground
them against reference ontologies. Older descriptions limiting it to close-match
links are superseded by this code. It is still not proof that all document facts
are constrained by the accepted ontology or subjected to full formal entailment.
[Class grounding scope](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/inducer/unstructured/services/class_grounding.py#L100-L205).

### 5.3 Real formal validation; advisory acceptance

**Implemented mechanism and concrete limit.** The project has real formal
validation machinery including HermiT/SHACL and additional quality checks. Its CQ
validator is a stub returning `CQ_NOT_EVALUATED`. Acceptance calls ingestion with
`validate=False`, and the inspected acceptance path does not require a passing
validation report. These are current pinned-source observations, not merely old
historical allegations.
[Reasoner boundary](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/validation/validators/tier1.py#L134-L176),
[CQ validator](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/validation/validators/tier3.py#L197-L245),
[acceptance ingestion](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/proposals.py#L1197-L1281).

### 5.4 Acceptance is a retrying live append, not a staged generation switch

**Implemented mechanism.** Acceptance appends graph content and embeddings,
waits for embeddings to become searchable, then flips the proposal to accepted
before later S3/VKG persistence. It checkpoints and retries steps. S3 persistence
is now failure-propagating; calling it silently swallowed would repeat a fixed
finding. The failure handler nevertheless preserves an already-accepted status
and records diagnostics after a post-flip failure. The normal accept endpoint
returns immediately for an already-accepted proposal. Comments describing eventual
re-accept recovery do not prove a route that resumes the failed tail.
[Step ordering](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/proposals.py#L1197-L1450),
[post-accept failure state and endpoint behavior](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/proposals.py#L1478-L1600).

**Static inference.** Live accepted state can therefore precede complete downstream
persistence. This is different from Helix's staged-generation activation. The
worker also documents append/retry limits for vector identity and count accounting;
graph-triple deduplication is not a guarantee that every side effect is idempotent.
The inspected paths do not establish automatic source-table withdrawal and
transitive repair of all prior ontology/mapping support.
[Retry/append limitations](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/proposals.py#L1213-L1262).

### 5.5 Structural fingerprint can miss a meaningful change

**Static inference, not reproduced.** The duplicate fingerprint includes bare
table names, canonical column types, and normalized foreign-key tails. It excludes
source identity, descriptions, and most constraints. An existing accepted hash
short-circuits before induction. A same-shaped new source or metadata-only semantic
curation can therefore be classified as duplicate by this path. The explicit
connector-normalization rationale is legitimate; its fitness for semantic change
detection still requires separate evidence.
[Fingerprint definition](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/induce_catalog.py#L112-L152),
[duplicate short-circuit](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/induce_catalog.py#L786-L842).

### 5.6 Federation is a different storage choice

**Implemented mechanism.** R2RML and Ontop can translate ontology queries into
SQL over operational sources; the packaged translator is not itself the external
database execution service. Current serving paths can also use NL-to-SQL and
graph/document retrieval. A virtual structured graph is not the same as Helix's
materialized dataset graph or ORC's materialized concept substrate.
[VKG boundary](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/vkg/README.md),
[Ontop serving strategy](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/context-manager/src/coa_serve/tier2/ontop/strategy.py).

**Lesson.** Reference-vocabulary grounding and portable mappings are useful
optional adapters. Finish the already-declared local SHACL/RDF capability profile
and preserve semantic/CQ gates; do not build a new embedded reasoner or copy the
entire AWS platform to obtain one grounding mechanism.

## 6. Hindsight: evolving evidence-supported memory

### 6.1 What evolves

**Implemented mechanism.** Retain extracts facts/entities; background
consolidation retrieves related observations and asks for create/update/delete
actions supported by memory IDs. It can revise narrative knowledge, not just append
raw text. Reflect is currently a read-only iterative answer agent over stored
facts, observations, and mental models; it does not persist a new opinion merely
because it reflected. Descriptions of an older paper's reflection/opinion model
must not be substituted for the current implementation.
[Consolidation](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/consolidation/consolidator.py#L2316-L2449),
[current reflect](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/memory_engine.py#L15194-L15254).

Its evolving objects are principally memories and observations rather than an
arbitrary formal ontology of class definitions, properties, and constraints.
That narrower object model is a boundary of the comparison, not a dismissal of
real adaptation.

### 6.2 Source replacement and deletion repair

**Implemented mechanism.** Full document replacement hashes content, walks outgoing
facts, deletes dependent observations, resets surviving supporting memories for
reconsolidation, and arranges entity-link/graph cleanup before replacing facts in
the durable storage path. Changes to survivor scoping can invalidate observations
as well. Explicit document deletion uses a bank lock, pre/post cleanup sweeps,
reconsolidation, and mental-model refresh. Repair is asynchronous where scheduled;
it is not instantaneous semantic reconstruction.
[Replacement and support invalidation](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/fact_storage.py#L147-L321),
[survivor scoping changes](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/fact_storage.py#L486-L573),
[explicit deletion](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/memory_engine.py#L10751-L10896).

Withdrawal of any supporting fact invalidates the combined observation's text;
Hindsight deletes that observation and requeues its surviving facts rather than
assuming the unchanged narrative remains true with one fewer citation. Support is
tracked from observations to fact-memory IDs, with fact/document/chunk context.
This review did not establish exact raw assertion-span provenance for every
derived statement.
[Invalidation semantics](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/fact_storage.py#L147-L174),
[fact document/chunk references](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/types.py#L395-L400).

### 6.3 Guarding against stale consolidation

**Implemented mechanism.** Related-observation recall failure fails a batch rather
than quietly returning no candidates and creating duplicate observations. Network
work is prepared outside the final write connection. Before committing actions,
the inspected SQL path checks source existence and `updated_at`; stale work is discarded
without incorrectly stamping changed sources as consolidated. Observation changes
and successful processing stamps are committed together.
[Recall/error handling](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/consolidation/consolidator.py#L2316-L2449),
[source freshness and atomic batch write](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/consolidation/consolidator.py#L2640-L2755).

**Backend qualification.** The SQL source checks use row locks. Memories stored
outside SQL use an unlocked existence check and provide no `updated_at` for this
version comparison. Such stores may supply their own concurrency mechanisms; this
review did not establish their equivalent guarantee. The earlier wording was too
broad across backends.
[Backend-specific freshness boundary](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/consolidation/consolidator.py#L636-L681).

Older source-replacement race reports must be read against those current guards.
`proof_count` counts distinct supporting memories; it does not establish independent
sources, authority, entailment, or immunity to many copied documents.
[Observation support representation](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/consolidation/consolidator.py#L1-L43).

### 6.4 Retrieval and comparison boundary

**Implemented mechanism.** Recall combines semantic, keyword, graph, and temporal
arms through reciprocal-rank fusion or other configured fusion/reranking. Keyword
ranking is backend-specific. The configured native PostgreSQL `tsvector` backend
uses `ts_rank_cd`; it should not be called TF-IDF or strict BM25 merely because
interfaces call the arm BM25. The PostgreSQL dispatch also supports other
keyword-ranking extensions.
[Retrieval arms](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/search/retrieval.py),
[fusion](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/search/fusion.py#L29),
[native keyword SQL](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/sql/postgresql.py#L182-L237),
[configured keyword-backend dispatch](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/sql/postgresql.py#L351-L439).

**Lesson.** ORC already has hybrid retrieval and graph exploration. The high-value
new lesson is evidence-version freshness and support-dependent invalidation/
regeneration, together with tests that distinguish failed recall from empty recall.

### 6.5 Replacement completeness differs from batch atomicity

**Implemented mechanism.** Hindsight distinguishes replacement from append; its
append guard verifies that the proposed stored body extends the old body, including
canonical JSON array-prefix comparison, and checks concurrent append ownership
under the document lock.
[Append content guard](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/orchestrator.py#L269-L304),
[append write precondition](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/orchestrator.py#L3232-L3236).

**Static inference, not reproduced.** The inspected SQL streaming replacement
commits multiple batch transactions. The first deletes the prior document facts
and writes the first new batch; subsequent batches verify document ownership. A
later extraction error propagates without that path rolling back earlier committed
batches. The first-batch atomicity is therefore narrower than an atomic complete
replacement of all extracted document knowledge.
[Batch transaction contract](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/orchestrator.py#L3100-L3118),
[first-batch replacement](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/orchestrator.py#L3238-L3267),
[producer failure propagation](https://github.com/vectorize-io/hindsight/blob/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-api-slim/hindsight_api/engine/retain/orchestrator.py#L3436-L3461).

**Lesson.** State which declared source scope is being replaced and distinguish
complete source acquisition, settled extraction, semantic repair, and consumer
visibility. A partial pass cannot establish that omitted prior knowledge was
withdrawn. Whether complete raw-source replacement can retire support before
extraction/repair is ready remains a local product decision, not a conclusion from
this comparison.

## 7. Graphiti: semantic identity and temporal assertions

### 7.1 Ingestion and identity

**Implemented mechanism.** Episode ingestion extracts entities, retrieves identity
and semantic candidates, resolves deterministic cases and remaining LLM cases,
extracts/resolves edges, updates entity summaries/attributes, and persists results.
Caller-provided identity properties can strengthen resolution; lack of a candidate
keeps an entity new rather than forcing a merge. Caller Pydantic types are optional,
with a generic Entity fallback and dynamic relations.
[Episode ingestion](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/graphiti_core/graphiti.py#L1332-L1530),
[semantic identity resolution](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/graphiti_core/utils/maintenance/node_operations.py#L816-L915).

This is substantial semantic graph accretion. It is principally instance/assertion
evolution rather than a demonstrated autonomous lifecycle for OWL class-definition
and constraint migration.

### 7.2 Validity, contradiction, and out-of-order evidence

**Implemented mechanism.** Edges carry validity and invalidation information as
well as creation/expiration metadata. Semantic contradiction decisions are followed
by date comparisons that protect the current graph from an older event arriving
later. Current bulk ingestion also has invalidation handling; the older blanket
claim that bulk cannot invalidate edges is incorrect.
[Temporal invalidation](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/graphiti_core/utils/maintenance/edge_operations.py#L715-L786),
[current bulk ingestion](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/graphiti_core/graphiti.py#L1586-L1830).

**Deeper temporal boundary.** Future plans/promises use the statement's reference
time as their validity start while retaining the planned occurrence/deadline in
text or attributes. The inspected normalizer uses English lexical cues; its
technique is not a general multilingual policy. A claim that a plan exists differs
from a claim that the event occurred. The inspected deterministic contradiction
function does not settle equal-start or unknown-date conflicts through its strict
date comparison. Those cases still need an application policy.
[Future assertion normalization](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/graphiti_core/utils/maintenance/temporal_edge_utils.py#L14-L71),
[contradiction date comparisons](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/graphiti_core/utils/maintenance/edge_operations.py#L748-L783).

### 7.3 Episode removal is narrower than insertion

**Static inference.** The inspected removal method deletes an edge if the removed
episode is first in its supporting episode list, even when later episodes also
support it. It deletes nodes mentioned by only that episode. This method does not
itself rebuild entity summaries/communities or restore all previously invalidated
facts from surviving evidence. Do not assume insertion's temporal intelligence
automatically supplies support-aware withdrawal repair.
[Episode removal](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/graphiti_core/graphiti.py#L2164-L2192).

The edge's episode list is genuine support attribution. It should not be confused
with independently trusted evidence or an exact raw text span for every claim.
The inspected built-in edge shape does not define a dedicated assertion span or
immutable source-version field; caller-defined dynamic attributes can add them.
[Built-in edge representation](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/graphiti_core/edges.py#L263-L291).

**Lesson.** Candidate evidence and late-arriving fact tests are useful references.
They reinforce existing semantic identity work rather than establish its absence.
Temporal truth and withdrawal require explicit application semantics; timestamps
on events alone do not answer valid-at-time or known-at-time questions.

## 8. AutoSchemaKG: genuine bottom-up concept induction

**Implemented mechanism.** The pipeline extracts entity/event/relation content,
generates conceptualizations from graph context, and emits reusable shared Concept
nodes with `has_concept` links; relation rows can also carry concept lists. This
is genuine schema/concept induction. It must not be reduced to a supplied-schema
extractor.
[Concept generation](https://github.com/HKUST-KnowComp/AutoSchemaKG/blob/d0a1666ae6621806faf814504c73678de4e809f2/atlas_rag/kg_construction/concept_generation.py),
[concept layer materialization](https://github.com/HKUST-KnowComp/AutoSchemaKG/blob/d0a1666ae6621806faf814504c73678de4e809f2/atlas_rag/kg_construction/concept_to_csv.py#L1-L153).

**Boundary.** Shared hash-identified concepts and `has_concept` edges do not by
themselves establish formal subclass entailment, versioned axiom/constraint
migration, or affected-evidence withdrawal. Those lifecycles were not established
in the inspected pipeline. In the inspected JSON-to-CSV exporter, entity names
deduplicate nodes; a Source link is written when a node first appears, while later
occurrences do not necessarily add all supporting source links. Relationship rows
do not carry exact source IDs in that representation. This is a specific provenance
limitation, not a claim that no source text exists anywhere in the system.
[Export representation and support links](https://github.com/HKUST-KnowComp/AutoSchemaKG/blob/d0a1666ae6621806faf814504c73678de4e809f2/atlas_rag/kg_construction/utils/json_processing/json_to_csv.py#L271-L440).

**Lesson.** Bottom-up conceptualization may inform existing vocabulary/proposal
specialists. It does not warrant another parallel pipeline or the claim that ORC
has not considered emergent concepts. Measure whether proposed concepts improve
held-out questions and reduce omissions without unsupported generalization.

## 9. ATOM/iText2KG: atomic, incremental temporal graphs

**Implemented mechanism.** ATOM extracts atomic facts, transforms them into temporal
quintuples, builds small graphs, and merges entities/relations using embedding
similarity and configurable weights/thresholds. It distinguishes observation
timestamps from extracted fact intervals and can merge new observation-time graphs
with an existing graph. Optional JSON/NPZ persistence supports the resulting graph.
[Atomic extraction and pairwise merge](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/itext2kg/atom/atom.py#L43-L147),
[incremental graph building](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/itext2kg/atom/atom.py#L150-L325).

**Boundary.** That is real incremental temporal KG construction. The inspected
builder does not establish a Hindsight-like support-dependency invalidation
lifecycle or a governed class/constraint migration system. Embedding proximity
alone does not establish entity identity or relation equivalence. Those limits
should not erase the valid atomic-extraction and incremental-merge mechanisms.
[Merge implementation](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/itext2kg/atom/atom.py#L100-L147).

The inspected graph construction operates on generated atomic facts and observation
timestamps; it does not establish a durable mapping from each accepted assertion
to an immutable raw document version and exact span. Preserving those links would
be an additional contract rather than a consequence of fact decomposition.
[Atomic-fact input boundary](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/itext2kg/atom/atom.py#L43-L99),
[relationship provenance/time fields](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/itext2kg/atom/models/relationship.py#L17-L24),
[generated atomic text attachment](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/itext2kg/atom/atom.py#L252-L258).

**Lesson.** An atomic prose-extraction probe is worthwhile if it measures omissions,
invented facts, negation, temporal qualifiers, and attribution loss. “Atomic” output
is not a quality guarantee. Use it through the existing extraction seam only if
the probe demonstrates an improvement over the connected current behavior.

## 10. Targeted lesson reviews: OntoGPT and LightRAG

### 10.1 OntoGPT: supplied-schema extraction and checked term grounding

**Implemented mechanism; narrower inspection.** SPIRES extraction uses caller
LinkML schemas and ontology-aware annotators. Optional term validation checks and
repairs grounded identifiers after the outermost extraction. Reports can distinguish
checked, repaired, unresolved, and skipped cases; errors do not uniformly fail
the whole extraction. Surface offsets locate entities in processed text and do
not establish entailment of every asserted relation.
[Outermost validation](https://github.com/monarch-initiative/ontogpt/blob/9224d33f84cce7097c3519e1d9f0e2be46cec056/src/ontogpt/engines/spires_engine.py#L92-L122),
[validation boundary](https://github.com/monarch-initiative/ontogpt/blob/9224d33f84cce7097c3519e1d9f0e2be46cec056/src/ontogpt/engines/knowledge_engine.py#L361-L379),
[grounding](https://github.com/monarch-initiative/ontogpt/blob/9224d33f84cce7097c3519e1d9f0e2be46cec056/src/ontogpt/engines/knowledge_engine.py#L504-L610).

**Lesson.** Offer a pinned reference-vocabulary adapter with explicit outcomes,
while permitting justified new local terms. This is different from semantic matching
against the application's existing graph, which ORC already intends. This targeted
review does not rank all OntoGPT templates, commands, or runtime extraction quality.

### 10.2 LightRAG: journaled withdrawal and rebuilding from surviving chunks

**Implemented mechanism; lifecycle-focused inspection.** Document deletion journals the
operation, subtracts chunk support, removes unsupported graph/vector/tracking
contributions, and rebuilds shared content from surviving cached extractions.
The journal distinguishes prepared, derived-committed, anchors-pending, and completed
phases. Derived stores are repaired/flushed before chunks and final recovery anchors
are removed, so a failed tail can retain evidence needed to resume.
[Deletion entry point](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/lightrag.py#L6727),
[journal phases](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/lightrag.py#L489-L514).

Rebuilding can reuse parsed facts, although summary regeneration can still invoke
an LLM. Ordinary `best_effort` policy handles missing cache more weakly; `rollback`
provides structural fallbacks and propagates operational failures to keep recovery
retryable. Do not turn the stronger rollback policy into a blanket guarantee for
every normal deletion.
[Rebuild policy and missing-cache handling](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/operate.py#L1102-L1359).

**Static inference, not reproduced.** Ordinary deletion calls the purge primitive
with its default `best_effort` policy and does not retain its returned rebuild
report. The no-cache rebuild path can return without reconstructing semantic
content; deletion can subsequently report success. This distinguishes operational
deletion completion from semantic reconstruction readiness.
[Default policy](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/lightrag.py#L6015-L6027),
[missing-cache return](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/operate.py#L1178-L1200),
[ordinary deletion call](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/lightrag.py#L7161-L7167),
[deletion success](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/lightrag.py#L7238-L7244).

Even the stronger structural fallback preserves old descriptions, entity types,
relationship keywords and weights while repairing provenance. The code explicitly
reports degradation. Removing a citation does not prove that the surviving sources
support every retained sentence.
[Entity fallback](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/operate.py#L1868-L1884),
[relationship fallback](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/operate.py#L2104-L2120).

The deletion path also deliberately treats an explicitly empty support-tracking
list like a missing list and falls back to graph `source_id`. Its comments identify
changing that as a separate behavior change. For the future local contract, test
missing versus authoritative empty support so a stale projection cannot revive
withdrawn evidence.
[Empty-versus-missing support behavior](https://github.com/HKUDS/LightRAG/blob/453dce83d6d0354a06e46c8d4029a0895c4e054b/lightrag/lightrag.py#L6394-L6420).

**Lesson.** This supplies concrete repair ordering and resumability ideas for
source withdrawal. It does not establish autonomous formal ontology migration.
This targeted review does not compare all retrieval modes or answer quality.

## 11. Performance and benchmark claims require matched measurement

No reviewed author result establishes ORC superiority or inferiority. Different
systems count different objects, include different work in timing, use different
providers/parallelism, and test different notions of correctness.

**Author-reported results.** AutoSchemaKG describes ATLAS graphs with more than
900 million nodes and 5.9 billion edges. ATOM reports approximately 31% factual
exhaustivity improvement, 18% temporal exhaustivity improvement, 17% stability
improvement, and 93.8% latency reduction against its Graphiti comparison. These
are claims about the authors' configurations and metrics, not measurements of
this local evolver or proof of general maintained-ontology superiority.
[AutoSchemaKG scale claim](https://github.com/HKUST-KnowComp/AutoSchemaKG/blob/d0a1666ae6621806faf814504c73678de4e809f2/README.md#L29-L34),
[ATOM reported gains](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/README.md#L62-L65).

| Evidence | What it can establish | Limit for this comparison |
|---|---|---|
| Helix import/executor benchmark | One-million-row ingest and 25 concurrent analytical query measurements in its benchmark configuration. | The harness explicitly excludes inference; timing is not full discovery, review, publication, or semantic quality, and RSS excludes executor children/services. [Benchmark harness](https://github.com/HelixDB/helix-foundry/blob/48a161a57a09d2691e0a8b0dca93189bb74aee0f/scripts/benchmark.ts#L16-L72) |
| AWS induction/ontology and query evaluation | Project-specific structural/name overlap and serving quality under its setup. | Golden comparison explicitly measures structural overlap rather than semantic equivalence; it does not test the whole correction, mixed-source identity, and protected-CQ lifecycle. [Golden comparison](https://github.com/aws/context-ontology-accelerator/blob/052b5a2840ba9ceb47c43e4a933f79d0a9b29308/packages/ontology-engine/src/coa_ontology/benchmark/golden_compare.py#L1-L29) |
| Hindsight document evolution benchmark | A concrete multi-round source-update/consolidation evaluation with action and answer scoring. | It evaluates evolving observations in its corpus, not general ontology schema migration. No rerun occurred here. [Benchmark](https://github.com/vectorize-io/hindsight/tree/44d5340148fd47efb34e184d61f87ab5e2d8d1e2/hindsight-dev/benchmarks/document_evolution) |
| Managed Zep/Graphiti-associated scores | Results for the exact managed or research setup reported. | Managed-service results must not automatically be assigned to the pinned OSS package. [OSS repository boundary](https://github.com/getzep/graphiti/tree/a9ef13f7e2cce23e92abd2f76947f42e270da25a) |
| AutoSchemaKG author-scale and schema evaluation | Demonstrated author-reported construction breadth and specific conceptualization/typing/QA metrics. | Scale is not quality, and concept similarity/coverage is not safe maintained truth. [Evaluation overview](https://github.com/HKUST-KnowComp/AutoSchemaKG/blob/d0a1666ae6621806faf814504c73678de4e809f2/EvaluateKGC/README.md) |
| ATOM merge metrics | Its similarity-based residual-duplicate/count proxies. | The inspected “ground truth merged entities” derives from embedding-threshold matches, not independently reviewed identity pairs; precision/recall names should not conceal that proxy. [Merge evaluation](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/evaluation/atom/merge/evaluate_atom_merge.py#L206-L385) |
| ATOM vs Graphiti latency comparison | Relative timings of those specific harness paths. | The Graphiti side invokes sequential episode ingestion, while the ATOM approach uses batch/parallel in-memory construction and optional cached persistence; timing boundaries differ. [Graphiti harness](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/evaluation/atom/latency/test_graphiti.py#L75-L94), [ATOM parallel construction](https://github.com/AuvaLab/itext2kg/blob/840aba2c89d2f00c84c6b1da4c1c0b6637fa8d5d/itext2kg/atom/atom.py#L287-L315) |

**Static harness question.** In the inspected Graphiti end-to-end graph-building
evaluation, context collection appends each message's content string, while later
evaluation indexes each item as `episodes[0]` and `episodes[1:]`. If those items
remain strings, this supplies one character and a string suffix rather than one
message and previous-message history. This was not executed or repaired here; it
illustrates why a published metric must be checked against the actual harness.
[Context collection](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/tests/evals/eval_e2e_graph_building.py#L60-L75),
[evaluation context](https://github.com/getzep/graphiti/blob/a9ef13f7e2cce23e92abd2f76947f42e270da25a/tests/evals/eval_e2e_graph_building.py#L155-L174).

The appropriate local measurements are reviewed supported facts, omissions,
incorrect merges/splits, meaningful relationships, retained qualifiers, protected
earlier questions, held-out questions, and durable support. Record cost and latency
for explanation without imposing exploratory ceilings. Preserve failed runs and
variation, rather than showing only a best graph or largest node count.

## 12. Corrected comparison and improvement priorities

### 12.1 What must be credited locally

- Adaptive classes/properties and vocabulary are already accepted intent with
  substantial producer/mechanism code.
- Same-graph graph growth, shared feature nodes/relationships, semantic modeling,
  embeddings/ColBERT, and BFS are not new competitor lessons.
- Same-URI attribute enrichment is implemented; different-name identity and current
  canonical contribution integration need their own proof.
- CQ-driven remediation, durable evidence, Review, exact workflow lineage, and
  honest terminal classifications are substantial distinguishing design commitments.
- Mention-based reformation is accepted but should not be credited as completed.

### 12.2 What the external projects add to the conversation

| Priority | External evidence | Expected improvement; proof still required |
|---|---|---|
| First: expose integrated evidence | Local known EV8R convergence finding and prose-route uncertainty. | Demonstrate IPEDS → O*NET graph adaptation and transcript enrichment through the actual public composition before adding generic mechanisms. |
| Next new production capability | Hindsight's source freshness/support invalidation and LightRAG's journaled repair. | Correct or withdraw evidence while preserving independently supported knowledge and recoverability. |
| Management lifecycle design | Helix's input-pinned proposal and coherent generation activation. | Review the exact candidate, reject stale approval, and keep consumer graph/index/query versions consistent. |
| Temporal truth design | Graphiti's contradiction/date split and ATOM's observation/validity distinction. | Prevent old late evidence from reverting current truth; explain corrections separately from normal change. |
| Optional grounding/mapping adapter | AWS/OntoGPT checked reference terms, AWS declarative mappings. | Reduce avoidable reinvention and expose alignment meaning/version; retain novel local terms where references do not fit. |
| Measured prose extraction improvement | ATOM atomic facts and AutoSchemaKG conceptualization. | Reduce omissions and qualifier loss only if small comparative probes demonstrate the benefit. |
| Finish declared interoperability | Existing EV12/13 and AWS formal tooling. | Honest supported SHACL/RDF profiles and external validation; no new embedded reasoner mandate. |

These recommendations do not ratify replacement semantics, autonomous semantic
merging, source-authority precedence, or identity migration. Each of those is an
application policy requiring grounded discovery and explicit agreement.

The evidence supports continuing the general evolver, not claiming competitive
victory. No inspected project was shown to deliver the complete same combination
with all lifecycle guarantees. Conversely, several deliver maintenance, temporal,
grounding, or release mechanisms more concretely than the current local integration.
The combination may be useful; semantic matching and adaptive graph construction
are not unique inventions. Whether the application performs well remains an
integrated empirical question.

## 13. Follow-on evidence: cheap decisions and wide judgments

The owner accepted independently checked, source-anchored references, then asked
to consider broader judgments now that decision models are cheap. Two fresh agents
read the current skill collection, retained experiment implementation and labels,
and the exact ontology feature versus ORC `1851212396cced2fc4533fda30b824bd4b691390`.
The root independently checked material source and measurement files and official
Jev, Cloudflare, Laya-author and OpenAI documentation. The full
[follow-on evidence note](general-evolver-decision-assessments.md) retains those
sources, compatibility limits, stage placements and proposed J0–J4 proof work.

The historical judge experiment records 25 cases per model: ordinary Gemini Flash
median successful wire latency 2,982.636 ms and reported usage cost $0.0332922;
native Jev 416.54 ms and $0.000840126. This supports broader checking feasibility.
Its reviewed construction-range counts, 20/25 and 18/25 respectively, are not
human-gold or held-out ontology accuracy. A failed Jev attempt lacks cost, and
saved-response validator repairs must be distinguished from model changes.

Semantic judgment already exists in Model and CQ. The current ontology feature
does not contain the newer registered native decision adapter found at the skills
pin. That adapter supports Noul/Choice, while native Score is still custom; no
Laya, Clef or separate OpenAI Decisions integration was found in the inspected
production paths. Availability in provider documentation does not establish local
integration. A broad feature/main merge is a separate substantial change.

The owner subsequently accepted combining frozen references with cheap wide
assessment from the early checkpoints: report findings immediately, then promote
individual checks to inline roles through evidence. They emphasized effective
wide, parallel use of the decision skills. The follow-on note now records actual
batch-versus-parallel composition, independent immutable inputs, distinct writes,
coverage and contradictions, physical-call accounting and dependent observations.
Root source inspection confirms that manual `llm/predict` metadata is not automatic
node/family accounting; deliberate batch callers need that seam proved separately.
Existing quality gates and identity policy remain authoritative. No current
ontology accuracy, cross-provider superiority or new acceptance credit follows
from this research.

## 14. Remaining lifecycle alignment

A further fresh-agent audit read the full original handoff, current issue index,
ratified direction, glossaries, relevant PRDs/ADRs, source registration, relationship
projection, and correction commands. A separate agent traced the pinned lifecycle
paths above; the root independently re-read material source anchors. The four
Helix/Hindsight/Graphiti/LightRAG cache HEADs remained at the saved revisions.

**Accepted intent and implemented foundations.** Equal content hashes already
deduplicate registration. Quarantined Source inputs already have an authorized
fresh linked corrective Run. Relationships already carry evidence, validity and
supersession metadata. Their current projected identity is the ontology/subject/
predicate/object tuple; evidence unions and incoming present scalar metadata wins.
This is a future qualified-assertion compatibility seam, not a reproduced defect.
[Source deduplication](../../../components/ontology/src/ai/obney/orc/ontology/core/source_registry.clj#L131),
[quarantined-input correction](../../../components/ontology/src/ai/obney/orc/ontology/core/commands.clj#L8722),
[relationship fields](../../../components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj#L607),
[relationship identity and merge](../../../components/ontology/src/ai/obney/orc/ontology/core/read_models.clj#L703).

The remaining design questions concern landed-support lifecycle, qualified claim
history, authority, repair visibility, releases, future identity migration, and
promotion of new judges. They do not reopen semantic modeling/enrichment or block
the immediate creation-guard correction and EV5B. The current slice index reports
no other unresolved shape/state-machine question in its accepted arc.
[Current slice status](../../build-timeline/issues/ontology-evolution-contract/README.md#L644).

The [remaining lifecycle grill](../../build-timeline/grill-sessions/general-evolver-lifecycle-and-readiness.md)
records the dependency map, proposed counterexample proofs, and the first pending
choice about who authorizes replacement scope. It explicitly keeps that choice
pending and distinguishes the several historical meanings of P2.

## 15. What was and was not executed

The corrective research read the exact dirty worktree, the full Desktop handoff,
design history, implementation seams, historical reports, primary papers, and
pinned public source trees. Material source claims were independently rechecked.
Documentation preparation rechecked clone HEADs and selected link/source locations.
It writes this evidence record; it does not create new production behavior.

No live model/provider calls, competitive runtime benchmarks, new Clojure suites,
live stores, browser/device proof, or source-deletion experiments were run for
this corrective audit. No advertised benchmark was independently replicated.
Current-system test numbers and Allium results above are explicitly historical
handoff evidence, not fresh executions during document preparation.

Earlier in the wider planning conversation, a small pure retrieval probe checked
RRF positive-weight rescaling and BFS propagation. That is not ontology quality
or full configured retrieval proof. Earlier focused DET239/240 execution is likewise
not a new mixed-source proof. The stopped historical broad ontology suite remains
a verification mistake recorded in the handoff, not a successful run.

Do not execute the forbidden EV9A catalog/structural-superset test paths or suites
that load them. Do not infer permission to start capstone runs, perform store
surgery, change accepted ledgers, or commit from this research record. Resume the
separate alignment handoff and the authoritative implementation continuation with
the established spec-first, one-tracer, independent-inspection discipline.
