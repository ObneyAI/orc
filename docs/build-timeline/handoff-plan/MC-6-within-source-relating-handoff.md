# MC-6 · /handoff — Within-source relating via the relations contract

Fresh-context brief. Issue: `docs/build-timeline/issues/multi-container-ingestion/MC-6-within-source-relating.md` (disciplines binding). **Blocked by MC-5 (`fc30ab9a`) — DONE + committed.** Not a prototype slice.

## The goal
Use each source's `relations` (MC-3 contract: sql foreign-keys / the shared-key
heuristic) to emit **cross-container relationship-drafts** that JOIN entities
ACROSS containers within ONE source — the actual multi-table traversal's EDGES.
MC-5 produces concepts from N containers but **relationship-count = 0** (each
per-container transform only emits intra-row edges). MC-6 fills that in: it links,
e.g., an entity extracted from IPEDS `C2022_A` to the institution from `HD2022`
that shares its `UNITID`. These relationship-drafts flow through the existing
orchestrator output → EB5 reconcile lands them.

## The real API you build on (verified)
- `container-contract`'s `:relations` (descriptor → per-container `(relations container)` → `[{:from "table.col" :to "table.col" :via "col"}]`) — MC-3, domain-agnostic (declared FKs + shared-PK heuristic). On IPEDS: 0 FKs, but 50 `:via UNITID` edges for `HD2022`.
- MC-5 orchestrator `orchestrate-extract-containers` (extract_subbehavior.clj): enumerates containers, runs per-container SAMPLE→AUTHOR→APPLY, **union-accumulates** `:concept-drafts` / `:relationship-drafts`. This is where the relations-derived edges accumulate.
- `relationship-drafts-schema`: `[{:source-uri :target-uri :predicate}]`.
- EB5 reconcile (`delegate-reconcile!`, central_evolver.clj) lands `:relationship-drafts` (assert they LAND by reading the projection back — Discipline 7).

## The mechanism (deterministic — a `:code` step, no LLM)
After the per-container concept-drafts accumulate, for each source-level relation
`{:from "A.col" :to "B.col" :via "key"}`: match entities from container A against
entities from container B that share the same `key` VALUE, and emit a
`relationship-draft {:source-uri … :target-uri … :predicate <derived-from-the-relation>}`
per matched pair. Domain-agnostic — the `key` comes from `relations`, the values
from the entities themselves; NO hardcoded join keys (#12).

**The wrinkle to solve (real):** the match needs each entity's `key` VALUE. The
per-container concept-drafts carry `:attributes` (the row's column values) and a
`:uri` minted from the entity's id. So either (a) the entity carries the relation
key in `:attributes` (the AUTHOR is already prompted to carry the row's fields),
or (b) the value is recoverable from the URI. If two containers mint the SAME URI
for the same key (e.g. both `institution/<unitid>`), they already reconcile-MERGE
(no edge needed) — MC-6's edges are for entities of DIFFERENT types sharing a key
(e.g. `program/<…>` ↔ `institution/<unitid>`). Decide + document how you recover
the key value; surface honestly when a relation can't be materialized (no value
carried) rather than fabricating an edge.

## Read first
- `components/ontology/.../core/extract_subbehavior.clj` — `orchestrate-extract-containers` (where you add the relations→edges step) + the draft accumulation.
- `components/orc-service/.../core/source_tools_sql.clj` — `relations` (the MC-3 output shape) + `container-contract` `:relations`.
- `components/ontology/.../core/central_evolver.clj` — `delegate-reconcile!` (EB5; how relationship-drafts land).

## Acceptance criteria
- [ ] For a multi-table source (IPEDS), cross-container relationship-drafts are emitted from `relations` and LAND as graph edges (read back from the projection — Discipline 7). relationship-count > 0 (vs MC-5's 0).
- [ ] A multi-hop path WITHIN the source reads back (entities across ≥2 containers joined by a shared key) — proving the traversal, not isolated per-container concepts.
- [ ] Domain-agnostic: a synthetic 2-table source sharing an arbitrary column yields the cross-container edges via that column — no baked field names; no domain term in any NEW docstring (the MC-3 lesson).
- [ ] Honest negative: a relation with no carryable/matchable key value surfaces (logged in the report), NOT a fabricated edge (#4/#5).
- [ ] csv single-container unchanged (no relations → no cross-container edges; not an error).
- [ ] Verified via the subbehavior's `:reads`/`:writes` contract + reconcile, on REAL IPEDS (no mocks).

## Do NOT
- Do NOT touch the central evolver loop (reuse EB5 reconcile as-is).
- Do NOT hardcode CIP/SOC/UNITID — relations come from the source's own keys (#12).
- Do NOT use an `:llm` for the matching (it's deterministic set logic). Do NOT drop MC-5's per-container structure or the MC-0 guards.
- Do NOT commit/push.

## Live-QA the orchestrator will re-run
IPEDS extraction now emits within-source edges (relationship-count > 0) that land + read back; a within-source multi-hop path reads back; synthetic shared-column edges via an arbitrary key; csv unchanged; `brick:ontology` + `brick:orc-service` no NEW failures (modulo pre-existing s20); 0 orphan JVMs.

## Dependency rule
MC-6 completes within-source relating. MC-7 (the full BRYC-5 acceptance build) is the last slice; its handoff is crafted AFTER MC-6 lands + is inspected.

## Core Disciplines (binding — verbatim, no exceptions)
1. NEVER assume; never explain an LLM result as "variance/transient/flaky" — root-cause first.
2. Verify QUALITY not just completion — "how could this pass while still being wrong?"
3. Deeply debug to root cause with explicit instrumentation.
4. Synthetic / "it ran" is the FLOOR; live REAL source files mandatory; no false green (a fabricated edge, or 0 edges where the heuristic + carried keys should yield some, = FAIL).
5. Never bypass a bug with a silent fallback; fix the root cause.
6. TDD: tests FIRST; behavior through public interfaces (the subbehavior via :reads/:writes + reconcile read-back).
7. Grain/ORC: commands→events→projections; assert edges LANDED by reading the projection back (NOT a return value); no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, not rewrite — reuse the MC-3 relations + the MC-5 orchestrator + EB5 reconcile.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives (unmatchable relations).
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH the deterministic edge logic AND that the edges are MEANINGFUL (real same-key joins, not spurious).
11. Real key = shell env var ONLY; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — the relation keys come from the source; NO baked field names; NO domain term in NEW docstrings.
13. Every `:llm` node writes `:reasoning` FIRST (n/a if MC-6 adds no :llm node — the matching is :code).

## Report back
The relations→edges mechanism (+ how you recover the key value); the diff; each test path + red/green; live IPEDS within-source edges landed + a multi-hop read-back; the honest-negative case; poly results (flag pre-existing s20); 0 orphan JVMs; nothing committed; anything unverified.
