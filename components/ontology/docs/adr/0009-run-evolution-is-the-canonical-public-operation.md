# `run-evolution!` is the canonical public evolutionary operation

The component currently exposes overlapping evolutionary surfaces: legacy public functions call a pure builder directly and return events, while the newer central evolver implements the Survey-through-CQ methodology internally and is not the canonical library boundary. This lets consumers choose materially different behavior under similarly authoritative names and allows the legacy path to bypass the intended execution spine.

## Status

accepted.

## Decision

`run-evolution!` is the canonical public evolutionary operation. It executes one prebuilt, versioned **Evolution workflow** as one ORC tick over the caller's granted tenant and ontology scope. Workflow construction, child-sheet wiring, and publication occur at boot or deployment time; the per-run path resolves the built workflow and fails loudly if it is absent.

The caller's request identity also determines the Evolution run and requested ORC execution identity. Their creation is atomic at each aggregate boundary. Simultaneous compatible requests start or join the same durable execution and obtain the same terminal result from durable facts, including across replicas or restart. Reusing that execution identity with a different workflow, version, inputs, or options fails loudly. A process-local promise registry may reduce latency but cannot establish uniqueness or recovery.

Ontology mutations performed by the workflow continue through authorized, tenant-scoped Grain commands and projections. The public function is a thin library adapter: ORC remains a library and does not take ownership of a consumer's event store, authentication system, or deployment lifecycle.

Terminal coordination follows the same two-layer boundary. A caller may request cancellation, but the linked ORC execution is cancelled first and the Evolution record becomes terminal only after durable cancellation is observable. An unlinked run is not cancellable; retrying the canonical operation repairs or completes the deterministic link. A caller-side wait timeout does not terminate the domain run, while a durable ORC timeout may do so. If the ORC execution has already completed, completion beats the later cancellation request.

The first durable terminal Evolution fact is immutable. Later evidence, review, or a changed goal creates a causally linked corrective attempt rather than rewriting the earlier Terminal account. Exit-gate classifications are derived from projected domain facts after the linked ORC trace is terminal; neither a consumer nor an LLM node supplies an outcome, Termination reason, or Failed stage.

## Considered Options

- **Keep the central evolver internal and retain the direct builder as canonical** — rejected: consumers cannot exercise the ratified composed workflow through the public component contract.
- **Build or rewire the workflow inside every call** — rejected: it mixes authoring with execution and creates builder/executor races on a production request path.
- **Silently redirect every legacy builder call immediately** — rejected: the old builder and central evolver have materially different behavior, so name compatibility is not behavioral compatibility.
- **Remove the legacy API immediately** — rejected: existing consumers require an explicit migration and breaking-release boundary.
- **Serialize callers with a process-local lock or allow the completion-promise registry to arbitrate** — rejected: neither protects multiple replicas or restart, and a single-promise registry can strand one of two simultaneous callers.
- **Record the Evolution cancellation before cancelling ORC** — rejected: the domain would claim cancellation while the linked execution could continue mutating state.
- **Let callers submit a terminal outcome and reason** — rejected: it would make the terminal account an assertion by the requester rather than a classification of durable execution and domain facts.
- **Rewrite a terminal run when later evidence changes the conclusion** — rejected: it destroys the forensic history that the Evolution record exists to preserve. A linked corrective run keeps both truth and adaptation.

## Consequences

- Public documentation and examples lead with build/publish-at-boot and `run-evolution!`-at-runtime.
- The legacy direct `build-from-sources` family remains separately named and explicitly deprecated during a compatibility window. It does not claim conformance to the new Evolution-run specification.
- A compatibility adapter may redirect legacy callers only after public-boundary equivalence tests prove the promised behavior. Otherwise removal waits for an announced breaking release.
- Missing prebuilt workflow, missing tenant scope, or failed authorization is a loud failure; the runtime never falls back to an implicit rebuild or bare event append.
- Grain compare-and-set protects the one-time domain and execution starts. Compatible losers read the accepted durable state and join; they do not append duplicate Source passes, initial tick events, links, or stage facts.
- Cancellation is a coordinated, retryable operation: durable ORC cancellation is confirmed before one compare-and-set-protected Terminal account is recorded. A racing already-terminal execution wins over cancellation intent.
- Exit-gate evaluation is not ready until the linked ORC trace is durably terminal. It derives classifications from projections and selects a missing mandatory stage by the declared narrative stage order, never by set iteration.
- The canonical live proof must execute this public operation and read its events and projections back. Calling `central_evolver/run-central-evolver!` directly is insufficient proof of the library contract.
