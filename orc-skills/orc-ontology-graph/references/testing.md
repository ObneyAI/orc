# Testing a graph-context node

A graph-context node tests without a model and without a network. Fake the effects. Keep the library real.

## Fake the embedder

A fake `Embedder` is deterministic and counts words into a fixed-size vector:

```clojure
(defn- bag-of-words [text]
  (reduce (fn [acc word] (update acc (mod (hash word) 64) inc))
          (vec (repeat 64 0.0))
          (re-seq #"[a-z]+" (str/lower-case text))))

(defn- fake-embedder [failing?]
  (reify embedder/Embedder
    (model-id [_] "fake-bag-of-words-v1")
    (embed-texts [_ texts]
      (when @failing? (throw (ex-info "the embedding model is down" {})))
      (mapv bag-of-words texts))))
```

The `failing?` atom switches an outage on. Catch the index up first with `catch-up-index!`, then set the switch, so only the query embedding fails.

Give the index a directory store under a temporary directory and delete it afterwards:

```clojure
{:ontology/store-id "test-store"
 :ontology/index-store (index-store/directory-index-store dir)
 :ontology/indexes {:meaning {:kind :vector :fields [:label :description]
                              :embedder (fake-embedder failing?)}}}
```

## Run the sheet with a fake provider

Use the public seam: `build-workflow!` and `execute` from `ai.obney.orc.orc-service.interface`, in a context from `ai.obney.orc.orc-service.test-helpers/with-async-test-context`. Pass the host keys through the helper's `:context` option so the code node's context carries them.

```clojure
(h/with-async-test-context [ctx {:context host-keys}]
  (build-workshop! ctx)
  (let [sheet-id (sheet/build-workflow! ctx definition)
        result (sheet/execute (assoc ctx :llm-provider :deterministic-provider)
                              sheet-id {:question question})]
    ...))
```

Replace the provider seam, `litellm.router/completion` (require `[litellm.router :as router]`), with a function that records every request and returns a fixed tool-call answer. Set `router/supports-function-calling?` to true and give the LLM node `:options {:use-function-calling? true :max-retries 0 :retry-delay-ms 1}`, so a fake answer the node rejects fails at once instead of retrying. A recorded request is a map; assert on its text with `(pr-str request)`. `with-async-test-context` also works with no options when the code node needs only the event store and tenant. A code node in the test namespace is named by its fully qualified string, such as `my.test-ns/graph-context-node`:

```clojure
(with-redefs [router/supports-function-calling? (constantly true)
              router/completion
              (fn [_provider request]
                (swap! requests conj request)
                {:id "response" :model "fake/model"
                 :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
                 :choices [{:finish-reason "tool_calls"
                            :message {:tool-calls [{:function {:name "submit_response"
                                                               :arguments "{\"answer\":\"...\"}"}}]}}]})]
  ...)
```

## Assert on the prompt

A request holds the real prompt the LLM leaf built, including every read value. Assert on its text:

- The best lexical match is present.
- The concept reachable only through a custom predicate is present.
- An unrelated concept is absent.
- The predicate name appears in a relationship line.

Also assert on the result:

- `(:status result)` is `:success` and `(get-in result [:outputs :graph-context])` holds the code node's write.
- `(get-in result [:outputs :answer])` is the LLM node's write.
- For a failing signal, `(:status result)` is `:failure`, `(:error result)` names the signal, and `requests` is empty.

## Check the fixture

State the claim the fixture makes, and assert it before the sheet runs:

- A direct `search` ranks the best match first.
- The custom-predicate-only concept has no `:lexical` score and a zero `:embedding` score in `:signal-scores`.
- `paths` over the custom predicate shows the route.

Then break the code node, for example by walking a different predicate, and confirm the test fails.

## Gate a live variant

A live test uses the real embedder and a real model. Gate it with `ai.obney.orc.orc-service.complex-e2e-support/with-real-openrouter`, which skips unless `ORC_OPENROUTER_E2E_TESTS` is `true` and `OPENROUTER_API_KEY` is set. The durable suite never calls a model.
