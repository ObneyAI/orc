# S0 inventory

The builder snapshot S0 is `feature/ontology-architecture` at `c00bda7e4` (43 commits local-only at snapshot time) plus the uncommitted work of the primary checkout `~/Desktop/Code/orc`, copied without modifying it. Every copied file matches the primary by SHA-256 (619 files: 544 kept untracked, 74 changed tracked, 1 gitignored).

**Owner classes:** B builder · O ORC engine · E ORC learning or benchmark evidence · D build history or research · - excluded.

**Commits by owner:** (a) the 74 changed tracked files; (b) B; (c) O; (d) E; (e) D; (f) this inventory and the source-data manifest.

## Totals

| Class | Disposition | Entries |
|---|---|---|
| - | excluded | 4 |
| B | kept | 199 |
| D | kept | 140 |
| E | kept | 22 |
| O | kept | 30 |

Untracked entries: 395 (as `git status` lists them). Expanded to files: 51,677, of which 51,133 are excluded (`.venv-colbert/` 41,816, `.ragatouille/` 9,314, `.playwright-mcp/` 2, one crash log) and 544 are kept (6.6 MB).

**Also kept:** `.allium-loop/ev9-question-intervention.json`, the one gitignored file worth keeping (EV-9 question-intervention loop state).

**Secrets scan:** no key, token or private key in any kept file, the tracked patch or the `.allium-loop` file. Five scripts mention `OPENROUTER_API_KEY=` with placeholders only (`sk-or-v1-...`).

## Untracked entries

| # | Entry | Class | Disposition | Files | Why |
|---|---|---|---|---|---|
| 1 | `.playwright-mcp/` | - | excluded | - | tool environment or cache, regenerable |
| 2 | `.ragatouille/` | - | excluded | - | tool environment or cache, regenerable |
| 3 | `.venv-colbert/` | - | excluded | - | tool environment or cache, regenerable |
| 4 | `components/llm/test/ai/obney/orc/llm/structured_io_contract_test.clj` | O | kept | 1 | ORC engine test |
| 5 | `components/mcp-sheet-builder/test/ai/obney/orc/mcp_sheet_builder/fixtures/` | O | kept | 1 | ORC engine test |
| 6 | `components/mcp-sheet-builder/test/ai/obney/orc/mcp_sheet_builder/mcp_transport_test.clj` | O | kept | 1 | ORC engine test |
| 7 | `components/ontology/docs/adr/0003-an-evolution-run-is-one-composed-orc-workflow.md` | B | kept | 1 | builder: ADR |
| 8 | `components/ontology/docs/adr/0004-runtime-retrieval-is-graph-native-and-assertion-driven.md` | B | kept | 1 | builder: ADR |
| 9 | `components/ontology/docs/adr/0006-review-cases-own-remediation-of-unlanded-work.md` | B | kept | 1 | builder: ADR |
| 10 | `components/ontology/docs/adr/0007-confirmed-fragmentation-blocks-completion.md` | B | kept | 1 | builder: ADR |
| 11 | `components/ontology/docs/adr/0008-extraction-fan-out-is-an-observable-contract-not-a-fixed-topology.md` | B | kept | 1 | builder: ADR |
| 12 | `components/ontology/docs/adr/0009-run-evolution-is-the-canonical-public-operation.md` | B | kept | 1 | builder: ADR |
| 13 | `components/ontology/docs/adr/0010-domain-history-and-execution-traces-are-linked-not-conflated.md` | B | kept | 1 | builder: ADR |
| 14 | `components/ontology/docs/adr/0011-run-lifecycle-outcome-reason-and-stage-are-orthogonal.md` | B | kept | 1 | builder: ADR |
| 15 | `components/ontology/docs/adr/0012-cq-interventions-are-evidence-bound-and-target-scored.md` | B | kept | 1 | builder: ADR |
| 16 | `components/ontology/docs/adr/0013-one-evolution-budget-governs-the-run-and-its-delegates.md` | B | kept | 1 | builder: ADR |
| 17 | `components/ontology/docs/adr/0014-shacl-support-is-versioned-explicit-and-fail-closed.md` | B | kept | 1 | builder: ADR |
| 18 | `components/ontology/docs/adr/0015-metadata-rich-relationships-export-as-stable-rdf-statements.md` | B | kept | 1 | builder: ADR |
| 19 | `components/ontology/docs/adr/0016-the-default-evolution-profile-requires-a-usable-graph-and-honest-signals.md` | B | kept | 1 | builder: ADR |
| 20 | `components/ontology/src/ai/obney/orc/ontology/core/evolution_review.clj` | B | kept | 1 | builder: source |
| 21 | `components/ontology/src/ai/obney/orc/ontology/core/extraction_attribution.clj` | B | kept | 1 | builder: source |
| 22 | `components/ontology/src/ai/obney/orc/ontology/core/source_identity.clj` | B | kept | 1 | builder: source |
| 23 | `components/ontology/test/ai/obney/orc/ontology/ev1_minting_revision_pointer_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 24 | `components/ontology/test/ai/obney/orc/ontology/ev1_minting_revision_wiring_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 25 | `components/ontology/test/ai/obney/orc/ontology/ev2_keying_proposal_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 26 | `components/ontology/test/ai/obney/orc/ontology/ev2_keying_proposal_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 27 | `components/ontology/test/ai/obney/orc/ontology/ev3_carry_forward_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 28 | `components/ontology/test/ai/obney/orc/ontology/ev3_carry_forward_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 29 | `components/ontology/test/ai/obney/orc/ontology/ev3_carry_forward_runtime_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 30 | `components/ontology/test/ai/obney/orc/ontology/ev3_first_pass_prior_injection_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 31 | `components/ontology/test/ai/obney/orc/ontology/ev3_landed_minting_revision_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 32 | `components/ontology/test/ai/obney/orc/ontology/ev3_pre_extract_keying_order_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 33 | `components/ontology/test/ai/obney/orc/ontology/ev3_pre_extract_landed_keying_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 34 | `components/ontology/test/ai/obney/orc/ontology/ev3_reconciliation_schema_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 35 | `components/ontology/test/ai/obney/orc/ontology/ev3_server_owned_landed_types_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 36 | `components/ontology/test/ai/obney/orc/ontology/ev3_server_owned_landed_types_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 37 | `components/ontology/test/ai/obney/orc/ontology/ev3_server_owned_prior_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 38 | `components/ontology/test/ai/obney/orc/ontology/ev3_source_pass_ownership_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 39 | `components/ontology/test/ai/obney/orc/ontology/ev3_source_pass_ownership_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 40 | `components/ontology/test/ai/obney/orc/ontology/ev4_canonical_evolution_run_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 41 | `components/ontology/test/ai/obney/orc/ontology/ev4_concurrent_fact_idempotency_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 42 | `components/ontology/test/ai/obney/orc/ontology/ev4_projection_visibility_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 43 | `components/ontology/test/ai/obney/orc/ontology/ev4_retry_safe_mutation_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 44 | `components/ontology/test/ai/obney/orc/ontology/ev5a_cancellation_cause_correlation_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 45 | `components/ontology/test/ai/obney/orc/ontology/ev5a_cancellation_identity_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 46 | `components/ontology/test/ai/obney/orc/ontology/ev5a_linked_terminal_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 47 | `components/ontology/test/ai/obney/orc/ontology/ev5a_timeout_crash_recovery_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 48 | `components/ontology/test/ai/obney/orc/ontology/ev5b_all_mandatory_stages_complete_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 49 | `components/ontology/test/ai/obney/orc/ontology/ev5b_canonical_mandatory_stage_order_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 50 | `components/ontology/test/ai/obney/orc/ontology/ev5b_confirmed_fragmentation_precedence_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 51 | `components/ontology/test/ai/obney/orc/ontology/ev5b_exit_evaluation_not_ready_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 52 | `components/ontology/test/ai/obney/orc/ontology/ev5b_exit_evaluation_surface_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 53 | `components/ontology/test/ai/obney/orc/ontology/ev5b_fragmentation_terminal_frontier_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 54 | `components/ontology/test/ai/obney/orc/ontology/ev5b_missing_mandatory_stage_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 55 | `components/ontology/test/ai/obney/orc/ontology/ev5b_missing_mandatory_stage_requires_running_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 56 | `components/ontology/test/ai/obney/orc/ontology/ev5b_terminal_exit_evaluation_dispatch_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 57 | `components/ontology/test/ai/obney/orc/ontology/ev5b_terminal_exit_evaluation_dispatch_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 58 | `components/ontology/test/ai/obney/orc/ontology/ev5b_unlanded_source_exit_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 59 | `components/ontology/test/ai/obney/orc/ontology/ev5b_unlanded_source_requires_running_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 60 | `components/ontology/test/ai/obney/orc/ontology/ev6_budget_exhaustion_terminal_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 61 | `components/ontology/test/ai/obney/orc/ontology/ev6_budget_reservation_validation_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 62 | `components/ontology/test/ai/obney/orc/ontology/ev6_budgeted_stage_wrapper_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 63 | `components/ontology/test/ai/obney/orc/ontology/ev6_continuation_failure_rules_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 64 | `components/ontology/test/ai/obney/orc/ontology/ev6_cross_run_reservation_identity_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 65 | `components/ontology/test/ai/obney/orc/ontology/ev6_default_safety_cap_crash_recovery_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 66 | `components/ontology/test/ai/obney/orc/ontology/ev6_default_safety_cap_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 67 | `components/ontology/test/ai/obney/orc/ontology/ev6_duplicate_budget_dimension_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 68 | `components/ontology/test/ai/obney/orc/ontology/ev6_execution_safety_cap_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 69 | `components/ontology/test/ai/obney/orc/ontology/ev6_exhaustion_correlation_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 70 | `components/ontology/test/ai/obney/orc/ontology/ev6_explicit_budget_branch_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 71 | `components/ontology/test/ai/obney/orc/ontology/ev6_explicit_safety_cap_overflow_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 72 | `components/ontology/test/ai/obney/orc/ontology/ev6_native_cq_retick_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 73 | `components/ontology/test/ai/obney/orc/ontology/ev6_parent_budget_reservation_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 74 | `components/ontology/test/ai/obney/orc/ontology/ev6_shared_budget_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 75 | `components/ontology/test/ai/obney/orc/ontology/ev7a_attributed_extraction_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 76 | `components/ontology/test/ai/obney/orc/ontology/ev7a_attribution_adversarial_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 77 | `components/ontology/test/ai/obney/orc/ontology/ev7b_extraction_failure_retry_adversarial_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 78 | `components/ontology/test/ai/obney/orc/ontology/ev7b_extraction_failure_retry_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 79 | `components/ontology/test/ai/obney/orc/ontology/ev7c_extraction_stage_accounting_adversarial_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 80 | `components/ontology/test/ai/obney/orc/ontology/ev7c_extraction_stage_accounting_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 81 | `components/ontology/test/ai/obney/orc/ontology/ev7c_stage_failure_scope_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 82 | `components/ontology/test/ai/obney/orc/ontology/ev8_malformed_draft_review_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 83 | `components/ontology/test/ai/obney/orc/ontology/ev8_review_adversarial_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 84 | `components/ontology/test/ai/obney/orc/ontology/ev8r_source_pass_successful_reconciliation_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 85 | `components/ontology/test/ai/obney/orc/ontology/ev9a_catalog_behavior_provenance_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 86 | `components/ontology/test/ai/obney/orc/ontology/ev9a_catalog_behavior_snapshot_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 87 | `components/ontology/test/ai/obney/orc/ontology/ev9a_catalog_exclusion_validity_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 88 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_input_frontier_cache_version_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 89 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_input_frontier_field_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 90 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_producer_catalog_relationship_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 91 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_producer_exclusions_relationship_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 92 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_producers_relationship_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 93 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_requires_graph_ontology_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 94 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_requires_question_child_trace_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 95 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_requires_run_owned_question_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 96 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_requires_running_run_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 97 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_requires_settled_frontier_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 98 | `components/ontology/test/ai/obney/orc/ontology/ev9a_evaluation_requires_terminal_success_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 99 | `components/ontology/test/ai/obney/orc/ontology/ev9a_future_semantic_recipe_completion_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 100 | `components/ontology/test/ai/obney/orc/ontology/ev9a_producer_catalog_fields_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 101 | `components/ontology/test/ai/obney/orc/ontology/ev9a_producer_exclusion_fields_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 102 | `components/ontology/test/ai/obney/orc/ontology/ev9a_producer_fields_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 103 | `components/ontology/test/ai/obney/orc/ontology/ev9a_public_frontier_run_ownership_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 104 | `components/ontology/test/ai/obney/orc/ontology/ev9a_question_derivation_replay_read_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 105 | `components/ontology/test/ai/obney/orc/ontology/ev9a_question_derivation_requires_profiles_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 106 | `components/ontology/test/ai/obney/orc/ontology/ev9a_replay_command_identity_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 107 | `components/ontology/test/ai/obney/orc/ontology/ev9a_run_owned_question_catalog_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 108 | `components/ontology/test/ai/obney/orc/ontology/ev9a_structural_superset_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 109 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_complete_rejects_question_system_failure_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 110 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_complete_requires_claimed_producer_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 111 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_complete_requires_exact_focal_trace_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 112 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_complete_requires_incomplete_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 113 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_complete_requires_terminal_success_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 114 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_complete_requires_unique_resulting_evaluation_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 115 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_complete_success_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 116 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_progress_target_specific_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 117 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_integrity_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 118 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_replay_conflict_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 119 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_replay_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 120 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_requires_available_producer_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 121 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_requires_exact_focal_child_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 122 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_requires_nonterminal_trace_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 123 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_requires_producer_ownership_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 124 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_requires_question_ownership_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 125 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_requires_reservation_dimension_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 126 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_requires_running_run_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 127 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_requires_single_use_reservation_trace_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 128 | `components/ontology/test/ai/obney/orc/ontology/ev9b_intervention_start_success_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 129 | `components/ontology/test/ai/obney/orc/ontology/ev9b_semantic_recipe_changed_ledger_input_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 130 | `components/ontology/test/ai/obney/orc/ontology/ev9b_semantic_recipe_digest_collision_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 131 | `components/ontology/test/ai/obney/orc/ontology/ev9b_semantic_recipe_ledger_resolution_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 132 | `components/ontology/test/ai/obney/orc/ontology/ev9b_semantic_recipe_lifecycle_cas_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 133 | `components/ontology/test/ai/obney/orc/ontology/ev9c_automatic_close_success_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 134 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_catalog_digest_integrity_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 135 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_intervention_ownership_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 136 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_legacy_ordinary_child_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 137 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_rejects_question_system_failure_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 138 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_rejects_unrecovered_producer_input_intake_failure_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 139 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_rejects_unresolved_producer_input_intake_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 140 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_requires_completed_intervention_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 141 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_requires_exhausted_latest_catalog_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 142 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_requires_latest_evaluation_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 143 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_requires_no_claimed_producer_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 144 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_requires_no_verdict_improvement_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 145 | `components/ontology/test/ai/obney/orc/ontology/ev9c_close_requires_zero_new_distinct_concepts_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 146 | `components/ontology/test/ai/obney/orc/ontology/ev9c_frozen_exhaustion_invariant_integration_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 147 | `components/ontology/test/ai/obney/orc/ontology/ev9c_record_competency_question_producer_failure_requires_claimed_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 148 | `components/ontology/test/ai/obney/orc/ontology/ev9c_record_competency_question_producer_failure_requires_focal_lineage_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 149 | `components/ontology/test/ai/obney/orc/ontology/ev9c_record_competency_question_producer_failure_requires_same_run_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 150 | `components/ontology/test/ai/obney/orc/ontology/ev9c_record_competency_question_producer_failure_success_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 151 | `components/ontology/test/ai/obney/orc/ontology/ev9d_authorized_question_review_success_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 152 | `components/ontology/test/ai/obney/orc/ontology/ev9d_authorized_question_review_success_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 153 | `components/ontology/test/ai/obney/orc/ontology/ev9d_automatic_close_after_question_close_fence_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 154 | `components/ontology/test/ai/obney/orc/ontology/ev9d_evaluation_after_automatic_close_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 155 | `components/ontology/test/ai/obney/orc/ontology/ev9d_evaluation_after_question_close_fence_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 156 | `components/ontology/test/ai/obney/orc/ontology/ev9d_intervention_start_after_question_close_fence_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 157 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_decision_entity_creation_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 158 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_exact_replay_inspection_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 159 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_exact_replay_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 160 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_identity_replay_stable_invariant_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 161 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_rejects_question_system_failure_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 162 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_replay_mismatch_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 163 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_requires_authorized_reviewer_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 164 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_requires_no_claimed_producer_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 165 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_requires_nonblank_reason_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 166 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_requires_open_question_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 167 | `components/ontology/test/ai/obney/orc/ontology/ev9d_review_requires_unique_decision_identity_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 168 | `components/ontology/test/ai/obney/orc/ontology/ev9i_whole_question_intervention_evidence_integration_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 169 | `components/ontology/test/ai/obney/orc/ontology/ev9p1_attributed_relationship_draft_intake_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 170 | `components/ontology/test/ai/obney/orc/ontology/ev9p2_attributed_model_output_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 171 | `components/ontology/test/ai/obney/orc/ontology/ev9p3_producer_input_failure_recovery_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 172 | `components/ontology/test/ai/obney/orc/ontology/ev9p4_producer_input_ledger_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 173 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_composed_settlement_provenance_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 174 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_evaluation_command_authorization_registration_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 175 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_foreign_seed_ancestry_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 176 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_frontier_identity_cas_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 177 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_frozen_producer_input_frontier_contract_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 178 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_legacy_zero_role_seed_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 179 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_lifecycle_cas_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 180 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_missing_parent_seed_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 181 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_post_cutoff_attempt_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 182 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_role_map_integrity_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 183 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_settlement_completeness_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 184 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_settlement_ownership_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 185 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_settlement_retry_recovery_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 186 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_settlement_topology_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 187 | `components/ontology/test/ai/obney/orc/ontology/ev9p5_wrong_role_seed_regression_test.clj` | B | kept | 1 | builder: evolution-contract test |
| 188 | `components/orc-service/src/ai/obney/orc/orc_service/core/execution_budget.clj` | O | kept | 1 | ORC engine source |
| 189 | `components/orc-service/src/ai/obney/orc/orc_service/core/execution_result.clj` | O | kept | 1 | ORC engine source |
| 190 | `components/orc-service/src/ai/obney/orc/orc_service/core/trace_time.clj` | O | kept | 1 | ORC engine source |
| 191 | `components/orc-service/test/ai/obney/orc/orc_service/durable_result_parity_test.clj` | O | kept | 1 | ORC engine test |
| 192 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_dsl_code_judge_roundtrip_inspection_test.clj` | O | kept | 1 | ORC engine test |
| 193 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_import_fidelity_inspection_test.clj` | O | kept | 1 | ORC engine test |
| 194 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_inspection_test.clj` | O | kept | 1 | ORC engine test |
| 195 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_judge_definition_inspection_test.clj` | O | kept | 1 | ORC engine test |
| 196 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_judge_version_isolation_test.clj` | O | kept | 1 | ORC engine test |
| 197 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_leaf_tools_roundtrip_inspection_test.clj` | O | kept | 1 | ORC engine test |
| 198 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_published_recursive_execution_inspection_test.clj` | O | kept | 1 | ORC engine test |
| 199 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_researcher_default_judge_presence_inspection_test.clj` | O | kept | 1 | ORC engine test |
| 200 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_researcher_judge_attachment_inspection_test.clj` | O | kept | 1 | ORC engine test |
| 201 | `components/orc-service/test/ai/obney/orc/orc_service/ev4q_tool_caller_fidelity_inspection_test.clj` | O | kept | 1 | ORC engine test |
| 202 | `components/orc-service/test/ai/obney/orc/orc_service/headless_runtime_test.clj` | O | kept | 1 | ORC engine test |
| 203 | `components/orc-service/test/ai/obney/orc/orc_service/ordinary_delegate_nested_shared_llm_budget_test.clj` | O | kept | 1 | ORC engine test |
| 204 | `components/orc-service/test/ai/obney/orc/orc_service/ordinary_delegate_shared_llm_budget_contract_test.clj` | O | kept | 1 | ORC engine test |
| 205 | `components/orc-service/test/ai/obney/orc/orc_service/published_delegate_snapshot_test.clj` | O | kept | 1 | ORC engine test |
| 206 | `components/orc-service/test/ai/obney/orc/orc_service/published_node_configuration_contract_test.clj` | O | kept | 1 | ORC engine test |
| 207 | `components/orc-service/test/ai/obney/orc/orc_service/published_node_configuration_matrix_test.clj` | O | kept | 1 | ORC engine test |
| 208 | `components/orc-service/test/ai/obney/orc/orc_service/requested_execution_contract_test.clj` | O | kept | 1 | ORC engine test |
| 209 | `components/orc-service/test/ai/obney/orc/orc_service/requested_execution_start_or_join_sqlite_test.clj` | O | kept | 1 | ORC engine test |
| 210 | `components/orc-service/test/ai/obney/orc/orc_service/requested_execution_start_or_join_test.clj` | O | kept | 1 | ORC engine test |
| 211 | `components/orc-service/test/ai/obney/orc/orc_service/test_helpers_lifecycle_adversarial_test.clj` | O | kept | 1 | ORC engine test |
| 212 | `components/orc-service/test/ai/obney/orc/orc_service/test_helpers_lifecycle_test.clj` | O | kept | 1 | ORC engine test |
| 213 | `components/orc-service/test/ai/obney/orc/orc_service/trace_time_sqlite_test.clj` | O | kept | 1 | ORC engine test |
| 214 | `development/bench/living_description_demo_2026-06-09.md` | E | kept | 1 | ORC learning or benchmark evidence |
| 215 | `development/bench/living_description_demo_scenario-a_2026-06-08.edn` | E | kept | 1 | ORC learning or benchmark evidence |
| 216 | `development/bench/living_description_demo_scenario-a_2026-06-08.md` | E | kept | 1 | ORC learning or benchmark evidence |
| 217 | `development/bench/living_description_demo_scenario-b_2026-06-08.edn` | E | kept | 1 | ORC learning or benchmark evidence |
| 218 | `development/bench/living_description_demo_scenario-b_2026-06-08.md` | E | kept | 1 | ORC learning or benchmark evidence |
| 219 | `development/bench/living_description_demo_scenario-c_2026-06-08_run1.edn` | E | kept | 1 | ORC learning or benchmark evidence |
| 220 | `development/bench/living_description_demo_scenario-c_2026-06-08_run1.md` | E | kept | 1 | ORC learning or benchmark evidence |
| 221 | `development/bench/living_description_demo_scenario-c_2026-06-08_run2.edn` | E | kept | 1 | ORC learning or benchmark evidence |
| 222 | `development/bench/living_description_demo_scenario-c_2026-06-08_run2.md` | E | kept | 1 | ORC learning or benchmark evidence |
| 223 | `development/bench/living_description_demo_scenario-c_2026-06-09.edn` | E | kept | 1 | ORC learning or benchmark evidence |
| 224 | `development/bench/living_description_demo_scenario-c_2026-06-09.md` | E | kept | 1 | ORC learning or benchmark evidence |
| 225 | `development/bench/living_description_demo_scenario-c_2026-06-09_post-T2H-BAC.edn` | E | kept | 1 | ORC learning or benchmark evidence |
| 226 | `development/bench/living_description_demo_scenario-c_2026-06-09_post-T2H-BAC.md` | E | kept | 1 | ORC learning or benchmark evidence |
| 227 | `development/bench/ood-stress-results/2026-06-09_173213-classify-only/` | E | kept | 23 | ORC learning or benchmark evidence |
| 228 | `development/bench/predict_rlm_comparison/reports/fable-5-recursive/` | E | kept | 6 | ORC learning or benchmark evidence |
| 229 | `development/bench/predict_rlm_comparison/run/recursive/fable_all.clj` | E | kept | 1 | ORC learning or benchmark evidence |
| 230 | `development/bench/v04_sql_source_tools_live_verify.md` | E | kept | 1 | builder source-tool live evidence |
| 231 | `development/prototypes/` | B | kept | 5 | builder prototype (named WIPE_ME; keep as evidence, your call) |
| 232 | `development/src/bounded_onet_build.clj` | B | kept | 1 | builder live-verify or probe script |
| 233 | `development/src/gc11a_linking_value_prototype.clj` | B | kept | 1 | builder live-verify or probe script |
| 234 | `development/src/gc11a_linking_value_readback_verify.clj` | B | kept | 1 | builder live-verify or probe script |
| 235 | `development/src/gm1_gate_a_lean.clj` | B | kept | 1 | builder live-verify or probe script |
| 236 | `development/src/gm1_gate_a_runner.clj` | B | kept | 1 | builder live-verify or probe script |
| 237 | `development/src/gm1_gate_b_lean.clj` | B | kept | 1 | builder live-verify or probe script |
| 238 | `development/src/gm1_gate_b_runner.clj` | B | kept | 1 | builder live-verify or probe script |
| 239 | `development/src/gm1_graph_context_prototype.clj` | B | kept | 1 | builder live-verify or probe script |
| 240 | `development/src/graph_inspect.clj` | B | kept | 1 | builder live-verify or probe script |
| 241 | `development/src/iso_accretion_verify.clj` | B | kept | 1 | builder live-verify or probe script |
| 242 | `development/src/iso_source_verify.clj` | B | kept | 1 | builder live-verify or probe script |
| 243 | `development/src/living_description_demo.clj` | E | kept | 1 | ORC learning or evaluation script |
| 244 | `development/src/ms1_decode.clj` | B | kept | 1 | builder live-verify or probe script |
| 245 | `development/src/non_rlm_judge_live_verify.clj` | E | kept | 1 | ORC learning or evaluation script |
| 246 | `development/src/pf4_survey_probe.clj` | B | kept | 1 | builder live-verify or probe script |
| 247 | `development/src/reconcile_replay.clj` | B | kept | 1 | builder live-verify or probe script |
| 248 | `development/src/scale1_jvm_colbert_index_witness.clj` | B | kept | 1 | builder live-verify or probe script |
| 249 | `development/src/sio_baseline_capture.clj` | E | kept | 1 | ORC learning or evaluation script |
| 250 | `development/src/sla3_live_qa.clj` | E | kept | 1 | ORC learning or evaluation script |
| 251 | `development/src/v04_sql_source_tools_live_verify.clj` | B | kept | 1 | builder live-verify or probe script |
| 252 | `development/src/verify_cache_reuse.clj` | E | kept | 1 | ORC learning or evaluation script |
| 253 | `docs/build-timeline/grill-sessions/ev7-attributed-extraction-dossier.md` | D | kept | 1 | build history or research document |
| 254 | `docs/build-timeline/grill-sessions/ev8-draft-quarantine-review-dossier.md` | D | kept | 1 | build history or research document |
| 255 | `docs/build-timeline/grill-sessions/ev9c-automatic-close-reachability-dossier.md` | D | kept | 1 | build history or research document |
| 256 | `docs/build-timeline/grill-sessions/ev9c-producer-refusal-dossier.md` | D | kept | 1 | build history or research document |
| 257 | `docs/build-timeline/grill-sessions/ev9p-durable-producer-input-attribution.md` | D | kept | 1 | build history or research document |
| 258 | `docs/build-timeline/grill-sessions/general-evolver-lifecycle-and-readiness.md` | D | kept | 1 | build history or research document |
| 259 | `docs/build-timeline/grill-sessions/identity-stability-keying-gate.md` | D | kept | 1 | build history or research document |
| 260 | `docs/build-timeline/grill-sessions/ontology-evolution-direction.md` | D | kept | 1 | build history or research document |
| 261 | `docs/build-timeline/grill-sessions/scale-regroup-grill.md` | D | kept | 1 | build history or research document |
| 262 | `docs/build-timeline/handoff-plan/2026-06-18-rlm-finalization-RF5-handoff.md` | D | kept | 1 | build history or research document |
| 263 | `docs/build-timeline/handoff-plan/2026-06-23-eb12-S1-a1-build-harness-handoff.md` | D | kept | 1 | build history or research document |
| 264 | `docs/build-timeline/handoff-plan/CONNECT-3d-canonical-uri-reconciliation-HANDOFF.md` | D | kept | 1 | build history or research document |
| 265 | `docs/build-timeline/handoff-plan/EV-1-minting-revision-pointer-HANDOFF.md` | D | kept | 1 | build history or research document |
| 266 | `docs/build-timeline/handoff-plan/EV-2-durable-keying-proposal-HANDOFF.md` | D | kept | 1 | build history or research document |
| 267 | `docs/build-timeline/handoff-plan/EV-3-carry-forward-and-abstention-HANDOFF.md` | D | kept | 1 | build history or research document |
| 268 | `docs/build-timeline/handoff-plan/EV-3A-reconciliation-schema-fidelity-HANDOFF.md` | D | kept | 1 | build history or research document |
| 269 | `docs/build-timeline/handoff-plan/EV-3B-pre-extract-keying-gate-HANDOFF.md` | D | kept | 1 | build history or research document |
| 270 | `docs/build-timeline/handoff-plan/EV-3C-source-pass-ownership-HANDOFF.md` | D | kept | 1 | build history or research document |
| 271 | `docs/build-timeline/handoff-plan/EV-3D-server-owned-prior-HANDOFF.md` | D | kept | 1 | build history or research document |
| 272 | `docs/build-timeline/handoff-plan/EV-3E-server-owned-landed-types-HANDOFF.md` | D | kept | 1 | build history or research document |
| 273 | `docs/build-timeline/handoff-plan/EV-3F-minting-revision-keying-HANDOFF.md` | D | kept | 1 | build history or research document |
| 274 | `docs/build-timeline/handoff-plan/EV-4-canonical-run-evolution-start-and-trace-link-HANDOFF.md` | D | kept | 1 | build history or research document |
| 275 | `docs/build-timeline/handoff-plan/EV-4-concurrent-ontology-start-or-join-HANDOFF.md` | D | kept | 1 | build history or research document |
| 276 | `docs/build-timeline/handoff-plan/EV-4P-published-delegate-snapshot-fidelity-HANDOFF.md` | D | kept | 1 | build history or research document |
| 277 | `docs/build-timeline/handoff-plan/EV-4Q-published-node-configuration-fidelity-HANDOFF.md` | D | kept | 1 | build history or research document |
| 278 | `docs/build-timeline/handoff-plan/EV-4R-durable-requested-execution-start-or-join-HANDOFF.md` | D | kept | 1 | build history or research document |
| 279 | `docs/build-timeline/handoff-plan/EV-4R-missing-version-rejection-HANDOFF.md` | D | kept | 1 | build history or research document |
| 280 | `docs/build-timeline/handoff-plan/EV-5A-cancellation-command-identity-HANDOFF.md` | D | kept | 1 | build history or research document |
| 281 | `docs/build-timeline/handoff-plan/EV-5A-linked-terminal-foundation-HANDOFF.md` | D | kept | 1 | build history or research document |
| 282 | `docs/build-timeline/handoff-plan/EV-5A-timeout-crash-recovery-HANDOFF.md` | D | kept | 1 | build history or research document |
| 283 | `docs/build-timeline/handoff-plan/EV-5B-confirmed-fragmentation-precedence-HANDOFF.md` | D | kept | 1 | build history or research document |
| 284 | `docs/build-timeline/handoff-plan/EV-5B-exit-evaluation-cycle-zero-boundary-HANDOFF.md` | D | kept | 1 | build history or research document |
| 285 | `docs/build-timeline/handoff-plan/EV-5B-missing-mandatory-stage-HANDOFF.md` | D | kept | 1 | build history or research document |
| 286 | `docs/build-timeline/handoff-plan/EV-5B-reactive-unlanded-source-exit-HANDOFF.md` | D | kept | 1 | build history or research document |
| 287 | `docs/build-timeline/handoff-plan/EV-5B-terminal-exit-evaluation-dispatch-HANDOFF.md` | D | kept | 1 | build history or research document |
| 288 | `docs/build-timeline/handoff-plan/EV-5B-unlanded-source-requires-running-HANDOFF.md` | D | kept | 1 | build history or research document |
| 289 | `docs/build-timeline/handoff-plan/EV-5B-unlinked-and-in-flight-not-ready-HANDOFF.md` | D | kept | 1 | build history or research document |
| 290 | `docs/build-timeline/handoff-plan/EV-6-shared-budget-and-native-cq-retick-HANDOFF.md` | D | kept | 1 | build history or research document |
| 291 | `docs/build-timeline/handoff-plan/EV-6A-duplicate-budget-and-correlation-HANDOFF.md` | D | kept | 1 | build history or research document |
| 292 | `docs/build-timeline/handoff-plan/EV-6B-reservation-identity-and-replay-HANDOFF.md` | D | kept | 1 | build history or research document |
| 293 | `docs/build-timeline/handoff-plan/EV-6P-ordinary-delegate-shared-budget-HANDOFF.md` | D | kept | 1 | build history or research document |
| 294 | `docs/build-timeline/handoff-plan/EV-7A-durable-container-selection-and-attempt-HANDOFF.md` | D | kept | 1 | build history or research document |
| 295 | `docs/build-timeline/handoff-plan/EV-7B-extraction-failure-retry-and-refusal-HANDOFF.md` | D | kept | 1 | build history or research document |
| 296 | `docs/build-timeline/handoff-plan/EV-7B-pre-attempt-stage-failure-HANDOFF.md` | D | kept | 1 | build history or research document |
| 297 | `docs/build-timeline/handoff-plan/EV-7C-extraction-stage-accounting-HANDOFF.md` | D | kept | 1 | build history or research document |
| 298 | `docs/build-timeline/handoff-plan/EV-8-draft-quarantine-and-review-cases-HANDOFF.md` | D | kept | 1 | build history or research document |
| 299 | `docs/build-timeline/handoff-plan/EV-8R-nonpending-replay-no-empty-transaction-HANDOFF.md` | D | kept | 1 | build history or research document |
| 300 | `docs/build-timeline/handoff-plan/EV-8R-source-pass-successful-reconciliation-HANDOFF.md` | D | kept | 1 | build history or research document |
| 301 | `docs/build-timeline/handoff-plan/EV-9A-future-semantic-recipe-completion-HANDOFF.md` | D | kept | 1 | build history or research document |
| 302 | `docs/build-timeline/handoff-plan/EV-9A-run-owned-question-and-producer-catalog-HANDOFF.md` | D | kept | 1 | build history or research document |
| 303 | `docs/build-timeline/handoff-plan/EV-9B-complete-success-HANDOFF.md` | D | kept | 1 | build history or research document |
| 304 | `docs/build-timeline/handoff-plan/EV-9B-exact-start-replay-HANDOFF.md` | D | kept | 1 | build history or research document |
| 305 | `docs/build-timeline/handoff-plan/EV-9B-semantic-recipe-live-carry-forward-HANDOFF.md` | D | kept | 1 | build history or research document |
| 306 | `docs/build-timeline/handoff-plan/EV-9B-start-success-HANDOFF.md` | D | kept | 1 | build history or research document |
| 307 | `docs/build-timeline/handoff-plan/EV-9C-automatic-close-cycle-zero-boundary-HANDOFF.md` | D | kept | 1 | build history or research document |
| 308 | `docs/build-timeline/handoff-plan/EV-9C-automatic-close-success-HANDOFF.md` | D | kept | 1 | build history or research document |
| 309 | `docs/build-timeline/handoff-plan/EV-9C-close-unresolved-producer-input-at-focal-cutoff-HANDOFF.md` | D | kept | 1 | build history or research document |
| 310 | `docs/build-timeline/handoff-plan/EV-9C-record-producer-failure-success-HANDOFF.md` | D | kept | 1 | build history or research document |
| 311 | `docs/build-timeline/handoff-plan/EV-9C-remove-producer-refusal-field-HANDOFF.md` | D | kept | 1 | build history or research document |
| 312 | `docs/build-timeline/handoff-plan/EV-9D-authorized-question-review-success-HANDOFF.md` | D | kept | 1 | build history or research document |
| 313 | `docs/build-timeline/handoff-plan/EV-9D-evaluate-after-question-close-fence-HANDOFF.md` | D | kept | 1 | build history or research document |
| 314 | `docs/build-timeline/handoff-plan/EV-9D-exact-question-review-replay-HANDOFF.md` | D | kept | 1 | build history or research document |
| 315 | `docs/build-timeline/handoff-plan/EV-9D-start-after-question-close-fence-HANDOFF.md` | D | kept | 1 | build history or research document |
| 316 | `docs/build-timeline/handoff-plan/EV-9P1-attributed-relationship-draft-intake-HANDOFF.md` | D | kept | 1 | build history or research document |
| 317 | `docs/build-timeline/handoff-plan/EV-9P2-attributed-model-output-and-candidate-axiom-inputs-HANDOFF.md` | D | kept | 1 | build history or research document |
| 318 | `docs/build-timeline/handoff-plan/EV-9P3-bounded-intake-failure-and-immutable-recovery-HANDOFF.md` | D | kept | 1 | build history or research document |
| 319 | `docs/build-timeline/handoff-plan/EV-9P4-canonical-producer-input-ledger-HANDOFF.md` | D | kept | 1 | build history or research document |
| 320 | `docs/build-timeline/handoff-plan/EV-9P5-frozen-producer-input-frontier-HANDOFF.md` | D | kept | 1 | build history or research document |
| 321 | `docs/build-timeline/handoff-plan/GC-1-canonical-uri-minting-handoff.md` | D | kept | 1 | build history or research document |
| 322 | `docs/build-timeline/handoff-plan/GC-10-cross-source-key-grain-alignment-handoff.md` | D | kept | 1 | build history or research document |
| 323 | `docs/build-timeline/handoff-plan/GC-11a-carry-linking-key-values-handoff.md` | D | kept | 1 | build history or research document |
| 324 | `docs/build-timeline/handoff-plan/GC-11b-linking-key-spine-handoff.md` | D | kept | 1 | build history or research document |
| 325 | `docs/build-timeline/handoff-plan/GC-11c-cq-gate-traversal-acceptance-handoff.md` | D | kept | 1 | build history or research document |
| 326 | `docs/build-timeline/handoff-plan/GC-2-bound-cross-container-relating-handoff.md` | D | kept | 1 | build history or research document |
| 327 | `docs/build-timeline/handoff-plan/GC-3-measurement-and-graph-health-handoff.md` | D | kept | 1 | build history or research document |
| 328 | `docs/build-timeline/handoff-plan/GC-4-persistent-store-scale-handoff.md` | D | kept | 1 | build history or research document |
| 329 | `docs/build-timeline/handoff-plan/GC-5-acceptance-connected-graph-b-handoff.md` | D | kept | 1 | build history or research document |
| 330 | `docs/build-timeline/handoff-plan/GC-6-shared-discovered-vocabulary-handoff.md` | D | kept | 1 | build history or research document |
| 331 | `docs/build-timeline/handoff-plan/GC-7-bound-reconcile-and-extract-scale-handoff.md` | D | kept | 1 | build history or research document |
| 332 | `docs/build-timeline/handoff-plan/GC-8-model-extract-authoring-timeout-handoff.md` | D | kept | 1 | build history or research document |
| 333 | `docs/build-timeline/handoff-plan/GC-9-cap-passthrough-handoff.md` | D | kept | 1 | build history or research document |
| 334 | `docs/build-timeline/handoff-plan/GM-1-graph-context-into-model-handoff.md` | D | kept | 1 | build history or research document |
| 335 | `docs/build-timeline/handoff-plan/MC-0-land-fixes-with-tests-handoff.md` | D | kept | 1 | build history or research document |
| 336 | `docs/build-timeline/handoff-plan/MC-1-uniform-container-contract-handoff.md` | D | kept | 1 | build history or research document |
| 337 | `docs/build-timeline/handoff-plan/MC-2-excel-specialist-conforms-handoff.md` | D | kept | 1 | build history or research document |
| 338 | `docs/build-timeline/handoff-plan/MC-3-sql-specialist-conforms-handoff.md` | D | kept | 1 | build history or research document |
| 339 | `docs/build-timeline/handoff-plan/MC-4-consumers-container-agnostic-handoff.md` | D | kept | 1 | build history or research document |
| 340 | `docs/build-timeline/handoff-plan/MC-5-extract-multi-container-handoff.md` | D | kept | 1 | build history or research document |
| 341 | `docs/build-timeline/handoff-plan/MC-6-within-source-relating-handoff.md` | D | kept | 1 | build history or research document |
| 342 | `docs/build-timeline/handoff-plan/SIO-1-missing-required-scalar-HANDOFF.md` | D | kept | 1 | build history or research document |
| 343 | `docs/build-timeline/handoff-plan/SIO-1-selected-structured-output-pin-HANDOFF.md` | D | kept | 1 | build history or research document |
| 344 | `docs/build-timeline/handoff-plan/UP-1-current-orc-main-reconciliation-HANDOFF.md` | D | kept | 1 | build history or research document |
| 345 | `docs/build-timeline/handoff-plan/general-evolver-alignment-and-checkpoints.md` | D | kept | 1 | build history or research document |
| 346 | `docs/build-timeline/issues/delta-dedup/` | D | kept | 4 | build history or research document |
| 347 | `docs/build-timeline/issues/entity-scope-and-novelty/` | D | kept | 5 | build history or research document |
| 348 | `docs/build-timeline/issues/evolutionary-docs/` | D | kept | 5 | build history or research document |
| 349 | `docs/build-timeline/issues/graph-memory-efficiency/` | D | kept | 6 | build history or research document |
| 350 | `docs/build-timeline/issues/identity-keying-gate/` | D | kept | 24 | build history or research document |
| 351 | `docs/build-timeline/issues/mapeach-delegate-leaf-loses-writes.md` | D | kept | 1 | build history or research document |
| 352 | `docs/build-timeline/issues/mc6-cross-container-edges-unbounded.md` | D | kept | 1 | build history or research document |
| 353 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-1-canonical-uri-minting.md` | D | kept | 1 | build history or research document |
| 354 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-10-cross-source-key-grain-alignment.md` | D | kept | 1 | build history or research document |
| 355 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-11a-carry-linking-key-values.md` | D | kept | 1 | build history or research document |
| 356 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-11b-linking-key-spine.md` | D | kept | 1 | build history or research document |
| 357 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-11c-cq-gate-traversal-acceptance.md` | D | kept | 1 | build history or research document |
| 358 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-11d-entity-resolver-backup.md` | D | kept | 1 | build history or research document |
| 359 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-12-incremental-embed.md` | D | kept | 1 | build history or research document |
| 360 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-2-bound-cross-container-relating.md` | D | kept | 1 | build history or research document |
| 361 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-3-measurement-and-graph-health.md` | D | kept | 1 | build history or research document |
| 362 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-4-persistent-store-scale.md` | D | kept | 1 | build history or research document |
| 363 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-5-acceptance-connected-graph-b.md` | D | kept | 1 | build history or research document |
| 364 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-6-shared-discovered-vocabulary.md` | D | kept | 1 | build history or research document |
| 365 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-7-bound-reconcile-and-extract-scale.md` | D | kept | 1 | build history or research document |
| 366 | `docs/build-timeline/issues/multi-container-graph-correctness/GC-8-model-extract-authoring-timeout.md` | D | kept | 1 | build history or research document |
| 367 | `docs/build-timeline/issues/multi-container-graph-correctness/README.md` | D | kept | 1 | build history or research document |
| 368 | `docs/build-timeline/issues/multi-container-ingestion/` | D | kept | 9 | build history or research document |
| 369 | `docs/build-timeline/issues/ontology-direction-audit.md` | D | kept | 1 | build history or research document |
| 370 | `docs/build-timeline/issues/ontology-evolution-contract/` | D | kept | 42 | build history or research document |
| 371 | `docs/build-timeline/issues/ontology-evolver-surface-distillation.md` | D | kept | 1 | build history or research document |
| 372 | `docs/build-timeline/issues/pipeline-map/` | D | kept | 4 | build history or research document |
| 373 | `docs/build-timeline/issues/progress-watchdog/` | D | kept | 1 | build history or research document |
| 374 | `docs/build-timeline/issues/reconcile-dedup-correctness/` | D | kept | 7 | build history or research document |
| 375 | `docs/build-timeline/issues/s20-orientation-card-cache-failure.md` | D | kept | 1 | build history or research document |
| 376 | `docs/build-timeline/issues/scale-regroup/` | D | kept | 5 | build history or research document |
| 377 | `docs/build-timeline/issues/survey-hang-root-cause.md` | D | kept | 1 | build history or research document |
| 378 | `docs/build-timeline/issues/survey-write-conformance/` | D | kept | 2 | build history or research document |
| 379 | `docs/build-timeline/issues/system-split/` | D | kept | 7 | build history or research document |
| 380 | `docs/build-timeline/issues/tp1-reconcile-landing/` | D | kept | 4 | build history or research document |
| 381 | `docs/build-timeline/issues/uri-spine-unification/` | D | kept | 6 | build history or research document |
| 382 | `docs/build-timeline/live-verify/EV-9I-safe-namespace-manifest.edn` | B | kept | 1 | builder live-verify fixture |
| 383 | `docs/build-timeline/prd/cross-source-identity-spine.md` | D | kept | 1 | build history or research document |
| 384 | `docs/build-timeline/prd/entity-scope-and-novelty.md` | D | kept | 1 | build history or research document |
| 385 | `docs/build-timeline/prd/ev9p-durable-producer-input-attribution.md` | D | kept | 1 | build history or research document |
| 386 | `docs/build-timeline/prd/identity-keying-gate-and-carry-forward.md` | D | kept | 1 | build history or research document |
| 387 | `docs/build-timeline/prd/multi-container-graph-correctness.md` | D | kept | 1 | build history or research document |
| 388 | `docs/build-timeline/prd/ontology-evolution-contract.md` | D | kept | 1 | build history or research document |
| 389 | `docs/build-timeline/prd/reconcile-dedup-correctness.md` | D | kept | 1 | build history or research document |
| 390 | `docs/build-timeline/prd/scale-localized-graph-and-declared-grain.md` | D | kept | 1 | build history or research document |
| 391 | `docs/build-timeline/prd/tp1-delta-scope-reconcile-landing.md` | D | kept | 1 | build history or research document |
| 392 | `docs/build-timeline/spec-integrated-build-loop.md` | D | kept | 1 | build history or research document |
| 393 | `docs/research/` | D | kept | 7 | build history or research document |
| 394 | `hs_err_pid35843.log` | - | excluded | - | JVM crash log, transient |
| 395 | `specs/mcp-client.allium` | O | kept | 1 | ORC engine spec |

## Changed tracked files (74, all modified)

| Area | Files |
|---|---|
| `components/ontology` | 23 |
| `components/orc-service` | 22 |
| `components/mcp-sheet-builder` | 8 |
| `components/llm` | 3 |
| `AGENTS.md` | 1 |
| `CONTEXT.md` | 1 |
| `components/evaluation` | 1 |
| `deps.edn` | 1 |
| `development/bench` | 1 |
| `development/src` | 1 |
| `docs/ARCHITECTURE.md` | 1 |
| `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md` | 1 |
| `docs/DSCLOJ-MIGRATION.md` | 1 |
| `docs/DSL-REFERENCE.md` | 1 |
| `docs/EVENT-STORE-PATTERNS.md` | 1 |
| `docs/MCP-SHEET-BUILDER-GUIDE.md` | 1 |
| `docs/ORC-SERVICE-GUIDE.md` | 1 |
| `docs/build-timeline` | 1 |
| `specs/COVERAGE.md` | 1 |
| `specs/llm.allium` | 1 |
| `specs/ontology.allium` | 1 |
| `specs/orc-service.allium` | 1 |

The full list is the tracked patch, committed first as-is.

## Source data outside any repository

`SOURCE-DATA-MANIFEST.tsv` records the path, size and SHA-256 of graph B's source files (53 files, 114.1 MB). **`~/Downloads/output.db` (the SQLite source, named by 21 builder references) is missing from this machine;** a Spotlight search and a direct search found it nowhere. No data is committed.

