# Metadata-rich relationships export as stable RDF statements

Event sourcing preserves edge metadata inside ORC but does not remove RDF's need for an explicit representation when that metadata crosses the Turtle boundary. ORC already uses RDF 1.1 reification-on-demand: a plain relationship remains a triple, while a metadata-rich relationship additionally emits an `rdf:Statement`. The current serializer identifies that statement with a blank node, which cannot provide durable relationship identity across independent exports and imports.

## Status

accepted.

## Decision

Every relationship exports its ordinary subject-predicate-object triple. When the persisted relationship carries metadata, export also emits a **Relationship statement**: an `rdf:Statement` identified by a stable IRI derived from the persisted relationship ID. Confidence, evidence, temporal validity, supersession, provenance, and supported relationship properties attach to that statement resource.

A relationship without metadata emits only the ordinary triple. RDF-star may be offered later as a separately named export profile after standards/toolchain compatibility and lossless round-trip behavior are proven; it is not the canonical representation now.

## Considered Options

- **Rely only on the event store and omit edge metadata from RDF** — rejected: exported graphs would lose evidence and temporal semantics.
- **Keep blank-node reification as the durable identity contract** — rejected: blank-node labels are document-local and cannot reliably identify the same relationship across exports.
- **Replace the ordinary triple with only a statement resource** — rejected: ordinary RDF consumers should still see the relationship without understanding ORC metadata.
- **Adopt RDF-star immediately as the only format** — rejected: consumer and parser support must be proven rather than assumed.
- **Put every edge in a named graph** — rejected as the default: named-graph semantics and dataset packaging add a different interoperability contract that is unnecessary for per-edge metadata here.

## Consequences

- Metadata-rich exports contain both the asserted triple and one stable statement resource; bare edges create no reification noise.
- Import/export round-trip tests preserve relationship ID and every supported metadata field, not merely an equivalent subject-predicate-object triple.
- Supersession points to stable Relationship-statement IRIs.
- The current blank-node serializer is implementation drift and must migrate compatibly; import should continue accepting its legacy blank-node form during the declared compatibility window.
- Export documentation names the relationship-IRI derivation and base-IRI policy so consumers can join statements across captures.
