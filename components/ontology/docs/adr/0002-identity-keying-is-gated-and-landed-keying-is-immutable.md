# Identity keying is gated like type names, and a landed keying scheme is immutable

ADR-0001 bound entity-type NAMES to the discovered vocabulary but left the fields that
actually mint URIs ungated, so a model-spec could key `Institution` on `[UNITID]` while
its own constraining vocabulary said `[institution_id]` and nothing objected — measured,
in a real run. We decided to extend ADR-0001's exact mechanism to the Identity keying
scheme: the Model must either match the vocabulary's keying for a type verbatim or emit
an explicit **Keying proposal**, with one re-ask on unjustified disagreement and then
honest source failure. Separately, once a type has landed concepts under a keying scheme,
that scheme is **immutable for the life of the graph** — a Carry-forward pass may keep,
update or retire the Model-spec freely for types with no landed concepts, but a re-key of
a type that has already minted URIs is refused rather than applied.

## Status

accepted — extends ADR-0001 (canonical vocabulary binding); does not supersede it.

## Considered Options

- **Reverse ADR-0001's cross-run stance and make keying binding across runs** — rejected:
  ADR-0001 deliberately ratified that cross-RUN structural reproducibility is not
  required, and it explicitly enforces *within-run* consistency. The measured failures
  (5/3/1 entity types; the `educationalprogram:` / `educational-program:` split at
  16,701 vs 2,848 URIs) are overwhelmingly *within-run* — they are violations of an
  obligation already ratified and never enforced, not evidence that the cross-run stance
  was wrong. Nothing needed reversing; the gate needed building.
- **Advisory-only drift metric (measure, never refuse)** — rejected: a gate that cannot
  refuse is not a gate, and one bad pass still fragments the graph permanently.
- **Fail immediately on any keying disagreement, no re-ask** — rejected: breaks symmetry
  with the ratified type-name rule and spends a source on a transient model slip.
- **Re-key existing concepts when the Model proposes better keying** — rejected for now:
  it is the only option that lets identity genuinely improve, but it requires
  retraction/supersession, which does not exist anywhere in the component (no retract
  command, no tombstone, no concept supersession). Revisit if that capability lands.
- **Allow the new keying for new concepts and leave existing ones alone** — rejected: it
  produces precisely the dual-scheme fragmentation this work exists to eliminate.
- **A dedicated identity predicate instead of reusing `same-keying?`** — rejected as
  unnecessary: at the gate's seam BOTH sides expose `:uri-keying-fields` (the model-spec
  declares them; the synthesized vocabulary draws them from real reported columns), so
  the predicate's strong normalized field-SET path applies. Its arity fallback only fires
  against landed graph-context types that carry URI samples instead of field names — a
  different call site (type-name canonicalization), not this gate. Note this compares one
  type's two DECLARATIONS; it is not a claim that equal keying implies equal identity —
  ADR-0001 already established that two distinct types may share a key field.

## Consequences

- The Model retains full modelling freedom through the Keying proposal escape hatch;
  the deterministic layer gates and re-asks but **never rewrites the Model-spec** — the
  earlier post-model grain-repair guardrail regressed clean sources and was removed.
- Carry-forward is now buildable: the Model-spec is persisted append-only per
  (ontology, source) with `:current` + `:history`, mirroring the ORSD-spec pattern, and
  concepts carry a pointer to the revision that minted them. This also makes the Declared
  grain recoverable from the store, which it previously was not — the grain markers are
  transport and are stripped before landing.
- A genuinely better keying for an already-landed type cannot be adopted until retraction
  exists. This is a deliberate, recorded cost: correctness of identity outranks
  improvability of identity, because identity errors are unrecoverable.
- Immutability is scoped to a type that HAS landed concepts. It is not a general freeze:
  a new run modelling a source afresh, or any type with nothing landed, stays free.
- Every newly landed concept carries an immutable direct pointer to its **Minting
  revision**. Later occurrence merges or enrichment do not overwrite that pointer;
  each later contribution retains its own evidence and governing revision. A legacy
  concept whose revision cannot be recovered is recorded as unknown, never assigned a
  guessed revision merely to satisfy the shape.
- Carry-forward uses one Model turn, not a second decision Model. The prior revision is
  a sibling input beside the unchanged current goal, profile, vocabulary, graph context,
  retrieval selection, and source evidence. The same turn emits a complete current
  Model-spec plus an exhaustive sibling decision ledger and separate Keying-proposal
  intents. A deterministic reconciliation node validates those artifacts before Extract.
- Decisions are not nested in Model-spec entity declarations: a retired type is absent
  from the complete current spec and therefore needs a sibling ledger, while tombstones
  would contaminate Extract's executable contract. Decisions are also not inferred from
  a diff because identical prior/current declarations cannot distinguish `keep` from
  epistemic `uncertain`.
- Ownership remains deterministic. Tenant, Ontology, run, Source pass, Source, and
  revision identities are resolved from the addressed Source pass and never chosen or
  echoed by the Model. A justified unlanded mismatch routes through the separate Keying
  proposal fact boundary and remains unresolved; a landed re-key is refused before any
  proposal can be treated as permission.
