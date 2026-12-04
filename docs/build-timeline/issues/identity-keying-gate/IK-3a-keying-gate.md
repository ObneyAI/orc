# IK-3a — The keying gate: match, or one re-ask, then honest failure

**Type:** AFK · **the keystone**
**Blocked by:** None — can start immediately, in parallel with IK-1.

## Parent

`docs/build-timeline/prd/identity-keying-gate-and-carry-forward.md`

## What to build

The shared vocabulary constrains entity-type **names** and nothing else. The fields that actually
mint URIs are unguarded, so a Model-spec can key a type on one field while its own constraining
vocabulary declares another, and nothing objects. This is the measured root of identity-scheme
instability: one real-world thing, two schemes, permanently unmergeable — because at zero merge
budget the cascade is correctly forbidden from guessing.

Gate the Model-spec at acceptance, before extraction. For each type the spec declares, compare its
Identity keying scheme against the vocabulary's scheme for that same type. On disagreement, re-ask
the Model **once**. If the disagreement survives the re-ask, fail the source honestly so the manifest
does not advance — a source counts as done only when reconcile succeeded.

**This is the rule ADR-0001 already ratified for entity-type names, applied to the fields that mint
the URI.** Extend that seam; do not build a parallel one.

Use the existing keying comparison. At this seam both sides expose their keying *fields* — the
Model-spec declares them, the synthesized vocabulary draws them from real reported columns — so the
comparison runs on normalized field **sets**, order-independent. Do not add a second predicate: the
whole point is that spelling-canonicalisation and identity-gating can never drift apart. Note the
comparison is between one type's **two declarations**; it is not a claim that equal keying implies
equal identity (ADR-0001 established that two distinct types may legitimately share a key field).

The deterministic layer **gates and re-asks. It never rewrites the Model-spec.**

## Acceptance criteria

- [ ] A spec whose keying matches the vocabulary for every type is accepted unchanged.
- [ ] A spec whose keying disagrees for any type triggers exactly ONE re-ask.
- [ ] A disagreement surviving the re-ask fails the source, with the reason readable from the store.
- [ ] A failed source does not advance the manifest.
- [ ] The Model-spec is never mutated by the gate — the accepted spec is byte-identical to what the Model authored.
- [ ] Field ORDER differences alone do not trigger a re-ask (set comparison, not sequence).
- [ ] The gate carries no source names, domain terms or tuned thresholds.
- [ ] `brick:ontology` green, suite confirmed to have actually run.

## Spec obligations covered

- `rule-success.BindKeyingToVocabulary`
- `rule-failure.BindKeyingToVocabulary.1`
- `rule-success.FailSourceOnUnresolvedKeyingDisagreement`
- `rule-failure.FailSourceOnUnresolvedKeyingDisagreement.1`
- `value-equality.IdentityKeyingScheme` — two declarations of the same keying compare equal, order-independent
- `entity-fields.IdentityKeyingScheme` — the keying scheme's shape as the gate reads it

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
