# Findings during the separation

This file records current behaviour observed while working the slices. The frozen oracle and goldens capture each behaviour, so behaviour preservation applies unless a decision says otherwise.

## From slice 21 (learning oracle)

1. **A wholesale write over a claim-backed target replaces its Living Description until the next claim decision.** Scenario G, tree class `t1`: a wholesale body becomes current at version 9, and the next claim delta re-assembles the description from claims at version 10. Wholesale tree-class writes come from seeding. Re-seeding an existing tenant would therefore temporarily replace learned descriptions.
   - **Preserved exactly as today.** The invariant `LivingDescriptionIsDerived` was reworded to describe this behaviour. It is not a design change.
2. **The first claim on a target that only has a wholesale body discards the body's content.** Scenario G, `fp-mixed`.
   - The consolidator avoids this by backfilling first. A direct claim-delta write does not.
   - This is consistent with the derived view, and preserved.
3. **Legacy backfill loses evidence strength.** Scenario B: strengths and weaknesses with a confidence and an evidence count of 6 and 4 become candidate claims at the initial support of 2, with no evidence basis. Preserved: changing it is a learning change.
4. **Episode lists grow and repeat.**
   - Each consolidation attaches the whole evidence window to every delta.
   - A single contradict appends every window episode but lowers support by only 1.
   - Repeated supports re-file earlier episodes.

   Preserved. This bears on graph node size (G5, E18).
5. **A completion record with no tree fingerprint produces no enrichment.** This is documented behaviour, and preserved.

**Not captured by slice 21:**
- The embedding path of a domain-family birth description. Loading the embedding model is out of scope; embeddings move to the library's derived index under D11.
- The real occurrence-recording command. Its verdict event was appended in the shape the handler produces.
- The full seed corpus. A representative subset was captured.

## From slice 21b (behaviour goldens)

1. **Family exclusion in description search depends on row order.** The exclusion answer is cached per target, and only tree-class rows count as family candidates. If a family's tree-fingerprint row precedes its tree-class row, the family is not excluded. The golden's fixture constructs that order; whether production indexes produce it is unverified.
   - Preserved, and pinned by the golden.
   - Flagged as a code-bug candidate against the "families are never a ranking candidate" obligation, as a follow-up after the separation.
2. **Walk-down sends a different reranker call from top-level classification:** no existing domain labels, and the intent text reused as the query. Preserved; likely intentional.
3. **Mint identities differ by kind.** A plain behaviour mint takes a random identity. A domain-family mint takes a deterministic name-derived identity. Preserved.

## From slice 34 (A1, tree profiles, static vocabulary initialisation)

1. **The orc-service input-identity contract test fails on the port itself.** It fails 6 assertions, `[:strict Empty label branch]` at `input_identity_contract_test.clj:93`, with the same output on the untouched port and on the arc branch. It is unrelated to the ontology.
   - `poly test brick:orc-service` stops at this namespace, so the brick never runs to completion.
   - The final integrated gate must treat it as a known port failure, or it must be fixed upstream first.
2. **The in-memory static vocabulary is live and stays.** The evaluation classifier, neighbourhood expansion, hybrid search and the concept-graph fallbacks read it. Only the command that wrote it into the store is gone.
3. **`detect-embedding-fields` keeps the field-analyzer workflow.** Its model-driven mode runs that workflow, and the feature-branch builder calls both modes.
4. **Export no longer contains tree profiles or node experiences.** Both came only from the deleted tree-profile and node-pattern commands.
5. **orc-sessions breaks when its pin moves.** It has an end-to-end test that sends the deleted tree-weakness command, and it uses `build-ontology-context` and `format-context-for-llm`. Slice 39 handles this.
6. **The ontology-service `deps.edn` may still carry dependencies only A1 used,** such as SQLite and CSV. Slice 36 reviews them.

## From slice 20 + 34 merge

1. **A lint gap in my slice 21 inspection.** The oracle capture files carried 60 comment-policy violations. My slice 21 inspection did not run the repository lint, and slice 34 found the violations.
   - Fixed by moving the comments into scenario docstrings. The scenario code, coverage sets and fixtures are unchanged, verified by a code diff and a per-scenario coverage comparison.
   - Every later inspection runs `sh scripts/lint.sh` on the merged tree.
