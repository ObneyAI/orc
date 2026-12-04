# EV-4 — Canonical Run Evolution start and trace link

**Type:** AFK
**Blocked by:** EV-4P — independently inspected and complete; EV-4R — required after the concurrent-start falsification.

**Status:** independently inspected and complete after P-3/EV-4R and producer-fact CAS repairs.

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium), specifically `EvolverRun`, `SourcePass`,
`StartCanonicalEvolutionRun`, `LinkEvolutionRunToExecutionTrace`,
and `RecordCompletedEvolutionStage`.

## What to build

Expose the authorized, tenant- and ontology-scoped `run-evolution!` operation as the canonical public
start of one Evolution run. The request resolves and executes one already-built, versioned ORC
Evolution workflow; it never builds a tree on the request path and never silently redirects to a
legacy builder. The public path creates one projected Evolver run and one pending Source pass for
each requested Source, then starts exactly one linked ORC
Execution trace, records completed Evolution stages against that run, and preserves stable run/trace
identity through terminal readback without copying the ORC blackboard into the domain projection.

This is a behavior-tree composition seam: reuse durable subbehaviors through `:delegate`, while lone
LLM/code nodes remain valid for atomic responsibility. Do not collapse the methodology into one
mega-node or create a host loop of unrelated executions.

## Acceptance criteria

- [x] An authorized request with nonempty Sources, a graph-BFS retrieval declaration, and valid
      budget data creates exactly one running Evolver run through `run-evolution!`.
- [x] The Evolver-run projection retains the exact requested Sources and exposes exactly one pending,
      zero-count Source pass per Source before per-source work begins.
- [x] Unauthorized, cross-tenant, empty-Source, missing-graph-BFS, nonpositive-budget, and unsupported
      enforced-budget requests fail through the public boundary without starting an ORC execution.
- [x] Request handling resolves one already-built/versioned Evolution workflow; missing publication is
      loud and no runtime tree construction or legacy fallback occurs.
- [x] Exactly one ORC Execution trace is started and linked by stable execution identity to the
      projected Evolver run.
- [x] Duplicate or late trace-link attempts cannot replace an existing link.
- [x] Completed stage facts are idempotently readable from the Evolver-run projection.
- [x] The linked running Evolver run resolves to its ORC Execution trace, while domain facts and
      node/tick mechanics remain in their respective projections; EV-5 owns the terminal-state invariant.
- [x] Generated tests, focused ontology/ORC tests, and a real public-boundary probe pass with event and
      projection readback.
- [x] Two simultaneous calls with the same accepted request identity both return the same durable result,
      while projections contain one run, exactly one Source pass per requested Source, one linked root
      execution, one link fact, and at most one fact for each completed stage.

## Spec obligations covered

Exactly **21** stable obligations from `allium plan specs/ontology.allium`:

- `value-equality.SourceInput`
- `entity-fields.SourceInput`
- `entity-fields.EvolverRun`
- `entity-fields.SourcePass`
- `entity-optional.SourcePass.model_spec`
- `entity-optional.SourcePass.refusal_reason`
- `entity-relationship.SourcePass.windows`
- `entity-relationship.SourcePass.refusals`
- `entity-relationship.SourcePass.extraction_attempts`
- `rule-success.StartCanonicalEvolutionRun`
- `rule-failure.StartCanonicalEvolutionRun.1`
- `rule-failure.StartCanonicalEvolutionRun.2`
- `rule-failure.StartCanonicalEvolutionRun.3`
- `rule-failure.StartCanonicalEvolutionRun.4`
- `rule-failure.StartCanonicalEvolutionRun.5`
- `rule-entity-creation.StartCanonicalEvolutionRun.1`
- `rule-success.LinkEvolutionRunToExecutionTrace`
- `rule-failure.LinkEvolutionRunToExecutionTrace.1`
- `rule-failure.LinkEvolutionRunToExecutionTrace.2`
- `rule-success.RecordCompletedEvolutionStage`
- `rule-failure.RecordCompletedEvolutionStage.1`

## Prototype cadence

P-1 is a required logic-prototype gate before this handoff is written. It proved native re-tick,
delegate writes, linked child traces, and hard-failure behavior using a draft parent. EV-4's witnessed
RED then falsified the assumed published-parent portion: the version serializer/parser dropped delegate
configuration. EV-4P repaired and independently verified that prerequisite before EV-4 resumed.

P-3 is the required concurrency prototype discovered during independent inspection. It proved that command identity
alone is not an idempotency mechanism: Grain v2 command processing appends every successful handler result, the run
projection masks duplicate run-start facts while the Source-pass projection exposes both, and ORC's single-promise
registry can strand a caller when two starts share a tick identity. EV-4R must first land and be inspected. Only then
may the orchestrator write a new EV-4 continuation handoff from the real requested-execution start-or-join API.

Use the existing source and consumer audits to scope the experiment, but do not treat them as runtime proof.
The throwaway prototype exposed full state after every action and was removed after review. The
orchestrator captures both locked and falsified findings through `/tend`, re-runs check/analyse, and
re-propagates this slice. This issue cites the tended spec; prototype code never becomes the contract.

## Handoff dependency and dispatch gate

Do **not** pre-write the continuation handoff. Complete and review P-1, EV-4P, P-3, and EV-4R first. The orchestrator tends prototype decisions, runs `/propagate` against only these twenty-one
obligations, and confirms every new contract test is genuinely RED. Only then write the fresh-context
brief from P-1's witnessed engine signatures, including the relevant spec excerpt verbatim and the RED
tests as the ordered TDD cycle list.

An already-green test is investigated for existing coverage or vacuity before dispatch.

## TDD and `/inspect-orc` stage gate

The subagent works one public-behavior test at a time: RED → minimal GREEN → event/projection readback
→ refactor while green → next test. Generated tests are contract and cannot be weakened, deleted,
skipped, over-mocked, or narrowed to pass.

After report-back, the orchestrator independently runs `/inspect-orc` before EV-4 unblocks dependent
slices: re-run proof and inspect code, attack authorization/tenancy/idempotency/missing-workflow cases,
including simultaneous same-identity requests and incompatible identity reuse,
verify one real Grain domain record linked to one real ORC trace, inspect node choice/delegation and
`:reasoning`-first rules, run `/weed` check mode with classifications, re-run `allium check` and
`allium analyse` against the baseline, audit all twenty-one obligations, and confirm no `.allium` or
generated-test changes.

## Do NOT touch

- `specs/*.allium` — report divergences; the orchestrator is the only spec writer.
- `components/ontology/CONTEXT.md` or ontology ADRs.
- ORC engine semantics or a new loop/repeat/decorator primitive.
- Legacy builder behavior beyond explicit separation/deprecation required at the canonical boundary.
- EV-5 or later lifecycle, budgets, extraction attempts, review, CQ, retrieval, fragmentation, SHACL,
  or RDF behavior.
- Generated tests supplied in the handoff; never weaken them.

## Report back

- Exact tests and real public/live probes run, with evidence the expected suites actually executed.
- The line `21 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Every generated mock, stub, TODO, skeleton, skip, or infrastructure gap as a tracked gap.
- Every divergence classified as **spec bug**, **code bug**, **aspirational design**, or
  **intentional gap**.
- The Evolver-run identifier, linked execution identifier, stage projection, and ORC trace readback;
  do not truncate model-authored or trace evidence.
- Mis-steps, prototype surprises, and anything that could not be independently verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding:

- Use real Grain commands, schema-valid events, and projection readback; no bare event-store appends.
- Use ORC's events-first execution model and `:delegate` composition seam; deterministic structure
  surrounds LLM work, and lone LLM/code nodes remain valid for atomic responsibility.
- Keep every direct event-store operation tenant-scoped and every adapter-exposed command/query
  deny-by-default with an explicit authorization predicate.
- Confirm zero orphan this-repo JVMs after live runs; never use a blanket JVM kill.
- Commit, stage, deploy, or publish only when explicitly asked.
