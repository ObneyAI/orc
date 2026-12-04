# SS-3 — Classifier + minting + harvest + seeds vertical

> **Blocked by:** SS-2. **Blocks:** SS-4.

## Goal (tracer bullet)

Move the R-Inject classifier surface and the emergence loop into
`self-improving`: `classify-task` / `classify-behaviors` (walk-down included),
`assign-task-class`, `mint-behavioral-subtree`, harvest, the seed corpus +
resources, anti-recency, tree-class judge averages, and the orc-service-facing
wedge's resolve strings — ending with a REAL `:auto-classify? true` run
working end-to-end from the new component.

## Read first

- README design memo (tendrils section + risk #1 — this slice is where it bites)
- `components/ontology/src/ai/obney/orc/ontology/core/task_classifier.clj`
  (whole file — note its own `requiring-resolve` of
  `interface/search-descriptions` to break a load cycle; search-descriptions
  moved in SS-1, so this resolve now crosses components by string)
- `core/harvest.clj` (whole), `core/seeds.clj` (whole) +
  `components/ontology/resources/seeds/*`
- ontology `core/todo_processors.clj` remains: on-trace-evaluated 138,
  threshold check 231, enrich-tree-class 323 (all move here)
- `orc-service/core/todo_processors.clj:138-310` (the wedge:
  maybe-auto-classify-and-set-context, every resolve string, the
  `:ontology/assign-task-class` + `record-tree-class-description` dispatches)
- `orc-service/core/rlm_sandbox.clj:560-700` (mint-behavior!, the
  minted-event read-back :661, the cycle comment :688)
- `orc-service/core/sandbox_tools.clj` (S19 tools incl. classify-task /
  classify-behaviors) + `orc-service/core/runtime.clj:16-32,311`
  (task-classified event query — event-NAME coupling, no code change needed)
- Tests: ontology `r05a/r05b/r05c/r05d/r07/r02`, `el3` (orc-service side),
  `el4_harvest_test`, `seeds_test`, `tree_class_hierarchy_test`,
  `walk_down_classifier_test`, `classifier_test`; orc-service `cv2`,
  `r_inject_classifier_context_test`, `r05b_wedge`, `r05c_mint`

## Exact change

1. Move whole files: `task_classifier.clj`, `harvest.clj`, `seeds.clj` +
   ALL of `resources/seeds/` (both corpora — the discovery patterns are
   corpus content; rlm_discovery keeps access via the SS-4 seam, and until
   SS-4 lands via a direct declared dep — see step 6).
2. Move schemas (names verbatim): events `task-classified` 434 /
   `behavioral-subtree-minted` 478 / `anti-recency-rejection` 510 (if not
   already in SS-1's cluster — verify, don't double-move); commands
   `assign-task-class` 1244 / `mint-behavioral-subtree` 1288 /
   `record-anti-recency-*` (verify SS-1 placement first).
3. Move handlers `assign-task-class` (commands.clj:1052) and
   `mint-behavioral-subtree` (:1112); move ontology todo_processors'
   remaining processors (on-trace-evaluated, threshold check,
   enrich-tree-class) and read models `tree-class-judge-averages` 1873.
   After this, ontology's `core/todo_processors.clj` should be EMPTY or
   near-empty — delete it if empty; root-cause anything left.
4. New interface exports: `classify-task`, `classify-behaviors`,
   `build-task-signature` (PROMOTED to the interface — orc-service
   todo_processors.clj:196 currently resolves it from `core.*`, past the
   interface; fix the violation, don't preserve it), `seed-baseline-corpus!`,
   `baseline-seeds`, `ontology-discovery-patterns`,
   `get-tree-class-judge-averages`, `get-tree-class-for-sheet`.
5. **Wedge string updates (same slice)**: every `requiring-resolve` string in
   `orc-service/core/todo_processors.clj` (:149,191-196) and
   `rlm_sandbox.clj` (:695-699) that targets a moved symbol → the new
   interface ns. `sandbox_tools.clj`'s classify tool bindings likewise.
   `runtime.clj` needs NO change (event-name coupling only — assert this in
   review, don't assume).
6. Until SS-4's seam lands, `rlm_discovery.clj:54,681` (seeds require +
   `ontology-discovery-patterns` call) must keep working: switch the require
   to the new INTERFACE fn and add `orc/self-improving` to
   `components/ontology/deps.edn` **temporarily, marked with a
   removal-in-SS-4 comment** — OR pull SS-4's injection seam forward into
   this slice if the temporary wrong-direction dep is unacceptable (it
   creates ontology→self-improving→ontology; Polylith tolerates interface
   cycles poorly — PREFER pulling the seam forward; decide at
   implementation with the orchestrator, report the call).
7. Move the test files listed above to their owning side; orc-service wedge
   tests stay in orc-service but their test classpath needs the new brick
   (they run under the `orc` umbrella per workspace.edn — verify they still
   compose).

## TDD cycle list

1. RED: relocated `r05b_classify_behaviors_test` through the new interface.
   GREEN: task_classifier move + search-descriptions resolve-string fix.
2. RED: relocated `seeds_test` + `el4_harvest_test`. GREEN: seeds + harvest.
3. RED: orc-service `r_inject_classifier_context_test` against the updated
   wedge strings (this is the test that catches risk #1 — run it WITHOUT
   stubs at least once).
4. RED: `r05c_mint_sandbox_test` — mint-behavior! dispatch + read-back.
5. REFACTOR: the step-6 decision executed cleanly; `clj -M:poly test`.

## Do NOT touch

- Event/command keyword names (`:ontology/assign-task-class` etc. keep the
  `:ontology` prefix — permanence ruling).
- `rlm_discovery.clj`'s `:auto-classify?` semantics and `discovery_tree.clj`
  (SS-4), beyond the step-6 minimum.
- orc-service's `runtime.clj` event query.
- The evolutionary spine (central_evolver, subbehaviors, skeleton, cascade).
- `/tmp`, running builds, live stores.

## Live QA

- A REAL `:rlm {:auto-classify? true :recursive? true}` execution (small
  task, live model): watch the wedge resolve classify-task from the NEW
  interface, `:ontology/task-classified` land, the prepend appear in the
  Phase-1 instruction, and the sidecar trace write.
- A REAL `(mint-behavior! ...)` from a sandbox session; verify the minted
  behavior surfaces in a follow-up `classify-behaviors`.
- `clj -M:poly test` full pass.

## Handoff dependencies

- Blocked by: SS-2. Blocks: SS-4 (and note the step-6 coupling decision
  hand-off to SS-4).
- `/inspect-orc` after the slice, before commit — adversarially: grep for
  any remaining `requiring-resolve` string naming
  `ai.obney.orc.ontology.*` symbols that moved.

## Disciplines (verbatim — from the global Core)

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never
  horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive
  refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this. *(In this repo: `/inspect-orc`.)*
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
