# IK-2 — Landed concepts point at the Model-spec revision that minted them

**Type:** AFK
**Blocked by:** IK-1 (needs revisions to point at).

## Parent

`docs/build-timeline/prd/identity-keying-gate-and-carry-forward.md`

## What to build

A landed concept carries no record of the contract it was minted under. The Declared grain reaches
landing as transient routing markers and is deliberately stripped — correctly, since they are
transport — but nothing durable replaces them. The grain is therefore unrecoverable from the store,
which blocks forensics and blocks Carry-forward.

Stamp each landed concept with a pointer to the Model-spec revision that minted it. A **pointer, not
a copy**: at roughly eighteen thousand Observations per source, copying the full Declared grain onto
every concept is payload we do not need, and it would still leave the Identity keying schemes
unpersisted. Resolving a concept through its revision yields its Declared grain.

The transient grain markers stay transient — this slice does not change how they route, only what
survives landing.

## Acceptance criteria

- [ ] A landed concept resolves to the Model-spec revision that minted it, read from the projection.
- [ ] Through that revision, an Observation resolves to its Declared grain and Grain-tuple.
- [ ] Concepts landed before a later revision still resolve to their own (earlier) revision.
- [ ] The transient grain markers are still stripped from the landed concept.
- [ ] No measurable payload regression on a realistic observation-heavy source.
- [ ] `brick:ontology` green, suite confirmed to have actually run.

## Spec obligations covered

- `invariant.ObservationsCarryTheirDeclaredGrain`
- (supports) `entity-fields.ModelSpecRevision`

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
