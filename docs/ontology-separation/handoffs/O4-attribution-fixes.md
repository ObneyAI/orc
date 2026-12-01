# Handoff: ORC slice O4 (ORC uses the library's reads where it works around them)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o4`, branch `slice/o4-attribution-fixes`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## The rule (decided by the user)
For each place ORC works around the ontology library, ask whether it is ORC-specific or something any general ontology needs:
- If the library already does it, ORC uses the library.
- If it is ORC-specific, it stays as ORC policy built on library calls.

This slice fixes the places where the library already has the read. ORC's behaviour must stay identical; only the reads change. Library API: `/Users/darylroberts/Desktop/Code/ontology-orc-support/src/ai/obney/ontology/interface.clj` (read the docstrings). ORC code: `components/ontology-service/src/ai/obney/orc/ontology/core/{logic,queries,read_models}.clj`.

## Fix these
1. **Walk-down children.** `get-narrower-concepts` (`logic.clj`, the `tree-class:` branch) reads the instance links, then one concept per link, and `learning-parent-family-concepts` reads the family links, then one concept per link. Use one relationship read plus one batch read (`get-concepts` with `:ontology-id` and `:uris`), and `get-concepts` with `:broader-uri` and `:class` for the families. The same children result.
2. **Harvest's climb to the top behaviour.** `queries/nearest-abstract-behavior` walks `skos:broader` with one point read per hop (`logic/learning-behavior-parent-id`). Use the library's `ancestors` over `skos:broader`, and pick the same behaviour main's walk reached. Main followed the first behaviour parent up to the top, and a behaviour has at most one behaviour parent today, so that is the deepest behaviour ancestor. If you find a behaviour with several behaviour parents, stop and report.
3. **The legacy whole-tenant children read.** `get-narrower-concepts`' non-`tree-class:` branch calls `logic/get-concept-map`, which reads every concept in the tenant and builds an O(n²) map. Find every caller that can reach that branch. If none can in production, remove the branch and `get-concept-map`, with tests proving they are unreachable. Otherwise replace them with a scoped read (`get-concepts :broader-uri`).
4. **The per-hit family re-read in description search.** `family-candidate?` re-reads each search hit's concept to learn whether it is a domain family, although the search hit is already a concept record. Use the record's class (`:entity-type`) and label, with the same discriminator. Keep the fail-closed behaviour for a hit whose record lacks them.
5. **Not-yet-described targets.** Link endpoints are created as placeholder concepts whose label equals the bare id (`logic.clj`, around the `endpoint-ops` in the learning operations). Readers then infer "not yet described" from label equal to id (`family-concept-id` and friends). Mark the state explicitly instead, with an attribute the placeholder carries (for example `:described? false`, cleared when the target gets its description), and read that. Readers must give the same answers for every existing target. Cutover and replay must produce the same marker.
6. **The retired Python-bridge shims.** `granularity-name`, `normalize-search-result` and the JSON round trip in `description-row` exist because the old ColBERT service sent values through a Python bridge. Remove them, keeping every search row's shape and values identical: the same keys, the same keyword or string types that consumers read. Grep the consumers.

## Tests (red first where a read count or a marker is new)
- For 1, 2 and 4: a test that counts library calls (with `with-redefs` on the `ai.obney.ontology.interface` vars, as `learning_live_path_test.clj` does) and asserts the new, fixed count. It must be red before the change.
- For 5: the marker is present on a placeholder and cleared on description, and the readers' answers are unchanged.
- For 6: a search row's exact shape and values, before and after.
- Existing suites stay green, unchanged: `walk-down-classifier-test`, `rs7-domain-family-merge-test`, `learning-family-reads-test`, `learning-nearest-families-test`, `el4-harvest-test`, `classifier-test`, `learning-description-search-test`, `search-descriptions-shape-test`, `learning-cutover-test`, `learning-replay-parity-test`, `separation-goldens-test`.

## Runs (focused only)
- Your tests and the suites above, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back
1. The diff.
2. For each of the six: the before and after reads, and the evidence that behaviour is unchanged.
3. Red, then green, with outputs.
4. Lint output.
5. Anything you could not confirm or chose not to change, and why.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
