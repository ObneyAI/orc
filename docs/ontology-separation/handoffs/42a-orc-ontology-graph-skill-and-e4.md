# Handoff: ORC slice 42a (E4: graph search from a code node; the `orc-ontology-graph` skill)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
ORC's ontology is now a standalone library (`ai.obney/ontology`, public namespace `ai.obney.ontology.interface`, checkout `../ontology-orc-support`). Any ORC tree can give a node graph context by adding a **code node** that searches a graph with the library and writes its own blackboard key, which a downstream LLM node reads. PRD user story 49: retrieval is explicit, traceable and testable.

This slice delivers two things:
1. **Experiment E4, as a durable test.** A custom graph with custom predicates (part-of and compatible-with), and a sheet with a code node and an LLM node:
   - the code node combines typed traversal over the custom predicates with lexical and embedding search, fused, and writes the context
   - the LLM node answers from it
   - E4's point: a concept reachable **only through a custom predicate** reaches the model. Before the separation, graph search ignored custom predicates.
2. **A new skill, `orc-skills/orc-ontology-graph`,** that teaches this, with E4 as its executable example.

## Facts to build on (verify each in the source)
- **What a code node receives.** A code node's function receives the execution context itself, with the node's reads under `:inputs`, and returns a map of blackboard writes. See `executor-execute-code` in `components/orc-service/src/ai/obney/orc/orc_service/core/logic.clj`. Code-node examples in `docs/DSL-REFERENCE.md` use `[{:keys [inputs]}]`.
- **The context is the host's.** orc-dev merges its ontology host context into the system context (`bases/orc-dev/src/ai/obney/orc/orc_dev/core.clj`, `ontology-host-context` and the `::context` init). That context holds `:ontology/store-id`, `:ontology/index-store` and `:ontology/indexes`, so a code node there can use indexed signals.
  - **Confirm with a test that a code node's context carries keys the host put in the execution context.** If it does not, stop and report exactly where they are lost; do not work around it.
- **The library API:** `../ontology-orc-support/src/ai/obney/ontology/interface.clj`, `README.md`, and `docs/usage.md`, whose Recipes section includes "Give a model graph context". The functions are:
  - `create-ontology!`, `create-concept!`
  - `register-predicate!`, with policies such as `:symmetric?` and `:refines`
  - `create-relationship!`
  - `neighbours`, `expand`, `paths`, `subgraph`
  - `search`, with `:signals #{:graph :lexical :embedding}`, `:seed-uris`, `:limit` and `:on-signal-failure`
  - `fuse`
  - a vector index: `{:kind :vector :fields [...] :embedder e}` under `:ontology/indexes`, with `:ontology/store-id` and `:ontology/index-store` (`ai.obney.ontology.index-store/directory-index-store`); an `Embedder` implements `ai.obney.ontology.embedder/Embedder` (`model-id`, `embed-texts`)
- **The `embed-djl` companion** (`ai.obney.ontology.embed-djl/embedder`) is the real embedder. Tests use a fake one.

## The change
1. **E4 test:** `components/ontology-service/test/ai/obney/orc/ontology/e4_code_node_graph_search_test.clj`. The ontology-service test classpath includes orc-service.
   - **The graph** uses a non-trivial domain of your choice (for example a workshop: parts, assemblies, tools), with two custom predicates:
     - a part-of predicate, with its own refinement (for example `shop:fastenedTo` refining `shop:partOf`)
     - a symmetric compatible-with predicate
   - **One answer-relevant concept is reachable from the question's best lexical match only through these predicates,** and shares no words with the question.
   - **The code node** is a named function in the test namespace, referenced by `:fn`:
     - searches with `:signals #{:lexical :embedding}`, the embedding signal through a vector index with a deterministic fake embedder in the context
     - walks `neighbours`, or `expand`/`subgraph`, over the custom predicates from the best hits
     - fuses the lists with `fuse`
     - renders the context and returns it as its write
   - **The LLM node** reads that key.
   - **Run the sheet through ORC's real execution path,** with a fake model provider that records the prompt it is given and returns a fixed answer. Find the existing pattern for running a sheet with a code node and an LLM node against a fake provider:
     - `components/orc-service/test/ai/obney/orc/orc_service/rlm_tree_executor_test.clj`
     - `model_backed_condition_test.clj`
     - the real-LLM end-to-end tests, for how they gate on a key
     - Use the highest-level public seam that runs a sheet.
   - **Assertions:**
     - the recorded prompt contains the custom-predicate-only concept
     - it contains the best lexical match
     - the code node's write is on the blackboard
     - the answer is the LLM node's write
   - **Two more tests:**
     - a code node whose embedding signal has no index in its context fails the node, naming the signal; the library's loud failure must surface, not an empty context
     - with `:on-signal-failure :partial` the node succeeds and the context records the failed signal's status
2. **A live variant,** gated like the existing real-LLM end-to-end tests: skipped without the provider key, so the durable suite never calls a model. It uses the real provider configuration those tests use, and the `embed-djl` companion as the embedder. The orchestrator runs it.
3. **The skill:** `orc-skills/orc-ontology-graph/`, following the existing skills' layout (`SKILL.md` with `name` and `description` front matter, plus a `references/` folder) and the conventions in `orc-skills/CONTENTS.md`.
   - **`SKILL.md`:**
     - when to use it: giving a node graph context; custom graphs; graph search over any predicate
     - the shape table: which library function for which need (neighbours, expand, ancestors and descendants, paths, subgraph, search signals, fuse, indexes)
     - the core pattern: a code node that searches and writes its own key, an LLM node that reads it
     - links to the references
   - **References:**
     - `references/code-node-search.md`: the pattern end to end, with E4's code node as the worked example
     - `references/indexes-and-embedders.md`: vector and late-interaction indexes, the host context keys, catch-up on read, the companions, loud failure and partial search
     - `references/learning-consumers.md`: how ORC's own learning system uses the same library (the learning ontology, description search, the domain penalty), so a reader knows what not to confuse with their own graph
     - `references/testing.md`: fake embedders, running a sheet with a fake provider, asserting on the prompt
   - Add the skill to `orc-skills/CONTENTS.md`.
   - **Style:** present tense, describing what the system does; short sentences; every example uses public names you found in the source; no history, slice numbers or "new".
4. **Refresh** `orc-skills/orc-researcher-pattern-reuse` and `orc-skills/orc-repl-researcher`: grep them for anything that contradicts the separated design (deleted functions, `components/ontology` paths, the old ColBERT service, `:self-learning?`, authored `:context`), and fix it.

## TDD
1. The context-carries-host-keys check.
2. E4's main test.
3. The failure test.
4. The partial test.

Run each red before its code exists. These are tests over existing behaviour, so a test green on its first run is a finding: report it, and check it can fail by breaking the code node.

## Environment and runs
- **Focused tests:** a script run with `clojure -M:dev:test` that requires your test namespace and calls `clojure.test/run-tests`, then `(shutdown-agents)` and `System/exit`.
- **Lint:** `./scripts/lint.sh` (exit 0) and `bb scripts/lint_no_private_ontology_requires.bb`. Your test and code use only public library namespaces.
- **Not your job:** do not run the poly suite or a wide sweep.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`.
- **JVMs:** one at a time, and leave none running.
- **No model calls.** No test may call a real model unless gated as described; do not run the live variant yourself.

## Do NOT touch
- `specs/*.allium`, `docs/ontology-separation/**`, the library checkout and other repositories.
- Production code: if the host-keys check fails, stop and report.

## Report back
1. Files created or changed.
2. Test outputs, pasted, and red-to-green per test.
3. The seam you used to run the sheet, and why it is the highest public one.
4. The skill's file list, with one line each.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test.
