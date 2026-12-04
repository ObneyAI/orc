# SS-5 — Docs/reference separation

> **Blocked by:** SS-4. **Blocks:** SS-6. **Coordinates with:** ED-4 (the
> evolutionary-docs cross-reference pass — same session or adjacent).

## Goal (tracer bullet)

Every doc names the right component and the right require, so a consumer
following any doc lands on the correct interface — the self-improving story
lives with the self-improving component, the substrate/evolutionary story
with ontology, and each side links (not redraws) the other.

## Read first

- README design memo § Consumer/doc surface + § Open user decisions
- `docs/SELF-IMPROVING-LOOP.md` (whole — becomes the new component's
  flagship doc; its require examples change to the new interface)
- `docs/LIVING-DESCRIPTIONS.md` (whole — moves under the new component's
  story; note "(added 2026-06)" at :126 violates the date-free discipline —
  fix in passing)
- `docs/RLM-GUIDE.md` auto-classify sections (:17, :244, :314-425, :759) —
  the `:rlm` config surface STAYS documented here (it's engine config);
  requires/pointers update
- `docs/ARCHITECTURE-ONTOLOGY.md:157-193` (Built-In Applications) +
  `:246-272` (Strategic Direction — update: the component split is now DONE;
  the projects-carve sequencing text updates accordingly)
- `docs/EVOLUTIONARY-PIPELINE.md:599-614` appendix legend + the
  self-improving rows (645-667, 697-718) — re-point "a sibling capability of
  the ontology component" to the new component
- `CLAUDE.md` § Components table + § Self-Improving Loop
- `README.md:80-110,169,343-357` (packages table, components table, docs table)
- `docs/COMPONENT-MAP.md`, `docs/PACKAGES.md`, `docs/GETTING-STARTED.md`
  Phase-6 sections (require examples + the "What you just added" tables)
- `docs/ONTOLOGY.md` self-improving sections (Overview list :203-212,
  Quick Start classify/tree-profile steps :297-372, API reference
  self-learning rows :428-446, tree-profile event schemas :464+)

## Exact change

1. **Ownership map** (execute; propose adjustments only with evidence):
   - Stays with ontology: ARCHITECTURE-ONTOLOGY.md, ONTOLOGY.md (minus the
     moved API sections), EVOLUTIONARY-PIPELINE.md, COLBERT-INTEGRATION.md.
   - Moves to the self-improving story: SELF-IMPROVING-LOOP.md,
     LIVING-DESCRIPTIONS.md, PATTERN-RECORDING.md (it documents
     record-strength/weakness — the moved surface).
   - Split-reference: RLM-GUIDE.md (config stays; classifier internals link
     out), GETTING-STARTED.md Phase 6 (requires update), ONTOLOGY-MCP.md
     (per the user's ruling on the source-less component — see README open
     decision 5).
2. Update every `require` example and component table for the new component;
   every event/command NAME stays exactly as printed today (permanence).
3. EVOLUTIONARY-PIPELINE.md appendix: the self-improving rows get the new
   component attribution in the legend; counts unchanged.
4. CLAUDE.md: Components table row for `self-improving`; the Self-Improving
   Loop section's entry-point paths.
5. Add a short migration note (consumer-facing, in SELF-IMPROVING-LOOP.md):
   what to additionally require, that NO event names changed, that stores
   need NO migration, and a warning for consumers resolving symbols by
   string.
6. Doc discipline throughout: date-free, story-ordered, no slice codenames
   as load-bearing labels, retrieval-facing text self-contained, mermaid
   only by LINKING to EVOLUTIONARY-PIPELINE.md's charts (README classDef
   style) — never redrawing them.

## TDD cycle list (docs slice — verification is the test)

1. Grep-driven RED list: every doc line matching
   `ontology.interface/(classify-task|classify-behaviors|search-descriptions|get-description|record-tree|mint|seed-baseline)` →
   GREEN when zero remain stale.
2. Every code block in the touched docs is exercised in a REPL against the
   real interfaces (house rule: runnable examples, no pseudo-API).
3. Link check across the touched docs (relative links resolve).

## Do NOT touch

- Event/command names in any doc.
- ED-1's staleness fixes (content accuracy of the evolutionary story) — this
  slice is about OWNERSHIP + POINTERS; don't half-fix content ED-1 owns.
- `docs/build-timeline/**` history documents (they are records, not living
  docs).
- `/tmp`, running builds.

## Live QA

- Cold-start walkthrough: follow GETTING-STARTED Phase 6 + 
  SELF-IMPROVING-LOOP's smallest opt-in VERBATIM in a fresh REPL from
  `projects/orc` deps; every step works as printed.

## Handoff dependencies

- Blocked by: SS-4 (seams must exist to be documented).
- Blocks: SS-6; ED-4 runs with/after this slice (shared file set — do not
  run concurrently with ED-4 in separate sessions; merge conflicts in docs
  are silent content bugs).
- `/inspect-orc` after — re-run the cold-start walkthrough yourself.

## Disciplines (verbatim — from the global Core)

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never
  horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive
  refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this. *(In this repo: `/inspect-orc`.)*
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
