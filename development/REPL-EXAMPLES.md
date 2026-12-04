# Component REPL examples

These examples preserve the original REPL forms and source paths from revision
`7cf444ec`. To reproduce an example that uses private helpers, evaluate its
individual forms in the indicated namespace at that revision.

## components/file-store-s3/src/ai/obney/orc/file_store_s3/core.clj

```clojure
(comment
  ;; Example usage with LocalStack
  (def file-store
    (p/start (->S3FileStore {:s3-bucket "orc-files"
                             :localstack/enabled true
                             :localstack/endpoint "http://localhost:4566"
                             :aws/region "us-east-1"})))

  (def file-id (random-uuid))

  (p/put-file file-store
              {:file-id file-id
               :file-contents (byte-array (.getBytes "Hello, world!"))})

  (String. (p/get-file file-store {:file-id file-id}))

  "")
```

## components/mcp-client/src/ai/obney/orc/mcp_client/core/mcp_client.clj

```clojure
(comment
  ;; Example: Create a static client with Langfuse tools
  (def conn (connect {:preset :langfuse}))
  (list-tools conn)

  ;; Example: Create a Streamable HTTP client
  (def http-conn (connect {:type :streamable-http
                           :server-id "langfuse"
                           :url "https://langfuse-mcp.example.com"
                           :api-key "..."}))
  (list-tools http-conn)

  ;; Example: Multi-server registry
  (def registry (create-registry {"langfuse" (connect {:preset :langfuse})
                                   "exa" (connect {:preset :exa})}))
  (list-all-tools registry)
  (def multi-call (registry->call-tool-fn registry))
  ;; (multi-call "langfuse/searchLangfuseDocs" {:query "tracing"})
  ;; (multi-call "exa/web_search_exa" {:query "MCP protocol"})
  )
```

## components/mcp-client/src/ai/obney/orc/mcp_client/core/schema_converter.clj

```clojure
(comment
  ;; Example conversions
  (json-schema->malli
   {"type" "object"
    "properties" {"query" {"type" "string" "description" "Search query"}
                  "limit" {"type" "integer" "default" 10}}
    "required" ["query"]})
  ;; => [:map
  ;;     [:query [:string {:description "Search query"}]]
  ;;     [:limit {:optional true} :int]]

  (json-schema->malli
   {"type" "array"
    "items" {"type" "string"}
    "description" "List of keywords"})
  ;; => [:vector {:description "List of keywords"} :string]
  )
```

## components/ontology-service/src/ai/obney/orc/ontology/interface.clj

```clojure
(require '[ai.obney.orc.ontology.interface :as ontology]
         '[ai.obney.ontology.interface :as lib])

;; A custom graph, created through the library's public interface.
(def graph-id (:ontology-id (lib/create-ontology! ctx {:name "Biology"})))

(lib/create-concept! ctx graph-id
  {:uri "urn:biology:plant" :label "Plant" :description "A photosynthetic organism."})

;; Search it with the library's public search.
(mapv :label (lib/search ctx graph-id {:query-text "photosynthetic"
                                       :signals #{:lexical}}))

;; The tenant's learning ontology and what it holds for a node type.
(ontology/learning-ontology! ctx)
(ontology/get-description ctx :node-type :llm)
(ontology/get-claims ctx :node-type :llm)

;; Replay an earlier ORC's learning history into the learning ontology.
(ontology/cut-over! ctx)
```

## components/orc-service/src/ai/obney/orc/orc_service/core/executor.clj

```clojure
(comment
  ;; Example usage:

  ;; 1. Setup providers (do once at app startup)
  (setup-providers!)

  ;; 2. Define a node and blackboard
  (def example-node
    {:instruction "Given the question, provide a clear and concise answer."
     :reads [:question]
     :writes [:answer]})

  (def example-blackboard
    {:question {:key :question :schema :string :value "What is 2+2?" :version 1}
     :answer {:key :answer :schema :string :value nil :version 0}})

  ;; 3. Execute
  (execute-leaf example-node example-blackboard :openrouter)
  ;; => {:status :success, :outputs {:answer "4"}, :duration-ms 1234}

  ;; 4. Or use mock for testing
  (execute-leaf-mock example-node example-blackboard)
  ;; => {:status :success, :outputs {:answer "mock-value-for-answer"}, :duration-ms 0}
  )
```

## components/orc-service/test/ai/obney/orc/orc_service/rlm_mode_test.clj

```clojure
(comment
  ;; Run individual test
  (clojure.test/run-tests 'ai.obney.orc.orc-service.rlm-mode-test)

  ;; Run specific test
  (clojure.test/test-vars [#'rlm-mode-llm-primitive-test])
  (clojure.test/test-vars [#'rlm-store!-returns-stored-value-test])
  )
```

## components/orc-service/test/ai/obney/orc/orc_service/rlm_tree_executor_test.clj

```clojure
(comment
  ;; Run individual test
  (clojure.test/run-tests 'ai.obney.orc.orc-service.rlm-tree-executor-test))
```
