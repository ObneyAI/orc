# Handoff: slice 30a (ORC: a domain family's identity lives in the learning ontology)

You are a fresh implementation agent in the **ORC** repository, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
Every read that tells a domain family apart, finds a parent's families, lists the tenant's families, or labels a class reads the **learning ontology**, with identical answers.
- A minted family's learning target is a `learning:DomainFamily` that carries its **domain label** and its **birth description**.
- Replay reconstructs both from ORC's records.

The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant OneLearningOntologyPerTenant
        -- Each tenant has exactly one learning ontology. It holds every
        -- description target: tree classes, domain families, behaviors, node
        -- types, trees, and node instances that have a description. Targets
        -- are distinguished by class, and their identities are qualified by
        -- granularity, so one identifier recorded at two granularities is two
        -- targets.

    @invariant DomainFamilyDescribesItselfFromBirth
        -- A family is born with a rich, self-contained self-description through
        -- the claim path: its purpose (subject matter, material, output kind —
        -- drawn from the verdict's reasoning and the task), the shape it was born
        -- under and that shape's role, the signature that minted it, and the
        -- slots that fill as evidence lands (worked pattern, successes,
        -- failures, related families); its concept is embedded at birth so the
        -- hybrid search over the tree-class ontology (graph proximity and
        -- embedding similarity, rank-fused) finds it by meaning. Retrieval and
        -- the merge judge compare substance, never labels alone (grill C2).

    @invariant DomainChildIdentityIsStable
        -- A domain child's identity is derived from the shape it was born under
        -- and the canonical domain label, once, at its first mint — so every
        -- identity minted before this arc stays valid — and a later occurrence of
        -- the same domain FINDS it by that canonical label across all of the
        -- tenant's domain families through the concept graph, whatever shape
        -- retrieval scored top-1 this time (convergence grill C0/C1; ADR 0007).
        -- The family's parent edge is its birth shape, which the render shows as
        -- the shape the task matched. The label is canonical because it is
        -- CHOSEN: the reranker is shown the tenant's existing family labels (a
        -- bounded list) and reuses one when it fits, coining a new label only
```

## What exists
- **Slice 29b's learning writes** (`components/ontology-service/src/ai/obney/orc/ontology/core/logic.clj`, `learning-operations` and `mint-facts`; `commands.clj`, `learning-writes`).
  - A `:classification/domain-child-minted` event makes the family's target a `learning:DomainFamily` that is `skos:broader` its parent.
  - Targets and missing endpoints are created with `:label (str id)` and `:description "<granularity> <id>"`.
- **`mint-domain-child`** (`commands.clj`) stamps the domain label and the birth description on the **managed** `tree-class:<child>` concept only. Without a birth description, the managed concept's description is `(str "Domain child of " parent-tree-id)`.
  - Its event body carries `:parent-tree-id :child-tree-id :domain-label :minted-at` and the source ids, **not** the birth description.
- **The family reads, all in `logic.clj`, all on the managed graph:**
  - `existing-domain-families` `[ctx]`: tenant-wide, tree-class scope, label ≠ own id; most recently created first; at most `family-label-list-bound` (50); `{:target-id :domain-label :parent-id}`.
  - `default-domain-children-fn` `[ctx parent-target-id]`: narrower concepts of `tree-class:<parent>` whose label ≠ own id; `[{:target-id :domain-label}]`.
  - `existing-domain-child-labels` `[ctx target-id]`: the same set's labels, sorted, or nil; any exception gives nil.
  - `domain-label-for` `[ctx class-id]`: the label of `tree-class:<class-id>` when ≠ its id, else nil.
  - `default-domain-family-parent-fn` `[ctx target-id]`: when the concept is a family (agent-authored, label ≠ id), `{:parent-id <first broader id> :domain-label label}`, else nil.
  - `default-newborn?-fn` `[ctx target-id]`: true when agent-authored.
  - On the live path, `mint-domain-child` is the only writer of agent-authored, labelled tree-class concepts, so "a family" means "a target minted as a domain family".
  - The prefix parsers `tree-class-uri->target-id` and `uri->target-id` turn a URI into a UUID, or the bare string.
- **The orchestrator's tests:** `components/ontology-service/test/ai/obney/orc/ontology/learning_family_reads_test.clj`, **red now** (5 failures).
  - The family's label and description are missing from its target.
  - The read results from a store holding only ORC's records replayed into the learning ontology, with no managed graph, differ from the live path's. The live-path test passes today because the managed graph answers.

## Design you must follow
1. **The mint event carries `:birth-description` when the command has one.** Add it to the event schema as optional.
2. **A family's target carries the label and description.**
   - `:label` is the mint's `:domain-label`.
   - `:description` is the birth description, or `(str "Domain child of " parent)` when there is none.
   - Set them in the same batch that makes the target a `DomainFamily`. That means creating the target with them, or updating label and description when it already exists, for example when its birth claims came first.
   - Replay does the same from the mint events. An old mint event without `:birth-description` gets the default description.
   - Nothing else overwrites a family's label or description.
3. **The six reads switch to the learning ontology** through the library's public API (`ai.obney.ontology.interface`: `get-concepts` with `:class`, `get-concept-by-uri`, `get-relationships` or `neighbours` with `:direction :incoming`):
   - **A family** is a target of class `learning:DomainFamily`.
   - **Its parent** is its `skos:broader` target.
   - **A parent's families** are the `DomainFamily` sources of incoming `skos:broader` on `learning-target:tree-class:<parent>`.
   - **Most recently created first** uses the concept's `:created-at`.
   - **Ids** come from the learning target URI. Write one parser, `learning-target-uri->target-id`, next to `learning-target-uri`, returning a UUID when the id parses as one and the string otherwise, as `tree-class-uri->target-id` does.
   - Keep every function's signature, return shape, ordering, bound and failure behaviour, and update the docstrings.
4. **Leave `nearest-families` and `family-concept?` on the managed graph.** Slice 30c moves the hybrid search. Do not change the walk-down children, `classify-behaviors` or the harvest walk either; slice 30b moves those.
5. **No reads of `tree-class:` managed concepts may remain in the six functions.**

## Tests
- Make the orchestrator's tests green without editing them.
- Then run the classification and harvest flows that use these reads:
  - `walk_down_classifier_test` (any), `rs3_domain_child_birth_test`, `rs3_domain_child_durable_test`, `rs5_domain_child_chain_test`, `cc22b_*` and the cc9a, rs6 and cc3 tests that call `enrich-candidate-evidence`, the `existing-domain-families` tests, and `checkpointed_researcher_test` (2 known baseline failures)
  - `researcher_effect_claim_test` (5 known baseline failures in `det-e2e-272`)
  - your focused learning namespaces
- **A test may set up a family directly in the managed graph** instead of through `mint-domain-child`. It then fails because the learning ontology lacks it. That is the expected gap. Report each such test with its file and line, and do not edit it. The orchestrator decides whether its fixture moves to the real command.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-30a`, branch `slice/30a-family-identity`. Work only there and **do not commit**.
- **Runner:** `clojure -M:dev:test -i <runner.clj>`.
- **Lint:** `sh scripts/lint.sh` must exit 0.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `docs/adr/`, any `.allium` file, the harness, frozen fixtures, oracle, goldens, the lib, `scripts/`, the orchestrator's test, and every existing test's assertions.

## Live QA the orchestrator will run
- The integrated arc gate.
- Mutation tests:
  - a read still on the managed graph
  - the label not set on an existing target
  - replay ignoring the birth description
  - families ordered oldest first
  - the parent taken from a non-broader link

## Report back
1. Files changed.
2. The parser.
3. Each read's new query.
4. Runner and lint output, pasted.
5. Every test failing because of a managed-only fixture.
6. Red-to-green, honestly.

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
