# Learning consumers

ORC uses the same library for its own learning system. That use is separate from a graph you build for a node. Know the difference before you search.

## What ORC's learning system is

ORC keeps what it learns in one learning ontology per tenant. `learning-ontology!` in `ai.obney.orc.ontology.interface` returns `{:ontology-id uuid}` and creates the ontology and its schema the first time. Its concepts are description targets (node types, node instances, workflows, tree fingerprints, tree classes, behavioral subtrees, domain families) and description claims. See `docs/ONTOLOGY.md` and `docs/LIVING-DESCRIPTIONS.md`.

You do not write to it from a tree. Learning decisions write it in the same append as ORC's decision events.

## How the learning system searches

| Consumer | What it does | Library parts it uses |
| --- | --- | --- |
| Description search | `search-descriptions` retrieves Living Descriptions by meaning | `search` with `:late-interaction` over the description index |
| Classification | `classify-task` and `classify-behaviors` pick a tree class and behavioral subtrees for a researcher | Description search, then an LLM rerank |
| Nearest families | Finds the domain family a task belongs to | The family index |
| Domain penalty | Down-weights a candidate whose `:avoid-when` guard the task matches more than its use case | A late-interaction model in `:domain-penalty-model`, scored in memory |

ORC defines two late-interaction indexes through `description-index-definition` and `family-index-definition`, under `description-index-id` and `family-index-id`. The host's context holds them. `on-learning-change-catch-up-indexes` keeps them current.

## What not to confuse

- **The learning ontology is not your graph.** A code node that searches your own graph passes your graph's id. Searching the learning ontology's id returns learning concepts, not your domain.
- **A tree summary is a learning target, not a description-search document.** A tracked workflow's summary has class `learning:Workflow`; read it with `get-description` on target type `:workflow`. `search-descriptions` and classification never return it.
- **`search-descriptions` is not `search`.** It runs `search` over the learning ontology with ORC's description index, and returns `[]` when the context defines no description index. Your graph has its own indexes.
- **A `:context` written on a node does nothing.** Pattern retrieval for researchers is automatic and runs from `:auto-classify?` in the node's `:rlm` config. Graph context for an ordinary node comes from a code node you write.
- **The domain penalty is a classifier input.** It does not rank your search results.
- **Index ids are per context.** `:meaning` in your context and `description-index-id` in ORC's context are different indexes. A host that serves both defines both in `:ontology/indexes`.

## Reading the learning ontology

Use ORC's interface. `get-description`, `get-claims` and `get-enforcing-claims` read a target's current account. Use `get-enforcing-claims` wherever a claim may act on retrieval.

For researcher reuse, read `orc-researcher-pattern-reuse`.
