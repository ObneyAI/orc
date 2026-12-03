# ORC

Behavior-tree workflow execution engine for LLM-powered workflows, built on Grain event sourcing. This glossary is the ubiquitous language — use these terms verbatim in code, tests, docs, and UI.

## Language

### Blackboard state

**Durable value**:
A value that can become draft or execution blackboard state: a built-in serializable scalar, or a finite map, set, vector or list whose keys and members are durable values. A lazy sequence, record, function or live object is not a durable value, nor is any collection holding one.
_Avoid_: serializable value, plain data

### Model requests

**Request mode**:
How a model leaf asks for its structured answer: strict mode (a JSON schema the provider enforces), function mode (a single structured function call) or marker mode (field markers in the prompt, parsed from text).
_Avoid_: transport, protocol

**Reply contract**:
The fields a model must return for one request, with their types and meanings. Every map in a reply contract admits exactly its listed keys, unless its schema is explicitly marked open.
_Avoid_: output schema, response format

**Input field**:
A field of a model leaf's declared input contract. It remains an input field when a particular request does not carry it.
_Avoid_: argument, parameter

**Shown field**:
An input field present in a particular request's values, at any depth (present with no value counts as shown). Only shown fields are visible to the model in that request.
_Avoid_: active field, used field

**Input field guide**:
The account, sent with every model request whatever its request mode, of each shown field -- its name, type and meaning, the item fields of a collection once, each meaning once.
_Avoid_: schema dump, input spec, signature text

### Retrieval

**Signal**:
One independent ranked list of candidates feeding hybrid search. The signals are graph, lexical, embedding and ColBERT. A search may use any one alone or any combination.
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

**Partial search**:
A search whose caller chose to accept the remaining signals' results when a signal fails during the search. Each signal's status is reported with the results. Without that choice, a failed signal fails the search, and no signal is ever dropped silently.
_Avoid_: graceful degradation, fallback mode, silent narrowing

### Model alternatives

**Logical model task**:
One node-owned request under an instruction and described input/output contracts, which may be attempted by more than one configured model without repeating completed work.

**Model candidate**:
A configured model and provider choice for a logical model task, with compatible request settings.

**Response profile**:
The agreed representation and interpretation of a conversational model's typed answer, distinct from the model that produces it.

**Effective model plan**:
A retained, versioned description of a logical model task's ordered candidates, their protocols, compatible request settings and failure policy.

**Effective role plan**:
The retained model choices and response profile shared by a campaign role under one authored configuration. Individual requests retain their own inputs and identities across iterations.

### Recursive researcher

**Campaign**:
One repl-researcher node execution from first Phase-1 iteration to `final!` — the whole recursive research effort for a single task, however many iterations, yields, or process restarts it spans.
_Avoid_: run, session, researcher invocation

**Iteration**:
One Phase-1 turn within a campaign: generate code, execute it in the sandbox, and record what it produced. The unit the model reasons in and the unit the self-learning loop learns from.
_Avoid_: step, cycle, turn

**Quantum**:
The bounded amount of work a campaign advances before yielding control back to the engine — a whole number of iterations.
_Avoid_: batch, chunk, slice

**Checkpoint**:
The durable record of a campaign's state after a completed iteration. What a campaign resumes from; never a cache.
_Avoid_: snapshot (reserved for published workflow snapshots), save point

**Yield**:
A campaign returning control to the engine between quanta, with its progress already durable. Distinct from finishing.
_Avoid_: pause, suspend

**Frontier**:
The point a campaign resumes at — the node execution awaiting its next quantum.
_Avoid_: cursor, position

**Occurrence**:
One campaign observed as one unit of evidence by the self-learning loop, identified by the execution it ran in. Counting rule: one campaign is one occurrence, however many quanta, resumes, or restarts it took.
_Avoid_: run, assignment, event (an occurrence is not an event count)

**Lifetime occurrences**:
How many occurrences a class has ever accrued. The quantity promotion and the coherence report read; it only grows.
_Avoid_: occurrences (unqualified), total, count

**Occurrences since last description**:
How many occurrences a class has accrued since its description was last consolidated. The quantity description consolidation reads; it resets each time a consolidation fires.
_Avoid_: delta, occurrences (unqualified), recent occurrences

**Classification**:
The corpus match decided for a campaign's task before it designs anything, and the patterns prepended to the model from that match. A per-campaign fact, decided once.
_Avoid_: categorization, tagging, routing

**Iteration digest**:
The bounded, durable account of what one iteration did — its code, the tree it emitted, the outcome, and what changed — carried as evidence for the loop. Code is kept; data payload values are reduced to keys and profiles.
_Avoid_: summary, log, trace entry

**Worked pattern**:
The tree shape a class is known to succeed with, recorded per shape and backed by the outcome that proved it. A shape that failed is recorded as such and never displaces one that worked.
_Avoid_: recommended tree, best tree, latest tree

**Resume state**:
What a campaign needs to continue from its frontier — current sandbox values, accumulated usage and timing, remaining budgets, and where it is up to. Mutable, overwritten each quantum.
_Avoid_: checkpoint data, campaign state

**Iteration record**:
The immutable durable fact of what one iteration did. Written once, never rewritten; the evidence stream the self-learning loop reads.
_Avoid_: history entry, checkpoint history

**Abandoned campaign**:
A campaign that stopped without reaching success, failure, or timeout — its frontier was never resumed. Evidence about our infrastructure, never a verdict about the behavior.
_Avoid_: failed campaign (a failure IS a verdict), crashed run

**Cancelled campaign**:
A campaign deliberately stopped by its parent or operator. Its completed iteration evidence remains inspectable, but cancellation is neither a behavior verdict nor an abandoned recovery frontier and advances no learning gate.
_Avoid_: abandoned campaign, failed campaign

**Recurrence**:
How many times a task of a given class has actually been carried out to a verdict. Counted at outcome, never at intent.
_Avoid_: occurrences count, assignment count

**Shape**:
The structural form of a generated tree, independent of the instructions and code inside it. Two trees that differ only in their generated code share a shape.
_Avoid_: fingerprint (that is the identifier for a shape, not the concept), pattern (a pattern is a shape plus what it proved)

**Winning shape**:
The shape that carried a successful campaign to success. One per successful campaign; the unit of convergence. Failed and timed-out shapes remain weakness and repair evidence, not winning shapes.
_Avoid_: final tree, last tree

**Behavior**:
A crystallized, reusable account of how a class of task has been carried out successfully — what it is for, when to avoid it, and the worked pattern that proved it. Evidence the model reasons with, never a pipeline it is forced down.
_Avoid_: template, playbook, macro

**Adopt / Adapt / Specialize / Mint**:
The four moves available to a model shown a reference behavior: use its pattern as-is; modify it for this task; mint a child of it that pins a narrower domain; or mint a fresh behavior for a genuinely novel task.
_Avoid_: reuse, fork, inherit

**Domain child**:
A class minted under a shape class when a task matched that shape but the shape's declared domain covers the task's only partly or not at all. It keeps the parent's proven shape, pins the task's domain, carries one stable identity derived from the shape it was born under and its domain label, is found again by that label whatever shape a later occurrence retrieves (see Domain family), and is the identity the task's recurrence, consolidation and harvest accrue under.
_Avoid_: subclass, variant, specialised seed (a seed is authored; a domain child is minted from a judged verdict)

**Domain family**:
All occurrences of one domain within one tenant, landing on the domain child that was minted first for that domain, whatever shape a later occurrence retrieves. The family's parent is the shape it was first minted under; the shape is context for the model, the family is the identity evidence accrues under.
_Avoid_: sibling set, cluster, label group (a family is one class, not a grouping of classes)

**Merge verdict**:
The discrete answer, with its reasons, to whether a task that would otherwise mint a new domain family belongs to an existing one shown to the judge: the named family, new, or unknown. Judged over the families' full descriptions, never over a similarity number.
_Avoid_: merge score, dedup, fuzzy match

**Covered-seed protection**:
When the best-fitting shape would mint a domain family but another retrieved class is judged to cover the task's domain, has no families of its own, and fits well enough to match, the task is assigned to that covering class instead, and the passed-over shape is recorded. An authored class keeps its own traffic.
_Avoid_: seed priority, fitness override

**Newborn family**:
A domain family that has been minted but has not yet recurred enough to be surfaced by the retrieval gate. It can be landed on and merged into from the moment it is born; it is shown to the model as a pattern only once it has evidence.
_Avoid_: provisional class, draft child

**Learning ontology**:
The one ontology per tenant that holds ORC's learned knowledge: every description target, its description claims, and the relationships between them.
_Avoid_: tree-class ontology, behavioral subtree ontology (two separate graphs, now merged), learning graphs

**Description target**:
What a Living Description is about: a tree class, a behavioral subtree, a node type, a tree, or a node instance.
_Avoid_: granularity (that is the kind of target, not the target)

**Description claim**:
One capability, strength, weakness, guard or representative use of a description target. It carries the support it has earned and the evidence for and against it.
_Avoid_: claim (ambiguous with effect claim), feature, trait, insight

**Living Description**:
The current account of a description target, assembled from its description claims. It is derived; nobody edits it directly.
_Avoid_: description body, profile, summary (the summary is one part of it)

**Learning setting**:
The tenant's switch for the loops that learn from runs: while it is off, nothing counts toward a Living Description, no consolidation starts on its own and no default researcher judge applies. An on-demand request still consolidates.
_Avoid_: Living Description flag (it governs more than descriptions)

**Node summary**:
The Living Description of one judged node in its workflow, consolidated from its learning judges' scores and feedback and from its recorded runs.
_Avoid_: node-type description (only the researcher keeps a description per node type)

**Tree tracking**:
The per-workflow switch that keeps a workflow's tree summary up to date on its own; an on-demand request can still consolidate an untracked workflow.
_Avoid_: tree judging (judging the root is a separate choice)

**Tree summary**:
The Living Description of a whole tracked workflow, rolled up from its node summaries, every node's run facts, a few complete runs and the feedback of any judge on its root.
_Avoid_: tree profile (retired; it held strengths and weaknesses a consumer recorded)

**Evidence fact share**:
The most of a reflection's evidence budget, after its fixed instructions and summaries, that run facts take when facts and chosen runs together do not fit; the chosen runs are guaranteed the rest, and space either side leaves unused goes to the other.
_Avoid_: fact budget (the evidence budget is one budget, shared)

**Optimization origin**:
The durable mark that an execution exists to run part of an optimization. It is inherited by the executions it delegates to; work under it is never assessed automatically and never feeds Living Descriptions.
_Avoid_: GEPA mode

**Domain coverage**:
The reranker's discrete verdict on whether a candidate's declared domain — its representative uses and guards — covers the task's domain: covered, partial, uncovered, or unknown. A verdict with its reasons, never a number; distinct from fitness, which is shape-and-intent fit.
_Avoid_: domain score, domain similarity, coverage confidence

**Effect claim**:
A campaign's durable assertion of ownership over one effect before that effect happens, carrying the epoch that made it. The same record that makes an effect's outcome knowable afterwards.
_Avoid_: claim (ambiguous with description claim), lock, lease (a lease is granted by the platform; an effect claim is asserted by the campaign)

**Epoch**:
The monotonically increasing generation of ownership over a frontier. A write carrying a superseded epoch is rejected.
_Avoid_: version, generation, term

**Indeterminate effect**:
An effect that was claimed but has no recorded outcome — it may or may not have happened. Always durably visible, never silently assumed either way.
_Avoid_: failed call, lost call

**Provider-call reservation**:
A durable campaign-budget slot written immediately before one provider attempt. It belongs to the budget root, campaign iteration, ownership epoch, and node execution that requested the call. It remains spent even when a crash leaves the provider outcome unknown.
_Avoid_: provider claim (a claim fences one logical campaign effect per ownership epoch; a reservation counts one physical provider attempt)

**Judge**:
A behaviour that grades recorded work against a rubric. Every judge is an ordinary workflow, built-in or custom, and may delegate, run parallel checks and call tools. It is declared once under a name together with its rubric, its model configuration and its purposes.
_Avoid_: scorer, evaluator function, metric (a metric is what a judge's results are aggregated into)

**Rubric**:
The editable grading contract a judge reads: the criterion, the reviewer's stance, a description for every band, and whether feedback is required. Changing the rubric changes the judge's revision, never its tree.
_Avoid_: prompt, criteria (criteria is one part of a rubric)

**Band**:
One described level of a rubric's ordered scale. A judge selects a band; the score is derived from it, never reported by the model.
_Avoid_: rating, raw score

**Judge revision**:
The identity of a judge's exact definition (its behaviour, rubric and declared model) at the time it assessed something. Results under different revisions are never blended.
_Avoid_: criteria version, judge version number

**Assessment**:
One judge's judgment of one assessment subject under one judge revision. It is requested durably when the subject completes and ends scored, failed or ungradable. Delivering the same completion again never creates a second assessment.
_Avoid_: score (a score is part of a scored assessment), evaluation run

**Assessment subject**:
The completed execution an assessment is about: one execution of a leaf, a composite, a delegate or the whole tree. Repeated executions of one node in one run are distinct subjects.
_Avoid_: target, node (a node is a definition; a subject is one execution of it)

**Assessment outcome**:
How an assessment ended. Scored carries a band, a score and optional feedback. Failed means the judgment could not be carried out (provider error, invalid result, missed deadline, unresolved model). Ungradable means the evidence did not permit a grade, including an exact tie between bands and a subject whose execution failed. Pending means it has not ended yet. Only scored outcomes carry a score.
_Avoid_: zero score, abstention (for a failed or ungradable outcome)

**Monitoring judge**:
A judge whose results describe how its subjects are performing. Its feedback may be absent, so its results never reach the learning loops.
_Avoid_: score-only learning judge

**Learning judge**:
A judge whose results also feed the loops that learn from judge feedback: Living Descriptions, harvest and instruction optimization. A learning judge must require feedback.
_Avoid_: default judge (the default researcher judges are learning judges, but not every learning judge is a default)

**Execution family**:
Every node execution beneath one execution, in order, including the executions of workflows it delegated to, each with what it read, wrote, failed with and caused. The evidence a judge of a whole behaviour may read.
_Avoid_: trace (a trace is one execution's record), lineage (lineage is the parent chain)

**Assessment origin**:
The durable mark that an execution exists to perform an assessment. It is inherited by the executions it delegates to, and work under it is never itself assessed automatically.
_Avoid_: judge depth

**Optimization origin**:
The durable mark that an execution exists to run part of an optimization. It is inherited by the executions it delegates to; work under it is never assessed automatically and never feeds Living Descriptions.
_Avoid_: GEPA mode

**Learning setting**:
The tenant's switch for the loops that learn from runs: while it is off, nothing counts toward a Living Description, no consolidation starts on its own and no default researcher judge applies. An on-demand request still consolidates.
_Avoid_: Living Description flag (it governs more than descriptions)

**Node summary**:
The Living Description of one judged node in its workflow, consolidated from its learning judges' scores and feedback and from its recorded runs.
_Avoid_: node-type description (only the researcher keeps a description per node type)

**Tree tracking**:
The per-workflow switch that keeps a workflow's tree summary up to date on its own; an on-demand request can still consolidate an untracked workflow.
_Avoid_: tree judging (judging the root is a separate choice)

**Tree summary**:
The Living Description of a whole tracked workflow, rolled up from its node summaries, every node's run facts, a few complete runs and the feedback of any judge on its root.
_Avoid_: tree profile (a tree profile holds strengths and weaknesses a consumer records)

**Evidence fact share**:
The most of a reflection's evidence budget, after its fixed instructions and summaries, that run facts take when facts and chosen runs together do not fit; the chosen runs are guaranteed the rest, and space either side leaves unused goes to the other.
_Avoid_: fact budget (the evidence budget is one budget, shared)

**Node version**:
A node's effective definition at the moment it executed. Performance is collected per node version, so a changed instruction or model never blends with what came before.
_Avoid_: sheet version (a sheet version is a published workflow; one node can change within it)

**Coverage**:
Beside any grade, how many assessments were expected and how many were scored, failed, ungradable or still pending. A grade without its coverage is never reported.
_Avoid_: success rate

**Performance threshold crossing**:
A declared alert's signal that a node version's trailing performance fell below its threshold, raised once per crossing and re-armed on recovery. It prompts a decision; it never starts training by itself.
_Avoid_: alarm, auto-retrain
