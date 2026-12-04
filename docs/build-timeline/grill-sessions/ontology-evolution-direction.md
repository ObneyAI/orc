# Ontology evolution direction grill

Status: ratified; behavioral decisions tended into `specs/ontology.allium`.

This grill challenged the full ontology inventory, the Claude artifact, current
code and tests, historic failures, deployed ORC consumers, the glossary, and the
existing behavior-tree principles. Its detailed evidence and claim ledger live
in the companion [ontology direction audit](../issues/ontology-direction-audit.md)
and [public-surface distillation](../issues/ontology-evolver-surface-distillation.md).

## Decision walkthrough

1. One Evolution run is one prebuilt, versioned ORC workflow execution. Durable
   submethodologies compose through `:delegate`; atomic direct LLM/code leaves
   remain valid. Decomposition follows responsibility, not node count.
2. The CQ objective loop uses ORC's existing whole-tree `:running` re-tick with
   a separate `:max-ticks` safety cap. No new loop primitive is required.
3. Runtime retrieval is graph-native and assertion-driven. Ontology-scoped BFS
   is first-class and fused with declared lexical, embedding, or ColBERT signals.
4. Resolve-identity-then-commit retires Landing gate and Unverified draft.
   Immutable quarantine, refusal, execution failure, and Review case facts make
   non-landed work transparent without creating a mutable pre-landed concept.
5. Confirmed fragmentation blocks completion; suspected fragmentation remains
   visible health/review evidence.
6. Extraction fan-out is observable through bounded attributed Container
   extraction attempts, while the exact safe ORC-native topology is free.
7. Evolution-minted concepts carry an immutable direct Minting-revision pointer.
   Carry-forward offers prior knowledge, supports keep/update/retire, and
   abstains under uncertainty without bypassing current evidence.
8. `run-evolution!` is the canonical authorized, tenant-scoped public operation.
   Legacy builders remain explicitly separate and deprecated pending proof or a
   breaking removal.
9. Grain Evolution records and ORC Execution traces are linked durable layers:
   domain lifecycle and decisions in one, tick/node mechanics in the other.
10. Lifecycle, outcome, Termination reason, and Failed stage are orthogonal.
    One durable parent budget governs all delegates and CQ interventions.
    Ontology owns its durable reservation ledger: each Evolution-specific
    delegated stage reserves inside a thin versioned wrapper against the real
    child Execution trace before work begins. Reusable stage behaviors do not
    mint another allocation. ORC separately owns generic provider-call and
    safety limits and propagates their root identity through ordinary delegates
    and researcher descendants. Injected capabilities are test seams and trace
    reconciliation is audit; neither replaces the durable reservation command.
11. CQ interventions are bound to their target and baseline before execution;
    system failure never proves a question unanswerable.
12. SHACL support is versioned and fail-closed. Metadata-rich RDF relationships
    use stable-IRI statements while retaining their ordinary triples.
13. A Terminal account is immutable. Cancellation first durably cancels the
    linked ORC execution; an unlinked run is not cancellable, a caller wait
    timeout is not a domain timeout, and an already-terminal execution beats a
    racing cancellation request. Later learning creates a linked corrective
    attempt rather than rewriting history.
14. Terminal classifications are cause-shaped and server-derived. Consumers
    and LLM nodes never submit Run outcome, Termination reason, or Failed stage.
    Exit-gate evaluation begins only after the linked ORC trace is durably
    terminal and reads projected domain facts.
15. Evolution stages have one narrative order: survey, requirements,
    vocabulary, model, extraction, reconcile, axiom/TBox, validation, CQ
    evaluation, fragmentation check, then export. Missing-stage selection uses
    this order rather than iteration order over the mandatory-stage set.

## Delivery gate

Finish IK-2, IK-3b, and IK-5 as obligation-mapped public-boundary tracer slices;
then perform IK-6 whole-spec integration and the current five-source live proof.
Delta extensions, GM expansion, system split, and broad documentation redesign
remain downstream of that measured result.

## Spec impact

The lifecycle grill split the former EV-5 at real producer seams. EV-5A owns the
terminal foundation, linked running cancellation, durable execution timeout,
and immutable first-terminal behavior. EV-8 proves cancellation from a real
blocked lifecycle. EV-5B owns projection-derived exit classification only after
CQ and Source-pass producers exist; EV-11 retains fragmentation precedence and
successful whole-gate completion. Missing-stage failure moved to EV-5B rather
than introducing a premature gate with different precedence. Current obligation
and diagnostic counts are recorded after `/tend` in the issue index and
`specs/COVERAGE.md`; zero errors is not described as a clean diagnostic exit.
