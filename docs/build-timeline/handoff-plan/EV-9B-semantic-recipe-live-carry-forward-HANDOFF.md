# EV-9B semantic-recipe live carry-forward handoff

**Scope:** implement the first DET-E2E-194 vertical tracer: author and project the explicit versioned semantic identity
for every Producer and Intervention, then derive completion onto one already-created later `available` occurrence whose
same-version canonical semantic recipe body is byte-identical. This brief was written only after the tended Allium
contract and the genuine semantic RED passed independent `/inspect-orc`.

## Read first, in order

1. `AGENTS.md` and `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`.
3. `docs/build-timeline/grill-sessions/ev9c-automatic-close-reachability-dossier.md`.
4. `specs/ontology.allium`: `CompetencyQuestionIntervention`, `CompetencyQuestionProducer`,
   `CompleteCompetencyQuestionIntervention`, `EvaluateCompetencyQuestion`, and
   `CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest`.
5. `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_complete_success_regression_test.clj`.
6. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`: Producer frontier/catalog construction,
   Producer event creation, and Start.
7. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`: Question evidence Producer, Intervention,
   and completion reducers.
8. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`: the two closed event schemas.
9. `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`, DET-E2E-194, and `specs/COVERAGE.md`.

## Accepted RED and frozen inputs

- Ratified spec SHA-256:
  `84458d3ec612680dc11a04c031564c9052302abec1182bee4cfc687c27e493ee`.
- Independently strengthened DET-E2E-194 tracer SHA-256:
  `f3e2f033fb7dc47cce9408d4def65158d56d5c9e441d32a98227e16009e40c8a`.
- Checklist SHA-256:
  `f0878da3171aa1f0118c02f7890d8ff2b1251b1013efe484af7ffaa0467a8fc3`.
- Coverage ledger SHA-256:
  `314160b183e604a6777ef6e11cca8a7b4b254f2735602508862f7d0acac54328`.
- Pre-implementation source hashes:
  - `interface/schemas.clj`: `7ea65f72763d58324aa4998f9fe3e1631aab32eba90e89ab1cd3f20b66ffb889`
  - `core/commands.clj`: `744bf46fad652810318de24abd9425be00155fd41ddfa885057eb10f780e6dc0`
  - `core/read_models.clj`: `3c074abb2c9317088b5a17d800e801496513c6090357cb95bc67d2d9021605d6`
  - `interface.clj`: `02347b784d64c7fba37b94c15b507dd3a65aff5945cb2da458d0103a2f13c2a4`
- Focused command:

  ```bash
  clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test) (let [r (clojure.test/run-tests 'ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test)] (shutdown-agents) (System/exit (if (clojure.test/successful? r) 0 1)))"
  ```

- Independently reproduced final result twice: `1 test / 59 assertions / 54 pass / 5 fail / 0 errors`.
- The five failures are exactly:
  1. both Producer occurrences lack explicit `semantic-recipe-v1`;
  2. both Producer occurrences lack the independently recomputed semantic digest;
  3. the Intervention lacks the Producer semantic identity snapshot;
  4. the later live occurrence remains `available` after completion;
  5. the replayed later occurrence remains `available` after completion.
- The other 54 assertions prove the real published ORC/Grain journey, one unique lawful non-ledger-backed
  `remodel-and-extract` match, distinct evaluation/catalog/Producer identities and evaluation-bound input digests,
  complete independently constructed canonical recipe bodies and bytes, the real durable completion fact, and public
  projection/replay readback.
- Allium: plan `915`; ontology diagnostics `94 = 89 info + 5 warnings`; all specs
  `168 = 135 info + 33 warnings`; zero errors and zero analysis findings.
- Accounting remains EV-9A `38/36/2`, EV-9B `27/25/2`, EV-9C `18/4/14`, aggregate EV-9 `109/65/44`.

## Exact change

1. Define one explicit semantic recipe version, `semantic-recipe-v1`, and one pure canonical body builder shared in
   meaning by evaluation-time authorship and Question projection replay. The body keys and values must match the test's
   independent oracle exactly: version, run ID, Question ID, Evidence gap, Producer kind, behavior ID/version, closed
   scope, ordered input references, and ordered `referenced-inputs`.
2. Resolve `referenced-inputs` from the evaluation's frozen Producer-input frontier, never the current ledger. Walk
   Producer `input-references` in order. A ledger-backed occurrence reference must match exactly one frozen eligible or
   ineligible entry and retain the reference, kind, canonical payload, eligibility, and ineligibility reason; exclude
   stored semantic-payload hashes. Missing, duplicate, wrong-kind, or contradictory resolution is not equivalent.
   Source-pass, Container, and governing-revision coordinates remain value references after the existing catalog
   admission/durable-input guards validate their shape.
3. Add required `semantic-recipe-version` and `semantic-recipe-digest` string members to the closed Producer-recorded
   and Intervention-started event schemas. Preserve the existing `input-digest` formula and field byte-for-byte.
4. At evaluation/catalog creation, compute the canonical semantic body from the exact frozen frontier, hash it with
   ORC's public canonical-content hash, and add both semantic fields to every Producer candidate before computing the
   catalog result digest and Producer events. Do not change Producer identity or catalog membership.
5. At Start, copy both semantic fields from the exact Producer into the Intervention-started fact. Project both fields
   onto Producer and Intervention public maps.
6. In the completion reducer, complete the exact claimed Producer as today. Additionally, update only later
   `available` occurrences on the same run-owned Question when versions match, each stored semantic digest matches its
   independently reconstructed canonical body, and the two canonical bodies/bytes are exactly equal. Digest equality
   alone is insufficient. Never overwrite `claimed` or `failed`.
7. Bump `:ontology/evolution-question-evidence` from version 7 to 8 so persisted projections rebuild the expanded
   public shape and carry-forward semantics.
8. Keep the completion event as the only new durable domain cause. Do not emit a carry-forward event and do not rewrite
   historical/Postgres events.

## TDD cycles

1. Reproduce the accepted `54 pass / 5 fail / 0 error` RED with the unchanged tracer.
2. Add the two closed-schema fields, semantic body/digest authorship, and Producer projection fields. Rerun; the two
   Producer failures should turn green without hiding the Intervention/status failures.
3. Copy/project the semantic snapshot at Start. Rerun; the Intervention failure should turn green.
4. Add exact-body, integrity-checked, available-only live carry-forward to completion and bump the read-model version.
   Rerun to `1 / 59` GREEN, then rerun once more from a fresh test context.
5. Run a reversible mutation or focused negative probe proving digest equality without canonical-body equality cannot
   satisfy the matcher, then restore production exactly and rerun GREEN. Do not turn this probe into false coverage for
   the still-pending collision/ledger DET-E2E-194 work.
6. Run a focused regression containing the unchanged EV-9B Complete-success tracer plus the existing Producer-field and
   Start-success tracers, but never the forbidden stale EV-9A catalog namespace or a structural superset.
7. Run `allium check specs`, `allium analyse specs`, `/weed` in check mode, `git diff --check`, and a scoped JVM audit.
8. Stop and report. Leave DET-E2E-194 unchecked and all obligation accounting unchanged for main-thread
   `/inspect-orc`; this first tracer does not close pending ledger/collision/changed/unresolved/claimed-failed or
   completion-before-future-evaluation proof.

## Do NOT touch

- Do not edit or weaken the accepted DET-E2E-194 test, `specs/*.allium`, checklist, issue accounting, or COVERAGE.
- Do not redefine or remove the existing Producer/catalog `input-digest`.
- Do not change Producer identity, catalog membership, policy expansion, exclusions, or evaluation identity.
- Do not implement completion-before-future-evaluation inheritance; DET-E2E-195 owns that next temporal-order cycle.
- Do not claim ledger-backed exact resolution, collision safety, changed/unresolved input, or claimed/failed preservation
  complete from this non-ledger tracer.
- Do not implement automatic Close, Review closure, or alter Producer failure/refusal behavior.
- Do not add a carry-forward event, bare append, mutable-ledger lookup, compatibility output, or historical-event rewrite.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or any structural superset containing it.
- Do not commit, stage, deploy, or clean unrelated dirty files.

## Live QA owned by the orchestrator

The main thread will run `/inspect-orc` to rerun DET-E2E-194 twice, inspect the closed event schemas and raw facts,
rebuild Question projection version 8, verify the stored semantic digest against an independent canonical-body oracle,
attack digest-only matching and lifecycle overwrites, confirm completion is the sole durable domain fact, run the safe
focused regression, compare Allium baselines, run `/weed`, check patch hygiene, and verify zero orphan ORC JVMs. No
browser or hardware path applies to this library-only command/event/projection slice. The active test store is Grain's
real in-memory v3 adapter; Postgres compatibility is exercised by preserving the v3 protocol and replaying immutable
events, not by claiming a live Postgres run here.

## Dependency rule

This handoff uses the actual tended semantic contract and independently accepted DET-E2E-194 RED. DET-E2E-195 and
automatic-close propagation must wait until this implementation passes fresh `/inspect-orc`; their handoffs must be
written later from the real landed signatures and projection behavior.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Repository extension: use `/inspect-orc`; independently compare exact Allium diagnostics with `specs/COVERAGE.md`; run
`/weed` in check mode; preserve the exact `N obligations, M covered, K uncovered` line with reasons; report every
generated mock, stub, TODO, or skeleton; confirm no generated test or spec was edited after the accepted RED.
