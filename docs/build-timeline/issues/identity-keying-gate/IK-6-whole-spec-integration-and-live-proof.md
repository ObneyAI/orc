# IK-6 — Whole-spec integration pass + solo live proof

**Type:** SOLO (orchestrator) — **not a vertical slice; it will silently never run unless scheduled**
**Blocked by:** IK-1, IK-2, IK-3a, IK-3b, IK-4, IK-5 (all of them).

## Parent

`docs/build-timeline/prd/identity-keying-gate-and-carry-forward.md`

## What to build

Every arc gets a standing final pass that no vertical slice owns. Two halves, both run by the
orchestrator, never delegated.

**The whole-spec integration pass.** Cross-entity and data-flow obligations that no single slice
covers; a full `/weed` over the arc's area with every divergence classified (spec bug / code bug /
aspirational design / intentional gap) and orchestrator-confirmed, never silently resolved;
`check` + `analyse` re-run and judged by **counting `"severity": "error"`** — the exit code fires on
warnings and is not a verdict. Convergence: tests pass AND weed clean AND no blocking open questions
in the touched area.

**The live proof.** A durable unit test is necessary and not sufficient. Build one real source
end-to-end with a real model, then inspect the store with the reliable inspector reading the real
projection — never a byte-regex over stored blobs:

- one scheme per identity (fragmentation zero for the types this arc governs);
- the Model-spec revision present, readable, and resolving from a landed concept;
- an Observation resolving through its revision to its Declared grain;
- any Keying proposal visible in the record with its justification;
- a deliberately induced keying disagreement producing exactly one re-ask and then an honest source
  failure — proven live, not only in a fake.

Then confirm zero orphan JVMs from this repo (match on the full command line — a truncated process
listing gives false "0 orphan" readings).

## Acceptance criteria

- [ ] Obligation audit: every obligation in the arc accounted for — covered, or uncovered WITH a reason. No silent caps.
- [ ] No propagate-emitted mock or stub survives inside a "done" claim; each is a tracked gap or is replaced.
- [ ] No generated test was weakened; diff against propagate's original output to confirm.
- [ ] `check` + `analyse` on `specs/ontology.allium`: 0 entries of `"severity": "error"`.
- [ ] `/weed` divergences all classified and confirmed.
- [ ] All six bricks green in isolation, each suite confirmed to have ACTUALLY run (namespace count > 0 + completion marker).
- [ ] The live proof above, captured and readable from the store.
- [ ] 0 orphan JVMs.

## Spec obligations covered

Whole-spec: cross-entity reachability and data-flow obligations not owned by any single slice, plus
re-verification of all 24 obligations this arc claims.

## Disciplines (binding — embedded verbatim, do not summarise)

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to
  conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model —
  the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale
  fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong"
  from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices,
  never horizontal (don't write all tests then all code). Test **behavior through public
  interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG,
  model fn, storage) as capabilities that **default to the real impl and are faked in tests**.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the
  real thing. Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding:

- **Assert events LANDED by reading the projection back**, never a return value, never a byte-regex
  over stored blobs. Real Grain: commands → schema-validated events → projections; no bare appends.
- **Evidence must be root-traceable from the store alone.** A gate outcome that cannot be
  reconstructed from events is not finished.
- **The deterministic layer NEVER mutates the Model-spec** — it gates, re-asks, records, refuses. A
  post-model deterministic grain-repair guardrail once regressed clean sources and was removed.
- **No hardcoded phrase lists, per-source rules, domain names, or tuned constants.** Structural and
  relational checks only.
- **Generated tests are contract, never weakened to pass.** If one is wrong, report it — the
  orchestrator fixes the spec and re-propagates. A generated test green BEFORE you implement is a
  finding, not a success.
- **Gate via `clj -M:poly test brick:ontology` from the repo root.** Never `:dev:test` alone — it
  bypasses the brick-boundary gate and runs a subset (false-green). Assert the suite ACTUALLY RAN:
  namespace count > 0 and a completion marker; zero output is a harness fault, not a pass.
- **Commit only when asked.** Keep docs/issues local; never stage them.

## Do NOT touch

- `specs/*.allium` — **report divergences, never edit.** Classify what you find (spec bug / code bug
  / aspirational design / intentional gap) in "Report back"; the orchestrator tends the spec.
- `CONTEXT.md` — the orchestrator owns the glossary.
- Any other slice's territory. If you need an API another slice owns, stop and report.

## Report back

- What you **independently** verified (which suites you ran, what output you read) — not what you
  assumed.
- The propagate coverage line: `N obligations, M covered, K uncovered`, with a reason per uncovered
  (infrastructure gap / unmappable). No silent caps.
- Any propagate-emitted mock, stub or TODO skeleton, declared as a **tracked gap** — never inside a
  "done" claim.
- Proposed divergence classifications for anything the spec and code disagree about.
- Your own mis-steps, and anything you could not verify.
