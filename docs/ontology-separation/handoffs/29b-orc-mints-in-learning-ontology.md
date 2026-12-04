# Handoff: slice 29b (ORC: mints and links in the learning ontology, one batch per classification commit)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
The learning ontology becomes a real graph of targets. Its rules:
- A target's **kind** follows what ORC knows about it:
  - a minted domain family is a `learning:DomainFamily`;
  - a behavior is a `learning:BehavioralSubtree`;
  - every other target takes its granularity's class, as now.
- The links today's descriptions carry as keys become relationships: a parent, the shells a behavior composes into, and the behaviors that compose a tree class.
- A checkpointed researcher classification commit prepares all its learning writes **once**, so a mint and its birth claims land in one append under one merged guard.
- Replay derives the same kinds and links from the logs.

The spec, excerpted verbatim from `specs/ontology.allium` (the LearningOntology contract):

```
contract LearningOntology {
    learning_ontology: (consumer: OntologyConsumer) -> graph/Ontology
    living_description: (granularity: DescriptionGranularity, target_identifier: String) -> LivingDescription

    @invariant OneLearningOntologyPerTenant
        -- Each tenant has exactly one learning ontology. It holds every
        -- description target: tree classes, domain families, behaviors, node
        -- types, trees, and node instances that have a description. Targets
        -- are distinguished by class, and their identities are qualified by
        -- granularity, so one identifier recorded at two granularities is two
        -- targets.

    @invariant LearningWritesStayInTheirOntology
        -- The learning ontology holds every learning target and relationship,
        -- so a learning write changes only the learning ontology and never
        -- conflicts with a concurrent write to another ontology of the tenant.
        -- The schema is declared together with the ontology in one commit, and
        -- declaring it again changes nothing.

    @invariant BehaviorsAreEntities
        -- A behavior is its own target, never a feature of a shape. It composes
        -- into any number of tree classes, and a tree class may be composed by
        -- any number of behaviors. Hierarchy between targets is broader and
        -- narrower within the one learning ontology.

    @invariant DescriptionClaimsAreLinkedNodes
        -- Each description claim is a node in the learning ontology linked to
        -- exactly one description target by the relationship for its kind.
        -- The kind-specific relationships are refinements of one general
        -- description-claim relationship, so reading a target's claims of
        -- every kind is one query. A change of kind replaces one relationship
        -- with the other in a single commit.

    @invariant EvidenceIsReferencedNotCopied
        -- A claim's supporting and contradicting evidence is held as references
        -- to the turns that produced it. No placeholder entity stands in for a
        -- turn.

    @invariant EvidenceBasisIsWriteOnce
        -- A claim's evidence basis is fixed when the claim is created. Every
        -- writer to the learning ontology is held to this, not only ORC.

    @invariant ClaimIdentityIsKnownBeforeCommit
        -- A new claim's identity is derived deterministically from the decision
        -- that creates it and the claim's position in that decision, before the
        -- decision is committed. Claims migrated from earlier history keep the
        -- identity they were recorded with, and a later delta may name a claim
        -- by either form.

    @invariant LivingDescriptionIsDerived
        -- Moving descriptions into the learning ontology preserves today's
        -- behaviour exactly. Every claim decision re-assembles the Living
        -- Description from the target's claims that have not been retired, and
        -- stores it on the target. A retired claim remains in the learning
        -- ontology, marked retired, and takes no part in assembly. A whole body
        -- written to a claim-backed target replaces the stored description
        -- until the next claim decision re-assembles it, as it does today.

    @invariant WholesaleTargetsKeepTheirBodies
        -- Targets that receive a whole description body rather than claims keep
        -- that body as their description. Converting them to claims is not part
        -- of this contract.

    @invariant DecisionAndKnowledgeCommitTogether
        -- Every learning decision commits atomically: ORC's record of the
        -- decision, the resulting changes to the learning ontology and the
        -- re-derived Living Description appear together or not at all. A minted
        -- domain family and its birth claims are one such decision.
```

## What exists
- **Slice 27b's `learning-decision`** (`components/ontology-service/src/ai/obney/orc/ontology/core/commands.clj`) wraps the six learning commands.
  - It reads the touched targets' events through their tags (`target-events`), folds them with today's fold (`logic/decision-values`), turns each value into library operations (`logic/representation-operations` over `read-models/read-representation`), prepares them with `ai.obney.ontology.grain/prepare`, and merges the guard.
  - Targets are created with their granularity's class (`learning/learning-target-classes`) at `logic/learning-target-uri`.
- **The learning schema** (`core/learning_ontology.clj`):
  - `learning:DomainFamily ⊑ learning:TreeClass`.
  - `learning:composesInto` has domain `BehavioralSubtree` and range `TreeClass`, with inverse `learning:composedOf`.
  - Hierarchy uses the library's native `skos:broader`, a concept's `:broader`.
- **The managed graphs** are what the links must mirror (`logic.clj`):
  - `on-behavioral-subtree-description-updated-project-concept`: a behavior is `skos:broader` its `:parent-behavior`, and `behavior:composes-into` each id in `:composes-into`.
  - `dispatch-observed-composes-into-edges!`: each behavior in a tree class's `:behavioral-subtree-ids` composes into that tree class.
  - The tree-class projection and `mint-domain-child` (`commands.clj`): the child is `skos:broader` the parent, and a tree class with `:parent-tree-id` is under its parent.
  - The managed graphs **add links and never remove them**, and `ensure-concept!` creates a missing endpoint. Mirror both.
- **`commit-researcher-classification`** (`components/orc-service/.../core/commands.clj`):
  - It runs each effect's handler (`mint-domain-child`, `record-claim-deltas`, `record-injection`, the outcome) against the same state, concatenates their events, and merges the guards through the `:ontology :merge-guards` capability. orc-service does not depend on ontology-service.
  - Today `mint-domain-child` writes only the managed tree-class graph plus its `:classification/domain-child-minted` event, and the birth claims write the learning ontology on their own.
- **`learning-replay!`** (slice 27a) writes a log's state into the learning ontology.
- **The orchestrator's tests:** `components/ontology-service/test/ai/obney/orc/ontology/learning_target_links_test.clj`, **red now** with 11 failures, all for the missing kinds and links.

## Design you must follow
1. **Kinds.** A target's class is:
   - `DomainFamily` once a `:classification/domain-child-minted` names it;
   - `BehavioralSubtree` once its body's `:scope` is `:behavioral-subtree` or a `:classification/behavioral-subtree-minted` names it;
   - otherwise its granularity's class.

   A target already stored with its granularity's class is moved to the more specific class when the fact arrives. A kind is never moved back. Birth claims arriving after the mint must not reset the family's kind.
2. **Links from what the decisions state:**
   - a tree class's `:parent-tree-id` → `skos:broader` its parent's tree-class target;
   - a behavior's `:parent-behavior` → `skos:broader` its parent's behavior target;
   - a behavior's `:composes-into` ids → `learning:composesInto` each tree-class target;
   - a tree class's `:behavioral-subtree-ids` → each behavior target `learning:composesInto` it;
   - a domain-child mint → the family `skos:broader` its parent.

   Behaviors are `:tree-fingerprint` targets. A link's missing endpoint is created as a minimal target of the right kind, as `ensure-concept!` does. **Links are added, never removed.** Restating a link writes nothing.
3. **`mint-domain-child` writes the learning ontology too.** Its event becomes a learning decision, so the family's target, kind and link are written in the same append. Its managed-graph writes stay unchanged until slices 30 and 33.
4. **One batch per classification commit.**
   - The commit's effects must not each prepare learning writes against the same state, or a new family's target would be created twice in one append.
   - Defer the effects' learning writes, then prepare the learning writes of **all** the commit's decision events once, in effect order. Merge that guard with the fence and the effects' guards.
   - orc-service reaches this through a new capability, for example `:ontology :learning-writes` `[ctx decision-events]` → `{:command-result/events :command-result/cas}` or an anomaly.
   - Outside a classification commit, each command keeps writing its own learning changes as now.
5. **Replay** (`learning-replay!`) derives the same kinds and links from the same log, mint events included, and stays idempotent.
6. **Do not change today's reads.** Carried keys stay in the stored body as now; slice 30 moves reads to the links.

## Tests
- Make the orchestrator's tests green without editing them.
- Add, red first where they can be, in `components/orc-service/test/.../learning_classification_batch_test.clj`, built on the fixtures of `rs3_domain_child_durable_test.clj` (`stage-through-wedge!`, `with-domain-candidate`, `commit!`):
  1. A checkpointed domain-child mint with its birth claims, committed through `commit-researcher-classification`, writes the family's target **exactly once**, as a `DomainFamily` under its parent, with its birth claims, in the commit's single append.
  2. **The commit's merged guard holds every effect's guard.**
     - Take the command's result without appending it: call the handler from the command registry.
     - Record a concurrent claim decision on the captured target through the real command.
     - Appending the commit's events under its guard (`es/append` with `:cas`) must then be refused.
     - Also show that the same append is accepted without the concurrent decision.
     - The orchestrator's mutant, which drops an effect's guard from the merge, must turn this test red.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-29b`, branch `slice/29b-mints-in-learning-ontology`. Work only there and **do not commit**.
- **Focused runs:** a runner with `clojure -M:dev:test -i <runner.clj>` covering:
  - the orchestrator's test, your test
  - `learning-live-path-test`, `learning-read-path-test`, `learning-replay-parity-test`, `learning-representation-test`, `separation-oracle-test`, `d10-mechanism-names-test`
  - `classification-guard-merge-test`
  - the rs3 and rs5 domain-child tests, `checkpointed-researcher-test` (2 known baseline failures, which mention "Model request is already in progress"), and `researcher-effect-claim-test` (5 known baseline failures in `det-e2e-272`)
- **Lint:** `sh scripts/lint.sh` must exit 0.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `docs/adr/`, any `.allium` file, the harness, frozen fixtures, oracle fold and self-check, goldens, the lib, `scripts/`, the orchestrator's test, and every existing test's assertions.
- If an existing test changes result, find the root cause and report it. Report spec or parity-rule issues, classified.

## Live QA the orchestrator will run
- The integrated arc gate.
- Mutation tests:
  - a kind moved back
  - a link removed when a later body omits it
  - a missing endpoint not created
  - the commit preparing learning writes per effect
  - an effect's guard dropped from the merge
  - replay ignoring mint events

## Report back
1. Files changed.
2. The capability's shape.
3. How kinds and links are derived, live and in replay.
4. Runner and lint output, pasted.
5. Red-to-green per test, honestly.
6. Anything the managed graphs do that you could not mirror.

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
