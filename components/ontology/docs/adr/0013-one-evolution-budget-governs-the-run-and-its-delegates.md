# One Evolution budget governs the run and its delegates

The current central evolver accepts a top-level budget that does not govern its CQ loop, uses a separate `evolver-config.max-iterations`, and gives delegated executions independent limits. This makes the advertised budget different from the mechanism that actually stops work and allows nested behavior to spend outside the parent's accounting.

## Status

accepted.

## Decision

An **Evolution budget** is a typed, durable part of the accepted run configuration. It declares the overall enforceable limits, the CQ-intervention limit, and any explicit per-stage reservations. Every delegated subbehavior consumes or reserves from the same parent ledger. Starting a child execution never creates fresh unaccounted budget.

Domain-budget exhaustion is a typed Termination reason. ORC's `:max-ticks`, hard execution timeout, and other engine guards remain larger independent safety backstops; reaching one is an Execution failure/limit condition rather than a successful domain-budget termination.

## Considered Options

- **Keep the top-level budget advisory while stages use private limits** — rejected: callers cannot predict or audit total expenditure.
- **Give every delegate a fresh full budget** — rejected: nested composition can multiply the advertised limit.
- **Use only `:max-ticks` as the domain budget** — rejected: tree ticks are an engine-control unit and include setup/finalization, not just domain interventions.
- **Advertise unsupported cost dimensions as enforced** — rejected: an unenforced limit is false configuration.

## Consequences

- No accepted enforced budget field may be ignored. Unsupported dimensions are rejected or explicitly observational.
- Reservations and consumption are visible in the Evolution record and attributable to stages, interventions, and child traces.
- A child may fail because no parent budget remains even when its local timeout has not elapsed.
- The domain intervention limit is evaluated and recorded before the larger engine re-tick cap, preserving `domain-budget-exhausted` as an intentional terminal reason.
- Retry, re-ask, model, tool, and delegated-work accounting must not double-count the same completed call after resume.
- The existing disconnected `:budget` and `max-iterations` inputs are specification/implementation drift to remove through vertical slices.
