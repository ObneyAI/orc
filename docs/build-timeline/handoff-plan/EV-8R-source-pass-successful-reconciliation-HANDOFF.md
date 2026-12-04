# EV-8R SourcePass successful-reconciliation handoff

**Scope:** implement only DET-E2E-228 and exactly
`rule-success.ReconcileSettledSourcePassWithLandedConcepts`. When the final
successful selected Container attempt is reconciled and at least one distinct
Concept is accepted, append one server-derived SourcePass reconciliation fact
in the same Grain transaction and project its exact outcome and counts.

This fresh-context brief was written only after `/propagate` and an independent
`/inspect-orc` pass accepted the hardened RED against the real EV-8 APIs.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/EV-8R-source-pass-successful-reconciliation.md`.
3. `components/ontology/CONTEXT.md`: SourcePass, Evolver Run, Concept draft,
   Concept, and Review case.
4. `specs/ontology.allium`, especially
   `ReconcileSettledSourcePassWithLandedConcepts`.
5. Frozen DET-E2E-228:
   `components/ontology/test/ai/obney/orc/ontology/ev8r_source_pass_successful_reconciliation_test.clj`.
6. Accepted EV-8 fixture and contract tests.
7. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`, especially
   `complete-source-pass-malformation`, `source-pass-systemic-event`, and
   `reconcile-attributed-concept-drafts`.
8. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`, especially
   `evolution-source-pass-events` and `evolution-source-passes*`.
9. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj` and the
   unchanged public wrapper `reconcile-attributed-concept-drafts!` in
   `components/ontology/src/ai/obney/orc/ontology/interface.clj`.

## Accepted RED and frozen inputs

- Accepted-RED DET228 SHA-256:
  `f4c714801a610c581f561094870b1f384ae4eca69bfef57239701713543d70a0`.
  Inspection later hardened only its durable-history oracle against unrelated
  asynchronous stage accounting; the current frozen SHA-256 is
  `a14b1eb191856664372681fb754a0c851a64e10d2c6880544419e6ad520ccbc2`
  after DET-E2E-229 added the mixed-settlement guard, DET-E2E-230 added the
  non-running-Run guard, DET-E2E-231 added the zero-Concept guard, and
  DET-E2E-232 added systemic-malformation precedence.
- Production/spec hashes:
  - commands: `77a2ac410e2171c8c23b51c50e9af47798433e3471447d876988c07a632341a8`
  - read models: `f252865a42b6eb548714a3208a47274f796492743d50fd91015ae79f77c7315b`
  - schemas: `b8a81f880fce6581d6d6bed3284d3ed89789794a69f170f79a447769246a63b6`
  - interface: `0cba33b65e3149379d56db9cc5ff926951bfbeb65de18e68442679b8e08e6009`
  - ontology spec: `31b1abcfc69f06d73a02c35fbc04bb5bb81ea4495c914e8c37745d2d4ceac2f5`
- Independent `/inspect-orc` reproduced twice in fresh JVMs:
  `1 test / 35 assertions / 22 pass / 13 fail / 0 errors`.
- All 22 premises and the existing EV-8 three-fact transaction are healthy.
  The 13 failures arise only from the absent reconciliation event, schema,
  ownership, same-transaction membership, and projection reduction.
- Accounting stays **7 obligations, 0 covered, 7 uncovered** until GREEN is
  independently accepted.

## Exact change

1. Register closed event schema `:ontology/source-pass-reconciled` with exactly
   `:event/type`, `:event/tags`, `:run-id`, `:pass-id`, `:outcome` fixed to
   `:reconciled`, `:drafts-extracted`, `:concepts-committed`, and
   `:reconciled-at`.
2. In `reconcile-attributed-concept-drafts`, derive successful settlement from
   the existing pass-wide completion calculation, including the pending atomic
   batch. Require the Run to remain `running`, pass outcome `pending`, complete
   selected-attempt reconciliation, non-systemic malformedness, and at least
   one accepted distinct Concept.
3. Append exactly one reconciliation event beside the existing draft, Concept,
   and contribution facts in the same command result. Tags must be exactly the
   owning Ontology, Evolution run, and SourcePass.
4. Set `drafts-extracted` to the unique evaluated draft count and
   `concepts-committed` to the count of distinct accepted Concept identities,
   including pending batch facts. Occurrence count is not the Concept count.
5. Add the event to the SourcePass read-model subscription, reduce only the
   matching pass to `reconciled` with the two event-owned counters, and bump the
   projection version.
6. Extend the command CAS over the new settlement fact and all competing
   immutable pass/run terminal facts required to prevent duplicate or stale
   terminal rewrites. Preserve tenant-scoped v3 semantics and replay behavior.
7. If a downstream frozen evaluation coordinate explicitly enumerates causal
   SourcePass settlement fact types, add the new fact there; do not broaden this
   slice or claim that behavior without a test.
8. Do not add a new public method, processor, asynchronous transaction, or
   caller-authored classification. If the real API makes this shape impossible,
   stop and report the mismatch.

## TDD cycles

1. Reproduce the frozen accepted RED: `22 pass / 13 fail`.
2. Add only the schema, server-derived command event/CAS, and reducer; make
   DET228 fully GREEN without changing its assertions.
3. Run the accepted EV-8 contract and adversarial tests to preserve quarantine,
   Review, and systemic-malformation behavior.
4. Mutation proof: remove only reconciliation emission or reduction, reproduce
   the bounded RED, and restore byte-for-byte.
5. Run the focused adjacent namespaces, `/weed` check mode, Allium warning-bearing
   baselines, `clojure -M:poly check`, `git diff --check`, hashes, and JVM
   hygiene. Never run the forbidden EV9A structural suite.

## Do NOT touch

- DET228, any `specs/*.allium`, glossary, ADR, public interface, Grain event
  store, or unrelated processor/read model/command.
- The mixed non-systemic quarantine branch, distinct-Concept multi-occurrence
  branch, zero-accepted branch, replay/concurrency branches, open-Review run
  completion fence, EV5B classification, EV11, EV9PI, or DET170.
- No weakened assertion, direct private-handler test, mock return, stub, TODO,
  skeleton, sleep, process-local lock, bare append, new processor, commit,
  stage, deploy, or publish.
- Never run `ev9a_run_owned_question_catalog_contract_test.clj` or a structural
  superset containing it.

## Live QA the orchestrator will run

- DET228 twice in fresh JVMs.
- Accepted EV-8 contract/adversarial coverage and a bounded adjacent surface.
- Exact returned/durable four-fact vector, one owning Grain transaction, closed
  schema, durable envelope, exact ownership tags, projection-only specified
  change, and absence of the systemic fact.
- Emission/reducer mutation RED and byte-exact restoration.
- `/weed`, Allium check/analyse against the recorded warning baselines,
  Polylith check, diff/hash/JVM hygiene.

## Dependency rule

This handoff depends on the real accepted EV-8 reconciliation command and
SourcePass reducer signatures inspected above. Do not invent a parallel API.
The mixed-quarantine and distinct-Concept handoffs must be written only after
this slice lands and passes fresh `/inspect-orc`, using the actual resulting
event and reducer signatures.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

## Report back

- Exact changed files/hashes; RED, GREEN, mutation, and adjacent results.
- Proof counts are server-derived from complete durable-plus-pending pass facts,
  the reconciliation is in the same transaction, and CAS prevents duplicates.
- `7 obligations, M covered, K uncovered`; all divergence classifications;
  every mock, stub, TODO, skip, skeleton, bare append, and misstep.
