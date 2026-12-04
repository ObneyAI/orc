# SIO-1 repair handoff — missing required scalar must fail at ORC boundary

## Read first

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/SIO-1-current-structured-output-contract-evaluation.md`.
3. `specs/llm.allium`, especially `InvalidResultsFail` and `ExplicitStreamingTerminal`.
4. `components/llm/test/ai/obney/orc/llm/structured_io_contract_test.clj`, especially the final public test.
5. `components/llm/src/ai/obney/orc/llm/core.clj`: blocking marker parse, `validate-outputs`, and stream finalization.
6. SIO candidate `parse-output`/`parse-streaming-output` at the resolved gitlib source, including its single-string fallback.
7. Existing LLM core tests for valid empty/plain string fallback, structured validation, and streaming terminals.

## Root cause and exact change

For a one-output required `:string` spec, a provider response containing only `[[ ## completed ## ]]` reaches SIO's
single-string fallback. The response is nonblank before stripping; after stripping, SIO returns `{:required ""}`.
ORC then validates `""` successfully as `:string`. Blocking returns success and streaming emits `:final`.

Repair ORC's public boundary so absence cannot be relabelled as a valid empty string. Preserve intentional nonempty
unmarked prose fallback and legitimately marker-authored empty strings if the declared schema allows them. Apply the
same rule before blocking success and streaming `:final`; streaming must emit one terminal `:error`. Do not fork or
copy SIO, weaken `:string`, ban empty strings globally, or remove the useful single-field prose fallback.

## Verbatim specification excerpt

```allium
@invariant InvalidResultsFail
    -- Provider errors, missing required outputs, nested validation errors,
    -- and requested validation failures remain failures; unvalidated data
    -- is never relabelled as a successful result. Dependency-level
    -- collection validation may accept absent top-level fields, but this
    -- boundary must reject them before returning success.

@invariant ExplicitStreamingTerminal
    -- A stream emits ordered raw deltas and progressive fields, then
    -- exactly one success or error terminal event before closing.
```

## Witnessed RED

```bash
clojure -M:dev:test -e "(require 'clojure.test 'ai.obney.orc.llm.structured-io-contract-test) (let [r (clojure.test/run-tests 'ai.obney.orc.llm.structured-io-contract-test)] (shutdown-agents) (System/exit (if (zero? (+ (:fail r) (:error r))) 0 1)))"
```

Result: 5 tests, 12 assertions, **3 failures**, 0 errors. Blocking did not throw; streaming ended `:final`; a final
event was present. The selected SIO improvement tests remain green.

## TDD cycles

1. Run only the missing-required-scalar public test; make blocking rejection green with the minimum presence seam.
2. Make the streaming assertions green without a second divergent validation policy.
3. Add public regressions for nonempty unmarked single-string fallback and explicitly marker-authored empty string if
   not already protected; one test at a time and RED only when behavior is missing.
4. Run the complete structured-I/O contract and LLM brick.
5. Run structured normalization, PF-2/PF-3, and Survey/Model/Extract focused suites; then changed bricks, poly check,
   hashes, diff hygiene, and orphan check.

## Do NOT touch

- `specs/*.allium`, propagated test assertions, SIO source/pin, LiteLLM, ORC service/ontology code, PF-2/PF-3,
  published-node configuration, unrelated dirty files, staging, commits, pushes, deploys, or cleanup.

## Orchestrator inspection

Independently attack completed-only, nonempty unmarked prose, marker-authored empty string, multi-field missing scalar,
blocking/stream terminal parity, and structured missing fields. Rerun LLM/ORC/ontology focused suites, check-only weed,
Allium check/analyse, two-obligation audit, hashes/diff/orphan gates. Provider-live remains EV-15.

## Report back

- RED/GREEN commands/totals and exact valid-fallback preservation evidence.
- `2 obligations, M covered, K uncovered` for blocking and streaming signatures.
- Divergences, mocks/stubs/skips, missteps, and anything unverified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
