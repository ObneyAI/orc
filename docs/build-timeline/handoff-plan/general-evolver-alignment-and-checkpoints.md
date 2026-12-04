# General ontology evolver — alignment, improvements, and evidence checkpoints

## 1. Start here

This is the follow-on planning handoff for a standalone, general ontology manager
and evolver built **with ORC**. It preserves the owner's decisions and gives the
next engineer an evidence sequence that can show progress before the full system
is finished. It concerns neither harvest nor the self-improving workflow product.

**Status:** the owner accepted A's independently checked, source-anchored reference
method and broad assessment reporting from the early checkpoints. New checks earn
individual inline roles through evidence. The plan now specifies effective native
batching and ORC parallel composition from the owning skills. Checkpoints are
proposed evidence work, not executed tests or additional acceptance credit. New
production behavior still requires the repository's spec-first loop.

Canonical [repository copy](general-evolver-alignment-and-checkpoints.md):
`/Users/darylroberts/Desktop/Code/orc/docs/build-timeline/handoff-plan/general-evolver-alignment-and-checkpoints.md`.
Desktop reading copy:
`/Users/darylroberts/Desktop/ORC-ONTOLOGY-ALIGNMENT-CHECKPOINTS.md`.
Use the repository copy for updates; refresh the Desktop copy after decisions.

Read in this order:

1. [Current implementation handoff](/Users/darylroberts/Desktop/ORC-ONTOLOGY-EVOLUTION-HANDOFF.md): exact worktree, accepted inventory, blockers, prohibited test namespaces, and continuation instructions.
2. [Corrected competitive lessons](../../research/ontology/general-evolver-competitive-lessons.md): recommendations and the application/framework boundary.
3. [Detailed source audit](../../research/ontology/general-evolver-source-audit.md): source pins, traces, confidence labels, historical evidence, and limitations.
4. [General evolutionary builder PRD](../prd/2026-06-17-general-purpose-evolutionary-ontology-builder.md), [direction audit](../issues/ontology-direction-audit.md), and [current ontology specification](../../../specs/ontology.allium).
5. [Graph-grounded modeling and reformation PRD](../prd/graph-grounded-modeling-and-reformation.md): distinguish extending an ontology from reconsidering earlier modeling decisions.
6. [Cheap decisions and judgments](../../research/ontology/general-evolver-decision-assessments.md): current skills evidence, provider differences, feature compatibility, pipeline placements, and J0–J4 assessment readiness.
7. [Remaining lifecycle grill](../grill-sessions/general-evolver-lifecycle-and-readiness.md): settled-versus-open policy inventory, deeper lifecycle qualifications, dependency order, and the first pending question. This does not block the current accepted arc.

The current implementation handoff remains authoritative for obligation ownership
and dependency order. This document does not supersede it, close issues, assign
test IDs, or authorize bypassing an acceptance gate. If the source tree changes,
re-read actual interfaces and update this document before drafting slice briefs.

## 2. The product promise being tested

Start with IPEDS and learn a program-oriented ontology. Feed O*NET next: the
builder can discover occupation and shared-feature structure, introduce types and
properties, connect supported relationships, and preserve useful earlier knowledge.
Feed a detailed transcript next: differently named mentions of the same occupation
should resolve against existing knowledge and enrich that entity with attributed,
properly qualified information.

The existing model is not a fixed schema that every source must obey. Source
exploration, shared vocabulary, semantic aliases, current graph context, grain
decisions, entity/attribute reconciliation, axiom proposals, hybrid retrieval, and
CQ-directed work are already part of the mechanism or its accepted contract.

Structural change is permitted when evidence supports it. Protect earlier semantic
answers and evidence rather than demanding byte-for-byte preservation of the
whole graph. A welder-specific transcript should not silently change unrelated
occupations. A new cross-domain source can legitimately affect shared structure,
provided the affected scope and justification are visible.

An education program and an occupation are different entities. A similar name
does not establish either identity or a program-to-job relationship. Use the
crosswalk or other actual supporting evidence for that connection.

## 3. Decisions already made — do not re-grill them

| Choice | Consequence |
|---|---|
| An early evidence track alongside the existing completion arc | Bring a small real canonical composition and inspectable results forward; retain EV14/EV15. |
| Real education/careers first, then unfamiliar sources | Use an understood domain to diagnose mechanics, then test transfer without domain-specific code. |
| Difficult supported structured-format transfer first, with an early prose probe in the same campaign | Do not postpone the text/table boundary until everything else is finished. |
| Correctness-first incremental readiness | Track coverage, omissions, unsupported claims, and bad merges; node counts or a few correct answers are insufficient. |
| A: independently checked, source-anchored references frozen before evaluation | Freeze identities, relationships, qualifiers, negative controls, and expected answers; broad judges may discover further cases, but do not define their own correctness. |
| A: new broad checks report immediately; individual checks earn inline authority through proof | Assess widely and in parallel from early checkpoints, using the decision skills' actual batching, dependency and write-ownership contracts. Preserve current quality gates and identity policy. |
| No exploratory spending, token, or time caps | Record actual usage and diagnose lack of progress. Do not stop exploratory proof at an arbitrary allowance or deadline. |
| Source correction and temporal truth next as new production capability after initial evidence | First exercise intended mixed-source growth/enrichment; then specify support withdrawal and correction semantics. |
| The manager will become its own repository built with ORC | Keep truth, releases, identity migrations, and domain policies in the application. Reuse existing ORC execution seams. |

The no-cap choice applies to this exploratory campaign. It does not remove
already-ratified production allowance contracts or silently change EV15's own
acceptance conditions. If existing runtime configuration blocks exploration,
resolve that explicitly rather than bypassing the public workflow.

**Not decided:** automatic identity adjudication rules beyond existing contracts,
complete-versus-partial source replacement semantics, temporal conflict precedence,
release activation policy, a particular new automatic gate, or new numeric
product-quality thresholds. Initial assessment authority is settled as reporting
first; later gate promotion needs its own evidence and contract. Earlier premature
questions did not ratify the remaining policies.

## 4. Preserve the current foundation and its blockers

At the inspected worktree (`feature/ontology-architecture`, HEAD
`c00bda7e4aa509602b47419a7d9b4f579568a89f`, with uncommitted work), the authoritative
handoff reports EV5B **29 obligations / 10 covered / 19 uncovered**, tick 39.
The first continuation remains a root-owned specification correction for
`RecordFragmentationFinding`: express the running-Run creation guard while
preserving exact immutable replay after Terminal. Regenerate ownership afterward.

The dependency order is:

```text
creation-guard spec correction -> EV5B -> EV11 -> EV9PI
EV4 accepted -> EV10
EV4 accepted -> P2 human decision -> EV12
EV4 accepted -> EV13
all required slice and integration evidence accepted -> EV14 -> EV15
```

Here P2 means the **P-2 SHACL capability and portable-round-trip experiment** and
its human review before EV12. It is distinct from the older general-builder PRD's
P2 auto-embed commitment and the accepted EV-9P2 Producer catalog intake. Do not
replace the empirical SHACL matrix with an opinion-only grill answer.

An early evidence campaign can expose missing wiring before these are all
finished. It cannot declare a complete Evolution Run while mandatory stages or
completion fences remain missing. Separate a successful mechanism observation
from whole-run readiness and from capstone acceptance.

Use the current authorized public `run-evolution!` path and actual published
subbehavior APIs for the canonical claim. Historical host orchestration is useful
for locating mechanisms and isolating problems, but a run through that path does
not certify current canonical integration. Avoid a second demo-only builder.

Read the [current slice index](../issues/ontology-evolution-contract/README.md) and
the [EV15 current five-source proof](../issues/ontology-evolution-contract/EV-15-current-five-source-sio-live-proof.md).
Its current order is **IPEDS -> O*NET -> crosswalk -> wages -> PSEO**. Older BRYC
comparison documents use a different order and are adjacent historical context.

The recorded Allium baseline is warning-bearing: 914 ontology obligations;
repository check has 135 information diagnostics, 33 warnings, zero errors;
ontology-only check has 89 information diagnostics, five warnings; analyse has
zero process findings. These are recorded baseline results, not fresh checks for
this document, and not a percentage of missing implementation.

## 5. Readiness ladder — evidence after each source, not only at the end

Every checkpoint starts from a pinned manifest of actual inputs, scope, versions,
workflow definition, and evaluation expectations. A finite inspectable input set
defines what is being demonstrated; it is not an execution budget. Extraction must
cover the declared scope rather than silently sample it.

Save a readable report and underlying source/trace/readback artifacts after each
pass, including failed passes. Keep all attempted results, repairs, and changes to
prompts/configuration; do not publish only the best run.

Use accepted A references as the adjudicated anchor. The proposed J0–J4 assessment
track can add broad cheap checks alongside C0–C6: verify one actual adapter receipt,
compare bounded tasks with checked cases, report broad findings on a real source
pass, challenge unfamiliar-source transfer, and only then consider one inline use.
See the [assessment research and explicit tests](../../research/ontology/general-evolver-decision-assessments.md#5-proposed-readiness-checkpoints-for-the-assessment-track).
These checks would assess existing pipeline outputs; they neither replace the
builder nor grant new graph-changing authority. Keep existing Model/CQ gates.

### C0 — Make the evidence path credible

**Boundary:** current public start, published composition, delegated input/output,
command-driven writes, persistent projection/query readback, and declared retrieval
capabilities. Use an isolated tenant/store so existing evidence is not polluted.

**Checks:** verify that the selected real source reaches Survey/Model/Extract;
accepted draft identity and attributes agree with projected concepts; relationship
endpoints exist; Model evidence and Source-pass attribution can be read back.
Record missing mandatory stages and pending ownership honestly. Do not pre-write
successful stage facts or use direct event appends to manufacture reachability.

**Payoff:** a visible source-to-query chain and a precise account of remaining
integration blockers. This makes later observations attributable to the system
rather than to a hand-built fixture or a stale cache.

**Immediate target:** the handoff's known EV8R convergence finding. The older
compiler's union/update behavior must survive the new accepted-contribution path;
draft-derived identity cannot stand in for resolved existing-entity identity.

**Failure signals:** no reachable real source-to-query path, wrong resolved identity,
lost accepted attributes, fabricated stage facts, stale readback, missing attribution,
or a complete-run claim that ignores a mandatory-stage/completion failure.

### C1 — IPEDS produces useful initial knowledge

**Inputs:** a declared real subset of the existing IPEDS source, retaining its
actual relational structure and grain. Pin the selection and source digest.

**Evidence:** learned types/keying/grain, projected programs and other justified
entities, source-grounded relationships, native numeric values where relevant,
and public answers to source-supported program questions.

**Controls:** replay the unchanged source; inspect duplicates and attribution;
ask at least one question whose answer the selected source cannot support.
Absence of occupation/crosswalk knowledge at this stage is honest, not an
extraction defect unless that knowledge is actually present in the source.

**Failure signals:** raw-row fragmentation, missing declared required evidence,
incorrect grain, unsupported answers, duplicate identities on unchanged replay,
or returned knowledge absent from persistent readback.

**Readiness claim:** structured discovery, landing, readback, and initial useful
queries work for the declared source scope. It does not prove generality or scale.

### C2 — O*NET evolves the existing ontology

**Inputs:** real occupation and shared-element data into C1's persisted ontology.
Save the O*NET readout before adding crosswalk evidence; then add a real crosswalk
subset and save a second readout.

**Evidence:** justified new types/properties, shared canonical feature entities,
relationships carrying the appropriate ratings/qualifiers, and public traversal
from occupation through a shared feature to another occupation. Inspect the
model's choices rather than prescribing O*NET-specific labels in reusable code.

**Controls:** protected IPEDS answers remain supported; repeated features are
shared rather than per-occurrence duplicates; unrelated labels remain literals
where appropriate. Program-to-occupation connections are absent unless supported,
then become available when the crosswalk supplies evidence.

**Failure signals:** shared features remain untraversable lists, per-occurrence
duplicates, lost edge qualifications, unsupported program-to-occupation links,
missing required new evidence, or regressions in protected program answers.

**Readiness claim:** a later source can change graph structure and extend useful
knowledge while preserving earlier supported answers. A run with no justified
formal axioms must report that fact; it does not prove formal axiom evolution.

### C3 — Transfer to a difficult supported structured representation

**Inputs:** a real structured source with a different representation or grain
challenge from the first passes. Retain wide qualified measures, junctions, key
differences, or multi-container joins that make the transfer substantive.

**Evidence:** the same reusable behaviors select grain, preserve qualifications,
reuse existing identities where supported, and produce meaningful relationships.
Use runtime goals/profiles, not new industry-specific branches or a custom repair
script that changes model output after the fact.

**Controls:** renamed columns, equivalent field meanings, distinct lookalike
entities, legitimate numeric attributes, and multi-qualified observations. Check
for fragmentation, flattened qualifications, and unjustified ontology expansion.

**Readiness claim:** transfer on the tested structural challenge. This is not
source-order independence and is not proof of arbitrary source support.

**Failure signals:** mis-modeled grain, lost dimensions/units, incorrect identity,
missing required joins or evidence, fragmentation, or hidden domain-specific
code/post-model repair needed to obtain the result.

### C4 — A transcript enriches an existing occupation

**Inputs:** an actual transcript with contextual details about an occupation
already present in C2. The owner's example is a detailed 2026 welder discussion.
The source must exercise different wording and missing shared codes; do not insert
a SOC key merely to make resolution easy. Pin the real transcript and passages.

**Evidence:** the current composed route from text intake through extraction,
semantic identification, accepted contribution, persistence, and retrieval.
New supported details enrich the existing identity, retain earlier useful
attributes, and preserve speaker/context/time qualifications where the evidence
requires them. A speaker's experience is not automatically a universal property
of every worker in that occupation.

**Controls:** near-name different occupations, explicit negation, historical versus
current claims, uncertainty, and unrelated occupation queries. Keep controls
separate from the unaltered real-source evidence. Surface genuine ambiguity through
the existing Review contract; do not invent a new merging threshold here.

**Failure signals:** duplicate identity, accepted facts missing from readback,
incorrect merge, lost qualifiers, invented universal claims, silent overwrites,
or missing text-to-current-Extract wiring.

**Readiness claim:** supported table-to-prose enrichment for the tested case.
Text handling in Survey or a legacy sheet alone is insufficient for this claim.

### C5 — Test an unfamiliar domain with held-out questions

**Inputs:** real sources from an unfamiliar domain, with the same published
workflow/prompt version as the campaign's transfer baseline. Domain focus may
change through runtime goals, supplied documents, or an explicitly declared
reference vocabulary. These are normal inputs, not permission for hidden
domain-specific implementation changes.

**Evidence:** supported types/relationships, identity behavior, and answers to
questions withheld from the builder's repair loop. Report extraction coverage and
omissions as well as precision. Test both representation transfer and domain
transfer; passing one does not stand in for the other.

**Controls:** ambiguous names, units, low-frequency facts, schema changes, negative
claims, and earlier-domain regression questions. If a fix changes the reusable
workflow, retain the failed result, publish the new version, and rerun the affected
earlier evidence rather than presenting the later run as untouched transfer.

**Readiness claim:** transfer across the declared domain and representation set.
No finite campaign proves universal source support, but explicit held-out evidence
can expose overfitting before a broad rollout.

**Failure signals:** unsupported held-out answers, required omissions, wrong merges,
damaged protected answers, hidden industry-specific changes, or reporting a repaired
version as successful untouched transfer.

### C6 — Prove reformation separately when GM work is ready

**Dependency:** GM2–GM4 are accepted design, not production behavior established
by this research. Use their actual produced APIs after implementation and inspection.
Do not pre-write a handoff against imagined mention-log signatures.

**Evidence in two layers:** first freeze the same accepted mentions and compare
derived identities, roles, qualifications, and relationships under source-order
permutations. Then run live discovery with source-order permutations and evaluate
semantic invariants, coverage, and variance separately from exact extraction output.

**Scenario:** qualified earnings arrive before entity-defining program data;
later context allows the affected region to be reconsidered. Verify preserved
evidence and useful values, resolved dimensions, protected unrelated answers, and
an explanation of the changed representation. Also test CQ-triggered rederivation.

Append-only evidence supports replay but does not itself prove order independence
of context-dependent decisions or role demotion. Define the comparison and affected
region explicitly; do not hide discrepancies under an undefined "LLM variance."

**Readiness claim:** reconsideration of earlier modeling decisions and the precise
order-independence guarantees actually demonstrated. This does not follow from C2.

**Failure signals:** frozen identical mentions produce unexplained order-dependent
identities/roles, supported values disappear, unrelated answers regress, affected
scope is untraceable, or live variance is used to excuse a failed semantic invariant.

## 6. New improvements — why, priority, and falsifiable outcomes

These are recommendations for future discovery/specification, not behavior silently
added to the current arc. Integration findings discovered by C0–C5 take precedence
when they block the capability that checkpoint is intended to demonstrate.

| Priority | Work and supporting mechanism | Expected improvement | Evidence needed before claiming it |
|---|---|---|---|
| Existing foundation | Finish canonical contribution identity/attributes, stages, retrieval declarations, fragmentation, and supported validation/export. Existing mechanisms and current handoff own this. | The documented evolver becomes observable through its real public workflow. | C0–C4 readback; each owner's contract evidence; EV14/15 retained. |
| Early evidence track, alongside current completion | Broad bounded assessments using the newer decision skills. The retained Jev judge campaign supports lower successful-call latency and reported cost; ontology already has semantic Model/CQ judgments. | More defects and disagreements become visible at each stage, reducing blind reconciliation work. | J0–J3 adapter, checked-case, real-pass and transfer evidence; report false alarms, missed defects, panel coverage and full checkpoint overhead. Reporting-first authority is accepted; later inline promotion is separate. |
| First new lifecycle work after initial evidence | Source-version-dependent support and correction/withdrawal. Hindsight invalidates dependent generated observations; LightRAG retains repair journals and surviving cached extractions. | Old or withdrawn evidence stops influencing accepted current knowledge while independently supported knowledge survives. | Withdraw one of two supports, withdraw sole support, correct a source, interrupt/resume repair, reject stale semantic work, and check graph/index/CQ consequences. |
| Design alongside correction | Valid time, observation time, conflicts, and late evidence. Graphiti separates semantic contradiction detection from deterministic interval application. | A late old document cannot silently restore a superseded current fact; corrections remain distinguishable from genuine changes. | Historical arrival order, overlapping/nonoverlapping claims, unknown dates, conflicting authority, and current/valid-at/known-at queries. Exact policy still needs a grill. |
| Next management capability | Candidate/released ontology generations bound to evidence versions. Helix stages content and rechecks proposal/input/base generation before activation. | Consumers see a coherent reviewed version and stale approvals do not activate changed evidence. | Change an input after review, fail during staging, activate and read graph/index/query frontiers, return consumers to a prior release without erasing history. |
| Incremental semantic quality | Optional pinned external vocabulary grounding. AWS and OntoGPT provide grounding/reuse/repair mechanisms. | Fewer unnecessary local terms and clearer external interoperability, without forcing a predefined complete schema. | Checked/repaired/unresolved/skipped outcomes; obsolete identifiers; novel valid terms; distinct identity/equivalence/hierarchy/association decisions. |
| Existing validation arc first | External SHACL/OWL capabilities and explicit supported profiles. AWS illustrates both real formal tools and the limits of advisory acceptance/CQ stubs. | Honest, portable validation and export with semantic fitness assessed separately. | P2 decision, EV12/13 obligations, unsupported constructs reported, round-trip readback, consistency plus source support plus CQ evidence. |
| Measure before adopting | Atomic prose extraction and conceptualization specialists. ATOM and AutoSchemaKG supply different useful stages. | Better recall/qualification or modeling on difficult prose where current extraction is demonstrably weak. | Source-grounded omitted/invented claims, negation/time/units preservation, and the same downstream identity/relationship checks. Do not replace an adequate existing stage on a headline benchmark. |
| Follow actual source needs | Reusable declarative mappings and optional federation, informed by AWS R2RML/virtual queries. | Stable source mappings drift less and large operational databases can be queried appropriately. | Schema-change detection, units/grain/cardinality tests, mapping versioning, and equivalent query results. Federation is not a prerequisite for the current materialized graph. |

Source hashing is already implemented for file/content paths. Improve immutable
version/support closure where needed; do not propose hashing as wholly absent.
Likewise BFS/spreading activation, embeddings, ColBERT, shared vocabulary, proposals,
and graph-grounded modeling already exist. Tune or connect them based on findings.

Identity/keying migration remains a separate design: the current landed-keying
immutability rule is deliberate safety. Plan aliases, split/merge consequences,
historical references, and consumer compatibility before replacing that guard.

The withdrawal scenario must not be confused with adding a welder transcript.
Adding source support normally enriches knowledge; replacing/withdrawing support
has different consequences. Partial supplements do not silently imply deletion of
rows they omit. No replacement policy is selected by this document.

## 7. The evidence packet and measurements

Create one packet per checkpoint/pass, with stable narrative identifiers rather
than date-tagged document names. Each packet contains:

- Source coordinates, byte digests or immutable remote versions, selected scope,
  parser/transform/model/workflow versions, tenant/store identity, and Run/Source-pass IDs.
- Stage inputs/outputs, Model revisions, accepted/rejected/reviewed contributions,
  identity decisions, supporting rows/passages, and index capability/readiness reports.
- Public query/projection readback, relationship endpoint checks, and a semantic
  change summary: new, enriched, reconsidered, conflicted, unsupported, and unchanged.
- Protected and held-out question verdicts with actual supporting graph/source
  evidence; explicitly distinguish unanswered, unsupported, incorrect, and passed.
- Attempt history, diagnosed harness/implementation failures, interventions,
  source coverage/omissions, optional degradation, and unresolved questions.
- Actual calls/tokens/spend/elapsed time and stage throughput as observations,
  with no exploratory cap and no superiority inference from a single run.
- Assessment completion IDs, evidence/rubric/model/endpoint versions, raw answers,
  validation and failure outcomes, and independent adjudication. Report evidence
  coverage and unknown/ungradable cases; do not count many model approvals as
  independent source corroboration or whole-goal readiness.
- Wide-panel subject/question coverage: eligible, selected, assessed, omitted,
  pending, failed and ungradable IDs. Record physical requests/retries separately
  from question count; attribute a batch's usage once. Include time to first useful
  finding and whole-checkpoint latency.

Use an evaluation worksheet that reports separately:

| Measurement | What it detects |
|---|---|
| Supported extraction coverage and missing required evidence | A small correct graph obtained by silently omitting difficult data. |
| Unsupported assertions and qualifier loss | Fluent but false or overgeneralized knowledge. |
| Identity false merges, missed merges, and Review cases | Similarity mistakes and unresolved matches; Review is not the same as a wrong merge. |
| Relationship support, direction, endpoints, and qualifications | Connected-looking graphs whose connections mean the wrong thing. |
| Type/grain/role decisions and unnecessary fragmentation | Mis-modeling that counts or schema checks can miss. |
| Protected-answer regressions and held-out-answer quality | Repair that overfits one objective or damages previous knowledge. |
| Graph, provenance, index, and query frontier agreement | Correct-looking output that was never durably applied or is served from stale state. |
| Assessment false alarms, missed defects, calibration and actual overhead | Cheap checks that are plentiful but unreliable, source-specific, or costly to investigate. |

Reference and held-out questions must stay within the declared source/goal scope.
Questions outside the available evidence are explicit unsupported controls; do not
manufacture a failure by requiring a scoped build to recover excluded knowledge.

Require the declared checkpoint cases to behave correctly. Report the denominator,
reviewed scope, and omissions; do not invent a universal accuracy percentage or
call a successful sampled case full-source acceptance. A structural check, a model
judge's approval, and an answer supported by the source are different evidence.

Later competitor experiments must compare the same obligation: supported entities,
relationships, temporal corrections, source repair, or conceptual change. Keep
setup, source coverage, model configuration, parallelism, storage durability, and
manual interventions explicit. Memory QA scores, ingestion speed, and billion-node
construction do not measure interchangeable workloads.

## 8. Build-loop and handoff rules

Before implementing a new behavioral slice, inspect the existing seam and relevant
Allium contract. Reuse covered behavior; use a root-owned specification change
only for actual new/corrected behavior. Record every newly instantiated deterministic
E2E obligation in the [checklist](../../DETERMINISTIC-E2E-TEST-CHECKLIST.md) and
update [coverage](../../../specs/COVERAGE.md) when behavioral scope changes.
The scenarios here have no assigned new obligation IDs or completion credit.

Continue with scoped propagation, witnessed RED, one public-interface TDD cycle
at a time, real defaults/injected effects, durable tests and real runtime QA.
After a delegated slice, the orchestrator performs independent `/inspect-orc`,
Allium baseline comparison, `/weed` classification, and obligation accounting.
Preserve every unexplained failure and uncovered obligation.

A per-slice implementation brief is authored only after its blockers are inspected
and its actual predecessor APIs are known. Include read-first sources, exact change,
spec excerpt, one-at-a-time TDD cycles, do-NOT-touch, orchestrator live QA, dependency
rule, report-back, and the owner's Core disciplines verbatim. This document is a
whole planning handoff, not a prematurely written slice brief.

Do not execute or load the two namespaces prohibited by the current handoff:
`ev9a_run_owned_question_catalog_contract_test.clj` and
`ev9a_structural_superset_inspection_test.clj`, or a suite that reaches them.
Do not run unfiltered ontology/all-bricks/autodiscovery testing for this campaign.
Use the smallest justified proof and inspect whether the harness can manufacture
success through stale fixtures, caches, skipped namespaces, or hand-written facts.

Keep the current worktree's intent intact. Do not clean, revert, stage, commit,
deploy, or publish without the owner's explicit instruction.

## 9. Responsibility boundary for the eventual separate repository

| ORC/Grain | Ontology manager/evolver application | Replaceable specialist/adaptor |
|---|---|---|
| Durable delegated execution, recovery, typed contracts, traces, generic evaluation | Source/version/support semantics and domain identity | Parsers and extraction models |
| Command/event/projection infrastructure | Classes, properties, constraints, temporal truth, conflicts, reformation | Reference vocabularies and grounding |
| Generic execution capabilities | Consumer release/activation and migration policy | RDF/SHACL/OWL tooling and source mappings |
| Workflow versioning and reusable composition | CQ sets, protected questions, fitness and acceptance | Graph/vector indexes and retrieval implementations |

Use existing ORC seams before adding infrastructure. Extraction into a separate
repository follows a trustworthy integrated proof and a deliberate boundary;
it is not a prerequisite for demonstrating the next checkpoint.

## 10. Accepted assessment policy and continuation

**Settled:** A's small independently checked, source-anchored reference set was
accepted. The owner then requested researching broad B assessments because newer
decision models make them cheaper. The [assessment research](../../research/ontology/general-evolver-decision-assessments.md)
supports doing both early. A defines the checked expectations; broad assessment
discovers additional omissions, mistakes, and disagreements for adjudication.

The retained experiment shows approximately 7.16 times lower median successful
wire latency and 39.63 times lower reported cost for Jev against Gemini Flash,
on 25 constructed judgment cases. It is not ontology accuracy or current billing
proof. Jev's registered finite adapter is newer than this feature branch; native
Score and other providers still need appropriate integration. Existing semantic
judgments and identity guards must be credited and preserved.

**Also settled: A — start broad immediately as reporting; promote individual checks
after proof.** The owner accepted this sequence and emphasized that the benefit is
wide, parallel checking used effectively through the decision-model skills.
Keep the existing Model/CQ/EV15 gates. Compare additional checks with frozen
references and held-out sources before giving one a specified inline effect.
Automatic identity merging, rekeying, withdrawal and activation remain separate
undecided policies.

Implement width through the [skill-grounded composition](../../research/ontology/general-evolver-decision-assessments.md#wide-assessment-follows-the-skills-composition-rules):

1. Freeze actual source/artifact/graph evidence and enumerate described questions
   with stable subject IDs. Group questions by relevant shared evidence.
2. Use native multi-question requests where the consuming API supports them, and
   independent ORC specialists with disjoint writes for broader parallel work.
   One `llm-decision` remains one answer/write; deliberate lower-level batches
   require verified caller accounting and metadata retention.
3. Collect all results and coverage, preserving valid negatives, contradictions,
   missing/failed/ungradable checks and snapshot identity. Publish useful findings
   while the rest remain explicitly pending; a completed sibling is not the panel.
4. Sequence assessments needing a chosen candidate, new retrieval or revised
   artifact after that observation. Explicit hypothetical checks per candidate can
   run together before selection. Reassess the resulting new evidence snapshot.
5. Compare individual versus batched/grouped checks and measure actual time to
   findings, total latency, coverage and confirmed defects. Provider limits guide
   payload partitioning, not silent sampling or exploratory allowance caps.

J0's compatible receipt and collection proof are the next assessment-track work.
Author actual per-slice briefs only after the consuming API and dependency gates
are inspected. Resume `/grill-with-docs` for a real unresolved product trade-off
exposed by these checkpoints. Do not reopen accepted choices or use ask-user tools.

The owner has now requested the remaining grill here. The
[focused lifecycle/readiness record](../grill-sessions/general-evolver-lifecycle-and-readiness.md)
maps that work and holds its first question pending. Source-update intent and
scope lead the future lifecycle decisions; support, time/authority, repair/serving,
release, identity migration and individual judge promotion follow their dependencies.
This is a planning sequence, not additional prerequisites to EV5B, C0 or J0.
New source tracing distinguishes complete intake from batch commit and semantic
repair from operational deletion; see the [source audit](../../research/ontology/general-evolver-source-audit.md).

## 11. Documentation verification boundary

This document records research and proposed proof work. Its preparation did not
run production workflows, live providers, competitor benchmarks, or broad tests,
and did not change code, specifications, or acceptance ledgers. Checkpoint packets
will be separate evidence; their existence and passing status must never be inferred
from this roadmap. The linked source audit records the inspected implementation
and the historical proof limits used to form these recommendations.
