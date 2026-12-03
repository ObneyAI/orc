# Migrating from DSCloj to ORC's model providers and tree steps

ORC does not depend on DSCloj. Structured input and output handling lives
in SIO. An application sets up model providers through the orc-service
interface and reaches a model by running a tree, which may have one step. The
`llm` component is the backend the execution engine calls for those steps; an
application does not call it. Consumers normally receive `orc/llm`, SIO, and
`litellm-clj` transitively from the packaged ORC project.

This is a migration, not a compatibility alias. Remove the old configuration
and namespaces rather than keeping both versions in an application.

## Migration checklist

- Remove any explicit `io.github.ObneyAI/DSCloj` dependency.
- Replace `dscloj.core` and other `dscloj.*` requires.
- Replace every `:dscloj-provider` context key with `:llm-provider`.
- Update both the context passed to ORC and the context supplied to each Grain
  tenant poller.
- Register named providers through
  `ai.obney.orc.orc-service.interface/register-provider!`.
- Replace each `dscloj/predict` call with a one-step tree that has an `llm`
  leaf.
- If the application consumes LLM streaming directly, switch from
  `:dscloj/event` to `:orc/event`.
- Replace numeric enum values in provider-facing schemas with strings or
  keywords, then convert them to numbers in deterministic application code if
  necessary.
- Run the repository searches and tests at the end of this guide.

## Dependencies and namespaces

Remove the DSCloj dependency from the consumer's `deps.edn`:

```clojure
;; Remove this dependency.
io.github.ObneyAI/DSCloj
{:git/url "https://github.com/ObneyAI/DSCloj.git"
 :git/sha "..."}
```

Consumers of ORC's packaged project should not need to add SIO or
`litellm-clj` themselves. Use the public ORC interface instead of depending on
either implementation library directly:

```clojure
;; Before
(:require [dscloj.core :as dscloj])

;; After
(:require [ai.obney.orc.orc-service.interface :as orc])
```

The replacement operations are:

| DSCloj | ORC orc-service interface |
|---|---|
| `dscloj/predict` | a one-step tree with an `orc/llm` leaf, run with `orc/execute` |
| `dscloj/predict-stream-v2` | `orc/execute-stream` on a tree |
| `dscloj/quick-setup!` | `orc/quick-setup!` |
| `dscloj/list-providers` | `orc/list-providers` |
| Direct provider registration | `orc/register-provider!` |
| Zero-network contract check | `orc/preflight-provider!` |

## Provider registration

Register a provider alias once during application startup:

```clojure
(require '[ai.obney.orc.orc-service.interface :as orc])

(orc/register-provider!
 :openrouter
 {:provider :openrouter
  :model "anthropic/claude-sonnet-5"
  :config {:api-base "https://openrouter.ai/api/v1"
           :api-key (System/getenv "OPENROUTER_API_KEY")}})
```

The alias passed to `register-provider!` is the value used by
`:llm-provider`. Existing provider credential environment variables, including
`OPENROUTER_API_KEY`, do not need to change.

`orc/quick-setup!` is available when environment-based automatic setup is
preferred, but explicit registration makes the selected provider, model, and
configuration easiest to audit.

## Execution and poller contexts

Rename the provider key everywhere a service context is constructed. A common
miss is updating the context passed to `orc/execute` while leaving the old key
inside the tenant poller.

```clojure
;; Before
(def context
  {:event-store event-store
   :cache cache
   :dscloj-provider :openrouter})

(tp/start-tenant-poller
 {:event-store event-store
  :tenant-ids #{tenant-id}
  :context {:cache cache
            :dscloj-provider :openrouter}})

;; After
(def context
  {:event-store event-store
   :cache cache
   :llm-provider :openrouter})

(tp/start-tenant-poller
 {:event-store event-store
  :tenant-ids #{tenant-id}
  :context {:cache cache
            :llm-provider :openrouter}})
```

Do not leave `:dscloj-provider` alongside the replacement. ORC does not use the
legacy key. Depending on the execution path, a missed key may result in a
default provider being selected or in a later "no provider configured" failure;
it must not be treated as a compatibility fallback.

## Model calls

A model call is a step in a tree. A tree with one `llm` leaf declares the reply
contract as the blackboard schema of the keys it writes:

```clojure
(def answer-workflow
  (orc/workflow "answer"
    (orc/blackboard {:question :string :answer :string})
    (orc/llm "answer"
             :instruction "Answer the question briefly."
             :reads [:question]
             :writes [:answer])))

(let [sheet-id (orc/build-workflow! context answer-workflow)]
  (orc/execute (assoc context :llm-provider :openrouter)
               sheet-id {:question "What is 6 x 7?"}))
;; => {:status :success :outputs {:question "..." :answer "..."} :trace-id ...}
```

The step carries the reply contract with repair, retries of temporary provider
failures, configured backup models, the shared call budget and deadline, and a
trace with the request mode, usage, resolved model and provider evidence.
A provider failure or a reply outside the contract ends the step as a failure
and `:error` on the result says why.

Structured failures recorded in the trace carry evidence like this:

```clojure
{:failure-kind :missing-forced-tool-call
 :provider-evidence
 {:provider "openrouter"
  :model "resolved/provider-model"
  :response-id "..."
  :finish-reason "length"
  :tool-call-present? false
  :tool-call-name nil
  :usage {...}
  :output-truncated? true}}
```

The evidence is sanitized and provider-neutral. Do not expect tool arguments or
the complete provider response envelope.

### Testing without a network call

Register a scripted provider and run the tree against it. Each reply is a map
of output field to value, and the provider answers each model step with its next
reply, in order:

```clojure
(orc/register-provider! :scripted {:provider :scripted
                                   :replies [{:answer "forty-two"}]})

(orc/execute (assoc context :llm-provider :scripted) sheet-id {:question "q"})

(orc/scripted-provider-requests :scripted)
;; => the requests the provider received, in order
```

Each reply passes through the step's reply contract exactly as a real provider
reply does, so a reply outside the contract fails or is repaired the same way.
A step that asks after the script is used up fails as a provider failure.

### No hidden function-calling fallback

DSCloj could catch a function-calling exception and silently make a second,
marker-based provider request. ORC does not do this. One provider attempt of a
step performs at most one provider invocation; the step's retry policy and call
budget own further attempts.

This means a provider failure that DSCloj previously concealed may now be
visible. Do not add an application-level function-calling-to-marker fallback
without considering duplicate cost, latency, and side effects.

## Streaming events

The engine's backend emits a typed event channel. The events carry ORC's event
discriminator:

```clojure
;; Before
(case (:dscloj/event event)
  :delta ...
  :fields ...
  :final ...
  :error ...)

;; After
(case (:orc/event event)
  :delta ...
  :fields ...
  :final ...
  :error ...)
```

The channel emits ordered events with these shapes:

```clojure
{:orc/event :delta  :text "..."}
{:orc/event :fields :fields {...}}
{:orc/event :final  :outputs {...} :usage {...} :model "..." :raw-response "..."}
{:orc/event :error  :error {:message "..." :class "..."}}
```

Exactly one `:final` or `:error` terminal event is emitted before the channel
closes. Applications that only run ORC trees do not consume this channel
directly.

## Provider-facing enum schemas

Do not use numbers as choices in a provider-facing enum:

```clojure
;; Avoid
[:enum 1 2 3 4 5]

;; Prefer
[:enum "1" "2" "3" "4" "5"]

;; Or use domain names
[:enum :very-low :low :medium :high :very-high]
```

Provider protocols describe enum choices using JSON values and provider tool
schemas. Use strings or keywords for reliable structured output, then perform
numeric conversion or score derivation after validation.

Keyword enums are presented to providers using canonical JSON spelling. For
example, `:changed` is presented as `"changed"`, without the EDN leading colon,
and is decoded back to the declared keyword value.

## Verification

Search the consumer repository for migration leftovers:

```bash
rg -n ':dscloj-provider|dscloj\.|DSCloj' .
rg -n 'io\.github\.ObneyAI/DSCloj|ObneyAI/DSCloj' .
rg -n ':dscloj/event' .
```

All three searches should return no active source, test, configuration, or
dependency references. Archived documentation can be reviewed separately.

Then verify provider registration and runtime context in a fresh process:

```clojure
(orc/register-provider! :openrouter provider-configuration)

(:llm-provider context)
;; => :openrouter

(:dscloj-provider context)
;; => nil
```

Finally, run the consumer's complete test suite and one gated live-provider
smoke test. The live test should assert the configured provider and model as
well as the parsed output; a successful process start alone does not prove that
the LLM path is configured correctly.

## Troubleshooting

### ORC uses an unexpected provider

Check every execution and poller context for `:dscloj-provider`. The legacy key
is ignored and therefore cannot select the requested provider.

### A DSCloj namespace cannot be found

Remove the `dscloj.*` require and use `ai.obney.orc.orc-service.interface`. Do not add
DSCloj back merely to satisfy the old require.

### Function calling now surfaces an exception

The old hidden fallback has been removed. Treat the exception as a provider
failure and let the workflow's explicit retry policy handle it.

### Streaming handlers receive no recognized events

Read `:orc/event`, not `:dscloj/event`, and handle `:delta`, `:fields`, `:final`,
and `:error`.

### The provider is registered but calls still fail

Confirm that the registration alias exactly matches `:llm-provider`, the model
is valid for that provider, and the expected credential environment variable is
present in the process running the tenant poller.
