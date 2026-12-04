# Handoff: ORC slice 32 (ORC merges and deletes its own description targets, each in one commit)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `slice/32-lifecycle-reactions`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
ORC keeps its learning knowledge in one **learning ontology** per tenant, in the ontology library:
- **Description targets** are concepts at `learning-target:<granularity>:<id>`.
- **Description claims** are concepts at `claim:<claim-id>`, each linked from exactly one target by a kind-specific relationship refining `learning:hasDescriptionClaim`. The schema's `:exactly-once` restriction enforces this.
- Each target's **Living Description** is stored on it at `[:attributes :living-description]`.

ORC writes the ontology only through **decisions**. A decision is an ORC event (for example `:living-description/claim-deltas-recorded`), folded with today's fold (`logic/descriptions*`) into the target's value. `commands/learning-writes` then turns that value into library operations, prepared and appended with the event in one commit.

The library has `merge-concepts!` and `delete-concept!`, and `prepare` accepts `:merge-concepts` and `:delete-concept`:
- **A library delete** of a target that still holds claims is already rejected, because each claim needs exactly one target.
- **A library merge** keeps the survivor's fields and redirects every edge. The survivor's Living Description goes stale, and the two targets' claim positions collide.

ORC never merges or deletes a target today. This slice adds ORC's own two decisions, as PRD story 45 and the decision log ("ORC as author") require:
- `:living-description/merge-targets`
- `:living-description/delete-target`

**The spec** (`specs/ontology.allium`, already tended), verbatim:

```
    @invariant MergedTargetCarriesItsClaims
        -- A description target merges into another target of the same
        -- granularity in one commit, through the library's merge: every claim
        -- of the merged target, retired claims included, becomes a claim of the
        -- survivor, after the survivor's own and in its own order. When either
        -- target is claim-backed, the survivor's Living Description is
        -- re-assembled from its claims that are not retired and keeps the
        -- survivor's place in the graph; otherwise the survivor keeps its own
        -- whole body. The claim-set versions of both targets advance, so a
        -- decision based on either claim set is refused. The survivor's
        -- history gains the new version, and the merged target's history is
        -- kept.

    @invariant DeletedTargetTakesItsClaims
        -- A description target is deleted in one commit together with every
        -- claim it holds, retired claims included, so no claim is ever left
        -- without its target. Its claim-set version advances and its history is
        -- kept. A library deletion of a target that still holds a claim is
        -- rejected, because each claim has exactly one target.
```

The rules `MergeDescriptionTargets` and `DeleteDescriptionTarget`:
- the source and the survivor are distinct
- every named target exists
- a decision event is recorded

## What exists (written by the orchestrator, do not edit)
`components/ontology-service/test/ai/obney/orc/ontology/learning_target_lifecycle_test.clj`. It uses:
- a fixture word model for the description index
- real commands (`record-claim-deltas`, `record-node-type-description`, evaluation's `record-judge-score` to ground a contradiction)
- the library's read API

All its tests are red today, except the two listed as guards:
- **`a-merged-targets-claims-become-the-survivors-and-its-description-is-re-assembled`**:
  - the source target is gone, with no description and no claims
  - the survivor's claims are its own then the source's, in order, each linked from the survivor alone
  - the survivor's description equals `(logic/assemble-body survivor-claims survivor-before (:consolidated-from-event-count survivor-before))`
  - both claim-set versions are up by 1
  - the survivor's last history entry is the new body, and the source's history is unchanged
- **`a-claim-decision-after-a-merge-builds-on-the-merged-claims`:** a claim recorded on the survivor after the merge keeps the merged claims before it, and the description is assembled from all of them.
- **`a-decision-based-on-a-claim-set-before-a-merge-is-refused`:**
  - a consolidation carrying either target's pre-merge version is refused with `:stale-claim-set`
  - the merged-away identifier can be described again, as a new target holding only the new claim
- **`a-claim-decision-between-a-merges-read-and-its-append-makes-it-conflict`:** the merge handler's result, appended after a concurrent claim on the source or on the survivor, conflicts.
- **`the-description-index-follows-a-merge`:** a search for the source's words finds the survivor and never the source. Its first assertion, before the merge, is green today.
- **`merged-wholesale-targets-keep-the-survivors-body`:** two node types with whole bodies. The survivor keeps its body, it has no claims, and the source is gone.
- **`a-deleted-target-takes-every-claim-it-holds`:**
  - the target holds one live and one retired claim; after the delete, the target and both claim concepts are gone, and so are its description, claims and retired claims
  - its version is up by 1, its history is unchanged, and the index no longer finds it
  - it can be described again, as a new target
- **`a-library-delete-of-a-target-that-holds-claims-is-rejected`:** green today. This is the library's guarantee, kept as a guard.
- **`an-impossible-merge-or-delete-records-nothing`:** merging a target into itself is `incorrect`. A missing source, a missing survivor, or deleting a missing target is `not-found`. None of these appends anything.

## Read first
1. **`components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj`:**
   - `recorded-claim-delta-count` (around 114)
   - `learning-ontology!`
   - `target-events` (around 153)
   - `learning-writes` and `learning-decision` (around 169–228)
   - `record-claim-deltas` (around 392–504), with its claim-set CAS
2. **`components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`:**
   - `assemble-body` and `carried-body-keys` (around 8564–8597)
   - `descriptions*` for `:living-description/claim-deltas-recorded` (around 8599)
   - the learning-ontology section (around 9964–10180): `description-value`, `wanted-claim-entries`, `target-entry`, `with-positions`, `representation->description`, `claim-operations`, `representation-operations`
   - `learning-decision-event?`, `decision-target`, `learning-target-tags` and `decision-values` (around 10175–10215)
   - `description-events` and `claim-events` (around 7885–7898)
3. **`components/ontology-service/src/ai/obney/orc/ontology/core/read_models.clj`:**
   - the `:living-description/descriptions` read model (around 33), `get-description-history`, `get-claim-set-version`
   - `read-representation` and `learning-description` (around 484–560)
4. **`components/ontology-service/src/ai/obney/orc/ontology/interface/schemas.clj`:** how the `record-*` commands and `claim-deltas-recorded` declare their schemas.
5. **The library's `delete-concept!`, `merge-concepts!` and `declare-class!`** (the `:exactly-once` text) in `../ontology-orc-support/src/ai/obney/ontology/interface.clj`, and `prepare` in `../ontology-orc-support/src/ai/obney/ontology/grain.clj`.

## The change
### 1. Two decision events and the fold
- **`:living-description/targets-merged`.** Body:
  - `:granularity`, `:source-identifier`, `:survivor-identifier`, `:recorded-at`
  - `:source-value`: the source's fold value when the merge was decided, `{:current …}` plus `:claims` and `:retired-claims` when claim-backed, as `logic/description-value` shapes it

  Carrying the source's value makes the event self-contained. A later fold of the survivor's events alone reproduces the merge.

  Tags: `learning-target-tags` of both targets.
- **`:living-description/target-deleted`.** Body: `:granularity`, `:target-identifier`, `:recorded-at`. Tags: `learning-target-tags` of the target.
- **`descriptions*` for `targets-merged`:**
  - **The survivor:**
    - claims are its own followed by the source's
    - retired claims are its own followed by the source's
    - it is claim-backed when either value has `:claims`
    - if claim-backed: `:current` is `(assemble-body merged-claims survivor-current (:consolidated-from-event-count survivor-current))`, `:updated-at` is the event's `:recorded-at`, and history gains `{:body :recorded-at :event-id}`
    - otherwise: `:current` stays the survivor's, and history is unchanged
    - `:claim-set-version` is incremented
  - **The source:** loses `:current`, `:claims`, `:retired-claims` and `:updated-at`, keeps `:history`, and `:claim-set-version` is incremented.
- **`descriptions*` for `target-deleted`:** the target loses `:current`, `:claims`, `:retired-claims` and `:updated-at`, keeps `:history`, and `:claim-set-version` is incremented.
- **The fold is read in three places**, and each must see the new events:
  - the `:living-description/descriptions` read model's `:events`, which serves history and the claim-set version (read-model versions stay 1: `lint.sh` enforces it)
  - `target-events`, so a later decision on either target folds the merge or deletion
  - `decision-values`' selection of prior events

  A merge is about **two** targets, so selection by `decision-target` alone would drop it. Select the prior events that are about any touched target. Keep `learning-decision-event?` false for the two new events: `learning-writes` does not build their operations.
- **The claim-set version** counts `claim-deltas-recorded`, `targets-merged` and `target-deleted` carrying the target's `[:claim-target …]` tag. The same type set must be used in all three places:
  - `recorded-claim-delta-count`
  - `record-claim-deltas`' CAS `:types`
  - the fold's increment

  The test that re-describes a merged-away or deleted identifier depends on this.

### 2. `:living-description/merge-targets` (`{:granularity :source-identifier :survivor-identifier}`)
1. **Refusals, appending nothing:**
   - **`incorrect`:** the source equals the survivor.
   - **`not-found`:** either target is absent from the learning ontology. `read-models/read-representation` gives nil.
2. **Values.** Fold both targets' learning events, as `learning-writes` does (`target-events` and `decision-values`/`descriptions`), for the source's value and the survivor's.
3. **Operations, in one `grain/prepare` batch:**
   1. `[:merge-concepts {:ontology-id <learning> :concept-id <source's> :target-concept-id <survivor's>}]`
   2. The survivor's representation operations, which bring the stored target and claims to the merged fold value:
      - the stored claims are the survivor's plus the source's, which after the merge belong to the survivor
      - the survivor's claims keep their positions, and the source's take the next positions, in order
      - retirement positions follow the merged retired list
      - the target's attributes take the merged value

      Reuse `representation-operations` and its helpers, extending them only as needed. A source claim's position must be renumbered, not kept.
4. **Result:**
   - `:command-result/events` is the decision event followed by the prepared events
   - `:command-result/cas` is the prepared guard
   - a library anomaly, such as a merge the library rejects, is returned as the result, and nothing is appended

### 3. `:living-description/delete-target` (`{:granularity :target-identifier}`)
- **Refusal:** `not-found` when the target is absent, appending nothing.
- **Operations, in one batch:**
  1. `:delete-concept` for every claim concept the target holds, live and retired, **first**, so no step leaves a claim without its target
  2. then `:delete-concept` for the target
- **Result:** the decision event, the prepared events and the prepared guard.

### 4. Schemas and registration
- Declare the two commands' and two events' schemas where the other `:living-description/*` ones are.
- New names have no legacy alias.
- The commands live in ontology-service's `commands.clj`, as `cp/defcommand :living-description merge-targets` and `delete-target`.

## TDD
Work one test at a time and report each red-to-green transition:
1. `an-impossible-merge-or-delete-records-nothing`
2. `a-merged-targets-claims-become-the-survivors-and-its-description-is-re-assembled`
3. `a-claim-decision-after-a-merge-builds-on-the-merged-claims`
4. `a-decision-based-on-a-claim-set-before-a-merge-is-refused`
5. `a-claim-decision-between-a-merges-read-and-its-append-makes-it-conflict`
6. `the-description-index-follows-a-merge`
7. `merged-wholesale-targets-keep-the-survivors-body`
8. `a-deleted-target-takes-every-claim-it-holds`

`a-library-delete-of-a-target-that-holds-claims-is-rejected` stays green throughout.

## Environment and runs
- **Focused tests only:**
  ```
  clojure -M:dev:test -e "(require 'NS) (clojure.test/run-tests 'NS)"
  ```
  For:
  - `ai.obney.orc.ontology.learning-target-lifecycle-test`
  - every test namespace you change
  - the neighbours of the code you touch: `learning-replay-parity-test`, `learning-read-path-test`, `learning-live-path-test`, `cc1-claim-store-test`, `cc2-retirement-fact-test`, `cc2-claim-operations-test`, `learning-target-links-test` and `learning-description-search-test` (namespaces under `ai.obney.orc.ontology.`)
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `clojure -M:poly check`
  - a load check of every test namespace in ontology-service and orc-service
- **Do not run** the whole suite or the goldens.
- **JVMs:** one at a time, and leave none running. There is no `timeout` command on this machine.

## Do NOT touch
- `specs/`, `docs/`, the orchestrator's test file, `separation_goldens/` and `fixtures/` (including the frozen E13 oracle fixtures).
- The library repository.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- **The full gate**, including the replay-parity oracle and the goldens, which must stay identical.
- **orc-dev live:**
  - merge two real tree classes with claims, then search on the real ColBERT checkpoint: the source's words find the survivor
  - delete a target, and confirm that no claim concept of it remains
- **Mutation tests:**
  - the source's claims kept at their old positions
  - the survivor's description not re-assembled
  - the version not counting a merge or a deletion, in the CAS or the count
  - the fold selecting a merge by one target only
  - the claims deleted after the target
  - a retired claim left behind
  - the merge event without `:source-value`

## Report back
1. Files changed: source and tests.
2. Focused test, lint, load and `poly check` output, pasted.
3. Red-to-green per test, honestly.
4. Any test whose intent you could not meet, with evidence, and any spec divergence, classified.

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

**Behaviour preservation.** Every existing behaviour stays identical; the merge and delete decisions are new. The replay-parity oracle and the goldens must not change.
