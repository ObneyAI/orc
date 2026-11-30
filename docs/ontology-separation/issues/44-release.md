# 44. Release: lib PR → merge → re-pin → re-run → ORC PR

**Type:** HITL
**Repo / lane:** both
**User stories:** 57 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
Open the lib PR for your review, then for the maintainer to merge. Re-pin ORC to the merged lib commit and re-run the matrix. Then open the ORC PR for your review.

## Acceptance criteria
- [ ] The lib PR is merged
- [ ] The matrix passes on the merged pin
- [ ] The ORC PR is open for review

## Spec obligations covered
none

## Blocked by
43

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

## Found in library slice 19a: companion coordinate names
- **The mismatch.** The library's README and the companions' READMEs name the companions `ai.obney/embed-djl` and `ai.obney/colbert`. ORC's deps (`components/ontology-service/deps.edn`, the root `deps.edn`) use `ai.obney/ontology-embed-djl` and `ai.obney/ontology-colbert`.
- **Why it matters.** tools.deps treats different names as different libraries, so a consumer mixing both would put two copies on the classpath.
- **The fix.** When this slice switches ORC from `:local/root` to the merged library's Git SHA, use the documented names. orc-sessions' companion dependency (slice 39) uses them too.
