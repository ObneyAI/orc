# ORC Allium distillation coverage

This ledger defines the scope of “every part of ORC” against the production
component directories in `components/`. A component is complete only after its
public boundary, domain state, significant rules, and cross-component contracts
are represented in a checked Allium specification.

| Component | Domain | Spec | Status |
|---|---|---|---|
| `agent-browser` | Agent-oriented browser interaction | `agent-browser.allium` | Distilled and checked |
| `colbert` | Late-interaction indexing and retrieval | `colbert.allium` | Distilled and checked |
| `evaluation` | Rubrics, judges, scoring, and feedback | `evaluation.allium` | Distilled and checked |
| `file-store` | Storage contract | `file-storage.allium` | Distilled and checked |
| `file-store-local` | Local implementation of storage contract | `file-storage.allium` | Distilled and checked as adapter |
| `file-store-s3` | S3 implementation of storage contract | `file-storage.allium` | Distilled and checked as adapter |
| `gepa` | Pareto-based prompt optimization | `gepa.allium` | Distilled and checked |
| `grain-test-utils` | Test-only Grain helpers | — | Excluded: test infrastructure |
| `langfuse` | Trace destination adapter | `observability.allium` | Distilled and checked with the managed exporter lifecycle exposed by `orc-service` |
| `llm` | Structured provider prediction and streaming | `llm.allium` | Distilled and checked |
| `mcp-sheet-builder` | Portable MCP clients and workflow generation from MCP tools | `mcp-client.allium`, `mcp-sheet-builder.allium` | Distilled and checked |
| `ontology` | Ontology discovery, evolution, and retrieval | `ontology.allium` | Distilled and checked |
| `orc-service` | Behavior-tree execution and RLM runtime | `orc-service.allium` | Distilled and checked |
| `predict-rlm-image-tools` | Image benchmark deterministic transforms | `predict-rlm-tools.allium` | Distilled and checked |
| `predict-rlm-invoice-tools` | Invoice workbook transform | `predict-rlm-tools.allium` | Distilled and checked |
| `predict-rlm-pdf` | PDF page rendering and text extraction | `predict-rlm-tools.allium` | Distilled and checked |
| `predict-rlm-redaction-tools` | Exact document redaction transform | `predict-rlm-tools.allium` | Distilled and checked |

Bases, projects, development scripts, deployment configuration, fixtures, and
tests are evidence for these domains rather than separately governed product
domains. Any behavior found there that is not represented by a component is
added to this ledger rather than silently excluded.

## Source audit

The current audit enumerates every Clojure namespace under each component's
`src/` tree. The twelve specifications cover 177 product namespaces across the 16
non-empty product components. The one additional namespace belongs to
`grain-test-utils`, whose public purpose is test-fixture construction and is
explicitly excluded above.

| Specification | Source namespaces represented |
|---|---:|
| `agent-browser.allium` | 2 |
| `colbert.allium` | 11 |
| `evaluation.allium` | 11 |
| `file-storage.allium` | 6 across contract, local, and S3 components |
| `gepa.allium` | 13 |
| `llm.allium` | 2 |
| `mcp-client.allium`, `mcp-sheet-builder.allium` | 18 across the portable client and workflow-builder contracts |
| `observability.allium` | 2 |
| `ontology.allium` | 66 |
| `orc-service.allium` | 42 |
| `predict-rlm-tools.allium` | 4 across image, invoice, PDF, and redaction tools |

Cross-component dependencies are represented as named external entities and
contracts at each spec boundary. Internal event-processor callbacks are modeled
as domain triggers; they intentionally produce reachability diagnostics during
`check`, while `analyse` confirms that they introduce no process findings.

Audit result: every specification has zero check errors, zero analyse errors,
and zero process findings under Allium language version 3.

## Current diagnostic baseline

The Allium CLI treats warnings and informational diagnostics as a non-zero
result for `allium check specs`, so “zero errors” above does not mean that
command exits cleanly. `allium check specs` exits 1 while `allium analyse specs`
exits 0. Both report 168 structural diagnostics across the twelve
specifications: 135 informational and 33 warnings. `analyse` reports zero
process findings.

| Diagnostic | Count | Interpretation |
|---|---:|---|
| `allium.rule.unreachableTrigger` | 75 | Internal event-processor callbacks modeled as domain triggers; intentionally not exposed as local surface operations |
| `allium.field.unused` | 60 | Distilled public/domain state not yet referenced by a modeled rule or surface; retained as coverage, but should be reduced when the model can express its use |
| `allium.externalEntity.missingSourceHint` | 17 | External system or consumer boundaries without an imported governing specification; accepted pending stable cross-repository coordinates |
| `allium.definition.unused` | 15 | Distilled boundary value shapes not yet referenced by a modeled surface or rule; candidates for connection or removal during tending |
| `allium.entity.unused` | 1 | Distilled entities not yet connected to the process model; candidates for connection or removal during tending |

This is a characterized baseline, not an allowlist for future warnings. Agents
must review every newly introduced or changed diagnostic, update this table when
the accepted baseline deliberately changes, and avoid claiming a clean Allium
gate while `check` exits non-zero or either command still reports diagnostics.

## Ontology evolution behavioral expansion

The ontology direction grill and `/tend` passes expanded `ontology.allium` from
287 to 912 obligations. The ontology-specific diagnostic baseline is now 94
structural diagnostics: 89 informational and 5 warnings, with zero errors and
zero process findings.

At the earlier 535-obligation checkpoint, the diagnostic delta was classified rather than hidden: 28 new
`unreachableTrigger` information findings model internal workflow, processor,
trace, budget, review, SHACL and export callbacks that are intentionally not
consumer surface operations; one new `field.unused` information finding retains
projected state not yet referenced by another modeled rule; and one
formerly unused entity became connected through the tended public surface.
These findings are accepted structural modeling debt for this spec revision,
not evidence that the behavior is implemented.

The new obligations cover the canonical Evolution operation, one-workflow
execution identity, lifecycle/outcome/reason separation, shared budgets,
attributed extraction attempts, immutable quarantine and review, Minting
revision provenance, carry-forward and abstention, evidence-bound CQ
interventions, confirmed-fragmentation completion blocking, graph-native
retrieval, fail-closed SHACL capability profiles, and stable RDF relationship
statements. The three former ontology open questions are resolved and removed.

The producer-before-consumer audit found that `SourcePass` was referenced by
proposal, extraction, refusal, review and intervention rules but had no creation
mechanism. `StartCanonicalEvolutionRun` now records the requested Sources on the
run and creates one pending Source pass per Source before requesting workflow
execution. This connected one formerly unused field and removed one
informational diagnostic without changing the then-current 458 stable obligation IDs; the
entity-creation obligation now covers both `EvolverRun` and `SourcePass`.

A later `/weed` pass found that this producer rule called raw `{type,path/content}` access descriptors
`RegisteredSource` even though the registered entity carries a content hash and durable identity. The tended
`SourceInput` value now preserves that distinction without renaming the public `sources`/`source` fields. This adds
three obligations—its equality and field shape plus invalid-input rejection—bringing the plan to 461 while leaving
the 97-diagnostic, zero-process-finding baseline unchanged.

The EV-3 Carry-forward protocol prototype then resolved an implementation-blocking specification gap. One Model
turn now receives the exact server-bound prior revision beside unchanged current evidence and emits three sibling
artifacts: a complete current Model-spec, an exhaustive decision ledger, and Keying-proposal intents. Deterministic
reconciliation precedes Extract. This adds a named decision enum, three value shapes, and a reconciliation rule with
its failure obligations, bringing the plan to 475. The diagnostic total stays 97; one former information diagnostic
is reclassified as a warning because the richer proposal value is intentionally consumed through a domain trigger
the current checker cannot type-connect. There are still zero errors and zero process findings.

EV-3 now implements and independently verifies all 20 Carry-forward obligations. DET-E2E-157 exercises the real
Source-pass/revision/proposal projections and the registered published Model → deterministic reconciliation →
condition → Extract tree. The gate treats the addressed Source pass, current prior, graph-landed types, and each
Concept's immutable Minting revision as server-owned facts; caller substitutes cannot filter current evidence or
authorize re-keying. The orchestrator-propagated runtime contract is 6 tests/44 assertions with SHA-256
`5614582a9f5b1f708358de2f2c2997eb853881c6808153c5c03e912cc6056512`.

Two non-blocking historical-corruption questions are parked in `ontology.allium`: recovery for a present but
unresolvable Minting revision pointer, and remediation when one landed type has contradictory Minting revisions.
They add no obligation or diagnostic in Allium 3.5.2.

The EV-5 terminal-account grill then split implementation along real producer seams. EV-5A owns linked running
cancellation, durable execution timeout, immutable first-terminal behavior, and the canonical stage enum/order;
EV-5B owns projection-derived exit evaluation only after EV-6 and EV-7 provide CQ/iteration and Source-pass facts.
The tended protocol adds 55 obligations, bringing the ontology plan to 530. It connects six formerly unreachable
rule triggers and adds one intentionally projected-but-unused cancellation-request field, so the accepted ontology
baseline at that checkpoint was 92 diagnostics (88 information, 4 warnings), with zero errors and zero process
findings. Across all twelve specs the accepted baseline was 166 diagnostics (134 information, 32 warnings), with zero
errors and zero findings. EV-5A now implements and independently verifies all 45 currently owned linked-terminal obligations;
EV-8 owns the expanded Termination-reason enum used for review-required attempts.
DET-E2E-158 exercises
authorized cancellation, durable ORC readback, timeout and crash reconciliation, tenant and identity rejection,
completion/cancellation races, and immutable first-terminal behavior through the public Grain and ORC boundaries.
Review-case waiting, terminal review-required reconciliation, and projection-derived normal exit classifications remain assigned to EV-8 and EV-5B;
they are not inferred from EV-5A's running-path proof.

The EV-6 budget-ownership grill then assigned durable Evolution reservations to Ontology and generic execution limits
to ORC. EV-6P independently verifies ordinary delegate propagation of the root LLM-call allowance and stable root
identity across nested, parallel, and retry/join paths. The tended Ontology plan adds the linked-trace reservation
failure obligation and `BudgetedEvolutionWorkUsesParentReservations` invariant, bringing the plan to 532; the ORC plan
remains 165 because the repair strengthens existing delegation obligations and the named `SharedLlmCallBudget`
guarantee. At that checkpoint EV-6 owned 27 Ontology obligations and remained open for its durable reservation ledger and native CQ
re-tick implementation.

The ratified EV-6 reservation clarification adds two stable obligations, bringing the ontology plan to 532:
`rule-failure.ReserveSharedEvolutionBudget.4` rejects reservations whose attributed work is outside the parent
run, and `invariant.BudgetedEvolutionWorkUsesParentReservations` requires every budgeted child execution to be
covered by an attributed parent reservation. At that checkpoint EV-6 owned both additions, so the implementation-slice union was 265
distinct ontology obligations with no duplicate ownership; EV-14 retained the complete 532-obligation ledger and
267 obligations remained outside this change arc.

The later ratified duplicate-dimension admission decision adds three stable obligations:
`rule-success.RejectDuplicateEvolutionBudgetDimension`,
`rule-failure.RejectDuplicateEvolutionBudgetDimension.1`, and
`invariant.AcceptedEvolutionBudgetDimensionsAreUnique`. An Evolution request with more than one limit for the same
budget dimension is rejected before the run or linked ORC execution starts. EV-6 owns these additions, bringing its
slice to 30 obligations and the implementation-slice union to 268 distinct obligations with no duplicate ownership.
The ontology plan and EV-14 standing ledger now contain 535 obligations; 267 remain outside this change arc. The
accepted ontology and twelve-spec diagnostic baselines remain unchanged.

The later EV-7 extraction-accounting `/tend` pass supersedes the coarse EV-7 implementation ledger with three
producer-ordered slices: at that checkpoint EV-7A owned 33 obligations, EV-7B initially owned 36, and EV-7C owned 27. The parent EV-7 issue is a
non-owning scope record for implementation accounting. Relative to the 535-obligation checkpoint, the live plan
removes four coarse attempt/failure obligations and adds 83 precise selection, attempt reconciliation, failure,
retry, refusal, stage-accounting, degradation, surface-evidence, and invariant obligations: a net increase of 79 to
614. At that checkpoint the EV-1-through-EV-13 implementation-slice union, excluding EV-14 and the non-owning EV-7
parent, was 350 distinct IDs with no duplicates; 264 obligations remained outside the change arc.

At that checkpoint the live spec produced 86 ontology diagnostics (82 information, 4 warnings) and the twelve-spec suite
produces 160 diagnostics (128 information, 32 warnings), all with zero errors and zero process findings. In both
scopes `allium check` exits 1 because warnings/information are present, while `allium analyse` exits 0. These are the
diagnostic baselines; the 535-obligation and 92/166/171-diagnostic statements retained above and below are historical
checkpoint evidence rather than current-plan claims.

EV-6's original 30 obligations remain independently accepted. The EV-9 implementation bridge exposed that reservation
identity existed only as a command tag, while the public event/result/projection/blackboard omitted it. `/tend` adds
six exact reservation-identity, coordinate-uniqueness, and replay obligations. EV-6 is now implemented and
independently inspected: `36 obligations, 36 covered, 0 uncovered`. DET-E2E-159 exercises unique and supported budget
admission, the tenant-scoped Grain reservation command/event/CAS/query/projection chain, real child-trace attribution,
reserve-before-work wrapper ordering, per-dimension concurrency, native same-root CQ re-ticks, domain-bound and
zero-budget stopping, cause-shaped exhaustion, and distinct immutable safety-cap termination. Default safety caps are
resolved once before dispatch and persisted in the root tick options, so crash recovery never reinterprets historical
execution under a later process default. The representability guard rejects an enforced CQ bound that cannot have a
strictly larger execution cap before any Evolution or ORC fact lands. Real provider quality and evidence-bound CQ
semantics remain EV-15 and EV-9 responsibilities rather than being inferred from this deterministic control proof.

EV-7A is independently accepted with all 33 assigned obligations covered. DET-E2E-160 exercises producer-owned,
unique Container selection before work; real descendant child execution; server-derived attempt outcome, draft count,
timestamps, lineage, and target-Ontology ownership; immutable per-key attempt bounds; idempotent reconciliation; and
public Source-pass, value-log, blackboard, and trace-family readback. A separate terminal-wave producer records exactly
one reconciliation fact only after every selected key has an attributed terminal attempt. Independent race probes
prove simultaneous final attempts single-land that fact, unrelated running descendants do not block the addressed
wave, and post-append processor replay is idempotent. Failed-attempt evidence, retry/refusal behavior, and stage policy
remain explicitly assigned to EV-7B and EV-7C rather than inferred from this successful-attribution slice.

Before EV-7B implementation, scoped propagation exposed that the optional `ExecutionFailure.attempt` relationship
had no ratified public identity representation. The tended contract now gives every `ContainerExtractionAttempt` a
stable domain `attempt_id`, derived from its run, Source pass, exact Container key, and child trace. Public failure
evidence references that same ID when a Container attempt exists and leaves it absent for pre-attempt failures. This
clarification changes no stable obligation IDs: the ontology plan remains 614 and EV-7B remains 36 obligations. Its
protected DET-E2E-161 contract is genuine RED; timeout suppression is an intentionally already-covered control
because ORC durably cancels the child while fencing late node completion, so no failed-node fact may be fabricated.

Independent EV-7B inspection then exposed that a durable retry cause could outlive the evidence that authorized it:
a later successful attempt for the same Container key did not prevent delayed cause delivery from starting stale
work. The tended cause-consumption contract treats retry and zero-draft recovery facts as durable intent, not
irrevocable permission. Each consumer must revalidate lifecycle, prior-attempt evidence, the immutable per-key
ceiling, and later same-key success immediately before starting a child. The two new consumer rules add 12 stable
obligations, bringing EV-7B to 48, the EV-7B-checkpoint ontology plan and EV-14 ledger to 626, and the EV-1-through-EV-13 slice union
to 362 distinct IDs; 264 obligations remain outside the arc. The diagnostic baseline remains 86 ontology and 160
across all specs, with no errors or process findings.

EV-7B is now independently accepted with all 48 assigned obligations covered. DET-E2E-161 reads back the real
tenant-scoped Grain failure, attempt, retry-cause, recovery-cause, refusal, and stage-failure facts together with the
exact ORC child and causative-node evidence. Delivery-time revalidation suppresses stale queued work after later
same-key success, capacity exhaustion, or terminal lifecycle. Retry and recovery reconstruct only immutable
originating inputs used by the published tree—including ordinary reads, read/write inputs, static condition keys,
and map-each sources—while excluding later output-only values; recovery adds only the exact prior extraction report.
Independent composite, concurrency, replay, cancellation, timeout, cross-run, cross-tenant, and first-terminal attacks
found no remaining EV-7B divergence. The standard headless Ontology brick, including the repaired scoped LMDB test
fixtures, completes with zero failures or errors. EV-7C may now derive its handoff from the landed inspected failure,
refusal, retry, and attempt-ledger APIs.

The ratified EV-7C accounting refinement adds five stable obligations: the durable
`EvolutionRootFailureRequest` entity, request uniqueness and entity-creation guards, and the ninth run-wide
completion guard preventing an optionally degraded extraction stage from being marked complete, plus the explicit
durable-request prerequisite on mandatory terminalization. Because the same refinement strengthens the public
`ExecutionFailure` shape with its stable identity, ownership of `entity-fields.ExecutionFailure` moves from the
completed EV-7B slice to EV-7C: EV-7B now owns 47 and EV-7C owns 33 obligations. The current ontology
plan and EV-14 ledger contain 631, and the EV-1-through-EV-13 slice union contains 367 distinct IDs; 264 obligations
remain outside the arc. Producing the ratified stable failure identity connects one formerly unused field, so the
current diagnostic baseline is 85 ontology diagnostics and 159 across all specs, with zero errors and zero process
findings.

EV-7C is independently accepted with all 33 assigned obligations covered. DET-E2E-162 gives every attempt and
pre-attempt Execution failure one stable public identity; records mandatory root-failure intent before ordinary ORC
failure propagation; requires the exact correlated terminal root before the immutable
`failed/mandatory_stage_failed/extraction` account; and surfaces optional degradation without completing or
terminalizing the run. Extraction completion revalidates every Source pass and all nine guards at both the
authoritative and CAS boundaries, so the generic stage command cannot bypass the policy. Independent inspection also
proved crash/replay and concurrent cause idempotency, exact tenant/run/trace/failure correlation, late
degradation/completion fencing, and that an unrelated optional-stage failure does not block a valid extraction.
The full headless Ontology brick is green. The complete ORC brick remains unverified because the unrelated
`storage-budget-test` encountered an LMDB `ENOSPC` setup error while all EV-7C-relevant ORC suites passed; that
infrastructure result is not presented as a green broad gate.

The EV-8 Review-state `/tend` pass removes the fictional same-tick resume and blocked-run cancellation model after a
real ORC prototype proved that `:blocked` roots are terminal and expose no resumable frontier. One Evolution run
remains one immutable linked ORC attempt. A case-scoped authorized hold is recorded before the exact correlated root
block; the original run then becomes terminal `partial|failed / review_required`, while the Review case owns human
waiting. Approval deterministically creates a distinct same-tenant, same-Ontology corrective run with corrected
Source input and an explicit fresh budget. Quarantine, Review-case, hold, correction, replay identity, systemic
malformation, concrete reviewer identity/authorization, representable malformed occurrences, coordinate-stable replay-safe draft identity, exact attributed Model-spec-revision binding, run-wide unique Source admission, exact corrective-terminal correlation, hold reconciliation before correction, and exact occurrence-attributed anti-landing behavior expand EV-8
from 22 to 136 owned obligations.
The `MintResolvedConceptWithRevision` entity-creation obligation moves from EV-1 to EV-8 because the tended rule now
atomically records an Accepted-draft contribution beside a new Concept; EV-1 retains its five immutable-revision
obligations. The EV-8 checkpoint contained 739 obligations. The EV-1-through-EV-13
implementation-slice union now contains 561 distinct
ontology IDs with zero duplicate ownership; 258 obligations remain outside the arc. EV-8 is implemented and
independently inspected: `136 obligations, 136 covered, 0 uncovered`; no latent landing and immutable
Review/corrective history are read back through the public Grain/ORC boundaries. The protected contract is green at
22 tests / 296 assertions, the adversarial suite at 22 / 119, the full Ontology and ORC bricks are green, and real
local file-value storage preserves externalization, hydration, reconciliation, and replay parity. The ORC brick's
macOS AppKit abort was root-caused to non-headless test JVM launch; `:dev` and `:poly` now enforce headless mode and a
durable runtime guard covers it. The EV-8 checkpoint diagnostic baseline was the 85-ontology / 159-all-spec warning-bearing baseline
recorded above, with zero errors and zero process findings.

The EV-9 `/distill` and `/weed` audit found that the ontology-wide latest-CQ ledger could not prove run/question
ownership, Producer exhaustion, exact Budget-reservation/trace attribution, or a durable human unanswerability
decision. The grill therefore ratified run-owned immutable Question evaluations; a run-pinned, versioned,
server-owned Producer-catalog policy; a canonical replay-stable catalog snapshot frozen at evaluation; exact
available/claimed/completed/failed Producer lifecycle with completion-only v1 exhaustion; one
reservation-bound focal intervention; server-derived resulting verdict and accepted-contribution count; and a
dedicated authorized CQ review decision that cannot waive system failure. Automatic closure is fenced to the exact
causally resulting Question evaluation while that evaluation remains latest, so older Producer history cannot poison
a new Evidence gap and a stale close cannot ignore newly available evidence. Each Budget reservation and its focal
trace can bind at most one intervention, even when multiple Producers are available. The v1 catalog is an exhaustive
structural superset: exact remodel-and-extract, extract-under-revision, reconcile-attributed-inputs, and apply-axioms
recipes use closed graph-wide/source-pass/container-set scopes, while structurally relevant recipes with missing
durable prerequisites become immutable reasoned exclusions rather than candidates. Free-form gap semantics may rank
the frozen members but cannot author membership; budget availability is not membership. The historical EV-9
partition contained 119 obligations, and the reservation-identity prerequisite brought the ontology to an
**843-obligation** plan. The EV-9P delta later introduced two automatic-close guards, so the current EV-9
implementation work is decomposed as EV-9A 38, EV-9B 27, EV-9C 17, EV-9D 19, and EV-9I 5 cross-slice
surface/invariant obligations while re-verifying all 106. The union is 106 with zero overlap. EV-9B's router makes
exact Intervention replay explicit without generating non-public existence/absence failure obligations. EV-9C owns
`rule-failure.CloseUnanswerableQuestion.10/.11`: the EV-9P specification delta introduced those semantic guards, but they guard the
real automatic-close operation. Current EV-9 implementation coverage is
`106 obligations, 96 covered, 10 uncovered`: EV-9A owns `38 obligations, 38 covered, 0 uncovered`; DET-E2E-195
independently accepts the expanded `entity-fields.CompetencyQuestionProducer` semantic-recipe fields and
`rule-success.EvaluateCompetencyQuestion` completion-before-future-catalog behavior. EV-9B owns
seven independently accepted Start-success/entity obligations, exact Intervention replay, and changed-tuple replay
rejection plus terminal-run, foreign-Question, foreign-Producer, claimed-Producer, latest-evaluation, and
wrong-reservation-dimension, exact-reserved-focal-child, nonterminal-trace, and reservation-single-use Start rejection,
plus evidence-derived baseline completion, rejection of a fresh Complete after completion, exact focal-trace enforcement, terminal-success enforcement, unique resulting-Evaluation enforcement, Question-wide system-failure rejection, target-specific progress derivation, and rejection when the owning Producer is no longer claimed. DET-E2E-194's complete five-test semantic-recipe matrix now covers the expanded `entity-fields.CompetencyQuestionIntervention` and `rule-success.CompleteCompetencyQuestionIntervention`, including exact-body inheritance, exact ledger resolution, digest-collision, changed semantic input, and claimed/failed lifecycle-CAS preservation. EV-9B therefore owns `27 obligations, 27 covered, 0 uncovered`. Former `.6`–`.8` were tautologically entailed by the non-null helper's same-run, same-Question, strict-descendant, post-terminal definition and were removed without generating unreachable tests; former system-failure `.9`, now `.6`, is independently covered. Complete failure `.2` is independently covered from EV-9C's accepted public `RecordCompetencyQuestionProducerFailure` transition: Start claims the exact Producer, one durable focal ExecutionFailure moves it to failed while the Intervention remains incomplete, and Complete rejects `producer-not-claimed` before effects. Omitting only RecordFailure keeps the Producer claimed and advances to the later focal-success guard. EV-9C's independently inspected RecordFailure
success transition joins the exact claimed Producer and incomplete Intervention to one durable same-run failure at or
below the Intervention focal trace, emits one immutable Producer-failed fact, and hydrates `:failed` through every public
Producer navigation without converting system failure into domain unanswerability. Its first failure guard is also
independently accepted: after one lawful transition makes the exact Producer failed, a distinct otherwise-identical
RecordFailure rejects `producer-not-claimed` without events or projection effects, while omission of only the first
transition makes the second succeed. The same-run guard is independently accepted through two real runs and exact
focal failures: run B's durable failure rejects against run A with `failure-run-mismatch`, preserves both aggregates,
and changing only the submitted identity to run A's failure succeeds. The focal-lineage guard is independently accepted
within one run: a real sibling failure outside the exact Intervention subtree rejects `failure-outside-focal` with no
effects, while changing only the submitted failure identity to the lawful focal failure succeeds. EV-9C owns
`17 obligations, 17 covered, 0 uncovered`. DET-E2E-196 independently accepts automatic Close success and its optional
terminal field. DET-E2E-197 independently accepts the submitted Intervention's combined run/Question ownership at the
public boundary: run-scoped Question lookup and Question-scoped Intervention lookup reject each false conjunct before
append, while one-field controls close the exact targets. DET-E2E-198 independently accepts the exact Intervention
completion guard: the same public Close command rejects without a durable completion account and succeeds only after
the real public Complete transition, with exact no-effect rejection and returned/raw/live/nested/replay agreement.
DET-E2E-199 independently accepts the zero-target-growth guard: one accepted Concept under the target focal subtree
derives `1` and blocks Close, while identical real growth under a sibling subtree derives target `0` and permits Close.
DET-E2E-200 independently accepts the no-verdict-improvement guard: a published `unknown` baseline and causal `pass`
result reject with no effects, while the otherwise-identical `unknown` control closes. DET-E2E-201 independently
accepts the latest-Evaluation guard: after the target completion, one later successful direct run-child Evaluation
carries forward all four exact semantic recipes as completed, makes the target's causal result penultimate, and causes
public Close to reject `resulting-evaluation-not-latest` with no effects; the no-later control closes. DET-E2E-202
independently accepts the Question-wide no-claimed-Producer guard through one older held claim and an otherwise
exhausted exact latest catalog. DET-E2E-203 independently accepts exact latest catalog exhaustion: one projected
available Producer rejects without effects while the otherwise-identical lifecycle-completed control closes; both
journeys prove exact raw membership and independently reconstructed result-digest integrity. DET-E2E-204 independently
accepts the Question-wide system-failure guard: one real public EV-7 failure strictly below a completed non-target
Intervention focal rejects Close without effects, while the same real failure behavior as a direct run-root sibling of
every Question focal permits Close. DET-E2E-205 independently accepts focal-cutoff Producer-input settlement: the
same successful empty Extract terminal and public reconciliation are ordered `T < F < A < E` in the rejected journey
and `T < A < F < E` in the successful control. Inspection also repaired a real empty-role-topology false positive by
requiring a run-owned successful attempt or attributed Model-output account before seed-shape fallback may classify
an unnamed legacy child as Producer-input work; a durable ordinary-child regression protects that repair without
claiming an Allium obligation. At that checkpoint the two remaining obligations were Close failure `.11` and the
frozen/exhaustion invariant. DET-E2E-206 subsequently accepts `.11` through exact public failure/recovery terminal
schedules. DET-E2E-207 then accepts the whole frozen/exhaustion invariant without re-crediting component rules: its
repaired direct public Grain proof independently reconstructs all `18` conjuncts, passes twice at `1 / 180`, and
passes the DET-E2E-196–207 Close surface at `12 / 1,256`. Carry-forward, exact-catalog, and Close-CAS mutations caused
`4`, `1`, and `1` failures before byte-exact production restoration. Accounting at that checkpoint was EV-9C
`17 / 17 / 0` and EV-9 `108 / 82 / 26`. DET-E2E-208 subsequently accepts exactly six first-write Review obligations
through the deny-by-default public boundary and real in-memory Grain: the three Review surface IDs, the Question
review-decision relationship, ReviewDecision fields, and Record success. Fresh inspection passed the frozen tracer
twice at `1 / 36`, added a durable `4 / 54` authorization/schema/event/race suite, and repaired two related CAS scope
defects: tenant-global decisions falsely conflicted across unrelated identities, while Question-only narrowing allowed
one identity to land concurrently on two Questions. The final coordinate combines target-run eligibility with
tenant-wide exact-identity uniqueness. A reducer mutation caused
exactly three live/nested/replay failures before restoration. The subsequent accepted tautology investigation proved
that `question.run = run` cannot be independently falsified through the run-scoped public Review boundary: a foreign-run
Question is rejected by lookup before the rule guard, while production retains scoped lookup and explicit ownership
validation as defense in depth. Tending removed only that redundant Allium precondition, and DET-E2E-208 retains
exactly its six accepted IDs. DET-E2E-209 subsequently accepts only the exact trusted-authorization rejection through
the public Grain boundary: missing authority, false/non-true or wrong-scope decisions reject without effects, caller-
authored reviewer/action fields fail the closed schema before authorization, and an exact true six-field request lands
the control Review account. Fresh inspection passed the frozen tracer twice at `1 / 24`; bypassing only authorization
caused `7` failures before byte-exact production restoration, and the DET-E2E-208/inspection/209 surface passed at
`6 / 114`. Additional no-credit probes confirmed fail-closed blank-reviewer, capability-exception and foreign-tenant
behavior. DET-E2E-210 then accepts only the nonblank-reason rejection. Inspection exposed and repaired a real
Unicode-space gap: U+00A0 is a Unicode space character but is excluded by `Character/isWhitespace`, so the submitted
predicate had admitted an NBSP-only Review account. The strengthened public tracer now rejects missing, malformed and
Unicode-space-only reasons before authorization, while the lawful ` x ` control is stored byte-for-byte in returned,
raw, live, nested and replayed state. Schema-only and combined schema/handler mutations failed; removing only the
duplicate handler guard stayed green because the public schema remained authoritative, so no private routing claim is
made. DET-E2E-211 then accepts only the Question-wide system-failure rejection through paired real public Grain
journeys. One EV-7 failure strictly below a completed Intervention focal rejects Review without effects, while the
same failure as a direct run-root sibling permits the immutable decision despite a latest catalog containing one
completed and three available Producers. Inspection passed the tracer twice at `1 / 104`, bypassed only the Review
failure classifier for `6` exact failures, proved a late real focal failure loses the Review CAS with no Review fact,
and confirmed foreign-tenant isolation. The separate empty/no-focal ambiguity remains uncredited. DET-E2E-212 then
accepts only the Question-wide claimed-Producer rejection through a real public reservation, Start, claim, Evaluation
and exact Intervention completion. Inspection strengthened exact occurrence/identity and injected-effect assertions,
passed the tracer at `1 / 74` and the Review surface at `9 / 314`, and made the Review guard-only mutation fail at
`23 / 74` before byte-exact restoration. Review succeeds after completion while the latest catalog remains partly
available, so exhaustion receives no implied credit. DET-E2E-213 then accepts only the already-unanswerable guard:
one authorized Review closes the target, a distinct Review rejects before clock or append with exact public snapshot
preservation, and the exact unused identity succeeds on an equivalent open control Question. A fresh-state injected
race proves a stale second Review loses Grain CAS after the first Review lands, with no partial append. Independent
inspection passed the tracer twice at `2 / 56`, passed the complete Review-only surface at `11 / 370`, and made an
isolated answerability-guard bypass fail at `15 / 56`. The shared Review/automatic-Close snapshot coordinate includes
both closure event types, so concurrent closure paths are mutually fenced, but automatic Close and post-close rules
receive no credit. DET-E2E-214 subsequently accepts only the final first-write identity-exclusion guard. Two lawful
public Review journeys reuse one decision identity across distinct runs, Questions, trusted reviewers and reasons;
the second conflicts before clock or append with exact preservation, while a fresh-ID-only control records the same
target tuple. Inspection reproduced the tracer twice at `1 / 50`, passed the Review-only surface at `12 / 420`, and
made an isolated existing-decision-guard bypass fail at `16 / 50` by landing two raw facts with one identity. A
guard-order mutation remained green, so the tracer does not pin the current answerability-before-Replay routing or a
message. The existing concurrent cross-Question identity safeguard passed in `5 / 104`, and a no-credit shared-store
probe proved the uniqueness scope is tenant-wide rather than cross-tenant. Exact Replay remains an aspirational code
gap and receives no credit. DET-E2E-215 subsequently accepts only the exact ReviewDecision entity-creation
obligation. Independent inspection strengthened the public Grain tracer with an exact-one clock oracle, explicit
command-decision versus UUIDv7 event-identity separation, unique appended event IDs, and projection-paired
neighboring-state preservation. The repaired tracer passes twice at `1 / 35`, and the complete Review-only surface
passes at `13 / 455`. A command-to-decision event-body mutation fails `9` assertions and a reducer-body mutation
fails `2`; fresh JVM reruns restore unchanged production. A no-credit shared-store probe confirms foreign-tenant
command, query, and event isolation before authorization. `/weed` finds the first-write entity behavior aligned;
exact Replay remained aspirational and uncredited at that checkpoint. DET-E2E-216 subsequently accepts only
`rule-success.ReplayCompetencyQuestionUnanswerableReviewDecision`. The unchanged tracer passes twice at `1 / 21`.
Inspection found and repaired one green-hidden implementation deviation: the router now performs a tenant-scoped
Review-event-only identity read before any broader run/Question eligibility snapshot, and only zero candidates enter
the first-write path. A durable no-credit safeguard passes with the tracer at `2 / 31`, proving exact stored-field
Replay with public `:events []`, hostile or missing authorization/decision-clock/append-hook independence,
missing/different-reviewer rejection, duplicate raw-identity fail-closed behavior and unchanged durable history. A
temporary identical first-delivery race produced one Grain CAS winner and one conflict, followed by an exact retry;
it receives no separate concurrency credit. Disabling only the exact predicate caused three intended Replay-result
failures before restoration. The generic public command adapter normalizes absent internal events to `[]` while
preserving nonempty vectors and event IDs. Inspection also repaired only DET-E2E-214's stale authorization count from
`[1 1 1]` to `[1 0 1]`; its other `49` assertions and first-write identity-exclusion credit remain unchanged. The
complete Review surface passes at `15 / 486`; `/weed` finds exact Replay aligned. Allium remains `913 / 913`, with the
warning-bearing ontology `94` (`89` information, `5` warnings) and all-spec `168` (`135` information, `33` warnings)
baselines, zero errors and zero findings. At that checkpoint accounting was EV-9D `20 / 14 / 6` and EV-9
`107 / 96 / 11`. The subsequent no-DET-E2E-217 investigation proved `exists existing` cannot be independently
falsified for Replay: the exact replay predicate already rejects absence, and the same missing identity is the
first-write route rather than a Replay rejection. Tending removed only that redundant precondition; the retained
replay failure is renumbered from `.2` to `.1`. The current plan is `912 / 912`, and current accounting is EV-9D
`19 / 14 / 5` and EV-9 `106 / 96 / 10`. No generated mock, stub, TODO, or skeleton receives coverage credit. EV-9D
retains 5 uncovered changed-tuple Replay,
identity-invariant and fencing obligations, and EV-9I retains five uncovered cross-slice surface/invariant
obligations. The faithful Start/Create/Replay router removed both artificial
shared-trigger discriminator failures while preserving new creation, exact replay, and changed-tuple rejection.
DET-E2E-217 then independently accepted only the retained changed-tuple Replay failure. The public two-run tracer
passed twice at `1 / 30`, and the complete Review surface passed at `16 / 516`. Reusing one durable decision identity
with a different lawful run/Question coordinate, trusted reviewer UUID, or byte-distinct verbatim reason conflicts
after exactly one tenant-scoped Review-event-only read, before mutable eligibility, authorization, clock, append hook
or append, with both runs' full raw/live/list/nested/rebuilt/reservation snapshot unchanged. Exact Replay remains the
effect-free control; caller decision/action fields are closed-schema rejects. Reason case, NFC/NFD and Unicode
lookalike probes, missing/other reviewers, foreign-tenant isolation and duplicate-identity fail-closed behavior add no
obligation credit. Independently ignoring reason, reviewer, or run/Question coordinate caused one intended tracer
failure apiece before runtime restoration. `/weed` finds the exact tuple aligned. Allium remains plan `912 / 912`,
warning-bearing ontology check `94` (`89` information, `5` warnings), all-spec check `168` (`135` information, `33`
warnings), zero errors and zero findings. The accepted tracer SHA-256 is
`fc53362b20a45e954a184096e397acc141a7c6889c6f3c02c5039ac9eea4d0fe`. Current accounting is EV-9D
`19 / 15 / 4` and EV-9 `106 / 97 / 9`; the Review identity invariant and three post-close fences remain open.
DET-E2E-218 then independently accepts only `invariant.CompetencyQuestionReviewIdentityIsReplayStable`. The public
Grain tracer passes repeatedly at `1 / 40`, and the complete explicit EV-9D Review surface passes at `17 / 556`.
Tenant A lands exactly two distinct ReviewDecision entities after a same-ID cross-run/Question race, fresh-ID closure
of the loser and effect-free exact replay. Every raw entity agrees with live detail, list, run-nested and durable
replay; the direct pairwise oracle rejects a synthetic duplicate-ID control. An independently authorized tenant on
the same physical store reuses the stable identity without observing or changing tenant A. Narrowing the production
CAS identity coordinate to the run admits both forbidden race candidates and causes `11 / 40` failures before
byte-exact restoration. `/weed` finds the public command/event/projection and the repository's tenant-bound invariant
semantics aligned. Allium remains plan `912 / 912`, warning-bearing ontology `94` (`89` information, `5` warnings)
and all-spec `168` (`135` information, `33` warnings), zero errors and zero process findings. Current accounting is
EV-9D `19 / 16 / 3` and EV-9 `106 / 98 / 8`; only the three post-close fences remain open.
DET-E2E-219 then independently accepts only `rule-failure.StartCompetencyQuestionIntervention.3`. The frozen public
Review-race tracer passes repeatedly at `1 / 86`, and the bounded Start/automatic-Close/Review-race surface passes at
`7 / 268`. Direct post-close Start rejects before the append seam and clock; stale pre-close selection reaches those
capabilities once, loses tenant-scoped v3 CAS after the exact Review fact lands, appends no Start or transaction, and
preserves raw history plus run, Question, catalog, Producer, reservation, tick, nested and rebuilt projections. An
open unrelated-run control succeeds. Removing the Review closure arm produces the intended `5 / 86` failures;
making the predicate tenant-global produces `3 / 86` failures in the unrelated-run control. A no-credit public
automatic-Close probe also rejects a stale Start after real catalog exhaustion, but removing only that closure arm
cannot falsify the journey because the existing Producer-use CAS independently rejects it; the exact automatic arm
is therefore recorded as defense-in-depth, not as independently covered behavior. Inspection caught and repaired
its own one-space mutation by requiring exact commands SHA-256
`13cd9d5563dccae744bdd5ef196b18cc42910dab9747c5ff1256a44bc8fabbbe`; frozen DET219 and ontology spec hashes remain
`ce14b498dab66d18dbf7aaf94041ae94b5be505242bc1f8ed73f82d15b5f456a` and
`8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`. `/weed` finds Start's ordinary answerability
guard and immutable-event CAS aligned. Allium remains plan `912 / 912`, warning-bearing ontology `94` (`89`
information, `5` warnings) and all-spec `168` (`135` information, `33` warnings), zero errors and zero process
findings. Current accounting is EV-9D `19 / 17 / 2` and EV-9 `106 / 99 / 7`; only Evaluate and automatic-Close
post-close fences remain open. Mocks, stubs, TODOs, skeletons, private predicates and bare appends receive no credit.
DET-E2E-220 independently accepts only the post-close Evaluate fence. Its frozen Review race passes twice at
`1 / 40`; direct rejection precedes mutable effects and stale selection loses exact tenant-scoped CAS without any
result event, transaction or asserted projection change. Removing the Review arm restores seven failures. A
no-credit public automatic-Close race establishes lawful prerequisites before selection, lands Close during the
append pause, and rejects the stale Evaluation; removing only that arm fails the inspection tracer. The bounded
surface includes an unrelated-run closure control whose tenant-global mutation fails, and passes at `6 / 287`. The first automatic-Close inspection attempt was a harness false negative caused by an
injected catalog capability with the wrong published behavior version; the real default capability reaches the
intended state. `/weed` finds the ordered timestamp-independent exact run/Question fingerprint aligned. Allium
remains plan `912 / 912`, warning-bearing checks `94` and `168`, zero errors and zero findings. Current accounting is
EV-9D `19 / 18 / 1` and EV-9 `106 / 100 / 6`; only the automatic-Close post-close fence remains. Mocks, stubs, TODOs,
skeletons, private predicates and bare appends receive no credit.
DET-E2E-221 independently accepts only `rule-failure.CloseUnanswerableQuestion.9`. Its hardened public Grain tracer
passes repeatedly at `1 / 76`: the exact ordered four-recipe Start/Evaluate/Complete journey reaches the lawful
automatic-Close pre-append seam exactly once, authorized Review lands, direct Close rejects before its seam, and the
stale selected Close loses tenant-scoped v3 CAS. Raw ontology history, every ontology-owning or empty Grain
transaction, live detail, list, run-nested and rebuilt Question, Evaluation, catalog, Producer, reservation, intake
and tick views are unchanged; an equivalent open control closes. Inspection found the original ontology-only raw
snapshot could not prove its transaction claim and hardened it to exclude only transaction envelopes whose entire
cause set is non-domain ORC telemetry. Removing Review from automatic Close's snapshot/CAS reproduces exactly six
failures before commands restore to SHA-256 `9e36307a3a45adb52eca742e284d8007b46d0df806368e2ac95a8ce6330f932f`.
The accepted tracer SHA-256 is `e87d97aa039ba3a8b8d02fabab0f966cad83dfe83be6aea9689fc68da054899e`;
the spec remains `8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`. The bounded related
surface passes at `9 / 419`; `/weed` finds the answerability guard and immutable Review-event coordinate aligned.
Allium remains plan `912 / 912`, warning-bearing ontology `94` (`89` information, `5` warnings) and all-spec `168`
(`135` information, `33` warnings), zero errors and zero process findings. EV-9D is `19 / 19 / 0`; EV-9 is
`106 / 101 / 5`; EV-9I's five owned integration obligations are unblocked. No success, other failure, replay,
identity, mock, stub, TODO, skeleton, private selector or bare append receives additional credit.
DET-E2E-222 independently accepts exactly EV-9I's five cross-slice obligations and re-verifies, without additional
credit, the 101 accepted EV-9A–D obligations. The hardened public tracer passes twice at `1 / 155`: equal Questions
remain run-owned across simultaneous runs and foreign run/tenant reads; the real ordered four-Producer catalog uses
four distinct reservations and linked ORC traces; public Question, Evaluation, frontier, catalog, Producer,
exclusion, Intervention, Review, Budget, contribution and failure views agree before and after projection-cache
rebuild; each focal output rehydrates from the real local file store; both automatic and authorized Review closure
paths work with exact Review replay and changed-tuple conflict; and one causative EV-7 system failure blocks both
closure paths without becoming unanswerability. The safe manifest explicitly inventories `38 + 27 + 17 + 19 = 101`
unique prior IDs and runs 81 unique namespaces, excluding the forbidden EV-9A broad catalog contract and structural
superset, at `92 tests / 4505 assertions / 0 failures / 0 errors`. Six reversible mutations of catalog membership,
run ownership, nested frontier exposure, rebuild equality, file hydration and failure-to-unanswerable protection
produce seven intended failures before restoration. Optional ranking is permissive and non-authoritative: Allium and
the public API define no separate durable ranking artifact; the exact model-produced Evidence gap is preserved and
any ranker may only order already-frozen members. `/weed` finds the EV-9I surface and invariants aligned with the
public command/event/projection seams. Allium remains plan `912 / 912`, with warning-bearing ontology `94` (`89`
information, `5` warnings) and all-spec `168` (`135` information, `33` warnings), zero errors and zero findings.
Production commands remain SHA-256 `9e36307a3a45adb52eca742e284d8007b46d0df806368e2ac95a8ce6330f932f`;
the hardened tracer is `c8b85f54cd82594f2bd14253b23a1ea5fdf868b07db27135cabbfd361a1fa55e`; the spec is
`8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`. Final accounting is EV-9I `5 / 5 / 0`
and EV-9 `106 / 106 / 0`: **106 obligations, 106 covered, 0 uncovered**. No prior obligation, mock, stub, TODO,
skeleton, private selector or bare append receives duplicate credit.

EV-5B cycle zero independently accepts only the permanent public exit-evaluation boundary. The frozen DET-E2E-223
compile tracer remains SHA-256 `32e22dee81ce57bf363352a1a0c65dd2e6cf2a519df8abcca44db31c5f28edf8` and passes
twice at `1 / 1`; reversibly removing only the wrapper restores the exact line-9 `No such var` compile RED. The
restored Var has exact arglist `[ctx run-id]`, rejects tenantless calls before dispatch, and forwards exactly
`:ontology/evaluate-evolution-exit` plus `{:run-id run-id}` while the shared helper supplies command UUID and
offset-date-time. Real in-memory Grain returns `not-found / "Unknown Command"` with `0 -> 0` events. No schema,
handler, event, reducer, read model, query, fallback, sentinel, TODO, stub, skeleton, placeholder, or behavioral
result landed. Commands, schemas, read models, and the spec remain SHA-256 `9e36307a3a45adb52eca742e284d8007b46d0df806368e2ac95a8ce6330f932f`,
`ada64e6fe2d22e8892e5285c88db2b4e3d7a6db15a8c37a0c4a1e60accd06035`,
`f252865a42b6eb548714a3208a47274f796492743d50fd91015ae79f77c7315b`, and
`8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`. `/weed` classifies the 34 specified
behaviors as aspirational design behind an intentionally present trigger surface. Allium remains plan `912 / 912`,
with warning-bearing ontology `94` (`89` information, `5` warnings) and all-spec `168` (`135` information, `33`
warnings), zero errors and zero process findings. DET-E2E-223 stays unchecked: EV-5B is **34 obligations, 0 covered,
34 uncovered**. Unlinked/in-flight not-ready propagation is the next phase; no behavioral handoff is authored before
an independently accepted genuine assertion RED.

DET-E2E-224 independently accepts the first EV-5B behavior through real public Grain/ORC fixtures. A durable running
Evolution record interrupted before dispatch returns `execution-not-linked`; a canonical run durably linked to a
running ORC tick returns `execution-still-running`. The handler omits `:command-result/events` on both paths, an
instrumented processor performs zero appends, and the adapter's exact public normalization is `:events []`. The
frozen tracer passes repeatedly at `1 / 12`; independent branch mutations each cause one targeted failure. Unknown
and foreign-tenant runs remain not-found, tenantless access remains forbidden, the closed schema excludes every
caller-authored classification field, and non-running, missing/corrupt-tick, completed, and cancelled states fail
closed. `/weed` finds the two readiness rules aligned and classifies the 32 terminal/cause-specific obligations as
aspirational design for later slices. Allium remains plan `912 / 912`, with warning-bearing ontology `94` (`89`
information, `5` warnings) and all-spec `168` (`135` information, `33` warnings), zero errors and zero findings.
DET-E2E-224 SHA-256 is `840a4e162c53d86dfc6bebaa977fc464e48cde816e6865c92decca0a20c54556`;
commands and schemas are `d759237ac1cf46ffac3cbf68663ba09d2ca0bcfda60cd5be7aa77eebeb423d7c` and
`b9feb37fcc1dd2f63cc3711bded3d0f7b1e0f63f71f694536008d58a9fc0820a`; the spec remains
`8f5d2393aff66b043e39d6b1299e7c7e870c977824630745447f659be4c92925`. EV-5B is now
**34 obligations, 2 covered, 32 uncovered**. No event, reducer, read model, query, mock, stub, TODO, skeleton, clock,
CAS, or terminal classifier receives credit.

The following `/tend` pass removed a circular, unrepresented readiness condition. The linked ORC trace already has
durable terminal status, while `execution_trace_has_exit_gate_result` had no public or projected representation and
would have required exit classification before exit evaluation could start. `EvaluateEvolutionExitAfterExecutionTerminates`
now requires durable terminality directly; the cause-specific not-ready rule and its five obligations are gone.
The ontology plan is **907 / 907** and EV-5B is **29 obligations, 2 covered, 27 uncovered**. The ontology diagnostic
baseline remains `94` (`89` information, `5` warnings), the all-spec baseline remains `168` (`135` information,
`33` warnings), and analysis has zero findings. The tended spec SHA-256 is
`c94f4ca3480b3a05a74d2db271dfb657b424dff2f729853e137ccd59f404fd21`. No DET-E2E-225, typed exit-result artifact,
ADR, implementation event, or coverage credit was created by this correction.

DET-E2E-225 independently accepts only `rule-success.EvaluateEvolutionExitAfterExecutionTerminates`. A real
published canonical workflow reaches durable ORC completion while its Evolution record remains running; the
Run-only public boundary emits exactly one closed-schema `evolution-exit-evaluated` appendable fact correlated to
the projected Run and Tick. Grain assigns durable event ID/timestamp after appendable-domain validation, and the
complete returned vector equals the persisted vector after stripping only those two envelope fields. Completed and
cancelled traces dispatch; duplicate, concurrent, and retry calls leave one durable fact and return CAS conflict to
losers; the full Evolution projection remains unchanged and no classification fields appear. Fresh `/inspect-orc`
ran DET225 twice at `1 / 10`, DET224 at `1 / 12`, and schema/cancelled/concurrency probes twice at `3 / 34`.
Replacing the terminal branch with its prior conflict reproduced the accepted `8 pass / 2 fail` RED before exact
restoration to commands SHA-256 `702f312915429e3c8565e6c6299f55baade7ce5e7b62d3fd56f8a36028059ed4`.
The first GREEN attempt exposed a harness mistake: an exact returned/persisted equality assertion ignored Grain's
store-owned metadata and prompted a temporary adapter readback workaround. Pinned Grain-source diagnosis corrected
the oracle to the actual appendable/persisted contract and removed the workaround. `/weed` finds the one dispatch
obligation aligned and classifies the 26 downstream classification obligations as aspirational design. Allium
remains `907 / 907`; diagnostics remain ontology `94` (`89` information, `5` warnings) and all specs `168` (`135`
information, `33` warnings), with zero errors and zero findings. EV-5B is **29 obligations, 3 covered, 26
uncovered**; no mock, stub, TODO, skeleton, reducer, projection membership, private classifier, or bare append
receives credit.

DET-E2E-226 independently accepts only `rule-success.FailRunOnUnlandedSource`. The first propagation was rejected:
its pending SourcePass violated MissingMandatoryStage's no-unreconciled-Source prerequisite, and its atomic two-event
command contradicted DET225. A wipeable logic prototype selected the repository's durable reactive convention and
was deleted after the decision was captured. The corrected tracer preserves the synchronous one-dispatch command
and singleton transaction, then exercises the single registered Grain processor through named startup catch-up.
That processor fixes the existing finalizer's server-owned natural-completion cause; the finalizer treats only an
exactly `reconciled` SourcePass as reconciled and writes one later immutable `terminal / partial /
unreconciled-source` account with nil Failed stage in a distinct singleton transaction.

Fresh `/inspect-orc` ran DET226 twice at `1 / 38`, DET224/225 plus dispatch inspection at `5 / 56`, and the existing
Review/natural race at `1 / 11`. Removing only processor registration reproduced the accepted `21 pass / 1 fail`
RED and restored to extraction-attribution SHA-256
`454ab25e3843da55d0ef4b85ef6460c85329be51aa902afbaeb5f85b754cb374`. Named stop/restart and stale delivery
retained one Terminal; wrong-trace and foreign-run probes could not terminalize a running Run. Commands SHA-256 is
`77a2ac410e2171c8c23b51c50e9af47798433e3471447d876988c07a632341a8`; frozen DET226 is
`8453bcf7638c8b6102cfc9825b9d33ed14a2342fe1a45d7b364f2ecf7665207d`. `/weed` aligns only the named success
rule. Allium remains `907 / 907`; diagnostics remain ontology `94` (`89` information, `5` warnings) and all specs
`168` (`135` information, `33` warnings), with zero errors and zero findings. EV-5B is **29 obligations, 4 covered,
25 uncovered**; other classifiers, precedence/invariants, every failure arm, mocks, stubs, TODOs, skeletons, private
classifier calls, and bare appends receive no credit.

DET-E2E-227 independently accepts only `rule-failure.FailRunOnUnlandedSource.1`. The accepted RED reproduced twice
at `18 pass / 4 fail`: terminal redelivery invoked the real finalizer, whose empty event vector made Grain append one
empty transaction. The existing processor now reads `rm/get-evolver-run` before command dispatch and proceeds only
when lifecycle is exactly `running`. Fresh inspection passes DET227 twice at `1 / 22` and the bounded adjacent
surface at `6 / 94`; removing only the guard restores the exact four-failure RED before byte-exact restoration.
Terminal and missing Runs append no fact or transaction and preserve the first Terminal, full ordered history, Run,
and Tick. Extraction SHA-256 is `9837a5cba0d574d2837070f2fd3cab15f0a0e1f4aa2da6099779f8b0d02a8539`;
frozen DET227 is `c9542a739789189d9fdbbb006e68a275c0128da1b1382c9df4f6b270179ce8a5`. `/weed` aligns only
the named failure clause. Allium remains `907 / 907`; warning-bearing diagnostics remain ontology `94` (`89`
information, `5` warnings) and all specs `168` (`135` information, `33` warnings), with zero errors and zero
findings. EV-5B is **29 obligations, 5 covered, 24 uncovered**; no other failure clause, replay/concurrency behavior,
precedence, invariant, classifier, mock, stub, TODO, skeleton, private call, or bare append receives credit.

The EV-8R SourcePass reconciliation tend resolves the producer gap exposed by rejected DET-E2E-228. A settled,
still-running and pending pass with at least one accepted distinct Concept and no systemic-malformation result now
becomes `reconciled`; its counters are the unique evaluated draft occurrences and distinct accepted Concept
identities. Non-systemic quarantines are terminal occurrence adjudications, while an explicit final
`CompleteEvolverRun` guard and `CompleteRunHasNoOpenReview` invariant independently prevent successful run
completion during an open or correction-in-progress Review. The new Complete guard is appended as `.9`, preserving
the prior producer-intake `.7/.8` stable IDs. Fresh `/inspect-orc` accepts the corrected spec at ontology plan
**914 / 914 unique**, with exactly seven EV-8R obligations and initial accounting **7 / 0 / 7**. The warning-bearing
baselines remain ontology `94` (`89` information, `5` warnings) and all specs `168` (`135` information, `33`
warnings), with zero errors and zero process findings. Spec SHA-256 is
`31b1abcfc69f06d73a02c35fbc04bb5bb81ea4495c914e8c37745d2d4ceac2f5`. No existing EV-8 or EV-5B obligation
receives duplicate credit; EV-5B remains `29 / 5 / 24` until the real reconciled SourcePass seam lands.

DET-E2E-228 lands that first real seam and accepts only
`rule-success.ReconcileSettledSourcePassWithLandedConcepts`. The attempt-only public command derives one closed
`source-pass-reconciled` fact from the complete durable-plus-pending pass settlement, appends it atomically beside
the draft, Concept, and accepted contribution, and projects exactly `reconciled / 1 / 1`. The accepted RED was
`22 pass / 13 fail`; GREEN is `35 / 35` twice, the accepted EV-8 surface remains `44 / 415`, and removing only the
reducer caused one targeted failure before byte-exact restoration. Inspection found a harness race rather than a
product failure: unrelated asynchronous stage accounting could enter a run-wide history delta. The hardened tracer
instead pins the reconciliation-owning transaction and proves no other transaction owns any returned fact; its
SHA-256 is `09572bc6216ba8fd908222bdd4469fbe18c59273c5a6d27e1fa92a5630e0fbe6`. Commands are
`1acb72513503bd2ebd8f55d2607fbca6d49aa7f298ba74591dbcdbe87194b8fd`, read models are
`07ea2e0379cd20ceb5ebae5dcf0a89fefc26dce1379472bcfffccb2134434409`, and schemas are
`dcadf9ecd42d0b0bb36470f47675e2dc5a70e25006c3d48109df40ce47d24e95`. EV-8R is now **7 obligations, 1 covered,
6 uncovered**. Mixed quarantine, multiple contributions resolving to one Concept, zero accepted Concepts,
terminal/refused/stale/replay paths, and the open-Review completion fence receive no credit.

DET-E2E-229 adds a no-new-obligation mixed-settlement guard for the same success rule. The accepted EV-8 fixture
produces one accepted and one structurally malformed occurrence; N=2 stays below the systemic minimum and one-half
is not strictly greater than the malformed threshold. The owning Grain transaction contains all seven draft,
Concept, contribution, Quarantine, Review and reconciliation facts with exact legitimate tags and valid schemas and
envelopes; the pass projects `reconciled / 2 / 1`, the Review remains open, and the Run remains running without any
completion invocation. Fresh `/inspect-orc` passes twice at `2 / 70`. A mixed-disallowing in-memory mutation preserves
DET228 at `35 / 35` and gives DET229 exactly 14 failures. The shared tracer is
`6f7a7d9a2f8452b947a0b3deefb9cc0c6c5280e1336059115c9449edfb5f7ef8`; EV-8R deliberately remains **7 / 1 / 6**.

DET-E2E-230 accepts only `rule-failure.ReconcileSettledSourcePassWithLandedConcepts.1`. A real public exit evaluation
and registered processor make the owning Run terminal before the attempt-only reconciliation call; the latter returns
a typed conflict with no fact or transaction and preserves complete history plus every asserted projection. Inspection
removed an overspecified anomaly-message assertion because lifecycle precheck and tenant-scoped terminal CAS are valid
interchangeable defenses. The hardened tracer passes at `3 / 88`; removing both defenses gives six DET230-only
behavioral failures while DET228/229 remain green, then commands restore to
`1acb72513503bd2ebd8f55d2607fbca6d49aa7f298ba74591dbcdbe87194b8fd`. Tracer SHA-256 is
`ad0678546519a8fde4d33d08a49b4b371d3de2990557898b97fb3a07868cec2a`. EV-8R is now **7 / 2 / 5**. During inspection,
an unexpectedly broad `poly test brick:ontology` began the forbidden EV9A namespace and was interrupted immediately
at exit 130; it is recorded as a scope violation, not a successful verification run.

DET-E2E-231 accepts only `rule-failure.ReconcileSettledSourcePassWithLandedConcepts.3`. The public all-quarantined
fixture settles two distinct malformed occurrences below the systemic minimum into two Quarantines and open Reviews,
with zero accepted contributions or Concepts; the running pass remains exactly `pending / 0 / 0`. One Grain
transaction owns the exact six schema-valid, envelope-valid and ownership-pinned facts. Inspection removed a broad
history-delta transaction count after unrelated late accounting reproduced the known harness race, preserving exact
command ownership. DET231 passes twice at `1 / 30`, the EV8R surface passes `4 / 118`, and replacing only the positive-
Concept guard with `true` produces five DET231-only failures before byte-exact restoration. Tracer SHA-256 is
`4f8fd80f12cb11431f5533da52997fd31802a96f679d4324ab3b893baa3d5d79`; EV-8R is now **7 / 3 / 4**.

DET-E2E-232 accepts only `rule-failure.ReconcileSettledSourcePassWithLandedConcepts.4`. At the exact public 50-draft
fixture, 26 malformed occurrences make the strict systemic threshold win over 24 accepted Concepts. The owning
transaction contains all 151 exact schema/envelope/tag-pinned facts, the pass projects failed, and no reconciliation
exists. The EV8R namespace passes twice at `5 / 153`; selecting reconciliation instead of the systemic fact produces
13 DET232-only failures before byte-exact restoration. Tracer SHA-256 is
`a14b1eb191856664372681fb754a0c851a64e10d2c6880544419e6ad520ccbc2`; EV-8R is now **7 / 4 / 3**.

DET-E2E-233 accepts only `rule-failure.ReconcileSettledSourcePassWithLandedConcepts.2`. Exact replay of the failed
systemic pass remains a public success with `:events []`, but the handler now omits its events key when no settlement
fact exists so Grain skips append. Accepted RED reproduced twice at `23 / 2`: the explicit empty vector created one
empty transaction. GREEN passes DET233 twice at `1 / 25` and EV8R at `6 / 178`; restoring that vector reproduces the
two failures. Grain source confirms the behavior matters equally to memory, SQLite and PostgreSQL v3 stores. Commands
SHA-256 is `f46d1d1ce48f02caa72aa3d56a63065a08a4611052914e62c4cdbfe74b521f4e`; EV-8R is now **7 / 5 / 2**.

DET-E2E-234 accepts the final `rule-failure.CompleteEvolverRun.9` and
`invariant.CompleteRunHasNoOpenReview` obligations. The public mixed-settlement
journey first proves the SourcePass is `reconciled / 2 / 1`, the sole Review is
open, every mandatory stage is complete, and no other success guard is false;
the public exit-evaluation dispatch and registered processor then produce one
singleton Terminal account at `partial / unreconciled-source`, preserving both
the reconciled pass and open Review. DET234 passes twice at `1 / 26` and EV8R
twice at `7 / 204`. Removing only the open-or-correcting Review predicate gives
four DET234-only failures and a durable `complete / goal-satisfied` violation,
then commands restore byte-exactly. Tracer SHA-256 is
`16f14d633bfa796603946785459779fed3818121e4274f609d8342f5827979ec`;
commands remain `f46d1d1ce48f02caa72aa3d56a63065a08a4611052914e62c4cdbfe74b521f4e`.
EV-8R is complete at **7 obligations, 7 covered, 0 uncovered**. The ontology
diagnostic baseline remains warning-bearing at `94` (`89` information, `5`
warnings), all specs remain `168` (`135` information, `33` warnings), and
analysis has zero findings. No mock, stub, TODO, skeleton, private handler,
bare append, or forbidden EV9A receives credit.

DET-E2E-235 resumes EV-5B from EV-8R's accepted reconciliation seam and covers only
`rule-success.FailRunOnMissingMandatoryStage`. The public tracer derives the sole missing stage from Run projections,
then observes the normal exit processor's singleton Terminal fact and exact projection parity at
`failed / mandatory-stage-failed / survey`. Independent inspection passes DET235 at `1 / 29` and the bounded
DET225–227/DET234/235 surface twice at `11 / 303`; a predicate-only mutation reproduces the exact accepted
`27 pass / 2 fail` RED before byte-exact restoration. Commands SHA-256 is
`907a9a22fa1ecb1cb6f168dd2c35c6128e1ebe9ba1df2c19cce7d0fd9f5f9e6b`; tracer SHA-256 is
`0de4dc46b1d56433ff4b9029735c8bca0eac52a8405d224772755c27ee74b187`. `/weed` classifies the success rule as
aligned and leaves the four failure clauses plus canonical-order invariant uncovered. EV-5B is **29 obligations,
6 covered, 23 uncovered**. The warning-bearing Allium baselines remain ontology `94` (`89` information, `5`
warnings), all specs `168` (`135` information, `33` warnings), zero errors, zero findings, and plan `914 / 914`.

DET-E2E-236 is independently accepted. The public reconciled-Source journey
leaves both `:survey` and `:requirements` missing from a set constructed from reverse caller input. Existing
production passes twice at `1 / 27` and derives `failed / mandatory-stage-failed / survey`; swapping only the first
two canonical-order entries produces the exact sensitive result `25 / 2` with `:requirements`, then restores
commands byte-exactly to `907a9a22fa1ecb1cb6f168dd2c35c6128e1ebe9ba1df2c19cce7d0fd9f5f9e6b`. Tracer SHA-256 is
`b2681368aa27e9bb47ce4e0c744fa39f80402eb5c6b8d78a4a0cb11464d4b46e`. Independent `/inspect-orc` repeats DET236
twice at `1 / 27`, bounded DET235/236 at `2 / 56`, and the exact mutation at `25 / 2` while DET235 remains green.
`/weed` finds the invariant aligned. This covers only `invariant.CanonicalMandatoryStageFailureOrder`; EV-5B is
**29 obligations, 7 covered, 22 uncovered**. There are no mocks, stubs, TODOs, skeletons, private production calls,
bare appends, or forbidden EV9A execution in this tracer. DET-E2E-237 next targets only
`rule-failure.FailRunOnMissingMandatoryStage.1` through a public post-Terminal replay that must leave domain facts,
transactions, history, and projections byte-equal.

DET-E2E-237 is independently accepted at `1 / 25` twice and on the bounded DET235–237 plus DET234/EV8R surface at
`10 / 285`. Its public terminal replay returns a typed conflict while the original singleton dispatch and Terminal,
complete history, and Run/SourcePass/Review/Tick projections remain byte-equal, including no empty Grain transaction.
The lifecycle precheck and exit-dispatch CAS are interchangeable defenses: disabling only the former remains green;
disabling both while preserving Terminal CAS leaves DET235 green and produces exactly `49 pass / 5 fail` across
DET235/237 through a second dispatch and changed history. An initial provisional rejection was corrected after
applying the established DET230 dual-defense interpretation. Commands and tracer restore byte-exactly to
`907a9a22fa1ecb1cb6f168dd2c35c6128e1ebe9ba1df2c19cce7d0fd9f5f9e6b` and
`171772210cd2b6e45d10f0a4b489c19d55288faaa23281df7dc2afc08e6d27df`. `/weed` classifies only
`rule-failure.FailRunOnMissingMandatoryStage.1` aligned; EV-5B is **29 obligations, 8 covered, 21 uncovered**. No
other clause, mock, stub, TODO, skeleton, private production call, bare append, or forbidden EV9A receives credit.
DET-E2E-238 next targets only `rule-failure.FailRunOnMissingMandatoryStage.2` with all configured mandatory stages
durably complete.

DET-E2E-193 independently reconciles the ratified Producer-refusal removal through the already-covered
`entity-fields.CompetencyQuestionProducer` obligation: the complete four-recipe public projection and raw events have
the exact tended shape, version-7 reconstruction drops a simulated legacy placeholder, and all remaining refusal
occurrences belong to SourcePass/SourceRefusal. It adds no obligation or coverage credit, so EV-9C remains `18 / 4 / 14`
and, at that checkpoint, EV-9 remained `109 / 69 / 40`.
The subsequent automatic-close reachability prototype proved that initializing every evaluation-scoped Producer
occurrence as fresh `available` work makes completion-only exhaustion unreachable: each lawful focal completion
requires a later evaluation and therefore creates another unchanged available recipe frontier. The ratified repair
keeps Producer identities, membership, and input digest evaluation-scoped while adding explicit semantic-recipe
version/digest fields to Producer and Intervention. Later available occurrences inherit only when the versions match
and exact reconstructed canonical bodies are byte-identical; the digest is only an index/integrity check, frozen-fact
reconstruction must resolve ledger references exactly once with expected kind/eligibility, and ambiguity fails closed.
Claimed or failed work is never overwritten, changed semantic input remains available, the latest resulting evaluation still controls closure, and the durable Intervention-completion
fact is the only cause used by live projection and replay. This changes the behavioral content of existing
Complete-success and frozen/exhaustion obligations without
adding or removing IDs. Because the expanded Complete-success result is not covered by its prior tracer, one EV-9B
credit is reopened. The predecessor ordering is a separate behavior inside `rule-success.EvaluateCompetencyQuestion`:
an exact completed recipe that predates a future catalog must initialize that later occurrence completed. Its earlier
EV-9A tracer does not cover the new result, so that credit is also reopened; the frozen/exhaustion invariant was already
among EV-9C's 14 uncovered obligations and is not double-counted. The two new required fields expand existing entity
obligations rather than adding IDs. The plan remains 915, EV-9A is `38 / 36 / 2`, EV-9B is `27 / 25 / 2`, EV-9C
remains `18 / 4 / 14`, and EV-9 is `109 / 65 / 44` pending propagation.
DET-E2E-194 then reached assertion-level RED through the accepted public Complete journey but exposed a prerequisite
contract contradiction rather than the intended carry-forward failure. The corresponding Producer occurrences have
distinct evaluation-scoped identities and equal kind, behavior identity/version, closed scope, and ordered input
references, yet production hashes the evaluation-scoped trace/frontier coordinate into each Producer `input-digest`.
Consequently no later evaluation can contain the then-specified exact six-coordinate recipe tuple. The retained tracer fails
on that explicit tuple precondition; its public projection and durable-replay status assertions remain gated behind
the precondition and earn no credit. Fresh `/inspect-orc` strengthened the oracle to prove the other five recipe
coordinates equal and the complete Producer records differ only by expected evaluation-scoped identities plus the
digest; the RED reproduced twice at `1 / 50`, with exact tuple equality as the sole failure. DET-E2E-195 separately
tracks completion-before-future-catalog creation. Plan and diagnostic baselines
are unchanged. After ratification of the separate semantic identity and its two required fields, EV-9A is
`38 / 36 / 2`, EV-9B is `27 / 25 / 2`, EV-9C remains `18 / 4 / 14`, and EV-9 remains `109 / 65 / 44`.
The warning-bearing diagnostic baseline at that checkpoint was 94 ontology diagnostics
(89 information / 5 warnings) and 168 all-spec diagnostics (135 information / 33 warnings), with zero errors and zero
process findings. The ontology plan was 915 obligations after the replay router, Complete-helper redundant-guard tending,
and removal of the five undefined v1 Producer-refusal obligations.

After the semantic-identity refinement was ratified, DET-E2E-194 was translated as one bounded vertical tracer rather
than a horizontal safety matrix. The real focal-plus-later-evaluation journey uses its lawful non-ledger-backed
`remodel-and-extract` occurrence. It requires exactly one matching later occurrence, independently reconstructs the
baseline and later complete semantic recipe bodies from public immutable frozen Producer facts using the fixed
`semantic-recipe-v1` version, canonicalizes distinct byte arrays through the public canonical byte boundary, proves
those bytes equal, and independently recomputes the expected semantic digest from that body while Producer IDs,
Evaluation/Catalog IDs, and evaluation-bound `input-digest`s remain distinct. The exact run now reports `1 test / 59 assertions / 5 failures / 0
errors`: the only failures are absent Producer semantic version, absent Producer semantic digest, absent Intervention
semantic snapshot, later live status remaining `available`, and replayed later status remaining `available`. The other
54 assertions pass, so this is no longer a tuple-prerequisite or harness RED. DET-E2E-194 remains unchecked and earns
no credit. Ledger-backed exact resolution, digest collision, changed/unresolved input, claimed/failed preservation, and
completion-before-future-evaluation behavior remain explicitly pending later vertical cycles. Plan and accounting stay
at EV-9A `38 / 36 / 2`, EV-9B `27 / 25 / 2`, EV-9C `18 / 4 / 14`, and EV-9 `109 / 65 / 44`.

The first live-order implementation was subsequently independently accepted twice at `1 / 59`. The next bounded
DET-E2E-194 safeguard selects the lawful ledger-backed `reconcile-attributed-inputs` occurrence through the same public
evaluation, Intervention, completion, raw-event, projection, and replay boundaries. It independently reconstructs the
ordered frozen referenced facts and expected version/body/bytes/digest, then proves replay fails closed when the later
frontier makes one reference missing, duplicate, wrong-kind, or wrong-eligibility. Changing only the stored
`semantic-payload-hash` leaves the canonical body and completed status unchanged, so that stored index cannot define
semantic equality. The safeguard begins green at `1 test / 57 assertions`; weakening exact-once resolution to accept
any nonempty match makes only the duplicate-history status assertion fail before byte-exact production restoration.
This covers the ledger-resolution subcase without closing the wider Complete-success obligation: digest-collision body
checking, changed canonical input, claimed/failed preservation, and DET-E2E-195's opposite event order remain pending.

The next bounded collision safeguard uses a real second authorized Evaluation whose non-ledger-backed
`remodel-and-extract` recipe changes exactly the canonical Evidence gap. Normal live projection and durable replay
leave that later occurrence available. A replay adversary then changes only the two Producer semantic digests and the
baseline Intervention snapshot to one test-controlled collision; a narrowly scoped hash override records that both
unequal bodies individually pass integrity while their independently canonicalized bytes differ. The later occurrence
still remains available at `1 test / 55 assertions`. Removing both exact-body and exact-byte comparison makes only the
collided later-status assertion fail before the production reducer returns byte-for-byte to
`f81161f7a2b054ed4142ff3c4a147f6f306ff1f885973a731ad432fae9ac315e`. This proves digest collision cannot establish
equivalence without closing the wider obligation: changed ledger-backed canonical payload, claimed/failed
preservation, and DET-E2E-195's opposite event order remain pending. Accounting stays EV-9A `38 / 36 / 2`, EV-9B
`27 / 25 / 2`, EV-9C `18 / 4 / 14`, and EV-9 `109 / 65 / 44`.

The next bounded DET-E2E-194 safeguard changes ledger-backed canonical input through lawful immutable history rather
than rewriting a prior event. A second public extraction and the authorized attempt/draft reconciliation commands add
one accepted-Concept contribution and one attributed-Relationship occurrence before the later authorized Evaluation.
The later `reconcile-attributed-inputs` Producer retains every baseline reference in relative order and adds exactly
the two new durable UUID references with new canonical payloads. Independent reconstruction proves the two semantic
bodies differ only in ordered `input-references` and their exact `referenced-inputs`; run, Question, Evidence gap,
Producer kind, behavior identity/version, closed scope, and semantic version remain equal. Raw Producer, Intervention,
frontier, and completion facts agree with the live projection and durable replay, which keep the changed later Producer
available at `1 test / 61 assertions`. A reversible reducer mutation retains each full body's individual digest
integrity but ignores only those ledger-input fields and their unequal cross-Producer digest index. Exactly the live
and replay status assertions then fail because the changed later Producer falsely completes; the other 59 assertions
remain green before byte-exact restoration to
`f81161f7a2b054ed4142ff3c4a147f6f306ff1f885973a731ad432fae9ac315e`. This covers the changed canonical-input
safeguard without closing Complete-success: claimed/failed preservation and DET-E2E-195's opposite event order remain
pending. Accounting stays EV-9A `38 / 36 / 2`, EV-9B `27 / 25 / 2`, EV-9C `18 / 4 / 14`, and EV-9 `109 / 65 / 44`.

The final DET-E2E-194 safeguard proves that semantic completion carry-forward is a lifecycle compare-and-set. One
authorized public history starts the causally later exact-semantic Producer in a gate-held focal, then completes the
baseline while that later occurrence is already claimed; live projection and ordinary replay both preserve claimed.
An isolated domain-identical public history starts and fails the corresponding later Producer through a real failing
focal, durable ExecutionFailure, and authorized RecordFailure. Because a same-history Complete correctly rejects that
Question-wide system failure, the failure history is created first and the genuine later-UUIDv7 completion fact from
the claimed history is replayed unmodified after its unmodified raw facts; it completes the baseline and preserves the
already-failed occurrence. Assertions prove equality for every reducer-consumed run, Question, evaluation ordering,
Producer/Catalog, Intervention/reservation, focal, semantic version/body/digest, and raw-event selector while
explicitly excluding the deliberately occurrence-bound `input-digest`. The first run exposed and corrected two
harness errors before interpreting behavior: uncontrolled Source-pass UUIDs invalidated cross-history identity, and a
node-failure uniqueness oracle conflated the failing leaf with its failing parent sequence. The corrected test passes
twice and after restoration at `1 test / 106 assertions`. Fresh final `/inspect-orc` hardened the UUID seam to fail
unless public RunEvolution consumes it exactly once for the sole Source pass. Removing only the production `available` guard yields
exactly `103 pass / 3 fail`, overwriting claimed in live projection and ordinary replay plus failed in later-fact
replay. Production was restored byte-for-byte to
`f81161f7a2b054ed4142ff3c4a147f6f306ff1f885973a731ad432fae9ac315e`, and the complete five-test DET-E2E-194 matrix
passes at `5 / 338`; the explicitly enumerated safe EV-9B surface passes at `28 / 1373`. This independently closes `entity-fields.CompetencyQuestionIntervention` and
`rule-success.CompleteCompetencyQuestionIntervention`. Current accounting is EV-9A `38 / 36 / 2`, EV-9B
`27 / 27 / 0`, EV-9C `18 / 4 / 14`, and EV-9 `109 / 67 / 42`. DET-E2E-195 separately owns
completion-before-future-evaluation ordering.

DET-E2E-195's first opposite-order tracer drives the exact public history that DET-E2E-194 could not cover:
baseline Evaluation, authorized focal Start and terminal work, causal resulting Evaluation, authorized Complete, then
future exact and changed-gap Evaluations. The sole real Intervention-completion fact has a lower Grain UUIDv7 event ID,
non-later event-store timestamp and earlier tenant-stream position than the future Evaluation and its Producer fact.
Baseline, resulting and future exact occurrences retain distinct Evaluation/Catalog/Producer identities and distinct
evaluation-bound input digests while their independently reconstructed `semantic-recipe-v1` bodies, digests and
canonical bytes are exact matches. Before implementation the unchanged test reproduced three times at
`1 test / 69 assertions / 65 pass / 4 fail / 0 errors`: the authorized command result, raw Producer fact, live public
projection and durable replay all initialized only the future exact occurrence `available` instead of `completed`.
Fresh `/inspect-orc` now accepts the unchanged tracer twice at `1 / 69` and the five-test DET-E2E-194 shared-matcher
matrix at `5 / 338`. A temporary injected-seam probe passed at `1 / 53`: an unrelated run/Question completion does
not conflict or change the candidate; a related completion appended after the stale decision makes Evaluation lose
CAS with zero Evaluation/frontier/catalog/Producer append; and a fresh retry authors, returns and projects
`completed`. The inspector rejected its first probe run as a harness false failure: preparing the unrelated scenario
second advanced a shared fixture behavior from version 1 to 2, so the recipes were truthfully unequal; reversing the
setup order froze exact semantics. Removing exact body and byte comparison makes the collision safeguard fail exactly
`1 / 55` by falsely completing an unequal body; byte-for-byte restoration returns it green. Closed-schema validation
accepts exactly `available|completed`, focused authorization/frontier/replay regressions are green, and no generated
test or spec changed from its accepted hash. This closes `entity-fields.CompetencyQuestionProducer` and
`rule-success.EvaluateCompetencyQuestion`: EV-9A is `38 / 38 / 0`, EV-9B is `27 / 27 / 0`, EV-9C remains
`18 / 4 / 14`, and EV-9 is `109 / 69 / 40`. No generated mock, stub, TODO, or skeleton receives coverage credit.
The inspected test SHA-256 remains
`9c3f007d9dbc2240f22535edbebda8a781df883da1c6db2846c4b1b5a1bf06d5`.

DET-E2E-196 subsequently passed fresh `/inspect-orc` twice at `1 / 78` after its stale whole-run oracle was
strengthened to preserve exact non-Question run fields and require the authoritative nested Question to agree with
live projection and durable replay at `answerable-by-landed-graph=false`. A temporary public-command CAS probe passed
at `2 / 80`: a related Evaluation appended after the decision makes stale Close lose CAS with no Close fact and a
fresh retry reject `resulting-evaluation-not-latest`; an unrelated run/Question is ignored; exact replay emits no event;
and changed command or Intervention identities cannot create a second account. A temporary selector attack exposed
that projected and raw catalogs could agree on the same truncation; production now reconstructs the exact frozen
catalog result and verifies its digest before closure, and all twelve selector cases pass. A reducer mutation caused
exactly the two live/nested/replay agreement failures before byte-exact restoration. The explicitly enumerated safe
EV-9 surface passes at `9 / 567`, with no forbidden EV-9A catalog namespace or structural superset. This accepts only
`entity-optional.CompetencyQuestion.answerable_by_landed_graph` and `rule-success.CloseUnanswerableQuestion`; the
eleven Close failure guards and `invariant.CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest` remained open
at that checkpoint. Accounting was EV-9A `38 / 38 / 0`, EV-9B `27 / 27 / 0`, EV-9C `18 / 6 / 12`, and EV-9
`109 / 71 / 38`.

The subsequent tautology investigation proved that `question.run = run` cannot be independently falsified through
the run-scoped public Close boundary: a foreign-run Question is rejected by lookup before the selector. Tending
removed only that redundant Allium precondition and reordered the remaining tail guards by semantic story. Current
Close failures are `.1`–`.8`, answerability fencing `.9` (EV-9D), unresolved intake `.10`, and unrecovered intake
failure `.11`. Production retains both the scoped lookup and selector ownership guard as defense in depth. Current
accounting at that checkpoint was EV-9A `38 / 38 / 0`, EV-9B `27 / 27 / 0`, EV-9C `17 / 6 / 11`, and EV-9
`108 / 71 / 37`; no DET-E2E-197 had yet been created. DET-E2E-197 subsequently accepted current Close failure `.1`
through two real runs and a same-run sibling Question. The public routing layer, rather than the selector's redundant
mismatch branches, enforces both ownership conjuncts; one-field controls prove each rejection is behaviorally
sensitive. Accounting after DET-E2E-197 was EV-9C `17 / 7 / 10` and EV-9 `108 / 72 / 36`; failures `.2`–`.8`,
`.10`, `.11` and the frozen/exhaustion invariant remained open. DET-E2E-198 then held the exact target Intervention
incomplete while completing the other three admitted semantic recipes. The identical public Close command rejected
with `completion-not-found-or-ambiguous` and no effects, then succeeded only after the real Complete journey changed
that Intervention's lifecycle. Fresh `/inspect-orc` passed the tracer at `1 / 65`; `/weed` found no divergence, and
Allium remained at plan `914 / 914`, check `168` diagnostics with zero errors, and analyse zero findings. Current
accounting was EV-9C `17 / 8 / 9` and EV-9 `108 / 73 / 35`; failures `.3`–`.8`, `.10`, `.11` and the
frozen/exhaustion invariant remained open. DET-E2E-199 then landed one accepted Concept after the causal Evaluation
through published extraction and public reconciliation. Fresh `/inspect-orc` rejected the original empty control and
strengthened it with real sibling-subtree growth: Complete derives sibling `1` and target `0`, while target-subtree
growth derives target `1`. Both public journeys preserve the frozen Evaluation/catalog recipe and exact causal event
order. The tracer passed twice at `1 / 108`; a run-wide-count mutation caused `9` failures before byte-exact production
restoration, and the current four-test automatic-Close surface passed at `4 / 338`. `/weed` found no divergence;
Allium remained at plan `914 / 914`, ontology check `94` (`89` information, `5` warnings), all-spec check `168`
(`135` information, `33` warnings), zero errors, and zero findings. Accounting after DET-E2E-199 was EV-9C `17 / 9 / 8`
and EV-9 `108 / 74 / 34`; failures `.4`–`.8`, `.10`, `.11` and the frozen/exhaustion invariant remained open.
DET-E2E-200 then drove published `unknown → pass` and `unknown → unknown` Evaluation journeys through public
reconciliation and server-derived Complete. Fresh `/inspect-orc` reproduced the tracer twice and after restoration at
`1 / 95`, then passed the explicit DET-E2E-196–200 Close surface at `5 / 433`; disabling only the improvement predicate made the improved journey close and caused `7` failures before
byte-exact production restoration. The CQ-loop's ratified ordering treats fail and unknown as one non-pass gap class,
so only non-pass → pass is improvement. `/weed` found no divergence. Allium remained at the same warning-bearing
baselines with zero errors or findings. DET-E2E-201 then passed fresh `/inspect-orc` at `1 / 89`; disabling only the
latest-Evaluation predicate caused `7` failures before byte-exact production restoration. Current accounting is EV-9C
`17 / 11 / 6` and EV-9 `108 / 76 / 32`; failures `.6`–`.8`, `.10`, `.11` and the frozen/exhaustion invariant remain
open. DET-E2E-202 then retained one claimed Producer in the oldest of six exact four-member frozen catalogs while the
latest catalog was fully completed through exact-semantic-recipe carry-forward. Fresh `/inspect-orc` strengthened the
public tracer from `61` to `91` assertions and proved five distinct reservation-bound focal journeys, `24` distinct
Evaluation-scoped Producer identities, four six-occurrence semantic groups, raw/public catalog and result-digest
agreement, and exact projected lifecycle distributions `{claimed 1, available 3, completed 20}` before rejection and
`{completed 24}` after completing only the older held Intervention. Close rejected `question-has-claimed-producer`
without effects, the resolution left the latest Evaluation byte-equal, and the unchanged command then closed. Disabling
only the claimed-Producer guard caused exactly `5` failures; production was restored byte-for-byte. The explicit
DET-E2E-196–202 sweep passed `612 / 613` except DET-E2E-199's known aggregate-only late transaction-envelope snapshot,
and DET-E2E-199 immediately passed alone at `1 / 108`. `/weed` found no divergence; Allium remained at plan
`914 / 914`, warning-bearing check baselines `94` and `168`, zero errors, and zero findings. Current accounting is EV-9C
`17 / 12 / 5` and EV-9 `108 / 77 / 31`; failures `.7`, `.8`, `.10`, `.11` and the frozen/exhaustion invariant remain
open.
DET-E2E-203 then retained one available Producer only in the exact latest projected catalog while completing the other
three recipes; the paired public lifecycle control completed all four. Fresh `/inspect-orc` hardened the tracer from
`99` to `104` assertions to prove distinct identities, four semantic recipes, raw/projected lifecycle separation and
independently reconstructed result digests. The guard-removal mutation caused exactly `4` failures before byte-exact
production restoration, the hardened tracer passed twice, and DET-E2E-196–203 passed `8 / 717`. `/weed` found no
divergence; Allium remained at plan `914 / 914`, warning-bearing check baselines `94` and `168`, zero errors, and zero
findings. Current accounting is EV-9C `17 / 13 / 4` and EV-9 `108 / 78 / 30`; failures `.8`, `.10`, `.11` and the
frozen/exhaustion invariant remain open.
DET-E2E-204 then recorded one real public EV-7 ExecutionFailure as a strict descendant of a completed non-target
Intervention focal after all four exact latest Producers were completed. Close rejected `question-system-failure`
without effects, while the same real failure behavior parented directly under the run root remained outside every
Question focal and permitted Close. Fresh `/inspect-orc` passed the tracer twice at `1 / 101`, passed the explicit Close
surface at `10 / 820`, and made removal of only the `.8` guard fail exactly `6` assertions before byte-exact production
restoration. `/weed` found no divergence; Allium remained at plan `914 / 914`, warning-bearing check baselines `94` and
`168`, zero errors, and zero findings. Current accounting is EV-9C `17 / 14 / 3` and EV-9 `108 / 79 / 29`; failures
`.10`, `.11` and the frozen/exhaustion invariant remain open.
DET-E2E-205 then ordered one successful empty Extract terminal, the target focal terminal, its exact public attempt
account, and the causal Evaluation on opposite sides of the immutable focal cutoff. Public Close rejected only
`T < F < A < E` as `unresolved-producer-input-intake` without effects; `T < A < F < E` closed. Fresh `/inspect-orc`
passed the frozen tracer twice at `1 / 100`, recreated its exact six-failure RED through one predicate mutation,
passed a related-versus-unrelated append-window CAS probe at `1 / 44`, and passed DET-E2E-196–205 at `10 / 918`.
Inspection found an ordinary legacy-root child could be misclassified from its `source-pass-id` seed alone; the
durable no-credit probe failed `2 / 20` before a minimal account-identified fallback repair and passed `20 / 20`
afterward. Focused P3 and P5 provenance/cutoff protection remained green. `/weed` found no divergence; Allium stayed
at plan `914 / 914`, warning-bearing checks `94` and `168`, zero errors and zero findings. Current accounting is EV-9C
`17 / 15 / 2` and EV-9 `108 / 80 / 28`; only `.11` and the frozen/exhaustion invariant remain open.
DET-E2E-206 then established three real bounded Extract histories around the same focal cutoff: recovery after the
focal, delayed immutable failure accounting after the focal, and recovery before the focal. Fresh `/inspect-orc`
passed the frozen tracer before and after restoration at `1 / 158` and the explicitly safe Close/P3 surface at
`12 / 1,512`. Each history uses exact four-key Extract provenance, one successful oversized occurrence that reconciles
to immutable `occurrence-too-large` failure evidence, and one distinct successful valid-empty execution on the same
independently reconstructed stable Producer-input Container. UUIDv7 IDs, store timestamps and stream positions prove
the event/owning-terminal schedules. Both post-focal recoveries reject exactly
`unrecovered-producer-input-intake-failure` without a domain append or projection change; the pre-focal control closes
with returned/raw/live/run-nested/replay answerability false. Bypassing only the recovery-terminal cutoff made the
ordinary after-focal journey close and caused six downstream failures; the delayed-account journey correctly rerouted
to `.10` because its successful attempt account was also post-focal, causing the seventh exact-message failure.
Production was restored byte-for-byte. `/weed` found no divergence; Allium remained at plan `914 / 914`, warning-bearing
checks `94` and `168`, zero errors and zero findings. Accounting after DET-E2E-206 was EV-9C `17 / 16 / 1` and EV-9
`108 / 81 / 27`; only `invariant.CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest` remains open.

DET-E2E-207 then closes that final EV-9C invariant through a direct public Grain aggregate that independently
reconstructs every frozen catalog, semantic-recipe, lifecycle and automatic-Close conjunct. Fresh `/inspect-orc`
rejected and repaired a self-fulfilling first oracle, passed the hardened tracer twice at `1 / 180`, passed the
DET-E2E-196–207 Close surface at `12 / 1,256`, and made carry-forward, exact-catalog and Close-CAS mutations fail before
byte-exact production restoration. EV-9C is now `17 / 17 / 0`; EV-9 is `108 / 82 / 26`.

The EV-9A structural-superset inspection then proved that the current graph and accepted-Axiom projections cannot
truthfully supply run-owned Relationship or pre-grounding Candidate-axiom inputs. The EV-9P grill/tend pass therefore
adds a prerequisite durable Producer-input attribution contract: every authored Relationship-draft occurrence is
owned by its exact Source pass/Container/attempt/trace; one accepted Attributed Model output owns each pass's authored
and acceptance traces, accepted Model-spec revision and Candidate axiom occurrences; permanent intake failures are
durable blocking evidence; and Question evaluation freezes one settled, canonically ordered Producer-input frontier.
No ownership is inferred from graph endpoints or ontology-wide accepted Axioms. Value-equal eligible occurrences are
grouped for one semantic execution without losing ordered provenance, while ineligible occurrences remain visible.
EV-9P introduced 84 obligations beyond the standing 843-ID EV-14 ledger, producing the historical 927-ID checkpoint.
EV-9A's later tended removal of four redundant evaluation preconditions and one non-public replay-failure partition
first brought the ontology plan to **922 obligations / 922 unique**. EV-9B then added three explicit replay
obligations, removed two non-public router discriminator failures, and removed three Complete preconditions entailed
by the resulting-Evaluation helper, producing the 920-obligation checkpoint. The ratified completion-only v1 Producer
lifecycle then removed five undefined refusal obligations, producing the historical **915 obligations / 915 unique**
checkpoint. The later Close-tautology tending removed one redundant precondition, the first Review-tautology tending
removed one more, and the Replay existence-tautology tending removed one more, producing the 912-obligation
checkpoint. The EV-5B terminal-readiness tend then removed five unreachable cause-specific obligations, so the
current plan is **907 obligations / 907 unique**. EV-9P1 through EV-9P5 own 79 of those introduced
IDs; EV-9C owns the two
automatic-close guards, EV-11 owns the two public completion guards, and EV-9PI owns the compound
intake/frontier/completion invariant while re-verifying all 84. EV-9P1 through EV-9P5 plus EV-9C's two downstream
Close guards are implemented and independently inspected: `84 obligations, 81 covered, 3 uncovered`. The remaining
three are exactly EV-11's two public completion guards and EV-9PI's one compound invariant. The accepted evidence is
EV-9P1's protected 305-assertion
inline/real-LocalFileStore Relationship contract, the reconciled EV-9P2 465-assertion accepted-Model-output contract,
EV-9P3's frozen 436-assertion failure/recovery contract, and EV-9P4's frozen 183-assertion ledger contract. All four use public command/event/projection/query
readback, exact replay without rehydration and physical file evidence. EV-9P3 additionally proves positive/default
evidence bounds, transient absence without mutation, physical corruption, immutable failure/recovery facts,
concurrent recovery, ordered raw readback and the real published Model→Extract fence; `/weed` reports its exact
`28 obligations, 28 covered, 0 uncovered` with no slice divergence. The reserved
`:immutable-evidence-missing` reason is an intentional current gap because the bytes-or-absent storage boundary has no
authoritative deletion signal. The full ORC-service brick is green. The Ontology brick reaches the already documented
EV-9A structural-superset blocker where accepted contributions remain empty (`1 test / 2 assertions / 1 failure`);
that downstream EV-9P5 dependency is not presented as an EV-9P failure or a green Ontology brick. EV-9P4 additionally
proves the read-only `get-producer-input-ledger` composition, exact creation-time Concept facts, canonical kind/value
grouping and occurrence ordering, collision-confined injected hashes, exact-body digest recomputation, immutable
public Concept-update readback, and inline/real-LocalFileStore/rebuild parity. Its protected contract passed twice at
183 assertions per run; adjacent EV-9P1 through EV-9P4 passed 1,389 assertions, and `/weed` reports
`4 obligations, 4 covered, 0 uncovered` with no slice divergence. `DET-E2E-168` is closed. `DET-E2E-167` remains
open because EV-9C, EV-11 and EV-9PI still own its downstream settlement fences. At this prerequisite checkpoint,
EV-9A became unblocked for regeneration from P5's inspected real frontier API without waiting for EV-9PI. The current
warning-bearing baseline is 94 ontology
diagnostics (89 information / 5 warnings) and 168 across all specs (135 information / 33 warnings), with zero errors
and zero process findings. The nine new informational diagnostics retain new public run/pass/attempt ledger
relationships for readback; they are not presented as clean checks or implementation coverage.

EV-9P4's public bridge is implemented and independently inspected: authorized
`get-producer-input-ledger` is a versioned composed read over existing durable evidence, not a new event or stored
ledger projection. For an accepted Concept contribution it resolves the exact tenant-scoped durable
`:ontology/concept-created` fact by contributed Concept ID rather than reading mutable current Concept state; later
Concept updates therefore cannot change the ledger payload or digest. Its exact four obligation IDs are unchanged. The ratified contract groups eligible entries
by kind plus canonical payload value, isolates every invalid Relationship occurrence, orders by Source pass then
accepted-Concept/Relationship/Candidate kind and immutable kind coordinate/UUID, and digests the exact
`producer-input-ledger-v1` canonical body. The current accepted implementation count is `84 obligations, 79 covered,
5 uncovered`; the remaining IDs belong to EV-9C, EV-11 and EV-9PI.
The ratified injected seam is `:ontology/producer-input-ledger-semantic-hash-fn`, a unary function from the exact
already-derived canonical payload String to a nonblank hash String, defaulting to `orc/canonical-content-hash`. It is
testability for the per-entry hash field only: a constant collision must not change kind-plus-payload grouping,
ordering, references, eligibility/reasons, upstream stored hashes, or durable facts. The whole-ledger digest is
independently recomputed from the exact collision-bearing body, including the changed entry hashes. Invalid shape/result is
`::anom/incorrect`; a thrown invocation is `::anom/unavailable`; neither adds an obligation or implementation coverage.

At its pre-implementation checkpoint, the EV-9P5 bridge was durably ratified without changing that ownership ledger
or diagnostic baseline. Its exact
eight IDs remain `entity-fields.ProducerInputFrontier`,
`entity-relationship.EvolverRun.producer_input_frontiers`,
`invariant.ProducerInputFrontierIsSettledAndImmutable`, and
`rule-failure.EvaluateCompetencyQuestion.14` through `.18`. The five failures mean, in order, complete structural
superset, exact v1 expansion, unique coordinates, canonical order and absence of the stable evaluation on the
first-write branch. Exact replay precedes that branch. The implementation remains aspirational: no production
frontier event/projection or protected EV-9P5 contract is claimed covered, so the count stays
`84 obligations, 71 covered, 13 uncovered` and DET-E2E-169 remains unchecked.
Failures `.14` through `.17` have one closed public surface: `::anom/incorrect` and exact stable message
`Producer catalog must be the complete canonical durable v1 snapshot`, with no predicate-specific code/message and
zero append-vector mutation. Their coverage remains obligation-specific through isolated one-policy-call fixtures
whose generic schema/kind/scope and earlier guards are valid, whose independent oracle proves exactly one false
semantic predicate, and whose mutations are respectively one missing required reachable coordinate, one collapsed
all-selected-Containers Extract coordinate with otherwise-complete references, one duplicated valid coordinate, and
complete unique rows changed only by reversal/swap. This clarification changes neither ownership nor counts.
The required `/weed` check classifies the absent frontier event/projection, full replay result,
settlement-coordinate sandwich, frontier-bound digests and kind-correct policy expansion as **aspirational design**.
It classifies Allium's abstraction over exact Grain event/tag/CAS mechanics as an **intentional gap** documented in
the ratified bridge. The subsequent accepted settlement-policy review found and corrected one **spec bug** before
propagation: two pre-policy blockers had been modeled as successful-catalog exclusions. The post-tend implementation
gap remains aspirational; no newly implemented behavior is claimed.
The accepted settlement-policy correction removes empty selection and missing governing revision from the successful
catalog exclusion enum and v1 branches without changing `.14`, `.15`, the exact eight P5 IDs, or plan size. Empty
selection remains an EV-7 refusal/settlement blocker; missing immutable P2 revision remains a P2/BeginExtract blocker.
Only absent eligible Concept/Relationship inputs and absent Candidate-axiom inputs can produce the settled-catalog
exclusions `no-attributed-inputs` and `no-durable-axiom-inputs` respectively.
The user then selected **B — trace-bounded frontier**. This tends behavior without adding obligations: public P4
`get-producer-input-ledger` remains current and unbounded, while P5 internally bounds settlement, occurrence rows and
the exact A/B/CAS coordinate through the evaluation trace's unique successful `:sheet/tree-tick-completed` UUIDv7
event ID. Trace-owned evidence is included by its owning terminal completion, structural evidence by its own event ID;
late reconciliation for a pre-cutoff trace causes drift, while genuinely post-cutoff work is excluded. The frontier
digest covers the resulting bounded groups but excludes the cutoff and all event IDs. Public projections strip event
IDs, so the internal path needs provenance-aware rows while sharing P4 canonicalization/grouping/hash logic. This is
still aspirational implementation and leaves the exact eight P5 IDs, `.14`/`.15`, 927/927 plan and
`84 obligations, 71 covered, 13 uncovered` unchanged. EV-9C should later reuse the evaluation-relative cutoff concept;
EV-11 remains a current-run, unbounded completion check.
The follow-up CAS audit found that the Ontology coordinate cannot see duplicate or changed ORC terminal completions.
P5 therefore also snapshots the ordered exact tenant-scoped evaluation terminal fingerprint—event IDs plus required
status/root status—as the initial successful singleton, and requires exact fingerprint equality in append CAS. A
protected post-policy/pre-CAS duplicate-completion race must conflict with zero mutation even when coordinate B is
unchanged. Historical P-9P2 used the unbounded public ledger and did not exercise the causal filter or terminal
fingerprint, so P-9P3 supplied the required `0 obligations` throwaway mechanism gate. Fresh `/inspect-orc`
independently accepted its post-cutoff exclusion without bounded-coordinate drift, pre-cutoff late-reconciliation
drift, cutoff-relative failure recovery, exact terminal-fingerprint CAS, replay/concurrent convergence, and UUIDv7
ordering parity on the genuinely available in-memory and SQLite v3 adapters; LMDB was not a v3 event store here and
PostgreSQL v3 was absent from the resolved classpath. Its verified untracked source was deleted after acceptance and
is not recoverable from Git. EV-9P5 is ready for scoped propagation, while its handoff remains JIT-only after an
independently accepted genuine RED. This gate does not change the exact eight P5 IDs, 927/927 plan, diagnostic
baseline, `84 obligations, 71 covered, 13 uncovered`, or unchecked DET-E2E-169.

EV-9P5 is now implemented and independently accepted. Commands SHA-256
`25573ade5b5593cf773bf316db4b80f95267627707419c61f65abbee6404527f` and re-ratified protected-contract SHA-256
`277cdda7daf2b4c21bb4d3cd4c4f115183d8bb11b423eb5a66f98b85fd6fbe4e` passed the updated aggregate twice at
`27 tests / 1,005 assertions`; the independent zero-role and post-cutoff-attempt regressions passed twice at `2/79`,
and EV-9P1 through EV-9P4 passed at `4/1,389`. Inspection verified exact 18-event coordinate membership, 21-event
initial/CAS sets, evaluation-only terminal fingerprint T, cutoff-bounded settlement, exact replay, one-winner CAS,
public Question/run projection rebuild, real LocalFileStore evidence and cache-version isolation. `/weed` reports
`8 obligations, 8 covered, 0 uncovered`. DET-E2E-169 is closed. The current EV-9P count is therefore
`84 obligations, 79 covered, 5 uncovered`; only EV-9C's two close guards, EV-11's two completion guards and EV-9PI's
compound invariant remain. The diagnostic baseline remains warning-bearing at ontology 94 (89 information / 5
warnings) and all specs 168 (135 information / 33 warnings), with zero errors and zero process findings. EV-9A's
pre-P5 fixture was stale (`9 tests / 288 assertions / 250 passed / 38 failed`) and established the need to regenerate
from the real frontier API rather than patch cascading assertions. A later rerun after fixture re-ratification remains
intentionally stale at `9/288`, `238 passed / 50 failed / 0 errors`, because those broad derivation fixtures still
omit canonical profiles; it is not counted as a production regression.

The later EV-9A regeneration exposed two stale positive P5 fixture assumptions. Derivation must author nonempty Source
profiles, and successful evaluation evidence must emit the exact run-owned Ontology coordinate. The test-only fixtures
were re-ratified without changing P5 assertions or semantics. Current P5 protected/composed/post-cutoff/
settlement-topology/role-map/wrong-role hashes are
`18414acc037e975cfff69980542406e6cb2d57966990a4f1d544fd2ea6083bd0`,
`1124f1495ab1cbb166bd429fcf80ead78f2febb8909f85e0f897008006dac2da`,
`2d0afef0df2ecca17e86417de2e3dc681f306845beba27e9b81e1004bb5272c8`,
`90c776af6b4f32df088437232388b4e8ccf6a9a2d309ece6580c7faa70cd5811`,
`69905af607f90c801df7d956e14fd5220b30c37acdf150960dd4e34ce1c0ff73`, and
`4f5d0cb0b36de83c00d9e2ac76263a539ac31e7d70b6029c7ccfab04b1544794`. The combined P5 surface remains GREEN twice
at `29 tests / 1,084 assertions`; its eight obligations and DET-E2E-169 remain closed.

The EV-9A evaluation tends then removed four redundant preconditions. Allium failure IDs are positional, so P5's
unchanged five catalog/first-write guards moved from `.14-.18` to `.10-.14`; the protected
obligation map and current P5 issue use those regenerated IDs without changing any assertion or behavior.

At the pre-exact-recipe checkpoint, EV-9A regeneration was complete through independently accepted public tracers.
Twenty-five tracer slices covered all 38 of its obligations. The accepted surface passed at `23 tests / 714 assertions`: the historical
surface plus replay-command identity, Scope-exact relationship assertions, the admission-vs-budget exclusion tracer,
and the two-run lossless Scope-kind comparability tracer. It includes
fresh and persisted-cache witnesses for `CompetencyQuestionEvaluation.input_frontier`. The Question-evidence read
model is version 3 so a fully-watermarked version-2 projection cannot mask the canonical field; a real LMDB probe
proved v2/v3 key separation, durable refolding, canonical/legacy/catalog equality, and read-only recovery. P5 remains
green twice at `29/1,084`, P1–P4 at `4/1,389`, `/weed` reports
`38 obligations, 38 covered, 0 uncovered`, and DET-E2E-170 remained open. The later exact-recipe delta reopens
`rule-success.EvaluateCompetencyQuestion`; the required semantic-recipe fields also reopen
`entity-fields.CompetencyQuestionProducer`. At that reopened checkpoint, EV-9A accounting was `38 / 36 / 2`;
DET-E2E-195 tracked both the
field shape and completion-before-future-catalog proof. The five-obligation reduction is an
independently inspected spec correction: atomic intake and recovered failure are already part of the settled-frontier
predicate, while canonical frontier order and digest agreement are imposed by server-side frontier construction; none
can be separately falsified through the public boundary. Replay absence selects the complementary first-write rule and
is not a replay-specific public rejection. The downstream accepted catalog-policy guard was positionally
renumbered from `.12` to `.8`;
its assertions are unchanged. The Evaluation→Producer tracer was
GREEN on first propagation because the exact event/reducer/query relationship already existed; independent
`/inspect-orc` proved it non-vacuous with a pinned four-kind set and a two-Evaluation no-alias probe, so no
implementation handoff or production change was warranted.
The next current `.9` exclusion-validity tracer was likewise GREEN twice at `1/19`. Through the authorized public
evaluation command and real Grain projections, its injected policy adds one extra non-v1 field to one of two real
reasoned missing-input exclusions while preserving valid scopes/reasons and the complete, exact, unique, canonically
ordered coordinate set. Production rejects with the stable catalog anomaly after one policy call and appends no
result facts. Independent `/inspect-orc` accepted exact `1 obligation, 1 covered, 0 uncovered`; the durable test SHA is
`b57fdfa4f21f7c49a765c3a0198797b2ceb637c9eb2bc2e2e1113741e3f78e88`. No prototype, handoff or production change
was warranted because the public behavior already existed.
Replay success is now independently covered by a distinct-command public tracer at current SHA-256
`b99b9ea71ff7617b9b7b020738db8dbe2ec33450c94d7598cc4a46db047a15ca`. Command A creates the accepted immutable
evaluation; command B reuses the exact run/Question/trace tuple under a different command identity. The proof requires
the whole result/projection/event snapshot and exact event bytes to remain unchanged, no B-tagged event of any type,
and zero ledger/policy capability calls. Fresh `/inspect-orc` first rejected command-ID reuse, then exposed and
minimized an async stage-completion harness race, then rejected an incomplete post-replay B-tag query; both repaired
seams passed focused `1/1`, warmed EV-9A `21/522`, and proportional P5 `8/319`. Exact mapping is
`1 obligation, 1 covered, 0 uncovered`; production was already correct, so no prototype, handoff or implementation
change was warranted.
The generated `rule-failure.ReplayCompetencyQuestionEvaluation.1` partition was independently found non-public: the
single public evaluation operation branches on the stable evaluation coordinate, with absence selecting legitimate
first-write Evaluate behavior and presence selecting read-only Replay behavior. `/tend` therefore moved `exists
existing` from a global rejection guard into Replay's conditional ensure. Replay success remains in the plan and is
covered by the distinct-command tracer; the redundant failure obligation is gone without production/test weakening.
The Scope-exact invariant then reused the accepted Evaluation-to-catalog public tracer only after fresh inspection
rejected its first coverage claim: it did not directly bind the Question and Evaluation run/Question coordinates.
Three non-vacuous assertions now tie every one of the exact four Producers to independent scenario, Question and
Evaluation coordinates while the existing oracle still covers all three scope kinds and durable pass, Container,
Model-revision and frontier inputs. The strengthened tracer SHA-256 is
`600ee4843b10b4bcc277bde69d084845d0708a438bc20f1e426ff9086ecfbac9`; focused `1/39` passed twice and the exact
EV-9A surface passed `21/525`. Independent `/inspect-orc` accepted `1 obligation, 1 covered, 0 uncovered`; production
was already correct, so no prototype or implementation handoff was warranted.
Policy pinning then exposed a second evidence-only gap. Existing catalog tracers proved first-write equality and the
replay tracer proved immutable bytes, but no accepted proof traversed the Evolver-run catalog relationship before and
after replay. The strengthened replay tracer now requires a nonblank run policy coordinate, nonempty run-level
catalog navigation, and equality for every catalog on both sides of a distinct-command replay. Independent inspection
verified that the coordinate crosses the v8 Evolver-run and v3 Question-evidence projections, the run writer authors
it once, no reducer mutates it, and the sole catalog writer copies it from the stored run. Focused `1/1` passed twice
and the exact EV-9A surface passed `21/525`; `/inspect-orc` accepted
`1 obligation, 1 covered, 0 uncovered`. No production change, prototype or implementation handoff was warranted.
The exclusion-admission invariant then required one new public comparison. Two otherwise identical missing-input
runs differ only in CQ-intervention availability: one has no enforced parent limit and the other has a positive limit
of three. Both produce the same two canonical semantic exclusion shapes and exact ownership chain, while independent
inspection confirmed their run-owned exclusion identities and input digests remain distinct. The catalog capability
input contains no budget, and the sole writer/reducer derives exclusions from the frozen admission frontier. The
strengthened relationship tracer SHA-256 is
`6ad12c56a80e36f3f6c3dfec45bbb90bef10c6a5215adbdd1150329f7fbc6a2d`; focused `1/47` passed twice and the exact
EV-9A surface passed `22/572`. `/inspect-orc` accepted `1 obligation, 1 covered, 0 uncovered`; no production change,
prototype or implementation handoff was warranted.
Exclusion-reason comparability then reused the accepted two-run budget tracer. Three added assertions preserve the
literal two-reason key set, exact `2 + 2` frequencies and both independently projected run IDs in every equality
group; the existing exact shapes remain the cardinality and kind/scope/reason oracle. The strengthened tracer SHA-256
is `f5197465607ce2238e7064ec3bf066b2c0986326831ccc2530ca143bdf5f71a4`; focused `2/72` passed twice and the exact
EV-9A surface passed `23/623`. Independent mutation probes rejected extra, missing, duplicate, unknown and swapped
reasons plus map/group collapse. `/inspect-orc` accepted `1 obligation, 1 covered, 0 uncovered`; no production change,
prototype or implementation handoff was warranted.
Scope-kind comparability then required explicit cross-instance evidence. The first two-run tracer exercised all three
named values but reduced Producers into a map keyed by kind; fresh inspection demonstrated that an extra same-kind row
collapsed to the same map. The repaired oracle asserts the literal ordered four-recipe `[producer-kind, scope-kind]`
relation at catalog, Evaluation, Question and Evolver-run projections before grouping, and retains a mutation witness
for the former false-green. The tracer SHA-256 is
`856a2db2099fbf2246b2b2553fefe6182017554643d17afbe5d44617ddbaee28`; focused `1/48` passed twice and the exact
EV-9A surface passed `23/620`. `/inspect-orc` accepted `1 obligation, 1 covered, 0 uncovered`; no production change,
prototype or implementation handoff was warranted.
Full Scope-value propagation then extended that same public tracer without changing production. The lossless ordered
rows now retain the complete `{kind, pass, container_names}` value across catalog, Evaluation, Question and Evolver-run
projections, rebuild each value independently, and preserve the correct cross-run distinction: graph-wide values are
equal while pass-owned values differ. Negative witnesses change kind, pass, container contents and container order.
The tracer SHA-256 is `a61aabb0337fe67bb3688b9bedb2912a32d10c022adee3cb7604ae2ca54b6dd8`; focused `2/98`
passed twice and the exact EV-9A surface passed `23/648`. Fresh mutation probes rejected reference-identity reuse,
nil-to-absent optional fields and vector-to-set collection loss with eight failures each. `/inspect-orc` accepted
`1 obligation, 1 covered, 0 uncovered`; no production change, prototype or implementation handoff was warranted.
Scope-field propagation then strengthened the accepted catalog tracer with the exact closed three-field surface:
`kind`, required-nullable `pass`, and ordered-vector `container_names`. The public run supplies all three scope kinds,
nil and UUID pass values, and empty/nonempty container vectors. Mutation witnesses reject extra or missing keys,
invalid kinds, wrong pass/collection/element types, and an empty Producer surface. The tracer SHA-256 is
`01e96b11d161cab22f3210e3f9707f089be74d4baa5d10f0d3fb0f3b8d888293`; focused `1/55` passed twice and the exact
EV-9A surface passed `23/664`. Fresh inspection confirmed Allium optionality is canonically represented at the closed
public event boundary by a required key carrying nil or UUID, and accepted `1 obligation, 1 covered, 0 uncovered`.
No production change, prototype or implementation handoff was warranted.
Evolver-run catalog propagation first produced a false green: two runs each owned only one catalog, so truncating the
run relationship to its first item still passed, and direct vector equality overclaimed ordering absent from the
Allium relationship. Fresh repair creates two real public-command evaluations and catalogs in one run. The accepted
oracle combines cardinality, unique catalog IDs and exact membership through run, Question and Evaluation navigation;
it accepts reversed order and rejects truncation, missing, extra, duplicate, foreign and wrong reverse-coordinate
mutations. The repaired tracer SHA-256 is
`ab93e159abe1e0d31ede959ffed0b37f604c8026673b601dadf039559a2b907a`; focused `1/92` passed twice and the exact
EV-9A surface passed `23/701`. Fresh `/inspect-orc` reproduced both the accepted reversal and rejected truncation,
then accepted `1 obligation, 1 covered, 0 uncovered`. No production change, prototype or implementation handoff was
warranted.
Evolver-run exclusion propagation then reused the two-run admission fixture, where each run owns exactly two real
public-command exclusions. The accepted unordered oracle combines cardinality, unique IDs and exact membership across
run, Question, Evaluation and catalog navigation, with all reverse coordinates and foreign-run isolation. It accepts
reversed order and rejects truncation, empty/missing, extra, duplicate, foreign, wrong-coordinate, set-collapse and
map-collapse mutations. The tracer SHA-256 is
`fbabb7670a0a6ea541c8569085d77faf28a76297e816ffaf9adaf31521e298e6`; focused `2/85` passed twice and the exact
EV-9A surface passed `23/714`. Fresh `/inspect-orc` accepted `1 obligation, 1 covered, 0 uncovered`, completing the
EV-9A obligation ledger. No production change, prototype or implementation handoff was warranted; DET-E2E-170 remains
open.
The Evaluation→Producer-exclusion tracer was likewise GREEN on first valid propagation. Its public fixture proves a
nonempty ordered pair of reasoned exclusions from a durably quarantined malformed Concept draft and absent durable
axioms. Independent overlap inspection confirmed those same direct assertions cover the catalog's exclusion
relationship and reverse catalog coordinates; no redundant test or production change was warranted.
The Evaluation→catalog tracer was also GREEN on first semantic execution and independently derived its four-Producer
recipe from public upstream facts. Independent overlap inspection confirmed those same direct assertions cover the
catalog's Producer relationship, including ordered nonempty membership and reverse catalog coordinates; no redundant
test, implementation handoff, or production change was warranted.
The catalog-field tracer independently recomputes its input/result digests and derives identity, policy, frontier,
and timestamps from public upstream state; adversarial order/reference/policy/self-hash mutations did not match.
The Producer-exclusion field tracer uses a normal named test-support fixture seam and proves exact nine-field rows,
deterministic IDs, and independently recomputed digests; an initial reflective private-helper version was rejected
and replaced before coverage was granted.
The Producer field tracer proves exact 14-field rows for all four ordered candidates, with identities and digests
derived independently from public upstream facts and no relationship overclaim.
The non-running-run tracer builds otherwise-valid terminal-success evaluation evidence, cancels through the public
run lifecycle, and proves the lifecycle guard rejects before policy or mutation; no implementation handoff was
warranted because the accepted public tracer was GREEN.

### Minting-revision implementation coverage

EV-1 implements the five obligations it currently owns for the direct Minting-revision
pointer seam. DET-E2E-150 drives the deterministic central-evolver path through
the public Grain command boundary and reads the Concept and Model-spec revision
projections back. It covers exact revision identity, same-Ontology and
same-Source validation, pointer immutability, pointer-free manual/legacy state,
and preservation of existing provenance while Evolution adds canonical lineage.

The historical evolutionary read-model path can still reconstruct pre-contract
`source_extracted` Concepts without a pointer. This is an intentional legacy
compatibility gap, not evidence that a new Evolution mint may omit its revision;
the canonical command path now rejects that omission. The whole-spec EV-14 audit
must preserve this distinction rather than infer historical provenance.

### Published-delegate snapshot fidelity

EV-4P repairs the existing ORC version contract that DET-E2E-151 exposed before EV-4 could complete.
DET-E2E-152 builds and publishes a parent delegate through public surfaces, reads the immutable
`:snapshot` back, executes exactly version 1, and proves the mapped child output and durable trace.
It covers four `orc-service.allium` obligations: `entity-fields.WorkflowVersion`,
`rule-success.PublishWorkflow`, `rule-success.StartWorkflowExecution`, and
`rule-success.DelegateToWorkflow`.

Independent inspection ran the generated contract twice at 1 test/6 assertions, the focused delegate,
control-flow, lifecycle, and version suites at 58 tests/422 assertions, and the complete `orc-service`
brick successfully with `-J-Djava.awt.headless=true`. The default macOS test JVM previously exited 134
inside the unrelated PDF renderer; the isolated PDF namespace and full brick passed headless, identifying
an AWT harness mode rather than a serializer regression. Polylith check reported only established warnings
205/207; Allium check/analyse remained at 166 diagnostics, zero errors, 28 warnings, 138 information
diagnostics, and zero process findings; process inspection found no repository JVM afterward.

The initial propagated test used `:definition`, while ORC's stable public version field is `:snapshot`;
the orchestrator corrected that translation before implementation continued. During inspection, the
orchestrator also strengthened the test to assert `:executed-version = 1`. That assertion was added after
implementation—a reported TDD-ordering misstep—but prevents a draft fallback from satisfying the contract.

This is narrow delegate coverage, not a claim that every supported node configuration round-trips through
published versions. The duplicated publish serializer still omits configuration used by other node kinds,
including `:repl-researcher`; EV-4Q tracks the required public round-trip inventory and repair before the
canonical CQ/research methodology depends on published advanced nodes.

### Current ORC-main reconciliation

UP-1 reconciles the audited ORC-main behavior with the ontology branch without
discarding SIO, recursive structured-output salvage, published-delegate fidelity,
or the requested-execution work in progress. The integrated surface adds provider
request controls, one shared execution deadline and retry budget, portable MCP
stdio and Streamable HTTP transports, canonical trace chronology, and structured
provider-failure evidence. Main retains DET-E2E-130–147; the ontology block is
numbered DET-E2E-148–153.

The twelve UP-1 obligations cover `ProviderFailureEvidence`,
`StructuredFailureKind`, the structured `NodeExecution` fields, every terminal
workflow outcome, cancellation, and delegate failure propagation. Focused tests
and the complete headless `orc-service` brick exercise those paths. Provider
tests use injected provider capabilities and MCP transport tests use local real
stdio/HTTP fixtures; this is not a live external-provider claim. DET-E2E-130
remains open for a final OpenRouter request-body proof. DET-E2E-153 is complete:
the requested-execution contract passed concurrent in-memory and SQLite starts,
durable retry-result parity, workflow/version/input/options/tenant attacks, and
explicit nonexistent-version rejection with zero root starts and zero effects.

Independent inspection also rejected two superficially green claims. The legacy
duplicate-completion reproduction cannot prove exactly-once effects because its
test function is not resolvable under `run-tests`, and a code-leaf retry test
could not expose missing durable LLM usage or provider evidence. Neither is
counted as contract proof.

The same inspection found and repaired three concrete code divergences before
accepting the baseline. Provider evidence now applies a strict canonical usage
allowlist rather than copying arbitrary provider metadata. Requested-execution
input identity now hashes a tagged canonical value representation, so unordered
maps and sets converge while nested keyword/string keys, records/plain maps,
and map entries/vectors remain behaviorally distinct. Live completion and
durable recovery now share one event-backed result assembler for exact usage,
structured failure evidence, cancellation, timeout, canonical trace order, and
the `:return-references?` projection policy. These repairs were added through
public RED/GREEN tracers and reverified by the complete headless ORC brick.

Post-UP-1 EV-4R propagation adds adversarial public tests for reuse across a
different workflow, exact version, behavior-affecting options, and tenant. Each
was already green after the repairs, and each asserts one accepted effect, one
root start, loud rejection, and unchanged durable recovery. This is evidence
that the implementation already covers those seams. Independent inspection then
closed DET-E2E-153, including explicit nonexistent-version rejection before root
creation or effects.

### Current SIO structured-output contract

SIO-1 selects exact commit `0e5e635113dbd4b833b82effa92969f096f3de7c` and claims the
`StructuredPrediction.predict` and `StructuredPrediction.predict_stream`
signatures. DET-E2E-154 covers truthful union prompt rendering, collection
cardinality repair across marker/stream/function-call transports, strict nested
validation, reference-sibling descriptions, and the public missing-required-
scalar boundary. Inspection caught a completion-only response being synthesized
as an empty required string; blocking and streaming now share marker-presence
validation while preserving nonempty unmarked prose and explicitly authored
empty strings. Both obligations are covered. The LLM spec remains at one accepted
warning and zero findings. Real provider behavior is intentionally deferred to
EV-15 and is not inferred from injected deterministic provider fixtures.

### Canonical Evolution start and trace link

EV-4 covers its 21 ontology obligations through the authorized `run-evolution!`
surface, real Grain commands/events/read models, and the inspected ORC requested-
execution seam. DET-E2E-151 proves a prebuilt published delegate across native
whole-root re-ticks, stable run/trace identity, hard-failure preservation, and
domain/execution projection separation. P-3 inspection then forced simultaneous
callers and stale projection guards. The initial implementation duplicated Source
passes; later inspection found the same projection-read/append race in immutable
trace-link and completed-stage facts. Run creation plus its Source-pass batch,
run-to-trace linking, and run/stage completion now each use deterministic identity
tags with tenant-scoped Grain CAS. A CAS loser joins the first accepted run and
uses its persisted request fields; local promises and locks are not correctness.
The complete headless ontology brick and the focused EV-4/EV-4R matrix are green.
The event-store-backed read model is folded on public read; its bounded convergence
wait is defensive infrastructure behavior, not a substitute for the durable CAS.

## Survey evidence ownership

`ontology.allium` assigns representative sample rows to `SourceProfile` and
requires those rows to come from that profile's registered source. Survey's
model-authored draft therefore contains only semantic characterization; a
deterministic source-capability step attaches normalized sample rows before the
public profile crosses the delegate boundary. DET-E2E-149 verifies the same
profile through the child and parent execution projections. The existing ORC
leaf-output invariant also governs repl-researcher writes; DET-E2E-148 verifies
that invalid terminal writes are rejected durably before downstream execution.

## Provider output normalization and rejection evidence

The ORC service now schema-decodes provider-originated JSON values before its
authoritative blackboard validation. Schema-equivalent JSON numeric forms are
canonicalized without treating numeric strings as numbers. Keyword-valued enum
choices are presented to providers in canonical JSON spelling without EDN's
leading colon, and canonical strings decode to their declared keywords;
colon-prefixed strings remain invalid. Invalid outputs do not become execution
values; they are retained as trace-only rejected-value events under the
configured inline or file-store placement policy and rehydrate through exact
node trace detail. DET-E2E-124 verifies the successful and rejected paths through
the public workflow boundary.

The provider's default internal retry also covers decoded structured outputs
that fail their declared schemas. DET-E2E-125 verifies invalid-to-valid recovery
and invalid-to-invalid exhaustion, including exact call count, final-only
rejection evidence, and usage accumulated across both attempts.

## Blackboard schema specificity

The ORC service now rejects semantically unconstrained blackboard schemas at
every nesting depth. This includes `:any`, `:some`, standalone or fieldless
maps, and collections without specific item/value schemas. DSL construction,
direct declaration and schema-update commands, version/stash restoration,
generated RLM trees, and MCP workflow conversion use the same constraint or
produce equally actionable feedback. DET-E2E-126 and DET-E2E-127 verify atomic rejection, exact key/schema
paths, the specificity nudge, and acceptance of explicit structured schemas.

Workflow definition identity includes the effective recursively resolved
blackboard schemas, rather than only their symbolic registry references. A
successful build captures those schemas in its persisted authoring state, so a
referenced schema change rebuilds the same sheet while unrelated registry
changes remain a no-op. DET-E2E-128 tracks the complete public-boundary
verification through a rebuilt workflow execution and its persisted blackboard
projection.

## Custom ontology lifecycle alignment

The ontology domain now specifies an empty custom-ontology lifecycle, typed
concept provenance and updates, explicit concept/edge uniqueness, supported
relationship predicates, tenant-scoped lifecycle reads, and interoperability
between manual and evolutionary graph mutations. Deterministic end-to-end
obligations DET-E2E-121 and DET-E2E-122 are verified through the public command
path, including retry semantics, tenant collision handling, graph validation,
and projection replay. DET-E2E-123 exercises a registered deterministic
N-Triples source through the public evolution boundary, including manual URI
canonicalization, extracted provenance, unified graph relationships, and
projection replay.

## Published node-configuration fidelity

EV-4Q covers five `orc-service.allium` obligations: `NodeConfiguration`,
`WorkflowVersion`, `PublishWorkflow`, `StartWorkflowExecution`, and
`ReplResearcherEmitsTree`. DET-E2E-155 and its adversarial inspection contracts
exercise public draft authoring, immutable publication/readback, exact-version
execution, EDN export/import, generated DSL, and durable trace/projection
readback for leaves, conditions, parallel, map-each, delegates, composites, and
recursive researchers.

The concrete inventory includes explicit false/zero/empty presence semantics,
workflow judge declarations and node attachments, immutable judge-version
resolution, tools, options, context, retry, RLM/browser/MCP configuration, and
the stable string-FQN gated tool-caller builder. Process-local closures are not
serialized. A strict exact-v1 recursive proof mutates the live draft, then shows
that v1 still emits and executes a Phase-2 child tree and returns to Phase 1.
Provider calls are deterministic injected seams; EV-15 owns real-provider and
five-source evidence.

Independent inspection reported 5 obligations covered and none uncovered. At that inspection checkpoint, the fresh
headless ORC-service brick and evaluation brick were green, and `allium check`/`allium analyse` reported 171
diagnostics (31 warnings, 140 information, zero errors, zero process findings). That was a warning-bearing checkpoint,
not a clean diagnostic run; the current baseline is recorded above.

## Durable Keying-proposal coverage

EV-2 covers `value-equality.KeyingProposal`, `entity-fields.KeyingProposal`, and
`rule-success.RecordKeyingProposal`. DET-E2E-156 records a complete explicit proposal through the authorized public
Grain command, validates the emitted event, and reads the producer-owned Source-pass projection back. Set-valued
keying fields preserve structural equality independent of declaration order, and sibling passes remain unchanged.

Independent inspection attacks missing tenant scope, cross-tenant and unknown Source-pass identities, bare
mismatch-shaped payloads, missing justification, empty key fields, and unknown proposal keys. These requests append
no proposal fact. The public tenantless path initially returned not-found after reaching projection lookup; the
boundary now fails authorization before that read. At that inspection checkpoint the complete ontology brick was
green, and Allium check/analyse reported 171 diagnostics (31 warnings, 140 information), zero errors, and zero process
findings. The current baseline is recorded above.

This is durable proposal-fact coverage, not a claim that the current Model behavior already emits proposals. No
unambiguous Model producer exists yet, and the distinct vocabulary-growth `entity-type-proposal` is not reused or
fuzzy-interpreted as a Keying proposal. Later composition and live-proof slices own that producer wiring.

DET-E2E-238 independently accepts only `rule-failure.FailRunOnMissingMandatoryStage.2`. Its authorized public
one-Concept journey projects a reconciled `1 / 1` SourcePass, no Reviews or confirmed Fragmentation, and an exactly
empty mandatory-minus-completed set. The run-only exit dispatch and registered classifier persist separate singleton
transactions whose raw Terminal and Run projection agree on `complete / goal-satisfied` with nil Failed stage and no
`mandatory-stage-failed` fact. Inspection passes DET238 twice at `1 / 29` and the restored DET234 plus DET235–238
surface at `11 / 301`. A narrow false-positive mutation produces exactly three DET238-only failures while prior
accepted behavior remains green, then restores commands byte-exactly to
`907a9a22fa1ecb1cb6f168dd2c35c6128e1ebe9ba1df2c19cce7d0fd9f5f9e6b`; tracer SHA-256 is
`07f8bee8bdb67acd5fc0acedc5a4867b7b7a4cf57c2ae50c1a24078025b53e5e`. `/weed` classifies the obligation aligned.
EV-5B is **29 obligations, 9 covered, 20 uncovered**. No duplicate success, mock, stub, TODO, skeleton, private
production call, bare append, or forbidden EV9A receives credit. DET-E2E-239 next targets only
`rule-failure.FailRunOnMissingMandatoryStage.3`, with confirmed Fragmentation required to defeat the simultaneous
missing-stage cause.

DET-E2E-239 independently accepts only `rule-failure.FailRunOnMissingMandatoryStage.3`; DET-E2E-240 is its
no-additional-credit concurrency safeguard. DET239 passes at `1 / 24`, DET240 passes twice at `2 / 28`, and the
restored DET235–240 surface passes at `7 / 162`. Both authorized writers serialize through a PostgreSQL-compatible,
run-tagged v3 CAS frontier containing Fragmentation and Terminal facts. The Terminal snapshot and retry compare
only confirmed finding IDs, while raw history and the public Run projection agree on the winner. Removing the
Terminal writer's Fragmentation CAS input yields exactly `25 pass / 3 fail` and a stale
`mandatory-stage-failed` Terminal, then commands restore byte-exactly to
`3ff13a988c8279d6d5e118c587e5869ab3d562bfd3e9c9603ba0141e04a52d00`. `/weed` classifies the covered precedence
rule aligned and separately identifies a spec bug: `RecordFragmentationFinding` lacks the implementation's
running-Run precondition. The orchestrator owns that `/tend`; no `.allium` file was changed during inspection.
EV-5B is **29 obligations, 10 covered, 19 uncovered**. No mock, stub, TODO, skeleton, bare append, forbidden EV9A,
or duplicate DET240 obligation credit is claimed.
