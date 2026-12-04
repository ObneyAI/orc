# EV-9B — Reservation-bound Question intervention

**Parent:** [EV-9 — Evidence-bound CQ interventions](EV-9-evidence-bound-cq-interventions.md)  
**Type:** AFK  
**Depends on:** EV-9A — independently accepted  
**Status:** complete and independently inspected — all 27 stable obligations are durably covered; DET-E2E-194 closes
the semantic-recipe Intervention entity-fields and Complete-success delta.

## What to build

Bind one available frozen Producer to one exact positive EV-6 `cq-interventions` Budget reservation and its focal
child Execution trace before knowledge work starts. Persist the intervention's immutable target, baseline, Evidence
gap, recipe, closed scope, behavior version, input references and digest. On terminal evidence, derive the resulting
same-question evaluation, verdict, new attributable distinct Concepts, and completion time from durable projections.

This slice delivers start and completion end to end. It does not record Producer failure or close a Question.

## Acceptance criteria

- [x] Start requires the running owning run, latest owning evaluation, available owning Producer, exact reservation,
      and nonterminal reserved child trace.
- [x] Reservation and focal trace are each single-use across Producers; replay is stable and conflicting identity or
      foreign scope fails before focal work.
- [x] The public intervention projection records every immutable start fact before the delegated behavior executes.
- [x] Completion derives only the causally subsequent same-question evaluation and accepted contributions descended
      from the focal trace.
- [x] Unrelated graph growth, another Question's verdict, foreign contributions, caller-authored counts/results,
      failure evidence, stale evaluation, and replay cannot satisfy completion or progress.
- [x] Public reads agree with the EV-6 reservation, EV-7 failure, EV-8 contribution, and linked ORC trace projections.

## Dependency satisfied

- EV-9A passed independent `/inspect-orc` at `38 obligations, 38 covered, 0 uncovered`; this issue and its handoff use
  the accepted public catalog, Producer, exclusion, Question, Evaluation and Evolver-run APIs.

## Accepted Start-success checkpoint

- At the pre-replay checkpoint, fresh `/inspect-orc` accepted `29 obligations, 7 covered, 22 uncovered`: the Intervention relationship and entity
  shape, its three optional completion fields, Start success, and Start entity creation are covered. The eleven Start
  failures, Complete success and its nine failures, and the target-specific invariant remain uncovered.
- The public start binds the latest available Producer to one exact positive EV-6 reservation and running child trace,
  persists the complete immutable Intervention, and claims the projected Producer atomically.
- Durable race regressions reject focal cancellation, focal completion, and a newer Question evaluation between the
  eligibility read and append. Rejection leaves no Intervention and keeps the Producer available.
- Tenantless dispatch is forbidden before storage. The append seam and clock are injected capabilities with real
  defaults; a fixed clock is preserved exactly in the durable event and public projection.
- Accepted proof: combined EV-9B `6 tests / 134 assertions` twice; adjacent EV-6/EV-9A `17 / 293` twice; cache
  `1 / 27`. The warning-bearing Allium baseline remains 94 ontology diagnostics and 168 repository diagnostics,
  with zero errors and zero analysis findings.

## Accepted exact-replay checkpoint

- Fresh `/inspect-orc` accepted `rule-success.ReplayCompetencyQuestionIntervention`: an exact immutable-tuple retry
  returns the original stable Intervention identity with `:events []`, one durable start event, one projected
  Intervention and one claimed Producer.
- Independent effect probes observed zero append-seam and clock calls on replay. A changed execution trace failed
  closed without mutation, but the two replay-failure obligations remain uncovered until dedicated durable tracers.
- Accepted proof: replay `1 / 28` twice; prior EV-9B `6 / 134` twice; combined `7 / 162`; adjacent `17 / 293` twice;
  cache `1 / 27`.
- Fresh `/inspect-orc` also accepted the changed-tuple conflict, now
  `rule-failure.StartCompetencyQuestionIntervention.11`, at `1 / 31` twice. A
  mutation that omitted execution trace from the tuple failed exactly two assertions, then restored byte-for-byte.
  This test began green because the replay-success implementation had anticipated the conflict guard; the missed
  RED→GREEN cycle is recorded faithfully. Current accounting is `32 obligations, 9 covered, 23 uncovered`.
- Fresh `/inspect-orc` accepted `rule-failure.StartCompetencyQuestionIntervention.1`: a terminal owning run with an
  otherwise-eligible running focal child conflicts before append/clock effects and leaves event, Intervention and
  Producer state unchanged. The tracer passed at `1 / 39`; lifecycle-guard mutation produced exactly three intended
  failures before byte-for-byte restoration. Current accounting is `32 obligations, 10 covered, 22 uncovered`.
- Fresh `/inspect-orc` accepted `rule-failure.StartCompetencyQuestionIntervention.2`: a Question owned by run B is
  not found through run A's scoped public Start, with zero effects in either real run. The tracer passed twice at
  `1 / 61`; replacing only the foreign Question with A's owned Question produced seven intended failures before exact
  restoration. Current accounting is `32 obligations, 11 covered, 21 uncovered`. Failure `.3` remains EV-9D-owned.
- Fresh `/inspect-orc` accepted `rule-failure.StartCompetencyQuestionIntervention.4`: a real Producer frozen under
  run B/Question B is not found in run A/Question A's catalog, with zero effects or claims in either run. The tracer
  passed twice at `1 / 66`; Producer B→A sensitivity caused eight intended failures before exact restoration.
  Current accounting is `32 obligations, 12 covered, 20 uncovered`; failure `.5` is next.
- Fresh `/inspect-orc` accepted `rule-failure.StartCompetencyQuestionIntervention.5`: after the first Start claims a
  Producer, a second distinct reservation and running focal trace cannot reuse it. The tracer passed twice at
  `1 / 43`; swapping only to another available Producer produced six intended failures before exact restoration.
  Current accounting is `32 obligations, 13 covered, 19 uncovered`.
- Failure `.6` was a redundant ownership clause and could not be falsified through lawful state. Fresh inspection
  ratified `/tend` to the intended latest-evaluation guard, then accepted the existing deterministic evaluation-race
  tracer at `1 / 28`. Removing only the CAS latest-evaluation equality caused exactly three intended failures before
  byte-for-byte restoration. Current accounting is `32 obligations, 14 covered, 18 uncovered`.
- Fresh `/inspect-orc` accepted failure `.7`: an otherwise-valid Start cannot consume an owning-run reservation for
  `model-calls` instead of `cq-interventions`. The tracer passed twice at `1 / 40`, and the safe EV-9B aggregate passed
  at `13 / 442`. Changing only the dimension made Start valid and caused seven behavioral failures before exact
  restoration. The downstream reservation-positivity clause was then proven unreachable through lawful public state
  and removed with `/tend`; authoritative Reserve positivity remains. Current accounting is
  `31 obligations, 15 covered, 16 uncovered`.
- Fresh `/inspect-orc` accepted failure `.8`: a positive `cq-interventions` reservation bound to running focal child
  A cannot be consumed by distinct running sibling B. The focused tracer passed three times at `1 / 40`; the safe
  EV-9B aggregate passed at `14 / 482`. Changing only the supplied trace from B to A made Start valid and caused seven
  genuine behavioral failures before byte-for-byte restoration. The test began green because production already
  enforced the guard, so no implementation handoff was warranted. Current accounting is
  `31 obligations, 16 covered, 15 uncovered`.
- Fresh `/inspect-orc` accepted failure `.9` across both terminal seams. The already-completed exact-child precheck
  passed twice at `1 / 39`; the existing cancellation/completion race pair passed at `2 / 51`; combined proof was
  `3 / 90`, and the safe EV-9B aggregate was `15 / 521`. Removing only the initial status guard caused three
  precheck/effect failures; removing only the append-snapshot terminal fence caused six failures and let both invalid
  Starts land. Production was restored byte-for-byte. The new tracer began green, so no implementation handoff was
  warranted. Current accounting is `31 obligations, 17 covered, 14 uncovered`.
- Fresh `/inspect-orc` accepted failure `.10` after `/tend` removed its redundant execution-trace arm and retained
  reservation single-use as the canonical predicate. The public two-Producer tracer passed repeatedly at `1 / 40`,
  the EV-6 reservation-identity invariant at `1 / 46`, and the safe EV-9B aggregate at `16 / 561`. Removing both
  equivalent production defenses let the invalid second Start append, project, and claim Producer B, causing four
  failures; exact restoration returned green. The spec-only correction preserved plan 924 and every ordinal. Current
  accounting is `31 obligations, 18 covered, 13 uncovered`.
- A fresh `/inspect-orc` then accepted the faithful Start/Create/Replay router tend. Absence guards the ten genuine
  new-Start predicates; presence guards the exact immutable replay tuple; conditional internal triggers preserve
  explicit Create success/entity creation and Replay success without fake discriminator failures. The Start, Replay,
  and changed-tuple tracers passed at `1 / 30`, `1 / 28`, and `1 / 31`; the safe EV-9B aggregate passed twice at
  `16 / 561`. Plan moved `924 → 923`. Current accounting is `30 obligations, 19 covered, 11 uncovered`.

## Accepted Complete-success checkpoint

- The unchanged public tracer advanced from the missing-surface compile RED through assertion RED to GREEN without
  changing its generated contract. It derives the unique causally later same-run/same-Question descendant Evaluation,
  persists the resulting verdict and server clock, counts distinct accepted descendant Concepts, completes every
  public Producer occurrence, and preserves immutable Intervention and evaluation lineage.
- Fresh `/inspect-orc` found and repaired three genuine defects before acceptance: semantic replay that ignored command
  identity, terminal selection that rejected lawful intermediate `:running` re-tick bookends, and duplicate in-process
  clock/seam allocation under simultaneous completion. Exact command replay now recovers only the identical tuple;
  changed identity or tuple conflicts, while tenant-scoped event-store CAS remains the cross-process authority.
- Adversarial probes covered zero/multiple/cyclic/missing Evaluation lineage, Question-wide versus unrelated failure
  scope, unresolved contribution joins, distinct-Concept deduplication, stale snapshot interleavings, exact replay,
  same-coordinate concurrency, closed schemas, raw event identity/tags, and every Producer projection. Lineage, CAS,
  and reducer mutations each failed for the intended reason and were restored exactly.
- Accepted proof: unchanged tracer twice at `1 / 43`; safe EV-9B aggregate `17 / 604`; ontology Allium baseline
  `94 = 89 information + 5 warnings`; repository baseline `168 = 135 information + 33 warnings` across 12 specs;
  zero errors and zero process findings. Main-thread inspection independently reran the tracer, aggregate, Allium, code
  read, hashes, and hygiene gates. Current accounting is `30 obligations, 20 covered, 10 uncovered`.

## Accepted Complete-failure checkpoint `.1`

- A fresh public Complete command against an already-completed Intervention conflicts specifically because
  `completed_at` is non-null, before the injected clock or append seam. The original completion event remains
  byte-identical with its original command tag, and the Question, Producer, Intervention, Evaluation, reservation,
  and contribution projections do not move.
- The propagated tracer began green against the accepted implementation, so no JIT handoff or production change was
  warranted. Exact same-command replay sensitivity became successful zero-event recovery and caused exactly three
  intended failures, proving the fresh-command distinction; restoration was byte-for-byte.
- Fresh `/inspect-orc` accepted the tracer unchanged twice and after restoration at `1 / 38`; the safe EV-9B aggregate
  passed at `18 / 642`. Main-thread inspection independently re-read and reran the focused tracer. Current accounting
  is `30 obligations, 21 covered, 9 uncovered`.

## Complete-failure reachability checkpoint `.2`

- `rule-failure.CompleteCompetencyQuestionIntervention.2` requires an incomplete Intervention whose owning Producer
  is no longer `claimed`. A public-state audit found no lawful way to construct that state yet: the accepted Start
  API is the only public transition from `available` to `claimed`, and the accepted Complete API is the only public
  transition from `claimed`, directly to `completed` while also completing the Intervention.
- The specified Refuse transition belongs to EV-9C and applies only to an `available` Producer, so it cannot make a
  started Intervention's claimed Producer ineligible. EV-9C's specified RecordFailure transition is the exact missing
  producer: it will move the claimed owning Producer to `failed` from durable descendant failure evidence while the
  Intervention remains incomplete.
- No public Refuse or RecordFailure command, closed command schema, event reducer, or interface wrapper exists in the
  accepted implementation. Bare appends, projection mutation, private-handler calls, mocks, and speculative EV-9C
  surfaces would manufacture an impossible fixture, so no tracer, checklist item, or handoff was created. Obligation
  `.2` remains uncovered and current accounting remains `30 obligations, 21 covered, 9 uncovered`; return to it after
  EV-9C's real RecordFailure API lands and is independently inspected. Continue EV-9B with reachable failure `.4`.

## Accepted Complete-failure checkpoint `.3`

- Complete rejects a distinct successful same-run sibling trace specifically as `wrong-focal-trace` while the real
  Intervention remains incomplete, its Producer remains claimed, its exact focal is successful, and one causally
  later descendant Evaluation is available. Rejection occurs before clock/append effects and preserves the complete
  event history plus Question, Producer, Intervention, Evaluation, reservation, contribution, and both tick views.
- The propagated tracer began green, so no handoff or production change was warranted. Changing only the submitted
  trace from sibling to the exact focal produced lawful completion and exactly ten intended failures, then restored
  byte-for-byte.
- Fresh `/inspect-orc` accepted the tracer unchanged twice and after restoration at `1 / 43`; the safe EV-9B aggregate
  passed at `19 / 685`. Main-thread inspection independently re-read and reran the focused tracer. Current accounting
  is `30 obligations, 22 covered, 8 uncovered`; `.2` remains parked for EV-9C and `.4` is next.

## Accepted Complete-failure checkpoint `.4`

- A real focal workflow reserves and Starts the exact Intervention, then terminates with an ordinary deterministic ORC
  code failure. Complete rejects its exact terminal trace as `focal-not-successful` while the Intervention is incomplete
  and Producer claimed, before clock/append effects and without changing any durable fact or public projection.
- Fresh inspection strengthened the tracer to prove the ORC failure creates no ontology system-failure evidence, so
  this remains the terminal-success guard rather than the later Question-wide failure guard. Changing only failure to
  success advanced precisely to `ambiguous-resulting-evaluation` and caused three intended failures.
- Fresh `/inspect-orc` accepted the repaired tracer twice at `1 / 40`; the safe EV-9B aggregate passed at `20 / 725`.
  Main-thread inspection independently reran the repaired tracer. Current accounting is `30 obligations, 23 covered,
  7 uncovered`; `.2` remains parked for EV-9C and `.5` is next.

## Accepted Complete-failure checkpoint `.5`

- Three isolated real journeys establish zero, two, and one qualifying same-run/same-Question Evaluation facts. Each
  qualifying trace is a distinct strict focal descendant, each durable Evaluation fact follows the unique focal-success
  terminal fact, and no cancellation or ontology system-failure evidence preempts the cardinality guard.
- Zero and two reject specifically as `ambiguous-resulting-evaluation` before effects with immutable raw/public state;
  one completes lawfully. Two-to-one sensitivity produced seventeen intended failures and the expected completion
  event/projection effects before byte-exact restoration.
- Fresh `/inspect-orc` strengthened raw Start, Evaluation identity, lineage, cancellation, immutable-control, and Grain
  transaction-envelope assertions. The final tracer passed at `1 / 163`, the safe EV-9B aggregate passed at `21 / 888`,
  and main-thread inspection independently reran the repaired tracer. Current accounting is `30 obligations, 24 covered,
  6 uncovered`; `.2` remains parked, `.6`–`.8` enter redundancy audit, `.9` and the target invariant remain afterward.

## Complete-helper redundancy checkpoint

- The non-null `resulting_question_evaluation(intervention, execution_trace)` helper already denotes only the unique
  Evaluation whose run and Question match the Intervention, whose trace is a strict focal descendant, and whose durable
  fact follows the focal terminal fact. A counterexample to any of the former run, Question, or causal-order guards
  therefore contradicts the helper definition rather than describing a lawful public state.
- The three duplicate guards were removed without weakening the helper comments or the intended fail-closed completion
  behavior. No tracer was generated for unreachable clauses. Production's explicit filtering remains useful defensive
  implementation, but it does not make those restatements separate observable obligations.
- Former Complete failures `.6`–`.8` are gone; former `.9`, the Question-wide system-failure rejection, is now `.6`.
  The ontology plan moved `923 → 920`; diagnostics remain `94 = 89 information + 5 warnings`, with zero errors and zero
  process findings. Current accounting is `27 obligations, 24 covered, 3 uncovered`: parked `.2`, current `.6`, and
  `invariant.CompetencyQuestionProgressIsTargetSpecific`.

## Accepted Complete-failure checkpoint `.6`

- One real Question owns two exact public Start-created Interventions. A has a terminal-success focal and one unique
  causal descendant Evaluation; B has a real failed node. A public same-run failure outside both focal subtrees is
  durable before Complete and does not block A from sampling its clock and reaching the append fence.
- Recording B's failure through the public EV-7 boundary at that fence is the only completion-snapshot delta, so stale
  Complete loses exact CAS. Fresh Complete rejects `question-system-failure` before effects. No completion or rejected-
  command fact lands, and the entire Question/Producer/Intervention/Evaluation aggregate plus reservations,
  contributions, and ticks remain exact.
- Fresh `/inspect-orc` accepted the unchanged tracer twice and after restoration at `1 / 63`; replacing B's fence
  failure with exact replay of the unrelated failure made A complete lawfully and caused fourteen intended failures.
  The safe EV-9B aggregate passed at `22 / 951`, and main-thread inspection independently reran the focused tracer.
  At this checkpoint accounting was `27 obligations, 25 covered, 2 uncovered`: parked `.2` and the target-specific invariant.

## Accepted target-specific progress checkpoint

- One real public Intervention completes from its exact focal trace after two accepted contributions create two
  distinct Concept identities. A same-run sibling baseline contribution is excluded from the derived count.
- Exact attempt and draft retries are zero-event and leave projections stable. Moving only the second extraction to
  the run-root sibling changes the derived count from two to one and breaks the intended lineage and result claims.
- Fresh `/inspect-orc` strengthened raw event/schema, tenantless authorization, returned-versus-landed fact,
  contribution, immutable aggregate, reservation, tick, and Evaluation-lineage assertions. It accepted the tracer
  twice and after restoration at `1 / 80`; the safe EV-9B aggregate passed at `23 / 1031`.
- At this checkpoint accounting was `27 obligations, 26 covered, 1 uncovered`: only parked Complete failure `.2`,
  which required EV-9C's real claimed-to-failed Producer transition.

## Accepted Complete-failure checkpoint `.2`

- The accepted EV-9C public RecordFailure boundary moves the exact Start-claimed owning Producer to `failed` from one
  durable same-run failure at the Intervention focal trace while leaving the Intervention incomplete. Fresh Complete
  therefore rejects specifically as `producer-not-claimed` before completion-clock or append-seam effects.
- The tracer proves the raw event history and public Question, every Producer occurrence, Intervention, reservation,
  contribution, focal tick, ExecutionFailure, Producer-failed event, and absence of completion facts remain exact.
  Omitting only RecordFailure keeps the Producer claimed and advances Complete to the later `focal-not-successful`
  guard, causing exactly five intended failures without fabricated state.
- Fresh `/inspect-orc` accepted the unchanged SHA-256
  `cdda5c82ae2741eb291558fd5e592bff09fede997353372bb41ba8d415208741` twice at `1 / 45`; the explicit safe EV-9B
  plus DET188/DET189 aggregate passed at `25 / 1123`. At that checkpoint accounting was
  `27 obligations, 27 covered, 0 uncovered`.

## Exact-semantic-recipe completion carry-forward delta

The later EV-9C automatic-close reachability prototype proved that the accepted Complete behavior left an
unreachable moving frontier: its required resulting evaluation created fresh available occurrences of unchanged
recipes. The ratified repair expands `rule-success.CompleteCompetencyQuestionIntervention`: the completion fact must
also project and replay completed status onto later available occurrences of the same run-owned Question only when
their explicit semantic-recipe versions match and their reconstructed canonical bodies are byte-identical. The
existing input digest remains evaluation-bound; the semantic digest is only an index/integrity check. Reconstruction
uses immutable frozen Producer/catalog/frontier and durable referenced facts, requires every ledger-backed reference
to resolve exactly once with its expected kind and eligibility, and fails closed otherwise. Claimed or failed work is
never overwritten, and changed semantic input stays available. The prior Complete tracer remains valid evidence for baseline/result/progress derivation,
but it does not prove this added observable result. Current accounting is therefore
`27 obligations, 25 covered, 2 uncovered` until the expanded entity-fields and rule-success obligations are re-propagated and accepted.

## Semantic-recipe prerequisite RED checkpoint

DET-E2E-194 reuses the accepted public Complete journey and adds one narrow tracer over the real published focal and
evaluation workflows. The baseline Producer and its corresponding later occurrence have distinct evaluation-scoped
identities and equal Producer kind, behavior identity/version, closed scope, and ordered input references. The tracer
reached assertion RED before carry-forward, however, because their server-derived `input-digest` values differ. Fresh
`/inspect-orc` added direct assertions for those five equal coordinates and proved the complete Producer records differ
only by expected evaluation-scoped identities plus the digest. The strengthened tracer reproduced twice at
`1 test / 50 assertions / 1 failure / 0 errors`, with exact tuple equality as the only failure.

This is not model variance or a test-fixture substitution. Production currently derives each candidate digest from
the whole canonical catalog-policy input, which includes the evaluation-scoped Producer-input frontier identity and
evaluation trace. Two different evaluations therefore cannot produce the exact digest equality that the then-ratified
carry-forward tuple required, even when the semantic Producer inputs are unchanged. The unchanged test retains the
public projection and durable-replay completion assertions behind that explicit tuple precondition; they have not yet
executed and receive no coverage credit. Accounting remains `27 obligations, 25 covered, 2 uncovered` pending
the now-ratified separate semantic-recipe identity implementation. The source of truth preserves `input-digest`, adds
explicit semantic-recipe version/digest fields to Producer and Intervention, and requires exact canonical-body bytes
rather than trusting digest equality. The opposite temporal order belongs to reopened EV-9A
`rule-success.EvaluateCompetencyQuestion` and DET-E2E-195 rather than being inferred from this tracer.

## Translated semantic-identity RED checkpoint

The ratified refinement replaces DET-E2E-194's impossible evaluation-bound tuple prerequisite with one explicit
semantic-identity tracer. The existing public focal-plus-later-evaluation journey lawfully selects its non-ledger-backed
`remodel-and-extract` occurrence, requires exactly one matching later occurrence, independently reconstructs both
complete immutable semantic recipe bodies with the fixed `semantic-recipe-v1` version, proves distinct canonical byte
arrays equal, and independently recomputes the expected digest while evaluation-scoped Producer identities and
`input-digest`s remain distinct. Its exact run
is `1 test / 59 assertions / 5 failures / 0 errors`: only the absent Producer version, absent Producer digest, absent
Intervention semantic snapshot, absent live carry-forward, and absent replay carry-forward fail. The remaining 54
assertions pass. DET-E2E-194 remains unchecked with no coverage credit; ledger-backed resolution, collision,
changed/unresolved input, claimed/failed preservation, and the future-evaluation ordering remain later vertical
cycles rather than claims of this first test.

## Ledger-backed semantic-identity safeguard

The first live-order tracer was subsequently independently accepted twice at `1 / 59`. The next smallest
DET-E2E-194 cycle selects the lawful ledger-backed `reconcile-attributed-inputs` Producer through the same public
evaluation and Complete journey. Its independent oracle reconstructs the ordered exact frozen referenced facts,
fixed version, canonical body, distinct-but-equal bytes, and digest from public immutable state; raw Producer and
Intervention facts, live projection, and durable replay must agree. Table-driven replay histories then change only
the later frozen frontier: missing, duplicate, wrong-kind, and wrong-eligibility resolution each fails closed as
available, while changing only `semantic-payload-hash` retains completion because that stored index is excluded from
the canonical body. The safeguard begins green at `1 / 57`. A reversible mutation that weakened exact-once
resolution to accept any nonempty match made only the duplicate case complete incorrectly before the production
file was restored byte-for-byte. Digest-collision exact-body checking, changed canonical input, claimed/failed
preservation, and the DET-E2E-195 future-evaluation order remain pending. DET-E2E-194 therefore stays unchecked and
the EV-9B accounting remains `27 obligations, 25 covered, 2 uncovered`.

## Semantic-digest collision safeguard

The next DET-E2E-194 cycle drives the same public focal, Evaluation, Start, Complete, raw-event, projection, and replay
boundaries with a real second authorized Evaluation whose `remodel-and-extract` recipe changes exactly the canonical
Evidence gap. The normal real-hash journey leaves that later occurrence available. The replay adversary changes only
the two Producer semantic digests and the baseline Intervention snapshot to one test-controlled collision, scopes the
hash override to the completion reducer, records both unequal bodies passing integrity, and independently proves their
canonical bytes differ. The safeguard is green at `1 / 55`. Removing both exact-body and exact-byte comparison makes
only the collided later-status assertion fail before byte-exact reducer restoration. There are no generated mocks,
stubs, TODOs, or skeletons; the sole double is the recorded replay-only hash collision because production exposes no
semantic-recipe-specific hash capability. Changed ledger-backed canonical payload, claimed/failed preservation, and
the DET-E2E-195 future-evaluation order remain pending. DET-E2E-194 stays unchecked and accounting remains
`27 obligations, 25 covered, 2 uncovered`.

## Changed ledger-backed canonical-input safeguard

The next DET-E2E-194 cycle keeps Evidence gap, Producer kind, behavior identity/version, closed scope, run, Question,
and semantic-recipe version equal while changing ledger-backed input through lawful immutable history. After the
baseline `reconcile-attributed-inputs` Producer is claimed, a second real published extraction is reconciled through
the authorized attempt and attributed-draft commands before the second authorized Evaluation. Because the ledger is
immutable and cumulative, the later Producer retains every earlier UUID reference in relative order and adds one new
accepted-Concept contribution reference plus one new attributed-Relationship reference; it never pretends that an
existing reference's canonical payload mutated. Both added references resolve exactly once from the raw frozen
frontier and carry new canonical payloads. Independent reconstruction proves that only ordered `input-references` and
their exact `referenced-inputs` differ between the canonical bodies, so their canonical bytes and real semantic
digests differ while all other semantic coordinates remain equal.

The complete public Grain/ORC journey, raw Producer and Intervention facts, both raw frozen frontiers, live Question
projection, sole durable completion fact, and reducer replay pass at `1 test / 61 assertions`. A reversible reducer
mutation preserves each full body's own stored-digest integrity check but ignores only the two ledger-input fields and
their necessarily unequal cross-Producer digest index. Exactly the live and replay status assertions then fail: the
changed later Producer falsely becomes completed while the other 59 assertions remain green. Production returns
byte-for-byte to `f81161f7a2b054ed4142ff3c4a147f6f306ff1f885973a731ad432fae9ac315e`. There are no mocks,
stubs, TODOs, skeletons, bare appends, or mutable-history substitutions. Claimed/failed preservation and DET-E2E-195's
future-evaluation order remain pending, so DET-E2E-194 stays unchecked and accounting remains
`27 obligations, 25 covered, 2 uncovered`.

## Claimed/failed lifecycle-CAS safeguard

The final DET-E2E-194 cycle proves that carry-forward is a lifecycle compare-and-set rather than an unconditional
semantic match. The public claimed history starts the causally later exact recipe in a gate-held focal, then completes
the baseline through the authorized public boundary while the later Producer is already `claimed`; live projection
and ordinary replay both preserve it. A second isolated history claims the same exact domain occurrence, runs a real
failing focal, records its durable ExecutionFailure, and advances it to `failed` through authorized RecordFailure.
Because that failure correctly makes a same-history Complete ineligible, the test runs the failure history first and
then obtains a genuine later-UUIDv7 completion fact from a second domain-identical public history. Direct reducer replay
adds that unmodified fact after the unmodified failure history; it completes only the exact baseline Producer and
preserves the already-failed later occurrence.

The two isolated stores bind only the server's existing UUID capability while RunEvolution authors their one stable
Source-pass identity. Assertions prove identical run, Question, evaluation ordering, Producer/Catalog,
Intervention/reservation, focal, semantic version/body/digest, and raw-event selectors. Their frontier-bound
`input-digest`s may differ and are explicitly excluded from semantic identity. The first run exposed two harness bugs:
uncontrolled Source-pass UUIDs invalidated the cross-history selector premise, and a uniqueness oracle conflated the
failing leaf with its failing parent sequence. Both were corrected before behavior was interpreted.

Fresh final `/inspect-orc` hardened the UUID seam to fail unless public RunEvolution consumes it exactly once for the
sole Source pass. The corrected test passes twice and after mutation restoration at `1 test / 106 assertions`. Removing only the
`available` guard produces exactly `103 pass / 3 fail`: claimed is overwritten in live projection and ordinary replay,
and failed is overwritten in later-fact replay. Production returns byte-for-byte to
`f81161f7a2b054ed4142ff3c4a147f6f306ff1f885973a731ad432fae9ac315e`; the complete five-test DET-E2E-194 matrix passes
at `5 / 338`, and the explicitly enumerated safe EV-9B surface passes at `28 / 1373`. This closes `entity-fields.CompetencyQuestionIntervention` and
`rule-success.CompleteCompetencyQuestionIntervention`, so current EV-9B accounting is
`27 obligations, 27 covered, 0 uncovered`. DET-E2E-195's completion-before-future-evaluation order remains separate
under EV-9A.

## Compile-time public-surface RED rule

Direct missing public calls may create one bounded compile-time RED proving only surface absence. It covers no
behavioral obligation. Cycle zero lands the real boundary; the unchanged test must then reach assertion-level RED.
Reflection, fallbacks, placeholders, and sentinels are forbidden.

## Spec obligations owned

Exactly **27** stable IDs after redundant guards and non-public Start/Replay discriminator failures were removed:

- `entity-relationship.CompetencyQuestion.interventions`
- `entity-fields.CompetencyQuestionIntervention`
- `entity-optional.CompetencyQuestionIntervention.resulting_verdict`
- `entity-optional.CompetencyQuestionIntervention.new_distinct_concepts`
- `entity-optional.CompetencyQuestionIntervention.completed_at`
- `rule-success.StartCompetencyQuestionIntervention`
- `rule-failure.StartCompetencyQuestionIntervention.1`
- `rule-failure.StartCompetencyQuestionIntervention.2`
- `rule-failure.StartCompetencyQuestionIntervention.4`
- `rule-failure.StartCompetencyQuestionIntervention.5`
- `rule-failure.StartCompetencyQuestionIntervention.6`
- `rule-failure.StartCompetencyQuestionIntervention.7`
- `rule-failure.StartCompetencyQuestionIntervention.8`
- `rule-failure.StartCompetencyQuestionIntervention.9`
- `rule-failure.StartCompetencyQuestionIntervention.10`
- `rule-failure.StartCompetencyQuestionIntervention.11`
- `rule-success.CreateCompetencyQuestionIntervention`
- `rule-entity-creation.CreateCompetencyQuestionIntervention.1`
- `rule-success.ReplayCompetencyQuestionIntervention`
- `rule-success.CompleteCompetencyQuestionIntervention`
- `rule-failure.CompleteCompetencyQuestionIntervention.1`
- `rule-failure.CompleteCompetencyQuestionIntervention.2`
- `rule-failure.CompleteCompetencyQuestionIntervention.3`
- `rule-failure.CompleteCompetencyQuestionIntervention.4`
- `rule-failure.CompleteCompetencyQuestionIntervention.5`
- `rule-failure.CompleteCompetencyQuestionIntervention.6`
- `invariant.CompetencyQuestionProgressIsTargetSpecific`

## Handoff dependency

Propagate after EV-9A inspection, then write the handoff from EV-9A's actual public command/query/event/projection
shapes. EV-9B's terminal API is independently accepted, so EV-9C core may proceed from those real facts now.
Complete failure `.2` was a reverse integration dependency. EV-9C has now landed and independently inspected the real
`RecordCompetencyQuestionProducerFailure` public API, so propagate `.2` from that actual claimed-to-failed transition;
do not fabricate state or treat `.2` as a blocker on later EV-9C work.

## Do NOT touch

- Do not edit `specs/*.allium`, recompute catalog membership, or use legacy ontology-wide CQ state.
- Do not count total graph growth or accept caller-authored completion facts.
- Do not mint another budget/root Execution, reuse a reservation/trace, or suppress EV-7 failure evidence.
- Do not use reflection, missing-boundary fallbacks, bare appends, sleeps, or weakened generated assertions.

## Report back

- Report exact start/completion events, projections, reservation, contributions, failures and trace evidence.
- Include `27 obligations, M covered, K uncovered` and every divergence/misstep.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify projections and returned values; preserve generated tests; do not commit,
stage, or deploy unless asked.
