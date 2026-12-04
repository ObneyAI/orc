# ME-2 — Gate the write-only dedup ledgers (co-occurrence + distinct)

**Type:** AFK · **Blocked by:** None. (ME-3 is blocked by THIS — both touch the
`run-dedup-cascade` emit path; land ME-2 first, then craft ME-3's handoff from the real code.)

## What to build

`run-dedup-cascade` (commands.clj) emits, per candidate pair:
`:ontology/concept-pair-co-occurrence` (ALWAYS — 463,707) and `:ontology/dedup-distinct-recorded`
(per `:distinct` verdict — 260,118). VERIFIED: **nothing reads either** — no read-model, no query, no
decision consumes them (grep across `components/ontology/src`, excluding the command that emits + the
schema). They are aspirational incremental-dedup / provenance ledgers, unused today. Together ~723k
events of pure write-only bloat.

Gate them behind an OPT-IN flag (default OFF) so a normal build does not persist them; a caller that
later builds incremental dedup opts in. Prefer a command-arg / build-config flag threaded from
`dedup-stage` (e.g. `:persist-pair-ledger? false` default) — NOT a global. When off, `run-dedup-cascade`
emits ONLY the consumed events (equivalence on `:merge`, and — until ME-3 — the evidence events). The
verdict still rides `:command-result/data` for the caller's immediate use (unchanged).

CONFIRM FIRST (the discipline): re-verify no reader exists (repeat the grep + check the interface + the
reconcile/dedup consumers) before removing — if ANY consumer is found, STOP and surface it (do not gate a
read ledger).

## Acceptance criteria

- [ ] Unit: `run-dedup-cascade` with the flag OFF (default) emits NO `concept-pair-co-occurrence` and NO
      `dedup-distinct-recorded` events for `:distinct`/`:skip`/`:requires-review` verdicts; WITH the flag on,
      it emits them (behavior-preserving for an explicit opt-in).
- [ ] The `:merge` path still emits `equivalence-recorded` (byte-identical) regardless of the flag.
- [ ] The dedup VERDICT (`:command-result/data`) is unchanged in both modes — the dedup RESULT graph
      (equivalences → the merged concept set) is byte-identical.
- [ ] Live QA (my /inspect-orc): a bounded O*NET build shows `concept-pair-co-occurrence` = 0 and
      `dedup-distinct-recorded` = 0, while `equivalence-recorded` and the deduped concept count are unchanged
      vs a baseline run.
- [ ] Ontology brick gate green; `s12-dedup-cascade-test` + any dedup-stage test stay green.

## Handoff / prototype / tdd cadence

No prototype (removal of unread writes). /tdd: red (events emitted today) → green (gated off). Then I
/inspect-orc: re-run the reader grep myself, bounded live build, confirm equivalences + deduped set unchanged.

## Disciplines (verbatim — a subagent MUST NOT skip)

- **Never assume. Chase to ROOT CAUSE.** Rule out the harness. **Re-verify NO reader exists before gating —
  a gated read ledger would silently break a consumer.** If a reader is found, STOP + surface it.
- **TDD: red → green → refactor, one test at a time.** Behavior through PUBLIC interfaces (the emitted event
  set + the dedup verdict/result), not internals.
- **Durable tests AND live QA** — the bounded-build event counts are the QA.
- **Behavior-preserving is the bar** — equivalences + the deduped concept graph BYTE-IDENTICAL; only the
  unread ledgers stop being written.
- **No silent fallback / no hidden behavior change.** The flag is explicit + documented.
- **Report faithfully.** Commit-LOCAL only, never push. Poly gate + `:dev:test`. JVM hygiene. Key = env var.
  This issue file is local-only.
