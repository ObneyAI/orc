# Engine defects

General defects in ORC's engine, found by tests and by review against the engine's spec, and fixed test-first. One, in the deprecated terminal researcher, is recorded and not fixed.

| Issue | Defect | Status |
|---|---|---|
| [ED-1](ED-1-thrown-failures-fail-the-node.md) | A thrown failure that is not an exception hangs the run until its deadline | Fixed |
| [ED-2](ED-2-missing-version-is-refused.md) | A missing requested version runs the draft | Fixed |
| [ED-3](ED-3-start-or-join.md) | Start-or-join loses the first caller and hands one run's result to a different request | Fixed |
| [ED-4](ED-4-unknown-node-options-are-rejected.md) | Unknown node options are silently ignored | Fixed |
| [ED-5](ED-5-positional-tool-arguments.md) | Positional tool arguments are reshaped or dropped | Fixed |
| [ED-7](ED-7-execution-family-lists-routing-steps.md) | The execution family omits the routing steps of a fast-path tree | Fixed |
| [ED-6](ED-6-terminal-final-answer-stray-quote.md) | The terminal researcher's final answer keeps a stray quote | Recorded; not fixed |

The spec change for ED-1 to ED-5 is in `specs/orc-service.allium`:
- `AnyThrownFailureFailsTheNode`;
- `RejectRunForMissingVersion`;
- `JoinWorkflowExecution`, `RejectConflictingExecutionIdentifier` and `ExecutionIdentifiersAreUnique`;
- `UnknownNodeOptionsAreRejected`;
- `PositionalToolArgumentsArriveAsGiven`.
