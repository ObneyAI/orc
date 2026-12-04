# EV-9D — Authorized Question Review closure and fencing

**Parent:** [EV-9 — Evidence-bound CQ interventions](EV-9-evidence-bound-cq-interventions.md)  
**Type:** AFK  
**Blocked by:** EV-9C — satisfied  
**Status:** complete and independently inspected; all first-write, Replay, identity and fencing obligations accepted.

## What to build

Deliver the independent human Review-decision path for one exact run-owned Question. Trusted reviewer authorization,
reason, identity, replay and CAS must atomically record the decision and close even an empty-Producer Question, while
claimed work or attributed system failure blocks closure. Once either closure path lands, later intervention starts,
evaluations and automatic closes are fenced.

## Acceptance criteria

- [x] The public Review surface is deny-by-default, derives reviewer identity from trusted context, accepts only an
      exact open owning Question and a nonblank reason, and can record only `unanswerable`.
- [x] Review closure works with an empty Producer snapshot but rejects any claimed Producer from any evaluation and
      any attributed system failure.
- [x] Exact immutable-tuple replay is a successful no-op; changed identity facts conflict; simultaneous identical or
      conflicting decisions converge on the first durable account.
- [x] Dismissed/foreign/EV-8 Review facts cannot authorize CQ closure.
- [x] Closure atomically fences every later intervention start, evaluation and automatic close without suppressing
      attributable failure evidence.

## Blocked by

- EV-9C must land and pass independent `/inspect-orc`; use its real automatic-close and Producer lifecycle APIs.

## Compile-time public-surface RED rule

Direct missing public calls may create one bounded compile-time RED proving only surface absence. It covers no
behavioral obligation. Cycle zero lands the real boundary; the unchanged test must then reach assertion-level RED.
No reflection, fallbacks, placeholders or sentinels.

## Spec obligations covered

Exactly **19** stable IDs:

- `surface-actor.EvolutionCompetencyQuestionReview`
- `surface-provides.EvolutionCompetencyQuestionReview`
- `surface-exposure.EvolutionCompetencyQuestionReview`
- `entity-relationship.CompetencyQuestion.review_decisions`
- `entity-fields.CompetencyQuestionReviewDecision`
- `rule-failure.StartCompetencyQuestionIntervention.3`
- `rule-success.RecordCompetencyQuestionUnanswerableReviewDecision`
- `rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.1`
- `rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.2`
- `rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.3`
- `rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.4`
- `rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.5`
- `rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.6`
- `rule-entity-creation.RecordCompetencyQuestionUnanswerableReviewDecision.1`
- `rule-success.ReplayCompetencyQuestionUnanswerableReviewDecision`
- `rule-failure.ReplayCompetencyQuestionUnanswerableReviewDecision.1`
- `rule-failure.EvaluateCompetencyQuestion.3`
- `rule-failure.CloseUnanswerableQuestion.9`
- `invariant.CompetencyQuestionReviewIdentityIsReplayStable`

Current accounting is **19 obligations, 19 covered, 0 uncovered**. DET-E2E-208 independently accepts only the three
Review surface IDs, the Question-to-ReviewDecision relationship, the ReviewDecision fields, and first-write success.
The six first-write rejection IDs now correspond in order to authorization, nonblank reason, no system failure, no
claimed Producer, answerability not already false, and unique decision identity. DET-E2E-209 independently accepts
only authorization through missing, non-true and wrong-scope rejection plus one exact trusted control. DET-E2E-210
independently accepts only the nonblank-reason guard through closed-schema rejection of absent, malformed and
Unicode-space-only reasons plus one byte-preserved ` x ` control. Inspection repaired the discovered U+00A0 gap by
making the Review-specific schema and duplicate handler predicate recognize Unicode space characters without
normalizing accepted evidence. DET-E2E-211 independently accepts only the no-system-failure guard through paired
public journeys: a real EV-7 failure strictly below a completed Intervention focal rejects without effects, while
the same failure as a direct run-root sibling permits Review independently of Producer exhaustion. Mutation and a
late-failure CAS probe prove the guard and stale-snapshot fence; the distinct empty/no-focal ambiguity receives no
credit. DET-E2E-212 independently accepts only the no-claimed-Producer guard through one real reservation-bound
Start, exact Producer claim, public Evaluation and exact Intervention completion. The rejection is effect-free across
raw/live/catalog/Evaluation/run-nested/replay views; after completion Review succeeds while the latest catalog remains
partly available, proving Review does not require automatic-Close exhaustion. DET-E2E-213 independently accepts only
the already-unanswerable guard through a distinct second Review, an equivalent open control that succeeds with the
same still-unused identity, and a separate stale-snapshot Review race that loses Grain CAS. The answerability-guard
mutation lands the forbidden second decision and fails the tracer, while the Review-only surface remains green.
DET-E2E-214 independently accepts only the final first-write identity-exclusion guard through two otherwise-lawful
runs and Questions with every submitted tuple field changed except the reused decision identity. Rejection occurs
before clock or append with exact preservation, and a fresh-ID-only control succeeds. Its isolated guard mutation
lands two raw facts for one identity and fails `16 / 50`; a guard-order mutation remains green, so Replay routing is
not pinned. The concurrent same-identity safeguard and a no-credit cross-tenant shared-store probe distinguish
tenant-wide uniqueness from cross-tenant uniqueness. DET-E2E-215 independently accepts only the exact ReviewDecision
entity-creation obligation. Inspection strengthened
the generated public Grain tracer with a single-call injected-clock oracle, explicit separation of the command-derived
decision UUID from the store-owned UUIDv7 event identity, unique append IDs, and projection-paired preservation of
neighboring state. It passes twice at `1 / 35`; the Review-only surface passes at `13 / 455`; decision-identity and
reducer-body mutations fail before fresh-JVM restoration. A no-credit shared-store probe confirms tenant isolation.
DET-E2E-216 independently accepts only exact immutable-tuple Replay. The frozen public tracer passes twice at
`1 / 21`; the complete Review surface including a durable no-credit routing safeguard passes at `15 / 486`.
Inspection repaired one production deviation hidden by the original green: Replay now performs a tenant-scoped
Review-event-only identity read before any broad run/Question eligibility snapshot, and only zero identities enter
Record. Exact Replay returns stored fields with `:replayed? true` and public `:events []` while missing or throwing
authorization, decision-clock and append-hook capabilities remain untouched. Missing/different trusted reviewers and
duplicate identity facts fail closed before those capabilities. An identical first-delivery race still has one Grain
CAS winner and one conflict; the exact retry after the winner succeeds, but concurrency receives no Replay credit.
Disabling only the exact-tuple predicate causes the intended three Replay-result failures before byte-exact
restoration. Inspection also repaired DET-E2E-214's obsolete authorization count to `[1 0 1]`, preserving all other
identity-exclusion assertions, and verified the generic public adapter normalizes absent internal replay events to
`[]` without altering ordinary nonempty event vectors or IDs. `/weed` finds exact Replay aligned.
The remaining replay rejection rule, identity invariant, and the three post-close fences remain open for subsequent
tracer slices. The combined acceptance criteria stay unchecked until their separately owned failure/replay behavior
is propagated; DET-E2E-208's six-ID credit is recorded here independently of those broader checkboxes. The removed
`question.run = run` precondition was independently accepted as a specification tautology: run-scoped public lookup
rejects a foreign-run Question before the rule guard, while production retains its ownership checks as defense in
depth. The later no-DET-E2E-217 investigation similarly proved Replay's `exists existing` precondition redundant:
the exact replay predicate rejects absence, while a missing identity routes to first write. No unreachable Replay
test was generated; tending removed only that clause and renumbered the retained changed-tuple failure from `.2` to
`.1`. DET-E2E-217 independently accepts only that retained Replay failure through a public two-run tracer. A reused
decision identity conflicts after one tenant-scoped immutable Review-fact read when the lawful run/Question
coordinate, trusted reviewer UUID, or byte-exact reason changes; hostile mutable capabilities remain untouched and
the complete two-run state is unchanged. Exact Replay is the control, and closed-schema caller decision/action
fields receive no predicate credit. The tracer passed twice at `1 / 30`, the Review surface passed at `16 / 516`,
and independent coordinate, reviewer and reason predicate mutations each caused the intended failure before runtime
restoration. Case, NFC/NFD, Unicode-lookalike, missing-reviewer, duplicate-identity and foreign-tenant probes add no
credit. `/weed` finds alignment; Allium remains `912 / 912` with the warning-bearing `94`/`168` diagnostic baselines,
zero errors and zero findings. DET-E2E-218 independently accepts only the Review identity invariant. Its public Grain
tracer passes repeatedly at `1 / 40`, and the complete explicit Review surface passes at `17 / 556`. Two open
run-owned Questions race one decision identity so Grain CAS permits exactly one winner; a fresh identity closes the
loser, exact replay adds no fact, and every raw ReviewDecision agrees with live detail, list, run-nested and rebuilt
Question views. The pairwise invariant oracle rejects a synthetic duplicate-ID control. A second tenant on the same
physical store lawfully reuses the stable identity without visibility or mutation across the tenant boundary.
Narrowing only the CAS identity coordinate to the run lands both forbidden facts and fails `11 / 40` before
byte-exact restoration. `/weed` finds the tenant-scoped invariant aligned. Allium remains `912 / 912` with the
warning-bearing `94`/`168` diagnostic baselines and zero process findings. DET-E2E-219 then independently accepts
only `rule-failure.StartCompetencyQuestionIntervention.3`. Its public Review race passes repeatedly at `1 / 86`:
direct post-close Start rejects before mutable capabilities, a Start paused on the open snapshot loses the exact
tenant-scoped Grain CAS after Review lands, the complete raw/live/list/nested/rebuilt/catalog/Producer/reservation/tick
state remains unchanged, and an unrelated open run still starts. Removing the Review arm restores the exact five
assertion failures; broadening the closure match tenant-wide breaks only the unrelated-run control. A no-credit real
automatic-Close journey also rejects its stale Start, but that closure arm cannot be independently falsified through
lawful public state because automatic Close requires the catalog exhausted and the existing Producer-use CAS then
rejects the same Start independently. The arm remains exact run/Question defense-in-depth, not extra credit. `/weed`
finds Start's ordinary answerability guard and immutable-event CAS aligned. Allium remains `912 / 912`, with the
warning-bearing ontology `94` and all-spec `168` baselines and zero findings. Current accounting is EV-9D
`19 / 17 / 2` and EV-9 `106 / 99 / 7`; only the Evaluate and automatic-Close post-close fences remain.
DET-E2E-220 then independently accepts only `rule-failure.EvaluateCompetencyQuestion.3`. Its frozen public Review
race passes twice at `1 / 40`: direct evaluation rejects before policy/append effects, and a selected Evaluation
loses the exact tenant-scoped Grain CAS after Review without changing raw, live, list, nested, rebuilt, frontier,
catalog, Producer, reservation or tick state. Removing the Review arm restores exactly seven failures. A durable
no-credit public automatic-Close race prepares all lawful prerequisites before pausing an additional Evaluation;
the Close lands and the stale Evaluation conflicts with zero result append. Removing only that closure arm fails
the inspection tracer. An unrelated-run Review closure during target policy work does not invalidate the target;
tenant-global broadening fails that control. The combined bounded surface passes at `6 / 287`. Inspection corrected its own false probe:
an injected catalog capability referred to a different published behavior version, while the real default
capability reaches the lawful automatic-Close state. `/weed` finds the ordinary guard and exact ordered,
timestamp-independent run/Question fingerprint aligned. Allium remains `912 / 912`, with warning-bearing checks
`94` and `168` and zero process findings. Current accounting is EV-9D `19 / 18 / 1` and EV-9 `106 / 100 / 6`;
only the automatic-Close post-close fence remains.
DET-E2E-221 then independently accepts only `rule-failure.CloseUnanswerableQuestion.9`. The hardened public Grain
tracer passes repeatedly at `1 / 76`: the exact ordered four-recipe lifecycle makes automatic Close lawful, its
pre-append seam is reached exactly once, authorized Review lands, a fresh Close rejects before the seam, and the
stale selected Close loses tenant-scoped v3 CAS. Raw ontology facts and every ontology-owning or empty Grain
transaction remain unchanged alongside live, list, nested, rebuilt, Evaluation, catalog, Producer, reservation,
intake and tick views; an equivalent open control closes. Inspection found and repaired an oracle gap in the
original ontology-only raw snapshot, which had claimed without observing the transaction fence. It now excludes
only transactions whose complete cause set is non-domain ORC telemetry. Removing Review from only automatic Close's
snapshot/CAS causes exactly six failures before byte-exact restoration. The bounded related surface passes at
`9 / 419`; `/weed` finds the ordinary answerability guard and immutable Review-event coordinate aligned. Allium
remains plan `912 / 912`, warning-bearing checks `94` and `168`, zero errors and zero process findings. Final
accounting is EV-9D `19 / 19 / 0` and EV-9 `106 / 101 / 5`; EV-9I is unblocked.

## Handoff dependency

Propagate only after EV-9C inspection. EV-9I waits for this slice's real Review-decision and closure-fence projections.

## Do NOT touch

- Do not edit `specs/*.allium`, reuse EV-8 Review cases, waive failures, or rewrite evaluations.
- Do not use caller-supplied reviewer identity, reflection, generic conflicts, message matching, sleeps or bare appends.
- Do not make the integration slice green by weakening earlier generated contracts.

## Report back

- Report authorization, replay, race and all three post-close fence projections.
- Include `19 obligations, M covered, K uncovered` and every divergence/misstep.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify projections and returned values; preserve generated tests; do not commit,
stage, or deploy unless asked.
