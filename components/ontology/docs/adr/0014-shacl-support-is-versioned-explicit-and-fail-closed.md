# SHACL support is versioned, explicit, and fail-closed

ORC has a useful EDN-SHACL interpreter and Turtle exporter, but it implements a bounded subset rather than the whole SHACL family. The current runtime includes node shapes, target-class selection, property paths, cardinality checks, selected negated datatype/pattern/existence predicates, qualified value shapes, severity/message/deactivation, and ORC-specific code predicates. SHACL Advanced Features add separate rule, function, condition, and SPARQL capabilities whose portability and execution semantics cannot be inferred from the common SHACL name.

## Status

accepted.

## Decision

ORC publishes a versioned **SHACL capability matrix**. For each construct it states whether ORC accepts it, interprets it, exports it, externally round-trips it, and considers it portable or an ORC extension. Registration fails closed for unsupported runtime constructs; an unknown field or constraint never silently becomes a no-op.

A **Portable shape** exports to standard SHACL and passes the declared external-validator round trip. An **ORC shape extension**, including `:code-symbol`, remains usable in the in-JVM interpreter but is marked explicitly as non-portable in export.

SHACL Advanced Features are unsupported by default. A rule, function, condition, or SPARQL constraint becomes supported only through an individually specified, implemented, and tested capability-matrix entry.

## Considered Options

- **Claim general SHACL support from the EDN resemblance** — rejected: consumers could rely on semantics ORC never executes.
- **Silently preserve unknown constructs for export** — rejected as the runtime-registration default: it makes a successfully registered constraint appear enforced when it is not.
- **Ban ORC code predicates** — rejected: they provide a valuable deterministic escape hatch for graph-specific checks when clearly labeled non-portable.
- **Adopt all SHACL Advanced Features at once** — rejected: implementation and portability vary by construct and engine.

## Consequences

- Documentation and public schemas identify the capability-matrix version used by a validation run/export.
- Portable-shape conformance includes ORC verdict tests and an external-validator round trip; agreement failures are surfaced rather than normalized away.
- ORC extensions cannot be used to claim portable SHACL conformance. Export retains an explicit extension marker instead of silently dropping them.
- Importing a shape with unsupported constructs fails with the unsupported paths named.
- Capability growth is additive and test-driven one construct at a time; version changes cannot silently alter the interpretation of already registered shapes.
