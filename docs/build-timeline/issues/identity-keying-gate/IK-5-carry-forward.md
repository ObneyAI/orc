# IK-5 — Carry-forward: the prior Model-spec is offered, and uncertainty abstains

**Type:** AFK
**Blocked by:** IK-1 (needs a current revision to offer) and IK-3a (the offer is gated like any spec).

## Parent

`docs/build-timeline/prd/identity-keying-gate-and-carry-forward.md`

## What to build

A later pass over a source today models it from scratch, blind to what the previous pass landed — so
a re-extraction can invent an entirely new model of a source the graph already describes. This is
the measured "5 / 3 / 1 entity types for one source" behaviour.

Offer the previously landed Model-spec to a later pass as a **prior**: keep, update, or retire. When
the Model is **uncertain** about a type, it **abstains** — the prior type is retained rather than a
new one minted. Uncertainty must never express itself as a brand-new entity type; that is exactly
how a graph fragments.

This is an **offer, not an imposition** — ADR-0001's "learned stability, not a cage." A genuinely
changed source must still be re-modellable, which is why keep/update/retire all remain legal for
types with nothing landed. Where a type HAS landed concepts, IK-4's immutability constrains what an
update may touch.

Prior art worth reading before designing the prompt shape: compare-after string-gating was measured
elsewhere in this codebase to strangle learning outright (a 145-of-145 rejection rate). Carry-forward
is the alternative — the prior travels IN, as context for the decision, rather than as a filter
applied after it.

## Acceptance criteria

- [ ] A later pass receives the current Model-spec revision for that source as a prior.
- [ ] A pass with no prior revision behaves exactly as today (first pass unaffected — regression-guard it).
- [ ] An uncertain decision retains the prior entity type; no new type is minted.
- [ ] Keep, update and retire are all reachable for a type with no landed concepts.
- [ ] The prior is offered as context, never applied as a post-hoc filter on the Model's output.
- [ ] Accepting a carried-forward spec still passes the IK-3a gate (the prior is not privileged).
- [ ] `brick:ontology` green, suite confirmed to have actually run.

## Spec obligations covered

- `rule-success.CarryForwardPriorModelSpec`
- `rule-failure.CarryForwardPriorModelSpec.1`
- `rule-success.AbstainRatherThanMintOnUncertainty`
- `rule-failure.AbstainRatherThanMintOnUncertainty.1`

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
