# ED-1. A thrown failure fails its node, naming its kind

- **Defect:** a leaf that threw an `Error` that is not an `Exception` (an `AssertionError`, a `StackOverflowError`) was never completed or failed. The leaf handler rethrew it (`todo_processors.clj`, `:else (throw t)`), and the run waited for the caller's deadline: `{:status :timeout :error "Execution timed out"}`, with no class named.
- **Fix:** the code executor and the leaf handler turn any non-blocking throwable into a node failure whose message names its class (`java.lang.AssertionError: boom`). Blocking conditions keep their handling.
- **Tests:** `thrown-failure-test`, 3 tests and 9 assertions. They fail with the fix reverted.
- **Contract change:** `ws2a-block-propagation-test/cycle2-execute-leaf-three-way-split` asserted the old rethrow. It now expects a failure naming `AssertionError`.
- **Not covered by a test:** `OutOfMemoryError` and other virtual-machine errors also become node failures, by the same rule.
