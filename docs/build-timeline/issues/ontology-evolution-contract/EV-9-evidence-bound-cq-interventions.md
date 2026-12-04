# EV-9 — Evidence-bound CQ interventions

**Type:** AFK
**Blocked by:** EV-3, EV-6, EV-7C
**Status:** complete and independently inspected across EV-9A → EV-9B → EV-9C → EV-9D → EV-9I.

## Parent

[PRD — one durable ontology Evolution workflow](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium) is the behavioral source of truth, especially `CompetencyQuestionIntervention`, `StartCompetencyQuestionIntervention`, `CompleteCompetencyQuestionIntervention`, `CloseUnanswerableQuestion`, and `CompetencyQuestionProgressIsTargetSpecific`.

## What to build end-to-end

Through the canonical Evolution workflow's native CQ re-tick, create a durable run-owned Competency question and immutable Question evaluation. Each Evolution run pins one server-owned Producer-catalog policy identity and version. At evaluation time that policy freezes an immutable Producer catalog snapshot: a canonical, exhaustive structural superset of every executable v1 recipe plus an immutable exclusion for each structurally relevant recipe whose durable prerequisites are absent. Free-form Evidence-gap text may rank or choose among frozen candidates, but neither a caller nor an LLM authors catalog membership.

The v1 recipes and scopes are exact: one `remodel-and-extract` candidate per Source pass over that pass's complete ordered selected-Container set; one `extract-under-revision` candidate per selected Container as a singleton set under the exact governing Model-spec revision; one graph-wide `reconcile-attributed-inputs` candidate over frozen durable draft/relationship references; and one graph-wide `apply-axioms` candidate over frozen durable candidate-axiom references. Producer scopes use only `graph-wide`, `source-pass`, or `container-set`. Missing selected Containers, governing revision, attributed inputs, or durable axiom inputs creates a reasoned Producer exclusion rather than a malformed candidate. Budget availability never changes membership.

Before focal work begins, bind one intervention to the exact Question evaluation, Producer candidate, parent `cq_interventions` Budget reservation, and child Execution trace. The caller supplies stable identities only. On completion, derive the resulting verdict from the causally subsequent evaluation of that same question and count only newly landed distinct Concepts whose accepted contributions descend from the focal trace.

Declare a question unanswerable only after the focal close produced no new distinct Concept, improved no verdict, and every frozen admitted Producer candidate in the exact latest resulting evaluation completed. Producer identities, membership, and input digest stay evaluation-scoped. Each Producer and Intervention freezes a separate explicit semantic-recipe version and digest. Completed status carries forward only to later available occurrences on the same run-owned Question with the same version and byte-identical reconstructed canonical recipe body; the semantic digest is only an index/integrity check. Reconstruction uses only immutable frozen facts, requires every ledger-backed reference to resolve exactly once with its expected kind and eligibility, and fails closed otherwise. Claimed or failed work is never overwritten, and changed semantic input remains available. Alternatively, an authorized dedicated CQ review decision may explicitly declare that exact question unanswerable. Available/claimed/failed candidates do not count as exhausted, and any attributed Execution/system failure prevents either path from closing; infrastructure failure remains failure evidence, never domain truth. Unrelated graph growth must not satisfy progress for the bound question.

## Acceptance criteria

- [ ] Equal question text/index in concurrent runs produces distinct run-owned question/evaluation/Producer state; the ontology-wide latest CQ projection is never causal evidence.
- [ ] The run pins one Producer-catalog policy identity/version; evaluation freezes a replay-stable catalog snapshot with canonical input/member digests, exact policy provenance, and deterministic ordering.
- [ ] Catalog membership is the exhaustive structurally eligible v1 superset and is independent of free-form Evidence-gap semantics; an LLM may rank or claim only an already-frozen candidate.
- [ ] The four recipe families expand exactly at their ratified scopes, bind exact published behavior identity/version and durable input references, and exclude `terminate`.
- [ ] Every candidate is scope-valid before evaluation through the closed `graph-wide | source-pass | container-set` vocabulary; Source-pass, selected-Container-set, governing-revision, and frozen input references agree with the owning run.
- [ ] Every structurally relevant non-executable recipe is retained as one immutable, reasoned Producer exclusion; an exclusion is admission evidence, never an exhausted Producer, and budget is never an exclusion reason.
- [ ] Starting an intervention requires a running owning Evolution run, an available owning Producer, an exact positive `cq_interventions` reservation, and its nonterminal reserved focal child trace.
- [ ] One Budget reservation and its focal child trace bind at most one intervention across all Producers; a second Producer cannot reuse either identity as new work.
- [ ] The created intervention durably records the exact Question evaluation, Producer, reservation, baseline verdict, Evidence gap, Producer kind, closed Producer scope, published behavior identity/version, durable input references, evaluation-bound input digest, explicit semantic-recipe version/digest, and linked child Execution trace before focal work starts.
- [ ] Completing an intervention server-derives its resulting verdict, attributable new distinct Concept count, and completion time from exact durable trace/evaluation/contribution facts without changing its baseline or target.
- [ ] Progress is measured against the bound question and evidence gap; unrelated graph growth or another question's improvement does not count.
- [ ] Every admitted v1 Producer must complete to count as exhausted; available, claimed, and failed Producers remain unexhausted.
- [ ] Durable completion projects through live updates and replay to later available exact-semantic-recipe occurrences only. Equal versions and byte-identical reconstructed canonical bodies are required after digest lookup; reconstruction uses frozen facts and fails closed unless every ledger-backed reference resolves exactly once with its expected kind and eligibility. Claimed and failed work is preserved, and changing any canonical semantic input leaves the later occurrence available.
- [ ] A no-growth/no-verdict-improvement focal close marks unanswerable only when the exact causally resulting evaluation remains latest and all Producers frozen for that evaluation completed.
- [ ] Review-authorized closure is rejected while any Producer from any evaluation of that run-owned question remains claimed; once closure lands, the unanswerable state atomically fences every later intervention start and Question evaluation without suppressing attributable failure evidence. Exhaustion itself remains scoped to the exact latest resulting evaluation.
- [ ] The CQ review command is the independent alternative closure path, including for an empty Producer snapshot: it is deny-by-default, requires no claimed Producer anywhere on the question and no system failure, atomically records the decision and closes the open question, is stable-idempotent, conflict-safe, reasoned, run/question scoped, and can only record `unanswerable`. An exact immutable-tuple replay is a successful no-op after closure, changed facts under the same identity conflict, and concurrent identical/conflicting calls converge on the first durable decision. It never reuses EV-8 Review cases or rewrites evaluations.
- [ ] Any Execution/system failure attributed to that question blocks the unanswerable transition and remains visible as EV-7 failure evidence.
- [ ] The intervention spends only its EV-6 parent reservation and the continuation uses the same native ORC Execution re-tick.
- [ ] Public-boundary tests read the intervention, budget, graph/CQ, failure, and linked ORC trace projections back.

## Public implementation binding

EV-9 first closes one prerequisite in the existing EV-6 reservation seam: the caller-owned UUID `:command/id` is
the durable `:reservation-id`. `:ontology/evolution-budget-reserved`, the command result, and
`get-budget-reservations` projection expose that exact ID, and the budget wrapper writes it to the focal workflow as
`:budget-reservation-id`. The ID is server-validated evidence, not a caller-authored alias added after reservation.
Reservation rejection carries exact `:ontology/reservation-conflict` values `:identity-facts-mismatch`,
`:focal-spend-already-reserved`, or `:capacity-exhausted`; the wrapper creates exhaustion evidence only for the final
value and never classifies a generic conflict or message string.

The closed-schema public write boundaries are:

- `reconcile-derived-competency-questions! [ctx {:command/id :run-id :execution-trace-id}]` — processor/workflow
  owned; derives exact run-owned Question facts from the terminal derive trace.
- `reconcile-competency-question-evaluation! [ctx {:command/id :run-id :question-id :execution-trace-id}]` —
  processor owned; derives the verdict/Evidence gap from the exact terminal CQ child and atomically freezes the
  versioned catalog snapshot. Callers cannot supply verdict, gap, candidates, exclusions, or digests.
- `start-competency-question-intervention! [ctx {:command/id :run-id :question-id :producer-id :reservation-id
  :execution-trace-id}]` — invoked by the first code node inside the focal delegated workflow before knowledge work;
  the server derives the evaluation, baseline, recipe, behavior, scope, inputs, and catalog.
- `reconcile-competency-question-intervention! [ctx {:command/id :intervention-id :execution-trace-id}]` —
  terminal-tick processor owned; derives resulting evaluation/verdict, accepted distinct Concepts, and completion
  time from durable evidence.
- `declare-competency-question-unanswerable! [ctx {:command/id :run-id :question-id :reason}]` — the sole human
  write. `:command/id` is the Review-decision identity; reviewer identity comes from trusted context and
  authorization uses the existing deny-by-default `:ontology-review-authorized?` capability with action
  `:ontology/declare-competency-question-unanswerable`.

Attributed Producer failure and automatic closure remain processor-owned internal commands:
`:ontology/record-competency-question-producer-failure` and `:ontology/close-unanswerable-competency-question`.
They are not public event-authorship escape hatches.

The public reads are
`get-evolution-competency-questions [ctx run-id]` and
`get-evolution-competency-question [ctx run-id question-id]`. The detail read returns the Question with its immutable
evaluations, catalog snapshots, candidates, exclusions, interventions, and Review decisions. Existing public budget,
Evolution-failure, accepted-contribution, and ORC trace reads supply the cross-projection evidence.

Catalog derivation uses trusted context capability `:ontology/competency-question-producer-catalog-fn`, defaulting to
the real server policy. It receives only exact projected run/question/evaluation, Evidence gap, Source passes,
selected Containers, governing revisions, attributed inputs, durable candidate axioms, and the run-pinned policy
identity/version. It returns recipe descriptors and deterministic exclusions; the command canonicalizes and
scope-validates every coordinate, derives identities/digests, and appends the evaluation plus whole snapshot
atomically. Retry detects an existing evaluation before invoking the capability and returns the stored snapshot.
Neither a public command nor an LLM may add, omit, or rewrite catalog membership.

## Child slices and obligation ownership

EV-9 is the umbrella. The current child partition contains **106 obligations**:

- [EV-9A — Run-owned Question evaluation and frozen Producer catalog](EV-9A-run-owned-question-and-producer-catalog.md): 38 obligations.
- [EV-9B — Reservation-bound Question intervention](EV-9B-reservation-bound-question-intervention.md): 27 obligations.
- [EV-9C — Producer exhaustion and automatic Question closure](EV-9C-producer-exhaustion-and-automatic-close.md): 17 obligations.
- [EV-9D — Authorized Question Review closure and fencing](EV-9D-authorized-question-review-closure.md): 19 obligations.
- [EV-9I — Whole Question-intervention integration proof](EV-9I-whole-question-intervention-integration.md): 5 owned cross-slice obligations and all 106 re-verified.

At the pre-DET-E2E-218 checkpoint, implementation accounting was **106 obligations, 97 covered, 9 uncovered**. EV-9A, EV-9B, and EV-9C were
complete at `38 / 38 / 0`, `27 / 27 / 0`, and `17 / 17 / 0`. DET-E2E-208 accepts exactly six EV-9D first-write
Review obligations; DET-E2E-209 and DET-E2E-210 accept only the exact authorization and nonblank-reason failures,
and DET-E2E-211 accepts only the Question-wide system-failure rejection through paired owned-focal and run-root-
sibling EV-7 failure journeys. DET-E2E-212 accepts only the Question-wide claimed-Producer rejection and proves the
same Review succeeds after exact public completion despite a non-exhausted latest catalog. DET-E2E-213 accepts the
open-Question guard, DET-E2E-214 the tenant-wide unused decision identity, DET-E2E-215 the exact ReviewDecision entity,
and DET-E2E-216 only effect-free exact immutable-tuple Replay. Replay inspection repaired the immutable-first raw-read
boundary and DET-E2E-214's stale authorization count without changing either obligation. DET-E2E-217 accepts only
changed-tuple Replay rejection after one immutable Review-fact read, with exact Replay as the control and no Record,
invariant or fencing overcredit. EV-9D is `19 / 15 / 4`; EV-9I retains its five integration obligations. Identity
stability and post-close fences remain open and receive no implied credit from the success or concurrency probes. The removed Review
`question.run = run` precondition was independently accepted as a specification tautology:
the run-scoped public lookup rejects a foreign-run Question before that guard, while production retains ownership
validation as defense in depth. No test was created for that tautology and DET-E2E-208's six-ID credit is unchanged.
Replay's later `exists existing` precondition was likewise independently proved redundant: absence fails the exact
replay predicate and routes to first write, so no DET-E2E-217 was created. Tending removed only that clause and
renumbered the retained changed-tuple failure from `.2` to `.1`; the later actual DET-E2E-217 tracer now covers that
retained failure.

The child union is exactly 106 IDs with zero overlap or omission. The EV-9P specification delta introduced two of
those semantic guards, now `rule-failure.CloseUnanswerableQuestion.10/.11`, but EV-9C owns their implementation because they guard
EV-9C's real automatic-close operation. EV-9P therefore introduced 84 IDs while its P1–P5 implementation slices own
79; EV-9C owns the two automatic-close guards, EV-11 owns the two public completion guards, and EV-9PI owns the one
compound intake/frontier/completion invariant while re-verifying all 84 after both downstream owners land. This
umbrella owns no individual Allium obligation. EV-9A tending removed four redundant public evaluation
preconditions: two were already entailed by aggregate settlement, while canonical frontier order and digest agreement
are imposed by construction. It also removed one generated replay-failure partition because absence selects sibling
first-write behavior rather than a public replay rejection. No implementation behavior or accepted coverage was removed.

## Prototype decision and cadence

No per-slice prototype. The target/baseline/evidence-gap contract and the system-failure exclusion are ratified. EV-3 supplies real Model-spec revision context, EV-6 supplies the shared reservation and native re-tick, and EV-7 supplies attributed failures/traces. If those landed APIs cannot express target-specific attribution, report the concrete divergence; do not prototype a heuristic based on global graph counts.

## Handoff dependency and dispatch gate

DET-E2E-222 closes the final five EV-9I obligations after independent whole-contract inspection. The hardened
public tracer passes twice at `1 / 155`; the explicit safe manifest names 101 unique prior obligation IDs and its 81
unique non-forbidden namespaces reproduce `92 / 4505`. Projection rebuild, real local-file hydration, equal Questions
across simultaneous runs, foreign run/tenant isolation, the four-Producer reservation-bound lifecycle, Producer
failure, both closure paths, Review replay/conflict and attributed system-failure fencing all agree through public
Grain/ORC projections. Six reversible oracle mutations produce seven intended failures. Optional ranking remains a
permissive, non-authoritative ordering of frozen candidates; no separate durable ranking artifact exists in Allium or
the public API, while the exact model-produced Evidence gap is preserved without truncation. `/weed` finds no EV-9I
divergence; Allium remains `912 / 912`, warning-bearing checks `94` and `168`, zero errors and zero findings. EV-9I is
`5 / 5 / 0` and EV-9 is `106 / 106 / 0`.

Do not write one broad EV-9 handoff. Complete EV-9P5, then regenerate and propagate EV-9A. Each later child is propagated and receives a fresh handoff
only after its predecessor lands and passes independent `/inspect-orc`, using the predecessor's real produced API.
The bounded compile-time public-surface RED rule is recorded in each behavioral child; it covers no behavioral
obligation until the unchanged test executes and fails by assertion.

## TDD and `/inspect-orc` stage gate

Implement only through the child slices' vertical cycles. RED → minimum GREEN → refactor, one test at a time. After
each dispatched child, the orchestrator runs `/inspect-orc` before propagating or writing the next handoff. EV-9I is
integration-only; a defect discovered there gets its own RED/fix loop. Do not commit before independent inspection,
and commit only when explicitly asked.

## Do NOT touch

- Do not edit `specs/*.allium`; ambiguity or mismatch returns to the grill/tend loop.
- Do not infer intervention progress from total graph growth.
- Do not mark a question unanswerable because a provider, delegate, store, timeout, or harness failed.
- Do not mint a separate CQ-loop budget or Execution.
- Do not tune prompts/providers or change identity, review, retrieval/SHACL, RDF, or legacy-builder behavior in this slice.

## Report back

- Report the exact tests and live/public probes run, including proof that the expected suites actually ran.
- Include the line `106 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Report every generated mock, stub, TODO, skeleton, skip, or infrastructure gap.
- Classify every divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Include intervention/budget/failure/CQ projections and linked trace evidence.
- Include this coverage-ledger line for the orchestrator to apply when verified: `EV-9 — evidence-bound CQ interventions: <implemented/partial/blocked>; 106 obligations, M covered, K uncovered; run-pinned versioned Producer catalog + canonical structural-superset membership/exclusions + run-owned evaluation + exact Producer scope + single-use reservation/trace + direct atomic review closure/replay + claimed-work closure fence + latest-result completion-only Producer exhaustion + target/baseline attribution + system-failure exclusion read back <yes/no>.`
- Report mis-steps and anything not independently verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify both projections and returned values; preserve generated tests; do not commit, stage, or deploy unless asked.
