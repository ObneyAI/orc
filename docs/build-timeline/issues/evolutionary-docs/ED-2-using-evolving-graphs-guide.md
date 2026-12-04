# ED-2 — The consumer guide: USING-EVOLVING-GRAPHS.md

> **Blocked by:** nothing to START (title ratification pending — README open
> decision 3); live verification needs a quiet machine (no concurrent build).
> **Blocks:** ED-3.

## Goal (tracer bullet)

Ship `docs/USING-EVOLVING-GRAPHS.md` — the genuinely USER-FACING guide
showing how a consumer wires blackboards/nodes to MULTIPLE evolving graphs
(user memory, domain knowledge, HR docs, customer-service docs), each built
and continuously evolved by the evolutionary system and each granted through
the real scoping machinery. Every example runnable; every claim
live-verified.

## Read first

- `../evolutionary-docs/README.md` § The new consumer guide — skeleton (the
  8 sections with their code anchors — that skeleton IS the outline; do not
  redesign it, sharpen it)
- `docs/GETTING-STARTED.md` (the house style to match: progressive, real,
  runnable, no pseudo-API; note its `>`-quoted "what you just added" boxes)
- `docs/EVOLUTIONARY-PIPELINE.md` (charts to LINK, incl. the accretion chart
  :576-595 and its classDef style)
- `orc-service/core/sandbox_tools.clj` header (the S19 tools + isolation
  invariant), `orientation_card.clj` header (the four layers),
  `rlm_sandbox.clj:309-339, 765-835` (grants + bindings + primary grant)
- `ontology/interface.clj:1555-1613` (hybrid-search opts) and
  `read_models.clj:901-927` (widen-ontology-ids single-hop semantics)
- `central_evolver.clj:1798-1890` (run-central-evolver! params/returns)
- `development/src/incremental_graph_b.clj` (the accretion runner pattern —
  document the PATTERN honestly as a dev harness; README open decision 2)

## Exact change

1. Write the guide per the ratified skeleton: sections 1-8 with the four
   example graphs threaded through (user-memory / domain-knowledge / HR-docs /
   customer-service-docs). Each graph is a plain `ontology-id`; the guide's
   arc: create → build (central evolver) → keep growing (accretion/maintain)
   → grant to RLM nodes (S19 + orientation card) → read from `:code` nodes
   (hybrid-search scoping) → compose multiple graphs (multi-grant +
   alignment auto-widening) → where the self-improving loop fits (link only)
   → operational honesty (budgets, per-source statuses, partial reconcile,
   idempotent re-landing).
2. Examples: real, runnable, self-contained forms a reader can paste into a
   REPL built from `projects/orc` deps — small inline sources (a 5-row HR
   CSV as a string, a few user-memory facts), never external files the repo
   doesn't ship. Use the preferred default model
   (gemini-3-flash-preview) in LLM-touching examples.
3. Mermaid: link EVOLUTIONARY-PIPELINE.md's charts; at most one NEW overview
   chart ("four graphs, one workflow") in the README classDef style.
4. Discipline: date-free; story-ordered; NO slice codenames (S19/S20/EB11/
   MS-4 appear only as parenthetical code-comment cross-refs if at all —
   never as load-bearing labels); retrieval-facing text self-contained.
5. Honesty rails: the accretion runner is a development harness today — say
   so plainly and show the pattern; do NOT document a component API that
   does not exist. The isolation invariant is quoted from the code's
   contract, then DEMONSTRATED (an example where the model passes a wrong
   `:ontology-id` and the grant wins).

## TDD-equivalent cycle (docs)

1. RED: outline review against the skeleton with the orchestrator (cheap
   course-correction point).
2. Per section: write → RUN the example live (quiet machine) → paste REAL
   output into the doc where output is shown → GREEN.
3. Adversarial pass: a fresh agent follows the guide cold from an empty
   REPL; any step that doesn't work as printed is a failure to root-cause
   (the example, the doc, or a real bug — find out which; a real bug gets
   filed, never papered over in the doc).

## Do NOT touch

- Existing docs (ED-1/ED-3/SS-5 own them) except adding the new guide to no
  more than ONE index until ED-3's surface pass.
- Any source code. Any running build. `/tmp`.
- The skeleton's grounding claims without re-verifying the cited lines.

## Live QA

- The full four-graph walkthrough executed end-to-end in one fresh REPL
  session: build the HR graph with a real central-evolver run, accrete a
  second source, grant it to a real `:repl-researcher` node, ask a question,
  watch the orientation card + graph-search ground the answer; then the
  multi-graph alignment example. Every claim in the doc witnessed, not
  asserted. Confirm no orphan JVMs after (`pgrep -f`).

## Handoff dependencies

- Title ratification (user) before landing; ED-3 indexes the guide; ED-4
  re-points its self-improving section after the split.
- `/inspect-orc` after — independently re-run at least sections 2, 4, and 6.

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
