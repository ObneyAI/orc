# Capability matrix: everything ORC and its consumers do, served by the general library

Each row is an ontology operation that ORC, or a consumer, performs today, or that a decision requires. It maps to the **general** library capability that serves it, the slice that delivers it, and the experiment that proves it. Every library capability is phrased with no ORC concept (P2). ORC supplies policy (P3).

Rows marked "no library change" are already served by the library, which this arc rewires and does not change.

## ORC's learning system

| Operation | General library capability | Slice | Proof |
|---|---|---|---|
| Create the tenant's learning ontology idempotently | Caller-chosen ontology identifier; idempotent create | 03, 25 | E16, E21 |
| Declare learning classes, claim-kind sub-properties, `composesInto` and its inverse, exactly-one target, write-once evidence basis | Schema commands: classes, sub-properties, inverse, exactly-one, write-once | 08, 09, 10, 25 | E16 |
| Record a decision's claim changes together with ORC's decision event, atomically | `prepare` with chaining, plus a merged guard, giving one append | 05, 27 | E13, E14 |
| Name a claim before commit | Caller-chosen concept identifier | 03, 27 | E13 |
| Change a claim's kind | Retract a relationship plus add a relationship, in one batch | 04, 27 | E13 |
| Retire a claim (it stays as a node) | Update a concept's attributes | 27 | E13 |
| Keep the evidence basis immutable against every writer | Write-once property | 10, 25 | E16 |
| Refuse a stale decision | A host guard merged with the library footprint guard | 05, 06, 27 | E14 |
| Read current descriptions, claims, enforcing claims and retired claims | Point reads, plus neighbours over a general property with its sub-properties | 09, 11, 28 | E13 |
| Read description history | Not a library capability: ORC's own decision events | 28 | E13 |
| Mint a domain family together with its birth claims and capture | Chained `prepare` in one append | 05, 29 | E1 |
| Mint a behaviour | `prepare` | 29 | E1 |
| Tree-class children; walk-down | Descendants, or neighbours over the hierarchy | 11, 30 | Classifier parity |
| Family list (agent-authored, with labels) | Concept reads filtered by class and attributes | 11, 30 | Classifier parity |
| Incoming `composesInto` (composed-by) | Inverse traversal | 09, 11, 30 | Classifier parity |
| Harvest ancestor walk | Ancestors | 11, 30 | Harvest parity |
| Domain-family nearest: graph seeds plus embeddings, fused | Search with graph and embedding signals; spreading activation with decay; `fuse` | 11, 12, 15, 30 | Nearest parity |
| Description search: ColBERT over summaries, filtered by granularity, with exclusions | An index over a derived field, filtered by class, with the ColBERT signal | 15, 18, 31 | E15, ranking parity |
| LLM reranking of candidates | Reranker protocol; ORC supplies the LLM reranker | 18, 31 | Classifier parity |
| Domain penalty: ColBERT rerank over guard strings, with a MiniLM fallback | Reranker protocol, using the ColBERT reranker and an embedding reranker | 17, 18, 31 | Domain-penalty cell parity |
| Embed domain-family births | Embedder lifecycle over an index definition | 15, 29 | E5 |
| Make a new description searchable at once | Checkpointed catch-up on read | 15, 31 | E15 |
| Keep each tenant's index separate | Index keys scoped by tenant and store | 15, 18 | E9, E9b |
| React to delete, rename and merge of a learning target | Readable lifecycle events, plus ORC's reaction in the same `prepare` | 07, 32 | E10 |
| Search degrades visibly when a signal fails | Partial search with per-signal status | 12 | E12 |
| Look up a concept by URI | Ontology-scoped point read | No library change | Existing |
| Export | Lossless export | 14 | E7 |

## Custom trees and any application

| Operation | General library capability | Slice | Proof |
|---|---|---|---|
| Give a node graph context: typed walk, expansion, fusion, signals | Traversal over all predicates, `fuse`, `search :signals`, indexes, used from a code node | 11, 12, 15, 42 | E4 |
| Build any kind of graph with its own predicates and rules | Schema commands; caller identifiers; relationship lifecycle | 03, 04, 08, 09, 10 | E4, E16 |
| Correct one wrong link | Retract or update a relationship | 04 | Lib tests |
| Commit graph changes together with the application's own events | `prepare` and the merge helper | 05 | Lib tests |
| Decide import conflicts by the application's own policy | `:on-existing`, `:on-deleted`, conflict report | 07 | E7 |
| Choose retrieval signals and models | `:signals`; Embedder, Index and Reranker protocols; optional companions | 12, 15, 17, 18 | E12 |
| Run without native ML dependencies | Core with no companions | 17, 18 | E12 |
| Work at real scale | Bounded reads | 13 | E18 |

## Outside consumers

| Consumer and operation | General library capability | Slice | Proof |
|---|---|---|---|
| sormo: read all concepts (was the ORC concepts read model) | Concept reads | 38 | E6 |
| sormo: concept embeddings and embed-on-write (was ORC commands) | Embedder lifecycle and vector index | 15, 38 | E6 |
| sormo: hybrid search | `search :signals` | 12, 38 | E6 |
| orc-sessions: ColBERT dependency | The library's ColBERT companion | 18, 24, 39 | Its end-to-end test |
| orc-sessions: corpus seeding | Not a library capability: stays in ORC (learning) | — | Its end-to-end test |
| orc-sessions: tree-weakness recording | Removed (D7) | 34, 39 | — |

## Evolutionary builder (separate future project)

| Need | General library capability | Slice | Proof |
|---|---|---|---|
| Deterministic draft-derived identifiers | Caller identifiers | 03 | E7 |
| Atomic landing with its own records | `prepare` and the merge helper | 05 | E7 |
| Keep stored values; record contradictions | `:keep` and the conflict report | 07 | E7 |
| Typed relationships with identifiers and metadata; reified export | Relationship lifecycle; lossless export | 04, 14 | E7 |
| OWL axioms, equivalences, landed-identity protection | Schema; equivalences; identity-stable classes | 08, 09, 10 | E7 |
| Embed and index (EIS), S-surfaces | Mapped in the port dossier | 41 | Dossier |

## Gaps found

None. Every row maps to a general library capability, or is explicitly ORC-owned (description history, corpus seeding) or removed. Any operation found later goes in a new row before its slice lands.
