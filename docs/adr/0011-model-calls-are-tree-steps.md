# Model calls are tree steps, and the llm component is the engine's backend

Every model call in ORC is a step in a behavior tree: a model leaf, a decision, a model-backed condition or a REPL
researcher. The `llm` component is the backend the execution engine calls for those steps. No other ORC component
requires it, and the workflow interface offers no direct model call. An application registers, lists and checks its
model providers through the workflow interface, and reaches a model by running a tree, which may have a single step.

A step carries what a direct call does not: a declared reply contract with repair, retries of temporary provider
failures, configured backup models, the shared call budget and deadline, durable recovery after a crash, a trace
with the request mode and provider evidence, and judges. Direct calls bypassed all of that. The old built-in judges,
the MCP sheet builder and GEPA's reflection step each called the model directly, so their calls had none of it, and
their behaviour drifted from the same work done in a tree.

An application tests a tree against a scripted provider registered through the workflow interface. The provider
answers each model step from its script, without a network call, and each reply passes through the step's reply
contract like a real one. A test therefore exercises the tree as it runs in production, instead of replacing an
internal function.

## Considered options

- **Keep `llm/predict` public alongside trees.** Rejected: every caller outside a tree has to rebuild contracts,
  retries, budgets, recovery and tracing, and in practice none did.
- **Fold the `llm` component into the engine.** Rejected for now: it makes direct calls impossible, but moves a large
  component and rewrites the many tests that replace `predict`. The contract and a lint give the same boundary.
- **Model calls only as tree steps; `llm` behind the engine, held by a lint; provider setup and a scripted test
  provider on the workflow interface.** Chosen.

## Consequences

- A lint fails when a component other than `orc-service` requires `ai.obney.orc.llm.interface`.
- Provider registration, listing, environment setup and preflight are part of the workflow interface.
- Docs and skills show a model call as a tree step and provider setup through the workflow interface.
- Code outside ORC that calls `llm/predict` directly, or replaces it in tests, keeps working, but relies on an
  internal boundary. Its supported replacements are a one-step tree and the scripted provider.
- The MCP client makes no model calls; the workflow generator that did is not part of ORC.
- The old built-in judges and GEPA's reflection step call the model directly. They move to trees, and until they do
  the lint names `evaluation-service` and `gepa-service` as its only exceptions.
