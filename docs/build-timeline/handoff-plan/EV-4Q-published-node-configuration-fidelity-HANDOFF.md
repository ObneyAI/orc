# EV-4Q implementation handoff — published-node configuration fidelity

## Status and dependency gate

EV-4P, EV-4, EV-4R, UP-1, and SIO-1 are implemented and independently inspected. Consume their current public
surfaces; do not recreate or revise them. This slice is ORC immutable-version fidelity only. It does not implement
ontology harvesting, R-inject, behavior minting, ontology evolution, or a new behavior-tree primitive.

The orchestrator ran scoped `/propagate` for the five EV-4Q obligations and recorded unchecked DET-E2E-155. The
generated public tracer is:

`components/orc-service/test/ai/obney/orc/orc_service/published_node_configuration_contract_test.clj`

After correcting one query-translation error in the generated test, the unchanged behavioral contract is genuinely
RED:

```text
Ran 1 tests containing 8 assertions.
3 failures, 0 errors.
{:test 1, :pass 5, :fail 3, :error 0}
```

The failures are material:

1. Public immutable-v1 readback returns an empty researcher node snapshot instead of the eleven authored fields.
2. Exact-v1 execution fails because the reconstructed researcher has `:writes []`.
3. The declared `:answer` output is therefore absent.

Publication itself, exact version selection, execution identity, trace-family cardinality, and durable trace version
are already green. Preserve those controls.

## Read first

Read these completely before editing:

1. `AGENTS.md`
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`
3. `docs/ORC-PRINCIPLES.md`
4. `components/orc-service/CONTEXT.md`
5. `docs/RLM-GUIDE.md`
6. `docs/DSL-REFERENCE.md`
7. `docs/build-timeline/issues/ontology-evolution-contract/EV-4Q-complete-published-node-configuration-fidelity.md`
8. `docs/build-timeline/issues/ontology-evolution-contract/README.md`
9. `components/orc-service/test/ai/obney/orc/orc_service/published_node_configuration_contract_test.clj`
10. `components/orc-service/test/ai/obney/orc/orc_service/published_delegate_snapshot_test.clj`
11. Version, export/import, RLM, map-each, and node-constructor tests relevant to each cycle before changing that kind
12. `components/orc-service/src/ai/obney/orc/orc_service/core/commands.clj`, especially `build-node-tree`
13. `components/orc-service/src/ai/obney/orc/orc_service/core/runtime.clj`, especially `parse-snapshot-nodes`
14. `components/orc-service/src/ai/obney/orc/orc_service/core/dsl.clj`, especially constructors and export mapping
15. `components/orc-service/src/ai/obney/orc/orc_service/interface.clj`

The shared tree is intentionally dirty. `commands.clj` and `runtime.clj` contain inspected UP-1/EV-4R work. Preserve
every unrelated hunk and make surgical edits only.

## Verbatim specification excerpt

Do not edit the specification. The orchestrator is its only writer.

```allium
value NodeConfiguration {
    value: Any
}

entity WorkflowVersion {
    workflow: Workflow
    number: Integer
    description: String?
    published_at: Timestamp
    definition: Any
}

rule PublishWorkflow {
    when: PublishWorkflow(consumer, workflow, description)
    let next_number = (workflow.published_version_number ?? 0) + 1

    ensures: WorkflowVersion.created(
        workflow: workflow,
        number: next_number,
        description: description,
        published_at: now,
        definition: snapshot(workflow)
    )
    ensures: workflow.published_version_number = next_number
    ensures: workflow.draft_dirty = false
}

rule StartWorkflowExecution {
    when: RunWorkflow(consumer, workflow, inputs, options)
    requires: inputs_valid_for(workflow, inputs)
    requires: options.version_number = null or exists WorkflowVersion{workflow: workflow, number: options.version_number}
    requires: options.requested_execution_identifier = null or
        requested_execution_identity_is_unused_or_compatible(
            options.requested_execution_identifier,
            workflow,
            inputs,
            options
        )
```

```allium
rule ReplResearcherEmitsTree {
    when: ResearchIterationEmitsTree(node_execution, generated_tree)
    requires: node_execution.status = running
    requires: node_execution.node.kind = repl_researcher
    requires: generated_tree_valid(generated_tree)

    ensures: GeneratedTreeExecutionRequested(
        parent_node_execution: node_execution,
        tree: generated_tree,
        remaining_budget: remaining_budget(node_execution)
    )
}
```

## Exact change

Establish a complete, explicit inventory of every behavior-affecting configuration field for each supported node
kind. Make publish snapshot construction, public immutable readback, export/import, and published runtime parsing
agree on that inventory. Prefer one authoritative pure mapping; if architecture prevents one implementation, add an
executable equivalence contract that makes drift impossible to hide.

The source audit already proves these gaps; independently verify them before editing:

- `build-node-tree` has no complete `:repl-researcher` serialization branch.
- Published leaf serialization drops `:options`.
- Published researcher parsing omits at least browser tools, RLM configuration, and timeout.
- The public researcher constructor/export path does not consistently carry timeout.
- Export has a separate, partial node mapping that can drift from publish.

Preserve false, zero, empty string, and empty collection values. Do not use truthiness-based `cond->` clauses when
presence itself changes behavior. Preserve the public draft semantics exactly; do not add defaults in the snapshot
path that were not authored.

The ontology boundary is explicit: this work preserves authored configuration but does not choose or widen an
ontology scope. A behavior-memory scope and a goal-specific evolutionary `ontology-id` remain separate. If a fix
would alter harvesting, R-inject, behavior selection, graph retrieval, or ontology writes, stop and report the
overlap instead of editing it.

## TDD cycle list

Work vertically, one public test at a time. Never write the whole matrix before implementation.

1. Re-run only the generated researcher tracer and witness the exact 1-test/8-assertion RED above. Do not edit it.
2. Make that tracer GREEN through public build → publish → read v1 → execute exact v1 → trace readback. The snapshot
   must retain instruction, reads, writes, model, MCP tools, browser tools, max iterations, RLM map, context,
   timeout, and options, including explicit false/zero/empty values.
3. Add one public leaf round-trip tracer, RED first, covering ordinary LLM/code behavior-affecting fields including
   options and retry. Make it GREEN before adding another test.
4. Add and close one condition tracer.
5. Add and close one parallel tracer, including success/failure policy.
6. Add and close one map-each tracer, including source/item/output/max-concurrency and failure-preservation fields;
   read failure attribution from the durable projection.
7. Re-run and, only if coverage is genuinely absent, add one delegate tracer covering target sheet, mappings,
   inheritance, and timeout. Preserve the already-inspected EV-4P contract.
8. Add and close one composite/tree-shape tracer proving child identity and order survive publish.
9. Add one public equivalence tracer comparing authored draft, exported definition, immutable snapshot, and parser
   input for the complete inventory. Make it RED before any refactor toward a canonical mapping.
10. Refactor only while all prior cycles remain green. Then run version lifecycle, export/import, RLM, delegate,
    map-each failure-attribution, runtime, and deterministic E2E regressions.

Generated and existing tests are contract. Never weaken, delete, skip, narrow, over-mock, or rewrite them merely to
pass. If a generated assertion conflicts with a real public contract, stop and classify the translation divergence.

## Do NOT touch

- `specs/*.allium`, including `specs/orc-service.allium`.
- `specs/COVERAGE.md`, checklist state, issue status, README status, ADRs, or glossary; the orchestrator owns them.
- The generated `published_node_configuration_contract_test.clj`.
- Any ontology production/test file, ontology IDs, behavior-memory search, harvesting, R-inject, behavior minting,
  central evolver semantics, or ontology issue.
- SIO/LiteLLM provider behavior, UP-1 budgets, EV-4R requested-execution behavior, Grain internals, re-tick semantics,
  delegate selection semantics, or a new loop/repeat/decorator primitive.
- Git staging, commits, pushes, deploys, cleanup, stashes, or unrelated dirty-tree work.

## Live QA owned by the orchestrator

Do not claim these. After your deterministic report, the orchestrator will independently run `/inspect-orc`, public
published-version probes, `/weed` in check mode, Allium check/analyse, the five-obligation audit, the recursive RLM
live probe, and the Principle-14 map-each failure-attribution probe. Real-provider proof remains coordinated with
EV-15; do not consume provider credentials or call external models without instruction.

## Required report-back

- Exact RED and GREEN commands, totals, and the complete node-kind/field matrix.
- Public immutable-version readback, exact-version result, and durable trace/projection evidence.
- Protected-file hashes before/after, focused/broad suites, `clojure -M:poly check`, `git diff --check`, staged-file
  check, and orphan-process evidence.
- `5 obligations, M covered, K uncovered`, naming and reasoning every uncovered obligation.
- Every divergence classified as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Every mock, stub, TODO, skeleton, skip, cap, provider substitution, harness limitation, and personal misstep.
- Do not claim `/weed`, Allium convergence, `/inspect-orc`, live-provider behavior, acceptance, staging, or commit.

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

Project-specific, equally binding:

- Use ORC's events-first execution model; verify projections as well as returned values.
- Keep deterministic structure around LLM work, preserve direct atomic LLM/code leaves, and retain `:delegate` as
  the durable submethodology seam.
- Every direct v3 event-store operation remains tenant-scoped; adapter-exposed commands/queries stay
  deny-by-default with explicit authorization.
- Confirm zero orphan this-repo JVMs after tests; never use a blanket JVM kill.
- Commit, stage, deploy, or publish only when explicitly asked.

## Inspection continuation — leaf context and judge attachments

Independent `/inspect-orc` falsified the first implementation after its focused and brick-green claims. The new
public contract is:

`components/orc-service/test/ai/obney/orc/orc_service/ev4q_inspection_test.clj`

It is protected and must not be edited. Exact RED:

```text
1 test, 4 assertions, 2 failures, 0 errors
```

The draft control retains both `:context {:top-k 0 :include-patterns false}` and `:judges ["quality"]`. Export
drops `:judges`; immutable v1 drops both `:context` and `:judges`. Repair the complete leaf mapping through export,
publish, and published parsing as one vertical cycle. Preserve the explicit false/zero values. Do not weaken the
test or remove judge behavior from the public inventory.

After this test is GREEN, stop for renewed independent inspection. Do not preemptively change workflow-level judge
declarations; inspection has identified that as the next adversarial question but has not yet established its public
RED or exact intended snapshot shape.

## Inspection continuation — immutable judge definitions and resolution

Renewed `/inspect-orc` established the workflow-level defect. The new protected public contract is:

`components/orc-service/test/ai/obney/orc/orc_service/ev4q_judge_definition_inspection_test.clj`

Protected baseline was 8 tests / 46 assertions green. The new test is genuinely RED:

```text
1 test, 4 assertions, 2 failures, 0 errors
```

Both public export and immutable v1 return nil for `:judges-schema`, while the immutable node correctly retains its
`["quality-v1"]` attachment. Root cause is code-mapped: export and publish snapshot builders collect sheet,
blackboard, and nodes but never `rm/get-judges`.

Repair this in vertical cycles:

1. Reproduce the protected RED unchanged. Preserve workflow judge declarations in export and immutable snapshot,
   then make only that test GREEN.
2. Add one public version-isolation tracer, RED first. Publish v1 with a named judge definition and attachment;
   mutate/rebuild the draft so the same judge name has materially different configuration; execute exact v1 and
   prove evaluation resolves the v1 attachment and v1 declaration from the tick's immutable execution context, not
   the mutable live sheet. Read the durable judge score/evidence projection back. Do not merely assert snapshot data.
3. Make the minimum execution-context and evaluation-resolution change. Snapshot-based ticks must carry the
   selected version's judge declarations. Draft/snapshot-less execution retains its existing live read behavior.
   Do not copy mutable definitions after the tick begins.
4. Re-run existing judge runtime/default/explicit-empty/completion-kind/custom-judge tests, version lifecycle,
   generated EV-4Q, matrix, and both inspection contracts. Stop for renewed independent inspection.

This necessarily crosses the public evaluation consumer because that is where the leak occurs; it does not authorize
changing judge scoring semantics, Living Description gating, harvesting, R-inject, ontology behavior, or defaults.
If the durable score projection cannot identify which criteria/version was used, stop and report the observability
gap rather than asserting only a mocked call.

## Inspection continuation — portable import fidelity

Final inspection established the strict recursive published-v1 proof and then stopped on the next real defect. The
new protected public contract is:

`components/orc-service/test/ai/obney/orc/orc_service/ev4q_import_fidelity_inspection_test.clj`

The preceding EV-4Q baseline, including the recursive proof, is 11 tests / 86 assertions green. Import fidelity is
genuinely RED:

```text
1 test, 4 assertions, 2 failures, 0 errors
```

Export correctly carries `:judges-schema` and the leaf's `:judges ["quality"]`; public `import-sheet` recreates
neither. Root cause: `import-sheet` ignores the exported judge declarations, and `import-node!` never reattaches
node judge names.

Repair only this portable boundary in one cycle:

1. Reproduce the protected RED unchanged.
2. During import, declare every exported judge through the existing public command path before importing nodes.
3. After importing a leaf/researcher node, attach its exported judge names through the existing command path,
   preserving explicit empty attachments as intentional default suppression where the current command supports it.
4. Make the exact test GREEN and run export/import, DSL roundtrip, judge declaration/attachment, and EV-4Q focused
   regressions. Stop for renewed inspection.

Do not invent judge merge/update semantics. Import targets in this tracer are empty. If collision behavior for an
existing target is ambiguous, stop and report it instead of silently overwriting or skipping declarations.

## Inspection continuation — published researcher judge attachment

Acceptance inspection reran the current EV-4Q set at 12 tests / 90 assertions green, then found one serializer
drift. The new protected public contract is:

`components/orc-service/test/ai/obney/orc/orc_service/ev4q_researcher_judge_attachment_inspection_test.clj`

It is genuinely RED:

```text
1 test, 5 assertions, 1 failure, 0 errors
```

The public `:sheet/set-node-judges` command successfully attaches `["quality"]` to a researcher. Draft and export
retain it; immutable v1 returns nil. Add `:judges` to the published researcher snapshot inventory by key presence,
make only this test GREEN, run the EV-4Q focused set, and stop for renewed acceptance inspection. Do not change the
high-level researcher constructor, judge semantics, import behavior, specs, or tests in this cycle.

## Inspection continuation — absent versus explicit-empty researcher judges

Renewed acceptance inspection reran the eight EV-4Q namespaces at 13 tests / 95 assertions green, then found a
published-parser presence bug. The new protected public contract is:

`components/orc-service/test/ai/obney/orc/orc_service/ev4q_researcher_default_judge_presence_inspection_test.clj`

Exact RED:

```text
1 test, 9 assertions, 1 failure, 0 errors
```

Draft control has no `:judges` key when no attachment was authored. Exact published-v1 tick context incorrectly has
the key with nil. Explicit `:judges []` correctly remains present and empty. This distinction is behavioral:
evaluation uses key presence to choose between the five opted-in researcher defaults and explicit suppression.

Change published parsing to associate `:judges` only when the snapshot node contains that key. Preserve nil if it
was explicitly authored as nil, preserve explicit empty, and preserve absence. Re-run the exact test and EV-4Q
focused set, then stop for acceptance inspection. Do not change default-judge semantics or evaluation code.

## Inspection continuation — portable leaf executor tools

Final acceptance inventory found a supported leaf executor field still missing from the portable boundary. The new
protected public contract is:

`components/orc-service/test/ai/obney/orc/orc_service/ev4q_leaf_tools_roundtrip_inspection_test.clj`

Exact RED:

```text
1 test, 6 assertions, 2 failures, 0 errors
```

The public executor command authors `:tools [:search]`; live draft and immutable v1 retain it. Export returns nil,
and import consequently reconstructs nil. Add key-present `:tools` to leaf export and pass it through the existing
executor command during import. Preserve explicit empty tools if authored. Make the exact test GREEN, rerun the
EV-4Q focused set, and stop for acceptance inspection. Do not change tool invocation semantics or providers.

## Inspection continuation — generated DSL judge fidelity

Acceptance inventory established that public EDN export/import is now faithful but generated DSL code is not. The
new protected public contract is:

`components/orc-service/test/ai/obney/orc/orc_service/ev4q_dsl_code_judge_roundtrip_inspection_test.clj`

It evaluates generated source under a fresh workflow identity so prior declarations cannot mask loss. Exact RED:

```text
1 test, 3 assertions, 3 failures, 0 errors
```

`export-to-dsl` omits the workflow `judges` form and leaf `:judges ["quality"]`; the regenerated workflow therefore
has `{}` declarations and nil attachment. Repair `workflow->form` to include exported declarations and leaf/researcher
node forms to preserve key-present attachments, including explicit empty. Keep emitted option ordering deterministic.
Make this test GREEN, rerun DSL roundtrip and EV-4Q focused suites, then stop for acceptance inspection. Do not alter
judge behavior, IDs, scoring, or EDN import/export.

## Inspection continuation — gated tool-caller builder fidelity

Final field inventory confirmed `:tool-caller-fn` is a public behavior-affecting **string FQN**, not a closure. The
command schema accepts it, the read model projects it, and code/researcher execution resolves the named builder to
construct the injected `call-tool-fn`. The new protected public contract is:

`components/orc-service/test/ai/obney/orc/orc_service/ev4q_tool_caller_fidelity_inspection_test.clj`

Exact RED:

```text
1 test, 10 assertions, 6 failures, 0 errors
```

Draft configuration and execution pass. Export and immutable v1 omit the builder; exact v1 therefore fails with a
nil tool caller; import also omits it and fails. Preserve key-present `:tool-caller-fn` through publish parsing,
EDN export/import, and generated DSL for every public node kind that supports the field. Use only its serializable
FQN; never persist or export a resolved function/closure. Make the exact test GREEN, rerun generated-tree tool-gate,
researcher tool-caller, MCP, DSL roundtrip, and EV-4Q focused suites, then stop for acceptance inspection. Do not
change permission/gating semantics or the process-local `:call-tool-fn` capability.

## Broad-gate continuation — L2 cache-version test harness drift

Final inspection reached the exact headless ORC brick after the public inventory was clean. All EV-4Q, tool, MCP,
RLM, judge, DSL, and map-each namespaces passed before `l2-storage-test` failed 4 of 24 assertions. Isolated rerun is
6 tests / 24 assertions / 4 failures.

Root cause is measurement drift: the tick execution-context read model moved from version 4 to version 5 when its
stored shape gained immutable judge declarations. Production cache statistics prove writes under
`tick-execution-contexts-5-*`; the test hardcodes version 4 at its raw-cache lookups and therefore observes nil/zero.

Repair only the test harness. Replace its duplicated literal with the authoritative production read-model version
or a public helper that exposes the current cache identity. Do not revert the production version bump, weaken size/
write assertions, or special-case cache behavior. Reproduce isolated RED, make it GREEN, run the relevant L2/cache
tests, and stop for renewed broad acceptance inspection.
