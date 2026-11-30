# Handoff: ORC slice 37 (rewrite the living docs and skills for the separated ontology)

You are a fresh documentation agent in **ORC**, a Clojure Polylith workspace. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. This brief is self-contained. Two agents work from it in parallel, **Lane A** and **Lane B**, on disjoint files. Edit only your lane's files.

## Goal
The ontology is now a separate library, and ORC uses it only through its public API. Many living docs and skills still describe ORC code that is gone. Rewrite them so that:
- **No living doc or skill describes a removed path.**
- **Every skill reference and pin points at a root that exists.**

## What is true now (read the sources below to confirm every detail you write)
1. **The ontology library** `ai.obney/ontology` (checkout `../ontology-orc-support`, public namespace `ai.obney.ontology.interface`) owns graphs:
   - concepts, relationships, an OWL-lite schema
   - prepared batches with guards, and imports
   - **search** that combines selectable signals (graph, lexical/BM25, embedding, late-interaction) by weighted reciprocal rank fusion
   - **indexes** a host defines in its context (`:ontology/indexes`, with `:ontology/store-id` and `:ontology/index-store`), kept fresh by catch-up on read
   - the `Embedder` and `Reranker` protocols
2. **Companions.** The library has two optional companions:
   - `companions/embed-djl`, a sentence-transformer `Embedder`
   - `companions/colbert`, a late-interaction index model and MaxSim reranker
3. **Concepts carry no vectors.** Vectors are derived index data that the host's embedder computes from concept text.
4. **ORC keeps the learning system**, on the library's public API:
   - one **learning ontology** per tenant, with description targets per granularity, **description claims** as linked nodes, and the **Living Description** as a derived field
   - classification, consolidation and harvest
   - domain families
   - the judge switch, which lives in evaluation
5. **Event names.** The library owns `:ontology/*`. ORC's own events and commands use `:living-description/*`, `:classification/*`, `:harvest/*` and `:evaluation/*`. History recorded under the legacy `:ontology/*` names stays readable, and the legacy command names are still accepted. `docs/ontology-separation/D10-ALIAS-TABLE.md` maps every name.
6. **Description search** is a library index over the derived description field, on the ColBERT companion.
   - The domain penalty uses that model (`:domain-penalty-model`), or its embedding backend.
   - The embedding backend embeds with the context's `:domain-penalty-embedder`, else the `embed-djl` companion.
7. **Signal failure.** A failed retrieval signal fails the search, unless the caller asks for a **Partial search** (`:on-signal-failure :partial`). ORC's classifier asks for one.
8. **Cutover.** A tenant's learning history recorded by an earlier ORC is replayed into its learning ontology before the first decision that reads it (`docs/ontology-separation/CUTOVER.md`).
9. **Authored node context.** A user-written `:context` on a node is dropped, and auto-classify runs. Nothing reads `:self-learning?`.
10. **orc-dev** builds the ontology host context, with a store id per start and derived indexes removed when it stops.
11. **Gone from ORC:**
    - its own graph, search and index code: `hybrid-search*`, `semantic-search-concepts`, concept embeddings and their commands, BFS spreading activation, link expansion, `compute-rrf-scores`, `quick-search`, temporal scoring
    - the legacy context API (`build-ontology-context*`), and the retrieval group (`find-similar-trees`, `find-success-patterns` and the rest)
    - tree profiles and their embeddings, the A1 builder, and learned rules
    - the site registry, and the description projection and reindex processors (`bootstrap-reindex!`)
    - `colbert-service`, the `orc-colbert` package, `:colbert-index-id`, and `seed-corpus-and-build-index!` (now `seed-corpus!`)
    - the ontology MCP server and `ONTOLOGY-MCP.md`
    - ORC's own `embed-text`, `embed-texts-batch` and `cosine-similarity`
    - `format-context-for-llm` still exists, but no ORC path calls it. Do not document it as a feature.

**Sources of truth (read before writing; never guess an API):**
- ORC's public ontology API: `components/ontology-service/src/ai/obney/orc/ontology/interface.clj`, plus `core/learning_ontology.clj`.
- The host context in dev and orc-dev:
  - `development/src` (grep `ontology-host-context`)
  - `bases/orc-dev/src` (grep `ontology-indexes`)
- The library:
  - `../ontology-orc-support/README.md`
  - `../ontology-orc-support/docs/usage.md`
  - `../ontology-orc-support/src/ai/obney/ontology/interface.clj`
  - the companions' READMEs and source under `../ontology-orc-support/companions/`
- The glossary `CONTEXT.md` (use its terms verbatim: learning ontology, description target, description claim, Living Description, Signal, Hybrid search, ColBERT signal, Partial search, domain family, and so on), the spec `specs/ontology.allium`, and `docs/ontology-separation/{DECISIONS.md,CUTOVER.md,D10-ALIAS-TABLE.md}`.

## Writing rules
- **Present tense, describing what the system does.** Never "now", "no longer", "new", "updated", "was removed", "deprecated", "previously". A reader meets the system as it is.
- **No provenance in living docs:** no slice or issue numbers, handoffs, commit SHAs, agent names or "the separation arc". Link a decision record or ADR only where it explains *why*.
- **Delete a section whose subject is gone.** Do not leave a stub or a "removed" note. Where readers need the replacement, describe the replacement, such as the library's `search`, an index definition, or an `Embedder`.
- **Every code example uses only public names you have found in the source.** In your report, list each example's names with the `file:line` that defines them. Prefer short, correct examples to long ones. Do not invent options.
- **Prose:** short sentences, one idea each, and lists where the content is a list. Keep each doc's existing structure and tone where it is still true.
- **Event and command names:** use the `:living-description/*`, `:classification/*`, `:harvest/*` and `:evaluation/*` names. Mention the legacy names only where a reader replays old history.
- **History stays as written.** Never edit:
  - `docs/adr/**`, except the one status line named in Lane B
  - `docs/prd/**`, `docs/issues/**`, `docs/build-timeline/**`, `docs/archived/**`, `docs/ontology-separation/**`
  - `specs/**`
  - `docs/FUTURE-VISION.md`

## Lane A: the ontology and learning docs
1. **`docs/ONTOLOGY.md`** (about 2,450 lines). Rewrite it as ORC's guide to its ontology use:
   - **What the library provides and how ORC reaches it:** the public API, the host context and indexes, and the companions. Link the library's README and usage doc for the full library API; do not copy it.
   - **The learning ontology:** targets, claims, the Living Description, classification and domain families, consolidation, harvest, and the cutover.
   - **Searching a graph from a code node:** the library's `search` with signals, `fuse`, and the indexes.
   - **Delete** every section on the removed paths (item 11 above), including "Pattern D", the legacy context API, tree-profile embeddings, learned rules, temporal scoring, hybrid pattern search and `embed-text`/`cosine-similarity`.
2. **`docs/PATTERN-RECORDING.md`:** the retrieval group, `:self-learning?`, learned rules and tree profiles are gone. Describe what records and reuses patterns now: claims, consolidation, classification and harvest. If little is left, make it a short doc that points at the right sections of `ONTOLOGY.md` and `LIVING-DESCRIPTIONS.md`.
3. **`docs/RLM-GUIDE.md`:** around lines 680–750, injection and `:self-learning?`. Describe how the researcher's classification and description injection work, from the code (grep `auto-classify`, `R-Inject` and `maybe-auto-classify` in `components/orc-service/src`). Fix the legacy event names it cites.
4. **`docs/LIVING-DESCRIPTIONS.md`:** check every statement against the learning ontology. It must not describe managed description graphs, projection or reindex processors, or legacy event names as current.
5. **`components/ontology-service/README.md`:**
   - the legacy context API (around 63–69)
   - the retrieval functions (around 144–174)
   - `propose-failure-subtype` (181)
   - the "MCP Server" section (222–236), which names a non-existent `:ontology-server` alias; delete it
   - line 248, and the links to `ONTOLOGY-MCP.md` (lines 8 and 236)

   Describe the component's public API as it is.
6. **`development/REPL-EXAMPLES.md`:** its `## components/ontology/…` headings and examples name a brick that does not exist on this branch. Make every ontology example use `components/ontology-service`'s interface or the library's, or delete it.
7. **`docs/README.md`:** the link to the deleted `ONTOLOGY-MCP.md` (around line 68), and any index entry that describes a removed doc or path.

## Lane B: ColBERT, packaging, getting started, and skills
1. **`docs/COLBERT-INTEGRATION.md`:** rewrite it for the library's ColBERT companion.
   - What it provides: a late-interaction index model and a MaxSim reranker.
   - How a host declares the description and family indexes on its model, and how ORC's context supplies it.
   - The domain penalty's `:domain-penalty-model`.
   - How an index is kept fresh (catch-up on read).
   - Delete the retired service, `:colbert-index-id`, the reindex machinery (around line 105) and three-signal hybrid search as an ORC function.
2. **Packaging docs:** `docs/PACKAGES.md`, `docs/COMPONENT-MAP.md`, `docs/ARCHITECTURE.md` and `README.md`. The `orc-colbert` package and the `colbert-service` brick are gone, and the ColBERT signal comes from the library's companion. Check every ontology statement in these files against the code (`workspace.edn`, `projects/*/deps.edn`, `components/*/deps.edn`).
3. **`docs/GETTING-STARTED.md`:**
   - the `embed-text` section (around 1020–1041), which should show the library's `Embedder` and the `embed-djl` companion, or be deleted
   - hybrid search (around 1092)
   - `bootstrap-reindex!` (around 1162 and 1373)
   - legacy event names
4. **`docs/SELF-IMPROVING-LOOP.md`:** the reindex (around 905 and 923) and legacy event names.
5. **`docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`:**
   - DET-E2E-089 and 090, whose tests are deleted: delete the items
   - DET-E2E-286, which cites the forced-reindex processor
   - the tree-profile mentions
6. **`development/bench/SETUP.md`:** line 158 (`seed-corpus-and-build-index!` is `seed-corpus!`) and the ColBERT setup steps. The bench uses the same host context as orc-dev.
7. **`docs/adr/0002-pure-jvm-colbert-signal.md`:** add only a status line naming its successor, the library's ColBERT companion. Its body is history.
8. **`components/ontology-service/deps.edn`:** the comments on lines 17–23 about the reindex paths and the deleted `reindex_processor` test. Edit comments only, never a dependency.
9. **Skills.** For each skill file, fix every reference to a removed path or name, and every pin or root that does not exist (for example `components/ontology` at a fixed commit), pointing it at `components/ontology-service` or the library:
   - `orc-skills/orc-researcher-pattern-reuse/SKILL.md`
   - its `references/corpus-and-controls.md` (around 40, 43 and 130) and `references/evidence-and-promotion.md`
   - `orc-skills/orc-runtime-bootstrap/SKILL.md` and `references/runtime.md`
   - `orc-skills/SOURCE-STATUS.md`
   - `.claude/skills/grain-command-handler/SKILL.md` and `.claude/skills/grain-service/SKILL.md`, whose examples use `colbert-service` as the sample component; use an existing component
   - Then grep all of `orc-skills/` for the removed names in item 11 and fix what you find.

## Checks (no JVM; this slice changes no code)
- **No removed name left.** Before finishing, grep your lane's files for every removed name in item 11 and for the legacy `:ontology/*` event and command names in `D10-ALIAS-TABLE.md`. Paste the grep and its result.
  - Any remaining hit must be a deliberate mention of legacy history; justify each one.
  - Hybrid search as the library's signal combination is a current concept; ORC's deleted `hybrid-search` function is not.
- **No broken link.** Check every relative link you add or keep in your files; the target must exist.
- **The lint.** Run `./scripts/lint.sh` once at the end (it may scan Markdown) and paste its exit status.
- **Files:** temporary files only under the worktree in a directory you delete afterwards.

## Do NOT touch
- Any `.clj`, `.edn` or other code, except Lane B's `deps.edn` comments.
- `specs/**`, `docs/ontology-separation/**` (the orchestrator updates the alias table and `specs/COVERAGE.md`), the history docs listed above, and the other lane's files.
- The library checkout and other repositories.

## Report back
1. Each file you changed, the sections you rewrote or deleted, and why.
2. Every code example's public names, with the `file:line` that defines each.
3. The removed-name grep and its result, the link check, and the lint exit status.
4. Anything you could not confirm from the source, stated plainly.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
