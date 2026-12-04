# P-9P1 — Atomic file-backed Producer-input intake

**Parent:** [EV-9P PRD](../../prd/ev9p-durable-producer-input-attribution.md)  
**Type:** HITL prototype decision gate  
**Status:** complete and independently inspected; local evidence retained pending EV-9P1 propagation/handoff  
**Blocked by:** EV-3, EV-7C, and EV-8 independently accepted

## What to prove

Build a throwaway logic prototype through real public ORC/Grain boundaries. Determine whether the current
tenant-scoped command/CAS and full-context value-log seams can hydrate file-backed terminal outputs and atomically
record either one attributed attempt plus many bounded occurrences or one permanent intake failure, without a new
Grain primitive. Exercise exact replay, changed replay, transient read failure, immutable corruption, per-occurrence
overflow, whole-intake overflow, and competing delivery.

The prototype answers mechanism only. It cannot change Producer-input semantics, become production, or satisfy an
implementation obligation. Capture the confirmed and falsified results in the EV-9P dossier and issue arc; invoke
orchestrator-only `/tend` only if the ratified behavior is not expressible, then delete the prototype.

## Acceptance criteria

- [x] One command runs the marked throwaway prototype against real in-memory and local file-backed value storage.
- [x] Returned values, tagged events, authorized projections, and linked ORC trace/value evidence are printed after
      each case.
- [x] The proof distinguishes command failure from harness/value-store failure and rules out partial append.
- [x] It concludes that existing Grain CAS is sufficient and names full-context
      `orc/value-log-resolve-writes` over the exact output-owning terminal completion as EV-9P1's seam.
- [x] The answer is captured durably in the dossier and local `EVIDENCE.md`; source remains explicitly marked
      throwaway and retained locally until the EV-9P1 propagation/handoff transition, with no silent cleanup.

## Captured result

The exact one-command transcript reproduced three times and was independently accepted at SHA-256
`aebaa385d2d8cef026c76ac453cd9bd2e8aac969b03d07894275a71bf0f86484`. Existing Grain CAS is sufficient; no new
primitive or Allium change is required. Exact accepted replay returns copied facts without rehydration; changed replay
means changed stable identity facts, not bytes mutated behind an already accepted immutable descriptor.

## User stories covered

Stories 18–28 from the parent PRD.

## Spec obligations covered

None. This prototype is a HITL implementation-mechanism gate and owns `0 obligations`.

## Handoff dependency

This dependency is satisfied. The orchestrator may now run scoped `/propagate`; do not write the EV-9P1
implementation handoff until the resulting protected test is a genuine inspected RED.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; the orchestrator is the only Allium writer; do not stage, commit, deploy, or clean.
