# ED-1. A thrown failure fails its node, naming its kind

- **Defect:** a leaf that threw an `Error` that is not an `Exception` (an `AssertionError`, a `StackOverflowError`) was never completed or failed. The leaf handler rethrew it (`todo_processors.clj`, `:else (throw t)`), and the run waited for the caller's deadline: `{:status :timeout :error "Execution timed out"}`, with no class named.
- **Fix:** the code executor and the leaf handler turn any non-blocking throwable into a node failure whose message names its class (`java.lang.AssertionError: boom`). Blocking conditions keep their handling.
- **Tests:** `thrown-failure-test`, 3 tests and 9 assertions. They fail with the fix reverted.
- **Contract change:** `ws2a-block-propagation-test/cycle2-execute-leaf-three-way-split` asserted the old rethrow. It now expects a failure naming `AssertionError`.
- **Test that simulated a crash with an `Error`:** `generated-child-receipts-test` threw a `java.lang.Error` from a child leaf to stand for a dead worker, relying on the old rethrow to leave the node incomplete. A live worker that catches a throw is not dead, so the test now simulates the death itself:
  - the leaf parks after its effect;
  - `crash-test-processors!` stops the processors and forgets in-flight work;
  - processors restart on a new instance id with a clock an hour later.

  Its assertions are unchanged (recovery, `:success`, two leaf runs, one tool call, the recorded receipt, one claim), plus a check that the parked leaf's late return changes nothing. It fails when the receipt lookup is disabled.
- **Not covered by a test:** `OutOfMemoryError` and other virtual-machine errors also become node failures, by the same rule.
