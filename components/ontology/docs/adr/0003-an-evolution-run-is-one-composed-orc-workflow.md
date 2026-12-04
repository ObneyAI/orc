# An Evolution run is one composed ORC workflow

An **Evolution run** is one ORC workflow execution with a durable parent blackboard, composed from independently versioned subbehaviors through `:delegate`. This gives the run one traceable execution spine and shared cross-step context without flattening the methodology: right-sized `:llm`, `:code`, condition, and control nodes remain valid in the parent or a subbehavior, while `:repl-researcher` remains reserved for work whose tree shape is genuinely unknown until runtime.

Decomposition follows behavioral responsibility, not node count. An atomic step local to its parent stays a direct node. A responsibility with an independently meaningful methodology, public contract, reuse boundary, version, or evolution lifecycle becomes a delegated subbehavior—even when its current implementation is only one node. Conversely, a lone LLM call does not become a subbehavior merely to make the parent look uniform.

The bounded CQ objective loop is first-class control flow in that workflow. Each intervention iteration, gate re-evaluation, and termination reason must remain visible in the durable execution record. It must not be hidden inside a `:code` leaf or represented as a `:repl-researcher`: its shape and deterministic stopping rules are known at authoring time.

ORC already expresses this control flow by propagating `:running` from a condition with `:on-fail :running`, re-ticking the same durable execution from its root, and bounding the execution with `:max-ticks`. The workflow routes from carried blackboard state so completed setup is not repeated. Domain limits remain explicit state: the tree records `gate-passed`, `no-targetable-intervention`, or `budget-exhausted` and succeeds through the matching terminal branch before the independent engine safety cap. A leaf or delegated-system failure remains a tree failure. A deterministic event-store prototype verified state carry-forward, exactly-once setup, distinct terminal reasons, hard-failure propagation, and ordered `tree-tick-completed` iteration events. Therefore this decision adds no repeat/decorator node to ORC.

The Evolution domain owns its durable reservation ledger. An Evolution-specific delegated stage enters through a thin
versioned wrapper whose first deterministic step reserves from the parent run against that child Execution trace,
before delegating to the reusable domain behavior. This keeps enforcement visible in the behavior tree and preserves
command → event → projection ownership without coupling generic ORC workflows to Ontology. ORC separately owns generic
root execution limits such as provider-call allowance and the larger safety tick cap; every ordinary delegate and
researcher descendant inherits those root limits rather than minting a fresh allowance. Trace reconciliation may audit
these facts after execution, but it is not the enforcement point because it cannot prevent unreserved work from starting.

The public entrypoint will be a thin library boundary over that workflow, while ontology mutations inside it continue through Grain commands and projections. Re-orchestration will reuse the existing Survey, Model, Extract, Reconcile, Axiom, Embed, and CQ capabilities; it is not authorization to rewrite them or to force parallel fan-out through a `:map-each` shape that cannot yet preserve its required failure/result contract.
