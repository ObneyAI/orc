# 0010. The ontology library owns `:ontology/*`, and ORC names its events by mechanism

## Status

Accepted.

## Context

When the ontology was separated into a standalone library, both the library and ORC registered commands, events and read models under the `:ontology` keyword namespace.
- **The library:** nine commands, nine events, and `:ontology.graph/*` read models.
- **ORC:** 39 commands, 20 read models and 10 processors, about 91 keywords in all.

None of these collided at the time. Collisions were imminent, though:
- The library's planned embedder lifecycle wanted names ORC already used.
- The evolutionary builder redefined the library's own create commands.

Under the ADR "learning knowledge lives in one declared learning ontology" (0009-learning-knowledge-lives-in-one-declared-learning-ontology.md), one append holds both ORC's decision and the library's graph change. A shared namespace would hide which part is which. Grain has no event upcasting.

## Decision

- **The library owns `:ontology/*`.**
- **ORC's names move to the mechanism that owns them:**
  - `:living-description/*`: description claims, consolidation, evidence exclusions, budgets
  - `:classification/*`: task classification and deferral, behaviour and domain-child minting
  - `:harvest/*`: occurrences, worked-pattern corroboration, shape coherence, judge averages
- **The evaluation service owns its judge switch** (`:evaluation/*`), because it is the only reader.
- **ORC's graph-generic names are removed, not moved.** Embedding, index and reindex lifecycle now belong to the library's derived indexes.
- **Dead names are deleted.**
- **Old names stay readable.** New events use the new names. One alias table generates every type set, compare-and-set query and projection, so logs written under the old names still replay and still guard correctly. A lint enforces this. Old command names keep aliases until external callers migrate.

## Consequences

- A general library cannot have its namespace occupied by one consumer's internals. In a single append, the keyword says whose fact it is.
- Naming events per mechanism readies a later split of `ontology-service` with no second rename.
- The alias table is permanent, because learning history cannot be rebuilt from sources.
