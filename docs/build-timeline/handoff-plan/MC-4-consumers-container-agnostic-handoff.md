# MC-4 · /handoff — Make the grounding + apply consumers container-agnostic

Fresh-context brief. Issue: `docs/build-timeline/issues/multi-container-ingestion/MC-4-consumers-container-agnostic.md` (disciplines binding). **Blocked by MC-1 (`80a6786d`) + MC-2 (`5afe441c`) + MC-3 (`a782924c`) — all DONE + committed.** Not a prototype slice.

## The goal
Route the two extract-pipeline consumers through the MC-1 container contract so
they work for ANY format and ANY container — closing the Excel grounding hole and
deleting the format-specific branches. After MC-4, CSV/SQL/Excel are ONE code path
at the consumer level (a single container per call; the multi-container LOOP is
MC-5).

## The real API you build on (verified during inspection)
- `source_tools.clj` `container-contract` (descriptor) → `{:format :list-containers :sample-rows :stream-all :relations}`. `:list-containers` is a 0-arg fn → `[{:name …}]` (excel containers carry `:name`+`:path`+`:sheet`; sql carry `:name`).
- **The gap MC-4 closes:** the per-row ops are bound to the RAW per-format tools with DIFFERENT signatures — excel `sample-rows` is `(path sheet n)` (path-per-call), sql `sample-rows` is `(table-selector opts)`. So the contract is NOT yet uniformly `(container, opts)`-callable. MC-1 explicitly deferred this to MC-4 ("MC-2/MC-4 will need the container's :path+:sheet to drive them").
- MC-2: excel `sample-rows`/`stream-all` now return KEYED maps. MC-3: sql `relations` + all-table `list-containers`.

## Read first
- `components/ontology/.../core/discovery_tree.clj` — `mechanical-sample-rows` (the DT4 grounding; currently picks the largest sql table, returns `[]` for excel — the `:else []`).
- `components/ontology/.../core/rlm_discovery.clj` — `apply-extraction-transform!` (V20 apply; currently `{:descriptor :transform-source :selector :max-windows}` → streams ONE container via `stream-all`). **Preserve the committed MC-0 fixes inside it: selector validate-vs-tables, `:max-windows`, the `dual-key` row normalization.**
- `components/orc-service/.../core/source_tools.clj` — `container-contract` + `contract->tool-symbol` + the per-format `:sample-rows`/`:stream-all` bindings (what you make uniformly container-callable).

## The change (two parts)
1. **Complete the uniform per-row surface** — make `container-contract`'s `:sample-rows`/`:stream-all` accept a CONTAINER (one of `:list-containers`' entries) + opts, and route to the per-format tool with the right addressing (excel: the container's `:path`+`:sheet`; sql: the container's `:name` as the table; csv: the single container). This lives in `source_tools.clj`, completing the contract MC-1 declared. Both return the UNIFORM keyed-map shape.
2. **Route the consumers through it** —
   - `mechanical-sample-rows`: ground ANY container via the contract's `:sample-rows` — for EVERY format including excel (delete the `:else []`). When no selector is given, pick a default container from `:list-containers` (the existing largest-table fallback for sql; a deterministic first/representative for excel/csv).
   - `apply-extraction-transform!`: stream the named container via the contract's `:stream-all`; resolve a directory/explicit-`:format`/`:type` descriptor through MC-1; KEEP the MC-0 selector-validation, `:max-windows`, dual-key. The selector resolves to a CONTAINER (excel: the sheet; sql: the table) via `:list-containers`.

## MC-4 / MC-5 boundary
MC-4 = ONE consumer call works for ANY format/container via the contract (still
single-container per call). MC-5 = the Extract subbehavior ITERATES containers
(`list-containers` → per-container pass). Do NOT add the multi-container loop here.

## TDD cycle (tests FIRST; REAL fixtures, skip-if-absent)
1. `mechanical-sample-rows` returns non-empty KEYED rows for csv AND sql AND excel single-file (real crosswalk.csv, IPEDS table, O*NET sheet). RED for excel on current code (`[]`).
2. `apply-extraction-transform!` streams + applies a transform for csv/sql/excel and an excel DIRECTORY descriptor with NO "no source tools" / SQLITE error and the MC-0 guards intact.
3. The contract's `:sample-rows`/`:stream-all` are uniformly `(container, opts)`-callable across all three formats (the gap this slice closes).
4. No format-conditional `:else []` / extension-only logic remains in the consumers (Discipline #12 — format-specifics are entirely in the specialists).
5. Regression: existing csv/sql apply behavior unchanged; the MC-0 selector/max-windows/dual-key regression tests still green.

## Do NOT
- Do NOT add the multi-container loop (MC-5) or touch the Extract subbehavior def.
- Do NOT change the specialists' row/relations shapes (MC-2/MC-3, done) or `source_tools.clj` resolution (MC-1, done) beyond completing the uniform per-row routing.
- Do NOT drop any MC-0 fix from `apply-extraction-transform!`.
- Do NOT fork — re-orchestrate the existing consumers (P8). Do NOT commit/push.

## Live-QA the orchestrator will re-run
`mechanical-sample-rows` + `apply-extraction-transform!` over real O*NET (excel dir) yield keyed rows / stream without error; csv/sql unchanged; the MC-0 regression tests green; `brick:orc-service` (modulo pre-existing s20) + `brick:ontology` no NEW failures (watch for any domain-leak in NEW docstrings — Discipline #12, the lesson from MC-3); 0 orphan JVMs.

## Dependency rule
MC-4 produces the container-agnostic consumers MC-5 iterates over. MC-5's handoff is crafted AFTER MC-4 lands + is inspected, from MC-4's real consumer API.

## Core Disciplines (binding — verbatim, no exceptions)
1. NEVER assume; never explain an LLM result as "variance/transient/flaky" — root-cause first.
2. Verify QUALITY not just completion — "how could this pass while still being wrong?"
3. Deeply debug to root cause with explicit instrumentation.
4. Synthetic / "it ran" is the FLOOR; live REAL source files mandatory; no false green (excel still `[]`, or a positional row, = FAIL).
5. Never bypass a bug with a silent fallback; fix the root cause.
6. TDD: tests FIRST; behavior through public interfaces.
7. Grain/ORC: commands→events→projections; no bare appends; recursive-only RLM; no hardcoded phrase matching.
8. Re-orchestrate, not rewrite — reuse the contract + DT4 grounding + V20 apply; do NOT fork.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH contracts AND reasoning quality.
11. Real key = shell env var ONLY; never truncate model output; JVM hygiene (bounded runs, kill orphans, confirm 0 this-repo orphan JVMs after).
12. Domain/format-agnostic — format-specifics live in the per-medium specialist; NO domain terms in NEW docstrings either (the MC-3 inspection lesson: a docstring leak fails survey-prompt-is-domain-agnostic-test).
13. Every `:llm` node writes `:reasoning` FIRST (node-scoped in concurrent contexts).

## Report back
The uniform per-row surface + consumer-routing diffs; each test path + red/green; the MC-0 regression tests still green; live O*NET-directory grounding/streaming; poly results (flag pre-existing s20); 0 orphan JVMs; nothing committed; anything unverified.
