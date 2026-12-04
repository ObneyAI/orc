# Handoff — GC-11b: the deterministic linking-key code-node spine

**Issue:** [`../issues/multi-container-graph-correctness/GC-11b-linking-key-spine.md`](../issues/multi-container-graph-correctness/GC-11b-linking-key-spine.md)
**Type:** AFK · **Prototype:** no · **Blocked by:** GC-11a (✅ `9d35625e`) · **Blocks:** GC-11c
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

## What GC-11a produced (the real input shape — build on this)

Concepts now carry their discovered linking-key VALUES in `:attributes`, e.g.
`{:uri "occupation/25-1041" :attributes {:SOC_Code "25-1041" … :cipcode "01.1299"}}`
— the linking key (`cipcode`) is present even though it's NOT the keying field. The
spine recovers it with GC-1 `recover-via-value` (the MC-6 helper), exactly as GC-11a
intended. The discovered linking-key NAMES are on the `model-spec` (`:linking-keys`,
the new optional field) and aggregated from the survey.

## What to build — the spine (deterministic; mirrors MC-6 / GC-10 relating)

A new DETERMINISTIC post-extraction step (NO LLM), landed at the same STEP-4.x seam as
GC-10's `land-family-detail-hierarchy!` (after all sources reconcile, before build!):

1. **Aggregate the discovered linking-keys** across sources (from the model-specs /
   the synthesis — NO baked key names).
2. **Recover values** — for each landed concept, recover each linking-key's value from
   `:attributes` via `recover-via-value`/`normalize-value` (reuse — NOT URI parsing).
3. **Mint ONE canonical CODE NODE per distinct (linking-key, normalized-value)** — a
   generic identifier/code concept with a stable idempotent URI derived from the
   linking-key NAME + value (e.g. `<normalized-linking-key>/<normalized-value>` —
   domain-agnostic, the name is the survey's discovery). Same (key,value) across
   sources → the SAME node (the cross-source join). Land via the concept-create
   command path (events-first; assert via projection).
4. **Attach** every concept carrying that value to the code-node via a domain-agnostic
   predicate (e.g. `identified-by`), emitted as relationship-drafts landed via
   `create-relationship` (the normal path).
5. **Bounded + honest** (like GC-2): cap per-code attach fan-out; surface truncation —
   never a silent drop.

Result: `programConcept →(carries CIP)→ cip-node ←(carries CIP)← crosswalkConcept
→(carries SOC)→ soc-node ←(carries SOC)← occupationConcept` — robust to however the
LLM modeled the carriers run-to-run.

## TDD cycle list (tests FIRST, red→green)

1. **RED→GREEN — cross-source join (synthetic):** concepts from DIFFERENT sources whose `:attributes` carry the SAME linking-key value → ONE code-node minted + BOTH `identified-by` it. Different values → different nodes (no join). Synthetic linking-key names + values (NO CIP/SOC).
2. **RED→GREEN — idempotent:** the same (key,value) from N sources → the SAME single code-node URI.
3. **RED→GREEN — bounded + honest:** a many-concepts-per-value fixture → bounded attach edges + a truncation report.
4. **GREEN — honest absence:** a concept with no recoverable linking-key value → attaches to nothing (no fabricated node/edge).
5. **REAL read-back (Discipline 7):** a real bounded build (GC-9 reduced caps, `:ipeds :crosswalk :onet`, SQLite) → the code-nodes + `identified-by` edges LAND (read the projection); two real cross-source concepts sharing a value attach to ONE node. **CRITICAL real-data check (GC-11a's flagged prerequisite):** confirm IPEDS program concepts actually carry the shared code (CIP) so they attach to the crosswalk's CIP code-node — if a real source does NOT discover/carry the shared code, that's an HONEST GAP to surface (the fix is the survey/extraction, NOT a hardcoded key), not a fabricated edge.

Each test must go RED with the change reverted — prove it.

## Do NOT
- Do NOT run the full default-cap build (OOM). I run the reduced-cap real build during inspect; your live surface is fast unit tests + ONE bounded read-back (future + deref-timeout ≤ 8 min + System/exit/.halt; 0 this-repo orphans after — the orchestrator has killed many stuck builds).
- NO LLM in the spine; NO baked domain key/value; reuse `recover-via-value` + the GC-2/GC-10 bounded-relating + STEP-4.5 landing + `create-relationship`. Do NOT change GC-1..GC-11a logic or merge semantics. Do NOT commit/push.
- When grepping test/poly output do NOT head-and-conclude-0-failures.
- Run `clj -M:poly test brick:ontology` green (reconcile/extract/eb10 unregressed). Pre-existing orc-evaluation gepa/interface FileNotFoundException — ignore.

## Dependency rule
GC-11c (CQ-gate traversal + acceptance) consumes the spine's `identified-by` edges. I craft GC-11c's handoff from the REAL spine edges after this lands + is inspected.

## Core Disciplines (binding — verbatim, no reinterpretation, no exceptions)
1. NEVER make assumptions; NEVER explain an LLM-node result as "variance/transient/flaky" — root-cause every unexpected behavior before proceeding.
2. Verify QUALITY not just completion — ask "how could this pass while still being wrong?" and test that.
3. Deeply debug to root cause with explicit instrumentation when a symptom resists hypothesis cycles.
4. Synthetic / "it ran" is the FLOOR. Live REAL Grain + REAL LLM + REAL source files is mandatory; no false green (0 concepts / dangling / empty-URI drafts / one-container-of-many = FAIL).
5. Never bypass a bug with a silent fallback; fix the root cause.
6. TDD: vertical tracer bullets, tests FIRST (red→green→refactor); behavior through PUBLIC interfaces, not implementation details.
7. Grain/ORC: commands→schema-validated events; assert events LANDED by reading projections; no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, NOT rewrite — reuse V06 tools, DT4 grounding, V20 apply, EB5/EB6, with-resilience; do NOT fork a parallel Excel pipeline.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives, not masking.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH the contracts AND the LLM-reasoning quality.
11. Real key = shell env var ONLY, never committed; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — format-specifics live in the per-medium V06 specialist; pipeline stays generic.
13. Every `:llm` node writes `:reasoning` FIRST (node-scoped in concurrent contexts).
