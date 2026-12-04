# Ontology — Ubiquitous Language (glossary)

Glossary only — no implementation. Terms used verbatim in code, tests, and docs.

## Evolution

- **Evolution run** — one bounded attempt to pursue an ontology goal over one or more sources within one ontology scope. Greenfield and maintain are different starting states of the same run, not different processes.
- **Evolution workflow** — the prebuilt, versioned ORC workflow executed by the canonical `run-evolution!` operation. Building or rewiring it is boot/deployment work, never per-run request work.
- **Evolution record** — the Grain-projected domain history of an Evolution run: lifecycle, outcome, termination, Source passes, Container extraction attempts, interventions, and reviewable decisions. It links to, but does not duplicate, the ORC Execution trace.
- **Execution trace** — ORC's durable account of how a workflow executed: root and child ticks, node statuses, retries, timing, usage, and value references. An Evolution record links to its root trace identity.
- **Run lifecycle** — the execution position of an Evolution run: `pending`, `running`, `blocked`, or `terminal`. `blocked` is reserved for a run with a genuinely resumable execution frontier; a terminal ORC blocked attempt does not satisfy that condition. Lifecycle is distinct from whether the terminal result is complete, partial, failed, or cancelled.
- **Run outcome** — the terminal disposition `complete`, `partial`, `failed`, or `cancelled`. A `partial` run landed useful work but did not satisfy every declared mandatory obligation and is never treated as success.
- **Termination reason** — the typed domain or execution cause for a terminal Run outcome, recorded separately from the lifecycle, outcome, and failed stage.
- **Terminal account** — the immutable lifecycle, Run outcome, Termination reason, Failed stage, completion time, and linked Execution trace recorded when an Evolution run ends. Later evidence never rewrites this account; corrective work is a causally linked new attempt.
- **Exit gate evaluation** — classification of a linked Evolution run after its ORC Execution trace is durably terminal. The system derives the result from projected stage, Source-pass, Competency-question, and fragmentation facts; callers and LLM nodes never choose the Run outcome, Termination reason, or Failed stage.
- **Evolution budget** — the accepted, durable parent ledger for an Evolution run's overall limits, CQ-intervention limit, and explicit stage reservations. Delegated work consumes or reserves from this ledger; it never receives fresh unaccounted budget.
- **CQ intervention** — one recorded attempt to close a specific failing Competency question, bound before execution to its Source pass, container/evidence gap, selected behavior, governing Model-spec revision, and baseline verdict.
- **Unanswerable question** — a Competency question for which no remaining permitted producer or intervention can supply the missing evidence, or which an explicit reviewed decision declares unanswerable. An Execution failure alone never establishes unanswerability.
- **Source pass** — one source's treatment within an Evolution run.
- **Source input** — the accepted descriptor that tells an Evolution run how to access one requested source. It is not yet a Registered source and does not claim a content hash or registration identity.
- **Registered source** — a source whose content-derived identity and registration facts have been durably established. Registration never gets inferred merely from a Source input's type or path.
- **Source refusal** — an immutable, intentional decision that a Source pass may not proceed, carrying the reason, deciding evidence, and re-asks spent. A refusal is not an infrastructure or delegate failure.
- **Execution failure** — a system, transport, timeout, or delegated-behavior failure. It is preserved with its trace and stage but is not mislabeled as a Source refusal.
- **Review case** — the durable human-decision lifecycle opened from one Draft quarantine. It owns `awaiting review` after an execution attempt has ended, records every decision and corrective link, and never mutates or directly lands rejected evidence. Later slices may generalize the evidence source only through an explicit tended relationship.
- **Ontology reviewer** — a tenant-scoped authenticated principal whose stable reviewer identity is derived from the public operation context and whose exact Review action is authorized by a consumer-supplied capability. Reviewer identity is never accepted from command parameters.
- **Review hold** — one authorized, case-scoped cause asking a still-running Evolution attempt to stop for review. When its exact ORC root terminates blocked, the attempt receives an immutable `review required` Terminal account; the hold never creates a resumable ORC frontier.
- **Review correction** — one authorized fresh-budget request that owns a distinct corrective Evolution run for an exact Review case. Approval starts work; accepted corrective evidence resolves the case, while unsuccessful work remains immutable and returns the case to open.

## Retrieval and semantics

- **Hybrid retrieval** — retrieval that fuses graph BFS/spreading activation with other configured ranked signals, including dense embedding, ColBERT, and lexical retrieval. Graph traversal is a first-class retrieval mechanism, not a post-processing detail.
- **Retrieval profile** — the accepted declaration of which retrieval signals an Evolution run must build and which are optional. Ontology-scoped graph BFS is mandatory in the default profile; a run never claims a signal that failed to build.
- **Assertion-driven runtime** — ORC evaluates persisted concepts, relationships, axioms, evidence, and validation results without assuming triples or class membership that only an external reasoner could infer. This does not limit bounded BFS over persisted graph edges.
- **Reasoning/export profile** — an explicitly named external-consumer contract under which exported OWL or SHACL constructs may carry semantics beyond those ORC executes itself.
- **SHACL capability matrix** — the versioned contract listing each shape construct ORC accepts, interprets, exports, and externally round-trips, including whether it is portable SHACL or an ORC extension.
- **Portable shape** — a registered shape composed only of constructs mapped to standard SHACL and verified against an external validator.
- **ORC shape extension** — a non-portable validation construct, such as a persisted `:code-symbol` predicate, that ORC interprets but marks explicitly in export.
- **Relationship statement** — the stable RDF resource representing one persisted relationship when edge metadata must be exported. The ordinary relationship triple remains asserted; the statement carries evidence, confidence, validity, supersession, and provenance.

## Source & containers

- **Source** — one input dataset the pipeline ingests (a CSV file, a SQL database, a directory of Excel workbooks). Identified by a `{:type :path}` descriptor.
- **Container** — a single addressable table/sheet/file *within* a source: one `list-containers` entry. The uniform unit across CSV / SQL / Excel (one code path, no per-format branch). A CSV source has one container; a SQL database or Excel directory has many.
- **Container key** — the stable address that identifies one Container within its Source. Evolution facts retain this key; the medium-specific execution descriptor remains in the linked ORC trace and values.
- **Meaningful container** — a container carrying real entity or measure data worth extracting into the graph. Contrast with the two noise kinds below. Container selection keeps meaningful containers and drops noise.
- **Bridge container** (a.k.a. junction / cross-reference) — a container that only PAIRS two non-primary entities (two code/ID columns, no measure of its own). Per the grain/reify rule this is an EDGE, never a node; as a whole container it is usually noise to skip.
- **Reference container** (a.k.a. lookup) — a small container that only DEFINES codes/labels or a taxonomy (a code→label dictionary). Usually noise to skip for entity extraction.
- **Container selection** — choosing which containers of a many-container source to extract, replacing the previous blind "first N by name". Survey-driven: profile each container's shape cheaply, drop noise, rank the remainder by relevance to the goal, bounded by a cap.
- **Container extraction attempt** — one terminal per-container child Execution within an Evolution run. Internal provider and node retries remain inside that attempt; a new child Execution trace is a new attempt. Its stable run, Source-pass, Container, and child-trace identity makes crash reconciliation append-idempotent, while outcome, failure, and produced-draft counts remain distinguishable from every other attempt.

## Container shapes (structural, domain-agnostic)

- **Entity container** — one row per real-world entity, with the entity's identifying key(s) + attribute columns. Models to one node per row.
- **Long-form container** — names a measure/element in one column and its value in another (a key column + an element/label column + a value column; the same entity repeats across many rows, once per element). The element/label column is a LAYOUT artifact, not a second entity — its values are the keyed entity's own flat attributes.
- **Wide-stats container** — one subject per row carrying MANY measure columns. Also flat attributes on that subject (no reification) unless a single measure is co-qualified by two independent entities.

## Vocabulary & identity

- **Canonical entity-type vocabulary** — the single agreed set of entity-type names for a build, each carrying its identifying key field(s) and the alias names sources/containers use for it. Every modeling and extraction step names entities from this vocabulary; the same real-world entity is never minted under two type names. Authoritative across sources AND across the containers within a source.
- **Vocabulary freelancing** — the defect where an extraction step invents an entity-type name outside the canonical vocabulary (a synonym, a case variant, a container-prefixed name) instead of reusing the canonical one.
- **Entity-type fragmentation** — the consequence of freelancing: the same real-world entity minted under variant type names → distinct identities that never merge (defeating occurrence merge), splitting one entity across many nodes and diluting its attributes.
- **Confirmed identity fragmentation** — a deterministic finding that two landed identities represent the same entity, or that a landed type violates its governing Identity keying scheme. Any confirmed instance blocks an Evolution run from reporting `complete`.
- **Suspected identity fragmentation** — a probabilistic or heuristic duplicate candidate, such as label similarity or retrieval-neighborhood evidence, that has not been deterministically established. It is reported as graph health and may open a Review case, but does not itself block completion.
- **Minting revision** — the exact accepted Model-spec revision that governed a concept's first landing, including its Identity keying scheme and Declared grain. The pointer is immutable; later contributions carry their own provenance rather than rewriting it.
- **Carry-forward decision** — the Model's explicit `keep`, `update`, `retire`, or `uncertain` disposition for exactly one entity type in an offered prior Model-spec revision. Every prior type receives exactly one decision in the same Model turn that authors the complete current Model-spec; `uncertain` retains the exact prior declaration and never mints a speculative replacement.
- **Prior Model-spec context** — the exact current Model-spec revision resolved by the system for a Source pass's Ontology and Source and offered beside unchanged current evidence. It is context for one Model turn, never a filter, acceptance bypass, caller-authored revision, or replacement for current evidence.
- **Keying proposal** — a justified request that an entity type use Identity keying different from the Discovered vocabulary. A Model may emit a proposal intent beside its complete Model-spec, but only the separate EV-2 fact boundary records and surfaces it; a proposal never authorizes re-keying or bypasses landed-keying immutability.
- **Vocabulary proposal** — an extraction step explicitly declaring a NEW entity-type (with its identifying key fields, drawn from real sampled columns) for admission to the canonical vocabulary — checked against the existing entries before acceptance. The only legitimate way the vocabulary grows mid-build; the alternative to freelancing.

## Extraction

- **Aggregating transform** — an extraction transform that emits ONE draft per GROUP of rows (group-by an entity key, then roll the group up — e.g. rank a long-form container's elements by importance and keep the top-N as a flat array attribute), as opposed to the per-row transform that emits one draft per row. Model-authored; applied streamed/bounded so a large container never materializes whole.
- **Draft quarantine** — an immutable forensic record that one particular draft occurrence did not land, including its stable identity, reason, provenance, governing Model-spec revision, trace, and bounded payload evidence. A correction creates new linked work; a quarantined draft is never mutated into a landed concept.
- **Accepted draft contribution** — immutable occurrence-level evidence that one resolved Concept draft contributed to one Concept under an exact Model-spec revision. A quarantined occurrence has no such contribution; an unrelated pre-existing Concept may still share its canonical URI.
- **Occurrence merge** — combining drafts of the SAME real-world entity that arrive from DIFFERENT containers (e.g. an occupation named in one container and rated in another, joined on its identifying key) into one node, unioning their attributes.
- **Meaningful multi-table extraction** — the capability of ingesting a many-container source correctly: select the meaningful containers (drop bridge/reference noise, rank by goal-relevance), aggregate long-form containers into flat attributes, and occurrence-merge per-entity drafts across containers into one node.
