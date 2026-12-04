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

## Record claims in a test

ORC records claims itself, from consolidation, mints, harvests and conversions. A test that needs claims records them through the same command, `:living-description/record-claim-deltas`, on a context that defines the claim index:

```clojure
(require '[ai.obney.orc.ontology.interface :as ontology]
         '[ai.obney.ontology.colbert :as colbert]
         '[ai.obney.ontology.index-store :as index-store]
         '[ai.obney.grain.command-processor-v2.interface :as cp]
         '[ai.obney.grain.time.interface :as time])

;; host-keys, passed through with-async-test-context's :context option
{:ontology/store-id "test-store"
 :ontology/index-store (index-store/directory-index-store dir)
 :ontology/indexes {ontology/claim-index-id
                    (ontology/claim-index-definition
                      (colbert/model (colbert/encoder {}) ontology/description-model-settings))}}

(cp/process-command
  (assoc ctx :command
         {:command/name :living-description/record-claim-deltas
          :command/id (random-uuid) :command/timestamp (time/now)
          :granularity :tree-class :target-identifier target-id
          :evidence-event-count 0
          :claim-set-version (ontology/get-claim-set-version ctx :tree-class target-id)
          :deltas [{:operation :add :kind :weakness
                    :content "Fails on supplier invoices that are scanned handwritten notes."
                    :context-guard nil :recommendation nil :episodes []
                    :from-legacy-corpus false :evidence-basis :authored}]}))
```

The command refuses a stale `:claim-set-version`, so read it just before each decision. The ColBERT model runs in the JVM from a cached checkpoint and needs `--add-opens=java.base/java.nio=ALL-UNNAMED` and `--add-opens=java.base/sun.nio.ch=ALL-UNNAMED`. The root `deps.edn` aliases set them; a run from a component directory passes them with `-J`.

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

Register a scripted provider and point the context at it. Each scripted reply is a step's output values. ORC checks it against the step's reply contract in the step's own request mode, exactly as it checks a provider's reply, so leave the node's request mode as production sets it. The provider keeps every request it received; a request is a map, so assert on its text with `(pr-str request)`. A reply the contract refuses fails the step, as a refused provider reply does. `with-async-test-context` also works with no options when the code node needs only the event store and tenant. A code node in the test namespace is named by its fully qualified string, such as `my.test-ns/graph-context-node`:

```clojure
(require '[ai.obney.orc.orc-service.interface :as orc])

(orc/register-provider! :scripted-workshop
                        {:provider :scripted
                         :replies [{:answer "..."}]})  ; or :reply-fn (fn [request] {:answer "..."})

(let [ctx (assoc ctx :llm-provider :scripted-workshop)
      sheet-id (orc/build-workflow! ctx definition)
      result (orc/execute ctx sheet-id {:question question})]
  (orc/scripted-provider-requests :scripted-workshop))  ; the requests, in order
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
