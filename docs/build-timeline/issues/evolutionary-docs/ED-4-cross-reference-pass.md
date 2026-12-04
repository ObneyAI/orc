# ED-4 — Cross-reference pass once the split boundaries exist

> **Blocked by:** SS-5 (the split's own doc separation) — ideally SS-6 too,
> so package/require examples are final. **Blocks:** nothing (initiative
> terminus). **Explicit dependency note:** this slice CANNOT be pre-written
> in detail — its exact edits derive from A's landed naming, interface ns,
> and doc-ownership map. Per the handoff-dependency rule, its implementation
> brief is crafted AFTER SS-5 lands and is inspected, from the REAL
> signatures — not from this outline.

## Goal (tracer bullet)

Every doc touched by BOTH initiatives is internally consistent: the
evolutionary docs point at the self-improving component (not "a sibling
capability of the ontology component"), the new consumer guide's
self-improving section names the real component and require, and no doc
anywhere still shows a require/example that resolves against the pre-split
layout.

## Read first (at crafting time, post-SS-5)

- SS-5's landed diff (the ownership map as executed, not as planned)
- `../system-split/README.md` § Naming (as ratified)
- `docs/USING-EVOLVING-GRAPHS.md` § where-the-self-improving-loop-fits
- `docs/EVOLUTIONARY-PIPELINE.md:599-614` appendix legend
- ED-1/ED-2/ED-3 landed diffs (what they deferred with TODO markers)

## Exact change (outline — finalize post-SS-5)

1. Sweep the deferred TODO markers left by ED-3 (component rows) and any
   SS-5 leftovers; resolve each against the real landed layout.
2. Grep the whole docs tree for the old interface ns + old require examples
   of moved symbols; fix or justify each survivor (historical docs under
   build-timeline are exempt).
3. Verify the EVOLUTIONARY-PIPELINE appendix legend + self-improving rows
   read correctly post-split (SS-5 owned the edit; this pass verifies it and
   catches stragglers).
4. Final link-check + require-check across every touched doc.

## TDD-equivalent cycle (docs)

1. RED: the grep sweep's hit list. GREEN: zero unjustified hits.
2. Every corrected require exercised in a REPL against the packaged deps.

## Do NOT touch

- Code. Event/command names. Historical build-timeline docs. `/tmp`.

## Live QA

- One end-to-end cold walkthrough of USING-EVOLVING-GRAPHS.md +
  SELF-IMPROVING-LOOP.md's smallest opt-in against the post-split packages —
  the final proof both initiatives compose.

## Handoff dependencies

- Blocked by SS-5 (hard), SS-6 (soft). Terminus of Initiative B.
- `/inspect-orc` after — independently re-run the grep sweep and one
  walkthrough.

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
