# D10 alias table: ORC's `:ontology/*` names by owning mechanism

This table is the authority for slice 22. Each row maps today's name to its new name. The code keeps the same table as data, and every type set, compare-and-set query, read-model event set and command registration is generated from it.

- **New writes use the new names.** History recorded under the legacy names stays readable permanently: replay, counting and guards treat both names alike.
- **Legacy command names stay registered** as aliases of the new commands, because orc-sessions still sends them.

Inventory source: every `:ontology/` keyword in ORC source after slice 36, 91 in total.

## `:living-description/*`

| Kind | Legacy name | New name |
|---|---|---|
| command | `:ontology/record-claim-deltas` | `:living-description/record-claim-deltas` |
| command | `:ontology/record-tree-class-description` | `:living-description/record-tree-class-description` |
| command | `:ontology/record-tree-description` | `:living-description/record-tree-description` |
| command | `:ontology/record-node-type-description` | `:living-description/record-node-type-description` |
| command | `:ontology/record-node-instance-description` | `:living-description/record-node-instance-description` |
| command | `:ontology/request-consolidation` | `:living-description/request-consolidation` |
| command | `:ontology/record-consolidation-skip` | `:living-description/record-consolidation-skip` |
| command | `:ontology/record-consolidation-failure` | `:living-description/record-consolidation-failure` |
| command | `:ontology/set-consolidation-threshold` | `:living-description/set-consolidation-threshold` |
| command | `:ontology/set-consolidation-budget` | `:living-description/set-consolidation-budget` |
| command | `:ontology/set-evidence-token-budget` | `:living-description/set-evidence-token-budget` |
| command | `:ontology/record-reflection-evidence-exclusion` | `:living-description/record-reflection-evidence-exclusion` |
| event | `:ontology/claim-deltas-recorded` | `:living-description/claim-deltas-recorded` |
| event | `:ontology/claim-deltas-refused` | `:living-description/claim-deltas-refused` |
| event | `:ontology/tree-description-updated` | `:living-description/tree-description-updated` |
| event | `:ontology/node-type-description-updated` | `:living-description/node-type-description-updated` |
| event | `:ontology/node-instance-description-updated` | `:living-description/node-instance-description-updated` |
| event | `:ontology/consolidation-requested` | `:living-description/consolidation-requested` |
| event | `:ontology/consolidation-skipped` | `:living-description/consolidation-skipped` |
| event | `:ontology/description-consolidation-failed` | `:living-description/consolidation-failed` |
| event | `:ontology/consolidation-threshold-set` | `:living-description/consolidation-threshold-set` |
| event | `:ontology/consolidation-budget-set` | `:living-description/consolidation-budget-set` |
| event | `:ontology/evidence-token-budget-set` | `:living-description/evidence-token-budget-set` |
| event | `:ontology/reflection-evidence-excluded` | `:living-description/reflection-evidence-excluded` |
| event | `:ontology/promotion-evidence-excluded` | `:living-description/promotion-evidence-excluded` |
| event (legacy-only, no writer) | `:ontology/anti-recency-rejection` | stays legacy-only, readable |
| event (legacy-only, no writer) | `:ontology/anti-recency-clamp-applied` | stays legacy-only, readable |
| read model | `:ontology/descriptions` | `:living-description/descriptions` |
| read model | `:ontology/claim-guard` | `:living-description/claim-guard` |
| read model | `:ontology/consolidation-budgets` | `:living-description/consolidation-budgets` |
| read model | `:ontology/consolidation-delta-counters` | `:living-description/consolidation-delta-counters` |
| read model | `:ontology/consolidation-request-ledger` | `:living-description/consolidation-request-ledger` |
| read model | `:ontology/consolidation-thresholds` | `:living-description/consolidation-thresholds` |
| read model | `:ontology/evidence-token-budget` | `:living-description/evidence-token-budget` |
| read model | `:ontology/recent-consolidations` | `:living-description/recent-consolidations` |
| read model | `:ontology/reflection-evidence-exclusions` | `:living-description/reflection-evidence-exclusions` |
| schema | `:ontology/claim` | `:living-description/claim` |
| schema | `:ontology/claim-retirement` | `:living-description/claim-retirement` |

The tree-class description event and any other `:*-description-updated` variants found during implementation follow the same rule.

## `:classification/*`

| Kind | Legacy name | New name |
|---|---|---|
| command | `:ontology/assign-task-class` | `:classification/assign-task-class` |
| command | `:ontology/record-task-classification-deferral` | `:classification/record-task-classification-deferral` |
| command | `:ontology/mint-behavioral-subtree` | `:classification/mint-behavioral-subtree` |
| command | `:ontology/mint-domain-child` | `:classification/mint-domain-child` |
| event | `:ontology/task-classified` | `:classification/task-classified` |
| event | `:ontology/task-classification-deferred` | `:classification/task-classification-deferred` |
| event | `:ontology/behavioral-subtree-minted` | `:classification/behavioral-subtree-minted` |
| event | `:ontology/domain-child-minted` | `:classification/domain-child-minted` |

## `:harvest/*`

| Kind | Legacy name | New name |
|---|---|---|
| command | `:ontology/record-tree-class-occurrence` | `:harvest/record-tree-class-occurrence` |
| command | `:ontology/report-shape-coherence` | `:harvest/report-shape-coherence` |
| event | `:ontology/tree-class-occurrence-recorded` | `:harvest/tree-class-occurrence-recorded` |
| event | `:ontology/shape-coherence-reported` | `:harvest/shape-coherence-reported` |
| read model | `:ontology/tree-class-judge-averages` | `:harvest/tree-class-judge-averages` |

## Unchanged in this slice

- **Lib-owned names, removed later.** These keep `:ontology/*` until their slices delete them:
  - embedder: `configure-embedding-model`, `embed-concept`, `embed-concepts-batch`, `concept-embedded`, `embedding-model-configured`, `evaluation-embedded`, read models `embedding-config` and `ontology-embedding-state` (D11, slices 15 and 26)
  - index: `set-reindex-config`, `reindex-config-set`, `mark-mint-reindex-forced`, `mint-reindex-forced`, read models `reindex-config`, `reindex-state` and `ontology-colbert-indexes` (slices 24 and 31)
  - reads: the queries `get-concept` and `get-concepts`, plus `hybrid-search`, `semantic-search` and `get-concept-embedding`
  - the lib's own names: `ontology-created`, `concept-created`, `create-relationship`
- **Evaluation.** The judge switch already moved in slice 20. Its legacy `:ontology/set-living-description-enabled` command alias and the `:ontology/living-description-enabled-set` event it folds stay as they are.
- **Legacy-only events of deleted features.** These keep their names with readable schemas and no writers: `tree-weakness-recorded`, `tree-strength-recorded`, `tree-problem-mapping-created`, `tree-problem-mapping-updated`, `node-pattern-learned`, `learned-rule-extracted`, `failure-subtype-discovered`, `domain-knowledge-added`, plus `anti-recency-rejection` and `anti-recency-clamp-applied`.
  - **Corrected after slice 23:** `tree-profile-embedded` had a schema here, but slice 23 deleted it with the other embedding events (`concept-embedded`, `evaluation-embedded`, `embedding-model-configured`). Legacy events of those types still read, because Grain validates events only on append.
- **Processor names.** The 10 `:ontology/*` processors keep their names in this slice, unless the implementer proves that Grain's processor checkpoint carries over a rename.
  - A processor's name may be its checkpoint identity. Renaming one could replay its side effects from the start of history (consolidations, harvests, enrichments), or skip events.
  - Today the processors are named `consolidate-on-request`, `on-execution-completed-check-threshold`, `on-emit-enrich-tree-class`, `on-researcher-campaign-terminal`, `on-campaign-success-corroborate-worked-pattern`, `on-tree-class-check-harvest`, `on-description-updated-maybe-reindex`, `on-behavioral-subtree-minted-force-rebuild`, `on-tree-description-updated-project-concept` and `on-behavioral-subtree-description-updated-project-concept`.
  - Their **topics** are event types and do follow the table.
