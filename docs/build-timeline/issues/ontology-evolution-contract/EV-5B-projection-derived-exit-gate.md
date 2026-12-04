# EV-5B — Projection-derived exit gate

**Type:** AFK — terminal dispatch and unreconciled-Source classification independently inspected  
**Blocked by:** EV-5A, EV-7, and the canonical CQ/iteration producer, each landed and independently inspected.

## Parent and source of truth

Parent: [`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md). Behavioral source:
[`specs/ontology.allium`](../../../../specs/ontology.allium), specifically the exit-evaluation readiness rules,
exhausted-question/unreconciled-Source/missing-stage rule chains, and `PartialOutcomeIsNotSuccess`.

## What to build

Add one cause-shaped `evaluate-evolution-exit!` boundary that accepts only an Evolution-run identity. It rejects an
unlinked or in-flight ORC trace as not ready. Once the linked trace is durably terminal, the domain derives CQ rates
and iteration exhaustion, Source-pass reconciliation, and completed mandatory stages from projections. It never
accepts caller- or LLM-authored outcome/reason/stage. Missing-stage selection follows the canonical Evolution-stage
order through `export`, not set iteration. The first terminal fact remains immutable.

This slice does not begin until its producers exist. EV-11 later adds fragmentation precedence and successful
whole-gate completion; EV-6 owns budget/safety termination; EV-7 owns stage failure and Source-pass outcomes.

## Cycle-zero boundary inspection

The permanent public boundary is accepted at exact arglist `[ctx run-id]`. A tenantless call returns the established
forbidden anomaly before dispatch. A tenant-scoped call forwards exactly `:ontology/evaluate-evolution-exit` with
only `{:run-id run-id}` as domain payload; the shared command helper supplies transport identity and time. Real
in-memory Grain currently returns `not-found / "Unknown Command"` and writes zero events, which is the genuine RED
shape for the first unlinked/in-flight behavioral propagation cycle—not a product result to preserve.

Fresh `/inspect-orc` reproduced the wrapper-removal compile RED, restored the boundary byte-for-byte, and found no
exit schema, handler, event, reducer, read model, query, fallback, sentinel, TODO, stub, skeleton, or placeholder.
DET-E2E-223 remains unchecked and accounting remains exactly **29 obligations, 0 covered, 29 uncovered** after the
terminal-readiness tend described below.

## Unlinked and in-flight readiness inspection

DET-E2E-224 now accepts the first two behavioral obligations through the permanent public boundary. A real
durably-created running record with no execution link returns `execution-not-linked`; a canonical run linked to a
genuinely running ORC tick returns `execution-still-running`. Both results are read-only: the internal handler omits
`:command-result/events`, Grain performs zero appends (including empty transactions), and the public adapter alone
normalizes the result to `:events []`. Unknown and foreign-tenant identities remain not-found, tenantless access is
forbidden, and non-running, missing/corrupt-tick, and terminal states fail closed without either accepted reason.

Fresh `/inspect-orc` reran the frozen public tracer three times total across the interrupted and resumed inspection,
each at `1 / 12`, and independently mutated each readiness branch; each mutation caused exactly its one reason
assertion to fail (`11 pass / 1 fail`) before automatic fresh-JVM restoration. The closed schema rejects caller
outcome, reason, lifecycle, stage, trace, CQ, iteration, Source, fragmentation, and precedence fields. ORC's public
tick projection has exactly `running`, `completed`, and `cancelled` lifecycle statuses, so accepting only `running`
is aligned with `not execution_trace_is_terminal`; node/root statuses such as `blocked` do not narrow this contract.
Accounting is now **29 obligations, 2 covered, 27 uncovered**. The 27 remaining obligations are aspirational design
owned by the terminal dispatch and final-classification slices; no mock, stub, TODO, skeleton, event, reducer,
read model, query, clock, CAS, or terminal classifier receives credit.

## Terminal-readiness specification correction

The public ORC trace exposes durable terminality but no separate typed exit-gate-result fact. Treating an undefined
`execution_trace_has_exit_gate_result` black box as a second readiness gate made the specification circular: exit
evaluation was required to discover the cause, but the cause-specific not-ready rule required that discovery before
evaluation could begin. The ratified correction makes `execution_trace_is_terminal` the complete execution-readiness
condition. Classification remains server-derived from CQ, iteration, Source-pass, mandatory-stage, and later
fragmentation projections. The unreachable cause-specific not-ready rule and its five obligations were removed.
No new artifact, ADR, implementation behavior, or DET-E2E-225 was invented. The exact current plan owns 29 EV-5B
obligations; DET-E2E-224 still owns only the two already inspected readiness successes.

## Acceptance criteria

- [x] Unlinked and still-running linked traces return typed retryable not-ready results with no domain mutation.
- [x] A durably terminal linked trace triggers one server-derived exit evaluation from projected facts.
- [ ] Exhausted CQ work records `partial/cq_exhausted`; an unreconciled Source records `partial/unreconciled_source`.
- [ ] Missing mandatory stages record `failed/mandatory_stage_failed` and the first missing stage in narrative order.
- [ ] No public input or model output can select lifecycle, outcome, reason, Failed stage, or precedence.
- [ ] Duplicate, late, and concurrent evaluations preserve the first Terminal account and linked trace.

## Spec obligations covered

Exactly **29** stable obligations from `allium plan specs/ontology.allium`:

- `rule-success.EvaluateEvolutionExitAfterExecutionTerminates`
- `rule-failure.EvaluateEvolutionExitAfterExecutionTerminates.1`
- `rule-failure.EvaluateEvolutionExitAfterExecutionTerminates.2`
- `rule-failure.EvaluateEvolutionExitAfterExecutionTerminates.3`
- `rule-success.RejectUnlinkedEvolutionExitEvaluation`
- `rule-failure.RejectUnlinkedEvolutionExitEvaluation.1`
- `rule-failure.RejectUnlinkedEvolutionExitEvaluation.2`
- `rule-success.RejectInFlightEvolutionExitEvaluation`
- `rule-failure.RejectInFlightEvolutionExitEvaluation.1`
- `rule-failure.RejectInFlightEvolutionExitEvaluation.2`
- `rule-failure.RejectInFlightEvolutionExitEvaluation.3`
- `rule-success.FailRunOnExhaustedQuestions`
- `rule-failure.FailRunOnExhaustedQuestions.1`
- `rule-failure.FailRunOnExhaustedQuestions.2`
- `rule-failure.FailRunOnExhaustedQuestions.3`
- `rule-failure.FailRunOnExhaustedQuestions.4`
- `rule-failure.FailRunOnExhaustedQuestions.5`
- `rule-failure.FailRunOnExhaustedQuestions.6`
- `rule-success.FailRunOnUnlandedSource`
- `rule-failure.FailRunOnUnlandedSource.1`
- `rule-failure.FailRunOnUnlandedSource.2`
- `rule-failure.FailRunOnUnlandedSource.3`
- `rule-success.FailRunOnMissingMandatoryStage`
- `rule-failure.FailRunOnMissingMandatoryStage.1`
- `rule-failure.FailRunOnMissingMandatoryStage.2`
- `rule-failure.FailRunOnMissingMandatoryStage.3`
- `rule-failure.FailRunOnMissingMandatoryStage.4`
- `invariant.CanonicalMandatoryStageFailureOrder`
- `invariant.PartialOutcomeIsNotSuccess`

## Prototype and handoff cadence

No prototype was needed for terminal dispatch: the ratified terminality boundary, public run/trace projections, and
Grain event/CAS seam are concrete. `/propagate` produced DET-E2E-225 for only
`rule-success.EvaluateEvolutionExitAfterExecutionTerminates`; fresh `/inspect-orc` hardened the oracle and accepted a
stable `1 / 10` RED with two failures. The JIT implementation brief is now
`docs/build-timeline/handoff-plan/EV-5B-terminal-exit-evaluation-dispatch-HANDOFF.md`, written from the real
`evaluate-evolution-exit! [ctx run-id]` signature and exact terminal-conflict behavior. Any downstream classification
handoff waits until this dispatch fact lands and is independently inspected. If precedence remains under-specified
when fragmentation joins in EV-11, return to `/grill-with-docs` and `/tend`.

## Terminal dispatch inspection

DET-E2E-225 accepts only `rule-success.EvaluateEvolutionExitAfterExecutionTerminates`. A completed or cancelled
linked ORC trace now emits one closed-schema `evolution-exit-evaluated` appendable event through the real authorized
Grain command, with tenant-scoped v3 CAS over the exact Run/Tick coordinate. The durable store owns event ID and
timestamp; the public result remains the normal appendable event. Duplicate, concurrent, and retry calls land one
fact and losers return `conflict / "CAS failed"`. The Evolution projection remains unchanged because this dispatch
fact is deliberately not yet a classification result.

Fresh `/inspect-orc` ran DET225 twice at `1 / 10`, DET224 at `1 / 12`, and the schema/cancelled/concurrency probes
twice at `3 / 34`. Replacing only the terminal branch with the prior conflict reproduced the exact accepted RED
(`8 pass / 2 fail`) before byte-exact restoration and GREEN. The first implementation briefly compensated for an
incorrect test assumption by reading the durable event back through the adapter. Pinned Grain-source diagnosis
proved that the command processor intentionally returns appendable events while the store adds ID/timestamp; the
oracle was corrected and the workaround removed. `/weed` finds the terminal dispatch aligned and classifies all
26 classification obligations as aspirational design for later slices. Allium remains plan `907 / 907`, with the
warning-bearing ontology baseline `94` (`89` information, `5` warnings), all-spec baseline `168` (`135`
information, `33` warnings), zero errors, and zero process findings. Accounting is now **29 obligations, 3 covered,
26 uncovered**; no mock, stub, TODO, skeleton, reducer, projection membership, private classifier, or bare append
receives credit.

## Exit cascade mechanism prototype

The first DET-E2E-226 translation required the identical DET225 call to return and persist both the dispatch and
Terminal facts atomically. Implementation correctly stopped: DET225 freezes one returned/persisted dispatch and an
immediately unchanged Run, so no lawful production predicate could satisfy both tests. A wipeable in-memory logic
prototype compared the two mechanisms through evaluation, restart, processor polling, duplicate delivery, and retry.
The atomic cascade necessarily violated DET225. The reactive cascade preserved DET225, survived a simulated restart,
then produced one idempotent Terminal account in a separate transaction.

The decision is therefore to follow the repository's existing Grain convention: commands emit facts and durable
`defprocessor` handlers react. `evolution-exit-evaluated` is the persisted `ExitGateEvaluated` trigger; a processor
dispatches a server-owned classification command, which derives current projections and writes the first immutable
Terminal account. DET-E2E-226 must observe eventual durable classification rather than require the original command
to return the Terminal event or own both facts in one transaction. This reinforces an existing architecture rule and
does not warrant a new ADR. The prototype was deleted after this result was captured. The atomic handoff was
withdrawn; a replacement may be written only after the corrected reactive RED is independently accepted.

## Unreconciled-Source classification inspection

DET-E2E-226 accepts only `rule-success.FailRunOnUnlandedSource`. The synchronous Run-only command retains DET225's
one appendable dispatch and immediately unchanged projection. Exactly one registered Grain processor consumes that
durable fact, including through startup catch-up, and dispatches the existing server-owned Terminal writer. A
projected SourcePass counts reconciled only when its outcome is exactly `reconciled`; the real `pending` witness
therefore produces one later `terminal / partial / unreconciled-source` account with nil Failed stage in a distinct
singleton transaction.

Fresh `/inspect-orc` ran DET226 twice at `1 / 38`, adjacent DET224/225/dispatch inspection at `5 / 56`, and the
Review/natural race at `1 / 11`. Removing only processor registration reproduced the exact accepted `21 pass / 1
fail` RED before byte-exact restoration. Named stop/restart catch-up and stale delivery retained one Terminal;
wrong-trace and foreign-run probes left a running Run unchanged with zero Terminal facts. `/weed` aligns only this
success rule. The remaining 25 obligations—other classifiers, precedence and invariants, and every failure arm—stay
uncovered. Allium remains `907 / 907`, with warning-bearing ontology `94` (`89` information, `5` warnings), all-spec
`168` (`135` information, `33` warnings), zero errors and zero findings. Accounting is **29 obligations, 4 covered,
25 uncovered**. No mock, stub, TODO, skeleton, bare append, public API/schema/reducer change, or caller-authored
classification receives credit.

## Unreconciled-Source running prerequisite inspection

DET-E2E-227 accepts only `rule-failure.FailRunOnUnlandedSource.1`. Its real terminal redelivery first exposed one
root defect through four assertions: the registered processor unconditionally dispatched the existing finalizer;
that command returned an empty event vector, which Grain nevertheless appended as one empty transaction. The fix is
at the actual rule boundary: `finalize-evaluated-evolution-exit` reads the tenant-scoped Run projection and invokes
`cp/process-command` only while lifecycle is exactly `running`.

Fresh `/inspect-orc` passes DET227 twice at `1 / 22` and the bounded DET224–227/dispatch surface at `6 / 94`.
Removing only the lifecycle guard reproduces the exact accepted `18 pass / 4 fail` RED before byte-exact
restoration. Terminal and missing Runs now cause no command call, domain fact, or empty transaction; the complete
history, first Terminal, Run projection, and Tick remain unchanged. `/weed` aligns only this first failure clause.
Allium remains `907 / 907`, with warning-bearing ontology `94` (`89` information, `5` warnings), all-spec `168`
(`135` information, `33` warnings), zero errors and zero findings. Extraction SHA-256 is
`9837a5cba0d574d2837070f2fd3cab15f0a0e1f4aa2da6099779f8b0d02a8539`; frozen DET227 is
`c9542a739789189d9fdbbb006e68a275c0128da1b1382c9df4f6b270179ce8a5`. Accounting is **29 obligations, 5 covered,
24 uncovered**; no other requires clause, replay/concurrency behavior, precedence, invariant, classifier, mock,
stub, TODO, skeleton, private call, or bare append receives credit.

The next `/propagate` candidate, DET-E2E-228, was rejected and deleted rather than retained as a false green. It
tried to assign `rule-failure.FailRunOnMissingMandatoryStage.4` to the same pending-Source fixture and passed twice
at `1 / 25`. Adversarial mutation removed only the implemented unreconciled-Source predicate; the result became
`complete / goal-satisfied`, while the proposed assertion excluding `mandatory-stage-failed` still passed. The
reason is structural: exit evaluation has no MissingMandatoryStage success branch yet, so the test could only prove
DET226 again. This failure clause may be propagated only after its success rule is reachable and independently
accepted. Accounting remains **29 / 5 / 24**.

DET-E2E-235 now makes that success classifier reachable through the accepted reconciled SourcePass API. Its public
fixture leaves exactly `:survey` missing from `#{:survey :export}`, then the normal exit dispatch and registered
processor derive `failed / mandatory-stage-failed / survey` from the Run projection. Independent inspection passes
the tracer at `1 / 29` and the bounded DET225–227/DET234/235 surface twice at `11 / 303`. Disabling only the new
projection predicate restores exactly `27 pass / 2 fail`; the commands file restores byte-for-byte to
`907a9a22fa1ecb1cb6f168dd2c35c6128e1ebe9ba1df2c19cce7d0fd9f5f9e6b`. `/weed` finds the success rule aligned;
the four failure clauses and canonical-order invariant remain uncovered. EV-5B is **29 obligations, 6 covered, 23
uncovered**. The next tracer is DET-E2E-236: leave at least two mandatory stages missing in reverse/unordered set
construction and prove the server selects the first member of `canonical-evolution-stage-order`, covering only
`invariant.CanonicalMandatoryStageFailureOrder`.

DET-E2E-236 is now propagated and remains open pending independent `/inspect-orc`. It constructs the public
mandatory-stage set from caller input `[:requirements :survey]`, leaving both stages missing after the accepted
one-Concept SourcePass reconciles. Existing production was already GREEN twice at `1 / 27`: the singleton Terminal
fact and Run projection both select `:survey`, the first stage in canonical narrative order, rather than caller order
or set iteration. A narrow temporary mutation swapping only the first two entries of
`canonical-evolution-stage-order` produced exactly `25 pass / 2 fail`, with the otherwise-correct Terminal selecting
`:requirements`; byte-exact restoration returned commands SHA-256
`907a9a22fa1ecb1cb6f168dd2c35c6128e1ebe9ba1df2c19cce7d0fd9f5f9e6b`. The tracer SHA-256 is
`b2681368aa27e9bb47ce4e0c744fa39f80402eb5c6b8d78a4a0cb11464d4b46e`. Independent `/inspect-orc` accepts the
proof: DET236 passes twice at `1 / 27`, bounded DET235/236 passes at `2 / 56`, and swapping only the first two
canonical entries leaves DET235 green while producing exactly `25 pass / 2 fail` in DET236 with `:requirements`.
`/weed` finds the canonical-order invariant aligned. EV-5B is **29 obligations, 7 covered, 22 uncovered**; no
duplicate MissingMandatoryStage success or failure-clause credit, mock, stub, TODO, skeleton, private production
call, bare append, or forbidden EV9A is claimed. Next propagate DET-E2E-237 for only
`rule-failure.FailRunOnMissingMandatoryStage.1`: after DET235's durable Terminal, replay the run-only exit boundary
and require no second dispatch/Terminal, no empty transaction, and byte-equal history/projections.

DET-E2E-237 is independently accepted under the same defense-in-depth interpretation established by DET230. It
passes twice at `1 / 25`; bounded DET235–237 plus DET234/EV8R passes at `10 / 285`. The terminal replay returns a
typed conflict and preserves the exact singleton original dispatch and Terminal, complete history, Run, SourcePass,
Review, and linked Tick. A precheck-only mutation remains green because the exit-dispatch CAS is an interchangeable
defense. Disabling both the lifecycle precheck and only that dispatch CAS, while leaving the Terminal CAS intact,
keeps DET235 green and yields exactly `49 pass / 5 fail` across DET235/237: a second dispatch lands and history
changes. An initial provisional rejection wrongly demanded isolated precheck observability; applying the established
dual-defense rule corrected it. Commands restore byte-exactly to
`907a9a22fa1ecb1cb6f168dd2c35c6128e1ebe9ba1df2c19cce7d0fd9f5f9e6b`; tracer SHA-256 is
`171772210cd2b6e45d10f0a4b489c19d55288faaa23281df7dc2afc08e6d27df`. This covers only
`rule-failure.FailRunOnMissingMandatoryStage.1`; EV-5B is **29 obligations, 8 covered, 21 uncovered**. DET-E2E-238
next targets only `rule-failure.FailRunOnMissingMandatoryStage.2`: complete every configured mandatory stage through
the public stage boundary and prove MissingMandatoryStage cannot classify the otherwise-completable run.

DET-E2E-238 is independently accepted at `1 / 29` twice and on the restored bounded DET234 plus DET235–238 surface
at `11 / 301`. Its public one-Concept journey projects a reconciled `1 / 1` SourcePass, no Reviews or confirmed
Fragmentation, and an exactly empty mandatory-minus-completed set before exit evaluation. The immutable dispatch and
winning `complete / goal-satisfied` Terminal each own a singleton transaction and agree with the Run projection. A
narrow false-positive mutation that additionally selected a stage only when every configured mandatory stage was
complete produced exactly three DET238 failures while all prior tracers stayed green; commands restored byte-exactly
to `907a9a22fa1ecb1cb6f168dd2c35c6128e1ebe9ba1df2c19cce7d0fd9f5f9e6b`. The tracer is
`07f8bee8bdb67acd5fc0acedc5a4867b7b7a4cf57c2ae50c1a24078025b53e5e`. This covers only
`rule-failure.FailRunOnMissingMandatoryStage.2`; EV-5B is **29 obligations, 9 covered, 20 uncovered**. DET-E2E-239
next targets only `rule-failure.FailRunOnMissingMandatoryStage.3`: introduce a confirmed Fragmentation finding into
an otherwise valid missing-stage run and prove the stronger fragmentation classifier wins instead.

DET-E2E-239 is propagated and intentionally RED pending its implementation handoff. Its public one-Concept journey
reconciles the SourcePass, completes `:export`, leaves exactly `:survey` missing, and submits a confirmed run-owned
finding through the intended authorized `:ontology/record-fragmentation-finding` Grain command boundary. Two fresh
runs are identical at `1 test / 24 assertions`, `16 pass / 8 fail`: the command returns typed `not-found / Unknown
Command`; no finding fact, transaction, or Run projection entry exists; the ordinary exit classifier consequently
lands `failed / mandatory-stage-failed / survey` instead of `partial / confirmed-fragmentation / nil`. Source audit
confirms this is product RED rather than harness RED: no registered recorder command, event schema, or Run reducer
exists yet. This test targets only `rule-failure.FailRunOnMissingMandatoryStage.3`; EV-5B remains **29 obligations,
9 covered, 20 uncovered** until implementation and independent inspection accept it.

DET-E2E-239 and its DET-E2E-240 concurrency safeguard are independently accepted. DET239 passes at `1 / 24`,
DET240 passes twice at `2 / 28`, and the restored DET235–240 surface passes at `7 / 162`. The authorized recorder
persists one immutable, run-owned finding through a closed command/event schema and the versioned Run projection;
confirmed Fragmentation outranks the simultaneously missing `:survey` stage. Both the recorder and finalizer use
the same run-tagged v3 CAS frontier containing finding and Terminal facts. Terminal CAS compares only confirmed
finding IDs, so suspected findings do not create false precedence conflicts; a retry after losing the race derives
the newly durable confirmed frontier. Removing only the finalizer's Fragmentation CAS family gives exactly
`25 pass / 3 fail` in DET240 and permits the stale failed Terminal, then restores commands byte-exactly to
`3ff13a988c8279d6d5e118c587e5869ab3d562bfd3e9c9603ba0141e04a52d00`. `/weed` classifies the precedence
obligation aligned. It separately finds that `RecordFragmentationFinding` omits the implementation's running-Run
guard; that is a spec bug for the orchestrator to `/tend`, not an implementation defect or DET239 blocker. EV-5B
is **29 obligations, 10 covered, 19 uncovered**; DET240 receives no duplicate obligation credit.

## Do NOT touch

- `specs/*.allium`, glossary, ADRs, generated tests, or EV-5A terminal mechanics.
- EV-6 budget/safety, EV-7 producer semantics, EV-8 blocked review, or EV-11 fragmentation/success behavior.
- Caller-authored generic terminal commands, legacy central-evolver status parsing, stage/commit/deploy/publish.

## Report back

- Exact producer projections and linked terminal trace used; RED/GREEN cycles; event/projection evidence.
- `29 obligations, M covered, K uncovered`, divergence classifications, mock/stub/TODO/skip inventory, and missteps.
- Precedence table and proof that set ordering, caller input, and model output cannot determine classification.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding: use real authorized tenant-scoped Grain commands, schema-valid events and
projection readback; never bare append. Verify linked ORC facts as well as return values. Confirm tests actually ran,
check JVM hygiene, and do not claim provider/live behavior not exercised.
