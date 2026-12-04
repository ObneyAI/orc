# SIO-1 implementation handoff — selected structured-output contract pin

## Read first

1. `AGENTS.md` and `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
2. `docs/ORC-PRINCIPLES.md`.
3. `docs/build-timeline/issues/ontology-evolution-contract/SIO-1-current-structured-output-contract-evaluation.md`.
4. `specs/llm.allium`, especially `TruthfulStructuredPrompts`,
   `ConsistentCollectionCardinalityRepair`, and `InvalidResultsFail`.
5. `components/llm/test/ai/obney/orc/llm/structured_io_contract_test.clj`.
6. `components/llm/deps.edn` and the current LLM public boundary/tests.
7. PF-2/PF-3 recursive salvage and Survey/Model/Extract focused tests named by the SIO-1 issue.

## Ratified prototype result and exact change

The isolated SIO-1 A/B prototype selected exact SIO commit
`0e5e635113dbd4b833b82effa92969f096f3de7c`. It is seven commits after the current pin
`91e7d10090b7d4fd6e389425dbeb7ce411aea9af`; ancestry was verified. The candidate fixes truthful union rendering,
scalar-to-vector repair across marker/stream/function-call, and reference-sibling descriptions while preserving
strict ORC rejection, complex shapes, and PF-2/PF-3.

Update only the SIO SHA in `components/llm/deps.edn` to the selected exact commit. Do not copy SIO source into ORC,
change LiteLLM, or add compensating parsing in ORC. Make the immutable propagated tests green, then prove consumer
compatibility. No provider-live claim belongs to this slice; EV-15 owns it.

## Verbatim specification excerpt

```allium
@invariant TruthfulStructuredPrompts
    -- Prompt and tool-schema representations preserve every declared
    -- union branch and every field or reference-sibling description;
    -- provider guidance never narrows or erases the caller's contract.

@invariant ConsistentCollectionCardinalityRepair
    -- When a declared vector receives one scalar value, the marker,
    -- streaming, and function-call parsing paths apply the same singleton
    -- collection repair. Existing vectors are not wrapped again, null
    -- remains null where allowed, and recursive element-depth or final-map
    -- salvage remains a distinct caller-owned responsibility.

@invariant InvalidResultsFail
    -- Provider errors, missing required outputs, nested validation errors,
    -- and requested validation failures remain failures; unvalidated data
    -- is never relabelled as a successful result. Dependency-level
    -- collection validation may accept absent top-level fields, but this
    -- boundary must reject them before returning success.
```

## Witnessed RED

```bash
clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.llm.structured-io-contract-test) (let [r (clojure.test/run-tests 'ai.obney.orc.llm.structured-io-contract-test)] (shutdown-agents) (System/exit (if (zero? (+ (:fail r) (:error r))) 0 1)))"
```

Current pin: 4 tests, 9 assertions, **5 failures**, 0 errors. Failures are exactly union rendering, all three
scalar-to-vector paths, and sibling-description preservation. Complex nested/map-of parsing and strict nested
missing-field rejection are already green.

## TDD cycles

1. Change only the exact SIO pin; run the propagated namespace green.
2. Run the LLM brick, including structured provider evidence and strict top-level missing-output rejection.
3. Run marker, streaming, function-call, structured-output normalization, PF-2, and PF-3 suites.
4. Run Survey/Model/Extract focused suites. If a JVM reports green totals but stays alive, record and interrupt that
   specific process rather than calling it a product failure.
5. Run the relevant changed bricks, `poly check`, diff hygiene, and verify no shared spec/test hash changed.

## Do NOT touch

- `specs/*.allium` or the propagated test/assertions.
- SIO source, LiteLLM pin/code, ORC validation/salvage code, PF-2/PF-3, ontology production/tests, published-node
  snapshot work, unrelated dirty files, staging, commits, pushes, deploys, or cleanup.

## Orchestrator inspection

The orchestrator will independently rerun the propagated RED/GREEN proof, LLM/ORC/ontology focused suites,
strict missing-field and PF-2/PF-3 attacks, check-only weed, Allium check/analyse, protected hashes, diff hygiene, and
orphan-JVM check. Provider-live remains explicitly deferred to EV-15.

## Stable obligations

- `contract-signature.StructuredPrediction.predict`
- `contract-signature.StructuredPrediction.predict_stream`

## Report back

- Exact old/new SHAs, commands/totals, changed files, hashes, and dependency resolution evidence.
- `2 obligations, M covered, K uncovered` for the blocking and streaming prediction signatures governed by the two
  ratified invariants.
- Divergence classifications, mocks/stubs/skips, provider-live gap, harness limitations, and missteps.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
