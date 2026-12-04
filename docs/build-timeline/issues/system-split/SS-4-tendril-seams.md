# SS-4 — Tendrils behind injection seams

> **Blocked by:** SS-3. **Blocks:** SS-5.

## Goal (tracer bullet)

Convert the remaining evolutionary→self-improving couplings into
injected-capability seams so the evolutionary pipeline runs with the
self-improving component ABSENT from the classpath, and runs ENRICHED when
it is present — mirroring how `:rlm {:auto-classify? true}` is already
opt-in and how `evaluation/judge_runtime.clj:36-47` already degrades
gracefully when ontology is absent.

## Read first

- README design memo § Seam decisions (all six)
- `ontology/core/rlm_discovery.clj` — the `:auto-classify?` contract
  (:28-34, :411-416), the classify-behaviors instruction text (:110-118),
  the `seeds/ontology-discovery-patterns` call (:681) and its require (:54)
- `ontology/core/discovery_tree.clj:946-1017` — the ALREADY-DESIGNED
  discovery-behavior source seam ("depends on NO classify/mint symbol …
  proof the boundary is clean"). This slice implements THAT design; do not
  invent a parallel one.
- `evaluation/core/judge_runtime.clj:36-47` — the graceful-absence posture
  to replicate
- SS-3's step-6 report (how the temporary coupling was resolved)
- `orc-service/core/rlm_sandbox.clj:765-835` (ontology-tool bindings +
  mint-behavior! — these are GRANT-gated already; audit, likely no change)

## Exact change

1. **rlm_discovery pattern source**: replace the hard `seeds` require + the
   `:681` call with an injected `discovery-pattern-source` capability —
   a plain fn passed in config (or resolved once at session build), default
   impl = the self-improving interface's `ontology-discovery-patterns` WHEN
   the component is on the classpath (lazy `requiring-resolve`, loud one-line
   notice when absent), fake in tests. Remove any temporary
   `ontology → self-improving` dep introduced by SS-3 step 6.
2. **rlm_discovery `:auto-classify?`**: keep the flag + default; route the
   classifier calls through the same capability pattern (resolve the
   self-improving interface at session build; absent → the session runs
   without pattern injection, with an explicit note in the returned
   `:patterns-offered`). The instruction text (:110-118) renders ONLY when
   the capability resolved — never instruct the model to call a tool that
   isn't bound.
3. **discovery_tree seam**: flip the discovery-behavior source stub to accept
   the injected source per its own documented design (:1012-1017); default
   remains the static prompt when nothing is injected.
4. **Audit, no change expected**: rlm_sandbox tool bindings (grant-gated),
   runtime.clj event query (name-stable), sandbox_tools (updated in SS-3).
   Verify each with a read + a targeted test rather than assuming.
5. **Absence proof**: a test context (poly brick run of `ontology` alone
   already provides this) demonstrating `run-discovery!` and the central
   evolver complete without the self-improving brick; and the enriched path
   with it present.

## TDD cycle list

1. RED: rlm_discovery test with a FAKE pattern source injected — patterns
   surface in the session config. GREEN: capability seam.
2. RED: rlm_discovery test with NO source and self-improving absent —
   session builds, `:patterns-offered` explains the absence. GREEN.
3. RED: discovery_tree seam test per its documented 2-arg contract. GREEN.
4. REFACTOR: delete the temporary dep; `clj -M:poly test` — the ontology
   brick must now pass WITHOUT self-improving on its classpath (this is the
   slice's definition of done).

## Do NOT touch

- The `:auto-classify?` public contract (flag name, default, suppression) —
  consumers depend on it (RLM-GUIDE.md:244).
- Event/command names; the wedge in orc-service (done in SS-3).
- The evolutionary spine's behavior when patterns ARE available — byte-equal
  session instructions in the enriched path (guard with a test).
- `/tmp`, running builds, live stores.

## Live QA

- A REAL small discovery run (one tiny CSV source) in BOTH modes: with
  self-improving present (patterns offered, classify-behaviors callable) and
  with it absent from the classpath (clean run, honest notice). Compare
  `:patterns-offered` between the two.
- `clj -M:poly test` + `clj -M:poly test brick:ontology`.

## Handoff dependencies

- Blocked by: SS-3 (needs the moved surface + its step-6 report).
- Blocks: SS-5 (docs describe the seams), SS-6.
- `/inspect-orc` after the slice — try to BREAK the absence path: build a
  ctx without the brick and drive the full central evolver, not just
  rlm_discovery.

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
