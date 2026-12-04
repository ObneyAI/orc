# Learning consumers

ORC uses the same library for its own learning system. That use is separate from a graph you build for a node. Know the difference before you search.

## What ORC's learning system is

ORC keeps what it learns in one learning ontology per tenant. `learning-ontology!` in `ai.obney.orc.ontology.interface` returns `{:ontology-id uuid}` and creates the ontology and its schema the first time. Its concepts are description targets (node types, node instances, workflows, tree fingerprints, tree classes, behavioral subtrees, domain families) and description claims. See `docs/ONTOLOGY.md` and `docs/LIVING-DESCRIPTIONS.md`.

You do not write to it from a tree. Learning decisions write it in the same append as ORC's decision events.

## How the learning system searches

| Consumer | What it does | Library parts it uses |
| --- | --- | --- |
| Description search | `search-descriptions` retrieves Living Descriptions by meaning | `search` with `:late-interaction` over the description index |
| Claim search | `search-claims` retrieves single claims (a strength, a weakness, a guard, a capability, a representative use) by meaning | `search` with `:late-interaction` over the claim index, narrowed by `:related` and `:attributes` |
| Classification | `classify-task` and `classify-behaviors` pick a tree class and behavioral subtrees for a researcher | Description search, then an LLM rerank |
| Nearest families | Finds the domain family a task belongs to | The family index |
| Domain penalty | Down-weights a candidate whose `:avoid-when` guard the task matches more than its use case | A late-interaction model in `:domain-penalty-model`, scored in memory |

ORC defines two late-interaction indexes through `description-index-definition` and `family-index-definition`, under `description-index-id` and `family-index-id`. The host's context holds them. `on-learning-change-catch-up-indexes` keeps them current.

## Knowledge lives as claims

Every learning target keeps its knowledge as claims: tree classes, node types, node instances, tree fingerprints, behavioural subtrees and workflows' tree summaries. A claim is a concept in the learning ontology with a kind (`:capability`, `:representative-use`, `:strength`, `:weakness` or `:guard`), a status (`:candidate` or `:validated`), a support count and evidence. It is linked to its target by a relationship named for its kind. A target's description is assembled from its claims that are not retired. A retired claim stays in the ontology, marked retired, and takes no part in the description.

A target's graph metadata (its scope, its parent, the behaviours it composes, the behaviour it refines, its domain label) is not a claim. A decision of its own sets it. A target's name is its label.

How claims arise:

- **Mint and harvest.** A mint, a harvest and an agent's mint each record a behaviour's metadata and its claims together. A human-authored mint records authored claims. An agent's mint records agent-minted claims. A mint of a name and parent that already exist records nothing. A harvest copies each claim of its tree class that is not retired, with content, guard, recommendation, support, evidence, status and dates, so a harvested behaviour carries the support and evidence its class earned. A class that holds no claims yields no harvest.
- **Agent-minted claims are candidates.** They count toward support and never validate alone. A minted guard enforces only once other evidence validates it.
- **A behaviour learns from the judged runs that used it.** A judged run counts toward each behaviour its classification assigned, as it counts toward its tree class. A behaviour consolidates on its claims when enough such runs accrue, and its claims' evidence is those runs.
- **A run no judge scored shows what a target does, not how well.** It grounds only descriptive claims, a capability or a representative use, and it never grounds a strength, a weakness or a guard. A claim on this basis is a candidate and cannot validate by itself.
- **A target authored as a whole body converts once.** Its capabilities, representative uses, strengths, weaknesses and guards become claims. The conversion is idempotent: a target that already holds claims is not converted again.
- **The authored summary stands until a learned claim accrues.** A minted, harvested or converted target keeps the summary it was given as its description text, which text search reads, until a learned claim accrues. From then its description text is assembled from its claims.

## Searching claims

`search-claims` finds any part of a behaviour, task, strength, weakness or description by the meaning of one claim's text. It reads the claim index, `"orc-claims"` (`claim-index-id`), which the host defines in `:ontology/indexes` with `(claim-index-definition model)` on the same late-interaction model as the description index. A claim recorded or changed before a search is found, or found changed, by it.

Every narrowing is made at the source, before ranking, so the result is the top `k` of what was asked for, ranked 1 to `k`. `search-claims` ranks and has no relevance cutoff: every claim that passes the narrowing is a candidate, so `:k 5` returns five claims when five exist, related or not. Keep `:k` small, or scope the search with `:kind`, `:targets` or `:family`. With `:targets` and a large `:k`, it lists every claim of those targets whatever the query.

The context needs `:ontology/store-id`, `:ontology/index-store` and the claim index in `:ontology/indexes`. A lexical search of a custom graph needs none of them. See `testing.md` for a test context and for recording claims in a test.

| Option | Meaning |
| --- | --- |
| `:query` | The text to search for. Required. |
| `:k` | How many claims to return. Default 10. |
| `:kind` | `:strength`, `:weakness`, `:guard`, `:capability` or `:representative-use`, or a set of them. An unknown kind throws and names it. |
| `:targets` | A collection of `[granularity target-id]`. Only those targets' claims. |
| `:family` | The id of a domain family. Its claims, its sub-families' (transitively) and those of the observed trees that are instances of the family or of a sub-family. With `:targets`, only claims both name. |
| `:status` | `:validated` or `:candidate`. |
| `:include-retired?` | Retired claims are left out unless this is true. |

Each row is `{:claim-id :kind :content :granularity :target-id :status :support :retired? :matching-passage :score :rank}`: the claim's text, the target it belongs to, and the passage of the text that matched best. A context with no claim index, and a tenant with no learning ontology, give `[]`.

```clojure
(ontology/search-claims ctx {:query "supplier invoices into ledger entries" :k 5 :kind #{:weakness}})
;; => [{:kind :weakness :content "Misreads handwritten notes on a supplier invoice."
;;      :granularity :tree-class :status :candidate :retired? false :rank 1 ...}]
(ontology/search-claims ctx {:query "supplier invoices" :k 5})
;; => the strength (rank 1) and the weakness (rank 2) of the same target
(ontology/search-claims ctx {:query "supplier invoices" :targets [[:tree-class target-id]] :status :validated})
;; => []   both claims are candidates
```

## Narrowing a description search

`search-descriptions` takes `:granularity`: one of `:node-type`, `:node-instance`, `:tree-fingerprint`, `:tree-class`, `:behavioral-subtree` or `:workflow`, a set of them, or `:all` (the default, which includes tree summaries). The library narrows to the named kinds as classes, before ranking, so a search returns the top `k` of those kinds with ranks from 1, never fewer than exist. `:tree-fingerprint` excludes behaviours. `:exclude-classes` is a vector of library class names whose instances, and their sub-classes' instances, are not candidates, for example the domain families. A tree summary is a description of its own kind, so it appears only in a search that names `:workflow` or no kind.

```clojure
(ontology/search-descriptions ctx {:query "translate supplier invoices into ledger entries" :k 5 :granularity :workflow})
;; => rows with :rank 1.. and :document-metadata {:granularity :workflow :target-id ...}
```

## What not to confuse

- **The learning ontology is not your graph.** A code node that searches your own graph passes your graph's id. Searching the learning ontology's id returns learning concepts, not your domain.
- **A tree summary is a description of its own kind.** A tracked workflow's summary has class `learning:Workflow`. A `search-descriptions` call that names `:granularity :workflow`, or none, returns it. A call that names other granularities, as classification does, never does. Read it directly with `get-description` on target type `:workflow`.
- **`search-descriptions` is not `search`.** It runs `search` over the learning ontology with ORC's description index, and returns `[]` when the context defines no description index. Your graph has its own indexes.
- **A `:context` written on a node does nothing.** Pattern retrieval for researchers is automatic and runs from `:auto-classify?` in the node's `:rlm` config. Graph context for an ordinary node comes from a code node you write.
- **The domain penalty is a classifier input.** It does not rank your search results.
- **Index ids are per context.** `:meaning` in your context and `description-index-id` in ORC's context are different indexes. A host that serves both defines both in `:ontology/indexes`.

## Reading the learning ontology

Use ORC's interface. `get-description`, `get-claims` and `get-enforcing-claims` read a target's current account. Use `get-enforcing-claims` wherever a claim may act on retrieval.

For researcher reuse, read `orc-researcher-pattern-reuse`.
