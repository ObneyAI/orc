# EV-8 Draft quarantine and Review cases — distillation dossier / grill input

## Scope

This dossier covers only malformed or unresolved Concept drafts produced inside one caller-selected, goal-scoped
Evolution run for its target Ontology: immutable Draft quarantine evidence, Review-case lifecycle, Source-pass
systemic-malformation policy, authorized Review holds, terminal review-required reconciliation, and linked corrective
work. It excludes
behavior-memory, R-inject, harvesting, behavior minting, self-learning, CQ intervention, retrieval/SHACL, RDF export,
and legacy builder behavior except where classified as implementation foundation.

## Verified mechanism (code-mapped)

- `run-evolution!` creates or joins one tenant-scoped Evolution record, runs the published canonical workflow under
  one deterministic root tick, and links the run to that durable execution.
- EV-7 now records the accepted selected Container keys and server-derives each terminal child attempt from the real
  child tick, blackboard/value log, exact failed node, linked root, Source pass, and Container key. This is the correct
  producer boundary from which EV-8 can inspect authored `:concept-drafts`; callers must not author quarantine facts.
- Evolution readback already projects run lifecycle, Source passes, attempts, Execution failures, optional
  degradations, cancellation causes, and immutable Terminal accounts. Grain command/event/CAS patterns provide the
  necessary tenant scoping and replay identity foundation.
- EV-5A cancellation is cause-shaped for active `:running` work: it records caller intent, asks the linked ORC tick to
  cancel, reads durable ORC cancellation evidence, then writes the first immutable Terminal account. A terminal ORC
  blocked result has no active work to cancel; EV-8 reconciles it as review-required instead of widening cancellation.
- The older `rlm_discovery` landing path structurally partitions malformed Concept drafts, excludes them from landing,
  records counts plus at most three 500-character samples in aggregate provenance, and fails loudly when malformed
  Concept drafts exceed both a strict majority and a minimum population of 50. Its focused tests prove no malformed
  Concept lands through that legacy path.

## Missing canonical behavior

- No canonical command, event schema, processor, read model, query, or public operation records a Draft quarantine or
  Review case. No producer emits `EvolutionReviewRequired`, `EvolutionReviewResolved`, `WellFormednessEvaluated`, or
  `ReviewCaseCorrectionApproved` as durable goal-scoped facts.
- No stable draft, quarantine, Review-case, blocking-cause, or corrective-work identity exists. Creation rules have no
  uniqueness or replay guards.
- The canonical attempt projection retains the authored draft count, but not the per-draft ordinal, canonical payload,
  payload hash/reference, Model-spec revision, or row/provenance evidence needed for a forensic quarantine.
- Evolution lifecycle has a specified `blocked` value but no event or projection transition produces it, and current
  ORC blocked roots are terminal. There is no durable human-wait/resume frontier in the canonical root; Review-case
  waiting must therefore remain separate from execution lifecycle.
- Source-pass projection can represent `outcome :failed`, but the canonical path has no pass-wide settled-draft
  population or systemic-malformation producer. The legacy exception is not a Grain Source-pass fact.
- Correction neither creates nor owns new work. The current spec merely accepts an arbitrary already-existing run ID.

## Spec impact

The EV-8 product direction is ratified: rejected work never becomes a latent Concept; quarantine is immutable
evidence; Review owns remediation; one Evolution run remains one immutable ORC attempt; and correction creates a
causally linked new run with explicit fresh authority and budget.

Live verification:

- `allium plan specs/ontology.allium`: 737 obligations, 737 unique after tend.
- EV-8 issue ledger: exactly 134 IDs, all present in the plan.
- EV-14 integration ledger: exact ordered plan match (independently audited).
- ontology `check` and `analyse`: 86 diagnostics = 81 information + 5 warnings, zero errors/findings.
- all-spec baseline: 160 diagnostics = 127 information + 33 warnings, zero errors/findings.

Current canonical coverage is `134 obligations, 0 covered, 134 uncovered`. Legacy malformed filtering is classified as
foundation, not coverage of durable EV-8 facts. Zero Allium findings does not establish semantic completeness here.

The pre-tend spec had these blocking defects, now resolved by the ratified contract:

1. `DraftQuarantine` contains only `draft`, `reason`, and time, while ADR-0006 requires stable rejected-draft identity,
   source/pass/container/row provenance, governing Model-spec revision, trace, and bounded payload evidence.
2. `ConceptDraft` and `ReviewCase` have no stable identities. Quarantine and Review-case creation can duplicate on
   replay, and a mutable/reference-shaped draft cannot serve as a forensic snapshot.
3. `NoUnverifiedLandingLifecycle` only forbids landing when `identity_resolved = false`. A malformed but
   identity-resolved, quarantined draft may still satisfy `MintResolvedConceptWithRevision`, which lacks a
   `well_formed = true` or `not quarantined` guard.
4. `malformed_fraction(pass)` has no defined settled population, denominator, deduplication, minimum sample, or
   Concept-versus-relationship scope. The legacy implementation's minimum population of 50 is currently unmodeled.
5. Blocking and resuming were not correlated to a Review case or durable cause, had no authorization model, and did
   not say whether every quarantine blocks.
6. Same-tick resume had no linked, nonterminal, actually resumable trace. The prototype falsified that design and the
   tended contract now terminalizes the attempt while the Review case owns waiting.
7. A corrective run need only differ from the original. It may otherwise be foreign, terminal, cross-Ontology, or
   unrelated, and the rule does not start or causally own corrective work.
8. The old issue required blocked cancellation even though a terminal ORC blocked attempt has no active work.
9. `ReviewStatus.dismissed` is declared and ADR-0006 permits dismissal, but no rule witnesses it.
10. The issue says malformed **or unresolved** drafts are quarantined, while `QuarantineMalformedDraft` covers only
    `well_formed = false`; the unresolved/`requires_review` route is unspecified.

## Harness and architecture traps

- Do not use the legacy `compile-discovery-source!` result map as proof of canonical quarantine. It has no run/pass/
  attempt identity and no durable Review-case projection.
- Derive draft evidence from immutable child start/value-write/terminal evidence and the accepted Model-spec context;
  never accept outcome, provenance, payload, reason, or timestamps from a caller or Model-authored review command.
- Attempt and trace projections settle asynchronously. Immediate policy must read authoritative tenant-scoped event
  history; public assertions should settle projections before readback.
- A normal ORC `:running` root re-tick is synchronous control flow, not automatically a human-duration pause. Do not
  fake resume by launching the same terminal tick again or by writing a domain-only `running` projection.
- Running corrective work may reuse EV-5A cancellation. A terminal review-held attempt and an open Review case are not
  cancellation targets, and dismissal must never manufacture caller-cancellation evidence.
- Quarantine payloads may be large or sensitive. Persist a stable hash/reference plus explicitly bounded evidence,
  not an unbounded copied blackboard.
- Systemic policy must evaluate one settled, deduplicated population exactly once; per-draft processor delivery order
  cannot change the result.

## Proposed tracer order after grill, prototype, and tend

1. One malformed authored draft produces one stable immutable quarantine and one open Review case, with exact
   attempt/pass/container/trace/Model-spec provenance and no matching Concept.
2. Replay and concurrent delivery retain exactly one quarantine and one Review case; a well-formed draft produces
   neither.
3. A fully settled Source pass above the ratified systemic threshold becomes failed while every attempt, quarantine,
   Review case, and non-landed proof remains readable; the boundary and small-population controls are explicit.
4. One authorized Review case produces one durable hold cause; only exact correlated terminal ORC block evidence
   terminalizes the original run as `partial|failed / review_required`; unrelated/cross-scope evidence fails closed.
5. Natural completion versus hold acceptance is first-fact-wins and replay-safe; a lost hold never rewrites a terminal
   run, and the terminal blocked attempt is neither resumed nor cancelled.
6. Correction approval creates one causally owned, distinct same-tenant/same-Ontology run with corrected Source input
   and explicit fresh budget; same-run, foreign, terminal, or unrelated work rejects.
7. Accepted correction resolves the exact case; unsuccessful correction reopens it with history; dismissal closes it
   without new work or cancellation evidence.
8. Rebuild/replay proves the original draft, quarantine, attempt, events, Review-case history, and no-latent-Concept
   state are immutable byte-for-byte.

## Grill decisions

Resolve these one at a time with `/grill-with-docs`; recommendations are defaults, not decisions until ratified.

1. **Ratified — forensic identity and evidence.** The server derives
   `draft_id = hash(attempt_id, zero-based authored ordinal, canonical draft bytes)` and
   `quarantine_id = hash(draft_id, guard/rule version)`. Persist run/pass/attempt, Container key, trace, governing
   Model-spec revision, typed reason, canonical payload hash/reference, bounded sample, provenance coordinates, and
   timestamp. The Review case gets its own stable ID derived from the quarantine. Callers and Models never author
   these identities or evidence fields.
2. **Ratified — quarantine scope after safe reconciliation.** Quarantine either a structurally malformed draft or a
   draft whose identity remains `requires_review` after the existing deterministic resolve-identity-then-commit
   adjudication has exhausted its safe `same`/`distinct` decision path. Use distinct typed reasons. Structural
   malformedness has no safe identity-reconciliation bypass; failed extraction and zero-draft work first use EV-7's
   existing bounded retry/recovery plans. A Review correction creates new linked work and re-enters the ordinary
   guards; it never promotes the quarantined occurrence. Neither quarantine route is a Source refusal or Execution
   failure. Current code that surfaces `requires-review` but still lands the draft as distinct is an implementation
   divergence EV-8 must close, not behavior to preserve.
3. **Ratified — systemic malformed population.** Evaluate Concept drafts only across the complete settled Source pass,
   unique by stable draft ID. The denominator is every evaluated Concept draft, both well-formed and quarantined.
   Mark the Source pass failed exactly once when the malformed fraction is strictly `> 0.5` and at least 50 Concept
   drafts were evaluated. Smaller populations retain their individual quarantines and Review cases without inferring
   that the entire Source is systemically broken. Processor delivery order and replay cannot change the population.
4. **Ratified — blocking policy.** Every quarantine automatically opens one Review case, but does not by itself block
   the run. One authorized explicit `RequireReviewBlock(review_case)` action creates a stable blocking cause linked to
   that exact open case and records its reason. A malformed item therefore remains visible without automatically
   interrupting useful work; human interruption is deliberate, attributable, replay-safe, and case-scoped.
5. **Ratified after prototype and alternatives audit — Review owns waiting; attempts remain immutable.** A focused throwaway
   prototype used the real public ORC/Grain pipeline and was independently rerun twice. `:on-fail :running`
   hot-reticked to its safety cap; a process-local wait executed twice under recovery and produced duplicate
   completions; a separately durable resolution signal could not replace the original tick's seeded unresolved value;
   and public `block!` completed the root terminally as `:blocked`, leaving no frontier for
   `resume-in-progress!`. Therefore EV-8 never claims same-trace resume. An accepted hold first records its stable
   cause, then the exact correlated terminal ORC block ends the original Evolution run as
   `terminal/(partial|failed)/review_required`. The Review case owns `awaiting review`; the run never returns to
   `running`. A same-run successor-tick family or durable ORC wait remains a separate architecture feature.
6. **Hold races and authorization.** An authorized reviewer can hold only an exact open case on a still-running linked
   trace, and one run/root admits at most one outstanding requested hold even when several cases are open. Natural or
   cause-specific terminal completion that wins first is immutable and records the hold as a lost race. A terminal
   blocked attempt is not cancellable because no active work remains.
7. **Corrective ownership.** The approval command deterministically owns creation/start of a distinct same-tenant,
   same-Ontology run, changes only the reviewed Source input, preserves the accepted goal/Retrieval profile/mandatory
   stages, and requires an explicit fresh budget. It cannot start while any requested hold for the original run still
   awaits confirmation or lost-race reconciliation. It records the reviewer, case, prior evidence and every corrective
   outcome; callers cannot attach an arbitrary run, and replaying an approval after an unsuccessful correction cannot
   create another run. Canonical admission rejects duplicate value-equal Source inputs before creating a run, so the
   reviewed Source occurrence and its replacement are unambiguous without a parallel occurrence-identity scheme.
8. **Resolution semantics.** Approval starts correction but does not resolve the case. Accepted corrective completion
   resolves it only after the exact linked ORC trace is durably terminal and its domain outcome is reconciled; failed,
   cancelled, timed-out or review-required correction uses the same exact evidence, retains history and returns the
   case to open for a separately authorized next attempt.
9. **Dismissal.** Authorized dismissal records reviewer, reason and timestamp and closes the open case without
   corrective work. It is not caller cancellation and never changes an already-terminal Evolution attempt.
10. **Ratified implementation/test-driving seams.** Draft reconciliation is a crash-recoverable public operation keyed
    only by the attributed attempt ID; it derives authored values and evidence from that attempt's immutable ORC value
    log. A narrowly injected resolver defaults to the real value log and exists only to prove fail-closed handling of
    impossible coordinate drift without accepting caller-authored drafts. Draft identity uses ORC's existing semantic
    canonical-content hash, newly exported through the public component interface; this order-stable semantic hash is
    distinct from the raw persisted-blob integrity hash on a value reference, and event/file value storage must agree.
    Identity Review uses the real deterministic
    zero-budget cascade (`src-a/hasAuthor` versus `src-b/hasWriter`), never an injected verdict. A reusable cooperative
    Review-hold checkpoint reads a durable requested hold between ordinary stage/delegate boundaries and raises ORC's
    normal `block!` signal with the exact run/case/hold payload. Tests use an ordinary barrier immediately before the
    checkpoint to prove the block path, or immediately after it to let a durably accepted hold lose to natural
    completion after the checkpoint has already passed. These barriers return declared fixture writes and control only
    race ordering; neither production code, authorization nor correctness waits on them, and no command forges a
    terminal ORC event.

## First public RED after tend

Publish a deterministic canonical fixture that authors one well-formed and one malformed Concept draft under a real
attributed child attempt. Call `run-evolution!`, settle the child and attributed-attempt processor, then invoke
`reconcile-attributed-concept-drafts!` with only that public `attempt-id`; redeliver the real attempt event to prove the
same command/processor boundary is replay-safe. Only after that explicit reconciliation may the tracer use public
projections and ORC tick/value/trace reads to require exactly one stable quarantine and one open Review case linked to
the malformed draft's run/pass/attempt/Container/trace/Model-spec evidence, while the well-formed draft receives one
exact Accepted-draft contribution and the quarantined occurrence receives none. Seed a legitimate pre-existing Concept
at the same canonical URI and require it to remain byte-unchanged: quarantine forbids contribution from this occurrence,
not the unrelated identity's existence. Today this is genuinely RED because the reconciliation operation and
quarantine/Review producers/projections do not exist.

## Focused pause/resume prototype result

Question: can current public ORC APIs durably pause one root for human review and later continue the same tick exactly
once after a durable case-resolution signal?

Verdict: **no**.

- A `:running` condition executed three immediate iterations and terminalized at the safety cap in under 100 ms.
- A process-local promise wait was re-enqueued during processor reconstruction, invoking the same leaf twice and
  producing duplicate node/root completions.
- A separate published signal tick durably wrote review resolution, but the resumed original leaf still resolved its
  immutable original `false` input and failed.
- `block!` produced a durable terminal root status `:blocked`; the active-execution projection was empty and
  `resume-in-progress!` returned no work.
- The existing restart API correctly resumes abandoned leaf frontiers; it is not a human event-wait/join primitive.

Independent verification reran the prototype twice and the adjacent engine block/restart contracts (2 tests,
23 assertions) successfully. The prototype used a real in-memory Grain store and reconstructed processors against
that store; it did not claim a real OS-process restart. The throwaway source was deleted after its answer was captured.

## Blocked-state alternatives evaluated

The architecture audit distinguishes three lifetimes that the earlier wording overloaded:

- an ORC **blocked Execution attempt** is terminal and has no resumable frontier;
- a **Review case/hold** is durable human-decision state and may remain open without retaining compute resources;
- an **Evolution operation** may be presented as continuous only through an explicit lineage or execution-attempt
  family, never by relabelling a terminal ORC tick as resumable.

Three designs were evaluated:

1. **Selected: terminal original run plus linked corrective run.** This preserves the inspected one-Evolution-run/one-ORC-trace
   contract and first-terminal immutability. The Review case or an Evolution-lineage projection owns
   `awaiting_review`; approval starts a causally owned new run. This is the smallest and safest EV-8 scope, but budget,
   version, and user-visible continuity must be explicit rather than silently copied.
2. **One Evolution run with successor Execution attempts.** This matches the existing orc-sessions Turn pattern:
   approval starts a new ORC tick for the same domain object rather than resuming the blocked tick. It preserves one
   job identity, but requires replacing the ratified one-run/one-trace model with an ordered attempt family,
   deterministic continuation identity, checkpoint/input rules, remaining-budget accounting, version policy, and
   cancellation fencing. It is a prerequisite architecture slice, not a small EV-8 implementation detail.
3. **A new durable ORC wait/join primitive.** This could support true same-tick waiting, but requires durable wait and
   wake events, lost-wakeup and duplicate-wake fencing, recovery semantics, cancellation and timeout separation,
   composite/delegate behavior, and capability restoration. The prototype proves the current APIs do not provide it.

The first design is ratified for EV-8. A domain lifecycle must never remain `running` or `blocked` after its sole
linked ORC trace is terminal. Review approval does not itself mark a case resolved; accepted corrective evidence or
explicit dismissal closes the case. The successor-attempt and durable-wait designs remain separate future
architecture work and must not be smuggled into this slice.
