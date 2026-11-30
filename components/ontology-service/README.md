# Ontology Component

ORC's use of the ontology library (`ai.obney/ontology`). The component holds ORC's **learning system**, which runs on the library's public API:

- one **learning ontology** per tenant, with description targets, **description claims** and the **Living Description**
- classification into tree classes and domain families
- consolidation and harvest
- description search over a library index
- the static failure, success and problem ontologies

The library owns graphs, search and indexes. ORC reaches it only through `ai.obney.ontology.interface`.

## Quick Links

- [Full guide](../../docs/ONTOLOGY.md): the library, the host context, the learning ontology
- [Living Descriptions](../../docs/LIVING-DESCRIPTIONS.md): how descriptions evolve
- [Self-Improving Loop](../../docs/SELF-IMPROVING-LOOP.md): the end-to-end improvement cycle
- [ColBERT integration](../../docs/COLBERT-INTEGRATION.md): the late-interaction indexes

## Public API

`src/ai/obney/orc/ontology/interface.clj` is the public interface. The groups below are the ones callers use.

### Static concepts

```clojure
(require '[ai.obney.orc.ontology.interface :as ontology])

(ontology/get-static-concepts {:scope :failure})
(ontology/get-static-concept-by-uri "failure:Hallucination")
(ontology/get-failure-concept-for-dimension "Grounding")
;; => "failure:Grounding"
```

`:scope` is `:failure`, `:success` or `:problem`. `classify-evaluation` and `classify-trace-evaluations` map evaluation results to failure URIs. `export-turtle`, `concepts->turtle` and `validate-turtle` serialize concepts as SKOS Turtle.

### Custom concept graphs

```clojure
(def ontology-id
  (:ontology-id
   (ontology/create-ontology! ctx {:name "Application concepts" :scope :custom})))

(def concept
  (ontology/create-concept!
   ctx ontology-id
   {:uri "urn:app:concept"
    :label "Application concept"
    :description "A durable application-owned concept"
    :scope :custom
    :provenance {:kind :human-authored}}))

(ontology/update-concept!
 ctx ontology-id (:concept-id concept)
 {:description "An updated description with the same identity"})

(ontology/get-ontology ctx ontology-id)
(ontology/get-concept-by-uri ctx ontology-id "urn:app:concept")
```

These re-export the library's functions. The interface also provides `list-ontologies`, `ontology-exists?`, `create-relationship!`, `get-concepts`, `get-narrower-concepts`, `get-broader-concepts` and `concept-statistics`. To search a graph, call the library's `ai.obney.ontology.interface/search`. See [ONTOLOGY.md](../../docs/ONTOLOGY.md#searching-a-graph-from-a-code-node).

### The learning ontology

```clojure
(ontology/learning-ontology! ctx)           ; => {:ontology-id uuid}
(ontology/get-description ctx :node-type :llm)
(ontology/get-description-history ctx :node-type :llm)
(ontology/get-claims ctx :node-type :llm)
(ontology/get-enforcing-claims ctx :node-type :llm)
(ontology/get-retired-claims ctx :node-type :llm)
(ontology/cut-over! ctx)                    ; => {:batches n}
```

`learning-target-uri`, `learning-target-class`, `claim-property` and the class and property vars name the learning ontology's schema. `learning-writes` and `merge-guards` let a host commit several learning decisions in one append. `learning-replay!` writes an ordered learning event log into the learning ontology.

### Description search and classification

```clojure
(ontology/search-descriptions ctx {:query "extract entities from a long contract"
                                   :granularity #{:tree-fingerprint :tree-class}
                                   :k 5})
```

`classify-task` and `classify-behaviors` classify a task against the learning ontology. `existing-domain-families` lists a tenant's domain families. `seed-baseline-corpus!` writes the baseline description seeds.

### Consolidation

`get-consolidation-threshold`, `get-consolidation-delta`, `get-consolidation-budget`, `get-evidence-token-budget`, `get-consolidation-outcome`, `get-unanswered-consolidation-requests`, `get-reflection-evidence-exclusions`, `get-claim-delta-refusals` and `get-excluded-evidence` read the consolidation loop's settings and records.

### Index definitions

`description-index-id` with `description-index-definition`, and `family-index-id` with `family-index-definition`, are the two late-interaction indexes a host defines under `:ontology/indexes`. `description-model-settings` and `domain-penalty-model-settings` are the settings of the ColBERT models behind them.

## Event and command names

ORC's events and commands use `:living-description/*`, `:classification/*`, `:harvest/*` and `:evaluation/*`. History under the legacy `:ontology/*` names stays readable. `name-aliases` returns the table.

## Component Structure

```
ontology-service/
├── src/ai/obney/orc/ontology/
│   ├── interface.clj            # Public API
│   ├── interface/schemas.clj    # Malli schemas (events, commands, queries)
│   └── core/
│       ├── commands.clj         # Command handlers
│       ├── queries.clj          # Query handlers, description search, classification
│       ├── read_models.clj      # Event projections
│       ├── learning_ontology.clj # The learning ontology's schema
│       ├── logic.clj            # Pure logic: classification, consolidation, domain penalty
│       └── todo_processors.clj  # Consolidation, enrichment, harvest, index catch-up
└── test/                        # Tests
```

## Tests

```bash
clojure -M:poly test brick:ontology-service
```
