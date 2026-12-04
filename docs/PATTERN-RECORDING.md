# Pattern Recording: how ORC records and reuses patterns

ORC records what worked and what failed as **description claims** on the learning ontology, and reuses them when it classifies a task. You do not write patterns by hand. The system observes executions and judged outcomes, and it records the patterns.

## What records a pattern

| Step | What happens | Where it is written |
|---|---|---|
| Execution | A node or a tree runs and is judged. The result is evidence against its description targets. | ORC execution and judge events |
| Consolidation | After enough new evidence, a reflection reads the window and proposes claim deltas: add, support, contradict. | `:living-description/claim-deltas-recorded` |
| Claims | Each delta changes a **description claim**: a capability, strength, weakness, guard or representative use. A claim earns support from episodes. | The learning ontology |
| Classification | A task is matched to a tree class, or mints a **domain child**. The assignment is recorded. | `:classification/task-classified` |
| Harvest | A tree class with enough verdict occurrences becomes a named behavior. | `:harvest/tree-class-occurrence-recorded`, `:classification/behavioral-subtree-minted` |

A model can also contribute a behavior with the `(mint-behavior! ...)` sandbox primitive while the tenant's learning setting is on. See [RLM-GUIDE.md](RLM-GUIDE.md#behavioral-mints--contributing-new-patterns-to-the-corpus).

A claim leaves a target only when its support is exhausted. The retirement is recorded and readable.

## What reuses a pattern

When a researcher node sets `:auto-classify? true` in its `:rlm` config:

1. ORC classifies the task against the learning ontology's **Living Descriptions**.
2. It renders the top-fitting structural pattern and the top behavioral patterns into the front of the node's instruction.
3. The model adopts, adapts, specializes or mints.

Only **validated** claims act on retrieval. See [RLM-GUIDE.md](RLM-GUIDE.md#inspecting-the-classifier) for the injection record of each render.

## Reading what ORC recorded

```clojure
(require '[ai.obney.orc.ontology.interface :as ontology])

(ontology/get-description ctx :node-type :llm)
(ontology/get-claims ctx :node-type :llm)
(ontology/get-enforcing-claims ctx :node-type :llm)
(ontology/get-retired-claims ctx :node-type :llm)
(ontology/get-description-history ctx :node-type :llm)
```

## Where to read more

- [ONTOLOGY.md](ONTOLOGY.md#the-learning-ontology): targets, claims and the Living Description.
- [ONTOLOGY.md](ONTOLOGY.md#consolidation-and-harvest): consolidation and harvest.
- [LIVING-DESCRIPTIONS.md](LIVING-DESCRIPTIONS.md): how descriptions evolve.
- [SELF-IMPROVING-LOOP.md](SELF-IMPROVING-LOOP.md): the whole loop for a consumer.
