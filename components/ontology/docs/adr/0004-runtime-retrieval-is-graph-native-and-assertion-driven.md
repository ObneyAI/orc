# Runtime retrieval is graph-native and assertion-driven

ORC's ontology runtime is retrieval-first, but retrieval is not shorthand for vector or text search. The graph is an active retrieval surface: bounded BFS/spreading activation follows persisted relationships and is fused through RRF with the configured embedding, ColBERT, and lexical signals. Competency-question context, reconciliation evidence, and consumer search may therefore depend on graph neighborhoods as well as semantic or lexical similarity.

The runtime does not embed an OWL-DL reasoner and does not assume triples or class membership that only such a reasoner could infer. Axioms remain explicit graph data unless ORC implements and tests their operational effect. Exported OWL and SHACL may preserve richer semantics for capable external consumers, but those semantics belong to a named reasoning/export profile and cannot silently become runtime acceptance behavior.

## Status

accepted.

## Considered Options

- **Vector-first retrieval with graph expansion as optional enrichment** — rejected: it contradicts the implemented hybrid-search contract and understates BFS as one of the ranked retrieval signals.
- **Treat every exported OWL axiom as active runtime inference** — rejected: ORC has no embedded reasoner, so this would advertise behavior it does not execute or verify.
- **Restrict export to only the semantics ORC executes** — rejected: richer standards-compliant OWL/SHACL remains valuable to external consumers when its profile and supported constructs are explicit.
- **Make ontology-modeling heuristics universal correctness gates** — rejected: closure, disjointness, role/class, single-parent, and universal-without-existential rules are context-dependent. They remain warnings or HITL questions unless a named requirement makes the consequence mandatory.

## Consequences

- BFS depth, decay, ontology scoping, seed selection, candidate caps, and fusion behavior are load-bearing retrieval behavior and require durable tests.
- Runtime CQ and validation claims may depend on persisted edges and implemented traversal, but not on undeclared entailment.
- An inferred relationship matters to ORC only after an explicit, tested materialization mechanism makes it persisted runtime data.
- Export documentation must distinguish SHACL Core, SHACL Advanced Features, OWL semantics, and the subset ORC interprets internally.
