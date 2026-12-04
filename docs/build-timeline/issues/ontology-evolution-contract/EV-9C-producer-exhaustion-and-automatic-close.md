# EV-9C — Producer exhaustion and automatic Question closure

**Parent:** [EV-9 — Evidence-bound CQ interventions](EV-9-evidence-bound-cq-interventions.md)  
**Type:** AFK  
**Depends on:** EV-9B — satisfied by independently accepted Complete success  
**Status:** in progress; RecordFailure success and its three failure guards, automatic Close success, and Close guards through Question-wide system-failure are independently inspected.

## What to build

Give frozen Producers durable failure outcomes and close an open Question automatically only after a completed
no-growth/no-improvement focal intervention whose exact resulting evaluation remains latest and whose frozen Producer
set is honestly exhausted by completion. Producer identity and membership remain evaluation-scoped, but a durable
completion carries to later available occurrences on the same run-owned Question only when the explicit
semantic-recipe version matches and exact reconstructed canonical bodies are byte-identical. The semantic digest is
only an index/integrity check; the existing input digest remains evaluation-bound. Frozen-fact reconstruction must
resolve every ledger-backed reference exactly once with its expected kind and eligibility or fail closed. It never
overwrites claimed or failed work. Attributed system failure remains failure evidence and blocks unanswerability.

## Acceptance criteria

- [ ] Attributed Producer failure is joined by exact run/question/Producer/intervention trace and never becomes domain
      unanswerability evidence.
- [ ] Automatic close requires zero target progress, latest causal resulting evaluation, every candidate completed,
      no claimed Producer anywhere on the Question, and no attributed system failure.
- [ ] Projection creation, live completion, rebuild, and replay derive completed status for later available
      exact-semantic-recipe occurrences from the durable Intervention-completion fact in either temporal order;
      claimed and failed work is preserved, while changed canonical semantic input remains available.
- [ ] Available/claimed/failed Producers, exclusions, stale evaluations, unrelated growth, foreign failure/contribution, and
      concurrent frontier changes cannot satisfy exhaustion.
- [x] Close/replay/CAS produces one immutable automatic account and fences duplicate automatic closure.

## Dependency satisfied

- EV-9B Complete success has landed and passed independent `/inspect-orc`; use its real intervention terminal facts.
- EV-9B Complete failure `.2` is a later reverse integration proof of this slice's real RecordFailure API. It does
  not block RecordFailure or automatic-close implementation here.

## Compile-time public-surface RED rule

Direct missing public calls may create one bounded compile-time RED proving only surface absence. It covers no
behavioral obligation. Cycle zero lands the real boundary; the unchanged test must then reach assertion-level RED.
No reflection, fallbacks, placeholders or sentinels.

## Spec obligations covered

Exactly **17** stable IDs:

- `entity-optional.CompetencyQuestion.answerable_by_landed_graph`
- `rule-success.RecordCompetencyQuestionProducerFailure`
- `rule-failure.RecordCompetencyQuestionProducerFailure.1`
- `rule-failure.RecordCompetencyQuestionProducerFailure.2`
- `rule-failure.RecordCompetencyQuestionProducerFailure.3`
- `rule-success.CloseUnanswerableQuestion`
- `rule-failure.CloseUnanswerableQuestion.1`
- `rule-failure.CloseUnanswerableQuestion.2`
- `rule-failure.CloseUnanswerableQuestion.3`
- `rule-failure.CloseUnanswerableQuestion.4`
- `rule-failure.CloseUnanswerableQuestion.5`
- `rule-failure.CloseUnanswerableQuestion.6`
- `rule-failure.CloseUnanswerableQuestion.7`
- `rule-failure.CloseUnanswerableQuestion.8`
- `rule-failure.CloseUnanswerableQuestion.10`
- `rule-failure.CloseUnanswerableQuestion.11`
- `invariant.CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest`

## Inspection accounting

`17 obligations, 17 covered, 0 uncovered`.

The former `question.run = run` Close precondition was removed as a non-observable tautology: the public boundary's
run-scoped Question lookup rejects a foreign-run Question before the selector can evaluate that clause. The remaining
Close failures were renumbered by current source order. EV-9C owns current `.1`–`.8`, `.10`, and `.11`; EV-9D owns
current `.9`. Production keeps its scoped lookup and selector ownership check as defense in depth.

The ratified removal of post-admission Producer refusal is also reconciled in implementation. DET-E2E-193 proves the
complete four-recipe public and raw Producer shapes omit the removed placeholder, version-7 replay does not retain a
compatibility field, and Source-pass refusal remains separate. This closes implementation drift in EV-9A's already
covered `entity-fields.CompetencyQuestionProducer`; it is not an additional EV-9C obligation or coverage increment.

The automatic-close reachability prototype proved that completion-only exhaustion without carry-forward creates an
unreachable moving frontier: each completion requires a later evaluation whose evaluation-scoped catalog starts
fresh. The ratified versioned semantic-recipe carry-forward repair expands the meaning of the existing
`rule-success.CompleteCompetencyQuestionIntervention` and
`invariant.CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest` obligations without creating a new ID.
The two added required fields expand the existing Producer and Intervention entity-fields obligations rather than
creating new stable IDs. Therefore the plan and slice accounting remain unchanged until propagated behavior earns
coverage.

- Covered: `rule-success.RecordCompetencyQuestionProducerFailure`. DET-E2E-188 drives the real EV-9B Start boundary,
  a published failing ORC focal workflow, the public EV-7 ExecutionFailure boundary, and the public EV-9C command.
  Independent inspection verified exact returned-versus-landed event identity, schema/tags, tenant scope, focal lineage,
  immutable neighboring projections, every public Producer occurrence, exact-failure sensitivity, and one-winner CAS.
- Covered: `rule-failure.RecordCompetencyQuestionProducerFailure.1`. DET-E2E-190 first drives that accepted journey so
  the exact Producer becomes failed, then proves a distinct otherwise-identical command rejects
  `producer-not-claimed` with no events or effects and complete raw/public aggregate immutability. Omitting only the
  first transition leaves the Producer claimed and makes the second command succeed.
- Covered: `rule-failure.RecordCompetencyQuestionProducerFailure.2`. DET-E2E-191 establishes two distinct real runs,
  each with its own public reservation-bound Intervention, published failed focal trace, and durable EV-7 failure,
  then proves run B's failure cannot fail run A's Producer. Independent inspection verified `failure-run-mismatch`,
  zero Producer-failed facts, exact preservation of both complete aggregates, and omission-only success with run A's
  lawful focal failure identity.
- Covered: `rule-failure.RecordCompetencyQuestionProducerFailure.3`. DET-E2E-192 establishes one claimed Producer's
  exact failed focal and a separate failed same-run sibling outside that subtree through published ORC workflows and
  the public EV-7 failure boundary. The sibling failure rejects `failure-outside-focal` with exact raw/public aggregate
  preservation and zero Producer-failed facts; changing only the submitted failure identity to the focal failure
  succeeds and lands one Producer-failed fact plus its exact Grain transaction envelope.
- Covered: `entity-optional.CompetencyQuestion.answerable_by_landed_graph` and
  `rule-success.CloseUnanswerableQuestion`. DET-E2E-196 drives the complete four-Producer public history and proves
  one exact server-derived immutable automatic account agrees across the command result, raw event, live Question,
  the full Question nested under the run query, and durable replay at `answerable-by-landed-graph=false`. Independent
  inspection strengthened the stale whole-run oracle, verified related-versus-unrelated Evaluation CAS, exact replay
  and changed-identity duplicate behavior, repaired frozen-catalog result-digest integrity after a truncation attack,
  and restored a sensitivity mutation before accepting the two obligations.
- Covered: `rule-failure.CloseUnanswerableQuestion.1`. DET-E2E-197 establishes two real held runs and a same-run sibling
  Question, then proves each half of `intervention.run = run and intervention.question = question` through the public
  boundary. Run-scoped Question lookup and Question-scoped Intervention lookup reject the false conjuncts before any
  append; one-field controls close only the exact owned targets. The selector's explicit mismatch branches remain
  defense in depth and are not overclaimed as independently reachable branch coverage.
- Covered: `rule-failure.CloseUnanswerableQuestion.2`. DET-E2E-198 completes three of the four admitted semantic
  recipes while leaving the exact latest target Intervention incomplete. The identical public Close command rejects
  with `completion-not-found-or-ambiguous`, preserves the complete raw/public aggregate with no appended transaction,
  and succeeds only after the target completes through the real public Complete boundary. Returned data, raw fact,
  live Question, run-nested Question and durable replay agree after success; immutable Intervention input and submitted
  Close identities remain fixed. Fresh `/inspect-orc` passed the tracer at `1 / 65`, and `/weed` found no divergence.
- Covered: `rule-failure.CloseUnanswerableQuestion.3`. DET-E2E-199 lands a new accepted Concept through published
  extraction and public reconciliation after the causal Evaluation, then proves Complete derives `1` only for that
  exact focal subtree and Close rejects `new-distinct-concepts` without effects. Its lawful control lands equivalent
  real growth under a sibling focal subtree; Complete derives sibling `1` and target `0`, and the target closes with
  exact returned/raw/live/nested/replay agreement. Fresh `/inspect-orc` rejected the original empty control, hardened
  the tracer, reproduced it twice at `1 / 108`, and made a run-wide-count mutation fail at `9 / 108` before exact
  production restoration. `/weed` found no divergence.
- Covered: `rule-failure.CloseUnanswerableQuestion.4`. DET-E2E-200 drives two published four-Producer journeys from a
  first-class `unknown` baseline through public Evaluation reconciliation and server-derived Complete. The target's
  causal `pass` result rejects `question-verdict-improved` without effects; the otherwise-identical `unknown` result
  closes with exact returned/raw/live/nested/replay agreement. Fresh `/inspect-orc` reproduced the tracer twice and
  after restoration at `1 / 95`, then passed DET-E2E-196–200 at `5 / 433`; disabling only the improvement predicate caused `7` failures before byte-exact
  restoration. Fail and unknown are the ratified non-pass gap class, so only non-pass to pass is improvement.
- Covered: `rule-failure.CloseUnanswerableQuestion.5`. DET-E2E-201 completes the public four-Producer journey, then
  records one later same-Question Evaluation as a successful direct child of the run. UUIDv7 identity, event-store
  timestamp and tenant-stream position all place the target completion before that later Evaluation; the completion
  still names the penultimate causal result, while all four exact semantic recipes carry forward completed into the
  later frozen catalog. Public Close rejects exactly `resulting-evaluation-not-latest` with no effects and the
  otherwise-identical no-later control closes. Fresh `/inspect-orc` hardened the tracer from `74` to `89` assertions,
  made a latest-guard mutation fail exactly `7` assertions, and restored production byte-for-byte.
- Covered: `rule-failure.CloseUnanswerableQuestion.6`. DET-E2E-202 retains one genuinely claimed Producer in an older
  catalog while exhausting the exact latest four-member catalog through semantic carry-forward. Five public focal
  journeys produce six frozen catalogs and `24` distinct Producers; every public and replay view agrees on the sole
  older claim. Close rejects `question-has-claimed-producer` without effects, then completing only that older
  Intervention carries its exact semantic recipe through the remaining available occurrences without replacing the
  latest Evaluation, after which the unchanged Close succeeds. Fresh `/inspect-orc` hardened the tracer from `61` to
  `91` assertions, made a claimed-guard mutation fail exactly `5` assertions, and restored production byte-for-byte.
- Covered: `rule-failure.CloseUnanswerableQuestion.7`. DET-E2E-203 establishes four exact frozen catalogs and `16`
  distinct Producers while leaving one exact latest recipe projected available, then establishes a five-catalog,
  `20`-Producer control whose latest four recipes are all projected completed. Raw latest Producer facts remain the
  lawful authoring distribution `{available 4}` in both journeys; lifecycle completion is derived from durable
  Intervention completion. Public Close rejects only the incomplete catalog with exact no-effects preservation and
  closes the completed control. Fresh `/inspect-orc` hardened distinct identity, semantic-recipe, raw membership and
  independently reconstructed digest assertions, passed the tracer twice at `1 / 104` and the Close surface at
  `8 / 717`, made a guard-removal mutation fail exactly `4` assertions, and restored production byte-for-byte.
- Covered: `rule-failure.CloseUnanswerableQuestion.8`. DET-E2E-204 completes and exhausts a real public four-Producer
  journey, then records one public EV-7 failure as a strict descendant of a completed non-target Intervention focal.
  Close rejects exactly `question-system-failure` without effects. Parenting the same real failure behavior directly
  under the run root instead leaves it outside every Question focal and permits Close. Fresh `/inspect-orc` passed the
  tracer twice at `1 / 101` and the Close surface at `10 / 820`, made a `.8` guard-removal mutation fail exactly `6`
  assertions, and restored production byte-for-byte.
- Covered: `rule-failure.CloseUnanswerableQuestion.10`. DET-E2E-205 proves the exact successful Extract terminal is
  unresolved at the Intervention focal cutoff only when its public attempt account lands afterward, even though the
  later causal Evaluation lawfully freezes that settled input. Fresh `/inspect-orc` reproduced both event-ID orders,
  no-effect rejection, successful control, sensitivity and CAS; it also added a no-credit regression after repairing
  an ordinary-child false positive in legacy empty-topology role fallback.
- Covered: `rule-failure.CloseUnanswerableQuestion.11`. DET-E2E-206 establishes three real published Extract histories
  around the same Intervention focal cutoff: recovery after the focal, delayed failure accounting after the focal, and
  recovery before the focal. Exact four-key seed provenance, one successful bounded `occurrence-too-large` attempt,
  one distinct valid-empty recovery on the same stable Producer-input Container, UUIDv7 event identity and public
  raw/live/run-nested/replay readback prove both rejection schedules and the successful control. Fresh `/inspect-orc`
  passed the tracer before and after production restoration at `1 / 158`, passed the safe Close/P3 surface at
  `12 / 1,512`, and made a recovery-cutoff bypass produce seven exact failures: the ordinary post-focal recovery
  closed, while delayed accounting rerouted to `.10` because its attempt account was also post-focal.
- Covered: `invariant.CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest`. DET-E2E-207 directly drives the
  complete public Grain lifecycle and independently reconstructs each of the invariant's `18` conjuncts from frozen
  raw and public facts. Fresh `/inspect-orc` rejected the first aggregate's self-fulfilling checkpoint, hardened exact
  candidate/digest/reference and append-window evidence, passed the repaired tracer twice at `1 / 180`, passed the
  DET-E2E-196–207 Close surface at `12 / 1,256`, and made carry-forward, exact-catalog, and Close-CAS mutations fail
  before byte-exact restoration. The aggregate earns only this invariant ID and does not re-credit component rules.

No generated mock, stub, TODO, or skeleton receives coverage credit. The deterministic failing code leaf and stopped
terminal-child reconciler are test controls around real published ORC execution and public Grain commands, not
substitutes for the behavior under test.

## Handoff dependency

Satisfied: the frozen/exhaustion invariant was propagated from the inspected public Close boundary and its exact
Producer lifecycle. EV-9D waits for this slice's complete Producer lifecycle and close projections. RecordFailure,
automatic Close success and every EV-9C Close failure guard have landed and passed independent `/inspect-orc`; write
the dependent handoff from these real public signatures rather than a predicted API.

## Do NOT touch

- Do not edit `specs/*.allium`, reinterpret exclusions as exhausted Producers, or treat budget/failure as domain truth.
- Do not use latest ontology-wide CQ state, total graph growth, timestamps, reflection, bare appends, sleeps, or mocks.
- Do not implement the human Review-decision path in this slice.

## Report back

- Report exact failure/closure events and readback with linked trace evidence.
- Include `17 obligations, M covered, K uncovered` and every divergence/misstep.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify projections and returned values; preserve generated tests; do not commit,
stage, or deploy unless asked.
