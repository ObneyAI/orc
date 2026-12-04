# ED-3 — README / CLAUDE.md / COMPONENT-MAP / PACKAGES surface refresh

> **Blocked by:** ED-1, ED-2 (content must exist to be surfaced) and the
> component NAMING decision (final tables name the new component).
> **Blocks:** ED-4 completes after it.

## Goal (tracer bullet)

The repo's front doors — README.md, CLAUDE.md, docs/COMPONENT-MAP.md,
docs/PACKAGES.md, docs/GETTING-STARTED.md's tables — describe the current
system in the current vocabulary: substrate + central evolver + accretion on
one side, the self-improving application on the other, the new consumer
guide discoverable from every entry point.

## Read first

- `README.md:80-110` (packages), `:169` (ontology row — the stale
  "Three-layer concept graph…" framing), `:320`, `:343-357` (docs table)
- `CLAUDE.md` § Components, § Self-Improving Loop, the ontology row
- `docs/COMPONENT-MAP.md` (whole), `docs/PACKAGES.md` (whole)
- `docs/GETTING-STARTED.md` phase tables (:795, :1399-1408) + the
  "Python required" column note in the inventory (README § GETTING-STARTED)
- `../system-split/README.md` § Naming (the ratified name)
- ED-1's and ED-2's landed diffs

## Exact change

1. README ontology row + docs table: substrate framing (per
   ARCHITECTURE-ONTOLOGY.md's ruling), link EVOLUTIONARY-PIPELINE.md and the
   new guide; add the self-improving component row (post-A wording if A has
   landed; otherwise mark the split as in-flight — never describe a
   component that doesn't exist yet).
2. CLAUDE.md: same treatment for the Components table + the Self-Improving
   Loop section's entry points; add the new guide to the read-first surface
   where appropriate.
3. COMPONENT-MAP.md + PACKAGES.md: layer/dependency tables reflect current
   truth (verify each row against the actual deps.edn files — never copy the
   old table forward).
4. GETTING-STARTED tables: fold the legacy "Python required" column into the
   DJL/heavy-JVM column (cosmetic, flagged in the inventory); phase-table
   rows updated for the new component name if A has landed.
5. Glossary discipline: the chosen guide title and component name used
   VERBATIM everywhere; no synonyms coined in passing.

## TDD-equivalent cycle (docs)

1. Grep RED-list: every occurrence of the superseded framing strings
   ("Three-layer concept graph", legacy builder entry points) across the
   surface files; GREEN when each is deliberately updated or deliberately
   kept (historical context) with the decision recorded.
2. Every table row cross-checked against its source of truth (deps.edn,
   components/ listing, docs on disk).
3. Link check.

## Do NOT touch

- Deep docs (ED-1's territory) — surface files only.
- Event/command names anywhere.
- `docs/build-timeline/**`.
- Any source code. `/tmp`. Running builds.

## Live QA

- Fresh-eyes navigation test: from README alone, reach (a) the evolutionary
  pipeline story, (b) the new consumer guide, (c) the self-improving story,
  in ≤2 clicks each; from CLAUDE.md the same.

## Handoff dependencies

- Blocked by ED-1, ED-2, naming. If Initiative A is still in flight, land
  the A-independent rows and leave explicit TODO markers ED-4 resolves —
  report which rows were deferred.
- `/inspect-orc` after.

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
