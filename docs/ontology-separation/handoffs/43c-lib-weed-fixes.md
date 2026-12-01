# Handoff: ontology-library slice 43c (fixes from the whole-spec review)

You are a fresh implementation agent in the **ontology library** (Clojure, on Grain). The worktree is `/Users/darylroberts/Desktop/Code/ontology-sep-43c`, branch `slice/43c-lib-weed-fixes`, already checked out. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Goal
A whole-spec review of `specs/ontology.allium` against the code found these defects. The orchestrator has already tended the spec and written the red tests.

**1. A `skos:narrower` relationship skips graph validation.**
- `create-relationship!` with predicate `"skos:narrower"` records the link, which reads as the `skos:broader` link with its endpoints swapped (`put-edge` in `core/state.clj` canonicalises it).
- But `validate-graph!` (`core/commands.clj`) finds the edges to check through `affected-relationship-keys`, which uses the raw event's `edge-key`, still keyed `skos:narrower`. The candidate state's `:edges` map is keyed canonically, so the lookup misses, and `validate-relationship!` and the constraint checks are skipped. The hierarchy-cycle probe also looks in the raw orientation and misses.
- **Result:** a narrower link that closes a cycle, names a missing concept, or reaches another ontology is accepted. The equivalent broader link is refused.
- **Fix the cause:** validation must see the canonical edge a relationship write produces, for every predicate whose view is canonicalised. Do not special-case the tests.
- Spec, verbatim: `LinkConcepts` requires both endpoints, a registered policy, no self-link, same ontology unless cross-ontology, and `hierarchy_remains_valid`; `@invariant HierarchyConsistency`.

**2. `export-turtle` is defined twice in `src/ai/obney/ontology/interface.clj`.** The second definition, with a one-line docstring, wins, so `(doc export-turtle)` loses the format description. Keep one definition, with the full docstring.

**3. Search `:weights` accepts any keyword and silently ignores names that are no signal.** A typo such as `:lexcial` does nothing. The weight keys are signal names: `:lexical`, `:graph`, `:embedding`, `:late-interaction`. Any other key is refused with an `incorrect` anomaly naming it, like any unknown request key (UnsupportedFieldsAreRejected). The `search` docstring lists all four signals as weight keys.

**4. Docstrings and the usage guide that contradict the code.** Fix the words to say what the code does, in plain present tense:
- `update-class!` and `update-predicate!`: the `:violations` rules also include `:cross-ontology` and `:hierarchy-cycle`.
- The index catch-up docstring says a new generation is written "only when something changed". `append!` records a checkpoint change even when no entry differs, and `rebuild!` writes when only the checkpoint moved (`core/index_layer.clj`). Say what happens.
- `export-snapshot`: `:ttl-output` is the N-Triples text and `:checksum` is its SHA-256. Turtle is `export-turtle`'s `:turtle-output`.
- `grain/prepare`'s docstring and `docs/usage.md` ("Prepared batches and merged guards"): list what takes the whole-ontology guard, as the tended spec says (verbatim): "Predicate registration, schema changes, ontology metadata updates, imports that resolve by label or by meaning or carry schema records or raw statements, and any write pinned to an expected revision conflict with every concurrent change to their ontologies. Every footprint also conflicts with a concurrent predicate registration, schema change or ontology metadata update."

## What exists (written by the orchestrator, do not edit)
- `test/ai/obney/ontology/narrower_link_validation_test.clj`: a narrower link is refused wherever its broader link would be (cycle, missing endpoint, another ontology), recording nothing; a valid narrower link reads as its broader link.
- `test/ai/obney/ontology/search_weights_test.clj`: an unknown weight key is refused by name; all four signal names are accepted.
- `specs/ontology.allium` and `specs/test-coverage.json`, tended and passing.

## Confirmed red (the orchestrator's run before this brief)
- `a-narrower-link-is-refused-wherever-its-broader-link-would-be`: in all three cases the broader form is refused (`incorrect`, `not-found`, `incorrect`) and the narrower form returns no anomaly and advances the revision (3 to 4, 4 to 5, 5 to 6).
- `a-weight-for-a-name-that-is-no-signal-is-refused-naming-it`: `{:weights {:lexcial 2.0}}` returns ordinary results.
- `a-valid-narrower-link-reads-as-its-broader-link` passes already. It guards behaviour the fix must keep.

## Read first
- `core/commands.clj`: `validate-graph!`, `affected-relationship-keys`, `validate-relationship!`, `create-relationship-change`
- `core/state.clj`: `put-edge`, `edge-key` and how views are canonicalised
- `core/constraints.clj`: what the constraint checks read
- `core/schemas.clj` (the search schema), `core/operations.clj` (`search`), `interface.clj`

## TDD order (one test at a time: see it red, make it green, then the next)
1. `a-narrower-link-is-refused-wherever-its-broader-link-would-be`. Check `a-valid-narrower-link-reads-as-its-broader-link` stays green.
2. `a-weight-for-a-name-that-is-no-signal-is-refused-naming-it`.
3. Items 2 and 4, which are words and a duplicate definition.

## Runs
- **Focused:** `clojure -M:test ai.obney.ontology.narrower-link-validation-test ai.obney.ontology.search-weights-test ai.obney.ontology.boundary-test ai.obney.ontology.search-test`.
- **At the end:** `./scripts/lint.sh` (0 findings) and `python3 scripts/check_obligations.py` (pass). Do not run the full suite; the orchestrator runs it once, after inspection.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
`specs/**`, the orchestrator's tests, other worktrees and repositories.

## Report back
1. Files changed.
2. The root cause of item 1 as you confirmed it, and the fix: which predicates it covers and why.
3. Red to green per test, and the outputs.
4. Anything else in validation that read raw instead of canonical edges.
5. Spec divergences, classified, and anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
