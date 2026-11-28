# 0009. ORC's learning knowledge lives in one declared learning ontology, and the Living Description is derived from it

## Status

Accepted.

## Context

ORC learns about its behaviour from three kinds of target: tree classes (shapes, domain families), behaviours, and node types. It records that learning as description claims. Each claim is one capability, strength, weakness, guard or representative use, with earned support and evidence. The claims assemble into a Living Description.

Before the ontology was split out as a standalone library, ORC kept this knowledge in its own read models. The graph it maintained was a skeleton: two managed graphs, one for tree classes and one for behavioural subtrees. Their concepts carried placeholder labels, and a `behavior:composes-into` edge joined the two graphs. ORC's code held every rule: one target per claim, the kind of each claim, the direction of `composesInto`.

Three problems followed:
- **Nothing else could understand the graph.**
- **A side index held the learning.** The living-description corpus was searched through a ColBERT index that ORC ran for itself.
- **Every write locked the whole tenant.** In the lib, a write takes a tenant-wide guard as soon as more than one ontology is involved. Because the cross-graph edge joined the two learning graphs, every learning write did.

## Decision

ORC uses the ontology library as a true ontology for its learning knowledge.

- **One learning ontology per tenant.** It holds every description target: tree classes, domain families, behaviours, node types, trees, and node instances that have descriptions. Targets are told apart by class, and their URIs are qualified by granularity.
- **Behaviours are entities.** They compose into shapes through `composesInto`, which is many-to-many. Hierarchy is SKOS `broader`.
- **Description claims are nodes.**
  - Each claim is linked to exactly one target through a kind-specific sub-property of `hasDescriptionClaim`.
  - Its evidence is held as references to ORC's execution episodes, not as copies.
  - Its evidence basis is write-once.
  - Its identity is deterministic: derived from the request and the delta position when the batch is prepared.
- **The Living Description is a derived field on its target.** It is assembled by the existing pure function over the target's claims and indexed like any other field. Targets that receive wholesale bodies today (node types, node instances, tree fingerprints and behaviours) keep those bodies as description fields.
- **ORC remains the author of its learning rules:** earned support, retirement, anti-laundering, enforcement, consolidation and judges. Each decision is one atomic append that contains three things:
  - ORC's decision event, which carries the assembled body and so forms the description history
  - the graph changes, prepared by the library
  - a guard that merges ORC's claim-set version with the library's footprint guard

## Considered options

- **The concept stores the assembled description, and claims stay in ORC's read models.** Rejected: the knowledge would remain outside the ontology, and every reader would re-implement ORC's rules.
- **Behaviours as features of shapes.** Rejected: every seeded behaviour composes into two or three shapes. Its evidence would split into copies that drift apart, and a newly minted behaviour would have no home.
- **Separate graphs per kind, or claims in their own graph.** Rejected: cross-graph edges make every write tenant-wide in the library.

## Consequences

- **Lib capabilities required:**
  - caller-chosen identifiers
  - a batch `prepare` with combinable guards and chaining
  - relationship retraction
  - write-once and exactly-one schema rules
  - schema-aware traversal
  - field-selectable indexes
- **Migration** replays ORC's claim log into the learning ontology. It must reproduce today's assembled bodies field for field, including the summary text that R-Inject parses. The two old managed graphs are left read-only and unused.
- **The description projection and reindex processors are deleted.** The description index is a library index over the derived field.
