# Handoff: slice 34 (delete A1, tree profiles and static vocabulary initialisation)

You are a fresh implementation agent. This brief is self-contained.

## Goal
Delete three dead subsystems from ORC, with **no change to live behaviour**:
1. **The old A1 source-to-ontology builder (decision D6).** The feature-branch evolutionary builder replaces it.
2. **The tree-profile system (decision D7).** It predates Living Descriptions, and nothing reads it.
3. **Static vocabulary initialisation (D7 refinement).**

Frozen oracles from unmodified code guard live behaviour:
- `ai.obney.orc.ontology.separation-oracle-test` (learning oracle)
- `ai.obney.orc.ontology.separation-goldens-test` and `ai.obney.orc.orc-service.separation-goldens-test` (behaviour goldens)

They must stay green **without editing any fixture**. If a deletion changes one, live code depended on it: stop, restore the code, and report.

## Environment
- **Your worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-34`, branch `slice/34-delete-a1-tree-profiles`, made from the arc branch with the oracle and goldens.
  - Work ONLY there.
  - **Do not commit.**
- **Reference docs** (read-only): `/Users/darylroberts/Desktop/Code/orc-ontology-separation/docs/ontology-separation/` (DECISIONS.md for D6 and D7; issues/34-*.md; FINDINGS.md) and `CONTEXT.md` in that worktree.
- **Running tests:** `clojure -M:dev:test -e "(require 'clojure.test '<ns>) (clojure.test/run-tests '<ns>)"`. Also run the brick suite with `clojure -M:poly test brick:ontology-service` and `brick:orc-service`; these are slow, so run them once at the end. One JVM at a time; leave none running.
- **The repo's strict lint is `sh scripts/lint.sh`.** It bans code comments: use docstrings.

## What to delete
**The rule:** delete only code reachable **exclusively** from these dead entry points. Anything with another live caller stays, and you must report it. So does anything an outside consumer uses: `~/Desktop/Code/sormo` and `~/Desktop/Code/orc-sessions`, read-only. In particular, the embedding commands (`embed-concept`, `embed-concepts-batch`, `configure-embedding-model`) STAY: sormo uses them, and a later slice removes them.

**A1:**
- the A1 evolutionary interface namespace (`components/ontology-service/src/ai/obney/orc/ontology/interface/evolutionary.clj`), including build-from-sources, evolve and the source and canonical query wrappers
- the build commands `:ontology/build-from-sources`, `:ontology/evolve` and `record-build-state`, plus the A1 ColBERT build record (`record-colbert-index`) if it is A1-only
- extraction (`extract-from-source`, `extract-unified*`)
- the csv, json, sql, unified and exploration extraction sheet code merged into `core/logic.clj`
- the field-analyzer workflow
- A1-only indexing (`index-concepts!`)
- the 46 A1 code-function registrations in `interface.clj` (`register-code-functions!` entries for `ai.obney.orc.ontology.sheets.*` and field-analyzer symbols)
- `bases/orc-dev` registrations of the build commands
- **KEEP** `detect-embedding-fields` (and `filter-embeddable-fields` if it is its helper), and report where it lives. A later slice moves it into the library as an index field-selection helper.

**Tree profiles:**
- commands `record-tree-strength`, `record-tree-weakness`, `classify-evaluation`, `record-problem-mapping`, `embed-tree-profile`, `record-node-pattern`, and the uncalled `record-action-outcome`
- read models `tree-profiles`, `tree-profile-embeddings` and `node-experiences`
- queries `get-tree-profile`, `list-tree-profiles`, `tree-profile-statistics`, `get-node-type-learnings`, `list-node-learnings`, `node-learning-statistics`
- dead functions that read tree-profile state, such as find-similar-trees, find-self-patterns and semantic-search-tree-profiles. These are in a later slice's dead list; delete them here only when compilation requires it, and list them.

**Static vocabulary initialisation:**
- the `initialize-static-ontology` command
- the static in-memory vocabulary, but **only if no live caller remains**. Check `expand-concept-neighborhood`'s fallback, the `get-narrower-concepts` capability and anything the classifier or hybrid search reaches.
- If any live path uses it, keep it and report it. The goldens will tell you.

**Event schemas** for removed events (tree-strength-recorded, tree-weakness-recorded, tree-problem-mapping-*, tree-profile-embedded, node-pattern-learned, and the A1 build events) STAY registered and are marked legacy, so old logs remain valid. Remove only commands, read models, queries and logic.

**Tests:** delete tests that only cover deleted code. Where a test mixes deleted and live behaviour, keep the live assertions. This includes the A1-based custom-ontology lifecycle test and `real_llm_ontology_builder_e2e_test` in orc-service.

## Steps (one at a time; run the oracle and goldens after each)
1. **Re-grep first.** For every public name you will delete, grep ORC (`components`, `bases`, `development`, `projects`), sormo, orc-sessions and `~/Desktop/Code/agent-console`. Record a table: name, callers found, verdict.
2. Delete tree profiles. Oracle, goldens and compile stay green.
3. Delete A1. Oracle, goldens and compile stay green.
4. Delete static vocabulary initialisation where no live caller exists. Oracle and goldens stay green.
5. Delete or trim tests. Run lint, then `poly test` for both bricks.

## Do NOT touch
- `.allium` files. The orchestrator already removed these obligations from the spec.
- Docs (a later slice rewrites them). List the doc references you find.
- Fixture files.
- The arc worktree.

## Live QA the orchestrator will run
- The oracle and both golden suites, unchanged and green.
- `poly test brick:ontology-service` and `brick:orc-service`.
- `orc-dev` compiles.
- Lint.
- Greps confirm no live references remain.
- Review of the re-grep table and of everything kept.

## Report back
1. The re-grep table.
2. Files changed or deleted.
3. Test and lint output, pasted.
4. Everything kept despite being on the list, and why.
5. Anything pulled forward from the dead-groups slice.
6. Doc references found.
7. Anything surprising.

## Disciplines
These are the Core disciplines from the global CLAUDE.md, copied verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Subagents never edit `.allium` files. The orchestrator is the only spec writer.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A generated test that passes before implementation is a finding, not a success.

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).

