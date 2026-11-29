# Handoff: slice 27a (ORC: the learning-ontology representation, its read seam and the replay seam)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
Make the replay-parity harness pass: `components/ontology-service/test/ai/obney/orc/ontology/learning_replay_parity_test.clj` (slice 26). It needs these three tests green:
- `replaying-each-frozen-log-reproduces-the-frozen-descriptions`
- `replaying-the-same-log-twice-changes-nothing`
- `the-legacy-baseline-bodies-keep-their-bodies-through-replay`

You do that by implementing the harness's two seams in `ai.obney.orc.ontology.interface`:
- **`learning-replay!`** `[ctx events]`: writes the state an ordered learning event log implies into ctx's learning ontology. Idempotent. It appends no ORC decision events.
- **`learning-description`** `[ctx granularity target-id]`: returns, read from the learning ontology, `{:current :claims :retired-claims :updated-at}` shaped exactly as today's fold value. A wholesale target returns `{:current}`.

The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant DescriptionClaimsAreLinkedNodes
        -- Each description claim is a node in the learning ontology linked to
        -- exactly one description target by the relationship for its kind.
        -- The kind-specific relationships are refinements of one general
        -- description-claim relationship, so reading a target's claims of
        -- every kind is one query. A change of kind replaces one relationship
        -- with the other in a single commit.

    @invariant EvidenceIsReferencedNotCopied
        -- A claim's supporting and contradicting evidence is held as references
        -- to the turns that produced it. No placeholder entity stands in for a
        -- turn.

    @invariant EvidenceBasisIsWriteOnce
        -- A claim's evidence basis is fixed when the claim is created. Every
        -- writer to the learning ontology is held to this, not only ORC.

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
```

Read `docs/ontology-separation/E13-PARITY-RULES.md` in full first. It defines what is compared and lists eight carried-key findings, which this brief decides below.

**Not in this slice:** the live decision path (claim and wholesale handlers writing to the learning ontology, decision events, the merged host guard) is slice 27b. Switching ORC's public reads is slice 28.

## The design (decided; follow it)
**Today's pure fold stays the single source of meaning; the learning ontology is its faithful stored representation.**

1. **A pure mapping in `core/logic.clj`,** from one target's fold value to its representation, and back.
   - **The target concept:**
     - URI `(learning-target-uri granularity target-id)`
     - class `(learning-target-class granularity)`
     - label: the target id as a string
     - description: a nonblank text such as `"<granularity> <target-id>"`
     - attributes: `:living-description`, the fold's `:current` map stored verbatim, and `:description-updated-at`, the fold's `:updated-at`, only when the fold has it
   - **Each claim node** (live or retired):
     - URI `"claim:" + claim-id`, the claim id exactly as recorded (today's `"<event-id>#<index>"`)
     - class `learning-claim-class`
     - label: the claim id
     - description: the claim's content, or the claim id when the content is blank
     - linked from its target by `(claim-property kind)`
   - **Claim attributes:**
     - every fold claim field except `:kind`, stored verbatim, with `nil` values, list order, duplicates and `nil` entries kept (findings 3 to 5); `:verdict-corroborations` only when the fold has it (finding 6)
     - `:position`, the claim's creation order within its target (finding 7)
   - **A retired claim** keeps its pre-retirement `:status` (decided: behaviour preservation; finding 2) and adds:
     - `:retired? true`
     - `:retirement`, the retirement record's own fields other than the claim, for example `{:reason :retired-at}`
     - `:retirement-position`, its order among retirements
     - its claim attributes as they stood at retirement
     - It keeps exactly one target relationship, under its last kind, as the schema requires.
   - **The reverse mapping** rebuilds the fold value:
     - live claims sorted by `:position`
     - retired claims sorted by `:retirement-position`, rebuilt into the fold's retirement-record shape
     - `:kind` from the relationship predicate
     - internal attributes removed
   - Read the fold functions (`add-claim`, `reinforce-claim`, `edit-claim`, `contradict-claim`, `retire-claim` and `descriptions*`) for the exact shapes.
2. **The difference as lib operations.**
   - A pure function compares a target's current representation, read from the ontology, with the fold's value. It returns the lib operations that turn one into the other:
     - create or update the target
     - create a new claim with its target relationship in the same batch (exactly-once)
     - update changed claim attributes
     - replace a claim's relationship when its kind changes (retract the old, create the new, in the same batch)
     - mark retirement
   - Equal values produce no operations.
   - Never change `:evidence-basis` (it is write-once). If the fold ever would, that is a finding: report it and do not work around it.
3. **`learning-replay!`** (the append belongs in `core/commands.clj`, per the project lint).
   - Ensure the learning ontology exists (`learning-ontology!`).
   - Fold the events one at a time with today's fold (`logic/descriptions*`, filtered as the read model filters them).
   - After each event, for every target whose fold value changed, compute the difference against the ontology and append it, one batch per event, through `ai.obney.ontology.grain/prepare` and `es/append`.
   - Replaying the same log again finds no differences and appends nothing.
   - Events may use legacy or current names; the fold already handles both.
4. **`learning-description`** reads the target concept and its claims through the lib's public reads, and returns the reverse mapping:
   - `get-concept-by-uri`
   - `get-relationships` with `{:property description-claim-property :concept target-uri}`, which includes every claim kind (slice 09a)
5. **Lib behaviour to verify, not assume.** Confirm that an attribute map keeps `nil` values and nested vectors exactly through a write and a read. If the lib changes them, report it with a minimal reproduction; do not work around it in ORC.
6. **Public lib API only:** `ai.obney.ontology.interface` and `ai.obney.ontology.grain`, never `ai.obney.ontology.core.*`. The project lint forbids comments, so use docstrings. Backend `defn`s go in `core/logic.clj`, and appends in `core/commands.clj`.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-27a`, branch `slice/27a-learning-replay-and-read`. Work only there and **do not commit**.
- **Focused runs:** a runner script with `clojure -M:dev:test -i <runner.clj>` from the worktree, covering `learning-replay-parity-test`, `learning-ontology-schema-test` and `separation-oracle-test`, plus a new test namespace of yours.
- **Lint:** `sh scripts/lint.sh` must exit 0.
- **Scope:** no broad sweeps; the orchestrator runs the integrated gate.
- **JVMs:** one at a time, and leave none running. Another agent may run a lib JVM elsewhere; that is fine. Other JVMs are not yours.

## Read first
- `docs/ontology-separation/E13-PARITY-RULES.md` and `learning_replay_parity_test.clj`.
- `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`: the claim fold functions, `descriptions*`, the description and claim event sets, `assemble-body`, and the learning-ontology section from slice 25.
- `components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj`: `learning-ontology!`, the append pattern.
- `components/ontology-service/src/ai/obney/orc/ontology/core/learning_ontology.clj`: the schema names.
- The lib's public `interface.clj` (`get-relationships` selection, `update-concept!`, `retract-relationship!`) and `grain.clj` (`prepare` operations) in `/Users/darylroberts/Desktop/Code/ontology-orc-support`. Read only.

## TDD cycle list: one test at a time, red then green
Write your own focused tests first, in `components/ontology-service/test/ai/obney/orc/ontology/learning_representation_test.clj`, each red first:
1. A fold target value maps to a representation, and back, unchanged: live claims, retired claims, nil basis, duplicate episodes, absent corroborations.
2. Writing one target into the ontology and reading it with `learning-description` gives back the fold value exactly.
3. A kind change replaces the relationship in one batch.
4. A retirement keeps the claim's status, marks it retired and keeps its order.
5. The difference of equal values is empty, so replaying twice appends nothing.

Then make the three harness tests pass, one at a time. Report every red-to-green honestly.

## Do NOT touch
- `specs/`, `docs/adr/`, any `.allium` file, and `docs/ontology-separation/E13-PARITY-RULES.md`. Report any spec or rules issue, classified as spec bug, code bug, aspirational or intentional gap.
- The harness, the frozen fixtures, the fold and the oracle self-check. Never weaken a test.
- The ontology library repository. If it misbehaves, report a minimal reproduction.
- ORC's existing claim and wholesale command handlers and read models (slices 27b and 28).

## Live QA the orchestrator will run
- The integrated arc gate.
- The harness on all seven scenarios.
- Mutation tests:
  - drop `:position` ordering
  - turn retirement into a status
  - drop nil attributes
  - write the whole representation every replay instead of the difference
  - change the kind attribute without replacing the relationship

## Report back
1. Files changed.
2. Focused-run and lint output, pasted, with the harness green.
3. The mapping as built, field by field, and any finding you could not resolve.
4. Whether the lib keeps nil values and nested vectors exactly.
5. Red-to-green per test, honestly, and anything surprising, including your own mis-steps.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: no existing ORC read or write uses the learning ontology yet (slices 27b and 28 switch them), so every existing ORC behaviour stays exactly as it is. Any other observed change is a defect.
