# Strict request mode is the default where the model and contract support it

A model leaf, and the REPL researcher, that does not name a request mode uses strict mode when its provider is
OpenRouter and its declared reply contract compiles to a strict schema. Otherwise it uses marker mode. The mode is
chosen before the request is sent. A failed request is never retried in another mode, so one call is one provider
invocation and cost, latency and side effects stay visible.

Strict mode is the configuration that live multi-model campaigns proved across Luna, MiniMax, DeepSeek, MiMo, Haiku,
Qwen and Nemotron, including researcher roles. Those campaigns had to switch it on per provider. Without it, the
step runner forced marker mode, and some models lost replies in that mode (Haiku wrote its own tool-call markup
instead of field markers). Before the default changed, a live comparison of ordinary steps and researchers on Luna,
MiniMax, DeepSeek, MiMo, Haiku and Gemini found strict mode at least as correct as marker mode on every model, with
no lost replies. The instructions in a request describe the values of its fields, never the framing, so they agree
with whichever request mode carries them.

Every map in a model's reply contract admits exactly its declared keys, whether or not the author marked it closed.
A strict schema can only express closed objects, and an author who lists the fields a model should return means
those fields: a key the model adds is noise, and marker mode used to store it. Values that come from tools, code and
application inputs keep the author's schema, where an open map lets through fields the tree does not use.

A caller that streams a reply uses the same mode as any other caller. Strict replies stream as JSON text; ORC reads
the fields from the unfinished text and passes them on as they arrive, with lists and maps always as structured
values. Function-call replies do not stream yet.

## Considered options

- **Keep marker mode as the default and document strict mode.** Rejected: anyone who skips the setup example gets
  the weaker mode, as a verification harness did.
- **Accept marker replies with missing markers ("forgiving" parsing).** Rejected: the failed replies were in a
  different format, not missing one marker, and guessing their structure risks misreading a value.
- **Look up each model's strict support before choosing.** Rejected: the catalog lists support per model, not per
  routed endpoint, and a lookup would decide silently. An endpoint that refuses a strict request fails on its first
  call, with a message naming `:output-mode :marker`.
- **Close every map in every blackboard schema.** Rejected: it would also refuse extra fields in tool results, code
  outputs and application inputs, which existing applications rely on.
- **Keep streaming callers in marker mode.** Rejected once ORC could read fields from unfinished JSON: streaming
  would otherwise be the one place the weaker mode remained.
- **Strict mode by capability, marker mode otherwise, chosen up front, with closed reply maps.** Chosen.

## Consequences

- Requests change shape for applications that never set a request mode, so prompt-cache prefixes built on marker
  requests are rebuilt once.
- A contract shape the strict compiler cannot express stays in marker mode and is reported as such in the request's
  recorded mode. An endpoint without strict support, or one that refuses a schema as too large, fails visibly; the
  author sets `:output-mode :marker` on that node or provider.
- Types without a JSON value of their own travel in their plain JSON form and are converted back on arrival:
  keywords and UUIDs as text, sets and sequences as lists, and a constrained value as its base type, with the full
  declared schema checked after conversion. Only a custom function check or a fixed-position tuple keeps a request in
  marker mode.
- An author who wants a reply map to tolerate extra keys marks it `{:closed false}`. The request still asks for
  exactly its declared keys, and the reply's extra keys reach the consumer, which judges each item itself.
- A marker-mode reply that carries a key its reply contract does not declare is a contract miss and goes through the
  normal repair attempt.
- A run whose model plan was recorded in marker mode resumes in marker mode.
- An explicit `:output-mode` or `:use-function-calling?` on a node or provider still wins.

## Amendment: the researcher's code reply prefers marker mode

**Context.** The researcher replies with two text fields, its reasoning and its code, an `(emit-tree! ...)` form.
Strict mode adds no structure to them. Live replies from `google/gemini-3-flash-preview` started corrupting the end of
the code at a measurable moment (none of 23 tree replies before it, 69 of 145 after), with the same requests and
code path. Re-sending 20 recorded requests three times each corrupted 17 of 60 strict replies, 13 of 60 function-call
replies, 6 of 60 strict replies pinned to another endpoint, and 2 of 60 marker replies. A researcher that sees the
reader error usually says it fixed the bracket and repeats it, so a streak ends the task at its iteration limit.

**Decision.** The researcher's code reply prefers marker mode. The preference beats only the strict default: a mode
named on the node or on its provider still applies, and every other model call keeps this ADR's rule. When the
researcher's code fails to read or its tree fails validation, its next request shows where the code broke, derived by
reading the stored code.

**Consequences.**
- The researcher's request ends with the marker output requirements for its two fields.
- A deployment that wants strict replies for the researcher sets `:output-mode :json-schema` on the node or provider.
- Reader feedback is a second layer: measured on recorded failures, precise feedback repaired 14 of 30 retries against
  2 of 10 with the plain reader message, and the model often breaks the ending another way after fixing the named spot.
