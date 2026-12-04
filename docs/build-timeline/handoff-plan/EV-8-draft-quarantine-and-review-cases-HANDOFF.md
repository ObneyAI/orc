# EV-8 — Draft quarantine and Review cases

## Objective

Implement the frozen EV-8 behavioral contract over the independently accepted EV-7A/B/C producer APIs. Reconcile
the exact authored `:concept-drafts` value of one terminal attributed Container attempt into stable occurrence-level
Draft facts, Accepted-draft contributions or immutable Quarantines, and one open Review case per quarantine. Preserve
all rejected evidence without landing a latent Concept. Bind every occurrence to the exact accepted Model-spec
revision that governed its attributed child execution, never to mutable current state or a byte-identical successor.
Add the settled Source-pass systemic-malformation policy, authorized case-scoped Review holds, exact terminal ORC
block reconciliation, corrective-run ownership, accepted or unsuccessful corrective reconciliation, and dismissal.

One Evolution run remains one immutable linked ORC execution attempt. ORC `:blocked` is terminal mechanics, never a
human-duration pause. The Review case owns waiting. Approval starts a distinct corrective Evolution run with explicit
fresh budget; it does not resolve the case.

## Read first

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `/Users/darylroberts/.agents/skills/tdd/SKILL.md`
5. `.agents/skills/grain-command-handler/SKILL.md`
6. `.agents/skills/grain-schema/SKILL.md`
7. `.agents/skills/grain-read-model/SKILL.md`
8. `.agents/skills/grain-query-handler/SKILL.md`
9. `.agents/skills/grain-todo-processor/SKILL.md`
10. `.agents/skills/orc-workflow/SKILL.md`
11. `specs/ontology.allium`
12. `docs/build-timeline/issues/ontology-evolution-contract/EV-8-draft-quarantine-and-review-cases.md`
13. `docs/build-timeline/grill-sessions/ev8-draft-quarantine-review-dossier.md`
14. `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md` (`DET-E2E-163` remains unchecked until independent acceptance)
15. `specs/COVERAGE.md` (the warning-bearing Allium baseline and current `136 obligations, 0 covered, 136 uncovered`)
16. `components/ontology/test/ai/obney/orc/ontology/ev8_malformed_draft_review_contract_test.clj`
17. EV-7A/B/C protected and adversarial namespaces, especially the real attribution, retry/refusal, and stage-accounting
    contracts
18. Ontology `core/commands.clj`, `core/read_models.clj`, `core/queries.clj`, `core/extraction_attribution.clj`,
    `core/central_evolver.clj`, `interface.clj`, `interface/schemas.clj`, and processor registrations
19. ORC `core/value_storage.clj`, `core/value_log.clj`, `core/block.clj`, tick/read-model/trace interfaces, and
    `orc-service.interface`
20. `file-store` protocol and `file-store-local` implementation, plus `docs/VALUE-STORAGE.md`

## Immutable inputs and dispatch baseline

- Tended Ontology spec SHA-256:
  `6f142d36aac1226b87d0f21c6e983225314a5b4511e4c58ba4610fad95699131`.
- Tended EV-8 issue SHA-256:
  `ebbd0a00bcd940b16fc479671fea3de80a3e448e82c05f3b568cba435d3c34ff`.
- Protected EV-8 contract SHA-256:
  `4f02c4ab10dcdf9bd45ae12c2823dd36052657a1a9d0a993134195838716f438`.
- The protected namespace contains 22 tests and 296 assertions. Accepted pre-implementation RED is exactly
  `22 tests, 296 assertions, 63 pass, 233 fail, 0 errors`.
- The Ontology plan contains 739 obligations. EV-8's baseline is exactly
  `136 represented, 0 implemented, 136 uncovered`. The complete stable obligation list
  is owned by the EV-8 issue; do not duplicate or reinterpret it here.
- Before any production edit, recompute all three hashes and rerun the protected namespace. Stop and report any hash,
  test-count, assertion-count, pass/fail/error, or obligation-ledger drift.

This revision supersedes the preceding EV-8 handoff. The tend and propagation add causal exact Model-spec
revision ownership to every Draft and Accepted contribution, plus fail-closed delayed-reconciliation coverage. Do not
use any earlier hashes, protected-test counters, or obligation accounting as implementation evidence.
The issue hash above differs from the preceding semantic revision only because its status now records that the
exact-revision contract and this handoff passed independent inspection; the behavioral contract and 136-obligation
ledger are unchanged.
The protected hash includes one independently inspected fixture translation: the revision recorder receives the
authoritative projected `(:source pass)` rather than the original fixture constant, so corrective runs bind their
replacement Source without changing any assertion, coverage annotation, or behavioral expectation. The accepted
pre-implementation RED counters above remain the witnessed implementation baseline; against the in-progress
implementation, the corrected protected contract is independently green at 22 tests / 296 assertions.

## Frozen public implementation binding

All twelve Vars below must exist at the exact public component boundaries. Do not hide implementation behind a test
namespace, private Var, raw event append, or caller-authored evidence.

Ontology query operations each have signature `[ctx run-id]`, are tenant scoped, and return vectors:

- `ontology/get-concept-drafts`
- `ontology/get-draft-quarantines`
- `ontology/get-accepted-draft-contributions`
- `ontology/get-review-cases`
- `ontology/get-review-holds`
- `ontology/get-review-corrections`

Ontology command/workflow operations:

- `ontology/reconcile-attributed-concept-drafts! [ctx {:keys [attempt-id]}]`
- `ontology/request-review-hold! [ctx {:keys [review-case-id reason]}]`
- `ontology/approve-review-correction! [ctx {:keys [review-case-id approval-id corrected-source fresh-budget]}]`
- `ontology/dismiss-review-case! [ctx {:keys [review-case-id reason]}]`
- `ontology/review-hold-checkpoint [{:keys [inputs] :as ctx}]`

ORC operation:

- `orc/canonical-content-hash [value]`

Reviewer identity comes only from `ctx :reviewer-id`. Every Review command denies by default and invokes
`ctx :ontology-review-authorized?` once with exactly
`{:tenant-id ... :reviewer-id ... :ontology-id ... :review-case-id ... :action ...}`. The three action values are
`:ontology/request-review-hold`, `:ontology/approve-review-correction`, and `:ontology/dismiss-review-case`.

The sole draft-recovery seam is `ctx :ontology/attributed-concept-drafts-fn`. Invoke it with exactly
`{:tenant-id ... :attempt-id ... :execution-trace-id ...}`. Its real default reads the immutable terminal child value
log. Tests override it only for the impossible-coordinate-drift corruption guard. Callers never submit authored
Drafts, ordinals, hashes, verdicts, provenance, timestamps, or Review decisions.

## Existing landed seams to extend, not replace

- `run-evolution! [ctx params]` owns start/join, the stable `:command/id`/run identity, canonical workflow dispatch,
  the deterministic root trace, and the immutable run-to-trace link. Corrective work must enter through this same
  public boundary with server-derived identity and accepted request fields.
- `:ontology/start-evolution-run` currently emits the run plus all Source-pass facts as one command result and CASes
  the stable run identity. Strengthen its admission to reject duplicate value-equal Source inputs before any run,
  Source-pass, or ORC fact lands.
- EV-7A's `:ontology/container-extraction-attempt-recorded` contains stable `:attempt-id`, `:run-id`, `:pass-id`,
  `:container-key`, `:execution-trace-id`, terminal `:outcome`, `:drafts-produced`, and timestamps. The public
  `get-source-passes` projection is the authoritative attempt lookup. Do not add a parallel attempt aggregate.
- `central_evolver/record-model-spec-revision! [ctx ontology-id source model-spec]` is the landed recorder helper.
  It already normalizes only the closed persisted shape, invokes `:ontology/record-model-spec`, and returns
  `{:recorded? ... :source-id ... :revision-id ...}`. Preserve that signature and the existing command/event/read-model
  seam; repair the returned revision identity as described below rather than inventing another recorder API.
- `reconcile-terminal-container-child` consumes real `:sheet/tree-tick-completed` events and derives attempt evidence;
  its existing processor redelivery identity must feed EV-8 recovery rather than a caller-supplied Draft payload.
- EV-7C already owns stable Execution failures, `:ontology/evolution-stage-failed`, root-failure request/confirmation,
  optional degradation, extraction completion guards, and the single `:ontology/evolution-run-terminal` writer.
  Extend the existing terminal command/CAS for exact review-hold evidence; do not create a competing terminal writer.
- The Source-pass projection currently folds `:ontology/source-refused` into `:outcome :failed`. Systemic malformed
  failure is not a Source refusal or Execution failure: add an explicit idempotent pass-failure fact/projection path
  that retains attempts, drafts, quarantines, and cases.
- Commands are the only writers. Use `event-store-v3/->event`; the v3 store assigns event IDs/timestamps atomically.
  Every direct read and append is tenant scoped, every externally reachable command has explicit authorization, and
  every accepted fact is proven by projection readback.

## Exact implementation constraints

### Attributed drafts, identity, quarantine, and contribution

- Reconcile only a succeeded, terminal, producer-owned attributed attempt whose Source pass has accepted Container
  selection and exact Model-spec revision context. An unready child remains rejected with no EV-8 fact.
- Before the attributed child begins, the accepted Model-spec producer must record the revision and seed both
  `:model-spec-revision-id` and that revision's exact persisted specification body into the child trace. The attributed
  terminal child's value log—not a later projection of “current”—is the causal boundary.
- `reconcile-attributed-concept-drafts!` still accepts only `attempt-id`. Resolve the attempt's exact child trace, read
  its bound revision ID and body, then resolve that revision by ID. Require the same tenant, Ontology, Source, and
  exact specification body. Reject missing IDs, unknown IDs, foreign-Ontology/Source revisions, and body mismatch with
  no Draft, Quarantine, contribution, or Concept mutation. Never use `get-current-model-spec` to choose or validate
  the governing revision, even when a newer revision is byte-identical.
- Enumerate the exact authored vector. Its zero-based vector position is `authored-ordinal`; ignore any authored field
  that attempts to supply, collide, or make the ordinal negative.
- Derive Draft identity from attempt ID, authored ordinal, and the public ORC semantic canonical-content hash. Equal
  payloads in different attempts remain distinct; identical replay at one coordinate is a no-op; changed canonical
  bytes at an existing coordinate are a conflict with no mutation.
- Export the existing `core/value_storage.clj` semantic helper as `orc/canonical-content-hash`. It is SHA-256 over
  recursively tagged Clojure values: map/set order-insensitive, sequence-order-sensitive. It is intentionally distinct
  from `:value-reference :content-hash`, which protects raw persisted Nippy bytes.
- The open authored map may be incomplete. Preserve absent `uri`, `entity-type`, and `keying-scheme` as nil; never
  invent them. Derive kind, Identity keying, and Declared grain from the accepted Model-spec. Only an accepted
  observation declaration yields observation kind; otherwise Concept kind is entity.
- A structurally malformed occurrence is quarantined without identity adjudication. A structurally valid occurrence
  runs the real deterministic identity resolver. Use the real zero-budget `src-a/hasAuthor` versus
  `src-b/hasWriter` T9 ambiguity; do not inject a verdict.
- Persist stable Draft, Quarantine, Review-case, and Accepted-contribution identities plus exact run/pass/attempt/
  Container/trace/Model-spec-revision scope. Every ConceptDraft owns the exact revision; the Quarantine and Accepted
  contribution repeat that same stable revision link, and an accepted Concept's `:minting-revision-id` agrees.
  Quarantine evidence includes typed reason, guard version, semantic
  payload hash, optional reference, bounded sample, reason detail, provenance coordinates, and timestamp. Never copy
  an unbounded blackboard value.
- A quarantine automatically opens one case but does not automatically hold the run. A quarantined occurrence never
  contributes or mints. A legitimate pre-existing Concept at the same URI remains byte-unchanged. Only a fully
  well-formed, identity-resolved, non-quarantined occurrence with all identity inputs mints once and records one exact
  Accepted-draft contribution atomically with the Concept.
- Evaluate systemic malformedness once the complete Source pass is settled, over Concept drafts unique by Draft ID.
  Denominator includes accepted and malformed evaluated Concept drafts. Fail exactly once only at `N >= 50` and
  malformed fraction strictly `> 0.5`; exact half and smaller populations remain individually reviewable.

### Exact revision recorder — close the current concurrency hazard minimally

`record-model-spec-revision!` currently submits `:ontology/record-model-spec` with a fresh command ID and then reads
`get-current-model-spec` to obtain `:revision-id`. That read-after-append is causally unsafe: a concurrent recorder may
append R2 and advance `:current` before the R1 caller reads it, causing R1's child to be seeded with R2's UUID.
Byte-identical bodies make the mistake invisible to body comparison while corrupting provenance. Pinned Grain does
not solve this automatically: `cp/process-command` discards the successful event-store append result and returns the
handler's pre-append result, whose appendable event has no store-assigned `:event/id`.

Close the gap locally through the existing command, event, and helper. Generate one server-owned recording
correlation UUID, use it as the existing command ID, and have the `:ontology/record-model-spec` handler derive the
event tag `[:model-spec-recording recording-id]`. After successful command processing, the helper performs one
tenant-scoped event-store read for exact type `:ontology/model-spec-recorded` plus that exact tag, requires exactly one
persisted event, and returns that event's store-assigned `:event/id` as `:revision-id`. The v3 store—not the caller—
continues to assign the event UUID and timestamp atomically. The recording correlation is not a revision ID and is
never accepted as caller-authored provenance. Do not derive an ID from the body, reuse the command UUID as an event
UUID, scan “current,” scan timestamps/body equality, bare-append an event, add a second recorder command/API, or
change pinned Grain for this slice. A missing or non-unique tagged readback is an honest recording failure; never
fall back to the projection race.

Add an implementation-owned adversarial test that overlaps two recordings and proves each helper caller receives its
own appended event UUID and exact body. The protected delayed-reconciliation tracer separately records byte-identical
R2 after the R1 child has terminalized but before reconciliation; all Draft, Quarantine, contribution, Concept,
replay, and projection-rebuild evidence must retain R1 and never substitute current R2.

### File-store context plumbing — repair before claiming Draft recovery

There is a witnessed production bug hidden by inline values:

- In `core/extraction_attribution.clj`, `reconcile-terminal-container-child` has the full processor context but calls
  `orc/value-log-resolve-values` with bare `event-store` while resolving
  `[:source-pass-id :container-key :evolution-stage]`.
- In `core/commands.clj`, `tick-evidence` makes the analogous bare-store resolve.
- `orc-service/core/value_log.clj` can hydrate a `:value-reference` only when its source is the full runtime context
  carrying `:event-store`, `:orc/value-storage`, and `:orc/file-store`. Bare-store resolution happens to work for an
  inline `:value` and therefore creates a false green.

The witnessed file-backed root succeeds; public recovery works when passed the full context; the raw
`:sheet/execution-value-written` has `:value-reference` and no inline value; and the protocol-backed store contains
the Nippy bytes. Async Ontology attribution cannot recover pass/Container from the bare store, appends no attributed
attempt, and therefore leaves attempt-only EV-8 reconciliation with nothing to consume.

Pass the full runtime context at both sites and audit every analogous bare-store ORC value resolver in the affected
attribution path. Prove inline and referenced-value parity. This is root-cause repair, not permission to fall back to
caller Drafts, silently skip missing values, or special-case the test store.

### Review hold and terminal reconciliation

- `request-review-hold!` records one stable, authorized cause for one exact open case on a still-running linked root.
  Admit at most one outstanding requested hold per run/root, even with several open cases. It records intent only and
  never appends or forges ORC completion.
- `review-hold-checkpoint` reads only `:evolution-run-id` from `inputs`, resolves the exact outstanding requested hold
  through tenant-scoped projections, returns ordinary success when none exists, or calls public `orc/block!` with
  exactly `{:kind :ontology-review-hold :run-id ... :review-case-id ... :hold-id ...}`.
- Place the deterministic checkpoint after work that may open a case and before later stage/delegate boundaries.
  Fixture latches only control ordering and return declared writes; production code, authorization, and correctness
  never read or wait on them.
- Confirm only the exact linked terminal root's durable correlated `:blocked` evidence. Then use the existing first-
  terminal writer/CAS to record `terminal/(partial|failed)/review_required`. Unrelated, cross-run, cross-tenant,
  wrong-case, wrong-hold, nonterminal, or forged evidence fails closed.
- If natural completion or another terminal cause wins, record the requested hold `:lost-race` exactly once and keep
  the terminal run immutable. A terminal run rejects a new hold as `:run-already-finished`. Never resume or cancel a
  terminal blocked tick.

### Correction, resolution, reopening, and dismissal

- Approval is authorized and case scoped. It cannot start while an original requested hold remains unreconciled.
  Derive one stable correction and corrective-run identity from the approval/case; replay/concurrent delivery creates
  no second run, including after an unsuccessful correction reopens the case.
- Corrective admission creates a distinct same-tenant, same-Ontology run through `run-evolution!`, replaces only the
  reviewed Source, retains source order, and preserves goal, Retrieval profile, mandatory stages, and other retained
  Sources. Require valid explicit fresh budget; never copy spent budget. Reject original/duplicate retained Source,
  same-run, foreign, terminal, unrelated, malformed-budget, and duplicate-budget-dimension attempts before work.
- Approval leaves the case unresolved and correction active. Only the exact linked corrective ORC terminal plus the
  reconciled accepted domain outcome marks correction accepted and the owning case resolved. Failed, cancelled,
  timed-out, review-required, or otherwise non-complete corrective evidence records unsuccessful history and reopens
  the same case. Exact terminal replay is a no-op.
- Authorized dismissal closes only the exact open case with reviewer, reason, and timestamp. It starts no work,
  fabricates no cancellation, and never changes the original terminal Evolution run.
- Original Draft, Quarantine, attempt, run, terminal account, and Review history remain immutable byte-for-byte across
  correction, dismissal, replay, projection rebuild, and process recovery.

## Witnessed pre-implementation contract, tracer by tracer

Every row is one test and zero errors. Pass/fail counts are assertion counts from the independently accepted run.

| # | Protected tracer | Pass | Fail |
|---:|---|---:|---:|
| 1 | `frozen-public-boundary-inventory-is-present` | 0 | 12 |
| 2 | `incomplete-authored-occurrence-is-durable-quarantined-and-reviewable` | 9 | 31 |
| 3 | `delayed-reconciliation-retains-the-exact-attributed-model-spec-revision` | 22 | 29 |
| 4 | `strict-systemic-malformed-threshold-fails-the-source-once` | 3 | 10 |
| 5 | `exactly-half-malformed-does-not-trigger-systemic-source-failure` | 2 | 4 |
| 6 | `subminimum-malformed-population-remains-individually-reviewable` | 2 | 5 |
| 7 | `duplicate-value-equal-sources-are-rejected-before-run-admission` | 0 | 1 |
| 8 | `extraction-reconciliation-refuses-an-unready-source-pass` | 6 | 0 |
| 9 | `semantic-draft-hash-is-order-insensitive-but-content-sensitive` | 0 | 4 |
| 10 | `attributed-draft-identity-is-independent-of-value-storage-placement` | 6 | 9 |
| 11 | `corrupted-same-coordinate-payload-conflicts-without-mutation` | 1 | 5 |
| 12 | `authored-ordinal-fields-cannot-forge-derived-occurrence-coordinates` | 1 | 6 |
| 13 | `real-t9-ambiguity-is-quarantined-without-a-judge` | 1 | 7 |
| 14 | `only-the-fully-accepted-occurrence-mints-and-contributes` | 1 | 12 |
| 15 | `review-hold-is-authorized-case-scoped-and-one-per-run` | 1 | 10 |
| 16 | `dismissal-is-authorized-and-closes-only-the-exact-open-case` | 1 | 10 |
| 17 | `cooperative-checkpoint-confirms-the-exact-review-hold-and-terminalizes-the-run` | 1 | 12 |
| 18 | `authorized-correction-owns-a-fresh-run-budget-source-and-replay-identity` | 1 | 20 |
| 19 | `review-hold-request-after-a-real-terminal-run-is-rejected-without-a-hold` | 3 | 3 |
| 20 | `accepted-review-hold-after-checkpoint-loses-to-natural-completion` | 0 | 11 |
| 21 | `exact-accepted-corrective-terminal-resolves-the-owning-review-case` | 1 | 17 |
| 22 | `exact-unsuccessful-corrective-terminal-reopens-with-immutable-history` | 1 | 15 |

Tracer 8's upstream refusal behavior is already GREEN through real public evidence. Preserve it. Tracer 19 contains
three existing terminal/cancellation controls but remains behaviorally RED at its three EV-8 assertions. Neither is
permission to skip its cycle or infer broader EV-8 coverage.

## TDD cycles — exactly one protected tracer at a time

For each cycle: select only the named test, reproduce its witnessed RED or already-covered control, implement the
minimum vertical public command/event/projection behavior, make that tracer GREEN, refactor while it stays GREEN, and
run the adjacent landed contracts. Do not bulk-write all schemas/events/read models before watching the behavior move.

1. Inventory: reproduce 0/12; add only the twelve exact public Vars with real delegation to production boundaries.
2. Mixed occurrence: reproduce 9/31; repair full-context attribution first, then implement attempt-only Draft
   recovery, stable identities, structural evaluation, accepted contribution/mint, immutable quarantine, automatic
   case, exact causal revision links, replay, events/projections, and same-URI preservation for the one mixed real child.
3. Exact revision: reproduce 22/29; minimally repair `record-model-spec-revision!` to return its own appended v3 event
   UUID, bind R1 ID plus exact body into the child, reconcile from that trace binding only, retain R1 after
   byte-identical R2 becomes current, and reject missing/unknown/foreign/body-mismatched binding without mutation.
   Add the simultaneous-recorder adversarial test before refactoring.
4. Strict systemic threshold: reproduce 3/10; settle the unique 50-Draft population and fail the Source once at 26/50.
5. Exact-half boundary: reproduce 2/4; prove 25/50 remains non-systemic without weakening individual quarantine.
6. Minimum-population boundary: reproduce 2/5; prove 49/49 remains individually reviewable and non-systemic.
7. Duplicate Source admission: reproduce 0/1; reject value-equal Sources before any domain or ORC fact.
8. Unready Source pass: preserve 6/0; add no fallback that bypasses Model-spec, selection, or attribution prerequisites.
9. Semantic hash: reproduce 0/4; export the existing helper and prove unordered/ordered collection semantics.
10. Storage placement: reproduce 6/9; prove real event-store/file-reference hydration, semantic identity parity,
   occurrence scoping, raw-blob-hash distinction, and replay. Add a separate filesystem-backed regression described
   below before calling this cycle complete.
11. Coordinate corruption: reproduce 1/5; allow only the narrow injected authoritative resolver and conflict without
    mutation when a settled attempt/ordinal's canonical payload changes.
12. Forged ordinals: reproduce 1/6; derive `[0 1]` exclusively from vector positions and keep distinct Draft IDs.
13. Real T9: reproduce 1/7; route the real zero-budget ambiguity to `identity-requires-review`, with no judge,
    contribution, or Concept landing.
14. Mint/contribution guards: reproduce 1/12; enforce every well-formedness, identity-input, identity-resolution,
    quarantine, revision, and replay guard atomically so only the accepted occurrence lands once.
15. Hold authorization/scope: reproduce 1/10; add exact authorization invocation, one stable requested hold, and the
    one-outstanding-hold-per-run CAS under multiple open cases.
16. Dismissal: reproduce 1/10; close only the exact open case with immutable reviewer/reason/time and no cancellation.
17. Cooperative checkpoint: reproduce 1/12; observe accepted hold at the public checkpoint, call normal `orc/block!`,
    correlate exact terminal evidence, and terminalize through the single existing writer.
18. Corrective start: reproduce 1/20; validate hold reconciliation, replacement/source uniqueness, fresh budget,
    same-tenant/Ontology ownership, distinct run, approval replay, one-active-correction, and original immutability.
19. Hold after terminal: reproduce its existing 3/3 controls plus 3 EV-8 failures; return `:run-already-finished` and
    append no hold after a real terminal account.
20. Natural-completion race: reproduce 0/11; let first terminal fact win, mark the requested hold lost-race once, keep
    the case open and run immutable, and make terminal-event replay a no-op.
21. Accepted correction: reproduce 1/17; reconcile only exact accepted corrective terminal/domain evidence, resolve
    the owning case, preserve original/quarantine, and make replay idempotent.
22. Unsuccessful correction: reproduce 1/15; record immutable unsuccessful correction history, reopen the case, and
    preserve both original and corrective run identities.
23. Run all 22 protected tracers together and require `22 tests, 296 assertions, 296 pass, 0 fail, 0 errors` without
    editing the contract. Then run new adversarial tests one at a time for cross-tenant/run/case/trace evidence,
    simultaneous command delivery and revision recording, delayed byte-identical revision replacement, processor
    reconstruction, projection rebuild, missing/corrupt file references, and first-terminal races.
24. Run EV-7A/B/C, EV-5A terminal/correlation, identity-resolution, Concept minting/revision, source-pass, ORC block,
    trace, value-log, value-storage, and local-file-store suites; then the affected headless bricks and broad gates.

## Live verification the orchestrator will run

The orchestrator will independently rerun the frozen hashes, each protected tracer, the complete protected namespace,
new adversarial tests, adjacent EV-5A and EV-7A/B/C contracts, and affected headless bricks. It will inspect command,
schema, event, CAS, processor, read-model, query, and public-interface code; read the real Grain and ORC projections
and event log; attack duplicate/cross-tenant/cross-run/cross-case/cross-trace evidence and hold/terminal/correction
races; overlap two Model-spec recordings and correlate each helper return to its own appended v3 event; insert a
byte-identical current R2 before delayed R1 reconciliation; reconstruct processors and projections; and verify no
quarantined occurrence contributes or lands.

In addition to the protected protocol-backed `MemoryFileStore` parity tracer, the orchestrator will run a bounded
filesystem-backed probe using the real `file-store-local` `:local` implementation rooted in a newly created exact
temporary directory. It will:

1. configure ORC `{:orc/value-storage {:type :file-store ...}}` with the started real local store;
2. execute the published attributed child and confirm its raw value event has `:value-reference`, no inline `:value`,
   and an actual Nippy object beneath that exact root;
3. read the authored vector through the public ORC value-log using the full context;
4. read the exact child-bound `:model-spec-revision-id` and specification body, resolve that ID to its same-tenant,
   same-Ontology, same-Source persisted revision, and then append byte-identical R2 before reconciliation;
5. wait for async Ontology attribution and read back the exact attempt;
6. invoke only `reconcile-attributed-concept-drafts! {:attempt-id ...}` and read Draft/Quarantine/Review/contribution
   projections and matching events, proving every causal link remains R1 rather than current R2;
7. reconstruct processors against the same event store and same local-file-store root, redeliver the durable attempt,
   and prove byte-for-byte idempotent readback;
8. verify bounded shutdown and no orphan JVM. Do not delete temporary artifacts during the implementation dispatch;
   report their exact paths for the orchestrator.

The final main-thread `/inspect-orc` pass also runs `allium check` and `allium analyse` independently, compares exact
severity/count deltas with `specs/COVERAGE.md`, runs `/weed` in check mode, classifies every divergence, audits all 136
named obligations, confirms no spec or protected-test edit, and records every mock/stub/TODO/skeleton/skip. A
warning-only non-zero Allium check is not an error and must not be called clean.

## Do not touch

- Do not edit `specs/*.allium`, the EV-8 protected contract, the EV-8 issue, any issue ledger, the checklist,
  `specs/COVERAGE.md`, PRD, dossier, ADR, glossary, any other documentation, or this handoff.
- Do not weaken, delete, skip, narrow, condition, mock away, or replace any generated or existing test. New adversarial
  tests belong in a separate implementation-owned namespace.
- Do not restore an Unverified-draft lifecycle, mutate/promote a quarantined Draft, or treat a pre-existing same-URI
  Concept as proof that this occurrence landed.
- Do not accept caller-authored Drafts, ordinals, hashes, evidence, reviewer IDs, run IDs for correction, terminal
  facts, or identity-review verdicts.
- Do not add same-tick resume, an in-memory human wait, a successor tick inside the original run, blocked-run
  cancellation, or a second terminal/stage/Concept writer.
- Do not change unrelated identity semantics, CQ intervention, retrieval/SHACL, RDF export, behavior memory,
  harvesting, self-learning, legacy builders, EV-5B, EV-9, or EV-14 assembly.
- No staging, commit, push, deploy, temp deletion, broad cleanup, TODO, stub, skeleton, or skip.

## Dependency rule

This handoff is written only after EV-7C's real API landed and was independently inspected. If any implementation
step needs an earlier slice's API that is not actually present at the recorded signatures above, stop and report the
dependency; do not invent or prewrite the missing producer.

Any downstream EV-9, EV-5B, or EV-14 handoff that depends on EV-8's real produced API must be crafted only after this
slice lands and passes independent `/inspect-orc`, from the accepted implementation's actual signatures and events.
Do not prewrite downstream consumers against hoped-for EV-8 internals.

## Report back

- Recompute and report the three immutable input hashes and the final production/adversarial-test hashes.
- Report every exact test command, namespace, test/assertion count, and live/public probe, including proof the intended
  suites really ran. Distinguish protected `MemoryFileStore` proof from the real local-filesystem probe.
- Preserve the exact line `136 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Report every mock, fake, injected capability, stub, TODO, skeleton, skip, infrastructure gap, orphan process, and
  filesystem artifact. Explain why every injected capability is within the frozen seam.
- Classify every divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Include projection/event readback for Drafts, Accepted contributions, Quarantines, Review cases, holds, corrections,
  exact causal Model-spec revisions, systemic Source failure, terminal blocked correlation, fresh corrective-run
  linkage, and no-latent-Concept proof.
- Include the exact coverage-ledger proposal for the orchestrator, but do not edit the ledger:
  `EV-8 — Draft quarantine and Review cases: <implemented/partial/blocked>; 136 obligations, M covered, K uncovered; no latent landing + immutable review/corrective history read back <yes/no>.`
- Report your own missteps and anything not independently verified. Do not claim completion from a superficially green
  aggregate.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never
  horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive
  refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify returned values, event facts, projections, and linked ORC traces; preserve
the generated RED; run the spec-integrated inspection extension; do not commit, stage, or deploy unless explicitly
asked.
