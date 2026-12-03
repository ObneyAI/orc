(ns ai.obney.orc.mcp-client.interface-test
  "Tests for JSON Schema to Malli conversion through the client interface."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.mcp-client.interface :as msb]))

(def sample-tavily-tools
  [{:name "tavily_search"
    :description "Search the web for information using Tavily"
    :inputSchema {"type" "object"
                  "properties" {"query" {"type" "string"
                                         "description" "Search query"}}
                  "required" ["query"]}
    :outputSchema {"type" "string"}}
   {:name "tavily_extract"
    :description "Extract content from URLs"
    :inputSchema {"type" "object"
                  "properties" {"urls" {"type" "array"
                                        "items" {"type" "string"}
                                        "description" "URLs to extract from"}}
                  "required" ["urls"]}
    :outputSchema {"type" "string"}}
   {:name "tavily_qna"
    :description "Answer questions based on web search"
    :inputSchema {"type" "object"
                  "properties" {"query" {"type" "string"}}
                  "required" ["query"]}
    :outputSchema {"type" "string"}}])

(deftest json-schema-malli-conversion-integration
  (testing "converts MCP tool schemas to Malli"
    (let [tool-schema (get-in (first sample-tavily-tools) [:inputSchema])
          result (msb/json-schema->malli tool-schema)]
      (is (vector? result))
      (is (= :map (first result))))))

(deftest nested-object-schema-conversion
  (testing "converts deeply nested object schemas"
    (let [nested-schema {"type" "object"
                         "properties" {"search_config" {"type" "object"
                                                        "properties" {"query" {"type" "string"}
                                                                      "options" {"type" "object"
                                                                                 "properties" {"limit" {"type" "integer"}}}}}}}
          result (msb/json-schema->malli nested-schema)]
      (is (vector? result))
      (is (= :map (first result))))))

(deftest array-of-objects-schema-conversion
  (testing "converts array of objects schema"
    (let [array-schema {"type" "array"
                        "items" {"type" "object"
                                 "properties" {"url" {"type" "string"}}}}
          result (msb/json-schema->malli array-schema)]
      (is (vector? result))
      (is (= :vector (first result))))))
