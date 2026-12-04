# PRD: Official ontology separation

Status: ready-for-agent

**Source of truth:**
- `specs/ontology.allium` (the `LearningOntology` contract and the `SemanticMemory` surface guarantees)
- the standalone library's `specs/ontology.allium`, once tended
- `docs/ontology-separation/DECISIONS.md`
- ADR 0002 (amended), the ADRs [learning knowledge lives in one declared learning ontology](../adr/0009-learning-knowledge-lives-in-one-declared-learning-ontology.md) and [the ontology library owns its namespace and ORC names events by mechanism](../adr/0010-the-ontology-library-owns-its-namespace-and-orc-names-events-by-mechanism.md)

Load-bearing invariants are listed by name here and specified only in the specs.

## Problem Statement

The ontology has been moved out of ORC into a standalone library, but the separation is incomplete. Three gaps remain:

- **The library cannot yet support everything ORC does with graphs.**
  - ORC still calls the library's private namespaces.
  - It runs its own embedding model and its own ColBERT index.
  - It keeps a second copy of rank fusion.
  - It keeps its learning knowledge outside the graph: description claims and Living Descriptions live in ORC read models, and the graph holds placeholder concepts.
  - Its two learning graphs make every learning write lock the whole tenant.
- **Dead or misleading paths remain.**
  - A node key, `:context`, silently disables auto-classification.
  - An abandoned source-to-ontology builder (A1) remains.
  - A tree-profile system remains that nothing reads.
  - Several sites are broken, among them a ColBERT index shared across tenants, rank-fusion weights that do nothing, and tests that do not compile.
- **The library is not yet the general tool it needs to be** for the evolutionary builder and other applications. It lacks:
  - caller-chosen identifiers
  - atomic commits alongside a host's own events
  - relationship maintenance
  - schema rules
  - typed traversal over custom predicates
  - selectable retrieval signals
  - a maintained index layer

Until these gaps close, "ORC is a user of the ontology" is not true. Neither the builder nor any other application can depend on the library alone.

## Solution

The library becomes the single, public, complete home for graph storage, identity, lifecycle, schema, traversal, search and indexes. Embeddings and ColBERT are optional companion packages, and each application chooses its retrieval signals. ORC becomes a pure consumer.

- **ORC's learning knowledge moves into the library.** It lives in one declared learning ontology per tenant. Description claims are graph nodes, and each Living Description is a field derived from its target's claims.
- **ORC stays the author of its learning rules.** Every learning decision commits atomically with its graph changes.
- **ORC's own event names move to its mechanisms:** Living Descriptions, classification and harvest. Older names stay readable.
- **Dead paths are deleted.** Outside consumers (`sormo`, `orc-sessions`) are migrated with their owner.
- **Proof comes from live, falsifiable experiments,** each of which fails before the change and passes after it.
- **Builder support.** The evolutionary builder, a future separate project, gets library support, a proof that its draft shapes land correctly, and a self-contained port dossier.

## User Stories

### Library users: any application
1. As an application developer, I want to create ontologies, concepts and relationships with identifiers I choose, so that retries and replays reproduce the same identities.
2. As an application developer, I want unsupported request keys rejected rather than ignored, so that typos and unsupported fields fail loudly.
3. As an application developer, I want to update a relationship's metadata or retract it, so that I can correct one wrong link without deleting a concept.
4. As an application developer, I want every relationship to have an identifier, including relationships created by an import, so that I can refer to and export it reliably.
5. As an application developer, I want to prepare any batch of graph operations together and receive events, results and a concurrency guard, so that my own command can commit graph changes and my own events in one append.
6. As an application developer, I want to chain prepared batches, so that a concept created in one step can be linked in the next within the same commit.
7. As an application developer, I want a helper that merges the library's guard with my own guard, so that I never hand-build a compare-and-set query.
8. As an application developer, I want writes to conflict only when they touch the same concepts, relationships, URI or hierarchy path, so that concurrent writers to one ontology don't block each other.
9. As an application developer, I want revisions to advance once per commit, so that a snapshot never shows half of a decision.
10. As an application developer, I want import options for existing values (replace, keep, fail) and deleted URIs (recreate, skip), plus a conflict report, so that my application decides whose change wins.
11. As an application developer, I want to declare classes, subclass and sub-property hierarchies, domain and range, functional, inverse-functional, exactly-one, disjoint, symmetric, inverse and transitive rules, so that my graph's meaning travels with its data.
12. As an application developer, I want constraining rules checked on every write by every writer, so that invalid data cannot enter the graph.
13. As an application developer, I want implying rules applied when I read and traverse, so that asking for a general relationship finds its refinements.
14. As an application developer, I want write-once properties and identity-stable classes, so that values and identities my application treats as permanent stay permanent.
15. As an application developer, I want to change my schema and ontology metadata over time, in the same commit as data that needs it, so that model-authored predicates can be introduced inline.
16. As an application developer, I want a schema change that would invalidate existing data rejected with the violating items listed, so that I fix the data before the rule.
17. As an application developer, I want to traverse any predicate, including my own (neighbors, expansion with decay, ancestors, descendants, paths, subgraphs), so that real graph search works on any kind of graph.
18. As an application developer, I want to fuse any ranked result lists with weighted reciprocal rank fusion, so that I can combine my own searches.
19. As an application developer, I want to choose search signals (graph, lexical, embedding, ColBERT) alone or in any combination, so that I pay only for the signals I use.
20. As an application developer, I want a search that asks for an unavailable signal to fail with the signal's name, so that I never receive silently narrowed results.
21. As an application developer, I want a signal that fails mid-search to fail the search unless I explicitly accept a partial search with per-signal status, so that degradation is always visible.
22. As an application developer, I want embeddings maintained by the library from a configured embedder, so that I never pass an embedding function on every call.
23. As an application developer, I want embeddings and other indexes kept as derived data that can be rebuilt, so that changing models never rewrites my knowledge.
24. As an application developer, I want indexes to catch up with the graph before a search by default, so that a concept I just wrote is immediately findable.
25. As an application developer, I want an optional background processor that keeps indexes caught up, so that busy applications rarely wait.
26. As an application developer, I want to define which fields of which classes each index covers, including derived fields, so that I index exactly what I search.
27. As an application developer, I want embeddings and ColBERT as optional companion packages, so that an application without them carries no native machine-learning dependencies.
28. As an application developer, I want ColBERT usable both as a search index and as a reranker, and any reranker usable over any index's results, so that retrieval is composable.
29. As an application developer, I want reads to stay bounded at large scale, so that the library serves real graphs.
30. As an application developer, I want exports to carry attributes, language-tagged labels, annotations, ontology metadata, custom prefixes and relationship metadata, so that exports are lossless.
31. As an operator, I want indexes isolated per tenant and per store, with safe catch-up across processes, so that tenants never share or corrupt an index.

### ORC's learning system
32. As ORC's learning system, I want one learning ontology per tenant holding every description target, so that my knowledge is one coherent graph and my writes never block other ontologies.
33. As ORC's learning system, I want description claims stored as graph nodes linked to their target by the relationship for their kind, so that the knowledge itself lives in the ontology.
34. As ORC's learning system, I want each Living Description derived from its target's active claims, so that it can never drift from its claims.
35. As ORC's learning system, I want targets that receive whole bodies to keep them as their description, so that today's behaviour is preserved.
36. As ORC's learning system, I want each decision to commit atomically with its graph changes and re-derived description, so that a crash never leaves half a decision.
37. As ORC's learning system, I want a decision based on a stale claim set refused and recorded, so that a slow consolidation never overwrites newer evidence.
38. As ORC's learning system, I want claim identities known before commit and stable across replay, so that later deltas can name the claims they act on.
39. As ORC's learning system, I want evidence held as references to turns, so that no placeholder entities appear.
40. As ORC's learning system, I want the evidence basis enforced as write-once by the library, so that the anti-laundering rule holds for every writer.
41. As ORC's learning system, I want behaviours to be their own entities that compose into many shapes, so that their evidence accumulates in one place.
42. As ORC's learning system, I want classification, harvest and domain-family search to use the library's public traversal and search, so that no private library code or copied algorithm remains in ORC.
43. As ORC's learning system, I want the description index to be a library index over the derived description field, so that freshness, tenancy and generations are the library's job.
44. As ORC's learning system, I want my reranker and domain penalty plugged in through the library's reranker interface, so that retrieval stays composable.
45. As ORC's learning system, I want a merged or deleted target handled in the same commit, re-deriving or removing its claims, so that no orphan claim exists.
46. As ORC's learning system, I want my history recorded under older names to keep replaying, counting and guarding correctly, so that learning history is never lost.
47. As ORC's learning system, I want a mint and its birth claims to be one decision, so that a domain family describes itself from birth.

### ORC users and maintainers
48. As a researcher-workflow author, I want auto-classification and R-Inject to behave exactly as before after migration, so that self-learning is uninterrupted.
49. As a custom-tree author, I want to give any node graph context by adding a code node that searches the ontology and writes its own blackboard key, so that retrieval is explicit, traceable and testable.
50. As a custom-tree author, I want no node key that silently disables a feature, so that the workflows I write do what they say.
51. As an ORC maintainer, I want no ORC source to require a private library namespace, so that the boundary is enforced mechanically.
52. As an ORC maintainer, I want the abandoned A1 builder, the tree-profile system and every dead path removed, so that the codebase reflects what runs.
53. As an ORC maintainer, I want the evaluation service to own the switch for its default learning judges, so that ownership matches the only reader.
54. As an ORC maintainer, I want documentation and skills that describe the separated design, so that newcomers learn the real system.
55. As an ORC skill user, I want a skill that teaches building custom graph searches over any graph, so that agents and people use the library well.

### Outside consumers and future work
56. As the owner of `sormo` and `orc-sessions`, I want them migrated to the library's public interface, so that they keep working after the split.
57. As the library's maintainer, I want all changes in one reviewed pull request that passes the library's specification ledger, lints and mutation audit, so that review is tractable.
58. As the future builder developer, I want proof that the builder's draft shapes land through the library, so that porting is low-risk.
59. As the future builder developer, I want a self-contained port dossier, so that porting needs no rediscovery.

## Implementation Decisions

All decisions, with their reasons, are recorded in `DECISIONS.md`. Principles: P1 (no workarounds), P2 (the library is general), P3 (mechanism in the library, policy in the consumer).

**Library core modules:**
- **Identity:** caller-chosen identifiers (G1) and unknown-key rejection.
- **Write model:**
  - a batch `prepare` with chaining (G2)
  - a combinable footprint guard and a specified merge helper (D8, G2)
  - one revision per append
  - the relationship lifecycle (G3)
  - import options and the conflict report (D3)
- **Lifecycle:** delete, rename and merge, integrated with all of the above.
- **Schema:**
  - OWL-lite commands (G7): constraining rules checked on write, implying rules applied on read
  - write-once properties and identity-stable classes (G4)
  - schema evolution with violation reports
  - schema writes take the whole-ontology guard
- **Traversal and search:**
  - schema-aware typed traversal over all predicates
  - public fusion and BM25
  - `search` with selectable signals and the signal-failure semantics
  - generic recipes
  - promoted pure helpers
  - bounded reads (G5)
  - export fidelity (G6)
- **Index layer:**
  - index definitions
  - the Embedder, Index and Reranker interfaces
  - embeddings as derived index data, removed from concepts and stripped from older events (D11)
  - import resolution through the Embedder and the caught-up index
  - checkpointed catch-up (checkpoint stored with the index snapshot, keyed by store, tenant, definition, model and generation; never moves backwards; generations activated by atomic swap)
  - an optional processor adapter
  - a required stable store identifier
- **Companion packages:**
  - the embedding companion (a MiniLM default that fails loudly)
  - the ColBERT companion, moved from ORC (D1). It has no ORC registry dependency, updates incrementally, keeps tenant-scoped generations, emits correct lifecycle events and records its true model label.

**ORC modules:**
- **The ontology-service learning layer:**
  - declares the learning ontology schema (D2, D12)
  - rewrites the single claim-recording choke point to chain-prepare the graph changes and append a mechanism-named decision event under a merged guard
  - routes minting and wholesale writes through `prepare`
  - points the description and claim readers at the library, and takes history from decision events
  - moves classification, harvest and domain-family graph operations onto public traversal and search
  - puts the description index on the library's index layer
  - plugs the reranker and the domain penalty into the library's reranker interface
  - adds lifecycle reactions
  - includes a cutover replay per tenant
- **The orc-service consumers:** classification commits as one chained batch, ORC's own guard composer is replaced by the library helper, and R-Inject gets an internal key.
- **The evaluation service** owns the learning-judge switch.
- **Event names:** a single alias table generates every type set, guard and projection (D10).
- **Removals:**
  - the `colbert-service` brick, its package and its registry provider
  - ORC's embedding code
  - A1 (D6, keeping the embedding-field selection helper)
  - tree profiles and static vocabulary initialisation (D7)
  - the legacy `:context` (D5)
  - the dead groups, projection processors and reindex processors

**Load-bearing invariants**, specified in the specs and named here only:
- **`LearningOntology` contract:** `OneLearningOntologyPerTenant`, `BehaviorsAreEntities`, `DescriptionClaimsAreLinkedNodes`, `EvidenceIsReferencedNotCopied`, `EvidenceBasisIsWriteOnce`, `ClaimIdentityIsKnownBeforeCommit`, `LivingDescriptionIsDerived`, `WholesaleTargetsKeepTheirBodies`, `DecisionAndKnowledgeCommitTogether`, `StaleDecisionsAreRefused`, `LearnedArtifactModelProvenance`.
- **`SemanticMemory` surface:** `SignalFailureIsNeverSilent`, `LegacyEventNamesStayReadable`, `TenantBoundary`, `AuditableEvolution`, `ReadWriteOptInSeparation`, `RerankerFailureLeavesClassificationUncertain`.
- **Retained claim rules:** `RecordClaimDeltas`, `RefuseStaleClaimDeltas`, `RetireExhaustedClaim`, `ValidateAuthoredClaimAtCreation`, `AssembleDescriptionFromClaims`, `DescriptionHistoryIsAppendOnly`, `OnlyValidatedClaimsEnforce`, `ClaimsCarryResolvableProvenance`.
- **The library specification,** once tended: the identity, guard, revision, schema, traversal, signal and index obligations of the library decisions above, plus re-tended `ExplicitConceptLifecycle`, `AtomicHostVocabulary` and `DeterministicResolutionAndMerge`.

**Repositories:**
- **The library:** one branch and one pull request, delivered after ORC's side is proven green.
- **ORC:** depends on the library by local path during the work, and by Git commit at the end. Its pull request opens after the library pull request merges and the experiments are re-run against the merged library.

**Coordination with the library maintainer** (Step 0) is required before the breaking library changes: embeddings off concepts, revisions per append, unknown-key rejection, namespace ownership, the ColBERT companion in the library's CI, and the outside-consumer migrations.

## Testing Decisions

**What makes a good test here.** It exercises behaviour through public seams, against a real Grain store (in memory, and SQLite where durability matters), with fakes only for model and embedding boundaries. Every experiment fails before its change and passes after. A generated test that passes before implementation is a finding, not a success. A test is never weakened to pass: the spec is corrected and re-propagated.

**Seams:**
- the library's public interface: write operations, `prepare` and guards, schema, traversal, search, the index interfaces
- ORC's claim-recording command and its description and claim readers
- classification through ORC's capability boundary
- custom searches through code-node execution
- a replay harness

**Experiments** (S0 and E1–E21, in the plan):
- S0: no private requires
- E1–E3: researcher self-learning, manual-tree learning, judgment
- E4: a custom graph with custom predicates
- E5: the embedder lifecycle
- E6: `sormo`
- E7: builder draft shapes
- E8: consolidation in production
- E9 and E9b: tenant and cross-process index isolation
- E10: lifecycle reactions
- E11: evaluation without ontology
- E12: signal selection and failure
- E13: replay parity against frozen fixtures from the old read model, covering both the replay path and the live write path
- E14: guard concurrency and one revision per append
- E15: catch-up freshness
- E16: schema enforcement
- E17: legacy-name logs
- E18: scale
- E19: the `:context` behaviour change
- E20: identity-stable classes
- E21: no cross-ontology blocking

**Library process:**
- the specification and coverage ledger, with every obligation mapped to real tests
- lints
- the test suite
- the full verification script, including the mutation audit, extended with mutations for the footprint guard, the guard merge, write-once rules and checkpoint monotonicity
- the companion directories included in ledger and lint coverage

**ORC process:**
- focused tests and live QA per slice
- the strict lint
- refreshing the pinned graph specification and the coverage baseline
- one integrated all-bricks test run and a whole-spec weed at the end

**Prior art:**
- *Library:* durable replay tests, property campaigns, mutation tests, Grain host-commit tests.
- *ORC:* the claim, assembly, consolidator and evidence-guard suites; the harvest and recurrence suites; the classifier and R-Inject suites; the legacy-baseline assembly fixture; the domain-penalty cell fixtures.

## Out of Scope

- **Porting the evolutionary builder.** That is a future separate project. This work delivers library support, the E7 proof and the port dossier.
- **Learning-system improvements:**
  - converting wholesale-body targets to claims
  - capping or de-duplicating evidence lists and claim sets (measured, not changed)
  - gating learning from manual trees (D4)
  - splitting `ontology-service` (D9)
- **Property chains,** export only and deferred.
- **Imports that remove a source's vanished concepts.** This is recorded in the dossier as a follow-on.
- **Projecting description text onto concepts beyond the derived Living Description field.**

## Further Notes

- **Re-seeding behaviour is preserved exactly.** A wholesale write to a claim-path tree class replaces its claim-backed body until the next claim decision. The learning ontology keeps this behaviour (see FINDINGS.md).
- **No recorded claim-event fixtures exist.** The production source of the legacy baseline fixture is gone. Replay parity relies on fixtures frozen from the old read model, plus logs generated from the real write paths.
- **Two adversarial review suggestions are not adopted,** because they conflict with recorded decisions: deferring incremental ColBERT, and trimming the schema to what E7 needs. They are revisited only if measurements justify it.
- **Unverified:**
  - whether Grain's SQLite store applies compare-and-set exactly like the in-memory store (E14 runs on both)
  - whether nested attributes survive Turtle export (E7)
- **Story-ordered walkthrough.** A walkthrough of the arc is kept current in this directory as slices land.
