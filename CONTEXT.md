# ORC

Behavior-tree workflow execution engine for LLM-powered workflows, built on Grain event sourcing. This glossary is the ubiquitous language — use these terms verbatim in code, tests, docs, and UI.

## Language

### Retrieval

**Signal**:
One independent ranked list of candidates feeding hybrid search. The three signals are graph, embedding, and ColBERT.
_Avoid_: source, backend, retriever

**Hybrid search**:
Retrieval that fuses the ranked lists of multiple signals into one ranking.
_Avoid_: multi-search, combined search

**ColBERT signal**:
The late-interaction signal in hybrid search. Names the matching method, not a particular model, index format, or runtime.
_Avoid_: RAGatouille, Python signal, PLAID

**Late interaction**:
Matching a query against a candidate token-by-token at query time, instead of comparing one pooled vector per text.
_Avoid_: token search, deep rerank

**MaxSim**:
The late-interaction score: each query token takes its best-matching candidate token, and those best matches are summed.
_Avoid_: similarity score (ambiguous with embedding cosine)

**Encoder checkpoint**:
The trained model that turns text into per-token embeddings for the ColBERT signal.
_Avoid_: the model (ambiguous with workflow LLMs)

**Index artifact**:
The on-disk representation of a ColBERT index. Derived data — always rebuildable from the events that describe its corpus; never the source of truth.
_Avoid_: index files, the .ragatouille directory

**Graceful degradation**:
Hybrid search's contract that an absent or failing ColBERT signal silently narrows the search to the remaining signals, never erroring.
_Avoid_: fallback mode

**Observation**:
A reified node carrying measures qualified by more than one subject dimension. Statistical sources land observations; single-dimension measures stay flat attributes on the one entity they qualify.
_Avoid_: stat row, data point, record

**Grain-tuple**:
The declared set of qualifier dimensions that identifies one observation. Declared explicitly in the model-spec by the Model; never an emergent property of row iteration.
_Avoid_: grain (bare — ambiguous with the event-sourcing framework), row key

**Declared grain**:
The model-spec contract naming an observation entity-type and its grain-tuple. Downstream identity (canonical URIs), volume expectations, and gates all key off the declaration.
_Avoid_: inferred grain, detected grain

**Qualifier attribute**:
A dimension deliberately left OUT of the grain-tuple and carried as an attribute on the observation instead — a modeling choice made against the competency questions.
_Avoid_: extra dimension, breakdown column

**Unverified draft**:
A concept draft that reached landing having been neither exact-URI-resolved nor probed against the graph. Unverified drafts fail the source loudly; they never land silently.
_Avoid_: unchecked draft, overflow draft

**Landing gate**:
The reconcile checkpoint between the identity probe and the landing loop: a source may not land more drafts than the identity machinery verified. Overridable only explicitly, and the override is recorded.
_Avoid_: landing cap, draft limit

**Progress watchdog**:
Stall detection on long-running work: abort only when progress stops, never because a clock ran out while progress continued. Replaces wall-clock ceilings on the probe pass.
_Avoid_: timeout, deadline (for this mechanism)

**Identity keying scheme**:
The set of fields the shared vocabulary declares as identifying a given entity-type (uri-keying-fields; for observations, the grain-tuple). Two concepts with the SAME scheme and DIFFERENT values are distinct by definition. Two DIFFERENT entity-types may legitimately share a keying scheme — sameness of keying is therefore never on its own proof of sameness of identity.
_Avoid_: key columns (source-level), URI format

**Model-spec**:
The Model's landed entity model for one source: its entity-types, their Identity keying schemes, their Declared grains, and the linking keys. The artifact the Model is solely responsible for authoring, and the unit that is carried forward to a later pass.
_Avoid_: spec (bare — ambiguous with the ORSD spec), schema, entity model

**ORSD spec**:
The ontology's requirements contract — purpose, scope, intended uses, competency questions, natural-language statements. What the ontology is FOR. Distinct from the Model-spec, which is what one source's entities ARE.
_Avoid_: spec (bare), requirements doc

**Vocabulary proposal**:
An extraction author's explicit, justified request to use an entity-type the shared vocabulary does not contain — the sanctioned alternative to emitting a vocabulary type verbatim. Recorded and surfaced; never silently accepted, never fuzzy-matched.
_Avoid_: new type, override

**Keying proposal**:
The Identity keying scheme equivalent of a Vocabulary proposal: the Model's explicit, justified declaration that a type's keying should differ from the vocabulary's. Recorded and surfaced. Unjustified disagreement is not a proposal — it earns one re-ask, then honest source failure.
_Avoid_: keying override, re-key

**Carry-forward**:
Offering a source's previously landed Model-spec to a later pass or run as a prior — presented for keep, update, or retire, with uncertainty ABSTAINING rather than minting a new type. Learned stability, not a cage: the prior informs the decision, it never replaces it.
_Avoid_: pinning, locking, reuse (bare)

**Blocking index**:
The persisted read model of dedup candidate neighborhoods (LSH bucket membership folded from concept events). A new concept's dedup cost is its bucket, not the graph.
_Avoid_: LSH cache, candidate table

**Subordinate container**:
A source container whose key (or a column) is a foreign key into another container's entity key — so its rows are details, qualifiers, or relationships of that entity, not standalone entities. Determined by measured value-overlap, never by name.
_Avoid_: detail sheet, junction table, child table

**Reference signal**:
The deterministic, domain-agnostic measurement that one container's column values are a high-fraction subset of another container's entity-key values — the evidence a container is subordinate. Same kind of structural statistic as the shape classifier's distinct-ratio; carries no domain knowledge.
_Avoid_: foreign key (bare — DB term), join key

**Subordination backstop**:
The deterministic refusal that binds on GRAIN: when the reference signal proves a container's rows reference another entity, the builder will not let that container mint concepts at raw-row grain. The Model keeps full modeling freedom — it may still make nodes, but only by declaring a coarser grain (an observation grain-tuple) or routing to an edge or vocabulary. A consistency check between measured structure and the Model's grain choice, never a threshold on volume and never a dictate of treatment.
_Avoid_: entity cap, row limit, dedup

**Treatment proposal**:
The default modeling treatment the reference signal derives from a subordinate container's measured structure — two foreign keys with no own measures suggests an edge; a foreign key plus measure columns suggests an observation; a standalone hierarchy other containers reference suggests a vocabulary; a single foreign key plus own detail is the Model's call. A strong default the Model may override with justification, not a mandate.
_Avoid_: shape verdict (that is the single-container classifier's term), rule

**Role-aware selection**:
Container selection that reads each container's role (entity, subordinate, or vocabulary) from the reference signal. The count budget applies to entity and vocabulary containers; subordinate containers are not candidates for an entity slot.
_Avoid_: relevance rank (bare — that is only the ordering it extends)

**Ride-along**:
A subordinate container is selected not by competing for an entity slot but because a parent entity it references is already selected — in the current source or in the accreted graph (a cross-source parent must resolve against the graph, not just the current source).
_Avoid_: include, attach

**Land-as-you-go**:
The landing architecture in which a source's drafts are processed in bounded windows rather than one all-at-once landing followed by one whole-source reconcile. Each window resolves identity and commits atomically, so a failure bounds to a single window and the source resumes from the last committed window. The invariant: a run that fails partway and is retried produces byte-identical final state to one that never failed — no duplicates, no orphans, no lost merges — and a chunked run produces byte-identical state to an un-chunked one (dedup is complete across window boundaries).
_Avoid_: streaming (bare — overloaded with the live-observation stream), batching

**Resolve-identity-then-commit**:
Within a window, a draft's identity is resolved BEFORE anything persists — it is blocked in memory against the persisted blocking index and either merges into an existing concept or mints new, and only the resolved result commits. Nothing un-reconciled is ever visible, even transiently. Unifies what were three separate steps — the check-before-mint probe, the landing gate, and the post-landing reconcile cascade — into one.
_Avoid_: land-then-reconcile (the superseded ordering), pre-check

**Well-formedness guard**:
The structural check, applied during identity resolution, that a draft's normalized type / URI-prefix is admissible: at least two characters, not equal to nor a trivial affix of a real source column-header, and resolving to the model-spec vocabulary. A violator can resolve no valid identity, so it is quarantined and surfaced in provenance (never silently dropped, never silently repaired); a systemic malformed fraction fails the source loudly. All checks are structural or relational — never a banned-word list.
_Avoid_: type validation (bare), sanitizer, phrase filter

### Evolution competency questions

**Competency question**:
A run-owned question used to evaluate whether the landed graph satisfies one stated information need. Equal question text in different Evolution runs denotes different question occurrences.
_Avoid_: global CQ, latest CQ

**Question evaluation**:
An immutable verdict and Evidence gap for one run-owned Competency question at one point in its Evolution history. It embeds the exact Producer-input frontier and Producer catalog frozen for that evaluation; later evidence belongs to a later evaluation.
_Avoid_: CQ status, latest verdict

**Evidence gap**:
The specific missing evidence named by a Question evaluation and targeted by an intervention.
_Avoid_: generic failure, missing data (bare)

**Producer catalog snapshot**:
The immutable, canonically ordered result of applying an Evolution run's pinned Producer policy to one Question evaluation. The initial policy exhaustively evaluates structurally relevant recipe coordinates without semantically filtering on the free-text Evidence gap. It records the policy identity/version, exact durable inputs, admitted Producer candidates, deterministic Producer exclusions, and input/result digests; an LLM may use the gap to rank admitted members but cannot add, remove, or rewrite them.
_Avoid_: route list, current producers, LLM-generated candidates

**Producer exclusion**:
An immutable settled-catalog admission result explaining why graph-wide reconciliation or Axiom application was not executable from the frozen inputs. Its closed reasons are no attributable inputs and no durable Axiom inputs. Empty Container selection is an EV-7 refusal/settlement blocker, and a missing governing revision is a P2/BeginExtract blocker; neither reaches a successful catalog as an exclusion. A Producer exclusion is not a Producer candidate, and budget shortage is never an exclusion.
_Avoid_: refused Producer, unavailable route, filtered candidate

**Producer scope**:
The closed structural extent of one Producer candidate: `graph-wide`, one `source-pass`, or one explicit `container-set` within a Source pass. Each form carries only the durable references valid for that extent; nullable combinations do not define scope.
_Avoid_: optional scope, source/container hints

**Producer candidate**:
One server-derived, evaluation-scoped member of a Producer catalog snapshot: an executable recipe for addressing a Competency question's Evidence gap, bound to an exact published behavior, one explicit Producer scope, ordered durable input references, and an evaluation-bound input digest. A separate explicit versioned semantic recipe identity compares exact canonical recipe bytes across evaluations; its digest is only an index and integrity check. The canonical body binds the run, Question, Evidence gap, Producer kind, behavior identity/version, closed scope, ordered references, and each referenced ledger occurrence's frozen kind, canonical payload, eligibility, and ineligibility reason. Producer identity and catalog membership remain evaluation-scoped. Completion carries forward only to a later available occurrence with the same semantic recipe version and byte-identical reconstructed body; unresolved references fail closed, claimed or failed work is never overwritten, and changed semantic input remains available. The initial policy recognizes `remodel-and-extract`, `extract-under-revision`, `reconcile-attributed-inputs`, and `apply-axioms`. Budget availability never determines membership, and `terminate` is not a Producer candidate.
_Avoid_: route, tool, producer (bare)

**Attributed Relationship draft**:
One immutable Relationship-draft occurrence authored by an exact run-owned Container extraction attempt. It retains the Source pass, Container, Execution trace, authored ordinal, canonical payload and validity result even when the same semantic Relationship was authored elsewhere or the occurrence is ineligible for reconciliation.
_Avoid_: landed Relationship, inferred edge ownership, deduplicated draft

**Attributed Model output**:
The one accepted Model output for a Source pass, joining its authored Model trace to the deterministic acceptance trace and accepted Model-spec revision. It owns the exact pre-grounding Candidate axiom inputs authored in that output; a rejected Model proposal is not an Attributed Model output.
_Avoid_: latest Model-spec, model response (bare), accepted Axiom set

**Candidate axiom input**:
One immutable pre-grounding axiom candidate occurrence owned by an Attributed Model output. It remains evidence whether later axiom processing emits, rejects, cannot ground, or does not support it.
_Avoid_: accepted Axiom, held axiom, inferred candidate

**Producer input ledger**:
The current, unbounded, run-owned, versioned, canonically ordered public evidence view over accepted Concept contributions, their exact tenant-scoped durable Concept-creation facts, Attributed Relationship drafts, and Candidate axiom inputs. It preserves every occurrence and ineligibility reason while grouping eligible entries by kind plus canonical payload value for single semantic execution with complete provenance. It is derived without a second ledger fact and never substitutes a later mutable Concept projection for creation semantics. Its meaning is always current rather than evaluation-bounded; a Producer-input frontier names the bounded evidence instead.
_Avoid_: current graph scan, endpoint attribution, transient inputs

**Causal cutoff**:
The durable order identity of the unique successful terminal event for one Question evaluation trace. It bounds which causally owned evidence can enter that evaluation's Producer-input frontier. Its terminal fingerprint is the ordered exact tenant-scoped set of terminal rows for that trace, including their durable identities and terminal/root statuses; initially that set is the one successful cutoff row and it must remain exact until the frontier lands. It is an internal completeness boundary, never a timestamp, trace-identifier ordering rule, public frontier field, or digest input.
_Avoid_: evaluation time, trace UUID order, latest event

**Producer-input frontier**:
The immutable eligible groups, ineligible occurrences, canonical ordering and digest from the settled Producer input evidence causally owned through one Question evaluation trace's Causal cutoff. It is the catalog's exact input boundary, not an independently queried aggregate. Genuinely later Producer inputs belong to a later frontier and cannot rewrite an existing Producer catalog snapshot.
_Avoid_: latest inputs, catalog cache, empty-input assumption

**Producer-input intake failure**:
Durable evidence that immutable Model or extraction output was provably missing, corrupt, structurally invalid, or over its configured evidence bound at the server-owned intake boundary. It blocks Question evaluation and unanswerability until a separate recovery fact names valid new Execution evidence; the failure itself is never rewritten or converted into a no-input Producer exclusion.
An absent external value object is not "provably missing" unless its storage authority supplies durable deletion or tombstone evidence. A bytes-or-absent read alone is transient unavailability and creates no failure fact.
_Avoid_: empty input, Producer exclusion, transient storage outage

**Producer-input intake recovery**:
The immutable causal fact that one unresolved Producer-input intake failure was superseded by a valid later Execution. It reopens downstream progress while preserving the original failure unchanged and cannot be created by repairing bytes under the failed Execution's identity.
_Avoid_: failure deletion, retry flag, repaired evidence

**CQ intervention**:
One budget-reserved attempt by a Producer candidate to address the exact Evidence gap of a run-owned Competency question. Progress compares its baseline and causally resulting Question evaluations; closure uses the resulting evaluation only while it remains latest.
_Avoid_: retry, CQ loop iteration

**CQ review decision**:
An authorized, durable human judgment that one exact run-owned Competency question is unanswerable. It cannot rewrite evaluations, Producer history, or Execution failures.
_Avoid_: Review case, override, manual verdict
