# Review cases own remediation of unlanded work

Resolve-identity-then-commit makes the old Landing gate and Unverified draft lifecycle unnecessary: a draft either resolves and commits in its window or does not enter the ontology. Keeping an unresolved draft as a mutable, potentially landable ontology object would reintroduce a shadow state whose identity and consumer visibility are ambiguous.

Transparency and remediation still require durable evidence. A rejected item is therefore preserved as an immutable **Draft quarantine**; an intentional source-level gate is a **Source refusal**; and a system, transport, timeout, or delegate fault is an **Execution failure**. EV-8 opens a **Review case** from one Draft quarantine. Generalizing Review cases to other evidence types requires an explicit later contract rather than an untyped reference.

## Status

accepted. The terminology and target behavior are ratified; Draft-quarantine and Review-case durability are not yet fully implemented and must not be reported as present behavior.

## Considered Options

- **Retain Unverified drafts and approve them into the graph later** — rejected: later approval could bypass the governing Model-spec, identity resolution, and current graph state, while consumers would need rules for a second ontology visibility state.
- **Drop rejected drafts and rely on logs** — rejected: it prevents forensic explanation, trend analysis, and human remediation after logs expire or context changes.
- **Treat every failure as a Source refusal** — rejected: intentional domain refusal, malformed data, and infrastructure failure have different causes and recovery paths.
- **Allow a reviewer to waive identity or well-formedness checks** — rejected: review may correct evidence, input, vocabulary, or modeling decisions but cannot make an invalid identity safe.
- **Mutate a quarantined draft in place** — rejected: it destroys the exact evidence that explains the original decision and obscures which Model-spec and graph snapshot governed it.

## Consequences

- Landing gate and Unverified draft are retired from the behavioral model.
- A Draft quarantine records the rejected draft identity/reference, reason, source/pass and container/row provenance, governing Model-spec revision, trace, and bounded payload evidence. Large or sensitive payloads are referenced or hashed rather than copied without limit.
- An Accepted-draft contribution is immutable occurrence-level attribution created atomically when a resolved draft mints a Concept. Quarantine forbids that exact occurrence from contributing; it does not invalidate a legitimate pre-existing Concept that happens to share the canonical URI.
- A Review case may be open, correction-in-progress, resolved, or dismissed and records the reviewer, decision, and links to corrective work. Corrective work cannot start while the original run still has a requested Review hold awaiting terminal reconciliation.
- Review commands derive the tenant-scoped Ontology reviewer from authenticated operation context and deny by default through an injected authorization capability; command payloads never choose reviewer identity.
- A Review hold is an authorized, case-scoped request to stop one still-running attempt. Because ORC `blocked` is a terminal execution result, the correlated Evolution attempt also becomes immutable terminal `partial|failed / review_required`; the Review case, not the finished run, owns the human waiting state.
- Correction approval creates a distinct causally linked Evolution run with an explicit fresh budget and corrected Source input. It never resumes the terminal ORC tick or mutates the original run. Only accepted evidence from that new run resolves the case and may pass resolve-identity-then-commit and land.
- Failed, cancelled, timed-out, or review-required corrective runs remain immutable history and return the case to open for a separately authorized attempt, but only after their exact linked ORC trace is durably terminal and the domain outcome is reconciled. Dismissal closes the case without rewriting either run.
- Refusal is terminal for the affected Source pass, not necessarily for all future passes over a corrected source.
- Existing Source-refusal persistence is a useful implemented foundation. Current malformed-draft quarantine and ordinary execution-failure reporting do not yet provide the complete domain-level lifecycle ratified here; this is an explicit implementation/spec divergence to slice later.
