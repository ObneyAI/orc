# Handoff: slice 25 (ORC: declare the learning-ontology schema, one per tenant)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
Make the 6 red tests in `components/ontology-service/test/ai/obney/orc/ontology/learning_ontology_schema_test.clj` pass. They encode this spec, excerpted verbatim from `specs/ontology.allium`:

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
```

The tests are red today because `ontology/learning-ontology!` and the schema names do not exist in `ai.obney.orc.ontology.interface`.

This slice only **declares** the learning ontology and its schema. ORC's learning commands start writing targets and claims in later slices (27 to 33). The two existing managed graphs (`managed-graph-definition`, `ontology-id!`, `ensure-concept!` and `ensure-edge!` in `core/logic.clj`) stay untouched until the cutover slice.

## What the ontology library gives you (the lib branch, consumed through `:local/root`)
- **`ai.obney.ontology.grain/prepare`** `[ctx operations]`, or `[ctx operations prior]` to chain, prepares one atomic batch.
  - Operations include `[:create-ontology {...}]`, `[:declare-class {...}]`, `[:register-predicate {...}]`, `[:create-concept {...}]` and `[:create-relationship {...}]`.
  - It returns `{:command-result/events [...] :command-result/cas guard}`, or an anomaly.
  - Commit it with `(es/append event-store {:tenant-id t :events events :cas guard})`.
  - A batch may create an ontology and declare its schema in the same append.
- **`create-ontology`** accepts a caller-chosen `:ontology-id` (a UUID). It is entity identity: preparing a second creation of the same identifier against a store that has it is a conflict.
- **`declare-class`** takes `{:ontology-id :class name :super-classes [...] :disjoint-with [...] :exactly-once [{:property p :direction :outgoing|:incoming}] :write-once [[:attributes k] ...] :identity-stable? bool}`.
  - A concept's class is its `:entity-type`, and declared superclasses apply transitively.
  - Rules are checked on every write by every writer, as each append leaves the graph. Exactly-once rules count the property and every property that refines it.
- **`register-predicate`** takes `{:ontology-id :predicate p :policy {...}}`.
  - Policy keys: `:refines [...]`, `:domain`, `:range`, `:functional?`, `:inverse-functional?`, `:symmetric?`, `:inverse` (the predicate a read shows for the reverse direction) and `:cross-ontology?`.
  - Refined predicates must be registered first, and domain and range classes declared first, in the same batch or before it.
- **Reads:** `lib/get-ontology` returns `:classes` and `:predicate-policies`. `lib/get-relationships` shows inverse views. `lib/get-revision` counts appends.

## Design you must follow
1. **A new namespace,** `ai.obney.orc.ontology.core.learning-ontology`, holds the schema as plain data and the operation that declares it. Expose these from `ai.obney.orc.ontology.interface`:
   - `learning-ontology!` `[ctx]` returns `{:ontology-id uuid}`, creating the ontology with its whole schema in **one append** the first time.
   - `learning-target-uri` `[granularity id]` returns `(str (name granularity) ":" id)`. That is today's managed-graph URI form, so identities stay the same.
   - `learning-target-class` `[granularity]` for `:node-type`, `:node-instance`, `:tree-fingerprint`, `:tree-class` and `:behavioral-subtree`.
   - `learning-claim-class` and `learning-domain-family-class`.
   - `description-claim-property` and `claim-property` `[kind]`, for kinds `:capability`, `:strength`, `:weakness`, `:guard` and `:representative-use`.
   - `composes-into-property`, `composed-of-property` and `instance-of-property`.
2. **The schema** (names in a `learning:` namespace):
   - **Classes:**
     - `learning:DescriptionTarget`
     - `learning:TreeClass`, `learning:BehavioralSubtree`, `learning:NodeType`, `learning:TreeFingerprint` and `learning:NodeInstance`, each with super-class `learning:DescriptionTarget`
     - `learning:DomainFamily`, with super-class `learning:TreeClass` (it inherits the target super-class through `TreeClass`)
     - `learning:DescriptionClaim`, disjoint with `learning:DescriptionTarget`. It has the exactly-once restriction `{:property "learning:hasDescriptionClaim" :direction :incoming}` and write-once `[[:attributes :evidence-basis]]`.
   - **Predicates:**
     - `learning:hasDescriptionClaim`: domain `DescriptionTarget`, range `DescriptionClaim`.
     - `learning:hasCapability`, `learning:hasStrength`, `learning:hasWeakness`, `learning:hasGuard` and `learning:hasRepresentativeUse`, each refining `learning:hasDescriptionClaim`.
     - `learning:composesInto`: domain `BehavioralSubtree`, range `TreeClass`, inverse `learning:composedOf`.
     - `learning:composedOf`: domain `TreeClass`, range `BehavioralSubtree`, inverse `learning:composesInto`. Register both, so either direction reads back with the other's name, as the default SKOS broader and narrower pair do.
     - `learning:instanceOf`: domain `TreeFingerprint`, range `TreeClass`, functional (at most one).
       - It is not exactly-once. ORC records descriptions of fingerprints before they are classified.
       - The orchestrator records this deviation from the decision text. Do not change it.
3. **One per tenant, idempotent, race-safe.**
   - The ontology identifier is a fixed name-based UUID, the same constant in every tenant. Ontology identifiers are tenant-scoped in the lib.
   - `learning-ontology!` returns the identifier without writing when the ontology exists.
   - Otherwise it prepares and appends the batch. If the append conflicts because another caller created it first, it re-reads and returns the identifier.
   - Any other failure returns or throws the anomaly; never swallow it.
   - Four racing first calls must create exactly one ontology at revision 1.
   - Use `:name "ORC learning ontology"`, `:scope :learning` and `:base-uri "learning:"`, plus a description.
4. **Public boundaries only:** use `ai.obney.ontology.interface` and `ai.obney.ontology.grain`, never `ai.obney.ontology.core.*`. Slice 23 removes the existing private requires; do not add new ones.
5. **Docs:** add docstrings for each new public var, in the style of the interface. Follow the project lint: comments are not allowed, so use docstrings.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-25`, branch `slice/25-learning-ontology-schema`. Work only there and **do not commit**.
- **Focused test run:** write a small runner script, like the orchestrator's, that requires and runs `ai.obney.orc.ontology.learning-ontology-schema-test`, and run it with `clojure -M:dev:test -i <runner.clj>` from the worktree.
- **Lint:** `sh scripts/lint.sh`, which must exit 0.
- **Scope of runs:** run only your focused namespace while iterating. Do **not** run broad sweeps; the orchestrator runs the integrated gate once.
- **JVMs:** one at a time, and leave none running. Other JVMs on this machine (for example an `agent-console` server or an ORC dev REPL) are not yours; leave them alone.

## Read first
- `components/ontology-service/src/ai/obney/orc/ontology/interface.clj`: conventions, including how lib functions are re-exported.
- `components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`: `managed-graph-definition`, `ontology-id!`, `ensure-concept!`, `ensure-edge!` and `commit!`, today's managed graphs and retry keys.
- The lib's `src/ai/obney/ontology/interface.clj` and `src/ai/obney/ontology/grain.clj` in `/Users/darylroberts/Desktop/Code/ontology-orc-support`. Read only; never edit the lib.
- The red test file.

## TDD cycle list: one test at a time, red then green
Every recent agent wrote several tests' worth of code in one pass. Do not: finish each test's red-to-green, and watch that single test pass, before writing code for the next. Report each transition.
1. `each-tenant-has-exactly-one-learning-ontology`
2. `targets-are-distinguished-by-class-and-qualified-by-granularity`
3. `claims-link-to-exactly-one-target-by-their-kind`
4. `a-claims-evidence-basis-is-write-once`
5. `behaviors-compose-into-tree-classes`
6. `a-learning-write-never-blocks-another-ontologys-write`

## Do NOT touch
- `specs/`, `docs/adr/` and any `.allium` file. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the 6 red tests. Never weaken a test.
- The ontology library repository (`/Users/darylroberts/Desktop/Code/ontology-orc-support`). If the lib seems to misbehave, report it with a minimal reproduction; do not work around it.
- The managed-graph code in `core/logic.clj`.

## Live QA the orchestrator will run
- The integrated arc gate:
  - every namespace loads
  - the wide ontology run and the oracle and goldens match their baselines
  - `clojure -M:poly test` for the brick
  - lint and poly check
- A race probe on SQLite.
- Mutation tests:
  - drop the refinement of claim kinds
  - drop the exactly-once restriction
  - drop write-once
  - drop the composes-into domain
  - create the schema in several appends
  - write when the ontology exists

## Report back
1. Files changed.
2. Focused-run and lint output, pasted.
3. How the race is handled.
4. Red-to-green per test, honestly, and anything surprising, including your own mis-steps and any lib behaviour that surprised you.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: nothing existing uses the learning ontology yet, so every existing ORC behaviour stays exactly as it is. The two managed graphs stay until the cutover slice. Any other observed change is a defect.
