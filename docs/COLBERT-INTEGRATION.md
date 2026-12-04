# ColBERT Integration

> **Reference Document** - The late-interaction (ColBERT) signal in ORC's ontology use.
>
> Decision record: [ADR 0002 — Pure-JVM ColBERT signal](adr/0002-pure-jvm-colbert-signal.md). Related: [COMPONENT-MAP.md](COMPONENT-MAP.md), [ONTOLOGY.md](ONTOLOGY.md), and the companion's own README (`companions/colbert/README.md` in the ontology library checkout).

## Where ColBERT lives

ColBERT is an optional companion of the ontology library (`ai.obney/ontology`). ORC has no ColBERT code of its own. The companion provides:

- **A late-interaction index model.** It implements the library's `LateInteractionModel` protocol. An index built on it holds each concept's text as token rows.
- **A MaxSim reranker.** It scores each candidate's text against the query and ranks by that score.
- **Text scoring.** `score-texts` returns `{:scores [...] :truncation report}`: the MaxSim of a query against each text in a list, aligned with the list, and the query's truncation report.

**MaxSim** is the late-interaction score: each query token takes its best-matching candidate token, and those best matches are summed. The library scores exactly, over every passage of an indexed concept. There is no approximate index structure.

The companion runs on the JVM. DJL OnnxRuntime executes the encoder checkpoint `answerdotai/answerai-colbert-small-v1`, and DJL HuggingFace tokenizers tokenize. There is no Python environment and no subprocess.

## What uses it in ORC

ORC reaches ColBERT in two places. Both receive the model from the host's context.

| Use | Context key | What it is |
|---|---|---|
| Description search and nearest families | `:ontology/indexes`, under `description-index-id` and `family-index-id` | Two library indexes over the learning ontology |
| The classifier's domain penalty | `:domain-penalty-model` | A late-interaction model that scores avoid-when guards in memory |

The learning ontology holds the text. See [ONTOLOGY.md](ONTOLOGY.md) for the targets, claims and Living Descriptions the indexes cover.

### The description and family indexes

A host defines both indexes on its model. ORC supplies the definitions:

- `description-index-definition` covers the `:summary` of the Living Description of every learning target.
- `family-index-definition` covers the birth description and the learned summary of every domain family.

`description-model-settings` gives the model's settings for these indexes: 464 query rows and 256-token passages.

```clojure
(require '[ai.obney.ontology.colbert :as colbert]
         '[ai.obney.ontology.index-store :as index-store]
         '[ai.obney.orc.ontology.interface :as ontology])

(with-open [encoder (colbert/encoder)]
  (let [model (colbert/model encoder ontology/description-model-settings)
        ctx   {:event-store event-store
               :tenant-id tenant-id
               :ontology/store-id store-id
               :ontology/index-store (index-store/directory-index-store root)
               :ontology/indexes
               {ontology/description-index-id (ontology/description-index-definition model)
                ontology/family-index-id      (ontology/family-index-definition model)}}]
    (ontology/search-descriptions ctx {:query "extract invoice totals" :k 5})))
```

Without `description-index-id` in `:ontology/indexes`, a description search finds nothing. Without `family-index-id`, the nearest-family ranking uses the graph signal alone.

`orc-dev` builds this context for you. Its `ontology-host-context` takes the companion's encoder, a store id and an index store. It returns the store id, the index store, both index definitions, the `:domain-penalty-model` and a query-length check. The benchmark runner uses the same function.

### The domain penalty

The classifier's contrastive domain penalty scores each candidate's `:avoid-when` guards and positive signals against the task. Its default scorer is `:colbert`. That scorer reads the context's `:domain-penalty-model`.

```clojure
(colbert/model encoder ontology/domain-penalty-model-settings)
;; 464 query rows, documents kept whole
```

The model scores in memory, with no index. One batched rerank scores the distinct guard set across all candidates. The penalty normalizes batch-relative by default: each score is divided by the maximum raw score in its own rerank call.

Two rules apply when the context has no `:domain-penalty-model`:

- With the default configuration, the penalty uses the `:embedding` backend and logs the substitution.
- With `:scorer :colbert` named in `:domain-penalty-config`, the penalty throws a `:colbert-unavailable` error.

The `:embedding` backend embeds with the context's `:domain-penalty-embedder`. Without one, it uses the library's `embed-djl` companion.

## How an index stays fresh

Indexes are derived data. The event store and the graph are the source of truth, so a deleted index is always rebuildable.

- **Catch-up on read.** A search catches the index up to the graph before it reads (`:freshness :latest`, the default). The catch-up applies the graph changes since the index's checkpoint, including deletions and renames. It encodes only texts the index does not already hold.
- **Catch-up on write.** The library's `index-processor` can run the same checkpointed catch-up as graph events arrive. It is an optimization. ORC does not need it for correctness.
- **A new model builds a new index.** An index is isolated by store, tenant, ontology, definition and model id. A change of checkpoint or passage settings builds a fresh index from the concepts' text.
- **Where it lives.** The host's `:ontology/index-store` holds the snapshots. `orc-dev` gives each start a new store id and a directory of its own, and removes that directory when it stops. Configure `:ontology-store-id` and an index root (`ontology.index.root` or `:ontology-index-root`) only for a durable store.

`index-status` reports how far an index has absorbed the graph, without catching it up.

## Signal failure

A failed retrieval signal fails the search. A caller that accepts a **Partial search** passes `:on-signal-failure :partial` and receives the fused results together with each signal's status. A failure of the ColBERT model is a failure of the signal. The library never substitutes another signal silently.

## Model files and the cache

The encoder resolves the checkpoint in this order:

1. A `:model-dir` holding the seven checkpoint files. Nothing is downloaded.
2. The cache directory. A complete cache downloads nothing.
3. A download of each missing file from HuggingFace into the cache, verified by its pinned size.

`orc-dev` passes `:model-dir` from `-Dcolbert.model.path` when set. Otherwise it uses the cache `~/.cache/orc/colbert/answerai-colbert-small-v1/`. The `-Dcolbert.query.max-tokens` property overrides the query rows of both the description model and the domain-penalty model.

The checkpoint downloads about 133 MB on first use. After that, everything runs offline.

## Packaging

Add the companion to your classpath beside the ontology library. In this repository the dev alias lists `ai.obney/ontology-colbert`, and `components/ontology-service` lists it only in its `:test` alias. See [PACKAGES.md](PACKAGES.md).

## Operational notes

- **Score scale.** A model's MaxSim ceiling is its query rows, because each query row contributes at most one unit-vector dot product. Rank fusion is scale-free. Consumers that compare score contrast use batch-relative normalization.
- **Query truncation.** A query longer than the model's rows is cut. `query-truncation` reports how many tokens were discarded. ORC's `:description-query-truncation` context key exposes this check for the description model.
- **Warm and cold.** The first use in a JVM loads the model. After that, searches over description-sized corpora take milliseconds.
- **Closing.** The encoder is `AutoCloseable`. Close it when the context stops.
- **Fine-tuning.** The companion runs inference only.

## Related Documentation

- [ADR 0002 — Pure-JVM ColBERT signal](adr/0002-pure-jvm-colbert-signal.md) - why the signal runs on the JVM
- [ONTOLOGY.md](ONTOLOGY.md) - the learning ontology the indexes cover
- [PACKAGES.md](PACKAGES.md) - how the ontology package and companions combine
- [COMPONENT-MAP.md](COMPONENT-MAP.md) - the component layers
- `CONTEXT.md` - the ubiquitous language used here (ColBERT signal, MaxSim, Partial search)
