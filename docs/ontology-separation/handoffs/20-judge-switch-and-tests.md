# Handoff: slice 20 (the learning-judge switch moves to evaluation; fix the broken harvest-body tests)

You are a fresh implementation agent. This brief is self-contained.

## Goal
Two independent changes. Both must be **behaviour-preserving**.

**A. Ownership of the learning-judge switch.** The switch decides whether evaluation runs its default **learning judges** (see "Learning judge" in the glossary). Today ontology-service owns its command, event, read model and fold, but its **only reader** is the evaluation service. Move ownership to the evaluation service under its own namespace:
- New command `:evaluation/set-learning-judges-enabled`.
- New event `:evaluation/learning-judges-enabled-set`.
- New read model `:evaluation/learning-judges-enabled`.
- The read model also folds **legacy** `:ontology/living-description-enabled-set` events, so existing history replays identically.
- Keep the **legacy command name** `:ontology/set-living-description-enabled` registered as a documented temporary alias that emits the new event. External code (orc-sessions) still sends it. Mark it clearly as legacy, pending the namespace slice's alias table and orc-sessions' migration.
- Remove the ontology-service command, event schema, read model, fold and interface reader.

**B. Five orc-service tests don't compile.** They alias `ai.obney.orc.ontology.core.queries` and call `harvest-body`, which now lives in `ai.obney.orc.ontology.core.logic`:
- `cv2_emitted_tree_enrichment_test`
- `cc6_cv2_claim_enrichment_test`
- `rr20_public_lifecycle_test`
- `rr20_selector_corroboration_ranking_test`
- `rr20_worked_pattern_outcome_shape_test`

Point them at the function's actual location so they compile and pass, without changing what they assert.

## Environment
- **Your worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-20`, branch `slice/20-judge-switch-and-tests`.
  - Work ONLY there.
  - **Do not commit.**
- **Reference docs** (read-only): `/Users/darylroberts/Desktop/Code/orc-ontology-separation/docs/ontology-separation/` (DECISIONS.md, especially D10; issues/20-orc-judge-switch-and-tests.md) and `/Users/darylroberts/Desktop/Code/orc-ontology-separation/CONTEXT.md`.
- **Running tests** from the worktree root: `clojure -M:dev:test -e "(require 'clojure.test '<ns>) (clojure.test/run-tests '<ns>)"`. One JVM at a time; leave none running.

## Read first (paths relative to the worktree)
- **ontology-service:**
  - `components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj` (around 1266: `set-living-description-enabled`)
  - `core/read_models.clj` (around 153-160)
  - `core/logic.clj` (around 11109-11121: the fold)
  - `interface.clj` (around 452-460)
  - `interface/schemas.clj` (around 826 and 1206)
- **evaluation-service:**
  - `components/evaluation-service/src/ai/obney/orc/evaluation/core/queries.clj` (around 311-371: reads `:ontology/living-description-enabled` through the read-model registry)
  - `core/todo_processors.clj` (around 657)
  - the evaluation command, read-model and schema namespaces, to follow their conventions
- **Tests that set the switch today** (in `components/evaluation-service/test/ai/obney/orc/evaluation/`): judge_attachment_scope_e2e, judge_async_command, rr17_trace_judge_evidence, assessment_lifecycle, node_performance, assessment_origin, rr31_judges_see_resolved_reads, judge_runtime, judges_are_behaviours, rr30_default_judge_dimensions.
- **The five broken orc-service tests** listed above, in `components/orc-service/test/ai/obney/orc/orc_service/`.

## TDD cycle list (one at a time)
1. A new evaluation test: with no switch event, learning judges are off. A new-name enable event turns them on; a disable event turns them off (red, then green).
2. A new evaluation test: a log containing only **legacy** `:ontology/living-description-enabled-set` events yields the same switch state (legacy replay).
3. A new evaluation test: sending the legacy command name produces the new event and the same effect (alias).
4. Move the readers (`queries.clj`, `todo_processors.clj`) to the evaluation-owned read model. The existing evaluation tests pass after updating them to send the new command name. Keep at least one test using the legacy name.
5. Remove the ontology-service command, event schema, read model, fold and interface reader. Grep the whole repo, including `bases/` and `development/`, for remaining references and fix or report them.
6. Fix the five orc-service tests' alias and target. All five compile and pass.

## Do NOT touch
- Any `.allium` file. The orchestrator owns specs; report any needed spec change.
- The arc worktree.
- Anything not needed for A or B.

Do not change judge behaviour, the default (off) or the effect of the switch.

## Live QA the orchestrator will run
- Re-run the new tests, all ten evaluation tests and the five orc-service tests.
- `clojure -M:poly test brick:evaluation-service`.
- Grep confirms no remaining ontology-service ownership.
- Check that legacy replay matches.

## Report back
1. Files changed.
2. Test output, pasted.
3. Every remaining reference to the old names, and why it remains.
4. Any spec change you believe is needed (the orchestrator will make it).
5. Anything surprising.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).

