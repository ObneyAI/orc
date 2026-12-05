# ED-7. The execution family lists summarized routing steps

- **Defect:** on ORC's ephemeral routing path, sequences, fallbacks and conditions are recorded only as steps of a `:sheet/ephemeral-evaluations-recorded` summary. `get-execution-family` read only node completions, so for a fast-path tree it listed every leaf and no routing step. Adding a judge to one composite moves the tree off the fast path, so it also changed what the family returned. GEPA's failure analysis reads fallback and condition entries to tell an absorbed failure from a cause, so on a fast-path tree it treated a failure that a fallback absorbed as a cause.
- **Fix:** the family lists each summarized routing step, in order, beside the durable node executions.
  - Each step carries `:ephemeral? true`, its node, node kind, status, failure message or check failure, its summary's `:event-id` and its `:step-index`, and `:recorded-at`.
  - A step has no inputs, outputs, usage or timing of its own.
  - A composite recorded durably appears once, as a durable entry.
- **Tests:**
  - `execution-family-ephemeral-steps-test`, 7 tests and 39 assertions;
  - GEPA's `failure-reason-test/a-fast-path-fallback-that-absorbed-a-leaf-failure-is-not-a-cause`.

  With the steps removed from the read, 6 of the 7 family tests fail (23 assertions), and so does the GEPA test. The seventh guards that a durable composite is listed once.
- **Contract change:** `execution-family-test` and `researcher-nullable-write-test` compared every family entry with a node completion. They now compare durable entries with their completions as before, and check that steps carry no values.
