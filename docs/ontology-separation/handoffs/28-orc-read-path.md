# Handoff: slice 28 (ORC: description and claim reads come from the learning ontology)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
Switch ORC's description and claim readers to the learning ontology, with **identical results**:
- `get-description`
- `get-claims`
- `get-retired-claims`
- `get-enforcing-claims`

History (`get-description-history`) and the claim-set version (`get-claim-set-version`) keep reading ORC's decision events, as D2 decided. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant LivingDescriptionIsDerived
        -- Moving descriptions into the learning ontology preserves today's
        -- behaviour exactly. Every claim decision re-assembles the Living
        -- Description from the target's claims that have not been retired, and
        -- stores it on the target. A retired claim remains in the learning
        -- ontology, marked retired, and takes no part in assembly. A whole body
        -- written to a claim-backed target replaces the stored description
        -- until the next claim decision re-assembles it, as it does today.

    @invariant WholesaleTargetsKeepTheirBodies
        -- Targets that receive a whole description body rather than claims keep
        -- that body as their description. Converting them to claims is not part
        -- of this contract.
```

## What exists
- **Slice 27a:** `learning-description` `[ctx granularity target-id]` returns `{:current :claims :retired-claims :updated-at}`, read from the learning ontology. A wholesale target returns `{:current}`. `learning-replay!` writes a log's state into the ontology.
- **Slice 27b:** every learning command writes the learning ontology in the same append as its decision event, so live writes keep it current.
- **Today's readers** are in `components/ontology-service/src/ai/obney/orc/ontology/interface.clj`, delegating to `core/read_models.clj`. `get-enforcing-claims` filters validated claims and sorts them best-supported first, ties broken by `:claim-id`. Read its implementation; the ordering is part of the contract.
- **The replay-parity harness** (`learning_replay_parity_test.clj`) passes in replay mode. The rules are in `docs/ontology-separation/E13-PARITY-RULES.md`.

## Design you must follow
1. **The four readers read `learning-description`.**
   - `get-description` returns `(:current ...)`, nil when absent.
   - `get-claims` returns `(:claims ...)`, `[]` when absent.
   - `get-retired-claims` returns `(:retired-claims ...)`, `[]` when absent.
   - `get-enforcing-claims` applies today's filter and ordering, the same pure function, to the claims read from the ontology. Do not reimplement the rule; extract and reuse it.
   - The read model stays in place for history and the claim-set version.
2. **Unchanged:**
   - `get-description-history` and `get-claim-set-version`, which read ORC's decision events. The claim-set version is ORC's host guard, counted from decision events with legacy names included.
   - Every read's signature and docstring contract. Update a docstring only where it names the source.
3. **Carried keys stay in the stored body for now.** The body is stored verbatim, carried keys included, so readers return them as today. The target-to-target relationships they should come from (broader, composes-into) are written by slice 30, so do not derive carried keys from edges in this slice.
4. **Consumers keep calling the same functions.** That includes the RLM sandbox, the consolidator prompts and retrieval; nothing else changes. Find every caller of the four readers inside ORC and confirm none bypasses the interface for the read model.

## Tests (red first where possible, then green, one at a time)
In `components/ontology-service/test/ai/obney/orc/ontology/learning_read_path_test.clj`:
1. **Reader parity on the frozen scenarios.**
   - For each oracle scenario, put its events in a fresh store (append them, as the oracle's live checks do), replay them into the learning ontology with `learning-replay!`, and assert for every target that each of the four readers equals the old read-model result.
   - Keep a function that returns the old read-model results, for example `read-models/get-claims` called directly, as the expected side.
   - Also show that this test fails if a reader still reads the read model while the ontology is empty. That proves the readers really switched.
2. **Reader parity on live writes.** Drive the real commands, as `learning_live_path_test.clj` does, and assert the same.
3. **Assembly parity on real claim sets.**
   - Use the `cc22b_claimset_*.edn` fixtures in `components/ontology-service/test/`. For each claim set, write it as one target's claims through the representation, and assert the body ORC assembles from the ontology's claims equals `logic/assemble-body` over the fixture's claims.
   - The proposal is in `E13-PARITY-RULES.md`.
4. **Wholesale targets are unchanged.** Every wholesale granularity returns exactly the recorded body.
5. **The enforcing order holds** across ties, broken by `:claim-id`.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-28`, branch `slice/28-read-path`. Work only there and **do not commit**.
- **Focused runs:** a runner with `clojure -M:dev:test -i <runner.clj>` covering your namespace plus `learning-live-path-test`, `learning-replay-parity-test`, `learning-representation-test` and `separation-oracle-test`.
- **Scope:** the orchestrator runs the wide set, goldens and port baseline afterwards, so do not run broad sweeps yourself. But do run the consumers you find that read these four functions: their test namespaces, focused.
- **Lint:** `sh scripts/lint.sh` must exit 0.
- **JVMs:** one at a time, and leave none running. Other JVMs are not yours.

## Read first
- `interface.clj`: the four readers, `get-description-history`, `get-claim-set-version` and `learning-description`.
- `core/read_models.clj`: what each reader computes today.
- `core/logic.clj`: the enforcing filter and ordering, `assemble-body`, and the slice 27a representation functions.
- `docs/ontology-separation/E13-PARITY-RULES.md`.
- `learning_live_path_test.clj` and `learning_replay_parity_test.clj`.

## Do NOT touch
- `specs/`, `docs/adr/`, any `.allium` file, the harness, frozen fixtures, oracle fold and self-check, goldens, and the lib. Report any spec or rules issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions. Never weaken a test. If a consumer's test changes result, that is a regression: find its root cause and report it.

## Live QA the orchestrator will run
- The integrated arc gate.
- Mutation tests:
  - a reader still reading the read model
  - the enforcing order changed
  - retired claims leaking into `get-claims`
  - wholesale `:current` read from the wrong field

## Report back
1. Files changed, and the list of consumers of the four readers.
2. Focused-run and lint output, pasted.
3. How enforcing is shared, and anything not identical.
4. Red-to-green per test, honestly, and anything surprising, including your own mis-steps.

## Disciplines
These are the Core disciplines from the global CLAUDE.md, copied verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Subagents never edit `.allium` files. The orchestrator is the only spec writer.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A generated test that passes before implementation is a finding, not a success.

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: every reader must return exactly what it returns today, on every fixture and every live path. Only the source changes. Any other observed change is a defect.
