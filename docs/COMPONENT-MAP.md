# ORC Component Map

Use `projects/orc-service` for workflow execution. The other packages add judges, optimization, ontology, retrieval, or MCP sheet generation. Package identifiers appear under `projects/`. Physical brick names such as `evaluation-service` appear under `components/` and in Polylith test selectors. Consumers continue to require public namespaces such as `ai.obney.orc.evaluation.interface`. [Installation and package coordinates](PACKAGES.md)

## Opt-in layer table

| Layer | Capability | Physical bricks | Model dependencies |
|---|---|---|---|
| 0 | Behavior-tree DSL, workflow execution, restart recovery, event-sourced state and bounded durable-event export | `orc-service` | Engine includes the SIO-backed `llm` adapter. No DJL. |
| 0a | Store canonical execution values outside events | `file-store` plus `file-store-local` or `file-store-s3` | None. The umbrella includes both backends. |
| 1 | LLM judges for grounding, reasoning, completeness and instruction-following | `evaluation-service` | Judges run with the engine and a configured model provider. Explicitly attached judges also work when ontology is absent. |
| 2 | Forward traces to Langfuse | `langfuse` | None. The engine owns bounded queuing, retries, acknowledgements and shutdown. The adapter uses clj-http and data.json. |
| 3 | GEPA Pareto-frontier instruction optimization | `gepa-service`, `evaluation-service` | Uses the LLM adapter and judges. No DJL. |
| 4 | Dense embeddings for the library's vector indexes and the classifier's `:embedding` penalty backend | `ontology-service` with the library's `embed-djl` companion | DJL PyTorch and Hugging Face tokenizers. |
| 5 | ColBERT late-interaction retrieval and reranking | The ontology library's `colbert` companion, added by the host. No ORC brick. | DJL OnnxRuntime and Hugging Face tokenizers run the `answerai-colbert-small-v1` checkpoint on the JVM. [ColBERT integration](COLBERT-INTEGRATION.md) |
| 6 | Graph contributions and revision snapshots | `ontology-service` uses the standalone `ai.obney/ontology` library | The graph library validates, persists and exports contributions without DJL. ORC holds no extraction workflows. |
| 7 | Self-improving loop, including execution classification, pattern evolution and behavior minting | `orc-service`, `evaluation-service` and `ontology-service`, with the library's `colbert` companion for the late-interaction signal | The ontology library's embedding and ColBERT signals supply the model-backed retrieval. [Self-improving loop](SELF-IMPROVING-LOOP.md) |
| 8 | Generate behavior trees from MCP tool schemas | `mcp-sheet-builder` | Uses the engine and LLM adapter. No DJL. |

## Pull in only what you need

| Package root | Included capabilities |
|---|---|
| `projects/orc-service` | Engine, LLM adapter, Langfuse adapter, the file-store protocol and integration registry |
| `projects/orc-evaluation` | Engine and judges |
| `projects/orc-gepa` | Engine, judges and GEPA optimization |
| `projects/orc-ontology` | Engine, the standalone graph library with its `embed-djl` companion, the learning ontology and the self-improving write side. The host adds the library's `colbert` companion for the late-interaction signal. |
| `projects/orc-mcp-sheet-builder` | Engine and MCP sheet generation |
| `projects/orc` | All of the standalone packages above, including local and S3 file-store backends |

For example, to add judges to an application, pin the evaluation package in its `deps.edn`.

```clojure
obneyai/orc-evaluation {:git/url "https://github.com/ObneyAI/orc.git"
                        :git/sha "<sha>"
                        :deps/root "projects/orc-evaluation"}
```

## Component dependency graph

The table lists the direct, runtime ORC dependencies of the package bricks. The package manifests also supply Grain. Test aliases can bring in additional bricks for integration tests. [Package manifests](../projects)

| Brick | Direct ORC dependencies |
|---|---|
| `integrations`, `llm`, `langfuse`, `file-store` | None. The LLM and Langfuse adapters declare their external libraries in their own manifests. |
| `file-store-local`, `file-store-s3` | `file-store`. The S3 adapter also declares the Cognitect AWS API, endpoints and S3 libraries. |
| `orc-service` | `file-store`, `integrations`, `langfuse`, `llm` |
| `evaluation-service` | `integrations`, `llm`, `orc-service` |
| `gepa-service` | `evaluation-service`, `integrations`, `llm`, `orc-service` |
| `ontology-service` | `integrations`, `orc-service`. The brick also depends on the external graph library `ai.obney/ontology` and its `embed-djl` companion. [Dependency declaration](../components/ontology-service/deps.edn) |
| `mcp-sheet-builder` | `llm`, `orc-service` |

### Optional integrations

The integration registry loads a known provider interface on first use if it is on the classpath. That interface publishes named Vars. For example, the engine can obtain ontology classification and description operations, while ontology reaches graphs, search and indexes through the library's public API. The registry also lets providers bind historical qualified function names to implementations so persisted sheets can replay across internal code moves. [Integration registry](../components/integrations/src/ai/obney/orc/integrations/interface.clj)

Evaluation owns the learning-judges switch. It gates its default judges and is the tenant's learning setting that Living Descriptions read through ORC's evaluation capability (off when evaluation is not loaded): the `:evaluation/learning-judges-enabled` read model, set by `:evaluation/set-learning-judges-enabled` (the legacy `:ontology/set-living-description-enabled` command is still accepted, and legacy `:ontology/living-description-enabled-set` events still replay). Evaluation reads no ontology read model, so applications using only explicitly attached judges can install the standalone evaluation package. [Evaluation processors](../components/evaluation-service/src/ai/obney/orc/evaluation/core/todo_processors.clj)

Both retrieval encoders run on the JVM. The `embed-djl` companion uses DJL PyTorch for dense embeddings. The `colbert` companion uses DJL OnnxRuntime for token-level MaxSim scoring. The first use of ColBERT resolves the model from its local cache or downloads it. Set `-Dcolbert.model.path` in `orc-dev` to use a pre-provisioned checkpoint. [ColBERT integration](COLBERT-INTEGRATION.md)

## Implementation notes

### Ontology scope in search

The library's `search` runs within one ontology: its positional `ontology-id`. Indexes are isolated by store, tenant, ontology and model, so one graph's hits never mix with another's. [ONTOLOGY.md](ONTOLOGY.md)

### Judge rubrics are data

Each judge grades against a rubric value that defines the criterion, reviewer stance, score bands and feedback requirement. Built-in judges supply defaults. Set `:rubric` when declaring a judge, or use `:sheet/revise-judge` to create a new judge revision. [Evaluation component](EVALUATION-COMPONENT.md)

### Tree fingerprints group structural variants

Fingerprinting replaces instruction strings and function bodies with stable placeholders before hashing the tree. Instruction variants with the same structure therefore share a rolling-metrics bucket. The ontology `:tree-class` axis carries instruction-aware classifications. [Fingerprint implementation](../components/orc-service/src/ai/obney/orc/orc_service/core/logic.clj)

## Further reading

- [Getting started](GETTING-STARTED.md) covers installation and a first workflow.
- [Judge architecture](JUDGE-ARCHITECTURE.md) describes judge types, custom judges and composite scoring.
- [ORC principles](ORC-PRINCIPLES.md) describes event sourcing and workflow composition.
