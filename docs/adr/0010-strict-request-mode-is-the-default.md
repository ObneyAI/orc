# Strict request mode is the default where the model and contract support it

A model leaf, and the REPL researcher, that does not name a request mode uses strict mode when its provider supports
strict structured output and its declared contract compiles within that provider's known limits. Otherwise it uses
marker mode. The mode is chosen before the request is sent. A failed request is never retried in another mode, so
one call is one provider invocation and cost, latency and side effects stay visible.

Strict mode is the configuration that live multi-model campaigns proved across Luna, MiniMax, DeepSeek, MiMo, Haiku,
Qwen and Nemotron, including researcher roles. Those campaigns had to switch it on per provider. Without it, the
step runner forced marker mode, and some models lost replies in that mode (Haiku wrote its own tool-call markup
instead of field markers). The instructions in a request describe the values of its fields, never the framing, so
they agree with whichever request mode carries them.

## Considered options

- **Keep marker mode as the default and document strict mode.** Rejected: anyone who skips the setup example gets
  the weaker mode, as a verification harness did.
- **Accept marker replies with missing markers ("forgiving" parsing).** Rejected: the failed replies were in a
  different format, not missing one marker, and guessing their structure risks misreading a value.
- **Strict mode by capability, marker mode otherwise, chosen up front.** Chosen.

## Consequences

- Requests change shape for applications that never set a request mode, so prompt-cache prefixes built on marker
  requests are rebuilt once.
- A contract shape the strict compiler cannot express, or one that exceeds an endpoint's limits (Haiku's
  sixteen-union limit, schema-size limits, endpoints without strict support), stays in marker mode and is reported
  as such in the request's recorded mode.
- An explicit `:output-mode` or `:use-function-calling?` on a node or provider still wins.
