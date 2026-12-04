# SS-2 — Tree-profile / static-taxonomy / learned-rules verticals move

> **Blocked by:** SS-1. **Blocks:** SS-3.

## Goal (tracer bullet)

Move the remaining evidence-recording learning verticals into
`self-improving`: the static failure/success/problem taxonomy, tree profiles
(strengths/weaknesses/problem mappings), node patterns/experiences, learned
rules, pattern discovery, evaluation classification, and the tree-profile /
evaluation-feedback embedding commands — each vertical landing with its
schemas + commands + read models + queries + interface exports + tests.

## Read first

- README design memo (footprint tables + boundary cases + risks)
- SS-1's landed code (the established move pattern — do NOT invent a second)
- `components/ontology/src/ai/obney/orc/ontology/core/static_ontology.clj`,
  `classifier.clj`, `discovery.clj`, `rule_extraction.clj` (whole files)
- `components/ontology/src/ai/obney/orc/ontology/core/commands.clj:41-104`
  (initialize-static-ontology — note it emits SUBSTRATE events
  `:ontology/ontology-created` / `concept-created` / `relationship-created`;
  the handler moves, the emitted event types are substrate and stay put)
- `commands.clj:465-483` (propose-failure-subtype — the schema gap)
- `core/retrieval.clj` `static/` call sites (:103,109,432,491,561,595-603,782)
- `core/queries.clj` (self-improving defqueries per README)
- `core/read_models.clj:1359-1410` (tree-profiles), `:1933-1945`
  (node-experiences)
- `interface.clj` sections: Static Ontology 67, Tree Profile Queries 163,
  Node Learning 928, Classification 989, Few-Shot Retrieval 1126, Pattern
  Discovery 1823, Self-Learning Retrieval 1930, Learned Rules 2009, Rule
  Extraction 2068, Serialization tree-profile exports 958-972

## Exact change

1. Move whole files: `static_ontology.clj`, `classifier.clj`, `discovery.clj`
   (keeps its `orc-service` require — the dep is declared), `rule_extraction.clj`.
2. Move the vertical's schemas (names verbatim): events
   `tree-strength-recorded` 297 / `tree-weakness-recorded` 315 /
   `tree-problem-mapping-created` 334 / `-updated` 342 /
   `learned-rule-extracted` 354 / `domain-knowledge-added` 368 /
   `task-classified`-EXCLUDED (SS-3) / `node-pattern-learned` 599 /
   `failure-subtype-discovered` 618 / `tree-profile-embedded` 652 /
   `evaluation-embedded` 660; commands `record-tree-strength` 1111 /
   `record-tree-weakness` 1128 / `record-problem-mapping` 1146 /
   `record-node-pattern` 1153 / `add-domain-knowledge` 1164 /
   `initialize-static-ontology` 1107 / `extract-learned-rules` 1340 /
   `classify-evaluation` 1348 / `embed-tree-profile` 1380 /
   `embed-evaluation-feedback` 1384 / `run-pattern-discovery` 1393; queries
   `get-tree-profile` 1761 / `find-similar-trees` 1765 /
   `find-failure-patterns` 1772 / `get-node-type-learnings` 1777.
3. Move the matching handlers from ontology `core/commands.clj`
   (:110-305, :465-483, :626-803 self-improving members per README table),
   read models `tree-profiles` 1364 + `node-experiences` 1938, defqueries
   from `core/queries.clj` (85-201, 237-306), and the self-improving fns of
   `core/retrieval.clj` (the `static/`-using few-shot fns: find-similar-trees
   / find-failure-patterns / find-success-patterns / build-ontology-context /
   find-self-patterns / build-actionable-context) + `serialization.clj`'s
   `tree-profile->turtle` / `node-experiences->turtle`.
   All ontology read-model access from moved code routes through
   `ontology.interface` (poly boundary — no cross-component `core.*`).
4. **propose-failure-subtype**: verify (grep + git history) it has no
   non-test caller; then EITHER add its missing schema in the new schemas ns
   (default) or retire it — root-cause the gap, don't copy it forward.
   Record which was done and why.
5. Tree-profile embedding read models: `get-tree-profile-embedding` etc.
   (interface.clj:1478-1487) — move the tree-profile side; concept-embedding
   read models STAY in ontology.
6. Move tests: `core_test.clj` self-improving cases (split the file),
   `el2_grounded_rank_test`, `seeds_test`-EXCLUDED (SS-3), plus any test
   requiring the moved fns. Update resolve strings + requires repo-wide
   (grep `requiring-resolve`, grep the moved ns names).

## TDD cycle list

1. RED: relocated tree-profile test (record-strength → projection → 
   find-similar-trees through the NEW interface). GREEN: vertical moves.
2. RED: classify-evaluation test through the new interface. GREEN.
3. RED: schema-registration guard test extended to this slice's commands
   (same pattern as SS-1 cycle 1) — including the propose-failure-subtype
   resolution (schema present, or command gone).
4. RED: an ontology-side test proving the SUBSTRATE still passes with the
   self-improving component ABSENT from the classpath (poly runs the
   ontology brick alone — this is what the brick gate checks).
5. REFACTOR: delete moved sections; `clj -M:poly test`.

## Do NOT touch

- Event/command/query keyword names.
- `task_classifier.clj` / `harvest.clj` / `seeds.clj` /
  `assign-task-class` / `mint-behavioral-subtree` / anti-recency /
  judge-averages / enrich-tree-class (SS-3).
- `rlm_discovery.clj` / `discovery_tree.clj` (SS-4).
- The concepts/relationships projections and `:evolutionary/*` anything.
- `/tmp`, running builds, live stores.

## Live QA

- Fresh REPL: `initialize-static-ontology` from the new interface; verify
  concepts land and are queryable from the ONTOLOGY interface (shared graph).
- Record a strength with rich context → `find-similar-trees` returns it;
  `export-turtle`-of-tree-profiles from the new interface.
- `clj -M:poly test` full pass (both bricks).

## Handoff dependencies

- Blocked by: SS-1 (skeleton + pattern). Blocks: SS-3.
- `/inspect-orc` after the slice, before commit.

## Disciplines (verbatim — from the global Core)

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never
  horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive
  refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this. *(In this repo: `/inspect-orc`.)*
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
