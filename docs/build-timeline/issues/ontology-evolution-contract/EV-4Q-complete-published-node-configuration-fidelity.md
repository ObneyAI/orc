# EV-4Q — Complete published-node configuration fidelity

**Type:** AFK prerequisite repair — inspected  
**Blocked by:** EV-4P  
**Blocks:** EV-6 and the whole-spec EV-14 proof

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/orc-service.allium`](../../../../specs/orc-service.allium), especially `NodeConfiguration`,
`WorkflowVersion`, `PublishWorkflow`, `StartWorkflowExecution`, and `ReplResearcherEmitsTree`.

## What to build end-to-end

Publish representative workflows for every supported executable node kind, read each immutable version through the
public version surface, and execute that exact version. Establish one canonical snapshot representation so every
behavior-affecting field used by draft execution survives publish and parse. The first required vertical tracer is a
recursive `:repl-researcher` with its instruction, reads, writes, model, MCP/browser tools, iteration bound, RLM
configuration, context, timeout, and options preserved; the final matrix must also catch omissions on ordinary
leaves, conditions, and composites rather than repairing one field at a time.

This is serialization fidelity, not permission to change node semantics, invent a loop primitive, or force known
control flow into a lone LLM/RLM node. Direct `:llm` and `:code` leaves remain valid; `:delegate` remains the durable
submethodology seam; recursive `:repl-researcher` remains reserved for genuinely iterative discovery.

## Acceptance criteria

- [x] A public inventory names every behavior-affecting field accepted for each supported node kind and compares
      draft, exported, immutable-snapshot, and published-parser representations.
- [x] Publishing and reading a recursive `:repl-researcher` preserves every configured field, including explicit
      false/zero/empty choices whose omission would change runtime behavior.
- [x] Executing that exact published version uses the requested version and proves recursive RLM configuration at
      the durable trace boundary without a draft fallback.
- [x] Representative leaf, condition, parallel, map-each, delegate, and composite workflows round-trip every
      behavior-affecting field through the same public contract.
- [x] Snapshot construction has one authoritative field mapping, or an executable equivalence test prevents the
      publish and export serializers from drifting again.
- [x] Existing draft, export/import, version lifecycle, delegate, RLM, map-each failure-attribution, and published
      execution suites remain green.
- [x] No ontology special case, node-semantic change, opaque host loop, generated-test weakening, or undocumented
      loss of unsupported configuration is introduced.

## Spec obligations covered

Exactly five stable obligations from `allium plan specs/orc-service.allium`:

- `entity-fields.NodeConfiguration`
- `entity-fields.WorkflowVersion`
- `rule-success.PublishWorkflow`
- `rule-success.StartWorkflowExecution`
- `rule-success.ReplResearcherEmitsTree`

## Prototype and handoff cadence

No prototype is required: source comparison already proves two divergent snapshot builders and missing published
configuration. Do not prewrite the implementation handoff. After EV-4P is independently accepted, the orchestrator
must run `/propagate` for only these obligations, add the deterministic checklist entry, execute the generated public
round-trip tracer to genuine RED, and only then write the fresh-context handoff from the real fields and signatures.
The handoff must seed one-test-at-a-time TDD from that RED and protect every `specs/*.allium` file.

## TDD and `/inspect-orc` stage gate

Start with one recursive `:repl-researcher` tracer through public build, publish, read, exact-version execute, and
trace readback. Expand the matrix one node kind at a time only after each preceding tracer is green. The orchestrator
then runs `/inspect-orc`, `/weed` in check mode, Allium check/analyse, the obligation audit, a real recursive RLM live
probe, and the map-each failure-attribution probe required by ORC Principle 14 before EV-6 may consume the seam.

## Do NOT touch

- `specs/*.allium`; report specification ambiguity to the orchestrator.
- Ontology production code or EV-4 behavior.
- Node execution semantics, re-tick semantics, delegate selection, or runtime budget behavior.
- Generated tests, merely to make implementation pass.
- Git staging, commits, pushes, deploys, or unrelated dirty-tree files.

## Report back

- Exact RED/GREEN commands, totals, and the node-kind/field round-trip matrix.
- Public immutable-version, exact-version execution, and durable trace readback.
- `5 obligations, M covered, K uncovered`, with a reason for each uncovered obligation.
- Every mock, stub, TODO, skeleton, skip, cap, or live-provider substitution.
- Every divergence classified as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Missteps and anything not verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; independently re-run `allium check`, `allium analyse`, and `/weed`; perform the
obligation audit; do not weaken generated tests; do not commit, stage, or deploy unless explicitly asked.

## Inspected result

Accepted after repeated adversarial `/inspect-orc` cycles. The first green implementation was not trusted: inspection
found and drove public RED/GREEN repairs for leaf context/judges, immutable judge declarations and exact-version
resolution, EDN import, researcher judge attachment and absence semantics, leaf tools, generated-DSL declarations
and attachments, and the stable string-FQN tool-caller capability. No closure or process-local capability is stored.

The strict recursive exact-v1 proof changes the mutable draft to terminal mode, then demonstrates that v1 still
performs two Phase-1 calls, emits and executes a Phase-2 child tree, persists the child write, and returns to Phase 1
under the v1 tick context. The provider and judge calls are deterministic injected seams; EV-15 retains ownership of
real external-provider and five-source evidence.

Independent final gates:

- EV-4Q public acceptance set: 18 tests / 129 assertions green.
- Tool, generated-tree, DSL, RLM, MCP set: 70 tests / 263 assertions green.
- Evaluation brick: 109 tests / 434 assertions green.
- Fresh headless ORC-service brick: exit 0 in 6m01s, with every namespace green.
- `allium check specs` and `allium analyse specs`: unchanged 12-spec baseline of 171 diagnostics—31 warnings,
  140 information, zero errors, and zero process findings.
- `/weed` check mode: no unresolved EV-4Q divergence.
- Obligation audit: **5 covered / 0 uncovered**.

The broad gate also exposed a test-harness defect after the tick execution-context read-model version advanced from
4 to 5. The L2 test now reads Grain's registered version rather than a stale literal; its size, scaling, and write-
amplification assertions were preserved and pass. No ontology, harvesting, R-inject, behavior-minting, Grain, or
node-execution semantic change was introduced.
