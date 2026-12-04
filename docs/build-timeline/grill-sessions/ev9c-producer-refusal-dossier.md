# EV-9C Producer-refusal decision dossier

**Status:** option A ratified — v1 has no post-admission Producer refusal; automatic-close propagation may proceed.

## Boundary

This dossier concerns only the lifecycle transition of an already-admitted, frozen
`CompetencyQuestionProducer` from `available` to `refused`. It does not change catalog exclusions, Execution failure,
budget exhaustion, human review closure, or intervention completion.

## Rejected draft contract

- `RefuseCompetencyQuestionProducer` applies only while the owning run is running and the exact Producer is available;
  it records `refused` plus a reason (`specs/ontology.allium`, rule near line 2771).
- The trigger is internal and processor-owned, not a human-authored public decision
  (`EV-9-evidence-bound-cq-interventions.md`, command table).
- A refused Producer counts toward honest exhaustion; a failed Producer does not. System failure remains evidence
  against automatic unanswerability (`components/ontology/docs/adr/0012-cq-interventions-are-evidence-bound-and-target-scored.md`).
- Catalog exclusion is different: it records a recipe that was structurally ineligible before admission. Budget and
  execution failure are also explicitly different causes.

## Missing behavioral definition

The predicate `deterministic_question_producer_refusal(producer, reason)` is used but never defined. No ratified source
currently specifies:

- a post-admission fact that proves any of the four v1 recipe families inapplicable;
- a closed refusal-reason vocabulary (the entity currently stores `String?`);
- durable evidence references or an evidence digest;
- the processor/event that evaluates the evidence;
- immutable identity, exact replay, or changed-tuple conflict semantics.

Existing Source-pass refusal reasons cannot be reused automatically: they decide Source extraction behavior at a
different seam and do not prove that a frozen CQ Producer recipe is inapplicable.

## Applied decision

V1 uses `available | claimed | completed | failed` for an admitted Producer. Honest automatic exhaustion requires
every Producer frozen for the exact latest resulting evaluation to be `completed`; `failed` remains system-failure
evidence and blocks closure. The tended plan removes exactly five obligations:

- `entity-optional.CompetencyQuestionProducer.refusal_reason`
- `rule-success.RefuseCompetencyQuestionProducer`
- `rule-failure.RefuseCompetencyQuestionProducer.1`
- `rule-failure.RefuseCompetencyQuestionProducer.2`
- `rule-failure.RefuseCompetencyQuestionProducer.3`

The processor-facing refusal trigger and undefined predicate are removed with that rule. Catalog exclusions,
Source-pass refusal, Producer failure, budget exhaustion, human review closure and intervention completion are not
reclassified.

## Decision options

### A — no v1 Producer refusal (recommended)

Remove the undefined Refuse rule and its three failures from the v1 behavioral plan. An admitted v1 Producer was
already proven structurally executable; missing prerequisites remain exclusions, inability to execute remains
failure, and resource limits remain budget evidence. Honest automatic exhaustion requires every admitted Producer to
complete. A future policy version may add refusal when it introduces a concrete post-admission predicate.

This is the smallest honest contract and avoids turning free-text or operational failure into domain proof of
unanswerability.

### B — ratify a refusal evidence contract

Keep Refuse only by naming all of the following together:

1. closed, recipe-specific reason codes;
2. exact durable evidence references and digest proving each code;
3. the processor and event that evaluate that evidence while the Producer is available;
4. a Producer-keyed immutable replay tuple, recommended as
   `(producer-id, reason-code, evidence-digest)`, with exact replay as a no-op and changed reuse as conflict.

No implementation or propagated test should precede those decisions.

## Elicitation question

Resolved: v1 removes the undefined Producer-refusal path and requires completion for every admitted Producer. The
catalog-exclusion, Execution-failure, budget-exhaustion, human-review and intervention-completion distinctions above
remain unchanged. Option B is future policy-version work and requires its complete evidence contract before tending.
