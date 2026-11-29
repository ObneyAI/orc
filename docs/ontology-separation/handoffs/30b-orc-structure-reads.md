# Handoff: slice 30b (ORC: the structure reads come from the learning ontology's links)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
Three reads of the old managed graphs move to the learning ontology's links, through the ontology library's public API, with **identical answers**:
- the walk-down classifier's children of a tree class;
- the behaviors that compose into a structural context, which `classify-behaviors` puts first;
- the harvest's walk from a classified behavior to its top-most ancestor.

The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant BehaviorsAreEntities
        -- A behavior is its own target, never a feature of a shape. It composes
        -- into any number of shapes, tree classes and observed trees alike, and
        -- a shape may be composed by any number of behaviors. An observed tree
        -- is an instance of at most one tree class. Hierarchy between targets
        -- is broader and narrower within the one learning ontology. These links
        -- are added as decisions state them and are not removed by a later
        -- decision that omits them, except that an observed tree moved to
        -- another tree class is an instance of the new one only.
```

## What exists (with references; read them)
All of these live in `components/ontology-service/src/ai/obney/orc/ontology/core/`.
- **The learning links (slice 29b):**
  - An observed tree `learning-target:tree-fingerprint:<fp>` is `learning:instanceOf` `learning-target:tree-class:<parent>` when its body has `:parent-tree-id`.
  - A behavior `learning-target:tree-fingerprint:<b>` is `learning:composesInto` `learning-target:tree-class:<s>` for each `:composes-into` id.
  - Each `:behavioral-subtree-ids` behavior of an observed tree composes into `learning-target:tree-fingerprint:<fp>`.
  - A behavior is `skos:broader` its `:parent-behavior`'s target.
  - The URI parser is `logic/learning-target-uri->target-id` (slice 30a).
- **The walk-down children** (`logic.clj`, `get-tree-class-children`, about line 4423).
  - It reads the narrower concepts of the managed `tree-class:<parent>` through the `:get-narrower-concepts` capability, and drops families with `non-family-child?`.
  - For each child it reads the `:tree-class` description, then the `:tree-fingerprint` description, and returns `{:target-id :scope :description}`.
  - In the managed graph a tree class's narrower concepts are its observed trees and its families, so after the family filter the children are its observed trees.
- **`classify-behaviors`** (`logic.clj`, around `filtered (if structural-context ...`).
  - It reads `(get-in (get-concept-map ctx) ["tree-class:<context>" :composed-by])` and puts candidates whose `behavioral-subtree:<id>` is a composer first. It only reorders and drops nothing.
  - The managed `tree-class:<context>` conflates the tree class and the observed tree of that id, so its composers are the behaviors composing into either.
- **`nearest-abstract-behavior`** (`queries.clj`, about line 784).
  - It starts from `latest-classified-behavior-id`, which reads events.
  - It walks `:broader` through `behavioral-subtree:` URIs in the whole-tenant concept map, guards against cycles, and returns the top-most id.
  - With no parent it returns the starting id as recorded (a UUID). After any step it returns a **String**, because `subs` makes one. Preserve that exactly; the harvest's mint identity uses `(str ...)` of it either way.
- **The orchestrator's tests:** `components/ontology-service/test/ai/obney/orc/ontology/learning_structure_reads_test.clj`, **red now** (it names `logic/structural-composers`, which does not exist yet).
  - It compares the three reads on the live path with the same reads from a fresh store that holds only ORC's records replayed into the learning ontology, with no managed graph.
  - Its context starts **no** todo processors, so the managed graph, which is projected by processors, stays empty there. Both tests are red today for that reason as well as the missing function, and they turn green once the reads use the learning ontology, which is written in the same append.
  - The parity check against the managed graph's answers is the existing flow tests below, which start the projecting processors.

## Design you must follow
1. **`get-tree-class-children`.** Its children are the sources of incoming `learning:instanceOf` on `learning-target:tree-class:<parent>`, which are observed trees.
   - Keep the family filter, the description reads, the scope choice, the return shape, and the failure behaviour, where a failed lookup drops the child.
   - Recursion keeps treating a child's id as a tree-class id, exactly as now.
2. **Extract `logic/structural-composers` `[ctx structural-context]`** returning the set of behavior ids that compose into `learning-target:tree-class:<context>` **or** `learning-target:tree-fingerprint:<context>`: incoming `learning:composesInto`, in the id types the targets carry.
   - `classify-behaviors` puts the candidates whose `:document-metadata :target-id` is in that set first, as now, with the same ordering and dropping nothing.
   - Compare ids by their string form, so a UUID and its string match, as the managed URIs did.
3. **`nearest-abstract-behavior`** walks `skos:broader` from `learning-target:tree-fingerprint:<behavior>` through targets that are behaviors, with the cycle guard kept.
   - It returns the starting id unchanged when there is no parent, and the top-most ancestor's id **as a String** after any step.
4. **Use only the library's public API** (`ai.obney.ontology.interface`: `get-relationships` with `:concept`, `:property` and `:direction`, or `neighbours`, `get-concept-by-uri`).
   - A tenant with no learning ontology yet reads as empty, as slice 30a's `learning-read` helper does. Reuse it.
5. **Leave everything else alone:** `nearest-families`, `family-concept?`, the generic whole-tenant views (`get-concept-map`'s other callers, `full-export`, `concept-statistics`, `build-concept-graph`, `preload-ontology-cache!`), and the managed-graph writes. Remove the `:get-narrower-concepts` capability's use in this path. Keep the capability itself registered if other callers use it, and grep to check.

## Tests
- Make the orchestrator's tests green without editing them.
- Run the flows that use these reads:
  - `walk_down_classifier_test`, `el4_harvest_test`, the `classify-behaviors` and r05d tests (grep), `rs3`/`rs5` domain-child tests
  - `checkpointed_researcher_test` (2 known baseline failures) and `researcher_effect_claim_test` (5 known baseline failures in `det-e2e-272`)
  - the learning namespaces
- **A test may fail because it builds managed-graph structure directly** instead of through ORC's commands. That is the expected gap: report each with its file and line, and do not edit it.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-30b`, branch `slice/30b-structure-reads`. Work only there and **do not commit**.
- **Runner:** `clojure -M:dev:test -i <runner.clj>`.
- **Lint:** `sh scripts/lint.sh` must exit 0.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `docs/adr/`, any `.allium` file, the harness, frozen fixtures, oracle, goldens, the lib, `scripts/`, the orchestrator's test, and every existing test's assertions.

## Live QA the orchestrator will run
- The integrated arc gate.
- Mutation tests:
  - children read from incoming `skos:broader`
  - composers from only one of the two forms
  - the walk stopping after one step
  - a UUID returned after a step

## Report back
1. Files changed.
2. Each read's new query.
3. Runner and lint output, pasted.
4. Every test failing because of a managed-only fixture.
5. Red-to-green, honestly.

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
