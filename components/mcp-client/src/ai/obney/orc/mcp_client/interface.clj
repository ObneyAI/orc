(ns ai.obney.orc.mcp-client.interface
  "Portable MCP client: connections over stdio and Streamable HTTP, tool
   discovery and calls, multi-server registries, lifecycle tracing, and
   JSON Schema to Malli conversion."
  (:require [ai.obney.orc.mcp-client.core.mcp-client :as mcp-client]
            [ai.obney.orc.mcp-client.core.schema-converter :as schema-converter]
            [ai.obney.orc.mcp-client.interface.schemas :as schemas]))

(defn connect
  "Connect to an MCP server.

   The accepted portable transports are exactly `:stdio` and
   `:streamable-http`. Unsupported transports throw `ExceptionInfo` with
   `:orc/error :mcp/unsupported-transport`."
  ([opts]
   (mcp-client/connect opts))
  ([opts trace-context]
   (mcp-client/connect opts trace-context)))

(defn create-trace-context
  "Create an MCP lifecycle trace context. An optional record function receives
   sanitized activities for persistence through the consumer's trace store."
  ([] (mcp-client/create-trace-context))
  ([record!] (mcp-client/create-trace-context record!)))

(defn trace-activities [trace-context]
  (mcp-client/trace-activities trace-context))

(defn supported-transports
  "The exact transport discriminators accepted by `connect`."
  []
  mcp-client/supported-transports)

(defn connection-schema
  "The public portable MCP connection configuration schema."
  []
  schemas/mcp-connection)

(defn connect-static
  "Create a deterministic in-process tool fixture. Not a portable transport."
  [opts]
  (mcp-client/connect-static opts))

(defn list-tools
  "List available tools from an MCP connection.
   Returns a vector of tool definitions with schemas."
  [mcp-conn]
  (mcp-client/list-tools mcp-conn))

(defn call-tool
  "Call a tool on an MCP connection.
   Returns the tool result."
  [mcp-conn tool-name args]
  (mcp-client/call-tool mcp-conn tool-name args))

(defn close
  "Close an MCP connection. Repeated closure is harmless."
  [mcp-conn]
  (mcp-client/close mcp-conn))

(defn create-registry
  "Create a registry of named MCP connections with auto-discovered tools.

   server-map is {\"server-name\" mcp-connection, ...}

   Returns a registry with all tools cataloged under prefixed names
   (e.g., \"linear/list_issues\"). Use with registry->call-tool-fn."
  [server-map]
  (mcp-client/create-registry server-map))

(defn registry->call-tool-fn
  "Create a multiplexing call-tool-fn from a registry.

   Routes 'server/tool' names to the appropriate connection.
   Non-namespaced tools are looked up across all servers (errors if ambiguous)."
  [registry]
  (mcp-client/registry->call-tool-fn registry))

(defn list-all-tools
  "List all tools in the registry with their prefixed names.
   Returns [{:prefixed-name \"linear/list_issues\" :server \"linear\" :name \"list_issues\" ...}]"
  [registry]
  (mcp-client/list-all-tools registry))

(defn close-all
  "Close all connections in a registry."
  [registry]
  (mcp-client/close-all registry))

(defn json-schema->malli
  "Convert JSON Schema to Malli schema, preserving descriptions.
   Returns a Malli schema suitable for ORC blackboard."
  [json-schema]
  (schema-converter/json-schema->malli json-schema))
