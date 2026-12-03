# D10 alias table: ORC's `:ontology/*` names by owning mechanism

This table is the authority for slice 22. Each row maps today's name to its new name. The code keeps the same table as data, and every type set, compare-and-set query, read-model event set and command registration is generated from it.

- **New writes use the new names.** History recorded under the legacy names stays readable permanently: replay, counting and guards treat both names alike.
- **Legacy command names stay registered** as aliases of the new commands, because orc-sessions still sends them.

Inventory source: every `:ontology/` keyword in ORC source. The tables below list the renamed names. The last section lists the names that keep `:ontology/*`.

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
| read model | `:ontology/consolidation-delta-counters` | replaced by `:living-description/relevant-learning-counters`, which counts relevant learning events instead of every completion (the learning gate); no alias |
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

## Names that keep `:ontology/*`

- **Queries.** The queries `:ontology/get-concept` and `:ontology/get-concepts` keep their names.
- **Evaluation.** The learning-judges switch is evaluation's. Its legacy `:ontology/set-living-description-enabled` command alias and the `:ontology/living-description-enabled-set` event it folds keep their names.
- **Legacy-only events of deleted features.** These keep their names with readable schemas and no writers: `tree-weakness-recorded`, `tree-strength-recorded`, `tree-problem-mapping-created`, `tree-problem-mapping-updated`, `node-pattern-learned`, `learned-rule-extracted`, `failure-subtype-discovered`, `domain-knowledge-added`, plus `anti-recency-rejection` and `anti-recency-clamp-applied`.
  - The embedding events (`concept-embedded`, `evaluation-embedded`, `embedding-model-configured`) and `tree-profile-embedded` have no schema. Legacy events of those types still read, because Grain validates events only on append.
- **Processor names.** The `:ontology` processors keep their names. A processor's name can be its checkpoint identity, and renaming one could replay its side effects from the start of history (consolidations, harvests, enrichments), or skip events.
  - The processors are `on-researcher-campaign-terminal`, `on-execution-completed-check-threshold`, `on-emit-enrich-tree-class`, `on-learning-change-catch-up-indexes`, `on-tree-class-check-harvest` and `consolidate-on-request`.
  - Worked-pattern corroboration runs inside `on-tree-class-check-harvest`, before its harvest check; it has no processor of its own.
  - Their **topics** are event types and do follow the table.
