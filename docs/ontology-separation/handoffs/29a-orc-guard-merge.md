# Handoff: slice 29a (ORC: classification guards merge through the library's helper)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
Delete ORC's own guard composer. A checkpointed researcher classification commit merges its guards with the ontology library's merge helper instead, with **identical decisions**.

## What exists
- **`commit-researcher-classification`** (`components/orc-service/src/ai/obney/orc/orc_service/core/commands.clj`) runs each prepared effect's handler: a domain-child mint, claim deltas, an injection record, and the classification outcome.
  - It concatenates their events, then merges ORC's campaign fence (`logic/researcher-classification-commit-cas`) with each effect's guard through `logic/compose-researcher-classification-cas`.
  - That composer, and its helper `cas-filter-events`, live in `orc-service/core/logic.clj`.
- **The library's helper** is `ai.obney.ontology.grain/merge-guards` `[& guards]`. It returns one guard that rejects exactly when at least one input would. Each input is evaluated against its own view (types, tags, read position, as-of, limit, order), and the result can be merged again. On an invalid input it returns an anomaly.
- **orc-service does not depend on the library.** It reaches ontology functions through capabilities: `(integrations/capability :ontology :get-description)`, registered in the capability map near the end of `components/ontology-service/src/ai/obney/orc/ontology/interface.clj`.
- **The orchestrator's tests:** `components/ontology-service/test/ai/obney/orc/ontology/classification_guard_merge_test.clj`, **red now**.
  - It checks that the `:ontology :merge-guards` capability exists.
  - Its merge must decide as ORC's former composer did, a copy of which is kept in the test as the oracle, on 500 generated guard and event sets.
  - The composer and `cas-filter-events` must no longer exist.

## Design you must follow
1. **ORC's ontology interface exposes `merge-guards`,** a forwarding function to the library's helper, and registers it as the `:ontology :merge-guards` capability.
2. **`commit-researcher-classification`** merges the fence and the effects' guards with `(apply (integrations/capability :ontology :merge-guards) guards)`. An anomaly from the merge is returned as the command's result. Do not catch and ignore it.
3. **Delete** `compose-researcher-classification-cas` and `cas-filter-events`, and any reference to them. Grep the whole workspace, docs included, and update docs that describe the composer.
4. **Change nothing else.** Events, the fence, effect order and outcomes stay the same.

## Tests
- Make the orchestrator's test green without editing it.
- Run the classification flows that commit through this command:
  - `rs3_domain_child_durable_test`
  - `checkpointed_researcher_test`
  - `bounded_campaign_operations_test`
  - `researcher_effect_claim_test` (5 known baseline failures in `det-e2e-272-indeterminate-generated-child-rejoins-one-stable-tick`; report any change)
  - `rs3_domain_child_birth_test`
  - `rs5_domain_child_chain_test`
- Use a runner run with `clojure -M:dev:test -i <runner.clj>`. Your runner must `require` `ai.obney.orc.orc-service.core.logic` before the test namespace, so the absence test sees it loaded.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-29a`, branch `slice/29a-guard-merge`. Work only there and **do not commit**.
- **Lint:** `sh scripts/lint.sh` must exit 0.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `docs/adr/`, any `.allium` file, the harness, frozen fixtures, goldens, the oracle, the lib, `scripts/`, and the orchestrator's test.
- Never weaken a test. If an existing test's result changes, find the root cause and report it.

## Live QA the orchestrator will run
- The integrated arc gate.
- A mutant in which the commit ignores one effect's guard.

## Report back
1. Files changed.
2. Every reference removed.
3. Runner and lint output, pasted.
4. Red-to-green, honestly.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: every reader must return exactly what it returns today, on every fixture and every live path. Only the source changes. Any other observed change is a defect.
