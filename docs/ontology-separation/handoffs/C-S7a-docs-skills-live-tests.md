# Handoff: consolidation port S7a (docs, skills and the live tests)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-port-s7a`, branch `port/s7a-docs-skills-live-tests`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

## Why
The consolidation redesign has been ported from branch `feat/gepa-as-trees` onto this branch, slices S0 to S6. Its code, spec and glossary are here. Its documentation and live tests are not. Read the source with `git show <sha>` and `git diff <sha>^1 <sha> -- <paths>` in this repository.

## The change
1. **Docs.** Bring this branch's docs in line with what the code does now, using the source's doc changes as the starting text:
   - the doc hunks inside the code merges: `b48a3b051`, `c69689018`, `8bc859e75`, `ed6a38b19`, `c844500d4`, `29cb741b2`;
   - the doc-only merges `24119010a` and `057778c08`.

   Files they touch include `docs/SELF-IMPROVING-LOOP.md`, `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md`, `docs/LIVING-DESCRIPTIONS.md`, `docs/EVALUATION-COMPONENT.md`, `docs/JUDGE-ARCHITECTURE.md` and `docs/ORC-SERVICE-GUIDE.md`; list every file each merge touches with `--stat`.

   On this branch, with no exceptions:
   - names are `:living-description/*`, `:classification/*`, `:harvest/*`, `:evaluation/*` (`components/orc-service/src/ai/obney/orc/orc_service/core/names.clj` lists them);
   - the learning setting is evaluation's switch, `:evaluation/set-learning-judges-enabled`;
   - descriptions live in the tenant's learning ontology (`docs/ontology-separation/` and `specs/ontology.allium`, contract `LearningOntology`);
   - tree summaries are learning targets of class `learning:Workflow` and are not description-search documents;
   - a chosen run the model call cannot represent is left out whole and recorded;
   - GEPA-as-trees does not exist here. Drop or rewrite any text about it, for example the gepa half of request mode and `build-judge-workflow!`.
2. **Skills.** The skills that ship with ORC are under `orc-skills/` in this repository; ignore `.claude/skills`. Where the source changed skill text under `.claude/skills/orc-evaluate` or `orc-optimize`, or a reference such as `orc-researcher-pattern-reuse/references/evidence-and-promotion.md`, make the equivalent change in the matching `orc-skills/` file if one exists. Read each `orc-skills` skill that covers judges, consolidation, Living Descriptions or optimization, and correct what the redesign made wrong:
   - the learning setting;
   - what counts toward consolidation;
   - request modes;
   - tree tracking;
   - the evidence fact share.
3. **Live tests.** Port `3b742b4c4`'s changes to `real_llm_living_description_e2e_test.clj`:
   - `configure-learning!` turns the setting on;
   - `judged-observation!`;
   - the new `det-e2e-103`, a judged node-instance consolidation.

   Also port its change to `development/src/.../live_test_runner.clj`. Rename to this branch's names. Its `real_llm_gepa_e2e_test.clj` change is about GEPA-as-trees: do not port it, and say so. Confirm each live namespace loads. Do not run the live tests: they need real keys, and the orchestrator runs them.

## Writing rules (the user's)
- Docs and skills state what ORC does, in plain present tense. Never "now", "no longer", "updated", "new" or history. No slice names, commit SHAs or internal handoff names in docs or skills.
- Retrieval-facing text (skills, references) carries its substance itself. It never says "see file X" for the substance.

## Runs (focused only)
- Load each changed test namespace (`clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards). Run the non-live ones you change.
- `./scripts/lint.sh` (check its exit code itself).
- Leave no JVM running. macOS has no `timeout` command. Run one JVM at a time.

## Do NOT touch
`specs/**`, any `.allium` file, `CONTEXT.md`, `docs/ontology-separation/**`, source code, existing non-live tests, the library checkout, other worktrees.

## Report back
1. Every file changed, and for each doc and skill what was wrong and what it says now.
2. Source doc text you did not bring over, and why.
3. The live tests: what was ported, and that they load.
4. Lint output.
5. Anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
