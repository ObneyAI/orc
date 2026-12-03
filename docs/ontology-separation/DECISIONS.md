# Ontology separation: decision ledger

This ledger records each decision settled for the official separation of the ontology from ORC, in the order it was decided. ADRs are written from it once related decisions settle. D1, D2, D10 and D11 are ADR candidates.

## Guiding principles

Every decision is checked against these principles.

- **P1. No workarounds.** Every part of ORC that uses the ontology uses it through the lib's public API, correctly:
  - no private-namespace calls
  - no ORC copies of graph or search algorithms
  - no placeholder concepts
  - no side indexes that ORC runs for itself
  - no tenant-wide scans where a scoped read exists
- **P2. The lib is a general tool.** The ontology lib is a general knowledge store and retrieval tool. It serves ORC's internal learning, the evolutionary builder, and any other application that stores and retrieves information. It makes no assumption that the caller is ORC.
- **P3. Mechanism in the lib, policy in the consumer.** The lib provides general mechanisms: options, reports and readable history. Each consumer decides policy for its own application with them, for example whose change wins, who may delete, and what counts as a contradiction. The lib never models the consumer's actors or authorisation.

## D1: ColBERT is an optional companion of the ontology lib, not an ORC component

**Decision.** ColBERT moves out of ORC and into the ontology lib repository as an optional companion package. It sits next to the DJL embedder companion. It implements the lib's Index and Reranker plug-in points. ORC, the evolutionary builder and other applications get it from the lib repository.

**Removed from ORC:**
- the `components/colbert-service` brick
- `projects/orc-colbert`
- the `:colbert` provider in the `integrations` registry
- every `integrations/capability :colbert` call

ORC's ontology layer wires the companion through the lib's plug-in points instead.

**Retrieval signals are independently selectable.** A search uses any subset of the available signals, and fuses two or more of them with weighted reciprocal rank fusion:
- graph traversal
- lexical (overlap or BM25)
- embeddings
- ColBERT

That allows graph only, embeddings only, ColBERT only, or any combination.

**Signals stay optional on the classpath.** Embeddings and ColBERT come from companions. An application that adds neither has no DJL, PyTorch or ONNX dependency. Existing ORC contract: no model-backed signal unless the application asks for it.

**Missing signals.** If a search explicitly requests a signal whose companion isn't configured, it returns an anomaly naming the missing signal. It never silently drops the signal. With no signal set given, a search uses every configured signal.

**Evidence:**
- ADR 0002 kept ColBERT out of the ontology component only to keep it optional.
- ColBERT depends on Grain, DJL OnnxRuntime and tokenizers, plus one registration call into the ORC registry.
- Every consumer is ontology-related: ORC's description index and domain-penalty rerank, the builder's embed and index step, and orc-sessions' description reindex. The ORC engine never calls it.
- ADR 0002 already pins ColBERT's DJL version to the ontology's.

**Consequences:**
- The single lib pull request includes the ColBERT companion in its own directory, with its own `deps.edn` and test alias. Its tests run in their own JVM.
- ORC and orc-sessions change their ColBERT dependency to the lib repository.
- ORC ADR 0002 is amended to record the move.

## D2: ORC's learning knowledge lives in a declared learning ontology; the living description is a derived view

**Decision.** ORC uses the lib as a true ontology for its learning knowledge.

- ORC declares a **learning ontology**: classes and registered predicates.
  - Classes: tree class, behavioural subtree, node type, tree (fingerprint), claim.
  - Predicates: the `hasFeature` family (`hasCapability`, `hasStrength`, `hasWeakness`, `hasGuard`, `hasRepresentativeUse`), `supportedBy`, `contradictedBy`, `instanceOf`, `composesInto`, and SKOS hierarchy.
- **A claim is a first-class node** with a deterministic identity, derived as today from the recording event and the delta index. It is linked to its target by a predicate for its kind. It carries:
  - content, context guard and recommendation
  - earned support and status
  - an evidence basis that is written once and never changed
- **Evidence is referenced, not copied.** Claims point to ORC's execution episodes by their identifiers.
- **The living description is a derived view.** It is the existing pure `assemble-body` over the target's claims, written as a derived field on the target. The lib indexes it like any other concept field. Individual claims are indexable too.
- **ORC stays the author.** The learning rules stay in ORC:
  - earned support and retirement
  - anti-laundering
  - enforcement
  - the consolidation model and judges

  Each decision is one atomic append: ORC's decision event, the graph changes, and the re-derived description.
- **Node instances** join the graph only when they have claims.

**Replaced option.** Option 1 kept claims outside the graph and stored a pre-assembled description on the concept. It was rejected: the real knowledge would stay outside the ontology, which breaks P1 and P2.

**Requires from the lib:**
- caller-chosen identifiers (G1)
- an atomic host-and-graph commit on existing graphs (G2)
- relationship retraction (G3)
- write-once fields (G4)
- typed traversal
- field-selectable indexes, including derived fields
- bounded reads at scale (G5)

**Proof and migration.** Replay the existing claim log into the graph. Then assemble every description from the graph. The result must match today's description bodies. Claims cannot be rebuilt from sources, so replay from ORC's own log is the migration.

**Supersedes** the "host document corpus" idea. The lib indexes only graph data.

## D10: The lib owns `:ontology/*`, and ORC names its events by mechanism

**Decision.** The `:ontology/*` keyword namespace belongs to the lib: commands, events, and the `:ontology.*` read models. ORC's current `:ontology/*` names are split by the mechanism that owns them.

| Owner | Moves to | What goes there |
|---|---|---|
| The lib | `:ontology/*` | Embedder lifecycle (configure the model, embed concepts, concept embedded), index freshness and lifecycle (ColBERT index records, reindex configuration and state, forced rebuilds), static vocabulary initialisation, concept and ontology reads, export |
| ORC: Living Descriptions | `:living-description/*` | Description claims and their deltas (recorded, refused), description updates at every granularity, consolidation (requested, skipped, failed), consolidation budgets and thresholds, evidence token budget, reflection and promotion evidence exclusions, claim guard |
| ORC: classification | `:classification/*` | Task classification and deferral, behaviour minting, domain-child minting |
| ORC: harvest | `:harvest/*` | Tree-class occurrences, worked-pattern corroboration, shape coherence, judge averages per tree class |
| Evaluation | `:evaluation/*` | The switch that enables the default learning judges. Evaluation is its only reader |
| Deleted | — | The description-to-concept projection processors (replaced by D2's single atomic append) and the dead commands: domain knowledge, learned rules, failure subtypes, evaluation-feedback embedding, build context |
| Pending | — | Tree profiles (D7) and the A1 builder commands (D6) |

**History stays readable.** Grain has no upcasting. New events use the new names, and ORC's projections also accept the old `:ontology/*` names, so existing learning history still replays. Learning history cannot be rebuilt from sources.

**Why:**
- P2: a general tool cannot have its namespace occupied by one consumer's internals.
- In D2's single append, the keyword now says which part is ORC's decision and which part is the graph change.
- Naming each mechanism separately records its owner and readies a later split of `ontology-service` (D9).

**Evidence.** On the port, ORC registers 39 commands, 20 read models and 10 processors under `:ontology`, about 91 keywords. None collides exactly with the lib today. Collisions are imminent with the lib's planned embedder names, which ORC already uses as `concept-embedded` and `embedding-model-configured`. The feature-branch builder redefines `:ontology/create-concept` and `create-relationship`.

## D12: One learning ontology per tenant; behaviours are entities and description claims are features

**Decision.** ORC's learning knowledge lives in one ontology per tenant. It replaces today's separate tree-class and behavioural-subtree graphs. Inside it:

- **Entities.** Tree classes (shapes), domain families, behaviours, node types, trees, and node instances that have claims. Entities are told apart by class or type, not by graph.
- **Relationships.** Ordinary edges inside the one graph: `composesInto` (behaviour to shape) and SKOS `broader` (hierarchy).
- **Features.** Description claims are the features of any description target, linked by the `hasFeature` family.

**Why behaviours are not features of shapes:**
- Behaviours are shared. Every seeded behaviour composes into two or three shapes, and ten shapes are used by two or more behaviours.
- Each behaviour has its own Living Description, its own parent behaviour, and its own classification, minting and harvest.
- Modelled as a feature of each shape, a behaviour's evidence would split into drifting copies. A newly minted behaviour would have no home. The classifier could no longer rank behaviours on their own.

**Why one graph:**
- In the lib, a write loads every ontology connected to its target by cross-ontology edges. It takes a tenant-wide guard whenever more than one ontology is involved (`state.clj` connected-state; `commands.clj` mutation-guard).
- Today's `behavior:composes-into` edge joins the two learning graphs. So every learning write loads both graphs and conflicts with writes to any graph in the tenant, including unrelated ones.
- One graph keeps learning writes on that ontology's scoped guard, and never blocks other applications' graphs (P2).
- ORC's learning knowledge is one domain with one vocabulary. Separate ontologies are for vocabularies that are owned or versioned separately.

**Migration.** D2's replay builds the learning ontology from ORC's logs, so the two existing graphs merge during that replay.

**Follow-on.** Within one ontology, today's guard serialises every concurrent learning write. Lock granularity is D8.

## D8 (G10): The lib locks only what a write read or changed

**Decision.** The lib's write guard becomes fine-grained. A write conflicts only with concurrent changes to its own footprint:
- the concepts it read or changed
- the relationships it touched
- the URI it claims
- the hierarchy path it validated

**Implementation.** Grain's single compare-and-set query covers the ontology's events since the read head. Its predicate tests overlap with the footprint. Grain needs no change.

**Some writes keep the whole-ontology guard:**
- registering a predicate policy
- imports with label or embedding resolution
- any write the caller pins with `:expected-revision`

**Revision numbers change meaning.** A revision is now counted from the commit order in the event log. Writers no longer stamp it. Without that change, two concurrent writes could both claim the same revision. The change is visible to lib users, so it needs the coworker's agreement.

**Host composition.** The lib exposes its guard so a host can merge its own check with the lib's into one atomic append (D2, G2).

**Why:**
- After D12, every learning write targets one ontology. Under the whole-ontology guard, concurrent consolidations of unrelated shapes conflict and must re-decide.
- The fix belongs in the lib for every user (P2). A single writer queue or a retry loop in ORC would be a workaround (P1). Today's managed-graph commit already retries up to 20 times.

**Evidence:**
- Grain applies one `:cas` per append: a query plus a `:predicate-fn` (`event_store_v3/interface/schemas.clj` `::cas`).
- Tag filters match events carrying all the given tags (`in_memory.clj` `set/subset?`). A tag-only query therefore cannot express "any of these concepts changed"; the predicate can.

**Needs:** tests for the uniqueness and hierarchy invariants under concurrency, and a probe showing that unrelated concurrent writes no longer conflict.

## G7: The lib supports a general OWL-lite schema layer

**Decision.** The lib supports a declared schema through its own commands, not through imports only.

**Constraining axioms are checked when data is written:**
- property domain and range
- functional properties
- class disjointness

**Implying axioms are applied when data is read or traversed:**
- subclass hierarchy
- sub-property hierarchy
- inverse properties
- symmetric properties
- transitive properties

For example, a traversal over `hasDescriptionClaim` also follows `hasStrength` edges. Equivalence links (same-as, equivalent class, equivalent property) are non-destructive. Property chains are deferred and will be export-only.

**What ORC's learning ontology declares:**
- domain families are a subclass of tree classes
- `hasCapability`, `hasStrength`, `hasWeakness`, `hasGuard` and `hasRepresentativeUse` are sub-properties of `hasDescriptionClaim`
- `composesInto` runs from behaviour to tree class
- a description claim has exactly one target
- a tree is an instance of exactly one tree class

**Changing a claim's kind.** A description claim's kind can change (ORC's edit operation). The change retracts one edge and adds another in a single commit.

**Why now, when main never needed it.** On main, ORC's own code was the schema. The graph was a skeleton, and the knowledge and its rules lived in ORC read models that nothing else read. D2 moves the knowledge into the graph, which brings four consequences:
- P1: the rules either travel with the data or every reader re-implements them, and that would be a workaround.
- P2: the builder, an MCP server and OWL/TTL export must understand ORC's graph without ORC's code.
- The feature-branch builder already had to add axiom commands to ORC's ontology for real modelling.
- A smaller set would satisfy ORC alone. The general set is chosen for the builder and for the lib's role as a general tool, and is designed once inside the single lib pull request.

**Evidence.** Today the lib's TBox consists of import-only records: a URI, a label, and a domain or range that is stored and exported but never enforced. The predicate policies are symmetric, inverse, hierarchical and cross-ontology. The lib has no class or property hierarchy, no functional, transitive or disjointness rules, and no equivalence links (`core/schemas.clj` `::api/tbox`, `::api/schema-record`).

## D7: The tree-profile system is removed, with no replacement

**Decision.** The tree-profile system is deleted. It recorded strengths and weaknesses by hand and predates Living Descriptions. The deletion covers:
- the commands to record tree strengths and weaknesses
- evaluation classification
- problem mappings
- tree-profile embedding
- node patterns
- their read models and the eight queries over them
- the manual-recording steps in `PATTERN-RECORDING.md`

Nothing in ORC's learning reads or writes it. The RR-32 work already retired its automatic feeder, and its similarity search is dead code.

**Authoring knowledge by hand.** If it is ever needed again, the supported path already exists: a description claim with evidence basis `:authored`, from the CC-9d work.

**Consequences:**
- The orc-sessions end-to-end test that records a tree weakness drops that assertion. That repository belongs to the coworker and is listed under Step 0.
- Old tree-profile events stay in the log with no reader. Their schemas are kept only if Grain validation needs them to read old events.

## D11 (part 1): Embeddings are derived index data, not concept facts

**Decision.** A vector embedding is no longer stored on the concept. Today it is an `:embedding` and `:embedding-model` field in concept events and graph state. Instead, a vector index holds it, built from concept text by the configured embedder.

- It is rebuilt when the embedder's model changes, with no events written to concepts.
- `search` and import resolution read the vector index, not concept fields.
- An application that computes vectors elsewhere supplies them to the index, never as concept facts.

**Why:**
- An embedding is a function of text and model, not a fact about the concept. Every model-backed signal now follows one rule: derived, rebuildable, never the source of truth. That is already the glossary's rule for ColBERT index artifacts.
- Storing vectors in the source of truth makes every model change rewrite the graph.
- It also bloats the event log and graph state: several KB per concept, so hundreds of MB at O*NET scale.
- Any application can swap embedders without touching its knowledge (P2).

**Consequences:**
- This is a breaking change to the lib's concept shape, and needs the coworker's agreement.
- `sormo` migrates from the concept-embeddings read model to the vector index.
- ORC's `concept-embedded` and `embedding-model-configured` names are removed. They are not moved.

## D11 (part 2): Indexes stay fresh by checkpointed catch-up, triggered by reads and optionally by a host processor

**Decision.** Each derived index records the last graph change it absorbed: vector, ColBERT, lexical and graph adjacency. One catch-up mechanism applies the changes since that checkpoint. It is idempotent per event, so redelivery is harmless.

**When it runs:**
- **Before a search, by default.** A search asks for `latest` (catch up first, the default) or `available` (search what is ready).
- **Optionally, in a host processor.** A host with heavy write traffic may run an optional Grain todo-processor adapter that calls the same catch-up continuously, so searches rarely find a backlog.

**ColBERT updates incrementally.** ColBERT indexes gain incremental add and remove: only changed concepts are encoded. Periodic compaction into a new generation is activated atomically.

**Why:**
- Search is correct by default, with no stale reads and no forced rebuilds after a mint (P1). Today's threshold-and-timer rebuilds and the forced rebuild on mint go away.
- It works in any application with no host runtime (P2).
- A busy host stays fast without a second freshness mechanism.

**Replaces:**
- ORC's reindex processors, reindex configuration and state read models
- the forced-rebuild-on-mint marker
- the 10-event and 5-minute rebuild thresholds

## D3: Import conflicts are handled with lib mechanisms and consumer policy

**Decision.** The lib gives imports three mechanisms and leaves the conflict policy to each consumer (P3).

- **`:on-existing`:** what happens when an import supplies a different value for a field that already has one.
  - `:replace` keeps today's behaviour and stays the default.
  - `:keep` keeps the stored value.
  - `:fail` rejects the import.
- **`:on-deleted`:** what happens when an import names a URI that was deleted earlier.
  - `:recreate` keeps today's behaviour and stays the default.
  - `:skip` leaves the URI deleted.

  Deletion is already a fact in the event history, so the lib needs no tombstone storage.
- **Conflict report.** The import result lists every field whose incoming value differs from the stored value, with both values. It also lists every touched URI that had been deleted, with its deletion event. A consumer records contradictions or applies its own rules without re-reading the graph.

**Writer identity stays out of the lib.** The lib records no author for manual writes. Who did what is the consumer's concern, recorded in its own events. ORC already does this through D2's atomic append. Imports keep their source identifier, which the lib needs for source versions.

**ORC and the builder** import with `:keep` and `:skip`, and record contradictions from the report. That fixes audit finding H1, where extraction overwrote a human-authored concept, at the consumer and without a lib authorship model.

**Rejected:**
- *Source-aware merge,* where the lib tracks which source set each field. It requires the lib to model identity and authorship, which is application policy.
- *Keep by default.* It breaks compatibility, and a corrected source could not fix its own data without an override.

**Lifecycle interaction:**
- **Rename and merge** redirect later imports, so a re-import of an old or merged URI lands on the surviving concept, where `:on-existing` applies, unless a live concept holds that URI again.
  - **Correction found writing slice 07:** this is new behaviour, not existing. Today's redirect mappings only follow earlier import-resolution mappings, so a plain re-import of a renamed or merged URI creates a duplicate concept.
- **ORC as author.** ORC re-derives a merged target's Living Description in the same commit. It deletes a target's description claims together with the target. G7's rule that a claim has exactly one target forbids orphans.
- **Indexes** catch up on delete (entries removed), rename (re-keyed) and merge (the target is refreshed).

**Follow-on for the builder port dossier.** An import that removes a source's own concepts when they vanish from the source is a separate capability. Today imports never delete.

## D5: `:context` is retired as an author-written node key

**Decision.** Authors no longer write `:context` on nodes.

- **Legacy keys removed.** `:problem-type`, `:include-patterns`, `:include-failures`, `:tree-id` and `:self-learning?` leave the DSL and docs. Their only reader was the dead `apply-ontology-context`.
- **No more silent switch-off.** A node's `:context` no longer turns off auto-classify.
- **R-Inject gets its own key.** It stores the classifier's output under an internal runtime key that authors cannot set. Author input and runtime state no longer share one key.
- **History stays readable.** Persisted `:sheet/node-context-set` events stay readable and are ignored.

**Graph context for any node is its own step.** A code node queries the ontology through the lib's public API (typed traversal, search, fusion), writes its result to its own blackboard key, and the consuming node reads that key. This is taught by the new ORC skill (Phase 6).

**No "pin a tree class" option is added.** If one is ever needed, it will be an explicit researcher option, not a side effect of another key.

**Behaviour change.** A persisted researcher node that set `:context` starts auto-classifying. Real occurrences are checked before the change lands.

## D6: The old A1 builder is deleted in this arc

**Decision.** Main's original source-to-ontology builder (A1) is deleted now. The deletion covers:
- `build-from-sources`, `evolve`, `extract-unified`
- the csv, json, sql, unified and exploration extraction sheets
- the field-analyzer workflow
- build-state recording
- its 46 code-function aliases
- its command registrations in `orc-dev`
- its tests, including the real-LLM end-to-end test
- its docs

The feature-branch evolutionary builder replaces A1.

**Carried forward:** `detect-embedding-fields`, which picks the concept fields worth embedding. Under D11 it becomes a field-selection helper for index definitions. It is the only A1 piece the new builder reuses (`deterministic_skeleton.clj:676`).

**Consequences:**
- Until the new builder lands, ORC has no source-to-ontology builder. Nothing in production uses one today.
- Persisted A1 sheets stop resolving. Rebuilding is accepted.

**Evidence:**
- No production dispatcher: `orc-dev` registers the commands and nothing sends them.
- No use in sormo, orc-sessions or agent-console.
- A1 was ruled out earlier ("didn't work").

## Builder positioning (input to the builder port dossier)

The evolutionary builder becomes a **separate tool in its own project**, in the same pattern as the MCP sheet builder. It consumes the ontology lib for its graph, indexes and search, and consumes ORC as a library for workflow execution. It is not an ORC component. The dossier describes the port on those terms: dependencies, its own event namespace (`:evolution/*`, per D10), and its own decision records.

## G2: A general `prepare` for atomic host-and-graph commits

**Decision.** The lib provides a general `prepare` for any batch of lib operations:
- creating and updating concepts
- adding, updating and retracting relationships
- delete, rename and merge
- import
- schema changes

All operations in a batch are validated together against current state. `prepare` returns three things:
- the events
- the results
- a combinable concurrency guard: the fine-grained footprint guard from D8

A helper merges the lib's guard with the host's own guard into the single compare-and-set check that Grain allows per append.

**How hosts use it.** A host returns the lib's events, its own events and the merged guard from its own Grain command. Grain's command processor then appends them atomically. ORC does this for every learning decision (D2), and the builder does the same.

**Single-operation functions stay.** `create-concept!` and the other single-operation functions remain as conveniences built on `prepare`, so there is one validation path.

**It generalises** `ai.obney.ontology.grain/prepare-vocabulary`. That function proved the pattern, but it can only create: it skips existing concepts and edges.

**Rejected:**
- *The lib performs the append itself.* That conflicts with Grain's command model, in which the command processor performs the append.
- *Separate graph and host appends.* They are not atomic, and a crash between them leaves half a decision.

## G1: Callers may choose identifiers; unknown keys are rejected

**Decision.** A caller may supply the identifier of an ontology, a concept or a relationship. The lib generates one when none is supplied.

- **Collision.** Supplying an identifier that already belongs to a different entity is a conflict.
- **Retry.** The same identifier with the same payload replays the original result.
- **Unknown keys.** The lib rejects request keys it does not support, instead of silently dropping them. Today `:ontology-id` and `:concept-id` are silently ignored, confirmed by a live probe.

**Why:**
- D2's replay migration needs description claims with deterministic identities, derived from the recording event and the delta index. Otherwise replay mints new identities and the parity test cannot pass.
- The builder needs identifiers derived from drafts and chosen per run, plus stable relationship identifiers for the reified RDF statements of its ADR-0015.
- Any application keeping its own identifiers needs retries and replays to reproduce identities (P2, P3).
- The silent drop of unknown keys is a hidden failure (P1).

**Refinements found while building slice 03:**
- **Entity identity, not request identity.** A chosen identifier is never a retry key; retries match by request identifier alone. The same identifier and the same definition replay under any request identifier.
- **Identifiers are never resurrected.** A deleted or merged-away concept's identifier is retired. Reusing it is a conflict, so a reference by identifier can never silently move to a new entity.
- **Scope.** Ontology identifiers are unique within the tenant, concept identifiers within their ontology.
- **Imports follow the same rules.** An import entry's `:concept-id` is honoured. An entry that conflicts with an existing identity is a conflict. Nested entries accept only the concept-creation fields; opaque data belongs in `:attributes`.
- **Command-namespace fields are reserved.** The library replaces them, which preserves the existing payload-cannot-change-the-operation behaviour.

## G3: Relationships have a full lifecycle

**Decision.** Every relationship has an identifier, including relationships created by an import. The caller supplies it (G1) or the lib generates it. Relationships gain two operations, each with its own event and each usable inside `prepare` (G2):
- **update metadata**
- **retract**

**Uniqueness is unchanged.** There is at most one relationship per source, predicate and target.

**Export.** Relationship metadata is written as reified statements whose IRIs derive from the relationship identifier. This meets the builder's ADR-0015.

**Why:**
- D2 needs it. A description claim's kind change retracts `hasStrength` and adds `hasWeakness` in one commit.
- Correcting a wrong link, such as a bad `composesInto`, must not require deleting a concept.
- The builder needs stable relationship identities and metadata history: confidence, evidence, validity period, superseded-by.
- Today the lib can only create relationships. Imported relationships have no identifier, metadata is never exported, and the only removal is deleting a whole concept.

**Rejected:** *retract-only.* Changing metadata by retract-and-recreate loses the relationship's identity.

## G4: Immutability is declared in the schema and enforced by the lib

**Decision.** G7's schema layer gains two constraining axioms. Both are checked when data is written and enforced against every writer.

- **Write-once properties.** A value may be set once and never changed.
- **Identity-stable classes.** Instances cannot be renamed, merged or deleted.

Each consumer declares which properties and classes are immutable (P3):
- **ORC** declares a description claim's evidence basis write-once. This is the anti-laundering rule from the CC-9d work.
- **The builder** declares its minting-revision pointer and concept kind write-once, and its landed concepts identity-stable (its ADR-0002).

**Why.** Under D2 these values live in a shared lib graph. A rule each consumer enforces only in its own commands can be bypassed by any other writer. Enforcing in the lib makes the rule hold no matter who writes. It is the same pattern as G7's other write-time checks: general, declared by the consumer, enforced by the lib.

**Rejected:**
- *Consumer-only enforcement:* bypassable.
- *Hard-coded fields in the lib:* breaks P2 and P3.

## Signal failure: loud by default, partial only by the caller's choice

**Decision.** When a configured signal fails during a search, the search returns an anomaly that names the signal and the cause. Examples: the ColBERT model fails to load, the embedder throws, or a call times out.

A caller that prefers partial results passes `:on-signal-failure :partial`. It then receives the remaining signals' results with a status for each signal, so the gap is visible and can be recorded. (Superseded for ORC's classifier: it defers when its only signal fails. See "Found in slice 37" and "Decided in the end-of-arc grill: the classifier defers when its only signal fails".)

**Why:**
- It is consistent with D1: requesting a signal that cannot be served is an error.
- It follows the rule against silent fallbacks.
- It keeps the policy with the consumer (P3).

**Replaces** the glossary's "graceful degradation", under which an absent or failing ColBERT signal silently narrowed the search and never raised an error. The glossary term is now **Partial search**.

## Defaulted (recommendation adopted without a grill; reopen on request)

These mostly serve the builder and general use rather than the split itself.

- **Schema evolution (G8, G9, policy changes), confirmed by the user as option A.** Schema and ontology metadata change through `prepare` (G2). That covers adding, changing or removing predicates, axioms, classes, and metadata such as title, version, licence, creator and description.
  - A schema change can ride in the same commit as the data that needs it, so model-authored predicates are registered inline.
  - A change that would make existing data invalid is rejected, with the violating items listed.
- **Export fidelity (G6).** Export writes the following, with relationship metadata as reified statements (G3):
  - concept attributes, including typed and QUDT values
  - language-tagged labels and comments, with `@en` no longer hard-coded
  - see-also and is-defined-by annotations
  - the ontology header
  - custom prefixes
- **Scale (G5).** This is required work, not a choice: bounded or streaming reads, with no full-state rebuild per read. D2 multiplies node counts, so it lands with the lib work.

## Refinements found while planning

Two adversarial reviews of the consolidated plan, checked against the code, refined the decisions above as follows. None reverses a decision. Where an entry above conflicts with this section, this section wins.

- **D2, claim identity.** Grain assigns `:event/id` only at append (`event_store_v3` `::appendable-event`), so today's `<event-id>#index` claim identity cannot be named inside `prepare`.
  - A new claim's identity is computed when the batch is prepared and carried in the decision event. (Refined: a version 7 layout UUID that sorts in creation order. See "Found by the behaviour-parity harness: claim identities sort in creation order".)
  - Migrated claims keep their legacy identities. A delta's `:target-claim` accepts both forms.
- **D2, evidence.** Evidence stays as claim attributes: lists of episode references. There are no `supportedBy` or `contradictedBy` edges, which would need placeholder episode concepts (P1).
- **D2, identity across granularities.** Concept URIs are qualified by granularity, and each granularity maps to a class.
  - A tree-class seed recorded under both `:tree-class` and `:tree-fingerprint` therefore yields two distinct targets.
  - Node instances with wholesale bodies also join the graph.
- **D2, scope.** Only tree-class targets use claim deltas today. Node-type, node-instance and tree-fingerprint targets (behaviours included) keep wholesale bodies as description fields. Converting them to claims is out of scope.
- **D2, history and the claim-set version.**
  - Description history comes from ORC's decision events, each carrying the assembled body.
  - The claim-set version stays an ORC host guard, defined as "no claim-delta event for this target after read head H". It counts legacy names and merge or delete reactions, and is merged with the lib's footprint guard.
  - ORC drops laundering edits before `prepare`, so the lib's write-once check is a backstop and never fails a whole batch.
  - Retired claims stay as nodes with status `:retired`, excluded from the derived view.
- **D10.**
  - One alias table generates every `:types` set, every compare-and-set query and every projection, so legacy names keep working everywhere. A lint enforces this.
  - Legacy command names keep aliases until orc-sessions migrates its own command sends.
  - Correction to the D10 table: the lib does not gain embedding or forced-rebuild events, because D11 removes them.
- **D8.**
  - **Footprints per check:**
    - hierarchy: the outgoing hierarchical edges of the visited ancestor set, sub-properties included
    - functional and inverse-functional: the counted concept's edges across the sub-property closure
    - exactly-once: the instance's edges across the sub-property closure, in the restricted direction
    - disjointness: the instance's class, which is its entity type (see G7, class membership)
  - **Schema and policy writes** take the whole-ontology guard, and every footprint conflicts with any schema or policy event since its read head.
  - **Revisions** advance once per append, not once per event. A result takes its revision from the log after the append, and a retry reads it from the log.
- **G2.**
  - `prepare` accepts an earlier prepared batch (chaining). A mint and its birth claims therefore form one batch.
  - **The guard-merge helper is specified:**
    - types are the union (none if any guard has none)
    - tags are the intersection
    - every guard records its read position as `:after`, and the merge uses the minimum. A guard prepared against an empty history has no `:after` and covers all history, as does any merge containing it. Grain requires a real event id for `:after` and forbids `:as-of` with `:after` (found building slice 05)
    - `:limit` and `:reverse?` apply only after each guard re-filters its own view
    - merged guards can be merged again
  - It replaced ORC's own composer, which is deleted. A checkpointed classification commit merges its guards through the `:ontology :merge-guards` capability.
- **G7.** The schema adds inverse-functional and exactly-one rules, checked at write time across the subclass and sub-property closure.
  - **Class membership (decided while preparing slice 08).** A concept's class is its entity type, and declared superclasses make it an instance of those too. There is one class per concept.
    - Evidence: the builder already types concepts by the entity types its model spec declares, and every ORC learning target has exactly one class.
    - No type relationships are added. That matters at around 40,000 concepts, and export writes the entity type as `rdf:type`.
    - Optional type relationships can be added later without breaking this.
    - Rejected for now: type relationships to class concepts as the only mechanism, because they need one extra relationship per typed concept.
  - **Managing the schema.**
    - Classes and properties are declared through the lib's own commands at any time, including in one batch with the data that needs them.
    - A concept's class changes by updating its entity type, and the change is checked like any other write.
    - New properties, such as a new claim kind refining the general claim property, are declared when needed.
    - Changing an existing declaration over existing data is slice 10: the change is rejected with its violations listed.
  - **Where the axioms live.**
    - A property's axioms live in its registered predicate policy: refinements, domain, range, and functional or inverse-functional. One declaration per property.
    - A class's axioms live in its class declaration: superclasses, disjoint classes, and exactly-once restrictions (outgoing or incoming).
    - Schema records carried by imports stay descriptive and exported, as today. They are not checked.
- **G7 implications on read (decided while preparing slice 09a).**
  - Implying rules apply through optional selections on the existing reads, so unfiltered reads are unchanged.
    - `get-relationships` takes a property (returning its refinements and views), a concept, a direction and a transitive flag.
    - `get-concepts` takes a class (returning subclass instances).
  - A transitive property's closure is returned only on request. Inferred relationships are marked and never stored.
  - Slice 09 is split. 09a covers refinements, subclasses and transitivity, which ORC's claim reads need. 09b covers equivalent classes and properties and non-destructive same-as.
  - Slice 11 builds traversal on the same closures.
- **ORC learning schema (decided while preparing slice 25).**
  - **Corrected in slice 27b:** target URIs are `learning-target:<granularity>:<id>`, not today's `<granularity>:<id>`. The managed graphs persist after the cutover, and ORC's tenant-wide URI-keyed readers (`get-concept-map` and its URI lookups) broke when the same URI appeared in two ontologies. Claim URIs stay `claim:<id>`.
  - Classes are `learning:*`, under a common `learning:DescriptionTarget`, with `DomainFamily` under `TreeClass`.
  - Claim kinds refine `learning:hasDescriptionClaim`.
  - `learning:composesInto` has its inverse `learning:composedOf`.
  - **Deviation from G7's text:** `learning:instanceOf` is at most one, not exactly one, because ORC records descriptions of tree fingerprints before they are classified. Slice 29 revisits it with evidence from the classification batch.
- **D2 retired claims (refined from slice 26's finding).** Today's fold keeps a retired claim's pre-retirement status (`:candidate` or `:validated`). Behaviour is preserved by default, so a retired claim node keeps that status and carries a separate retirement marker, and it stays out of the derived description. The decision's "status `:retired`" means marked retired, not a status value. Slice 27 implements it.
- **Search signals (decided while preparing slice 12a).**
  - The late-interaction signal is named `:late-interaction`, not after ColBERT. ColBERT is the companion that provides it (P2).
  - A request's `:ontology-id` is accepted and ignored, because the positional ontology always controls. The boundary tests pin that a request can never redirect a call's scope.
  - A failing signal returns a `:cognitect.anomalies/fault` naming the signal and cause, instead of propagating the exception.
- **G4 (refined while preparing slice 10a).**
  - A write-once "property" is a path into the concept, declared per class: a mutable concept field such as the entity type (the builder's concept kind), or one attribute key (ORC's evidence basis, the builder's minting pointer).
  - Write-once and identity-stable rules bind instances of the class and its subclasses, and instances that existed before the declaration.
  - An identity-stable concept cannot be renamed, merged away or deleted, or move to a class without the rule. Merging another concept into it keeps its identity and is allowed.
  - Slice 10 is split. 10a covers write-once and identity-stable; 10b covers changing existing declarations, with violations listed, and updating ontology metadata.
- **D11.**
  - "Supplying vectors" means the host supplies its own Embedder.
  - Import resolution embeds incoming text through the Embedder and reads the index caught up to the command's read head.
  - Legacy `:embedding` fields are stripped when old events are applied, with a read-model version bump.
  - **Index checkpoints** are stored with the index snapshot, keyed by store, tenant, index definition, model and generation:
    - writes are atomic and checkpoints never move backwards
    - there is a lock per key
    - a new generation is activated by an atomic swap
    - index lifecycle is not graph state, so it never touches revisions or guards
    - a stable `:ontology/store-id` is required
- **D7.** Static vocabulary initialisation is deleted with the tree-profile system, not moved to the lib.

- **Behaviour preservation for Living Descriptions.** Moving descriptions into the learning ontology keeps today's behaviour exactly, including the edge cases the slice-21 oracle froze. One such edge case: a whole body written to a claim-backed target stands until the next claim decision re-assembles the description.

## Open questions for the end-of-arc grill

- **G6 export encodings (slice 14). Decided by the user: the full set below.** Today's export writes only a concept's label, alt labels, entity type and a `:definition` key that concepts do not have. It drops `:description` and `:attributes`, and it tags every label `@en`.
  - The lib's concepts and ontologies have no fields yet for:
    - language-tagged labels and comments
    - see-also and is-defined-by annotations
    - header fields beyond name, description, scope and base URI (version, licence, creator)
    - custom prefixes
  - Slice 14 must pick how each is held and encoded. Proposals, each a general RDF choice:
    - **Description:** `skos:definition` as a plain literal.
    - **Scalar attributes:** one statement each under the ontology's base IRI, as an XSD-typed literal.
    - **Nested or collection attributes:** an `rdf:JSON` literal.
    - **Language tags:** a concept may hold `{lang text}` labels. Plain strings are exported untagged, with no `@en` default.
    - **Annotations and the header:** first-class optional fields, exported with their standard RDFS, OWL or Dublin Core predicates.
    - **Custom prefixes:** an ontology-level prefix map used to expand compact IRIs. N-Triples itself has no prefixes.
  - The round trip is: export, then `import-rdf!` into a fresh ontology, then export again; the two exports are identical and the concepts are equal.

## Found while building slice 29b: behaviors compose into observed trees too

- **The data the managed graphs hold:**
  - `:parent-tree-id` and `:behavioral-subtree-ids` are set only on tree-fingerprint descriptions.
  - The managed tree-class graph files an observed tree as a `tree-class:<id>` node under its tree class, conflating the two kinds.
  - The consolidator's inferred behaviors compose into that observed tree.
  - A behavior's own `:composes-into` names tree classes (seeds).
- **What changes, under preserve-behaviour-by-default.** The learning schema is refined so today's data fits:
  - A new class `learning:Shape` sits over `TreeClass` and `TreeFingerprint`.
  - `composesInto` ranges over shapes.
  - `BehavioralSubtree ⊑ TreeFingerprint`, since a behavior's description is a tree-fingerprint description.
  - An observed tree's parent tree class is `instanceOf`, which is functional, so a move replaces the link.
  - Other links stay add-only, as the managed graphs' links are.
- **Spec.** `BehaviorsAreEntities` is tended accordingly.

## Found after slice 30c: the family search reads only birth descriptions

- **What the code does, before the separation and after it.**
  - The merge judge's nearest-family search matches the would-be family (its signature and the researcher's reasoning) against each existing family's birth description: the one or two sentences written at the mint.
  - What a family learns afterwards (its claims, assembled into its Living Description) is never part of that search.
  - The classifier's description search is different: the old reindex put every target's current Living Description into the ColBERT index, families included.
- **Why it matters.** Descriptions exist so the system can find the family that fits a situation. A family's learned claims say where it applied, so they are the text a new situation should match.
- **Why the embedding index alone cannot do it.** The MiniLM embedder reads only its first 256 tokens, so a long Living Description would be mostly cut off. ColBERT matches passage by passage, so a situation can match the one part of a description that fits.
- **Decision (the user's intent; recommended).** In slice 31, after the old ranking is reproduced exactly, the family search moves to the late-interaction index over each family's birth description and Living Description. The change is measured on the frozen scenarios and reported before it is kept. It is listed as a decided change in `issues/BEHAVIOR-PRESERVATION.md`.
- **Lib need.** An index definition selects top-level concept fields only. The Living Description is held under the concept's `:attributes`, so the lib index definition gains a general way to select a nested field. Slice 31's description index needs the same thing.


## Found while planning slice 31: the LLM reranker and the domain penalty stay ORC steps

- **What the code does.** `search-descriptions` recalls rows from the ColBERT description index, then runs ORC's own pipeline:
  1. the granularity and exclusion filters
  2. one representative row per tree class
  3. evidence enrichment from the learning ontology
  4. the structural richness cap
  5. the LLM reranker
  6. restoring axis siblings
  7. the domain penalty over the reranker's fitness
  8. a re-sort and the final `k`

  The LLM reranker returns judgments that later steps read: `:reasoning`, `:fitness-score`, `:domain-coverage`, `:domain-label` and `:domain-reasoning`. The domain penalty scales that fitness by MaxSim contrasts of the task against avoid and good-when texts.
- **Why not the lib's Reranker protocol.** The protocol reorders a search's fused candidates and returns `{:uri :score}`. Through it:
  - ORC's reranker would see candidates before ORC's folding and enrichment.
  - Its judgments could not come back.
  - Candidates it leaves out would be kept, where ORC drops them.

  Preserving behaviour is therefore impossible through the protocol as it is. Working around it, by having the reranker do ORC's folding or by passing its judgments through a side channel, would break P1.
- **Decision (preserve behaviour; recommended).**
  - ORC's search recalls through the lib's late-interaction search.
  - Its pipeline stays ORC policy (P3).
  - The domain penalty scores texts through the ColBERT companion's `score-texts`, with each text kept whole at 464 query rows, as the old in-memory rerank did.
  - PRD user story 44 is met in part: the domain penalty uses the companion, but neither step plugs into the lib's Reranker protocol.
- **For the end-of-arc grill.** Should the lib's Reranker protocol let a reranker annotate what it ranks (for example, reasoning kept on each result), so a judging reranker like ORC's could plug in without loss?
- **Also found.**
  - **Matched passage.** ORC's search returns each hit's best-scoring passage as `:content`, not the whole summary, and the reranker, R-Inject and the domain penalty read it. Lib slice 18d makes the late-interaction signal name each result's best passage and its text, so `:content` is preserved exactly.
  - **Dead code.** `hybrid-search`'s ColBERT signal has no production caller, so it goes with the dead groups (slice 36).
  - **Query truncation.** The consolidator's `query-truncation` budget is reachable only for tree-fingerprint claims, which no writer records. It moves to the companion's `query-truncation` unchanged.

## Found while planning slice 24: what goes with `colbert-service`
- **Hybrid search's ColBERT signal goes now, not in slice 36.** Slice 24 removes the `:colbert` provider, and that signal was its last caller. Hybrid search keeps the graph and embedding signals. A request that names ColBERT gets what it got whenever the service was absent. Recorded in BEHAVIOR-PRESERVATION.
- **orc-dev's store id.** orc-dev keeps its events in memory but gave the library one fixed store id and a persistent index directory, so each start was a new store under an old id.
  - This breaks the library's rule that a store id names one event store.
  - Reproduced: the fault is not visible, because every fresh store declares the learning ontology before anything else, and that schema change rebuilds every index from the graph.
  - **Decision:** each start gets a new store id and an index directory of its own, removed when it stops. A configured store id or index root is used and kept, for a durable store.
  - The bench runner builds the same host context through the same orc-dev function: its indexes live in its cache directory and go with it. This also resolves the slice 36 note that bench searches found nothing.
- **Development benches deleted.** `cc16_shadow_rate`, `cc17_costs`, `cc17_query_lengths` and `cc17_search_latency` measured `colbert-service`'s own encoder, index store and penalty internals. Their results stay in the build-timeline records. Tools that only scored texts with ColBERT now use `penalty-model-rerank`, which reproduces the old `rerank`.
- **Kept: two general mechanisms with no user today.** `orc-colbert` was the only add-on package. The package-overlap half of `lint_package_disjointness.bb` and the integrations brick's loading of a declared `integration-capabilities` map are general and fixture-tested, so they stay, with an empty add-on set.
  - **For the end-of-arc grill.** Keep them for a future add-on package, or delete them as unused?

## Found while planning slice 32: how ORC merges and deletes its own targets
- **Nothing merges or deletes a target today.** Slice 32 adds ORC's own two decisions, `:living-description/merge-targets` and `:living-description/delete-target`, as PRD story 45 requires. Each is one commit: ORC's decision event, the library's own `:merge-concepts` or `:delete-concept`, and the claims it moves or removes.
- **The library already prevents orphans.** Its `:exactly-once` restriction on claims is checked on every write, so a plain library delete of a target that holds claims is rejected. A plain library merge keeps the survivor's fields and redirects every edge, which leaves the survivor's Living Description stale and the two claim orders colliding. ORC's merge decision exists to re-derive both.
- **Policies chosen (new behaviour, no precedent to preserve):**
  - **Claim order:** the survivor's claims first, then the merged target's, each in its own order. Retired claims follow the same rule.
  - **Description:**
    - Claim-backed (either side): the survivor's description is re-assembled with today's `assemble-body`, keeping the survivor's graph fields and its last consolidation's evidence count. A merge consumes no evidence.
    - Otherwise: the survivor keeps its whole body.
  - **Granularity:** a merge has one granularity by the command's shape, so a cross-granularity merge cannot be asked for.
  - **Versions:** the claim-set version counts merges and deletions as well as claim deltas, so a decision based on either claim set is refused and a re-described identifier starts at a version the store agrees with.
  - **History:** append-only. The survivor gains the re-assembled version; a merged or deleted target's history is kept.
  - **The decision event carries the merged target's value**, so a later fold of the survivor's events alone reproduces the merge.
  - **Delete order:** claims first, then the target, so no step leaves a claim without its target.
- **Rename is not an ORC decision.** ORC addresses a target by its granularity and identifier. A library rename of a learning target keeps its claims and description, but takes it out of ORC's addressing.
  - The library's `:identity-stable?` would forbid rename, but it also forbids merge and delete, which ORC needs.
  - **For the end-of-arc grill.** Should the library let a class forbid rename alone, for hosts whose URIs encode identity?

## Found while planning slice 23: what is dead, what is a copy, and what sormo loses
- **Dead in ORC.** A survey found every remaining private library call, and every write or read of a vector stored on a concept, unreachable from ORC's production code. This covers:
  - the re-exports of the library's BFS, link expansion, RRF, batch merge, quick search and temporal scoring
  - ORC's hybrid search and semantic concept search
  - the embed commands
  - two read models with no event source

  No learning path reads a stored embedding. Slice 23 deletes all of it and adds a static check, the S0 lint, that no ORC code reaches `ai.obney.ontology.core`.
- **sormo is the one live user.** It uses `hybrid-search` with the embedding signal and the `:ontology/embed-concepts-batch` command. sormo pins its own ORC version, so nothing breaks until it upgrades. Its migration (slice 38) moves it to the library's `search` with a vector index its host defines. This is a breaking change for sormo, and it belongs to the final library PR's coordination.
- **Split: copies on live paths move later (slice 23b), each with a measured parity check.**
  - classify-task's `rrf-fuse` copies the library's RRF, but orders exact ties by hash order where the library's `fuse` orders them by URI.
  - The domain penalty's embedding fallback computes cosine without the library's scaling and clamping, and embeds with ORC's own DJL code where the library has the `embed-djl` companion.
  - Swapping either can change rankings in ties or scores in their last bits, and the goldens cover the penalty's embedding scorer. So they move in 23b, against the goldens, not in a deletion slice. 23b also gives the penalty a host-supplied embedder, as 31b did for its ColBERT model.

## Found while building library slice 15b: resolution by meaning through a vector index
- **Semantic matching runs only when the policy asks for it, with a similarity threshold.**
  - Before, `{:match-labels? true}` alone matched by meaning at 0.85, but only when the caller supplied vectors on its concepts. That was the caller's explicit act.
  - Vectors now come from a host's index. If defining an index for search also turned on semantic matching, a search configuration would silently change how imports resolve.
  - So the explicit act is now the threshold. A policy without one matches labels only. A threshold with no vector index, or with several and none named by the policy's `:index`, is rejected.
- **For the end-of-arc grill.** In a prepared batch, a concept an earlier operation of the same batch creates is not yet in the index, which reads the recorded graph. So it is not a semantic candidate for a later import in that batch, though it is a label candidate. Should the library embed the batch's own pending concepts for the comparison?

## Planning library slice 11b: bounded paths and subgraphs
- **Both reuse the other traversals' steps:** the same views, property filters with refinements, and directions.
  - So a filter naming only part-of, walking `:both` from the whole, takes the whole's own view of that relationship (has-part), and the filter then drops it, exactly as `neighbours` does.
- **`paths`:** simple paths, shortest first, then a deterministic order. Bounded by `:max-depth` (default 3) and `:max-paths` (default 10).
  - `:to` may name a concept in another graph as `{:ontology-id :uri}`, since a permitted link can reach one.
  - The start and the end must differ.
- **`subgraph`:** concepts within `:max-depth` (default 1) of the seeds, nearest first. Cut at `:max-concepts` (default 100), and it says so with `:truncated?`.
  - **Its relationships:** every stored relationship among the kept concepts that a followed property shows, either directly or through an inverse or symmetric view. Each is returned once, as stored.
- **For the end-of-arc grill:** are these defaults right for the builder and for code-node graph context, and does either need a weight or a score?

## Found in slice 37: the classifier's partial search does not apply
- **What was recorded.** The signal-failure decision gives, as its example, "ORC's classifier chooses partial results and records the degraded signal".
- **What was built.** Slice 31 put description search on one signal, late interaction over the description index, so a partial search has no other signal to keep. Today:
  - a missing index finds nothing, and classification takes its cold path, as before
  - a failing signal makes `classify-task` throw, and the node is not classified
- **Why this is a grill question.** Preserving the old behaviour exactly is impossible: the graph and embedding signals it narrowed to no longer exist for descriptions.
- **For the end-of-arc grill:** when its only signal fails, should the classifier:
  - throw, as now
  - defer as uncertain, recording the failed signal on the classified event
  - take a partial search, which finds nothing and would then mint a fresh class while the model is broken

## Planning library slice 09b: equivalences
- **Equivalence follows OWL.** Equivalent classes have the same instances, and equivalent properties the same relationships, for every read and every rule. A read-only equivalence was rejected: it would make "an instance of C" mean one thing to reads and another to rules.
- **One mechanism.** The library's two closure walks (a class's superclasses; a property's generalisations, from which refinements derive) follow equivalence both ways. Every read and rule built on them inherits it, and the existing cycle checks are untouched.
- **Checked like any other schema change.** Declaring an equivalence that the existing graph breaks, or that contradicts a disjointness, is rejected with the violations listed. Registering a property gains this check, because its rules now bind its equivalent's relationships.
- **`owl:sameAs` is symmetric and transitive by default,** so its closure can be read. It never merges, renames or changes the concepts it links.
- **For slice 14:** RDF export and import of `owl:equivalentClass` and `owl:equivalentProperty`.

## Found while planning slice 23c: logic purity is wider than the separation
- **What was measured.** 67 of the 477 definitions in ORC's ontology `logic.clj` reach an effect through their transitive callees: library reads, integrations capabilities, and command or query processing. Most of these effects predate the separation.
- **Why it is not this arc's work.** Moving them to orchestration files would touch the whole classifier and domain-family machinery and its test fixtures. ORC's own lint exempts `logic.clj` from the function-home rule.
- **For the end-of-arc grill:** defer logic purity to its own ORC arc, ending with the lint ban on effects in `logic.clj`, or do it now?

## Decided in the end-of-arc grill: G6 export encodings
- **The full encoding set (the user's choice).** Slice 14 builds all of it:
  - **Description:** `skos:definition`.
  - **Scalar attributes:** XSD-typed literals under the ontology's base IRI.
  - **Nested or collection attributes:** `rdf:JSON`.
  - **Language tags:** `{lang text}` labels; plain strings exported untagged.
  - **Annotations and the ontology header** (see-also, is-defined-by, version, licence, creator): first-class optional fields with their standard predicates.
  - **Custom prefixes:** an ontology-level prefix map, for Turtle only.
  - **Relationship metadata:** reified statements on a stable IRI derived from the relationship id.
  - **Classes and predicate policies:** exported as OWL.
- **Round trip:** export, `import-rdf!` into a fresh ontology, export again. The two exports are identical and the concepts are equal.

## Decided in the end-of-arc grill: the classifier defers when its only signal fails
- **Decision (the user's).** When description search fails because its late-interaction signal fails, the classifier catches only that retrieval failure and defers. The outcome is `:uncertain`, and nothing mints. The classified event records a deferral that names the failed signal and its cause, so the degraded classification is visible and attributable.
  - A missing description index keeps its cold path.
  - Any other exception still throws.
- **Why not partial:** with one signal, a partial search finds nothing, and the classifier would mint a fresh class for every task while the model is broken.
- **Work:** a follow-on ORC slice, 31f, with the spec tended first.

## Decided in the end-of-arc grill: rerankers annotate and exclude; ORC trees as rerankers
- **Library (slice 18e).**
  - Each entry a reranker ranks may carry `:annotations`, any map. The library checks only that it is a map, and puts it on the matching result unchanged.
  - The envelope may also carry `:excluded [uri ...]`, which removes those candidates from the results. It is explicit and opt-in, so nothing is dropped silently.
  - Score-only rerankers (cross-encoders, MaxSim) are unaffected.
  - A malformed envelope is still a failed rerank, and the search fails loudly naming the reranker.
- **ORC (slice 42c).** A `tree-reranker` helper turns any ORC tree (decision model, LLM judge, cross-encoder behaviour tree) into a library reranker.
  - **Mapping, from explicit pointers:** the candidates input key, the per-candidate output key, the score field and an optional exclusion field.
  - **No inference from outputs.** The helper reads the tree's declared blackboard contract at construction and refuses a mismatch (no URI, a non-numeric score, a non-boolean exclusion), naming it.
  - **On each search:** it runs the tree, maps each judgment to URI, score and exclusion, and puts the tree's other declared fields into `:annotations`.
- **Scope:** both in this arc, because the arc works on both sides. ORC's classifier keeps its own pipeline. The helper is for any ORC tree that searches with the library.

## Decided in the end-of-arc grill: remove the dead add-on package mechanisms
- **Decision (the user's).** Delete two mechanisms only `orc-colbert` used: the add-on package overlap rule in `lint_package_disjointness.bb` (its list is empty), and the integrations brick's loader for a declared `integration-capabilities` map (no brick declares one). Their tests go with them.
- **Kept:** the add-on component rule in the same lint, which protects six components today.
- **Why:** ColBERT lives permanently in the ontology library's companion, outside ORC, so ORC has no add-on package. Both pieces are recoverable from history.
- **Work:** slice 36c.

## Decided in the end-of-arc grill: a class may forbid rename alone
- **Decision (the user's).** The library adds a class flag `:uri-stable? true`. Instances of the class, and of its subclasses, cannot be renamed, but can be merged and deleted. `:identity-stable?` keeps forbidding all three.
- **Users:**
  - ORC declares its learning-target classes URI-stable, because ORC finds a target by computing its URI.
  - The builder can do the same for its keyed classes and still delete concepts that vanish from a source.
- **Work:** library slice 10c (the flag), then ORC slice 25b (declare it on the learning-target classes).

## Decided in the end-of-arc grill: pending concepts are not meaning candidates
- **Decision (the user's).** In a prepared batch, an import's meaning-based resolution compares only concepts already recorded, and the vector index it reads. A concept an earlier operation of the same batch creates is a label candidate, not a meaning candidate. This stays as documented.
- **The consumer solves it:** include the concepts in one import, where entries are compared with each other, or commit two batches. The builder's own resolver already settles identity before landing.
- **A duplicate that slips through is repaired with `merge-concepts!`:** the survivor keeps its identity, relationships are redirected to it, and later imports naming the merged-away URI land on the survivor.

## Decided in the end-of-arc grill: the traversal defaults, and subgraph ranked by activation
- **Defaults stay:**
  - `paths`: 3 steps and 10 routes, shortest first, measured by length
  - `subgraph`: 1 step and 100 concepts, nearest first
- **New option (the user's choice).** `subgraph` takes an optional `:rank :activation`, using `expand`'s decay and predicate weights. When the cap cuts, it keeps the most strongly related concepts, and each concept carries its activation score. The default stays depth-first, so existing callers are unchanged.
- **Scored relatedness already has two routes:** `expand` directly, and the `:graph` signal in `search`.
- **Work:** library slice 11c.

## Decided in the end-of-arc grill: logic purity deferred; ORC stops re-exporting the library
- **Deferred to its own ORC arc:** moving the effectful definitions of `logic.clj` into orchestration files, ending with a lint ban on effects there. Those definitions are ORC's learning system reading the learning ontology through the library, and the classifier and domain-family flow, both ORC's own design.
- **Done in this arc, slice 36d (the user's call):** delete every ORC interface re-export of generic library functions: `create-ontology!`, `create-concept!`, `update-concept!`, `create-relationship!`, `get-ontology`, `list-ontologies`, `ontology-exists?`, `get-concepts`, `get-concept-by-uri`, `get-narrower-concepts`, `get-broader-concepts`, `concept-statistics`, `export-turtle` and `concepts->turtle`.
  - ORC's internal calls switch to the library directly.
  - sormo and orc-sessions call the library directly when they migrate (slices 38 and 39); their current calls are listed in those issues.
  - ORC's ontology interface then exposes only ORC's learning system.

## Decided in the end-of-arc grill: builder-facing library gaps
- **Close now, library slice 10d:** `update-predicate!` may change `:symmetric?`, `:inverse`, `:hierarchical?` and `:cross-ontology?` after registration. The whole graph is checked as for every schema change, and a change existing data breaks is refused with its violations.
- **Left to the builder project, as recorded in `BUILDER-PORT.md`:**
  - attribute union by key on re-landing (the host computes it)
  - per-signal caps (per-signal `search` plus `fuse`)
  - chain axioms (deferred, as the PRD says)
  - Turtle import (the builder keeps its parser)
- **Header fields** are covered by the G6 decision.

## End-of-arc grill: the resulting work, in order
- **ORC:**
  - 36c: remove the dead add-on mechanisms
  - 36d: stop re-exporting the library
- **Library:**
  - 10c: `:uri-stable?`
  - 10d: predicate characteristics changeable
  - 11c: `subgraph` ranked by activation
  - 18e: reranker annotations and exclusion
  - 14: export fidelity, the full G6 set
- **ORC:**
  - 31f: classifier defers on a failed signal
  - 25b: URI-stable learning targets (after 10c)
  - 42c: `tree-reranker` (after 18e)
  - 40b: E7's export half (after 14)
- **Library:** 19b, the final verification.
- **ORC:** 43, the whole-spec integration and the live experiment matrix.
- **With the coworker:** 38 and 39. Then 44, the release.

## Decided in the end-of-arc grill: lossless attribute encoding (refines G6)
- **Scalars:** XSD-typed literals (string, integer, double, boolean). A keyword scalar uses a library datatype, so it returns as a keyword. A nil value uses a library datatype, so the key survives.
- **Nested or collection values:** `rdf:JSON` when JSON represents them exactly (string keys; numbers, strings, booleans, null, lists). Anything else (keyword keys or values inside, sets) is one literal of a library EDN datatype: a standard typed literal, opaque to tools that do not know it, and exact on the round trip.
- **Library-specific fields** (scope, entity type, indicators, concept id, attribute keys) use one library vocabulary namespace, the URN `urn:ai.obney.ontology:`, so the library claims no web domain.
- **Why:** real graphs carry keywords, sets and nils (every edge of the builder's graph has `{:confidence-class :extracted}`), and `rdf:JSON` alone would turn `:extracted` into `"extracted"`, breaking the lossless round trip.
- **Split:**
  - **14a:** lossless export and round trip of what the library holds today
  - **14b:** language-tagged labels, annotations, header fields, Turtle prefixes

## Consolidation intent (stated by the user; being designed in another lane)
- **The user's intent:**
  - A REPL researcher consolidates only when the learning setting is on.
  - An ordinary ORC node consolidates only when it has judges AND the learning setting is on. The aim is to report how the node performs in general without reading every score and piece of feedback.
- **The other lane** (GEPA work, off main) found that today the trigger counts every completed node of any kind and checks neither the setting, judges, the node kind, nor whether the run is GEPA's or a judge's. It recommends that GEPA and judge runs never count. That lane designs and lands the fix first.
- **Carrying it to this branch:**
  - Here the setting is the evaluation service's learning-judge switch (`:evaluation/learning-judges-enabled`, with the legacy name replayed). ontology-service does not link evaluation in its `:deps`, so the trigger reads the switch through ORC's integrations capability (`:evaluation`). When evaluation is not loaded, the setting reads as off.
  - The spec's parked open question on `RequestThresholdConsolidation` (`policy.enabled`) and `ReadWriteOptInSeparation` is resolved by this intent. It is tended here when the fix is carried over, not before, so the spec follows the lane's final design.
  - Slice 43a (the claim-set version read) changes how a consolidation's write is guarded, not when consolidation runs, so it does not conflict.

## Open for the user: found in the final review
- **A failed domain-family read before a rerank.** Today the reranker then runs with no family labels, so it can coin a label for a family that exists. Slice 43b keeps that behaviour and logs the failure. The question: should a failed family read count as a failed rerank instead, so the classification records `:rerank-failed?` and takes the fused order?
- **The 50-family label bound.** The reranker sees the most recent 50 domain families. At larger scale the oldest drop out of its view, and it may coin a label that exists. Kept as is; recorded as a scale limit.

## Open for the user: found by the behaviour-parity harness
- **Tie order of the seed corpus's duplicate copies (no decision needed).** Each tree-class seed is indexed twice with identical text. Main's own order of these ties differs between runs, so the branch's order is not a change. Recorded for information.
- **Within-run enrichment is not ordered before the researcher's next iteration.** On main the strength claim from a researcher's own tree usually reaches its next prompt (in 7 of 8 runs), because enrichment wins a race by 10–20 ms. On the branch the write path is about 20 ms longer and the next prompt misses the claim in 6 of 8 runs. The end state is the same. Recommendation: make the order a guarantee (the researcher's resume after its tree waits for that tree's enrichment decision), on main and here, rather than tune the write to win the race again.
- **Harvest and corroboration react to the same occurrence with nothing ordering them.** The harvested behaviour copies the class description, so whichever lands first decides what is copied (a strength's confidence of 0.40 against 0.50). Main usually corroborates first; the branch usually harvests first. Recommendation: order them (harvest after corroboration for the same occurrence), on main and here, as with enrichment.
- **Tree-class and emitted-tree consolidation fail in a real run on main (FINDINGS tier 2a).** The consolidator's reflection workflow rejects its own evidence input: the durable-value check for tree classes, and "Input identity cannot be represented losslessly" for emitted trees. A model-made key can reach a claim as a keyword with spaces. Recommendation: raise on main with the consolidation-intent lane; the separation changes none of this.
- **A learning read with the string form of a uuid target id** returns the target on the branch and nothing on main. No exercised path reads that way. Recommendation: keep the branch's behaviour (one target, one identity), and record it.
- **The checkpointed-researcher race (FINDINGS).** Two resume deliveries for one researcher node can leave the loser's node start in the history, and the winner's next provider-call reservation is then rejected ("CAS failed"). It is main's code, unchanged here. Recommendation: raise it on main, with the evidence.

## Open for the user: found by the test-oracle audit
- **`validate-turtle` was removed against its brief.** Handoff 36cd said to keep it; slice 36cd deleted it with ORC's concept-to-Turtle serializer (FINDINGS 36c/36d). It was ORC's own public function, not a library re-export, so decision 36d does not cover it.
  - What it was: a heuristic check of a Turtle string (an odd number of quote characters, a prefix used but not declared). Its only production caller was ORC's Turtle export query, which left with the export (G6).
  - Who calls it now: nothing in ORC, sormo or orc-sessions. The builder keeps its own copy in its serialization namespace. The library's export is tested by parsing it back (lossless round trip).
  - Recommend: leave it removed and record the removal here. The alternative is to restore it as an ORC function with no caller.

## Found by the behaviour-parity harness: claim identities sort in creation order (D2 refinement)
- **What the harness found (tier 2a):** two equally supported strengths of one class were listed in a different order on the branch ("emits the 1139994969 …; emits the 945337714 …") than on main (oldest first).
- **The cause:** both sides order claims by support, ties broken by claim identity (`read-models-by-earned-support`; the spec's `BoundedInferenceQuery`). Main's identities were `<event-id>#<position>` with a time-ordered event id, so that order was creation order. D2's new identities, UUIDv5 of target, command and position, sort in no particular order.
- **Why it matters:** the order is load-bearing. `enrich-candidate-evidence` shows the reranker the first three claims in that order, and the injected Living Description lists them in it.
- **Decided (preserve behaviour by default):** a new claim's identity is a version 7 layout UUID. Its time field is the deciding command's timestamp, its next twelve bits are the delta's position, and its remaining bits come from a hash of the target, the command and the position. It is still known before commit, deterministic for the same command, and carried in the decision event as D2 decided. It sorts after earlier claims, by position within one decision, and among migrated `<event-id>#<position>` identities by time.
  - One deliberate difference: within one main event, positions past nine sorted lexically (`#10` before `#2`). They now sort by position.
- Spec: `ClaimIdentitiesSortInCreationOrder` (LearningOntology). Tests: `claim-identities-sort-in-the-order-claims-are-created` and `equally-supported-claims-keep-the-order-they-were-created-in` (`learning_live_path_test`).

## Found by the behaviour-parity harness: a claim decision reads its claims in one read (lib 43g, ORC 43h)
- **What was found:** every learning decision reads the target's stored claims through `read-representation`, which made one library point read per claim.
  - On orc-dev a claim decision took 24 ms median for a target's first 80 claims and 65 ms for the next 80. On main it took 0.3 ms throughout.
  - The cost grew with every claim the target held.
  - The extra latency also changed which of ORC's unordered background writes lands first (FINDINGS tier 2a: within-run enrichment, harvest against corroboration).
- **Decided (P1 and P2):**
  - The library gains a general batch read: `get-concepts` and `get-concept-map` take `:uris`, the named concepts of one ontology, read in one projection with the ontology's policies applied once. Each record equals the point read. It narrows like the other filters, and is refused without `:ontology-id`, with `:ontology-ids`, when not a collection, or with a blank URI.
  - ORC's `read-representation` reads a target's claims with it.
- Spec: lib `BoundedReads` (a host reads n named concepts in one read). Tests: lib `concepts-by-uri-test`, and the bounded-read case "a target and its claims by URI, in one read"; ORC `a-claim-decision-reads-its-targets-claims-in-one-read-however-many-it-holds`.

## Decided with the user: the claim write path, cache capacity, evidence and attribution
- **The claim write path (option C, test-first).**
  - Library: the batch concept read keeps a stable cache name, as Grain's read models are meant to be used (Penny's read models are the reference): unchanged concepts are not replayed, and cache storage grows with the concepts, not with the square of a target's claims. Red test first: storage per read does not grow with the set, and 300 decisions on one target succeed.
  - ORC: a claim decision is written from its delta and ORC's own fold, with no read-back of the claim set. Red test first: a decision makes no claim read-back, and its time does not grow with the claim set.
  - Prerequisite found: the library generates claim concept and relationship ids, and the write path learns them by reading back. ORC chooses them instead (the library's caller-chosen ids), derived deterministically, on the live path and in cutover. No released store holds a learning ontology, so nothing migrates. A claim whose kind changes retracts its relationship, and a retracted id is never reused, so the new relationship's id is derived from the deciding decision, not from the claim alone.
  - Then re-run the enrichment race and parity.
- **Cache capacity.** Grain's LMDB default of 10 MB is a test-fixture size. orc-dev reserves a configurable map size with a large default, as Penny does (16 GiB; a virtual reservation that costs nothing at rest), and ORC's test caches reserve a large size too. The bounded-storage fix stays: the larger reservation is not the fix.
- **Parity evidence stays out of the repository.** ORC is public. The recordings and comparison reports live in `~/Desktop/Code/orc-parity-evidence`; the repository keeps the harness and the documented results.
- **The consolidation port** from `feat/gepa-as-trees` (its slices S0 to S7) follows the write-path fix.
- **Attribution rule for every workaround.** For each place ORC works around the library, ask: is it ORC-specific, or something any general ontology needs? If the library already does it, ORC uses the library. If it is general and missing, the library gains it. If it is ORC-specific, it stays in ORC as policy, built on library calls. Nothing in ORC works around the library.
- **Five general library additions (decision 2, option A), each test-first against a non-ORC fixture, then ORC drops its workaround:**
  1. `search` takes `:classes`: only concepts of those classes are candidates, for every signal, before `:limit`.
  2. `search` takes graph-signal options mirroring `expand` (`:properties`, `:direction`, `:decay`, `:max-depth`, property `:weights`), so nearest families runs through `search` (its ranking parity test guards it).
  3. A generic `score-texts` over any late-interaction model, in the core's `late-interaction` namespace; the protocol documents the optional truncation report on a query encoding. The ColBERT companion's `score-texts` delegates to it.
  4. `get-concepts` takes `:order` (by URI, the default, or by creation, either direction, ties by URI) and `:limit`.
  5. `get-relationships` takes `:concepts`, a collection of URIs, as `:concept` takes one.
- **ORC-side fixes that follow the attribution rule without a decision:** walk-down children, harvest's climb (`ancestors`), the legacy whole-tenant children read, family reads, the per-hit family re-read, placeholder targets marked explicitly, description search through `search :rerank` where its fallback allows, and deleting the retired Python bridge shims.
- **Ordering guarantees (decision 3, option A), test-first, after the write-path fix:** a researcher's next iteration reads the description only after its own tree's enrichment decision has landed (a bounded wait; past the bound it continues and logs), and harvest runs after corroboration for the same occurrence (one handler, in order). Red tests reproduce each race deterministically. The same change is offered to main as its own PR.
- **Named-concept reads (decision 4, option A), proven on every store ORC uses (in-memory, SQLite and Postgres):**
  - A batch read of named concepts selects from the ontology's one stable read model, Grain's ordinary pattern (as Penny uses it): one check for changes per read, whatever the number of concepts named. Policies are applied from the same read model, so there is no second check.
  - The schema check that point reads make asks for schema events by type, which both SQL stores index, instead of filtering the ontology-wide tag by type. That works for existing stores without new tags.
  - No Grain change. Grain already checks a read model for changes once per read.
  - Why both stores matter, measured at 8,000 concepts: on SQLite the schema check scans every event since the ontology's last schema change (8,000 rows for 0 matches, 9.4 ms), because SQLite's tag index cannot filter by type. Postgres plans it on its `(tenant_id, type)` index (0.06 ms to execute), but every store call is a round trip there (a point read with two or three calls takes 4.7 ms), so a design with one call per named concept costs about one round trip per concept.
  - Test-first: a read makes a constant number of store calls; read time does not grow from 2,000 to 20,000 concepts on SQLite and Postgres; E18 re-run on all three stores; memory measured at the builder's 59,000 concepts.
- **The exact-token shortcut in behaviour classification is removed (decision 5, option A).** On a reranker outage, behaviour classification reports uncertainty, as designed: the top candidates are context only, never a confident match from string containment. The real-LLM E2E gate that relied on the shortcut is found and fixed properly (it expects uncertainty on an outage, or does not depend on one). The shortcut came from main (commit 95d4c4035); the same removal suits main.
- **Point reads use the ontology's one read model (decision 6).** Point reads by URI and by id, and index catch-up, select from the ontology's one stable read model, as batch reads do since 43j. The library then keeps a few in-process cache entries per ontology, not one per concept read. No Grain change: Grain's in-process cache is built for a few read models per process, and the library's one-per-concept use was what crossed its 10,000-entry limit, where each insert sorts the whole cache (measured on Postgres: a point read 7.6 ms with the cache full, 2.5 ms below its limit). The first read in a new process replays or restores the whole ontology once, which BoundedReads allows; the slice measures it. In the library only; ORC needs no change.
- **The phrase-list failure classifier is removed (decision 7, option A).** `classify-evaluation`, `classify-trace-evaluations`, `find-specific-subtype`, `subtype-indicators` and the static vocabulary's hierarchy walk (`static-ontology-get-narrower-concepts`, used only by the classifier) leave ORC, with the tests that pin them. No production caller remained after RR-32 retired the evaluation feeder; the method is the brittle phrase matching the user rules out. The static failure, success and problem concepts stay as ORC data (D7) for the `:ontology/get-concept` query fallback.
- **Found while checking: an unqualified `:ontology/get-concept` reads the whole tenant** to find one URI (`queries.clj:557`). Added to the attribution list; open for the user.
- **`validate-turtle` stays removed (decision 8, option A).** It was a quote-count and prefix heuristic over ORC's API-only Turtle dump of its own vocabulary and tree profiles; nothing called the dump. It never gave the REPL researcher an ontology view. On main the nearest feature was the author-written `:context` (an "Ontology Context" section from tree profiles, success and failure patterns, the static problem hierarchy and related concepts), retired by D5 and D7; a researcher's learned guidance arrives through auto-classification and the Living Description. A workflow that gives a model a graph's schema and instances uses the library: `get-ontology` (classes and predicate rules), the traversal reads for the task's part of the graph, and `export-turtle` for the whole graph. The `orc-ontology-graph` skill gains a schema-context reference that shows it.
- **A lookup by URI across graphs (decision 9, option A).** The library's `get-concepts` accepts `:uris` with `:ontology-ids`, one check per graph on the read path of decision 4, tested on all three stores. ORC's unqualified `:ontology/get-concept` asks for the URI across the tenant's graphs (`list-ontologies`) and keeps its three outcomes: the concept when exactly one graph holds it, nothing when several do, the static vocabulary when none does. A consumer that wants one ontology names it; that choice is the consumer's.
- **Host-defined index kinds (decision 10, option A).** The library gains an `Indexer` protocol (an id, and the values for a batch of covered texts) as a third index kind beside `:vector` and `:late-interaction`, and a public read of an index's entries. A host's own per-concept data (the builder's blocking index, for one) is then kept current by the library's checkpointed catch-up, recomputing only the concepts a change touches, with generations and tenant and store isolation, on every store. Test-first against a non-ORC fixture, on in-memory, SQLite and Postgres. A host index computes from a concept's covered text and relationship views; data that needs wider graph structure uses the traversal reads.
- **A uuid target read by its text form finds the target (decision 11, option A):** one target, one identity. Recorded in BEHAVIOR-PRESERVATION as a decided change.
- **Main's four bugs are fixed in this arc (decision 12, option A), verification first.** The bugs: the checkpointed-researcher resume race; tree-class consolidation's input failing the durable-value check; emitted-tree consolidation failing SIO's lossless input identity; a model-made key reaching a claim as a keyword with spaces. They were observed live on `bc8cbe90c`, which is still `origin/main`. The consolidation redesign on `feat/gepa-as-trees` (head 335700f84) rewrites the evidence code near bugs 2 and 3, and its live test covers only node-type consolidation, so their state there is unknown until run. Steps: (1) run tier 2a's scenario live on the redesign's head in a detached worktree; (2) diagnose each bug that remains to its root cause with probes, then fix test-first after the consolidation port (bug 1, whose code the redesign does not touch, from a deterministic reproduction); (3) prove a successful tree-class consolidation live; offer each fix to main as its own PR for the user's review.
- **Step 0 is skipped (decision 13).** The library is new and has almost no other users, and these changes align it with its intent after the first, rough separation. The library proceeds with its breaking changes, and the library PR description lists them for the record: embeddings in a derived index, one revision per append, unknown keys rejected, re-imports landing on the surviving concept, `owl:sameAs` symmetric and transitive by default, `:ontology/*` owned by the library, the ColBERT companion in the library's CI. sormo and orc-sessions are not migrated by this arc (out of scope by the user's call).

- **Search's own fusion gains a floor and a window per signal (follows the attribution rule).** ORC's nearest families composes `search`, `expand` and `fuse` itself because `search` could not express two standard hybrid-search controls: a floor per signal (it drops meaning matches below 0.0) and a window per signal (only each signal's top 2n enter fusion). Both are general (Elasticsearch's kNN `similarity` and RRF `rank_window_size`), so the library gains `:min-scores` and `:windows` on `search`, and ORC's nearest families becomes one `search` with its ranking unchanged. `score-texts` reports the query encoding's row count (`:query-rows`), the ceiling of a MaxSim score that a host normalising scores needs, so ORC's domain penalty stops wrapping the model to count rows.
- **Decided (decision 14): description search narrows at the source, and every part is searchable.** The user chose to change it and to make it complete: a caller can search any part (task classes, behaviours, trees, descriptions, strengths, weaknesses and the other claim kinds) narrowed at the source, never fetched in bulk and filtered after. The design follows the mapping of every search and filtered read. The original question: `search-descriptions` fetches 3× k (6× when excluding families) and then filters by granularity. Two consequences of that design: a result's `:rank` is its position in the unfiltered fetch, so ranks have gaps; and when fewer than k of the fetched rows have the requested granularity, the search returns fewer than k rows although more exist in the index. Narrowing with the library's `:classes` returns the top k of the requested granularity with ranks 1 to k. Nothing in production reads `:rank` as a value (the classification audit records drop it). The classifier's inputs change only in the under-fetch case, where it now sees up to k candidates instead of fewer. `:tree-fingerprint` and `:behavioral-subtree` share one class and keep a post-filter; exclusion of families keeps its extra fetch. Narrowing changes the old ColBERT goldens (22 cells), which are regenerated with the difference documented. Until decided, the post-filter stays.
- **Tree summaries are not description-search documents (preservation default, from the port).** A workflow's tree summary is a learning target (class `learning:Workflow`, a description target), but the description index keeps covering only the classes it covered before. The classifier searches with a granularity filter applied after the fetch, so tree summaries in the index would occupy its fetch window and could leave it fewer candidates. Main had no tree summaries, so excluding them keeps classification exactly as it is. Whether tree summaries should be searchable is a later decision, tied to decision 14.
- **Decided (decision 15): the claim-set version check reads only what changed.** The user chose to change it: the check asks whether anything was recorded for the target since the version it read, at a cost independent of the target's history, as other reads in ORC already do. The consolidator keeps carrying the version. The original question: A claim decision's claim-set version check counts every claim decision, merge and deletion recorded for its target, in the command and again in the append's compare-and-set, so the event rows a decision reads grow by one per decision on that target. Main does the same; the separation adds nothing to it (measured by O3b: every other count is constant). A guard that reads only the events after the version's own head (`:after` the last counted event) would be constant, but the version is a count that the consolidator reads, carries in its command and records on refusals, so the change reaches the consolidation protocol. Recommended: leave it until a target's history is measured large enough to matter.
- **Learned content and the reranker's reply are made good, root cause first (decision 16, option A).** A quality review of the live run found three defects that behave the same on main: the description reranker returns its ranking as JSON text inside a string field, so a malformed reply makes ORC discard a good ranking and defer the task (the first task of the live run); a domain family's birth capability claim is a template followed by the reranker's reasoning about "the candidate"; a representative-use claim stores the classifier's raw signature, scaffolding lines included. Each is investigated to its root cause before any fix, and ORC is used as designed: model replies are structured and the provider's strict JSON mode guarantees them. The other lane's marker-prompt fix (marker and streaming requests end with their output requirements, branch `fix/marker-prompt-asks-for-outputs`) is ported with it.

## Decided after the live check of the quality fixes
- **A reranker failure during walk-down stops the descent at the class already matched.** When the reranker times out, returns nothing, or gives an unusable ranking while choosing among a matched class's children, the classification assigns the deepest class already matched, records that walk-down stopped there and why (in its reasoning and a countable field), and mints nothing. Children judged below the threshold still mint a new leaf. Before, a timeout or empty answer at depth greater than 0 minted a duplicate leaf recorded as "none met threshold", and an unusable ranking deferred the whole classification. A failure at the top level, before anything is matched, still defers. Spec: `DeferralIsVisible`.
- **The researcher's corrupted code replies are fixed on their own branch from main,** so every researcher lane gets the fix; the separation branch takes it from main. Root cause first: the corruption began at a measurable moment (the first corrupted ending at 2026-12-01T07:47:40Z; 0 of 23 tree replies before, 69 of 145 after), with the same requests and code path before and after.
- **Every feature of every target is a claim, and every part is searchable (decision 14, completed).** The user chose the complete form:
  - **A1:** seeded tree classes become claims at cutover. ORC already converts a legacy body into claims on a tree class's first consolidation; this does it up front.
  - **A2:** node types, node instances, tree fingerprints and behavioural subtrees move from whole-description writes to claims, so ORC learns on their features as it does on tree classes'. This reverses the D2 scope line that kept them as whole bodies.
  - **The library's search gains general filters:** excluded classes, required relationships (property, direction, optional other end, sub-properties included), and required attribute values. All apply before floors, windows, fusion and the limit.
  - **ORC narrows every search at the source,** and a claim index makes claim text searchable by kind, target, family and status.
  - Behaviour is preserved by default; any case where it cannot be is brought to the user. The design follows the mapping of every whole-body write path.
- **How every target becomes claims (A1 and A2), decided.** The user agreed to all eight, on three conditions: ORC uses the ontology library correctly, there are no workarounds, and nothing gets worse. "Nothing gets worse" is a gate: retrieval over converted seeds is measured on the parity corpus, and live runs compare classification and learning, before a slice is accepted.
  1. Seeded targets convert as authored claims, so their guards keep enforcing. This also fixes main's legacy backfill, which converts seeds with no basis and so disarms their guards.
  2. A converted target's description text is the mechanical claim summary, as learned tree classes already have. If retrieval over converted seeds measures worse, the authored summary stays the index and guidance text until learned claims accrue.
  3. A seed's name is stored as its target's label in the learning ontology, and R-Inject reads the label first.
  4. Confidence is derived from support, never authored; a converted claim keeps its seed's dates. A seed claim at 0.4 ranks below a learned claim at 0.5 for R-Inject's top two.
  5. One enforcement rule everywhere: a non-seed guard (consolidator-written, harvested, agent-minted) enforces once validated.
  6. Behaviours receive learning signals, so they learn like other targets.
  7. Harvest copies the class's claims with their support and evidence.
  8. Tree summaries become claims too, and searchable as their own kind.
- **Unjudged runs ground descriptive claims only (decided).** A consolidation whose window holds no judged run asks only for capabilities and representative uses and records them on the new `observed_runs` basis, as candidates that count toward support and cannot validate alone. Strengths, weaknesses and guards still need judged evidence. Before, the model was called for every kind and every proposal was excluded as `no-judge-evidence`, so a workflow no judge scored got no tree summary at all; whole-body consolidation used to write one. One rule for every target kind.

## Decided with the user: the end grill
- **A mint's sources must agree (option A).** The mint command takes a provenance and an optional source tree class. A source class made the command copy that class's claims whatever the provenance said; without one, every provenance except `agent-minted` recorded authored claims, so a harvested mint that named no class would have recorded its body as validated knowledge.
  - The command now refuses a disagreement as `incorrect` and records nothing: a harvested mint names its class, a mint that names a class is a harvest, and a harvest is never made for a researcher's logical action. The command's fields are unchanged, so no caller changes.
  - The last of the three rules was already checked, but by a thrown error, which Grain's command processor returns as a `fault`. It is now refused as `incorrect` with the others.
  - Options not taken: inferring provenance from the source (changes the command's input for every caller and stored command) and leaving the gap as a known limit.
  - Spec: `MintSourcesAgree` (CustomOntologyMutation). Test: `a-mint-whose-provenance-and-source-class-disagree-is-refused-and-records-nothing` (`claim_births_test`).
- **The harvest body states only what a harvest mint reads (option A).** A harvest copies its class's claims and takes its summary from the class, so the mint reads only the domain label and the occurrence count from the body. `harvest-body` returns empty knowledge fields with those two; the mint command still requires the knowledge keys, and empty is accurate, because the knowledge arrives as claims.
  - The top-level worked pattern and `best-recommended-pattern`, its only producer, are removed. No consumer read that field on main or here: models see each strength's own pattern, which a harvested behaviour gets from its copied strength claims.
  - Proof that nothing observable changes: a harvest in two fresh tenants, one body stating all the class's knowledge and one stating none, records the same claims, description and metadata (`a-harvest-records-the-same-behavior-whatever-knowledge-its-body-states`; a domain label or a different count in the body does change the outcome). The end-to-end harvested-mint golden replays unchanged.
  - The frozen golden of `harvest-body`'s output and the tests that read its top-level pattern are removed or rewritten to read the assembled strengths; one CV-2 cycle now harvests a behaviour and reads the emitted pattern on its copied strength.
  - Found: the ranking that put a verdict-corroborated shape ahead of a more often re-emitted bare artefact lived only in that unread field, on main too. Strengths are offered in earned-support order. Spec: a tracked gap under `WorkedPatternsAreProvenNotMerelyRecent`; carried to the end grill's last question with main's items.
- **The whole-body description commands are removed (option A).** The five `record-*-description` commands, their schemas, their four legacy command aliases and the fence that refused them on a claim-backed target are gone. No production code called them; the guides, the seeds README and the pattern-reuse skill reference taught them as the way to author a custom seed.
  - A host authors a seed with `ontology/record-seed!`: the body's graph keys, name and summary become the target's metadata and its knowledge authored claims, as the baseline seeds are recorded. Before, a custom seed sat as a whole body and converted at the cutover as legacy-corpus claims, so its guards did not enforce. The docs and the development scripts use it. Spec: `record_seed` and `HostSeedsAreAuthoredClaims` (LearningOntology).
  - The description events stay mapped, so a whole body an earlier ORC recorded replays and converts at the cutover. Tests build that history with a test helper that appends the events the commands wrote; for every target kind it reaches the same description and claims through the cutover as the command did. The golden capture seeds whole bodies that way, and every golden replays unchanged.
  - Tests of the commands themselves are deleted; tests that wrote a whole body after the learning ontology existed describe a state that cannot occur after this release and are restructured or deleted.
- **Main's items are fixed here when they touch ORC's or the library's functionality (the owner's decision at the end grill, replacing "raise them on main").** Approved after a plain-language review of each:
  1. The hourly consolidation budget counts only decisions that answer a consolidation request; mechanical claim writes no longer spend it.
  2. A consolidation's provenance names the model that answered, and keeps the requested one.
  4. A description or claim search refuses a non-positive limit up front, with or without an index.
  5. A skipped consolidation gives back the count its request reset.
  6. A researcher request carries the corpus block once.
  7. Strengths with campaign-verdict corroboration are offered first; only their order changes.
  9. A failed domain-family read fails the rerank, so no duplicate family label is coined from an empty list.
  10. The reranker and the family landing see the families most relevant to the task through the family index, not the 50 newest; without a family index, the newest 50 as before.
- **Already fixed in this arc, recorded here so the earlier "raise on main" entries are not acted on:** tree-class and emitted-tree consolidation failures (bugs 2, 3 and 5: a lazy sequence, a vector-keyed usage map, timestamps the JSON renderer could not write; five live runs on the merged branch record about 340 claim decisions with no failure), and the checkpointed-researcher race (bugs 1, 1b and 6: the recovery scan took a lease-less successor start for abandoned work; every researcher and map-each start now carries its lease, and a campaign reservation is admitted for any start of its execution).
- **Judging and learning are separate opt-ins (item 3, and option A for classification).** A plain researcher node makes no extra model call and writes no learning data. Attaching judges is monitoring: the effective judges grade the node's answer and the tree it builds, whatever the learning setting, and their scores are stored; nothing in learning follows while learning is off. Turning learning on adds the researcher's default judges, learning events, consolidation and claims.
  - Before, tree grading ran only with learning on, so a consumer who attached a judge with learning off got half the monitoring.
  - When a node opts into classification with learning off, the corpus is read and not improved: the emitted-pattern claims, campaign corroboration, the shape-coherence report and harvest wait on the learning setting. Classification's own records, the floor that makes a newly minted class findable, and the occurrence record the retrieval gate reads stay on, because classification needs them to converge.
  - Options not taken: stopping the floor too (repeated tasks with learning off would keep minting duplicate classes), and leaving classified runs writing learning data with learning off.
- **A researcher's mint waits on the learning setting (the owner's decision, after the learning-off live check).** A researcher mints a behaviour by calling `mint-behavior!` from its own code, which the corpus block invites when no behaviour fits. The mint does nothing for the current task: it adds a behaviour to the corpus for future tasks, which is learning. With learning off its claims could not gain support either, because only consolidation adds support.
  - With learning off, the researcher is offered no mint: its sandbox has no `mint-behavior!`, its instructions do not describe it, and the corpus block invites no mint, no specialised child and no adjacent behaviour. The block offers adopt, adapt, or designing its own tree, and still names a domain child the runtime assigned. With learning on, nothing changes.
  - Options not taken: keeping the function and refusing the call (the model spends tokens on a mint that fails), and leaving minting on with learning off.
  - The live run that found it: a learning-off researcher minted a behaviour with 9 agent-minted claims. An earlier recommendation here wrongly called the mint classification's own record; that record is the floor for a newly minted task class.
