# PRD — the identity keying gate, landed-keying immutability, and Carry-forward

**Source of truth:** `components/ontology/docs/adr/0002-identity-keying-is-gated-and-landed-keying-is-immutable.md`
(extends component-ADR-0001) + `specs/ontology.allium` (entities `SourcePass`,
`ConceptDraft`, `ModelSpecRevision`; values `IdentityKeyingScheme`,
`DeclaredGrain`, `ModelSpec`, `KeyingProposal`) + the grill log
`../grill-sessions/identity-stability-keying-gate.md`.

**Gate status before slicing:** `allium check` and `analyse` on
`specs/ontology.allium` report **0 entries of `"severity": "error"`** (counted
from JSON — the exit code fires on warnings and is not a verdict), 0 blocking
structural findings, and the three remaining `open question` declarations
(Landing-gate obligation, fragmentation in the exit gate, hand-rolled fan-out)
are all **outside** this arc.

LOCAL — never staged.

## Problem Statement

An operator points the builder at a source, and the graph it gets back depends on
which run it was. The same source yields five entity-types on one run, three on
the next, one on the third. Within a *single* run, a second pass minted 16,701
concepts under one URI scheme and 2,848 under a near-identical variant of the
same scheme — one real-world thing, split in two, permanently.

The cause is not that the Model is free to model — that freedom is deliberate and
valuable. It is that the fields which actually **mint URIs** are unguarded. The
shared vocabulary constrains entity-type *names* and nothing else, so a Model-spec
can key `Institution` on `[UNITID]` while its own constraining vocabulary says
`[institution_id]`, and nothing objects. Identity errors are unrecoverable: once
two schemes exist for one identity, no downstream reconcile can merge them,
because at zero merge budget the cascade is correctly forbidden from guessing.

Worse, an operator cannot even ask what happened. The Model-spec — the artifact
that decided every entity type, Identity keying scheme and Declared grain — is
written nowhere. It is not an event, not a read model, not a query. The Declared
grain reaches landing as transient markers and is deliberately stripped. So the
one question a forensic needs — *"under what contract was this concept minted?"* —
can only be answered by re-running the LLM and hoping it decides the same way.

## Solution

Three changes, none of which take modelling freedom away from the Model.

**The keying gate.** Before a Model-spec is accepted, each type's Identity keying
scheme is checked against the shared vocabulary's scheme for that same type. The
Model may match it verbatim, or it may disagree *explicitly* by emitting a
**Keying proposal** carrying its justification — recorded and surfaced, never
silently accepted. Unjustified disagreement earns exactly one re-ask, and then the
source fails honestly rather than landing a scheme nobody sanctioned. This is not
a new mechanism: it is the rule ADR-0001 already ratified for entity-type names,
applied to the fields that mint the URI.

**Landed keying is immutable.** Once a type has landed concepts under a keying
scheme, that scheme is fixed for the life of the graph. A later pass may still
keep, update or retire anything about a type that has landed *nothing*. But a
re-key of a type that has already minted URIs is refused — because the only
correct way to honour it would be to re-mint and supersede the existing concepts,
and retraction does not exist in this component. Refusing is honest; splitting the
identity is not.

**Carry-forward.** The Model-spec becomes a persisted, append-only artifact per
source, with a current revision and full history, and every landed concept carries
a pointer to the revision that minted it. A later pass is *offered* its
predecessor as a prior — keep, update, or retire — and when it is uncertain it
**abstains** rather than minting a new type. This is the "learned stability, not a
cage" evolution ADR-0001 anticipated, and it is what finally makes the Declared
grain recoverable from the store.

## User Stories

1. As an operator, I want a source's entity-types keyed on the fields the shared
   vocabulary declares, so that the same real-world thing mints one URI rather
   than several.
2. As an operator, I want a Model-spec whose keying contradicts its own
   vocabulary to be caught before extraction, so that a bad contract never
   reaches the graph.
3. As an operator, I want the Model to be able to disagree with the vocabulary
   deliberately, so that a genuinely better keying is not blocked by a rule that
   cannot hear an argument.
4. As an operator, I want an unjustified keying disagreement to get exactly one
   chance to correct itself, so that a transient model slip does not cost me a
   whole source.
5. As an operator, I want a source to fail loudly when keying cannot be resolved,
   so that I never mistake a fragmented graph for a finished one.
6. As an operator, I want every Keying proposal recorded and surfaced, so that I
   can review what the Model chose to do differently and why.
7. As an operator, I want the deterministic layer to gate and re-ask but never
   rewrite the Model-spec, so that the Model remains solely responsible for the
   model it authored.
8. As an operator, I want a type that has already landed concepts to keep its
   Identity keying scheme forever, so that a later pass cannot split an identity
   that is already in the graph.
9. As an operator, I want a re-key attempt on a landed type refused with its
   reason, so that I understand the refusal rather than discovering a silent
   divergence later.
10. As an operator, I want types with nothing landed to stay fully open to
    change, so that immutability protects the graph without freezing the builder.
11. As an operator, I want the Model-spec persisted for every source, so that the
    contract behind my graph is a durable fact rather than an LLM re-roll.
12. As an operator, I want the Model-spec history retained, not just the current
    revision, so that I can see how a source's model evolved across passes.
13. As an operator, I want each landed concept to name the Model-spec revision
    that minted it, so that I can answer "which Declared grain produced this?" by
    reading the store.
14. As an operator, I want the Declared grain recoverable without replaying any
    LLM call, so that forensics are cheap, repeatable and honest.
15. As an operator, I want a later pass to receive the previously landed
    Model-spec as a prior, so that a re-extraction continues the existing model
    instead of inventing a new one.
16. As an operator, I want an uncertain Model to abstain and retain the prior
    type, so that uncertainty never expresses itself as a brand-new entity type.
17. As an operator, I want the prior offered as keep/update/retire rather than
    imposed, so that a genuinely changed source can still be re-modelled.
18. As a maintainer, I want the keying gate to reuse the existing keying
    comparison rather than a second predicate, so that spelling-canonicalisation
    and identity-gating can never drift apart.
19. As a maintainer, I want the persistence to reuse the existing append-only
    spec-recording pattern, so that this is a new client of a proven shape rather
    than a new mechanism.
20. As a maintainer, I want the persisted Model-spec bounded defensively with any
    truncation surfaced, so that a pathological source cannot bloat the event log
    silently.
21. As a maintainer, I want every gate outcome traceable from the store alone, so
    that a failed source can be diagnosed without re-running it.
22. As a maintainer, I want the gate to carry no source names, domain terms or
    tuned thresholds, so that it stays a general-purpose builder.
23. As a maintainer, I want the arc's obligations named in the spec, so that
    coverage is mechanically checkable rather than asserted in prose.
24. As an operator running a second source into an existing graph, I want prior
    sources' landed keying respected, so that accretion enriches the graph
    instead of fragmenting it.
25. As an operator, I want a Vocabulary proposal and a Keying proposal to behave
    the same way, so that the builder's rules are learnable rather than
    case-by-case.

## Implementation Decisions

- **The gate reuses the existing keying comparison.** At this seam both sides
  expose their keying *fields* — the Model-spec declares them, and the synthesized
  vocabulary draws them from real reported columns — so the comparison runs on
  normalized field sets, order-independent. No second predicate is introduced.
  Its arity-based fallback is only reachable from the type-name canonicalisation
  call site, where one side carries URI samples rather than field names; that
  path is untouched by this arc. The comparison is between one type's *two
  declarations*, and is explicitly **not** a claim that equal keying implies equal
  identity — ADR-0001 already established that two distinct types may share a key
  field.
- **The gate sits at Model-spec acceptance**, before extraction, alongside the
  existing entity-type-name binding — the same seam, extended, not a new stage.
- **Disagreement is a three-way outcome, not a boolean:** verbatim match →
  accept; explicit justified **Keying proposal** → record, surface, accept; bare
  disagreement → one re-ask, then honest source failure. Re-ask count is bounded
  and observable.
- **The deterministic layer never mutates the Model-spec.** It gates, re-asks,
  records and refuses. This is load-bearing: a previous post-model deterministic
  grain-repair guardrail regressed clean sources and was removed.
- **Immutability is scoped to types with landed concepts**, evaluated against the
  graph rather than against the previous spec revision — a type is immutable
  because concepts exist under its scheme, not because a document said so.
- **Model-spec persistence reuses the ORSD-spec pattern**: an append-only command
  whose events project to a current revision plus full chronological history,
  keyed per ontology and source, with a closed body schema rejected by the
  command processor's schema gate before the handler runs. It follows the
  persisted-decision discipline already used for container shape verdicts — an
  append-only side-channel that **changes no decision**, with defensive caps and
  any truncation surfaced as an explicit dropped-count rather than a silent drop.
- **Landed concepts carry a revision pointer, not a copy of the grain.** The
  pointer is cheap at ~18k observations per source; the grain is resolved through
  the revision. This deliberately rejects stamping the full Declared grain on
  every concept, which would leave keying unpersisted and Carry-forward still
  blocked.
- **Carry-forward is an offer, not an imposition.** The prior revision is
  presented to the Model as keep/update/retire. Abstention on uncertainty retains
  the prior type; it never mints a new one.
- **No new vocabulary of failure.** A source that cannot resolve keying uses the
  existing honest-failure outcome so the manifest does not advance — consistent
  with "a source counts as done only when reconcile succeeded."

## Testing Decisions

A good test here asserts **behaviour through public interfaces** and reads the
**projection back** to prove an event landed — never a return value, never a byte
scan of stored blobs. Effects (the model function, the clock) are injected
capabilities that default to the real implementation and are faked in tests.
Generated tests from the spec are contract: if one is wrong, the spec is fixed and
re-propagated, never the test weakened. A generated test that is green before
implementation is a finding, not a success.

**S1 — Model-spec acceptance (primary seam).** Drives the gate's whole outcome
space: verbatim match accepts; a justified Keying proposal is recorded, surfaced
and accepted; bare disagreement re-asks exactly once and then fails the source.
Prior art: the existing vocabulary-proposal and vocabulary-binding tests, which
prove ADR-0001's identical rule for entity-type names — this arc extends that
suite rather than starting a new one.
*Proves:* `rule-success.BindKeyingToVocabulary`,
`rule-failure.BindKeyingToVocabulary.1`, `rule-success.RecordKeyingProposal`,
`rule-success.FailSourceOnUnresolvedKeyingDisagreement`,
`rule-failure.FailSourceOnUnresolvedKeyingDisagreement.1`,
`value-equality.KeyingProposal`, `entity-fields.KeyingProposal`.

**S2 — keying comparison.** Confirms the strong normalized field-set path is what
the gate exercises, and that the arity fallback is not reachable from it. Prior
art: the existing vocabulary-binding tests.
*Proves:* `value-equality.IdentityKeyingScheme`.

**S3 — Model-spec revision persistence.** Command → event → projection readback:
current revision plus full history, per ontology and source; defensive caps with
truncation surfaced; a landed concept resolves to the revision that minted it,
and through it to the Declared grain. Prior art: the ORSD-spec storage test
(append-only current+history) and the container-shape persistence test (persisted
decision, caps, honest truncation).
*Proves:* `rule-success.RecordModelSpecRevision`,
`rule-entity-creation.RecordModelSpecRevision.1`,
`entity-fields.ModelSpecRevision`, `invariant.ObservationsCarryTheirDeclaredGrain`.

**S4 — immutability against the landed graph.** A type with landed concepts
refuses a re-key with its reason; a type with nothing landed accepts
keep/update/retire freely. Asserted against landed state, not against a document.
Prior art: the resolve-then-commit landing tests.
*Proves:* `rule-success.RefuseRekeyOfLandedType`,
`rule-failure.RefuseRekeyOfLandedType.1`, `rule-failure.RefuseRekeyOfLandedType.2`,
`invariant.LandedKeyingSchemesAreImmutable`,
`invariant.OneKeyingSchemePerEntityTypeInARun`.

**S5 — Carry-forward offer and abstention.** A later pass receives the prior
revision; an uncertain decision retains the prior type rather than minting.
*Proves:* `rule-success.CarryForwardPriorModelSpec`,
`rule-failure.CarryForwardPriorModelSpec.1`,
`rule-success.AbstainRatherThanMintOnUncertainty`,
`rule-failure.AbstainRatherThanMintOnUncertainty.1`.

**Live QA (orchestrator, solo).** A durable unit test is necessary and not
sufficient. One real source is built end-to-end with a real model, and the store
is inspected with the reliable inspector reading the real projection: one scheme
per identity, the Model-spec revision present and readable, a landed concept
resolving to its Declared grain, and any Keying proposal visible in the record.
Whole-brick gates run via the polylith test entry point — the dev-alias entry
alone is a known false-green because it bypasses the brick-boundary check and
runs a subset.

## Out of Scope

- **Retraction, tombstones and concept supersession (W13).** Explicitly not built
  here — its absence is precisely *why* immutability was chosen. If it lands
  later, the immutability rule should be revisited, and ADR-0002 says so.
- **Migrating or re-minting existing concepts** under a new keying scheme.
- **CQ-gate retrieval repairs** — late-interaction retrieval at gate time,
  attributes and descriptions in the gate projection, and a non-targetable
  "unanswerable yet" verdict. A separate arc.
- **Graph fragmentation joining the exit criterion.** Still a declared open
  question in the spec; deliberately not resolved here.
- **The throughput re-measure.** Independent of this arc and unblocked — it can
  proceed in parallel and does not gate any slice here.
- **Behavior-tree re-orchestration** (one persistent blackboard across pipeline
  steps).
- **Aggregation safety** — additivity, frames, validated units.
- **Persisting the synthesized vocabulary.** Also unpersisted today, but not
  required by this arc; Carry-forward needs the Model-spec.

## Further Notes

The reframe that shaped this arc is worth keeping visible: ADR-0001 was widely
quoted as "cross-run structural reproducibility is NOT required," full stop. It
also says *"within-run consistency is what is enforced,"* and it already
sanctioned persisting discovered vocabularies as priors — "learned stability, not
a cage." The measured failures are overwhelmingly *within*-run. So this arc
**reverses nothing**; it builds the gate an existing decision already required,
and adds the priors that decision already anticipated. Anyone tempted to re-open
this as "should we reverse ADR-0001" should read its consequences section first.

Every slice must keep the deterministic layer's role intact: it owns identity and
enforces by gate and re-ask; the Model owns relevance and grain. No hardcoded
phrase lists, per-source rules, domain names or tuned constants. Evidence must be
root-traceable from the store alone — a gate outcome that cannot be reconstructed
from events is not finished. Sub-work dispatched to fresh agents is verified
adversarially before it is believed, and `specs/*.allium` is never edited by a
subagent: divergences are reported as proposed classifications and tended by the
orchestrator.
