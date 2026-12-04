# EV-5B unlinked and in-flight exit-not-ready handoff

**Scope:** implement only DET-E2E-224's two read-only exit-readiness outcomes
through the accepted cause-shaped public boundary. A running Evolution record
with no linked trace returns `execution-not-linked`; a running record linked to
a durable nonterminal ORC tick returns `execution-still-running`. Neither path
authors an event or Grain transaction.

This fresh-context brief was written after propagation produced, and fresh
`/inspect-orc` independently accepted, the stable assertion RED. It is the
repository's custom per-slice implementation handoff, not the vendored
whole-conversation `handoff` skill.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/EV-5B-projection-derived-exit-gate.md`.
3. `specs/ontology.allium`: rules
   `RejectUnlinkedEvolutionExitEvaluation` and
   `RejectInFlightEvolutionExitEvaluation`, plus the neighboring router rules
   only to preserve their future ownership.
4. Frozen tracer
   `components/ontology/test/ai/obney/orc/ontology/ev5b_exit_evaluation_not_ready_regression_test.clj`.
5. Accepted cycle-zero wrapper in
   `components/ontology/src/ai/obney/orc/ontology/interface.clj`:
   `evaluate-evolution-exit! [ctx run-id]` and private
   `process-ontology-command`.
6. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`:
   `tenant-scoped?`, anomaly construction, `start-evolution-run`, and nearby
   read-only/early-return command conventions. Also read public
   `orc/get-tick` usage in this file.
7. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`:
   the closed EV-9 commands around `:ontology/start-evolution-run` and
   reconciliation commands.
8. EV-5A reason-discriminated public outcomes in `interface.clj`, especially
   `cancel-evolution-run!`; domain reason keywords type retryable outcomes
   without a Cognitect anomaly or redundant `:retryable?` field.

## Accepted RED and frozen inputs

- DET-E2E-224 SHA-256:
  `840a4e162c53d86dfc6bebaa977fc464e48cde816e6865c92decca0a20c54556`.
- Current production SHA-256 values:
  - `core/commands.clj`:
    `9e36307a3a45adb52eca742e284d8007b46d0df806368e2ac95a8ce6330f932f`
  - `interface/schemas.clj`:
    `ada64e6fe2d22e8892e5285c88db2b4e3d7a6db15a8c37a0c4a1e60accd06035`
  - `core/read_models.clj`:
    `f252865a42b6eb548714a3208a47274f796492743d50fd91015ae79f77c7315b`
  - `specs/ontology.allium`:
    `8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`
- Fresh inspection reproduced twice:
  `1 test / 12 assertions / 10 pass / 2 fail / 0 errors`.
- Both failures compare the exact expected reason-discriminated maps against
  Grain's current `not-found / "Unknown Command"` anomaly.
- Every reachability and no-effect assertion is green.
- The unlinked fixture is real public state: `run-evolution!` lands the running
  run and Source-pass facts, then an injected dispatch interruption occurs
  before ORC dispatch/linking. The durable run has nil `:execution-trace-id`.
- The in-flight fixture publishes the canonical workflow and blocks a real code
  node on an injected promise. Public `run-evolution!` durably links the run to
  a genuinely running tick; tick start, node start, value write, and link facts
  exist. No sleep determines readiness.
- Unknown or foreign-tenant runs are projection-invisible and must remain
  not-found anomalies, not not-ready successes.
- Accounting remains EV-5B `34 / 0 / 34` until green plus fresh inspection.
  The slice proposes credit only for the two named success rules.

## Exact change

1. Register one closed command schema:

   ```clojure
   :ontology/evaluate-evolution-exit
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/evaluate-evolution-exit]]
    [:run-id :uuid]]
   ```

   Caller-authored lifecycle, outcome, reason, stage, trace, CQ metrics,
   iteration, Source state, fragmentation, and precedence remain impossible.
2. Register `defcommand :ontology evaluate-evolution-exit` with
   `{:authorized? tenant-scoped?}`. Read the exact run through
   `rm/get-evolver-run`; read its linked tick through public `orc/get-tick` only
   when `:execution-trace-id` is present.
3. Preserve unknown and foreign-tenant behavior as a Cognitect not-found
   anomaly. Do not turn absence into `execution-not-linked`.
4. For a projected `:running` run with nil trace, return only:

   ```clojure
   {:command-result/data
    {:run-id run-id :reason :execution-not-linked}}
   ```

5. For a projected `:running` run with a linked durable tick whose status is
   not terminal, return only:

   ```clojure
   {:command-result/data
    {:run-id run-id :reason :execution-still-running}}
   ```

   The established ORC terminal statuses are `:completed` and `:cancelled`.
6. **Omit `:command-result/events` entirely** on both successful not-ready
   branches. Grain treats an explicit empty vector as a transaction candidate;
   the public adapter already normalizes an absent internal event vector to
   `:events []`.
7. Fail closed for states outside this slice without authoring an event. A
   non-running run, missing/corrupt linked tick, or terminal linked tick may
   return a conflict/not-found anomaly as appropriate, but must not fabricate
   one of the two accepted success reasons. Do not implement terminal
   cause-specific readiness or final exit classification in this slice.
8. Add no event schema, event constructor, reducer, read model, query,
   processor, clock, CAS, lock, retry, or projection version.

## TDD cycles — one vertical cycle at a time

1. Reproduce the frozen RED unchanged and require exactly `10 pass / 2 fail`.
2. Add the closed command schema and the smallest authorized handler for the
   unlinked branch. Rerun DET224: unlinked becomes green while the in-flight
   assertion remains the sole failure.
3. Add the linked tick read and nonterminal branch. Rerun DET224 to `1 / 12`
   green twice in fresh JVMs.
4. Instrument the command processor/event store to prove neither branch returns
   internal events nor appends an empty transaction. The public results must be
   exactly:

   ```clojure
   {:run-id <id> :reason :execution-not-linked :events []}
   {:run-id <id> :reason :execution-still-running :events []}
   ```

5. Probe unknown run and a real same-ID foreign tenant; both remain not-found
   and append nothing. Probe tenantless public invocation; cycle-zero forbidden
   behavior remains unchanged.
6. Reversibly disable only each readiness branch. DET224 must fail only its
   corresponding expected result while reachability/effect assertions remain
   green. Restore byte-exact intended production and rerun green.
7. Rerun the cycle-zero tracer and a bounded EV-4/EV-5A lifecycle surface.
   Never run the forbidden EV-9A catalog namespace or a structural superset.
8. Run `/weed` check mode, `allium check specs`, `allium analyse specs`,
   `git diff --check`, hashes, and JVM audit. Preserve the warning-bearing
   ontology `94` and all-spec `168` baselines with zero errors/findings.
9. Stop. Leave DET224 unchecked and accepted accounting at `34 / 0 / 34` for
   fresh `/inspect-orc`.

## Do NOT touch

- Do not edit DET224, `specs/*.allium`, checklist/accounting docs, issues,
  handoffs, public wrapper, read models, EV-5A terminal mechanics, or unrelated
  dirty files.
- Do not emit an event or return explicit internal `:command-result/events []`.
- Do not add a generic Terminal event, result projection, query, processor,
  placeholder terminal classifier, or caller-authored cause fields.
- Do not classify terminal traces, CQ exhaustion, Source reconciliation,
  mandatory stages, fragmentation, success, budget, safety, Review, or
  precedence. Those remain later slices.
- Do not use private ORC handlers, raw/bare appends, mutable cache authority,
  reflection, `resolve`, sleeps, retry loops, mocks as behavioral authority,
  test-only branches, TODOs, stubs, skeletons, fallbacks, placeholders, or
  sentinels.
- Do not run `ev9a_run_owned_question_catalog_contract_test.clj` or a
  structural superset containing it.
- Do not commit, stage, deploy, clean, remove, or revert unrelated work.

## Orchestrator live QA and adversarial inspection

Fresh `/inspect-orc` will reconstruct both public fixtures, verify exact durable
run/link/tick evidence, rerun DET224 twice, and attack timing/promise cleanup.
It will instrument the internal handler result and event store to prove omitted
events and zero empty transactions; probe unknown/foreign/tenantless isolation;
mutate each reason branch independently; and ensure terminal/non-running states
do not receive these reasons. It will re-read the closed schema and handler,
run a bounded lifecycle surface, `/weed`, Allium checks, patch hygiene, hashes,
and JVM audit.

No browser, network, model, or hardware path applies. Live QA is the public
ORC/Ontology boundary over real in-memory Grain v3. Postgres compatibility is
preserved by the tenant-scoped v3 command/read protocol; no live Postgres claim
is made.

## Dependency rule

Do not pre-write the terminal/cause-specific or final classification handoff.
After DET224 passes fresh inspection, propagate the next rule against the real
registered schema/handler and exact fail-closed terminal return shape.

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

Repository extension: use `/inspect-orc`; compare Allium checks with
`specs/COVERAGE.md`; run `/weed` in check mode; preserve
`34 obligations, M covered, K uncovered` and reasons for every uncovered item
or generated mock/stub/TODO/skeleton; confirm DET224 and `specs/*.allium`
remain unchanged after the accepted RED.
