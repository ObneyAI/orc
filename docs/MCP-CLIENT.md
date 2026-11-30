# MCP Client

The `mcp-client` add-on component (`ai.obney.orc.mcp-client.interface`) connects ORC applications to MCP tool servers. It speaks MCP over stdio and over Streamable HTTP. It depends only on `clj-http` and `cheshire`; the engine supplies logging at run time. See [PACKAGES.md](PACKAGES.md) for the add-on coordinate.

## Connections

```clojure
(require '[ai.obney.orc.mcp-client.interface :as mcp])

(def conn
  (mcp/connect {:type :stdio :server-id "fs" :command "npx"
                :args ["-y" "@modelcontextprotocol/server-filesystem" "/data"]
                :working-directory "/data"}))

(def http-conn
  (mcp/connect {:type :streamable-http :server-id "docs"
                :url "https://your-mcp-server.example/mcp"}))

(mcp/list-tools conn)
(mcp/call-tool conn "list_directory" {:path "/data"})
(mcp/close conn)
```

`(mcp/supported-transports)` returns the transports `connect` accepts, `#{:stdio :streamable-http}`. `(mcp/connection-schema)` returns the Malli schema of a connection configuration. A connection config with any other transport throws `ExceptionInfo` with `:orc/error :mcp/unsupported-transport` before a connection exists. A connection becomes usable only after MCP initialization completes. Concurrent requests are matched to their own responses. A closed connection rejects further calls, and closing twice is harmless.

A server that lists two or more tools with the same name fails `list-tools` with `ExceptionInfo` carrying `:orc/error :mcp/duplicate-tool-names`, `:mcp/server-id` and `:mcp/duplicate-names`, and a message naming the duplicates. `connect-static` fails the same way at connect, and `create-registry` fails over such a connection.

A tool result that the server marks `isError` fails the call: `call-tool` throws `ExceptionInfo`, and `:orc.tool/message` in its `ex-data` carries the server's error text.

`connect-static` builds an in-process fixture from a tool list and a handler, for deterministic tests:

```clojure
(mcp/connect-static {:type :static
                     :tools [{:name "echo" :inputSchema {:type "object"}}]
                     :call-tool-handler (fn [tool args] {:echo args})})
```

## Registries

A registry names several connections and catalogs their tools as `server/tool`:

```clojure
(def registry (mcp/create-registry {"fs" conn "docs" http-conn}))
(mcp/list-all-tools registry)
(def call-tool-fn (mcp/registry->call-tool-fn registry))
(call-tool-fn "fs/list_directory" {:path "/data"})
```

An unprefixed tool name routes to the one server that has it; a name that more than one server has is an error. `(mcp/close-all registry)` closes every connection.

## Tracing

`(mcp/create-trace-context)` returns a context for `connect`'s second argument. It records sanitized lifecycle activities (no secrets or arguments), readable with `(mcp/trace-activities trace-context)`. Passing a `record!` function to `create-trace-context` forwards each activity to the consumer's trace store.

## Using the client in a tree

A tool leaf calls tools through the `:call-tool-fn` in the execution context. Contracts declared on the node govern each call before it reaches the server:

```clojure
(sheet/tool "list-reports" :tool "list_directory"
  :reads [:path] :writes [:listing]
  :tool-contracts {"list_directory" {:arguments [:map [:path :string]]}})
```

A `repl-researcher` node lists the tools it may call under `:mcp-tools`.

## Schemas

`(mcp/json-schema->malli json-schema)` converts a tool's JSON Schema into a Malli schema, keeping descriptions and defaults (as Malli `:description` and `:default` properties), nested objects and arrays, and marking optional fields, for use as a blackboard schema. It accepts the keyword-keyed schemas `list-tools` returns as well as string-keyed JSON Schema.
