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
- **Tests:** `start-or-join-test`, 6 tests and 28 assertions. They fail with the fix reverted.
- **Known limits:**
  - A stored start without a fingerprint (legacy events, or the no-inputs path) joins on a sheet match alone.
  - Simultaneous starts are exercised with three threads.
  - Uniqueness of delegated child identifiers rests on the existing deterministic child identifier and `delegate-identity-test`; there is no dedicated test.
