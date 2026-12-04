# Handoff: ORC slice 43e (claim identities sort in creation order)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Goal
ORC orders a target's claims by support, and breaks ties by claim identity:

```clojure
(sort-by (juxt (comp - :support) :claim-id) claims)   ; logic.clj, read-models-by-earned-support
```

That order is load-bearing. The reranker sees the first three claims in it, and the Living Description lists claims in it.

Before the separation, a claim's identity was `<event-id>#<position>`, and the event id is a time-ordered (version 7) UUID. So the tie order was creation order. The separation computes a new claim's identity before commit, as a name-based UUID of target, command and position (`logic/derived-claim-id`, `logic/derived-claim-ids`). That identity sorts in no particular order, so equally supported claims now come out in an arbitrary order. A side-by-side run of main and the branch found it.

**The change:** a new claim's identity becomes a version 7 layout UUID string that sorts in creation order:
- **bits 127–80** (48 bits): the deciding command's `:command/timestamp`, as epoch milliseconds;
- **bits 79–76:** the version nibble `7`;
- **bits 75–64** (12 bits): the delta's position in the decision. Throw `ex-info` naming the position if it is 4096 or more; a decision never carries that many deltas;
- **bits 63–62:** the RFC 4122 variant `10`;
- **bits 61–0:** taken from a SHA-256 hash of the same name string the current derivation uses (`"claim:" granularity ":" (pr-str target-id) ":" command-id ":" idx`).

New signatures (the timestamp is the command's `:command/timestamp`):

```clojure
(derived-claim-id granularity target-id command-id command-timestamp idx)    ; => UUID string
(derived-claim-ids granularity target-id command-id command-timestamp deltas) ; => vector aligned with deltas, nil where a delta adds no claim
```

- The timestamp may be a `java.time.OffsetDateTime` (what Grain's `time/now` gives), a `java.time.Instant`, or a `java.util.Date`.
- The same command id, timestamp, target and position must always give the same identity.
- Update the one call site, in `components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj` (the `:claim-ids` of `:living-description/claim-deltas-recorded`). It passes `(get-in ctx [:command :command/timestamp])`.
- Change nothing else: no ordering function, no reader, no migrated identity.

## What exists (written by the orchestrator, do not edit)
In `components/ontology-service/test/ai/obney/orc/ontology/learning_live_path_test.clj`:
- `claim-identities-sort-in-the-order-claims-are-created`: later decisions sort after earlier ones; within one decision, identities sort by position past the ninth; the same command gives the same identity; a migrated `<v7-event-id>#0` identity sorts by time among new ones.
- `equally-supported-claims-keep-the-order-they-were-created-in`: six decisions, each adding one equally supported strength. Ordered by claim identity, and in the Living Description, they are in creation order.
- `claim-identities-are-known-before-commit` now passes the timestamp.

In `learning_cutover_test.clj`, one fixture now calls `derived-claim-ids` with a timestamp.

Today these give 2 failures and 3 arity errors (`RESULT {:test 20, :pass 133, :fail 2, :error 3}`).

## TDD
1. Run the focused namespaces and see the 2 failures and 3 errors.
2. Implement the derivation; all green.

## Runs
- **Focused:** `learning-live-path-test`, `learning-cutover-test`, `learning-read-path-test`, `learning-representation-test`, `learning-target-lifecycle-test` and `consolidator-claim-path-test`, through `clojure -M:dev:test` with a small runner script (a `clojure.test/run-tests` over those namespaces) that you delete afterwards.
- **Lint:** `./scripts/lint.sh` (exit 0).
- **Files:** temporary files only under the worktree, in a directory you delete afterwards. Never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running. macOS has no `timeout` command; do not use it.

## Do NOT touch
`specs/**`, `docs/ontology-separation/**`, the orchestrator's test files, the library checkout, other repositories.

## Report back
1. The diff.
2. Red, then green, with outputs.
3. Lint output.
4. Anything you could not confirm, and any other caller of the two functions you found.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
