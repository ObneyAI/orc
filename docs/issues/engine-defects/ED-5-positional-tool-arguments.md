# ED-5. Positional tool arguments arrive as given

- **Defect:** a tool called with positional arguments received a reshaped map. One value became `{"arg" v}`; two became a key and a value; a third and later were dropped. Under a map contract, `(lookup "query" "secret-value")` was silently paired into `{"query" …}` and passed validation.
- **Fix:** one map argument passes as that map. Positional arguments pass as the vector of those arguments, so a map contract reports `:invalid-arguments` without echoing supplied values. A call with no arguments still passes `{}`.
- **Tests:** `positional-tool-arguments-test`, 4 tests and 14 assertions, including a recursive researcher's generated code. They fail with the fix reverted.
- **Implication:** an MCP server that received `{"arg" v}` for a single non-map argument now receives a vector, which it may reject. Nothing in the repository depended on the old shape.
