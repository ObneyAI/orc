# IK-3b — Keying proposal: the Model may disagree, explicitly and with reasons

**Type:** AFK
**Blocked by:** IK-3a (the proposal is the sanctioned exception to the gate).

## Parent

`docs/build-timeline/prd/identity-keying-gate-and-carry-forward.md`

## What to build

A gate that cannot hear an argument will eventually block a genuinely better keying. The survey only
samples containers, so the vocabulary can legitimately be wrong about a type the Model can see
clearly. ADR-0001 solved this for entity-type names with the Vocabulary proposal — an explicit,
justified request rather than a silent divergence. Give the Identity keying scheme the same escape
hatch.

The Model may disagree with the vocabulary's keying by emitting a **Keying proposal**: the type, the
keying it proposes instead, and its justification. A proposal is **recorded and surfaced** on the
source pass, and the spec is accepted. Bare disagreement — no proposal, no justification — remains
IK-3a's re-ask-then-fail path.

The distinction is the point: deliberate disagreement is a first-class, auditable act; accidental
disagreement is an error. A Vocabulary proposal and a Keying proposal should behave the same way, so
the builder's rules stay learnable rather than case-by-case.

## Acceptance criteria

- [ ] A justified Keying proposal is recorded on the source pass and the spec is accepted.
- [ ] The proposal is readable from the store: type, proposed keying, justification.
- [ ] A proposal is never silently accepted — it is always surfaced.
- [ ] Disagreement WITHOUT a proposal still follows IK-3a's re-ask-then-fail path (regression-guard it).
- [ ] A proposal is never fuzzy-matched or inferred from a bare mismatch — it must be explicit.
- [ ] `brick:ontology` green, suite confirmed to have actually run.

## Spec obligations covered

- `rule-success.RecordKeyingProposal`
- `entity-fields.KeyingProposal`
- `value-equality.KeyingProposal`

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
