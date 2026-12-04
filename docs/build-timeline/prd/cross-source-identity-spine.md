# Scope — GC-11: Cross-source identity via a deterministic linking-key spine

**Status:** scoped (3 foundational decisions locked via grill) · ready for `/to-issues`
**Parent:** the multi-container-graph-correctness line (GC-1…GC-10 landed). GC-10 cleared FRAGMENTATION (graph-health `:fragmented? false`); GC-11 closes the LAST MILE — the cross-source CHAIN that the semantic CQ-gate still can't answer.
**Framing principle (binding):** this is a GENERAL improvement to the evolutionary ontology system. NOTHING is hardcoded for the BRYC/CIP/SOC test. Every domain-specific value is DISCOVERED at runtime (from the survey), never baked.

## Problem (general)

The evolutionary builder discovers each source's entity model with an LLM. Two general failures block cross-source connection:

1. **Cross-source identity isn't anchored on the shared join.** Two sources describing the same real-world link (e.g. a program classified by a code that another source maps to an occupation) must connect THROUGH the shared code. But each source keys its entities by its OWN local identifier, and GC-6's "use the shared/linking key" is a soft preference the per-source model doesn't reliably honor.
2. **LLM modeling non-determinism is the real adversary.** The SAME source is modeled differently run-to-run — the cross-source link's *carrier* appears as a `field` entity one run, a reified `programoccupationmap` the next, bare edges another. Any mechanism that depends on the LLM's structural choices (or a fixed-shape downstream check) is brittle. The build's semantic CQ-gate genuinely `:failed-cq` because the graph truly can't answer the cross-source question.

## Locked decisions (from the grill)

- **D1 — identity signal:** resolve "same real entity across sources" by the shared LINKING-KEY VALUE (an EXACT join the survey already discovers as `:linking-keys`), with label/embedding (the existing `entity_resolver`) as a BACKUP only when no shared value is present.
- **D2 — mechanism:** a deterministic LINKING-KEY CODE-NODE SPINE — robust to LLM structural variance because it keys on identity VALUES, not the carrier's shape.
- **D3 — acceptance:** the semantic CQ-gate (`evaluate-cqs!`) is THE gate; the BRYC-shaped `connectivity-proof` demotes to a spine-aware DEBUG/observability aid, never the gate.

## The design — the linking-key spine

A new DETERMINISTIC post-extraction step (NO LLM; mirrors the MC-6 cross-container + GC-10 hierarchy deterministic-relating pattern), composing alongside them:

1. **Discover the join keys (reuse).** The survey already emits `:linking-keys` ("code/key field names that likely link to other sources") per source; the synthesis already aggregates profiles. Aggregate the discovered linking-keys across sources — NO baked key names.
2. **Recover the values (reuse GC-1).** For each landed concept, recover each linking-key's VALUE from its `:attributes` using GC-1's `recover-via-value` / `normalize-value` (the MC-6 case/type-tolerant helpers) — NOT by parsing URIs.
3. **Mint canonical CODE NODES (deterministic).** For each distinct (linking-key, normalized-value), mint ONE canonical code-node with a stable URI derived from the linking-key NAME + value (domain-agnostic — the name comes from the survey), typed as a generic identifier/code concept. Idempotent (same value → same node across sources).
4. **Attach by value (deterministic).** Every concept carrying that value attaches to the code-node via a domain-agnostic predicate (e.g. `identified-by` / `classified-as`). Bounded + honest-truncation like GC-2 (no O(n²) explosion; report any cap).
5. **The join is now robust:** a program (carries CIP) → cip-code-node ← a crosswalk concept (carries CIP + SOC, whatever type the LLM gave it) → soc-code-node ← an occupation (carries SOC). The cross-source chain traverses the spine REGARDLESS of how the LLM structured the carriers run-to-run.

**Dependency (must be in scope):** the spine can only attach a concept if it CARRIES the linking-key value in `:attributes`. So the AUTHOR/extraction must capture the survey's discovered linking-key VALUES in every concept's attributes (even when the linking key isn't that entity's own keying field). This is a model/AUTHOR-prompt + extraction requirement. Where a source genuinely lacks a linking-key value, that concept honestly doesn't attach (no fabrication) — and D1's label/embedding backup (`entity_resolver`) is the secondary path.

## Acceptance (general, defensible)

The graph is "connected enough" iff the semantic CQ-gate (`evaluate-cqs!` — retrieval + LLM-judge over the discovered competency questions) PASSES on the spine-connected graph. The CQ-gate's retrieval (`hybrid-search` graph traversal) must traverse the spine's attach edges (reuse `graph.clj`'s relationship traversal — the same path that already handles `skos:broader/narrower`). The `connectivity-proof` is refactored to be spine-aware but is ONLY a debug/observability aid surfaced in the capture, NEVER the gate. No domain shape in the acceptance.

## Reuse, not rewrite (grounding)

- Survey `:linking-keys` (already discovered) · the synthesis all-profiles aggregation · GC-1 `recover-via-value`/`normalize-value` (value recovery) · the MC-6/GC-2/GC-10 bounded deterministic-relating pattern + STEP-4.5 landing seam · `graph.clj` relationship traversal (the CQ-gate's retrieval) · `evaluate-cqs!` (the gate) · `entity_resolver` (the label/embedding backup) · the relationship-draft → `create-relationship` command path (events-first; assert via projection).

## Proposed slices (tracer bullets — for `/to-issues`)

- **GC-11a — carry the linking-key values:** the AUTHOR/extraction captures the survey-discovered linking-key VALUES into every concept's `:attributes` (so the spine can recover them). Behavior-preserving; domain-agnostic. (Likely the gating prerequisite.)
- **GC-11b — the spine (deterministic):** the linking-key code-node + attach step (mint code nodes per discovered (key,value), attach concepts by recovered value), bounded + honest, landed as a deterministic post-extraction step. Unit-tested on synthetic linking-keys (no domain).
- **GC-11c — traversal + acceptance:** the CQ-gate retrieval traverses the spine; `connectivity-proof` demoted to a spine-aware debug aid. The reduced-cap real build's CQ-gate PASSES (the program→occupation question is answered) — the acceptance.
- **GC-11d (backup, optional) — label/embedding resolution:** wire `entity_resolver` as the D1 backup for concepts lacking a linking-key value.

## Out of scope / honest risks

- **LLM determinism is NOT "solved"** — by design. The spine + the semantic CQ-gate ABSORB the structural variance; we do not try to make the LLM deterministic.
- **The full default-cap build still OOMs** (working-set; GC-9's reduced caps are the bounded path for the proof). A maximal-coverage artifact is a separate scale follow-up.
- **No baked CIP/SOC anywhere** — if the survey fails to discover a true linking key for a source, the spine can't connect that source (honest gap, surfaced), and the fix is the survey/extraction, not a hardcoded key.
