# Handoff: slice 27b (ORC: the live decision path writes the learning ontology)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
Every ORC command that records a learning decision must also write the learning ontology, **in the same append** as ORC's decision event. It writes the representation slice 27a built, computed from today's fold, under one merged guard. Reads stay on today's read models; slice 28 switches them. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant ClaimIdentityIsKnownBeforeCommit
        -- A new claim's identity is derived deterministically from the decision
        -- that creates it and the claim's position in that decision, before the
        -- decision is committed. Claims migrated from earlier history keep the
        -- identity they were recorded with, and a later delta may name a claim
        -- by either form.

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

    @invariant DecisionAndKnowledgeCommitTogether
        -- Every learning decision commits atomically: ORC's record of the
        -- decision, the resulting changes to the learning ontology and the
        -- re-derived Living Description appear together or not at all. A minted
        -- domain family and its birth claims are one such decision.

    @invariant StaleDecisionsAreRefused
        -- A decision based on a claim set that has changed since it was read is
        -- refused and recorded as refused, whatever writer changed it, so a
        -- slow consolidation can never overwrite newer evidence.
```

## What exists (slice 27a, merged)
- **`core/logic.clj`:**
  - the pure representation of a target's fold value (`description->representation` and the reverse mapping)
  - `read-representation`
  - `representation-operations`, the lib operations that turn the stored representation into a fold value's representation. It refuses any change to `:evidence-basis`.
  - the replay fold helpers
- **`core/commands.clj`:** `learning-replay!` and `learning-ontology!`.
- **`interface.clj`:** `learning-description` and `learning-replay!`.
- **The harness:** `learning_replay_parity_test.clj` (replay mode, green), with the rules in `docs/ontology-separation/E13-PARITY-RULES.md`, including live mode.
- **The lib:**
  - `ai.obney.ontology.grain/prepare` returns `{:command-result/events :command-result/cas}`. It takes an optional prior batch to chain.
  - `ai.obney.ontology.grain/merge-guards` merges Grain compare-and-set guards. A guard without `:after` covers all history, and each guard keeps its own view.

## Design you must follow
1. **Claim identity is known before commit** (ClaimIdentityIsKnownBeforeCommit).
   - The handler that records claim deltas assigns each add delta's claim identifier before the append. It is a name-based UUID of target type, target identifier, the command's `:command/id` and the delta index, as a string.
   - It carries the identifiers in the decision event, for example `:claim-ids`, a vector aligned with the deltas, nil where a delta adds no claim.
   - `claim-id-for` in `logic.clj` uses the carried identifier when the event has one, and today's `"<event-id>#<index>"` otherwise. Every recorded event, and so the frozen oracle, keeps its old identifiers.
   - Deltas already name claims by string, so later deltas may name either form.
   - A retried command with the same `:command/id` derives the same identifiers.
2. **Each learning command writes the learning ontology in its own result.**
   - **Which commands:** every command that emits an event in `logic/description-events` or `logic/claim-events`. Find them all, not only `record-claim-deltas`; list them in your report.
   - **What each one does:**
     1. Read the target's current fold value from today's read model.
     2. Apply the new decision event with today's fold (`descriptions*`) to get the value after.
     3. Read the stored representation from the learning ontology (`read-representation`).
     4. Compute `representation-operations` to the value after.
     5. Prepare those operations with `grain/prepare`, ensuring the learning ontology exists first (`learning-ontology!`).
     6. Return `:command-result/events` as ORC's decision event plus the prepared lib events.
   - The command processor appends them in **one append**: DecisionAndKnowledgeCommitTogether.
   - When the decision changes nothing in the representation, no lib events are added.
3. **One merged guard.**
   - The command's existing compare-and-set (for claim deltas, the claim-set version: the count of claim-delta events for the target, legacy names included) is merged with the lib's prepared guard through `grain/merge-guards`, and returned as the single `:command-result/cas`.
   - A command with no guard today returns the lib's guard.
   - A stale decision is still refused exactly as today (StaleDecisionsAreRefused): the refusal fact, and no lib events.
4. **Unchanged:** every read model, query and read function, and every observable result. Slice 28 switches reads. Lifecycle reactions are slice 32, the classification batch slice 29, and the cutover slice 33.
5. **Rules:**
   - Public lib API only.
   - Backend `defn`s in `core/logic.clj`; handlers and appends in `core/commands.clj`.
   - No comments; use docstrings.
   - The D10 names lint applies: new writes use the mechanism names.

## Tests (write them red first, then make them pass, one at a time)
In `components/ontology-service/test/ai/obney/orc/ontology/learning_live_path_test.clj`:
1. **The live path writes the fold's value.**
   - Drive the real commands for a consolidator claim path (add, then support, contradict and edit), a retirement at exhausted support, a wholesale body at each wholesale granularity, and a wholesale body written to a claim-backed target.
   - Copy the driving pattern of `separation_oracle_capture.clj`: `fresh-ctx`, `command!`, `consolidate!` and the window helpers. Copy; do not edit that namespace.
   - Then, for every touched target, `learning-description` must equal the fold of the events actually in the store, exactly.
2. **One append per decision.** A claim decision's ORC event and its lib events share one Grain `:grain/tx` marker.
3. **Claim identities are known before commit.** A new claim's identifier is the name-based UUID string, a retry derives the same one, and a later delta can name it.
4. **A stale decision writes nothing to the learning ontology.** It records the refusal fact, and the ontology's revision and representation are unchanged.
5. **A concurrent learning write to another target commits; one to the same target's claims conflicts** (the merged guard).
6. **The replay harness still passes, and the oracle self-check still passes.**

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-27b`, branch `slice/27b-live-decision-path`. Work only there and **do not commit**.
- **Focused runs:** a runner with `clojure -M:dev:test -i <runner.clj>` covering your namespace plus `learning-replay-parity-test`, `learning-representation-test`, `learning-ontology-schema-test`, `separation-oracle-test` and `d10-mechanism-names-test`.
- **Lint:** `sh scripts/lint.sh` must exit 0.
- **Scope:** no broad sweeps; the orchestrator runs the integrated gate, including the frozen goldens.
- **JVMs:** one at a time, and leave none running. Other JVMs are not yours.

## Read first
- `components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj`: `record-claim-deltas` and every handler emitting description or claim events, plus `learning-replay!`.
- `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:
  - the claim fold, `claim-id-for` and `descriptions*`
  - the representation functions from slice 27a
  - `description-events` and `claim-events`
- `docs/ontology-separation/E13-PARITY-RULES.md`, including live mode and the settled findings.
- `components/ontology-service/test/ai/obney/orc/ontology/separation_oracle_capture.clj`: how the real write paths are driven.
- The lib's `grain.clj` (`prepare`, `merge-guards`) in `/Users/darylroberts/Desktop/Code/ontology-orc-support`. Read only.

## Do NOT touch
- `specs/`, `docs/adr/`, any `.allium` file, and `E13-PARITY-RULES.md`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- The harness, frozen fixtures, oracle fold, oracle self-check, capture namespace, goldens and their fixtures. Never weaken a test.
- Read models, queries and read functions (slice 28).
- The ontology library repository. Report a minimal reproduction if it misbehaves.

## Live QA the orchestrator will run
- The integrated arc gate, including the frozen goldens and the oracle.
- Mutation tests:
  - write the lib events in a second append
  - drop the merged guard
  - derive claim identity from the event identifier for new events
  - skip one learning command
  - write lib events on a refused decision

## Report back
1. Files changed, and the list of learning commands now writing the learning ontology.
2. Focused-run and lint output, pasted.
3. How claim identity, the merged guard and the one append work.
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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: every ORC read still comes from today's read models (slice 28 switches them), so every observable ORC behaviour stays exactly as it is. The decided changes are: learning writes also write the learning ontology in the same append; new claims carry an identity derived before commit. Any other observed change is a defect.
