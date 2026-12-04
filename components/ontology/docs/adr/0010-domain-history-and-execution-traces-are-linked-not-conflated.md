# Domain history and execution traces are linked, not conflated

An operator must be able to query what an Evolution run decided without reconstructing business meaning from low-level node events. An engineer must also be able to follow that decision into the exact behavior-tree execution that produced it. Persisting only the returned report loses the former; copying the full blackboard into domain events duplicates large values and makes the latter harder to reason about.

## Status

accepted.

## Decision

Grain domain events and projections form the **Evolution record**. They persist the run lifecycle and final outcome, Source passes, Container extraction attempts, CQ interventions and evaluations, Source refusals, Draft quarantines, Execution failures, and Review cases.

ORC's **Execution trace** persists execution mechanics: root and child tick lineage, node status, retries, timing, model usage, and durable value references. Every Evolution record links to its root tick/trace identity; domain facts link to their run, pass, and attempt identities as applicable.

Extraction reconciliation derives its facts from the exact terminal child tick and failed-node evidence. A bubbled
root error is useful execution control and debugging evidence, but it is deliberately insufficient as a domain
failure account because it does not carry Evolution stage, Source pass, Container key, or attempt identity. A
pre-attempt selection failure therefore links its Source pass and exact failed node without fabricating a Container
attempt; a per-Container failure additionally links the real attempt.

## Considered Options

- **Use only the ORC trace** — rejected: domain queries would have to replay execution structure and infer meanings that should be explicit facts.
- **Use only domain events** — rejected: it loses node-level causality, retry history, child executions, and runtime evidence.
- **Copy the full blackboard and every draft into domain events** — rejected: it amplifies storage, duplicates values, and can retain sensitive or oversized payloads unnecessarily.
- **Store only a final summary report** — rejected: intermediate refusals, attempts, and interventions would not be independently queryable or causally linked.

## Consequences

- Domain projections answer what happened and why at the ontology level; trace queries answer how the behavior tree executed.
- Run, pass, container-attempt, intervention, refusal, quarantine, failure, and review identifiers remain stable enough to join the two layers.
- Large values use bounded evidence, hashes, or durable value references. Their source of truth is not copied into every lifecycle event.
- A final returned report is a projection/read result, not the sole record of the run.
- Whole-run verification reads both layers and proves their links; checking only the returned map or only the trace is insufficient.
- Every goal-scoped extraction fact derives its Ontology identity through its addressed Source pass and Evolution run.
  Behavior-memory, R-inject, harvesting, minting, and self-learning ontologies are separate records and are never
  selected or mutated through this correlation path.
