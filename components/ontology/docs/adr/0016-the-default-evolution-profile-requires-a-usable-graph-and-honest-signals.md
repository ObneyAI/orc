# The default Evolution profile requires a usable graph and honest signals

A run can currently continue after axiom or embed/index failure and may still report completion based primarily on CQ status. That is too weak for a graph-native ontology builder: the default product promise includes a persisted, traversable graph, its governing model, validation, and honest retrieval availability. At the same time, not every deployment requires every optional retrieval engine.

## Status

accepted.

## Decision

The default Evolution workflow declares these mandatory capabilities: Survey/source profiling; requirements and Competency-question derivation; shared vocabulary; accepted Model-spec revision; extraction; resolve-identity-then-commit; relationship and referential-integrity checks; ontology-scoped graph projection with BFS available; axiom/TBox processing; validation; CQ evaluation; Confirmed-identity-fragmentation checking; and Evolution-record/Execution-trace linkage.

A mandatory stage may successfully produce zero justified artifacts, such as zero source-supported axioms. It may not silently fail or be skipped while the run reports `complete`.

The accepted **Retrieval profile** declares embedding, ColBERT, lexical, and any other additional signals as mandatory or optional before execution. A mandatory signal failure prevents `complete`. An optional signal failure is an explicit degradation; the run never claims that signal is available.

## Considered Options

- **Let CQ passage alone define completion** — rejected: a passing sample of questions cannot launder a missing graph projection, validation failure, or known identity corruption.
- **Require every supported retrieval signal in every deployment** — rejected: deployments may intentionally choose a smaller graph-BFS profile.
- **Treat BFS as optional enrichment** — rejected: graph traversal is a first-class retrieval mechanism and mandatory in the default graph-native profile.
- **Fail when a mandatory stage validly emits zero artifacts** — rejected: absence of justified axioms or findings can be a successful, evidence-grounded result.
- **Report optional-signal success after fallback** — rejected: fallback may preserve service, but availability reporting must remain truthful.

## Consequences

- Default completion means the ontology is persisted, identity-safe under confirmed checks, ontology-scoped, BFS-traversable, validated, CQ-evaluated, and durably reported.
- Axiom/TBox execution is mandatory by default; zero supported axioms is allowed and reported, while stage failure is not completion.
- Retrieval profiles are persisted with the Evolution record and referenced by validation/CQ results.
- Optional degradation names the unavailable signal, cause, and affected queries/quality claims.
- Tests cover both the default profile and a deliberately smaller profile, proving that omission was declared rather than caused by a hidden failure.
