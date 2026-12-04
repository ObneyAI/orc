# IK-4 — A landed Identity keying scheme is immutable

**Type:** AFK
**Blocked by:** IK-3a (reuses the gate's refusal and re-ask machinery).

## Parent

`docs/build-timeline/prd/identity-keying-gate-and-carry-forward.md`

## What to build

Once concepts exist under a keying scheme, changing that scheme has only two honest outcomes:
re-mint and supersede every affected concept, or split the identity. **Retraction does not exist
anywhere in this component** — no retract command, no tombstone, no supersession — so the first is
unavailable, and the second is precisely the fragmentation this arc exists to eliminate.

Refuse the re-key. When a Model-spec proposes a keying scheme for a type that **already has landed
concepts** under a different scheme, refuse it with its reason and re-ask, following IK-3a's path.

Immutability is scoped, not a freeze: a type with **nothing landed** stays fully open to
keep/update/retire. The test is the graph, not a document — a type is immutable because concepts
exist under its scheme, not because a previous revision said so.

Recorded cost, accepted in ADR-0002: a genuinely better keying for an already-landed type cannot be
adopted until retraction exists. Correctness of identity outranks improvability of identity, because
identity errors are unrecoverable.

## Acceptance criteria

- [ ] A re-key of a type WITH landed concepts is refused, with the reason readable from the store.
- [ ] A type with NO landed concepts accepts keep, update and retire freely.
- [ ] Immutability is evaluated against landed concepts, not against the previous spec revision.
- [ ] The refusal reuses IK-3a's re-ask-then-fail path rather than a parallel mechanism.
- [ ] Two passes over one source cannot produce two schemes for one entity-type (the regression this arc exists for).
- [ ] `brick:ontology` green, suite confirmed to have actually run.

## Spec obligations covered

- `rule-success.RefuseRekeyOfLandedType`
- `rule-failure.RefuseRekeyOfLandedType.1`
- `rule-failure.RefuseRekeyOfLandedType.2`
- `invariant.LandedKeyingSchemesAreImmutable`
- `invariant.OneKeyingSchemePerEntityTypeInARun`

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
