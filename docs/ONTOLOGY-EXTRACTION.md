# The ontology boundary

ORC uses the ontology library (`ai.obney/ontology`) through its public namespaces only:
`ai.obney.ontology.interface`, `ai.obney.ontology.grain` (prepared batches),
`ai.obney.ontology.embedder`, `ai.obney.ontology.late-interaction` and
`ai.obney.ontology.index-store`, plus the companions `ai.obney.ontology.embed-djl` and
`ai.obney.ontology.colbert`. No ORC namespace requires a library namespace under
`ai.obney.ontology.core`; `scripts/lint_no_private_ontology_requires.bb` checks this on
every commit. [Dependency declaration](../components/ontology-service/deps.edn)

## Who owns what

The library owns graphs and everything that reads or indexes them:
- ontology and concept identity, relationships and their metadata, and the schema (classes, predicates and their rules)
- prepared batches with combinable guards, imports, resolution and conflict reports
- revisions, snapshots and RDF
- traversal, search and its signals, and reciprocal rank fusion
- derived indexes and their catch-up, and the `Embedder`, late-interaction model and `Reranker` protocols

ORC owns the learning system that runs on top:
- the learning ontology's schema, its description targets and description claims, and the Living Description derived from them
- classification, domain families and behavior composition
- evidence, consolidation, harvest and prompt injection
- the domain penalty
- the index definitions and the host context it builds (see [ONTOLOGY.md](ONTOLOGY.md#how-orc-reaches-it-the-host-context))

## How a learning decision commits

Every learning decision writes ORC's decision event and the learning ontology's graph
changes in one append. ORC prepares the graph changes as a library batch, merges the
batch's guard with its own guard (such as the claim-set version), and commits both under
the merged guard. A refused append leaves nothing partly visible.

## History an earlier ORC recorded

- **Learning history** recorded before the learning ontology existed is replayed into it
  by `cut-over!`, once per tenant, before the first decision that reads it. The two
  graphs an earlier ORC managed for tree classes and behavioral subtrees stay in the
  store, unused. [Cutover](ontology-separation/CUTOVER.md)
- **Concept events that carried vectors** read without them: a concept carries no
  vector, and vectors are rebuilt as index data from the concepts' text.
- **Legacy `:ontology/*` event and command names** of ORC's learning system stay
  readable and accepted. [Event and command names](ONTOLOGY.md#event-and-command-names)

## Tests

Run the library's suite with `clojure -M:test` from a checkout of the pinned library
revision. On ORC's side, the replay-parity goldens compare the learning ontology's
descriptions and claim sets with the earlier read model field for field, and the
cutover, claim, classification and harvest suites exercise the application side of the
boundary against a real Grain store.

After changing the library pin, refresh the graph specification from the resolved
dependency before running Allium. [Spec verification](../specs/COVERAGE.md#ontology-extraction-ownership-18-september-2026)
