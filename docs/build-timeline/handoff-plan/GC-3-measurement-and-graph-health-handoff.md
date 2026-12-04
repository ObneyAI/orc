# Handoff — GC-3: Measurement hardening + graph-health fragmentation check

**Issue:** [`../issues/multi-container-graph-correctness/GC-3-measurement-and-graph-health.md`](../issues/multi-container-graph-correctness/GC-3-measurement-and-graph-health.md)
**Type:** AFK · **Prototype:** no (verify against the real MC-7 artifact) · **Blocked by:** none (independent of GC-1/GC-2)
**Branch:** `feature/ontology-architecture` · commit-LOCAL only, NEVER push. `OPENROUTER_API_KEY` is a shell env var only.

---

## The problem, grounded in the REAL code

Two measurement defects in the EB12 analysis harness (`development/src/eb12_graph_b_central_evolver.clj`) let the fragmentation read as success and produced a FALSE analyst read ("1 institution / no occupations") during MC-7 review:

1. **Convention-blind classifier.** `uri-kind` (~183–185) splits on `:` ONLY:
   ```clojure
   (defn- uri-kind [uri]
     (let [u (str uri) i (str/index-of u ":")]
       (if i (keyword (str/lower-case (subs u 0 i))) :other)))
   ```
   A slash-scheme URI (`programofstudy/01.0901`, `occupation/25-1041`) has no `:` → bucketed `:other`. This poisons EVERY downstream stat: `graph-stats` `:concepts-by-kind` + `:cross-source-links` (~187–218), `guess-kinds` role detection (~223–228), `connectivity-proof` the program→cip→soc chain (~230–251), and `earnings-to-program-verdict` (~253–269). All call `uri-kind`.

2. **No fragmentation alarm.** Nothing flags that the same real entity is minted under ≥2 URI conventions (`programofstudy/01.0901` vs `degree_program:…:01.0901`). A fragmented graph reads green.

## The fix

1. **Make `uri-kind` convention-agnostic.** Take the scheme as the substring before the FIRST occurrence of `:` OR `/` (whichever comes first; handle a URI with neither → `:other`). So `programofstudy/01.0901` → `:programofstudy`, `degree_program:22:52` → `:degree_program`, `occupation/25-1041` → `:occupation`. Every existing caller then classifies correctly with no other change. (Mostly moot once URIs are canonical via GC-1 — harden anyway, per the issue: measurement must never again hide a split.)

2. **Add a graph-health fragmentation check.** A pure fn over the concepts that flags when the SAME identifying value appears under ≥2 distinct schemes — the structural signature of the GC-1 fragmentation (CIP `01.0901` under both `programofstudy/` and `degree_program:`). Recommended detector (domain-agnostic, directly catches the observed bug): for each concept URI, split into `(scheme, identity-tail)` at the first `:`/`/`; group by a normalized identity-tail; FLAG any tail that appears under ≥2 distinct schemes, and report the offending tails + their schemes + counts. A clean single-convention graph flags nothing. (An alternative framing — "≥2 schemes for one logical entity type" — is harder to do generically without domain knowledge; the same-identity-under-multiple-schemes signal is the robust, domain-free realization. Settle the exact shape against the real artifact.)

3. **Surface it.** Add the health result to the capture/stats output (e.g. a `:graph-health {:fragmented? … :fragmented-identities […]}` key in `graph-stats` or a sibling fn the driver prints), so a reviewer SEES fragmentation. GC-5 (acceptance) will assert `:fragmented? false`.

Re-orchestration, not rewrite: harden the one `uri-kind` fn + add a pure graph-health fn + wire it into the capture. Do NOT change the builder, the subbehaviors, GC-1, or GC-2.

## Where the tests live (READ THIS — not a brick)

`eb12_graph_b_central_evolver.clj` is in `development/src` (the `:dev` path), NOT a polylith brick — there is no brick test gate for it. So:
- Put the hardened `uri-kind` + the graph-health fn as PURE fns (keep them `defn`, not `defn-`, so a test ns can call them — or expose via a small public seam).
- Write a test namespace under `development/` (e.g. `development/src/gc3_measurement_test.clj`) runnable via `clj -M:dev:test -e "(require '<ns> 'clojure.test) (clojure.test/run-tests '<ns>)"`. (Poly will NOT gate this; that's expected for a dev-harness analysis fn — do NOT claim a poly-gate green for GC-3's own tests, only for the unaffected bricks.)
- The DECISIVE proof (Discipline 4 — real data, not synthetic): re-run the hardened analysis over the EXISTING real artifact `docs/build-timeline/live-verify/EB12-graph-b-central-evolver-artifact.edn` (1.6M; the fragmented MC-7 graph) and confirm it now reports the REAL counts (≈1456 institutions, ≈581 occupations, the slash-scheme kinds) instead of the false "≈1 institution / everything `:other`", AND that the graph-health check FLAGS that artifact as fragmented (it genuinely is — two subgraphs). This real-artifact re-analysis is the heart of the slice.

## Read-first list (real signatures)

1. `development/src/eb12_graph_b_central_evolver.clj` ~179–276: `snapshot`, `uri-kind` (the bug), `graph-stats`, `guess-kinds`, `connectivity-proof`, `earnings-to-program-verdict`, `retrievability-probes!`.
2. The artifact `docs/build-timeline/live-verify/EB12-graph-b-central-evolver-artifact.edn` — load it, see the real concept/relationship shapes (`:uri`, `:source-uri`/`:target-uri`, `:predicate`). Confirm how the driver reads it back (or read the EDN directly in the test).
3. GC-1's canonical URI format (`<entity-type>/<keys>`) in `extract_subbehavior.clj` — so the hardened classifier handles the canonical (`/`) and legacy/degraded (`:`) shapes both.

## TDD cycle list (tests FIRST, red→green, one at a time)

1. **RED→GREEN — classifier handles `/`:** `(uri-kind "programofstudy/01.0901")` → `:programofstudy` (not `:other`); `(uri-kind "degree_program:22:52")` → `:degree_program`; a URI with neither sep → `:other`; the FIRST separator wins for a mixed `a:b/c`. Reverting to the `:`-only split makes the `/` case RED.
2. **RED→GREEN — graph-health flags fragmentation:** a synthetic concept set with the SAME identity-tail under two schemes (`thing/42` + `thing-alt:42`) → `:fragmented? true` with the offending identity surfaced; a clean single-scheme set → `:fragmented? false`. Synthetic, NO domain field names (Discipline 12).
3. **REAL-ARTIFACT (the decisive one, Discipline 4):** load the real MC-7 artifact EDN; assert the hardened `graph-stats` reports the real slash-scheme kinds with sane counts (institutions ≫ 1, occupations present — pin loose lower-bounds, e.g. institutions > 1000, occupations > 100, matching the known ≈1456/≈581) AND `:graph-health/:fragmented?` is `true` for that artifact. With the `:`-only classifier this same assertion is RED (everything `:other`, no real kinds).

Each test must go RED with the change reverted — prove it.

## Do NOT touch

- The builder / subbehaviors / GC-1 canonicalizer / GC-2 bound.
- The driver's build path, ctx construction, or source list (that's GC-4 / GC-5).
- The `connectivity-proof` / `earnings` LOGIC beyond letting them consume the hardened `uri-kind` (their structure is fine once classification is correct).

## Live-QA the orchestrator (me) will run after you return

Independent `/inspect-orc`: re-run your dev test ns; revert the `uri-kind` hardening MYSELF and confirm cycle 1 + cycle 3 go RED; load the REAL artifact myself and confirm the hardened stats report ≈1456 institutions / ≈581 occupations + `:fragmented? true`; confirm the unaffected bricks' poly gate is still green (your change is dev-only, so no brick should move); 0 orphan this-repo JVMs; nothing committed until it holds.

## Dependency rule

GC-5 (acceptance) consumes GC-3's `:graph-health/:fragmented?` to assert ONE connected graph. I'll craft GC-5's handoff after GC-3 and GC-4 land + are inspected.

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
