# EV-9A completed handoff record — Invalidate stale Evaluation projection caches

**Accepted GREEN:** independent `/inspect-orc` accepted read-model SHA-256
`ecc8c8c8342a3fa79958dc767a27efbd4bae7007fad724ed936fde03cbe26a5c`. The sole final production edit changed
`evolution-question-evidence` cache version 2 to 3; the canonical/legacy reducer association and both tests remained
unchanged. Cache tracer `1/27` twice, field tracer `1/23` twice, EV-9A `8/161` twice, P5 `29/1,084` twice,
and P1–P4 `4/1,389` all passed. This is a closed evidence record, not active implementation authorization.

**Accepted RED:** `entity-fields.CompetencyQuestionEvaluation`; cache-regression SHA-256
`535ee75472e5bf8c15c39f69eba878dba122cacb0c687f622b0449f2fa3f53c0`; canonical-field tracer SHA-256
`6cc426406ead88e3e24d108d3b689a074e13f6e4a8e57440dc7eeb457eea7743`; read-model SHA-256
`ab4e971638c2293b6c126a4005a675dfb1b6c51ce33778ccbdbbb97009caf4bf`; commands SHA-256
`131577123a29f3a74ba8fd2d76fc3a99bf61fa38a85e41c77b35f5805dcefcce`. Independent runs reproduced the cache
RED exactly twice at **1 test / 27 assertions / 1 failure / 0 errors**.

## Status and exact slice

The reducer now associates the exact durable Producer-input frontier with its owning Evaluation under both canonical
`:input-frontier` and legacy `:producer-input-frontier`. Fresh reductions pass, but the first implementation was
rejected by `/inspect-orc`: `:ontology/evolution-question-evidence` still declares cache version 2, which predates
the output-shape change. A fully-watermarked version-2 LMDB entry is therefore reused without invoking the changed
reducer, leaving the public Evaluation's canonical field nil.

The accepted RED persists the exact pre-change state under Grain's real tenant-scoped version-2 L2 key, clears L1,
and queries through the public Ontology interface. Direct historical event replay restores the field; cached public
projection does not. The version-3 implementation and independent fresh-LMDB probe now prove the public projection
refolds the durable events instead of reusing that stale key. This slice owns exactly
`entity-fields.CompetencyQuestionEvaluation`; accepted accounting is
`43 obligations, 14 covered, 29 uncovered`. DET-E2E-170 remains open.

## Prototype checkpoint

No throwaway prototype is warranted. Grain's source and the real LMDB witness identify one deterministic cache-key
change; there is no unresolved state model, interface, or UI decision.

## Read first

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, `docs/ORC-PRINCIPLES.md`, and the
   Question/Producer glossary terms in `CONTEXT.md`.
2. `specs/ontology.allium`, entity `CompetencyQuestionEvaluation`, especially required field `input_frontier`.
3. `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_input_frontier_cache_version_regression_test.clj`.
4. `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_input_frontier_field_regression_test.clj`.
5. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj` around
   `:ontology/producer-input-frontier-recorded` and `evolution-question-evidence`.
6. Grain `components/read-model-processor-v2/src/ai/obney/grain/read_model_processor_v2/{interface,core}.clj` in the
   sibling Grain checkout, especially `format-scoped-key`, `p-unpartitioned`, and the documented version contract.
7. The EV-9A issue and accepted P5 cache-version evidence; treat them as context, not edit targets.

## Frozen implementation inputs and historical edit allowlist

Stop and report drift before editing if any hash differs:

- pre-fix read model: `ab4e971638c2293b6c126a4005a675dfb1b6c51ce33778ccbdbbb97009caf4bf`
- accepted read model: `ecc8c8c8342a3fa79958dc767a27efbd4bae7007fad724ed936fde03cbe26a5c`
- commands: `131577123a29f3a74ba8fd2d76fc3a99bf61fa38a85e41c77b35f5805dcefcce`
- cache RED: `535ee75472e5bf8c15c39f69eba878dba122cacb0c687f622b0449f2fa3f53c0`
- canonical-field tracer: `6cc426406ead88e3e24d108d3b689a074e13f6e4a8e57440dc7eeb457eea7743`
- ontology spec: `1a7544d0c41c7acdabe46a68a5b55ff5697ac9fb1a11e1ea7bd4b6de854a9215`

The implementation was restricted to this production file:

- `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`

No test, command, schema, event, query, interface, spec, checklist, glossary, ADR, fixture, or other handoff file was
edited by the implementer.

## Exact implemented change

The `evolution-question-evidence` `defreadmodel` declaration changed from `:version 2` to `:version 3`.

- Preserve the landed canonical/legacy reducer association byte-for-byte.
- Do not delete, rewrite, migrate, or mutate version-2 cache entries; versioned key separation performs invalidation.
- Do not clear caches from production code or add query-time fallback/shape repair.
- Preserve event selection, reducer behavior, public queries, ordering, IDs, digests, replay, and return shapes.

## Executed strict TDD cycle

1. Frozen hashes matched; the cache RED reproduced twice at `1/27`, one failure, zero errors.
2. Only the read-model declaration changed from version 2 to version 3; neither test changed.
3. Cache tracer passed twice at `1/27`; canonical-field tracer passed twice at `1/23`.
4. EV-9A passed twice at `8/161`; P5 passed twice at `29/1,084`; P1–P4 passed at `4/1,389`.
5. Allium matched the warning-bearing baseline with zero errors/findings; `/weed` found no divergence.
6. Independent `/inspect-orc` repeated the tests and a fresh real-LMDB probe before accepting `43/14/29`.

## Executed live QA evidence

- Seed and decode the real tenant-scoped version-2 LMDB entry at its final event watermark.
- Clear L1 and verify the registered version-3 public query does not reuse the version-2 key.
- Verify historical durable frontier events refold the canonical and legacy Evaluation fields and catalog frontier
  exactly, with no new events or policy invocation.
- Verify fresh command return and public projection, P5 LocalFileStore/rebuild shields, warning-bearing Allium
  baseline, `/weed`, hashes, diff/staging, and JVM gates.

## Obligation accounting

Before implementation and throughout RED: `43 obligations, 13 covered, 30 uncovered`. GREEN independent
acceptance added only `entity-fields.CompetencyQuestionEvaluation`, yielding
`43 obligations, 14 covered, 29 uncovered`. The other 29 remain pending propagation gaps because they lack
independently accepted public-boundary tracers.

Expected warning-bearing baseline: plan 927/927 unique; ontology 94 diagnostics (89 information / 5 warnings); all
specs 168 (135 information / 33 warnings); zero errors and zero process findings.

Generated mocks, stubs, TODOs, skips and skeletons: none. The deterministic catalog capability inherited by the
fixture is an injected public-boundary capability, not a mock of Grain state. The cache RED uses a real in-memory v3
event store and real LMDB L2 cache. DET-E2E-170 stays unchecked because it still owns the whole LocalFileStore path.

## Historical implementation boundary

- Do not edit or weaken either generated tracer.
- Do not edit commands, schemas, events, queries, interfaces, specs, glossary, ADRs, docs, checklist, P5 fixtures, or
  non-EV-9A tests.
- Do not remove the compatibility key, synthesize a different frontier, add a query-time fallback, or clear caches
  from application code.
- Do not add reflection, migrations, compatibility modes, bare event appends, retry, locks, mocks of Grain state,
  TODOs, skips, or hard-coded IDs.
- The completed implementer was not authorized to start another EV-9A obligation or EV-9B/C/D/I work, or to commit,
  stage, deploy, clean, or run a destructive command.

## Dependency rule and next cadence

**Dependency rule (verbatim):** if a slice's handoff needs an earlier subagent's *real produced API*, do NOT pre-write
it; craft it **after** the blocker lands and is inspected, from the real signatures.

This replacement handoff was authored only after the stale-cache RED and exact version-key mechanism were
independently accepted. The main thread then completed `/inspect-orc`, `/weed`, and Allium gates before updating
the ledger. The next EV-9A handoff remains JIT-only after its own genuine RED is independently accepted. EV-9B remains
withheld.

## Suggested skills

- `/tdd` for the one-line RED → GREEN cycle.
- `/inspect-orc` for independent post-GREEN verification.
- `/weed` for the spec/test/reducer/cache-version seam check.

## Report back

Report exact RED/GREEN counters, old/new read-model hash, unchanged command/test/spec hashes, version-2 and version-3
cache-key evidence, canonical/legacy/catalog equality, event/projection/replay evidence, full regression/Allium/weed
counts, exact `43 obligations, M covered, K uncovered`, every mock/stub/TODO/skip/skeleton, misstep, file/status/staging,
and JVM result.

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

Project binding: use `/inspect-orc`; verify both returned values and projections; preserve generated tests; compare
warning-bearing Allium diagnostics with `specs/COVERAGE.md`; do not commit, stage, or deploy unless asked.
