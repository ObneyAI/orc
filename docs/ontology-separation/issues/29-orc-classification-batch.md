# 29. Classification as one chained batch; ORC's guard composer replaced

**Type:** AFK
**Repo / lane:** orc
**User stories:** 41, 47 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
A domain-family mint, its birth claims and the classification capture form one chained batch committed in one append. Behaviour mints go through `prepare`. ORC's own compare-and-set composer is replaced by the lib merge helper.

## Acceptance criteria
- [ ] E1 (part): a mint plus its birth claims land in one append
- [ ] The ORC composer is deleted
- [ ] Classification outcomes match the fixtures

## Spec obligations covered
prose.DecisionAndKnowledgeCommitTogether, invariant DomainFamilyDescribesItselfFromBirth (TaskClassification)

## Blocked by
27

## Behaviour preservation
Parity: the same classification outcomes and events (apart from the renamed names).

## Handoff dependency
The handoff is written when this slice is picked up, from the real APIs of its blockers. It is never pre-written.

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

## Split
- **29a: guards merge through the library's helper.**
  - ORC's `compose-researcher-classification-cas` and `cas-filter-events` are deleted.
  - The classification commit merges through an `:ontology :merge-guards` capability, because orc-service does not depend on the library.
  - Decisions are identical to the former composer, checked on generated guard and event sets.
- **29b: mints write the learning ontology, in one batch per classification commit.**
  - A domain-family mint makes the family's target a `DomainFamily` with a hierarchy link to its parent tree class, creating the parent target when absent.
  - A behaviour mint makes the behaviour a `BehavioralSubtree` that `composesInto` its parent behaviour.
  - A classification commit's learning writes from all its effects are prepared once, so a mint and its birth claims land in one append under one merged guard.
  - Replay (`learning-replay!`) derives the same classes and links from the logs.
  - The managed-graph writes stay until the read path moves (slice 30) and the cutover (slice 33).

