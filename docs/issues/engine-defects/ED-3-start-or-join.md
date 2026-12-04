# ED-3. Start or join an execution by its identifier

- **Defect:**
  - Concurrent `execute` calls with one caller-supplied `:tick-id` ran the work once, but the first caller timed out: `register-completion!` overwrote its waiter. Its expiry then wrote a terminal timeout for a run that had succeeded.
  - A later call with the same `:tick-id` and a different input received the first run's result.
- **Fix:**
  - The completion registry keeps every waiter per tick id.
  - Starting compares the stored request (a fingerprint of sheet, inputs, version, draft flag and instructions) and refuses a mismatch with `:reason :execution-identifier-conflict`.
  - `execute` retries a caller-supplied start once on a CAS conflict.
  - A waiter whose wait expires re-checks the durable result and never times out a succeeded execution.
  - A joined caller whose own wait expires returns `:timeout` without cancelling the shared execution.
  - `execute-stream` shares these helpers, so a streaming start joins exactly as `execute` does.
  - A streaming caller that joins an already finished execution receives its result and a `:stream-closed` envelope with reason `:completed`. Subscriptions are live, so the finished run's `:tick-completed` would never reach it.
  - A conflicting streaming request receives its refusal on its own subscription only. Before, the `:error` envelope reached every subscription of the tick, including the original caller's stream.
- **Tests:**
  - `start-or-join-test`, 6 tests and 28 assertions;
  - `stream-start-or-join-test`, 7 tests and 35 assertions.

  With the streaming source reverted, 6 of the 7 streaming tests fail (14 assertions). The seventh, a sequential join, guards behaviour that already worked.
- **Known limits:**
  - A stored start without a fingerprint (legacy events, or the no-inputs path) joins on a sheet match alone.
  - Simultaneous starts are exercised with three threads.
  - Uniqueness of delegated child identifiers rests on the existing deterministic child identifier and `delegate-identity-test`; there is no dedicated test.
