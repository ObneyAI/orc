# Confirmed fragmentation blocks completion; suspected fragmentation remains reviewable health

Identity errors are load-bearing because they split one real entity across durable graph identities and corrupt retrieval, occurrence merge, and downstream evidence. The graph must not report a complete Evolution run while such an error is known. However, ORC also produces similarity- and neighborhood-based duplicate candidates whose evidence is intentionally probabilistic. Requiring every candidate count to reach zero would let detector sensitivity and corpus ambiguity redefine completion.

## Status

accepted.

## Considered Options

- **Require one aggregate fragmentation metric to equal zero** — rejected: it conflates proven identity violations with review candidates and makes completion depend on heuristic tuning.
- **Never include fragmentation in the exit gate** — rejected: a run that knows it split one entity into multiple landed identities is not complete merely because its competency questions currently pass.
- **Use a configurable suspected-fragmentation threshold as a correctness gate** — rejected as the default contract: thresholds may be useful operational policy, but they are not proof of identity correctness.
- **Hide suspected candidates until reviewed** — rejected: uncertainty is useful graph-health evidence and should remain visible.

## Consequences

- Any **Confirmed identity fragmentation** prevents the run outcome `complete` until corrected through a new linked attempt.
- **Suspected identity fragmentation** is reported separately with its evidence and may open a Review case; it does not automatically fail the run.
- Run reports and projections must expose confirmed and suspected counts separately. A single undifferentiated `fragmentation` score is insufficient for the completion decision.
- A detector promotion from suspected to confirmed requires a deterministic rule or an explicit reviewed decision with durable evidence.
- Competency-question success and identity correctness are independent obligations: passing CQs cannot launder a confirmed identity violation.
