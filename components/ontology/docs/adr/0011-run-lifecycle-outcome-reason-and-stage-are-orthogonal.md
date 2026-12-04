# Run lifecycle, outcome, reason, and stage are orthogonal

Current returned statuses such as `failed-at-survey`, `failed-at-model-extract`, `failed-cq`, and `partial-reconcile` combine four different questions: whether execution is still active, whether useful work landed, why execution terminated, and where a failure occurred. This creates an expanding keyword vocabulary and makes consumers parse status names to recover domain facts.

## Status

accepted.

## Decision

An Evolution record separates:

- **Run lifecycle:** `pending`, `running`, `blocked`, or `terminal`;
- **Run outcome:** when terminal, `complete`, `partial`, `failed`, or `cancelled`;
- **Termination reason:** a typed reason such as CQ-gate success, CQ unanswerability, domain-budget exhaustion, confirmed fragmentation, Source refusal, or Execution failure;
- **Failed stage:** the separately recorded stage identity when a failure is stage-attributable.

Mandatory and optional capabilities are declared in the accepted run configuration before execution. A failure cannot retroactively weaken that declaration.

## Considered Options

- **Keep one status keyword per stage and cause** — rejected: it produces a cross-product enum and forces string/keyword-name parsing.
- **Treat partial as successful completion** — rejected: useful landed work does not discharge unmet mandatory obligations.
- **Make every optional retrieval-signal outage partial** — rejected: a capability explicitly declared optional may degrade without changing the outcome, provided the degradation is surfaced.
- **Choose whether a capability was optional after it fails** — rejected: this permits false-green reclassification.

## Consequences

- `complete` requires every declared mandatory obligation, CQ exit criteria, and zero Confirmed identity fragmentation.
- `partial` means useful work landed while at least one mandatory obligation remained unmet; it remains a non-success outcome.
- `failed` means no acceptable overall result or a hard invariant prevented acceptance. `cancelled` records caller/system cancellation rather than mislabeling it as domain failure.
- `blocked` is reserved for a nonterminal lifecycle state only when a genuine resumable execution frontier exists.
  Current ORC `blocked` roots are terminal and therefore do not satisfy that condition: a review-held Evolution
  attempt becomes terminal `partial|failed / review_required`, while its Review case owns the waiting state and any
  approved correction starts a distinct linked run.
- Optional capability degradation is explicit in the Evolution record and returned report even when the outcome remains `complete`.
- An optional-stage Execution failure creates an immutable degradation linked to that exact failure, leaves the run
  active, and does not mark the stage completed.
- A mandatory child-stage failure is recorded before lifecycle mutation. The containing ORC workflow fails
  deterministically, and the Evolution becomes terminal only after its linked root Execution is durably terminal and
  correlated to that exact stage failure. This preserves events-first crash recovery and first-terminal immutability.
- Source refusal remains distinct from Execution failure. An empty or evidence-empty Source pass stays refused with
  extraction incomplete; the whole-run unreconciled-Source exit rule owns its eventual terminal outcome.
- Compatibility adapters may translate the normalized record into legacy status keywords, but canonical consumers do not infer reason or stage from an outcome name.
