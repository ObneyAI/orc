# EV-9B Complete-success implementation handoff

**Scope:** implement only the independently accepted RED for
`rule-success.CompleteCompetencyQuestionIntervention`. This is a fresh-context, just-in-time implementation brief,
not a conversation compaction. It was written after the repaired generated tracer and the throwaway evidence-selector
prototype were independently inspected against the real accepted Start/router API.

## Accepted RED and current state

- Spec: `specs/ontology.allium`, `CompleteCompetencyQuestionIntervention` and its immediately preceding helper-policy
  comments. SHA-256: `16567b4db8b3c60e2f564ebdf1464481ed8c78d61d8b11c1b4bb95e21adf1015`.
- Unchanged generated tracer:
  `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_complete_success_regression_test.clj`.
  Accepted repaired SHA-256: `8cc8367c3f69152eab16c9659f9166429a51445fbf0e029e4248204a6f38a1c6`.
- Checklist obligation: unchecked `DET-E2E-181` in `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`. Keep it unchecked until
  implementation and fresh `/inspect-orc` acceptance.
- Cycle-zero compiler RED, reproduced from the repository root with the accepted tracer unchanged:

  ```text
  Syntax error compiling at (ai/obney/orc/ontology/ev9b_intervention_complete_success_regression_test.clj:138:17).
  No such var: ontology/complete-competency-question-intervention!
  ```

  This proves only that the public surface is absent; it covers no behavioral obligation. The accepted Start control
  remains present and is exercised by the same tracer through
  `ontology/start-competency-question-intervention!` before the missing Complete call.
- Frozen pre-implementation source hashes:
  - `interface/schemas.clj`: `dfccc69fdfca170c7b19dfb024f792a602a6904b403c029f0c003732cbf12fe3`
  - `core/commands.clj`: `a3126732cfd1375638d023abfe83990b617e0367a9cfdba03122d0a3cdb479c2`
  - `core/read_models.clj`: `2bb7d857b29241acdd321489ae6a1d9a9a5a2c4b21c84e212915f725c1fbbe6b`
  - `interface.clj`: `2921832ef6ec6114d26ff59df2741df8b92500b58a848d2ea64a83791f4ea5fe`
- Allium state is plan `923`. Accounting before this obligation lands is
  `EV-9B: 30 obligations, 19 covered, 11 uncovered` and
  `EV-9: 117 obligations, 57 covered, 60 uncovered`.
- The warning-bearing baseline is 94 ontology diagnostics (89 information / 5 warnings), 168 all-spec diagnostics
  (135 information / 33 warnings), zero errors, and zero process findings. It is not a clean/no-diagnostic baseline.

## Read first, in this order

1. `AGENTS.md`, then `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`, especially events-first writes, tenant-scoped v3 storage, and projection readback.
3. `specs/ontology.allium`: `CompetencyQuestionIntervention`, the adjacent Start/Create/Replay rules, the three
   helper-policy comments beginning `resulting_question_evaluation`, `question_has_system_failure`, and
   `distinct_accepted_concepts_descended_from`, then `CompleteCompetencyQuestionIntervention` and its nine failures.
4. `docs/build-timeline/issues/ontology-evolution-contract/EV-9B-reservation-bound-question-intervention.md`,
   `specs/COVERAGE.md`, and unchecked `DET-E2E-181`.
5. The unchanged accepted tracer named above. Read its namespace and helpers, then follow its public setup calls; do
   not edit it during RED or GREEN.
6. `components/ontology/src/ai/obney/orc/ontology/interface.clj`: the real
   `start-competency-question-intervention!`, Question/evaluation reconciliation, `get-concept-drafts`,
   `get-accepted-draft-contributions`, and relevant Source-pass/attempt public reads.
7. `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`: the closed Start command/event shapes,
   evaluation, `container-extraction-attempt-recorded`, `execution-failure-recorded`, `concept-draft-recorded`, and
   `accepted-draft-contribution-recorded` schemas.
8. `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`: `linked-child-trace?`, raw UUIDv7 ordering
   helpers such as `at-or-before?`/`before-event?`, the accepted Start handler and CAS, and existing tenant-scoped v3
   raw-read/CAS snapshot patterns.
9. `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`: `question-evidence-events`,
   `question-evidence*`, Start reduction/Producer claim, and `evolution-question-evidence` version 4.
10. `components/ontology/src/ai/obney/orc/ontology/core/evolution_review.clj` (the implementation behind the public draft
    and accepted-contribution reads), plus the public ORC `get-tick` contract used by `linked-child-trace?`.
11. `development/prototypes/ev9b_completion_evidence_PROTOTYPE_WIPE_ME/NOTES.md` and `README.md`, followed by both
    independent prototype inspection transcripts at `/private/tmp/ev9b-prototype-inspect-1.txt` and
    `/private/tmp/ev9b-prototype-inspect-2.txt`. These are evidence and caveats, not production code.

## Exact public surface and schemas

Add this public boundary in `interface.clj`:

```clojure
(complete-competency-question-intervention! ctx params)
```

It must deny tenantless calls before storage, exactly like Start, then dispatch the authorized command. The caller's
closed payload contains only:

```clojure
{:command/id       <uuid>
 :run-id           <uuid>
 :question-id      <uuid>
 :intervention-id  <uuid>
 :execution-trace-id <uuid>}
```

The command processor supplies `:command/name :ontology/complete-competency-question-intervention` and
`:command/timestamp`; the registered closed command schema must include those two processor fields plus precisely the
five caller fields above. Register the handler with explicit `{:authorized? tenant-scoped?}`. Do not accept a
Producer, reservation, evaluation, verdict, Concept count, or completion time from the caller.

Add the closed event `:ontology/competency-question-intervention-completed` with exactly these body fields:

```clojure
{:intervention-id         :uuid
 :run-id                  :uuid
 :ontology-id             :uuid
 :question-id             :uuid
 :producer-id             :uuid
 :reservation-id          :uuid
 :execution-trace-id      :uuid
 :resulting-evaluation-id :uuid
 :resulting-verdict       [:enum :pass :fail :unknown]
 :new-distinct-concepts   :int
 :completed-at            :string}
```

Alongside `:event/type` and the standard closed `:event/tags` set, emit the exact identity tags
`[:ontology ontology-id]`, `[:evolution-run run-id]`, `[:competency-question question-id]`,
`[:competency-question-producer producer-id]`, `[:evolution-budget-reservation reservation-id]`,
`[:competency-question-intervention intervention-id]`, `[:competency-question-evaluation resulting-evaluation-id]`,
and `[:tick execution-trace-id]`. Construct it with `event-store-v3/->event`; never supply `:event/id` or
`:event/timestamp`. Every direct v3 read or append is tenant-scoped with `:tenant-id`.

Return command data containing exactly the public derived completion result:

```clojure
{:intervention-id intervention-id
 :run-id run-id
 :question-id question-id
 :resulting-verdict derived-verdict
 :new-distinct-concepts derived-count
 :completed-at server-time}
```

The normal processor result may also expose its one `:events` entry; the unchanged tracer requires exactly one event.
The Question projection must update the matching Intervention's three optional fields and advance the matching
Producer to `:completed` in every existing public navigation (Question producers, catalogs, and evaluation/catalog
copies), without rewriting immutable Start, reservation, evaluation-lineage, or contribution evidence. Add the new
event to `question-evidence-events`, implement its reducer, and bump `evolution-question-evidence` from version 4 to
version 5 so existing projections rebuild rather than retaining the old reducer shape.

## Pure evidence decision

Keep derivation in one pure function over plain pre-read facts; keep event-store and ORC reads in the command's thin
effectful edge. The decision is `completable` or a fail-closed reason, never a best-effort winner.

1. Read the exact Intervention from the run-owned Question and require the supplied trace to equal its immutable focal
   trace. Require the Intervention incomplete, its Producer claimed, and the focal tick terminal success.
2. Locate the focal terminal **durable event fact** and order candidates using raw UUIDv7 `:event/id`. Do not use
   application timestamp strings, event `:event/timestamp`, projection vector positions, or “first/latest” selection.
3. Select exactly one `:ontology/competency-question-evaluated` fact whose run and Question equal the Intervention's,
   whose raw event ID is strictly after the focal terminal fact, and whose evaluation trace is a strict descendant of
   the focal trace. Zero or multiple candidates, missing ticks, a cycle, self-as-descendant, or ambiguous lineage fail
   closed. The accepted policy explicitly forbids silently choosing first or latest.
4. System-failure scope is the entire run-owned Question, not only the currently completing Intervention: inspect all
   Question-owned Intervention focal subtrees. A durable `:ontology/execution-failure-recorded` in the same run that
   is at or strictly below any of those focal traces blocks completion. Failure events have no Question field, so
   derive ownership from Intervention-to-trace lineage. Missing, cyclic, or ambiguous attribution fails closed.
5. Count only accepted Concept contributions with a complete stable join:
   `contribution.draft -> concept draft.attempt -> container extraction attempt.execution-trace-id`. Retain attempts
   whose trace is a strict descendant of this completing Intervention's focal trace, then deduplicate by stable
   `:concept` UUID. Duplicate accepted occurrences count once. Wrong-run facts, sibling traces, unresolved/multiple
   joins, missing lineage, and cycles fail closed; do not count contribution rows or total graph growth.
6. Derive `resulting-evaluation-id`, `resulting-verdict`, `new-distinct-concepts`, and `completed-at` server-side. Read
   the time exactly once through injected capability `:ontology/intervention-completion-now`, defaulting to the real
   clock. Call it only after eligibility is established and before the append snapshot is checked.

The prototype proved deterministic zero and positive/deduplicated cases and fail-closed missing lineage, ambiguity,
system failure, and focal failure. It did not use Grain/ORC, prove query cost, or prove concurrency/CAS. Its first
unmatched parenthesis, incorrect baseline-lineage window, and different-root harness classification were fixed before
the conclusion. The directory is explicitly `PROTOTYPE_WIPE_ME`: absorb its conclusions, but copy no prototype source,
fixtures, keys, ordering integers, or reducer into production. The orchestrator owns deletion after handoff inspection.

## Atomic pre-read, append fence, replay, and concurrency

Use one tenant-scoped raw pre-read sufficient to freeze all causal coordinates. The snapshot/CAS type set must cover:

```clojure
#{:ontology/competency-question-intervention-started
  :ontology/competency-question-intervention-completed
  :ontology/competency-question-producer-recorded
  :ontology/competency-question-evaluated
  :ontology/execution-failure-recorded
  :ontology/accepted-draft-contribution-recorded
  :ontology/concept-draft-recorded
  :ontology/container-extraction-attempt-recorded
  :sheet/tree-tick-started
  :sheet/tree-tick-completed
  :sheet/tick-cancelled}
```

Filter the tenant-wide CAS input to the real run/Question/Intervention and linked traces inside the predicate rather
than dropping relevant facts via a tag combination. Freeze and compare these coordinates from the raw pre-read to the
CAS re-read:

- the one immutable Start fact for `(run, question, intervention, producer, reservation, focal trace)` and absence of
  a prior completion;
- the claimed Producer coordinate and every Question-owned Intervention focal root used for failure attribution;
- the focal terminal-success fact and the complete tick-parent fingerprints used by all evaluation, failure, and
  contribution ancestry walks;
- the canonically sorted candidate-evaluation facts, including raw event ID, evaluation ID, run, Question, trace, and
  verdict;
- the canonically sorted relevant failure facts;
- the canonically sorted accepted-contribution → draft → attempt facts, including every stable ID/link and the
  attempt trace.

Do not compare timestamps or public projection vector indexes. A relevant evaluation, failure, contribution/join,
lineage terminal/cancellation, Producer transition, or competing completion between pre-read and append must make the
CAS predicate false and append nothing. Provide an injected
`:ontology/before-intervention-completion-append!` capability with a no-op real default, mirroring the accepted Start
seam, so later race tests can deterministically pause at the fence.

Address exact command retry and simultaneous completion using current Grain/command conventions: an exact retry must
not resample time or append a second completion, and competing completions must yield at most one durable completion
event. Do not invent a broad semantic replay rule or claim any of the nine Complete failure obligations from this
success tracer. If current command-id deduplication does not supply exact replay, implement only the smallest durable
same-command result recovery consistent with existing handlers; report the observed convention. Dedicated subsequent
failure/replay tracers remain required before those obligations can be marked covered.

## Files allowed to change

Only these four production files:

- `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj`
- `components/ontology/src/ai/obney/orc/ontology/core/commands.clj`
- `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj`
- `components/ontology/src/ai/obney/orc/ontology/interface.clj`

The generated test and `DET-E2E-181` remain unchanged during implementation. After independent acceptance, the
orchestrator—not the implementation agent—updates the checklist, coverage/accounting, issue/walkthrough, and loop
ledger.

## Exact TDD cycle list

0. Verify all frozen hashes and current accounting. Add **only** the closed command/event schemas, explicitly
   authorized handler registration with a surface-only unsupported/anomaly result, public `[ctx params]` wrapper,
   reducer method registration needed to compile, and read-model version bump. Do not implement completion behavior.
   The unchanged tracer must advance past line 138 and reach assertion-level RED. Independently `/inspect-orc` that
   assertion RED before implementing logic; stop if it is green or fails in setup/Start instead.
1. Re-run the unchanged tracer and record its exact assertion failures. Do not edit it, add fallbacks, or treat the
   cycle-zero compile RED as behavioral coverage.
2. Implement the smallest pure selector and thin tenant-scoped pre-read that makes only the accepted success path
   eligible. Use raw UUIDv7 fact ordering and exact strict lineage.
3. Emit one closed completion event with server-derived result/count/time, the injected real-default clock and
   before-append seams, and the atomic CAS snapshot above.
4. Reduce that event into the Intervention and every public Producer navigation. Re-run the unchanged focused tracer
   to GREEN twice and verify its returned data, one raw event, and Question projection independently.
5. Refactor only after GREEN, keeping the selector pure and capability seams narrow; rerun focused proof after each
   refactor.
6. Run the safe explicit EV-9B aggregate (the accepted Start success/integrity/replay/conflict and `.1/.2/.4` through
   `.10` failure namespaces) and preserve the prior `16 tests / 561 assertions` control plus the new tracer's counts.
   Never include the forbidden stale EV-9A test or any structural superset.
7. Run the smallest relevant ontology brick gate, then `/weed` in check mode over this spec/code seam,
   `allium check specs`, `allium analyse specs`, and `git diff --check`. Compare diagnostic counts and severities with
   the warning-bearing baseline; do not call it clean.
8. Report exact test/assertion counts, hashes, event/projection readback, replay/concurrency observations, CAS mutation
   sensitivity, every mock/stub/TODO/skeleton, and every harness or implementation misstep. Do not pre-write later
   Complete-failure tests.

### Exact safe test commands

Focused Complete-success tracer (after cycle-zero makes the namespace compile):

```bash
clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test) (let [r (clojure.test/run-tests 'ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test)] (shutdown-agents) (System/exit (if (zero? (+ (:fail r) (:error r))) 0 1)))"
```

Safe accepted EV-9B Start/router control, explicitly enumerated so the forbidden stale EV-9A namespaces are not
loaded as test targets:

```bash
clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.ontology.ev9b-intervention-start-integrity-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-replay-conflict-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-replay-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-requires-available-producer-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-requires-exact-focal-child-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-requires-nonterminal-trace-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-requires-producer-ownership-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-requires-question-ownership-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-requires-reservation-dimension-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-requires-running-run-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-requires-single-use-reservation-trace-regression-test 'ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test) (let [n '[ai.obney.orc.ontology.ev9b-intervention-start-integrity-regression-test ai.obney.orc.ontology.ev9b-intervention-start-replay-conflict-regression-test ai.obney.orc.ontology.ev9b-intervention-start-replay-regression-test ai.obney.orc.ontology.ev9b-intervention-start-requires-available-producer-regression-test ai.obney.orc.ontology.ev9b-intervention-start-requires-exact-focal-child-regression-test ai.obney.orc.ontology.ev9b-intervention-start-requires-nonterminal-trace-regression-test ai.obney.orc.ontology.ev9b-intervention-start-requires-producer-ownership-regression-test ai.obney.orc.ontology.ev9b-intervention-start-requires-question-ownership-regression-test ai.obney.orc.ontology.ev9b-intervention-start-requires-reservation-dimension-regression-test ai.obney.orc.ontology.ev9b-intervention-start-requires-running-run-regression-test ai.obney.orc.ontology.ev9b-intervention-start-requires-single-use-reservation-trace-regression-test ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test] r (apply clojure.test/run-tests n)] (shutdown-agents) (System/exit (if (zero? (+ (:fail r) (:error r))) 0 1)))"
```

Use `clojure -M:poly test brick:ontology` only after the explicit namespace gates and only if its current selection can
be proven not to load the forbidden stale test; otherwise report that the broad brick gate is intentionally withheld.
The exact non-test gates are `allium check specs`, `allium analyse specs`, and `git diff --check`.

## Do NOT touch

- Do not edit `specs/*.allium`, the generated Complete-success tracer, checklist, issue, coverage ledger, loop ledger,
  prototype, or unrelated user changes.
- Do not weaken, narrow, mock away, reorder, or replace any accepted/generated assertion after the RED proof.
- Do not run or patch
  `components/ontology/test/ai/obney/orc/ontology/ev9a_run_owned_question_catalog_contract_test.clj` or a structural
  superset such as `ev9a_structural_superset_inspection_test.clj`; do not issue a test command that transitively loads
  them.
- Do not implement or claim Complete failures `.1` through `.9`, refusal, Producer failure, Question closure, EV-9C,
  EV-9D, EV-9I, or DET-E2E-170.
- Do not use bare event-store appends, caller-authored completion facts, total graph growth, contribution-row counts,
  “first”/“latest” candidate selection, application timestamps, projection positions, sleeps, locks, reflection,
  fallback/sentinel compatibility, query-time synthesis, hard-coded fixture IDs, or prototype ordering integers.
- Do not loosen Start/router authorization, replay, lifecycle, reservation, trace, evaluation, Producer, or CAS guards.
- Do not stage, commit, deploy, clean, delete, or rewrite anything outside the four allowed production files.

## Orchestrator live QA and independent acceptance

No external hardware, browser, real device, network, or LLM call is needed: this slice is deterministic over real
Grain storage, ORC traces, authorized public commands, and public projection readback.

The orchestrator will:

- independently reproduce cycle-zero assertion RED before GREEN, then run the unchanged focused tracer twice;
- inspect the exact raw completion event and all public Question/Producer projections, not only returned data;
- attack caller-authored extra fields and tenantless dispatch before storage;
- deterministically pause at `:ontology/before-intervention-completion-append!` and inject competing evaluation,
  failure, contribution/join, terminal/cancellation, and completion facts to falsify stale snapshots;
- probe exact command retry, simultaneous completion, zero Concept count, distinct-Concept dedupe, wrong run/Question,
  sibling traces, missing/cyclic lineage, and all-Question-intervention failure scope without prematurely crediting the
  later obligations;
- run the safe explicit EV-9B aggregate, relevant ontology brick gate, process/JVM hygiene, `git diff --check`, fresh
  `/inspect-orc`, `/weed` check mode, and both Allium gates;
- preserve and report `30 obligations, M covered, K uncovered`, with a reason for every uncovered obligation and every
  mock, stub, TODO, or skeleton; verify no `specs/*.allium` change and no generated-test weakening after RED.

After acceptance of this one success obligation, expected accounting is
`EV-9B: 30 obligations, 20 covered, 10 uncovered` and
`EV-9: 117 obligations, 58 covered, 59 uncovered`; those numbers are not earned until the fresh inspection passes.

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

Repository spec-integrated inspection extension: use `/inspect-orc`; independently rerun `allium check` and
`allium analyse` and compare exact severities/counts with `specs/COVERAGE.md`; run `/weed` in check mode and classify
every divergence as spec bug, code bug, aspirational design, or intentional gap; audit all 30 EV-9B obligations and
preserve the `N obligations, M covered, K uncovered` line with reasons for uncovered obligations and every generated
mock/stub/TODO/skeleton; confirm no spec edit and no generated-test weakening after RED.

## Dependency rule

If a slice's handoff needs an earlier subagent's *real produced API*, do NOT pre-write it; craft it **after** the
blocker lands and is inspected, from the real signatures. This handoff satisfies that rule: Start/Create/Replay and
all owned Start failures were independently accepted, the Complete-success tracer's genuine missing-surface RED was
repaired and independently accepted, and the prototype was independently inspected before this brief. Handoffs for
the nine Complete failures must wait for this implementation's real signatures and fresh `/inspect-orc` acceptance.

## Suggested skills

- `/tdd` for cycle-zero surface RED → independently accepted assertion RED → minimal GREEN → refactor.
- `/inspect-orc` for mandatory independent adversarial acceptance.
- `/weed` and `/allium` for spec/code reconciliation and the next EV-9B slice.
