# Pseo survey hang — ROOT CAUSE FOUND (caught live), fix landed

**Resolution: the "hang" was an O(store) event scan inside the tick-completion
delivery path.** `build-node-trace` (todo_processors.clj) read **every**
`:sheet/node-execution-completed` event in the tenant — no tag scope, no
cursor — Fressian-decoding all of them (including multi-MB extraction writes
from four converged sources) and only then filtering by timestamp in memory.
It runs at **every** `:sheet/tree-tick-completed` delivery, BEFORE
`deliver-execution-result` delivers the completion promise. On a fresh store:
trivial. On the 20 GB / 5-source accretion store: minutes-to-hours of pure
CPU per delivered tick — the waiting deref (runtime.clj:289 /
rlm_tree_executor.clj:676) burns its whole delegate ceiling first, and the
run reads as a hang. It also **compounds**: every retry appends more
completion events, making the next attempt strictly slower.

**Fix** (committed with a regression test, `node_trace_scope_test.clj`):
event ids are UUIDv7 (id order = time order) and `es/read` supports an
`:after` cursor — the completions read now passes
`:after = <this tick's tree-tick-started event id>`, so the store skips
earlier events without decoding them. Cost is O(events since this tick
started), i.e. O(run), not O(store). The cross-tick semantics (Phase-2 child
ticks carry their own tick-id) and the timestamp guard are preserved.

## How it was caught

Run 6 (2026-07-22) carried a harness delivery trace
(ENTER/DONE/THREW per tick around `deliver-execution-result`). The trace
showed `ENTER … root-status=:success` with **no DONE for minutes**; a jstack
of the live process showed the delivering thread RUNNABLE (58 s CPU / 152 s)
deep in `FressianReader.readObject` under
`build_node_trace(todo_processors.clj:2655)`. Root cause read directly off
the stack + source.

## What the store forensics had already established (2026-07-22 morning)

- On the "hung" overnight attempts the survey's Phase-2 child ticks
  **completed `:success` with full-contract profiles** ~20-40 s in (e.g. tick
  `88c34a46…` at 21:30:12); `tree-tick-completed` landed 1 s later. The loss
  was strictly post-completion.
- The survey session has NO ontology grant — classifier/orientation-card/
  ColBERT paths are unreachable from it; the "classifier-shaped calls" theory
  was wrong.
- litellm/HTTP theories were wrong: all calls returned; the transport was
  never the blocker. (The litellm unbounded-deref / SSE-read-in-go issues
  found along the way are real library hazards — tracked for upstream fixes,
  but NOT this bug.)

## Instrumented facts from the overnight dossier (kept for the record)

1. Ceilings always FULLY burned (600 s ×3, 1800 s ×5) — now explained: the
   delivery-path scan outlived every ceiling.
2. Network perfect during failures — consistent: not a network bug.
3. litellm openrouter non-streaming derefs an async promise unbounded
   (openrouter.clj:163-178) — real library hazard, unrelated to this bug.
4. Forcing the non-streaming path changed nothing — the run was already
   non-streaming (no delta subscriber → `predict-stream-v2` never active).
5. ~4 LLM calls, all returned in 2-4 s, then silence — the silence was the
   un-instrumented Fressian scan (the "zero CPU" census was a
   measurement artifact: the census grep filtered for session frames and
   missed the RUNNABLE decode thread).
6. Zero store writes during the window — consistent: the scan reads only.
7. 53-55 leaked ESTABLISHED connections across guard-era retries —
   secondary; worth a look when touching litellm.

## A second, rarer stall mode (run 9, 2026-07-22 17:07)

With the scan fix in and delivery landing in milliseconds, run 9 still burned
the derive-CQs ceiling with a DIFFERENT signature: the session's LLM calls
returned in seconds, a burst of THREE `node-execution-completed` events landed
within 30 ms (the known todo-processor double-fire), and then NO next-node
start and NO `tree-tick-completed` — the tick-advancement chain dropped. Run 8
passed the same stage on the same store: nondeterministic, unlike the scan.
Two candidates: (a) a silent processor-thread death (only the repl-researcher
future carries the Throwable guard; a projection OOM in
`handle-child-completion` dies invisibly), (b) the read-check-act multi-fire
race in the sequence-advance path under the completion burst.

**CONVICTED (run 10, live jstack mid-stall): candidate (a) — silent OOM
death under heap starvation.** The dump showed the reconcile worker thread
GONE (no thread anywhere in reconcile/DJL/embed work), main + one delegate
parked legitimately at runtime.clj:289, zero CPU — and the G1 evidence of a
heap death-spiral first: concurrent-mark threads at ~178 s CPU EACH (~900 s
total GC CPU in a 2,100 s JVM at -Xmx10g). The worker future
(`(future (try … (catch Exception …)))`) swallowed the OutOfMemoryError and
died; the tick never completed; the ceiling burned. Run 9's derive-CQs stall
is the same mode at a different stage; run 8 passed at 10g on luck. The
stage-varying, nondeterministic signature is memory pressure, not a race
(the race remains unproven either way).

Mitigations now in the runner: `-XX:+ExitOnOutOfMemoryError` (an OOM kills
the JVM loudly instead of silently eating one future), `-Xlog:gc` for
death-spiral evidence, heap sized to the machine's real availability.
Component follow-up: every fire-and-forget processor future should catch
Throwable and fail the node honestly — the repl-researcher guard
generalized.

## Remaining follow-ups

- The repl-researcher session runs in a fire-and-forget
  `(future (try … (catch Exception …)))` (todo_processors.clj ~1269): an
  `Error` still dies silently (no fail-node event). The run-6 harness guard
  (catch Throwable → honest :failure + /tmp/rlm-session-throwable.log)
  papered this for the accretion runs; a component-level fix is a small
  follow-up slice.
- Delivery observability: `deliver-execution-result` has no timing signal;
  the ENTER/DONE harness trace earned its keep — consider a permanent
  debug-level timing log.
- litellm upstream: bounded deref + honored timeouts; SSE `.readLine` out of
  the `go` block; `predict-stream-v2` go-loop try/catch (always `:error` +
  `close!`); timeout on the executor's `<!!` (executor.clj:1143).
- The delta-scoped verifier/dedup line (docs/build-timeline/issues/delta-dedup/)
  remains the structural answer for whole-graph passes; this fix removes the
  delivery-path instance of the same disease (O(graph/store) work on the hot
  path of a single change).
