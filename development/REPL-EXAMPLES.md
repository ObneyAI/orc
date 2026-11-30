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

## components/gepa/src/ai/obney/orc/gepa/core/sampler.clj

```clojure
(comment
  ;; Example usage with 18 training examples, batch-size 3
  ;; 18 / 3 = 6 batches per epoch

  (def trainset-size 18)
  (def batch-size 3)

  ;; First epoch - iterations 0-5
  (epoch-shuffled-batch-sampler trainset-size batch-size 0) ; => e.g., [5 2 17]
  (epoch-shuffled-batch-sampler trainset-size batch-size 1) ; => e.g., [0 8 12]
  (epoch-shuffled-batch-sampler trainset-size batch-size 5) ; => e.g., [10 16 13] (last batch of epoch 0)

  ;; Second epoch - iterations 6-11 (reshuffled!)
  (epoch-shuffled-batch-sampler trainset-size batch-size 6) ; => different shuffle

  ;; Verify all indices are covered in one epoch
  (let [all-batches (for [i (range 6)]
                      (epoch-shuffled-batch-sampler trainset-size batch-size i))]
    (= (set (range trainset-size))
       (set (flatten all-batches)))) ; => true

  ;; With real trainset
  (def trainset [{:q "Q1" :a "A1"} {:q "Q2" :a "A2"} {:q "Q3" :a "A3"}
                 {:q "Q4" :a "A4"} {:q "Q5" :a "A5"} {:q "Q6" :a "A6"}])
  (get-minibatch-for-iteration trainset 2 0) ; => first 2 examples (shuffled)
  (get-minibatch-for-iteration trainset 2 1) ; => next 2 examples
  (get-minibatch-for-iteration trainset 2 2) ; => last 2 examples

  ;; After 3 iterations (one epoch), reshuffle
  (get-minibatch-for-iteration trainset 2 3) ; => new shuffle
  )
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/analyzer.clj

```clojure
(comment
  ;; Example analysis
  (analyze-tool {:name "searchLangfuseDocs"
                 :description "Semantic search over Langfuse docs"
                 :inputSchema {"type" "object"
                               "properties" {"query" {"type" "string"}}}})
  ;; => {:name "searchLangfuseDocs"
  ;;     :description "Semantic search over Langfuse docs"
  ;;     :capabilities #{:search}
  ;;     :category :data-access
  ;;     :malli-input [:map [:query :string]]
  ;;     :idempotent? true}

  (exploration-budget 15)
  ;; => {:patterns 10, :creative 5, :total 15}
  )
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/comparison.clj

```clojure
(comment
  ;; Example usage

  ;; Run single comparison
  (def result
    (run-comparison ctx
      phase1-sheet-id
      phase2-sheet-id
      {:question "How do I trace LLM calls in Langfuse?"}
      {:answer #"trace|Langfuse"}))

  (println (format-comparison-report result))

  ;; Run batch comparison
  (def batch-result
    (batch-comparison ctx
      phase1-sheet-id
      phase2-sheet-id
      [{:inputs {:question "How do I trace LLM calls?"}
        :expected {:answer #"trace"}}
       {:inputs {:question "What is the Python SDK?"}
        :expected {:answer #"Python|SDK"}}
       {:inputs {:question "How do sessions work?"}
        :expected {:answer #"session"}}]))

  (println (format-batch-summary batch-result)))
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/executor_generator.clj

```clojure
(comment
  ;; Example usage:
  (def sample-tool
    {:name "searchLangfuseDocs"
     :description "Search Langfuse documentation"
     :inputSchema {"type" "object"
                   "properties" {"query" {"type" "string"
                                          "description" "Search query"}}
                   "required" ["query"]}})

  ;; Generate executor code only
  (println (generate-executor-code {:tool-name "searchLangfuseDocs"
                                    :input-schema (:inputSchema sample-tool)}))

  ;; Generate complete namespace
  (println (generate-namespace-code {:tool-id (UUID/randomUUID)
                                     :tool-name "searchLangfuseDocs"
                                     :input-schema (:inputSchema sample-tool)}))

  ;; Build full executor definition
  (build-executor-definition sample-tool)
  )
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/executor_runtime.clj

```clojure
(comment
  ;; Example usage:

  ;; Generate and load an executor
  (require '[ai.obney.orc.mcp-sheet-builder.core.executor-generator :as gen])

  (def sample-tool
    {:name "searchLangfuseDocs"
     :inputSchema {"type" "object"
                   "properties" {"query" {"type" "string"}}
                   "required" ["query"]}})

  (def exec-def (gen/build-executor-definition sample-tool))

  (load-executor! (:tool-id exec-def)
                  (:tool-name exec-def)
                  (:source-code exec-def)
                  (:namespace-requires exec-def)
                  :checksum (:checksum exec-def))

  ;; Resolve and call
  (def exec-fn (get-executor "searchLangfuseDocs"))
  (exec-fn {:inputs {:query "test"} :context {}})

  ;; List loaded executors
  (list-loaded-executors)

  ;; Clear for testing
  (clear-registry!)
  )
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/executors.clj

```clojure
(comment
  ;; Example: Create a tool executor
  (def langfuse-search
    (make-tool-executor
     "searchLangfuseDocs"
     {:query "query"}
     :search-result))

  ;; Example: Use the generic executor
  (call-mcp-tool
   {:inputs {:tool-name "searchLangfuseDocs"
             :query "How to trace LLM calls?"}
    :context {:mcp-session nil}}))
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/generator.clj

```clojure
(comment
  ;; Example generation
  (def tools
    [{:name "searchDocs"
      :capabilities #{:search}
      :input-schema {"properties" {"query" {"type" "string"}}}}
     {:name "getPage"
      :capabilities #{:retrieval}
      :input-schema {"properties" {"path" {"type" "string"}}}}
     {:name "summarize"
      :capabilities #{:generate :transform}}])

  (generate-sheet
   {:tools tools
    :relationships []
    :patterns [{:pattern :research-compilation}]}
   {:pattern :research-compilation}))
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/intent_analyzer.clj

```clojure
(comment
  ;; Example usage
  (def sample-tools
    [{:name "searchLangfuseDocs"
      :description "Search Langfuse documentation"
      :capabilities #{:search}}
     {:name "getLangfuseDocsPage"
      :description "Get a specific documentation page"
      :capabilities #{:retrieval}}
     {:name "getLangfuseOverview"
      :description "Get high-level overview"
      :capabilities #{:retrieval}}])

  ;; Quick inference (no LLM)
  (infer-intent-from-keywords "I want to find information about Langfuse pricing")

  ;; Full LLM-based analysis
  (analyze-intent "I want to understand Langfuse pricing and compare plans" sample-tools)

  ;; Score tools against intent
  (let [intent (infer-intent-from-keywords "search for pricing information")]
    (rank-tools-by-relevance sample-tools intent)))
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/mcp_client.clj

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

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/patterns.clj

```clojure
(comment
  ;; Example usage
  (def tools
    [{:name "search" :capabilities #{:search} :idempotent? true}
     {:name "getPage" :capabilities #{:retrieval} :idempotent? true}
     {:name "summarize" :capabilities #{:generate :transform}}])

  (def rels
    [{:type :sequential :from "search" :to "getPage" :confidence 0.8}
     {:type :sequential :from "getPage" :to "summarize" :confidence 0.7}])

  (select-patterns tools rels))
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/relationships.clj

```clojure
(comment
  ;; Example usage
  (def tools
    [{:name "searchDocs" :capabilities #{:search} :idempotent? true
      :input-schema {"properties" {"query" {}}}}
     {:name "getPage" :capabilities #{:retrieval} :idempotent? true
      :input-schema {"properties" {"path" {}}}}
     {:name "summarize" :capabilities #{:generate :transform} :idempotent? true}])

  (detect-relationships tools))
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/schema_converter.clj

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

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/tool_relevance.clj

```clojure
(comment
  ;; Example usage with many tools
  (def many-tools
    [{:name "searchDocs" :capabilities #{:search} :description "Search docs"}
     {:name "getPage" :capabilities #{:retrieval} :description "Get page"}
     {:name "sendEmail" :capabilities #{:create} :description "Send email"}
     {:name "validateCode" :capabilities #{:validate} :description "Validate code"}
     {:name "generateReport" :capabilities #{:generate} :description "Generate reports"}
     {:name "searchAPI" :capabilities #{:search} :description "Search API"}
     {:name "fetchData" :capabilities #{:retrieval} :description "Fetch data"}
     {:name "transformData" :capabilities #{:transform} :description "Transform data"}])

  ;; Score all tools
  (def intent (intent/infer-intent-from-keywords "search for pricing documentation"))
  (score-all-tools many-tools intent)

  ;; Get suggestions
  (suggest-tools many-tools intent {:max-tools 5})

  ;; High-level API
  (select-tools-for-workflow many-tools "I want to search and compile pricing information"
                             {:max-tools 5
                              :exclude-tools ["sendEmail"]})

  ;; Format for display
  (-> (suggest-tools many-tools intent {:max-tools 5})
      format-tool-suggestion
      println))
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/core/validator.clj

```clojure
(comment
  ;; Example validation
  (validate-sheet
   {:blackboard {:query :string
                 :searchDocs-result [:map [:content :string]]}
    :workflow '(sheet/workflow "test"
                 (sheet/blackboard {:query :string})
                 (sheet/sequence "main"
                   (sheet/code "call-searchDocs"
                     :fn "..."
                     :reads [:query]
                     :writes [:searchDocs-result])))}))
```

## components/mcp-sheet-builder/src/ai/obney/orc/mcp_sheet_builder/workflows/builder.clj

```clojure
(comment
  ;; Example: Build a sheet from Langfuse tools
  (def result
    (build-sheet-directly
     {:mcp-opts {:preset :langfuse}
      :problem "Research Langfuse documentation"}))

  (:sheet result)
  (:validation result))
```

## components/ontology-service/src/ai/obney/orc/ontology/interface.clj

```clojure
(require '[ai.obney.orc.ontology.interface :as ontology]
         '[ai.obney.ontology.interface :as lib])

;; A custom graph, created through the component's interface.
(def graph-id (:ontology-id (ontology/create-ontology! ctx {:name "Biology"})))

(ontology/create-concept! ctx graph-id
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
