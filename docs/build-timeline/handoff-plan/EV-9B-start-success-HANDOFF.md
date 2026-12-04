# EV-9B Start-success implementation handoff

**Scope:** implement only the accepted Start-success tracer for EV-9B. This brief was authored after the genuine
assertion RED landed and passed independent `/inspect-orc`; it uses the real cycle-zero wrapper and test signatures.

## Accepted RED

- Test: `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_success_regression_test.clj`
- Test SHA-256: `a6251ef5cffddc205ab4402db0bf6d97ef194655e04b32517cca26a876cf1f3b`
- Public-interface SHA-256: `c386dd91021a3600ccc602b7f609111fb3fc370839179435597cf2f30d5ce865`
- Commands SHA-256: `131577123a29f3a74ba8fd2d76fc3a99bf61fa38a85e41c77b35f5805dcefcce`
- Read-models SHA-256: `ecc8c8c8342a3fa79958dc767a27efbd4bae7007fad724ed936fde03cbe26a5c`
- Ontology-spec SHA-256: `cb1784c6bf66e97517a7a4b701445a2fb3d162d67e695995ede7d426688d6ed8`
- Proof reproduced twice: `1 test / 30 assertions / 23 pass / 7 fail / 0 errors`.
- Sole failure: public wrapper reaches Grain and returns `Unknown Command`; exactly one real positive
  `cq-interventions` reservation exists, no intervention or claim lands, and the focal knowledge node never enters.

## Read first

1. `AGENTS.md` and `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`, especially events-first and public projection readback.
3. `specs/ontology.allium`, `CompetencyQuestionIntervention` and `StartCompetencyQuestionIntervention`.
4. `docs/build-timeline/issues/ontology-evolution-contract/EV-9B-reservation-bound-question-intervention.md`.
5. The accepted RED test above; do not change it during GREEN.
6. The real public wrapper `start-competency-question-intervention!` in
   `components/ontology/src/ai/obney/orc/ontology/interface.clj`.
7. Existing command, schema and reducer conventions in
   `components/ontology/src/ai/obney/orc/ontology/{core/commands.clj,interface/schemas.clj,core/read_models.clj}`.
8. EV-9A public catalog/Producer projection and EV-6 budget-reservation projection APIs used by the test.

## Exact change

Register the tenant-scoped, explicitly authorized `:ontology/start-competency-question-intervention` command. Validate
the accepted public wrapper inputs, derive all immutable intervention facts from the current public/domain
projections, emit schema-validated event evidence through `event-store-v3/->event`, and reduce it into the existing
Question-evidence projection so public Question navigation returns one intervention and the exact Producer becomes
`:claimed` atomically. The server derives identity and start time; callers do not author snapshot facts or outcomes.

Implement only what the unchanged Start-success tracer requires. Do not anticipate rejection partitions or completion.

## TDD cycle list

1. Verify every frozen hash above before editing; stop and report unexpected drift.
2. Re-run the unchanged focused test and reproduce `1/30`, `23 pass / 7 fail / 0 errors`.
3. Add the command schema and event schema with explicit closed shapes and explicit `:authorized?` registration.
4. Add the minimal command handler that reads the owning run, latest Question/Evaluation/catalog/Producer, exact
   reservation and focal trace; derive the event facts server-side and emit no partial evidence on rejection.
5. Add the minimal reducer/projection handling needed for public Question navigation and atomic Producer claim.
6. Re-run the unchanged test to GREEN; run it twice. Never edit or weaken it to pass.
7. Refactor only after GREEN, keeping public behavior unchanged; rerun after each refactor.
8. Run the smallest adjacent EV-9A/EV-6 regression namespaces, then the appropriate ontology brick gate.
9. Run `/weed`, `allium check specs`, and `allium analyse specs`; compare exact warning baselines rather than exit code.
10. Report hashes, exact test/assertion counts, events/projections read back, and every harness misstep.

## Do NOT touch

- Do not edit `specs/*.allium`, the accepted RED, EV-9C/D/I, or DET-E2E checklist items.
- Do not implement any Start failure partition, intervention completion, refusal, Producer failure, or Question closure.
- Do not add reflection, fallback/sentinel compatibility, query-time synthesis, bare appends, sleeps, retries, locks,
  caller-authored identity/snapshot/outcome fields, or hard-coded test IDs.
- Do not stage, commit, deploy, clean, delete, or rewrite unrelated dirty-worktree files.

## Live QA the orchestrator will run

- Re-run the unchanged focused test twice and inspect the real event/projection readback.
- Attack empty/foreign/stale ownership, reservation/trace reuse, and partial-mutation behavior in later failure tracers;
  this implementation slice is not authorized to pre-build those paths.
- Run fresh `/inspect-orc`, including real Grain, authorization, projection, JVM-hygiene, and false-green audits.
- Reconcile the seven named obligations and preserve `29 obligations, M covered, K uncovered`.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal
  (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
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

Project extension: use `/inspect-orc`; verify returned values and projections; preserve generated tests; compare
Allium diagnostics with `specs/COVERAGE.md`; run `/weed` in check mode; audit named obligations, mocks, stubs, TODOs and
skeletons; keep DET-E2E-170 dependency-blocked.

## Dependency rule

If a slice's handoff needs an earlier subagent's *real produced API*, do NOT pre-write it; craft it **after** the
blocker lands and is inspected, from the real signatures. This handoff satisfies that rule: EV-9A is accepted, and the
EV-9B wrapper plus assertion RED were independently inspected before this brief was written.

## Suggested skills

- `/tdd` for the unchanged RED → minimal GREEN cycle.
- `/inspect-orc` for the mandatory independent acceptance pass.
- `/weed` and `/allium` for reconciliation and continuation to the next EV-9B tracer.

