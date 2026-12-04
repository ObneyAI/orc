# Indexes and embedders

The `:embedding` and `:late-interaction` signals of `search` read a derived index. A concept holds no vector. A host defines an index in the context, and the index computes vectors from the concepts' text.

## The host context keys

| Key | Meaning |
| --- | --- |
| `:ontology/store-id` | A stable identifier of the event store, the same in every process that shares it |
| `:ontology/index-store` | An `ai.obney.ontology.index-store/IndexStore`, for example `(directory-index-store root)` |
| `:ontology/indexes` | `{index-id definition}` |

A code node reads these from its own context, because the host put them in the execution context. In orc-dev, `ontology-host-context` in `bases/orc-dev/src/ai/obney/orc/orc_dev/core.clj` builds the keys. A host that wants indexed signals in a code node adds its own index definitions to the same map.

## Vector index

```clojure
{:ontology/store-id "my-store"
 :ontology/index-store (index-store/directory-index-store "target/indexes")
 :ontology/indexes {:meaning {:kind :vector
                              :fields [:label :description]
                              :embedder my-embedder}}}
```

`:fields` names the concept fields whose text the index holds. A field may be a path such as `[:attributes :notes :summary]`. `:classes` limits the index to concepts of those classes.

An `Embedder` implements `ai.obney.ontology.embedder/Embedder`:

- `(model-id [this])` returns a string. Two embedders with one model id produce comparable vectors, because the id is part of the index key.
- `(embed-texts [this texts])` returns one vector of numbers per text, in order. It may throw.

## Late-interaction index

```clojure
{:kind :late-interaction :fields [:label :description] :model my-model}
```

The model implements `ai.obney.ontology.late-interaction/LateInteractionModel`. The `colbert` companion provides one. The signal ranks concepts by exact MaxSim over the stored token rows.

## Catch-up

A search with `:freshness :latest` (the default) catches each index it reads up to the graph first, so a concept written before the search is found. `:freshness :available` reads the index as it stands.

- `catch-up-index!` applies the graph changes since the index's checkpoint and embeds only the texts it does not hold. It is idempotent.
- `index-status` returns `{:checkpoint :indexed :model}` without catching up.
- `index-processor` returns a Grain todo-processor handler that keeps indexes caught up as the graph changes.

An index is isolated by store, tenant, ontology, definition and model id. A different model builds a separate index.

## The companions

| Companion | Namespace | Provides |
| --- | --- | --- |
| `embed-djl` | `ai.obney.ontology.embed-djl` | `embedder`, a sentence-transformer `Embedder` (MiniLM by default) |
| `colbert` | `ai.obney.ontology.colbert` | `encoder`, `model` and `reranker` |

Each loads its model on first use and releases it on close. Use `with-open`.

```clojure
(with-open [e (embed-djl/embedder)]
  (ontology/search (assoc-in ctx [:ontology/indexes :meaning :embedder] e)
                   graph-id {:query-text "a green living thing" :signals #{:embedding}}))
```

ORC's `components/ontology-service` depends on `embed-djl`. The `colbert` companion is a host dependency.

## Loud failure and partial search

A signal that cannot be served fails the search with an anomaly that names the signal. Two cases:

- The context holds no index for the signal. The message reads "Signal embedding cannot be served: it needs :query-text and a vector index".
- The signal's model throws. The anomaly is a fault that names the signal and the cause.

A code node that checks for the anomaly and throws fails with that message. This is the recommended default.

With `:on-signal-failure :partial`, a search returns `{:results [...] :signals {signal {:status :ok|:failed :message ...}}}`. The results fuse the signals that succeeded. Write each status into the node's output so the model and the trace see which signals ran. A signal the context cannot serve still returns an anomaly, because naming a signal that cannot be served is a request error. A model outage is a signal failure, and `:partial` carries it.

## Choosing among indexes

With several vector indexes, pass `:index`. With several late-interaction indexes, pass `:late-interaction-index`. With one of a kind, the search finds it.
