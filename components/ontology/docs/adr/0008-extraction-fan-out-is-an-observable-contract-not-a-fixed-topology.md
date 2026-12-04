# Extraction fan-out is an observable contract, not a fixed topology

Extraction must treat every selected container as attributed work inside the parent Evolution run. The consumer needs to know which container was attempted, what it produced, why it failed, and how that child execution relates to the run. Those obligations do not require the domain specification to freeze one ORC node type or tree topology.

## Status

accepted.

## Considered Options

- **Require `:map-each` in the behavioral specification** — rejected: `:map-each` is an implementation primitive, and its current composite-child safety constraints may not preserve the required result/failure contract.
- **Require a statically enumerated parallel tree** — rejected: selected containers are data-dependent and bounded at runtime.
- **Allow an opaque host-language loop outside ORC** — rejected: it loses the single parent execution spine and makes child attribution, retry, and termination policy invisible to the behavior tree.
- **Require strictly sequential extraction** — rejected: ordering and bounded concurrency are implementation and policy choices unless a source dependency explicitly requires order.

## Consequences

- Before child work starts, the Source pass durably records the exact ordered selected set. The uniform Container
  contract's exact `:name` is the Source-scoped Container key; absent or duplicate names fail closed.
- Every selected container receives a **Container extraction attempt** within the run's immutable positive per-Container
  attempt bound. One terminal child tick is one attempt; internal node/provider retries remain inside that attempt.
- Each attempt has a child execution identity attributable to its Container key, Source pass, and parent Evolution
  run, with server-derived outcome, timing, failure, and schema-valid authored-draft count linked to the durable trace.
- Crash reconciliation of the same child is idempotent. A deliberate retry creates a new child trace and spends a new
  attempt; the default bound permits one initial attempt and one deterministic recovery attempt.
- A fully successful first wave that authors zero drafts earns one bounded evidence-aware Extract retry before the
  existing empty-extraction Source refusal. It does not reselect Containers, revise the Model spec, or introduce new
  evidence.
- Concurrency is bounded, and one attempt's values or failure cannot be attributed to another attempt.
- The implementation may use a corrected `:map-each`, generated fixed composition, delegates, or another ORC-native construct that satisfies those obligations.
- Extraction orchestration remains inside the composed ORC execution. A code leaf may perform atomic deterministic work, but an opaque host loop that starts unrelated executions does not satisfy this decision.
- Extraction is recorded complete only from the durable selected-set and attempt ledger, after every selected
  Container succeeded and the aggregate contains schema-valid authored evidence. A returned success alone is not a
  stage-completion fact.
- Container ordering is not a universal invariant. Where later work intentionally consumes graph state accumulated from earlier sources or containers, that dependency must be explicit and tested rather than emerging from incidental scheduling.
