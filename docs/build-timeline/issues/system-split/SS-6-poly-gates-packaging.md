# SS-6 — Poly gates + packaging project + workspace.edn family

> **Blocked by:** SS-5. **Blocks:** nothing (initiative terminus).
> Carries one open user decision (ship the packaging project or defer).

## Goal (tracer bullet)

The workspace is fully green under the real gates, and the split is
consumable: `clj -M:poly test :all-bricks` passes, the ontology brick passes
ALONE (no self-improving on its classpath), and — if the user opts in — a
`projects/orc-self-improving` packaging project exists in the deps-only
family with the workspace.edn test exclusion.

## Read first

- `workspace.edn` (whole — every exclusion comment IS the requirements spec:
  the DJL single-classloader constraint, the second-classloader JDBC gap,
  the "ALL brick tests run under the orc umbrella" rule)
- `projects/orc/deps.edn` + one sibling packaging project
  (`projects/orc-ontology/deps.edn`) as the template
- `docs/PACKAGES.md` (the packaging story to extend)
- Memory lessons: `:dev:test` bypasses poly's brick-boundary gate (Error
  101) and runs a subset — the poly command is the ONLY accepted green.
- README design memo § Polylith mechanics + § Risks (risk 2 — this slice's
  live QA is the consumer-shaped boot)

## Exact change

1. `clj -M:poly test :all-bricks` green; fix any boundary violation at its
   ROOT (an illegal `core.*` require that slipped through SS-1..4), never by
   widening an interface reflexively — each new interface export needs a
   caller-justified reason recorded in the slice report.
2. USER-GATED: add `projects/orc-self-improving/deps.edn` (deps-only:
   self-improving + ontology + orc-service + colbert transitively as the
   template shows) and register it in `workspace.edn` `:projects` with
   `{:test {:include []}}` PLUS a comment in the established style
   explaining WHY (the deps-only family rule + the DJL/JDBC duplicate-run
   constraints — read the existing comments; match their specificity).
3. `projects/orc/deps.edn` keeps the new brick (added in SS-1) — verify the
   umbrella composes every test dependency (the r05b-wedge/e2e-style
   composition gaps documented in workspace.edn are the failure mode).
4. `docs/PACKAGES.md` + README packages table gain the new unit (or, if the
   user defers packaging, an explicit "bundled in projects/orc; standalone
   packaging deferred" note — no silent gap).

## TDD cycle list

1. RED (expected on first run): `clj -M:poly test :all-bricks` — treat every
   failure as a boundary-audit finding; fix root cause; re-run.
2. `clj -M:poly test brick:ontology` and `brick:self-improving` individually
   green (the isolation proof).
3. If packaging ships: a smoke deps-resolution check of the new project's
   classpath composing (no test-running in the packaging project — the
   family rule).

## Do NOT touch

- Any brick source beyond root-cause boundary fixes (no feature work).
- The existing exclusion entries in workspace.edn.
- Event/command names.
- `/tmp`, running builds, live stores.

## Live QA

- Consumer-shaped boot: fresh JVM with ONLY the packaged deps
  (`projects/orc`, and the new project if shipped), eagerly require both
  interfaces, build ctx, run: one substrate write+query, one
  living-description round-trip, one `:auto-classify? true` execution, one
  small discovery run. This is the risk-2 guard — the registry snapshot must
  contain everything WITHOUT the dev alias's accidental classpath.
- Confirm no orphan JVMs afterward (`pgrep -f`, per the JVM-hygiene lesson).

## Handoff dependencies

- Blocked by: SS-5. Ends Initiative A; unblocks ED-4's final link targets.
- `/inspect-orc` after — independently re-run BOTH poly commands and the
  consumer-shaped boot; do not accept the slice's transcript as proof.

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
