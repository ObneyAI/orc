# Slice I — Root-traceable reconcile observability

**Type:** AFK · **Blocked by:** none (lands first) · **Stories:** 10–14, 21

## What to build
Make a slow-or-wrong reconcile explainable from the store ALONE, so every later
slice is measurable to its root:
- Every `:ontology/equivalence-recorded` event carries the **deciding tier**, the
  **`:kind`**, and the **evidence** that justified the decision (the fields/labels
  compared + why the KEEP-guards did/didn't fire).
- The `:ontology/reconcile-window-committed` event carries per-window
  **`:concept-count`** and **`:equivalence-count`** (today it carries only
  `:window-index`/`:window-count`).
- Phase **start/done** observability markers wrap embed, index, and container
  profiling/shape-classification.
All additive: new keys optional in the schema; existing consumers unaffected. All
readable through the real projection / decoded event bodies — never a byte-regex.

## /prototype first
Pin the equivalence-event `:evidence` shape in a small snippet before building
(what fields it carries: compared labels, URI grain-tuples, the guard-trace, the
tier, a score if any). Inspect it, then build to it.

## Acceptance criteria
- [ ] `/prototype` output pins the `:evidence` map shape; recorded in the handoff.
- [ ] `record-equivalence` writes `:deciding-tier` + `:kind` + `:evidence`; a
      reconcile over a fixture shows every equivalence event carries all three.
- [ ] `reconcile-window-committed` carries `:concept-count` + `:equivalence-count`;
      the numbers match the projection.
- [ ] embed / index / container-profiling emit paired start+done markers with a
      label + timestamp; a fixture run shows them in order.
- [ ] Asserted via decoded events / the `connectivity_acceptance` histogram
      pattern — NO byte-regex.
- [ ] Existing reconcile / resolve-then-commit / connectivity-acceptance tests
      stay green; `clj -M:poly test brick:ontology` green.

## TDD cycles (red → green, one at a time)
1. RED: fixture reconcile → assert each `equivalence-recorded` has non-nil
   `:deciding-tier` + `:kind` + `:evidence` (today: absent).
2. RED: assert `reconcile-window-committed` carries the two counts matching the
   projected concept/equivalence deltas for that window.
3. RED: assert embed/index/profiling start+done markers appear paired, labeled.
4. GREEN each; regression-guard the existing event consumers.

## Handoff cadence (dependency rule)
This is the first slice — its handoff is craftable now. Every LATER slice's
handoff must be written AFTER this lands + is `/inspect-orc`'d, from the REAL new
event keys/signatures this slice produces.

## Live QA (orchestrator)
Run a small real reconcile (or the pseo isolation build once K1+K2 exist) and
confirm the store answers "why did this merge / how big was each window" by
reading events — no replay needed.

## Do NOT touch
Cascade decision logic (K1/K2/K4), equivalence idempotency (K3), model-spec.
Only ADD instrumentation.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase every bug to ROOT CAUSE.** No band-aids, no "probably." Reproduce → minimize → fix the actual cause. Rule out the harness itself (a stale fixture, a stuck flag, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slice. Test behavior through PUBLIC interfaces so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure; inject effects (llm-fn, clock) as capabilities that default to the real impl and are faked in tests.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real pseo build + the reliable inspector (`development/src/graph_inspect.clj`). Turn what you verified into a durable test.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify — run `/inspect-orc`.** Re-run the proof yourself, re-read the code, try to break the claims, demand proof. Never trust a subagent's "done / all green."
- **Evidence must be root-traceable from the store alone** (deciding tier + `:kind` + evidence on events; markers carry counts). Never a byte-regex over Fressian blobs (the phantom-bug lesson) — read the real projection / decoded event bodies.
- **No hardcoded phrase lists / per-source rules / tuned-per-corpus constants.**
- **Gate via `clj -M:poly test`** (never `:dev:test` alone — false-green risk).
- **No model-spec mutation by the deterministic layer — gate + re-ask.**
- **Report faithfully** — including your own missteps and anything you couldn't verify.
- **Commit only when asked; keep docs/issues/handoffs LOCAL** (never staged).
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking the slice done.
