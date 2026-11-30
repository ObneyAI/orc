# Packages

ORC is published as standalone packages from a single Polylith repo — the same
model [grain](https://github.com/ObneyAI/grain) uses. **Pull in only the package
you need** to keep your dependency footprint minimal.
Each package is a `projects/<name>` with its own `deps.edn` that bundles exactly
the components it needs.

There are two ways to depend on ORC. Pick one.

**(a) The engine plus the add-ons you need.** Depend on the engine package
`projects/orc-service`, then add any set of add-on **components**, each by its
own coordinate. Every combination resolves, because no add-on component declares
another ORC component in its `:deps`; the engine you list supplies what they
need at run time (see [Add-on components](#add-on-components)).

**(b) One bundle.** Depend on a single package that already includes the engine
and what it adds (`projects/orc-evaluation`, `projects/orc-gepa`,
`projects/orc-ontology`, `projects/orc-mcp-sheet-builder`, `projects/orc-colbert`),
or on `projects/orc` for everything. A bundle may be combined with add-on
components. Two bundles may not be combined, because both include the engine and
tools.deps then resolves one brick under two library names (`No known ancestor
relationship between local versions`).

Every coordinate is git-dep'd the same way: a lib name, the repo, a pinned SHA,
and `:deps/root`:

```clojure
;; (b) one bundle
obneyai/orc-evaluation                  ;; lib name = the package name
{:git/url "https://github.com/ObneyAI/orc.git"
 :git/sha "..."                         ;; pin to a reviewed commit
 :deps/root "projects/orc-evaluation"}  ;; <- the project that bundles it
```

> **Naming matters.** The lib name (the map key) is what tools.deps uses to
> identify the dependency. Give each coordinate a distinct name after what it
> is (`obneyai/orc-service`, `obneyai/orc-ontology-service`, …).

## Package summary

| Package (`:deps/root`) | What you get | Pulls DJL? |
|---------|-------------|:----------:|
| **`projects/orc-service`** | The engine: behavior-tree DSL, runtime, idempotent restart recovery, streaming, bounded telemetry export, RLM (`:repl-researcher`), inline value storage, and the external-storage protocol | No |
| **`projects/orc-evaluation`** | Engine + LLM-as-judge evaluation (grounding, reasoning, completeness, instruction-following) | No |
| **`projects/orc-gepa`** | Engine + evaluation + GEPA prompt optimization (Pareto + reflective mutation) | No |
| **`projects/orc-ontology`** | Engine + standalone ontology integration, DJL embeddings, source extraction, self-improving write-side | **Yes** (DJL, in-JVM) |
| **`projects/orc-colbert`** | The pure-JVM ColBERT signal — the optional Layer-5 late-interaction upgrade. Add alongside `orc-ontology`. | **Yes** (DJL OnnxRuntime, in-JVM; ~133MB model download on first use) |
| **`projects/orc-mcp-sheet-builder`** | Engine + dynamic tree generation from MCP tool schemas (Layer 8, standalone) | No |
| **`projects/orc`** | The umbrella — everything above. The full self-improving loop. | Yes |

> The bold name is both the **lib name** to use in your `deps.edn` (e.g.
> `obneyai/orc-evaluation`) and the **`:deps/root`** to point at (e.g.
> `projects/orc-evaluation`). Every bundle except `orc-colbert` includes the engine
> (`orc-service` + its `langfuse` tracing layer) transitively; list
> `orc-service` yourself only for way (a), the engine plus add-on components.

## orc-service

The Layer-0 engine. Behavior-tree DSL (`workflow`, `sequence`, `parallel`,
`fallback`, `map-each`, `llm`, `code`, `condition`, `delegate`, `repl-researcher`),
synchronous + streaming execution, idempotent recovery of abandoned leaf
frontiers, bounded failure-isolated telemetry export, event-sourced sheets,
versioning, and the generic file-store contract. Its runtime dependencies include the LLM-call
layer (ORC's SIO-backed `llm` component), structured logging (mulog), a safe Clojure interpreter (sci),
and Nippy value encoding. No model loading.

Canonical values remain inline by default. The engine includes the generic
file-store protocol used by `:orc/value-storage {:type :file-store}`, but this
lean package does not bundle a concrete local or S3 backend. Add the
`components/file-store-local` or `components/file-store-s3` add-on (see
[Add-on components](#add-on-components)), or use the umbrella package, which
bundles both. See [Value Storage](VALUE-STORAGE.md).

```clojure
obneyai/orc-service {:git/url "https://github.com/ObneyAI/orc.git"
                     :git/sha "..." :deps/root "projects/orc-service"}
```

## orc-evaluation

The engine plus LLM-as-judge evaluation. Attach judges to any `:leaf` or
`:repl-researcher` node; scores emit as `:judge/score-emitted` events. The
Living-Description gate is resolved lazily, so **judges run with zero ontology
and zero DJL**.

```clojure
obneyai/orc-evaluation {:git/url "https://github.com/ObneyAI/orc.git"
                        :git/sha "..." :deps/root "projects/orc-evaluation"}
```

## orc-gepa

The engine plus evaluation plus GEPA instruction optimization. Optimizes the
`:instruction` on your static `:llm` nodes via Pareto-frontier selection and
reflective mutation, scored by the evaluation judges. Runs can resume from
durable model-call/evaluation boundaries, and completed winners can be applied
to an explicit source version to publish a new immutable workflow version. No
ontology.

```clojure
obneyai/orc-gepa {:git/url "https://github.com/ObneyAI/orc.git"
                  :git/sha "..." :deps/root "projects/orc-gepa"}
```

## orc-ontology

The engine plus the ORC application layer over the standalone `ai.obney/ontology` library:
DJL embeddings (in-JVM, `all-MiniLM-L6-v2` by default, any HuggingFace
sentence-transformer via `:model-id`), a supported custom graph lifecycle, the
evolutionary builder (ingest CSV/JSON/SQL/text or deterministic N-Triples RDF),
and the self-improving loop's write-side (consolidator, Living Descriptions,
classifier). Retrieval runs on **graph BFS + DJL
embeddings**. ColBERT is resolved lazily; add `orc-colbert` for the
third signal.

Every evolutionary public read is tenant-scoped through the caller context,
including source/concept/history/statistics queries. Learned descriptions and
source extractions retain model provenance when model evidence is available.
The public lifecycle API creates empty ontologies, validates concept/update/relationship
mutations, returns stable identities, and supports retry reconciliation through a stable `:request-id`.
`evolve` extracts sources and submits versioned contributions to those ontologies.

The standalone library owns graph persistence, resolution, predicates, scoped
search and RDF snapshots. ORC retains
source extraction workflows, model adapters, task classification, claims,
Living Descriptions and harvesting. Clojure fetches the graph library at the Git revision pinned in the
[ontology component](../components/ontology-service/deps.edn).
This is a clean break: old evolutionary graph events and registry APIs are not
replayed. See [the migration boundary](ONTOLOGY-EXTRACTION.md).

```clojure
obneyai/orc-ontology {:git/url "https://github.com/ObneyAI/orc.git"
                      :git/sha "..." :deps/root "projects/orc-ontology"}
```

## orc-colbert

The pure-JVM ColBERT signal — the optional Layer-5 late-interaction upgrade. A
leaf package. Add it **alongside** `orc-ontology` (or the ontology add-on) to light up the third signal
in `hybrid-search`. It pulls DJL (api + HuggingFace tokenizers + OnnxRuntime
engine, all 0.31.1) and downloads the `answerai-colbert-small-v1` encoder
checkpoint (~133 MB) into a local cache on first use — no Python, no setup
(`-Dcolbert.model.path` overrides for air-gapped machines).

Because you pull *two* packages here, give them distinct lib names so the keys
don't collide:

```clojure
;; ontology + colbert together — distinct keys, same repo + sha
obneyai/orc-ontology {:git/url "https://github.com/ObneyAI/orc.git"
                      :git/sha "..." :deps/root "projects/orc-ontology"}
obneyai/orc-colbert  {:git/url "https://github.com/ObneyAI/orc.git"
                      :git/sha "..." :deps/root "projects/orc-colbert"}
```

## orc-mcp-sheet-builder

The engine plus the MCP Sheet Builder (Layer 8): connect to an MCP tool server,
analyze its schemas, and generate an ORC behavior tree. Standalone — no ontology,
no ColBERT, no model loading.

```clojure
obneyai/orc-mcp-sheet-builder {:git/url "https://github.com/ObneyAI/orc.git"
                               :git/sha "..." :deps/root "projects/orc-mcp-sheet-builder"}
```

## orc (umbrella)

Everything: engine + evaluation + gepa + ontology + colbert + mcp-sheet-builder,
plus the local and S3 file-store backends.
This is the package that gives you the **full self-improving loop** — there is no
separate "self-improving-loop" package because the loop is a *capability* that
emerges from `ontology` + `colbert` + `evaluation` running on the engine. Pull
the umbrella when you want all of it; pull the individual packages to stay lean.

```clojure
obneyai/orc {:git/url "https://github.com/ObneyAI/orc.git"
             :git/sha "..." :deps/root "projects/orc"}
```

## Add-on components

Add-on components sit next to the engine package. Each is a component folder
that carries no ORC dependency of its own, so any subset resolves with
`projects/orc-service`. The same `:git/url` and `:git/sha` apply to every entry.

```clojure
obneyai/orc-service
{:git/url "https://github.com/ObneyAI/orc.git" :git/sha "..."
 :deps/root "projects/orc-service"}
;; add any of these
obneyai/orc-ontology-service
{:git/url "https://github.com/ObneyAI/orc.git" :git/sha "..."
 :deps/root "components/ontology-service"}
obneyai/orc-colbert-service
{:git/url "https://github.com/ObneyAI/orc.git" :git/sha "..."
 :deps/root "components/colbert-service"}
```

| Add-on | Lib name | `:deps/root` | Needs at run time |
|--------|----------|--------------|-------------------|
| Ontology | `obneyai/orc-ontology-service` | `components/ontology-service` | the engine |
| Evaluation | `obneyai/orc-evaluation-service` | `components/evaluation-service` | the engine |
| GEPA | `obneyai/orc-gepa-service` | `components/gepa-service` | the engine **and the evaluation add-on** (it requires the evaluation interface) |
| MCP sheet builder | `obneyai/orc-mcp-sheet-builder` | `components/mcp-sheet-builder` | the engine |
| ColBERT | `obneyai/orc-colbert-service` | `components/colbert-service` | nothing (the ontology add-on calls it when present) |
| Local file store | `obneyai/orc-file-store-local` | `components/file-store-local` | the engine |
| S3 file store | `obneyai/orc-file-store-s3` | `components/file-store-s3` | the engine |

## How the packages compose

The engine package supplies `orc-service` and its runtime dependencies. The
evaluation, GEPA, ontology and MCP sheet-builder bundles include that same
engine, so they are not combined with each other or with `projects/orc-service`:
choose the one that includes what you need, or `projects/orc`. ColBERT shares no
ORC code with any other package, so `projects/orc-colbert` combines with the
engine package, with one bundle, or with the engine plus add-on components (list
either `projects/orc-colbert` or `components/colbert-service`, not both). Add-on
components combine with the engine package or with one bundle. For the full self-improving loop use the umbrella package, which
includes everything. [Package manifests](../projects)

See [COMPONENT-MAP.md](COMPONENT-MAP.md) for the full opt-in layer table and the
component dependency graph.
