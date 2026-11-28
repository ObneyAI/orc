(ns ai.obney.orc.orc-service.core.names
  "The D10 alias table: ORC's learning names by owning mechanism.

   ORC's learning names moved from the shared `:ontology/*` namespace to the
   names of the mechanisms that own them: `:living-description/*`,
   `:classification/*` and `:harvest/*`.

   - New writes use the new names.
   - History recorded under the legacy names stays readable permanently:
     replay, counting and guards treat both names alike. Learning history
     cannot be rebuilt from sources.
   - Legacy command names stay registered as aliases of the new commands.

   The helpers over this table live in `core/logic.clj`. This is the ONE
   namespace (with nothing else) that spells a mapped legacy
   name as a literal; `scripts/lint_legacy_ontology_names.bb` rejects the
   legacy literals everywhere else. Every event-type set, compare-and-set
   query, read-model event set, multimethod dispatch and schema registration
   is derived from this table.

   The table lives in orc-service because the ontology component depends on
   orc-service, not the reverse, and both need it. The ontology component
   re-exports it as `ai.obney.orc.ontology.interface/name-aliases`.

   Unmapped `:ontology/*` names (lib-owned names, evaluation names and
   legacy-only events of deleted features) are deliberately absent.")

(def name-aliases
  "{kind {legacy-name new-name}} for the four kinds of mapped names."
  {
   :commands
   {:ontology/record-claim-deltas                                :living-description/record-claim-deltas
    :ontology/record-tree-class-description                      :living-description/record-tree-class-description
    :ontology/record-tree-description                            :living-description/record-tree-description
    :ontology/record-node-type-description                       :living-description/record-node-type-description
    :ontology/record-node-instance-description                   :living-description/record-node-instance-description
    :ontology/request-consolidation                              :living-description/request-consolidation
    :ontology/record-consolidation-skip                          :living-description/record-consolidation-skip
    :ontology/record-consolidation-failure                       :living-description/record-consolidation-failure
    :ontology/set-consolidation-threshold                        :living-description/set-consolidation-threshold
    :ontology/set-consolidation-budget                           :living-description/set-consolidation-budget
    :ontology/set-evidence-token-budget                          :living-description/set-evidence-token-budget
    :ontology/record-reflection-evidence-exclusion               :living-description/record-reflection-evidence-exclusion
    :ontology/assign-task-class                                  :classification/assign-task-class
    :ontology/record-task-classification-deferral                :classification/record-task-classification-deferral
    :ontology/mint-behavioral-subtree                            :classification/mint-behavioral-subtree
    :ontology/mint-domain-child                                  :classification/mint-domain-child
    :ontology/record-tree-class-occurrence                       :harvest/record-tree-class-occurrence
    :ontology/report-shape-coherence                             :harvest/report-shape-coherence}
   :events
   {:ontology/claim-deltas-recorded                              :living-description/claim-deltas-recorded
    :ontology/claim-deltas-refused                               :living-description/claim-deltas-refused
    :ontology/tree-description-updated                           :living-description/tree-description-updated
    :ontology/node-type-description-updated                      :living-description/node-type-description-updated
    :ontology/node-instance-description-updated                  :living-description/node-instance-description-updated
    :ontology/consolidation-requested                            :living-description/consolidation-requested
    :ontology/consolidation-skipped                              :living-description/consolidation-skipped
    :ontology/description-consolidation-failed                   :living-description/consolidation-failed
    :ontology/consolidation-threshold-set                        :living-description/consolidation-threshold-set
    :ontology/consolidation-budget-set                           :living-description/consolidation-budget-set
    :ontology/evidence-token-budget-set                          :living-description/evidence-token-budget-set
    :ontology/reflection-evidence-excluded                       :living-description/reflection-evidence-excluded
    :ontology/promotion-evidence-excluded                        :living-description/promotion-evidence-excluded
    :ontology/task-classified                                    :classification/task-classified
    :ontology/task-classification-deferred                       :classification/task-classification-deferred
    :ontology/behavioral-subtree-minted                          :classification/behavioral-subtree-minted
    :ontology/domain-child-minted                                :classification/domain-child-minted
    :ontology/tree-class-occurrence-recorded                     :harvest/tree-class-occurrence-recorded
    :ontology/shape-coherence-reported                           :harvest/shape-coherence-reported}
   :read-models
   {:ontology/descriptions                                       :living-description/descriptions
    :ontology/claim-guard                                        :living-description/claim-guard
    :ontology/consolidation-budgets                              :living-description/consolidation-budgets
    :ontology/consolidation-delta-counters                       :living-description/consolidation-delta-counters
    :ontology/consolidation-request-ledger                       :living-description/consolidation-request-ledger
    :ontology/consolidation-thresholds                           :living-description/consolidation-thresholds
    :ontology/evidence-token-budget                              :living-description/evidence-token-budget
    :ontology/recent-consolidations                              :living-description/recent-consolidations
    :ontology/reflection-evidence-exclusions                     :living-description/reflection-evidence-exclusions
    :ontology/tree-class-judge-averages                          :harvest/tree-class-judge-averages}
   :schemas
   {:ontology/claim                                              :living-description/claim
    :ontology/claim-retirement                                   :living-description/claim-retirement}})
