# Handoff: ORC slice 31d (the nearest-family search matches each family's full description on ColBERT)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. This brief is self-contained.

## Goal
The merge judge sees the nearest existing domain families for a would-be mint, from `logic/nearest-families`. That list fuses a graph signal with a **meaning** signal. Today the meaning signal is a vector index (MiniLM) over each family's **birth description** only.

The decision, measured in `docs/ontology-separation/prototypes/31d-family-search-measurement.md`, is to match against each family's **full description**: its birth description plus its learned summary. The learned summary is the claims assembled into `[:attributes :living-description :summary]`, among them every task that landed on it as a representative use. The match runs on a **late-interaction** index on the ColBERT companion.

Measured on 708 queries against 40 families, the right family ranks first 97.9% of the time, against 91.8% today, and its worst rank falls from 19 to 6. This is a **decided behaviour change**, recorded in `docs/ontology-separation/issues/BEHAVIOR-PRESERVATION.md`.

## What exists (written by the orchestrator, do not edit)
`components/ontology-service/test/ai/obney/orc/ontology/learning_family_full_description_test.clj` is red now:
- **`a-family-is-found-by-what-it-has-learned`.** By birth descriptions alone, a baking family leads a reconciliation situation. Once a reconciliation task has landed on the ledger family, the ledger family leads. It uses a word-level fake late-interaction model.
- **`the-family-index-covers-the-full-description-of-every-family`.** It requires a `:late-interaction` definition, `:fields [:description [:attributes :living-description :summary]]` and `:classes ["learning:DomainFamily"]`.

## Read first
1. `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:
   - `family-index-id`, `family-index-definition`, `family-index-similar` and `nearest-families` (around 4960–5090)
   - `description-index-definition` and `description-model-settings`, for the late-interaction pattern
2. The ontology library's search, `ai.obney.ontology.interface/search` in `/Users/darylroberts/Desktop/Code/ontology-orc-support/src/ai/obney/ontology/interface.clj`:
   - `:signals #{:late-interaction}` and `:late-interaction-index`
   - each result's `:signal-scores {:late-interaction <MaxSim>}`
3. `bases/orc-dev/src/ai/obney/orc/orc_dev/core.clj`: the context wiring (`::ontology-embedder`, `::description-encoder`, `::context`).

## The change
1. **The index definition.** `(family-index-definition model)` takes a late-interaction model and returns `{:kind :late-interaction :fields [:description [:attributes :living-description :summary]] :classes [learning/learning-domain-family-class] :model model}`.
   - Update its docstring, and `family-index-id`'s, which say "birth descriptions" and "vector".
2. **The meaning signal.** `family-index-similar` searches with `{:query-text … :signals #{:late-interaction} :late-interaction-index family-index-id :limit …}` and reads `[:signal-scores :late-interaction]`.
   - Keep the 0.0 floor on that score, and its keep-or-drop rule.
   - Keep the fusion, weights, bounds and the proposed-family rule of `nearest-families` exactly as they are.
   - Update `nearest-families`' docstring where it says embedding or birth descriptions.
3. **orc-dev.**
   - The family index uses the description model: `(ontology/family-index-definition description-model)`, the same ColBERT model at the same settings, so one encoder serves both.
   - Remove `::ontology-embedder` and its init and halt keys when nothing else uses them; check with grep.
   - **Dependencies:** if `ai.obney.ontology.embed-djl` is then required by no source in any component or base, report where it is still declared (the ontology-service `deps.edn` `:deps`, test aliases). Do not remove a dependency that a test still requires.
4. **Re-point the tests that built the family index from an embedder,** keeping each test's intent and listing each change:
   - **`learning_nearest_families_test.clj`.** Replace its word embedder, and the `signed` and `ranked` embedders of its floor and order tests, with late-interaction fakes that rank the same way. A negative-score fake can give a passage rows whose dot product with the query is negative.
     - The floor test's intent is unchanged: a family whose meaning score is below 0.0 is not ranked by meaning.
     - Every ranking assertion must hold as written. If one cannot, stop and report why.
   - **`rs3_domain_child_birth_test.clj`.**
     - Searches by meaning use `:signals #{:late-interaction}`.
     - The failed-model test keeps its intent: a family whose description cannot be encoded is still born, and a search by meaning fails loudly naming the late-interaction signal.
   - **`rs7_domain_family_merge_test.clj` and `rs8_judge_every_landing_test.clj`.** Where they used the real DJL embedder or a fake one for the family index, use the real ColBERT companion model (`(colbert/model (colbert/encoder {}) ontology/description-model-settings)`) or an equivalent late-interaction fake, preserving what each asserts.
   - **Do not touch `separation_goldens/`.** The orchestrator re-points the golden harness's family index and re-records the nearest golden's signal record.
5. **The spec.** `DomainFamilyDescribesItselfFromBirth` says "its birth description is indexed for meaning … embedding similarity". The orchestrator tends it. Report the divergence; do not edit `.allium` files.

## TDD
Work one test at a time, reporting each red-to-green transition:
1. `the-family-index-covers-the-full-description-of-every-family`
2. `a-family-is-found-by-what-it-has-learned`
3. each re-pointed namespace

## Environment and runs
- **Focused tests only:** `clojure -M:dev:test -e "(require 'NS) (clojure.test/run-tests 'NS)"` for `learning-family-full-description-test`, `learning-nearest-families-test`, `rs3-domain-child-birth-test`, `rs7-domain-family-merge-test`, `rs7-newborn-reach-test`, `rs8-judge-every-landing-test` and `learning-description-search-test`.
- **Checks:** `./scripts/lint.sh` (0) and `clojure -M:poly check`.
- Do not run the whole suite.
- The ColBERT checkpoint is cached. No downloads.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, the orchestrator's test file, `separation_goldens/`, `fixtures/`, and the description recall and penalty paths.
- The library repository.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The full gate, with the goldens re-recorded and disclosed.
- A live orc-dev run, where a family's learned use reaches it.
- Mutation tests:
  - the learned field dropped from the index
  - the signal back to embedding
  - the floor removed
  - the fused weights changed

## Report back
1. Files changed, with the re-pointed tests listed separately.
2. Test, lint and `poly check` output, pasted.
3. Red-to-green per test, honestly.
4. The embed-djl dependency's remaining declarations and users.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Never edit `.allium` files.
- Report divergences classified.
- Never weaken a test.
- A test green before implementation is a finding.

**Behaviour preservation.** Only this decided change is allowed: the family index and its meaning signal. Every other behaviour stays as it is.
