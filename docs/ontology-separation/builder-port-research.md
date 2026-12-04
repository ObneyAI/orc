# Builder port research: landing and reconcile (source notes for BUILDER-PORT.md)

Read-only research of the canonical evolutionary builder on branch `feature/ontology-architecture` (checkout `~/Desktop/Code/orc`), against the separated library's public API. Paths: `C/` = `components/ontology/` on that branch; `L/` = the library's `src/ai/obney/ontology/`. Line numbers are as of that working tree and drift.

## Two builders on the branch
- **(A) The legacy "Evolutionary Ontology Builder":** `C/src/.../core/evolutionary_builder.clj`, `interface/evolutionary.clj`.
  - Deprecated by its ADR-0009.
  - Flow: register sources (SHA-256) → extract with ORC sheets → entity resolver → graph evolver → TTL snapshot.
  - It emits `:evolutionary/*` events with the graph events in one command result.
  - The library's `import-contribution!` and graph evolver descend from it.
- **(B) The canonical builder:** the deterministic skeleton plus LLM-discovery subbehaviors (ADR-0003, ADR-0009). Everything below is about (B).

## Pipeline (B)
- **Entry:** `run-evolution!` (`C/src/.../interface.clj`). It runs the published canonical evolution workflow.
- **Stages:** `[:survey :requirements :vocabulary :model :extraction :reconcile :axiom-tbox :validation :cq-evaluation :fragmentation-check :export]`.
- **Graph-building code:** `run-central-evolver!` (`core/central_evolver.clj`) calls `run-evolver-pipeline!`. Per source:
  1. survey
  2. CQs and ORSD
  3. shared vocabulary (GC-6)
  4. graph-context snapshot
  5. container selection
  6. Model → Extract. Canonical URIs are minted by `canonicalize-drafts` (`extract_subbehavior.clj`), and cross-container edges are added.
  7. The Model-spec revision is recorded as `:ontology/model-spec-recorded` (the `:event/id` is the revision).
  8. Provenance `{:kind :source-extracted :source-reference "<type>:<path>"}` and `:minting-revision-id` are stamped on drafts.
  9. Reconcile
  10. axioms (`emit-axioms!`)
  11. embed and index (`delegate-embed!`, the EIS)
- **After all sources:**
  - global passes: the family/detail hierarchy, the linking-key spine, value-based recovery
  - the skeleton's `build!` (dedup, which emits `:equivalence-recorded`; validate; embed; index; exit criterion)
  - the CQ objective loop

**Reconcile (`resolve-then-commit!`, `reconcile_subbehavior.clj`)**
- In-batch `skos:broader` is folded into the drafts, and drafts are sorted by URI.
- Drafts are processed in windows of 2000. Per window:
  1. In-memory identity resolution (`idres/resolve-batch`: `:merge-into`, `:mint-new` or `:requires-review`, with LLM budget 0).
  2. The folded concepts land.
  3. An equivalence is recorded for each merge, in a separate alignment ontology (default kind `:equivalent-class`).
  4. A `:ontology/reconcile-window-committed` watermark is written.
- At the end every relationship lands, then the referential-integrity pass (V18) runs.

**Landing (`compile-discovery-source!`, `rlm_discovery.clj`)**
- Drafts are normalized, and malformed ones quarantined. More than half malformed out of 50 or more fails the source.
- Drafts are occurrence-merged, within the batch and against the graph (MT-4b).
- It emits `create-concept`, or `update-concept` for an existing URI.
- Implied endpoints are auto-minted.
- `create-relationship` is emitted, skipping existing triples.
- The S07 axiom commands follow.
- **A second path, EV-8:** `reconcile-attributed-concept-drafts!` is only tested and has no production caller. It commits the graph change and the host facts in one append under a CAS tagged `[:evolution-run run-id]`.

## Shapes at landing
- **Concept draft keys:**
  - `:uri`, `:label`, `:description`
  - `:entity-type` (as the model wrote it); `:type` and `:kind` (`"entity"` or `"observation"`)
  - `:attributes` (string keys, keywordized at landing)
  - `:evidence [{:source :quote}]`, folded into `:description`
  - `:scope`, `:broader` (a set), `:indicators`
  - transient `:grain/*` keys
  - `:provenance {:kind :source-reference ...}`, `:minting-revision-id`
  - Unknown scopes are coerced to `:custom`.
- **Canonical URI (GC-1):** `<normalize-name(entity-type)>/<value-1>[/<value-2>...]`, from the type's `:uri-keying-fields` values. `normalize-name` lowercases and strips everything that is not `[a-z0-9]`; values are trimmed, lowercased, and a trailing `.0` is dropped. Examples: `educationalinstitution/107992`, `programtooccupationmapping/01.0304/25-1041`, the code node `cipcode/01.1099`.
- **Determinism:**
  - The concept URI is deterministic, given the same Model-spec keying.
  - The concept id is random on the compile path, and `uuid3` of the draft id on EV-8.
  - The relationship id is random.
  - The ontology id is chosen by the caller.
- **Relationship draft:** `:source-uri`, `:target-uri`, `:predicate` (a string), optional `:confidence-class` (default `:extracted`), `:evidence`, `:properties`. There is no relationship id and no validity window.
  - Predicate sources: the Model-spec `:edges`, `related-via-<via>`, `skos:narrower`, `identified-by`, `skos:broader`.
  - In EB12: `identified-by` (592), `maps_from_field` (200), `maps_to_occupation` (200).
- **Schema the model writes:** the Model-spec `{:entity-types [{:type :kind :uri-keying-fields [...] :grain-strategy}] :edges [{:source-type :target-type :predicate}] :scope-filter :linking-keys :embed-fields}`, persisted append-only per (ontology, source).
  - Candidate axioms map to S07: disjointness, functional, transitive, symmetric, inverse-of, sub-property, sub-class, chain.
  - Domain, range and closure are reported unsupported.
  - Nothing declares a class or predicate explicitly.
- **Host events.** All are `:ontology/*` names today, and they collide with the library's namespace:
  - run-started, source-pass-created, execution-linked
  - stage-completed, stage-failed
  - container-selection-recorded, container-extraction-attempt-recorded
  - attributed-relationship-draft-recorded, model-spec-recorded
  - source-refused, fragmentation-finding-recorded, evolution-run-terminal
  - concept-draft-recorded, draft-quarantined, review-case-opened
  - accepted-draft-contribution-recorded
  - source-pass-reconciled, source-pass-systemic-malformation-failed
  - equivalence-recorded, reconcile-window-committed
  - EV-8 also builds `:ontology/concept-created` itself, skipping the duplicate-URI guard.

## How landing calls the ontology layer today
- **Write commands, all ORC-internal:** `create-concept`, `update-concept`, `create-relationship`, the `assert-*` axioms, `record-equivalence`, `register-alignment-section`, `reconcile-window-committed`, `record-model-spec`, `record-concept-evidence`. Each is its own `process-command` on the compile path: not atomic, though resumable through the window watermarks.
- **Re-landing (MT-4b):** `union-drafts-with-existing` keeps the existing concept's label, description, scope, broader and indicators. It unions `:attributes` by key; on a conflict it keeps the defining value, sets `:requires-review? true` and records `:attribute-conflicts`. It emits `update-concept` with the changed fields only.
- **Idempotency:**
  - window watermark key: SHA-256 of the ontology id and the sorted URIs
  - an equivalence pair already in the projection is not emitted again
  - existing relationship triples are skipped
  - command ids are random, so command idempotency never applies
- **Cross-source:**
  - Canonical URIs make one entity land on one URI.
  - Near-matches record equivalences and never merge.
  - There is no retract or supersession (ADR-0002).
- **Keying gate (IK-3a) and landed-keying immutability (IK-4):** checks on the Model-spec before Extract. The minting-revision pointer is immutable.

## Export
- (B) exports only SHACL shapes. `:export` is a declared stage that makes no call.
- ORC's general serializer (`serialization.clj`) writes:
  - prefixes
  - `skos:prefLabel` with no `@en`; language-tagged `rdfs:label` and `rdfs:comment`
  - `skos:definition`, `scopeNote`, broader/narrower/related, typed edges
  - `seeAlso`, `isDefinedBy`
  - attributes as plain, xsd-typed or QUDT values
  - the ontology header: title, version, licence, creator
  - axioms, equivalences
  - relationship metadata as a reified `rdf:Statement` on a blank node
- ADR-0015 wants a stable statement IRI derived from the relationship id, with a full round trip.
- Round-trip tests: `s09_ttl_round_trip_test`, `s06_edge_metadata_test`, `s04_labels_datatypes_annotations_test`. (`evolutionary_resolution_regression_test` tests the legacy builder's resolver and graph evolver, not a TTL round trip.)

## Landing and reconcile tests on the branch
- `resolve_then_commit_test`: window-size invariance, crash resume, a resolver failure lands nothing, K1, K3.
- `reconcile_subbehavior_test`
- `mt4_occurrence_merge_test`
- `gc1_canonical_uri_test`
- `ms4_relationship_idempotency_test`
- `dt7_cross_source_reconcile_test`
- `v18_referential_integrity_test`
- `malformed_draft_accounting_test`
- `w2c_qualifier_attributes_test`
- `gc11b_linking_key_spine_test`, `uri_s1_entity_key_spine_test`
- `ev1_minting_revision_*`, `ik4_landed_keying_*`, `ev8_*`, `w5_s2_delta_reconcile_test`

Real landed data: `docs/build-timeline/live-verify/EB12-graph-b-central-evolver-artifact.edn` (701 concepts, 992 relationships), plus the older V09 and V17 artifacts.

## Builder need → library public API

| Builder need | Status | Library API, or what is missing |
|---|---|---|
| Caller-chosen ontology id | SUPPORTED | `create-ontology! :ontology-id`. String ids normalize to a name UUID. |
| Deterministic concept ids | SUPPORTED | `:concept-id` on create and import entries. An entry that resolves to an existing concept under another id conflicts. |
| Draft fields | PARTIAL | Concept entries are closed. `:kind`, `:type`, `:minting-revision-id` and `:evidence` go into `:attributes`, `:provenance` or `:entity-type`. `:broader` is a vector. |
| Relative canonical URIs | SUPPORTED | Any nonblank string. Export resolves it against the base URI. |
| Relationship ids and metadata | SUPPORTED | `:relationship-id` and `:metadata` (one map), `update-relationship!`, `retract-relationship!`. ORC's named edge fields are packed into `:metadata`. |
| Open-ended predicates | PARTIAL | Every predicate must be registered. A batch can register them inline with the data (`grain/prepare`). |
| Classes from entity types | SUPPORTED | `declare-class!`. A concept's class is its `:entity-type`. |
| Axioms | PARTIAL | Sub-class becomes `:super-classes`; disjointness, `:disjoint-with` (class names, not instance URIs); sub-property, `:refines`; functional, `:functional?`; transitive, `:transitive?`. `:symmetric?` and `:inverse` can be set only at registration, but S07 asserts them after edges land. Chain axioms are missing (deferred in the PRD). |
| Schema and data in one batch | SUPPORTED | `grain/prepare` |
| Host events atomic with graph writes | SUPPORTED | `grain/prepare` plus `merge-guards`. The builder's `:ontology/*` host event names must move to the builder's own namespace. |
| Re-landing keeps stored values | SUPPORTED | `import-contribution! :on-existing :keep` |
| Attribute union by key, with per-key conflicts (MT-4b) | PARTIAL | The library treats `:attributes` as one field. The host computes the union and writes it, and per-key conflicts stay host data. |
| Conflict report and fail mode | SUPPORTED | `:on-existing :fail`, and `:conflicts` on every import result |
| Retry idempotency | SUPPORTED | `:contribution-id` |
| Source identity | PARTIAL | `{:source-id UUID :content-hash}`. The host derives a UUID from `"<type>:<path>"`. |
| Occurrence-level accepted contributions | PARTIAL | One contribution per import; occurrence facts stay host events. |
| Identity resolution (LSH, cascade, keying and cross-kind guards) | PARTIAL | The library resolves by label and by meaning through a vector index. ORC's resolver stays in the host, which passes canonical URIs. |
| Equivalences without merging | SUPPORTED | `owl:sameAs`, symmetric and transitive, never merges, with tier and evidence in `:metadata`. Equivalent classes and properties exist. There is no alignment-section concept. |
| Implied endpoints (V18) | PARTIAL | Endpoints must exist. The host includes implied concepts in the batch. |
| Immutable minting revision | SUPPORTED | `declare-class! :write-once` |
| Landed-keying immutability | PARTIAL | `:identity-stable?` and write-once keying attributes. The Model-spec gate stays in the host. |
| Turtle export fidelity | PARTIAL, slice 14 | Not exported: attributes, scope, indicators, annotations, multi-language labels, the header, relationship metadata and statement IRIs, classes and policies. `@en` is hard-coded. |
| RDF import for the round trip | PARTIAL, slice 14 | N-Triples only; blank nodes are rejected. |

E7 (`components/ontology-service/test/ai/obney/orc/ontology/e7_builder_landing_test.clj`) proves the SUPPORTED rows on the EB12 graph.
