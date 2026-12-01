# Handoff: ORC slice O1 (cache capacity: a large, configurable LMDB reservation)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-sep-o1`, branch `slice/o1-cache-capacity`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
Grain's LMDB cache (`ai.obney.grain.kv-store-lmdb`) defaults to a 10 MB map (`default-map-size`), a size for a short test fixture. A long-lived process outgrows it: every cache write then fails with "Environment mapsize reached".
- orc-dev starts its cache with the default unless its config names `:map-size` (`bases/orc-dev/src/ai/obney/orc/orc_dev/core.clj`, the `::cache` init key), and nothing names one.
- About 100 test files and development scripts construct `lmdb/->KV-Store-LMDB {:storage-dir … :db-name …}` with the default.
- Penny reserves 16 GiB for its read-model cache by default (configurable), and 8 GiB for isolated runtimes. The reservation is virtual: it costs nothing until used.

## The change
1. **orc-dev** reserves a large, configurable map by default: 16 GiB unless the config names `:map-size`. Name the default in one place, with a docstring saying what it is and why.
2. **Every LMDB cache ORC's tests and development scripts construct** reserves a large map, 8 GiB: `grain-test-utils` and every direct `->KV-Store-LMDB` construction under `components/*/test`, `bases/*/test`, `development/src`. Use one named value where the code can reach it (for example a public var in `components/grain-test-utils`'s interface, if a file can require it within the workspace's brick rules). Otherwise give the literal the same value, consistently. Check the Polylith rules with `poly check` before relying on a cross-brick require.
3. **Verify the reservation costs no disk:** start one cache with the 8 GiB map, write a few entries, and report `du -sh` of its directory and `ls -ls` of its data file. macOS APFS should keep the file sparse. If it does not, stop and report before changing everything.

## Tests (red first)
- A test that a cache built the orc-dev way, with no `:map-size` in config, survives writing more than 10 MB of entries. It is red today with "Environment mapsize reached". Find the closest existing orc-dev or grain-test-utils test file, or add one.
- A test that `grain-test-utils`' cache does the same.

## Runs (focused only)
- Your tests, and two or three existing test namespaces whose cache construction you changed, through `clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards.
- `clojure -M:poly check` if you add a cross-brick require.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, test logic beyond the cache construction line.

## Report back
1. The diff, summarised per file group.
2. The disk check.
3. Red, then green, with outputs.
4. Lint and `poly check` output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
