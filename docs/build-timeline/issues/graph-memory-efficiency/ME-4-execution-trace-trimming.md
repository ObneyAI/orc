# ME-4 — Trim the orc-service execution-trace byte bloat (~2.3 GB)

**Type:** HITL (a design decision + a git-dep boundary) · **Blocked by:** None (independent track).
Do ME-1..3 first (bigger, cleaner, in-component); revisit ME-4 only if the build still needs more headroom.

## What to build (investigate first — this is the hard one)

By BYTES the store is dominated by orc-service ENGINE events, not the graph:
- `:sheet/execution-traced` — 0.86 GB in 45 events (~19 MB each — RLM/discovery FULL TRAJECTORY dumps).
- `:sheet/node-execution-completed` — 0.32 GB / 315 events (~1 MB each — full node OUTPUT dumps).
- `:sheet/execution-value-written` — 0.32 GB; `:sheet/tree-tick-completed` — 0.23 GB.

These come from `ai.obney.orc.orc-service` (a git dep — the event-sourced behavior-tree engine persists
every node's I/O + trajectory). The ontology build runs MANY trees (survey/model/extract/dedup), each
emitting big dumps.

DESIGN QUESTIONS (bring options + a recommendation to the human — HITL):
1. Is there an existing orc-service config/seam to gate trace/verbosity or cap persisted I/O size (a
   build-mode that does NOT persist full trajectories / truncates large node outputs)? Search the engine
   for a trace flag, a max-payload, a `:record-trace?`/`:tracing` knob, or a streaming/ephemeral option
   (cf. `docs/STREAMING.md` — live streaming without the durable model).
2. If none exists, is the right fix (a) a config threaded from the ontology build's ctx, (b) a small
   orc-service change (which — remember — is a VENDORED git dep; changes need upstreaming, do not fork
   silently), or (c) an ontology-side post-build compaction that prunes trace events after the graph lands?
3. What MUST be preserved? Confirm nothing in the ontology build reads these trace events for a decision
   (they appear to be observability-only — VERIFY, like ME-2). The RLM drill-down primitives
   (`tree-detail`/`tree-trajectory`/`tree-failures`) read traces — check whether a build path depends on them.

Deliver: a written options memo + a recommended slice (or a decision to defer). Only implement after the
human picks the approach — hence HITL.

## Acceptance criteria

- [ ] A verified inventory of what emits each trace event type + its byte cost, and whether ANY ontology
      build-path reads it (observability-only vs load-bearing — no assumptions).
- [ ] Options memo (config seam vs git-dep change vs post-build compaction), each with the byte win, the
      blast radius, and the "what breaks" (RLM drill-down, live-verify, judges on `node-execution-completed`).
- [ ] A human decision recorded before any code lands.

## Disciplines (verbatim — a subagent MUST NOT skip)

- **Never assume. Chase to ROOT CAUSE.** Rule out the harness. **Verify nothing load-bearing reads the trace
  events before proposing to trim** (the RLM drill-down primitives + the judge runtime fire on
  `node-execution-completed` — check them).
- **Don't edit the vendored orc-service git dep silently** — surface any needed engine change for upstreaming.
- **TDD for any real logic**; behavior through public interfaces.
- **Durable tests AND live QA** — a bounded build's per-type byte counts before/after.
- **Report faithfully** — this is HITL: present options + recommendation, do not unilaterally implement.
- Commit-LOCAL only, never push. Poly gate. JVM hygiene. Key = env var. This issue file is local-only.
