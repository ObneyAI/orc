# ED-4. Unknown node options are rejected by name

- **Defect:** node option keys were checked only when `:fallback-models` was present (`validate-model-config-keys!`). A misspelt option on any other node was silently ignored.
- **Fix:** `reject-unknown-node-options!` always checks. The error names every unknown option and lists the known ones (ex-data `:type :unknown-node-option`).
  - The known keys were enumerated from what each executor consumes.
  - A `parallel` node's leading map without `:node-type` or `:type` is now read as options, so an unknown key in it is refused.
- **Exception:** the retired `:context` option is still accepted and dropped on model, decision, condition and researcher nodes, so stored definitions keep loading. The spec records this.
- **Tests:** `unknown-node-options-test`, 5 tests and 54 assertions. They fail with the fix reverted. `every-known-option-still-builds` guards against refusing a known option.
