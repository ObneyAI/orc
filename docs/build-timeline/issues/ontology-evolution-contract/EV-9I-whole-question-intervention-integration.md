# EV-9I — Whole Question-intervention integration proof

**Parent:** [EV-9 — Evidence-bound CQ interventions](EV-9-evidence-bound-cq-interventions.md)  
**Type:** SOLO — orchestrator-only integration acceptance  
**Blocked by:** EV-9A, EV-9B, EV-9C, EV-9D — all satisfied  
**Status:** complete and independently inspected; all five owned obligations and all 101 prior obligations accepted.

## What to verify

Run the complete EV-9 contract through the landed public APIs with no planned production behavior. Prove run-owned
Question/catalog evidence, reservation-bound interventions, target-specific completion, Producer failure, both closure
paths, replay, concurrency, file storage, projection rebuild and linked ORC evidence as one coherent lifecycle.

Any defect found here receives a separate durable RED/fix loop. Do not hide implementation inside this integration
issue.

## Acceptance criteria

- [x] Re-run and reconcile the 101 obligations across the four landed protected contracts plus EV-9I's five owned
      obligations, for all 106, with no weakening.
- [x] Equal questions in concurrent runs, cross-tenant/foreign identities, stale/out-of-order events, duplicate and
      conflicting commands, projection lag and rebuild, file-store hydration, and simultaneous races are attacked.
- [x] Real catalog policy execution and optional LLM ranking cannot author or omit membership; output is preserved
      without truncation.
- [x] Attributed system failure blocks both automatic and Review closure while remaining visible in EV-7 evidence.
- [x] Question/evaluation/catalog/Producer/exclusion/intervention/review, budget, contribution/failure and linked ORC
      projections agree.
- [x] Ontology and ORC bricks, Allium check/analyse, `/weed`, coverage ownership, diff hygiene and JVM hygiene pass.

## Spec obligations covered

This slice owns the coarse execution-evidence surface obligations plus the two inherently cross-slice invariants and
re-verifies all 106 EV-9 obligations:

- `surface-actor.EvolutionCompetencyQuestionEvidence`
- `surface-provides.EvolutionCompetencyQuestionEvidence`
- `surface-exposure.EvolutionCompetencyQuestionEvidence`
- `invariant.CompetencyQuestionEvidenceIsRunOwned`
- `invariant.CompetencyQuestionSystemFailureNeverMeansUnanswerable`

Exactly **5 owned, 106 re-verified**.

## Inspection acceptance

DET-E2E-222 passes repeatedly at `1 test / 155 assertions`. The public tracer keeps equal natural-language Questions
live in distinct runs, denies foreign-run and foreign-tenant navigation, executes the real ordered four-Producer
catalog lifecycle with four distinct Budget reservations and linked focal traces, exercises automatic and authorized
Review closure, proves exact Review replay and changed-tuple conflict, records one causative Producer failure, and
blocks both closure paths for an attributed EV-7 system failure. Live, list, run-nested and rebuilt Question views
agree across Evaluation, catalog, Producer, exclusion, Intervention, Review and Producer-input-frontier evidence.
After projection-cache clear, the real local file store rehydrates every focal output through the public tick
blackboard API.

The separate safe manifest names all `38 + 27 + 17 + 19 = 101` prior obligation IDs exactly once and runs 81 unique
namespaces while excluding the forbidden broad EV-9A catalog contract and its structural superset. Independent
batches reproduce `92 tests / 4505 assertions / 0 failures / 0 errors`. A reversible six-axis mutation of membership,
run ownership, nested frontier exposure, rebuild equality, file hydration and failure-to-unanswerable protection
produced seven intended failures before byte-exact restoration. Optional ranking is deliberately non-authoritative:
the current Allium/public contract defines no separate durable ranking artifact. The preserved model output here is
the exact Evidence gap; a future ranker may only order already-frozen members and cannot add or omit membership.

`/weed` finds the five EV-9I obligations aligned with the command/event/projection implementation. Allium remains
plan `912 / 912`, with warning-bearing ontology `94` (`89` information, `5` warnings) and all-spec `168` (`135`
information, `33` warnings) baselines, zero errors and zero process findings. Production commands remain SHA-256
`9e36307a3a45adb52eca742e284d8007b46d0df806368e2ac95a8ce6330f932f`; the hardened tracer is
`c8b85f54cd82594f2bd14253b23a1ea5fdf868b07db27135cabbfd361a1fa55e`; the ontology spec remains
`8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`. Accounting is EV-9I `5 / 5 / 0` and EV-9
`106 / 106 / 0`: **106 obligations, 106 covered, 0 uncovered**.

## Handoff dependency

No implementation handoff is planned. The orchestrator runs `/propagate` for all five owned surface/invariant
obligations only after EV-9A through EV-9D are independently accepted, re-verifies the complete 106-obligation
contract, then executes `/inspect-orc` itself. A discovered defect becomes a new scoped issue/RED rather than an
implicit rewrite here.

## Do NOT touch

- Do not edit `specs/*.allium` or any earlier generated test to obtain GREEN.
- Do not introduce planned production behavior, new seams, mocks, skips, reflection or global-count shortcuts.
- Do not accept unit-only, inline-store-only, single-run-only or return-value-only evidence.

## Report back

- Report the complete projection/trace evidence and exact suite counters.
- Include `106 obligations, 106 covered, 0 uncovered` only if every obligation is independently reconciled.
- Report every divergence, failure, harness issue, unavailable live proof and retained artifact.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify projections and returned values; preserve generated tests; do not commit,
stage, or deploy unless asked.
