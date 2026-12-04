# General ontology evolver — remaining lifecycle and readiness grill

## 1. Purpose and status

This continues `/grill-with-docs` for the general ontology manager/evolver that will
be a standalone application built with ORC. The owner asked to finish understanding
the remaining design choices, investigate references where necessary, and retain
plain-language reasoning, alternatives, recommendations and checkpoints.

**Status: question 1 pending.** No answer to the choices below has been accepted.
The option letters belong to this question alone. The earlier accepted choices in
the [alignment handoff](../handoff-plan/general-evolver-alignment-and-checkpoints.md#3-decisions-already-made--do-not-re-grill-them)
remain settled. This record does not change production behavior, specifications,
test obligations, or the implementation continuation.

Canonical [repository record](general-evolver-lifecycle-and-readiness.md).
Desktop reading copy:
[ORC-ONTOLOGY-LIFECYCLE-GRILL.md](/Users/darylroberts/Desktop/ORC-ONTOLOGY-LIFECYCLE-GRILL.md).
Read alongside the [original implementation handoff](/Users/darylroberts/Desktop/ORC-ONTOLOGY-EVOLUTION-HANDOFF.md),
[alignment and checkpoints](../handoff-plan/general-evolver-alignment-and-checkpoints.md),
[source audit](../../research/ontology/general-evolver-source-audit.md),
[competitive lessons](../../research/ontology/general-evolver-competitive-lessons.md),
and [decision-model evidence](../../research/ontology/general-evolver-decision-assessments.md).

Continue with one product question at a time and wait for the owner's answer.
Investigate factual questions in source/docs rather than asking the owner to
reconstruct the code. Record resolved terminology in the owning glossary only
after it is resolved; do not turn recommendations into accepted behavior.

## 2. What the deeper audit establishes

Two fresh investigations examined the current local contract and the pinned
competitor lifecycle implementations. The root re-read the material source
anchors. These findings concern inspected source and accepted intent; no current
runtime correctness or competitive performance was measured.

### Current work remains authorized and has its own continuation

The original handoff still governs the running-Run creation-guard specification
correction, immutable Terminal replay, EV5B, and its downstream slices. The current
issue index reports no other unresolved shape/state-machine question in that arc.
These lifecycle policies therefore do **not** newly block EV5B, C0 or J0.
[Current issue status](../issues/ontology-evolution-contract/README.md#L644).

Preserve the accepted semantics, graph exploration, mixed-source enrichment,
graph-grounded modeling/reformation, conservative identity policy, CQ objectives,
protected keying, and broad parallel assessment reporting. The new questions
concern management of already-landed knowledge over time, not whether an incoming
podcast can enrich an existing occupation or reshape justified shared structure.

### Existing pieces must not be presented as missing

| Existing foundation | Actual boundary of the remaining work |
|---|---|
| Equal content hashes deduplicate Registered sources | Distinguish reused bytes from logical-source versions and independent corroboration. A duplicate registration is not a new independent support occurrence. |
| Authorized correction of quarantined Source inputs starts a distinct linked Run | Define corrections/withdrawals of support for already-landed knowledge separately. |
| Relationships accept evidence, validity and supersession metadata | Define qualified occurrences, correction versus real change, authority and current/historical query behavior. Dates alone do not settle those policies. |
| Relationship projection unions evidence for one ontology/subject/predicate/object identity; incoming present scalar metadata wins | Determine compatibility for repeated qualified claims before adding temporal lifecycle behavior. This inspected representation is not itself a reproduced bug. |
| Append-only mentions and rederived graph views are accepted reformation direction | Preserve them; demonstrate frozen-mention convergence separately from order-sensitive live discovery. |

Sources: [registration](../../../components/ontology/src/ai/obney/orc/ontology/core/source_registry.clj#L131),
[quarantine correction](../../../components/ontology/src/ai/obney/orc/ontology/core/commands.clj#L8722),
[relationship schema](../../../components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj#L607),
[relationship projection](../../../components/ontology/src/ai/obney/orc/ontology/core/read_models.clj#L703),
and [reformation PRD](../prd/graph-grounded-modeling-and-reformation.md).

### What the reference implementations add to the picture

| Reference finding | Consequence to consider; not a newly accepted requirement |
|---|---|
| Hindsight's SQL streaming replacement removes prior document facts in the first committed batch; later failure does not undo earlier batches in that path | Complete source replacement, complete extraction, and coherent visibility are separate boundaries. Probe failure after the first successful batch. |
| Hindsight invalidates combined observations after losing a support; its SQL commit checks source liveness/version, while external stores bypass that `updated_at` check | Revalidate derived text and bind delayed work to actual evidence versions. Do not generalize one backend's fence to every storage implementation. |
| LightRAG's ordinary deletion can return success without semantic reconstruction; structural fallback can preserve old semantic text under shortened provenance | Report operational removal, structural repair, semantic revalidation and safe answers separately. Do not assume fewer citations make retained prose supported. |
| LightRAG explicitly distinguishes neither empty nor missing support in one deletion fallback | Include a counterexample in which authoritative empty support defeats stale graph/index references. |
| Graphiti distinguishes a plan asserted now from an event planned for later; strict date comparisons leave some conflicts unresolved | Preserve modality and distinguish event time, claim validity and when the system learned the claim. General policy cannot depend on English cue words alone. |
| Helix stages assets and rechecks proposal/input/base generation before switching consumer visibility | Release activation can fence stale approvals; it does not itself prove source completeness or semantic correctness. |

The [source audit](../../research/ontology/general-evolver-source-audit.md#65-replacement-completeness-differs-from-batch-atomicity)
retains pinned primary-source links, backend qualifications, and static-inference
limits. These are concrete mechanisms and counterexamples, not evidence that any
competitor is universally better or worse. There is enough evidence to discuss the
first choice without running competitors or repeating the whole comparison.

## 3. Remaining decision map and evidence checkpoints

This is the dependency order for future lifecycle design, not a list of new
requirements to finish before the current builder can show progress. C0–C6 and
J0–J4 remain the early mechanism/quality evidence tracks. Continue the accepted
implementation arc in parallel with this alignment work.

| Order and decision family | Actual choice still to settle | Proposed small proof after agreement | Expected improvement |
|---|---|---|---|
| 1. Source-update intent and extent | Who authorizes supplement, replacement or withdrawal; logical-source lineage, affected scope and completeness | The same omitted row survives a supplement but loses that source's support after a complete replacement of its scope; failed or narrower intake has an explicit outcome | Prevent accidental loss from partial sources while allowing real updates |
| 2. Support and derived knowledge | What counts as support, what survives removing it, and how dependent/copied evidence differs from independent corroboration | Remove one of two supports, sole support, and one premise of a derived summary; inspect claims, provenance and unrelated controls | Preserve justified knowledge and stop unsupported derivations |
| 3. Time and authority | Correction versus real change, late evidence, unknown/overlapping dates, forecasts, scoped authority and conflict answers | Compare an old mistake with a genuine later change; test equal dates, unknown dates, a plan, and valid-at versus known-at answers | Give explainable current and historical answers without arrival-order precedence |
| 4. Repair and consumer visibility | Which affected answers are available while graph/index/derived knowledge are repaired; retries and stale work | Interrupt each actual effect boundary; resume; complete a delayed assessment after the evidence changed | Recover without serving stale claims as checked current knowledge |
| 5. Releases | Candidate versus consumer-visible generations, approval freshness and activation authority | Change source evidence after review; fail staging; activate a coherent view; return to a prior release while retaining history | Make review and publication apply to the exact assessed version |
| 6. Future identity changes | Any semantic adjudication beyond current guards; merge/split/rekey authorization and historical references | Similar names stay distinct where warranted; a justified alias enriches one identity; future approved migration preserves references | Improve identity recall without sacrificing current protections |
| 7. Promotion of one new judgment | Specific task/effect and its false-positive versus false-negative tradeoff | Use frozen checked cases, held-out sources and batching/grouping perturbations; inspect the exact proposed effect | Earn one useful inline role from evidence rather than cheapness or confidence alone |
| Conditional. Historical corruption | Unresolvable Minting revision or contradictory landed keying history | Reproduce the actual corrupt-history case if encountered; then agree its explicit recovery path | Avoid silently inventing identity precedence for malformed history |

Support/time/repair need to be designed together once their foundations are clear;
the order above does not imply eight isolated implementations. Identity migration
can draw on GM evidence, and judgment calibration can proceed early in reporting
mode. Neither gains new automatic authority through this table.
The two historical-corruption questions are already parked in the
[current spec](../../../specs/ontology.allium#L4507).

**Readiness distinction:** acquiring every source page/partition is different from
successfully interpreting every required part, and both differ from safe derived
answers. A later question will decide their actual activation consequences; this
document must not choose them by wording a proposed test as if already required.
Keep incomplete, failed, omitted and ungradable work visible. No research spending,
token or time limit is introduced.

### Keep the three P2 meanings separate

1. Older builder PRD P2: Survey/Model-informed embedding/indexing commitment.
   [PRD](../prd/2026-06-17-general-purpose-evolutionary-ontology-builder.md#L91).
2. Current arc P-2: empirically witnessed SHACL portable/extension/unsupported
   round-trip matrix, with human review before EV12. This needs the actual
   experiment; an opinion-only answer cannot substitute for its evidence.
   [Issue index](../issues/ontology-evolution-contract/README.md#L177).
3. EV-9P2 and catalog prose P2: accepted Model-output/candidate-axiom/governing-
   revision intake. [Current specification](../../../specs/ontology.allium#L3552).

## 4. Question 1 — who authorizes replacing prior support?

**Pending; no owner answer yet.**

Concrete scenario: an O*NET refresh omits a skill relationship that the prior pass
supported. That omission could mean the provider removed it, the new input covers
only part of the dataset, access suppressed a partition, or extraction failed.
Meanwhile, a podcast about welders is additional evidence. Semantic matching can
resolve its differently named occupation without granting it authority to replace
the occupation dataset.

**Question:** when new material arrives, should authority to replace old support
come from an explicit update declaration, or may the manager infer that authority
from the material itself?

| Option | Meaning | Strength | Cost or risk |
|---|---|---|---|
| A — Explicit update intent and scope. Recommended | The caller or trusted connector declares additional evidence, replacement of a named logical-source scope, or explicit withdrawal. The model may propose the declaration; source lineage/scope and completeness must justify any removal. | Separates semantic interpretation from destructive authority and works across domains. Trusted manifests/connectors can automate routine refreshes without a human decision on every pass. | New sources with unclear lineage/scope need clarification or remain additive/pending; completeness and failure behavior still need the next decisions. |
| B — Inferred update intent can authorize replacement | The manager infers scope, lineage and replacement from content/context and applies it without a separately authorized update declaration. | More autonomous intake of poorly described sources and less source configuration. | Inferring absence from non-observation can withdraw good support. It adds a new inference policy whose mistakes must be measured and recoverable. |

**Recommendation: A.** An explicit update contract is general source-lifecycle
semantics, not a fixed ontology schema or an O*NET-specific rule. It does not
restrict semantic exploration, entity enrichment, graph reshaping, or broad
parallel assessments. The manager may discover and propose lineage; the declared
operation establishes what removal it is authorized to perform.

With A, omitted support could be withdrawn only within an authorized replacement
scope whose required completeness has been established. The precise meaning of
completeness and what consumers see during extraction/repair remain subsequent
questions. Do not silently select either old-view serving or immediate raw-support
retirement from an answer to this first question.

After the answer: record exactly what was agreed, sharpen any new domain terms,
and ask the next dependent question with concrete evidence. Do not pre-write new
slice APIs, acceptance credit, numeric thresholds, or an ADR from a pending choice.

## 5. Verification boundary

This is research and planning documentation. No providers, workflow execution,
new Clojure tests, broad suites, browser/device sessions or store repair were run
for this audit. Source-path consequences are labeled as static inference.
The forbidden EV9A catalog/structural-superset namespaces remain prohibited.
Production code, the original handoff, specifications and acceptance ledgers are
preserved; documentation checks verify source anchors, links and saved-copy
integrity only. The original implementation handoff remains authoritative.
