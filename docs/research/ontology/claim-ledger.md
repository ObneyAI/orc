# Ontology research claim ledger

This ledger separates source claims from ORC decisions. “Verified” means the
narrow source claim was reproduced; it never means the source validates ORC's
exact implementation. The ontology direction grill and Allium spec own product
decisions.

| Claim | Class | Verdict | Narrow claim ORC may rely on | Design consequence |
|---|---|---|---|---|
| Competency questions belong in ontology requirements work. | Methodology | Verified | LOT treats requirements, including competency questions/statements, as goal-and-scope inputs. | Persist CQs as requirements; ORC's executable judge is a local design. |
| CQs are canonically executable through ORC's hybrid retrieval and judge. | ORC inference | Qualified | CQs can be evaluated against ontology content; the exact hybrid/judge mechanism is not prescribed by LOT. | Test the local evaluator and retain evidence. |
| Temporal membership deterministically separates roles from classes. | Modeling heuristic | Unverified | Temporal membership can prompt review but is context-dependent. | Warning/HITL only; never a universal correctness gate. |
| Every useful ontology requires ubiquitous class disjointness. | OWL inference | Qualified | Explicit disjointness is needed when consumers must infer incompatibility; it is not universally required. | Require only where domain semantics and the named profile demand it. |
| OWL domain and range are inference axioms, not data-validation constraints. | Normative standard | Verified | Domain/range derive class membership under OWL semantics. | Keep validation in the declared SHACL/ORC layer. |
| Functional properties can identify values under open-world semantics. | Normative standard | Verified | Functional properties need not create a contradiction; they can imply identity without a unique-names assumption. | Do not treat them as ordinary uniqueness validation. |
| Names carry formal OWL relationship semantics. | Normative standard | Falsified | Labels and identifier spelling do not establish OWL axioms. | Naming lints report modeling risk only. |
| Closure axioms are always the highest-priority correctness requirement. | Modeling heuristic | Qualified | Closure is required only when a class definition means “only these.” | Emit closure only with source evidence or reviewed intent. |
| A universal restriction without an existential is always a bug. | OWL inference | Falsified | Universal restrictions are vacuously true when no relationship exists, which may be intentional. | Warn when existence is required; reject only under an explicit requirement. |
| One asserted parent is an OWL correctness rule. | Modeling heuristic | Falsified | Single-parent assertion is a normalization preference, not an OWL requirement. | Do not discard valid parents in the assertion-driven runtime. |
| Value partitions are an established enum-like OWL pattern. | Modeling pattern | Verified | Value partitions are a recognized representation option. | Support as a choice, not a universal encoding mandate. |
| OWL 2 annotation properties cannot declare domain or range. | Normative standard | Falsified | OWL 2 defines AnnotationPropertyDomain and AnnotationPropertyRange. | Correct old research prose; do not reject these constructs on that premise. |
| RDF/OWL preserves language-tagged strings. | Normative standard | Verified | Language tags are part of literal identity, with case-normalized tag semantics. | Preserve language and datatype information through import/export. |
| Event-sourced edge metadata eliminates RDF reification concerns. | ORC inference | Falsified | It avoids reification inside ORC's event model; RDF export still needs an edge-metadata representation. | Keep the ordinary triple and use a stable-IRI RDF statement for rich metadata. |
| `owl:sameAs` and `owl:equivalentClass` express the same kind of identity. | Normative standard | Falsified | The former relates individuals; the latter relates classes. | Preserve typed equivalence kinds. |
| SHACL Core and SHACL Advanced Features are equally portable. | Normative standard | Falsified | Rules, functions, conditions and triple rules are Advanced Features with different portability. | Publish a versioned fail-closed capability matrix. |
| Property chains guarantee cheap queries. | OWL feature/performance inference | Qualified | OWL property chains exist; query cost and materialization benefit are engine/workload dependent. | Benchmark before adopting a shortcut. |
| Separate alignment modules are universally mandated best practice. | Architecture heuristic | Unverified | Modularity is reasonable, but the preserved corpus does not prove a universal mandate. | Retain as an ORC trade-off, not a standards claim. |
| Reuse-before-mint and quantity/value/unit modeling have established prior art. | Methodology/modeling | Verified | LOT promotes reuse; QUDT explicitly separates quantities, numerical values and units. | Keep reuse checks and typed quantity representations where applicable. |
| The exact ORC requirements map is the canonical ORSD shape. | Methodology transfer | Qualified | ORSD practice supports goals, users, uses, CQs and requirements; the exact ORC key set is local. | Version and validate ORC's shape without claiming universal canonicality. |
| RDF lists are inherently wrong and follows/immediatelyFollows is canonical. | Modeling preference | Unverified | RDF collections are standardized; alternative sequence patterns are domain choices. | Choose from query/update requirements and prove round trip. |
| BFS maps to DESCRIBE, projections to CONSTRUCT, and existence to ASK. | Explanatory analogy | Qualified | The analogy can teach intent but does not establish SPARQL feature equivalence; DESCRIBE is implementation-defined. | Do not derive API completeness from the analogy. |
| Hindsight and Graphify prove ORC's exact dedup/retrieval recipe. | Upstream implementation transfer | Qualified | Current upstreams demonstrate hybrid retrieval and multi-stage dedup patterns; historical exact prompts/constants lack pinned snapshots. | Use as candidates and pin commits before borrowing exact mechanisms. |
| RRF uses the formula with historical `k=60`. | Research result | Verified | The original study used fixed `k=60`; later work shows parameter sensitivity. | Keep `k` configurable and benchmark it. |
| Existing ORC bench results prove chunking and recursive model work generalize everywhere. | Internal empirical inference | Qualified | The runs support their measured tasks only. | Treat broader use as a hypothesis with task-specific acceptance tests. |
| Process conformance can compare event logs with modeled behavior. | Research result | Verified | Process mining detects deviations between observed traces and modeled process. | A trace-vs-tree query is a supported transfer; ORC must define its own trace semantics. |
| HTN planning plus behavior-tree execution validates ORC's exact Survey topology. | Research transfer | Qualified | Prior work supports separating high-level planning from reactive execution, not ORC's exact node count or shape. | Preserve composition freedom and verify the local workflow. |
| Formal envelopes can coexist with opaque learned leaves. | Research result | Qualified | Neuro-symbolic BT research demonstrates feasibility for specified safety/liveness properties, not arbitrary LLM correctness. | Verify symbolic pre/postconditions and traces around model work. |
| ColBERT supports late interaction with offline document representation. | Research result | Verified | ColBERT precomputes document-side representations and performs late interaction at query time. | Retain as an optional declared retrieval signal. |
| Hybrid graph/vector retrieval universally outperforms either alone. | Empirical transfer | Qualified | HybridRAG reports gains in a financial QA setting; general ontology superiority is unproved. | Graph BFS remains first-class; signal fusion weights require local measurement. |
| Tool learning separates planning, selection, calling and response generation. | Research taxonomy | Verified | The cited surveys/benchmarks support that decomposition and motivate stable tool contracts. | Bounded read-only graph tools remain an ORC design requiring local security tests. |

## Research-to-gate rule

Only verified normative claims or ratified ORC requirements may become universal
correctness gates. Qualified empirical results support prototypes and acceptance
tests. Heuristics remain warnings or Review-case inputs unless the domain adds
the missing premise.
