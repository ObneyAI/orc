# Handoff: library slice 11b (bounded paths and subgraphs)

You are a fresh implementation agent in the **ontology library** (`ObneyAI/ontology`), a standalone Clojure library on Grain. The worktree is `/Users/darylroberts/Desktop/Code/ontology-sep-11b`, branch `slice/11b-paths-and-subgraph`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
Slice 11a gave the library typed traversal: `neighbours`, `expand`, `ancestors` and `descendants`. This slice adds the two traversals the public API still lacks, as two new public functions:
- **`paths`:** the bounded simple routes between two concepts.
- **`subgraph`:** the concepts near seed concepts, and the relationships among them.

Both follow exactly the steps the other traversals follow (`follow` in `core/operations.clj`). They use the same views, property filters with refinements, and directions.

**Generality.** Tests use a non-ORC fixture (a workshop). No ORC vocabulary enters the library.

**The spec** (`specs/ontology.allium`, already tended; `specs/test-coverage.json` maps the new obligations), verbatim:

```
contract ScopedConceptLookup {
    ...
    paths: (ontology: Ontology, request: Any) -> List<Any>
    subgraph: (ontology: Ontology, request: Any) -> Any

    @invariant TypedTraversal
        -- ... Ancestors and descendants follow the
        -- hierarchical properties transitively. Paths between two concepts are
        -- the simple routes over the same relationships, never visiting a
        -- concept twice, shortest first, within a maximum length and a maximum
        -- count. A subgraph is the concepts within a depth of seed concepts,
        -- nearest first within a maximum count, saying when that count cut it,
        -- with the stored relationships of the followed properties among them,
        -- each once. Every traversal terminates on cycles and never changes the
        -- graph.
```

## What exists (written by the orchestrator, do not edit)
`test/ai/obney/ontology/paths_and_subgraph_test.clj`: 9 tests, all red today (the functions do not exist). The test resolves `paths` and `subgraph` from `ai.obney.ontology.interface` when called. Read it in full; it is the contract, and the expectations were traced by hand through `follow`.

## The contract

### `paths [ctx ontology-id request]`
**Request**, a closed map; an unknown key is rejected by name:
- `:from`: required concept URI in `ontology-id`.
- `:to`: required. Either a concept URI in `ontology-id`, or `{:ontology-id UUID :uri string}` for a concept in another graph reached through a permitted link.
- `:properties`: optional properties to follow, each with its refinements. None follows every property. The same as `neighbours`.
- `:direction`: `:outgoing` (the default), `:incoming` or `:both`, exactly as `neighbours`.
- `:max-depth`: a positive integer, default 3. The most relationships a path holds.
- `:max-paths`: a positive integer, default 10. The most paths returned.

**Result**
- A vector of `{:length n :steps [{:ontology-id :uri :predicate :direction :relationship-id} ...]}`. Each step names the concept it reaches; the last step reaches `:to`, and the start is not a step.
- A path never visits a concept twice, and never the start.
- **Order:** by length, then by the sequence of each step's `[ontology-id uri predicate direction relationship-id]`. The first `:max-paths` are returned.
- Enumerate by increasing length, so the cut keeps the shortest and never needs every longer path.
- `[]` when no path is within the bound.

**Rejections**
- `:from` equal to `:to`, a missing `:from` or `:to` concept, a non-positive bound, an unknown direction or an unknown key: `incorrect`.
- A missing graph: `not-found`.

Reads store nothing and change no revision.

### `subgraph [ctx ontology-id request]`
**Request**, a closed map; an unknown key is rejected by name:
- `:seeds`: a required nonempty collection of concept URIs in `ontology-id`.
- `:properties`: as for `paths`.
- `:direction`: `:both` (the default), `:outgoing` or `:incoming`.
- `:max-depth`: a nonnegative integer, default 1.
- `:max-concepts`: a positive integer, default 100.

**Concepts**
- Reached breadth-first from all seeds by `follow`, each at its smallest depth; seeds are at depth 0.
- Ordered by depth, then by `[ontology-id uri]`, as `ancestors` orders its result.
- When more than `:max-concepts` are within the bound, the first `:max-concepts` in that order are kept and `:truncated?` is true; otherwise `:truncated?` is false.
- Stop walking once the kept set is settled. Never walk past the depth that fills `:max-concepts`, except as far as needed to know whether anything was cut.

**Relationships**
- Every stored relationship whose two endpoints are both kept, read through the kept concepts' entries in the concept-edge index, never by scanning the graph's edges.
- **Which ones:** with `:properties`, a relationship is included when it, or a view a read shows of it (an inverse or symmetric view), has a followed property. So a has-part filter keeps the stored part-of relationship whose has-part view it follows.
- **Shape:** each relationship once, as stored (its own predicate and direction), as the record `get-relationships` gives for a stored relationship, with `:relationship-id`. Sort the relationships deterministically.

**Result and rejections**
- `{:concepts [{:ontology-id :uri :depth}] :relationships [...] :truncated? boolean}`.
- Empty seeds, a missing seed concept, a non-positive `:max-concepts`, a negative `:max-depth`, an unknown direction or an unknown key: `incorrect`.
- A missing graph: `not-found`.

Reads store nothing.

## Read first
1. **`src/ai/obney/ontology/interface.clj`:** `neighbours`, `expand`, `ancestors` and `descendants` (around 719–802). Copy their docstring style, the `{:malli/schema (m/deref ::schemas/...)}` pattern and the delegation to `core`.
2. **`src/ai/obney/ontology/core.clj`:** how `neighbours` and the others are validated and wrapped, with errors turned into anomalies and unknown keys rejected by name.
3. **The schemas** for `::schemas/neighbours` and the others: find where they are defined (the API schema namespace), and add `paths` and `subgraph` beside them.
4. **`src/ai/obney/ontology/core/operations.clj`** (around 270–402):
   - `follow`, `qualified`, `neighbours`, `spread` and `closure`
   - `state/read-state-for` and `commands/require-ontology!`
   - how a missing concept is rejected in `neighbours`
5. **`test/ai/obney/ontology/traversal_test.clj` and `traversal_more_test.clj`:** the fixture and the existing behaviour.
6. **`README.md` and `docs/usage.md`:** where traversal is described. Add `paths` and `subgraph` there.

## TDD
Make one test at a time go red to green, in the file's order; report each:
1. `paths-list-the-simple-routes-shortest-first`
2. `paths-follow-views-and-direction-as-neighbours-do`
3. `a-path-never-visits-a-concept-twice`
4. `paths-reject-what-they-cannot-answer`
5. `a-subgraph-holds-the-concepts-near-its-seeds-and-the-relationships-among-them`
6. `a-subgraph-follows-the-bounds-properties-and-direction-it-is-given`
7. `a-subgraph-cut-by-its-bound-says-so`
8. `a-subgraph-reaches-across-permitted-links-and-changes-nothing`
9. `a-subgraph-rejects-what-it-cannot-answer`

If an expectation in the test looks wrong after you trace it through `follow`, stop and report it with the trace. Never change the test.

## Environment and runs
- **Focused tests:** `clojure -M:test ai.obney.ontology.paths-and-subgraph-test ai.obney.ontology.traversal-test ai.obney.ontology.traversal-more-test ai.obney.ontology.api-schemas-test ai.obney.ontology.errors-test`. Add any namespace you change.
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `python3 scripts/check_obligations.py` (`"status": "pass"`)
  - `allium check specs/ontology.allium`
- You may run the whole suite once at the end (`clojure -M:test`); the orchestrator runs it again.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`.
- **JVMs:** one at a time, and leave none running (check each Java process's cwd with `lsof -p <pid> -a -d cwd`; only one whose cwd is this worktree is yours).

## Do NOT touch
- `specs/ontology.allium` and `specs/test-coverage.json`: report a spec problem, classified.
- The orchestrator's test file.
- Other repositories.

## Live QA the orchestrator will run
- The whole library suite.
- **Mutation tests:**
  - a path revisiting a concept
  - longer paths before shorter
  - the cut taken before sorting
  - `:truncated?` always false
  - relationships filtered by stored predicate only
  - an inverse view counted as a second relationship
  - a scan instead of the concept-edge index
- A probe of the bounds on a dense generated graph, to show that `paths` with small bounds does not enumerate beyond them.

## Report back
1. Files changed.
2. Outputs, pasted: focused tests, lint, obligation check, `allium check`, and the full suite if you ran it.
3. Red to green per test, honestly.
4. Any spec divergence, classified.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Never edit `.allium` files.
- Report divergences classified.
- Never weaken a test.
- A test green before implementation is a finding.

**Generality (library slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the library (P2).
