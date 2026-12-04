# E13 parity rules: replay mode and live mode

For the implementers of slices 27, 28 and 33. The harness is `components/ontology-service/test/ai/obney/orc/ontology/learning_replay_parity_test.clj`. The oracle it checks is the seven frozen scenarios under `components/ontology-service/test/ai/obney/orc/ontology/fixtures/separation_oracle/`, folded by `separation_oracle_fold.clj`. The invariants it guards are `LivingDescriptionIsDerived`, `WholesaleTargetsKeepTheirBodies`, `DescriptionClaimsAreLinkedNodes` and `ClaimIdentityIsKnownBeforeCommit`.

## The two seams

The harness resolves both at run time. While either is missing, each parity test fails with an assertion that names it.

- `ai.obney.orc.ontology.interface/learning-replay!` `[ctx events]`
  - Writes the state an ordered learning event log implies into ctx's learning ontology: targets, claims (live and retired) and derived descriptions.
  - Events may use legacy or current names (D10).
  - Claims migrated from history keep their recorded identity.
  - It appends no ORC decision events.
  - Replaying the same log twice changes nothing.
- `ai.obney.orc.ontology.interface/learning-description` `[ctx granularity target-id]`
  - Reads from the learning ontology only. It returns `{:current :claims :retired-claims :updated-at}`, shaped as the frozen fold's value.
  - A wholesale target returns `{:current}` and no claim fields.

## Replay mode (asserted by this harness)

For every `[granularity target-id]` in a scenario's frozen `:descriptions`, the harness compares these fields of `learning-description` with the frozen value:

| Field | Rule |
|---|---|
| `:current` | Value equality of the body, reported per body key. Strings are compared exactly, because R-Inject parses the body's sections. The body includes `:version`, `:consolidated-from-event-count`, `:summary` and the carried graph keys. |
| `:claims` | Every field of every claim, in the fold's order. |
| `:retired-claims` | Every field of every retirement record (`:claim`, `:reason`, `:retired-at`), in the fold's order. |
| `:updated-at` | Exact value. |

Further rules:

- Claims keep their legacy identifiers (`"<event-id>#<index>"`) and the timestamps their events carried (`:recorded-at`). Replay never reads a clock.
- A field present on one side and absent on the other is a difference. A key that the fold never sets must not appear, and a key that it sets, even with a `nil` value, must appear. A wholesale target must return no `:claims`, `:retired-claims` or `:updated-at`.
- A count difference, a reordering with the same members, and each missing or extra claim are reported separately from field differences. Every claim difference names the claim by position and identifier.
- Replaying the same log twice must leave every compared description equal and must append no graph events.
- Nothing is compared with a tolerance. Do not weaken a comparison to make a parity test pass. Fix the implementation or raise a finding.

### Excluded from replay parity

- `:history` and `:claim-set-version`. They come from ORC's decision events, which stay ORC read models (D2). The oracle self-check (`separation_oracle_test.clj`) and the D10 alias tests already guard them.
- `:claim-guard`. It is an ORC host guard and not part of the learning ontology. The oracle self-check guards it.

## Live mode (asserted in slice 27)

Slice 27 runs the same comparison against a target that real commands wrote, using the rules above with these changes:

- A new claim carries an identifier derived before commit (`ClaimIdentityIsKnownBeforeCommit`), so the legacy `<event-id>#<index>` form does not apply to it. Claims are matched to the frozen ones by position within their decision, and the compared `:claim-id` is the derived one. Claims migrated from history keep their recorded identity, and a later delta may name either form.
- Timestamps are compared by order, not by value, because a live write takes its time from a different clock than the frozen log.
- History and the claim-set version are compared through ORC's decision events.

## Carried keys: where each fold field lives

The claim fold is `add-claim`, `reinforce-claim`, `edit-claim`, `contradict-claim` and `retire-claim` in `logic.clj`. Per D2, a claim is a node, evidence stays as attributes, and the kind is the relationship to the target. These mappings follow D2 and the learning ontology schema (`learning_ontology.clj`). Every question marked **FINDING** has no one-to-one mapping in today's design, and the slice that hits it must decide it. This document does not invent a mapping.

| Fold field | Mapping | Notes |
|---|---|---|
| `:claim-id` | The claim node's identity. | FINDING 1. |
| `:kind` | The relationship from target to claim: `hasCapability`, `hasStrength`, `hasWeakness`, `hasGuard` or `hasRepresentativeUse`. | A kind change replaces one relationship with the other in one commit (`:edit` rewords and may change kind). |
| `:content` | Claim attribute. | |
| `:support` | Claim attribute. | Starts at the initial support, then rises and falls. |
| `:status` | Claim attribute, `:candidate` or `:validated`. | FINDING 2. |
| `:evidence-basis` | Write-once claim attribute. | FINDING 3. |
| `:recommendation`, `:context-guard` | Claim attributes. | Both may be `nil`. An `:edit` that does not supply one keeps the earlier value. |
| `:supporting-episodes`, `:contradicting-episodes` | Claim attributes holding lists of episode references (D2: no `supportedBy` or `contradictedBy` edges). | FINDING 4. |
| `:legacy-provenance` | Claim attribute, a boolean. | |
| `:created-at`, `:updated-at` | Claim attributes. | FINDING 5. |
| `:verdict-corroborations` | Claim attribute. | FINDING 6. |
| Retirement record `:reason`, `:retired-at` | Attributes of the retired claim node. | FINDING 2 and 7. |
| Retirement record `:claim` | The claim node's own attributes at retirement. | FINDING 2. |
| Target `:current` | Derived field on the target (D2: `assemble-body` over live claims). | FINDING 8. |
| Target `:updated-at` | Attribute on the target. | Set only by a claim decision. A wholesale body write does not set it. |

### Findings

1. **Identity form.** Today's identifier is the string `"<event-id>#<index>"`, which the read must return as `:claim-id`. The schema test uses a concept URI of the form `claim:<id>`. Which of the URI or an attribute carries the string is not yet decided. New claims get a UUIDv5 derived from target, request identifier and delta index (D2 refinement), so the node must carry both forms for a later delta to name either.
2. **Retired status.** D2 says retired claims stay as nodes with status `:retired`. The frozen retirement record keeps the claim as it stood, so its `:claim :status` is `:candidate` or `:validated`, never `:retired`. One attribute cannot hold both. The retired marker needs its own attribute (or the status at retirement needs one), and the read must rebuild the frozen shape from them. The retirement also changes the claim before it retires: it adds the retiring delta's episodes to `:contradicting-episodes` and sets `:updated-at`. This is a spec question (is the retired marker a status or a separate fact) and is classified as an intentional gap to resolve in slice 27.
3. **Absent basis.** `:evidence-basis` is `nil` when a delta declared nothing, and the fold stores `nil` verbatim, so the read must return the key with a `nil` value. A write-once attribute must treat "set to nil at creation" as set, and the lib must keep `nil` distinct from absent.
4. **Episode lists.** The lists are ordered, may hold duplicates, and `post_guard_episode_count` removes `nil` entries, so they can contain `nil`. The attribute must keep order, duplicates and `nil`s, or the frozen values will not reproduce. This depends on how the lib stores a list attribute.
5. **Timestamps.** The fold stores `:recorded-at` as the string the command wrote (for example `"2026-11-27T18:44:45.779515-06:00"`, with its offset). The read must return the same string. If the lib normalises timestamp attributes, the offset and the sub-second digits would change and every replay comparison would fail.
6. **Verdict corroborations.** The key is absent until the first `:campaign-verdict` support delta, then counts up. It is never `0` on a claim that has not been corroborated. The read must omit the key when the claim was never corroborated. Scenario d covers this.
7. **Order.** The fold keeps `:claims` in creation order (support changes do not move a claim) and `:retired-claims` in retirement order. A graph query returns neither in a defined order. Each claim and each retirement needs an ordering attribute (for example a position in the replayed log), or the read cannot reproduce the fold's order.
8. **Derived body.** `:current` is not a function of the live claims alone.
   - `:version` is incremented once per claim decision, including a decision whose deltas were all no-ops, so it cannot be recounted from claims.
   - `:consolidated-from-event-count` comes from the decision event.
   - The carried keys (`:parent-tree-id`, `:scope`, `:composes-into`, `:parent-behavior`, `:behavioral-subtree-ids`) come from the previous body, which may be a wholesale body written earlier.
   - A whole body written to a claim-backed target replaces `:current` and leaves the claims in place (`LivingDescriptionIsDerived`).

   The target must therefore store the derived body itself (D2 already says so), and replay must write the body each claim decision derived, in event order.

### How slice 27a settled the findings

1. **Identity.** A claim node's URI is `claim:<claim-id>`, the identifier exactly as recorded. The same string is kept in the `:claim-id` attribute.
2. **Retired status.** A retired claim keeps its pre-retirement `:status`, so behaviour is preserved. It adds `:retired? true`, the retirement record's own fields as `:retirement`, and `:retirement-position`. It keeps its single target relationship under its last kind.
3. **Absent basis.** A nil evidence basis is stored verbatim.
   - The library treats nil as no value, so its write-once rule lets nil become a value. That is the library's general rule.
   - ORC's stricter rule (a basis declared nil at creation never changes) is enforced in ORC's own difference computation, which refuses any change to `:evidence-basis`.
4. **Episode lists.** Stored verbatim. Order, duplicates and nils survive a write and a read on the in-memory and SQLite stores, the latter checked by reopening the store.
5. **Timestamps.** Stored verbatim as the recorded strings.
6. **Verdict corroborations.** Stored only when the fold has them.
7. **Order.** `:position` holds the creation order within the target, and `:retirement-position` the retirement order.
8. **Derived body.** The target stores the fold's `:current` verbatim in `:living-description`. `:claim-backed? true` marks a claim-backed target, and `:description-updated-at` holds the fold's `:updated-at` when present.

**Replay is idempotent by resuming.** For each target it finds the last fold step whose value it already holds and applies only the steps after it, so a second or interrupted replay never writes an earlier state back.

## The legacy baseline

`components/ontology-service/test/cc22b_legacy_baseline.edn` is not a claim set. It holds 86 rows of `{:granularity :target-id :body :expected-signature}`. Each `:body` is a legacy wholesale description body (node-type, tree-fingerprint, tree-class and node-instance targets) folded from a production event dump. Each `:expected-signature` is the byte-exact output of the pre-CC-22b parent-inference signature function for that body. It pins a different function, not an assembled body, so there is no `assemble-body` output in it to compare with.

The harness covers it in two tests:

- `the-legacy-baseline-has-the-shape-the-harness-relies-on` (green today) guards what this document says the fixture holds.
- `the-legacy-baseline-bodies-keep-their-bodies-through-replay` replays one wholesale description event per row and compares `learning-description` with today's fold of the same events. This is the `WholesaleTargetsKeepTheirBodies` check on production-shaped bodies, including the nested principle entries that R-Inject parses.

The `cc22b_claimset_*.edn` fixtures are real claim sets (the `:claims` of a target) without an expected assembled body. A direct `assemble-body` check through the learning ontology could be built from them, with `assemble-body` itself (private in `logic.clj`) as the expected side. That check needs a seam that assembles from claims already in the ontology, which slice 28 introduces. It is proposed for slice 28, not built here.
