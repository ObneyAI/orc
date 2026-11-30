# Handoff: library slice 19a (PR readiness, before export fidelity)

You are a fresh implementation agent in the **ontology library** (`ObneyAI/ontology`), a standalone Clojure library on Grain. The worktree is `/Users/darylroberts/Desktop/Code/ontology-sep-19a`, branch `slice/19a-pr-readiness`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
The library branch has grown a large public API across many slices:
- prepared batches with combinable guards
- caller-chosen identifiers
- the relationship lifecycle and import options
- an OWL-lite schema with equivalences and immutability
- typed traversal with paths and subgraphs
- search with selectable signals and loud failure
- derived indexes with catch-up and a processor adapter
- the `Embedder`, late-interaction and `Reranker` protocols
- the `embed-djl` and `colbert` companions

Before its pull request, the branch must pass its own full verification. This slice does everything for that except export fidelity, slice 14, which waits on a decision; a short 19b re-runs verification after 14.

Four pieces:
1. **The mutation audit** (`scripts/mutation_audit.clj`) gains four mutants, each killed by an existing test: the footprint guard, the guard merge, the write-once rules, and checkpoint monotonicity.
2. **A documented contract the code breaks:** `neighbours` says a missing concept returns `incorrect`, but it returns `[]`.
3. **The developer docs** describe the public API the branch added.
4. **`scripts/verify-tests.sh`** runs green.

## What exists (written by the orchestrator, do not edit)
`test/ai/obney/ontology/traversal_more_test.clj`, `invalid-traversal-requests-are-rejected`, has a new assertion: `(o/neighbours ctx graph {:concept "urn:nowhere"})` is `incorrect`. It is red today.

## The change
1. **`neighbours` rejects a missing concept,** as its docstring says. The new traversals do the same (`require-concept!` in `core/operations.clj`). Change only `neighbours`; do not change `expand`, `ancestors` or `descendants`, which document no such rule.
2. **Mutation audit.** Read `scripts/mutation_audit.clj`. Each mutant names a test var and a map of var replacements; the audit runs the test without the mutant (it must pass) and with it (it must fail). Add four mutants. For each, find the existing test that should kill it; read the tests and the source first.
   - **`:footprint-covers-nothing`:** the footprint guard of a write ignores what the write read and changed, so an overlapping concurrent write is not refused. Replace the footprint computation in `core/footprint.clj` so the guard sees no overlap. Choose the test that proves overlapping writes conflict.
   - **`:merge-keeps-one-guard`:** `merge-guards` (`core/prepare.clj`) keeps only its first guard, so a refusal the second would cause is missed. Choose the merge test that proves either input's refusal refuses the merge.
   - **`:write-once-never-binds`:** the write-once rule (`constraints/write-once-violation`) never reports, so a fixed field changes. Choose the immutability test.
   - **`:checkpoint-moves-backwards`:** an index's checkpoint is stored even when it is older than the one held, so a catch-up can roll an index back. Find where the index store or catch-up enforces "never backwards" (`index_store.clj`, `core/index_layer.clj`), mutate exactly that check, and choose the test that proves monotonicity. If no test kills the mutant, **stop and report it**; do not write a test of your own for it.

   Run the audit (`clojure -Sdeps '{:paths ["src" "test"]}' -M scripts/mutation_audit.clj`) and paste its output: every control passes and every mutant is killed, the existing eight included.
3. **Docs.**
   - **`docs/usage.md`.** It has sections for creating and searching, writes and retries, relationship metadata, the lifecycle, the persistent read cache, committing with application events, schema and equivalence, and recipes. Check each against `src/ai/obney/ontology/interface.clj`, and add one short section for each of these public areas the guide does not yet cover:
     - prepared batches and merged guards: `grain/prepare` with chaining, and `merge-guards`
     - import options (`:on-existing`, `:on-deleted`) and the conflict report
     - search signals (`:signals`, `:on-signal-failure :partial`, `:signal-scores`, rerankers)
     - indexes: index definitions in the context, `catch-up-index!`, `index-status`, `index-processor`, and a vector index with an embedder
     - the companions: `embed-djl` and `colbert`, each with its own dependency root
   - **Style:** short sentences, present tense, runnable examples with only public names, no history and no slice numbers. Keep it a guide, not a reference: link the interface for the details.
   - **`docs/development.md`.** Describe the companions' tests and how `verify-tests.sh` runs them, and the mutation audit.
   - **`README.md`.** Its dependency block pins an old SHA. Leave the SHA (the release slice sets it), but add the companions' coordinates beside it in the same form, each with its `:deps/root`.
4. **Verification.**
   - Run `bash scripts/verify-tests.sh`. It regenerates files under `evidence/`, which are tracked; that is expected, so leave them changed.
   - If it fails, fix the cause, not the script, and report it.

## Read first
- `scripts/verify-tests.sh`, `scripts/mutation_audit.clj`, `scripts/check_obligations.py`
- `src/ai/obney/ontology/interface.clj` (the public API) and `src/ai/obney/ontology/grain.clj`
- `docs/usage.md`, `docs/development.md`, `README.md`
- `companions/embed-djl` and `companions/colbert`: their READMEs, `deps.edn` and tests
- the tests named above, to choose the killing tests

## Environment and runs
- **Focused:** `clojure -M:test ai.obney.ontology.traversal-more-test` for the `neighbours` change; then the audit; then `verify-tests.sh`, which runs the whole suite and the companions.
- **Checks:** `./scripts/lint.sh` (exit 0) and `python3 scripts/check_obligations.py` (pass).
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`.
- **JVMs:** one at a time, and leave none running (check each Java process's cwd with `lsof -p <pid> -a -d cwd`; only one whose cwd is this worktree is yours).

## Do NOT touch
- `specs/ontology.allium` and `specs/test-coverage.json`: report a problem, classified.
- The orchestrator's assertion.
- Other repositories.

## Report back
1. Files changed, and for each new mutant the replaced var and the killing test, with the audit output pasted.
2. The `verify-tests.sh` output, pasted in full, including the obligation and Allium lines.
3. What each new docs section covers.
4. Anything you could not do, with evidence.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test.

**Generality (library slices).** Examples and tests use non-ORC fixtures. No ORC vocabulary enters the library (P2).
