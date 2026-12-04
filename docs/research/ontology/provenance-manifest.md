# Ontology research provenance manifest

Validation metadata: 2026-08-11, Allium 3.5.2, ontology architecture branch.

## Promoted inventory

- File: `prior-art-and-research-lessons.md`
- Original audited location: `/Users/darylroberts/Desktop/PRIOR-ART-AND-RESEARCH-LESSONS.md`
- SHA-256: `2651b78865cbc4f3ddd93a056b5987709751eede6dab3b2a1de2ace869b503b9`
- Disposition: copied byte-for-byte into the tracked research corpus; the
  original mutable Desktop path is no longer the only source.

## Primary external sources

| Source | Identity/locator | Supports |
|---|---|---|
| Linked Open Terms methodology | <https://lot.linkeddata.es/> and <https://oa.upm.es/78273/> | ontology requirements, reuse, CQs |
| W3C OWL Primer | <https://www.w3.org/TR/owl-primer/> | disjointness, domain/range, restrictions, open-world behavior |
| W3C OWL Guide | <https://www.w3.org/TR/owl-guide/> | functional properties and individual identity |
| W3C OWL 2 Structural Specification | <https://www.w3.org/TR/owl-syntax/> | annotations and annotation-property domain/range |
| W3C RDF Concepts | <https://www.w3.org/TR/rdf12-concepts/> | literal and language-tag semantics |
| W3C SHACL Recommendation | <https://www.w3.org/TR/shacl/> | SHACL Core |
| W3C SHACL Advanced Features note | <https://www.w3.org/TR/shacl-af/> | rules, functions, conditions and triple rules |
| QUDT schema documentation | <https://www.qudt.org/doc/2025/03/DOC_SCHEMA-QUDT.html> | quantity/value/unit representation |
| Hindsight | <https://github.com/vectorize-io/hindsight> | current hybrid/temporal retrieval prior art; exact historical snapshot remains unpinned |
| Graphify v8 | <https://github.com/safishamsi/graphify/tree/v8> | staged deduplication and graph-community prior art |
| Reciprocal Rank Fusion | <https://cormack.uwaterloo.ca/cormacksigir09-rrf.pdf> | RRF formula and historical `k=60` experiment |
| ColBERT | <https://people.eecs.berkeley.edu/~matei/papers/2020/sigir_colbert.pdf> | late interaction and offline document representations |
| HybridRAG | <https://arxiv.org/abs/2408.04948> | narrow financial-QA hybrid retrieval evidence |
| Process conformance survey | <https://journals.sagepub.com/doi/10.3233/APC210213> | event-log/model conformance prior art |
| HTN and behavior trees | <https://ojs.aaai.org/index.php/AIIDE/article/view/13044> | planning/execution separation prior art |
| Verification of neuro-symbolic behavior trees | <https://proceedings.mlr.press/v288/serbinowska25a.html> | symbolic-envelope verification feasibility |
| Tool learning survey | <https://arxiv.org/abs/2405.17935> | planning/selection/calling/response taxonomy |
| Stable tool benchmark | <https://arxiv.org/abs/2403.07714> | motivation for stable API evaluation |

## Known provenance limits

The older synthesis references vanished `/tmp` clones, course transcripts and
Downloads artifacts without durable commits, URLs or page locators. Exact
historical source-line claims derived from those snapshots remain qualified or
unverified even where current upstream behavior is similar. Future borrowings
must pin repository commit SHAs and exact source locations before becoming
implementation requirements.
