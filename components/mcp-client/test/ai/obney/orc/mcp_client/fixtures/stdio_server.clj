(ns ai.obney.orc.mcp-client.fixtures.stdio-server
  (:require [cheshire.core :as json])
  (:gen-class))

(defn- respond! [message]
  (println (json/generate-string message))
  (flush))

(def ^:private rich-tool
  {:name "search_docs"
   :description "Search documents"
   :inputSchema {:type "object"
                 :properties {:query {:type "string" :description "Search query"}
                              :limit {:type "integer" :default 10 :description "Maximum hits"}
                              :filters {:type "object"
                                        :description "Result filters"
                                        :properties {:kind {:type "string"}
                                                     :since {:type "integer"}}
                                        :required ["kind"]}
                              :tags {:type "array"
                                     :description "Tags to match"
                                     :items {:type "string"}}}
                 :required ["query"]}})

(defn -main [& literal-args]
  (dotimes [i 200]
    (binding [*out* *err*] (println "fixture diagnostic" i)))
  (doseq [line (line-seq (java.io.BufferedReader. *in*))]
    (let [{:keys [id method params]} (json/parse-string line true)]
      (case method
        "initialize"
        (respond! {:jsonrpc "2.0" :id id
                   :result {:protocolVersion "2025-03-26"
                            :capabilities {:tools {}}
                            :serverInfo {:name "orc-test" :version "1"}}})

        "notifications/initialized" nil

        "tools/list"
        (respond! {:jsonrpc "2.0" :id id
                   :result {:tools (cond-> [{:name "literal_args"
                                             :description "Returns literal process arguments"
                                             :inputSchema {:type "object" :properties {}}}
                                            {:name "echo"
                                             :description "Echo arguments"
                                             :inputSchema {:type "object"}}]
                                     (some #{"rich-schema"} literal-args) (conj rich-tool)
                                     (some #{"duplicate-tools"} literal-args)
                                     (conj {:name "echo"
                                            :description "Echo arguments again"
                                            :inputSchema {:type "object"}}))}})

        "tools/call"
        (respond! {:jsonrpc "2.0" :id id
                   :result (if (= "literal_args" (:name params))
                             {:content [{:type "text" :text (json/generate-string literal-args)}]}
                             {:content [{:type "text"
                                         :text (json/generate-string (:arguments params))}]})})

        (when id
          (respond! {:jsonrpc "2.0" :id id
                     :error {:code -32601 :message "method not found"}}))))))
