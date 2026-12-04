# EV-5B confirmed Fragmentation precedence handoff

**Scope:** implement DET-E2E-239 and exactly
`rule-failure.FailRunOnMissingMandatoryStage.3`. Persist one confirmed
Fragmentation finding through an authorized Grain command and make it outrank a
simultaneous missing mandatory stage during natural exit classification. This
slice receives no EV-11 credit.

Written only after `/propagate` and independent `/inspect-orc` accepted the RED.

## Read first, in order

1. `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`, and
   `docs/ORC-PRINCIPLES.md`.
2. `docs/build-timeline/issues/ontology-evolution-contract/EV-5B-projection-derived-exit-gate.md`.
3. `specs/ontology.allium`: `FailRunOnMissingMandatoryStage` and
   `BlockCompletionOnConfirmedFragmentation`.
4. Frozen DET239:
   `components/ontology/test/ai/obney/orc/ontology/ev5b_confirmed_fragmentation_precedence_regression_test.clj`.
5. DET235-238 and DET234.
6. `commands.clj` (`finalize-evolution-terminal`), `read_models.clj` Evolver Run
   event set/reducer, and `interface/schemas.clj` command/event registries.

## Relevant specification excerpt (verbatim)

```allium
rule FailRunOnMissingMandatoryStage {
    when: ExitGateEvaluated(run)
    requires: run.lifecycle = running
    requires: run.mandatory_stages.any(stage => stage not in run.completed_stages)
    requires: run.fragmentation_findings.none(finding => finding.confidence = confirmed)
    requires: not some_source_pass_unreconciled(run)

    ensures: run.outcome = failed
    ensures: run.lifecycle = terminal
    ensures: run.termination_reason = mandatory_stage_failed
    ensures: run.failed_stage = first_missing_mandatory_stage(run)
    ensures: run.completed_at = now
}
```

## Accepted RED

- DET239 SHA: `9b32bd90c41dcb9b04566b7a5ba1735dfeeb88d35a0a9d33a20aa46d84b44656`.
- Commands SHA: `907a9a22fa1ecb1cb6f168dd2c35c6128e1ebe9ba1df2c19cce7d0fd9f5f9e6b`.
- Spec SHA: `31b1abcfc69f06d73a02c35fbc04bb5bb81ea4495c914e8c37745d2d4ceac2f5`.
- Twice: `24 assertions / 16 pass / 8 fail / 0 errors`.
- The real authorized command returns `::anom/not-found` / `Unknown Command`;
  no event/schema/projection exists, and exit incorrectly selects
  `failed / mandatory-stage-failed / survey`.
- EV-5B remains **29 / 9 / 20** until independent GREEN acceptance.

## Exact change

1. Register authorized `:ontology/record-fragmentation-finding`, accepting the
   frozen DET239 command shape and deriving `detected-at` server-side.
2. Validate the tenant-visible running Run and reject wrong ownership/state.
3. Emit one closed-schema `:ontology/fragmentation-finding-recorded` event with
   stable finding identity, Ontology/Run/finding tags, and CAS/replay safety.
4. Add the event to the Evolver Run projection, initialize
   `:fragmentation-findings []`, append the public finding row, and bump the
   read-model version.
5. During natural classification, derive confirmed Fragmentation from the Run
   projection. Preserve one winning predicate across outcome, reason, and
   failed-stage. DET239 requires confirmed Fragmentation to outrank missing
   mandatory stage and yield `partial / confirmed-fragmentation / nil`.
6. Preserve public exit API, processor topology, Terminal CAS, Source/Review
   precedence, and existing event-store v3 tenant requirements.

## TDD cycles

1. Reproduce accepted RED twice at `16 / 8`.
2. Add the command/event/projection tracer bullet; read it through the public Run.
3. Add only the projection-derived classifier precedence and make DET239 GREEN.
4. Run DET234-239 safely; fix any one-winning-cause leakage.
5. Mutation: disable confirmed-fragmentation precedence only, reproduce DET239
   RED while prior tests stay green, then byte-restore.
6. Run `/weed`, warning-aware Allium checks, Polylith check, diff/JSON/hash/JVM
   gates. Never run EV9A or broad ontology suites.

## Inspection-required concurrency addendum

Sequential DET239 GREEN was rejected by `/inspect-orc`. DET240 is now part of
this same slice and is an accepted deterministic RED twice at `2 tests / 28
assertions / 22 pass / 6 fail`. Its tracer SHA-256 is
`b5a551b4e7a9be765339a1aae851ed59c50e6951d2dd0aa62feaf7461d4314a1`.

The recorder and Terminal writer currently use disjoint CAS coordinates after
reading the same Run frontier. Implement the following before claiming GREEN:

1. Both CAS reads must share `[:evolution-run run-id]` and include both
   `:ontology/fragmentation-finding-recorded` and
   `:ontology/evolution-run-terminal` families.
2. The recorder predicate must reject an existing Terminal while preserving
   exact finding-identity replay semantics.
3. The Terminal predicate must reject an existing Terminal and reject a changed
   confirmed-Fragmentation decision frontier. A concurrent suspected finding
   must not spuriously invalidate a decision whose confirmed frontier is
   unchanged.
4. The losing stale Terminal retry must re-read the projection and derive
   `partial / confirmed-fragmentation / nil`.
5. Use only store-backed v3 CAS—no JVM lock, retry sleep, new event, schema,
   projection, public API, or backend-specific branch.
6. DET240 must pass twice at `2 / 28`, followed by DET239 and safe EV5B
   adjacency. A narrow frontier mutation must reopen the race and be restored
   byte-exactly.

`/weed` also identified a pre-existing divergence: the implementation rejects
non-running Runs when recording a finding, while `RecordFragmentationFinding`
does not currently state that guard. Do not silently resolve or credit that
separate divergence in this implementation slice; report it for orchestrator
handling.

## Do NOT touch

- DET239 or generated tests; `specs/*.allium`; public exit signature; Grain.
- Suspected Fragmentation, detection workflow, broader EV-11 lifecycle,
  isolation/rebuild/idempotency obligations, CQ, EV9PI, or DET170.
- No mock, stub, TODO, skeleton, sleep, local lock, bare append, caller-authored
  timestamp/classification, commit, stage, deploy, or publish.

## Live QA the orchestrator will run

- DET239 twice and safe DET234-239 adjacency.
- Authorized command, closed schemas, singleton command transaction, public Run
  projection, exit dispatch, Terminal transaction, and raw/projection parity.
- Confirmed-precedence mutation and byte-exact restoration.
- `/weed`, Allium baselines, Polylith, diff/JSON/hash/JVM hygiene.

## Dependency rule

This brief uses the accepted DET235 classifier and EV-8R reconciliation APIs.
Later EV-11 or failure-clause briefs must be written after this lands and is
independently inspected, from the real produced event/projection signatures.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

## Report back

Exact hashes and RED/GREEN/mutation/adjacent results; proof of server-derived
time/ownership and one winning classifier cause; `29 obligations, M covered, K
uncovered`; every divergence, mock, stub, TODO, skip, skeleton, bare append,
misstep, and unverified claim.
