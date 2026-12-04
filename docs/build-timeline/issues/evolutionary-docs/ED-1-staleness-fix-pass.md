# ED-1 — Staleness-fix pass across the evolutionary/ontology docs

> **Blocked by:** nothing — can start now. **Blocks:** ED-3.
> Independent of the system split; where a fix touches a file SS-5 also owns,
> fix CONTENT here and leave OWNERSHIP/POINTERS to SS-5.

## Goal (tracer bullet)

Every ontology-related doc tells the truth about the CURRENT system: central
evolver + CQ-objective loop, maintain arm live (EB11), accretion as the
intended mode, per-source honest statuses, sized budgets, MS-4 idempotent
landing, pure-JVM ColBERT, harvest shipped. One doc at a time, each landing
verified.

## Read first

- `../evolutionary-docs/README.md` § Staleness inventory (the per-doc WRONG /
  MISSING / SURVIVES tables — the work list, with file:line evidence)
- `docs/EVOLUTIONARY-PIPELINE.md` (whole — the fresh anchor every fix links to)
- `components/ontology/src/ai/obney/orc/ontology/core/central_evolver.clj`
  :1798-1890 (run-central-evolver! contract + EB11 maintain arm) — note its
  OWN header (:41-43) still says "maintain deferred stub" while :1859-1861
  says EB11 flipped it; fix that comment too (code-comment staleness is
  staleness)
- `discovery_tree.clj:73` (same stale "maintain deferred" note)
- `interface.clj:1555-1613` (hybrid-search's true surface), `read_models.clj:258-274`
  (S02), `:901-927` (widening)
- `core/harvest.clj` (whole — to state its behavior correctly)

## Exact change (per doc, in this order — most-load-bearing first)

1. **ARCHITECTURE-ONTOLOGY.md** — rewrite Write-Side Adapters so the central
   evolver is adapter #1 (the legacy 5-sheet builder demoted to a
   "predecessor, still shipped" note per EVOLUTIONARY-PIPELINE.md:720-726);
   update Integration Surface's greenfield example to
   `run-central-evolver!`; refresh Strategic Direction to the current state;
   drop the header date per the date-free discipline (keep the grill-session
   link as provenance).
2. **ONTOLOGY.md** — replace the legacy builder section's entry-point claims;
   verify-then-fix the Known-issues BFS-scoping note against S02; extend
   Step 4 (multi-memory) with `:ontology-ids` + auto-widening; add accretion
   pointer. Do NOT restructure ownership (SS-5/user decision 4).
3. **SELF-IMPROVING-LOOP.md** + **GETTING-STARTED.md** — correct the harvest
   rows to shipped behavior (describe the conservative gate from
   harvest.clj, not aspiration); GETTING-STARTED's harvest text at :1370.
4. **LIVING-DESCRIPTIONS.md** — de-date the judge-integration heading; add
   harvest as the loop's terminus.
5. **Code-comment staleness** (small, surgical): central_evolver.clj:41-43 +
   discovery_tree.clj:73 maintain-stub notes. *(The only non-markdown edits
   in this initiative — comments only, zero behavior.)*
6. **COLBERT-INTEGRATION.md / RLM-GUIDE.md / PATTERN-RECORDING.md** — full
   verification read; fix what the inventory's shallow pass flagged
   (PATTERN-RECORDING dedupe of its two concatenated halves; RLM-GUIDE S19/
   S20 coverage check at :505+); report anything found beyond the inventory.
7. **ONTOLOGY-MCP.md** — execute the USER'S ruling (archive vs. mark
   external). If no ruling yet, add a loud status banner stating the
   component directory ships no source, and file the question — never leave
   the doc silently wrong.

## TDD-equivalent cycle (docs)

Per doc: (a) list its inventory rows as the RED checklist; (b) fix; (c) GREEN
= every code claim re-verified against the named file:line THIS session and
every code block exercised in a REPL (once the machine is free of the live
build — coordinate with the orchestrator); (d) link-check.

## Do NOT touch

- `docs/EVOLUTIONARY-PIPELINE.md` chart bodies (the anchor; only additive
  links if truly needed).
- Any `docs/build-timeline/**` historical document.
- Component ownership moves / require-path examples that SS-5 owns (post-A
  paths) — write current-truth paths; SS-5/ED-4 re-point after the split.
- Any source file beyond the two named comment fixes.
- `/tmp`, running builds.

## Live QA

- REPL-run every touched code example (hybrid-search scoping example,
  central-evolver invocation on a toy source, harvest read-model queries) —
  the house rule: no pseudo-API survives review.
- A cold read-through of each fixed doc by a fresh agent, hunting for claims
  contradicting the code — treat any hit as a slice failure, not a nit.

## Handoff dependencies

- Blocks ED-3. Coordinate file-locks with SS-5/ED-4 (same files, different
  concerns) — do not run concurrently with them.
- `/inspect-orc` after — spot-verify 5 random fixed claims against code.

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
