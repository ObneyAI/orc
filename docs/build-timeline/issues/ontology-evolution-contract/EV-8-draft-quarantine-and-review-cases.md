# EV-8 — Draft quarantine and Review cases

**Type:** AFK  
**Blocked by:** EV-7C  
**Status:** implemented and independently inspected; 136 obligations covered with no latent landing and immutable Review/corrective history read back.

## Parent

[PRD — one durable ontology Evolution workflow](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium) is the behavioral source of truth, especially `DraftQuarantine`, `ReviewCase`, `ReviewHold`, `ReviewCorrection`, the `EvolutionReview` boundaries, both quarantine rules, the review-hold terminal reconciliation, corrective-run rules, systemic malformed policy, and the strengthened no-landing invariants.

## What to build end-to-end

When the canonical Evolution workflow rejects a structurally malformed Concept draft or deterministic identity adjudication remains `requires_review`, persist immutable occurrence-level quarantine evidence and automatically open one stable Review case without landing a latent Concept. If unique malformed Concept drafts exceed the complete settled Source-pass policy—at least 50 evaluated drafts and a strict fraction greater than 0.5—fail the Source pass honestly while retaining every attempt, quarantine and case.

Canonical admission rejects duplicate value-equal Source inputs before creating the run. This keeps every Source pass and later corrective replacement unambiguous without introducing a second occurrence identity for redundant inputs.

An authorized reviewer may place a case-scoped Review hold on a still-running attempt. ORC `:blocked` is terminal mechanics, not a paused frontier: after exact durable correlation, the original Evolution run terminalizes as `partial` or `failed` with `review_required`, while the Review case owns the human waiting state. Approval starts a distinct, causally owned corrective run with an explicit fresh budget. It does not resolve the case until that correction succeeds; failure preserves history and reopens the case, while authorized dismissal closes it without corrective work.

This slice explicitly removes the former fictional “cancel a blocked execution” claim. A terminal ORC blocked attempt has no active work to cancel. Ordinary running attempts and active corrective runs reuse EV-5A cancellation; an open Review case is dismissed or abandoned through its own authorized decision rather than mislabeled as execution cancellation.

## Acceptance criteria

- [x] A malformed or identity-unresolved occurrence receives a server-derived stable Draft identity and immutable Quarantine identity with exact run/pass/attempt/Container/trace/Model-spec-revision provenance, a unique nonnegative authored ordinal, typed reason, payload hash/reference/bounded sample, rule version and timestamp. The exact accepted revision ID is bound into the attributed child trace before execution and survives delayed reconciliation even after a newer byte-identical revision becomes current; incomplete authored maps remain durable with null optional identity inputs rather than fabricated values, and replay at the same attempt/ordinal is a no-op only for identical canonical bytes and rejects payload drift.
- [x] Every new quarantine opens one projected `ReviewCase` linked to that exact quarantine.
- [x] Crossing the settled `N >= 50` and strict `malformed_fraction > 0.5` policy marks the Source pass failed exactly once without deleting evidence; smaller populations remain individually reviewable.
- [x] An authorized hold first records one stable cause, with at most one outstanding requested hold per run/root, then terminalizes only after the exact linked ORC root durably reports the correlated block; competing cases and terminal/natural-completion races never strand or rewrite history.
- [x] The original run ends `terminal/(partial|failed)/review_required`; no test or implementation claims that the terminal blocked tick resumes.
- [x] Every Evolution run has a unique Source-input list: canonical admission rejects duplicate value-equal inputs before any run/pass fact lands, and correction rejects a replacement equal to another retained Source. Approval cannot start corrective work until every requested hold for the original run has reconciled to `confirmed` or `lost_race`; it then owns one distinct same-tenant/same-Ontology corrective run, replaces only the reviewed Source, preserves the accepted goal/Retrieval profile/mandatory stages, records the reviewer and explicit fresh budget, and is replay/concurrency safe even after an unsuccessful correction reopens the case.
- [x] A case resolves only after the exact linked corrective ORC trace is durably terminal and its domain outcome is reconciled as accepted; the same exact evidence reopens unsuccessful work with immutable history, and authorized dismissal is distinct from cancellation.
- [x] Tests prove malformed, unresolved and quarantined occurrences have no Accepted-draft contribution through public operation plus event/projection and linked ORC readback; a legitimate pre-existing Concept with the same canonical URI remains unchanged rather than making quarantine invalid.

## Spec obligations covered

Exactly **136** stable obligations from `allium plan specs/ontology.allium`:

- `surface-actor.EvolutionReview`
- `surface-provides.EvolutionReview`
- `surface-exposure.EvolutionReview`
- `surface-actor.EvolutionReviewExecutionEvidence`
- `surface-provides.EvolutionReviewExecutionEvidence`
- `surface-exposure.EvolutionReviewExecutionEvidence`
- `enum-comparable.TerminationReason`
- `enum-comparable.ReviewStatus`
- `enum-comparable.ReviewHoldStatus`
- `enum-comparable.ReviewCorrectionStatus`
- `enum-comparable.QuarantineReason`
- `entity-fields.OntologyReviewer`
- `entity-fields.ConceptDraft`
- `entity-optional.ConceptDraft.uri`
- `entity-optional.ConceptDraft.entity_type`
- `entity-optional.ConceptDraft.keying_scheme`
- `entity-fields.DraftQuarantine`
- `entity-optional.DraftQuarantine.payload_reference`
- `entity-fields.AcceptedDraftContribution`
- `entity-fields.ReviewCase`
- `entity-optional.ReviewCase.resolution`
- `entity-optional.ReviewCase.decided_by`
- `entity-optional.ReviewCase.resolved_at`
- `entity-relationship.ReviewCase.holds`
- `entity-relationship.ReviewCase.corrections`
- `entity-fields.ReviewHold`
- `entity-optional.ReviewHold.resolved_at`
- `entity-fields.ReviewCorrection`
- `entity-optional.ReviewCorrection.completed_at`
- `config-default.systemic_malformed_fraction_threshold`
- `config-default.systemic_malformed_minimum_drafts`
- `rule-failure.StartCanonicalEvolutionRun.7`
- `rule-success.RequestReviewHoldForRunningEvolution`
- `rule-failure.RequestReviewHoldForRunningEvolution.1`
- `rule-failure.RequestReviewHoldForRunningEvolution.2`
- `rule-failure.RequestReviewHoldForRunningEvolution.3`
- `rule-failure.RequestReviewHoldForRunningEvolution.4`
- `rule-failure.RequestReviewHoldForRunningEvolution.5`
- `rule-failure.RequestReviewHoldForRunningEvolution.6`
- `rule-failure.RequestReviewHoldForRunningEvolution.7`
- `rule-success.TerminalizeEvolutionForConfirmedReviewHold`
- `rule-failure.TerminalizeEvolutionForConfirmedReviewHold.1`
- `rule-failure.TerminalizeEvolutionForConfirmedReviewHold.2`
- `rule-failure.TerminalizeEvolutionForConfirmedReviewHold.3`
- `rule-failure.TerminalizeEvolutionForConfirmedReviewHold.4`
- `rule-failure.TerminalizeEvolutionForConfirmedReviewHold.5`
- `rule-failure.TerminalizeEvolutionForConfirmedReviewHold.6`
- `rule-failure.TerminalizeEvolutionForConfirmedReviewHold.7`
- `rule-success.RejectReviewHoldAfterEvolutionFinished`
- `rule-failure.RejectReviewHoldAfterEvolutionFinished.1`
- `rule-success.RecordReviewHoldLostRace`
- `rule-failure.RecordReviewHoldLostRace.1`
- `rule-failure.RecordReviewHoldLostRace.2`
- `rule-failure.RecordReviewHoldLostRace.3`
- `rule-failure.RecordReviewHoldLostRace.4`
- `rule-failure.RecordReviewHoldLostRace.5`
- `rule-success.ExtractDrafts`
- `rule-failure.ExtractDrafts.1`
- `rule-failure.ExtractDrafts.2`
- `rule-failure.ExtractDrafts.3`
- `rule-failure.ExtractDrafts.4`
- `rule-failure.ExtractDrafts.5`
- `rule-failure.ExtractDrafts.6`
- `rule-failure.ExtractDrafts.7`
- `rule-success.QuarantineMalformedDraft`
- `rule-failure.QuarantineMalformedDraft.1`
- `rule-failure.QuarantineMalformedDraft.2`
- `rule-entity-creation.QuarantineMalformedDraft.1`
- `rule-success.QuarantineIdentityReviewDraft`
- `rule-failure.QuarantineIdentityReviewDraft.1`
- `rule-failure.QuarantineIdentityReviewDraft.2`
- `rule-failure.QuarantineIdentityReviewDraft.3`
- `rule-entity-creation.QuarantineIdentityReviewDraft.1`
- `rule-success.OpenReviewCaseForQuarantinedDraft`
- `rule-failure.OpenReviewCaseForQuarantinedDraft.1`
- `rule-entity-creation.OpenReviewCaseForQuarantinedDraft.1`
- `rule-success.StartAuthorizedCorrectiveEvolution`
- `rule-failure.StartAuthorizedCorrectiveEvolution.1`
- `rule-failure.StartAuthorizedCorrectiveEvolution.2`
- `rule-failure.StartAuthorizedCorrectiveEvolution.3`
- `rule-failure.StartAuthorizedCorrectiveEvolution.4`
- `rule-failure.StartAuthorizedCorrectiveEvolution.5`
- `rule-failure.StartAuthorizedCorrectiveEvolution.6`
- `rule-failure.StartAuthorizedCorrectiveEvolution.7`
- `rule-failure.StartAuthorizedCorrectiveEvolution.8`
- `rule-failure.StartAuthorizedCorrectiveEvolution.9`
- `rule-failure.StartAuthorizedCorrectiveEvolution.10`
- `rule-failure.StartAuthorizedCorrectiveEvolution.11`
- `rule-failure.StartAuthorizedCorrectiveEvolution.12`
- `rule-failure.StartAuthorizedCorrectiveEvolution.13`
- `rule-entity-creation.StartAuthorizedCorrectiveEvolution.1`
- `rule-success.ResolveReviewCaseAfterAcceptedCorrection`
- `rule-failure.ResolveReviewCaseAfterAcceptedCorrection.1`
- `rule-failure.ResolveReviewCaseAfterAcceptedCorrection.2`
- `rule-failure.ResolveReviewCaseAfterAcceptedCorrection.3`
- `rule-failure.ResolveReviewCaseAfterAcceptedCorrection.4`
- `rule-failure.ResolveReviewCaseAfterAcceptedCorrection.5`
- `rule-failure.ResolveReviewCaseAfterAcceptedCorrection.6`
- `rule-failure.ResolveReviewCaseAfterAcceptedCorrection.7`
- `rule-failure.ResolveReviewCaseAfterAcceptedCorrection.8`
- `rule-success.ReopenReviewCaseAfterUnsuccessfulCorrection`
- `rule-failure.ReopenReviewCaseAfterUnsuccessfulCorrection.1`
- `rule-failure.ReopenReviewCaseAfterUnsuccessfulCorrection.2`
- `rule-failure.ReopenReviewCaseAfterUnsuccessfulCorrection.3`
- `rule-failure.ReopenReviewCaseAfterUnsuccessfulCorrection.4`
- `rule-failure.ReopenReviewCaseAfterUnsuccessfulCorrection.5`
- `rule-failure.ReopenReviewCaseAfterUnsuccessfulCorrection.6`
- `rule-failure.ReopenReviewCaseAfterUnsuccessfulCorrection.7`
- `rule-failure.ReopenReviewCaseAfterUnsuccessfulCorrection.8`
- `rule-success.DismissOpenReviewCase`
- `rule-failure.DismissOpenReviewCase.1`
- `rule-failure.DismissOpenReviewCase.2`
- `rule-success.FailSourceOnSystemicMalformedFraction`
- `rule-failure.FailSourceOnSystemicMalformedFraction.1`
- `rule-failure.FailSourceOnSystemicMalformedFraction.2`
- `rule-failure.FailSourceOnSystemicMalformedFraction.3`
- `rule-failure.MintResolvedConceptWithRevision.4`
- `rule-failure.MintResolvedConceptWithRevision.5`
- `rule-failure.MintResolvedConceptWithRevision.6`
- `rule-failure.MintResolvedConceptWithRevision.7`
- `rule-failure.MintResolvedConceptWithRevision.8`
- `rule-failure.MintResolvedConceptWithRevision.9`
- `rule-failure.MintResolvedConceptWithRevision.10`
- `rule-entity-creation.MintResolvedConceptWithRevision.1`
- `invariant.NoUnverifiedLandingLifecycle`
- `invariant.DraftQuarantineAndContributionIdentitiesAreReplayStable`
- `invariant.DraftOrdinalsAreUniqueWithinAttempts`
- `invariant.WellFormedConceptDraftsHaveIdentityInputs`
- `invariant.QuarantineEvidenceStaysInAttributedScope`
- `invariant.DraftRevisionMatchesAttributedExecution`
- `invariant.ReviewWaitingOwnsNoResumableExecution`
- `invariant.OneOutstandingReviewHoldPerRun`
- `invariant.BlockedEvolutionRequiresResumableFrontier`
- `invariant.CorrectiveRunsNeverRewriteOriginalHistory`
- `invariant.EvolverRunSourcesAreUnique`
- `invariant.ResolvedReviewRequiresAcceptedCorrection`
## Public implementation binding

The public Clojure boundary is deliberate rather than left for generated tests to invent:

- `get-concept-drafts`, `get-draft-quarantines`, `get-accepted-draft-contributions`, `get-review-cases`, `get-review-holds`, and `get-review-corrections` each take `[ctx run-id]`, remain tenant scoped, and return vectors of the corresponding projected records. Holds and corrections retain their stable Review-case and run links rather than relying on nesting alone.
- `request-review-hold!` takes `[ctx {:keys [review-case-id reason]}]`.
- `approve-review-correction!` takes `[ctx {:keys [review-case-id approval-id corrected-source fresh-budget]}]`.
- `dismiss-review-case!` takes `[ctx {:keys [review-case-id reason]}]`.
- `reconcile-attributed-concept-drafts!` takes `[ctx {:keys [attempt-id]}]`. The caller supplies only the stable attributed attempt identity. Before extraction begins, the accepted Model-spec producer binds both the exact specification and its exact persisted `:model-spec-revision-id` into the attributed child trace. The command derives run, Source pass, Container, child trace, that governing revision, the exact terminal `:concept-drafts` value, zero-based ordinals, canonical payload hashes, structural verdicts and revision-owned identity fields. It resolves the revision by ID and requires the same tenant, Ontology, Source and exact specification body; it never rereads mutable current state or chooses a byte-equal successor. A deterministic command identity derived from `attempt-id` makes processor replay idempotent; identical replay is a no-op and a different canonical payload at an existing `(attempt-id, authored-ordinal)` conflicts without mutation.
- `ctx` may inject `:ontology/attributed-concept-drafts-fn`; it is invoked with exactly `{:tenant-id ... :attempt-id ... :execution-trace-id ...}` and returns the authoritative authored vector. Its default reads the exact immutable ORC tick blackboard/value-log. Production callers never submit drafts or hashes. Tests override it only for the otherwise unreachable corrupted-evidence guard where the same immutable coordinate appears to change; ordinary replay tests redeliver the real attempt event and use the real resolver.
- EV-8 adds `orc/canonical-content-hash [value]` to the public ORC component interface by exporting the existing semantic helper in `core/value_storage.clj`. Draft identity and `payload-hash` use that exact SHA-256 contract: recursively tagged Clojure values, map insertion order and set iteration order ignored, sequential order retained. This semantic hash is deliberately distinct from a value reference's `:content-hash`, which protects the exact raw persisted Nippy blob. Tests prove equal maps with different insertion order produce the same semantic hash, changed canonical content produces a different hash, and equal logical values recovered from event-store or file-store value storage produce the same semantic payload hash. Draft identity remains occurrence-scoped by the exact attributed attempt and authored ordinal: distinct attempts retain distinct Draft identities even for equal payloads, while replay of the same occurrence retains its one Draft identity within either storage mode.
- Review commands derive `reviewer-id` from `ctx`; callers cannot supply it in command params. They deny by default unless `ctx` contains `:tenant-id`, `:reviewer-id`, and an injected `:ontology-review-authorized?` capability. The capability is invoked once with exactly `{:tenant-id ... :reviewer-id ... :ontology-id ... :review-case-id ... :action ...}`; `:action` is respectively `:ontology/request-review-hold`, `:ontology/approve-review-correction`, or `:ontology/dismiss-review-case`. Tests inject that capability; library consumers provide the real authorization integration.
- Runtime stable identities use UUID values while Allium's `String` identity fields remain the established serialized identity representation. Public projections use kebab-case keys corresponding one-for-one to the tended entity fields and relationships; run/pass/attempt/trace links are stable IDs, not embedded mutable records.
- The attributed terminal child's schema-valid `:concept-drafts` vector is the authored transport boundary; its intentionally open child schema may carry an incomplete map. Its zero-based vector index is `authored-ordinal`; `:uri` and nonblank `:entity-type` are authored, and EV-8's deterministic well-formedness evaluation classifies absent/invalid required values as malformed rather than treating schema admission as acceptance. Kind, Identity keying and Declared grain come from the accepted Model-spec declaration rather than caller-authored draft keys; an absent or non-observation declaration yields Concept kind `entity`, while only an accepted observation declaration yields `observation`.
- A well-formed identity-review tracer uses the real deterministic identity resolver and its zero-LLM-budget cascade. The existing `src-a/hasAuthor` versus `src-b/hasWriter` ambiguity is the canonical fixture: it reaches T9 and produces `requires_review` with no judge. No injected verdict or caller-authored review flag is part of the EV-8 contract.
- `review-hold-checkpoint` is the reusable public code-node executor with signature `[{:keys [inputs] :as ctx}]`; it reads only `:evolution-run-id` from `inputs`, resolves the exact outstanding requested hold through tenant-scoped projections, and either returns ordinary success or calls `orc/block!` with exactly `{:kind :ontology-review-hold :run-id ... :review-case-id ... :hold-id ...}`. Canonical Evolution places this deterministic checkpoint after work that can open a case and before subsequent stage/delegate boundaries. `request-review-hold!` records intent only; it never appends ORC completion or relabels cancellation. Tests may place an injected latch/barrier in an ordinary fixture node immediately before the checkpoint to prove a landed hold is observed and blocks, or immediately after the checkpoint to prove an accepted hold can lose to natural completion after the checkpoint already passed. Each latch controls scheduling only, returns an ordinary declared write, and is never read by production checkpoint, authorization, or review logic.

## Prototype decision and cadence

A focused prototype and independent rerun falsified same-tick human resume: immediate `:running` re-ticks exhausted the safety cap, process-local waiting duplicated completion under recovery, a separate durable signal could not replace immutable seeded input, and public `block!` terminalized the root with no resumable frontier. A read-only alternatives audit then compared a new ORC wait primitive, successor ticks inside one run, and distinct corrective runs. This slice deliberately preserves the inspected one-run/one-trace contract and uses a Review case plus distinct corrective run. A genuine multi-tick Evolution aggregate or durable ORC wait remains a separate architecture feature.

## Handoff dependency and dispatch gate

Do not finalize this slice's handoff until the tended 136-obligation contract and the exact-revision propagation repair pass fresh independent inspection. The orchestrator then writes the implementation brief from EV-7C's real attribution/failure APIs, EV-5A's active-run cancellation API, ORC's real terminal-block evidence, and the accepted revision-recording result/trace binding. The brief must contain a read-first list, exact change, one-test-at-a-time TDD cycles, do-not-touch list, live-QA plan, these disciplines verbatim, and the dependency rule.

## TDD and `/inspect-orc` stage gate

Drive one behavior at a time through public commands: stable attributed draft, accepted occurrence attribution, malformed quarantine, unresolved-identity quarantine, same-URI pre-existing Concept preservation, automatic Review case, systemic Source failure, hold request, correlated review terminal, natural-completion lost race, dismissal, corrective start, unsuccessful correction reopening, accepted correction resolution, and anti-contribution guard. RED → minimum GREEN → refactor for each. After dispatched implementation, `/inspect-orc` rereads events/projections and linked traces, attacks duplicate/cross-scope evidence, hold/completion/cancellation races, multiple cases, correction failure and replay, and every route that might mutate or contribute quarantined evidence.

## Do NOT touch

- Do not edit `specs/*.allium`; ambiguity or mismatch returns to the grill/tend loop.
- Do not restore Landing gate or an Unverified-draft lifecycle.
- Do not mutate or promote a quarantined Draft into a Concept.
- Do not add same-tick resume, an in-memory human wait, or a successor tick inside the original run.
- Do not reuse the original Evolution run as its own corrective run or silently copy its spent budget.
- Do not change identity semantics, budgets, CQ intervention, retrieval/SHACL, RDF export, or legacy builders in this slice.

## Report back

- Report the exact tests and live/public probes run, including proof that the expected suites actually ran.
- Include the line `136 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Report every generated mock, stub, TODO, skeleton, skip, or infrastructure gap.
- Classify every divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Include quarantine/Review/hold/correction projections, terminal blocked-execution correlation, fresh corrective-run linkage, and proof that no latent Concept landed.
- Include this coverage-ledger line for the orchestrator to apply when verified: `EV-8 — Draft quarantine and Review cases: <implemented/partial/blocked>; 136 obligations, M covered, K uncovered; no latent landing + immutable review/corrective history read back <yes/no>.`
- Report mis-steps and anything not independently verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify both projections and returned values; preserve generated tests; do not commit, stage, or deploy unless asked.
