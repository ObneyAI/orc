# Handoff: ORC slice 43h (a claim decision reads its target's claims in one read)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Goal
Every learning decision reads the target's stored representation: `read-representation` in `components/ontology-service/src/ai/obney/orc/ontology/core/read_models.clj`. Today it finds the target's claim relationships with `get-relationships`, then reads each claim with its own `ontology-lib/get-concept-by-uri`, so a decision costs one point read per claim the target holds.

On orc-dev, a claim decision on a target with 80–160 claims takes 65 ms median; on main it takes 0.3 ms. The cost grows with every claim. The extra time also changes which of ORC's unordered background writes lands first. A side-by-side run of main and the branch measured the effect: the next prompt misses the strength the researcher just learned in 6 of 8 branch runs, against 1 of 8 on main.

**The change:** `read-representation` reads all the target's claim concepts in one read: the library's `get-concepts` with `:uris` (and `:ontology-id`), introduced for this purpose. Each record it returns equals what `get-concept-by-uri` returns for that URI.
- Keep everything else the same: the target concept read, the relationship read, the shape and order of `:claims` (the order of the relationships, as today), and nil when the target has no concept.
- A claim relationship whose concept is missing is still skipped, as today.
- Change nothing else.

## What exists (written by the orchestrator, do not edit)
`components/ontology-service/test/ai/obney/orc/ontology/learning_live_path_test.clj`, `a-claim-decision-reads-its-targets-claims-in-one-read-however-many-it-holds`, counts the library point reads one claim decision makes: at four claims and at seventeen they must be equal. It is red today.

The library's `get-concepts` `:uris` filter is merged into the library branch that ORC uses through `:local/root` (`../ontology-orc-support`).

## TDD
1. Run the test and see it red.
2. Make it green.

## Runs
- **Focused:** `learning-live-path-test`, `learning-read-path-test`, `learning-representation-test`, `learning-target-lifecycle-test`, `learning-cutover-test`, `learning-replay-parity-test` and `consolidator-claim-path-test`, through `clojure -M:dev:test` with a small runner script you delete afterwards.
- **Lint:** `./scripts/lint.sh` (exit 0).
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running. macOS has no `timeout` command.

## Do NOT touch
`specs/**`, `docs/ontology-separation/**`, the orchestrator's test files, the library checkout, other repositories.

## Report back
1. The diff.
2. Red, then green, with outputs.
3. Lint output.
4. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
