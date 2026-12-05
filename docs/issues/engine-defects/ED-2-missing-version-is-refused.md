# ED-2. A missing requested version is refused

- **Defect:** `execute … :use-version 99`, with only version 1 published, ran the draft and returned `:success`. `build-execution-snapshot` fell through to the draft branch.
- **Fix:** a missing requested version returns a not-found anomaly with `:reason :missing-version`. `execute` returns `{:status :failure :reason :missing-version :error "Version 99 of this sheet does not exist (missing_version)"}` and starts nothing.
- **Tests:** `missing-version-test`, 3 tests and 13 assertions. They fail with the fix reverted.
