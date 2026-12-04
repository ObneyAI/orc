# EV-9A — Run-owned Question evaluation and frozen Producer catalog

**Parent:** [EV-9 — Evidence-bound CQ interventions](EV-9-evidence-bound-cq-interventions.md)
**Type:** AFK
**Dependency:** EV-9P5 — independently accepted
**Status:** complete and independently inspected at `38 obligations, 38 covered, 0 uncovered`; DET-E2E-170 remains open as the wider integration proof.

## What to build

Through the canonical Evolution workflow, derive durable run-owned Competency questions and immutable Question
evaluations from exact terminal traces. Each run pins one Producer-catalog policy identity/version. Each evaluation
freezes the canonical, ordered structural-superset catalog: exact executable v1 Producer candidates plus reasoned
exclusions for structurally relevant recipes whose durable prerequisites are absent. Free-form Evidence-gap text may
rank the frozen members but cannot author, omit, or rewrite membership.

This slice delivers the first complete public read/write path for Question, evaluation, catalog, Producer, exclusion,
scope, policy provenance, and replay. It does not start focal intervention work.

## Acceptance criteria

- [x] Equal question text/index in concurrent runs produces distinct run-owned state; ontology-wide CQ history is
      never causal evidence.
- [x] The run pins one policy identity/version and evaluation replay returns the stored snapshot without reinvoking
      the catalog capability.
- [x] Membership is the canonical exhaustive structural superset: one remodel-and-extract candidate per Source pass,
      one extract-under-revision candidate per selected Container, and exact graph-wide reconcile/axiom candidates or
      reasoned exclusions from durable prerequisites.
- [x] Scope coordinates, behavior identity/version, input references, exclusions, policy provenance, evaluation-bound input digest, explicit semantic-recipe version/digest, member digest, and ordering are server-derived and projection-readable. Semantic recipe reconstruction uses only frozen durable facts, requires exact-once expected-kind/eligibility resolution for ledger-backed references, and compares canonical bytes after digest lookup.
- [x] Budget and free-form gap semantics do not change membership; callers and LLM output cannot supply members.
- [x] Cross-run/pass/container/revision coordinates, malformed recipe/exclusion output, duplicate commands, and
      conflicting replay fail before any partial snapshot lands; policy provenance and digests are always
      server-derived and cannot be authored by the catalog capability.
- [x] The public Question detail read returns the immutable evaluation/catalog/Producer/exclusion graph.

## Dependency satisfied

- EV-9P5 passed independent `/inspect-orc` at commands SHA-256
  `25573ade5b5593cf773bf316db4b80f95267627707419c61f65abbee6404527f`, with
  `8 obligations, 8 covered, 0 uncovered`. EV-3, EV-6, and EV-7C are also accepted prerequisites. The EV-9A
  partition has since been recomputed and its current public tracers are recorded below. Each next handoff remains
  JIT-only after its genuine RED is independently inspected.

## Regenerated implementation progress

Twenty-one public tracer slices are implemented and independently inspected at commands SHA-256
`131577123a29f3a74ba8fd2d76fc3a99bf61fa38a85e41c77b35f5805dcefcce`:

- cross-run Question-derivation trace replay rejects foreign ownership with zero payload or append;
- same-run derivation replay returns durable Questions without reading current tick/blackboard state;
- first-write derivation requires nonempty canonical Source profiles;
- Producer candidates must retain the exact server-captured behavior identity/version, including across a public root
  republish while policy is paused.
- Question evaluation evidence must emit the exact run-owned Ontology coordinate; missing or mismatched coordinates
  reject before policy with zero result facts and an unchanged public Question projection.
- Each Evaluation exposes its exact durable Producer-input frontier under canonical `:input-frontier`; cache version
  3 prevents an already-watermarked version-2 projection from masking that field after upgrade.
- Each Evaluation navigates to exactly its nonempty Producer set; Evaluation, nested catalog, and Question-level
  navigation agree on the ordered rows and exact run/question/evaluation/catalog coordinates.
- Each Evaluation navigates to its exact nonempty reasoned exclusions. A settled missing-input scenario proves the
  ordered `:no-attributed-inputs` and `:no-durable-axiom-inputs` rows across Evaluation, nested catalog, and Question
  navigation, with exact ownership coordinates and digests.
- Each Evaluation owns exactly one immutable Producer catalog. Public pass, accepted revision, and frozen-frontier
  facts independently derive its ordered four-Producer recipe; command return, Evaluation, and Question navigation
  agree on the complete catalog, policy, frontier, digests, Producers, and exclusions. The same direct assertions
  cover the catalog's nonempty ordered Producer relationship and every Producer's reverse catalog coordinate.
- The nonempty missing-input tracer also directly covers the catalog's ordered exclusion relationship and every
  exclusion's reverse catalog coordinate; no duplicate tracer is counted.
- The public Producer catalog exposes every declared scalar/value field. Its identity, ownership, pinned policy,
  frontier, input/result digests, and timestamp are independently derived or recomputed from public upstream facts.
- Each reasoned Producer exclusion exposes its exact nine fields. Two nonempty rows prove deterministic identity,
  ownership, kind/scope/reason, and independently recomputed canonical input digests through the public projection.
- Each Producer exposes its exact 15 fields. Four ordered nonempty rows prove deterministic identity/digest,
  ownership, behavior version, scope, durable references, available status, and nil refusal semantics.
- Evaluation rejects an otherwise-valid terminal child when its Evolution run is no longer running. Public
  cancellation proves the exact terminal lifecycle, then reconciliation rejects before catalog policy with zero
  result-event delta and unchanged Question/Evaluation-facing projections.
- Evaluation resolves Questions within the supplied run. Supplying run B's Question identity under running run A,
  alongside run A's otherwise-valid terminal-success evidence, returns the exact public not-found result before
  catalog policy and leaves both runs' complete public projections and result-event sets unchanged.
- Evaluation accepts evidence only from a durable descendant of the Question-owning run's execution root. A
  terminal-success evaluation child of run B, carrying the same Ontology, Question text, verdict, and Evidence gap,
  rejects under run A before catalog policy and leaves both runs unchanged.
- Evaluation requires that descendant trace to finish successfully. A real two-node child first persists the exact
  valid Ontology, verdict, and Evidence gap, then fails deterministically; projection readback proves
  `completed/failure`, and reconciliation rejects before catalog policy with no result facts.
- Evaluation requires its cutoff-bounded Producer-input frontier to be settled. A successful extraction attempt that
  declares one draft, while no draft reconciliation or admission exists, rejects before catalog policy even though
  selection, accepted revision, Extract completion, and terminal-success evaluation evidence are durable.
- Evaluation rejects a catalog exclusion outside the closed v1 recipe. The injected public policy adds exactly one
  extra field to one of two real reasoned missing-input exclusions while preserving valid scopes/reasons and the
  complete, exact, unique, canonically ordered coordinate set; reconciliation returns the stable catalog anomaly after
  one policy call and appends no result facts.
- Evaluation replay identity excludes Grain command identity. A real accepted command A is replayed by distinct command
  B with the same run/Question/trace tuple; the full result/projection/event snapshot and event bytes stay identical,
  no event is tagged to B, and throwing ledger/policy capabilities are never invoked.

The accepted regenerated surface is `23 tests / 714 assertions`: the historical surface plus replay-command identity,
Scope-exact relationship assertions, the admission-vs-budget exclusion tracer, and the two-run lossless Scope-kind
comparability tracer. The surface comprises baseline `3/48`,
provenance/snapshot `2/43`,
Ontology-coordinate rejection `1/20`, canonical-field/cache-upgrade proof `2/50`, and the Evaluation→Producer
relationship `2/73`, Evaluation→Producer-exclusions `2/72`, Evaluation→catalog `1/39`, catalog fields
`1/33`, exclusion fields `1/26`, Producer fields `1/24`, the lifecycle guard `1/27`, the run-owned-Question
guard `1/46`, the Question-child-trace guard `1/46`, the terminal-success guard `1/27`, and the settled-frontier
guard `1/29`, the exclusion-validity guard `1/19`, and replay-command identity `1/1`. P5 is
`29/1,084`; P1–P4 is `4/1,389`.
The accepted exclusion-validity tracer SHA-256 is
`b57fdfa4f21f7c49a765c3a0198797b2ceb637c9eb2bc2e2e1113741e3f78e88`.
The accepted replay-command-identity tracer's current SHA-256 is
`b99b9ea71ff7617b9b7b020738db8dbe2ec33450c94d7598cc4a46db047a15ca`. Its first overlap claim was rejected because
the P5 witness reused command identity; fresh propagation added distinct A/B commands. Independent inspection then
found an async stage-completion race and an incomplete post-replay B-tag query; both proof defects were repaired and
the final warmed aggregate passed twice.
`/weed` reports `38 obligations, 38 covered, 0 uncovered`. The IDs added to the original
10-ID regenerated coverage are `rule-failure.DeriveCompetencyQuestions.1`,
`rule-failure.EvaluateCompetencyQuestion.8`, `rule-failure.EvaluateCompetencyQuestion.9`,
`rule-failure.EvaluateCompetencyQuestion.4`, and
`rule-success.ReplayCompetencyQuestionEvaluation`, plus
`entity-fields.CompetencyQuestionEvaluation`, plus
`entity-relationship.CompetencyQuestionEvaluation.producers` and
`entity-relationship.CompetencyQuestionEvaluation.producer_exclusions`, plus
`entity-relationship.CompetencyQuestionEvaluation.producer_catalog` and
`entity-fields.CompetencyQuestionProducerCatalog`, plus
`entity-relationship.CompetencyQuestionProducerCatalog.producers` and
`entity-relationship.CompetencyQuestionProducerCatalog.exclusions`, plus
`entity-fields.CompetencyQuestionProducerExclusion` and
`entity-fields.CompetencyQuestionProducer`, plus
`rule-failure.EvaluateCompetencyQuestion.1`, `rule-failure.EvaluateCompetencyQuestion.2`,
`rule-failure.EvaluateCompetencyQuestion.5`, `rule-failure.EvaluateCompetencyQuestion.6`, and
`rule-failure.EvaluateCompetencyQuestion.7`, plus
`enum-comparable.QuestionProducerScopeKind`, plus
`enum-comparable.QuestionProducerExclusionReason`, plus
`invariant.CompetencyQuestionProducerScopeIsExact` and
`invariant.CompetencyQuestionProducerPolicyIsPinnedPerRun`, plus
`invariant.CompetencyQuestionProducerExclusionsAreAdmissionEvidenceOnly`. The pre-P5 broad test remains stale at `9/288`,
`238 passed / 50 failed / 0 errors`
because its derivation fixtures omit canonical profiles; do not patch it or count its cascading failures as production
regressions. Continue with one regenerated public RED and one JIT handoff at a time; EV-9B remains withheld.

## Compile-time public-surface RED rule

Generated tests call the ratified public boundaries directly. A missing Var may produce one bounded compile-time RED
that proves only the surface is absent. It covers no behavioral obligation. TDD cycle zero lands the real public
boundary; the unchanged test must then compile, execute, and fail by assertion before behavioral implementation
begins. Reflection, fallback resolution, placeholder production stubs, and missing-boundary sentinels are forbidden.

The next attempted propagation independently proved that the former
`rule-failure.EvaluateCompetencyQuestion.8/.9` pair was not publicly falsifiable: the settled-frontier predicate
already includes atomic P1/P2 intake and recovery of every P3 failure, and the public P1/P2 commands land their
intake facts atomically. `/tend` therefore removed those two redundant preconditions rather than inventing a test or
double-counting the settled-frontier tracer. The plan moved from `927/927` to `925/925`; the four later EV-9A
preconditions were positionally renumbered from `.10-.13` to `.8-.11`. No production behavior or accepted assertion
changed, so coverage remains 27 while the honest partition shrinks by two.

The following propagation proved the then-current `.8` canonical-frontier-order failure equally unreachable. The
bounded P4 ledger assigns total provenance coordinates, sorts before grouping, preserves that order through hashing
and cutoff filtering, and is copied directly into the server-derived frontier; no public command or capability can
submit or reorder it. P4's `1 test / 183 assertions` positive ordering proof remains invariant evidence and is not
double-counted as a failure branch. Independent `/inspect-orc` accepted `/tend` removal of that redundant precondition.
The plan moved from `925/925` to `924/924`; original downstream guards `.11-.13` became `.8-.10`, the accepted
catalog-policy guard became `.9`, and P5's unchanged guards became `.11-.15`.

The next propagation and independent `/inspect-orc` pass proved the then-current `.8` digest-mismatch failure equally
unreachable. The closed public command accepts only run, Question and evaluation-trace IDs; it constructs one immutable
frontier body and hashes that exact body before the catalog capability runs. The capability cannot replace the
command-owned frontier, and append/projection copy the same body and digest atomically. P5's independent digest oracle
remains the positive invariant proof and passed twice at `8 tests / 319 assertions`; direct event corruption,
`with-redefs` or a malicious store wrapper are harness/protocol violations, not public behavior. `/tend` removed only
the redundant failure precondition and retained `ProducerInputFrontierIsSettledAndImmutable`. The plan moved from
`924/924` to `923/923`; original downstream guards `.11-.13` are now current `.7-.9`, the accepted catalog-policy
guard is current `.8`, and P5's unchanged guards are current `.10-.14`.

After replay success was accepted, propagation and independent inspection proved the generated replay failure had no
distinct public outcome. Replay and Evaluate share one evaluation request: presence selects immutable read-only replay,
while absence selects legitimate first-write evaluation or one of Evaluate's own guards. `/tend` moved `exists
existing` from Replay's global `requires` into a conditional ensure, preserving the accepted replay-success behavior
while removing the false rejection partition. The plan moved from `923/923` to `922/922`; diagnostics were unchanged.

The next Scope-exact propagation initially proposed reusing the Evaluation-to-catalog tracer at `1/36`. Fresh
`/inspect-orc` rejected that coverage claim because Question.run, Evaluation.run and Evaluation.question were not
directly tied to every Producer. Three non-vacuous public-projection assertions now bind the exact four-Producer set
to independent scenario, Question and Evaluation coordinates while the existing oracle covers all three scope kinds
and durable pass, Container, Model-revision and frontier inputs. The strengthened tracer SHA-256 is
`600ee4843b10b4bcc277bde69d084845d0708a438bc20f1e426ff9086ecfbac9`; focused `1/39` passed twice and the exact
accepted EV-9A surface passed `21/525`. Final independent inspection accepted
`1 obligation, 1 covered, 0 uncovered`. Production was already correct, so no prototype or implementation handoff
was warranted.

Policy-pinning propagation then found that accepted first-write and replay evidence had not explicitly traversed
`EvolverRun.question_producer_catalogs`. The replay tracer now requires the public run policy coordinate to be
nonblank, its catalog relationship to be nonempty, and every catalog before and after distinct-command replay to
carry the same policy ID/version. Fresh inspection verified separate v8 run and v3 Question-evidence projections,
one run writer, no later policy reducer mutation, and one catalog writer copying the stored run coordinate. The
current tracer SHA is `b99b9ea71ff7617b9b7b020738db8dbe2ec33450c94d7598cc4a46db047a15ca`; focused `1/1` passed twice and the exact
EV-9A surface passed `21/525`. `/inspect-orc` accepted `1 obligation, 1 covered, 0 uncovered`; no production change,
prototype or implementation handoff was warranted.

Exclusion-reason propagation then strengthened the accepted two-run budget tracer with literal two-reason keys,
exact `2 + 2` frequencies and both public run IDs in each equality-selected group. The existing exact semantic shapes
remain the lossless cardinality and Producer-kind/scope/reason oracle. The current tracer SHA is
`f5197465607ce2238e7064ec3bf066b2c0986326831ccc2530ca143bdf5f71a4`; focused `2/72` passed twice and the exact
EV-9A surface passed `23/623`. Fresh inspection rejected extra, missing, duplicate, unknown and swapped reasons plus
map/group collapse, then accepted `1 obligation, 1 covered, 0 uncovered`. No production change, prototype or
implementation handoff was warranted.

Scope-kind propagation then added a two-run public comparison across catalog, Evaluation, Question and Evolver-run
navigation. Fresh inspection rejected the first version because its map keyed by Producer kind collapsed an injected
duplicate row. The repaired oracle first asserts the literal ordered four-recipe `[producer-kind, scope-kind]`
relation at every projection, then compares and groups all three named kinds; a retained mutation witness proves the
former map false-green. The tracer SHA is
`856a2db2099fbf2246b2b2553fefe6182017554643d17afbe5d44617ddbaee28`; focused `1/48` passed twice and the exact
EV-9A surface passed `23/620`. `/inspect-orc` accepted `1 obligation, 1 covered, 0 uncovered`; no production change,
prototype or implementation handoff was warranted.

Full Scope-value propagation then retained the complete `{kind, pass, container_names}` value in those same lossless
ordered rows across catalog, Evaluation, Question and Evolver-run navigation. Each Scope is independently rebuilt;
graph-wide values compare equal across runs while pass-owned values correctly differ. Negative witnesses cover kind,
pass, container contents and container order. The current tracer SHA is
`a61aabb0337fe67bb3688b9bedb2912a32d10c022adee3cb7604ae2ca54b6dd8`; focused `2/98` passed twice and the exact
EV-9A surface passed `23/648`. Fresh mutation probes rejected reference-identity reuse, nil-to-absent optional fields
and vector-to-set collection loss with eight failures each, then `/inspect-orc` accepted
`1 obligation, 1 covered, 0 uncovered`. No production change, prototype or implementation handoff was warranted.

Scope-field propagation then added the exact closed three-field contract to the accepted catalog tracer: `kind`,
required-nullable `pass`, and ordered-vector `container_names`. The public run supplies all three named kinds, nil and
UUID pass values, and empty/nonempty vectors. Mutation witnesses reject extra or missing keys, invalid kinds, wrong
pass/collection/element types, and an empty Producer surface. The current tracer SHA is
`01e96b11d161cab22f3210e3f9707f089be74d4baa5d10f0d3fb0f3b8d888293`; focused `1/55` passed twice and the exact
EV-9A surface passed `23/664`. Fresh inspection confirmed the closed event schema canonically represents Allium's
optional pass as a required key carrying nil or UUID, then accepted `1 obligation, 1 covered, 0 uncovered`. No
production change, prototype or implementation handoff was warranted.

Evolver-run catalog propagation was rejected on its first inspection: two runs each had only one catalog, so a
truncate-to-first mutation still passed, and direct vector equality imposed ordering absent from the Allium
relationship. The repaired tracer creates two real evaluations and catalogs within one run through public commands,
then combines exact cardinality, unique IDs and identity membership across run, Question and Evaluation navigation.
It accepts reversed order and rejects truncation, missing, extra, duplicate, foreign and wrong reverse-coordinate
mutations. The current tracer SHA is
`ab93e159abe1e0d31ede959ffed0b37f604c8026673b601dadf039559a2b907a`; focused `1/92` passed twice and the exact
EV-9A surface passed `23/701`. A second fresh `/inspect-orc` reproduced both the accepted reversal and rejected
truncation, then accepted `1 obligation, 1 covered, 0 uncovered`. No production change, prototype or implementation
handoff was warranted.

Evolver-run exclusion propagation then reused the accepted two-run admission fixture, where each run owns exactly two
real public-command exclusions. The unordered oracle combines cardinality, unique IDs and exact membership across
run, Question, Evaluation and catalog navigation, including reverse coordinates and foreign-run isolation. It accepts
reversed order and rejects truncation, empty/missing, extra, duplicate, foreign, wrong-coordinate, set-collapse and
map-collapse mutations. The current tracer SHA is
`fbabb7670a0a6ea541c8569085d77faf28a76297e816ffaf9adaf31521e298e6`; focused `2/85` passed twice and the exact
EV-9A surface passed `23/714`. Fresh `/inspect-orc` accepted `1 obligation, 1 covered, 0 uncovered`, completing the
EV-9A ledger. No production change, prototype or implementation handoff was warranted; DET-E2E-170 remains open.

Exclusion-admission propagation then compared two otherwise identical missing-input runs with different public budget
availability: no enforced CQ-intervention limit versus a positive limit of three. Both yield the same two canonical
semantic exclusion shapes and exact catalog→evaluation→Question→run chain. Fresh inspection additionally confirmed
that run-owned exclusion identities and digests differ, the capability input contains no budget, and the sole
writer/reducer derives exclusions only from the frozen admission frontier. The strengthened relationship tracer SHA
is `6ad12c56a80e36f3f6c3dfec45bbb90bef10c6a5215adbdd1150329f7fbc6a2d`; focused `1/47` passed twice and the exact
EV-9A surface passed `22/572`. `/inspect-orc` accepted `1 obligation, 1 covered, 0 uncovered`; no production change,
prototype or implementation handoff was warranted.

DET-E2E-195 then closed the two obligations reopened by the semantic-recipe refinement. Its unchanged public tracer
advanced from the independently accepted `65 pass / 4 fail` assertion RED to two independent GREEN runs at
`1 test / 69 assertions`; raw Producer facts, command data, live projection, and ordinary replay all initialize only
the future exact recipe `completed`, while changed and nonmatching recipes remain available. The shared exact matcher
keeps DET-E2E-194's five-test ledger-resolution, collision, changed-input, and claimed/failed matrix green at
`5 / 338`. A temporary injected-seam inspection passed at `1 / 53`: unrelated run/Question completion is ignored,
related completion after a stale decision loses append CAS with no partial Evaluation facts, and a fresh retry authors
completed. The first probe run was a rejected harness false failure because its second scenario advanced the shared
fixture behavior version; preparing that unrelated scenario first isolated equal recipe versions. Removing exact body
and byte equality made the collision safeguard fail exactly `1 / 55`, then byte-for-byte restoration returned it
green. The closed event schema accepts only `available|completed` at authoring, no read-model version bump is needed,
and Allium remains at ontology `94` (`89` info, `5` warnings) and all-spec `168` (`135` info, `33` warnings), with
zero errors or findings. No generated test or spec changed.

## Spec obligations covered

The **38-ID list below is the freshly recomputed post-tend partition**, collision-free against
EV-9P5/EV-9C/EV-9D/EV-9I ownership, and remains the current propagation ledger. Do not infer coverage from membership:
the current inspected count is `38 covered, 0 uncovered`.

Exactly **38** stable IDs from `allium plan specs/ontology.allium`:
- `enum-comparable.QuestionProducerKind`
- `enum-comparable.QuestionProducerScopeKind`
- `enum-comparable.QuestionProducerExclusionReason`
- `value-equality.QuestionProducerScope`
- `entity-fields.QuestionProducerScope`
- `entity-relationship.EvolverRun.question_producer_catalogs`
- `entity-relationship.EvolverRun.question_producer_exclusions`
- `entity-fields.CompetencyQuestion`
- `entity-optional.CompetencyQuestion.verdict`
- `entity-optional.CompetencyQuestion.evaluated_at`
- `entity-relationship.CompetencyQuestion.evaluations`
- `entity-relationship.CompetencyQuestion.producers`
- `entity-relationship.CompetencyQuestion.producer_catalogs`
- `entity-relationship.CompetencyQuestion.producer_exclusions`
- `entity-fields.CompetencyQuestionEvaluation`
- `entity-relationship.CompetencyQuestionEvaluation.producers`
- `entity-relationship.CompetencyQuestionEvaluation.producer_exclusions`
- `entity-relationship.CompetencyQuestionEvaluation.producer_catalog`
- `entity-fields.CompetencyQuestionProducerCatalog`
- `entity-relationship.CompetencyQuestionProducerCatalog.producers`
- `entity-relationship.CompetencyQuestionProducerCatalog.exclusions`
- `entity-fields.CompetencyQuestionProducerExclusion`
- `entity-fields.CompetencyQuestionProducer`
- `rule-success.DeriveCompetencyQuestions`
- `rule-failure.DeriveCompetencyQuestions.1`
- `rule-success.EvaluateCompetencyQuestion`
- `rule-failure.EvaluateCompetencyQuestion.1`
- `rule-failure.EvaluateCompetencyQuestion.2`
- `rule-failure.EvaluateCompetencyQuestion.4`
- `rule-failure.EvaluateCompetencyQuestion.5`
- `rule-failure.EvaluateCompetencyQuestion.6`
- `rule-failure.EvaluateCompetencyQuestion.7`
- `rule-failure.EvaluateCompetencyQuestion.8`
- `rule-failure.EvaluateCompetencyQuestion.9`
- `rule-success.ReplayCompetencyQuestionEvaluation`
- `invariant.CompetencyQuestionProducerScopeIsExact`
- `invariant.CompetencyQuestionProducerPolicyIsPinnedPerRun`
- `invariant.CompetencyQuestionProducerExclusionsAreAdmissionEvidenceOnly`

## Propagation queue

Independent set subtraction from the accepted evidence map leaves **0 uncovered** IDs. DET-E2E-195 covers
`entity-fields.CompetencyQuestionProducer` and `rule-success.EvaluateCompetencyQuestion`; the shared matcher imports
DET-E2E-194's ledger-backed missing, duplicate, wrong-kind, wrong-eligibility, collision, changed-input, and lifecycle
safeguards without creating a weaker authoring path. The inspected DET-E2E-195 tracer SHA-256 remains
`9c3f007d9dbc2240f22535edbebda8a781df883da1c6db2846c4b1b5a1bf06d5`.

After current Evaluate propagation, `.10-.14` remain P5-owned and are not re-counted here. The six earlier structural
IDs remain in the later propagation queue and are not silently skipped. Replay's absent-existing partition was tended
away because it selects sibling first-write behavior rather than a public replay failure. The remaining structural
queue was complete before the semantic-recipe delta. DET-E2E-170 remains open and is not inferred complete from the
38 accepted obligations.

## Handoff dependency

Ownership is recomputed and EV-9A has no uncovered obligation. Downstream handoffs may use the inspected shared
semantic matcher and Evaluation completion-fingerprint CAS signatures. DET-E2E-170 remains a separate whole-path
integration proof and does not reopen an EV-9A Allium ID.

## Do NOT touch

- Do not edit `specs/*.allium` or infer Producer membership from free-form text.
- Do not use ontology-wide CQ history as run-owned evidence.
- Do not use reflection, missing-Var fallbacks, mocks of Grain state, bare event appends, or caller-authored catalog
  membership.
- Do not start interventions, close Questions, tune prompts/providers, or change EV-8 Review behavior.

## Report back

- Report exact RED/GREEN counters, public commands/queries, events, projections, and linked traces.
- Preserve the freshly recomputed post-tend count of 38 and report `38 obligations, M covered, K uncovered`, with a
  reason for every uncovered obligation.
- Classify every divergence as spec bug, code bug, aspirational design, or intentional gap.
- Report every generated mock, stub, TODO, skip, skeleton, compile-time surface RED, and harness misstep.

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

Project binding: use `/inspect-orc`; verify both projections and returned values; preserve generated tests; do not
commit, stage, or deploy unless asked.
