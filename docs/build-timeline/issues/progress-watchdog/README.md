# PW-1 — Progress watchdog for delegate work (stall detection, not clocks)

## Context
The delegate seam bounds every LLM subbehavior with a WALL-CLOCK ceiling
(600s/1800s deref timeouts). The lived pathology: a ceiling fires while
honest work is still advancing → the tick is cancelled → the retry re-pays
everything → total cost EXCEEDS just waiting. This slice applies the ratified
principle (the landing-gate decision, generalized): **work is bounded by lack
of PROGRESS, never by a clock while progress continues.** A survey that is
slowly-but-steadily making LLM calls finishes; a survey with NO activity for
a stall window aborts honestly.

The glossary term is already defined (CONTEXT.md → Progress watchdog):
"abort only when progress stops, never because a clock ran out while progress
continued."

## Evidence this matters
- The overnight accretion series burned eight consecutive full survey
  ceilings — several on genuinely slow-but-working providers.
- The current proof run hit ONE intermittent survey timeout (crosswalk,
  full 1800s ceiling) that passed on retry — 30 min lost to either a slow
  provider or an unconvicted intermittent hang. A progress watchdog handles
  BOTH: slow-but-alive finishes; a genuine stall aborts early (and faster
  than the ceiling would have).

## The design question to settle first (small design pass before building)
What is the PROGRESS SIGNAL for a delegate? Candidates, in preference order:
1. **Child-tick event flow** — the delegate's child tick emits events
   (node-execution-started/completed, LLM usage) continuously while working.
   The waiter can observe "events for this tick lineage since t" via the
   store (cheap with the id-order cursor pattern) or via a pubsub tap.
2. LLM-call activity (provider requests in flight) — narrower; misses
   non-LLM work (embedding batches, code nodes).
Sub-questions: the stall window default (e.g. 5-10 min of zero events); how
the abort surfaces (the existing deref-timeout path — cancel + honest
:timeout — reused, only the TRIGGER changes); whether the wall-clock ceiling
remains as an outer catastrophic bound (recommended: yes, but generous —
e.g. 2-3× today's — since the watchdog now does the real work).

## The exact change (after the design pass)
- `delegate-subbehavior!`'s deref loop: replace the single
  `(deref p timeout-ms)` with a poll loop — deref with a short interval;
  on each interval, check the progress signal; abort (cancel + honest
  `:timeout`, exactly today's path) only when the stall window elapses with
  zero progress; the generous outer ceiling stays as the catastrophic bound.
- Config: stall-window + outer-ceiling as named, documented defs (runner-
  overridable like the existing delegate knobs). NO new per-step timeout
  vocabulary — this REPLACES ceiling-tuning, not adds to it.

## Acceptance
1. A slow-but-advancing delegate (fault-injected: emits an event every N sec,
   completes after > old-ceiling) FINISHES — no abort.
2. A stalled delegate (zero events after its first call) aborts at the stall
   window — EARLIER than the old ceiling — with the honest cancel/:timeout.
3. The abort path is byte-identical to today's timeout handling downstream
   (source-report, manifest non-advance, retry).
4. Live QA: a real accretion source run with the watchdog active.

## Sequencing
Deferred from the fix wave's hygiene slice (the Throwable guard shipped; this
half needs its own design). CANDIDATE FOR PRE-PROOF BUILD: it directly
de-risks the proof's one open failure mode (the intermittent survey timeout).
Decision owner: the user.

## Disciplines (verbatim — apply all)
- Never assume. Chase every bug to its ROOT CAUSE. No band-aids, no
  "probably," no jumping to conclusions. Reproduce → minimize → fix the
  actual cause. Rule out the harness itself.
- TDD for real logic: red → green → refactor, one test at a time. Vertical
  tracer-bullet slices. Test behavior through public interfaces.
- Injected-capability seam pattern: keep logic pure; inject effects (the
  clock, the progress signal) as capabilities that default to the real impl
  and are faked in tests.
- Durable tests AND live QA: a passing unit test is necessary, not
  sufficient — drive the real thing before declaring done.
- Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY
  verify it (run /inspect-orc). Never trust a subagent's "done / all green."
- Report faithfully — including your own mis-steps and anything unverified.
