# PROTOTYPE — P-9P1 atomic file-backed Producer-input intake — WIPE ME

Question: can the current public ORC full-context value-log seam and Grain's
tenant-scoped vector append with CAS hydrate a terminal file-backed value and
atomically record either one attempt plus every bounded occurrence or one
permanent failure, without a new Grain primitive?

This is throwaway mechanism evidence, not production code, a specification, or
a test. It intentionally owns no Allium obligations.

Run the deterministic batch scenario with one command from the repository root:

```bash
clojure -Sdeps '{:paths ["development/prototypes/p9p1_atomic_intake_PROTOTYPE_WIPE_ME/src"]}' -M:dev -m p9p1-prototype.main
```

The command prints the full relevant state after every case. The pure intake
planner is in `logic.clj`; the batch/TUI-shaped rendering is in `formatter.clj`;
`main.clj` is only the real ORC/Grain harness and driver.

Scratch event/value/cache files are created under the operating-system temp
directory with `P9P1-PROTOTYPE-WIPE-ME` in their names. They are deliberately
not deleted by this prototype run. The durable answer belongs in `EVIDENCE.md`;
the source and scratch files should be deleted only after the orchestrator has
captured and independently inspected that answer.
