# 27. Claim write path on the learning ontology

**Type:** AFK
**Repo / lane:** orc
**User stories:** 33, 36, 37, 38, 39, 40 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
The claim-recording choke point chain-prepares the graph changes:
- claim nodes and kind relationships (a kind change is retract plus add)
- retired claims stay as nodes with status retired
- the re-derived description field

It appends a mechanism-named decision event that carries the assembled body. The append runs under the lib footprint guard merged with ORC's claim-set host guard (no claim-delta event for this target after the read head; legacy names counted). Claim identity is known before commit. Laundering edits are dropped before `prepare`.

## Acceptance criteria
- [ ] E13 is green on the replay path and the live path
- [ ] E14 (ORC part): a stale decision is refused and recorded
- [ ] No partial decision is ever visible

## Spec obligations covered
rule-success.RecordClaimDeltas, rule-failure.RecordClaimDeltas.1/2, rule-success.RefuseStaleClaimDeltas, rule-success.RetireExhaustedClaim, rule-success.ValidateAuthoredClaimAtCreation, prose.DescriptionClaimsAreLinkedNodes, prose.ClaimIdentityIsKnownBeforeCommit, prose.EvidenceIsReferencedNotCopied, prose.DecisionAndKnowledgeCommitTogether, prose.StaleDecisionsAreRefused

## Blocked by
05, 06, 26

## Prototype gate
P-C: prototype one real consolidation decision going through chained `prepare`, the decision event and the derived description (including claim identity) before the handoff.

## Behaviour preservation
Parity is enforced by E13.

## Handoff dependency
Write the handoff after P-C and after slices 05, 06 and 26 land, using their real APIs.

## Process
ORC process: focused tests plus live QA. The port's strict `scripts/lint.sh`. Refresh `target/ontology-spec` after any lib change, then run `allium check` and `allium analyse` (zero errors). Run both `clojure -M:poly test` and the `:dev` focused runs.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
