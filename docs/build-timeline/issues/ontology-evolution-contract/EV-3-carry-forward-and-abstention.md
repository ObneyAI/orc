# EV-3 — Carry-forward and abstention

**Type:** AFK
**Blocked by:** EV-1 and EV-2, both landed and independently inspected.

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium), specifically
`CarryForwardPriorModelSpec`, `AbstainRatherThanMintOnUncertainty`,
`ApplyCertainCarryForwardDecision`, and `CarryForwardDoesNotBypassCurrentEvidence`.

## What to build

Give a later Source pass the current persisted Model-spec revision as prior context through the
public evolution seam. For each prior entity type, the Model explicitly chooses keep, update, retire,
or uncertainty. Uncertainty means abstain and retain the prior type; it never mints a speculative new
type. A certain decision may keep, update, or retire as allowed by current evidence and landed-keying
immutability. The prior is context only: it cannot filter away current evidence, bypass the Keying
proposal/gate contract, or turn a failed revision lookup into implicit first-pass behavior.

## Acceptance criteria

- [x] A later Source pass receives the actual current Model-spec revision through the real EV-1
      revision/projection API; a true first pass with no prior behaves as the existing first pass.
- [x] Every prior entity type produces an explicit keep, update, retire, or uncertain decision.
- [x] Uncertainty retains the prior entity type and emits no speculative new type.
- [x] Certain keep, update, and retire decisions are each reachable where current evidence permits
      them and remain constrained by landed identity.
- [x] A justified disagreement uses EV-2's actual Keying proposal API; Carry-forward never bypasses
      the normal keying and evidence gates.
- [x] A missing, malformed, or wrong-scope prior fails or surfaces explicitly instead of being
      silently ignored.
- [x] The resulting Source-pass and revision facts are proven by projection readback through the
      public boundary, with generated and focused ontology tests green.

## Inspection result

Accepted for the deterministic slice after EV-3A through EV-3F closed schema fidelity, pre-Extract keying order,
Source-pass ownership, server-owned prior/landed state, and Minting-revision identity. Independent inspection ran the
registered/published Model → deterministic reconciliation → condition → Extract tree, real Grain commands and
projection readback, cumulative EV-3 tests, adversarial history/scoping probes, and the full ontology brick.

`20 obligations, 20 covered, 0 uncovered`. DET-E2E-157 is complete. Real provider quality and the whole canonical
Evolution root remain EV-15 and EV-14 respectively. Two historical-corruption policies are explicitly parked in the
spec: an unresolvable Minting revision pointer, and contradictory Minting revisions for one landed type.

## Spec obligations covered

Exactly **20** stable obligations from `allium plan specs/ontology.allium` after the P-4 protocol prototype and
orchestrator `/tend` pass:

- `enum-comparable.CarryForwardDecision`
- `value-equality.CarryForwardDisposition`
- `entity-fields.CarryForwardDisposition`
- `value-equality.KeyingProposalIntent`
- `entity-fields.KeyingProposalIntent`
- `value-equality.ModelSpecProposal`
- `entity-fields.ModelSpecProposal`
- `rule-success.CarryForwardPriorModelSpec`
- `rule-failure.CarryForwardPriorModelSpec.1`
- `rule-success.ReconcileCarryForwardModelSpec`
- `rule-failure.ReconcileCarryForwardModelSpec.1`
- `rule-failure.ReconcileCarryForwardModelSpec.2`
- `rule-failure.ReconcileCarryForwardModelSpec.3`
- `rule-failure.ReconcileCarryForwardModelSpec.4`
- `rule-success.AbstainRatherThanMintOnUncertainty`
- `rule-failure.AbstainRatherThanMintOnUncertainty.1`
- `rule-failure.AbstainRatherThanMintOnUncertainty.2`
- `rule-success.ApplyCertainCarryForwardDecision`
- `rule-failure.ApplyCertainCarryForwardDecision.1`
- `invariant.CarryForwardDoesNotBypassCurrentEvidence`

## Prototype cadence

P-4 is complete. Independent inspection proved the original decision vocabulary was insufficient to bind an
actual Model request/result: the Model subtree had no prior input or decision output, and `:landed-model-spec` was
only a post-Model refusal guard. The throwaway logic prototype ratified one Model turn with sibling complete
Model-spec, exhaustive Carry-forward decision ledger, and Keying-proposal intents, followed by deterministic
reconciliation before Extract. Nested decisions and a second decision Model were falsified. The answer is tended
into `specs/ontology.allium`; the prototype was removed.

The continuation handoff must use EV-1's and EV-2's inspected, real APIs rather than guessed signatures.
If integration reveals a genuinely unresolved state/data-shape question, stop and report it; the
orchestrator may run a focused throwaway logic prototype and must capture both locked and falsified
answers through `/tend` before regenerating tests.

## Handoff dependency and dispatch gate

Do **not** pre-write this handoff. Wait until EV-1 and EV-2 have landed and each has passed independent
`/inspect-orc`. Then read their real produced command/event/projection signatures. The orchestrator
runs `/propagate` against only these 20 obligations, confirms every new contract test is genuinely
RED, and writes the brief from those real seams with the relevant Allium excerpt verbatim and the RED
tests as the one-at-a-time TDD cycle list.

An already-green generated test must be explained as existing coverage or vacuity before dispatch.

## TDD and `/inspect-orc` stage gate

The fresh subagent implements vertically: one RED public-behavior test → minimal GREEN → projection
readback → refactor while green → next test. Generated tests are immutable contract evidence and must
not be weakened, deleted, skipped, over-mocked, or narrowed to make the implementation pass.

After report-back, the orchestrator runs `/inspect-orc` before EV-3 can unblock EV-9: independently
re-run tests, inspect the real diff, attack first-pass, wrong-scope, uncertainty, and evidence-bypass
cases, read projections, run `/weed` check mode with classified divergences, re-run `allium check` and
`allium analyse` against `specs/COVERAGE.md`, audit all 20 obligations, and confirm no `.allium` or
generated-contract edits.

## Do NOT touch

- `specs/*.allium` — report divergences; the orchestrator is the only spec writer.
- `components/ontology/CONTEXT.md` or ontology ADRs.
- EV-1 and EV-2's landed public contracts except where this slice consumes them; report a blocker
  rather than reshaping their APIs unilaterally.
- EV-4 or later slices' canonical execution, lifecycle, budget, extraction, review, CQ, retrieval,
  SHACL, fragmentation, or RDF territory.
- Generated tests supplied in the handoff; never weaken them.

## Report back

- Exact tests and public/live probes run, including evidence the expected suites actually executed.
- The line `20 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Every generated mock, stub, TODO, skeleton, skip, or infrastructure gap as a tracked gap.
- Every divergence classified as **spec bug**, **code bug**, **aspirational design**, or
  **intentional gap**.
- Projection readback evidence for prior offering, each decision, abstention, and the no-bypass guard.
- Mis-steps and anything that could not be independently verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding:

- Use real Grain commands, schema-valid events, and projection readback; no bare event-store appends.
- Keep every direct event-store operation tenant-scoped and every adapter-exposed command/query
  deny-by-default with an explicit authorization predicate.
- Gate with the smallest relevant test command and then the appropriate Polylith sweep; verify
  namespace/test counts rather than accepting empty output.
- Commit, stage, deploy, or publish only when explicitly asked.
