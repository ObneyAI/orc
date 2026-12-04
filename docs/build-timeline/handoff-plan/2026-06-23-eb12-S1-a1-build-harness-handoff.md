# EB12 · S1 — A1 build harness on the `main` worktree (graph A1)

Fresh-context implementation brief. Produces **graph A1** = the OLD evolutionary
builder (ORC `main`) over the BRYC raw sources, the from-raw same-lineage
comparand for the head-to-head. Design locked in
`docs/build-timeline/live-verify/BRYC-COMPARISON-RUN-DESIGN.md` (decisions DG1–DG7).

## Where you work
**ALL work happens in the `main` worktree: `/Users/darylroberts/Desktop/Code/orc-main`**
(currently at `cefbb577`, synced to origin/main). This worktree has the OLD
builder; the primary checkout `/Users/darylroberts/Desktop/Code/orc` is a
different branch (the NEW builder) — DO NOT touch it. Run everything with
`clj -M:dev` **from inside orc-main**.

## Read first (in orc-main)
- `components/ontology/src/ai/obney/orc/ontology/interface/evolutionary.clj` — public API. Use `build-from-sources` (line 88). IGNORE the `get-*` query fns (281–350) — **dead code, they call non-existent read-models and will throw.**
- `components/ontology/src/ai/obney/orc/ontology/core/evolutionary_builder.clj` — `build-from-sources` (644), default-config (47), return-map shape (835), `get-ontology-ttl` (1007).
- `components/ontology/src/ai/obney/orc/ontology/core/entity_resolver.clj` — `resolve-within-batch` (253): exact-label + semantic-cosine resolution, the cross-source link mechanism.
- `components/ontology/src/ai/obney/orc/ontology/sheets/{csv_ontology.clj,sql_ontology.clj}` — per-format config keys (csv: `:entity-column`/`:entity-type`; sql: auto-introspects all tables, `:max-tables` 50 / `:max-instances` 10).
- `development/src/dev.clj` — `(dev/start!)` then `(dev/ctx)` → ctx with `:event-store` + `:tenant-id`.
- `development/src/self_learning_integration_test.clj:28` — `make-test-ctx` pattern to copy.

## The sources (DG-locked; all confirmed present)
| Source | Path | type |
|---|---|---|
| IPEDS 2022 | `~/Downloads/output.db` | `"sql"` |
| CIP↔SOC crosswalk | `~/Downloads/cip_soc_crosswalk.csv` | `"csv"` |
| O*NET v30.1 | `~/Downloads/db_30_1_excel/*.csv` (only **9** bundled `.csv`; the needed `.xlsx` tables must also be converted at full-build time — DG1 A1-only conversion) | `"csv"` |
| LA-OEWS wages | `/Users/darylroberts/Desktop/Code/area_51/dspy_notebooks/bryc-workshop/components/recommendations/resources/recommendations/louisiana_occupation_wages.csv` | `"csv"` |
| PSEO LA | `~/Downloads/pseo_la.xlsx` → **convert to CSV** (DG1, A1-only; old builder has no Excel sheet) | `"csv"` |

## What to build — staged, STOP before full-scale
This slice de-risks the harness + the cross-source-linking CLAIM on a tractable
subset, then STOPS for inspection before the expensive full-scale build.

1. **Harness file** `development/src/a1_build_harness.clj` (in orc-main): a
   bounded entry that `(dev/start!)`, calls
   `(evolutionary/build-from-sources (dev/ctx) {:sources [...] :config {...}})`,
   `spit`s `:ttl-output` to an artifact path, prints the structural stats from
   the return map (`:total-concepts :total-triples :entities-resolved
   :resolution-stats`), and `(System/exit)` cleanly. **Config:**
   `:enable-embeddings? true` (DG6 + semantic cross-source linking REQUIRES vectors),
   `:enable-colbert? false` for now (defer ColBERT/Python to S4; structural
   acceptance does not need it). Bounded: wrap the build in a `future` + `deref`
   timeout; kill the JVM on completion.
2. **Smoke (single source):** run on the crosswalk CSV alone. Prove ctx + LLM
   (`OPENROUTER_API_KEY` must be a live shell env var — confirm it's set; never
   commit it) + extraction + TTL export work end-to-end. Capture the real stats.
3. **Cross-source proof (small pair):** run on crosswalk CSV **+** LA-OEWS CSV
   (both small). Adversarially verify the resolver actually LINKS across the two
   sources — inspect `:resolution-stats` (`:exact-matches`/`:semantic-matches`)
   and grep the TTL for SOC entities carrying BOTH crosswalk mappings and wage
   attributes / `owl:sameAs` bridges. "It ran" is NOT a pass — show the linked
   triples or honestly report no link formed + WHY (root-cause, don't hand-wave).
4. **STOP. Report** with: the harness path, smoke stats, the cross-source proof
   (linked triples or honest negative), a real **cost/time estimate** for the
   full-scale build (IPEDS 283MB SQLite + O*NET ~30 CSVs + PSEO), and any harness
   issues hit + root-caused. Do NOT run the full 5-source build yet — that's the
   next sub-step, gated on orchestrator `/inspect-orc` + a cost decision.

## Do NOT
- Do NOT touch the primary `/Users/darylroberts/Desktop/Code/orc` checkout.
- Do NOT modify the old builder source — only add the harness file.
- Do NOT use the dead `get-*`/`read-models` query fns.
- Do NOT hardcode CIP/SOC/program join keys — cross-source linking MUST be the
  builder's own resolution (exact+semantic). Supplying joins = cheating the test.
- Do NOT commit anything. Do NOT push.
- Do NOT fall back / mask a failure to make it green — root-cause it.

## Live-QA the orchestrator will re-run (so make it real)
Re-run the smoke + cross-source build independently; re-read the harness; grep the
exported A1 TTL for cross-source linked triples; confirm 0 orphan ORC JVMs after.

## Disciplines (binding — verbatim from the EB12 issue, no reinterpretation)
1. NEVER assume; never explain an LLM result as "variance/transient/flaky" — root-cause every unexpected behavior before proceeding.
2. Verify QUALITY not just completion — ask "how could this pass while still being wrong?" and test that.
3. Deeply debug to root cause with explicit instrumentation when a symptom resists.
4. Synthetic/"it ran" is the FLOOR. Live REAL Grain + REAL LLM is mandatory; no invented fixtures; no false green (a build that "completed" with 0 concepts / dangling edges / no cross-source links is a FAIL).
5. Never bypass a bug with fallback logic; fix the root cause.
6. TDD where there's real logic: vertical tracer bullets, behavior through public interfaces.
7. Grain/ORC: writes are commands→schema-validated events; assert events LANDED by reading projections, not return values; no bare appends.
8. Re-orchestration, not rewrite — reuse the proven builder; do not fork it.
9. Adversarial qualitative verdict — hunt for where the output is WRONG; surface honest negatives, no false-better.
10. "Deterministic skeleton" ≠ LLM-free — verify BOTH the contracts AND the LLM-reasoning quality.
11. Real key = shell env var ONLY, never committed; never truncate model output; JVM hygiene — bounded runs (future + deref timeout + System/exit), kill orphans by PID, confirm 0 this-repo orphan JVMs after.
12. Domain-agnostic — no baked CIP/SOC/OPEID knowledge; the builder discovers, you don't hand-feed answers.
13. Every `:llm` node writes `:reasoning` first (node-scoped in concurrent contexts).

## Dependency rule
S1 produces the real graph-A1 artifact + the verified `build-from-sources` invocation
recipe. S2–S5 handoffs (graph B, structural diff, exploration, review) are crafted
AFTER S1 lands and is inspected — from S1's real artifact + stats, not pre-written.
