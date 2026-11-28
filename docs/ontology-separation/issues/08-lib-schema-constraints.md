# 08. Schema commands and write-time constraints (G7)

**Type:** AFK
**Repo / lane:** lib
**User stories:** 11, 12 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
Schema gets its own commands: classes and subclasses, properties and sub-properties, domain and range, functional, inverse-functional, exactly-one and disjoint. Constraining rules are checked on every write, across the subclass and sub-property closure. Schema writes take the whole-ontology guard.

## Acceptance criteria
- [ ] Each new constraint check declares its footprint for slice 06's guard: functional checks cover edges across the sub-property closure; disjointness checks cover the instance's type edges
- [ ] Violations are rejected for every writer
- [ ] Exactly-one works over a general property through its sub-properties
- [ ] E14: a concurrent second target is rejected
- [ ] E16 (lib part)

## Split (decided while preparing the slice)
- **08a:** class declarations, property rules in predicate policies (refinements, domain, range, functional, inverse-functional), disjointness, the counted-relationship footprints. Tests: `schema_constraints_test`. Handoff: `handoffs/08a-lib-schema-declarations.md`.
- **08b:** exactly-once restrictions, checked as each append leaves the graph, including delete, merge, retract and change of class. Tests: `exactly_once_test`. Its handoff is written after 08a lands.
- A concept's class is its entity type (DECISIONS, G7).

## Spec obligations covered
prose.SchemaConstraintsCheckedOnWrite (prose IDs fixed when slice 02 tends the lib spec)

## Blocked by
06

## Handoff dependency
Write the handoff after slice 06 lands.

## Process
Lib process: spec obligations are mapped in `specs/test-coverage.json` (`python3 scripts/check_obligations.py`), plus `./scripts/lint.sh` and `clojure -M:test`.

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
