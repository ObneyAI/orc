# Builder port dossier

This document is the starting point for porting ORC's evolutionary ontology builder onto the standalone ontology library. It is self-contained. A reader who has never seen the separation arc needs nothing else to begin.

## Conventions and sources

- **Builder branch.** `feature/ontology-architecture`, checked out at `~/Desktop/Code/orc`, head `c00bda7e4`. It also carries uncommitted work: 74 modified and 395 untracked paths when this was written. All builder paths below are read from that working tree.
- **Separation branch.** `feature/ontology-separation`, checked out at `~/Desktop/Code/orc-ontology-separation`. It is ORC after the split: the ontology brick is `components/ontology-service`.
- **Library.** `ai.obney/ontology`, checked out at `~/Desktop/Code/ontology-orc-support` (branch `feat/orc-separation-support`, head `d145fbf`). Public namespaces: `ai.obney.ontology.interface` and `ai.obney.ontology.grain`. Companions: `companions/embed-djl` (text embedder) and `companions/colbert` (late-interaction model and reranker).
- **Path prefixes.** `B/` is `components/ontology/src/ai/obney/orc/ontology/` on the builder branch. `BS/` is `components/orc-service/src/ai/obney/orc/orc_service/` on the builder branch. `L/` is `src/ai/obney/ontology/` in the library. `S/` is the separation branch.
- **Line numbers** are as of the working trees named above and drift as those trees change.
- **S-numbers** (S01 to S21) are the feature slices of the builder's "ontology rebuild" initiative. The slice briefs are in `docs/build-timeline/issues/ontology-rebuild/` on the builder branch. **EB**, **EV**, **GC**, **IK**, **MT**, **V** and **DT** prefixes are the builder's other slice series.
- **Not run.** No JVM was started and no trial merge was run. Everything here comes from reading code and documents. Section 11 lists what is unconfirmed.

---

## 1. Framing

**The builder becomes a separate project.** It follows the pattern of the MCP sheet builder. It consumes the ontology library for its graph, indexes and search. It consumes ORC as a library for workflow execution. It is not an ORC component. It owns its own event namespace (`:evolution/*`), its own decision records and its own Allium spec.

**What the builder is.** Two builders live on the branch.

- **(A) The legacy "Evolutionary Ontology Builder".** It is deprecated by the builder's ADR-0009. Its files: `B/core/evolutionary_builder.clj`, `B/core/evolutionary_commands.clj`, `B/interface/evolutionary.clj`, `B/core/entity_resolver.clj`, `B/core/graph_evolver.clj`, `B/core/source_registry.clj` and `B/sheets/*`. The library's `import-contribution!` and graph evolver descend from it. No (B) namespace requires (A), by text search of requires; the one link is `B/interface.clj:31`, which requires `evolutionary-commands` to register its commands. It is dead code (section 9).
- **(B) The canonical builder.** A deterministic skeleton with LLM discovery inside it. `run-evolution!` (`B/interface.clj:1147`) runs one prebuilt Evolution workflow. Stages: `survey`, `requirements`, `vocabulary`, `model`, `extraction`, `reconcile`, `axiom-tbox`, `validation`, `cq-evaluation`, `fragmentation-check`, `export`. The graph-building code is `run-central-evolver!` (`B/core/central_evolver.clj:3372`), which calls `run-evolver-pipeline!` (`:3016`) per source: survey, CQs and ORSD, shared vocabulary, graph-context snapshot, container selection, Model then Extract, Reconcile, axioms, embed and index. After all sources, global passes run (family/detail hierarchy, linking-key spine, value-based recovery), then the skeleton's `build!` (`B/core/deterministic_skeleton.clj:983`), then the CQ objective loop.

**What this arc delivered for the builder.**

- **Library support.** Caller-chosen identifiers for ontologies, concepts and relationships. Relationship identifiers, metadata, update and retract. `prepare` plus `merge-guards`, so a host commits graph changes and its own events in one Grain append. Write-once fields and identity-stable classes. An OWL-lite schema layer (classes, properties, domain and range, functional, disjoint, equivalence). `import-contribution!` with `:on-existing` `:replace`, `:keep` or `:fail`. Vector and late-interaction indexes with checkpointed catch-up. Concepts carry no vectors. Bounded paths and subgraphs, including an activation-ranked `subgraph`. `fuse` for blending rankings, and annotating and excluding rerankers in `search`. Language-tagged labels and comments, annotations, ontology header fields (`create-ontology!` and `update-ontology!`), and lossless export (`export-snapshot` as N-Triples, `export-turtle` as Turtle). `update-predicate!` changes symmetric, inverse, hierarchical and cross-ontology rules after registration. `:uri-stable?` classes forbid rename only. `get-concepts :uris` reads a named set of concepts in one read.
- **E7.** `components/ontology-service/test/ai/obney/orc/ontology/e7_builder_landing_test.clj` on the separation branch. It lands the builder's real graph B (701 concepts, 992 relationships, from the builder's `EB12` artifact) through the library's public API. Section 7 lists the shape adaptations it makes. It also checks export: `the-landed-graph-returns-from-an-export-unchanged` (`e7_builder_landing_test.clj:179-199`) imports the N-Triples export into a fresh ontology with `import-rdf!` and asserts that concepts, relationships, classes and predicate policies return and that a second export is identical. It does not compare the export with the builder's own serializer.
- **This dossier.**

**What this arc did not deliver.** The port itself. Also: chain axioms, attribute union by key, and Turtle (as opposed to N-Triples) import. Section 11 lists the blockers and the open gaps.

---

## 2. The S-surface map

"Library" means the library already serves the surface. "Builder app" means it stays in the builder project. "Partial" means both are needed.

| S | What it does | Where it lives today (builder branch) | Port | Library function, or the gap |
|---|---|---|---|---|
| S01 | Caps each retrieval signal's candidates before RRF fusion, so one signal cannot drown the rest. | `B/core/retrieval.clj:1153` (`:per-source-cap`) | Library (different shape) | `search` (`L/interface.clj:1043`) fuses signals with `fuse` at k=60 and has no per-signal cap. The host can run one signal per call with `:limit`, then `fuse` (`L/interface.clj:1250`). Gap: no built-in cap. Unconfirmed that the recipe reproduces S01's behavior. |
| S02 | Scopes every retrieval signal by ontology id. Closes a graph-BFS leak across ontologies. | `B/core/graph.clj`, `B/core/retrieval.clj`, `B/interface.clj:1200-1250` | Library | `search`, `get-concepts`, `get-relationships`, `neighbours`, `expand` all take the ontology id positionally. Scoping is by construction. |
| S03 | Alignment-section registry. A query on a primary ontology widens to its registered alignment ontologies. | `B/core/commands.clj:1827` (`register-alignment-section`), `B/core/read_models.clj:1051` (`alignment-registry`), `B/interface.clj:1527,1571` (`widen-ontology-ids`) | Builder app | No registry in the library. The library has permitted cross-ontology links (`:cross-ontology?` predicate policy) and `get-concepts :ontology-ids`. The host keeps the registry as `:evolution/*` facts and searches each granted graph, then fuses. |
| S04 | Language-tagged labels, datatypes, annotations (see-also, is-defined-by), ontology header (title, version, licence, creator). | `B/interface/schemas.clj:446-497`, `B/core/commands.clj:375`, `B/core/serialization.clj` | Library | Concepts take `:labels` and `:comments` (maps from a language tag to text), `:see-also`, `:is-defined-by`, `:alt-labels`, `:description` and `:attributes` (`L/interface.clj:84-110`). Ontologies take name, description, scope, base URI, `:version`, `:license`, `:creator` and `:prefixes` (`create-ontology!` `:54`, `update-ontology!` `:458`). Export writes all of them (`export-snapshot` `:970`, `export-turtle` `:1017`). Tests: `rich_export_test.clj:49,78`, `rich_export_edges_test.clj:49`. The library has no separate "title": the ontology name is the title. |
| S05 | Quantity and unit values (QUDT shape); ordered sequences by convention predicates. | `B/core/commands.clj:386`, `B/core/serialization.clj:132`, `B/core/graph.clj:88` | Partial | `:attributes` is an open map, so `{:value 75 :unit "kg"}` stores. Gap: export as QUDT. Sequences are ordinary predicates; no library change needed. |
| S06 | Named edge metadata (confidence class, evidence, validity) instead of an open `:properties` bag. | `B/interface/schemas.clj:593-607,2133-2150` | Library | `:relationship-id` and `:metadata` on relationships, `update-relationship!`, `retract-relationship!`. Export writes each stored relationship as a statement on an IRI derived from its identifier, with its metadata, beside the plain edge (`L/interface.clj:970-1015`; `lossless_export_test.clj:88`, `rich_export_edges_test.clj:62`). |
| S07 | Axioms as data: disjointness, functional, transitive, symmetric, inverse-of, sub-property, sub-class, chain. | `B/core/commands.clj:1704-1800`, `B/core/axiom_tbox_subbehavior.clj:528` (`emit-axioms!`) | Partial | `declare-class!` (`L/interface.clj:308`: `:super-classes`, `:disjoint-with`, `:equivalent-to`), `register-predicate!` (`:250`: `:transitive?`, `:functional?`, `:refines`, `:inverse`, `:symmetric?`), `update-predicate!` (`:419`: changes `:symmetric?`, `:inverse`, `:hierarchical?`, `:cross-ontology?` and the other rules after registration). Gap: chain axioms. The meaning of disjointness and sub-class differs from the builder's (section 3, section 11). |
| S08 | Equivalence events with a kind: same-as, equivalent-class, equivalent-property. Never merges. | `B/core/commands.clj:1892` (`record-equivalence`), `B/interface.clj:1544` | Library | `owl:sameAs` relationships (symmetric, transitive, never merge, tier and evidence in `:metadata`); `:equivalent-to` on classes and predicates. The alignment-section part stays builder app (S03). |
| S09 | Turtle ingest and the G1 round-trip gate (ingest, events, export, triple-set equality under rdflib canonicalization). | `B/core/ttl_ingest.clj:791`, `B/core/ttl_canonicalize.clj`, `B/core/serialization.clj` | Partial | `import-rdf!` (`L/interface.clj:585`) takes N-Triples only and rejects blank nodes. `export-snapshot` (`:970`) returns `:ttl-output`, which is N-Triples, not Turtle; `export-turtle` (`:1017`) returns Turtle. Export is lossless. The Turtle parser (`ttl_ingest.clj`) stays in the builder and feeds `import-contribution!`. The G1 canonicalizer (Python rdflib) becomes builder test support. |
| S10 | Lint registry and an EDN-SHACL interpreter. | `B/core/lints/*.clj` | Builder app | None in the library. The library's write-time rules (domain, range, functional, exactly-once, disjoint, write-once) are different: they refuse bad writes. SHACL reports stay in the builder (its ADR-0014). |
| S11 | Full lint set, qualified value shapes, SHACL Turtle export. | `B/core/lints/builtin.clj`, `B/core/serialization.clj:1089-1152` | Builder app | As S10. |
| S12 | Tiered dedup cascade: disjointness guard, cheap deterministic tiers, LLM merge or keep in the ambiguity band. | `B/core/dedup_cascade.clj:816` (`run-cascade`), `B/core/commands.clj:2052` | Builder app | The library's import resolution (`:resolution-policy` with `:match-labels?` and `:similarity-threshold` plus `:index`) covers label and meaning matches only. The cascade stays in the host and passes canonical URIs. |
| S13 | Per-fact provenance and a deterministic evidence score. | `B/core/evidence.clj:35`, `B/core/commands.clj:2275`, `B/interface.clj:1367` | Builder app | The library offers `:provenance` on concepts, `get-sources`, `get-contributions`. The ledger and score stay in the host. |
| S14 | ORSD (requirements spec) storage: event-sourced, current plus history. | `B/core/commands.clj:555`, `B/interface.clj:1281` | Builder app | None. `update-ontology!` holds only name, description, scope and base URI. |
| S15 | CQ runner: evaluates each competency question against the graph with an open-world judge; graph-health metric. | `B/core/cq_runner.clj:644`, `B/core/commands.clj:2313`, `B/interface.clj:1406-1421` | Builder app | Reads the graph through `search`, `subgraph` and `get-relationships`. The judge runs through ORC. |
| S16 | Extraction bench (the G2 gate): expected graphs scored by precision and recall. | `development/bench/extraction/` (commit `879c1f90`) | Builder app | Not run here. Fixtures are auto-derived and not signed off, per `SURFACE-AREA-AND-PROOF.md`. |
| S17 | Deterministic skeleton: parse, normalize, dedup, validate, embed, index, CQ exit criterion. | `B/core/deterministic_skeleton.clj:983` | Builder app | Embed and index become library index definitions (section 4). Landing becomes `import-contribution!` (section 7). |
| S18 | Recursive-RLM discovery and seed corpus. | `B/core/rlm_discovery.clj:603`, `B/core/seeds.clj`, `B/core/discovery_tree.clj` | Builder app | Needs the ORC engine as a library (section 5). |
| S19 | Nine RLM sandbox tools over the graph. | `BS/core/sandbox_tools.clj:699` | Builder app | Section 5. |
| S20 | Graph orientation card injected with the tools. | `BS/core/orientation_card.clj:582,645` | Builder app | Section 5. |
| S21 | Lexical signal: a bare text query finds concepts by name and seeds graph BFS. | `B/core/retrieval.clj:1112,1380` | Library | `search :signals #{:lexical}` with `:lexical-method :overlap` or `:bm25`. The library's `:graph` signal needs explicit `:seed-uris`, so the host seeds it from the lexical hits. |

S16 was a human-in-the-loop slice. S18 was gated on S16.

---

## 3. Builder need to library API

Status: **SUPPORTED** (the library does it), **PARTIAL** (the host adapts), **MISSING** (the library cannot).

| Builder need | Status | Library API, or what the host does |
|---|---|---|
| Caller-chosen ontology id | SUPPORTED | `create-ontology! :ontology-id` (UUID or nonblank string; strings normalize to a name UUID). |
| Deterministic concept ids | SUPPORTED | `:concept-id` on create and import entries. A chosen id is entity identity, not a retry key. |
| Concept draft fields | PARTIAL | Entries are closed. Accepted: `:uri :label :description :scope :broader :indicators :attributes :provenance :entity-type :alt-labels :labels :comments :see-also :is-defined-by` (`L/interface.clj:84-110`). The host maps `:kind`, `:type`, `:minting-revision-id` and `:evidence` into `:attributes`, `:provenance` or `:entity-type`. `:label` and `:description` must be nonblank (`L/interface.clj:88`), so the host supplies a description when a draft has none. `:scope` is an open keyword or string, so the builder's coercion to `:custom` is not needed. `:broader` is a vector. |
| Relative canonical URIs | SUPPORTED | Any nonblank string. |
| Relationship ids, metadata, update, retract | SUPPORTED | `:relationship-id`, `:metadata` (one map), `update-relationship!`, `retract-relationship!`. A retracted id is never reused. |
| Open-ended predicates | PARTIAL | Every predicate must be registered. The host registers each distinct predicate in the same prepared batch (E7 does this with `{:policy {}}`). |
| Classes from entity types | SUPPORTED | `declare-class!`. A concept's class is its `:entity-type`. |
| Axioms: sub-class, disjointness, sub-property, functional, transitive | PARTIAL | `declare-class! :super-classes :disjoint-with`; `register-predicate! :refines :functional? :transitive?`. `update-predicate!` (`L/interface.clj:419`) can change refines, equivalents, symmetric, inverse, hierarchical, cross-ontology, transitivity, domain, range, functional and inverse-functional rules afterwards. Sub-property, functional and transitive map directly. Disjointness and sub-class do not: the builder's axioms name concept URIs or labels from the graph (`B/core/axiom_tbox_subbehavior.clj:425-439,496`), and the library's name declared classes (entity-type names). The host maps each concept URI to its entity type and declares classes superclass-first. The library also checks a class change against the data (`declare-class!` `:308`, `update-class!` `:377`) and refuses one that puts a concept in two disjoint classes, with `:violations`; the builder's model-authored axioms were never checked against the data. Whether and how the host surfaces those refusals is undecided (section 11). |
| Axioms: symmetric, inverse-of | SUPPORTED | `register-predicate!` sets `:symmetric?` and `:inverse`. `update-predicate!` (`L/interface.clj:419`) changes them, and `:hierarchical?` and `:cross-ontology?`, after edges land; the whole graph is checked and a change the data breaks is refused with its violations. The change alters what reads show of landed relationships, not stored data. Tests: `uri_stable_and_predicate_change_test.clj:90,102,118,134`. |
| Axioms: chain | MISSING | No chain axiom in the library (deferred in the PRD). The host keeps `:evolution/chain-axiom-asserted` as data. |
| Schema and data in one batch | SUPPORTED | `ai.obney.ontology.grain/prepare` (`L/grain.clj:75`). Operations: create-ontology, create/update/delete/rename/merge concept, create/update/retract relationship, register-predicate, declare-class, update-class, update-predicate, update-ontology, import-contribution. |
| Host events atomic with graph writes | SUPPORTED | `prepare` returns events, results and one guard (`:command-result/cas`). The host appends its events plus the library's events in one Grain append under `merge-guards` (`L/grain.clj:112`). E7 shows a stale guard landing nothing. |
| Re-landing keeps stored values | SUPPORTED | `import-contribution! :on-existing :keep` (`L/interface.clj:485`). |
| Attribute union by key with per-key conflicts (MT-4b) | PARTIAL | The library treats `:attributes` as one field. The host computes the union (`union-drafts-with-existing`, `B/core/rlm_discovery.clj:2388`) and writes it. Per-key conflicts and `:requires-review?` stay host data. |
| Conflict report and fail mode | SUPPORTED | `:on-existing :fail` returns a conflict anomaly. Every import result has `:conflicts`, `:deleted`, `:redirected`. |
| Retry idempotency | SUPPORTED | `:contribution-id` (a UUID, required on imports). |
| Source identity | PARTIAL | `{:source-id UUID :content-hash string}`. The host derives the UUID from `"<type>:<path>"`. |
| Occurrence-level accepted contributions | PARTIAL | One contribution per import. Occurrence facts stay host events. |
| Identity resolution (LSH, cascade, keying and cross-kind guards) | PARTIAL | The library resolves by normalized label and by meaning through a vector index. The builder's resolver stays in the host and passes canonical URIs. |
| Equivalences without merging | SUPPORTED | `owl:sameAs`, transitive by default, never merges; tier and evidence in `:metadata`. |
| Implied endpoints (V18) | PARTIAL | Relationship endpoints must exist in the graph. The host adds implied concepts to the same batch. |
| Immutable minting revision and concept kind | SUPPORTED | `declare-class! :write-once [[:attributes :minting-revision-id] ...]`. |
| Landed-keying immutability (IK-4) | PARTIAL | `:identity-stable? true` and write-once keying attributes. The Model-spec gate (IK-3a) stays in the host. Identity-stable classes block delete, rename and merge (section 12). `:uri-stable? true` forbids rename only and still allows merge and delete (`L/interface.clj:308-356`; `uri_stable_and_predicate_change_test.clj:42,65,80`); it is the alternative for keyed classes when removal must stay possible. |
| Search signals | SUPPORTED | `search` with `:lexical`, `:graph`, `:embedding`, `:late-interaction`, optional `:rerank`. A reranker may annotate results (`:rerank-annotations`) and exclude candidates (`:excluded`). Each result carries `:signal-scores` per signal (`L/interface.clj:1043`; `annotating_rerankers_and_activation_subgraph_test.clj:109`, `signal_scores_test.clj:30`). `search` rejects `:embed-query`, `:embedding-model`, and any key it does not list; it has no similarity floor and no precomputed query vector (section 11). |
| Embeddings and ColBERT indexes | SUPPORTED | Host-defined indexes (section 4). |
| Bounded neighbourhoods and paths | SUPPORTED | `neighbours`, `expand`, `paths`, `subgraph` (with `:rank :activation` for an activation-ranked subgraph), `get-relationships` with a `:property`, `:concept`, `:direction` selection. |
| Batch read of concepts by URI | SUPPORTED | `get-concepts :uris` (`L/interface.clj:671`) reads the named concepts of one ontology in one read; `get-concept-map` takes the same option. Test: `concepts_by_uri_test.clj:20-53`. It covers `get-concepts-by-uris` (`B/core/read_models.clj:2526`). |
| Turtle export fidelity | SUPPORTED | `export-snapshot` (N-Triples, `L/interface.clj:970`) and `export-turtle` (`:1017`) write attributes, scope, entity type, indicators, descriptions, alternative labels, language-tagged labels and comments, see-also, is-defined-by, the header, relationship metadata on stable statement IRIs, and classes and policies as OWL. No `@en` default. Export is lossless: `import-rdf!` of the export reproduces the graph. Tests: `lossless_export_test.clj:75,88`, `rich_export_test.clj:49,78,157`, `rich_export_edges_test.clj:41,98,147`, and E7 (section 1). The vocabulary differs from the builder's serializer (section 11). Quantities export as one JSON or EDN literal, not QUDT (S05). |
| Turtle import | PARTIAL | N-Triples only; blank nodes rejected. The builder's Turtle parser stays in the builder. |
| Ontology header (title, version, licence, creator) | SUPPORTED | `create-ontology!` and `update-ontology!` (`L/interface.clj:54,458`) hold `:version`, `:license`, `:creator` and `:prefixes` beside name, description, scope and base URI; `get-ontology` returns them (`:632`). The name is the title. `update-ontology` is a prepared operation, so a header change shares a batch with other writes. Tests: `rich_export_test.clj:78`, `schema_evolution_test.clj:144`. |
| Concept removal when a source drops it | PARTIAL | `delete-concept!`, `merge-concepts!`, `rename-concept!` exist. Imports never delete. Section 12. |
| Export, library vocabulary against the builder's | PARTIAL | The library's export is lossless but uses its own vocabulary (`urn:ai.obney.ontology:` terms, `skos:prefLabel`, attributes as typed literals under the base IRI). The builder's G1 gate compares triple sets with its own serializer's output; equality cannot hold. Section 11. |
| SHACL lints, ORSD, CQ runner, dedup cascade, evidence ledger, bench | n/a | Builder app. |

---

## 4. EIS to the library's Embedder and index layer

**EIS** is the builder's Embed+Index subbehavior (`B/core/embed_index_subbehavior.clj`, 586 lines; slice EB7). It is one deterministic `:code` node. `delegate-embed!` (`B/core/central_evolver.clj:2072`) delegates to it once per source pass and the skeleton's `build!` runs it again at the end.

### What it does today

1. **Resolve the embed fields** (`resolve-embed-fields`, `:152`). The Model's `:embed-fields` are intersected with `#{:label :description :indicators :triggers}` (`:129`). With no signal, `detect-embeddable-fields-heuristic` scans the concepts' keys. Fallback: `#{:label :description}`.
2. **Skip structural nodes.** `spine-code-node?` (`:234`) excludes cross-source linking-key code nodes: any concept whose `:attributes` has `:linking-key`, or whose scope is `:reference`.
3. **Select only new concepts** (`select-concepts-to-embed`, `:258`). It reads the set of already-embedded URIs from the `:ontology/concept-embedded` event log (streamed, vectors discarded) and embeds the rest.
4. **Embed once and land** (`embed-concepts!`, `:286`). `embedding/embed-concepts-batch!` computes vectors (MiniLM `sentence-transformers/all-MiniLM-L6-v2`, 384 dimensions, `B/core/embedding.clj:26`). Each vector lands as an `:ontology/concept-embedded` event through the `:ontology/embed-concept` command, which carries the precomputed vector so nothing is embedded twice.
5. **ColBERT-index** (`index-concepts!`, `:372`). It dispatches the `:colbert/create-index` command with model `colbert-ir/colbertv2.0` (`:407`) so the index-created event lands and the index resolves. It registers the per-ontology mapping with `:ontology/record-colbert-index`. A corpus below ColBERT's training minimum is a structured, non-fatal `:corpus-below-colbert-minimum`. Blank documents give `:no-document-content`.
6. **Read back** the embedded count and the registered index id, wrapped in phase markers (`record-phase-marker!`), and return an `:embed-index-report`.

### How it maps onto the library

| EIS today | Library |
|---|---|
| Vectors stored per concept as `:ontology/concept-embedded` events; `embedding-model-configured` event | Gone. A concept carries no vector. Vectors live in the index store. The embedder is passed in the context, and its `model-id` is part of the index key, so a model change builds a new index from the concepts' text. |
| `embed-concepts-batch!` with the DJL MiniLM model | `ai.obney.ontology.embed-djl/embedder` (companion). Its default model is the same MiniLM. |
| Embed fields from the Model, intersected with four fields | An index definition: `:ontology/indexes {:vectors {:kind :vector :fields [:label :description] :embedder e}}`. A field is a concept field keyword or a path such as `[:attributes :notes :summary]`. `:triggers` does not exist in the library; use `:indicators` or an attribute path. The host builds the `:fields` vector from the Model's `:embed-fields` and keeps `detect-embeddable-fields-heuristic` as a field-selection helper. |
| "Embed only new concepts" (GC-12) | Built in. Catch-up embeds only texts the index does not already hold, in one `embed-texts` call. |
| Skip spine code nodes | The index takes `:classes` as an allowlist only. Give code nodes their own entity type and list every other class in `:classes`. There is no exclusion list. Unconfirmed against a real graph. |
| ColBERT index through the Python bridge, model `colbert-ir/colbertv2.0` | `{:kind :late-interaction :fields [...] :model m}` with `ai.obney.ontology.colbert/model`. The companion's default checkpoint is `answerdotai/answerai-colbert-small-v1` (pure JVM). It is a different model. Results will differ; no migration of vectors is needed or possible. |
| `:colbert/create-index` command plus per-ontology registration | Not needed. `search` with `:late-interaction` reads the index named by `:late-interaction-index`, or the only one defined. |
| Corpus-minimum and empty-document signals | A concept with no text at any field is not covered. Read `index-status` (`:indexed`) to report an empty index. The corpus-minimum limit comes from the old Python ColBERT training step. A search of the companion's README and source (`companions/colbert`) found no corpus-minimum rule. A concept with blank text at every field is not covered (`L/interface.clj:1150`). |
| Embed and index run as a pipeline step | `catch-up-index!` (`L/interface.clj:1150`) runs it explicitly and returns `{:checkpoint :applied}`. A search catches up by default (`:freshness :latest`). `index-processor` (`:1204`) keeps indexes fresh as events arrive. |
| Report: `embedded-count`, `embeddings-read-back-count`, `index-id`, skip counts | `{:applied}` from catch-up, `{:indexed :checkpoint :model}` from `index-status` (`:1238`). Skip counts are not reported by the library. |
| Streaming reads of embeddings (`concept_stream.clj`) | Not needed. |

### Context the host must supply

`:ontology/indexes`, `:ontology/index-store` (for example `directory-index-store root`) and `:ontology/store-id` (stable across processes that share the event store). Without the last two, a catch-up returns `incorrect`.

### Other embedding consumers in the builder

`B/core/connectivity_acceptance.clj`, `B/core/retrieval.clj`, `B/core/domain_penalty.clj` and `B/core/deterministic_skeleton.clj` also read or write embeddings. After the port they use `search :signals #{:embedding}` and import resolution `:similarity-threshold` with `:index`. `domain_penalty.clj` is ORC learning code, not builder code.

### Known limit in prepared batches

In one prepared batch, a concept created by an earlier operation is not yet in the index, which reads the recorded graph. It is a label candidate for a later import in the same batch but not a meaning candidate. The builder lands one batch per source pass, so within-batch meaning matches are already the host resolver's job.

---

## 5. The S19 and S20 rewrite

### Where the code sits and the engine seam

The nine tools are built by `build-ontology-tool-bindings` (`BS/core/sandbox_tools.clj:699`). Each wraps an ontology function resolved lazily by `ont-fn` (`:64`) because ORC's service brick does not depend on the ontology brick. The grant is authoritative: a model-supplied `:ontology-id` is stripped (`:104`) and scope widens at call time through the alignment registry (`:90`). The sandbox and prompt wiring is in the engine: `BS/core/executor.clj:3098-3114,3300-3306` and `BS/core/rlm_sandbox.clj:315,336`.

On the separation branch there is no such seam. The recursive-RLM sandbox is `build-rlm-context` (`S/components/orc-service/src/.../core/todo_processors.clj:1785`) over `build-sci-context` (`core/logic.clj:3006`). Its options are `:call-tool-fn`, `:mcp-tools`, `:stdout-writer` and `:deny`. No option takes extra bindings or a prompt section, and no `:granted-ontology-id` exists. ORC's own ontology access from the sandbox goes through `integrations/capability` (`core/todo_processors.clj` near `:2194`). The port needs ORC to add one of: an extra-bindings and prompt-section option, or a way to expose the tools as `:mcp-tools` through `:call-tool-fn`. That ORC change is a prerequisite and belongs to the ORC project. Unconfirmed: whether `:mcp-tools` can carry docstrings and the isolation guard.

### Per tool

"Separation" is whether the function still exists on the separation branch.

| Tool | Today's call (builder branch) | Separation | Library replacement |
|---|---|---|---|
| `graph-search` (`:114`) | `ontology/hybrid-search` (`B/interface.clj:2854`) after `widen-ontology-ids` (`:1571`). Seeds graph BFS from lexical hits (S21). | No | `search` (`L/interface.clj:1043`) per granted graph, then `fuse`. Signals: `:lexical`, `:graph` (needs `:seed-uris`), `:embedding`, `:late-interaction`. Host does two calls: lexical first, then graph with the top URIs as seeds. `:on-signal-failure :partial` for tolerance. Keep the guard that rejects non-string queries. |
| `neighborhood` (`:192`) | `ontology/expand-concept-neighborhood` (`B/interface.clj:2410`) | No | `expand` (`L/interface.clj:810`), `neighbours` (`:784`) or `subgraph` (`:893`, with `:rank :activation` to rank by spreading activation). |
| `get-concept` (`:240`) | `ontology/get-concept-by-uri` | No. `S/.../ontology/interface.clj:54` has `get-static-concept-by-uri`, a lookup in ORC's static ontology, not the builder's graph. | `get-concept-by-uri` (`L/interface.clj:720`). |
| `exists?` (`:279`) | `get-concept-by-uri` | No (as `get-concept`) | Same; a nil result means absent. |
| `absent-in-graph?` (`:310`) | `ontology.core.read-models/get-relationships`, a builder-private namespace | No | `get-relationships` (`L/interface.clj:746`) with `{:property :concept :direction}`. |
| `find-edges` (`:386`) | The same private `get-relationships` | No | `get-relationships` with the selection. The library selects by property and concept only. The host filters subject and object patterns. |
| `filter-by-label-pattern` (`:520`) | `get-concept-by-uri` plus private `get-concepts` | Partly | `get-concepts` (`L/interface.clj:671`) with `:ontology-ids` or `:class`, then a host regex. `get-concepts` has no limit or cursor (section 11). |
| `classify-task` (`:634`) | `ontology/classify-task` | Yes (`S/.../ontology/interface.clj:530`) | No library call. This classifies ORC task trees from ORC's learning corpus, not the builder's graph. Keep it by depending on ORC's ontology-service, or drop it. Decision needed (section 11). |
| `classify-behaviors` (`:668`) | `ontology/classify-behaviors` | Yes (`S/.../ontology/interface.clj:539`) | As `classify-task`. |

`sandbox_tools.clj` says "eight tools" in its header and in `build-ontology-tool-bindings`' docstring. The code binds nine. The orientation card says "seven". Count nine.

### The orientation card (S20)

`render-card` (`BS/core/orientation_card.clj:582`) builds four deterministic layers. `card-for` (`:645`) caches by `[ontology-id reindex-timestamp]`.

| Layer | Reads today | Replacement |
|---|---|---|
| Identity | `ontology/get-ontology-spec` (ORSD), `read-models/get-ontology-metadata`, `ontology/get-alignment-sections` (`:143-145`) | ORSD and the alignment registry are builder host data. Metadata: `get-ontology` (`L/interface.clj:632`) for name, description, scope, base URI, and the header fields version, licence, creator and prefixes. |
| T-Box digest | Scope counts, URI-prefix families, "classes" by `class:` prefix or `:role` scope, predicate usage and characteristics, `read-models/get-axioms` (`:257,275`) | Declared classes and predicate policies come from `get-ontology` (`:classes`, policies). Instance counts: `get-concepts {:class c}`. Prefix families: host computation over `get-concepts`. Chain definitions: host data (library gap). |
| Content sample | Concept degree plus evidence rank, one-hop neighbourhoods | `get-relationships`, `subgraph`, host evidence ledger (S13). |
| Tool affordances | `ontology-tool-docs` map (`sandbox_tools.clj:738`) | Unchanged; the docs move with the tools. |

**Cache.** The key uses the `:ontology/reindex-state` timestamp, a read model the separation removed (checkpointed catch-up replaced reindex processors). Use `[ontology-id revision]` from `get-revision` (`L/interface.clj:662`) instead.

A builder-branch issue file records the card's cache test as failing before the multi-container work: `docs/build-timeline/issues/s20-orientation-card-cache-failure.md`. It lists 3 failing assertions in `s20_orientation_card_test` (cache stable on second request, refreshes on reindex). Whether it has since been fixed is unconfirmed. The revision-keyed cache removes the mechanism, so do not port the old test unchanged.

### Engine API drift the builder code hits

The builder's workflows are ORC sheets built with `dsl/workflow`, `dsl/sequence`, `dsl/code`, `dsl/delegate`, `dsl/llm`, `dsl/blackboard` and `dsl/build-workflow!`, plus `dsl/execute`, `dsl/cancel!`, `dsl/subscribe-execution`, `dsl/sheet-id-for-name`. All of these exist on the separation branch's `orc-service` interface. Seven that the builder calls do not: `get-tick-blackboard`, `value-log-resolve-values`, `value-log-resolve-source` and `emit-stream!` exist only in the builder branch's committed `orc-service` interface (head `c00bda7e4`), not on `origin/main` (`bc8cbe90c`) or the separation branch; `canonical-content-hash`, `canonical-content-bytes` and `effective-max-ticks` are not in that committed interface either, so they come from the builder's uncommitted work. This is engine drift between the builder branch and main. The separation did not remove them. The separation interface offers `value-log-resolve-reads` and `value-log-resolve-writes` instead (`S/.../orc_service/interface.clj:167-169`). Names were compared for the 28 other symbols the builder uses, and all exist; signatures, arities and return shapes were not compared. The port should compare each `ai.obney.orc.orc-service.interface` symbol it uses against the new interface, including signatures.

---

## 6. `:evolution/*` renames

The library owns `:ontology/*` (decision D10). The builder's host events, commands, queries and read models all use `:ontology/*` today. They move to `:evolution/*`.

**Rule.** Replace the namespace. Where the name starts with `evolution-`, drop that prefix. Example: `:ontology/evolution-run-started` becomes `:evolution/run-started`. Keep every other suffix as is. The builder adds 57 commands, 11 queries, 24 read models and 77 events (counted from `B/interface/schemas.clj` and the `defcommand`/`defquery`/`defreadmodel` forms). The tables list every one.

**Grain keys.** Commands use `(defcommand :ontology <name>)`, so the Grain namespace also changes: `(defcommand :evolution <name>)`.

### Events (77)

| Family | Old suffix (all `:ontology/...`) | New name |
|---|---|---|
| Run lifecycle | `evolution-run-started`, `evolution-source-pass-created`, `evolution-execution-linked`, `evolution-stage-completed`, `evolution-stage-failed`, `evolution-run-terminal`, `evolution-exit-evaluated`, `evolution-root-failure-requested`, `evolution-root-failure-confirmed`, `evolution-cancellation-requested`, `evolution-cancellation-resolved`, `evolution-budget-reserved`, `evolution-budget-exhausted` | `:evolution/run-started`, `source-pass-created`, `execution-linked`, `stage-completed`, `stage-failed`, `run-terminal`, `exit-evaluated`, `root-failure-requested`, `root-failure-confirmed`, `cancellation-requested`, `cancellation-resolved`, `budget-reserved`, `budget-exhausted` |
| Run facts | `optional-stage-degraded`, `phase-marker`, `fragmentation-finding-recorded`, `execution-failure-recorded`, `source-refused`, `source-pass-reconciled`, `source-pass-systemic-malformation-failed`, `extraction-wave-reconciled`, `reconcile-window-committed` (event and command) | same suffix under `:evolution/` |
| Model and keying | `model-spec-recorded`, `prior-model-spec-offered`, `keying-proposal-recorded`, `carry-forward-decisions-recorded`, `container-selection-recorded`, `container-shape-classified`, `container-extraction-attempt-recorded`, `container-extraction-recovery-requested`, `container-extraction-retry-requested` | same suffix |
| Drafts and landing | `concept-draft-recorded`, `draft-quarantined`, `accepted-draft-contribution-recorded`, `attributed-model-output-recorded`, `attributed-relationship-draft-recorded`, `candidate-axiom-input-recorded`, `producer-input-frontier-recorded`, `producer-input-intake-failure-recorded`, `producer-input-intake-recovery-recorded` | same suffix |
| Review | `review-case-opened`, `-reopened`, `-resolved`, `-dismissed`, `review-correction-started`, `-accepted`, `-unsuccessful`, `review-hold-requested`, `-confirmed`, `-lost-race` | same suffix |
| Competency questions | `competency-question-derived`, `-evaluated`, `-producer-recorded`, `-producer-catalog-recorded`, `-producer-excluded`, `-producer-failed`, `-intervention-started`, `-intervention-completed`, `-unanswerable-recorded`, `-unanswerable-review-decision-recorded`, `cq-evaluated` | same suffix |
| Evidence and dedup | `concept-contradiction-recorded`, `concept-evidence-aggregated`, `concept-pair-co-occurrence`, `dedup-distinct-recorded` | same suffix |
| Validation | `lint-violation`, `lint-shape-skipped`, `shape-registered` | same suffix |
| Spec and metadata | `ontology-spec-recorded`, `ontology-metadata-recorded` | `:evolution/ontology-spec-recorded` (ORSD, builder-owned). `ontology-metadata-recorded` is no longer needed for the header fields: name, description, scope, base URI, version, licence, creator and prefixes move to library `update-ontology!` (`L/interface.clj:458`). |
| Alignment | `alignment-section-registered`, `alignment-section-deregistered` | same suffix (host registry, S03) |
| Axioms | `chain-axiom-asserted` | `:evolution/chain-axiom-asserted` (library gap). |
| **Replaced by library** | `disjointness-asserted`, `sub-class-asserted`, `sub-property-asserted`, `property-characteristic-asserted`, `equivalence-recorded` | Do not rename. The library records these as `declare-class!` and `register-predicate!` events and as `owl:sameAs` or `:equivalent-to` relationships. Keep a host fact (for example `:evolution/axiom-candidates-landed`) only if the run ledger needs the decision record. |

### Commands (57)

All move by the rule (`:ontology/record-model-spec` becomes `:evolution/record-model-spec`). Grouped:

- **Run lifecycle:** `start-evolution-run`, `link-evolution-execution`, `record-evolution-stage`, `reconcile-evolution-stage-failure`, `evaluate-evolution-exit`, `finalize-evolution-terminal`, `request-evolution-cancellation`, `resolve-evolution-cancellation`, `confirm-evolution-root-failure`, `reserve-evolution-budget`, `record-evolution-budget-exhaustion`, `record-phase-marker`, `record-pre-attempt-execution-failure`, `record-source-refusal`, `record-fragmentation-finding`. The `evolution-` infix drops where it leads the object: `start-evolution-run` becomes `:evolution/start-run`.
- **Model and keying:** `record-model-spec`, `offer-prior-model-spec`, `record-keying-proposal`, `record-carry-forward-decisions`, `record-container-selection`, `record-container-shape`, `request-container-extraction-retry`, `reconcile-container-extraction-attempt`.
- **Landing:** `reconcile-extraction-wave`, `reconcile-zero-draft-extraction-wave`, `reconcile-accepted-model-output`, `reconcile-attributed-concept-drafts` (the EV-8 command), `reconcile-window-committed`.
- **Review:** `request-review-hold`, `confirm-review-hold`, `record-review-hold-lost-race`, `approve-review-correction`, `dismiss-review-case`, `reconcile-review-correction-terminal`.
- **Competency questions:** `reconcile-derived-competency-questions`, `reconcile-competency-question-evaluation`, `record-cq-evaluation`, `start-competency-question-intervention`, `complete-competency-question-intervention`, `declare-competency-question-unanswerable`, `close-unanswerable-competency-question`, `record-competency-question-producer-failure`.
- **Evidence, dedup, validation:** `record-concept-evidence`, `record-concept-contradiction`, `run-dedup-cascade`, `register-shape`, `run-validation`.
- **Spec and alignment:** `record-ontology-spec`, `record-ontology-metadata`, `register-alignment-section`, `deregister-alignment-section`.
- **Replaced by library:** `assert-disjointness`, `assert-sub-class`, `assert-sub-property`, `assert-property-characteristic`, `record-equivalence`. `assert-chain-axiom` stays as `:evolution/assert-chain-axiom`.

### Queries (11)

`get-attributed-model-outputs`, `get-attributed-relationship-drafts`, `get-budget-reservations`, `get-evolution-competency-question`, `get-evolution-competency-questions`, `get-producer-input-intake-failures`, `get-producer-input-ledger`, `get-registered-shapes`, `get-validation-report`, `get-violation-history`, `list-container-shapes`. Rule applies (`:evolution/get-competency-question`).

### Read models (24)

Kept builder-owned, renamed by the rule: `alignment-registry`, `attributed-model-outputs`, `attributed-relationship-drafts`, `blocking-index`, `concept-evidence`, `cq-evaluations`, `evolution-budget-reservations` (`budget-reservations`), `evolution-question-evidence` (`question-evidence`), `evolution-source-passes` (`source-passes`), `evolver-runs` (`runs`), `model-spec-revisions`, `ontology-specs`, `producer-input-intake-failures`, `reconcile-watermark`, `shape-registry`, `source-refusals`, `validation-report`, `violation-history`, `concept-locations`.

Replaced by library reads: `concepts-by-section` (`get-concepts`), `relationships` (`get-relationships`), `axioms` (`get-ontology` classes and predicate policies), `equivalences` (`owl:sameAs` relationships and `:equivalent-to`), `ontology-metadata` (`get-ontology`, including the header fields).

### Collisions with library names

Eight names are shared between the builder and the library today. They come from the common pre-split base, not from the builder's additions:

`:ontology/create-ontology`, `:ontology/create-concept`, `:ontology/update-concept`, `:ontology/create-relationship` (commands), and `:ontology/ontology-created`, `:ontology/concept-created`, `:ontology/concept-updated`, `:ontology/relationship-created` (events).

None of the 197 builder-added `:ontology/*` keywords equals a library name today. The library owns the whole namespace, so rename them anyway. The shared eight are the real hazard. The builder's `B/core/commands.clj` still builds these events itself (lines `:95,119,136,156,455,534`), and EV-8 builds `:ontology/concept-created` directly, skipping the duplicate-URI guard (`:8290`). The library's events carry a different schema. After the port the builder never writes them; landing goes through `prepare`. Code that reads them (for example `B/core/connectivity_acceptance.clj:93-120` counts `concept-created` events) switches to library reads.

Other builder keys with the `:ontology/` namespace are options and function-valued hooks (for example `:ontology/after-extraction-reconciliation-fn`, `:ontology/readback-timeout-ms`). Rename those as well.

**The legacy (A) `:evolutionary/*` names (46 keywords) are dead with (A).** Drop them (section 9).

**History.** Grain has no upcasting. Landed `:ontology/*` events in existing event stores keep their names. Any store that holds builder runs needs a projection that reads the old names, or a replay-and-rewrite. Whether any production store holds builder events is unconfirmed.

---

## 7. Shape adaptations at landing

The builder lands a source pass as one prepared batch: the schema operations first, then one `:import-contribution`, then the builder's own host event in the same append. E7 proves this on graph B. The adaptations the host makes:

| Builder shape | Library shape | Where |
|---|---|---|
| `:broader` is a set | A vector of parent URIs. E7 sorts it so entries are deterministic. | E7, `concept-entry` |
| Concept carries no entity type (the landed fixture) | `:entity-type` is required to place the concept in a class. E7 reads it from the canonical URI's first segment. In the live builder the URI's first segment is `normalize-name(entity-type)` (GC-1), so the host passes the normalized type, and that string is also the class name. | E7; `B/core/extract_subbehavior.clj:1566` |
| `:kind`, `:type`, `:minting-revision-id`, raw `:entity-type` | Not accepted as top-level keys. Put them in `:attributes` or `:provenance`. | Research |
| `:evidence [{:source :quote}]` folded into `:description` | Same. The builder already folds it. `:description` must be nonblank. | `B/core/rlm_discovery.clj:2411` |
| Unknown `:scope` coerced to `:custom` | `:scope` is open. No coercion. | Library schema |
| Relationship `:confidence-class` (default `:extracted`), `:evidence`, `:properties` | One `:metadata` map. E7 packs `{:confidence-class ...}`. | E7, `relationship-entry` |
| Predicate is a free string | Registered per ontology before use. E7 registers each distinct predicate with `{:policy {}}` in the same batch. Model-authored axioms can attach their flags here. | E7, `first-pass` |
| Entity types are implicit | One `declare-class!` per distinct type, before the import. | E7, `first-pass` |
| 395 nil attribute values in graph B | The library accepts nil attribute values. | E7 |
| Concept id random on the compile path; `uuid3` of the draft id on EV-8 | Caller-chosen `:concept-id`. E7 derives it from the canonical URI. Recommended: do the same, so two tenants landing the same graph export the same snapshot. | E7 |
| Relationship id random | Caller-chosen `:relationship-id`. E7 derives it from `source|predicate|target`. A retracted id is never reused. | E7 |
| Source identity is SHA-256 of the source plus `<type>:<path>` | `{:source-id UUID :content-hash string}`. The host derives the UUID from `"<type>:<path>"`. | Research |
| Retry safety by window watermark (SHA-256 of ontology id and sorted URIs) | `:contribution-id` is the retry key. The same id and payload replay the original result. | Research |
| Occurrence merge against the graph (MT-4b `union-drafts-with-existing`) | `:on-existing :keep` keeps stored values. The host computes the attribute union itself and passes the result. | `B/core/rlm_discovery.clj:2388` |
| Implied endpoints auto-minted | The batch must include them. | `B/core/rlm_discovery.clj:2411` |
| Host event (`:ontology/source-pass-reconciled`) atomic with the graph change | `:evolution/source-pass-reconciled` appended with the batch's events under the batch's guard. | E7 |
| Equivalence recorded in a separate alignment ontology (default `:equivalent-class`) | `owl:sameAs` relationship (or `:equivalent-to` on classes and predicates) with tier and evidence in `:metadata`. The alignment ontology stays a separate library ontology. | Research |
| Identity resolution merges drafts before landing (`resolve-then-commit!`, `B/core/reconcile_subbehavior.clj:902`) | Unchanged. The host resolves, then lands canonical URIs. Its 2000-draft windows can each be one prepared batch. | Research |

**Keep re-landing deterministic.** `:keep` with the same graph reports no conflicts. With a relabelled graph it keeps stored labels and `:conflicts` names each differing field (`{:uri :field :stored :incoming}`). `:fail` returns a conflict naming every conflicting URI.

---

## 8. Merge strategy

### Facts

- **Builder branch.** Head `c00bda7e4`. It last merged `main` at `1e448b026`; 215 commits sit above that point. It has 469 uncommitted entries (74 modified, 395 untracked), of which about 204 are under `components/ontology` and 48 under `components/orc-service`, plus `development/`, `docs/`, `specs/` and some transient artifacts (`hs_err_pid35843.log`, `.venv-colbert/`, `.ragatouille/`, `.playwright-mcp/`).
- **`origin/main`.** At `bc8cbe90c`. It is 473 commits ahead of `1e448b026`. It already renamed bricks: `ontology` became `ontology-service`, `evaluation` became `evaluation-service`, `gepa` became `gepa-service`, `colbert` became `colbert-service`. It also consolidated `orc-service` core into fewer files (`logic.clj` is about 14,000 lines). The local `main` branch is stale; use `origin/main`.
- **Separation branch.** Has merged `origin/main` (`bc8cbe90c`) and is 167 commits ahead of it.
- **Grain pin.** Builder: `1616dacab3e287fbabd6a5ca9fe3d0ee51326cf4` in 13 `deps.edn` locations (`deps.edn`, `projects/*`, `components/orc-service`, `components/gepa`). Separation and `origin/main`: `dbf5b5229aad09785e40f71e96adf65c90f971d5`. The move came from main's commit `6a62f5345` (RR-34, "Grain PR #22 dropped — pin to Grain main"). The pins also differ for `sio` (`0e5e635` against `e61e11a`) and `litellm-clj` (`0570e94` against `4e0019f`) in `components/llm/deps.edn`. Verified by reading the files.
- **Library pin.** The library's README example pins `9670715`, which is 92 commits behind its head. The port should pin a commit that includes the support work (`d145fbf` at the time of writing).

### What "commit WIP, merge onto post-split main" involves

1. **Commit the WIP on the builder branch first.** Do not merge over a dirty tree. Enumerate the 395 untracked paths by name and decide each. Exclude the transient artifacts above. Several untracked paths are substantive (for example `components/orc-service/src/.../core/execution_budget.clj`, `execution_result.clj`, `trace_time.clj`, and `ev4q_*`, `requested_execution_*`, `published_*` tests). Untracked files have no history, so commit them early, and do not keep the work in a temporary directory that an operating-system cleaner may empty.
2. **Decide the carve-out before merging.** The builder project is separate, so do not merge the whole branch into ORC. Create the builder repository from the builder-only files, and bring the shared-engine changes to ORC as their own change.
3. **Separate the files by owner** (table below).
4. **Re-pin** Grain, `sio` and `litellm-clj` to the post-split values.
5. **Rename** `:ontology/*` to `:evolution/*` (section 6) and replace graph calls with library calls (sections 3, 5, 7) before any build.
6. **Restore a build.** The builder's `orc-service` edits do not apply to the new engine files. Re-apply the ones the builder needs (below).

### Expected conflicts

Computed by comparing file lists, not by a trial merge.

**Files under `components/ontology/` that the builder modified from the merge base: 18.**

- **Absent on the separation branch (8): modify/delete.** `core/colbert_indexer.clj`, `core/embedding.clj`, `core/graph.clj`, `core/retrieval.clj`, `core/seeds.clj`, `core/serialization.clj`, `test/.../reindex_processor_test.clj`, `test/.../retrieval_batch_test.clj`. Their jobs moved to the library (indexes, search, export) or were deleted. The builder's edits are not carried over; re-express them against the library. `seeds.clj` is builder code the separation deleted; keep the builder's version in the builder repo.
- **Present but rewritten (10).** `core/commands.clj`, `core/queries.clj`, `core/read_models.clj`, `interface.clj`, `interface/schemas.clj`, `resources/seeds/README.md`, and the tests `c2a_live_verify_test`, `description_events_test`, `r05a_behavioral_subtree_foundation_test`, `seeds_test`. On the separation branch these files hold ORC's learning ontology only (six core files: `commands`, `learning_ontology`, `logic`, `queries`, `read_models`, `todo_processors`). The builder's edits mix learning code and builder code. Split them: take the separation versions into ORC, and move the builder-only parts into new builder files.
- **Builder-added files.** The builder has 411 files under `components/ontology`; 323 are not in the merge base (34 source, 271 test, the rest resources and docs). 361 of the 411 have no counterpart path on the separation branch. They raise no textual conflict, but they call code the separation removed or rewrote: the namespaces `graph`, `retrieval`, `serialization`, `embedding`, `static-ontology`, `seeds` and `colbert-indexer`. Source files that require them, by text search: `embedding` 8, `static-ontology` 7, `serialization` 4, `colbert-indexer` 4, `graph` 3, `seeds` 3, `retrieval` 2. Many builder tests require them as well.
- **Git's directory-rename detection** may move builder-added files from `components/ontology/` into `components/ontology-service/` during a merge. That is wrong for the builder project. Extract by copying, not by merging.

**Files under `components/orc-service/` that the builder changed: 28 source files.**

- **Absent on the separation branch (20).** `core/dsl.clj`, `execution_result.clj`, `executor.clj`, `observability.clj`, `orientation_card.clj`, `rlm_sandbox.clj`, `runtime.clj`, `sandbox_tools.clj`, `source_tools.clj`, `source_tools_csv.clj`, `source_tools_excel.clj`, `source_tools_sql.clj`, `source_tools_text.clj`, `streaming.clj`, `trace_time.clj`, `tracing.clj`, `value_storage.clj`, `interface/read_models.clj`, `interface/tracing.clj`, `test_helpers.clj`. Main folded these into `logic.clj`. Edits to the engine cannot merge; they must be re-derived.
- **Present on both (8).** `core/commands.clj`, `queries.clj`, `read_models.clj`, `todo_processors.clj`, `interface.clj`, `interface/schemas.clj`, `interface/stream_schemas.clj`, and `execution_budget.clj` (add/add: untracked on the builder, tracked on main).
- **Builder-owned, move to the builder project:** `sandbox_tools.clj`, `orientation_card.clj`, `source_tools*.clj` (CSV, Excel, SQL, text source tools the Extract subbehavior uses), and their tests (`s19_*`, `s20_*`, `v03_*`, `v04_*`, `v05_*`, `v19_*`, `mc1_*`, `mc2_*`, `mc3_*`, `connect2_*`).
- **Generic engine changes** (`executor`, `runtime`, `tracing`, `value_storage`, `streaming`, budgets, W6 throwable guard, nil outputs, complex-write salvage): which of these main already has is unconfirmed. Main merged PRs 50 to 60 since the merge base, including strict replies, retries on temporary failures and budgets. Diff each against `logic.clj` before porting.

**Other bricks the builder changed:** `llm` (core, deps), `mcp-sheet-builder` (10 files), `evaluation` (`judge_runtime.clj`), `colbert` (7 files), `langfuse` (deps). Of the files changed on both sides since the merge base there are 82 outside `docs/`, counted by old path. Treat that as a ceiling on text conflicts. The `colbert` edits are moot: ColBERT left ORC for the library companion.

**Root files:** `deps.edn` (the builder adds `development/ontology-integration` and a headless flag), `AGENTS.md`, `CONTEXT.md`, `specs/ontology.allium` (4,509 lines on the builder; 1,580 on separation), `specs/orc-service.allium`, `specs/llm.allium`, `specs/mcp-client.allium`, `specs/COVERAGE.md`. The builder's ontology spec describes builder behavior and moves with the builder.

**Skills and docs:** the builder adds 13 files under `.agents/skills` and 202 under `docs/build-timeline`. It has 15 ADRs under `components/ontology/docs/adr` (0001 to 0004 and 0006 to 0016; the repository's own `docs/adr` is a separate series). The component ADRs move to the builder project. The build-timeline stays as history.

### Not examined

`components/ontology-mcp-server` exists on the builder branch. It was not examined.

---

## 9. Dead code to drop

**Dead today (nothing in the canonical builder reaches it):**

- **The legacy builder (A):** `B/core/evolutionary_builder.clj`, `evolutionary_commands.clj`, `entity_resolver.clj`, `graph_evolver.clj`, `source_registry.clj`, `B/interface/evolutionary.clj`, and the `B/sheets/` directory (`csv_ontology`, `json_ontology`, `sql_ontology`, `unified_ontology`, `ontology_exploration`, `model_pinning`). `B/interface.clj` keeps public wrappers `build-from-sources` (`:3774`), `evolve` (`:3792`) and the `extract-from-*` pair (`:3890,3899`). `B/interface.clj:31` requires `evolutionary-commands` only to register its commands.
- **The 46 `:evolutionary/*` schema keywords** in `B/interface/schemas.clj`.
- **Their tests:** `evolutionary_builder_test`, `evolutionary_resolution_regression_test`, `evolutionary_tenant_isolation_test`, `json_ontology_test`, `model_pinning_test`. Note: `evolutionary_resolution_regression_test` tests (A)'s resolver and graph evolver, not Turtle round trips. An earlier note listed it as a round-trip test; it is not one. `integration_verification_test` needs a check before deletion.
- **Live-verify scripts** in `development/src` that require `evolutionary-commands` (`gc1_canonical_uri_live_verify`, `gc6_shared_vocabulary_live_verify`, `eb5_reconcile_subbehavior_live_verify`, `gc8_model_extract_budget_live_verify`, `eb7_embed_index_subbehavior_live_verify`). They only load it to register commands.
- The separation arc already deleted (A) and the `sheets/` files on main. Deleting them from the builder branch creates no conflict because the builder never modified them.

**Reachable but test-only or dormant:**

- **EV-8's `reconcile-attributed-concept-drafts!`** (`B/core/commands.clj:8290`, wrapper `B/interface.clj:489`). It has no caller in source outside its public wrapper. Tests use it as setup (for example `ev8r_*`, `ev9p5_*`, `ev9c_*`). Its job, committing the graph change and the host facts in one append under a CAS tagged `[:evolution-run run-id]`, is exactly what `prepare` plus `merge-guards` provide. Re-implement it as the landing path and keep those tests' intent. Do not carry the command.
- **`field_analyzer.clj` and `field_analyzer_workflow.clj`.** Only `deterministic_skeleton.clj:676` calls `detect-embedding-fields`. The decision record keeps it as a field-selection helper for index definitions. The model-driven mode (`field_analyzer_workflow.clj`) is a candidate to drop; the builder calls both modes today.
- **Direct embedding helpers** (`embedding.clj` functions `concept->embedding-text-multi-field`, `search-concepts-by-embedding`, `find-most-similar`) and `concept_stream.clj`. Replaced by library indexes.
- **The builder's own graph projections** (`concepts-by-section`, `relationships`, `axioms`, `equivalences`, `ontology-metadata`) and the commands that fill them (`create-concept`, `create-relationship`, `assert-*`, `record-equivalence`). Superseded in the port, not dead today.

**Not builder code (leave in ORC):** `classifier`, `task_classifier`, `consolidator`, `harvest`, `domain_penalty`, `reranker`, `discovery`, `rule_extraction`, `todo_processors`, `static_ontology` and their tests (`classifier_test`, `consolidator_test`, `el1b`, `el2`, `el3`, `el4`, `el5`, `r05a` to `r05d`, `rr1`, `rr3`, `walk_down_classifier_test`, `tree_class_hierarchy_test`, and similar). They are ORC's learning ontology, which the separation branch rewrote.

The per-namespace requirer counts used here were text searches and include docstring mentions. They are leads, not proof. Run a real reachability check (a clj-kondo or load-order analysis) before deleting.

---

## 10. Tests to port, by area

The builder component has 312 test files; `orc-service` has more. Port by area. Where a library test already covers the behavior, port nothing.

| Area | Tests (builder branch, `components/ontology/test/ai/obney/orc/ontology/` unless noted) | Port note |
|---|---|---|
| **Landing and reconcile** | `resolve_then_commit_test` (window-size invariance, crash resume, a resolver failure lands nothing), `reconcile_subbehavior_test`, `mt4_occurrence_merge_test`, `gc1_canonical_uri_test`, `ms4_relationship_idempotency_test`, `dt7_cross_source_reconcile_test`, `v18_referential_integrity_test`, `malformed_draft_accounting_test`, `w2c_qualifier_attributes_test`, `gc11b_linking_key_spine_test`, `uri_s1_entity_key_spine_test`, `connect3d_canonical_uri_reconciliation_test`, `w5_s2_delta_reconcile_test`, `ev8r_source_pass_successful_reconciliation_test` | Port first. Rewrite the assertions to read the library graph (`get-concepts`, `get-relationships`) and use E7's landing helper. |
| **Identity and keying** | `ik1_model_spec_revision`, `ik3a_keying_gate`, `ik4_landed_keying_immutability`, `ik4_landed_keying_wiring`, `ev1_minting_revision_pointer`, `ev1_minting_revision_wiring`, `ev2_keying_proposal_*`, `ev3_carry_forward_*`, `ev3_server_owned_*`, `ev3_landed_minting_revision_inspection`, `bugb_type_canonicalization`, `uri_s2a`, `uri_s2b` | Gate logic stays host. Immutability assertions now also hold in the library through write-once and identity-stable classes; add a test that a second writer cannot change the minting pointer. |
| **Subbehaviors** | `survey_subbehavior`, `model_subbehavior`, `extract_subbehavior`, `reconcile_subbehavior`, `axiom_tbox_subbehavior`, `embed_index_subbehavior`, `validate_cq_subbehavior`, `eb10_central_evolver_subbehavior`, `eb11_maintain_evolutionary`, `container_select`, `container_shape`, `container_aggregate` | `axiom_tbox` and `embed_index` change most. Re-aim them at library calls. |
| **Run lifecycle (EV series)** | `ev4_*` (canonical run, idempotency, retry safety), `ev5a_*`, `ev5b_*` (terminal exit evaluation), `ev6_*` (budgets), `ev7a/b/c_*` (extraction attribution, retry, accounting), `ev8_*`, `ev9a`, `ev9b`, `ev9c`, `ev9d`, `ev9p1` to `ev9p5` (CQ interventions, producer ledgers, settlement) | Largest group (169 files whose names start `ev`). Host-event heavy; rename keywords (section 6) and port as a block. Many use EV-8's command as setup (section 9). |
| **Representation (S04 to S09)** | `s04_labels_datatypes_annotations`, `s05_quantities_and_sequences`, `s06_edge_metadata`, `s07_axioms_as_data`, `s08_equivalence_events`, `s09_ttl_round_trip` | Port the host-side parts. The export-dependent assertions follow the export steps below; the library's export is lossless. |
| **Validation and CQ (S10 to S15)** | `s10_lint_registry`, `s11_full_lint_set`, `s12_dedup_cascade`, `s13_evidence_tier_1`, `s14_orsd_spec_storage`, `s15_cq_runner`, `cq1_*`, `dt5_requirements_cq_node`, `dt8_cq_loop_recovery`, `gc11c_cq_gate_spine_traversal`, `stream_slice5_cq_retrieval` | Builder app; port as is with the renames. |
| **Discovery (S18)** | `s18_rlm_discovery`, `dt2_profile_node`, `dt3_model_node`, `dt6_promotion_seam`, `seeds`, `i_reconcile_observability`, `pf1_delegate_error_recovery`, `pw1_progress_watchdog` | Needs the engine seam (section 5). |
| **Retrieval (S01, S02, S21, graph)** | `s01_per_source_caps`, `s02_uniform_scoping`, `s21_lexical_signal`, `s03_alignment_registry`, `retrieval_batch`, `retrieval_colbert_seam`, `ontology_id_scoping`, `gm1_graph_context`, `blocking_index` | Drop those the library tests already cover (`s02`, `s21`, `retrieval_*`). Keep `s03_alignment_registry`, `gm1_graph_context`, `blocking_index` (host). `s01` needs a decision (section 2). |
| **S19 and S20** (`components/orc-service/test/.../orc_service/`) | `s19_sandbox_tools_test` (639 lines), `s20_orientation_card_test` (578 lines) | Rewrite against library calls. S19's isolation tests (grant is authoritative; deregistration loses access on the next call) must survive. |
| **Source tools** (`orc-service/test`) | `v03_csv_source_tools`, `v04_sql_source_tools`, `v05_excel_source_tools`, `v19_text_source_tools`, `connect2_excel_relations`, `mc1_container_contract`, `mc2_excel_keyed_rows`, `mc3_sql_relations`, `survey_map_*`, `pf2_*`, `pf3_*` | Move with `source_tools*.clj`. |
| **Integration (live)** | `development/ontology-integration/ai/obney/orc/ontology/*` (17 files: `eb4`, `eb5`, `eb7`, `eb8`, `eb9`, `eb10`, `dt1`, `dt4`, `dt9`, `dtscale1`, `gc5`, `gc10`, `gc11c`, `s17`, `v01`, `v06`, `c2a_live_verify`) | Slow, real-LLM. Keep on a separate alias. |
| **Fixtures** | `docs/build-timeline/live-verify/EB12-graph-b-central-evolver-artifact.edn` (701 concepts, 992 relationships, tracked in git), `V09-graph-b-artifact.edn`, `V17-graph-b-full-scale-artifact.edn` | EB12 is E7's fixture, copied to `components/ontology-service/test/e7/eb12-landed-graph.edn` on the separation branch. |
| **Not builder** | `classifier`, `consolidator`, `el*`, `r05*`, `rr*`, `domain_penalty_*`, `reranker*`, `harvest`, `description_events`, `custom_ontology_lifecycle`, `core_test` | ORC learning; stay in ORC. |

### Extending E7 to export

E7 already covers the first, second, fourth and fifth steps below for the library's own export (`e7_builder_landing_test.clj:179-199`, with the library tests named in each step). Only step 3 remains.

1. **Round trip. Covered.** E7 exports the landed graph, imports `:ttl-output` into a fresh ontology with `import-rdf!` (N-Triples) and compares concepts, relationships, classes and policies, then compares the second export with the first (`e7_builder_landing_test.clj:179-199`; library `lossless_export_test.clj:75,150`).
2. **Per-field fidelity on graph B. Covered by library tests.** Attributes (typed values, keywords, nil and nested values: `lossless_export_test.clj:122`), scope, indicators, descriptions, language-tagged labels without a default `@en`, class declarations, predicate policies, and relationship metadata as a statement on an IRI derived from the relationship id (`rich_export_test.clj:49,78,157`; `rich_export_edges_test.clj:41,98,147`). E7's deterministic ids keep those IRIs stable across tenants.
3. **Triple-set equality with the builder's serializer. Not covered; a decision.** The library's vocabulary differs from the builder's serializer, so equality with the builder's old output cannot hold. To compare, export a landed graph through the builder's `serialization.clj` (the S09 gate) and compare canonical triple sets with `ttl_canonicalize.clj` (needs Python rdflib). Whether the builder accepts the library's vocabulary, or maps it, is undecided (section 11).
4. **Relationship statements. Covered.** A relationship with `:metadata` exports one statement with a stable IRI, and a bare edge exports none (`rich_export_edges_test.clj:62,98`).
5. **Header. Covered.** Title (the ontology name), version, licence, creator and prefixes (`rich_export_test.clj:78`).

---

## 11. Risks and open questions

**Library gaps that block parts of the port**

Open gaps (undecided; this dossier does not decide them):

1. **Chain axioms.** None in the library. Keep them as host data. The S20 card and the lints read them.
2. **Attribute union by key.** The library treats `:attributes` as one field. MT-4b's per-key union with conflict flags stays in the host. Cost: the host reads the stored concept before each import.
3. **N-Triples-only RDF import.** The builder's Turtle ingest (S09) stays in the builder and calls `import-contribution!` with `:tbox`, `:abox` and `:rdf-triples`. Blank nodes in Turtle must be handled by the host parser.
4. **No per-signal cap in search** (S01). Workaround: one `search` per signal with `:limit`, then `fuse`. Unconfirmed that this reproduces S01.
5. **Search probe controls.** `search` has no similarity floor (`:min-similarity`) and no precomputed query vector, and it rejects `:embed-query` and `:embedding-model` (`L/interface.clj:1043`). Effect on the builder's check-before-mint probe (`B/core/reconcile_subbehavior.clj:340-420`): each `search` embeds its own query text through the index's Embedder, so a probe of about 2,000 drafts makes 2,000 embed calls, where the builder batches them (a comment at `:335` puts batching at about 4.5 times faster than single items). The builder's hoisted in-memory matrix (`:352-362`) has a library counterpart: the index store keeps the current generation in memory between searches and rereads only its pointer (`L/index_store.clj:194-207`), and the embedding signal scans those entries (`L/core/index_layer.clj:259-263`). The builder's comments record out-of-memory failures in this probe path (`:295`, `:352`); they concern late-interaction scoring and the matrix, not the per-draft embedding. Workarounds within the public API: the host's Embedder (`L/embedder.clj:5`, a host-supplied protocol) embeds all drafts in one batch and answers each search's query from that batch; a similarity floor is a filter on the returned `:signal-scores`. Import `:resolution-policy {:similarity-threshold ... :index ...}` (`L/interface.clj:547-553`) covers the case where the probe exists only to merge. Unmeasured whether these match the builder's probe cost. Undecided whether the library adds controls.
6. **No change feed for host-maintained indexes.** The library offers `graph-event-types` (`L/interface.clj:628`) and no public event schema or since-revision read for host projections. Effect: the builder's blocking index (LSH candidate neighbourhood, `B/core/read_models.clj:3461-3492`, used by reconcile and identity resolution) cannot be maintained incrementally from a public read. Workarounds: rebuild it from windowed `get-concepts` reads (by `:class` or `:uris`), or consume library events on the host's own risk. Hosts also cannot define their own index kinds. Undecided.
7. **Unpaged whole-graph reads.** `get-concepts` and `get-relationships` have no limit or cursor (`L/interface.clj:671,746`). Measured cost is not the problem: the E18 probe (FINDINGS, "E18", `prototypes/E18-read-write-scale-probe.clj`) read every concept of a class, 32,000 items, at 40,000 concepts in 117 ms in memory and 124 ms on SQLite, and point reads and one-hop reads stayed flat. Effect: a whole-graph read at 59,000 concepts returns one vector of that size. The builder's earlier crash at this scale was its own CQ-gate prompt enumerating every concept and relationship, not the read. Workaround if a host wants smaller pieces: partition by `:class`, `:scope` or `:broader-uri`, or read named sets with `:uris`. Undecided whether the library adds paging.
8. **Class versus concept-URI meaning of disjointness and sub-class axioms.** The builder's axioms name concept URIs or labels (`B/core/axiom_tbox_subbehavior.clj:425-439,496`); the library's name declared classes. The library also checks axioms against the data and refuses a change the data breaks, with `:violations` (`L/interface.clj:377-396`); the builder never checked its model-authored axioms. Effect: the host maps concept URIs to entity-type classes and handles refusals. Workaround: surface `:violations` as `:axioms-rejected`, as the builder already surfaces rejections loudly. Undecided whether that mapping is sound for every axiom the builder asserts.
9. **Builder acceptance of the library's export vocabulary.** The library's export is lossless but uses its own vocabulary, so the G1 gate (triple-set equality with the builder's serializer under rdflib canonicalization) cannot hold for old output. Effect: any consumer of the builder's Turtle changes. Workaround: accept the library vocabulary and rebase G1 on the library's round trip, or map it on export. Undecided. Quantities export as a JSON or EDN literal, not QUDT (S05), which is part of the same decision. The builder's `export` stage and SHACL export (ADR-0014) need a plan.
10. **Scale evidence above 40,000 concepts.** E7 covers 701 concepts and 992 relationships. The E18 probe measured reads and writes at 4,000, 20,000 and 40,000 concepts, in memory and on SQLite: reads stay flat, and after lib slice 13a creating a concept costs 0.64 ms in memory and 1.9 ms on SQLite at 40,000 (FINDINGS, "Lib slice 13a"). The durable test `bounded_reads_test.clj:69,87,104` compares 2,000 against 20,000. Nothing measures one prepared batch of 2,000 drafts, or a landing at 59,000 concepts. Open.

Closed since the earlier dossier: symmetric and inverse changes after registration (`update-predicate!`), export fidelity (lossless export, `export-turtle`), and ontology header fields (`update-ontology!`).

**Risks**

- **ORC engine seam.** Without an extra-bindings option on the RLM sandbox (section 5), S18 to S20 cannot run in a separate project. This blocks discovery, the most LLM-heavy part of the builder.
- **Engine API drift.** Seven interface symbols the builder calls are absent from main and the separation branch (section 5): `get-tick-blackboard`, `value-log-resolve-values`, `value-log-resolve-source` and `emit-stream!` exist only in the builder branch's committed interface, and `canonical-content-hash`, `canonical-content-bytes` and `effective-max-ticks` come from the builder's uncommitted work. This is drift between the builder branch and main, not something the separation removed. Signatures of the other symbols were not compared. The engine was refactored (logic.clj) after the builder's last merge.
- **Overlap of engine changes.** The builder's generic engine edits may duplicate or contradict main's (PRs 50 to 60). Diff before porting.
- **Identity-stable classes and removal.** G4 lets the builder declare landed concepts identity-stable (its ADR-0002). That also blocks `delete-concept!`, `rename-concept!` and `merge-concepts!` for them. `:uri-stable?` is the alternative: it forbids rename only and still allows merge and delete (`L/interface.clj:308-356`). Any removal feature (section 12) can use it for keyed classes, or exempt identity-stable classes, or leave some classes unstable. Undecided.
- **Prepared batches and meaning matches.** A concept created earlier in the same batch is not a meaning candidate for a later import in it.
- **Long batches.** The builder lands in windows of 2,000 drafts. Whether one prepared batch at 701 concepts scales to 36,000 to 59,000 (the full O*NET scale in the builder's history) is unconfirmed (gap 10).
- **ColBERT model change.** The library companion uses a different checkpoint than the Python ColBERT the builder tuned against. The CQ gate and retrieval thresholds may move. Re-measure; do not assume parity.
- **Fixed minting-pointer path.** The write-once path for the minting revision is an attribute key (`[:attributes :minting-revision-id]`). Existing builder graphs store it elsewhere (`:minting-revision-id` on drafts and provenance). Choose one path before the first landing.
- **S20 cache test history** (section 5).
- **Run history.** `:ontology/*` events in existing stores keep their names (section 6).
- **Spec.** The builder's Allium spec (4,509 lines) must move and be re-checked against the library's ontology spec, which the separation branch trimmed to 1,580 lines.
- **Correction to earlier notes.** Earlier research notes listed `evolutionary_resolution_regression_test` as a round-trip test. It is not (section 9).

**Open questions for the port project**

1. Where does the builder's Turtle parser live, and does the library want it?
2. Expose the S19 tools as ORC `:mcp-tools`, or add an extra-bindings option to the sandbox?
3. Keep `classify-task` and `classify-behaviors` in the discovery agent's tool set, and depend on ORC's ontology-service for them?
4. One prepared batch per source pass, or per 2,000-draft window?
5. Which ids does the port derive from what? E7 derives concept ids from the canonical URI and relationship ids from the edge triple.
6. Does the builder keep an `:evolution/equivalence-recorded` fact alongside the library's `owl:sameAs`?
7. Which identity-stable policy applies to which classes (section 12)?

---

## 12. Follow-on: imports that remove a source's vanished concepts

**What the builder needs.** When a source changes and an entity it contributed is gone, the graph should drop it. Today nothing does. The builder's ADR-0002 says retraction and supersession "do not exist anywhere in the component" and rejects re-keying for that reason: "Revisit if that capability lands". The library has the building blocks now. The builder's reconcile keeps a per-source view (`concept-locations`, source passes, the source registry), but landed concepts are permanent.

**What the library offers today.**

- `delete-concept!` (`L/interface.clj:150`): removes the concept and its incident links, retires the concept and relationship identifiers, advances each affected ontology once. A later import may recreate the URI with a fresh id (`:on-deleted :recreate`, the default) or skip it (`:on-deleted :skip`).
- `retract-relationship!`, `rename-concept!`, `merge-concepts!`.
- `import-contribution!` never deletes. "Omitted records are not deleted." Supplied parent lists replace prior parents.
- `get-sources` and `get-contributions` (`L/interface.clj:947,928`): per-source version records and the submitted contribution envelopes. A concept created by an import carries `:source-id`. With these a host can compute the set of concepts a source contributed before and does not contribute now.
- `prepare` batches `:delete-concept` with an `:import-contribution`, so the host can import the new version and delete the vanished concepts in one atomic commit.

**What is missing.** A library capability that removes "the concepts this source contributed and no longer does", with these properties:

1. **Ownership.** A concept contributed by two sources must survive when one drops it. The library records `:source-id` on a created concept, not a set of contributors. Today the host must track contributors itself.
2. **Safety.** The removal should list what it would delete, and return the dropped relationships, before it writes.
3. **Identity-stable classes.** `delete-concept!` refuses identity-stable instances. The builder declares landed concepts identity-stable (G4, from its ADR-0002). A removal feature must either exempt them, require an explicit override, leave the class undeclared and enforce the rule in the host, or declare keyed classes `:uri-stable?` instead, which forbids rename only and still allows merge and delete.
4. **Canonical redirects.** Delete retires identifiers and removes mappings to the deleted concept. A source that later restores the entity gets a fresh id.
5. **Evidence and review.** The builder's evidence ledger and review cases mention URIs. The removal must close or annotate them.

**Proposed shape of the follow-on (not decided).** A host-side diff first: compute vanished URIs from `get-contributions`, filter by contributor, and call `prepare` with `:delete-concept` operations plus the new import, under one guard. If three or more hosts need it, promote it to a library option such as `:on-missing :delete` with an ownership model. That decision belongs to the library owners and is not part of the port.
