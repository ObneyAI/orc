# Behaviour preservation

The separation moves ORC's graph, search and index work into the library without changing what ORC does. ORC behaviour is identical before and after, except for the decided changes listed below. Any other observed difference is a defect, and the slice that caused it does not land.

## Must stay identical, and the harness that proves it

| Behaviour | Proof | Slice |
|---|---|---|
| Assembled Living Descriptions and claim sets, including the exact summary text that R-Inject and the claim-holdout arm parse | E13: replay of frozen fixture logs compared field for field with the frozen old-fold outputs, on both the replay path and the live write path | 21 (freeze), 26, 27, 28 |
| Claim operations: add, support, contradict, edit, retirement at exhausted support, authored validation, enforcement | The existing claim suites, run unchanged against the learning ontology; E13 | 27, 28 |
| Stale-decision refusal (claim-set version) | Existing refusal tests; E14 (ORC part) | 27 |
| Classification outcomes: assignment, deferral, walk-down, domain-family landing, minting and covered-seed protection | Existing classifier and domain-family suites, with fixed reranker fakes; the domain-penalty cell fixtures | 21b, 29, 30 |
| Domain-family "nearest" ranking | A parity test comparing the old hybrid search with library search at the same settings (decay 0.6, depth 2, minimum similarity 0, default weights) | 21b, 23, 30 |
| R-Inject rendering for a given classifier payload | Golden prepend snapshots captured before the change, compared byte for byte | 21b, 35 |
| Harvest: ancestor walk, worked-pattern ranking, harvested mint | Existing harvest suites; harvest-body parity on fixtures | 21b, 30 |
| Consolidation triggering, budgets and outcomes | Existing consolidation suites, unchanged | 27, 33 |
| Judges and the learning-judge switch | Existing evaluation suites; legacy switch events replay | 20, 22 |
| Description search rankings | A ranking-parity test on fixtures (ColBERT companion against the old service) | 21b, 24, 31 |
| Replay of existing learning history under old event names | E17: identical read models, claim-set versions and compare-and-set outcomes | 21, 22 |

## Decided behaviour changes

Each change below comes from a recorded decision, and each has a proving experiment.

| Change | Decision | Proof |
|---|---|---|
| A saved researcher node that set `:context` now auto-classifies. Nothing else about it changes. | D5 | E19 |
| The description index is per tenant. It was previously shared across tenants, which was a defect. | D11 | E9 |
| A newly written or minted description is searchable on the next search. Previously it became searchable after a threshold or timer rebuild. | D11 | E15 |
| A retrieval signal that fails is reported, never dropped silently. ORC's description search uses one signal, late interaction, so there is no other signal a partial search could keep. With no description index in the context the search finds nothing, as before, and classification takes its cold path. When the signal itself fails, the search fails and `classify-task` throws, as any classifier exception does: the node is not classified. Before, a failing ColBERT signal silently narrowed the search to the graph and embedding signals. What the classifier should do instead is an end-of-arc question (DECISIONS). | Signal failure | E12 |
| The tree-profile system, A1 builder, static vocabulary initialisation and dead groups are removed. Nothing in production used them. | D6, D7 | Re-grep record; tests |
| A domain family whose birth description cannot be embedded is still created, with its description. A search of the families by meaning then fails loudly, naming the embedding signal, until the embedder works. Previously the mint was refused. | D11 | `rs3_domain_child_birth_test` (slice 30c) |
| The nearest-family search for the merge judge matches the would-be family against each family's full description (its birth description and its learned claims), on the ColBERT add-on, instead of the birth description alone. Measured before keeping it (prototypes/31d-family-search-measurement.md). On 708 queries against 40 families, the right family is ranked first 97.9% of the time against 91.8% today, and the worst rank falls from 19 to 6. | Found after slice 30c | Slice 31d tests; the measurement |
| Hybrid search fuses the graph and embedding signals alone. It loses its ColBERT signal, which no production caller used (sormo asks for the embedding signal alone). A request that names the `:colbert` signal, a ColBERT index or a ColBERT weight gets the results it got whenever the ColBERT service was absent. The result no longer carries `:colbert-results` or `:colbert-rank`, and the default signals are `#{:graph :embedding}`. | Found while planning slice 31 (dead code) | `no_colbert_service_test` (slice 24) |
| Each orc-dev start gets its own store id and its own derived indexes, removed when it stops, because its event store is in memory. Configured values are used and kept. Before, every start reused one store id and one index directory, which broke the rule that a store id names one event store. The fault was never visible: a fresh store always declares the learning ontology first, and that rebuilds every index. | Found while planning slice 24 | `orc_dev_ontology_context_test` (slice 24) |
| A consolidation whose write loses the race to a concurrent claim decision is still refused, and then reflects once more over the fresh claim set: one extra model call at most. Refused again, it stays refused, as before. It never resends deltas reasoned over the old claim set. | The approved plan ("in-flight consolidations: refused and retried"); RefusedConsolidationRunsOnceMore | `learning_cutover_before_decisions_test` (slice 33b) |
| An index directory in another format is not read: colbert-service's layout, an earlier library format, or a foreign or unreadable directory. The library keys each index directory by its storage format and builds a fresh index beside the old one on the first catch-up, so a search returns current results. colbert-service failed loudly on such a directory. | D1, D11 | Library `late_interaction_more_test`: `an-edn-era-directory-is-never-read` |
| The `:colbert/search-performed` and `:colbert/rerank-performed` audit events are gone with the colbert commands. No production path sent those commands. The domain penalty called the rerank function, and its result carries the query-truncation report as metadata, as before. | D1 | `domain_penalty_real_encoder_test`: `the-rerank-result-reports-whether-the-query-was-truncated` |
| A learning read that names a uuid target by its text form finds the target, as the uuid itself does. Main found nothing under the text form. Both spellings give one URI in the learning ontology; the write side already refuses a target whose history is recorded under another spelling. No exercised path depends on the difference: in the parity runs every prompt and learned state matched. | Decision 11 | Library `normalize-id`; parity tiers 1 and 2a (9 and 13 such reads) |

## Changes that only appear to change behaviour

**The nearest-families golden records the search's fused list, without ranks.**
- Nearest families is one library `search` (O5b) instead of `expand`, a late-interaction search and `fuse`.
- The golden harness recorded `fuse`'s output (`:uri`, `:score`, `:ranks`); it now records `search`'s results, which carry `:uri` and `:score` but no `:ranks`.
- Checked before the change: for both calls the search returns the same four URIs with identical scores as the old fused list, both family answers equal the golden, and the recorded calls are equal. Only the eight `:ranks` entries were removed from the golden.

**A description with a blank summary is no longer a search document.**
- The old reindex indexed every current body's `:summary`, with an empty one as `""`.
- The library's index never indexes blank text.
- No real writer produces one:
  - The claim path's assembled summary is never blank; an empty body gets a placeholder sentence.
  - A blank wholesale summary has no text a query could match.
- The parity world records none, and the change is listed here so a later reader is not surprised.

**RRF fusion weights now take effect.** The only live hybrid-search caller, domain-family "nearest", passes no weights and so uses the default of 1.0. Its results are unchanged. The callers that did pass weights are dead and are removed (slice 36).

**The domain penalty's embedding backend embeds through the library's `embed-djl` companion, and compares and fuses with the library's functions (slice 23b).** Each part was measured before the change:
- The companion, called one text at a time, gives vectors bit-identical to ORC's DJL code, including on a 4,740-character text. ORC calls it one text at a time.
- A blank text still has no vector, and a text whose embedding fails still has none (logged with mulog instead of printed).
- The library's cosine is bit-identical on every golden. It clamps to [-1, 1] and rounds differently in the last bits: on a real-model run of the penalty over 4 candidates, 2 tasks and both backends, the records are identical except for 120 numbers that differ by at most 1.6e-15, with the same candidates in the same order. Vectors it cannot compare give 0.0, as ORC's zero-vector rule did.
- The bundle's fused scores are bit-identical. A fused tie goes to the better fit, which is what ORC's order gave for up to 8 candidates; beyond 8 ORC's order was a hash map's, and is now this rule.
- The companion caps a text at 8,000 characters before tokenising, and the tokeniser truncates at its token limit first for ordinary text.

## Library behaviour

These changes are visible to other users of the library and are agreed in Step 0:
- embeddings move off concepts into a derived index
- revisions advance once per append
- unknown keys are rejected
- import options are added, with the defaults keeping today's stored outcomes; every import result now reports conflicts, deleted URIs and redirects
- a re-import of a renamed or merged URI lands on the surviving concept, instead of creating a duplicate at the old URI (D3)
- `owl:sameAs`'s default policy is symmetric and transitive (it was symmetric only), so every graph, including one recorded earlier, can read its same-as closure; a read of an ontology's policies shows `:transitive? true` for it, and a class declaration shows `:equivalent-to` (slice 09b). ORC's one test that pinned the old default was updated to the new one.
