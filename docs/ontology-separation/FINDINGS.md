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
