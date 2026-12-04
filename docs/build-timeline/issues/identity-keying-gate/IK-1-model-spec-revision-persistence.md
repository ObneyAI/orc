# IK-1 — Model-spec revision persistence (append-only, current + history)

**Type:** AFK · **/prototype first**
**Blocked by:** None — can start immediately.

## Parent

`docs/build-timeline/prd/identity-keying-gate-and-carry-forward.md`

## What to build

The Model-spec is currently written nowhere — not an event, not a read model, not a query. Every
other slice in this arc needs it to exist, and without it an operator cannot answer "under what
contract was this concept minted?" without re-running the LLM.

Persist an accepted Model-spec for a source as an append-only revision: a command whose event
projects to a **current revision plus full chronological history**, scoped per ontology and source.
The body carries what the Model decided — entity types, their Identity keying schemes, their
Declared grains, and the linking keys. The body schema is closed, so a garbage shape is rejected by
the command processor's schema gate before the handler runs.

This is a **persisted-decision side-channel: it changes no decision.** It records what the Model
already chose. A pathological source must not be able to bloat the event log, so the persisted body
is defensively bounded, and any bound that fires is surfaced as an explicit dropped-count — never a
silent drop.

**Reuse, do not reinvent.** Two proven patterns exist in this component: the ORSD-spec recording
(append-only, current + history projection per ontology, closed body schema) and the container-shape
verdict recording (side-channel that changes no decision, defensive caps, honest truncation
surfacing). This slice is a new client of those shapes.

## /prototype — DONE. Findings are binding.

The body shape was prototyped against the real implementation before this issue was finalised. Four
answers, all verified by running code, not reasoned:

1. **The Declared grain is NOT a separate field — persist the spec as authored.** An entity-type
   entry carries `type` + `kind` + keying, and for `kind = observation` **the keying IS the
   Grain-tuple**. The grain is therefore *read* from the persisted spec, never authored or stored
   alongside it.
2. **Persist-as-authored is safe.** A realistic spec round-trips through the existing normalization
   with entity-type count and keying fields preserved verbatim — so the revision can store what the
   Model authored, which is what a side-channel that changes no decision must do.
3. **The gate already has its reader.** The existing canonical-types view exposes exactly
   `type` + `kind` + keying — no new accessor is needed for IK-3a to consume a revision.
4. **Caps belong on entity-type COUNT, not bytes.** Measured: a realistic spec is ~410 bytes; a
   pathological 50-type × 8-keying-field spec is ~6.4 KB. Byte bloat is not a credible risk here, so
   do not copy the container-shape event's column-oriented cap wholesale — bound the number of
   entity-type entries, and surface a dropped-count when the bound fires.

**This falsified the earlier design and the spec was corrected**: `ModelSpec` previously carried a
`declared_grains` list parallel to `entity_types`. That was duplication — two sources of truth for
one fact, the exact failure mode this arc exists to remove. The spec now models an
`EntityTypeDeclaration` (entity_type + kind + keying) and derives the grain. A falsified shape is as
load-bearing as a ratified one; see `specs/ontology.allium` for the current contract rather than
inlining it here.

## Acceptance criteria

- [ ] An accepted Model-spec is recorded as a revision, read back **from the projection**.
- [ ] The projection exposes the current revision and the full chronological history per (ontology, source).
- [ ] Recording twice appends a second revision; the earlier one remains readable.
- [ ] A malformed body is rejected by the command schema before the handler runs.
- [ ] The persisted body is bounded; when a bound fires, the dropped count is surfaced on the event.
- [ ] Recording changes no pipeline decision — the same build produces the same graph with and without it.
- [ ] `brick:ontology` green, suite confirmed to have actually run (namespace count > 0).

## Spec obligations covered

- `rule-success.RecordModelSpecRevision`
- `rule-entity-creation.RecordModelSpecRevision.1`
- `entity-fields.ModelSpecRevision`
- `entity-optional.ModelSpecRevision.supersedes`
- `entity-fields.DeclaredGrain` — the Declared grain's shape as persisted inside a revision
- `value-equality.DeclaredGrain` — two revisions declaring the same grain must compare equal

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
