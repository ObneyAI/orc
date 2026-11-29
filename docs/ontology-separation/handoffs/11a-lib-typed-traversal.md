# Handoff: slice 11a (lib: typed traversal; neighbours, expand, ancestors, descendants)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the 7 red tests in `test/ai/obney/ontology/traversal_test.clj` pass while the whole suite stays green. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant TypedTraversal
        -- Traversal reads the stored graph over every property, never only the
        -- hierarchy, and returns ontology-qualified identities, including
        -- concepts in other ontologies reached through permitted links. It
        -- applies the implying rules: a property filter includes the
        -- property's refinements, and symmetric and inverse views are
        -- followed. Neighbours are read outgoing, incoming or both.
        -- Spreading activation starts each seed at full activation and
        -- decays it with depth, weighed by each property; it stops below a
        -- minimum activation or beyond a maximum depth, keeps each concept's
        -- strongest activation, and ranks what it reaches. With the library's
        -- default weights it ranks a hierarchy exactly as the earlier
        -- concept-field expansion did. Ancestors and descendants follow the
        -- hierarchical properties transitively. Every traversal terminates on
        -- cycles and never changes the graph.
```

The tests are red today because `o/neighbours`, `o/expand`, `o/ancestors` and `o/descendants` do not exist. **Bounded paths and subgraphs are slice 11b, not this slice.**

## What exists (read before you change it)
- **Private `core/graph.clj`:**
  - `concepts->graph` builds a graph from concepts' `:broader`, `:narrower` and `:related` fields only, with weights broader 0.9, narrower 0.85 and related 0.7.
  - `bfs-spreading-activation` is the algorithm to reproduce exactly. Its rules:
    - Seeds start at 1.0, depth 0.
    - A neighbour's activation is `activation x weight x decay^depth`.
    - A neighbour is updated and re-queued only when its activation exceeds both `min-activation` (strict) and its current activation.
    - Expansion stops at `max-depth`.
    - Results are sorted by `(juxt (comp - :score) :uri)` and truncated to `max-results`.
    - Defaults: max-depth 3, decay 0.5, min-activation 0.01, max-results 100.
  - ORC still calls these private functions, so leave them untouched.
- **Slice 09a in `core/operations.clj`:**
  - `concept-views`: a concept's views through its concept-edge index
  - `views-at`: filtering views by direction
  - the selection read of `get-relationships`
  - `constraints/refinements`
- **`core/state.clj`:** `edge-views`, which shows a symmetric relationship from both ends and a relationship whose property declares `:inverse` with the inverse predicate from the other end. A refinement does **not** inherit its parent's inverse view.
- **`state/read-state-for ctx ids`:** the connected state, including other ontologies reached through permitted links.

## Design you must follow
1. **Following relationships from a concept.**
   - **`:outgoing`:** every view whose subject is the concept.
   - **`:incoming`:** every view whose object is the concept.
   - **`:both`:** each relationship incident to the concept is followed **once**: by its view whose subject is the concept if there is one, otherwise by the stored relationship in reverse, with its stored predicate and `:direction :incoming`.
     - This keeps `expand` equal to the earlier concept-field expansion, where a narrower view carries weight 0.85 and is not doubled by the reverse broader at 0.9.
   - **A property filter** includes each named property's refinements, transitively.
   - **Identities** are qualified as `{:ontology-id :uri}` and may lie in another ontology reached through a permitted link.
2. **`neighbours`** `[ctx ontology-id {:concept uri :properties [...]? :direction :outgoing|:incoming|:both}]`.
   - The default direction is `:outgoing`.
   - It returns `[{:ontology-id :uri :predicate :direction :relationship-id}]`, the other end of each followed relationship, sorted.
3. **`expand`** `[ctx ontology-id {:seeds [uri ...] :decay :max-depth :min-activation :max-results :properties :weights {predicate weight} :direction}]`.
   - Use the same algorithm and defaults as `bfs-spreading-activation`, over the relationships followed as in item 1. The default direction is `:both`.
   - **Weights:**
     - the defaults are broader 0.9, narrower 0.85 and related 0.7
     - any other predicate weighs 1.0
     - `:weights` overrides per predicate
     - a followed relationship weighs by its own (view) predicate
   - It returns `[{:ontology-id :uri :score :depth :path [uri ...] :source-seed uri :predicate}]`.
     - `:path` lists URIs, as the earlier function did.
     - `:predicate` is the predicate of the last step, nil for a seed.
   - Results are sorted by score descending, then by `[ontology-id uri]`.
   - The parity test compares the ranking, scores and depths against `bfs-spreading-activation` on `concepts->graph` for the same graph.
4. **`ancestors`** and **`descendants`** `[ctx ontology-id {:concept uri :properties [...]? :max-depth n?}]`.
   - **Default properties:** the hierarchical ones (`:hierarchical? true` policies, including the defaults `skos:broader` and `rdfs:subClassOf`, and custom ones), with their refinements.
   - **With `:properties`,** walk those properties instead.
   - `ancestors` walks outgoing views; `descendants` walks the same relationships in the other direction.
   - They return `[{:ontology-id :uri :depth}]`, each concept once at its smallest depth, sorted by depth then identity.
   - The start is never included, even through a cycle.
   - `:max-depth` bounds the walk; no bound means the whole closure.
5. **Every traversal reads only:** no event, and no revision change. Read the concepts' relationships through the concept-edge index, never by scanning every edge for each step.
6. **API:** closed request schemas and anomalies for invalid requests, with signatures in `core/schemas.clj`. Add docstrings in the style of `get-relationships`. No ORC vocabulary.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-11a`, branch `slice/11a-typed-traversal`. Work only there and **do not commit**.
- **Do not touch the lib's main checkout** at `/Users/darylroberts/Desktop/Code/ontology-orc-support`, which ORC builds against.
- **Commands:**
  - `clojure -M:test ai.obney.ontology.traversal-test`, plus the namespaces you touch
  - `./scripts/lint.sh`, which must report 0 findings
  - `python3 scripts/check_obligations.py`

  Run the full `clojure -M:test` once at the end; it must have 0 failures and 0 errors.
- **JVMs:** one at a time, and leave none running. Other JVMs on this machine are not yours.

## Read first
- `src/ai/obney/ontology/core/graph.clj`: `bfs-spreading-activation`, `concepts->graph` and `default-traversal-config`.
- `src/ai/obney/ontology/core/operations.clj`: `concept-views`, `views-at` and `get-relationships`.
- `src/ai/obney/ontology/core/state.clj`: `edge-views` and `read-state-for`.
- `src/ai/obney/ontology/core/constraints.clj`: `refinements`.
- `test/ai/obney/ontology/traversal_test.clj`.

## TDD cycle list: one test at a time, red then green
Watch each single test pass before writing code for the next, and report each transition. Every agent so far has skipped this.
1. `neighbours-follow-every-property-in-both-directions`
2. `neighbours-filter-by-property-with-its-refinements`
3. `spreading-activation-ranks-what-it-reaches`
4. `spreading-activation-ranks-a-hierarchy-as-the-earlier-expansion-did`
5. `ancestors-and-descendants-follow-the-hierarchy`
6. `traversal-crosses-permitted-links-with-qualified-identities`
7. `traversal-terminates-on-cycles-and-never-changes-the-graph`
8. **New tests of your own,** each red first, in `test/ai/obney/ontology/traversal_more_test.clj`:
   - `max-results` truncation
   - per-predicate weights override the defaults
   - invalid requests (unknown keys, missing concept or seeds, a negative depth) are rejected
   - a traversal does not scan every edge: bound the work, as 08b's probe test does

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `docs/adr/` and `scripts/lint/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the 7 red tests. Never weaken a test.
- `core/graph.clj`'s existing public functions, the ORC repository, and the lib's main checkout.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- The parity test under more seeds.
- Mutation tests:
  - follow both a view and its reverse
  - ignore refinements
  - drop the decay
  - a non-strict minimum
  - include the start among ancestors
  - stop at the first ontology
  - scan every edge

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. How relationships are followed in each direction, and how the parity was achieved.
4. Red-to-green per test, honestly, and anything surprising, including your own mis-steps.

## Disciplines
These are the Core disciplines from the global CLAUDE.md, copied verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Subagents never edit `.allium` files. The orchestrator is the only spec writer.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A generated test that passes before implementation is a finding, not a success.

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: every existing read and search returns exactly what it returns after slice 09a. The private `core/graph` functions ORC still calls stay untouched; slice 23 moves ORC off them. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
