# 33. Cutover: replay per tenant; in-flight consolidations; old graphs

**Type:** AFK
**Repo / lane:** orc
**User stories:** 32 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
An idempotent replay per tenant builds the learning ontology from ORC's logs. An in-flight consolidation with a stale claim-set version is refused and retried. The two old managed graphs are left read-only and unused, and documented.

## Acceptance criteria
- [ ] Replay is idempotent
- [ ] An in-flight consolidation is refused then succeeds on retry
- [ ] The old graphs are untouched

## Spec obligations covered
prose.OneLearningOntologyPerTenant, prose.StaleDecisionsAreRefused

## Blocked by
27, 28, 29, 30, 31, 32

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

## Found in slice 31e
The domain-family mint's de-duplication fence is now the learning ontology: a mint whose family already exists there emits nothing. Before this slice the fence was the managed tree-class graph. So in a tenant whose history has not yet been replayed into the learning ontology, a mint of a family the tenant minted before emits a second `:classification/domain-child-minted`. Readers already miss such families until the replay, since slice 30a moved them to the learning ontology. The cutover's replay must therefore run before such a tenant mints. It must also be idempotent over a history that may hold a repeated mint of one family.

## Done in slices 33a and 33b
- **Idempotent replay per tenant:** `ontology/cut-over!`, run before every learning decision, by the consolidator and classification before they read, and by hosts ahead of time (`CUTOVER.md`).
- **An in-flight consolidation that goes stale is refused, then reflects once more** over the fresh claim set.
- **The old managed graphs are left untouched,** proved by `a-cutover-writes-only-the-learning-ontology`.

