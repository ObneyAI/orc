# Slice K2 — Cross-`:kind` block (entity ↔ observation)

**Type:** AFK · **Blocked by:** I · **Stories:** 2, 5

## What to build
An entity and an observation may NEVER be `owl:equivalentClass`-merged — a
category error, independent of any shared key. (100% of the pseo incident was an
institution entity merged to its outcome observations.) Add a structural
KEEP-guard in `run-cascade`, placed with the other structural guards BEFORE any
LLM tier: when the two concepts' kinds are incompatible (entity vs observation),
verdict `:distinct` with a KEEP reason. Keyed on each concept's `:kind`/type —
NO hardcoded type-name pairs. Also covers the same shape (Earnings-observation vs
Flows-observation as distinct measures if their kind/type differs).

## Acceptance criteria
- [ ] `run-cascade` on an entity vs an observation (any shared key) → `:distinct`
      KEEP, emitted BEFORE any LLM/mock tier.
- [ ] Two observations of the SAME kind are NOT blocked by this guard (K4 handles
      grain-tuple discrimination among them).
- [ ] Two entities of the same kind are NOT blocked by this guard.
- [ ] No hardcoded type-name list; the guard reads `:kind`/type off the concepts.
- [ ] `clj -M:poly test brick:ontology` green.

## TDD cycles (red → green)
1. RED: entity concept vs observation concept sharing a key → `:distinct` KEEP
   before the LLM tier (today: reaches T9 and merges). GREEN.
2. RED: two same-kind observations → NOT blocked here (falls through to later
   guards). GREEN.
3. RED: two same-kind entities that are genuine dups → still mergeable. GREEN.

## Handoff cadence (dependency rule)
Craft AFTER slice I lands + is inspected; if built after K1, read K1's real
verdict-surface signature. The live-QA reads slice I's `:deciding-tier` to confirm
the cross-kind guard (not the LLM tier) is what keeps these pairs distinct.

## Live QA (orchestrator)
On the pseo re-run, zero entity↔observation `equivalentClass` events; the
`:deciding-tier` on any such near-pair shows the cross-kind KEEP guard.

## Do NOT touch
K1's budget logic, K3's idempotency, K4's grain-tuple guards.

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
