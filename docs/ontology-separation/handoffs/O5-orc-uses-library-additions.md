# Handoff: ORC slice O5 (ORC uses the library's new options instead of its workarounds)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o5`, branch `slice/o5-library-additions`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The ontology library (at `../ontology-orc-support`, read through `:local/root`) gained general options that ORC worked around. Read their docstrings in `/Users/darylroberts/Desktop/Code/ontology-orc-support/src/ai/obney/ontology/interface.clj` and `docs/usage.md`:
- `search` `:classes` and `:graph-options`;
- `get-concepts` / `get-concept-map` `:classes`, `:order` (`:uri`, `:oldest`, `:newest`), `:limit`, and `:uris` with `:ontology-ids`;
- `get-relationships` `:concepts`;
- `ai.obney.ontology.late-interaction/score-texts`.

ORC must use them where it works around them, with identical behaviour. ORC code: `components/ontology-service/src/ai/obney/orc/ontology/core/{logic,queries,read_models}.clj`.

## Change
1. **Description search's over-fetch.** `search-descriptions` (`queries.clj`) fetches 3× for a granularity filter and 2× more when excluding families, then filters. Narrow at the source with `search :classes` where the granularity maps to a learning class (read `learning_ontology.clj` for the classes, and how granularity maps to them). The over-fetch goes only where a class cannot express the filter; say which.
2. **Nearest families** (`logic.clj`, `nearest-families` and its helpers) composes late-interaction search, `expand` and `fuse` itself, with custom expand properties, decay and weights. Use `search` with `:graph-options` and the signal weights it needs. The ranking must stay identical: the existing nearest-ranking parity test (`learning_nearest_families_test` and the domain-family suites) guards it.
3. **The 50 most recent families.** `existing-domain-families` reads every family, then keeps the 50 most recent. Use `get-concepts` with `:class`, `:order :newest` and `:limit`.
4. **Relationships of several targets.** Wherever ORC reads `get-relationships` once per concept in a loop (grep; for example structural composers or family links), use `:concepts`.
5. **The domain penalty's score copy.** `penalty-model-rerank` (`logic.clj`) re-implements `score-texts` over the protocol. Use `ai.obney.ontology.late-interaction/score-texts`. The rerank results and the `:query-truncation` metadata stay identical: `domain_penalty_real_encoder_test` and `learning_domain_penalty_model_test` guard them.
6. **The unqualified concept lookup.** `:ontology/get-concept` with no ontology id (`queries.clj`, the `defquery :ontology get-concept`) reads every concept in the tenant to find one URI. Use `list-ontologies` and `get-concepts` with `:uris` and `:ontology-ids`, keeping the three outcomes: exactly one match gives the concept, several give nil, none falls back to the static vocabulary.

## Tests (red first where a count is new)
- For 1, 3, 4 and 6: count library calls, or concepts read, and assert the new bound. It must be red before the change.
- For 2 and 5: the existing parity and real-encoder suites stay green, unchanged.
- Existing suites stay green, unchanged:
  - `learning-description-search-test`, `search-descriptions-shape-test`, `classifier-test`
  - `learning-nearest-families-test`, `rs7-domain-family-merge-test`, `rs3-domain-child-birth-test`
  - `domain-penalty-real-encoder-test`, `learning-domain-penalty-model-test`, `el5-domain-penalty-test`
  - `o4-attribution-fixes-test`, `separation-goldens-test`, and the `:ontology/get-concept` query's tests (grep)

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back
1. The diff.
2. For each of the six: before and after reads, and the evidence that behaviour is unchanged.
3. Red, then green.
4. Lint output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
