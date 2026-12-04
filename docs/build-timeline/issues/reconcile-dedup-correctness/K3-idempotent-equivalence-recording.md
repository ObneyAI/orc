# Slice K3 — Idempotent equivalence recording

**Type:** AFK · **Blocked by:** I · **Stories:** 8, 9

## What to build
Recording an equivalence for a sorted (source, target, kind) that ALREADY has one
is a no-op, so a resumable-window re-entry does not re-emit the same edge. (The
pseo store held 138 distinct edges re-recorded ~1811× — that inflation IS the
apparent O(n²).) Cover BOTH emission sites: the `record-equivalence` command and
the reconcile near-match path that writes `:ontology/equivalence-recorded`. The
DISTINCT-equivalence set must be byte-for-byte unchanged vs today — only the
re-emission is removed.

## Acceptance criteria
- [ ] Recording the same sorted (source,target,kind) twice projects EXACTLY one
      `:ontology/equivalence-recorded` for it.
- [ ] A simulated window re-entry (re-run the same window) adds zero new
      equivalence events for pairs already recorded.
- [ ] The set of DISTINCT equivalences after a full reconcile equals today's set
      (no equivalence lost) — assert via the projection, not a return value.
- [ ] Both emission sites covered (command + reconcile near-match path).
- [ ] `clj -M:poly test brick:ontology` green; resolve-then-commit
      crash-consistency + chunk-invariance unaffected.

## TDD cycles (red → green)
1. RED: call record-equivalence twice for one sorted pair → one event (today:
   two). GREEN.
2. RED: re-run a committed window → zero new equivalence events. GREEN.
3. RED: full fixture reconcile → distinct-equivalence set identical to a
   pre-change baseline (no loss). GREEN.

## Handoff cadence (dependency rule)
Craft AFTER slice I lands + is inspected — the count reduction is VERIFIED by
slice I's `reconcile-window-committed` `:equivalence-count` (per-window counts stop
re-inflating). Read slice I's real event keys before writing the assertions.

## Live QA (orchestrator)
On the pseo re-run, total `equivalence-recorded` ≈ the DISTINCT count (no 1811×
inflation); per-window `:equivalence-count` no longer balloons on the tail
windows.

## Do NOT touch
Cascade decision logic (K1/K2/K4). Idempotency must NOT change WHICH pairs are
equivalent — only stop duplicate recording.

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
