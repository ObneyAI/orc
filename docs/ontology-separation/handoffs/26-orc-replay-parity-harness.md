# Handoff: slice 26 (ORC: the replay-parity harness, E13)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
Build the parity oracle for slices 27, 28 and 33. It is a harness that replays each frozen learning event log into the learning ontology and compares what a reader then gets with the frozen fold outputs, field by field. The harness ships **red for the right reason**: no learning-ontology write path or read path exists yet. It must load cleanly and fail with a clear message naming the missing seam.

The spec, excerpted verbatim from `specs/ontology.allium`:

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

    @invariant DescriptionClaimsAreLinkedNodes
        -- Each description claim is a node in the learning ontology linked to
        -- exactly one description target by the relationship for its kind.
        -- The kind-specific relationships are refinements of one general
        -- description-claim relationship, so reading a target's claims of
        -- every kind is one query. A change of kind replaces one relationship
        -- with the other in a single commit.

    @invariant ClaimIdentityIsKnownBeforeCommit
        -- A new claim's identity is derived deterministically from the decision
        -- that creates it and the claim's position in that decision, before the
        -- decision is committed. Claims migrated from earlier history keep the
        -- identity they were recorded with, and a later delta may name a claim
        -- by either form.
```

## What exists
- **The frozen oracle (slice 21):** `components/ontology-service/test/ai/obney/orc/ontology/fixtures/separation_oracle/*.edn`, seven scenarios. Each holds:
  - `:scenario` and `:covers`
  - `:events`: the ordered log today's real write paths emitted, with each event's original `:event/id` and timestamps
  - `:outputs`, `{:descriptions ... :claim-guard ...}`: what today's folds produce from it
- **`separation_oracle_fold.clj`:** `read-scenario-string` and `fold-outputs`, the one definition of today's fold. `separation_oracle_test.clj` is its self-check.
- **The shape of `:descriptions`:** `{granularity {target-id {:current :claims :retired-claims :history :claim-set-version :updated-at}}}`.
  - Wholesale targets (scenario f) have only `:current` and `:history`.
  - A claim carries:
    - `:claim-id`, which is today's `"<event-id>#<index>"`
    - `:content`, `:kind`, `:status`, `:support`, `:evidence-basis`, `:legacy-provenance`
    - `:recommendation`, `:context-guard`
    - `:supporting-episodes`, `:contradicting-episodes`
    - `:created-at`, `:updated-at`
    - in scenario d, `:verdict-corroborations`
- **The learning ontology (slice 25):**
  - `ontology/learning-ontology!`, `learning-target-uri`, `learning-target-class`, `claim-property`, `learning-claim-class` and the other schema names
  - Claims are nodes, linked to exactly one target by their kind's property, with a write-once evidence basis.
- **`cc22b_legacy_baseline.edn`** in `components/ontology-service/test/`: a legacy baseline fixture whose assembly the harness must also cover (see item 3).

## The seams the harness calls (contracts for slices 27, 28 and 33)
Resolve both with `requiring-resolve` at run time, so the namespace loads today. When a seam is missing, the test must fail with an assertion naming it.
- **`ai.obney.orc.ontology.interface/learning-replay!`** `[ctx events]`
  - Writes the state an ordered learning event log implies into ctx's learning ontology: targets, claims (live and retired) and derived descriptions.
  - Events may use legacy or current names (D10).
  - Claims migrated from history keep their recorded identity.
  - It appends no ORC decision events.
  - Replaying the same log twice changes nothing.
- **`ai.obney.orc.ontology.interface/learning-description`** `[ctx granularity target-id]`
  - Returns, read from the learning ontology, `{:current :claims :retired-claims :updated-at}` for the target, shaped exactly as the frozen fold's value. A wholesale target returns `{:current}`.

## What to build
1. **`components/ontology-service/test/ai/obney/orc/ontology/learning_replay_parity_test.clj`**
   - For each frozen scenario:
     - start a fresh store context
     - call `learning-replay!` with the scenario's `:events`
     - for every `[granularity target-id]` in its frozen `:descriptions`, compare `learning-description` with the frozen value under the rules (item 2)
   - Report differences per field and per claim, so a failure says exactly what differs.
   - Also include the property that replaying twice changes nothing.
2. **`docs/ontology-separation/E13-PARITY-RULES.md`:** the comparison rules, written for the slice 27, 28 and 33 implementers.
   - **Replay mode** compares `:current` (exact string equality; R-Inject parses its sections), `:claims` and `:retired-claims` (every field, in the fold's order) and `:updated-at`. Claims keep their legacy identifiers and their timestamps from the events.
   - **Excluded from replay parity, with reasons:**
     - `:history` and `:claim-set-version` come from ORC's decision events, which stay ORC read models (D2). The oracle self-check and the D10 alias tests already guard them.
     - `:claim-guard` is the same: an ORC host guard.
   - **Live mode** is asserted in slice 27 with these rules plus:
     - New claims carry identifiers derived before commit (ClaimIdentityIsKnownBeforeCommit), matched by position within their decision.
     - Timestamps are compared by order, not by value.
     - History and the claim-set version are compared through ORC's decision events.
   - **Carried keys:** document how any claim field that today lives only in the fold maps onto claim-node attributes or relationships, field by field. Read `logic.clj`'s claim fold to find every field. If a field cannot map one to one, say so as a finding; do not invent a mapping.
3. **The legacy-baseline assembly.**
   - Read `cc22b_legacy_baseline.edn` and work out what it holds.
   - If it is a claim set with an expected assembled body, add a test that assembling it through the learning ontology (`learning-replay!` or the documented equivalent) gives today's `assemble-body` output exactly.
   - If its shape does not support that, report what it is and propose the check.
4. **A self-check that the harness can fail.** Add a test that runs the comparison function on a frozen value against a copy with one claim field changed and asserts it reports exactly that difference. This one test is green today. It proves the harness is not vacuous.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-26`, branch `slice/26-replay-parity-harness`. Work only there and **do not commit**.
- **Focused runs:** a runner script with `clojure -M:dev:test -i <runner.clj>` from the worktree, covering your new namespace and `separation-oracle-test`.
- **Lint:** `sh scripts/lint.sh` must exit 0. Comments are not allowed; use docstrings.
- **Scope:** no broad sweeps.
- **JVMs:** one at a time, and leave none running. Other JVMs are not yours.

## Read first
- `separation_oracle_test.clj`, `separation_oracle_fold.clj` and one or two fixture files.
- `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`: the descriptions and claim folds (`descriptions*` and the claim functions), `assemble-body` and the claim-id derivation.
- `docs/ontology-separation/DECISIONS.md`: D2, D12 and the D2 refinements on claim identity, evidence and retired claims.
- `components/ontology-service/src/ai/obney/orc/ontology/core/learning_ontology.clj` and the learning names in `interface.clj`.

## Do NOT touch
- `specs/`, `docs/adr/` and any `.allium` file. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- The frozen fixtures, the fold and the oracle self-check.
- Any production source. This slice adds tests and a document only; it implements no seam.
- Any existing test's assertions.

## Report back
1. Files added.
2. Focused-run and lint output, pasted. The parity tests fail naming the missing seam; the self-check passes; the oracle self-check still passes.
3. The comparison rules, summarised, and every carried-key mapping question you found.
4. What `cc22b_legacy_baseline.edn` holds, and how the harness covers it.
5. Anything surprising, including your own mis-steps.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: this slice changes no production code, so every ORC behaviour stays exactly as it is. Any other observed change is a defect.
