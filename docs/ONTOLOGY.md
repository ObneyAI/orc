# Ontology

> **New here?** Read the story below, then run [Phase 5 of GETTING-STARTED.md](GETTING-STARTED.md#phase-5--ontology-as-memory) for an executable walkthrough.

ORC uses an ontology in two ways:

- **As memory for your trees.** A code node reads concepts from a graph you built.
- **As the store of what ORC learns.** One *learning ontology* per tenant holds every description target and every description claim.

Both ride on the **ontology library** (`ai.obney/ontology`). ORC reaches the library only through its public namespace, `ai.obney.ontology.interface`. The ORC component `components/ontology-service` (namespace `ai.obney.orc.ontology.interface`) adds the learning system on top.

## Contents

- [What the library provides](#what-the-library-provides)
- [How ORC reaches it: the host context](#how-orc-reaches-it-the-host-context)
- [Searching a graph from a code node](#searching-a-graph-from-a-code-node)
- [The learning ontology](#the-learning-ontology)
- [Classification and domain families](#classification-and-domain-families)
- [Consolidation and harvest](#consolidation-and-harvest)
- [Description search](#description-search)
- [Cutover](#cutover)
- [Event and command names](#event-and-command-names)
- [The static ontology](#the-static-ontology)
- [Known issues](#known-issues)

## What the library provides

The library is a tenant-scoped, event-sourced concept graph on Grain's event store. For the full API, read the library's [README](https://github.com/ObneyAI/ontology) and its `docs/usage.md`. This section covers only what ORC relies on.

- **Graphs.** Concepts, relationships and an OWL-lite schema (classes and predicates). Writes return the committed revision, or an anomaly map with `:cognitect.anomalies/category`.
- **Prepared batches.** A host command can prepare a graph change and commit it in one append with its own events, guarded by a compare-and-set.
- **Imports.** A contribution of concepts and relationships, retried by its `:contribution-id`.
- **Search.** `search` ranks the concepts of one graph by selectable **signals**:
  - `:graph`: traversal from seed URIs
  - `:lexical`: term overlap or BM25
  - `:embedding`: cosine similarity over a vector index
  - `:late-interaction`: MaxSim over a late-interaction index (the **ColBERT signal**)

  One signal ranks by itself. Two or more are fused by weighted reciprocal rank fusion (**Hybrid search**).
- **Indexes.** A host defines derived indexes in its context. An index holds, for each concept it covers, the text of chosen fields and that text's vector. A search catches its index up to the graph before it reads, so a concept written before the search is found.
- **Plug-in protocols.** An `Embedder` turns text into vectors. A `LateInteractionModel` encodes queries and documents into token rows. A `Reranker` reorders the top fused candidates.

A concept carries no vector. Vectors are derived index data, computed by the host's embedder or model from the concept's text.

### A failed signal fails the search

A signal that throws fails the search with an anomaly that names the signal. A caller that wants the remaining signals' results asks for a **Partial search** with `:on-signal-failure :partial`. The search then returns `{:results [...] :signals {signal {:status ...}}}` with a status for every signal that ran. No signal is dropped silently.

### The companions

The library ships two optional companions. Each has its own dependency root, so a host that does not add one never resolves its model runtime.

| Companion | Namespace | What it provides |
|---|---|---|
| `companions/embed-djl` | `ai.obney.ontology.embed-djl` | `embedder`, a sentence-transformer `Embedder` (MiniLM by default) through DJL with PyTorch |
| `companions/colbert` | `ai.obney.ontology.colbert` | `encoder`, `model` (a late-interaction index model) and `reranker` (a MaxSim reranker), through DJL with OnnxRuntime |

ORC's `components/ontology-service/deps.edn` depends on the library and on `embed-djl`. The ColBERT companion is a host dependency. See [COLBERT-INTEGRATION.md](COLBERT-INTEGRATION.md).

### Create and search a graph

```clojure
(require '[ai.obney.ontology.interface :as lib])

(def graph-id (:ontology-id (lib/create-ontology! ctx {:name "Biology"})))

(lib/create-concept! ctx graph-id
  {:uri "urn:biology:plant" :label "Plant" :description "A photosynthetic organism."})

(mapv :label (lib/search ctx graph-id {:query-text "photosynthetic"
                                       :signals #{:lexical}}))
;; => ["Plant"]
```

`ctx` carries `:event-store` and `:tenant-id`.

### Fuse your own ranked lists

`fuse` is the library's reciprocal rank fusion as a pure function:

```clojure
(lib/fuse {:lexical [{:uri "urn:a"} {:uri "urn:b"}]
           :graph   [{:uri "urn:b"} {:uri "urn:c"}]}
          {:weights {:lexical 2.0} :k 60})
;; => [{:uri "urn:b" :score ... :ranks {:lexical 2 :graph 1}} ...]
```

## How ORC reaches it: the host context

A host gives the library what it needs as keys on the context it passes to ORC.

| Key | Meaning |
|---|---|
| `:ontology/store-id` | A stable identifier of the event store, the same in every process that shares it |
| `:ontology/index-store` | Where index snapshots live, for example `(directory-index-store root)` |
| `:ontology/indexes` | `{index-id definition}`: the derived indexes |
| `:domain-penalty-model` | The late-interaction model behind the domain penalty |
| `:domain-penalty-embedder` | Optional. The `Embedder` the domain penalty's embedding backend uses |

ORC defines two indexes, both late-interaction, over the learning ontology:

- `description-index-id`, built by `description-index-definition`: the `:summary` of the Living Description of every description target.
- `family-index-id`, built by `family-index-definition`: the birth description and learned summary of every domain family.

Each definition takes a late-interaction model. `description-model-settings` and `domain-penalty-model-settings` hold the settings of the models ORC builds.

`ai.obney.orc.orc-dev.core/ontology-host-context` assembles the whole context from a ColBERT encoder, a store id and an index store. orc-dev and the bench runner both call it:

```clojure
(ontology-host-context {:encoder encoder :store-id store-id :index-store index-store})
;; => {:ontology/store-id ... :ontology/index-store ...
;;     :ontology/indexes {family-index-id ... description-index-id ...}
;;     :domain-penalty-model ... :description-query-truncation ...}
```

orc-dev keeps its events in memory, so every start is a new store. It gives each start a new store id and a directory for the indexes, and removes that directory when it stops. A durable host configures a store id and an index root of its own.

Indexes are derived data. A host never needs to rebuild one by hand: the next search catches it up. The processor `on-learning-change-catch-up-indexes` also keeps ORC's two indexes current as learning-ontology changes arrive, so the first search does not pay the whole cost.

The domain penalty's embedding backend embeds with the context's `:domain-penalty-embedder`, else with the `embed-djl` companion:

```clojure
(require '[ai.obney.ontology.embed-djl :as embed-djl])

(def penalty-embedder (embed-djl/embedder))   ; loads its model on first use
(assoc ctx :domain-penalty-embedder penalty-embedder)
;; at shutdown: (.close penalty-embedder)
```

## Searching a graph from a code node

A `:code` node's function receives the execution context, with the node's reads under `:inputs`. That context is the host's: in orc-dev it carries the event store, the tenant and the ontology host context above. Use the library's `search` to read a graph, and return the result as a blackboard write. A downstream `:llm` node reads it through `:reads`.

```clojure
(require '[ai.obney.ontology.interface :as lib]
         '[clojure.string :as str])

(defn fetch-memory
  [{:keys [inputs] :as ctx}]
  (let [results (lib/search ctx (:memory-id inputs)
                            {:query-text (:question inputs)
                             :signals #{:lexical}
                             :limit 5})]
    {:retrieved-context
     (->> results
          (map #(str "- " (:label %) ": " (:description %)))
          (str/join "\n"))}))
```

```clojure
(sheet/sequence "answer-with-memory"
  (sheet/code "fetch-memory"
    :fn "my.ns/fetch-memory"
    :reads  [:question :memory-id]
    :writes [:retrieved-context])
  (sheet/llm "answer"
    :instruction "Use the retrieved context to answer.

{{retrieved-context}}

Question: {{question}}"
    :reads  [:retrieved-context :question]
    :writes [:answer]))
```

Notes:

- `search` returns a vector of records, or an anomaly map. Check for `:cognitect.anomalies/category` before you use the result.
- `:signals` names the only signals that run. The `:embedding` and `:late-interaction` signals need an index in the context's `:ontology/indexes`. The `:graph` signal needs `:seed-uris`.
- Keep one graph per memory. The ontology id you pass scopes the search to that graph.
- To choose among several indexes, pass `:index` (vector) or `:late-interaction-index`.

## The learning ontology

ORC keeps what it learns in **one learning ontology per tenant**. `learning-ontology!` returns `{:ontology-id uuid}` and creates the ontology, with its whole schema, the first time. It is idempotent and race-safe.

### Description targets

A **description target** is what a Living Description is about. Each has a class, by granularity:

| Granularity | Class |
|---|---|
| `:node-type` | `learning:NodeType` |
| `:node-instance` | `learning:NodeInstance` |
| `:tree-fingerprint` | `learning:TreeFingerprint` |
| `:tree-class` | `learning:TreeClass` |
| `:behavioral-subtree` | `learning:BehavioralSubtree` |

`learning-target-uri` gives a target's identity from its granularity and identifier, so one identifier at two granularities is two targets. `learning-target-class` gives its class. A domain family is a `learning:DomainFamily`, a kind of tree class.

### Description claims

A **description claim** is one capability, strength, weakness, guard or representative use of a target. It is a node of class `learning:DescriptionClaim`, linked from its target by a relationship per kind. `claim-property` gives the relationship for a kind. Each refines the general `description-claim-property`.

A claim carries the support it has earned and the episodes for and against it. A claim leaves the claim set only by retirement, when its support is exhausted.

Behaviors link to shapes by `composes-into-property` and `composed-of-property`. A tree fingerprint links to its tree class by `instance-of-property`.

### The Living Description

The **Living Description** is the current account of a target. It is derived from the target's claims, best-supported first. Nobody edits it directly.

Read it and its parts through ORC's interface:

```clojure
(require '[ai.obney.orc.ontology.interface :as ontology])

(ontology/get-description ctx :node-type :llm)          ; the current body
(ontology/get-description-history ctx :node-type :llm)  ; every version, oldest first
(ontology/get-claims ctx :node-type :llm)               ; the live claim set
(ontology/get-enforcing-claims ctx :node-type :llm)     ; validated claims only
(ontology/get-retired-claims ctx :node-type :llm)       ; what the target stopped believing
```

The target id depends on the granularity: a keyword for `:node-type`, `[sheet-id node-id]` for `:node-instance`, and a string for `:tree-fingerprint`. Use `get-enforcing-claims`, never `get-claims`, wherever a claim may act on retrieval. `learning-description` returns a target's description in the shape `{:current :claims :retired-claims :updated-at}`.

See [LIVING-DESCRIPTIONS.md](LIVING-DESCRIPTIONS.md) for how descriptions evolve and [PATTERN-RECORDING.md](PATTERN-RECORDING.md) for how patterns are recorded and reused.

### Writing to it

Every learning decision writes the learning ontology in the same append as ORC's decision event. `learning-writes` prepares those writes for the learning events of a commit. `merge-guards` merges the compare-and-set guards. A host command that commits several decisions together uses both. `learning-replay!` writes the state an ordered learning event log implies into the learning ontology.

## Classification and domain families

When a researcher node sets `:auto-classify? true` in its `:rlm` config, ORC classifies the task before the model designs its tree:

- `classify-task` assigns a tree class. It returns a match above the threshold, or a fresh mint.
- `classify-behaviors` returns the top behavioral subtrees as few-shot examples. The model decides whether to adopt, adapt, specialize or mint.

Both retrieve through [description search](#description-search) and rerank the candidates with an LLM. `tree-class-representatives` and `restore-axis-siblings` give the reranker one row per tree class.

A task whose domain a shape covers only partly mints a **domain child**. All occurrences of one domain in a tenant land on one **domain family**. `existing-domain-families` lists the tenant's families.

A **domain penalty** then down-weights a candidate whose `:avoid-when` guard the task matches more than its use case. It scores with the context's `:domain-penalty-model`. With the default configuration and no model in the context, it scores with the embedding backend instead. A configuration that asks for the model explicitly and finds none throws.

An outcome is `:matched`, `:novel` or `:uncertain`. An uncertain task is deferred, not assigned.

## Consolidation and harvest

Counted executions and judge scores accumulate as evidence against each target while the tenant's learning setting is on. A **consolidation** reads the evidence window and proposes claim deltas, which a command records as a batch. It reads the target's claim-set version first, and the append compares it, so a consolidation that reasoned over a stale claim set loses instead of overwriting.

- **Triggers.** A threshold of counted events per target type fires a consolidation. A REPL researcher's completions count toward its node type, its node in its workflow, its emitted tree and its task family. Any other node counts only through its learning judges' results that carry feedback. Work done for an assessment or an optimization never counts. While the learning setting is off nothing counts and a queued threshold request ends in a `:learning-off` skip; an on-demand request still consolidates. A workflow with tree tracking on (`:living-description/set-tree-tracking`, `get-tree-tracking?`) has a tree summary, read with `(get-description ctx :workflow sheet-id)`; it is consolidated again each time one of its node summaries changes, and it is not a description-search document. `get-consolidation-threshold`, `get-consolidation-delta`, `get-consolidation-budget` and `get-evidence-token-budget` read the settings. The `:living-description/set-consolidation-threshold`, `:living-description/set-consolidation-budget` and `:living-description/set-evidence-token-budget` commands change them, and `:living-description/set-evidence-fact-share` sets the share of an over-full evidence budget the run facts may take (0 to 1, half by default; the chosen complete runs are guaranteed the rest).
- **Outcomes.** Every consolidation request ends in a durable outcome. `get-consolidation-outcome` reads one, and `get-unanswered-consolidation-requests` finds requests with none.
- **Refusals and exclusions.** `get-claim-delta-refusals` and `get-excluded-evidence` list what the system refused to record.
- **Harvest.** A campaign's verdict records a tree-class occurrence (`:harvest/tree-class-occurrence-recorded`). A tree class whose occurrences pass the harvest gate becomes a named behavior. The occurrence counter's source is that verdict occurrence.

The learning setting, the evaluation component's learning-judges switch, decides whether anything counts toward this loop. See [EVALUATION-COMPONENT.md](EVALUATION-COMPONENT.md) and [SELF-IMPROVING-LOOP.md](SELF-IMPROVING-LOOP.md).

## Description search

`search-descriptions` retrieves Living Descriptions by meaning:

```clojure
(ontology/search-descriptions ctx {:query "extract entities from a long contract"
                                   :granularity #{:tree-fingerprint :tree-class}
                                   :k 5})
;; => [{:content "..." :score 0.87 :rank 1 :document-id "..."
;;      :document-metadata {...}} ...]
```

It runs the library's `search` over the learning ontology with the `:late-interaction` signal and the context's description index. That index needs the ColBERT companion's model. When the context defines no description index, it returns `[]`.

- `:granularity` is one granularity, a set of them, or `:all`.
- `:rerank-with-intent` reranks the top candidates by an LLM against the caller's intent.
- A failed search throws. A failed LLM rerank falls back to the ranked order.

## Cutover

A tenant whose learning history an earlier ORC recorded as events holds that knowledge only as events. `cut-over!` replays it into the tenant's learning ontology:

```clojure
(ontology/cut-over! ctx)
;; => {:batches n}
```

- A host runs it for each tenant before the tenant's traffic. Readers see none of the history until it has run.
- The tenant's first learning decision runs it otherwise. Classification and consolidation run it before they read.
- Running it again writes nothing. An interrupted cutover resumes on the next call.

See [ontology-separation/CUTOVER.md](ontology-separation/CUTOVER.md) for the details.

## Event and command names

The library owns `:ontology/*`. ORC's events and commands use these namespaces:

| Namespace | Owns |
|---|---|
| `:living-description/*` | Description bodies, claim deltas, consolidation and its settings |
| `:classification/*` | Task classification, deferrals and behavior and domain mints |
| `:harvest/*` | Tree-class occurrences and shape coherence |
| `:evaluation/*` | The judge switch |

History recorded under the legacy `:ontology/*` names stays readable, and the legacy command names are still accepted. `ontology/name-aliases` returns the table, and [ontology-separation/D10-ALIAS-TABLE.md](ontology-separation/D10-ALIAS-TABLE.md) lists every name.

## The static ontology

ORC ships three static layers that map to the evaluation judges:

- **Failure ontology.** Why things go wrong.
- **Success ontology.** Structural, instruction and data-flow patterns that work.
- **Problem ontology.** The kinds of problems a task poses.

```clojure
(ontology/get-static-concepts {:scope :failure})
(ontology/get-static-concept-by-uri "failure:Grounding")
(ontology/get-failure-concept-for-dimension "Grounding")
```

To export a graph as RDF, call the library's `export-snapshot`; its `:ttl-output` holds the graph's triples, one full-IRI statement per line.

`seed-baseline-corpus!` writes ORC's baseline description seeds for node types, structural tree classes and behavioral subtrees. A host calls it on first start so classification has something to retrieve. `baseline-seeds` returns the catalog as data.

## Known issues

### `tree-fingerprint` is structural: instruction variants collapse

**Source:** [Fingerprint implementation](../components/orc-service/src/ai/obney/orc/orc_service/core/logic.clj)

The fingerprint replaces every `:instruction` string with the placeholder `:fingerprint/instruction` before hashing. Two `:repl-researcher` nodes with the same shape but different instructions share a fingerprint.

Consequences:

- Instruction A/B experiments within one tree shape collapse into one fingerprint bucket.
- Grouping trees by what they do, not only how they are shaped, rides a separate instruction-aware `:tree-class` axis.

`classify-task` assigns a `:tree-class` per `:auto-classify?` run and retrieves across both axes, with `:granularity #{:tree-fingerprint :tree-class}`. See [SELF-IMPROVING-LOOP.md](SELF-IMPROVING-LOOP.md#2-how-novelty-is-handled--detect-and-defer--the-emergence-loop).
