# Handoff: slice 36 (delete dead groups and unused capabilities)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
Delete ontology-service code that nothing runs, with **no live behaviour change**. For every candidate below:
1. Re-grep for callers and senders.
2. Delete it only if nothing live uses it.
3. If anything outside the candidate uses it (ORC source, another repo, a skill), **keep it and report it**.

Recorded history must stay readable, so **event schemas always stay**, even for deleted commands.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-36`, branch `slice/36-delete-dead-groups`. Work only there and do not commit.
- **Focused tests:** `clojure -M:dev:test` with a namespace list, run from the worktree root.
- **Lint:** `sh scripts/lint.sh`, which must exit 0 (it does at your base).
- **Polylith check:** `clojure -M:poly check`.
- **JVMs:** one at a time, and leave none running.
- **Re-grep scope:** this worktree's `components`, `bases`, `projects` and `development`, plus these repos:
  - `/Users/darylroberts/Desktop/Code/sormo`
  - `/Users/darylroberts/Desktop/Code/orc-sessions`
  - `/Users/darylroberts/Desktop/Code/agent-console`, excluding `.claude/worktrees/**`, `.clj-kondo` and `.lsp` caches, and copied ORC sources
  - `/Users/darylroberts/Desktop/Code/orc/orc-skills` (if present)

## Candidates
All live under `components/ontology-service/src/ai/obney/orc/ontology/`, in `interface.clj`, `interface/schemas.clj`, `core/commands.clj`, `core/queries.clj`, `core/read_models.clj` and `core/logic.clj`.

1. **Learned rules**
   - The `:ontology/extract-learned-rules` command.
   - The learned-rules read model: `learned-rules*`, `read-models-learned-rule-events`, `interface-learned-rule-events`.
   - The interface functions: `learned-rule-events`, `get-all-learned-rules`, `learned-rules-statistics` and any sibling functions.
   - The rule-extraction workflow, with its two code-function registrations in `interface.clj`: `rule-extraction/group-episodes-by-outcome` and `rule-extraction/load-episodes-for-extraction`. Also `queries/load-episodes-for-extraction`, if only that workflow uses it.
2. **Domain knowledge:** the `:ontology/add-domain-knowledge` command.
3. **Failure subtypes:** the `:ontology/propose-failure-subtype` command and the read model over `:ontology/failure-subtype-discovered`.
4. **Evaluation-feedback embedding:** the `:ontology/embed-evaluation-feedback` command and `logic/evaluation-feedback->embedding-text`.
5. **Site registry:**
   - The `:site/register-site`, `:site/update-site-trust` and `:site/record-site-pattern` commands.
   - The site-registry read model.
   - Its interface functions: `site-registry-events`, `site-registry-statistics` and siblings.
6. **Temporal scoring:** `compute-temporal-relevance` in `interface.clj` and its logic helpers, only if nothing calls them. Slice 23 removes the remaining users that come from lib internals; don't chase those.
7. **Defqueries with no issuer:** check each of `:ontology/get-ontology`, `list-ontologies`, `get-concepts`, `get-concept`, `get-static-concepts`, `concept-statistics` and `export-ttl`.
   - **What counts as an issuer:** a `:query/name` sender in ORC, another repo, or a skill.
   - **Generic endpoints:** if any component or base serves queries generically by name (an HTTP or MCP endpoint that dispatches an arbitrary `:query/name`), treat every query as issued. Keep it and report.
8. **Two unused capabilities.** The `:ontology` map in `(integrations/register-capabilities! :ontology {...})` in `interface.clj` has 14 keys. Find the keys that nothing looks up through `integrations/capability` (or the integrations lookup API), and remove those keys. The issue expects two. Keep the functions themselves if anything else uses them.
9. **Tree-profile embedding leftovers.** Slice 34 removed the tree-profile system. Delete anything still left that only served tree-profile embeddings, such as a fold or read-model branch for `:ontology/tree-profile-embedded`. Keep the event schema.
10. **Ontology MCP documentation:** delete `docs/ONTOLOGY-MCP.md`. Report any code skeleton you find; none is known.
11. **A1-only dependencies in `components/ontology-service/deps.edn`,** such as SQLite or CSV libraries.
    - Remove one only if no source in ontology-service requires it.
    - `clojure -M:poly check` must pass, and every project must still resolve. Another brick may depend on it transitively; if one does, keep it and report.

## Keep (do NOT delete)
- **The learning system:** claims, Living Descriptions, consolidation, classification, harvest and every mint. This includes the domain-child mint's `:ontology/concept-embedded` write, which moves in slice 30.
- **Used by sormo:** `embed-concept`, `embed-concepts-batch`, `configure-embedding-model`, `hybrid-search`, `get-concept-by-uri`, the concept-embeddings read model and the concept reads.
- **Other live code:**
  - the in-memory static vocabulary
  - `detect-embedding-fields` and its field-analyzer workflow
  - the ColBERT index read model
  - reindex configuration, the reindex processors and `mark-mint-reindex-forced` (slice 31)
- **`format-context-for-llm`,** if orc-sessions or another live caller uses it.
- **Every event schema.**

## Tests
- Delete tests that cover only deleted code. Trim mixed tests to their live assertions; never weaken a live assertion.
- **Must stay green:**
  - `ai.obney.orc.ontology.separation-oracle-test`, `ai.obney.orc.ontology.separation-goldens-test` and `ai.obney.orc.orc-service.separation-goldens-test`. These are frozen: never edit them or their fixtures.
  - Every test you trimmed or that references a touched namespace.
- **Load check:** all test namespaces under `components/{ontology-service,orc-service,evaluation-service}/test` must load.

## Do NOT touch
- `specs/**` and every `.allium` file. Report proposed spec divergences, classified as spec bug, code bug, aspirational or intentional gap.
- The `separation_oracle` and `separation_goldens` test files and their fixtures.
- Any doc other than `docs/ONTOLOGY-MCP.md`.
- The lib repository.
- Commits.

## Live QA the orchestrator will run
- Re-grep spot checks.
- The 375-namespace load check.
- The oracle, the goldens and the focused set.
- The 8 known-failing namespaces, checked against the port baseline (same 25 failures expected).
- `sh scripts/lint.sh` and `clojure -M:poly check`.

## Report back
1. A re-grep table with one row per candidate: callers found, then deleted or kept and why.
2. Files changed.
3. The output of the focused tests, the load check, lint and poly check, pasted.
4. Anything kept despite being listed, and anything surprising, including your own mis-steps.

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

