# Deterministic End-to-End Workflow Test Checklist

This file tracks the deterministic end-to-end workflow tests proposed by the
documentation audit. These tests exercise real ORC workflow construction,
execution, event processing, projections, and public queries without asserting
LLM response quality.

- [x] DURABLE-WORKFLOW-VALUES. Submit a non-durable nested code output through a workflow, verify failure with no canonical write, and read its type and reason through node trace detail. Check that a direct draft write cannot replace a durable value with a non-durable object.

Status convention:

- `[ ]` not implemented or not yet verified end to end
- `[x]` implemented and verified end to end

Do not mark a candidate complete solely because unit or component tests cover
some of its behavior. Completion requires an integration-shaped workflow test
that verifies the stated observable results.

## Provider failure evidence and scoped model alternatives

- [x] **DET-E2E-322 — Safe typed ordinary transport failure.** Through the real HTTP client, SIO, public ORC execution and Grain events, return a controlled non-JSON502. Verify recognized type/status survive command validation, node completion and trace readback, while a fictional credential marker and raw cause do not escape through the public failure. Preserve the valid strict-output control. Independent focused verification:11 tests/158 assertions, zero failures/errors; three local HTTP requests, zero paid calls. Source: `ai.obney.orc.orc-service.ordinary-transport-failure-e2e-test` and `ai.obney.orc.llm.transport-failure-evidence-test`. Native status has its separate DET324 proof; chat streaming is outside this proof.
- [x] **DET-E2E-323 — Bounded same-task model alternative (scoped consumer example).** Independent verification:1 test/108 assertions, zero failures/errors; seven loopback requests, zero paid calls. Two concurrent roots reuse one delegated task: only its owned502 admits the alternative; the healthy root's valid false answer remains successful, and each completed fixture tool runs once. Exact quota429, authentication401, schema-validation failure and family call-budget exhaustion prevent an alternative request. Unknown, contradictory, wrong-owner and mapped-context mismatches are local predicate controls, not separate HTTP scenarios. Candidate inputs, contract and options remain unchanged except model. DET323 observes frozen deadlines; the separate DET325 proof covers exact parent-cap propagation and actual expiry. DET324 covers native status, and DET326 covers actual rate-limit429. Chat streaming, arbitrary model compatibility and consumer policy migration remain outside these proofs. Source: `ai.obney.orc.orc-service.scoped-model-alternative-e2e-test`. This is an example policy, not a global fallback policy.

## P0 — Core execution contract

- [x] **DET-E2E-001 — Sequence success.** Three code nodes append markers. Verify left-to-right output, execution-event order, success status, and all three node traces.
- [x] **DET-E2E-002 — Sequence fail-fast.** The middle node throws. Verify the third node never runs, the tick fails, prior writes remain traceable, and the failure identifies the middle node.
- [x] **DET-E2E-003 — Fallback first-child success.** Verify later branches never execute and only the selected branch's writes reach the result.
- [x] **DET-E2E-004 — Fallback recovery.** The first two branches fail and the third succeeds. Verify failures are traced, the third output wins, and the composite succeeds.
- [x] **DET-E2E-005 — Fallback exhaustion.** Every branch fails. Verify the composite and tick fail, every child was attempted once, and no undeclared output escapes.
- [x] **DET-E2E-006 — Condition true branch.** Verify a successful condition allows its guarded sequence to execute.
- [x] **DET-E2E-007 — Condition false with fallback.** Verify a false condition selects the alternative branch rather than becoming an erroneous tick failure.
- [x] **DET-E2E-008 — Condition operator matrix.** Verify equality, comparison, membership, presence, and boolean operators against boundary inputs.
- [x] **DET-E2E-009 — Parallel `:all` success.** Verify all outputs, overlapping execution intervals, and one trace per child.
- [x] **DET-E2E-010 — Parallel `:any` success.** One child succeeds while siblings fail. Verify policy status, complete child tracing, and the surviving output.
- [x] **DET-E2E-011 — Parallel majority.** Exercise odd- and even-sized child sets and verify exact success/failure thresholds.
- [x] **DET-E2E-012 — Parallel write conflict (characterization).** Two equal-version branches write the same key. Current behavior consistently selects the first sibling regardless of completion order. Concern: documentation says the highest version wins but does not specify the equal-version tie-break contract; do not treat first-sibling precedence as intentional until the product contract is decided.
- [x] **DET-E2E-013 — Map-each sequential.** Verify ordered transformation, output cardinality, and unique iteration trace identities at concurrency one.
- [x] **DET-E2E-014 — Map-each bounded parallel.** Verify input-aligned output order and that observed active workers never exceed the configured limit.
- [x] **DET-E2E-015 — Nested composites.** Execute sequence → parallel → map-each → fallback and verify the final value, complete node tree, parent instance IDs, and no missing executions.
- [x] **DET-E2E-016 — Delegate success.** Verify isolated child blackboard, selected reads/writes, parent/child trace lineage, and result transfer. Reverified by DET-E2E-177/178: the child inspects its mapped and optional-unmapped inputs, undeclared child output cannot overwrite the parent, and the two-trace lineage is asserted.
- [ ] **DET-E2E-017 — Delegate child failure.** Verify delegate and parent failure, uncorrupted parent state, and queryable child failure. Reopened by the 2026-08-25 audit: the current test does not assert the delegate node's own terminal trace.
- [ ] **DET-E2E-018 — Delegate timeout.** Verify timeout status, bounded elapsed time, no late parent writes, and child trace termination. Reopened by the 2026-08-25 audit: child termination is not asserted and the related timeout/lineage suite is currently red.
- [ ] **DET-E2E-019 — Nested delegates.** Execute parent → child → grandchild and verify trace lineage, one trace family, and final value propagation. Reopened by the 2026-08-25 audit: family size is asserted, but the exact immediate-parent chain is not.
- [ ] **DET-E2E-020 — Parallel delegates.** Verify concurrent child execution, blackboard isolation, no cross-child values, and distinct child ticks under one correlation ID. Reopened by the 2026-08-25 audit: distinct traces and outputs do not prove overlap or isolation.
- [ ] **DET-E2E-170 — Durable delegate child identity.** A delegate whose child remains Running across 100 parent re-ticks, duplicate delivery, and processor recovery creates exactly one child tick; the parent receives its terminal outputs, cancellation and timeout remain consistent, nested lineage is queryable, and executor/thread growth stays bounded. This obligation was formerly misnumbered DET-E2E-108 and remains open because its combined predictions are not all exercised by one integration-shaped test.

## P0 — Failure, partial-result, and retry semantics

- [x] **DET-E2E-021 — Map-each partial result.** Fail selected primitive-leaf iterations. Verify `:partial`, compact ordered successes, and failed-item identity in events/traces.
- [x] **DET-E2E-022 — Map-each all items fail.** Verify aggregate status, empty-result behavior, and one failure trace per input.
- [x] **DET-E2E-023 — Partial result feeding downstream.** Verify downstream aggregation handles partial status explicitly and cannot silently present compacted results as complete.
- [x] **DET-E2E-024 — Map-each iteration isolation.** Verify each iteration's result and trace contain only that item's values despite shared key names.
- [x] **DET-E2E-025 — Composite map-each leaf guard.** Composite descendant writes are collected safely, including the code leaf's `:processed?` value for every successful item.
- [x] **DET-E2E-026 — Code-node retry succeeds.** Fail once then succeed. Verify attempt count, retry path, one final output, and trace/event representation.
- [x] **DET-E2E-027 — Retry exhaustion.** Verify the exact maximum attempt count and one terminal failure without duplicate completion events.
- [x] **DET-E2E-028 — Per-node timeout.** Verify timeout status, bounded duration, and absence of output.
- [x] **DET-E2E-029 — Tick timeout.** Runtime returns the trace identity, cancels the durable tick, and persists queryable timeout evidence before returning. Live timeout and durable terminal reconstruction share the canonical no-`:outputs` response shape.
- [x] **DET-E2E-030 — Node timeout versus tick timeout.** Verify the smaller applicable budget controls termination.
- [x] **DET-E2E-031 — Cancellation during map-each.** Verify no new iterations start, active work settles, and no completion arrives after cancellation.
- [x] **DET-E2E-032 — Duplicate completion defense.** Duplicate child delivery does not rerun the leaf or emit a second parent completion.
- [x] **DET-E2E-033 — Nil output failure.** A nil declared code output fails the node and prevents downstream execution.
- [x] **DET-E2E-034 — Partial nil output.** Any nil declared write rejects the complete write and identifies the missing key.
- [x] **DET-E2E-035 — Exception sanitization.** Verify stable serializable public errors without implementation leakage.
- [x] **DET-E2E-110 — Terminal cancellation fence.** Release an in-flight leaf after cancellation and verify that it emits no value or node/tree completion after the cancellation event.
- [x] **DET-E2E-131 — Composed AI retries respect execution budgets.** Verify
  provider retries nested inside node retries count every provider invocation,
  bound each provider request by the execution time remaining, and do not start
  another request or retry backoff after the authoritative deadline expires.
- [x] **DET-E2E-132 — Tick timeout preserves partial node history.** Time out a
  deterministic provider-backed workflow after routing nodes complete and an AI
  leaf starts. Verify the stored timeout trace retains completed nodes, marks the
  unfinished leaf timed out, and exposes provider/node attempt and budget state.
- [x] **DET-E2E-146 — Timeout trace chronology, canonical timestamps, and replay.**
  Time out a deterministic workflow after durable node starts exist. Verify the
  execution trace preserves its durable start, records cancellation separately,
  and reports a duration consistent with those instants; unfinished node traces
  use the terminal (timeout) instant as completion. Mix equivalent UTC and offset timestamp
  spellings across success, failure, and timeout trace events, then verify
  chronological ordering before limit, `:since`, `:status :timeout`, direct
  trace-ID retrieval, projection replay, and the same contract through the
  SQLite-backed event-store/projection boundary.

## P1 — Workflow lifecycle and versioning

- [x] **DET-E2E-036 — Deterministic workflow identity.** Build the same named definition twice and verify identical sheet ID, no duplicate graph, and no additional effective events.
- [x] **DET-E2E-037 — Conflicting same-name definition.** Rebuild a name with changed behavior and verify the documented conflict/version behavior rather than silent mutation.
- [x] **DET-E2E-038 — Atomic build failure.** Invalid graph-wide references are rejected before the first event-sourced mutation, leaving no partial sheet.
- [x] **DET-E2E-039 — Concurrent identical builds.** Verify one identity, one coherent graph, and no duplicated children.
- [x] **DET-E2E-040 — Publish and execute version 1.** The pinned result and durable trace both identify executed version 1.
- [x] **DET-E2E-041 — Draft diverges from published version.** Draft and pinned-v1 behavior remain isolated and the pinned result identifies version 1.
- [x] **DET-E2E-042 — Publish version 2.** Versions increase monotonically, remain independently executable, and are identified in results and traces.
- [x] **DET-E2E-043 — Version diff.** Changed node function/retry configuration plus node and blackboard additions, removals, and schema modification are all reported between real published snapshots.
- [x] **DET-E2E-044 — Export/import round trip.** Equivalent graph, schemas, executors, configuration, and execution output are verified after import into clean infrastructure.
- [x] **DET-E2E-045 — DSL round trip.** DSL → event-sourced model → canonical DSL remains semantically equivalent with stable identity and deterministic node placement.
- [x] **DET-E2E-046 — Batch execution.** Real batch command returns input-aligned mixed results, independent durable trace IDs, and isolated sibling success around a deliberate failure.
- [x] **DET-E2E-047 — Batch pinned version.** Every item executes and reports v1 after v2 is published, matching durable trace metadata.

## P1 — Blackboard, schemas, and value storage

- [x] **DET-E2E-048 — Input schema rejection.** Invalid runtime inputs are rejected before tick seeds or execution events are persisted.
- [x] **DET-E2E-049 — Output schema rejection.** Invalid runtime outputs fail before canonical writes or downstream execution.
- [x] **DET-E2E-050 — Versioned blackboard writes.** Successive projected values have monotonic versions, separate executions observe the correct value, and each leaf's durable `:read-sources` resolves to the exact write it consumed.
- [x] **DET-E2E-051 — Undeclared read.** Workflow construction deterministically rejects the graph before execution and names the exact unknown key in `:reads`.
- [x] **DET-E2E-052 — Undeclared write.** Extra keys returned by a real code executor are filtered from public output, declared blackboard structure, and canonical write events.
- [x] **DET-E2E-053 — Structured nested values.** Typed vectors, nested maps, an absent optional field, and map-of values pass exactly through code, bounded map-each, and delegate nodes.
- [x] **DET-E2E-054 — File-store canonical values.** Every tick seed and code output is stored as a resolvable integrity descriptor without inline event bytes, and public hydration remains transparent.
- [x] **DET-E2E-055 — Tampered value reference.** Replacing stored bytes after successful execution makes resolution fail on descriptor size/hash integrity rather than returning corrupted data.
- [x] **DET-E2E-056 — Transitive reference resolution.** A large structured value crosses parent → middle → child using external storage and lightweight references without leaking descriptors through public output.
- [x] **DET-E2E-057 — Concurrent value isolation.** Ten synchronized executions preserve exact input/output alignment and produce ten distinct externally stored output references whose resolved value set matches exactly.
- [x] **DET-E2E-058 — Inline versus file-store equivalence.** Clean inline and file-store contexts produce identical public status/output and normalized durable trace semantics; only storage placement differs.
- [x] **DET-E2E-124 — Provider output normalization and rejection evidence.** A model-backed leaf presents keyword enum choices using canonical JSON spellings, decodes schema-equivalent JSON keyword and numeric representations before canonical blackboard validation, rejects noncanonical enum spellings and numeric strings without writing them, and exposes the exact rejected value through node trace detail under both inline and referenced value storage.
- [x] **DET-E2E-125 — Provider schema failure consumes the default retry.** A first schema-invalid structured response followed by a valid response succeeds after exactly two provider calls, while two invalid responses exhaust the default retry, persist only the final rejected output, and account for both attempts' usage.
- [x] **DET-E2E-126 — Unconstrained blackboard schemas are rejected atomically.** Workflow construction rejects top-level and nested `:any` schemas before authoring state changes, identifies every offending blackboard key, and directs the consumer to use the most specific schema that expresses the value's intent.
- [x] **DET-E2E-127 — Structurally unconstrained blackboard schemas are rejected.** Workflow construction and direct commands recursively reject `:some`, standalone or fieldless maps, and collections with missing or unconstrained item/value schemas; feedback identifies each key and exact schema path while fully specified structured schemas remain valid.
- [x] **DET-E2E-128 — Referenced blackboard schemas participate in workflow identity.** Building a workflow captures its recursively resolved blackboard schemas; changing a direct or transitive registry dependency rebuilds the same sheet with the new schema, an unrelated registry change remains a zero-event no-op, and execution validates against the captured schema.
- [x] **DET-E2E-129 — ORC-owned LLM provider boundary.** A model-backed leaf executes through `:llm-provider`, preserves structured outputs and model-call evidence through the public result and trace projection, and the removed `:dscloj-provider` key cannot select the provider value supplied under that key.
- [ ] **DET-E2E-130 — Provider request controls survive the LLM boundary.** An
  OpenRouter-backed node configured with `:reasoning-effort :none` and
  `:max-tokens 512` preserves both controls through the persisted node, ORC LLM
  request, litellm router, and final OpenRouter HTTP request body; unsupported
  accepted controls fail explicitly instead of disappearing.
- [x] **DET-E2E-147 — Structured provider failure evidence.** Execute
  provider-backed structured leaves through the public workflow boundary for a
  valid forced tool call, missing forced tool call, malformed arguments,
  schema-invalid arguments, empty response, and token-truncated response.
  Verify stable failure kinds, sanitized durable response evidence, usage and
  finish-reason retention without response text, projection read-back, and
  unchanged successful structured output.
- [x] **DET-E2E-148 — Optional flattened structured outputs.** Execute a
  provider-backed leaf whose structured write contains one required discriminator
  and mutually exclusive optional fields. Verify marker and function-call
  responses that return only the applicable variant, provider required-field
  generation, omission-preserving reassembly, authoritative schema validation,
  public result, and durable projection read-back; a missing required field and
  a present invalid optional field must fail.
- [x] **DET-E2E-149 — Optional flattened null normalization.** Execute a
  provider-backed leaf whose structured write contains required, optional,
  nullable, and multiple independently flattened map fields. Verify an optional
  null is canonicalized to absence, non-null optional values and nullable nulls
  are retained, required nulls are not silently removed, final blackboard
  validation succeeds for the canonical optional-null response, and the durable
  projection contains the same canonical value under each original key.
- [x] **DET-E2E-150 — Nested provider keyword-enum normalization.** Execute
  model-backed leaves whose provider responses contain canonical JSON strings
  for keyword enums nested through maps, vectors, unions, intersections, and
  keyword-dispatched variants. Verify string enums remain strings,
  noncanonical spellings fail with the original provider value in trace detail,
  marker and function-calling transports agree, and projected blackboard values
  contain canonical nested keywords.
- [ ] **DET-E2E-296 — Optional-means-nullable holds at every depth through the
  workflow boundary.** Execute provider-backed leaves (blocking and streaming)
  whose structured outputs declare optional entries nested inside a map, a
  vector item, and a `:multi` branch, alongside required siblings at the same
  depths. Verify the provider-facing tool schema and marker prompt offer every
  optional field/entry — at any depth — as nullable while required
  fields/entries are unchanged; a null the provider returns for an optional
  field/entry at any depth normalizes to absence before validation for both
  transports; a null for a required output or required nested entry still
  fails; and a field already declared `[:maybe ...]` keeps its returned null;
  through the public workflow boundary, durable node trace, and projection
  read-back. Supersedes DET-E2E-149's top-level-only, post-validation
  normalization with the `@invariant OptionalOutputPresence` rule
  (specs/llm.allium). Component-boundary coverage for the same rule (stubbed
  provider, no workflow) landed in
  `components/llm/test/ai/obney/orc/llm/core_test.clj`
  (`ai.obney.orc.llm.core-test`, the `OptionalOutputPresence` test group); this
  item is open because narrower component coverage does not establish the
  end-to-end workflow-level contract this checklist requires.
- [x] **DET-E2E-297 — A model-backed condition preserves its answer and shares
  leaf execution policy.** Through the public DSL, build and execute, with only
  the provider seam injected (honouring its bare/metadata return shapes): a
  valid true succeeds and runs the guarded action; a valid false fails with
  `:condition-answer false` and no failure kind; a missing or non-boolean
  answer fails with a structured failure kind and no answer; the per-node model
  reaches the provider; the default provider retry applies; condition
  invocations consume the shared LLM-call budget; no invocation begins after the
  execution deadline; the completion event and `node-trace-detail` record the
  read values, answer, resolved model and usage; an exhausted provider failure
  records its failure kind. Contract `ModelBackedCondition`
  (specs/orc-service.allium). Verified by
  `model_backed_condition_test.clj` (10 tests); the budget and deadline tests
  were proven non-vacuous by breaking the policy wiring and watching them fail.
- [x] **DET-E2E-298 — REAL-LLM model-backed condition.** Under the
  `ORC_OPENROUTER_E2E_TESTS` gate with the pinned OpenRouter model: a true claim
  succeeds with a durable true answer, model and usage; a false claim fails as a
  semantic negative with no failure kind; an unknown model id fails with a
  structured failure kind and no recorded answer. Verified by
  `real_llm_model_condition_e2e_test.clj`.
- [x] **DET-E2E-299 — Native decision models through the ordinary prediction call.** A
  provider registered with `:protocol :decision` answers `llm/predict` and `predict-stream-v2`
  through the decision protocol (never a conversational completion): boolean outputs are asked
  as noul and enum outputs as choice with every option's description; non-finite outputs are
  refused before invocation; malformed answers (unknown option, wrong primitive, bad or
  non-argmax distribution, inconsistent confidence, NaN/out-of-range/0.5 noul) fail as
  schema-invalid; metadata keeps reported distribution/confidence/probability, model, usage and
  cost and never synthesises them; transport failures are classified without leaking the
  credential. Component boundary verified by `components/llm/.../decision_protocol_test.clj`
  (17 tests), a local-HTTP transport probe, the workflow-level
  `model_decision_protocol_test.clj`, and REAL Jev calls (`real_jev_decision_test.clj`,
  `real_llm_decision_e2e_test.clj`). Real OpenRouter responses round probabilities and confidence
  to 0.01; validation holds the definitions to within that reported resolution.
- [x] **DET-E2E-300 — `llm-decision` is a blackboard-first data-producing decision leaf.**
  Public DSL → build → execute with the provider seam injected: the answer key's schema decides
  boolean vs enum; run-time options come from a declared read key and are kept verbatim; the
  model is offered every option with its description; an out-of-set, missing or malformed answer
  fails with a structured kind and writes nothing; false and a declared none option succeed;
  non-finite answer keys and unoffered abstention options are rejected at build; a confidence
  floor writes the abstention option and records the set-aside answer; per-node model, shared
  call budget (proven non-vacuous) and structured output by default; the completion event and
  `node-trace-detail` carry the decision record (offered, answer, abstained, reported
  distribution/confidence/probability); a published version keeps its decision configuration.
  Contract `ModelDecision`. Verified by `model_decision_test.clj` (15 tests),
  `model_decision_protocol_test.clj` (5 tests) and the `dsl_roundtrip_test.clj` decision case.
- [x] **DET-E2E-301 — REAL-model `llm-decision` workflows.** The same routing, run-time catalog
  and boolean decision trees on real Jev (OpenRouter decisions) and on the pinned conversational
  model: correct routes dispatch through ordinary guards, "hmm" ends in clarify, catalog ids stay
  verbatim, true/false both succeed, Jev records distribution/confidence/probability, the chat
  model records none and a floor on it abstains explicitly. Verified twice by
  `real_llm_decision_e2e_test.clj` (2 tests / 23 assertions each run).
- [x] **DET-E2E-302 — An authored code leaf keeps its tool gate.** `sheet/code :tool-caller-fn`
  survives authoring, build, the stored definition and DSL round-trip (same sheet id); every tool
  call uses the gate, never the ungated caller; an unresolvable gate or one that builds no caller
  fails the node with no fallback; with no gate the ordinary caller is unchanged; the gate is built
  with the node, node id, tick id and the execution's absolute deadline. LeafExecutor
  `CodeLeafToolGateIsPreserved`, `ToolGateSeesInvocationIdentity`. Verified by
  `code_leaf_tool_gate_test.clj` (7 tests).
- [x] **DET-E2E-303 — Declared tool contracts are enforced through one seam.** Researcher (plain,
  RLM sandbox, checkpointed) and code-leaf tool calls: invalid arguments never reach the tool and a
  checkpointed researcher claims no effect; invalid results are never returned as success; a field
  under two spellings is rejected; the tool receives and the caller sees original values; every
  researcher-facing failure (typed or untyped, plain or checkpointed) is a stable kind with a safe
  message — never raw exception text — plus any host-declared `:orc.tool/message`; a code leaf
  gets contract outcomes and sees its own tool exceptions unchanged; `sheet/code :tool-contracts`
  round-trips. LeafExecutor `DeclaredToolContractsAreEnforced`, `ToolArgumentIdentityIsExact`,
  `ToolOutcomesAreStructured`. Verified by `tool_contract_enforcement_test.clj` (14 tests).
- [x] **DET-E2E-304 — Recovery never replays healthy work; abandoned work stays recoverable.**
  Every leaf/delegate start carries a durable lease (owner, expiry); the owner renews it while the
  work runs; recovery (requested, periodic, or the actual registered scheduler) resumes a start
  only once its latest lease has expired and the recovering worker is not running it — a healthy
  gated leaf is invoked exactly once (the same test fails with two invocations on the pre-lease
  code), a queued start under a live lease (own or foreign) is not resumed, an expired lease is
  resumed exactly once with a fresh lease owned by the recoverer, and a resumed start whose resumer
  also stopped is resumed again in turn. ExecutionRecovery `OwnedWorkIsNotAbandoned`,
  `AbandonedWorkStaysRecoverable`. Verified by `execution_lease_recovery_test.clj` (9 tests);
  in-process restart tests (DET-E2E-108, 152/153, 205, 274) now view recovery through an injected
  clock an hour later, assertions unchanged. Open: the fresh-JVM SQLite restart probe.
- [x] **DET-E2E-305 — Generated children honour contracts.**
  A researcher's declared tool contracts govern its generated child's tool calls (invalid arguments
  never reach the tool). orc-service `DeclaredToolContractsAreEnforced` (generated subtree).
  Verified by `tool_seam_unification_test.clj` (1 test).
- [x] **DET-E2E-306 — Generated-child tool calls are checkpointed; tool leaves call only authored
  tools.** A checkpointed campaign's generated child calls a checkpoint-safe tool and its worker
  dies; after lease-expiry recovery the child re-runs and the tool's durable receipt is returned
  instead of calling it again (one claim, one call). `sheet/tool` calls one authored tool with its
  reads as arguments through the node's gate and contracts, writes its single write key, fails
  explicitly without a caller, requires an authored tool name and round-trips. Verified by
  `generated_child_receipts_test.clj` (2 tests) and `tool_leaf_test.clj` (6 tests).
- [x] **DET-E2E-307 — Delegation boundary.** Every delegated child draws on the family LLM-call
  budget (no invocation once it is spent); the parent's tool context reaches the child's gate; two
  parent keys that would supply one child input are rejected at build; `sheet/get-family-usage`
  returns family totals with each provider call counted once — including non-recursive, recursive
  and checkpointed researchers whose own usage folds in their generated children (`:own-usage`).
  Contract `DelegationBoundary`. Verified by `delegation_boundary_test.clj` (7 tests).
- [x] **DET-E2E-308 — GEPA optimises every model instruction.** Decision instructions are extracted
  as optimisable components, and a candidate instruction patched in for evaluation reaches the
  decision's and the model-backed condition's provider call (it previously never reached a
  condition). gepa `EveryModelInstructionIsAComponent`. Verified by
  `components/gepa-service/.../decision_instructions_test.clj` (3 tests).
- [x] **DET-E2E-309 — REAL-model end-to-end decision + tool runtime.** One workflow under the
  `ORC_OPENROUTER_E2E_TESTS` gate: a native decision model (Jev, selected per node by `:model`)
  routes; the lookup branch calls a contract-enforced tool leaf and delegates a summary to a
  conversational child under the family budget (family usage includes it); the research branch
  runs a real recursive checkpointed researcher whose contract-enforced, checkpoint-safe tool call
  carries ORC's idempotency key to the host; an empty request ends in clarify with no tool effect.
  Verified by `real_llm_arc_e2e_test.clj` (1 test / 15 assertions). Also verified out of band: a
  two-JVM crash/restart probe on one SQLite file (an abruptly halted owner's leaf is left alone
  under its live lease, then resumed exactly once by another worker after expiry, completing).
- [x] **DET-E2E-310 — Shipped judge workflows build.** Every exported judge sheet and suite builds;
  a recursive blackboard schema snapshots with its definitions (shadowed and mixed-type ids keep
  their meaning) and a stable hash. `recursive_schema_snapshot_test.clj`, `shipped_workflows_build_test.clj`.
- [x] **DET-E2E-311 — Banded decisions.** `llm-decision :bands-from` reads a rubric from the
  blackboard; a native decision model answers a Score question, an exact tie fails `:undecided`
  without retry, and a chat model answers a described string band. `model_decision_bands_test.clj`.
- [x] **DET-E2E-312 — Provider boundary honesty.** A provider finish error is `:provider-finish-error`;
  metadata is never written as output; input descriptions reach function calling; declared string
  keys stay strings; requested and resolved models are both recorded. `provider_finish_error_test.clj`,
  `declared_string_keys_test.clj`, `resolved_model_test.clj`, llm `core_test.clj`.
- [x] **DET-E2E-313 — Judges are behaviours.** Built-in judges run as workflows grading against a
  rubric value; nothing is invented (out-of-rubric band, blank required feedback after retry,
  incomplete dimension, unresolved model all fail). `judges_are_behaviours_test.clj`.
- [x] **DET-E2E-314 — Durable assessments.** One assessment per (completion, judge, revision);
  redelivery and restart judge nothing twice; the request set is fixed at first processing; only
  learning judges with feedback emit learning records. `assessment_lifecycle_test.clj`.
- [x] **DET-E2E-315 — Assessment origin.** Work done for an assessment is never auto-assessed, across
  delegates, generated children and a processor restart. `assessment_origin_test.clj`.
- [x] **DET-E2E-316 — Judges on any node.** Judges attach to composites, delegates and the root; a
  judged composite runs durably; published versions are judged through their source node.
  `judge_attachment_scope_test.clj`, `judged_composites_durable_test.clj`, `published_versions_judged_test.clj`.
- [x] **DET-E2E-317 — Behaviour-level evidence and waits.** Composite judges see the whole and the
  original task; family and child assessments are opt-in; a parent waits for its children; the
  composite is per subject with coverage. `behaviour_judging_test.clj`, `execution_family_test.clj`.
- [x] **DET-E2E-318 — Performance and alerts.** Performance per node version; opt-in alerts signal
  crossings once and degraded coverage separately. `node_performance_test.clj`.
- [x] **DET-E2E-319 — Failed subjects.** Failed, timed-out and blocked executions are ungradable
  `:subject-failed` without a judge call; partial ones are judged. `failed_subjects_test.clj`.
- [x] **DET-E2E-320 — Production-like processor delivery in tests.** Checkpointed processors are
  delivered one event at a time; an earlier slow effect is not lost behind a later one.
  `test_helpers_delivery_test.clj`. A rejected completion fails its node instead of hanging the run:
  `completion_rejection_test.clj`.
- [x] **DET-E2E-321 — REAL-model judging end to end.** Under `ORC_OPENROUTER_E2E_TESTS`: grounding
  (learning, with an alert) and a Jev score-only monitor on map-each leaves, completeness on a
  delegate, a custom root judge reading child assessments, and a published-version rerun.
  `real_llm_judging_arc_e2e_test.clj` (7 of 8 live runs green; the eighth surfaced the
  failed-subject rule now covered by DET-E2E-319).

## P1 — Observability and streaming

- [x] **DET-E2E-059 — Trace shape plus exact IO.** Summary traces retain read/write keys and value profiles without inline values, while `node-trace-detail` rehydrates each leaf's exact inputs and outputs.
- [x] **DET-E2E-060 — Failure trace.** A leaf failure inside sequence → parallel records error, failure status, duration, parent instance lineage, and exact failing input through supported detail lookup.
- [x] **DET-E2E-061 — Repeated-node identity.** Four bounded map-each invocations share one deterministic node ID and retain four unique child execution instance IDs with parent lineage.
- [x] **DET-E2E-062 — Trace-family query from descendant.** Root and delegated-child lookup return the identical two-trace family and root identity.
- [x] **DET-E2E-063 — Correlation query.** Two independent correlated roots plus their delegated children are grouped into two families while an uncorrelated root is excluded.
- [x] **DET-E2E-064 — Trace filters.** Mixed successful, failed, draft, published, and unrelated-sheet traces verify sheet scoping plus status, version, node, time, limit, and combined filtering.
- [x] **DET-E2E-065 — Streaming lifecycle.** One sequence exercising code, condition, fallback, parallel, map-each, and delegate nodes verifies started/completed lifecycle, progress taxonomy, child linkage, tick boundaries, identifiers, timestamps, and gapless sequence numbers.
- [x] **DET-E2E-066 — Streaming preserves engine result.** Fixed-tick subscribed and unsubscribed executions return identical semantic results and append identical normalized durable event sequences.
- [x] **DET-E2E-067 — Slow subscriber.** A non-reading one-slot subscriber cannot impede a 12-leaf workflow; all durable completions persist while the retained stream exposes a leading sequence gap from sliding loss, remains strictly ordered, and ends with the terminal envelope.
- [x] **DET-E2E-068 — Subscriber exception.** A consumer that throws after its first envelope does not affect successful workflow output or durable tick completion.
- [x] **DET-E2E-069 — Late subscription and reconnection.** Subscriptions created after completion receive no historical replay, reconnection remains ephemeral, and the completed execution is recoverable through its durable trace query.
- [x] **DET-E2E-070 — Stream payload cap.** A 40,000-character value is represented by a marked 16,384-character stream preview while public result and durable node detail return the exact value.
- [x] **DET-E2E-071 — Streaming cancellation.** Cancelling after the slow leaf starts promptly resolves the caller, emits exactly one cancellation plus terminal close, and prevents the later sequence child from starting.
- [x] **DET-E2E-072 — Concurrent stream isolation.** Concurrent subscriptions contain only their own tick envelopes and their durable traces retain distinct caller correlation IDs.

## P2 — Event sourcing and deterministic evaluation

- [x] **DET-E2E-073 — Command → event → projection.** A real code-only build and execution verifies that every scoped mutation event has a registered passing Malli schema and reconstructs sheet, nodes, blackboard, and durable trace through public queries.
- [x] **DET-E2E-074 — Projection replay.** Clean reductions of the complete event stream through the production sheet, node, blackboard, and trace reducers exactly match their live public query results.
- [x] **Researcher effect claims across the version-1 cache migration.** Three JVMs opened the same tenant's SQLite history of ten Grain events. The old LMDB contained the historical version-1 subscription's `:claimed` status and version 2's `:indeterminate` status for the same attempt. With a fresh LMDB, the public version-1 projection recovered `:indeterminate` and resolving ownership epoch 2. Reopening the original cache verified both partition checksums and all event IDs.
- [x] **DET-E2E-075 — Attached judge assesses with evaluation disabled.** An explicitly attached heuristic structural judge produces exactly one score while Living Description evaluation remains disabled; only the default researcher judges are opt-in.
- [x] **DET-E2E-076 — Deterministic structural judge.** A known sequence → map-each → final tree emits the exact 0.5 structural score, two perfect dimensions, and the same projected judge-score entry.
- [x] **DET-E2E-077 — Multiple deterministic judges.** A throwing custom code judge is isolated while its sibling heuristic judge emits the sole valid score and the host execution remains successful.
- [x] **DET-E2E-078 — Judge score idempotency.** Re-appending the real leaf completion retains exactly one score for the sheet/node/tick/judge identity tuple.
- [x] **DET-E2E-079 — Custom code-only judge workflow.** Typed host fields reach a real evaluation sheet and emit its deterministic score/feedback, while the max-depth guard prevents that sheet from being sub-executed recursively.
- [x] **DET-E2E-080 — Composite score.** Two deterministic custom judges verify explicit 1:3 weighting, equal default weighting, one composite under duplicate completion, and idempotently projected component scores.

## P2 — Ontology and self-learning

- [x] **DET-E2E-081 — Seed bootstrap.** Baseline dispatch counts, stable child UUIDs, projected `skos:broader` edges, current descriptions, and two-run histories are verified.
- [x] **DET-E2E-083 — Record weakness flow.** The real command preserves failure/subtype, triggers, context, severity, and renders the projected avoidance rule.
- [x] **DET-E2E-084 — Ontology isolation.** Equal URIs and relationships remain independent under ontology-scoped identities; ambiguous unscoped lookup fails closed.
- [x] **DET-E2E-085 — String/UUID normalization.** String and deterministic UUID identifiers resolve to the same public query identity.
- [x] **DET-E2E-086 — Concept graph export.** A parent/child extension exports byte-stable, valid Turtle containing both concepts and the `skos:broader` relationship.
- [x] **DET-E2E-087 — Behavioral subtree minting.** Two real mints retain two provenance audits while sharing one derived identity, history, concept, and parent edge.
- [x] **DET-E2E-088 — Description consolidation event chain.** A stubbed deterministic reflection receives the prior body, replaces current text, increments v3→v4, and preserves both history entries.
- [x] **DET-E2E-091 — Harvester threshold crossing.** Nine anchored observations do not mint; the tenth clears the score/shape gate, and repeated harvest attempts retain exactly one minted audit.
- [x] **DET-E2E-092 — Cross-observation baseline.** Three distinct historical ticks on one reusable sheet retain their score events and project the exact cross-observation mean.

## P2 — MCP builder and deterministic tools

- [x] **DET-E2E-133 — Real MCP stdio lifecycle.** A directly launched fixture initializes, lists and invokes a tool, and exits after orderly close.
- [x] **DET-E2E-134 — Literal stdio arguments.** Shell metacharacters remain one literal process argument and cause no shell side effect.
- [x] **DET-E2E-135 — Stdio stream separation.** Sustained stderr cannot enter JSON-RPC framing or deadlock stdout processing.
- [x] **DET-E2E-136 — Real Streamable HTTP lifecycle.** A fixture initializes, observes the initialized notification, lists and invokes a tool, and closes its session.
- [x] **DET-E2E-137 — Exact portable transport dispatch.** `:stdio` and `:streamable-http` select their implementations and can never produce a static client.
- [x] **DET-E2E-138 — Unsupported transport rejection.** An unknown discriminator yields a typed server-specific failure before discovery.
- [x] **DET-E2E-139 — Initialization failure fence.** Failed initialization yields no callable connection.
- [x] **DET-E2E-140 — Same-origin configured headers.** Configured headers reach every same-origin MCP lifecycle request.
- [x] **DET-E2E-141 — Cross-origin redirect confidentiality.** Configured and sensitive headers are stripped unless the exact redirected origin is authorized.
- [x] **DET-E2E-142 — MCP sibling failure isolation.** Failure of one independently connected server leaves a healthy sibling callable.
- [x] **DET-E2E-143 — Sanitized MCP lifecycle tracing.** Every required phase is queryable with identity, correlation, timing and status while header and environment secrets are absent.
- [x] **DET-E2E-144 — Unified MCP transport contract.** Public schemas, documentation, and runtime dispatch enumerate the identical portable transport set.

- [x] **DET-E2E-096 — Tool failure propagation.** A reconstructed in-process tool caller throws; the leaf and tick fail and both returned and durable completion errors retain the tool exception detail.
- [x] **DET-E2E-097 — PDF pipeline.** Both PDFBox fixtures retain exact page alignment across page count, 72-DPI PNG rendering, text extraction, and per-page metadata aggregation.
- [x] **DET-E2E-098 — Redaction pipeline.** Multi-page replacements, counts, order, categories, and applied targets are exact; a second pass changes nothing and reports zero applications.
- [x] **DET-E2E-099 — Invoice workbook pipeline.** Two normalized invoices produce the expected file, ordered sheets, summary rows/totals, and per-invoice line-item row counts.
- [x] **DET-E2E-100 — Consumer-owned code nodes.** A persisted workflow executes a qualified deterministic function supplied from a consumer-owned namespace, while an unavailable function fails explicitly.

## P3 — Complex cross-domain system journeys

These candidates extend beyond a single mechanism. Each must use real Grain
commands, events, processors, projections, and public interfaces for every
participating component; replacing a participating component with a mock is not.

Candidates marked **REAL-LLM** have an additional non-negotiable execution
contract:

- The selected model for every LLM role is
  `google/gemini-3.6-flash` through OpenRouter, except DET-E2E-102, which pins
  `google/gemini-3.1-pro-preview` after two live runs showed the default model
  completing without making its required contribution tool call. This includes workflow leaves,
  RLM researchers and subcalls, judges, classifiers, GEPA proposers,
  consolidators, and ontology extractors. Tests must record the resolved model
  in their durable trace/provenance assertions and must not silently fall back
  to a different model. Selection reviewed against OpenRouter's catalog on
  2026-08-06.
- They must call real models through OpenRouter. Mock, fake, stubbed, replayed,
  or scripted LLM, judge, classifier, proposer, consolidator, or extractor
  behavior does not satisfy the candidate.
- They must be skipped unless `ORC_OPENROUTER_E2E_TESTS=true` and a non-empty
  `OPENROUTER_API_KEY` are both present. The ordinary deterministic suite must
  neither contact OpenRouter nor fail because credentials are absent.
- Assertions must verify durable integration contracts, provenance, schemas,
  lifecycle, isolation, and bounded outcome properties. They must not require
  one exact natural-language response from a nondeterministic model.
- A skipped gated test remains unchecked in this checklist. Mark it complete
  only after an explicitly enabled real-OpenRouter run passes end to end.

For every candidate below, evaluate each semicolon-delimited prediction
independently against captured events, projections, traces, external-call
records, and public-query results. One contradicted prediction fails the test.
Missing evidence is inconclusive—not a pass—and leaves the checklist item open.
Record unexpected outcomes even when the final returned status is successful.

- [x] **DET-E2E-101 — REAL-LLM: Closed self-learning loop across executions.**
  - **Purpose:** Prove that evidence from one real execution changes only the intended later execution through the complete evaluation → ontology → classification → instruction-injection chain.
  - **Falsifiable predictions:** The first run persists at least one real `google/gemini-3.6-flash` model call and one judge result linked to its trace; the resulting ontology evidence references that trace ID; the second matching run's effective instruction contains the exact persisted guidance identifier/body version; a control workflow's effective instruction contains neither; every projected strength/weakness is supported by a durable evaluation event rather than model prose alone.

- [x] **DET-E2E-102 — REAL-LLM: Mint, index, retrieve, and reuse a novel behavior.**
  - **Purpose:** Prove that a behavior invented during one real RLM run becomes durable, searchable experience that a later independent run can actually reuse.
  - **Falsifiable predictions:** At least one mint audit is stored; repeated same-name, same-parent invocations converge on exactly one minted behavior identity while every invocation retains the originating workflow and trace provenance; that identity's description records the originating execution/model and survives public-query roundtrip; the description index catches up after the mint and holds that identity; a later classifier returns the same identity above the configured threshold; the later run's effective instruction contains that behavior body and provenance; no pre-mint run can retrieve it.

- [x] **DET-E2E-103 — REAL-LLM: Evidence consolidation changes future guidance.**
  - **Purpose:** Prove that reaching the evidence threshold produces a new current description which is indexed and used, without destroying history.
  - **Falsifiable predictions:** Threshold-minus-one observations create no new description version; the threshold observation creates exactly one successor version; its evidence count equals the complete contributing set and its model provenance is `google/gemini-3.6-flash`; the retrieval corpus contains the successor and not the superseded body as current; the next matching execution receives the successor version; all prior versions remain queryable and ordered.

- [x] **DET-E2E-104 — REAL-LLM: Legacy whole-body consolidation retains history.**
  - **Purpose:** Prove that the legacy node-type path can replace its current body from contradictory recent evidence without resurrecting ADR 0021's string-matching rejection valve, while retaining the superseded body as durable history.
  - **Falsifiable predictions:** The real successor is durably attributable to `google/gemini-3.6-flash`; no anti-recency rejection is emitted; versions advance from 1 to 2; the successor records the complete contributing evidence count and becomes current; the original body remains queryable as the first history entry.

- [x] **DET-E2E-105 — REAL-LLM: Recursive RLM targeted recovery journey.**
  - **Purpose:** Prove that a real recursive researcher can inspect a failed emitted tree, preserve successful work, perform focused recovery, and finish under one trace family.
  - **Falsifiable predictions:** The first emitted tree has at least one durable success and the deliberately induced leaf failure; a later OpenRouter turn invokes at least one drill-down primitive against that tree; the recovery tree does not rerun any already-successful leaf identity and contains work addressing the failed output; successful values from iteration one remain available while failed writes do not; cumulative usage/timing never decreases; one trace family contains both tree attempts and one terminal root completion.

- [x] **DET-E2E-106 — REAL-LLM: Nested budget propagation and exhaustion.**
  - **Purpose:** Prove that nested delegate, RLM, model-call, and emitted-tree budgets compose correctly and cannot be bypassed by deeper work.
  - **Falsifiable predictions:** The configured smallest budget is the first exhausted boundary within a documented tolerance; the terminal status and error identify that boundary; every descendant active at exhaustion receives cancellation and no new descendant starts afterward; each completed OpenRouter call has exactly one usage charge and uses `google/gemini-3.6-flash`; summed child usage equals the root's projected aggregate; no write or second terminal completion arrives after shutdown settles.

- [x] **DET-E2E-107 — Cancellation race across a delegated tree.**
  - **Purpose:** Characterize cancellation when durable completion and active work race across root, delegate, map-each, stream, and projection boundaries.
  - **Falsifiable predictions:** The deliberately released iteration has exactly one completion event and resolvable result; the blocked iteration and all not-yet-started inputs have no completion/output event; delegate and root each project exactly one terminal cancellation-compatible state; the stream contains one cancellation envelope followed by one terminal close and no later envelope; replay yields byte-equivalent normalized terminal projections.
  - **Resolved concern (2026-08-06):** Targeted Poly runs exposed live `:completed` versus replayed `:cancelled` under out-of-order asynchronous projection. Tick reduction now makes cancellation terminal and monotonic; the targeted namespace subsequently passed all 66 assertions, including byte-equivalent live/replay terminal state.

- [x] **DET-E2E-108 — Restart and resume an in-flight execution.**
  - **Purpose:** Prove that durable execution state is sufficient to continue safely after processor/runtime loss without repeating completed work or external effects.
  - **Falsifiable predictions:** Before restart, at least one leaf is durably complete and at least one is incomplete; after rebuilding from the same event stream, every pre-restart completion retains its original execution identity and count of one; an instrumented external effect from completed work is observed once total; each incomplete leaf completes at most once after resume; final public output and normalized projections equal an uninterrupted control run; the combined event stream contains one root terminal event.

- [x] **DET-E2E-109 — Publish while executions are in flight.**
  - **Purpose:** Prove that publishing a new workflow version cannot change the graph or behavior observed by already-running executions.
  - **Falsifiable predictions:** Pinned-v1 and pre-publication draft runs use one internally coherent pre-publication snapshot; pinned-v2 and post-publication latest runs use one coherent v2 snapshot; no trace contains node/configuration fingerprints from both versions; each result and trace reports the version/snapshot it actually used; replay preserves the same four assignments; repeated queries never reclassify an old execution as the newly published version.

- [x] **DET-E2E-110 — REAL-LLM: GEPA lifecycle to Pareto completion.**
  - **Purpose:** Prove that a real OpenRouter-driven GEPA run enforces Pareto and budget rules through the complete durable optimization lifecycle.
  - **Falsifiable predictions:** The seed and every proposed candidate have traceable evaluations and `google/gemini-3.6-flash` proposer provenance; every accepted candidate strictly improves the required comparison and every rejected candidate fails it; projected Pareto entries are mutually non-dominating on recorded per-example scores; each parent/merge reference resolves to an existing ancestor; total metric calls never exceed the configured budget; the run reaches exactly one terminal state with a selected candidate already present in the population.

- [x] **DET-E2E-111 — REAL-LLM: GEPA failure and resumability boundary.**
  - **Purpose:** Prove that a GEPA run interrupted between proposal and full evaluation resumes from durable state without double-spending calls or corrupting its population.
  - **Falsifiable predictions:** The interruption point contains one durable proposed candidate with no terminal evaluation; after reconstruction, that candidate retains its identity and reaches exactly one terminal evaluation; no already completed task-model, judge, or proposer call is repeated according to durable call IDs/usage; remaining budget after resume equals configured budget minus pre-restart completed calls; all model provenance resolves to `google/gemini-3.6-flash`; final population invariants match an uninterrupted control even if generated prose and scores differ.

- [x] **DET-E2E-112 — REAL-LLM: Optimized instruction publication isolation.**
  - **Purpose:** Prove that applying a real GEPA winner creates a new publishable workflow version without rewriting the optimized source version.
  - **Falsifiable predictions:** The winning candidate exists, has real OpenRouter provenance, and is linked to workflow v1; v1's canonical definition and instruction fingerprint are unchanged after application; published v2's targeted instruction fingerprint equals the winner's and differs from v1's; pinned-v1 execution traces report/use the original fingerprint while pinned-v2 traces report/use the winner; concurrent execution cannot mix the two; optimization provenance continues to name v1 as its source.


- [x] **DET-E2E-118 — Observability outage does not corrupt execution.**
  - **Purpose:** Prove that exporter blocking, partial acceptance, and failure remain isolated from workflow execution while preserving export integrity and bounded resource use.
  - **Falsifiable predictions:** All workflows return the same normalized outputs/statuses as an exporter-disabled control; durable trace event counts and order are unchanged; every acknowledged exported event appears exactly once by stable event ID and preserves correlation order; unacknowledged events are either retried or reported dropped according to the configured policy, never silently marked accepted; exporter failure is observable; queue/buffer occupancy never exceeds its configured bound; stopping the exporter/workflows terminates within a stated timeout.

- [x] **DET-E2E-119 — REAL-LLM: Cross-component projection replay equivalence.**
  - **Purpose:** Prove that the adaptive stack's public state is reproducible from its immutable events even when the original scenario contains real nondeterministic model outputs.
  - **Falsifiable predictions:** The source event stream records `google/gemini-3.6-flash` plus content/usage provenance for every model call; replay performs zero new OpenRouter calls; normalized workflow, execution, evaluation, ontology, description, index-source, and GEPA queries are exactly equal before and after replay; every cross-component reference resolves in both contexts; histories and terminal statuses have identical ordering/cardinality; any derived binary index may differ physically only if its source document set and public retrieval contract remain identical.

- [x] **DET-E2E-120 — REAL-LLM: Tenant isolation across the adaptive stack.**
  - **Purpose:** Prove that tenant identity scopes every adaptive artifact and access path, including real model-derived data with colliding human-readable identifiers.
  - **Falsifiable predictions:** Every command/event/model trace includes the initiating tenant and `google/gemini-3.6-flash` where applicable; tenant-A public queries, retrieval results, injected guidance, GEPA population, streams, exports, and value resolution contain zero tenant-B stable IDs or unique sentinel values, and vice versa; tenant-scoped identities differ where required, while a deliberately colliding deterministic workflow ID resolves to each tenant's own distinct content hash; direct lookup returns no foreign artifact (an absent ID is empty and a colliding ID resolves only tenant-local state); replay and index rebuild preserve the same isolation; per-tenant event/projection counts equal independent control runs.

- [x] **DET-E2E-121 — Custom ontology lifecycle, retry, and projection replay.**
  - **Purpose:** Prove that a consumer can create an empty ontology, add and update concepts, link valid endpoints, retry safely, and reconstruct identical public state from events.
  - **Falsifiable predictions:** Creation returns stable ontology, concept, and relationship identities; command-ID retry appends no duplicate mutation; duplicate semantic identities are rejected; invalid ontology, broader URI, endpoint, predicate, self-link, and empty update are rejected; typed provenance survives projection; clearing and rebuilding projections returns identical lifecycle and graph state.

- [x] **DET-E2E-122 — Custom ontology tenant isolation under colliding identities.**
  - **Purpose:** Prove every lifecycle mutation and lookup remains tenant-scoped even when ontology UUIDs, names, base URIs, and concept URIs collide.
  - **Falsifiable predictions:** Each tenant reads only its own ontology and concept state; a foreign ontology cannot be used for create, update, or relationship endpoints; a relationship cannot bridge tenant state; scoped URI lookup is deterministic; unscoped collision lookup returns no concept; replay preserves isolation.

- [x] **DET-E2E-124 — Per-run liveness: a wedged run fails distinctly and is never retried.**
  - **Purpose:** Prove that a run whose engine goes silent past its budget plus the engine's own result-delivery grace yields a bounded, distinct, attributable, non-retryable failure at every run-promise deref seam (`runtime/execute`, `streaming/execute-stream`, `rlm-tree-executor/execute-tree`), while a live over-budget run keeps the retryable `:timeout` contract, a nested wedged run surfaces attributably to its outer run, and a subsequent run in the same process is not starved.
  - **Falsifiable predictions:** A forever-blocking interrupt-swallowing `:code` leaf returns `{:status :failure :wedged? true}` with `:liveness` naming the seam, tick, waited-ms, silence age, and grace, and the error text contains no retryable "timed out" fragment; a slow leaf with recent tick events at expiry still returns `:status :timeout` with no `:wedged?`; a nested `execute` launched from inside an outer run's leaf returns the wedged failure and the outer run completes carrying the nested tick id; the stream result promise resolves to the same wedged map; a second trivial run in the same process returns `:success` after the wedge; covered by `pr4_run_liveness_test.clj` (6 tests / 51 assertions, red-first).

- [x] **DET-E2E-151 — Ephemeral deterministic routing retains observable trace.**
  - **Purpose:** Prove static conditions plus sequence/fallback routing and parent status propagation execute without independent durable node lifecycle records while their ordered decisions remain inspectable.
  - **Falsifiable predictions:** A false static condition selects the fallback alternative; condition and composite nodes have no independent durable start/completion events; the selected consumer `:code` leaf retains exactly one durable start and completion; the public trace identifies all evaluated routing nodes and the durable leaf.
  - **Verified:** `durability_boundary_e2e_test.clj` (`det-e2e-151-ephemeral-routing-retains-observable-trace`).

- [x] **DET-E2E-152 — Ephemeral chain stops atomically before a durable effect boundary.**
  - **Purpose:** Prove a chain of deterministic routing cannot launch effectful or consumer-supplied work until the resulting durable frontier and required blackboard state are committed.
  - **Falsifiable predictions:** The ordered routing summary is committed before the selected leaf start; stopping the leaf processor after a completed durable leaf leaves the next selected leaf durably started; restart cannot skip that leaf or launch the unselected branch.
  - **Verified:** `durability_boundary_e2e_test.clj` (`det-e2e-152-153-atomic-frontier-and-restart-recovery`).

- [x] **DET-E2E-153 — Recovery deterministically recomputes lost ephemeral traversal.**
  - **Purpose:** Prove restart from the preceding durable boundary safely recomputes a condition/sequence/fallback chain without repeating completed durable work.
  - **Falsifiable predictions:** Restart after a durable child completion and the following ephemeral propagation resumes the same selected frontier and terminal output; the completed durable leaf is invoked once; repeated recovery scans converge, with the first resuming one frontier and the second resuming none.
  - **Verified:** `durability_boundary_e2e_test.clj` (`det-e2e-152-153-atomic-frontier-and-restart-recovery`).

- [x] **DET-E2E-154 — Durability optimization measurement contract.**
  - **Purpose:** Quantify the optimization on a Sormo-shaped deterministic fallback traversal without weakening recovery or observability.
  - **Falsifiable predictions:** The test records wall time, event count, serialized event bytes, event-store append transactions, storage writes, and processor dispatch count for legacy and optimized execution; optimized execution reduces events, bytes, append transactions, and lifecycle dispatches while preserving outputs and durable blackboard writes. DET-E2E-152/153 separately measures recovery convergence and completed-effect invocation count.
  - **Verified:** `durability_boundary_e2e_test.clj` (`det-e2e-154-durability-optimization-measurement`).

- [x] **DET-E2E-155 — Consumer-gated researcher tools survive the public durable boundary.**
  - **Purpose:** Prove a consumer can configure a `repl-researcher` through the public DSL with a scoped tool-caller builder and retain that authorization boundary through asynchronous execution and projection replay.
  - **Falsifiable predictions:** DSL construction, configuration command, event, node projection, and replay retain the builder identity; an inline Phase-1 tool call and a generated Phase-2 code-node tool call both reach the consumer gate with the durable execution tool context; the ungated base caller records zero calls; an absent gate preserves existing base-caller behavior; an explicitly configured missing, throwing, or non-callable gate fails the node without invoking the base caller.
  - **Verified:** `repl-researcher-consumer-gate-e2e-test` exercises the public asynchronous durable path; `repl-researcher-tool-caller-test` and `generated-tree-tool-gate-test` cover backward compatibility and fail-closed builder boundaries. The focused run passed 36 assertions, and the test passed in the broad brick run before its unrelated streaming flake.

- [x] **DET-E2E-156 — Researcher finalization enforces typed blackboard writes.**
  - **Purpose:** Prove `final!` cannot turn schema-invalid SCI values into successful durable workflow output.
  - **Falsifiable predictions:** A valid structured final value succeeds and projects unchanged; an invalid value produces one failed researcher completion naming the write key and schema mismatch, retains rejected-output evidence, emits no durable execution-value write for the rejected key, and prevents downstream execution; projection replay preserves the failed outcome and absence of the invalid value.
  - **Verified:** `repl-researcher-consumer-gate-e2e-test` passed both valid and invalid asynchronous `final!` paths, including durable rejection evidence, downstream suppression, and replayed terminal failure.

- [x] **DET-E2E-157 — Phase-1 receives the authoritative declared write schemas.**
  - **Purpose:** Prove a researcher can design and finalize output from its durable blackboard contract without the consumer restating the shape in prose.
  - **Falsifiable predictions:** The actual Phase-1 module contains every declared write key paired with its exact Malli schema; closed maps, nested maps, optional entries, collections, unions, and scalar schemas survive without simplification; the prompt identifies this mapping as authoritative and requires `final!` values to satisfy it; a scalar-write researcher remains compatible.
  - **Verified:** `repl-researcher-output-contract-test` passed 6 assertions through the public asynchronous path, preserving the exact structured and scalar Malli forms in the captured Phase-1 module and successfully finalizing both values.

- [x] **DET-E2E-158 — A real Phase-1 model finalizes structured output from schema guidance alone.**
  - **Purpose:** Prove the disclosed contract is usable by a live researcher rather than merely present as prompt text.
  - **Falsifiable predictions:** Given a semantic-only consumer instruction and a closed structured write schema, a real model produces a conforming `final!` value, the tick succeeds, the projected value retains its structured type, and no rejected-value event exists for the write.
  - **Verified:** `real-llm-repl-researcher-output-contract-e2e-test` passed live against pinned `google/gemini-3.6-flash` with 8 assertions, durable model/usage provenance, a successful tick, a conforming closed-map value, and no rejected write; the consumer instruction named no output key or shape.

- [x] **DET-E2E-159 — Phase-1 receives authoritative contracts for every bound tool.**
  - **Purpose:** Prove a researcher can call and inspect consumer tools from their durable declarations without duplicating structural guidance in its instruction.
  - **Falsifiable predictions:** Public DSL construction, command, event, projection, replay, and the actual Phase-1 model input retain each bound tool's exact argument and result Malli schemas; nested maps, closed maps, optional entries, collections, and unions remain unchanged; unbound declarations are omitted; missing argument or result schemas are explicitly advertised as untyped; legacy `:tool-arg-specs` and tools with no contracts remain callable.
  - **Verified:** `repl-researcher-tool-contract-test` passed 12 assertions through the public asynchronous path and passed in the complete first-project `orc-service` brick run.

- [x] **DET-E2E-160 — A real Phase-1 model chains bound tools using disclosed result fields.**
  - **Purpose:** Prove result-schema disclosure changes live researcher behavior rather than merely adding prompt text.
  - **Falsifiable predictions:** Given a semantic-only research instruction, a real model calls a search tool, reads the declared `:candidates` result field, passes a candidate identifier to a second retrieval tool, and finalizes with evidence from the retrieved result; the instruction names neither structural field nor argument key.
  - **Verified:** `real-llm-repl-researcher-tool-contract-e2e-test` passed live against pinned `google/gemini-3.6-flash` with 10 assertions, including the exact two-call chain, transfer of `paper-160` from nested search output into retrieval, final use of retrieval-only evidence, and durable model/usage provenance.

- [x] **DET-E2E-161 — Researcher finalization preserves the exact declared-output contract.**
  - **Purpose:** Prove a successful researcher cannot bypass required-write presence, non-null, schema, or normalization obligations when its full Phase-2 snapshot is retained for observability.
  - **Falsifiable predictions:** A required nil or missing write fails with durable rejected evidence and no canonical write; an explicitly optional top-level write may be omitted or supplied as literal nil without becoming durable; present structured values still obey nested nullability; schema-normalized declared values, rather than their raw pre-validation forms, are returned and projected.
  - **Verified:** `repl-researcher-consumer-gate-e2e-test` exercises required nil and missing writes, top-level optional omission and literal-nil absence, nested optional and explicitly nullable fields, all-nil structured-value rejection, malformed optional-write isolation, normalized return values, canonical events, and value-log/tick replay through the public asynchronous path. The focused namespace passed 12 tests and 53 assertions; the existing live structured-finalization test passed 8 assertions with durable provider provenance.

- [x] **DET-E2E-162 — Recursive researcher recovers from an empty Phase-1 code turn.**
  - **Purpose:** Prove a non-terminal empty model response cannot discard useful recursive state or fail a researcher while iteration and execution budgets remain.
  - **Falsifiable predictions:** A public asynchronous recursive researcher whose first Phase-1 response contains no executable code records an attributable iteration error, presents that evidence to the next Phase-1 turn, and succeeds when the next response calls `final!`; provider usage from both turns is accumulated, the final value is durable, and projection replay returns the same success. Repeated empty responses consume exactly `:max-iterations` calls and fail with the ordinary max-iterations error rather than an immediate `LLM did not generate code` failure. An explicit provider error remains terminal.
  - **Verified:** `repl-researcher-consumer-gate-e2e-test` covers recovery, durable iteration evidence, cumulative usage, projection/value-log replay, exact max-iteration exhaustion, explicit provider-error precedence, and terminal-mode compatibility through the public asynchronous boundary. The focused namespace passed 16 tests and 75 assertions. The real OpenRouter adaptive-loop journey passed 2 tests and 43 assertions after recovering through generated Phase-2 work.

- [x] **DET-E2E-163 — Phase-1 always receives the authoritative mint-behavior contract.**
  - **Purpose:** Prove a researcher can invoke the built-in behavioral mint affordance without depending on optional corpus-classification prose or a consumer restating the ontology schema.
  - **Falsifiable predictions:** With `:auto-classify? false` and the tenant's learning setting on, the actual Phase-1 model input contains the exact current `description-body` Malli schema plus the `mint-behavior!` name/body/optional-parent call shape; a schema-valid invocation crosses the public asynchronous command/event path, emits a provenance-linked mint audit, and lets the researcher complete successfully.
  - **Verified:** `repl-researcher-mint-contract-test` captures the actual classifier-disabled Phase-1 module/input, compares the full contract with Grain's registered schema, executes the real sandbox mint command, verifies the provenance-linked audit and successful final output, omits the primitive when its optional command is unregistered, and rejects malformed registered schemas. The focused namespace passed 3 tests and 11 assertions; the combined mint/classifier/RH1/RH2 contract run passed 46 tests and 219 assertions. The real OpenRouter adaptive-loop journey passed 2 tests and 43 assertions with classification, evolution, and mint-capable Phase-1 execution.

- [x] **DET-E2E-164 — Researcher security and execution configuration survives public round-trips.**
  - **Purpose:** Prove export, DSL rendering/evaluation, and EDN import cannot strip a researcher's behavior-affecting public configuration or turn a gated workflow into an ungated one.
  - **Falsifiable predictions:** A researcher carrying tool contracts, a consumer tool-gate builder, ontology context, and execution options retains those exact values in the exported node, evaluated DSL definition, and re-imported durable node. `:options :optional-writes` remains present so output optionality cannot change after transport.
  - **Verified:** `dsl-roundtrip-test` exercises public `build-workflow!`, `export-sheet`, `export-to-dsl`, evaluated DSL, and `import-sheet` boundaries through the real command/event/projection path. It covers both populated configuration and explicit empty `:rlm {}` / `:context {}` choices. The complete namespace passed 17 tests and 33 assertions.

## Checkpointed researcher tranche

- [ ] **DET-E2E-234 — Checkpointed researcher yields and resumes in place.** One completed Phase-1 iteration durably checkpoints, returns `:running`, and resumes at the next iteration without rerunning completed ancestors or siblings; larger configured quanta retain per-iteration checkpoints.
- [x] **DET-E2E-235 — Researcher recovery preserves committed progress.** Rebuild the runtime from the same persistent event stream between iterations and during an iteration; automatic recovery retains campaign identity, history, sandbox values and metadata, usage, timing, budgets, and the absolute deadline while explicit duplicate resumes remain idempotent. The propagated tracer stops the original processors after a durable yielded frontier, rebuilds the ordinary todo-processor and periodic-trigger runtimes, makes no execute or resume call after restart, and requires that startup recovery finish from the saved sandbox without repeating the completed provider turn. Verified by `checkpointed_researcher_test.clj`: automatic frontier recognition, real SQLite close/reopen, post-checkpoint recovery, concurrent and repeated convergence, running and yielded abandonment, and the abandoned-frontier CAS fence. The complete namespace passed 36 tests and 315 assertions. The companion two-processor-set ownership/reassignment proof passed in the complete Grain `todo-processor-v2` brick at PR #22 SHA `47073a2820f571b31fe784311886613a9ed3297e`; that PR remains open, so the result is local composed proof rather than an upstream-landing claim.
- [ ] **DET-E2E-236 — Stable researcher actions prevent duplicate effects.** Interrupt before and after provider, checkpoint-safe inline-tool, and generated-child completion boundaries; each logical action retains one identity and idempotency key, completed work is observed rather than redispatched, and an unsafe effectful tool is rejected before execution.
- [ ] **DET-E2E-237 — Completed Phase-2 children are incorporated exactly once.** Interrupt after child dispatch, after each terminal child outcome, and after parent incorporation; success, partial, and failure reuse the stable child and enter the parent checkpoint once, while timed-out or cancelled children retry only as distinct attempts under the same logical action and configured retry limit.
- [ ] **DET-E2E-238 — Researcher timeout scopes compose independently.** Deterministically exercise provider-call, iteration, Phase-2, campaign, and workflow deadlines; the shortest applicable remaining deadline wins, evidence names the boundary, an iteration timeout retries from its preceding checkpoint, and exhausted retries terminate as `:timeout` without resetting elapsed budgets.
- [ ] **DET-E2E-239 — Researcher sandbox checkpoints preserve value meaning.** Durable EDN-compatible values and registered-codec values survive projection replay exactly with creation/update metadata; functions, lazy values, open handles, and other unsupported runtime values fail the iteration explicitly without partial or stringified checkpoint state.
- [ ] **DET-E2E-240 — Researcher blocking, cancellation, and concurrent recovery are fenced.** A blocked generated child produces the ordinary terminal blocked outcome while retaining all prior checkpoints; parent cancellation prevents every later automatic or explicit resume; concurrent reticks and recovery workers produce one frontier owner and no duplicate provider, tool, child, value, or completion.
- [ ] **DET-E2E-241 — Researcher trace reconstructs an unfinished campaign.** After a later iteration timeout, the public trace returns every earlier ordered iteration with lifecycle, bounded reasoning/code, emitted tree and fingerprint, bounded error class/excerpt, variable-key deltas, and result/stdout profiles without raw payload values; the composed trace also carries checkpoint/yield/resume and provider-accounting evidence plus links to existing child traces without duplicating their contents.
- [x] **DET-E2E-260 — Generated tree code is durable, restartable source.** A checkpointed public researcher captures a quoted tree containing inline `(fn ...)` code before compilation, executes it, and records the exact source on the immutable iteration record, tree-generated event, and Phase-2 completion bookend without a live closure or `"<inline-fn>"` placeholder. The source round-trips with the same fingerprint, recompiles in a fresh SCI context after the ephemeral registry is cleared, and executes equivalently. A real SQLite stop/reopen preserves the exact source text, resumes without replaying the completed provider turn, and re-emits the reopened source in a fresh public workflow. An already-evaluated closure is rejected before durable tree append in checkpointed mode, while the explicit non-checkpointed compatibility path still executes without leaking the closure into events. Verified by `checkpointed_researcher_test.clj` (`quoted-inline-code-tree-is-durable-source-and-executes`, `sqlite-reopen-preserves-inline-source-for-fresh-re-emission`, `checkpointed-inline-closure-is-rejected-before-tree-append`, and `non-checkpointed-inline-closure-tree-still-executes-without-durable-source`).
- [x] **DET-E2E-261 — Same-frontier effect claim race.** Release two workers simultaneously against one campaign frontier, ownership epoch, and logical action through schema-validated Grain commands. Exactly one pre-effect claim append succeeds, the loser receives a CAS conflict and fires no injected effect, and the one raw claim agrees with its projection. Later RR-7 cycles extend this tracer through the public checkpointed provider, context-aware checkpoint-safe tool, generated-child, and behavior-mint boundaries. A missing or two-argument effectful caller is rejected before model dispatch, effect claim, or tool invocation, leaving both raw and projected claims empty. Verified by `researcher_effect_claim_test.clj`: the schema-validated barrier race, stale-owner claim/completion fence, content-derived logical and attempt identities, checkpointed provider/tool/generated-child/mint ordering, caller-contract preflight, and the public same-frontier worker race. The namespace passed 21 tests and 154 assertions; the public race passed 10 repeated runs (120 assertions); all eight affected namespaces passed 168 tests and 836 assertions; and the final `clojure -M:poly test brick:orc-service` gate passed both consuming project contexts with exit 0 in 15 minutes 38 seconds.
- [x] **DET-E2E-262 — Cancelling a checkpointed campaign drains registered work and remains terminal.** A public checkpointed campaign commits one iteration, blocks inside its next provider operation, and is cancelled through `sheet/cancel!`. The caller unblocks, the provider worker is interrupted, exactly one durable campaign terminal records a non-blank cancellation cause and completion time, the completed iteration and effect claims remain inspectable, releasing the provider cannot append a late node completion, and explicit recovery cannot resume the cancelled frontier. Verified by `bounded_campaign_operations_test.clj`; the RR-9 focused set passed three consecutive runs (9 tests, 78 assertions), and the affected regression set passed 134 tests and 898 assertions with no failures or errors.
- [x] **DET-E2E-263 — Non-checkpointed researcher cancellation remains compatible.** A public non-checkpointed researcher blocks inside its provider operation and is cancelled through `sheet/cancel!`. Cancellation unblocks the caller without registering or interrupting the legacy researcher worker; a deterministic release barrier then lets that worker finish so no test work leaks. Verified by `rr9_cancellation_scope_test.clj` together with DET-E2E-262 and the affected cancellation/checkpoint suites: 134 tests, 898 assertions, 0 failures, 0 errors.
- [x] **DET-E2E-264 — Cancellation cause is normalized at the command boundary.** A real checkpointed campaign blocks in a provider operation, then a schema-validated internal `:sheet/cancel-tick` command supplies a blank reason. The one raw cancellation fact and the terminal campaign projection both record a stable non-blank cause, the caller unblocks as cancelled, and registered provider work is interrupted. Omitted reasons normalize to `"tick cancelled"`; supplied nonblank strings are byte-preserved. Verified by `bounded_campaign_operations_test.clj` and `cancel_tick_reason_test.clj`: three focused runs passed 12 tests and 84 assertions; the cancellation regression set passed 44 tests and 335 assertions with no failures or errors.
- [x] **DET-E2E-265 — A yielded campaign cancels terminally.** A schema-valid V2 checkpoint places a real persisted campaign in `:yielded`; public `sheet/cancel!` transitions it once to `:cancelled` with settlement time and operator cause, retains its immutable completed iteration, and explicit recovery cannot reopen it. Verified by `cancel_tick_reason_test.clj` through the real command processor, event store, public cancellation surface, projections, and recovery API.
- [x] **DET-E2E-266 — Cancellation and completion share one immutable terminal winner.** A synchronized public cancellation and terminal completion contend for a real yielded campaign. Exactly one terminal tick fact wins the shared append CAS; a cancellation winner has a non-blank cause; and a later higher-epoch frontier claim cannot move the campaign out of the winner-derived terminal state. A deterministic completion-first case proves the inverse winner rejects later public cancellation and leaves the yielded campaign abandoned without a fabricated settlement. The namespace passed 10 consecutive runs: 50 tests, 310 assertions, 0 failures, 0 errors.
- [x] **DET-E2E-267 — Classification is bounded inside the campaign clock.** A public checkpointed campaign holds auto-classification behind a deterministic barrier while an injected campaign clock fixes the absolute start and deadlines. Classification receives the shortest applicable classification/campaign/workflow deadline; expiration wins the shared epoch CAS and produces exactly one durable campaign `:timeout` with settlement evidence, no classification assignment, and no provider dispatch. The inverse race proves an already-durable atomic classification batch wins once and execution continues. Fresh-mint convergence, optional injection, and the assignment or deferral commit atomically under both the campaign epoch and each prepared child CAS; stale claim-set versions and mismatched or duplicate inner effects reject the whole batch. The same immutable campaign start/deadline is stored as canonical ISO instants in the first V2 resume state and survives yield/resume, while numeric milliseconds remain available for deadline arithmetic. Independently verified by `bounded_campaign_operations_test.clj` (two consecutive final runs: 11 tests, 98 assertions), the classification compatibility sweep (44 tests, 229 assertions), and the affected campaign/checkpoint/cancellation regression set (74 tests, 593 assertions), all with no failures or errors.
- [x] **DET-E2E-268 — Provider and checkpoint-safe tool transports receive the live bounded timeout.** A public checkpointed campaign uses an injected campaign clock to make provider, iteration, campaign, and enclosing-workflow deadlines differ. The provider request receives the shortest remaining provider deadline through ORC's `:timeout-ms`, LiteLLM's `:timeout`, and the pinned OpenRouter Hato request. After provider completion advances the clock, a context-aware checkpoint-safe tool receives the newly clamped positive remaining iteration/campaign/workflow budget as `:orc/timeout-ms` before external dispatch, alongside its stable idempotency key. No scheduler-sensitive elapsed assertion is allowed. Verified by `bounded_campaign_operations_test.clj`: the public provider observes exactly 5,000 ms, the provider advances the injected clock, and the inline checkpoint-safe tool observes exactly 3,800 ms; ORC overwrites a forged consumer timeout while retaining unrelated context; zero-budget provider and tool operations are rejected before claim or dispatch; completed replay still wins without redispatch; and the legacy two-argument non-checkpointed caller remains compatible. `llm/core_test.clj` drives the real ORC router/LiteLLM/pinned-OpenRouter path while replacing only `hato.client/post`, where it observes Hato `:timeout 42000`. The bounded namespace passed 14 tests and 114 assertions, the LLM namespace passed 22 tests and 70 assertions, and the affected aggregate passed 126 tests and 812 assertions, all with no failures or errors. This item covers the Phase-1 inline checkpoint-safe tool boundary and the whole generated-child timeout; an inner host-tool call made by generated Phase-2 code still receives its original opaque context and is not claimed as covered here.
- [x] **DET-E2E-269 — Completed quantum durations and the running maximum are durable.** A public checkpointed campaign completes multiple ownership quanta under an injected monotonic clock, including one quantum containing multiple iteration checkpoints. Exactly one observed duration is recorded at each completed quantum boundary; raw resume events, replayed state, and the campaign projection agree on those durations and their monotonic running maximum. Restart/read-back preserves the maximum, and a schema-valid higher-revision state carrying a shorter later quantum cannot regress it. No wall-clock elapsed threshold is asserted. Independently verified by `bounded_campaign_operations_test.clj`: four iteration resume states produce exactly two duration-bearing quantum facts in order (yielded resume then terminal completion), observed durations `[50 30]`, and running maxima `[50 50]`; terminal failure, post-executor exception, broken instrumentation, stale-owner, predecessor-CAS, same-epoch maximum, retry-yield, exhausted-retry, max-only/omitted/zero compatibility, noncheckpointed compatibility, reducer replay, and real SQLite stop/reopen paths are covered. The namespace passed 27 tests and 180 assertions, and the exact five-namespace affected aggregate passed 70 tests and 513 assertions, all with 0 failures and 0 errors. Independent Allium check/analyse matched the warning-bearing baseline of 107 info, 35 warnings, 0 errors, and 0 findings; no `specs/*.allium` file changed.
- [x] **DET-E2E-270 — Lease loss cooperatively drains checkpointed campaign work while the epoch remains the correctness fence.** ORC's researcher executor accepts a tenant-and-processor-bound live ownership capability on its context; when one is supplied it cancels that node's exact registered local future on loss, retains committed iterations and claims, and appends no late completion; when none is supplied the quantum runs unfenced by lease and every durable result remains epoch-fenced. A second case defeats cooperative cancellation and proves the old owner's later completion is still rejected by the newer campaign frontier epoch; drain is never claimed as exclusivity. Verified by the initial-loss, compatibility and non-cooperative stale-owner tracers on ORC's own context seam and the identity/lifecycle suite. **Re-scoped 2026-09-15:** Grain PR #22, which would have had the coalesced poller supply this capability in production, was dropped by its maintainer as speculative ("sometimes work will get duplicated or run a little longer when leases change ownership"); production now supplies no capability, the live-poller drain tracer that depended on the PR was deleted, and ORC is pinned to Grain main. The epoch compare-and-swap is, and always was, the correctness boundary (ADR 0004, G7).
- [ ] **DET-E2E-271 — RETIRED 2026-09-15.** A durable campaign observation sized Grain's control-plane reassignment interval; that interval existed only in Grain PR #22, which its maintainer dropped. The test was deleted with the option it exercised. ORC production never set the interval. Handover overlap is accepted as bounded duplicate work; correctness is the campaign frontier epoch (DET-E2E-270, DET-E2E-288).
- [x] **DET-E2E-272 — Indeterminate campaign effects resume according to callee participation.** Restart after each effect has been durably claimed but before its outcome is recorded. The newer frontier resolves the orphaned attempt as indeterminate with a settlement time. A generated child rejoins its stable child execution without redispatch; a checkpoint-safe tool and behavior mint are retried under the same logical/idempotency identity and deduplicated by their participating owners; a provider is retried as a distinct physical attempt of the same logical action. The public model prompt/history still contains one logical iteration while raw events and the claim projection expose both provider attempts and attribute the indeterminate attempt to its original epoch. Completed and indeterminate claims remain terminal. Verified through `researcher_effect_claim_test.clj` and the real SQLite close/reopen path in `checkpointed_researcher_test.clj`: the claim namespace passed twice at 33 tests and 315 assertions; the checkpointed namespace passed 36 tests and 311 assertions; the independently selected RR-10 set passed 106 tests and 783 assertions; and `clojure -M:poly test brick:orc-service` passed both consuming projects in 60 minutes 1 second with temporary local Grain test pins removed afterward. Independent `/inspect-orc`, `/weed`, and obligation audit found no RR-10 defect: `5 obligations, 5 covered, 0 uncovered`. The proof currently depends on the unmerged mutable Grain checkout at `/private/tmp/orc-rr8-grain`; a separate pre-existing canceled-task/global-`with-redefs` suite-isolation defect remains outside RR-10.
- [x] **DET-E2E-273 — Provider-call budgets survive restart and count every trace-family attempt exactly once.** Every actual provider attempt first consumes one durable reservation against the root execution's budget, including internal retries and calls made by descendant generated-tree leaves. A fresh process rebuilds any hot cache from those reservations and cannot spend the budget again; concurrent final-slot contenders admit at most one call. The same deterministic campaign run in one quantum and in multiple yielded quanta reports identical usage. The family-walk read is measured with recorded scale, warmup, sample count, configuration, and percentile evidence before selecting eager or lazy cache warming. Verified by `durable_call_budget_test.clj` through public execution, raw events, the public replayable reservation projection, atomic CAS races, injected read/append failures, real SQLite stop/reopen with automatic recovery, exact usage comparisons, and compatibility snapshots; `executor_options_test.clj` additionally proves reservation precedes streaming provider entry. The final focused namespace passed 17 tests and 117 assertions, the affected aggregate passed 185 tests and 1,177 assertions, and the complete `orc-service` brick passed both consuming project contexts with exit 0. The real-SQLite measurement used Mac OS X 26.6 aarch64, JVM 21.0.11, 10 warmups, 30 samples, and one read per sample; at 2,000 returned events its p50/p95/p99=max was 10,654.333/12,433.750/13,635.458 microseconds, supporting lazy first-call hydration. Full data and inspection findings are recorded in the RR-11 issue and handoff.
- [x] **DET-E2E-274 — Map-each restart rejoins durable survivors and dispatches only pending items.** Interrupt a public workflow after at least one item completion and one later item start, discard every process-local map coordinator, rebuild processors against the same event stream, and recover without resubmitting the workflow. Completed item execution contexts are rejoined once, only declared-minus-completed contexts dispatch, output order follows declared indices rather than event arrival, and success/partial/failure status plus exact failure indices and reasons match an uninterrupted control. A second boundary interrupts after every item completion but before the map parent completion and proves recovery finalizes with zero item redispatch. Verified by `map_each_recovery_test.clj`: seven tests and 77 assertions cover survivor rejoin, generated source recovery, partial evidence, all-terminal finalization, duplicate/reordered delivery with `nil`, SQLite close/reopen, and a deterministic overlapping-recovery race. The race test proved stale reconstruction could erase newer completion state and wedge after all effects ran; monotonic atomic installation made it green. The post-fix affected set passed 62 tests and 446 assertions. The complete two-project brick passed before that final monotonic hardening with exit 0 in 77 minutes 49 seconds; the hardening is covered post-change by the focused and affected sets.
- [x] **DET-E2E-275 — Blocked generated-child outcomes are durable, terminal, and rejoinable.** Run a checkpointed researcher whose generated child returns an opaque blocked outcome, interrupt after that child outcome becomes durable but before the researcher completion lands, then recover the same campaign without resubmitting it. The child effect claim and compatibility action record retain the exact blocked payload; the immutable iteration record has status `:blocked` and the same reason; the campaign and enclosing workflow settle `:blocked` with a completion time; repeated or concurrent recovery performs no child effect again and appends no duplicate iteration or terminal fact. No waiting/unblock state is introduced, and the explicitly non-checkpointed path retains its existing event/result shape. Verified by `blocked_researcher_recovery_test.clj`: four tests and 57 assertions cover exact map, `false`, and present-`nil` payloads plus a deterministic completed-child/before-iteration-commit crash window. A newer recovered epoch reuses one provider result and one generated child, writes one claim, iteration, node terminal, and tick terminal, while the delayed old checkpoint conflicts or canonicalizes to an empty-event no-op. The blocked/Phase-2 aggregate passed 39 tests and 230 assertions, the checkpointed researcher namespace passed 36 tests and 311 assertions, and the effect-claim namespace passed 33 tests and 315 assertions. All eleven named Allium obligations are covered with no RR-13 weed divergence; the characterized repository baseline is 111 information diagnostics, 35 warnings, 0 errors, and 0 analyse findings.
- [x] **DET-E2E-276 — Sandbox resume facts use verified deltas and periodic full snapshots.** Public checkpoint commands emit the versioned full/delta encoding, the public resume projection reconstructs the exact complete sandbox across restart, corrupt or missing chain links fail loudly, legacy V1/V2 facts remain readable, and measured large-working-set bytes improve without selecting a production snapshot interval. Verified by `sandbox_resume_delta_test.clj`: 11 tests and 41 assertions cover initial and periodic full snapshots, value-bearing puts/deletes deltas, exact public V2 hydration, predecessor/revision/hash corruption, conditional full/delta shapes at both schema and defensive hydration boundaries, V1/V2 compatibility, workflow configuration propagation, positive interval validation, real SQLite close/reopen, canonical byte comparison, and a measured latest-snapshot replay bound. The affected RR14/checkpoint/recovery/effect-claim aggregate passed 84 tests and 728 assertions. For 128 values of 256 bytes with one changed value, one full plus one delta encoded as 38,923 canonical EDN bytes versus 73,089 for two full snapshots, a 46.7% reduction. The compatibility default remains `K = 1`; RR-26 owns representative production calibration.
- [x] **DET-E2E-277 — Recursive researchers checkpoint by default and explicit opt-out preserves the legacy path.** Through the public workflow API, an omitted `:checkpointed?` executes bounded durable quanta and resumes the same campaign across a real SQLite close/reopen, while explicit `:checkpointed? false` preserves the recorded single-invocation result and durable-event boundary. The focused namespace passed 5 tests and 42 assertions; the affected checkpoint/recovery/budget/handover/cancellation set passed 106 tests and 822 assertions; and the complete `orc-service` brick passed both consuming projects with exit 0 in 62 minutes 57 seconds. Omitted-default and explicit-true runs each produced 22 events with identical event-type frequencies and 19,659 normalized canonical bytes; raw serialization was 18,316 versus 18,336 bytes. Independent inspection found `2 obligations, 2 covered, 0 uncovered`, no weed divergence, Allium's characterized `115 information / 35 warnings / 0 errors` baseline, and zero analyse findings. The integration proof uses the local composed Grain checkout; Grain PR #22 remains an explicit unmerged portability/merge dependency rather than an unverified part of this closed behavioral obligation.
- [x] **DET-E2E-278 — The live researcher iteration stream is a projection of immutable durable records.** Through a public default-checkpointed researcher and live subscription, compare every authoritative `:rlm-iteration-recorded` envelope with the corresponding `:rlm/researcher-iteration-recorded` event by campaign, iteration index, attempt ordinal, and complete record payload. Repeat across a real SQLite close/reopen with fresh streaming/runtime state; prove a rejoined generated child remains in root lineage; prove checkpointed terminal completion appends no duplicate `:rlm/researcher-iterations` event while trace readback stays ordered and complete. Preserve that aggregate only as the explicit non-checkpointed compatibility fallback. Sub-iteration previews remain explicitly ephemeral. Independently verified by `durable_iteration_stream_test.clj`: 5 tests/31 assertions; with streaming regressions: 17/144; with checkpoint, recovery, effect-claim and trace regressions: 95/845. The complete two-project `orc-service` brick passed with exit 0 in 72 minutes 52 seconds under `JAVA_TOOL_OPTIONS=-Djava.awt.headless=true`. Without that local macOS harness setting the JVM aborts in AppKit registration before test completion, so a non-headless full run is not claimed green.
- [x] **DET-E2E-279 — Trace and judges consume the durable campaign account once.** A public default-checkpointed two-iteration researcher exposes its ordered immutable records plus bounded claim/completion/checkpoint/yield/resume evidence through the evaluation trace API; effect identities remain while result payloads do not leak. Terminal judge construction reads those records directly from the durable projection before asynchronous trace publication, and a reasoning judge's typed iteration evidence identifies the failed first iteration before its repair. Duplicate-score detection reads only the existing tick tag and an atomic CAS preserves exactly one verdict for `[sheet-id node-id tick-id judge-name]` even when two commands are forced to observe no prior score concurrently. Verified by `rr17_trace_judge_evidence_test.clj` at 7 tests/21 assertions, the broadened trace/evaluation aggregate at 129/679, the checkpointed researcher namespace at 36/315, and the standalone `orc-evaluation`-compatible subset at 37/208, all with zero failures or errors.
- [x] **DET-E2E-280 — Classification is one durable fact per campaign.** A public default-checkpointed campaign that yields across multiple quanta classifies exactly once, persists the exact structural and behavioral classifier payload, and supplies that same payload to every resumed provider turn. A real SQLite close/reopen with fresh runtime state reuses it without another classifier or assignment effect. Sequential and concurrent assignment attempts for the same `[source-sheet-id source-tick-id]` occurrence retain the first class, append one event, increment every current occurrence counter once, and replay as a no-op; a historical conflicting duplicate stream still yields the original model-seen classification in the run envelope. Different ticks on one sheet remain independent. Verified through the public `sheet/execute` boundary, ontology commands and projections, and a real SQLite crash after the atomic classification outcome append but before checkpoint publication: fresh runtime state reused the exact durable classifier context, both classifiers ran once total, the provider ran once after recovery, and one assignment survived. The focused RR-18 set passed 3 tests/35 assertions, the checkpointed researcher namespace passed 38/342, and the bounded/checkpointed aggregate passed 70/579. The complete two-project `orc-service` brick passed with exit 0 in 58 minutes 42 seconds under `-J-Djava.awt.headless=true`; its PDF/MCP namespace passed 10 tests/74 assertions in each project graph. Two preceding non-headless attempts aborted in macOS AppKit registration (`JRSAppKitAWT`/`NSApplicationAWT`/`AWTStarter`) rather than reporting a Clojure test failure, so no non-headless full-run success is claimed. Independent inspection found `1 obligations, 1 covered, 0 uncovered`, no weakened generated test, and no unresolved RR-18 divergence. RR-19 separately owns moving recurrence from classification to terminal outcome.
- [x] **DET-E2E-281 — Recurrence is one verdict-qualified occurrence, not classification intent.** A classified public default-checkpointed researcher campaign advances tree-class recurrence exactly once only when it reaches success, failure, or timeout. Blocked, cancelled, and abandoned campaigns advance no consolidation, promotion, coherence, or judging gate; completed immutable iteration evidence remains inspectable and is still available to later reflection. Sequential, repeated-delivery, recovery, and forced concurrent attempts for one `[source-sheet-id source-tick-id]` retain one class/verdict occurrence, while another tick remains independent. Failed campaigns count toward recurrence and their judge evidence can lower the quality axes. Every gate report's occurrence value equals the number of verdict-qualified campaigns, not the number classified or yielded. Verified through the public `sheet/execute` boundary (cancellation and parent abandonment record no occurrence; a real SQLite close/reopen recovery yields one success occurrence), the ontology command, processor and projections, raw event reads, a forced same-completion CAS race, and an adversarial probe set that exposed and fixed one admission defect (a stray completion after a `:blocked` terminal could become a verdict; the node's first terminal completion is now the only verdict). The RR-19 namespace passed 13 tests/53 assertions, the repaired CC-23 namespace 7/67, the ontology brick passed in both project graphs, and the complete two-project `orc-service` brick passed with exit 0 in 76 minutes 42 seconds under `-J-Djava.awt.headless=true`. Independent inspection found `4 obligations, 4 covered, 0 uncovered`, no weakened generated test, and no unresolved RR-19 divergence; the coherence shape ratio's success-only numerator remains RR-20/RR-21's tracked gap.
- [x] **DET-E2E-282 — The worked pattern is keyed on outcome and shape.** A classified public default-checkpointed researcher campaign whose scripted provider emits a tree shape that fails and then a repaired shape that succeeds records the repaired shape as the class's worked pattern (its exact source text, corroborated by the campaign's verdict occurrence) and the first shape as a failed shape, with neither claim displacing the other; a class that succeeds with two shapes keeps both; a later failure never displaces an earlier proven shape; a failed-only class offers no pattern and cannot harvest; a verdict corroboration is counted on the shape's claim and adds to its support; a bookend is attributed to its own occurrence, never to a sibling turn on the same static host sheet. Verified through the public `sheet/execute` boundary, the bookend and occurrence commands, the registered enrichment and corroboration processors, the claim set and the assembled description. Verified through the public `sheet/execute` boundary with a scripted provider whose first quoted tree genuinely failed Phase-2 execution and whose repaired tree succeeded: both bookends, both shaped iteration records, one success verdict occurrence, the repaired shape's `:strength` claim (exact source, `:verdict-corroborations` 1), the first shape's `:weakness` claim, `harvest-body` and the assembled strength entry were read back (1 test / 34 assertions); the propagated namespace passed 6 tests / 23 assertions from 15 failures at RED; the processor-level corroboration, occurrence-resolution and selector-ranking namespaces, the CV-2/CC-6 seams and the ontology claim/harvest/reranker seams passed 108 / 451; the ontology brick passed 653 / 3717 in each owning graph; and the complete two-project `orc-service` brick passed with exit 0 in 69 minutes 28 seconds under `-J-Djava.awt.headless=true` (121 namespaces, 1041 tests / 5816 assertions per graph). Independent inspection found and returned two defects before closure (a swallowed reducible error in the corroboration writer; support-only ranking that let a re-emitted bare artefact win), both fixed test-first; `2 obligations, 2 covered, 0 uncovered`, no weakened generated test, no unresolved RR-20 divergence; the terminal winning-shape narrowing is RR-21's and the R-Inject pattern truncation is RR-22's. A harvest copies its class's claims, so the harvest body carries no worked pattern and the selector that chose it is removed (no consumer read its output); the lifecycle proof reads the assembled strengths, and ranking a corroborated shape ahead of a more often re-emitted bare artefact is an open item.
- [x] **DET-E2E-283 — Convergence is measured over winning shapes and reported before it gates.** For a tree-class, the coherence measure counts one winning shape per successful campaign (the terminal successful shape, in durable order), reports distinct successful terminal shapes divided by successful campaigns, keeps failed, timed-out, cancelled and abandoned campaigns off both sides of the ratio, does not penalise a repairing campaign for the shapes it abandoned, distinguishes `not-measurable` from `rejected`, never blocks promotion, and records one durable `shape-coherence-reported` fact per verdict occurrence so the observed distribution can be read back for calibration. Verified through the RR-19 occurrence and RR-20 bookend commands, the registered harvest check processor, the gate report and the durable report events. Verified through the RR-19 occurrence and RR-20 bookend commands, the registered harvest check processor driven both live and once-per-occurrence in durable order, the gate report and the durable `shape-coherence-reported` events (bounded to each report's own occurrence by `source-occurrence-event-id`): the propagated namespace passed 6 tests / 37 assertions from 35 failures at RED; the orchestrator's adversarial probe (superseded successes, a final failed bookend, fingerprintless successes, idempotent re-delivery, cancelled campaigns, a twelve-campaign class) passed 5 / 12; the combined RR-21/RR-19/RR-20/harvest/consolidator set passed 126 / 576; the ontology brick passed 660 / 3770 in each owning graph; and the complete two-project `orc-service` brick passed with exit 0 in 54 minutes 45 seconds under `-J-Djava.awt.headless=true` (121 namespaces, 1041 tests / 5816 assertions per graph). Independent inspection found and returned one defect before closure (report values computed at processing time rather than as of the occurrence), fixed test-first with a deterministic backlog test; `2 obligations, 2 covered, 0 uncovered`, no weakened generated test, no unresolved RR-21 divergence; the calibrated blocking threshold remains a later, data-driven decision.
- [x] **DET-E2E-284 — Offered patterns are whole and declare their key bindings.** A worked pattern reaches the model as its exact, complete source with no truncation of any length; the assembled strength entry additively declares the keys the pattern reads (its external inputs), writes and outputs, derived from that exact source and absent when the source does not parse or its code was elided; the R-Inject rendering names those bindings as advice to rebind, never as a mandate; and a default-checkpointed researcher shown the pattern can emit it rebound to different keys with the same shape fingerprint and succeed. Verified through the claim command and assembled description, the public R-Inject prompt seam, and a scripted-provider campaign through `sheet/execute`. Verified through the claim command and assembled description (bindings derived from the exact source, additive fields, absent for elided or unparseable code), the public R-Inject prompt seam (a 6,000-character pattern rendered whole with no truncation marker; a bindings line offered as advice, never a mandate), and a scripted-provider default-checkpointed researcher through `sheet/execute` that copies the offered pattern byte-for-byte (identical shape fingerprint) and bridges its declared output to the task's own key: contract namespaces 4 tests / 23 assertions from 14 failures at RED, the live adopt proof 1 / 11, the orchestrator's adversarial probe 2 / 21, the surrounding seams 50 / 565, the checkpointed researcher namespace 39 / 352, the ontology brick 662 / 3786 in each owning graph, and the complete two-project `orc-service` brick exit 0 in 71 minutes 9 seconds under `-J-Djava.awt.headless=true` (123 namespaces, 1044 tests / 5834 assertions per graph). Independent inspection fixed two binding-derivation gaps test-first (`:from` reads; duplicate keys); `0 obligations, 0 covered, 0 uncovered` (no generated obligation), no weakened test, no unresolved RR-22 divergence.
- [x] **DET-E2E-285 — The hot evidence queries are tag-scoped.** The promotion path, the reflection gather, the coherence measure and the composite duplicate check read by tag (occurrence pair or class) rather than by type alone; the tree bookend carries a `source-tick` tag naming the campaign that produced it; scoped results equal an independent unscoped reference over a multi-class store; and the events materialised by those reads do not grow when the store gains unrelated campaigns, demonstrated at two store sizes with an injected counting read seam. Verified through the bookend emit command (now tagged `[:source-tick …]`), the scoped harvest, reflection, corroboration and evaluation reads, the `:tree-class` branch of the consolidation total under the read model's own query scope (Grain keys the projection cache by scope), and an injected counting read seam: the promotion path, reflection gather and coherence measure materialise 6 / 24 / 15 events at both a 12-campaign and a 30-campaign store where the unscoped tree measured 48 / 48 / 36 growing to 120 / 120 / 90; scoped results equal test-side unscoped references; the contract namespace passed 5 tests / 14 assertions from 5 failures at RED, the surrounding set 194 / 774, the orchestrator's probe 4 / 14 (cache isolation, legacy-replay opt-in, duplicate refusal, per-campaign scoping); the ontology brick passed 667 / 3800 in each owning graph; and the complete two-project `orc-service` brick passed with exit 0 in 71 minutes 5 seconds under `-J-Djava.awt.headless=true` (124 namespaces, 1045 tests / 5839 assertions per graph). The first full brick run exposed one defect outside the slice — the RR-17 trace assembler ordered researcher events by rendered timestamp strings — fixed test-first (`order-researcher-events` sorts by durable event id; unit test `trace_researcher_event_order_test.clj`) before the rerun. `0 obligations, 0 covered, 0 uncovered` (no generated obligation), no weakened test, no unresolved RR-23 divergence.
- [x] **DET-E2E-286 — Behaviour mints carry iteration provenance.** A behaviour minted from a researcher campaign through the sandbox's `mint-behavior!` records the iteration, the attempt ordinal and the ownership epoch that minted it on the durable minted event; a public accessor distinguishes a first-attempt mint from a late fallback; a replayed iteration (the same logical action minted again) yields one minted event, one description and one derived concept id; and the derived mint identity is stable across attempts and replays. Verified through the real sandbox `mint-behavior!` under the landed durable-effect options, the mint command and `behavior-mint-provenance`: the minted event carries the iteration, attempt ordinal and ownership epoch; the accessor distinguishes a first attempt (ordinal 0 on epoch 1) from a late fallback and answers nil for hand-authored, harvested or pre-slice mints; a replayed logical action yields one minted event, one description and one derived id; the contract namespace passed 5 tests / 30 assertions from 4 failures at RED (replay, identity and structural cases already green), the surrounding seams 107 / 779, the orchestrator's probe 3 / 6 (pre-slice mint, replay-vs-winner provenance, handler re-delivery); the ontology brick passed 668 / 3803 in each owning graph; and the complete two-project `orc-service` brick passed with exit 0 in 69 minutes 25 seconds under `-J-Djava.awt.headless=true` (125 namespaces, 1050 tests / 5869 assertions per graph). `2 obligations, 2 covered, 0 uncovered` (both at their schema seams), no weakened test, no unresolved RR-24 divergence.
- [x] **DET-E2E-287 — Documentation tells the truth about the campaign model.** No live code comment, docstring or doc describes the idempotency key as provider deduplication; the executor states the key's real purpose (recognising an already-dispatched call on resume) and references ADR 0004; harvest is documented as shipped and recurrence as counted at the campaign's verdict; the tree-generated event's documented cadence is once per campaign; the tree-class counter is described as ticking on verdict occurrences; and the docs describe coherence over winning shapes (report-only) and patterns offered whole with declared key bindings. Verified by a durable grep contract over live code and docs (historical records exempt) plus review against the RR-19 … RR-24 verification sections. Verified by the contract namespace at 4 tests / 15 assertions from 12 failures at RED, strengthened during inspection to catch the per-Phase-1-emit phrasing that survived in the evaluation component's Gap-7b grader and `docs/EVALUATION-COMPONENT.md` (shown RED on the old text, then rewritten); the verdict enumeration, executor wording and a dangling ADR citation were corrected by the orchestrator; the ontology brick passed 668 / 3803 in each owning graph; the complete two-project `orc-service` brick passed with exit 0 in 88 minutes 46 seconds under `-J-Djava.awt.headless=true` (127 namespaces, 1055 tests / 5897 assertions per graph); the evaluation brick, whose grader docstrings changed, passed 115 / 454 with exit 0. `0 obligations, 0 covered, 0 uncovered` (prose-only slice), no weakened test, no `.allium` change, no RR-25 divergence.
- [x] **DET-E2E-288 — Two workers race one frontier; one epoch wins.** One recovery start delivered to two execution workers on one store yields exactly one `:rlm/researcher-frontier-claimed` for the epoch; the losing worker dispatches no provider call, checkpoints nothing and completes nothing; a late write on the unclaimed epoch is fenced by the durable frontier. Verified by `det-e2e-288-two-workers-race-one-frontier-one-epoch-wins` (a second `tp/start` of the leaf-execution processor on the same store and pubsub, both workers held at a barrier before `:sheet/claim-researcher-frontier`; 13 assertions, green three times focused and inside the full `orc-service` brick).
- [x] **DET-E2E-289 — Streaming forwarding never occupies the engine's dispatch pool.** Forwarding a durable event into subscriptions runs on a dedicated thread: the recorded forwarding thread is never a dispatch-pool thread, and while the tap's subscription path is held blocked no dispatch-pool thread carries a tap frame and a workflow still executes to completion; the held envelope arrives once released. Verified by `rr27_streaming_tap_thread_test.clj` (RED under the go-loop on both discriminating assertions, GREEN on the dedicated thread) and by the hardened `det-e2e-278`, whose wait inside the tap is now bounded and asserted; the complete two-project `orc-service` brick passes with exit 0 in 88 minutes 34 seconds under `-J-Djava.awt.headless=true` with a 3 GB heap cap (130 namespaces, 1062 tests / 5933 assertions per graph, 0 failures, 0 errors).
- [x] **DET-E2E-290 — The code declares exactly the node lifecycle the spec declares.** A node-trace record with the retired `skipped` status is rejected by the schema, and the trace-summary query result carries no skip count. Verified red-first by `rr26_node_trace_status_test.clj` (a skipped record now asserted rejected; RED while the enum admitted it) and `node-stats-result-carries-no-skip-count-test` (the real node-stats query over a real execution; RED while the tally still wrote a zero); the complete two-project `orc-service` brick passes with exit 0 in 58 minutes 15 seconds under `-J-Djava.awt.headless=true` with a 3 GB heap cap (130 namespaces, 1060 tests / 5924 assertions per graph, 0 failures, 0 errors). `2 obligations, 2 covered, 0 uncovered`, no weakened test, no `.allium` change.
- [x] **DET-E2E-291 — One evaluation path: the event-driven judge runtime.** The synchronous single-trace and batch evaluators, the all-judges aggregate and their four never-dispatched command and event schema declarations no longer exist (an existence test pins each absence, RED before each deletion), no hardcoded score threshold remains in the evaluation component, and the per-judge `evaluate-single` plus the live runtime are unchanged and green. The gated real-model end-to-end test's judging phase now enables the living-description opt-in, executes the triage workflow and reads back the emitted `:judge/score-emitted` events; it was run live once against OpenRouter after the rewrite (1 test / 60 assertions, exit 0; three judges scored with non-blank feedback). Evaluation brick 10 namespaces, 119 tests / 487 assertions; the complete two-project `orc-service` brick 130 namespaces, 1060 tests / 5924 assertions per graph, 0 failures. `3 obligations, 3 covered, 0 uncovered`, no weakened test, no `.allium` change; the dormant ontology consumer of the deleted evaluator's event is raised as a grill question, not deleted.
- [x] **DET-E2E-292 — Default judges carry dimension-specific feedback the ontology can classify.** Every score a default LLM judge emits on the live processor path carries one dimension named with the judge's tier-1 rubric name, built from the judge's own evidence lists and carrying its score; the heuristic-structural and custom judges are unchanged; every emitted event validates against the score schema; and each default judge's dimension name maps to a failure concept in the ontology classifier. Verified red-first per judge through the live path in `rr30_default_judge_dimensions_test.clj` (stubbed provider, read-back of the emitted event) plus the cross-component classifier guard, and live twice against OpenRouter through the gated end-to-end test (the first run exposed the name mismatch and failed in classification; the second passed, 1 test / 64 assertions, with three named dimensions classifying to real failure concepts). On the final tree the complete two-project `orc-service` brick passes with exit 0 in 57 minutes 49 seconds under `-J-Djava.awt.headless=true` with a 3 GB heap cap (130 namespaces, 1060 tests / 5924 assertions per graph, 0 failures, 0 errors), and the evaluation brick passes in both of its projects, `orc` and `orc-evaluation` (11 namespaces, 126 tests / 531 assertions per project, 5 minutes 45 seconds) — the first time the `orc-evaluation` project has resolved and run, after its `cat/schema-util` pin was aligned with the other projects. `3 obligations, 3 covered, 0 uncovered`, no weakened test, no `.allium` change.
- [x] **DET-E2E-293 — Judges see the node's resolved reads and its declared criteria.** A judge attached to a workflow node that declares reads receives those reads' resolved values as its inputs (through the value log, from the completion's recorded read keys and sources); a completion that records no reads still yields the direct inputs or the started event's inputs; the started-event reach-back is scoped to the tick; and an LLM judge whose configuration declares `:criteria` is invoked with an instruction carrying that criteria verbatim, while a judge without criteria composes a byte-identical instruction. Verified red-first through a real executed workflow with a stubbed provider and a captured judge invocation (`rr31_judges_see_resolved_reads_test.clj`), two guards beside the Gap-7 reach-back tests, and one criteria test per judge; The gated real-model end-to-end test was run live once after the change (1 test / 64 assertions, exit 0): the grounding judge now cites the ticket's own content ("The ticket mentions a billing error; … a password reset issue") where it previously reported an empty source. On the final tree the complete two-project `orc-service` brick passes with exit 0 in 71 minutes 34 seconds under `-J-Djava.awt.headless=true` with a 3 GB heap cap (130 namespaces, 1060 tests / 5924 assertions per graph, 0 failures, 0 errors), and the evaluation brick passes in both of its projects (135 tests / 549 assertions per project, 0 failures). `2 obligations, 2 covered, 0 uncovered`, no weakened test, no `.allium` change.
- [x] **DET-E2E-294 — The automatic trace-evaluated feeder is gone and the classifier never emits a URI-less failure.** No processor subscribes to `:evaluation/trace-evaluated` and no code reads it; the pattern-discovery reader and its command no longer exist; `classify-evaluation` skips a low-scoring dimension whose name is outside the dictionary and every failure it returns carries a `failure:` URI; the static ontology's dimension lookup and the classifier answer from one dictionary. Verified red-first by `rr32_no_trace_evaluated_feeder_test.clj` (existence, classifier and parity cycles, each RED before its change). On the final tree (RR-32 and RR-33 together, nothing else in flight) the complete two-project `orc-service` brick passes with exit 0 in 67 minutes 28 seconds under `-J-Djava.awt.headless=true` with a 3 GB heap cap (130 namespaces, 1060 tests / 5924 assertions per graph, 0 failures, 0 errors); the evaluation brick passes in both of its projects (143 tests / 573 assertions per project); and the ontology brick passes in each owning project graph run as its own JVM (78 namespaces, 675 tests / 3823 assertions each, 0 failures). `4 obligations, 4 covered, 0 uncovered`, no weakened test; the two dead spec rules were tended out under grill decision D6.
- [x] **DET-E2E-295 — Judges are told the producer's contract.** Every default LLM judge's module and instruction describe the response as the producer's declared output fields, one value per field, with the field set fixed by the workflow's typed blackboard; the task a judge is told is the node's instruction when present, else the judge's declared criteria, else a sentence naming the node's declared writes, never an empty string. Verified red-first per module description and for the criteria fallback (`rr33_judges_told_the_contract_test.clj`), with the write-keys fallback and the instruction-wins guard pinned; RR-31's byte-identical guards hold. The gated real-model end-to-end test was run live once on the final tree (1 test / 62 assertions, exit 0): the instruction-following judge scored the sentiment node 1.0 with "followed the output format as instructed" where it had scored 0.5 for "a JSON object, not a single word"; overall 0.833 from 0.583; the one remaining failure is the grounding judge's genuine critique that the category ignored the ticket's second issue. On the final tree (RR-32 and RR-33 together, nothing else in flight) the complete two-project `orc-service` brick passes with exit 0 in 67 minutes 28 seconds under `-J-Djava.awt.headless=true` with a 3 GB heap cap (130 namespaces, 1060 tests / 5924 assertions per graph, 0 failures, 0 errors); the evaluation brick passes in both of its projects (143 tests / 573 assertions per project); and the ontology brick passes in each owning project graph run as its own JVM (78 namespaces, 675 tests / 3823 assertions each, 0 failures). `2 obligations, 2 covered, 0 uncovered`, no weakened test, no `.allium` change.

### Crash, scale, and performance qualification

These obligations use a deterministic provider/tool/child fixture so measured
engine overhead is not obscured by network latency. Performance runs must record
warm-up count, sample count (at least 30 measured samples), p50/p95/p99, event and
byte counts, store/runtime configuration, JVM/OS/CPU metadata, and raw samples.
Paired checkpointed and non-checkpointed runs use the same process and fixture.
Correctness tests use barriers or controlled time; they must not assert behavior
by racing wall-clock sleeps. Initial relative guardrails below are deliberately
generous and must be tightened from the first reproducible pre-implementation
baseline rather than relaxed after implementation.

- [ ] **DET-E2E-242 — Exhaustive researcher crash-window matrix.** Inject termination immediately before and after durable intent, provider completion, tool completion, child dispatch, child completion, external-boundary commit, iteration checkpoint, yield, resume claim, node completion, and parent continuation; repeat recovery at least three times at every boundary and prove one logical action, no lost committed state, no repeated completed effect, and one terminal outcome.
- [ ] **DET-E2E-243 — Checkpoint latency and write-amplification benchmark.** Across no-action, provider-only, tool-only, child-only, and mixed iterations, report per-checkpoint and per-quantum p50/p95/p99 plus event/append/byte counts. The checkpointed fixture's engine-only p95 may not exceed twice the paired non-checkpointed p95, and durable records must grow linearly with completed boundaries and iterations rather than with replay or resume count.
- [ ] **DET-E2E-244 — Yield-to-resume latency benchmark.** Measure durable checkpoint commit → `:running` observation → next-frontier ownership for one- and multi-iteration quanta under idle and contended execution. Report each segment separately; p95 continuation latency may not exceed twice the paired ordinary durable-node dispatch p95, excluding configured polling delay.
- [ ] **DET-E2E-245 — Process-restart recovery latency benchmark.** Stop the runtime at each recoverable frontier, start a fresh runtime against the same persistent store, and measure process-ready → campaign-discovered → frontier-owned → useful-work-resumed. Recovery p95 may not exceed the configured recovery scan interval plus twice the paired ordinary durable dispatch p95; no caller resubmission is permitted.
- [ ] **DET-E2E-246 — Campaign growth and replay scaling benchmark.** Run 1, 10, 100, and 1,000 deterministic iterations with representative history and sandbox deltas; measure event count, stored bytes, live projection cost, cold replay time, trace-query time, and memory. Growth must be linear in committed iterations/actions, and doubling campaign size must not produce superlinear event, byte, or replay amplification beyond recorded measurement tolerance.
- [ ] **DET-E2E-247 — Concurrent researcher throughput and fencing benchmark.** Run increasing independent campaign concurrency plus deliberate duplicate recovery contention on one campaign; report throughput, queue time, p95/p99 continuation latency, claim conflicts, and duplicate dispatch count. Independent campaigns must continue making progress, one frontier owner must win, and duplicate provider/tool/child dispatch remains zero.
- [ ] **DET-E2E-248 — Large sandbox and referenced-value benchmark.** Checkpoint and recover values below, at, and above the externalization threshold, including many small variables and one large structured value; report checkpoint, hydration, replay, trace-query latency, bytes, and heap growth. Canonical references must prevent repeated large payload copies and preserve exact values across cold recovery.
- [ ] **DET-E2E-249 — Deadline accuracy and cancellation-drain measurements.** With a controllable provider, tool, and child, measure observed termination against provider, iteration, Phase-2, campaign, and workflow deadlines at below/equal/above boundaries. Report overshoot distributions and cancellation-drain time separately; no deeper action may start after its effective deadline and no late write may land after terminal fencing.
- [ ] **DET-E2E-250 — Non-checkpointed compatibility performance regression.** Run the existing recursive researcher suite and representative benchmark tasks with checkpointing absent, comparing status, outputs, action counts, usage, event shape, p50/p95/p99 duration, and throughput against the pre-change baseline. The compatibility path may not acquire checkpoint events or more than a 10% p95 engine-only latency regression.
- [ ] **DET-E2E-251 — Researcher recovery soak and resource-bound test.** Over repeated long campaigns, forced restarts, timeouts, terminal blocks, cancellations, and duplicate resumes, track live futures/threads, recovery claims, subscriptions, child ticks, event growth, heap, and completion counts. After every campaign settles, process-local resources return to the recorded idle envelope, no child remains orphaned, and no metric grows with recovery-cycle count alone.

### Gated live qualification

These tests complement rather than replace deterministic recovery coverage. They
use a pinned real provider/model, retain durable provider provenance and usage,
and assert structural outcomes instead of exact model prose. They remain gated
from ordinary offline test runs and record model, provider, date, latency, token
usage, trace identity, and persistent-store configuration with every result.

- [x] **DET-E2E-252 — Real-model checkpointed multi-iteration journey.** A pinned OpenRouter model performs at least two Phase-1 iterations across separate work quanta, observes its prior durable sandbox/history, emits a valid final value, and leaves ordered immutable iteration records, superseding resume state, yields, resumes, one completed provider claim per iteration with latency/usage, and one terminal trace after projection replay. Verified live in the pull-request gate (15 assertions).
- [ ] **DET-E2E-253 — Real-model generated-child recovery journey.** A pinned model emits Phase-2 work, receives its durable result in a later Phase-1 quantum, and finalizes from that evidence; interruption after child completion and before parent incorporation reuses the same child tick and provider-backed child result without repeating completed child work.
- [ ] **DET-E2E-254 — Live checkpoint-safe tool idempotency journey.** A consumer-owned persistent tool implementation declares checkpoint safety, records the ORC idempotency key, performs one externally visible mutation, and returns a result used by a real model; interruption and repeated recovery deliver the same key and produce one mutation, while trace and checkpoint evidence retain every attempt.
- [x] **DET-E2E-255 — Real process restart with live provider work.** Run the researcher in a separate JVM against a persistent event store, stop that JVM after a real provider-backed iteration checkpoint, start a clean JVM without resubmitting the workflow, and prove automatic continuation reaches a valid terminal result with the same campaign, tick, deadline, usage, and prior iteration evidence. Verified live against a pinned real model (`google/gemini-3.6-flash` on OpenRouter) with a SIGKILL rather than a graceful stop, which is strictly stronger than this obligation's wording. A default-checkpointed recursive researcher ran in its own JVM against a SQLite store on disk (WAL); an independent `sqlite3` reader polled that store and, once it held one durable `:rlm/researcher-iteration-recorded` and one `:rlm/researcher-resume-state-saved`, the process was killed with `kill -9` and confirmed gone (`pgrep -f` returned no survivors). The store at the kill held 39 events: iteration 0 complete with its provider claim `:completed` in epoch 1, and iteration 1's provider claim still `:claimed` in epoch 2 — a genuinely unresolved in-flight call. A clean JVM then opened the same store and started only the ordinary runtime (processors plus the periodic recovery trigger) with NO resubmission. Automatic continuation finished the campaign: terminal `:success` on the same tick identity `4902444d-3a8b-4619-8706-6f70417a4259` with the answer `ABCDE`, the same absolute campaign start and deadline, and iteration 0's record byte-identical across the process death. Recovery claimed epochs 3, 4, 5 and 6 (one per resumed quantum) and the killed epoch-2 logical action was re-dispatched as a NEW physical attempt in epoch 3 — the only duplicate provider spend across the kill, attributable to exactly one epoch transition. Iteration indices stayed contiguous with no duplicate, and no succeeded child was repeated. Durable provenance for iteration 0: provider latency 2,827 ms, usage 6,200 prompt / 353 completion / 6,553 total tokens. Full report: scratchpad `RR26-seam8-live-kill-report.edn`.
- [x] **DET-E2E-256 — Live provider timeout and recovery evidence.** Exercise a pinned provider with a deliberately constrained provider or iteration deadline, accepting either completion within budget or a truthful timeout according to the observed boundary; in both cases completed prior iterations, provider provenance, latency, usage when supplied, and terminal/retry evidence remain durable and reconstructable. Verified live against the pinned real model (`google/gemini-3.6-flash` on OpenRouter) with `:provider-ms` set to 1,200 ms, deliberately tighter than the model's observed ~2.8 s turn, against a SQLite store. **This run found a real defect and it is fixed.** A checkpointed provider call is bounded by TWO deadlines derived from the same live remainder — ORC's own `bounded-call` deadline and the request timeout ORC hands the transport — and they classify differently: ORC's timer yields `:timeout-kind :provider` and retries the iteration from its checkpoint, while the transport's timer raises an exception whose cause chain reaches ORC already flattened to a string by the provider library (measured: the chain ends at a wrapper carrying only a message, the timeout type itself is gone), so nothing structural identifies it as a deadline expiry and it terminated the campaign as a `provider-failure` with the retry budget unspent. The first live run recorded exactly that: consecutive attempts on one campaign classified `:timeout` at 1,226 ms and `:failure` at 1,213 ms, terminal `:failure` after 2 of 3 configured attempts — a direct violation of `@invariant TimedOutIterationRetriesFromCheckpoint`. Reproduced deterministically, then fixed by making ORC's own deadline fire strictly first (`provider-classification-lead-ms`, capped at a tenth of the budget); the transport keeps the EXACT live remainder because it is the outer bound and must never outlive the enclosing workflow (`det-e2e-268` pins that and still passes). The live re-run now records three attempts (ordinals 0, 1, 2 — the full configured budget), every one `:timeout` with `:error-class provider-timeout`, and terminates the campaign as `:timeout` with `:terminal-reason :timeout`, matching the invariant exactly. Completed prior iterations, provider provenance, latency and usage remain durable throughout; the durable terminal agrees with the caller's result on every run. Reproduction and guard: `rr26_provider_timeout_classification_test.clj` (4 tests / 14 assertions, RED at 7 failures before the fix).
- [ ] **DET-E2E-257 — Live checkpointed versus compatibility benchmark sweep.** Run representative recursive-RLM tasks in checkpointed and non-checkpointed modes with pinned models and identical inputs; record success/quality gates, total and per-phase latency, tokens, provider calls, child ticks, iterations, checkpoint events, and trace completeness. Checkpointing may add orchestration overhead but must not duplicate completed model/tool/child work or regress the established task-quality acceptance gates.

## Recommended complex tranche

- [x] DET-E2E-165 — Delegate-configured child retick budget and trace accounting
- [x] DET-E2E-166 — Late-loaded application function through background execution
- [x] DET-E2E-167 — Durable delegated-child completion delivery and duplicate wake safety
- [x] DET-E2E-168 — A running condition after a successful durable delegate schedules the next root iteration and reaches downstream work
- [x] DET-E2E-169 — Three visits to a delegate create distinct durable children, preserve per-invocation trace inputs and outputs, deliver each completion exactly once, and survive recovery between child completion and parent continuation

## Delegate-specific completeness tranche

This tranche is the canonical inventory for the complete public and durable
`:delegate` surface. Existing delegate-shaped tests elsewhere in this checklist
remain useful, but an item below stays unchecked until its full prediction is
exercised through the public command/event/projection boundary. Tests must inspect
the child as well as the returned parent result; a parent-only assertion cannot
prove isolation, lineage, terminal fencing, or durable recovery.

### Authoring, validation, and versioning

- [x] **DET-E2E-171 — Delegate DSL and durable configuration round-trip.** Build a delegate with target, ordered reads/writes, timeout, maximum ticks, and both ontology-inheritance values; verify the authored definition, durable node projection, export, DSL render/evaluation, import, and rebuilt definition preserve every value exactly, including empty reads/writes and omitted optional limits.
- [x] **DET-E2E-172 — Delegate target validation matrix.** Through the public build/configuration boundary, reject an omitted target, a non-UUID target, an unknown target sheet, and a target visible only in another tenant; each rejection names the target concern and emits no delegate-configuration event.
- [x] **DET-E2E-173 — Delegate node-kind and mapping validation matrix.** Reject delegate configuration applied to a non-delegate node, unknown parent read keys, unknown parent write keys, duplicate mapping keys if unsupported, zero/fractional/negative maximum ticks, and zero/negative timeout if unsupported; accepted boundary values survive projection unchanged.
- [ ] **DET-E2E-174 — Delegate authorization and tenant scoping.** Unauthenticated configuration/execution is denied, an authenticated tenant cannot target or query another tenant's workflow or child execution, and identical sheet/tick identifiers in two tenants remain independent in events, projections, traces, and outputs.
- [x] **DET-E2E-175 — Parent version freezes delegate configuration.** Publish a parent, then change its delegate target/mappings/limits in draft; published execution retains the published configuration while forced-draft execution uses the changed configuration, with each trace identifying the version actually executed.
- [x] **DET-E2E-176 — Delegated target version selection.** Execute against a target with distinct draft and published behavior under every supported selection mode; the child runs exactly the selected immutable version, records that version in its trace, and a concurrent target publish cannot change an already-started child.

### Blackboard contract and value transport

- [x] **DET-E2E-177 — Exact delegate input allowlist and child isolation.** Seed mapped and unmapped parent values, have the child inspect its complete public inputs, and prove it receives exactly the declared reads—no parent-only, sibling, internal execution-context, or prior-invocation values—while the parent retains its original state.
- [x] **DET-E2E-178 — Exact delegate output allowlist.** Have the child produce declared and undeclared values, including a key already present in the parent; prove only declared writes cross the seam, undeclared child values remain queryable only on the child, and unrelated parent values and versions are unchanged.
- [x] **DET-E2E-179 — Empty delegate contract.** A child invoked with no reads and no writes executes once and can succeed, fail, time out, or be cancelled without leaking child blackboard values or inventing parent writes.
- [x] **DET-E2E-180 — Structured, optional, nil, and externalized delegate values.** Vectors, nested maps, map-of values, an absent optional key, an explicit nullable value where valid, and a value above the file-store threshold cross both directions exactly; public results hydrate transparently and durable events/projections retain canonical references rather than inline large bytes.
- [x] **DET-E2E-181 — Delegate read/write provenance.** Parent write attribution becomes the child's exact input source, the delegate completion records its real mapped inputs and child-derived output sources, and the downstream parent consumer resolves the delegate write as its source across live projection and replay.
- [ ] **DET-E2E-182 — Delegate input contract rejection.** Missing required child inputs, child-schema type mismatches, and structurally invalid nested inputs fail before child work executes; the parent, delegate node, and child expose consistent failure evidence and no output write occurs.
- [x] **DET-E2E-183 — Delegate output contract rejection.** A successful child executor that omits a required mapped output, returns nil for a non-nullable output, or returns a schema-invalid output cannot publish that value to the parent; failure evidence identifies the child output contract and downstream parent work does not execute.

### Terminal outcomes and state-machine integrity

- [x] **DET-E2E-184 — Delegate success transition.** A running invocation reaches success exactly once; parent result, delegate node, child execution, invocation projection, completion event, trace detail, and mapped outputs all agree, and no later event can move any terminal record.
- [x] **DET-E2E-185 — Delegate failure transition.** A deterministic child exception reaches failure exactly once with structured error propagation; the parent and delegate fail, the child remains queryable, pre-existing parent state is uncorrupted, and fallback recovery—when structurally present—runs once without converting the child trace to success.
- [x] **DET-E2E-186 — Delegate partial-child semantics.** A child terminating `:partial` exercises the documented mapping to delegate-node and parent control-flow status, transfers only contractually permitted partial values, preserves failed-item evidence, and never fabricates delegate-invocation status outside its declared state machine.
- [ ] **DET-E2E-187 — Delegate blocked-child semantics.** A child requesting `:blocked` exercises the documented delegate/parent status mapping, persists the blocking request and resumable lineage, emits no premature terminal completion, and transfers outputs only when the resumed child legitimately completes.
- [x] **DET-E2E-188 — Delegate timeout transition and child termination.** A node-local timeout produces one timeout transition for the invocation, delegate, child, and parent as specified; elapsed time is bounded using controllable synchronization rather than scheduler-sensitive sleep thresholds, and the complete child trace is queryable.
- [x] **DET-E2E-189 — Delegate terminal-state immutability.** For success, failure, timeout, and cancellation, replay duplicate, reordered, and conflicting late terminal stimuli; each invocation retains its first legitimate terminal state, one completion, one output set, and no outbound transition from terminal state.

### Budgets, cancellation, and recursion

- [ ] **DET-E2E-190 — Delegate timeout precedence matrix.** Cover child-node timeout shorter/equal/longer than parent deadline, parent already near deadline, and omitted local timeout; the effective deadline is the minimum applicable budget, terminal evidence identifies the winning boundary, and assertions use barriers/fake time rather than wall-clock races.
- [ ] **DET-E2E-191 — Delegate maximum-tick boundary matrix.** Cover omitted, one, exact-success-boundary, one-short, child-greater-than-parent, and parent-near-exhaustion limits; configured/consumed ticks and terminal reason agree in events and traces, never exceed the effective minimum, and zero work starts after exhaustion.
- [ ] **DET-E2E-192 — Nested delegate budget composition.** Parent → child → grandchild composes tick, elapsed-time, and LLM-call budgets; the smallest boundary wins, all active descendants terminate consistently, aggregated usage is charged once, and no deeper work starts after exhaustion.
- [ ] **DET-E2E-193 — Cancellation before delegate dispatch.** Cancel after the parent delegate becomes runnable but before child dispatch; no child tick, executor call, value, or completion is created, while the parent and delegate expose one durable cancellation-compatible terminal outcome.
- [ ] **DET-E2E-194 — Cancellation during a running delegate.** Cancel while the child is barrier-blocked; root, delegate, child, and nested active descendants terminate consistently, queued work never starts, the caller and stream close promptly, and releasing the barrier cannot create late writes or completions.
- [ ] **DET-E2E-195 — Cancellation racing terminal child completion.** Deterministically order cancellation immediately before and immediately after the child's terminal append; each ordering has one documented winner, exactly one parent-node completion or cancellation outcome, stable live/replay projections, and no hybrid output/status state.
- [ ] **DET-E2E-196 — Self and mutual delegation are bounded.** A workflow delegating to itself and two workflows delegating cyclically terminate at the configured tick/depth/deadline boundary without stack overflow, unbounded child creation, orphaned running traces, or executor/thread leakage.

### Invocation identity, concurrency, and composition

- [x] **DET-E2E-197 — Duplicate dispatch preserves one child identity.** Deliver the same durable parent-node work concurrently and repeatedly before and after child start; exactly one child tick and execution occur, all observers resolve the same identity, and the parent receives one completion.
- [x] **DET-E2E-198 — Distinct delegate nodes targeting one workflow.** Two delegate nodes in one parent target the same child with equal inputs; they receive distinct durable child identities and trace instances, execute independently, and cannot consume each other's terminal delivery.
- [x] **DET-E2E-199 — Later parent visits create fresh invocations.** Revisit one delegate across multiple root iterations with changing inputs; each logical visit creates exactly one distinct child, retains its ordinal and exact IO provenance, and a historical completion cannot satisfy a later visit.
- [x] **DET-E2E-200 — Delegate inside map-each.** Concurrent map items invoking the same delegate retain identity by map index and parent instance, preserve input-aligned output order, respect the map concurrency bound, and expose no cross-item blackboard values or completion delivery.
- [x] **DET-E2E-201 — Truly parallel delegates.** Barrier-controlled sibling delegates are simultaneously active, have distinct child ticks under one correlation identifier, see no sibling-only values, merge non-conflicting outputs exactly once, and obey the surrounding parallel node's success/failure policies.
- [x] **DET-E2E-202 — Nested delegate lineage chain.** Parent → child → grandchild records the exact immediate-parent chain, one root identity, one correlation identity, unique trace and node-instance identities, correct sheet/version at each level, and final value provenance across both seams.
- [ ] **DET-E2E-203 — Delegate composition in sequence and fallback.** A successful delegate advances sequence once; a failing delegate prevents later sequence work; fallback observes delegate failure and tries the next branch once; timeout, blocked, partial, and cancellation statuses follow their explicitly documented composite semantics.

### Durable delivery and recovery windows

- [x] **DET-E2E-204 — Recovery before durable child start.** Interrupt after delegate-node work is durable but before the child-start event; recovery creates exactly one child with the original invocation identity and inputs, then completes the parent once.
- [x] **DET-E2E-205 — Recovery while child is running.** Lose processor/runtime observers while a barrier-blocked child is running, rebuild from the same event stream, and prove recovery observes/resumes the existing child rather than redispatching its completed work or external effects.
- [x] **DET-E2E-206 — Recovery after child terminal append, before delivery.** Suppress parent delivery after the child terminal event, restart processors repeatedly, and prove durable child state wakes the parent with exact success outputs or structured failure exactly once.
- [x] **DET-E2E-207 — Recovery after delivery, before parent continuation.** Interrupt after the parent delegate completion is durable but before downstream scheduling; recovery neither redelivers nor reruns the child, and downstream work advances exactly once from the original output provenance.
- [x] **DET-E2E-208 — Duplicate and reordered terminal delivery.** Concurrently deliver the child's terminal event, explicit recovery observation, and duplicate parent re-ticks in multiple orders; one idempotency key wins, one completion is appended, and later logical invocations remain deliverable.
- [ ] **DET-E2E-209 — Repeated processor recovery remains bounded.** Across many recovery cycles with a long-running child, child tick count, completion count, registered observers, futures, and executor threads remain bounded; after release, the parent completes and all process-local claims/lineage registrations are cleaned up.

### Observability, streaming, replay, and contextual propagation

- [ ] **DET-E2E-210 — Delegate trace detail is exact at both boundaries.** Supported trace queries expose parent delegate inputs/outputs, child root/leaf inputs/outputs, statuses, durations, read sources, parent/root IDs, invocation ordinal, configured/consumed budgets, and error evidence without leaking inline large values or unrelated blackboard data.
- [x] **DET-E2E-211 — Delegate family and correlation queries.** Querying from root, child, or grandchild returns the identical complete family in deterministic order; correlation lookup groups multiple delegated roots correctly, excludes uncorrelated/other-tenant traces, and preserves immediate-parent relationships.
- [ ] **DET-E2E-212 — Delegate streaming lifecycle.** A root subscription receives gapless ordered envelopes for child linkage, root/child/node start and terminal states, progress, outputs, timeout/cancellation, and one terminal close; every envelope carries correct root/tick/parent identifiers and no event appears after close.
- [ ] **DET-E2E-213 — Stream subscription timing and recovery.** Subscribe before dispatch, while the child is running, and after durable child completion; live delivery plus durable catch-up yields the documented non-duplicated sequence and reconstructs the same terminal delegate family after process-local lineage is lost.
- [ ] **DET-E2E-214 — Delegate projection replay equivalence.** After success, failure, timeout, cancellation, repeated invocation, and nested delegation, rebuild all relevant projections from the event stream; normalized tick, blackboard, node trace, trace-family, correlation, budget, and terminal-delivery states equal their live counterparts byte-for-byte where canonical.
- [x] **DET-E2E-215 — Delegate event-schema and causation integrity.** Every delegate-related event validates against the registered schema and carries tenant, tick, sheet, node, completion, parent/root, correlation, iteration/map context, and causation metadata appropriate to its role; no caller supplies store-owned event identity or timestamp.
- [ ] **DET-E2E-216 — Ontology-context inheritance matrix.** Default/true inheritance passes the intended immutable ontology context into child and nested delegates; false provides none; child mutation cannot alter parent context; export/import and published versions preserve the choice.
- [ ] **DET-E2E-217 — Late-loaded code resolution through delegates.** A public child code function loaded after background processors start but before execution resolves identically in direct, delegated, nested, recovered, and repeated-invocation runs; a genuinely absent function fails with durable child and parent evidence.
- [ ] **DET-E2E-218 — Delegate resource cleanup and throughput bound.** Repeated successful, failed, timed-out, cancelled, duplicated, and recovered delegate runs return observer/future/thread/stream-lineage counts to baseline within a deterministic settling condition, while a controlled parallel batch demonstrates bounded—not serialized and not unbounded—execution.

### Terminal execution races

- [x] **DET-E2E-258 — Trace creation is singular and refresh cannot regress durable evidence.** Publish one trace creation, then deliver stale, duplicate, and newer assemblies for the same execution; the command/event/projection boundary emits exactly one `:sheet/execution-traced` creation fact, emits `:sheet/execution-trace-refreshed` only for the strictly newer revision, and retains the complete node evidence and source revision.
- [x] **DET-E2E-259 — Concurrent cancellation has one terminal event.** Release concurrent public cancellation attempts against one running tick; exactly one durable cancellation event wins, the caller unblocks, and in-flight work cannot publish after that terminal boundary.

- [x] DET-E2E-101 — Closed self-learning loop across executions
- [x] DET-E2E-102 — Mint, index, retrieve, and reuse a novel behavior
- [x] DET-E2E-105 — Recursive RLM targeted recovery journey
- [x] DET-E2E-108 — Restart and resume an in-flight execution
- [x] DET-E2E-110 — Real-LLM GEPA lifecycle to Pareto completion
- [x] DET-E2E-119 — Cross-component projection replay equivalence
- [x] DET-E2E-120 — Tenant isolation across the adaptive stack

## Recommended first tranche

- [x] DET-E2E-002 — Sequence fail-fast
- [x] DET-E2E-004 — Fallback recovery
- [x] DET-E2E-009 through DET-E2E-011 — Parallel policy matrix
- [x] DET-E2E-014 — Bounded parallel map-each
- [x] DET-E2E-021 — Map-each partial-result semantics
- [ ] DET-E2E-017 — Delegate failure isolation (reopened: delegate-node terminal trace is not asserted)
- [x] DET-E2E-030 — Node-versus-tick timeout precedence
- [x] DET-E2E-036 and DET-E2E-038 — Build idempotency and atomicity
- [x] DET-E2E-041 — Published-version isolation
- [x] DET-E2E-049 — Schema failure before downstream execution
- [x] DET-E2E-066 — Streaming does not alter execution
- [x] DET-E2E-074 — Projection replay equivalence

## Implementation notes

- Prefer public workflow APIs and real in-memory Grain infrastructure.
- For DET-E2E-001 through DET-E2E-100, use deterministic code nodes, condition
  nodes, controlled clocks/latches, and scripted failures; do not verify
  LLM-generated content. For candidates marked **REAL-LLM**, follow the gated
  OpenRouter contract above instead and never substitute scripted model behavior.
- Assert both the returned result and durable evidence: events, projections,
  trace queries, exact node IO, lineage, and correlation where applicable.
- Avoid timing-only concurrency claims. Use latches and recorded active-worker
  counts, with elapsed time only as supporting evidence.
- Existing unit/integration coverage may supply helpers, but each checked item
  must prove its complete workflow-level contract.

## Learning ontology over the standalone graph

- [x] ORC claims, tree-class hierarchy and behavioral composition retain their behavior over the standalone graph.

## Reconciled experiment runtime

- [x] RECON-1: shown nested input meanings reach marker, function, strict JSON and native boolean/choice/score requests.
- [x] RECON-2: strict ordered-band decisions retain declared order, meanings and exact decoding; malformed annotations fail.
- [x] RECON-3: prediction metadata remains separate; absent/null output envelopes cannot fabricate required nullable writes.
- [x] RECON-4: described enums, required null, optional absence and declared string keys survive delegated values and cold readback.
- [x] RECON-5: provider failures preserve observations and exact invocation ownership without accepted generated writes.
- [x] RECON-6: score-only and feedback assessments retain exact node/composite subjects across parallel/repeated executions and cold readback.

- [x] RECON-7: missing required writes have explicit durable key evidence without fabricated rejected values; judges retain missing-feedback classification and retry behavior.

- [x] RECON-8: test-context processor restart handles both checkpoint pollers and pubsub systems through their matching lifecycle APIs. The public workflow still executes a code node after restart, returns its declared output, and records its durable terminal event. Verified by `processor-restart-retains-executable-context` together with `trace-assembly-test`: 13 tests, 78 assertions, zero failures/errors (`evidence/reconciliation/root-ci-harness-green.log` in the reconciliation lab). This verifies the deterministic test harness and trace readiness; it does not establish live GEPA resume success.

- [x] RECON-9: native decision requests preserve absent optional inputs as absent, explicit null/false/empty inputs as present, and exclude undeclared inputs; the guide describes exactly the supplied declared fields. Verify through public `llm/predict` and the registered transport seam. The old coupon=nil snapshot was a test-translation bug. Separately, SIO `validate-inputs` currently skips absent/nil/false inputs through `when-let`; required-input validation is not repaired or proven by this request-rendering test. Marker prompt ordering is reconciled as a specification correction to the existing golden-layout contract, not a rendering change.

Reconciliation proof ledger: RECON-1/2/3/5/7 are covered by the changed
ORC namespaces (157 tests/976 assertions), the SIO/compiler gate (114/1405),
the client boundary gate (283/1009), and the judge compatibility gate (93/492).
RECON-4 additionally executes `delegated_structured_contract_test.clj` (1/30):
strict HTTP adapter, described enum, required null, optional absence, literal
string keys, delegate ownership and typed consumer, followed by SQLite close/reopen
with a fresh cache. Existing nullable continuation also verifies fresh-process
readback. RECON-6 uses the real-model compatibility run (9 calls, 7 assessments)
and exact fresh-process event/family/assessment/report/provider-attempt equality.
RECON-8's deterministic lifecycle/trace gate is 13/78. RECON-9's native public
prediction and workflow guide gate is 25/125. Counts overlap, not a unique total.
No paid provider is hidden inside the deterministic gates; captured real-model
evidence is separate. Full repository CI and live GEPA remain separate gates.

## Retained provider usage in learning provenance

- [x] **RECON-10 — Description provenance preserves rich provider usage.** Public description commands and real consolidation execution persist decimal cost and nested provider details, project the successor, and reject malformed token counts without appending an event.
- [x] **RECON-11 — Claim-delta provenance preserves rich provider usage.** Public claim recording persists the same usage and projects the claim; malformed token counts remain rejected. The retired anti-recency event shares the additive usage contract; its absent producer is audited rather than inventing a new writer.

## Parallel reconciliation verification

- [x] **RECON-12 — Ordinary absent outputs retain diagnostic identity.** A public workflow fails without accepted or fabricated rejected writes, records the missing required key in its completion and public trace, and preserves the ordinary retry policy. Explicit nullable values and the separate schema-error retry policy retain their existing coverage.
- [x] **RECON-13 — Parallel children honor their own contracts in either invocation order.** The real tree executor returns exact distinct child values and canonical producer ownership with a bounded, contract-aware model fake. The original arrival-order fake remains documented as failed diagnostic evidence rather than production behavior.

RECON-12/13: independent public-boundary verification passed 39 tests / 214 assertions
across reconciled contracts, generated-tree execution and provider failures.
The ordinary diagnostic regression first failed both completion and trace metadata
assertions, then passed without changing retry policy. The corrected parallel test
passes 24 assertions across both arrival orders, including no cross-owner writes.
These deterministic fakes prove execution contracts, not provider HTTP behavior.

## Living-description CI evidence

These obligations verify test-only diagnostics. Production behavior, Allium
specifications, model configuration, prompts, and live assertions are unchanged.

- [x] **LIVE-EVIDENCE-1 — Exact asynchronous HTTP evidence.** A local HTTP server proves request and response entity bodies are retained without changing successful JSON decoding, malformed JSON failures, or HTTP error behavior.
- [x] **LIVE-EVIDENCE-2 — Failure snapshots precede teardown.** A real Grain fixture retains tenant events and public trace evidence when its test body fails; separate cases do not overwrite one another.
- [x] **LIVE-EVIDENCE-3 — Credentials never enter artifacts.** Header/configuration secrets and exception payloads are excluded; a credential found inside an otherwise capturable body produces an explicit withheld marker.

3 obligations, 3 covered, 0 uncovered. The focused diagnostic namespace passes
7 tests / 32 assertions using real local HTTP and Grain boundaries, including
malformed JSON, HTTP errors, unavailable artifact storage, synthetic credential
withholding, actual leaf ownership, unrelated-request exclusion, command-failure
capture, and snapshots before teardown. Provider completions are controlled test
responses; this is not a live-model proof or a diagnosis of the historical CI failure.

## Replay observation boundary

- [x] REPLAY-074: A real sequence/code execution whose terminal command returns after its initial trace is published must retain exact full replay equality after the final routing summary is projected. Exercise a bounded command-return gate; preserve the original projection assertions, and verify both composite evidence and leaf parent linkage before freezing the event prefix. No production behavior or specification changes.

REPLAY-074: **1 obligation, 1 covered, 0 uncovered**. The original test fails
under a controlled legal ordering: replay sees six source events while the later
query sees seven, including the final routing summary. The corrected test waits
for both node traces and their parent link before freezing its event prefix.
Every original full projection comparison remains. Independent restoration of
the old test in memory makes the durable regression fail at that same equality
(9 passing assertions, 1 failure, 0 errors). The corrected controlled probe
passes 1 test / 7 assertions. Independent execution of the complete event/evaluation
and diagnostic namespaces passes 16 tests / 108 assertions.

## Nullable continuation fresh-process harness

- [x] NULLABLE-CP-1: The existing required-null sequence/SQLite test must retain every nullable and complete cold-replay assertion when run in Polylith's real isolated project classloader; the child inherits effective project paths rather than only the tool bootstrap classpath. Child failures expose captured diagnostics. No production or specification behavior changes.

NULLABLE-CP-1: **1 obligation, 1 covered, 0 uncovered**. The original launch
fails through Polylith's actual isolated loader because the child cannot locate
the test namespace (10 passing assertions, 1 failure). The corrected launch
passes 1 test / 15 assertions, independently repeated on the main thread. All
original nullable, complete event equality, replay, digest and timeout checks
remain. Allium check/analyse retain 114 information diagnostics, 39 warnings,
zero errors and no analysis findings. No production code changes.

## Concurrent GEPA result publication

- [x] GEPA-RESULT-1: Two actual public result commands whose empty dedup reads overlap publish one durable terminal result and charge the metric budget once, under DurableOptimizationLifecycle.ResumeFromRecordedBoundary.

- [x] GEPA-RESULT-2: Public resume plus the real subsample pubsub processor both complete their result-command paths without worker faults; one durable start produces one terminal result. Other optimization stages remain outside this focused boundary, and task-call ledger evidence is retained separately.

GEPA result verification: budget namespace3tests19assertions; actual resume/subscriber integration1test9assertions.2obligations,2covered,0uncovered for result publication only. Independent root inspection pending. A separate task-ownership gap is proven: the integration emits4task-call facts for2stable IDs and executes4trees; atomic result publication does not repair concurrent task dispatch or its accounting. Full resume safety remains open.

## GEPA recovery integration

Source: `components/gepa-service/test/ai/obney/orc/gepa/tree_recovery_test.clj` and `tree_cold_recovery_test.clj`. A GEPA run is a durable ORC execution; ORC's recovery resumes its abandoned steps.

- [x] GEPA-RECOVERY-1: A non-blocking start dispatches the root run durably before it returns, and a duplicate dispatch by the periodic scan and `resume!` is harmless: the run starts once, completes once and records each fact once.
- [x] GEPA-RECOVERY-2: A crash at every recorded boundary resumes to the run an uninterrupted run produces, with no metric call charged twice and no completed model or grading call made again.
- [x] GEPA-RECOVERY-3: Separate JVMs on one SQLite store (`prepare-seed|proposal|valset`, then `recover-...`) crash at the seed evaluation, the proposal and the validation evaluation; the recovering process resumes the original run exactly. The same crash points run with every processor on Grain's tenant poller (`prepare-poller-...`, `recover-poller-...`) and nothing on test pubsub.
- [x] GEPA-RECOVERY-4: The same metric identity survives a cold restart; a missing custom registration is reported and never replaced by a default metric.
- [x] GEPA-RECOVERY-5: A metric declared safe to repeat is attempted again within its attempts (default three), each attempt charged, and a timeout is retried; a metric not declared safe is never retried, and a crash inside it requires recovery attention. A metric error never becomes a score.
- [x] GEPA-RECOVERY-6: Every attempt at grading is recorded before the metric runs, so an attempt a crash cut short stays counted with an unknown outcome, and `get-progress` reports the same spend after recovery.
- [x] GEPA-RECOVERY-7: The registered periodic scan starts the root run of an optimization that was recorded and never started, once it is older than the grace period, and does not touch a run whose root is running.
- [x] GEPA-RECOVERY-8: The original terminal result of a run is read back without executing anything (`sheet/get-execution-result`), tenant-isolated, and reconstructs exact outputs after a SQLite restart.

Implementation briefs: docs/issues/gepa-recovery/.

## GEPA reflection from the parent's training minibatch

Source: `components/gepa-service/test/ai/obney/orc/gepa/library_choices_test.clj` and `tree_skeleton_test.clj`
(distinct training and validation sets). Contract
`ReflectiveInstructionProposer` (`ReflectionFromTheParentsTrainingMinibatch`, `FailureFocusedReflection`),
`ParetoPopulationSelection.StrictMutationAcceptance`, rules `ReflectOnTheParentsMinibatch` and
`SkipAParentPerfectOnItsMinibatch`.

- [x] GEPA-REFLECT-1: With distinct training and validation sets (training longer, and shorter), every reflective example's inputs, generated output and feedback belong to one training example; no validation value or empty input reaches the proposer.
- [x] GEPA-REFLECT-2: Reordered equal examples stay paired by identity; failing examples come first.
- [x] GEPA-REFLECT-3: The examples come from the sampled parent evaluated on its minibatch, not the just-evaluated candidate.
- [x] GEPA-REFLECT-4: The parent's minibatch is evaluated before the proposer call and once only: the acceptance gate reuses those tasks (no second dispatch, metric call or charge), and a redelivered round reuses them.
- [x] GEPA-REFLECT-5: A parent perfect on its minibatch makes no proposer call, publishes the skipped comparison, creates no candidate, and does not block completion; with `:skip-perfect-score false` the proposer is called.
- [x] GEPA-REFLECT-6: A training set smaller than the minibatch size reflects on each example once (distinct indices) and reaches the proposer.
- [x] GEPA-REFLECT-7: A metric exception or failed workflow yields no score on the unmanaged path (refuses with `:gepa/evaluation-status :failed`) and no task result on the managed path.
- [x] GEPA-REFLECT-8: The wired loop (`gepa/optimize!`) hands the proposer feedback and outputs of the parent's training examples only.
- [x] GEPA-REFLECT-9: A round interrupted during the parent's evaluation is recorded first; `resume!` continues the same round (same parent, component and minibatch), does not run or charge completed parent tasks again, and reaches `proposal-ready`; a second `resume!` makes no second proposal.
- [x] GEPA-REFLECT-10: A round that already has its proposal, or a published skip, is not resumed as a round.
- [x] GEPA-REFLECT-11: `:gepa/request-recovery` carries an interrupted round to its proposal through the recovery processor.

- [x] GEPA-RECOVERY-11: Built-in metrics select canonical keyword blackboard answer fields rather than echoed inputs; configured reflection generation limits reach the provider request.

- [x] GEPA-RECOVERY-12: After a SQLite close and reopen, `gepa/resume!` on a run that was recorded and never started dispatches its root once, and the run completes exactly once; repeated resumes and the periodic scan start nothing twice (`resume-dispatches-a-root-that-was-never-started-and-the-run-completes-exactly`).

Recovery obligation evidence: `docs/issues/gepa-recovery/09-final-verification.md`
records the independent command, workflow, named-startup and separate-process
proofs. These completed obligations do not imply a completed full CI gate.


## Execution deadline evidence

- [x] **DET-E2E-325 — Original deadline across delegation and model alternatives.** Separately observe (A) a real-clock child-start barrier through public execution, asserting the child's frozen absolute deadline never exceeds its parent's, and (B) an explicitly deadline-bound public tick whose primary local HTTP failure precedes a code gate held until that recorded deadline expires. Require the alternate to fail for the exact deadline reason with no second HTTP request, retained deadline/budget identity and one completed fixture tool. The second observation must not rely on a blocking caller's cancellation timer. Real epoch clocks only; no paid calls. Propagation inflation and post-expiry provider admission are distinct claims. Independently verified after the local repair: 3 tests/34 assertions; delayed child retains exact parent cap, spent cap stays spent, shorter local allowance wins, expired alternative sends no second HTTP request. In-memory Grain store and loopback HTTP; no paid calls. Provider-admission cap only, not arbitrary-code preemption or shorter caller wait; streaming is outside scope.

## Native decision failure evidence

- [x] **DET-E2E-324 — Native status through direct execution and wrapper terminal.** Independent verification:2 tests/51 assertions, zero failures/errors; three loopback requests, zero paid calls. Direct hato status control, public native ORC execution with canonical completion/trace detail, and the native decision wrapper preserve bounded transport evidence: the 429 is typed as a rate limit, the way a chat call's 429 is, and keeps its status. No fixture marker or unsafe cause; exactly one wrapper error followed by close. Public prediction checks omit absent, malformed and out-of-range statuses. This does not establish custom-client category/status precedence, chat streaming, partial-output failover, temporary-only fallback eligibility, or a persistent streaming projection. Source: `ai.obney.orc.orc-service.native-transport-status-e2e-test` and the status-boundary checks in `ai.obney.orc.llm.decision-protocol-test`.

## Opt-in prompt request layout

- [x] PROMPT-CACHE-1: Public prediction through the pinned HTTP serializer preserves function schemas, described fields, dynamic values and exact image payloads with cache/generic flags enabled; local flags do not reach the body, defaults remain unchanged, and marker mode keeps its existing content.
- [x] PROMPT-CACHE-2: A real ORC strict-output workflow with caching enabled preserves the exact output schema, input/output meanings, required nullable values, absent optional values and durable writes. The generic-description flag does not change strict-mode results. Provider cache hits are outside this deterministic contract.

## Public accounting absence

- [x] GEPA-ACCOUNTING-ABSENCE-1: An optimization created through a public command in tenant B remains absent from tenant A summary/full/population views and queries; unknown IDs also remain absent, while existing tenant B accounting stays intact. Verify `absent-optimizations-remain-absent-in-public-accounting-views` and existing positive accounting controls.

## Rate-limit evidence

- [x] **DET-E2E-326 — Actual rate-limit versus quota response.** Through public execution/delegation and the exact-owner gate, observe primary HTTP429 classified as rate-limit followed by one same-task alternative, and quota429 with no alternative. Independent verification:1 test/57 assertions, zero failures/errors; exactly three loopback requests, zero paid calls. Exact typed categories/status and predecessor ownership, unchanged task inputs/options except model, one fixture tool per task, and the original budget/deadline are retained. This characterizes the pinned client's response-body heuristic; it does not establish universal provider classification or streaming safety. Source: `ai.obney.orc.orc-service.rate-limit-model-alternative-e2e-test`. No new library behavior or missing-feature RED claim applies to this characterization.

## Configured model alternatives

- [x] MODEL-FALLBACK-1: Public constructor rejects invalid candidates/policies and preserves common contracts plus candidate model/options through build, snapshot and export/rebuild. Overlapping old/new configurations retain their respective candidate lists; candidate options cannot weaken common privacy or replace host runtime identity, budgets, deadlines or callbacks.
- [x] MODEL-FALLBACK-2: Real Grain/local HTTP execution selects ordered candidates, preserves false success, rejects permanent/schema/unknown failures under temporary policy, and reports exact terminal exhaustion evidence. Explicit all-transport policy remains distinguishable.
- [x] MODEL-FALLBACK-3: Concurrent users and parallel mapped/delegated work retain their own inputs and predecessor identity; duplicate/stale completion does not send an extra request; preceding effects run once.
- [x] MODEL-FALLBACK-4: Actual shared call-budget and deadline exhaustion prevent further HTTP requests without renewing limits. Candidate retries are bounded and recorded.

Configured fallback acceptance: independent focused run of
`configured-model-fallback-test`, `configured-model-fallback-configuration-test`
and the existing `scoped-model-alternative-e2e-test`: 11 tests, 288 assertions,
zero failures/errors. Real Grain in-memory store/cache and local HTTP; 39
physical fixture requests across the scoped cases. Shared-store tenant proof
uses the production tenant poller; duplicate replay uses Grain's processor.
No paid calls, restart/load or model-quality claim. See
`docs/issues/model-fallback/INSPECTION.md` for scope and measurement corrections.

## Standard-node model fallback (supersedes wrapper-only acceptance)

- [x] NODE-FALLBACK-1: standard-node configuration, invalid combinations, inherited/disabled overrides, snapshot/export, overlapping versions.
- [x] NODE-FALLBACK-2: ordinary/condition/decision provider routing, negative/abstain/schema refusal, ordered exhaustion and safe exact-owner attempt evidence.
- [x] NODE-FALLBACK-3: physical retry counts, actual deadline/budget refusal, duplicates, mapped items and shared-store tenant isolation.
- [x] NODE-FALLBACK-4: prime/inline/emitted calls retain options and progress; sticky role selection, concurrent ordering and checkpoint recovery without repeated tools.
- [x] NODE-FALLBACK-5: native and streaming safe transport evidence; failover before first visible output only, no replacement after partial output.
- [x] NODE-FALLBACK-6: independent fresh-agent standard-node and researcher recipe with public trace diagnosis.

Standard-node independent acceptance: 20 tests/371 assertions passed with the local client repair. Source/client manifests matched after the run. SQLite recovery closes/reopens store/runtime after a persisted quantum; separate-process hard-kill recovery is not claimed.

## Model contract campaign

- [x] AGGREGATE-TRACE-1: Public map-each execution preserves the aggregate's canonical producer/value and matching completion/trace keys and shape profiles. An enclosing composite forwarding that aggregate must also report the actual shape. Verify complete, empty and partial aggregates, exact event ordering, rehydrated values and no lifecycle payload duplication. The original trace-fidelity assertion remains unchanged and now passes. Independent root integration: 18 tests / 255 assertions, zero failures/errors, including actual SQLite aggregate/detail checks and canonical value-log regression coverage. Deliberately repeated historical terminal completions remain separately unqualified.

- [x] MODEL-CONTRACT-24: StrictOutputGuidanceHasOneStructuralAuthority — public SQLite ordinary/emitted specialist captures show paired strict structural guidance without contradictory generated legacy summaries, preserving every distinct authored field/schema/nested meaning and exact canonical values. Node-selected and provider-inherited strict modes agree; marker/function requests and direct caller-authored descriptions stay unchanged. Preserve typed colliding keys, reserved names, finite dictionaries and absence/null; invalid output still fails. This deterministic correction alone does not establish model-quality improvement. Root94949 independently passed3tests/184assertions with four physical SQLite/loopback cases, full legacy adapter-body equality and canonical/meaning audit controls; see strict-guidance-repair/ROOT-REVIEW.md. No frozen live runtime promotion yet.

- [x] MODEL-CONTRACT-23: EmittedTreeStructureIsValidatedBeforeExecution — public SQLite researcher with loopback HTTP emits a recognized fixed-arity node containing an unsupported operand. Reject before child creation/transport, preserve original generated source and provide actual next-prime feedback with node path and expected structure; a corrected tree then produces exact typed downstream canonical values. Cover all six fixed-arity tags, invalid node/options shape, nested paths, and valid variadic/Unicode controls without inventing a minimum composite arity or stripping model output. Root session70131 independently passed3tests/75assertions; root-canonical-audit confirms one corrected child, no malformed child, exact next-prime diagnostic/source and typed consumer writes, contrasted against preserved pre-repair two-child evidence. Scoped deterministic acceptance only; paid runtime unchanged. See emitted-grammar-repair/ROOT-REVIEW.md. Existing compatibility retry expectations remain separately failing.

- [x] MODEL-CONTRACT-21: ResearcherFeedbackMatchesCurrentState — public SQLite researcher/emitted-child execution across a quantum boundary presents current local values instead of parent placeholders, distinguishes absent/null/false/zero/empty, and supplies truthful child outcome/intermediate-write evidence in the next actual provider request. Root52643: 14 tests/170 assertions across focused feedback/setup/nullable/legacy namespaces; independent actual-capture checks include real SQLite reopen, child identity and altered-status/null-feedback controls. Evidence research-feedback-review/ROOT-REVIEW.md. This closes the scoped deterministic obligation only: no forced finalization in the live experiment, original failed run preserved, live emitted acceptance still pending. Existing get-input semantics, nested-map parent attribution and derived-input contracts are explicitly not claimed fixed.
- [x] MODEL-CONTRACT-22: MapEachAggregateHasCanonicalProducer — public SQLite map-each with one successful and one failed item retains the partial aggregate under the parent completion's canonical write identity. Public value-log resolution and next researcher feedback return that aggregate; per-item values remain separately attributed and do not replace the aggregate or a global local binding. Preserve status and failure evidence. Root session54583: 1 test/9 assertions passed; independent canonical audit confirms exactly one aggregate, matching parent producer, :partial status, exact [{:part 1}] public parent output and no item-key substitution. Evidence research-feedback-review/root-aggregate-check.log and root-aggregate-green-audit.json. This is scoped deterministic SQLite/HTTP proof, not live-model or general nested-map acceptance.

- [x] MODEL-CONTRACT-19: GeneratedChildSetupMustSucceedBeforeExecution — through real SQLite and public researcher execution, a rejected emitted-child schema or I/O setup returns the precise setup failure to the researcher and sends zero child provider requests. A later valid generated tree still executes with persisted reads/writes and typed outputs. Preserve rejected events/results and prove that no empty-schema success substitutes for failed setup.
- [x] MODEL-CONTRACT-20: GeneratedChildrenReuseDeclaredContracts — through public researcher execution and real SQLite/loopback, an absent described output is inherited by an emitted child without generated schema duplication or null seeding; complete wire meanings and canonical downstream values survive. Identical redeclarations succeed, conflicting inherited or new-key declarations fail before child transport, and explicitly typed new computed keys remain supported.

MODEL-CONTRACT-19/20 deterministic acceptance: root combined run 83202 executed 38 tests/422 assertions, with four failures confined to the existing nullable fixture's conflicting generated schema. All new setup/inheritance assertions passed. The fixture now inherits its authored contract with every case/assertion unchanged; root rerun 71218 passed one test/78 assertions. Real SQLite/loopback and canonical projections; no paid-model acceptance. See campaign `complex-portability/corrected-live/emitted-review/ROOT-REPAIR-REVIEW.md` for proof scope and the preserved failure.


- [x] MODEL-CONTRACT-1: Real researcher requests in marker, function, node-strict and provider-strict modes contain one consistent envelope instruction and return the same typed final value; inherited specialist paths retain their contracts.

MODEL-CONTRACT-1 independent verification: 1 test/104 assertions,16 local HTTP calls across four modes, typed final output and durable root success. Controlled responses prove protocol consistency, not live model quality. Root artifact: focused-boundaries/root-acceptance.edn in the model-contract campaign.

- [x] MODEL-CONTRACT-2 — AuthoredModelOptionsReachEveryNodeKind: public condition and decision executions preserve explicit completion allowance, strict output and provider routing options at serialized HTTP; runtime-owned limits and ownership remain authoritative. Exercise primary and configured-backup paths, valid false versus provider failure, and canonical attempt/projection evidence. Independent public regression passed 1 test/61 assertions; seven live condition providers returned typed false with explicit options intact. Root replay: root-final-proof-replay.edn. Qwen remains capacity-blocked; this is not all-model acceptance.

- [x] MODEL-CONTRACT-3 — Controlled two-user ownership probe: two byte-identical strict HTTP requests overlap and finish out of order; real SQLite provider attempts, canonical writes and root projections retain each execution's result. Independent root run384565a9 passed40checks/2calls. Executable campaign artifact: concurrent-contracts/probe.clj. This is an experimental proof, not installed regression coverage or live provider capacity evidence.
- [x] MODEL-CONTRACT-4 — F8 composed saved-quantum recovery: delegated typed producer, researcher inline/emitted specialist, saved frontier, fresh runtime/store/cache, public recovery and downstream typed consumer. Preserve full nested values, exact role/attempt ownership and original tick; completed producer/specialist steps must not replay. Implemented variants and limitations must be reported separately. External campaign proof: composed-resume run1196394a-7462-4df5-b091-095884726d17 independently passed128 checks/8 local HTTP calls, with both inline and emitted specialists. This is controlled saved-frontier recovery, not kill-9/in-flight provider recovery; not an installed repository regression.

- [x] MODEL-CONTRACT-5 — Actual attached custom judge BT: deterministic typed host, explicit monitoring attachment, strict model verdict with rationale/band/feedback, real SQLite assessment lifecycle and public query. Verify subject completion, judge revision/tick, provider owner, typed writes, valid score derivation and missing-band non-score failure; reopen for projection readback. External campaign attached-judge run bffdc3bc-fc46-4a02-b712-c2a28ebeae7b independently passed94 checks/2 local HTTP calls and reopened projection comparison. This is a contract/lifecycle proof, not judge-quality calibration or an installed repository regression. F6 ordinary judge-shaped outputs do not cover this obligation.

- [x] MODEL-CONTRACT-6 — Fresh-author skill reproduction: an agent without campaign harness context authors a public-API workflow from staged/canonical skills, using real SQLite and loopback transport. Switch two configured models while preserving the same typed nested/false/zero/empty contract; distinguish semantic-negative condition from explicit unsupported-contract or transport failure and inspect canonical writes. Parent independently reviews/runs the resulting proof. No paid-provider or all-model generalization follows from this authoring check.

MODEL-CONTRACT-6 independent acceptance: root run5af3b7a7-f9c8-418a-bd6a-47f42a78d3fd passed32 checks/3 local HTTP calls with native typed delegate inputs and full-wire comparison. Source hash and scope are in fresh-author/ROOT-ACCEPTANCE.json. This external authoring fixture is not an installed repository regression or a new live-provider matrix.


## Complex model portability continuation

- [ ] MODEL-CONTRACT-7: Public inline researcher carries declared input schemas, nested descriptions and present-null values through actual HTTP and original typed canonical outputs; missing keys remain absent. Preserve field-type/options behavior.
- [ ] MODEL-CONTRACT-8: Shared complex delegate/grandchild, parallel specialist, decision, researcher and downstream consumer scenarios retain the same task and typed contracts when switching model ID; strict/privacy policy remains unchanged while documented reasoning-model allowances and enclosing deadlines may increase. Preserve the original16384 baseline separately. Full values/descriptions, ownership and concurrent conversation isolation verified.
- [ ] MODEL-CONTRACT-9: Rich paired compiler preserves field identity, disjoint unions, finite variants, optional-nullable presence and dynamic map keys; invalid/ambiguous data cannot become canonical writes.

- [ ] MODEL-CONTRACT-10: Flattened duplicate output names, namespaced nested keys and string/keyword keys remain exact through strict model request, delegate and typed downstream canonical writes.

- [x] MODEL-CONTRACT-11: All-optional closed record survives strict decoding as a present empty map through a downstream consumer and canonical writes; omission of every child does not omit the required parent.

MODEL-CONTRACT-11 proof: real SQLite producer→consumer and canonical write readback in rich_codec_integration_test; root3tests23assertions and independent review25tests117assertions passed. Partial-stream and missing-envelope controls do not invent a completed parent. Rich-model portability obligations remain open.

- [ ] MODEL-CONTRACT-12: Paired input presentation preserves mixed keyword/string keys, nested null meanings, applicable union branches and typed dictionary identities through actual marker/function/strict/streaming HTTP and native decision state. Original domain values/contracts and canonical downstream writes remain unchanged; malformed false/null inputs fail before provider invocation. Check a real SQLite delegate/consumer path in addition to request-boundary cases.

- [ ] MODEL-CONTRACT-13: Actual researcher prime request explains full specialist reads versus previews and keyed storage versus lexical locals; exposes reusable declared intermediate contracts separately from final writes; inline and emitted examples follow their actual schema APIs. Real parser failures return truthful delimiter guidance. Verify through actual HTTP/SQLite iteration feedback, not prompt substring tests alone.

- [x] MODEL-CONTRACT-14: Dynamic dictionary output preserves distinct keyword/string keys with the same JSON spelling through paired strict compilation/decoding and real SQLite downstream canonical writes. Declared key meanings remain visible; duplicate decoded domain keys fail before map construction. Root independently verified 46 tests/283 assertions (session34615), an eight-key identity probe (82383), and the public SQLite producer/delegate/consumer witness with child projection/ownership and exact canonical reads/writes (session61653, 1 test/20 assertions). Evidence dictionary-key-repair/ROOT-REVIEW.md and root-permitted.edn. Source hash e1a286872ffd583ce6aa9b3889fdd64ec9ebd7e5c01d29a5ab4eed27c26bb79c promoted to the local integration snapshot only; richer whole-graph/live-model acceptance remains separate.

- [x] MODEL-CONTRACT-15: Already-valid typed provider outputs retain exact values through ORC validation and canonical writes; a second raw-JSON decoding pass cannot stringify namespaced keyword dictionary keys or collapse typed keys. Existing raw JSON enum conversion remains supported when decoding is actually needed, including a raw sibling alongside an already-canonical nested dictionary. Independently verified by root session43421 (6 tests, 28 assertions) and real SQLite/loopback session76529, run conversation-ops-inline-69a699d9-d796-48bd-894c-22cfc0e21916 (six graph oracles, six HTTP calls). Source core hash60914e69e59aecae03e52660fc269e4487bafb4199a79afe6485dca0b1a6f9f6; evidence complex-portability/rich-shapes/ROOT-REVIEW.md. This closes the deterministic decoding obligation, not cross-model semantic acceptance.
- [x] MODEL-CONTRACT-16: Every recipient's actual INPUT-guide section preserves applicable union/multi branch descriptions, multi-entry meanings and enum-option descriptions with unambiguous branch-scoped references. Root independently verified78tests/975assertions (47058) and actual eight-case SQLite captures via unchanged exhaustive audit27496:52requests,40exact full-value recipients,12controller checks,0missing meanings,all recipient/mutation controls passed. Earlier missing authorization/route meanings retained under rich-shapes/before-guide-fix/. Source SIO core58069423; evidence rich-shapes/ROOT-INPUT-AUDIT.md. This proves deterministic request fidelity, not live model understanding, overlap, or the separately pending code-null behavior.
- [x] MODEL-CONTRACT-17: Through a real SQLite researcher/emitted-tree cycle, a completed typed nullable write replaces a prior non-null value with explicit null, while a later incomplete or absent write preserves previously successful data. Read canonical completed-leaf write provenance and researcher state; do not infer actual writes from initialized output key presence. Root combined verification executed the six-case SQLite/HTTP regression including the retained-old controls: 42 tests / 655 assertions across nine focused namespaces, zero failures/errors. The pure helper concern did not reproduce as runtime value loss after canonical restoration; no merge-helper change was made.
- [x] MODEL-CONTRACT-18: Public execution-family inputs, outputs and seed resolution preserve explicit null from an actual canonical value event, alongside false/zero, including delegated/generated child ticks. Missing or dangling references must not manufacture a present null. Root independently verified the emitted-child null/false/zero cases, canonical producer ownership, public value-log parity, absent output placeholders and an injected dangling-reference readback control in the combined 42-test / 655-assertion checkpoint. This is deterministic real SQLite with scripted HTTP responses, not paid-model proof.

- [x] MODEL-CONTRACT-25: StrictOutputGuidanceHasOneStructuralAuthority — preserve authored containing-map descriptions through output flattening with exact original typed group scope. Public SQLite ordinary/emitted and provider-inherited strict captures must include outer, entry and nested meanings for two aggregate outputs plus an unrelated scalar. Preserve aliases/property order, paired decoder, validation and canonical values. Marker/function compatibility remains unchanged. MODEL-CONTRACT-24 did not cover an authored outer-map description.

- [x] MODEL-CONTRACT-26: GeneratedAbsenceMeaningIsVisible (SIO) / StrictOutputGuidanceHasOneStructuralAuthority (ORC integration) — public SQLite root→delegate→researcher with loopback prime/inline captures delivers the generated optional-nonnullable null-as-absence description in the actual strict schema and embedded output guide. Permit only the annotation null-branch description delta; every other request field, instruction segment, required nullable/tagged schema, raw fixture response and paired canonical value remains unchanged. Root72121 completed independently; sentinel-candidate-replay/ROOT-REVIEW.json verifies exact bounded delta, unchanged decoded result, source hashes and owners. The original captured semantic error remains an error. Mutable SIO candidate only; no frozen-runtime or canonical-skill promotion and no live-model improvement claim. Public SIO presence proof:6tests/42assertions; separate stale string-dictionary spec/test reconciliation:2tests/11assertions. These do not establish whole-suite success.


## Mixed ordinary and researcher family budget

All items remain open. The preserved budget-six RED is a defect witness, not
repaired coverage. Seven obligations, zero covered, seven uncovered.

- [ ] BUDGET-1 — FamilyAdmissionCountsOrdinaryAndCampaignCalls: real SQLite mixed ordinary/researcher/ordinary execution enforces one native family cap in both boundary orderings; native decision and condition use the same admission authority. Read canonical reservations and provider dispatch, not only a helper counter.
- [ ] BUDGET-2 — MixedFamilyAdmissionIsAtomic: actual command/CAS contention for the last family slot admits one ordinary or researcher attempt, never both; use a barrier, preserve identities and verify the store projection.
- [ ] BUDGET-3 — PhysicalAttemptsAreChargedOnce: each actual retry/candidate/descendant attempt consumes one distinct slot; completed receipt replay consumes none; identical item/candidate configurations remain distinct without double charging emitted leaves.
- [ ] BUDGET-4 — FamilyAdmissionSurvivesRestart: five calls remain spent across a saved researcher frontier and fresh JVM on the original SQLite/tenant/ticks; sixth may dispatch, seventh is blocked; repeated recovery adds no invocation or charge. Include ordinary-first admission after reopen.
- [ ] BUDGET-5 — AdmissionRequiresActualOwnership: public commands reject wrong tenant/root/start/context, duplicate attempt and stale campaign epoch without dispatch or falsely cancelling for exhaustion; actual node and campaign authority remain distinct.
- [ ] BUDGET-6 — AdmissionAnomaliesFailClosed: failed durable reads/appends permit no provider invocation; unknown outcomes retain reservations; only authoritative capacity exhaustion uses the native budget cancellation path and failure evidence remains faithful.
- [ ] BUDGET-7 — LegacyAndOptOutBudgetPolicyIsExplicit: checkpoint opt-out retains durable enforcement for capped roots; unlimited roots retain no cap; legacy bounded roots with incomplete counts refuse admission as a compatibility failure rather than guessing zero or reporting exhaustion. Preserve inspectable historical evidence.
- [x] BUDGET-7a — CappedCheckpointOptOutUsesDurableAdmission: through public build/execute, real SQLite and loopback HTTP, ordinary prefix plus a researcher with checkpointing explicitly disabled share durable native cap4; all four admitted calls have durable ordinary reservations, inline call5 is refused, and active/root cancellation returns the native reason. Compare immutable pre-repair source to the current candidate; no synthesized campaign ownership or process-local counter proof.
- [x] BUDGET-7b — LegacyBoundedResumeRefusesUnknownCount: start a real mixed bounded family on the immutable pre-repair runtime, retain its actual in-progress SQLite state without a complete-history marker, then reopen a copy on the current candidate with the same ticks and capabilities. Further provider calls must be refused with explicit compatibility/history failure, not guessed zero or false exhaustion; preserve original store and prove no post-restart HTTP dispatch. A separate fresh current-format control must reach the provider.

- [x] JUDGE-CAL-1 — AuthoredCalibrationWriterAndJudgeBoundary: real SQLite public workflow writes the unchanged authored artifact through a deterministic code leaf, binds its actual canonical writer start/completion/value ownership, delegates to the unchanged typed ordinary judge, and preserves native input/output meanings through loopback HTTP and projected results. Reject mismatched artifact/tick/tenant ownership. This proves mechanics only, not semantic judgment.

- [x] BUDGET-7c — ResearcherAdmissionFailureMetadataIsRetained: a real SQLite researcher execution retains typed failure and sanitized evidence through canonical completion and public family failure. First exercise an actual loopback transport failure through the unchanged provider boundary; then the natural legacy-resume witness must expose budget-history-unavailable without any new provider call. Preserve the existing root result contract; do not infer classification from text.

- [x] BUDGET-2a — LiveOwnerDuplicateAdmissionHasOneWinner: keep a real public researcher node running, race identical physical reservation deliveries against the actual current owner in SQLite, and prove one append winner and no second dispatch permission; do not race reservations after the node has already completed.

- [x] BUDGET-5a — CompletedOwnerCannotAcquireNewProviderReservation: after a public researcher execution has completed, both attempted duplicate/new reservations are rejected without provider entry or additional ledger rows. Keep this separate from live contention coverage.

- [x] **BUDGET-CACHE-A — DurableAdmissionIgnoresProcessLocalBudgetCorruption:** preserve the checkpointed max7/quantum3 five-store workflow through actual SQLite, public execution and loopback HTTP. Corrupt, evicted, nil, stale-high and stale-low root-local counter values cannot alter durable cap5: exactly5 physical calls/reservations, no sixth call, native5/5 exhaustion, actual canonical/public owner joins and owned cleanup. BUDGET-6 remains open; independent root verification passed1test/120assertions in14-root-cache-corruption.

### Independent scoped witness receipts

The checked narrow campaign witnesses above have external source-pinned verification; artifacts are not distributed. These are integration-shaped deterministic witnesses, not live-model quality proofs. The seven aggregate BUDGET-1 through BUDGET-7 obligations remain unchecked because their broader call-path/restart/ownership/fault/unlimited cases remain open.

- [x] **BUDGET-5b — CampaignAdmissionRequiresExactCanonicalStartAndContext:** through public SQLite execution with an actual campaign owner held inside real loopback HTTP, reject a new ordinal1 reservation with wrong schema-valid engine context both when the actual canonical start ID is supplied and when only that ID is omitted. No new admission/row/HTTP or false exhaustion; actual owner completes after release. Preserve historical event readability and approved unknown-history refusal.

BUDGET-5b independent root receipt: budget-test-contract-reconciliation/18-root-owner-composed/ROOT-REVIEW.json (8tests/126assertions), with scoped WEED-CHECK.md. Aggregate BUDGET-5 remains open.

## Paired function output profile

- [ ] MODEL-CONTRACT-FUNCTION-1 — PairedFunctionOutputPreservesTheDeclaredContract: public prediction through the real OpenRouter adapter and controlled HTTP response presents the rich schema and meanings as the response function parameters; paired decoding preserves colliding keyword/string keys, typed dictionaries and absent/null/text/false/zero/literal values. Exercise node and provider inherited selection, and reject malformed/missing/multiple/wrong-name/refused/truncated output without repair. Legacy function and explicit strict JSON controls retain their original behavior. A deterministic HTTP fixture is not a live-model proof.
- [ ] MODEL-CONTRACT-FUNCTION-2 — PairedFunctionRolesAndProjection: real SQLite root/delegate workflow verifies ordinary, conversational condition/decision, researcher prime, inline and emitted roles receive the effective paired function profile, retain nested input/output meanings and write exact native values into canonical projections. Exercise fallback candidates with the same contract and typed failure evidence. Unsupported streaming must not dispatch marker requests.
- [ ] MODEL-CONTRACT-FUNCTION-3 — LiveCrossModelFunctionContract: existing OpenRouter access and unchanged privacy restrictions; use the same described complex contract and ordinary node API across admitted models, including the exact free Nemotron route if admitted. Capture final requests, raw response/function arguments and canonical projected values. Retain unsupported or privacy/capacity admission failures; do not count paid siblings or hand-built low-level calls as normal-node success.

Independent partial FUNCTION-1/2 receipt: paired-function-profile-slice3-root/ROOT-REVIEW.json,14targetedtests/212assertions; exact normal-node SQLite/subscriber and predictor envelope/complex-value scope. The three aggregate function obligations stay unchecked pending remaining role/model coverage. No live-model inference from controlled HTTP fixtures.

- [x] MODEL-CONTRACT-FUNCTION-AUTO — Paired function profile defaults to automatic response-function selection through the actual HTTP adapter; explicit forcing retains a named tool choice. Empty, absent automatic and absent forced calls retain distinct typed failure/evidence. Generated function guidance carries the identical rich schema without requesting a competing plain JSON envelope. Real SQLite normal-node inherited/explicit profile projections remain exact. A fixture response is not live-model evidence.

Independent AUTO receipt: paired-auto-choice-root/ROOT-REVIEW.json;15tests224assertions,0fail/errors, actual SQLite and controlled HTTP, joined. This does not establish live model compliance or close FUNCTION1/2/3.

- [x] MODEL-CONTRACT-FUNCTION-STRICT — The shared paired function profile requests `strict:true` in its response-function definition for every model, through the actual HTTP adapter. Node and provider inherited modes retain automatic choice, the identical rich schema and exact SQLite producer/consumer projections. Legacy function preference and explicit strict JSON behavior remain unchanged. Local malformed/refusal/schema rejection remains mandatory; controlled fixture success does not establish upstream endpoint enforcement.

Independent STRICT receipt: paired-strict-tool-root/ROOT-REVIEW.json;15tests226assertions0fail/errors plus strict-only actual serialized request comparison in paired-function-strict-cohort/ROOT-MECHANICS-REVIEW.json. Provider enforcement remains unproven until actual endpoint testing.

## Retained ordinary fallback profiles

- [x] MODEL-PLAN-ORDINARY-1 — Fresh inherited paired function primary503 then backup200 retains the same auto/strict rich schema, canonical string/false values, exact ownership and two durable reservations; completed prefix runs once.
- [x] MODEL-PLAN-ORDINARY-2 — Reopen actual SQLite after the primary outcome before backup dispatch; changed registry defaults do not alter the retained profile/configuration, replay the primary or repeat completed prefix work.
- [x] MODEL-PLAN-ORDINARY-3 — Exact historical terminal ordinary receipts replay through production node recovery with zero HTTP/reservations despite registry change/removal; original identities remain reachable.
- [x] MODEL-PLAN-ORDINARY-4 — Incomplete/ambiguous unversioned ordinary history fails typed compatibility before HTTP/reservation; no new-hash escape or repeated completed physical request.
- [x] MODEL-PLAN-ORDINARY-5 — Two competing first preparations select one durable effective plan under stable scope; stale ownership is refused, tenant/context isolation and monotonic selection hold.

- [x] MODEL-PLAN-ORDINARY-6 — Kill a real fixture JVM after the parsed physical response is journaled but before candidate finalization; a new JVM with provider registrations removed replays exact outputs without HTTP/reservation, reconciles the original provider invocation once, preserves the completed prefix, and makes repeated recovery a no-op. This is separate from historical-format fixture coverage.

- [x] MODEL-PLAN-ORDINARY-7 — Reopen a staged retained legacy plan after provider defaults change to a paired profile; refuse typed incompatibility before fresh reservation/observation/transport rather than silently changing mode. Exact completed receipts continue to bypass registry checks.

- [x] MODEL-PLAN-ORDINARY-8 — Actual serialized local HTTP/SQLite primary503→backup200 preserves stop, reasoning-effort and thinking controls in the durable plan and wire body, including documented thinking precedence and configuration identity changes. Unsupported/credential options reject before retention/dispatch instead of disappearing.

- [x] MODEL-PLAN-COMPATIBILITY-1 — An exact retained terminal outcome with an unfamiliar response-profile version replays through public SQLite recovery with its original configuration, zero HTTP/reservations and idempotent repeated resume. Exact completed physical receipts before candidate finalization also replay; a failed completed receipt cannot authorize a fresh retry under the unfamiliar profile. Incomplete unfamiliar profiles still refuse before registry resolution or provider work. Final source independent acceptance pending.
- [x] MODEL-PLAN-COMPATIBILITY-2 — A legacy candidate claim interleaved between operation-history inspection and plan retention prevents a new configuration bucket; the current command implementation also refuses the reverse ordering. Same-operation CAS must protect actual append interleavings without weakening fresh contender or tenant/context ownership fences. No mixed-old-binary rollout claim.
- [x] MODEL-PLAN-COMPATIBILITY-3 — Existing accepted nonsecret client request controls survive ordinary plan resolution, durable SQLite retention and supported adapter serialization. Include do-sample, tool-stream, stream-options, cache/safety identifiers and accepted request/user IDs; do not claim wire forwarding where the pinned adapter has none. Unknown controls and credential overrides still refuse.

Independent bounded acceptance:28tests/335assertions, zero failures/errors, plus both final-source SIGKILL/fresh-JVM cutpoints. Evidence: external source-pinned verification (artifacts not distributed).11obligations/11covered/0uncovered within this named ordinary scope. Unsupported response-profile names replay exact bytes under schema-version1 only; no fresh dispatch. Current CAS fence does not establish mixed-old-binary rollout, completed parallel models, native HTTP fallback or researcher role preparation. Original fixture failures and historical RED remain preserved; ZAI/Kimi option proof uses legacy function flag in node options, not their unsupported paired mode.

## Researcher effective model profiles

- [x] MODEL-PLAN-PRIME-1 — A public checkpointed recursive researcher inherits paired-function mode from its primary provider, receives primary503 and backup200, and sends the same described function contract/auto/strict profile to both compatible providers. Read actual serialized requests, canonical final output and durable family reservations; no preceding code/tool replay.
- [x] MODEL-PLAN-PRIME-2 — A completed prime effect remains reachable after provider registration removal, before any current-registry resolution. Public SQLite recovery reuses original result/effect identity with zero new HTTP/reservations.
- [x] MODEL-PLAN-PRIME-3 — Kill a real JVM after the prime's completed physical response is journaled but before candidate/enclosing-effect completion. A fresh JVM on the same SQLite store with providers removed finalizes that exact response, original request/effect identity and ownership, with no extra HTTP/reservation or completed prefix effects; repeated recovery is a no-op.
- [x] MODEL-PLAN-PRIME-4 — Unidentifiable incomplete or ambiguous legacy prime history refuses typed compatibility before provider lookup, reservation or HTTP, without changing legacy logical/configuration IDs or escaping to a fresh bucket. Identifiable completed historical outcomes remain replayable.
- [x] MODEL-PLAN-PRIME-5 — Unchanged authored prime configuration retains its original effective candidates and monotonic backup selection across saved quanta and later iterations despite changed registry defaults. Distinct later inputs generate their own responses rather than replaying a prior iteration.
- [x] MODEL-PLAN-PRIME-6 — Retained prime preparation and request/effect completion respect tenant, campaign/node, iteration and current execution ownership; competing preparations select one plan and stale owners cannot overwrite progress. Do not infer whole multi-server deployment safety from this focused boundary.
- [x] MODEL-PLAN-INLINE-1 — Inline specialist recovery separately proves inherited effective profile plus exact physical-response replay before enclosing effect completion after registry drift/removal. Preserve original effect identity, typed inputs/outputs, budget/deadline, and completed tools. Prime-only coverage does not close this.
- [ ] MODEL-PLAN-EMITTED-1 — Emitted specialist recovery separately proves effective profile plus physical-response replay before candidate completion on the original child tick and execution context. Registry changes must not create a new candidate bucket or repeat completed child/tools. Full mapped-model concurrency requires its own evidence.


### Inline retained-profile integration witnesses

These are required witnesses for the existing MODEL-PLAN-INLINE-1 obligation, not new independent completion claims. Root independently executed the full focused gate and actual SIGKILL/fresh-process boundary. Witness boundaries and original baseline failures are recorded in the root inspection; controlled HTTP is not hosted-model semantic proof.

- [x] `inline-inherits-paired-profile-through-configured-backup`: public SQLite and serialized HTTP preserve described paired auto/strict contract across primary503/backup200, exact native nested output, completed prefix/tool and durable reservations.
- [x] `inline-role-plan-and-backup-survive-quantum-with-distinct-next-input`: saved quantum plus changed registry defaults retains one authored-role plan and selected backup, while later changed inputs produce a distinct request and response.
- [x] `inline-physical-response-replays-before-current-provider-resolution`: original completed physical response before candidate/effect completion rejoins with registry removed, original identities/metadata and no new reservation or completed-effect replay. Closing/reopening is a useful witness but does not substitute for actual SIGKILL acceptance.
- [x] `completed-inline-effect-bypasses-retained-profile-and-provider-resolution`: exact completed enclosing effect returns before current profile interpretation or registry access.
- [x] `inline-frontier-advance-between-validation-and-cas-refuses-stale-receipt`: advance actual parent frontier after owner validation and before append; stale outcome cannot enter the durable log.
- [x] `inline-plan-arriving-after-legacy-owner-validation-fences-old-bucket`: a newly retained role plan wins the late append race against a legacy owner without the required epoch/configuration; no escape to a new model bucket.
- [x] `emitted-sibling-selection-keeps-global-campaign-cas`: two actual child ticks share one campaign selection scope; strengthening parent inline ownership must preserve the original cross-child monotonic selection condition. This is a command-boundary compatibility witness, not whole emitted restart acceptance.

- [x] `old-inline-effect-without-journal-refuses-before-registry-and-fresh-claim`: an exact historical inline effect without a retained effective profile fails with outward typed compatibility evidence before registry, another provider reservation or a new inline claim. Generic SCI repair must not escape the refusal through later iterations/new request identities; ordinary repairable code/tool errors remain repairable.

- [x] `exact-historical-inline-physical-response-replays-with-original-configuration`: Locate an identifiable historical inline physical response under its original configuration and request identity before current provider lookup, with no new dispatch or reservation. Root must classify the executed boundary faithfully; a command-level fixture is not an actual process-kill proof.

- [x] `exact-historical-inline-terminal-outcome-replays-with-original-configuration`: Replay an exact historical candidate terminal outcome under its original association rather than regenerating a configuration bucket. Root must classify the executed boundary faithfully; a command-level fixture is not an actual process-kill proof.

- [x] `unfamiliar-inline-profile-refuses-fresh-work-but-replays-exact-physical-response`: An unfamiliar response profile cannot authorize fresh work but does not hide an exact already recorded prediction; preserve identity and accounting. Root must classify the executed boundary faithfully; a command-level fixture is not an actual process-kill proof.

- [x] `unfamiliar-inline-profile-replays-exact-terminal-outcome`: Return a known decoded terminal outcome before interpreting an unfamiliar profile for dispatch. Root must classify the executed boundary faithfully; a command-level fixture is not an actual process-kill proof.

- [x] `competing-inline-preparations-retain-one-role-plan-for-distinct-requests`: Competing current inline requests select one immutable authored role plan while retaining distinct request/effect identities. Root must classify the executed boundary faithfully; a command-level fixture is not an actual process-kill proof.

- [x] `exact-historical-inline-response-at-later-physical-retry-replays-without-dispatch`: Reach an exact saved success at its original nonzero physical retry ordinal without inferring a fresh retry allowance or dispatching.

- [x] `exact-historical-prime-response-at-later-physical-retry-replays-without-dispatch`: Shared PRIME compatibility control for the repaired recorded-response traversal, preserving original role/effect association.

- [x] `historical-inline-known-success-after-missing-earlier-attempt-replays-with-partial-accounting`: A uniquely identifiable saved success survives missing earlier outcomes; preserve original receipt/prediction and label partial accounting as runtime-derived rather than complete usage.

- [x] `historical-inline-failed-attempt-gap-refuses-before-unrecorded-request`: When no exact saved success can be identified, a missing next attempt refuses before any reservation, registry lookup or HTTP.

- [x] `historical-inline-conflicting-receipts-for-one-ordinal-refuse`: Conflicting physical receipts at one ordinal refuse rather than arbitrarily selecting a request identity.

- [x] `historical-inline-competing-known-successes-refuse`: Competing distinct recorded successes with ambiguous intended result refuse without further work.

- [x] `identical-inline-receipt-facts-replay-idempotently-with-original-identity`: Deduplicate identical physical receipt facts while retaining original request identity; do not confuse equal output values from different requests with duplicate facts.

- [x] `inline-plan-arriving-after-current-epoch-legacy-validation-fences-old-bucket`: a current positive-epoch legacy owner on a different request cannot append unretained configuration work after another request commits an inline role plan. Verify actual atomic ordering, not only stale/nil-epoch refusal.

- [x] Inline role-plan compatibility control: deliberately different authored configurations with their own retained plans remain admissible in one campaign; the role-level fence must not reject every nonidentical plan.

- [x] Inline historical-incorporation control: an exact identifiable old-configuration response can still be incorporated under current ownership after another configuration is retained, without authorizing a genuinely new old-configuration physical request.

Independent bounded acceptance: 8 obligations, 7 covered, 1 uncovered (emitted). Root focused68/1053 with19exact unchanged baseline failures/0errors, actual inline SIGKILL1/27 green, and old/current command migration1/16 green. The deliberate sibling-selection regression causes3expected assertions to fail. Evidence: external source-pinned verification (artifacts not distributed) and `WEED-REPORT.md`. Explicit opt-out fresh profiles, emitted recovery and full live model-role parity remain separate work.

## Explicit checkpoint opt-out fresh profiles

- [x] MODEL-PLAN-OPTOUT-PRIME-1 — A fresh explicitly noncheckpointed recursive prime preserves its primary effective described response envelope across a compatible backup; actual serialized HTTP, canonical native nested zero/false/null outputs, original ordinary family reservations and no invented checkpoint facts. Fresh profile behavior only, not durable campaign recovery.
- [x] MODEL-PLAN-OPTOUT-INLINE-1 — A fresh explicitly noncheckpointed inline specialist preserves the same effective envelope and full nested described inputs/outputs across a backup, with one prefix/tool and exact ordinary reservations. No bespoke parser or app-level output-mode workaround.

- [x] MODEL-PLAN-OPTOUT-CONTROLS-1 — Unconfigured primary-only noncheckpointed researcher retains its existing dispatch behavior; predictor metadata/validation/evidence controls remain forwarded by the corrected configured path. The inline host uses its documented two-argument capability seam and verifies actual tool result/count.

Independent opt-out acceptance:3named obligations,3covered,0uncovered within fresh protocol scope. Root4tests117assertions green; separate legacy-mode mutation caught10wirefailures while native outputs stayed correct. Root driver source/counter mistakes are disclosed in external source-pinned verification (artifacts not distributed), alongside exact source/post-run/loaded-resource evidence. No opt-out recovery or hosted semantic claim.

### Emitted specialist retention witnesses

These are subordinate witnesses for existing MODEL-PLAN-EMITTED-1, not separate completion claims.

- [x] `fresh-capped-emitted-retains-effective-profile-and-physical-response` — Complete described paired profile across primary503/backup200, real decoded physical response retained before candidate completion, original child lineage/native values/budget/prefix/tools.
- [x] `fresh-uncapped-emitted-retains-effective-profile-and-physical-response` — Same public protocol and prediction retention without requiring a new cap or configuration knob; no synthetic reservation.
- [x] Multiple distinct emitted children and saved quantum/default change share authored specialist plan/monotonic selection, preserve distinct request/results, and share equivalent inline/emitted scope without changing old IDs.
- [x] Actual emitted physical-prediction SIGKILL/fresh-JVM recovery on original SQLite, with removed emitted aliases and only original outer finalizer restored; exact child/result/metadata, no new emitted HTTP/tool replay; second resume no events.
- [ ] Emitted current-owner/competing-plan/global-selection CAS controls, exact legacy terminal/physical replay before registry, and typed incomplete/ambiguous refusal without new buckets. Unknown-profile/nonzero physical ordinal coverage must use actual AI loop, not inline helper evidence.

- [x] `fresh-optout-emitted-preserves-profile-without-campaign-checkpoints` — Compatibility/role-mapping positive control: an explicitly noncheckpointed generated model leaf uses ordinary node preparation, keeps the original durable family cap and ordinary admission, and never invents a campaign epoch. The preexisting flag-only capped-child reservation failure is a separate library defect, not model/profile failure.
- [x] `canonical-specialist-start-read-failure-and-partial-metadata-refuse` — A failed canonical read yields safe typed refusal before resolver/provider work; malformed partial advertised metadata causes public fault and no appended tick, not an unindexed legacy fallback.
- [x] `incomplete-emitted-epoch-refuses-before-provider-or-new-plan` — Identifiable emitted topology lacking fresh ownership refuses before new plan/provider work; exact known-result replay is separately required.
- [x] `known-emitted-response-replays-before-missing-epoch-fresh-admission` and `known-emitted-response-replays-after-parent-epoch-changes` — Actual child-local completed physical prediction survives missing/new parent epoch with no reservation/provider lookup and original identity/metadata; direct command-state proof is not SIGKILL acceptance.
- [x] `emitted-child-start-advance-fences-stale-physical-response` and `emitted-parent-frontier-advance-fences-fresh-physical-request` — Actual append-window ownership changes refuse stale completion/fresh dispatch without physical fact pollution.

## Interrupted emitted request without a saved prediction

- [x] MODEL-PLAN-EMITTED-FRESH-RECOVERY-1 — After a backup HTTP request has actually arrived but before any response/prediction, hard-kill the owned JVM. On the same SQLite, original cap6/deadline/ticks/effects, recover the real current parent generated-child claim and original child; restore providers and perform one genuinely fresh backup plus finalizer. Require5conservative reservations, distinct physical request identities, no repeated primary/prefix/tools, correct native result, current matched authority without rewriting persisted child epoch, and repeated resume no events. This is separate from exact-response replay and from a provably unsent reserved slot; keep open pending real public reproduction and any required reauthorization fix.

Independent emitted checkpoint:82focusedtests/1402assertions green and actualSIGKILL/fresh-process1test/33assertions green. Normal saved-response witness closes; combined current-owner/history item stays open for AI nonzero/ambiguous receipt selection, and in-flight fresh recovery stays open. Parent MODEL-PLAN-EMITTED-1 remains partially open, not universally closed. Evidence: external source-pinned verification (artifacts not distributed).

Actual unsaved-response reproduction: owned writer44624/PID47255 received the third HTTP request with only2responses/3reservations, then root verified121sourcepins and killed that exact PID (exit137). Fresh recovery86247/PID56415 ran1test55assertions:34pass,21fail,0errors. The real matching parent reclaim reached epoch2; the original child reservation still carried epoch1 and fresh backup dispatch failed at durable reservation CAS. No new backup HTTP occurred; the root exhausted its iterations. The obligation remains unchecked pending a verified exact-child reauthorization repair. Evidence: external source-pinned verification (artifacts not distributed). Both owned PIDs are absent; no paid calls.

### Exact resumed-child model authority repair obligations

Derived from `RejoinedGeneratedChildFreshModelAuthority`; all remain unchecked until independently executed and reviewed. The existing actual in-flight crash RED is preserved rather than repeated before implementation.

- [ ] EMITTED-AUTH-1 — One durable binding names the canonical resumed child execution and exact current parent start/frontier/generated-child claim/configuration/iteration; duplicates are idempotent and competing bindings cannot fork authority.
- [ ] EMITTED-AUTH-2 — Original child worker, superseded child start, advanced parent frontier, wrong stable child/claim/iteration/configuration refuse both fresh budget admission and fresh request journaling under real command CAS.
- [ ] EMITTED-AUTH-3 — Both actual parent-first and child-first public recovery delivery orders converge on the original child without permanently recording a model failure merely because authorization is pending; wait respects original deadline/cancellation.
- [ ] EMITTED-AUTH-4 — Capped interrupted requests retain spent reservations and original cap/deadline while fresh dispatch consumes a distinct slot/request; uncapped recovery has the same ownership fence without inventing a cap.
- [ ] EMITTED-AUTH-5 — Exact saved-response replay precedes fresh authority and performs no provider lookup/reservation; ordinary and checkpoint-opted-out nodes retain their original admission behavior.

- [x] EMITTED-AUTH-6 — A primary-only emitted model leaf with no configured alternatives recovers fresh work under the same exact resumed-child/current-parent authority and original durable cap/deadline. No invented model plan, configuration bucket, extra author option or fake epoch is required. Configured-fallback proof alone does not establish this standard-node path.

- [x] CT-TIMEOUT-1 — Shared client normalization preserves Java HTTP timeout meaning for direct and asynchronous wrapped exceptions; existing typed errors, status503/401 and generic non-timeout failures retain their meaning. A controlled actual Hato request timeout200ms before outer3000ms must normalize as timeout without invented HTTP status/model/usage. External source-pinned verification artifacts are not distributed. The governing invariant `HttpTimeoutMeaningSurvivesAsyncBoundary` has1existingexternal-hintwarning/0errors/0findings, not clean. Original root rawcause proof observed ExecutionException→HttpTimeoutException normalized incorrectly to provider-error through both direct/capturedpaths.

CT-TIMEOUT-1 independent proof: external source-pinned verification (artifacts not distributed) (2tests24assertions plus2actualHato requests), originaltyped/status semantics preserved, exact runtime resources/sourcepins and first root helperfailure disclosed. No hosted or fullORC fallback coverage inferred.

Independent configured in-flight checkpoint: root88tests1521assertions green, plus actual SIGKILL/fresh-JVM1test55assertions green. Original cap6,3→5reservations, original child epoch1 retained with one exact current bindingepoch2; backup+outerfinalizer onlyHTTP, no completedprefix/tool replay, secondresume0events. Source127pins matchbefore/after. The original configuredbackup obligation is closed at its observed-parentclaim cutpoint; AUTH3 uncontrolled scheduling and AUTH6 primary-only recovery remain open. Exact report: external source-pinned verification (artifacts not distributed).

Independent AUTH6 public proof: primary-only actualSIGKILL/freshJVM1test37assertions GREEN with no schedulerwrapper/stagedclaim,2→4reservations/originalcap6,noplan/configinvented,originalticks/deadline/nativevalues andno completedprefix/tool replay. Finaldelta20tests425assertions passed with acceptedtimeoutclient; Hatoresolved0.9.0is separatelyqualified. Rootreport external source-pinned verification (artifacts not distributed).

### Isolated historical AI physical-response replay

- [x] AI-REPLAY-1 — Actual AI-loop/public SQLite recovery incorporates one schema-accepted later physical response under an unsupported retained profile before provider lookup, with aliases absent, exact nativefalse/zero/requirednull andno newrequest/plan/config/reservation. Missing earlier receipts/usage remain explicit partial runtime-derived accounting.
- [x] AI-REPLAY-2 — Predictor-success/schema-rejected physical0 cannot be accepted; recorded valid1 can replay despite current retry allowance0. Original declared-output validation and provider-outcome rejection remain authoritative.
- [x] AI-REPLAY-3 — Two unresolved accepted physical responses or conflicting identical physical identity refuse typedambiguity, while current command conflict refusal and legitimate retryordinal resets retain distinct meanings. Candidate terminal outcome/currentowner/config/selection scopes remain intact.

- [x] TRACE-RLM-BOOKEND-1 — Real public SQLite execution/trace publication followed by actual :sheet/record-rlm-tree-execution-completion command refreshes that completed child to include the late bookend, retains one creation and monotonic/idempotent revisions, and never targets the separate source-campaign instead. Root LP1 actual3HTTP/RLM fixture already exposed canonical10vs11 stale child revision; source counterpart remains open pending independent repair/qualification.

Independent replay/trace integration evidence: `complex-portability/ai-receipt-replay-root` (13 tests / 205 assertions plus order, duplicate and ambiguity probes) and `late-bookend-trace-slice` with root rerun (3 tests / 26 assertions). Native receipt fixtures do not establish hosted-model semantics. Full emitted-RLM lifecycle requalification remains open in the experiment runtime.

## Supplied input shape without examples

- [ ] INPUT-SHAPE-1 — Public request construction retains nested optional-field, empty collection item and null-container contract meanings without adding values or exposing an absent top-level input; shown-field guide remains value-focused.
- [ ] INPUT-SHAPE-2 — Marker/streaming, strict JSON, paired/legacy function and native decision request paths preserve the same declared input shape, actual values and presentation identities, including applicable union/enum meanings. No output-schema-only substitute for input meanings.
- [x] INPUT-SHAPE-3 — Actual post-repair wire and canonical read-back on a hosted complex graph with empty inputs confirms supplied contracts arrive without model-specific caller changes. Earlier20-call batch remains at its original frozen source.

- [ ] INPUT-SHAPE-4 — Valid compiled/local-registry/schema/ref input contracts retain accurate provider-visible structural types and nested meanings without dumping opaque objects, inventing values or looping on recursive references. Root public reproduction currently accepts `[:schema {:registry ...} :example/record]` but renders packet as str and drops its described optional child. Preserve bounded structural proofs separately from arbitrary extension support.

INPUT-SHAPE-3 verification: private final runtime manifest aac96291, eight hosted cases/56 raw-schema-valid responses, all actual input descriptions and sent/native values independently audited. Six exact task successes; MiniMax ordering and MiMo literal-fidelity failures were correctly rejected, not presented as successful semantics. Evidence: complex-portability/protocol-hosted-described/ROOT-REVIEW.json and hosted-described-read-audit/EIGHT-CASE-REPORT.md. INPUT-SHAPE-1/2/4 retain their scoped constructor/metadata proof separately; no claim of an all-mode datastore E2E from this strict-JSON batch.

## Typed workflow results and recoverable diagnostics

- [x] RESEARCHER-ADMISSION-FEEDBACK — Public HTTP/SIO/SQLite execution returns a child admission refusal and exact nested schema reason in the next researcher request, then executes only the corrected child and publishes its canonical result.
- [x] MAP-AGGREGATE-OUTPUT — Successful scalar-item observations cannot publish an invalid parent aggregate. The parent fails with exact schema evidence, the rejected candidate remains diagnostic, and successful item values stay canonical. Valid partial aggregation preserves status and failure indices.
- [x] RESEARCHER-FINAL-REPAIR — Nested invalid final attempts yield schema feedback before completion and permit bounded correction. Native false/zero/null and optional omission remain intact; function candidates checkpoint safely, a caught later rejection clears an earlier final capture, and exhausted allowance cannot publish invalid values or dispatch extra calls.
- [x] RESEARCHER-NATIVE-EVIDENCE — Public researcher requests in legacy, recursive and RLM terminal modes receive shared native-evidence ownership guidance. Executed code assembles a typed result from unchanged native observations and separately produced interpretation, preserving opaque references, order, duplicate identities, false, zero and null without matching or repairing identifiers. A recursive emitted semantic-child plus code-assembly case verifies the same ownership through canonical projections.


## Generated researcher setup diagnostics

Derived from `ResearcherFeedbackMatchesCurrentState`. Controlled HTTP/SIO/SQLite
proves transport and recovery, not unscripted semantic quality.

- [x] RESEARCHER-SETUP-FEEDBACK — A generated LLM missing its required instruction is refused before child execution. The actual next researcher request names the setup command, refusal category/reason and offending field. A corrected subsequent child runs once and its typed output is canonical.
- [x] RESEARCHER-SETUP-CHECKPOINT — The same safe setup diagnostic survives an actual researcher checkpoint/quantum boundary; both the next request and durable child outcome retain actionable field information. Bounded iteration excerpts do not hide the field behind a generic prefix.
- [x] RESEARCHER-SETUP-BOUNDARY — Refusals without field details retain that absence. Diagnostic propagation excludes raw commands, authorization, source values and unrelated handler data, and preserves existing child-admission feedback.

## CSV per-entity definition enrichment

- [x] CSV-ENTITY-CONTEXT — Public SQLite execution of the authored CSV definition stage prepares and enriches two distinct entities, exposes each entity's full native context to the actual model request, and publishes the generated fields under their original entity identities without global or prior-item bleed. The original two-direct-child topology remains a failing negative control; the aggregate contract stays strict. Controlled HTTP proves transport/composition, not live semantic quality.

## GEPA component rotation, reflection prompt template and reflection token budget

Source: `components/gepa-service/test/ai/obney/orc/gepa/library_choices_test.clj` (rotation) and `proposal_step_test.clj` (reflection prompt template, reflection token budget).

- [ ] GEPA-ROTATE-1: Successive rounds of one parent rotate through its components in a stable order; a round skipped for a perfect parent does not advance the rotation; a redelivered round keeps its recorded component; a child continues from its parent's pointer while an unrelated candidate starts at the first component.
- [ ] GEPA-PROMPT-1: A template string reaches every component's proposer prompt; a map reaches its component while another component gets the default; a template missing a placeholder is refused at start, before any evaluation; the template is used after `resume!`.
- [ ] GEPA-PROMPT-2: The optional `general-rules-prompt-template` is GEPA's default plus the three sentences, passes validation, is re-exported from the public interface, and reaches the proposer prompt when passed as `:reflection-prompt-template`.
- [ ] GEPA-TOKENS-1: With `:max-reflection-tokens` set, no round opens and no proposer call starts once the recorded tokens reach it, and the run completes with the best fully evaluated candidate (or fails naming the budget when none exists); a completed proposer call reused on redelivery or resume is not counted again; progress and `resume!` report the tokens used.
- [ ] GEPA-TOKENS-2: A provider-reported cost is kept in the proposer-call evidence.
- [ ] GEPA-REPLAY-1: Each of the seven recorded gepa 0.1.4 runs (defaults with seeds 0 and 1, merge with seeds 0 and 16, perfect scores not skipped, minibatch of two, duplicate rows) replays end to end through `gepa/optimize!`: every round's kind, parent or merge pair, minibatch, component, reflective examples, proposal, outcome and scores, and the final programs, parents, scores, frontier, best candidate and metric calls equal the recording (`full_replay_test`).


## Checkpointed emission recovery and mixed delegate admission

- [x] **RESEARCHER-PARTIAL-EMISSION-RECOVERY** — Public HTTP/SIO/SQLite execution repairs a quoted emit followed by a parse error without dispatching the rejected tree; prior executed tree raw/source, ordinary native scratch and an actual completed tool receipt survive once. Clean emission still succeeds. Unsupported user KeySeq and function scratch still fail explicitly. Source: `ai.obney.orc.orc-service.emission-parse-recovery-regression-test`.
- [x] **MIXED-TARGET-MODEL-ADMISSION** — One delegated target runs ordinary producer, checkpointed researcher and ordinary consumer under a positive shared call budget; false/zero/null and nested values survive, and real native reservation/campaign identities remain owned by the actual invoking node. Exhaustion prevents a request beyond the cap. Source: `ai.obney.orc.orc-service.mixed-target-admission-regression-test`.

The two regression namespaces pass 4 tests and 51 assertions through public ORC/Grain commands, SQLite and scripted loopback HTTP. These checks establish recovery and admission mechanics, not hosted semantic quality.

## SCI output capture repair

- [x] SCI-STDOUT-EVALUATION — Actual plain and recursive researcher evaluation retains exact mixed permitted printer output, normal no-print computation and real failure with printed prefix; unavailable host I/O stays unavailable.
- [x] SCI-STDOUT-GENERATED — Actual public HTTP/SQLite recursive emission executes a generated SCI function that prints through the caller destination and produces exact canonical/projected output; authored host code retains its original behavior.
- [x] SCI-STDOUT-RESTORATION — Distinct surrounding host/SCI destinations are restored after success and failure, including original thrown exception identity at the writer helper. Native output observation is separate from persisted code-leaf output APIs.

The stdout namespace passes 4 tests and 78 assertions. Public HTTP/SQLite
workflows additionally verify caller output, canonical values and restoration
of surrounding output bindings. Generated stdout remains a caller observation,
not a new persisted leaf-result field.

## Researcher configuration and recovery contracts

- [x] RESEARCHER-TIMEOUT-ROUNDTRIP — Public constructor, fresh/changed/no-op build, EDN import/export and executable source rendering preserve an explicitly positive total-work timeout and honest omission; absent, empty and supplied options retain their distinct valid meaning. Existing node/tick/fallback precedence and immutable deadline remain unchanged.
- [x] GENERATED-FN-SOURCE-BOUNDARY — Exact version/context/source/hash and empty-capture metadata survives public command/event/projection boundaries and reconstructs only supported functions; malformed, captured/shadowed or identity-conflicting definitions refuse without widening capabilities.
- [x] GENERATED-FN-LIFETIME — Restored callable uses the original identity, refuses different bindings and releases only its matching terminal binding after all actual live users finish. Healthy shared/unrelated work remains.
- [x] GENERATED-FN-COLD-RECOVERY — A distinct owned process/registry lifetime reconstructs admitted code at the actual pending/abandoned-callable boundary, preserving original tick/node/source/deadline and once-only completed effects. A completed-child terminal boundary consumes the saved result without reinvocation; these are separate controls.
- [x] EMITTED-AUTH-RETENTION — A legitimately late first generated descendant may retain its exact plan while frontier/claim installation is pending, but pending retention causes no provider reservation or request; configuration and original budget/deadline remain authoritative.
- [x] EMITTED-AUTH-ORDER — Both actual parent/child delivery orders preserve valid first-start ownership, while stale/unresumed/superseded/conflicting configurations and changed facts at append/CAS refuse before spend. No completed prefix/tool work is replayed.

- [x] RESEARCHER-PROVIDER-TIMEOUT — Typed Java provider deadlines and normalized transport-timeout evidence survive LLM normalization and durable researcher receipts, allowing later classification without an exception cause. Explicit non-timeout categories take precedence; prose or HTTP status alone cannot imply timeout. Existing candidate exhaustion, deadline, cancellation and call-budget rules remain authoritative; replay classification alone causes no dispatch.

- [x] RESEARCHER-REPAIR-COMPOSITION — The assembled repair source runs an actual checkpointed researcher through public local HTTP/SIO/SQLite, emits self-contained typed code plus a later semantic descendant, survives a genuinely new owned JVM while callable work is pending, preserves original campaign/child/function/deadline/cap and completed prefix effects, and returns exact canonical output without replaying completed work. This integration is distinct from generic callable-leaf recovery and staged-parent authority controls; no hosted quality or uncertain external-effect exactly-once claim.

The eight configuration and recovery obligations above are covered. The
packaged focused command passes 66 tests and 1,378 assertions, with zero
failures or errors. The composed two-JVM researcher restart contributes 47
assertions to that total. The runner verifies 64 production resource origins
and hashes before execution. Counts from earlier source cuts remain historical
evidence and are not added to this total.

Source namespaces and reproducible commands are listed in
[RESEARCHER-RECOVERY-VERIFICATION.md](RESEARCHER-RECOVERY-VERIFICATION.md).
Hosted semantic quality, arbitrary captured closures and compiled-sheet
export/import of callable metadata remain outside this proof. Specification
checking retains 39 warnings, 116 informational diagnostics, zero errors and
zero process findings. Check exits 1; analyse exits 0. The baseline is not clean.


## Researcher timeout meaning across model boundaries

- [x] RESEARCHER-TIMEOUT-1 — Raw and wrapped typed timeouts, safely normalized timeout evidence, and durable recorded timeout outcomes retain provider-timeout meaning through actual researcher execution. The original iteration limit/retry/checkpoint contract remains intact. Ordinary and native LLM normalization preserve timeout type without raw causes/payloads or invented status/model/usage. Configured receipt replay does not redispatch, and configured fallback exhaustion acquires no extra retry allowance. Ordinary errors and misleading timeout prose stay distinct.

Earlier RESEARCHER-TIMEOUT-1 verification: independent 142 tests / 1,133 assertions across the offline LLM boundary, actual Grain campaigns and SQLite receipt replay. Existing timeout classification tests remain unchanged. Recorded receipt replay makes no additional dispatch or event write. Full process restart and hosted provider failure are outside this bounded contract.

Reconciliation with the merged recovery repair preserves all 70 runtime files.
The focused native-input checks pass 149 tests and 750 assertions, including
all 48 RLM mode tests, six reconciled-contract cases and retained timeout replay.
The corrected score assertions distinguish supplied evidence, declared optional
shape, native predictor inputs and JSON-ready transport values. The earlier
two failed expectations remain documented; no production contract or assertion
is weakened.

## Traces with an unfinished node

- [x] UNFINISHED-TRACE-1 — A trace whose execution still has a node with no completion publishes immediately. The unfinished node is recorded as `:running` with no `:completed-at` key, through the durable record, the read model and `:sheet/get-trace`. A delegate child that reads parent keys and is cut off by its timeout publishes exactly one `:timeout` trace, in which the cut-off node is `:timeout`, completed at the trace's terminal instant, with its error and attempt evidence. The same trace results whichever of the timeout publisher and the terminal-event assembler saves first, a later refresh removes none of it, a wedge error survives on the trace and the node, and a direct timeout with string-keyed inputs publishes a keyword-keyed trace. A default-policy parallel whose branch fails while a sibling still runs is retrievable within two seconds, and the refreshed trace shows the sibling `:success` after it finishes. Source: `ai.obney.orc.orc-service.unfinished-node-trace-test`.
- [x] UNFINISHED-TRACE-CANCELLED — A run cancelled mid-step through `sheet/cancel!` publishes exactly one trace with `:status :cancelled`; its cut-off node is `:cancelled` at the cancellation instant with the cancellation reason and any in-flight attempt evidence, completed nodes keep their own statuses, each cancelled delegate child gets its own cancelled trace, and a timeout's own cancellation never publishes one. Verified by `cancelled_execution_trace_test.clj`.

## Tree summaries

- [x] TREE-SUMMARIES-1 — Tree tracking is a per-workflow, per-tenant, idempotent, replayable switch. Judging some nodes of an untracked workflow gives only node summaries. Each change of a node summary of a tracked workflow, while the learning setting is on, refreshes the workflow's tree summary once (a repeated delivery records nothing further, a run alone never refreshes it); with the setting off nothing counts but an on-demand request consolidates any workflow. Runs under an optimization origin never count and are not in the window. The reflection reads the node summaries, a line of facts for every node of every run (unjudged code and llm nodes included), chosen complete runs with verbatim recorded values, and the root judge's feedback; a run's score is the root judge's when there is one. Over budget, chosen runs are narrowed to the judged nodes, their producers and the failed nodes, then left out whole, each recorded; no value is cut. A tracked delegated workflow contributes its tree summary, an untracked one its nodes. Source: `ai.obney.orc.ontology.ld3-tree-summaries-test` and `ld3-tree-summaries-logic-test`, with measured prompt sizes for a small, a large, a delegated and an oversized tree.

## Researcher usage and request receipt boundary

- [ ] **RICH-PROVIDER-USAGE — Researcher metadata and accounting.** Through a local HTTP provider, SIO, a checkpointed researcher, Grain events and public queries, return a valid prime and child response carrying numeric token/cost metrics, nested usage details and a false provider flag. Verify success, original observations, numeric accounting once, and completed request receipt recovery without another HTTP call. Preserve nil/absent usage and provider-error observations. Repeat with an actual schema-refused receipt to verify the execution records the typed persistence failure instead of rejecting its own completion. Unit validation alone does not close this integration obligation.

## Namespaced blackboard inspection

- [x] **DET-E2E-327 — Inspect namespaced producer-to-consumer reads.**
  - **Purpose:** Exercise `ExactNodeExecutionInspection` and canonical value placement through real Grain commands, processors, store and public trace queries.
  - **Falsifiable predictions:** A producer writes a declared application-namespaced map and its consumer computes the expected output; completion and trace read keys/profiles include the key; public node detail returns the exact consumed value; canonical write/source identities agree; read bytes never appear in completion inputs or write execution context.

- [x] **DET-E2E-328 — Inspect mixed simple and namespaced seed reads.**
  - **Purpose:** Protect canonical seed resolution when a leaf reads both key forms.
  - **Falsifiable predictions:** The consumer's output depends on both supplied seed values; completion/trace shape and public detail retain both exact inputs; application reads are absent from execution metadata.

- [x] **DET-E2E-329 — Inspect namespaced reads in concurrent map-each executions.**
  - **Purpose:** Preserve engine correlation while application keys become read shape.
  - **Falsifiable predictions:** A two-party latch proves overlapping code children; each instance retains its exact engine index/parent context and exact namespaced item input/output; application bytes never enter completion/write execution context.

## Grain read efficiency and trace parity

- [x] READ-1 Compare sequential, mapped, delegated and concurrent workloads on both SQL backends, including hydration and read budgets.
- [x] TRACE-1 Prove single publication, re-ticks, late refresh, concurrent delivery, cancellation and timeout.
- [x] EVAL-1 Verify latest evidence, ISO timestamps, anomaly handling and limited hydration.
- [x] INDEX-1 Verify family, sheet and runs queries against unrelated history and replay.
- [x] ACTIVE-1 Verify active-only recovery and historical queries after restart.
- [x] LEARN-1 Verify scoped GEPA and learning evidence against legacy replay.
- [x] READ-2 Bound whole-tick reads for 16 leaves without a map and verify counter and projected nodes.
- [x] READ-3 Resolve one completion from one write stream and preserve source identity.
- [x] UPGRADE-1 Write a historical runtime store and compare queries after cold replay, new execution and rollback read.
- [ ] UPGRADE-2 Verify the packaged consumer on an isolated copy of representative deployed history, with external effects disabled. Compare active, cancelled, delegated, refreshed and historical executions and confirm rollback.
- [x] TRACE-2 Redeliver terminal and summary events after publication. Unchanged evidence must avoid full assembly, while late evidence must still refresh.
- [x] ROOT-1 Bound canonical start reads on completion and preserve child and budget ancestry.
- [x] VALUES-1 Resolve final outputs and source pointers together without rereading the write stream.
- [x] RESULT-1 Reuse completion records for usage and trace details without changing family scope.
- [x] HEAP-1 Bound full execution-context projections during a 16-step run. Verify projected nodes and final output.
- [x] HEAP-2 A processor reading its own settled tick repeatedly should avoid decoding the entire snapshot from L2 each time. Preserve revalidation and cross-sheet resolution.
- [x] REPLAY-1 Stable researcher replay reuses tick evidence for output and usage and preserves function cleanup.
- [x] LOAD-1 Compare scoped execution and page reads on SQLite and PostgreSQL with unrelated history up to one million records.
- [x] TRACE-3 Replay idless historical rows into enriched traces. Reject reordered, duplicate or evidence-losing revisions. Preserve legitimate completion of a running node.
- [x] ROOT-2 A multi-node run tags node starts and completions without rereading the full start snapshot per step. Preserve bounded parent ownership, researcher tags and failures on unavailable evidence.
- [x] EVAL-2 Match cached and store-only evaluation for late refresh, filters and missing researcher evidence. Aggregate node statistics without loading unrelated files.
- [x] LEARN-2 Keep the historical execution baseline for behavior targets. Never count raw classification observations as failed runs.
- [x] ACTIVE-2 Reconcile durable node starts, completion and lease evidence for each active tick without unrelated payloads. Preserve map coordinator recovery on both scan paths.
- [x] VALUES-2 Load only the selected evaluation node's inputs and outputs, with one tick snapshot. Prove an unavailable sibling file cannot break it.
- [x] ACTIVE-3 Resume an abandoned node without re-reading every value or decoding the same snapshot twice. Preserve cancellation checks and atomic replay guards.
- [x] ONTO-1 Run the external ontology integration on the published Grain revision with and without a cache. Preserve stable projection ownership, the claim decision read ceiling, and independent tenant histories.
- [x] TENANT-1 Keep each run's tenant when no system tenant is configured. Explicit shared definitions stay separate from tenant-local execution and missing sheets stay missing.
- [x] INDEX-2 Keep exact counts and order for filtered sheet history. Bound resident results and avoid loading excluded detail rows when the index decides membership.
- [x] ACTIVE-4 Renew only the queued start belonging to this tick when a child shares the same budget tag and node. Read typed lifecycle events only.
- [x] ACTIVE-5 Keep a later iteration’s queued work leased after a running root requests another tick. Recovery must respect the renewal past the original expiry.
- [x] INDEX-3 Preselect exact nodes, versions and time ranges in sheet statistics and evaluation. Preserve total trace counts, ordering, empty filters and historical timestamp formats.
- [x] VALUES-3 Node trace detail and event ID lookups open only selected objects. Preserve inline outputs, rejected evidence, nil values and iteration context.
- [x] VALUES-4 Resolve reused tick IDs independently across tenants, stores and restarts. Keep external seed values out of process-wide state.
- [x] ROOT-3 Check run origins for every assessment without decoding the run start per node. Prove the same origins across reticks, no-input starts, delegation, cache loss and store-only readers.
- [x] RESULT-2 A top-level completion must skip the delegate handback reads. Preserve handback on real child completions and recover the correct tick when a budget tag is shared.
- [x] TRACE-4 Force concurrent creation at the command boundary. After losing a race, skip refresh if the winner already covers the same evidence. Advance once when the winning writer had older evidence.
- [x] LEARN-3 Consolidating a tree class reads its classifications and joined executions once for both the recent window and the full baseline. Preserve all executions, averages, iteration order and subject identity. Batch reads across independent runs.
- [x] UPGRADE-3 Stop the previous ORC runtime with an unfinished leaf. Reopen with ORC, recover it exactly once, and read the completed result and original event IDs after rollback.
- [x] UPGRADE-4 A cancelled tick from the pinned runtime remains cancelled during recovery and rollback. Preserve its original events and do not dispatch its unfinished leaf.
- [x] UPGRADE-5 Compare parent and delegated child trace links, node evidence, original input and forwarded output across old writer, new reader, execution of the stored parent and old reader.
- [x] RR-20 Verify a failing then repaired campaign with learning on. Await its default judge assessments and require exactly three researcher calls and exactly one model call per model-backed judge.
- [x] READ-4 Check completed and cancelled ticks through the public API. Read only lifecycle changes when checking a run's status.
- [x] ROOT-4 Share a fresh lifecycle read for completion routing, cancellation and budget tagging. Keep current ancestry checks, atomic value writes and cancellation after a warm read.
- [x] LEARN-4 A classification with guards on one tick must keep that scope without reading the tenant position or replaying the tick before append. Reject stale ownership and duplicate assignments.
- [x] LEARN-5 A prior unversioned assignment remains an idempotent standalone decision. Attempting a checkpointed commit for that occurrence must leave no orphaned injection.
- [x] TRACE-5 A child completion before any terminal fact checks the root and trace eligibility once. Later evidence must still refresh terminal and cancelled runs.
- [x] LEARN-6 Batch harvest readings for successful campaigns and per-occurrence judge scores. Preserve occurrence order, failed shapes, the last winning shape, and legacy replay with at most one explicitly requested type scan.
- [x] UPGRADE-6 Replay a saved model workflow in both directions. Verify the exact scripted call count, recorded usage, reservation owner, event IDs, trace and value details before and after executing the saved definition with the new runtime.
- [x] HEAP-3 Repeated terminal workflows must release execution snapshots from memory while running roots retain their progress. Check old trace detail and cold reconstruction, including cancellation and later evidence.
- [x] READ-5 A cold run of a previously used sheet reads its definition without replaying earlier node attempts. Preserve the previous error and status in history and the live node view. Keep the new start free of the previous run’s error.
- [x] READ-6 Bound deadline classification and timeout ownership to the latest relevant record. Preserve the no-event wait, recent activity, timed-out call evidence and durable terminal trace.
- [x] VALUES-5 Resolve a single input by its exact write even after intervening events. Preserve the historical alias path and reject foreign pointers. Verify the PostgreSQL plan on a tenant with one million unrelated writes.
- [x] READ-7 Read a delegated execution family from each tick’s own history once. Preserve the recorded node definitions and both sides of the forwarded value without projecting execution state again.
- [x] HEAP-4 Change one value through 32 sequential leaves. Bound cache writes for the entire run, re-open its original definitions and resolve the last value and trace with no process cache.
- [x] READ-8 Create, rename, export, publish and execute a workflow after a prior run. Share authored node declarations without rereading attempts. Keep old trace names and current node status.
- [x] READ-9 Extract metadata for the caller’s workflow without loading prior executions. Read nodes once and consult blackboard declarations only for inference. Check persisted metadata, overrides, isolation and missing sheets.
- [x] INDEX-4 Find a workflow by exact name without reading unrelated versions or draft edits. Check renamed, deleted, long and case-distinct names, duplicate refusal, manual IDs and unchanged builds.
- [x] ACTIVE-6 Show two active runs of one workflow using one read of their authored node names. Preserve both tick identities, progress and node types. Keep unrelated attempts out of the name lookup.
- [x] MAP-1 Concurrent mapped leaves join each result to its own item. Bound whole-tick reads independent of item count and retain one aggregate with ordered output and complete trace detail.
- [x] MAP-2 Skip irrelevant composite routing checks for direct map items. Bound reads of completion history and avoid resolving already supplied item inputs from the shared blackboard. Keep output order and source identity under concurrency.
- [x] MAP-3 A map child completion that schedules another item loads its immutable definition once and skips the changing blackboard. Preserve final schema checks, lease stamping, duplicate delivery and cold recovery.
- [x] READ-10 Advance a legacy sequence from incremental progress. Verify ordered continuation, every child and parent completion, original aggregate and replayed values. Bound fresh reads of all previous completions and sequence progress.
- [x] READ-11 Join 16 parallel branches under the all-success policy using incremental completion state. Verify all child outputs, one successful parent and bounded unpaged reads.
- [x] MAP-4 A four-worker map of two-step sequences carries forward each item’s own intermediate value, returns the ordered aggregate and replays both steps. Bound full write-stream reads across all items.
- [x] MAP-5 Replay a mapped sequence’s actual forwarded inputs from existing start events. Compare the execution family, one detail, the batched value log and individual reads. Keep newer writes and other iterations out of the answer.
- [x] HEAP-5 Deliver a completed root to the delegate subscriber after the normal terminal readers finish. Check the routing-only read, no delegate work and no retained routing entry.
- [x] EVAL-3 A late completion on a sheet with no judge candidates consults only authored declarations. Skip prior attempts, tick origins, source snapshots and assessment-request history.
- [x] EVAL-4 Resolve an eligible published node from its recorded source after changing the draft attachments. Preserve origin exclusion, defaults and deduplication. Read the start once, release the evaluation entry and leave no per-run routing data behind.
- [x] ROOT-5 Run a checkpointed child and its budget owner through the same workflow with the same leaf ID. Process the child start first. Verify both run once, retain the shared budget tag and stop duplicate starts after a cold reload.
- [x] ROOT-6 A budget-tagged child and its parent each record one trace instance for a shared leaf ID. Verify start IDs, independent success and original parent/child lineage.
- [x] READ-12 Check for an existing run or delegate using a one-row start lookup. Keep the atomic creation guard and the checks on both sides of the delegate claim. Skip the final check on successful dispatch.
- [x] READ-13 A legacy researcher saves four successive checkpoints and a tool receipt. Retry an earlier checkpoint and the same receipt. Check only the latest specific checkpoint and a single matching action. Preserve all original records and both projections.
- [x] STORE-6 Shut down a test runtime with an active asynchronous handler. Verify the handler can finish its real projection before the store and cache close, while crash simulation can still interrupt without waiting.
- [x] STORE-7 Finish a delayed tenant discovery after shutdown has fenced the watcher. Verify no new poller starts and no worker survives normal teardown.
- [x] HEAP-6 Finish repeated background tasks in a long-lived test context. Verify the supervisor drops completed work, keeps outstanding work until it finishes and refuses new work beyond the shutdown fence.
- [x] UPGRADE-7 Keep the older projection cache under its own release key and populate a separate empty candidate cache. Reopen the old cache on rollback and verify both old and newly written runs, values and totals without an event append.
- [x] READ-14 Resolve the recorded workflow by the start ID already read with its blackboard. Verify same-start retrieval needs no definition tail read. A new iteration must use its own definition and retain current cancellation checks.
- [x] LEARN-7 Let a scripted consolidation finish its workflow and record the no-operation decision for the requesting event before stopping processors. Keep the origin exclusions in the actual prompt.
- [x] TRACE-6 Store final routing evidence and completion in the same guarded append. Compare event order, full trace, parent links and write count. Retain the legacy separate-append replay and genuinely late revision cases.
- [x] TRACE-7 A second iteration receives its final routing summary after its terminal trace. Link children to their own iteration, keep the first iteration stable, and accept one revision. Repeat with recorded historical links and reject unproven replacement links.
- [x] TRACE-8 An execution value and late evidence arriving during assembly cannot be covered by a stale output profile. Verify the published source position, projected profile and settled redelivery.
- [x] ROOT-7 A single durable root leaf completes via one route. Replaying its completion must issue no second terminal command.
- [x] ROOT-8 While iteration two is executing, redeliver iteration one's completion. Keep the second iteration live and complete it with the original budget and correct result.
- [x] READ-15 Finish a run with direct, seeded and referenced writes plus an unused key. Retain the exact ordered output keys without a second value stream read.
- [x] VALUES-6 Follow a delegated input by its exact write and check the stored input profile. Preserve aliases, reference chains and missing sources. Reuse one read for several keys from the same parent.
- [x] READ-16 Start and inspect a provider attempt using the exact node-start ID. Bound ordered lookups to one tick row, guard against adjacent, unrelated and non-start records and keep unordered legacy IDs.
- [x] READ-17 Commit a researcher through full snapshots and deltas. Inspect after each step, clear hot state and repeat an old attempt. Verify exact state, cadence and idempotence without repeatedly reading the start of the stream.
- [x] READ-18 Preserve a researcher's maximum observed duration on completion without replaying every saved sandbox. Keep ownership, cancellation and retry guards intact.
- [x] HEAP-8 Time out a researcher with a saved checkpoint and no completed node. Release its hot working state at terminal publication. Rebuild the saved sandbox and retain the timeout trace.
- [x] READ-19 Inspect two researchers on one tick in the same projection. Preserve the attempt identities of both, and retain only each current snapshot and required deltas.
- [x] READ-20 A cache-free researcher lookup stays scoped to the requested tick and node. Verify an absent state, a checkpoint and a legacy or corrupted chain.
- [x] HEAP-7 Consecutive self-contained V2 checkpoints keep only the latest full state. Keep attempt identity and validate superseded V3 predecessors until a newer V3 full snapshot.
- [x] VALUES-7 Check sandbox identity across memory and durable projection reads. Preserve Clojure map entries, lists, deltas, and rejection of changed values after the in-memory cache is cleared.
- [x] EVAL-5 Assess a published composite once from its recorded completion, descendant reads, forwarded output and root inputs. Keep earlier, unrelated files closed and use a single write history for the target tick. Preserve assessment and score on replay.
- [x] EVAL-6 Assess a leaf with file-backed inputs and outputs. Verify the specific request, original task, actual values and a single completion lookup. Missing required evidence must remain visible.
- [x] LEARN-8 Classify a failed reflection from its most recent relevant failed completion without fetching unrelated values, provider logs or other ticks.
- [x] EVAL-7 Assess two mapped sequences with separate values. Each judge must see the input and output of its own item and the correct original task.
- [x] EVAL-8 Redeliver a completed child assessment through one SQLite connection. Preserve child order and outcomes without nested reads or a second launch. Check batched dependency reads.
- [x] EVAL-9 Reopen historical assessment events. Filter assessment, version, trend and alert reads by their stored tags. Batch reports over selected assessment and subject IDs without duplicates.
- [x] EVAL-10 A structural judge opens only the generated tree it grades. A custom judge that does not declare the original task need not open unrelated seed values.
- [x] INDEX-5 Read node type and tree fingerprint metrics across sheets after alternating writes. Compare each rollup before and after clearing memory without replaying sibling metrics.
- [x] EVAL-11 Retrieve only the requested tick, sheet and node's learning scores in emission order. Preserve per-judge metadata, duplicates and empty results.
- [x] LOAD-2 Hold the final trace append beyond the benchmark’s old observation window. Count the complete trace and every successful transaction even when publication follows execute. Record the cache bytes separately from event bytes.
- [x] LOAD-3 Seed thousands of traces through the pinned runtime on two sheets. Check filtered history, cross-sheet and family pages, old and late evidence, cold indexing, warm incremental reads and rollback on local SQL stores.
- [x] LEARN-9 Warm a node type and tree fingerprint across sheets. After unrelated and matching appends, check a previously unseen target, origins, full baseline and ordered evidence. Avoid repeating a tenant’s completion history. Preserve historical completions without target tags.
- [x] LEARN-10 Fit a small evidence budget over many matching historical runs. Read only the newest batches needed for facts and scores, keep the full eligible baseline, and compare both exclusion timestamps, counts and the ordered result with unbounded replay.
- [x] LEARN-11 Run a mapped workflow whose single leaf completes across several evidence batches on the same tick. After a late judge score, join the score to every corresponding observation while reading the tick and node only once per gather.
- [x] LEARN-12 Select several mapped items from a single node for on-demand learning. Preserve each recorded input and its own output, resolving the tick’s write history once. A missing value belongs only to its own observation.
- [x] LEARN-13 Check origins for a growing cross-workflow history using stable groups of tagged ticks. Reuse prior groups, bound requests, isolate tenants and include a late first start without ignoring its assessment origin.
- [x] LOAD-4 Exercise cross-workflow learning against 8,192 unrelated completions and 128 legacy target completions on SQLite and PostgreSQL. Compare cold, warm, post-eviction and incremental behavior, old sheet-only tags, output order and scope. Keep cold cache writes below one tenth of the fixture’s raw response bytes and repeat lookups free of cache writes.
- [x] RESULT-3 Apply many delegated child results to one parent tick. Bound completion records read in the command and atomic guard. Preserve legacy delivery identity, distinct iterations, retries, restart and competing writes.
- [x] RESULT-4 Deliver the same child to a second mapped visit between a checked read and the atomic append. Require the exact previous boundary, one winner, a collision and harmless retries of both visits.
- [x] UPGRADE-8 Redeliver a stored delegate result twice across the old and candidate runtimes. Keep exact original IDs, family shape and outputs on both SQL stores. With a rebuilt candidate view, avoid reading the same completion again.
- [x] UPGRADE-9 Retry an older GEPA proposal with an inline prompt. Reuse the original call ID and token count. Verify the tenant head stays unchanged and that no transaction or duplicate call was appended.
- [x] RESULT-5 Read public usage for a parent, 129 child ticks and a grandchild alongside an unrelated run. Check child starts and charges in groups of up to 128, own usage, token spelling, cost and the empty family.
- [x] RESULT-6 Deliver a completed run with sibling and nested results. Batch child reads, reuse the root, and retain all recorded node identities, outputs, usage and completion order.
- [x] READ-21 Read sibling family details in bounded groups. Retain original definitions, reference sources, exact tick ownership and durable order.
- [x] UPGRADE-10 Repeat historical delegation on SQLite and PostgreSQL using a shared local file store. Preserve prior event IDs, source references, file sizes and content digests. Verify both generations of inputs, outputs and trace detail after rollback, and reject an unavailable file on upgrade.
- [x] VALUES-8 Exercise researcher readback with missing source events on a real SQLite store. Verify exactly which null writes were replaced, preserve completion IDs and order, and distinguish explicit null from missing references with null, false and zero seeds.

### Compatibility with published Grain

- [x] HEAP-9 Run the public execution and recovery probes on unmodified Grain. Inspect live, terminal and late-reader memory without invalidating it. Keep unrelated owners, inherited tags, resumed progress and historical definitions independent.
- [x] HEAP-10 Repeat a processor view at one tenant head, then complete a node while the delivery is still held. Reuse only an unchanged view. Verify the new source, tenant isolation and durable reconstruction.
- [x] UPGRADE-11 Open a previously populated execution-context partition with the new reader. Preserve workflow definition, current blackboard, and old reader after rollback. Reopen the old and new runtime against one disposable cache and verify prior event IDs.
- [x] HEAP-11 Add checkpointed children under one budget. Compare repeated parent definition reads before and after fan-out. Check parent and child sources, the first tagged start and cancellation without rewriting the saved structure.
- [x] READ-22 Repeat a trace page with an unchanged sheet. Verify no event reads even after clearing L1. Check tenant separation, rename and deletion, including the missing-sheet error.
- [x] REPLY-1 Reuse both historical and current proposal evidence with the recorded call identity and token charge. Verify retry does not advance the tenant event position or emit an empty transaction.
- [x] REPLY-2 Repeat a delegate result after clearing process memory and after a new iteration. Check no tenant position change on either retry, permit the new iteration once, and preserve the concurrent delivery guard.
- [x] REPLY-3 Deliver a late node result after cancellation. No value, completion or empty transaction may be written. Preserve the cancellation and original completion on replay.
- [x] REPLY-4 Deliver a root completion after cancellation with and without ephemeral routing evidence. A cancelled root requests no empty transaction. Preserve new summaries, already recorded summaries, terminal evidence, guarded completion and running re-ticks.
- [x] HEAP-CONTROL Read a sheet and its blackboard through regular and partitioned projections. Check that the retention probe sees both, skips unrelated tenants or partitions and fails loudly for an unregistered model.
- [x] DRAIN-1 Block inside a live subscriber effect and start teardown. The effect can read back the recorded sheet before teardown closes resources.
- [x] DRAIN-2 Time out a real code leaf that holds its return after interruption. Deliver the terminal trace promptly, then start supervised shutdown. The worker must finish its last projection before the event store or cache closes. Keep the timeout and reject the late result.
- [x] DRAIN-3 Refuse admission for a scheduled leaf, model condition, researcher and delegate at worker startup. Verify that no provider, child or completion runs and a later delivery still sees the original start.
- [x] DRAIN-4 Hold a scheduled worker before it starts. Its queued lease must still renew. Cancel it through the public interface, then try to run the cancelled task. The leaf must not run, retain a live lease or keep writing renewals.
- [x] DRAIN-5 Hold one queued start and one running leaf. After a renewal on each, stop admitting background work. Neither renewal path may read or write again after refusal. The queued entry must retire.
- [x] DRAIN-6 Reject executor submission for a leaf, researcher and delegate. Propagate the original exception and stop renewing the abandoned start. Preserve a replacement queued for the same visit while submission was in flight.
- [x] DRAIN-7 Stop a supervised host while a delegate waits on a child whose local observer has been replaced. The worker must release its lease and leave the replacement intact without writing a timeout, cancellation or failure. A real child worker must still drain.
- [x] DRAIN-8 Run two real Grain tenant pollers successively on one fixture. Read the actual LMDB cache from each worker. Drain both executors, close the cache while the idle reader threads are still alive, then let those threads exit and verify they have stopped.
- [x] MAP-RECOVERY-1 A checkpointed child sharing its parent's budget and map node IDs cannot claim a pending parent item. After losing the parent's coordinator before dispatch, public recovery starts each parent item once and both ticks retain their own results.
- [x] MAP-RECOVERY-2 Public recovery of an interrupted map rejoins completed items and queues only pending work from one owned, typed frontier snapshot. The resumed map uses its installed source and never scans all tick events or loads unrelated value files.
- [x] MAP-RECOVERY-3 After coordinator loss between recording and delivering a recovered parent start, the receiving worker reconstructs from its own durable facts once and preserves the originally declared source when a later item overwrote that key.
- [x] MAP-RECOVERY-4 A repeated public recovery scan while the resumed parent waits for delivery preserves any pending dispatch reservation. One resumed map start must dispatch each previously unstarted child once and reach a terminal result.
- [x] MAP-RECOVERY-5 A map child writing only the parent source or aggregate still has explicit writes. Recovery preserves the original item without opening unrelated files or the ignored overwrite, and never substitutes the newest item seed.
- [x] MAP-RECOVERY-6 An interrupted map with a successful zero-write item keeps the established fallback to that iteration's non-seed writes, then to eligible seeds and latest values if none. Recovery loads only selected values and preserves the same result as uninterrupted delivery.
- [x] MAP-RECOVERY-7 A repeated public recovery scan after the resumed parent's delivery but before a durable child completion is handled cannot consume that item’s next dispatch. The coordinator advances once and completes without a replacement tick.
- [x] FENCE-1 Cancel a tick between completion validation and the append. Reject the entire late write, leave the original value in place and keep the projected cancellation.
- [x] FENCE-2 Race a delegated result with cancellation. Enforce cancellation and delivery identity together. Preserve one successful completion for each distinct visit and read only the concurrent tail.
- [x] FENCE-3 Cancel a parent between child validation and append. Drop both ordinary and delegated results, leave unrelated cancellations harmless and limit the atomic read to events after the checked position.
- [x] FENCE-4 Stop failed-node delivery after a late cancellation of the tick or parent. A rejected retry must leave the event position alone. A legitimate failure still records its error.
- [x] FENCE-5 Interleave 32 unrelated handbacks between deliveries to a nested delegate. Use the position checked by both projections, avoiding any old completion in the atomic guard.
- [x] FENCE-6 An ancestor cancelled before or during a child’s terminal command prevents the child completion and summary. Preserve normal closure, same-tick timeout and duplicate terminal rejection.
- [x] FENCE-7 A checkpointed researcher cannot complete or fail after a concurrent parent cancellation. A new claim must reject the prior owner, and a valid owner can complete only once without rereading historic ownership inside the append.
- [x] FENCE-8 Pause the real append of a running iteration, next start and routing summary. Cancel the execution. Keep the trace cancelled, the first result intact and the next iteration absent.
- [x] FENCE-9 Stop a named Grain completion poller after the re-tick pair commits but before checkpointing. Resume, catch up to the final leaf, and prove one start and result per iteration with the normal terminal trace.
- [x] READ-23 Count conditional append predicates and the records they examine separately from reads and tenant-head checks in the real 1 to 128 step workload. Bound both kinds of reads and verify no rejected write.
- [x] READ-24 Run the same draft repeatedly, clear process memory, and check that a warm node-definition lookup starts after the last checked history even when nothing changed. Rename a node and verify both the next draft and a previous execution’s recorded name.
- [x] READ-25 Repeat a published execution without intervening publication. Verify the next version lookup continues after the checked history and that publishing a second version leaves the first version executable with its original definition.
- [x] READ-26 Run a draft after many value edits and repeated executions. Check incremental reads through an unchanged interval with no process cache. Confirm the latest saved value, subsequent change, explicit override and unchanged draft.
- [x] READ-27 Check judge eligibility repeatedly on a large settled workflow. Bound the cache data loaded, then attach and remove a judge and verify the exact public results.
- [x] FENCE-10 Allow a deadline to record its own timeout. Reject a delayed timeout that would replace a manual cancellation, even when the manual cancellation wins during a root or delegated terminal append.
- [x] FENCE-11 A parent node timeout can complete the tree without a separate cancellation. Stop subsequent and competing child values, failures, owned researcher results and terminal completions. Preserve unrelated work.
- [x] FENCE-12 Follow the real ancestry past sixteen levels. Cancel the first execution between a deep leaf’s validation and append, then deliver the previous level’s pending completion. Neither may cross the cancellation.
- [x] UPGRADE-12 Write six researcher checkpoints with the old library and complete the campaign on this release. Reject a duplicate completion. With the old library, recheck all event IDs, the sandbox, the recorded maximum and the exact completion after rollback on SQLite and PostgreSQL.
- [x] FENCE-13 Cancel a parent just after a child records its deadline or while it appends its timeout terminal. Preserve one retrievable timeout trace at the recorded instant and recover the timeout from durable history. The child cannot write a later tree completion. The ordinary deadline still uses its original terminal event.
- [x] FENCE-14 Race a caller’s deadline against a manual cancellation of that same tick. When cancellation wins, the blocking result, durable trace and event history agree. No late timeout replaces it.
- [x] RECEIPT-1 Delay an evaluator checkpoint for a completed researcher. Settle the original receipt, trace and matching checkpoint before replay. Verify the same events, evidence and usage without another dispatch.
- [x] FENCE-15 Deliver the original researcher start again after its checkpoint yields. Only the queued successor may claim the next epoch and call the provider. Verify both claims and the final output.
- [x] FENCE-16 Finish a two-quantum campaign. Redeliver its successor and original starts after completion. Preserve the durable result, frontier claims and model call count. Wait for the competing worker in the original tool race.
- [x] FENCE-17 Fail a frontier claim after a yield. An error on a delayed original must leave the successor live. The same error on the actual successor must fail the campaign without a second provider call.
