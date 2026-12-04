# MC-5 · /handoff — Extract subbehavior → multi-container

Fresh-context brief. Issue: `docs/build-timeline/issues/multi-container-ingestion/MC-5-extract-multi-container.md` (disciplines binding). **Blocked by MC-4 (`804c4add`) — DONE + committed.** This is a **/prototype-first** slice — the loop SHAPE is the hard, non-obvious decision.

## The goal
Re-orchestrate the Extract subbehavior (`ontology-extract/extract@v1`) from
single-container to MULTI-container — the heart of the sprint, the actual
multi-table / multi-sheet TRAVERSAL. Instead of one SAMPLE→AUTHOR→APPLY pass on
one container, it enumerates the source's containers (`list-containers`) and runs
a per-container pass, accumulating `:concept-drafts` / `:relationship-drafts` /
`:extraction-report` across them. Keep the subbehavior's IDENTITY: the
`ontology-extract/extract@v1` name, the `:reads [:model-spec :source]` /
`:writes [:concept-drafts :relationship-drafts :extraction-report]` C1 contract,
`:reasoning`-first AUTHOR (#13), and the `with-resilience` wrapper.

## Why this is prototype-first (the design tension)
The current body (extract_subbehavior.clj ~399-433) is SAMPLE(`:code`) →
`with-resilience`(AUTHOR `:llm` → APPLY `:code`). The AUTHOR is a per-container
`:llm` node — each table/sheet has different columns → a different transform. So
the loop MUST include the `:llm` AUTHOR per container. The candidate shapes each
have a real catch — the prototype picks one and proves it:
- **`:map-each` over containers** — BUT ORC-PRINCIPLES §14 / inspect-orc #12: a
  `:map-each` leaf MUST be a PRIMITIVE (`:llm`/`:code` with explicit `:writes`),
  NOT a composite (`:sequence`/`with-resilience` author→apply). A composite
  map-each leaf RACES under `:parallel` (per-item results misattributed) and
  BLEEDS stale keys sequentially. If you go map-each, the leaf must be a single
  primitive and you must run a LIVE multi-iteration probe inducing a real
  per-item failure to prove no scramble / no bleed / failed item surfaced.
- **`:delegate` per container** — delegate the single-container author→apply
  sub-sheet once per container (clean isolation, the ORC composition pattern),
  a `:code` orchestrator accumulating the drafts. Heavier (N child ticks) but
  no race/bleed.
- **`:code`-orchestrated loop calling the MC-4 consumers** — a `:code` node that
  `list-containers` → per container grounds via `mechanical-sample-rows` + applies
  via `apply-extraction-transform!`; but the AUTHOR `:llm` can't run inside a
  `:code` node, so the transform authoring must be solved (e.g. delegate just the
  AUTHOR per container, or author once per container via a sub-tick).

**Prototype deliverable:** a runnable sketch of the chosen loop shape proving
per-container drafts accumulate correctly, with-resilience still gates per
container, and (if map-each) the §14 live failure-probe passes. Capture the
decided shape; inline it into the issue.

## The real API you build on (verified)
- `source_tools.clj` `container-contract` (descriptor) → `{:list-containers (0-arg → [{:name …}]) :sample-rows (container,opts) :stream-all (container,opts) :relations}` — uniform across formats (MC-1–MC-4).
- MC-4 `mechanical-sample-rows` (discovery_tree.clj) grounds ANY container (keyed rows); `apply-extraction-transform!` (rlm_discovery.clj) streams ANY container (MC-0 guards intact); `default-container` helper.
- extract_subbehavior.clj: `extract-subbehavior-def` (the 3-node body + `with-resilience`), `sample-rows-code`, `apply-transform-code`, the `:reads`/`:writes` contract.

## Read first
- `components/ontology/.../core/extract_subbehavior.clj` — the WHOLE def (the body you re-orchestrate).
- `docs/ORC-PRINCIPLES.md` §14 (the map-each-primitive rule) + §2/§3 (delegate composition).
- `components/ontology/.../core/discovery_tree.clj` (`mechanical-sample-rows`, `list-containers` use) + `rlm_discovery.clj` (`apply-extraction-transform!`).

## Acceptance criteria
- [ ] IPEDS (multi-table) extracts from MORE THAN ONE table — concept drafts carry real URIs from multiple containers (not just the largest).
- [ ] O*NET (multi-sheet directory) extracts from multiple sheets — real keyed-row drafts, not 0.
- [ ] csv/sql single-container sources still extract correctly (no regression) — single-container is just `list-containers` of size 1.
- [ ] `:extraction-report` honestly aggregates per-container coverage (containers seen / streamed / rows); a 0-draft container surfaces — no false-green.
- [ ] `with-resilience` still gates per container; a container that genuinely yields nothing routes to troubleshoot, not a poisoned empty success.
- [ ] If `:map-each` is used: the §14 LIVE multi-iteration failure-probe passes (no scramble / no bleed / failed item surfaced).
- [ ] Verified through the subbehavior's `:reads`/`:writes` contract via `:delegate` on REAL sources (no mocks).

## Do NOT
- Do NOT touch the central evolver loop (that's where Extract is called — MC-5 is the Extract sheet only).
- Do NOT bake source paths into the sheet (one sheet serves every source).
- Do NOT use a composite `:map-each` leaf (§14). Do NOT drop `with-resilience` or the C1 contract.
- Do NOT put any domain term in a NEW docstring (the MC-3 lesson). Do NOT commit/push.

## Live-QA the orchestrator will re-run
The Extract sheet over real IPEDS yields drafts from ≥2 tables; over the O*NET directory yields drafts from ≥2 sheets; csv/sql unchanged; the §14 probe (if map-each); `brick:ontology` + `brick:orc-service` no NEW failures (modulo pre-existing s20); 0 orphan JVMs.

## Dependency rule
MC-5 produces the multi-container Extract. MC-6 (within-source relating via `relations`) is crafted AFTER MC-5 lands + is inspected.

## Core Disciplines (binding — verbatim, no exceptions)
1. NEVER assume; never explain an LLM result as "variance/transient/flaky" — root-cause first.
2. Verify QUALITY not just completion — "how could this pass while still being wrong?"
3. Deeply debug to root cause with explicit instrumentation.
4. Synthetic / "it ran" is the FLOOR; live REAL source files mandatory; no false green (one-container-of-many, 0 drafts, scrambled map-each = FAIL).
5. Never bypass a bug with a silent fallback; fix the root cause.
6. TDD: tests FIRST; behavior through public interfaces (the subbehavior via :reads/:writes).
7. Grain/ORC: commands→events→projections; assert via projections; no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, not rewrite — reuse the 3 node fns + the MC-4 consumers + with-resilience; only the iteration changes.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH contracts AND reasoning quality.
11. Real key = shell env var ONLY; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — no domain terms in NEW docstrings; format-specifics stay in the specialists.
13. Every `:llm` node writes `:reasoning` FIRST; node-scoped in concurrent contexts (CRITICAL if you go `:map-each`/`:parallel` — per-container reasoning must not trample).

## Report back
The prototype's decided loop shape (+ the §14 probe result if map-each); the re-orchestration diff; each test path + red/green; live IPEDS multi-table + O*NET multi-sheet extraction (draft counts per container); poly results (flag pre-existing s20); 0 orphan JVMs; nothing committed; anything unverified.
