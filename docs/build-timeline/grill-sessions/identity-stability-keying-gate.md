# Grill — identity stability: is a landed keying scheme binding?

> Branch: the identity cluster (W1 / W2 / W12 → Q1 / Q9 → F5), ranked first on the
> consolidated agenda. HEAD `287b4acf`. LOCAL — never staged.
> Input dossier: `../issues/pipeline-map/STATE-OF-THE-SYSTEM.md`.

## Spec impact

Touches `specs/ontology.allium`'s decision layer (distilled in the same session):
entities `SourcePass`, `ConceptDraft`, `ModelSpecRevision`; values
`IdentityKeyingScheme`, `DeclaredGrain`, `ModelSpec`, `KeyingProposal`; rules
`BindKeyingToVocabulary`, `AcceptModelSpec`, `RefuseRekeyOfLandedType`,
`RecordModelSpecRevision`, `CarryForwardPriorModelSpec`; invariants
`OneKeyingSchemePerEntityTypeInARun`, `LandedKeyingSchemesAreImmutable`,
`ObservationsCarryTheirDeclaredGrain`.

## The reframe that made this cheap

The grill opened expecting to ask whether to **reverse** component-ADR-0001,
which has been quoted as "cross-run structural reproducibility is NOT required."
Reading the ADR itself changed the question. It also says:

> "…within-run consistency is what is enforced."

> "Run-to-run convergence, if wanted, comes later as evolution: persist
> discovered vocabularies keyed by (goal, source-shape) and retrieve them as
> priors for synthesis — **learned stability, not a cage**."

And, on identity:

> "same-keying-different-name → surfaced `:requires-review`, never auto-merged —
> **two distinct types can share a key field**."

Three consequences:

1. **Our measured failures are overwhelmingly WITHIN-run.** Run-1's Model-spec
   keyed institution `[UNITID]` while its own constraining vocabulary said
   `[institution_id]`; the pass-1/pass-2 split minted `educationalprogram:`
   (16,701) alongside `educational-program:` (2,848) inside ONE run. Under
   ADR-0001 these are **violations of an already-ratified obligation that was
   never enforced** — not evidence the cross-run stance was wrong.
2. **Carry-forward was already sanctioned** by the ADR's own consequences, as
   priors rather than a cage. Nothing to overturn.
3. Sameness of keying is explicitly NOT proof of sameness of identity.

**Settled: no reversal.** Enforce what ADR-0001 already says (the gate), and add
the priors it already anticipated (Carry-forward). The new ADR records the
**gate design**, not a policy change.

## Questions settled

### Q1 — scope of the identity decision
**Enforce the existing ADR + add priors.** Within-run keying/grain consistency is
already ratified and simply unenforced — a bug, fixed by the gate. Cross-run stays
non-binding, gaining Carry-forward.

### W12 — does the gate need its own identity predicate?
**Answered by the code, not by the user.** `same-keying?` is the correct gate
predicate. At the gate seam BOTH sides expose `:uri-keying-fields` — the Model-spec
declares them, and the synthesized vocabulary draws them "from REAL reported
columns" — so the predicate's strong normalized field-SET path applies. Its ARITY
fallback only fires when one side carries URI *samples* instead of field names,
which happens against landed graph-context types in `canonicalize-entity-types` —
a different call site, not this gate. W12's alarm does not apply here.

Note this compares one type's TWO DECLARATIONS. It is not a claim that equal
keying implies equal identity; ADR-0001 already settled that it does not.

### F5 — what the gate does on disagreement
**Mirror ADR-0001's type-name rule exactly.** Match the vocabulary's keying
verbatim OR emit an explicit **Keying proposal** (justified, recorded, surfaced,
never silently accepted). Unjustified disagreement earns ONE re-ask, then honest
source failure. Invents no new mechanism, preserves T3 (gate + re-ask, the
deterministic layer never rewrites the Model-spec).

### W11 / Q9 — what lands in the store
Established first: **nothing decision-level is persisted at all.** The Model-spec
is absent from commands, read models and queries; so is the synthesized
vocabulary. Carry-forward had no source to read — this, not the per-concept grain,
is the real prerequisite.

**Settled: persist the Model-spec append-only per (ontology, source) with
`:current` + `:history`, and stamp landed concepts with the minting revision.**
Reuses two precedents rather than inventing: `record-ontology-spec` (append-only,
current + history) and `record-container-shape` ("append-only side-channel —
changes no decision", defensive caps with honest truncation surfacing). Grain and
keying both become recoverable; forensics answer "which Declared grain minted
this concept?" by reading, never by replay.

Rejected: stamping the full Declared grain on every concept — leaves keying
unpersisted, so Carry-forward stays blocked, and adds payload to ~18k
Observations.

### The re-key edge case
Stress-tested concretely: pass 1 lands 16,701 concepts keyed
`[UNITID program_id]`; pass 2's Model, offered the prior, proposes `[program_id]`.

**Settled: a landed Identity keying scheme is IMMUTABLE for the life of the
graph.** Keep/update/retire stays fully open for types with NO landed concepts; a
re-key of a type that already minted URIs is refused. Migrating existing concepts
would need retraction/supersession, which does not exist anywhere in the
component — its absence is *why* immutability was chosen, not an oversight.
Allowing the new scheme for new concepts only would reproduce exactly the
dual-scheme fragmentation this arc exists to eliminate.

Recorded cost: a genuinely better keying for an already-landed type cannot be
adopted until retraction exists. Correctness of identity outranks improvability
of identity, because identity errors are unrecoverable.

## Glossary collision found and resolved

Two different artifacts were both being called "spec": the **ORSD spec** (the
ontology's requirements contract — purpose, scope, competency questions,
persisted by `record-ontology-spec`) and the **Model-spec** (one source's entity
types, Identity keying schemes, Declared grains, linking keys). `CONTEXT.md` used
"model-spec" inside its Declared-grain entry without defining it, and never
mentioned ORSD.

## Artifacts of this session

- **CONTEXT.md terms:** Model-spec, ORSD spec, Vocabulary proposal, Keying
  proposal, Carry-forward — plus Identity keying scheme extended with ADR-0001's
  own point that two different entity-types may legitimately share a keying
  scheme, so sameness of keying is never on its own proof of sameness of identity.
- **ADR:** `components/ontology/docs/adr/0002-identity-keying-is-gated-and-landed-keying-is-immutable.md`
  (extends ADR-0001; does not supersede it).
- **Spec delta:** `+KeyingProposal`, `+ModelSpecRevision`,
  `+RecordModelSpecRevision`, `+CarryForwardPriorModelSpec`,
  `+AbstainRatherThanMintOnUncertainty`, `+RefuseRekeyOfLandedType`,
  `+RecordKeyingProposal`, `+FailSourceOnUnresolvedKeyingDisagreement`,
  `+invariant LandedKeyingSchemesAreImmutable`, `+SourcePass.keying_proposals`.
  Three open questions retired (keying gate unwired; keying binding across
  passes/runs; Declared grain not persisted). **24 obligations** now bind the
  decision.
- **check / analyse verdict:** **0 errors** on both, judged by counting
  `"severity": "error"`; warnings back to the pre-existing 5-warning baseline;
  0 blocking structural findings (deadlock / invariant_risk / missing_producer /
  dead_transition).

## Open questions NOT in this arc (remain declared in the spec)

1. Does `Resolve-identity-then-commit` discharge the **Landing gate**'s
   obligation by construction? If yes, retire Landing gate and Unverified draft
   from `CONTEXT.md` along with the unreachable status.
2. Should graph fragmentation join the exit criterion?
3. Is the hand-rolled extraction fan-out a domain obligation or implementation?
